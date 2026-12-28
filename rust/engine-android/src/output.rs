//! 音声ストリームの開始、停止、開き直し。
//!
//! ストリームは専用の制御スレッドが所有する。音声コールバックと外側は atomic だけで
//! やり取りし、コールバックの中ではメモリ確保、ロック、JNI、ログ出力をしない。

use crate::log;
use crate::player::{Bridge, Player, Slot, CHANNELS};
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{BufferSize, ErrorKind, StreamConfig};
use engine_core::{Controls, NoteQueue, SampleRing, MAX_BLOCK};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, AtomicU8, Ordering};
use std::sync::mpsc::{channel, Receiver, RecvTimeoutError, Sender};
use std::sync::{Arc, OnceLock};
use std::thread;
use std::time::{Duration, Instant};

/// 開き直した時に、波形の途中から鳴り始めて雑音にならないようにする長さ(秒)。
const REJOIN_SECONDS: f32 = 0.02;
/// 開いた直後は、音が耳に届く時刻がまだ分からない。分かるまで待つ長さの上限(秒)。
const TIMING_WAIT_SECONDS: f32 = 0.4;
/// 音が届くまでの遅れが、これだけ続けて、この幅に収まったら、時刻が定まったとみなす。
const STEADY_CALLS: u32 = 12;
const STEADY_NANOS: u64 = 4_000_000;
const MAX_FAILURES: u32 = 6;
const HEALTH_CHECK_INTERVAL: Duration = Duration::from_millis(100);
/// 触って演奏しない時に、1 度に作る長さ(フレーム)。出力先はこの 2 倍をためるので、処理が遅れても途切れにくい。
const RELAXED_FRAMES: u32 = 2048;
/// 出力先を替えている間は、すき間が短くなるように細かく見る。
const SWITCH_INTERVAL: Duration = Duration::from_millis(5);
/// 次の出力先の準備が、これより長くかかったら、替えるのをやめる。
const SWITCH_TIMEOUT: Duration = Duration::from_secs(6);
/// 曲と曲の間の無音を、これだけ待っても来なければ、鳴っている途中で替える。
const QUIET_WAIT: Duration = Duration::from_secs(4);
const RETRY_BASE_DELAY: Duration = Duration::from_millis(150);
/// これだけ続けて鳴ったら、過去の失敗回数を忘れる。
const STABLE_AFTER: Duration = Duration::from_secs(5);
/// 無音になってから閉じるまでの時間。端末側のバッファに残った音を出し切る。
const DRAIN_TIME: Duration = Duration::from_millis(200);
/// 音声コールバックが止まっていて無音を確認できない場合に、閉じるまでの上限。
const CLOSE_TIMEOUT: Duration = Duration::from_millis(1500);
/// 絞った音が出切るのを待つ上限。端末が、ありえない遅れを返した時のため。
const LONGEST_DRAIN_NANOS: u64 = 400_000_000;

pub enum Command {
    /// 一拍おいてから、ゆっくり大きくするか。
    Start(bool),
    Stop,
    /// 反応の速さより、途切れにくさを優先するか。
    Relax(bool),
}

/// 値は Kotlin 側の `EngineStatus` の並びと一致させる。
#[derive(Clone, Copy)]
#[repr(u8)]
pub enum Status {
    Stopped = 0,
    Playing = 1,
    Error = 2,
}

/// ストリームを開き直してもパッチと接続が残るように、プロセス全体で 1 つだけ持つ。
pub static CONTROLS: Controls = Controls::new();

/// MIDI で送る音。送り先がある間だけ書く。
pub(crate) static NOTES: NoteQueue = NoteQueue::new();
pub(crate) static SENDS_NOTES: AtomicBool = AtomicBool::new(false);

/// ショー画面の絵を動かす音。MIDI とは別のスレッドが読むので、列を分ける。
pub(crate) static SHOW_NOTES: NoteQueue = NoteQueue::new();
pub(crate) static SHOWS_NOTES: AtomicBool = AtomicBool::new(false);

/// 録音する音。録音している間だけ書く。
pub(crate) static SAMPLES: SampleRing = SampleRing::new();
pub(crate) static IS_RECORDING: AtomicBool = AtomicBool::new(false);

/// Cast の機器へ送る音。録音と同時に使えるように、列を分ける。
pub(crate) static CAST_SAMPLES: SampleRing = SampleRing::new();
pub(crate) static IS_CASTING: AtomicBool = AtomicBool::new(false);
/// 端末からは音を出さない。録音と Cast には、そのまま届く。
pub(crate) static IS_MUTED: AtomicBool = AtomicBool::new(false);
static SAMPLE_RATE: AtomicU32 = AtomicU32::new(0);

static COMMANDS: OnceLock<Sender<Command>> = OnceLock::new();
static STATUS: AtomicU8 = AtomicU8::new(Status::Stopped as u8);
/// 小節の中での位置。`f32` のビット列で持つ。
static BAR_POSITION: AtomicU32 = AtomicU32::new(0);
/// 曲の頭から数えたステップ。
static SONG_STEP: AtomicU32 = AtomicU32::new(0);
/// 1 秒に進む 16 分音符の数。`f32` のビット列で持つ。
static STEPS_PER_SECOND: AtomicU32 = AtomicU32::new(0);
static XRUNS: AtomicU32 = AtomicU32::new(0);
/// 音を作るのにかかった時間の、使える時間に対する割合の最大値(%)。
static PEAK_LOAD: AtomicU32 = AtomicU32::new(0);
/// 音を作るのにかかった時間と、使えた時間の合計(マイクロ秒)。
static BUSY_MICROS: AtomicU64 = AtomicU64::new(0);
static AVAILABLE_MICROS: AtomicU64 = AtomicU64::new(0);

pub fn send(command: Command) {
    if matches!(command, Command::Start(_)) {
        // 再試行の直後に、呼び出し元が前回のエラーを読まないようにする。
        let (error, stopped) = (Status::Error as u8, Status::Stopped as u8);
        let _ = STATUS.compare_exchange(error, stopped, Ordering::Relaxed, Ordering::Relaxed);
    }
    let sender = COMMANDS.get_or_init(|| {
        let (sender, receiver) = channel();
        thread::spawn(move || Controller::default().run(&receiver));
        sender
    });
    if sender.send(command).is_err() {
        set_status(Status::Error);
    }
}

pub fn status() -> u8 {
    STATUS.load(Ordering::Relaxed)
}

pub fn set_sends_notes(sends: bool) {
    SENDS_NOTES.store(sends, Ordering::Relaxed);
}

/// 次の音の、耳に届く時刻(ナノ秒、CLOCK_MONOTONIC)とメッセージ。1 つのスレッドだけから呼ぶ。
pub fn take_note() -> Option<(u64, [u8; 3])> {
    NOTES.pop()
}

pub fn set_shows_notes(shows: bool) {
    SHOWS_NOTES.store(shows, Ordering::Relaxed);
}

/// [`take_note`] と同じ形で、ショー画面のための音を返す。
pub fn take_show_note() -> Option<(u64, [u8; 3])> {
    SHOW_NOTES.pop()
}

pub fn set_recording(is_recording: bool) {
    IS_RECORDING.store(is_recording, Ordering::Relaxed);
}

/// 録音した次のひとまとまり。先頭が耳に届く時刻とフレーム数を返す。1 つのスレッドだけから呼ぶ。
pub fn take_samples(stereo: &mut [f32; MAX_BLOCK * 2]) -> Option<(u64, usize)> {
    SAMPLES.pop(stereo)
}

pub fn take_lost_samples() -> u32 {
    SAMPLES.take_lost()
}

pub fn set_casting(is_casting: bool) {
    IS_CASTING.store(is_casting, Ordering::Relaxed);
}

pub fn set_muted(is_muted: bool) {
    IS_MUTED.store(is_muted, Ordering::Relaxed);
}

/// [`take_samples`] と同じ形で、Cast の機器へ送る音を返す。
pub fn take_cast_samples(stereo: &mut [f32; MAX_BLOCK * 2]) -> Option<(u64, usize)> {
    CAST_SAMPLES.pop(stereo)
}

/// 今の出力の、1 秒あたりのフレーム数。まだ開いていなければ 0。
pub fn sample_rate() -> u32 {
    SAMPLE_RATE.load(Ordering::Relaxed)
}

pub fn steps_per_second() -> f32 {
    f32::from_bits(STEPS_PER_SECOND.load(Ordering::Relaxed))
}

pub fn bar_position() -> f32 {
    f32::from_bits(BAR_POSITION.load(Ordering::Relaxed))
}

pub fn song_step() -> u32 {
    SONG_STEP.load(Ordering::Relaxed)
}

/// アプリを起動してから音が途切れた回数。
pub fn xrun_count() -> u32 {
    XRUNS.load(Ordering::Relaxed)
}

/// 前回読んでからの、音声処理の負荷の平均と最大値(%)。
pub fn take_load() -> (u32, u32) {
    let busy = BUSY_MICROS.swap(0, Ordering::Relaxed);
    let available = AVAILABLE_MICROS.swap(0, Ordering::Relaxed).max(1);
    let average = (busy * 100 / available) as u32;
    (average, PEAK_LOAD.swap(0, Ordering::Relaxed))
}

fn set_status(status: Status) {
    STATUS.store(status as u8, Ordering::Relaxed);
}

#[derive(Default)]
struct Controller {
    wants_sound: bool,
    output: Option<Output>,
    /// 出力先が切れてから、次の出力先に渡すまでの演奏。
    bridge: Option<Arc<Bridge>>,
    failures: u32,
    retry_at: Option<Instant>,
    is_relaxed: bool,
    /// 次に開いた時の鳴り始めを、ゆっくり大きくするか。
    is_gentle: bool,
    /// 鳴らしたまま替える、次の出力先。
    next: Option<Next>,
    /// 替えるのに失敗した。望みが変わるまで、今の出力先のまま続ける。
    has_given_up: bool,
}

/// 先に開いて、演奏が渡されるのを無音で待つ出力先。
struct Next {
    output: Output,
    bridge: Arc<Bridge>,
}

impl Controller {
    fn run(mut self, commands: &Receiver<Command>) {
        loop {
            // ストリームがなく、開く必要もない間は、命令が来るまで眠る。
            let command = if self.wants_sound || self.output.is_some() {
                commands.recv_timeout(if self.next.is_some() {
                    SWITCH_INTERVAL
                } else {
                    HEALTH_CHECK_INTERVAL
                })
            } else {
                commands.recv().map_err(|_| RecvTimeoutError::Disconnected)
            };
            match command {
                Ok(Command::Start(is_gentle)) => self.start(is_gentle),
                Ok(Command::Stop) => self.stop(),
                Ok(Command::Relax(is_relaxed)) => {
                    self.is_relaxed = is_relaxed;
                    self.has_given_up = false;
                }
                Err(RecvTimeoutError::Timeout) => {}
                Err(RecvTimeoutError::Disconnected) => return,
            }
            if self.wants_sound {
                self.keep_alive();
                self.switch();
            } else if self.output.as_mut().is_some_and(Output::has_finished) {
                self.output = None;
            }
        }
    }

    fn start(&mut self, is_gentle: bool) {
        if !self.wants_sound {
            self.is_gentle = is_gentle;
            self.wants_sound = true;
            self.failures = 0;
            self.retry_at = None;
            // フェードの途中なら、同じストリームのまま音を戻す。
            if let Some(output) = &mut self.output {
                output.set_playing(true);
                set_status(Status::Playing);
            }
        }
    }

    fn stop(&mut self) {
        self.wants_sound = false;
        self.cancel_switch();
        if self.close_bridge() {
            self.output = None;
        }
        if let Some(output) = &mut self.output {
            output.set_playing(false);
        }
        set_status(Status::Stopped);
    }

    /// ストリームがなければ開き、イヤホンの抜き差しなどで切れていたら開き直す。
    fn keep_alive(&mut self) {
        if let Some(output) = &self.output {
            if !output.shared.failed.load(Ordering::Relaxed) {
                if output.opened_at.elapsed() > STABLE_AFTER {
                    self.failures = 0;
                }
                return;
            }
            let shared = Arc::clone(&output.shared);
            self.next = None;
            self.output = None;
            if let Some(player) = shared.left.take() {
                self.bridge = Some(Bridge::start(player));
            }
            self.record_failure("stream lost");
        }
        if !self.wants_sound || self.retry_at.is_some_and(|at| Instant::now() < at) {
            return;
        }
        let bridge = self.bridge.clone().filter(|bridge| !bridge.is_over());
        // 長くためる開き方が合わない端末でも、鳴らせるようにする。
        let is_relaxed = self.is_relaxed && self.failures == 0;
        match catch_unwind(AssertUnwindSafe(|| {
            Output::open(bridge, is_relaxed, self.is_gentle)
        })) {
            Ok(Ok(output)) => {
                self.output = Some(output);
                self.is_gentle = false;
                set_status(Status::Playing);
            }
            Ok(Err(error)) => self.record_failure(&error.to_string()),
            Err(_) => self.record_failure("panic while opening the stream"),
        }
    }

    /// 望みと違う開き方で鳴っていたら、次の出力先を先に開き、準備ができてから演奏を渡す。
    fn switch(&mut self) {
        let Some(output) = &mut self.output else {
            return;
        };
        let Some(next) = &self.next else {
            // 前の受け渡しの途中なら、終わるまで待つ。
            let is_settled = output.opened_at.elapsed() > SWITCH_TIMEOUT
                || self.bridge.as_ref().is_none_or(|bridge| bridge.is_over());
            if output.is_relaxed != self.is_relaxed && !self.has_given_up && is_settled {
                self.prepare();
            }
            return;
        };
        let is_late = next.output.opened_at.elapsed() > SWITCH_TIMEOUT;
        if output.is_relaxed == self.is_relaxed
            || is_late
            || next.output.shared.failed.load(Ordering::Relaxed)
        {
            self.has_given_up |= output.is_relaxed != self.is_relaxed;
            self.cancel_switch();
        } else if next.bridge.is_wanted()
            && (output.shared.leaving.load(Ordering::Relaxed)
                || output.shared.is_quiet.load(Ordering::Relaxed)
                || next.output.opened_at.elapsed() > QUIET_WAIT)
        {
            output.shared.leaving.store(true, Ordering::Relaxed);
            if output.has_left() {
                self.hand_over();
            }
        }
    }

    fn prepare(&mut self) {
        let bridge = Bridge::waiting(SAMPLE_RATE.load(Ordering::Relaxed));
        let is_relaxed = self.is_relaxed;
        let waiting = Arc::clone(&bridge);
        let opened = catch_unwind(AssertUnwindSafe(|| {
            Output::open(Some(waiting), is_relaxed, false)
        }));
        // 開く間に音の細かさが変わったら、続きを渡せない。
        let fits = bridge.sample_rate == SAMPLE_RATE.load(Ordering::Relaxed);
        if let (Ok(Ok(output)), true) = (opened, fits) {
            self.next = Some(Next { output, bridge });
        } else {
            log::warn("could not open another output, so the current one stays");
            self.has_given_up = true;
        }
    }

    fn hand_over(&mut self) {
        let (Some(old), Some(next)) = (self.output.take(), self.next.take()) else {
            return;
        };
        let shared = Arc::clone(&old.shared);
        // 閉じると、鳴らしていた演奏が返る。
        drop(old);
        if let Some(player) = shared.left.take() {
            next.bridge.carry(player);
            self.bridge = Some(next.bridge);
            self.output = Some(next.output);
        }
    }

    fn cancel_switch(&mut self) {
        self.next = None;
        if let Some(output) = &mut self.output {
            output.stay();
        }
    }

    /// まだ渡していない演奏があれば、終わらせる。
    fn close_bridge(&mut self) -> bool {
        self.bridge.take().is_some_and(|bridge| {
            bridge.close();
            !bridge.is_over()
        })
    }

    fn record_failure(&mut self, reason: &str) {
        self.failures += 1;
        log::warn(&format!(
            "audio output failed ({}): {reason}",
            self.failures
        ));
        if self.failures >= MAX_FAILURES {
            self.wants_sound = false;
            self.close_bridge();
            set_status(Status::Error);
        } else {
            self.retry_at = Some(Instant::now() + RETRY_BASE_DELAY * self.failures);
        }
    }
}

/// 1 本のストリームについて、制御スレッドと音声コールバックが共有する値。
struct Shared {
    playing: AtomicBool,
    silent: AtomicBool,
    failed: AtomicBool,
    /// 曲と曲の間で、音が出ていない。
    is_quiet: AtomicBool,
    /// 演奏を次の出力先へ渡すので、音を絞る。
    leaving: AtomicBool,
    /// 絞りきった音が耳に届くまでの時間(ナノ秒)に 1 を足した値。まだなら 0。
    left_after: AtomicU64,
    /// ストリームを閉じた後に、鳴らしていた演奏が残る場所。
    left: Slot,
}

/// 音声コールバックが持つ演奏。ストリームが閉じると、制御スレッドへ返す。
struct Held {
    player: Option<Box<Player>>,
    shared: Arc<Shared>,
}

impl Drop for Held {
    fn drop(&mut self) {
        if let Some(player) = self.player.take() {
            self.shared.left.put(player);
        }
    }
}

struct Output {
    _stream: cpal::Stream,
    shared: Arc<Shared>,
    is_relaxed: bool,
    opened_at: Instant,
    left_at: Option<Instant>,
    stopped_at: Option<Instant>,
    silent_since: Option<Instant>,
}

impl Output {
    /// `bridge` があれば、その演奏の続きから鳴らす。
    fn open(
        bridge: Option<Arc<Bridge>>,
        is_relaxed: bool,
        is_gentle: bool,
    ) -> Result<Self, cpal::Error> {
        let device = cpal::default_host()
            .default_output_device()
            .ok_or_else(|| cpal::Error::new(ErrorKind::DeviceNotAvailable))?;
        let sample_rate = device.default_output_config()?.sample_rate();
        let config = StreamConfig {
            channels: CHANNELS as u16,
            sample_rate,
            buffer_size: if is_relaxed {
                BufferSize::Fixed(RELAXED_FRAMES)
            } else {
                BufferSize::Default
            },
        };

        let shared = Arc::new(Shared {
            playing: AtomicBool::new(true),
            silent: AtomicBool::new(false),
            failed: AtomicBool::new(false),
            is_quiet: AtomicBool::new(false),
            leaving: AtomicBool::new(false),
            left_after: AtomicU64::new(0),
            left: Slot::new(),
        });
        let for_errors = Arc::clone(&shared);
        // 音の細かさが変わる時は、続きを作れないので、頭から始める。
        let bridge = bridge.and_then(|bridge| {
            let fits = bridge.sample_rate == sample_rate;
            if !fits {
                bridge.close();
            }
            fits.then_some(bridge)
        });
        let mut held = Held {
            player: bridge.is_none().then(|| {
                let mut player = Box::new(Player::new(sample_rate));
                if is_gentle {
                    player.engine.enter_gently();
                }
                player
            }),
            shared: Arc::clone(&shared),
        };
        let mut gain = if bridge.is_some() { 0.0 } else { 1.0 };
        let gain_step = 1.0 / (REJOIN_SECONDS * sample_rate as f32);
        let mut patience = (TIMING_WAIT_SECONDS * sample_rate as f32) as usize;
        let (mut steady_calls, mut last_latency) = (0, 0);
        let mut has_left = false;
        SAMPLE_RATE.store(sample_rate, Ordering::Relaxed);

        let stream = device.build_output_stream(
            config,
            move |output: &mut [f32], info| {
                let started = Instant::now();
                // 構造体ごと持たないと、閉じた時に演奏が返らない。
                let held = &mut held;
                let timestamp = info.timestamp();
                let playback = timestamp.playback.as_nanos() as u64;
                let frames = output.len() / CHANNELS;
                if held.player.is_none() {
                    // cpal は、分からない間は、遅れのない時刻を返す。分かった直後も、しばらく動く。
                    let now = timestamp.callback.as_nanos() as u64;
                    let latency = playback.saturating_sub(now);
                    let is_steady = latency > 0 && latency.abs_diff(last_latency) < STEADY_NANOS;
                    steady_calls = if is_steady { steady_calls + 1 } else { 0 };
                    last_latency = latency;
                    patience = patience.saturating_sub(frames);
                    if steady_calls >= STEADY_CALLS || patience == 0 {
                        held.player = bridge.as_ref().and_then(|bridge| bridge.ask(playback));
                    }
                }
                let player = match &mut held.player {
                    Some(player) if !player.is_ahead_of(playback) => player,
                    _ => {
                        output.fill(0.0);
                        return;
                    }
                };
                let engine = &mut player.engine;
                engine.set_playing(held.shared.playing.load(Ordering::Relaxed));
                // 耳に届くのはバッファより後なので、進める前の位置を見せる。
                BAR_POSITION.store(engine.bar_position().to_bits(), Ordering::Relaxed);
                SONG_STEP.store(engine.song_step(), Ordering::Relaxed);
                STEPS_PER_SECOND.store(engine.steps_per_second().to_bits(), Ordering::Relaxed);
                player.mark_call(timestamp.callback.as_nanos() as u64);
                player.render(output, playback);
                let is_leaving = held.shared.leaving.load(Ordering::Relaxed);
                if gain < 1.0 || is_leaving {
                    let step = if is_leaving { -gain_step } else { gain_step };
                    for frame in output.chunks_mut(CHANNELS) {
                        gain = (gain + step).clamp(0.0, 1.0);
                        frame.iter_mut().for_each(|sample| *sample *= gain);
                    }
                }
                if is_leaving && gain == 0.0 && !has_left {
                    has_left = true;
                    let length = frames as u64 * 1_000_000_000 / u64::from(sample_rate);
                    let latency = playback.saturating_sub(timestamp.callback.as_nanos() as u64);
                    held.shared.left_after.store(
                        latency.min(LONGEST_DRAIN_NANOS) + length + 1,
                        Ordering::Relaxed,
                    );
                } else if !is_leaving {
                    has_left = false;
                }
                let available = frames as u64 * 1_000_000 / u64::from(sample_rate);
                let busy = started.elapsed().as_micros() as u64;
                BUSY_MICROS.fetch_add(busy, Ordering::Relaxed);
                AVAILABLE_MICROS.fetch_add(available, Ordering::Relaxed);
                let load = busy * 100 / available.max(1);
                PEAK_LOAD.fetch_max(load as u32, Ordering::Relaxed);
                let is_silent = player.engine.is_silent();
                held.shared.silent.store(is_silent, Ordering::Relaxed);
                let is_quiet = player.engine.is_between_songs();
                held.shared.is_quiet.store(is_quiet, Ordering::Relaxed);
            },
            // Xrun は音声コールバックの中から届くので、ここでも atomic しか使わない。
            move |error: cpal::Error| match error.kind() {
                ErrorKind::Xrun => {
                    XRUNS.fetch_add(1, Ordering::Relaxed);
                }
                // どちらも音は鳴り続けているので、開き直さない。
                ErrorKind::RealtimeDenied | ErrorKind::DeviceChanged => {}
                _ => for_errors.failed.store(true, Ordering::Relaxed),
            },
            None,
        )?;
        stream.play()?;
        Ok(Self {
            _stream: stream,
            shared,
            is_relaxed,
            opened_at: Instant::now(),
            left_at: None,
            stopped_at: None,
            silent_since: None,
        })
    }

    fn set_playing(&mut self, playing: bool) {
        self.shared.playing.store(playing, Ordering::Relaxed);
        self.stopped_at = (!playing).then(Instant::now);
        self.silent_since = None;
    }

    /// 絞った音が端末から出切って、閉じても音が切れない状態になったか。
    fn has_left(&mut self) -> bool {
        let after = self.shared.left_after.load(Ordering::Relaxed);
        after > 0
            && self.left_at.get_or_insert_with(Instant::now).elapsed()
                >= Duration::from_nanos(after)
    }

    /// 絞るのをやめて、音を戻す。
    fn stay(&mut self) {
        self.shared.leaving.store(false, Ordering::Relaxed);
        self.shared.left_after.store(0, Ordering::Relaxed);
        self.left_at = None;
    }

    /// 停止の余韻が出切って、閉じても音が切れない状態になったか。
    fn has_finished(&mut self) -> bool {
        if self.shared.failed.load(Ordering::Relaxed)
            || self
                .stopped_at
                .is_some_and(|at| at.elapsed() > CLOSE_TIMEOUT)
        {
            return true;
        }
        if !self.shared.silent.load(Ordering::Relaxed) {
            return false;
        }
        self.silent_since.get_or_insert_with(Instant::now).elapsed() > DRAIN_TIME
    }
}

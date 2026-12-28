//! 演奏の本体。出力先が切れても捨てずに、開き直すまでの間も続きを作る。

use crate::output::{
    CAST_SAMPLES, CONTROLS, IS_CASTING, IS_MUTED, IS_RECORDING, NOTES, SAMPLES, SENDS_NOTES,
    SHOWS_NOTES, SHOW_NOTES,
};
use engine_core::{bar_message, Engine, PlaybackClock, RELEASE_ALL};
use std::ptr;
use std::sync::atomic::{AtomicBool, AtomicPtr, AtomicU64, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant};

pub const CHANNELS: usize = 2;
const NANOS_PER_SECOND: u64 = 1_000_000_000;
/// 出力先がない間に、先の音を作っておく長さ。次の出力先の遅れより少し長い程度にする。
const LEAD_NANOS: u64 = 30_000_000;
/// 受け渡しの間に過ぎる分として、余分に作っておく長さ。余れば、受け取った側が待つ。
const HANDOVER_NANOS: u64 = 80_000_000;
/// 端末の音を消す、戻す時に、雑音にならないようにかける長さ(秒)。
const MUTE_SECONDS: f32 = 0.05;
const BRIDGE_FRAMES: usize = 256;
const BRIDGE_INTERVAL: Duration = Duration::from_millis(3);
/// 続きの時刻がこれより先なら、時計が信用できないとみなして待たない。
const LONGEST_WAIT_NANOS: u64 = 2 * NANOS_PER_SECOND;
/// 時刻のぶれとみなす幅。
const TOLERANCE_NANOS: u64 = 10_000_000;

pub struct Player {
    pub engine: Engine,
    clock: PlaybackClock,
    pub sample_rate: u32,
    did_show: bool,
    is_first: bool,
    /// 端末から出す音の大きさ。消す時と戻す時に、なめらかに動く。
    level: f32,
    /// 作り終えた音の終わりが、耳に届く時刻。
    end_nanos: u64,
    /// 出力先がなくなっても時刻が分かるように、最後に音を求められた時を覚えておく。
    called_at: (Instant, u64),
}

impl Player {
    pub fn new(sample_rate: u32) -> Self {
        Self {
            engine: Engine::new(sample_rate as f32),
            clock: PlaybackClock::new(sample_rate),
            sample_rate,
            did_show: false,
            is_first: true,
            level: if IS_MUTED.load(Ordering::Relaxed) {
                0.0
            } else {
                1.0
            },
            end_nanos: 0,
            called_at: (Instant::now(), 0),
        }
    }

    /// `playback` は、先頭が耳に届く時刻。音声コールバックからも呼ばれる。
    pub fn render(&mut self, output: &mut [f32], playback: u64) {
        let bar_position = self.engine.bar_position();
        self.engine.render(output, CHANNELS, &CONTROLS);
        let frames = output.len() / CHANNELS;
        self.clock.begin(playback, frames);
        let start = self.clock.time_of(0);
        self.end_nanos = start + frames as u64 * NANOS_PER_SECOND / u64::from(self.sample_rate);
        let shows = SHOWS_NOTES.load(Ordering::Relaxed);
        if shows && !self.did_show {
            // ショーを開く前から伸びている和音も、絵に出す。
            for message in self.engine.held_pad() {
                SHOW_NOTES.push(start, message);
            }
        }
        if shows {
            // 録画を小節に合わせるために、耳に届く時刻の付いた位置も渡す。
            SHOW_NOTES.push(start, bar_message(bar_position));
        }
        self.did_show = shows;
        for (queue, is_used) in [(&NOTES, &SENDS_NOTES), (&SHOW_NOTES, &SHOWS_NOTES)] {
            if !is_used.load(Ordering::Relaxed) {
                continue;
            }
            if self.is_first {
                // 前の演奏が途中で終わっていたら、その音が残っている。
                queue.push(start, RELEASE_ALL);
            }
            for event in self.engine.notes() {
                queue.push(self.clock.time_of(event.frame), event.message);
            }
        }
        if IS_RECORDING.load(Ordering::Relaxed) {
            SAMPLES.push(start, self.sample_rate, output);
        }
        if IS_CASTING.load(Ordering::Relaxed) {
            CAST_SAMPLES.push(start, self.sample_rate, output);
        }
        self.mute(output);
        self.is_first = false;
    }

    /// 録音や Cast に渡した後の、端末から出る音だけを小さくする。
    fn mute(&mut self, output: &mut [f32]) {
        let target = if IS_MUTED.load(Ordering::Relaxed) {
            0.0
        } else {
            1.0
        };
        if self.level == 1.0 && target == 1.0 {
            return;
        }
        let step = 1.0 / (MUTE_SECONDS * self.sample_rate as f32);
        for frame in output.chunks_mut(CHANNELS) {
            self.level += (target - self.level).clamp(-step, step);
            frame.iter_mut().for_each(|sample| *sample *= self.level);
        }
    }

    pub fn mark_call(&mut self, now: u64) {
        self.called_at = (Instant::now(), now);
    }

    /// `playback` に届く音を、もう作り終えているか。
    pub fn is_ahead_of(&self, playback: u64) -> bool {
        let ahead = self.end_nanos.saturating_sub(playback);
        (TOLERANCE_NANOS..LONGEST_WAIT_NANOS).contains(&ahead)
    }

    /// 出力先がない間、耳に届くはずだった時刻に合わせて続きを作る。
    fn catch_up(&mut self) {
        let (at, nanos) = self.called_at;
        let now = nanos + at.elapsed().as_nanos() as u64;
        self.extend_to(now + LEAD_NANOS);
    }

    fn extend_to(&mut self, nanos: u64) {
        let mut block = [0.0; BRIDGE_FRAMES * CHANNELS];
        while self.end_nanos < nanos {
            self.render(&mut block, self.end_nanos);
        }
    }
}

/// 演奏を、ロックなしで別のスレッドへ渡す場所。
pub struct Slot(AtomicPtr<Player>);

impl Slot {
    pub const fn new() -> Self {
        Self(AtomicPtr::new(ptr::null_mut()))
    }

    pub fn put(&self, player: Box<Player>) {
        let old = self.0.swap(Box::into_raw(player), Ordering::AcqRel);
        drop(into_box(old));
    }

    pub fn take(&self) -> Option<Box<Player>> {
        into_box(self.0.swap(ptr::null_mut(), Ordering::AcqRel))
    }
}

impl Drop for Slot {
    fn drop(&mut self) {
        drop(self.take());
    }
}

fn into_box(player: *mut Player) -> Option<Box<Player>> {
    // SAFETY: 入っているのは `put` が `Box` から作ったものだけで、`swap` で 1 度しか取り出せない。
    (!player.is_null()).then(|| unsafe { Box::from_raw(player) })
}

/// 出力先がない間の演奏と、次の出力先とのつなぎ目。
pub struct Bridge {
    pub sample_rate: u32,
    slot: Slot,
    is_wanted: AtomicBool,
    /// 次の出力先で、最初に鳴らす音が耳に届く時刻。
    wanted_nanos: AtomicU64,
    is_closed: AtomicBool,
    is_over: AtomicBool,
}

impl Bridge {
    /// `player` の続きを、別のスレッドで作り始める。
    pub fn start(player: Box<Player>) -> Arc<Self> {
        let bridge = Self::waiting(player.sample_rate);
        bridge.carry(player);
        bridge
    }

    /// 次の出力先を先に開いておくための、まだ演奏のないつなぎ目。後で [`Self::carry`] を呼ぶ。
    pub fn waiting(sample_rate: u32) -> Arc<Self> {
        Arc::new(Self {
            sample_rate,
            slot: Slot::new(),
            is_wanted: AtomicBool::new(false),
            wanted_nanos: AtomicU64::new(0),
            is_closed: AtomicBool::new(false),
            is_over: AtomicBool::new(false),
        })
    }

    pub fn carry(self: &Arc<Self>, mut player: Box<Player>) {
        let shared = Arc::clone(self);
        thread::spawn(move || {
            while !shared.is_closed.load(Ordering::Relaxed) {
                player.catch_up();
                if shared.is_wanted.load(Ordering::Relaxed) {
                    // 次の出力先の遅れが大きい時は、そこに届く分まで作ってから渡す。
                    let wanted = shared.wanted_nanos.load(Ordering::Relaxed);
                    let limit = player.end_nanos + LONGEST_WAIT_NANOS;
                    player.extend_to((wanted + HANDOVER_NANOS).min(limit));
                    shared.is_over.store(true, Ordering::Relaxed);
                    shared.slot.put(player);
                    return;
                }
                thread::sleep(BRIDGE_INTERVAL);
            }
        });
    }

    /// 演奏を引き取る。まだ渡されていなければ頼んでおく。音声コールバックから呼ぶ。
    pub fn ask(&self, playback: u64) -> Option<Box<Player>> {
        self.wanted_nanos.store(playback, Ordering::Relaxed);
        self.is_wanted.store(true, Ordering::Relaxed);
        self.slot.take()
    }

    /// 次の出力先の準備ができて、演奏を待っているか。
    pub fn is_wanted(&self) -> bool {
        self.is_wanted.load(Ordering::Relaxed)
    }

    pub fn is_over(&self) -> bool {
        self.is_over.load(Ordering::Relaxed)
    }

    pub fn close(&self) {
        self.is_closed.store(true, Ordering::Relaxed);
    }
}

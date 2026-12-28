//! マイクの入力。値だけを外へ出す。
//!
//! 開くには RECORD_AUDIO の許可が要る。ストリームは専用のスレッドが所有する。

use crate::log;
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{BufferSize, DeviceId, ErrorKind, HostId, StreamConfig};
use engine_core::Listener;
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU32, Ordering};
use std::sync::mpsc::{channel, Receiver, RecvTimeoutError, Sender};
use std::sync::{Arc, OnceLock};
use std::thread;
use std::time::Duration;

/// 切れたマイクを開き直す間隔。
const RETRY_INTERVAL: Duration = Duration::from_millis(500);
/// 続けて失敗した時に、ログを埋めないようにする。
const LOGGED_FAILURES: u32 = 3;

static LEVEL: AtomicU32 = AtomicU32::new(f32::NAN.to_bits());
static TONE: AtomicU32 = AtomicU32::new(f32::NAN.to_bits());

/// 使うマイクの番号。0 なら Android に任せる。
static MICROPHONE: AtomicI32 = AtomicI32::new(0);

/// 聞いている途中なら、専用のスレッドが次に起きた時に開き直す。
pub fn use_microphone(id: i32) {
    MICROPHONE.store(id, Ordering::Relaxed);
}

pub fn listen(listens: bool) {
    static COMMANDS: OnceLock<Sender<bool>> = OnceLock::new();
    let commands = COMMANDS.get_or_init(|| {
        let (sender, receiver) = channel();
        thread::spawn(move || run(&receiver));
        sender
    });
    if commands.send(listens).is_err() {
        log::warn("the microphone thread is gone");
    }
}

/// 大きさと明るさ。聞いていない間は NaN。
pub fn heard() -> [f32; 2] {
    [&LEVEL, &TONE].map(|value| f32::from_bits(value.load(Ordering::Relaxed)))
}

struct Input {
    _stream: cpal::Stream,
    failed: Arc<AtomicBool>,
    microphone: i32,
}

fn run(commands: &Receiver<bool>) {
    let mut listens = false;
    let mut input: Option<Input> = None;
    let mut failures = 0;
    loop {
        let command = if listens {
            commands.recv_timeout(RETRY_INTERVAL)
        } else {
            commands.recv().map_err(|_| RecvTimeoutError::Disconnected)
        };
        match command {
            Ok(wanted) => listens = wanted,
            Err(RecvTimeoutError::Timeout) => {}
            Err(RecvTimeoutError::Disconnected) => return,
        }
        let is_broken = |input: &Input| {
            input.failed.load(Ordering::Relaxed)
                || input.microphone != MICROPHONE.load(Ordering::Relaxed)
        };
        if !listens || input.as_ref().is_some_and(is_broken) {
            input = None;
            forget();
        }
        if listens && input.is_none() {
            match open() {
                Ok(opened) => {
                    input = Some(opened);
                    failures = 0;
                }
                Err(error) => {
                    failures += 1;
                    if failures <= LOGGED_FAILURES {
                        log::warn(&format!("microphone: {error}"));
                    }
                }
            }
        }
    }
}

fn forget() {
    for value in [&LEVEL, &TONE] {
        value.store(f32::NAN.to_bits(), Ordering::Relaxed);
    }
}

fn open() -> Result<Input, cpal::Error> {
    let microphone = MICROPHONE.load(Ordering::Relaxed);
    let host = cpal::default_host();
    // 選んだマイクが外れた直後は見つからないので、その間は Android に任せる。
    let chosen = (microphone != 0)
        .then(|| DeviceId::new(HostId::AAudio, microphone.to_string()))
        .and_then(|id| host.device_by_id(&id));
    let device = chosen
        .or_else(|| host.default_input_device())
        .ok_or_else(|| cpal::Error::new(ErrorKind::DeviceNotAvailable))?;
    let sample_rate = device.default_input_config()?.sample_rate();
    let config = StreamConfig {
        channels: 1,
        sample_rate,
        buffer_size: BufferSize::Default,
    };
    let failed = Arc::new(AtomicBool::new(false));
    let for_errors = Arc::clone(&failed);
    let mut listener = Listener::new(sample_rate as f32);
    let stream = device.build_input_stream(
        config,
        move |samples: &[f32], _| {
            listener.hear(samples);
            crate::output::CONTROLS.voice.push(samples, sample_rate);
            LEVEL.store(listener.level().to_bits(), Ordering::Relaxed);
            TONE.store(listener.tone().to_bits(), Ordering::Relaxed);
        },
        move |error: cpal::Error| match error.kind() {
            ErrorKind::Xrun | ErrorKind::RealtimeDenied | ErrorKind::DeviceChanged => {}
            _ => for_errors.store(true, Ordering::Relaxed),
        },
        None,
    )?;
    stream.play()?;
    Ok(Input {
        _stream: stream,
        failed,
        microphone,
    })
}

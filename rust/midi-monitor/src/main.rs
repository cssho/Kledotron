//! KLEDOTRON が送る MIDI を PC で受けて、音と数値で確かめる。
//!
//! `cargo run --release -p midi-monitor -- [入力の名前の一部] [--seconds 秒] [--mute] [--quiet] [--steps 1秒のステップ数]`
//!
//! 名前を省くと、使える入力の一覧を出す。`--steps` を付けると、アルペジオの出だしが
//! 16 分音符のマス目からどれだけずれたかを調べる(テンポ × 4 ÷ 60)。

mod report;

use midir::{MidiInput, MidiOutput, MidiOutputConnection};
use report::Report;
use std::error::Error;
use std::sync::mpsc::{channel, RecvTimeoutError};
use std::time::{Duration, Instant};

/// Windows に入っている簡易シンセの名前。
const SYNTH: &str = "Microsoft GS Wavetable Synth";
/// パートごとの音色(General MIDI の番号)。シンセのパッドと、撥弦の音。
const PROGRAMS: [(u8, u8); 2] = [(0, 89), (1, 81)];

struct Options {
    port: Option<String>,
    seconds: Option<f64>,
    steps_per_second: Option<f64>,
    is_mute: bool,
    is_quiet: bool,
}

fn options() -> Result<Options, Box<dyn Error>> {
    let mut options = Options {
        port: None,
        seconds: None,
        steps_per_second: None,
        is_mute: false,
        is_quiet: false,
    };
    let mut args = std::env::args().skip(1);
    while let Some(arg) = args.next() {
        let mut number = || -> Result<f64, Box<dyn Error>> {
            Ok(args.next().ok_or("数がありません")?.parse()?)
        };
        match arg.as_str() {
            "--seconds" => options.seconds = Some(number()?),
            "--steps" => options.steps_per_second = Some(number()?),
            "--mute" => options.is_mute = true,
            "--quiet" => options.is_quiet = true,
            _ => options.port = Some(arg),
        }
    }
    Ok(options)
}

fn main() -> Result<(), Box<dyn Error>> {
    let options = options()?;
    let input = MidiInput::new("KLEDOTRON monitor")?;
    let ports = input.ports();
    let named = ports
        .iter()
        .filter_map(|p| Some((p, input.port_name(p).ok()?)));
    let Some(wanted) = &options.port else {
        println!("使える MIDI 入力:");
        named.for_each(|(_, name)| println!("  {name}"));
        return Ok(());
    };
    let mut matching = named.filter(|(_, name)| name.contains(wanted.as_str()));
    let (port, name) = matching.next().ok_or("その名前の入力はありません")?;

    let mut synth = if options.is_mute { None } else { open_synth() };
    let (sender, receiver) = channel();
    let connection = input.connect(
        port,
        "monitor",
        move |micros, message, _| {
            let _ = sender.send((micros, message.to_vec()));
        },
        (),
    )?;
    println!("「{name}」を受けています。Ctrl+C か、--seconds の時間で終わります。");

    let end = options
        .seconds
        .map(|s| Instant::now() + Duration::from_secs_f64(s));
    let mut report = Report::default();
    loop {
        let left = end.map_or(Duration::from_secs(1), |e| {
            e.saturating_duration_since(Instant::now())
        });
        match receiver.recv_timeout(left) {
            Ok((micros, message)) => {
                if let Some(synth) = &mut synth {
                    let _ = synth.send(&message);
                }
                let line = report.add(micros, &message);
                if !options.is_quiet {
                    println!("{line}");
                }
            }
            Err(RecvTimeoutError::Disconnected) => break,
            Err(RecvTimeoutError::Timeout) if end.is_some() => break,
            Err(RecvTimeoutError::Timeout) => {}
        }
        if end.is_some_and(|e| Instant::now() >= e) {
            break;
        }
    }
    connection.close();
    if let Some(synth) = &mut synth {
        for channel in 0..16 {
            let _ = synth.send(&[0xB0 | channel, 123, 0]);
        }
    }
    println!("{}", report.summary(options.steps_per_second));
    Ok(())
}

/// 簡易シンセがなければ、音を出さずに続ける。
fn open_synth() -> Option<MidiOutputConnection> {
    let output = MidiOutput::new("KLEDOTRON monitor").ok()?;
    let ports = output.ports();
    let port = ports
        .iter()
        .find(|p| output.port_name(p).is_ok_and(|n| n.contains(SYNTH)))?;
    let mut synth = output.connect(port, "synth").ok()?;
    for (channel, program) in PROGRAMS {
        synth.send(&[0xC0 | channel, program]).ok()?;
    }
    Some(synth)
}

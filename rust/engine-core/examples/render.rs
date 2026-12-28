//! パッチを PC で鳴らして、音量のそろい方を数値で比べる。
//!
//! `cargo run --release -p engine-core --example render -- <パッチの JSON>... [--raw <出力先>]`
//! `--raw` を付けると、最後のパッチを 48 kHz、32 bit 浮動小数、ステレオで書き出す。
//! パッチのサンプルは、環境変数 `SAMPLES` のフォルダ(`app/src/main/assets/samples` など)の WAV から読む。

use engine_core::{Controls, Destination, Engine, Patch};
use std::time::Instant;

const RATE: usize = 48_000;
const SECONDS: usize = 60;
/// `Destination` の番号の順に並べた、パッチの中での名前。
const DESTINATIONS: [&str; Destination::ALL.len()] = [
    "pad_pitch",
    "pad_volume",
    "pad_brightness",
    "pad_density",
    "pad_send",
    "arp_pitch",
    "arp_volume",
    "arp_brightness",
    "arp_density",
    "arp_send",
    "drum_volume",
    "drum_brightness",
    "drum_density",
    "drum_send",
    "tempo",
    "reverb_depth",
    "bass_volume",
    "bass_brightness",
    "bass_density",
    "bass_wobble",
    "bass_send",
    "sample_volume",
    "sample_brightness",
    "sample_density",
    "drive",
    "crush",
    "chorus",
    "phaser",
    "gate",
    "delay_feedback",
];

/// マクロを端まで回した状態にする。
fn turn_macro(controls: &Controls, json: &serde_json::Value, source: &str, position: f32) {
    controls.matrix.set_contribution(0, position);
    for item in json["connections"].as_array().into_iter().flatten() {
        if item["source"] == source {
            let name = item["destination"].as_str().unwrap_or_default();
            let index = DESTINATIONS.iter().position(|d| *d == name);
            let destination = index.and_then(Destination::from_index);
            controls.matrix.set_amount(
                0,
                destination.expect("a known destination"),
                item["amount"].as_f64().unwrap_or(0.0) as f32,
            );
        }
    }
}

/// 環境変数で指したフォルダの音を、全部読む。
fn load_samples(controls: &Controls) {
    let Some(folder) = std::env::var_os("SAMPLES") else {
        return;
    };
    for file in std::fs::read_dir(folder).expect("a folder").flatten() {
        let path = file.path();
        if path.extension().is_some_and(|e| e == "wav") {
            let bytes = std::fs::read(&path).expect("a readable sample");
            // 頭の 44 バイトは、形式を書いた部分。どれも 16 ビット、モノラル。
            let rate = u32::from_le_bytes([bytes[24], bytes[25], bytes[26], bytes[27]]);
            let samples: Vec<f32> = bytes[44..]
                .as_chunks::<2>()
                .0
                .iter()
                .map(|b| f32::from(i16::from_le_bytes(*b)) / 32_767.0)
                .collect();
            let name = path.file_stem().unwrap_or_default().to_string_lossy();
            controls.samples.load(&name, &samples, rate);
        }
    }
}

fn render(patch: &Patch, controls: &Controls) -> (Vec<f32>, f32) {
    load_samples(controls);
    controls.set_patch(patch);
    let mut engine = Engine::new(RATE as f32);
    engine.set_playing(true);
    let mut out = vec![0.0; RATE * SECONDS * 2];
    let start = Instant::now();
    for block in out.chunks_mut(192 * 2) {
        engine.render(block, 2, controls);
    }
    let load = start.elapsed().as_secs_f32() / SECONDS as f32 * 100.0;
    (out, load)
}

fn db(samples: impl Iterator<Item = f32> + Clone) -> f32 {
    let count = samples.clone().count().max(1);
    10.0 * (samples.map(|s| s * s).sum::<f32>() / count as f32 + 1e-12).log10()
}

/// 小さい端末のスピーカーで聞こえる、およそ 300 Hz より上だけを残す。
fn small_speaker(samples: &[f32]) -> Vec<f32> {
    let mut low = [0.0_f32; 4];
    samples
        .chunks(2)
        .map(|f| {
            (0..2).fold((f[0] + f[1]) * 0.5, |s, i| {
                low[i] += (s - low[i]) * 0.0385;
                s - low[i]
            })
        })
        .collect()
}

/// 音の明るさの目安。およそ 3 kHz より上だけを残す。
fn treble(samples: &[f32]) -> Vec<f32> {
    let mut low = 0.0_f32;
    samples
        .chunks(2)
        .map(|f| {
            let s = (f[0] + f[1]) * 0.5;
            low += (s - low) * 0.325;
            s - low
        })
        .collect()
}

fn report(name: &str, patch: &Patch, controls: &Controls) -> Vec<f32> {
    let (out, load) = render(patch, controls);
    let body = &out[RATE * 2 * 4..];
    let peak = body.iter().fold(0.0_f32, |m, s| m.max(s.abs()));
    let windows: Vec<f32> = body.chunks(RATE).map(|w| db(w.iter().copied())).collect();
    let quietest = windows.iter().copied().fold(f32::MAX, f32::min);
    let (left, right) = (
        db(body.iter().step_by(2).copied()),
        db(body.iter().skip(1).step_by(2).copied()),
    );
    println!(
        "{name:<22} rms {:6.1}  speaker {:6.1}  treble {:6.1}  peak {peak:.2}  quietest {quietest:6.1}  L-R {:4.1}  load {load:.1}%",
        db(body.iter().copied()),
        db(small_speaker(body).into_iter()),
        db(treble(body).into_iter()),
        left - right,
    );
    out
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let raw = args.iter().position(|a| a == "--raw");
    let (paths, raw) = args.split_at(raw.unwrap_or(args.len()));
    let mut last = Vec::new();
    for path in paths {
        let text = std::fs::read_to_string(path).expect("the patch file should be readable");
        let json: serde_json::Value = serde_json::from_str(&text).expect("valid JSON");
        let patch = Patch::from_json(&json["sound"].to_string()).expect("a valid sound");
        println!("{path}");
        last = report("  all", &patch, &Controls::new());
        // ブロックごとの大きさ。
        for (name, keep) in [
            ("  pad", 0),
            ("  arpeggio", 1),
            ("  drums", 2),
            ("  bass", 3),
        ] {
            let mut solo = patch;
            for (i, level) in [
                &mut solo.pad_sound.level,
                &mut solo.arp_sound.level,
                &mut solo.drum_sound.level,
                &mut solo.bass_sound.level,
            ]
            .into_iter()
            .enumerate()
            {
                if i != keep {
                    *level = 0.0;
                }
            }
            report(name, &solo, &Controls::new());
        }
        for source in ["macro_1", "macro_2", "macro_3"] {
            for position in [-1.0, 1.0] {
                let controls = Controls::new();
                turn_macro(&controls, &json, source, position);
                report(&format!("  {source} {position:+}"), &patch, &controls);
            }
        }
    }
    if let Some(path) = raw.get(1) {
        let bytes: Vec<u8> = last.iter().flat_map(|s| s.to_le_bytes()).collect();
        std::fs::write(path, bytes).expect("the output should be writable");
    }
}

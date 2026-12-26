//! パッチを PC で鳴らして、音量のそろい方を数値で比べる。
//!
//! `cargo run --release -p engine-core --example render -- <パッチの JSON>... [--raw <出力先>]`
//! `--raw` を付けると、最後のパッチを 48 kHz、32 bit 浮動小数、ステレオで書き出す。

use engine_core::{Controls, Engine, Patch};
use std::time::Instant;

const RATE: usize = 48_000;
const SECONDS: usize = 60;

fn render(patch: &Patch) -> (Vec<f32>, f32) {
    let controls = Controls::new();
    controls.set_patch(patch);
    let mut engine = Engine::new(RATE as f32);
    engine.set_playing(true);
    let mut out = vec![0.0; RATE * SECONDS * 2];
    let start = Instant::now();
    for block in out.chunks_mut(192 * 2) {
        engine.render(block, 2, &controls);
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

fn report(name: &str, patch: &Patch) -> Vec<f32> {
    let (out, load) = render(patch);
    let body = &out[RATE * 2 * 4..];
    let peak = body.iter().fold(0.0_f32, |m, s| m.max(s.abs()));
    let windows: Vec<f32> = body.chunks(RATE).map(|w| db(w.iter().copied())).collect();
    let quietest = windows.iter().copied().fold(f32::MAX, f32::min);
    let (left, right) = (
        db(body.iter().step_by(2).copied()),
        db(body.iter().skip(1).step_by(2).copied()),
    );
    println!(
        "{name:<22} rms {:6.1}  speaker {:6.1}  peak {peak:.2}  quietest {quietest:6.1}  L-R {:4.1}  load {load:.1}%",
        db(body.iter().copied()),
        db(small_speaker(body).into_iter()),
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
        last = report("  all", &patch);
        // ブロックごとの大きさ。
        for (name, keep) in [("  pad", 0), ("  arpeggio", 1), ("  drums", 2)] {
            let mut solo = patch;
            for (i, level) in [
                &mut solo.pad_sound.level,
                &mut solo.arp_sound.level,
                &mut solo.drum_sound.level,
            ]
            .into_iter()
            .enumerate()
            {
                if i != keep {
                    *level = 0.0;
                }
            }
            report(name, &solo);
        }
    }
    if let Some(path) = raw.get(1) {
        let bytes: Vec<u8> = last.iter().flat_map(|s| s.to_le_bytes()).collect();
        std::fs::write(path, bytes).expect("the output should be writable");
    }
}

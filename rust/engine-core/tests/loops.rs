//! くり返す録音の、終わりと頭が同じ音になること。

use engine_core::{Controls, Destination, Engine, Patch};
use std::f32::consts::TAU;

const RATE: usize = 48_000;
const BLOCK: usize = 192;
const START: usize = 128;
const LENGTH: usize = 128;

struct Take {
    /// 曲の頭からの、それぞれのステップの始まりのフレーム。
    steps: Vec<usize>,
    sound: Vec<f32>,
    /// 鳴ったステップと、音のメッセージ。
    notes: Vec<(usize, [u8; 3])>,
}

fn preset(name: &str) -> Patch {
    let path = format!(
        "{}/../../app/src/main/assets/presets/{name}.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let json: serde_json::Value =
        serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap();
    Patch::from_json(&json["sound"].to_string()).unwrap()
}

/// すべての送り先を、録音の頭と終わりで値が違う 1 つのソースで動かす。
fn play(name: &str, loops: bool, kept: u32) -> Take {
    let controls = Controls::new();
    controls.set_patch(&preset(name));
    for destination in Destination::ALL {
        if destination != Destination::Tempo {
            controls.matrix.set_amount(0, destination, 0.9);
        }
    }
    if loops {
        controls.set_loop(START as u32, LENGTH as u32, kept);
    }
    let mut engine = Engine::new(RATE as f32);
    engine.set_playing(true);
    let mut take = Take {
        steps: vec![0],
        sound: Vec::new(),
        notes: Vec::new(),
    };
    while take.steps.len() <= START + LENGTH + 16 {
        let step = engine.song_step() as f32;
        // 頭では低く、終わりでは高い。
        let value = (step - START as f32) / LENGTH as f32 * 1.4 - 0.7;
        controls.matrix.set_contribution(0, value.clamp(-0.9, 0.9));
        let mut block = [0.0; BLOCK * 2];
        engine.render(&mut block, 2, &controls);
        let now = engine.song_step() as usize;
        if now >= take.steps.len() {
            take.steps.push(take.sound.len());
        }
        take.notes
            .extend(engine.notes().iter().map(|n| (now, n.message)));
        take.sound
            .extend(block.chunks(2).map(|f| (f[0] + f[1]) * 0.5));
    }
    take
}

/// `from` から 1 小節で鳴り始めた音。
fn bar(take: &Take, from: usize) -> Vec<(usize, [u8; 3])> {
    let notes = take
        .notes
        .iter()
        .filter(|(_, m)| m[0] & 0xF0 == 0x90 && m[2] > 0);
    notes
        .filter(|(step, _)| (from..from + 16).contains(step))
        .map(|(step, message)| (step - from, *message))
        .collect()
}

/// 1 拍の、高さごとの強さ(dB)。
fn color(take: &Take, step: usize) -> Vec<f32> {
    let sound = &take.sound[take.steps[step]..take.steps[step + 4]];
    (0..24)
        .map(|band| {
            let hz = 60.0 * 2.0_f32.powf(band as f32 / 3.0);
            let turn = TAU * hz / RATE as f32;
            // 1/20 秒ごとの強さを平均し、位相の違いは比べない。
            let power: f32 = sound
                .as_chunks::<{ RATE / 20 }>()
                .0
                .iter()
                .map(|part| {
                    let (mut re, mut im) = (0.0, 0.0);
                    for (i, s) in part.iter().enumerate() {
                        let window = 0.5 - 0.5 * (TAU * i as f32 / part.len() as f32).cos();
                        re += s * window * (turn * i as f32).cos();
                        im += s * window * (turn * i as f32).sin();
                    }
                    re * re + im * im
                })
                .sum();
            10.0 * (power + 1e-3).log10()
        })
        .collect()
}

/// 頭の直前の 1 拍と、終わりの 1 拍の違い(dB)。
fn mismatch(take: &Take) -> f32 {
    let (before, end) = (color(take, START - 4), color(take, START + LENGTH - 4));
    before
        .iter()
        .zip(&end)
        .map(|(a, b)| (a - b).abs())
        .sum::<f32>()
        / before.len() as f32
}

#[test]
fn the_last_bar_repeats_the_bar_before_the_beginning() {
    for name in ["neon", "circuit", "crown", "street", "march"] {
        let take = play(name, true, 0);
        let (before, end) = (bar(&take, START - 16), bar(&take, START + LENGTH - 16));
        // 最後の 1 拍は、効きがなくなっているので完全に同じになる。
        let last = |notes: &[(usize, [u8; 3])]| -> Vec<_> {
            notes
                .iter()
                .filter(|(step, _)| *step >= 12)
                .copied()
                .collect()
        };
        assert_eq!(last(&before), last(&end), "{name}");
    }
}

#[test]
fn the_end_sounds_like_the_beginning() {
    for name in ["neon", "circuit", "crown", "street", "march"] {
        let (plain, joined) = (
            mismatch(&play(name, false, 0)),
            mismatch(&play(name, true, 0)),
        );
        println!("{name}: {plain:.1} dB -> {joined:.1} dB");
        assert!(joined < plain * 0.5, "{name}: {plain} dB -> {joined} dB");
    }
}

#[test]
fn kept_sources_and_the_middle_are_not_faded() {
    let (plain, joined) = (play("neon", false, 0), play("neon", true, 1));
    // つまみだけなら、終わりの乱数をそろえるまでは同じ音になる。
    let until = plain.steps[START + LENGTH - 17];
    assert!(plain.sound[..until] == joined.sound[..until]);
}

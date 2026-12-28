//! 同梱するプリセットが、すべて読めて曲として鳴ること。

use engine_core::{Controls, Engine, Patch};
use std::path::Path;

fn presets() -> Vec<(String, Patch)> {
    let folder = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../app/src/main/assets/presets");
    std::fs::read_dir(folder)
        .unwrap()
        .map(|entry| {
            let path = entry.unwrap().path();
            let name = path.file_name().unwrap().to_string_lossy().into_owned();
            let text = std::fs::read_to_string(path).unwrap();
            let json: serde_json::Value = serde_json::from_str(&text).unwrap();
            let patch = Patch::from_json(&json["sound"].to_string());
            (
                name.clone(),
                patch.unwrap_or_else(|e| panic!("{name}: {e}")),
            )
        })
        .collect()
}

#[test]
fn every_preset_plays_without_gaps_or_clipping() {
    for (name, patch) in presets() {
        let controls = Controls::new();
        controls.set_patch(&patch);
        let mut engine = Engine::new(48_000.0);
        engine.set_playing(true);
        let mut out = vec![0.0; 48_000 * 2 * 40];
        engine.render(&mut out, 2, &controls);
        let peak = out.iter().fold(0.0_f32, |m, s| m.max(s.abs()));
        assert!((0.2..0.99).contains(&peak), "{name}: peak {peak}");
        for (i, window) in out.chunks(48_000).enumerate().skip(4) {
            let rms = (window.iter().map(|s| s * s).sum::<f32>() / window.len() as f32).sqrt();
            assert!(rms > 0.005, "{name}: rms {rms} at {} s", i as f32 / 2.0);
        }
    }
}

/// パッドの和音が変わる拍と、鳴っている音の種類(0 が C)。
fn pad_chords(name: &str, beats: usize) -> Vec<(usize, Vec<u8>)> {
    let (_, patch) = presets().into_iter().find(|(n, _)| n == name).unwrap();
    let controls = Controls::new();
    controls.set_patch(&patch);
    let mut engine = Engine::new(48_000.0);
    engine.set_playing(true);
    let beat = f64::from(48_000.0 * 60.0 / patch.tempo);
    let mut held = Vec::<u8>::new();
    let mut chords: Vec<(usize, Vec<u8>)> = Vec::new();
    let mut frame = 0;
    let mut out = [0.0; 128];
    while (frame as f64) < beat * beats as f64 - 256.0 {
        engine.render(&mut out, 1, &controls);
        let mut changed = false;
        for event in engine.notes() {
            let [status, note, _] = event.message;
            match status {
                0x90 => held.push(note),
                0x80 => held.retain(|n| *n != note),
                _ => continue,
            }
            changed = true;
        }
        if changed {
            let mut classes: Vec<u8> = held.iter().map(|n| n % 12).collect();
            classes.sort_unstable();
            classes.dedup();
            chords.push(((frame as f64 / beat).round() as usize, classes));
        }
        frame += out.len();
    }
    chords
}

#[test]
fn the_progression_songs_change_chords_on_the_written_beats() {
    // B♭maj7、A7、Dm7、Cm7、F7
    let window = [
        (0, vec![2, 5, 9, 10]),
        (2, vec![1, 4, 7, 9]),
        (4, vec![0, 2, 5, 9]),
        (6, vec![0, 3, 7, 10]),
        (7, vec![0, 3, 5, 9]),
        (8, vec![2, 5, 9, 10]),
    ];
    assert_eq!(pad_chords("window.json", 9), window);
    // D、A、Bm、F#m、G、D、G、A
    let march = [
        (0, vec![2, 6, 9]),
        (2, vec![1, 4, 9]),
        (4, vec![2, 6, 11]),
        (6, vec![1, 6, 9]),
        (8, vec![2, 7, 11]),
        (10, vec![2, 6, 9]),
        (12, vec![2, 7, 11]),
        (14, vec![1, 4, 9]),
    ];
    assert_eq!(pad_chords("march.json", 16), march);
}

#[test]
fn a_stab_strikes_three_chord_tones_at_once() {
    let json = r#"{"root":"A","mode":"aeolian","chords":[{"degree":1,"tones":3,"bars":1}],
        "patterns":{"arp":". . 0* ."},"arp":{"register":60}}"#;
    let controls = Controls::new();
    controls.set_patch(&Patch::from_json(json).unwrap());
    let mut engine = Engine::new(48_000.0);
    engine.set_playing(true);
    let mut struck = Vec::<Vec<u8>>::new();
    let mut held = 0_i32;
    let mut out = [0.0; 128];
    for _ in 0..1500 {
        engine.render(&mut out, 1, &controls);
        // アルペジオは 2 番目のチャンネル。
        let mut now: Vec<u8> = Vec::new();
        for event in engine.notes() {
            match event.message {
                [0x91, note, _] => now.push(note % 12),
                [0x81, ..] => held -= 1,
                _ => {}
            }
        }
        held += now.len() as i32;
        assert!((0..=3).contains(&held), "{held} notes held");
        if !now.is_empty() {
            now.sort_unstable();
            struck.push(now);
        }
    }
    assert!(struck.len() > 4);
    // A、C、E
    assert!(struck.iter().all(|notes| *notes == [0, 4, 9]), "{struck:?}");
}

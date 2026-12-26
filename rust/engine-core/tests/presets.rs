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

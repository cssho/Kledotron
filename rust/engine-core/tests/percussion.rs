use engine_core::{Controls, Engine, Patch};

const RATE: usize = 48_000;

/// 120 BPM で 1 小節(2 秒)。
fn play(patterns: &str, more: &str) -> (Vec<f32>, Vec<(usize, u8)>) {
    let json = format!(
        r#"{{"tempo": 120, "patterns": {{{patterns}}}, "pad": {{"level": 0}},
            "drums": {{"reverb": 0, "level": 1}}{more}}}"#
    );
    let controls = Controls::new();
    controls.set_patch(&Patch::from_json(&json).unwrap());
    let mut engine = Engine::new(RATE as f32);
    engine.set_playing(true);
    let mut output = vec![0.0; RATE * 19 / 10];
    let mut hits = Vec::new();
    for (i, block) in output.chunks_mut(256).enumerate() {
        engine.render(block, 1, &controls);
        let drums = engine.notes().iter().filter(|e| e.message[0] == 0x99);
        hits.extend(drums.map(|e| (i * 256 + e.frame as usize, e.message[1])));
    }
    (output, hits)
}

fn loudness(samples: &[f32]) -> f32 {
    (samples.iter().map(|s| s * s).sum::<f32>() / samples.len() as f32).sqrt()
}

#[test]
fn each_new_drum_sounds_and_sends_its_note() {
    for (name, note) in [("clap", 39), ("open_hat", 46), ("cowbell", 56)] {
        let (output, hits) = play(&format!(r#""{name}": "X...............""#), "");
        assert_eq!(hits, [(0, note)], "{name}");
        assert!(loudness(&output[..RATE / 20]) > 0.01, "{name}");
        assert!(loudness(&output[RATE * 3 / 2..]) < 0.001, "{name}");
        assert!(output.iter().all(|s| s.is_finite() && s.abs() <= 1.0));
    }
}

#[test]
fn a_closed_hat_stops_the_open_one() {
    // 閉じる音は 0.125 秒後。その後の 0.2〜0.3 秒を比べる。
    let tail = |patterns| loudness(&play(patterns, "").0[RATE / 5..RATE * 3 / 10]);
    let open = tail(r#""open_hat": "X...............""#);
    let closed = tail(r#""open_hat": "X...............", "hat": ".o..............""#);
    assert!(closed < open * 0.3, "{closed} {open}");
}

#[test]
fn swing_moves_only_the_offbeats() {
    let (_, hits) = play(r#""hat": "XXXX............""#, r#", "swing": 0.25"#);
    let frames: Vec<_> = hits.iter().map(|(frame, _)| *frame).collect();
    // 1 ステップは 6000 フレーム。
    assert_eq!(frames, [0, 7500, 12_000, 19_500]);
}

#[test]
fn metal_hats_and_ringing_snares_change_the_sound_within_range() {
    let patterns = r#""hat": "X.X.X.X.", "snare": "....X...""#;
    let play = |drums: &str| {
        let json = format!(
            r#"{{"patterns": {{{patterns}}}, "pad": {{"level": 0}}, "drums": {{{drums}}}}}"#
        );
        let controls = Controls::new();
        controls.set_patch(&Patch::from_json(&json).unwrap());
        let mut engine = Engine::new(RATE as f32);
        engine.set_playing(true);
        let mut output = vec![0.0; RATE];
        for block in output.chunks_mut(256) {
            engine.render(block, 1, &controls);
        }
        output
    };
    let plain = play("");
    for drums in [r#""hat_metal": 1"#, r#""snare_ring": 1"#] {
        let changed = play(drums);
        assert!(changed.iter().all(|s| s.is_finite() && s.abs() <= 1.0));
        let difference: Vec<f32> = plain.iter().zip(&changed).map(|(a, b)| a - b).collect();
        assert!(loudness(&difference) > 0.003, "{drums}");
    }
}

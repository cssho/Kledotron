use engine_core::{Controls, Destination, Engine, Part, Patch};

const RATE: usize = 48_000;

fn sound(bass: &str, settings: &str) -> String {
    format!(
        r#"{{"tempo": 120, "root": "A", "mode": "aeolian",
            "chords": [{{"degree": 1, "tones": 3, "bars": 1}}, {{"degree": 4, "tones": 3, "bars": 1}}],
            "patterns": {{"arp": ".", "bass": "{bass}"}},
            "pad": {{"level": 0}}, "bass": {{{settings}}}}}"#
    )
}

/// 音と、鳴らしたベースの MIDI ノート番号。1 小節は 2 秒。
fn play(json: &str, seconds: f32, controls: &Controls) -> (Vec<f32>, Vec<u8>) {
    controls.set_patch(&Patch::from_json(json).unwrap());
    let mut engine = Engine::new(RATE as f32);
    engine.set_playing(true);
    let mut notes = Vec::new();
    let mut output = vec![0.0; (seconds * RATE as f32) as usize];
    for block in output.chunks_mut(256) {
        engine.render(block, 1, controls);
        let bass = engine.notes().iter().filter(|e| e.message[0] == 0x92);
        notes.extend(bass.map(|e| e.message[1]));
    }
    (output, notes)
}

fn peak(samples: &[f32]) -> f32 {
    samples.iter().fold(0.0, |most, s| most.max(s.abs()))
}

fn pitch(samples: &[f32]) -> f32 {
    let rising = samples.windows(2).filter(|w| w[0] < 0.0 && w[1] >= 0.0);
    rising.count() as f32 * RATE as f32 / samples.len() as f32
}

#[test]
fn the_bass_follows_the_chord_root() {
    let json = sound("0 . . . 4 . . . 4b . . . 7 . . .", r#""register": 28"#);
    let (_, notes) = play(&json, 3.9, &Controls::new());
    // A から、5 度、半音下げた 5 度、1 オクターブ上。次の小節は D から。
    assert_eq!(notes, [33, 40, 39, 45, 38, 45, 44, 50]);
}

#[test]
fn a_held_note_lasts_until_the_rest() {
    let json = sound(
        "0 - - - . . . . . . . . . . . .",
        r#""sub": 1, "sustain": 0.8"#,
    );
    let (output, _) = play(&json, 1.9, &Controls::new());
    assert!(peak(&output[RATE * 4 / 10..RATE / 2]) > 0.1);
    assert!(peak(&output[RATE..RATE * 3 / 2]) < 0.001);
}

#[test]
fn a_slide_reaches_the_next_pitch_without_a_new_attack() {
    let settings = r#""sub": 1, "sustain": 1, "glide": 0.1, "register": 33"#;
    let json = sound("0 - - - ~7 - - - - - - - - - - -", settings);
    let (output, _) = play(&json, 1.9, &Controls::new());
    let at = |from: f32, to: f32| {
        pitch(&output[(from * RATE as f32) as usize..(to * RATE as f32) as usize])
    };
    assert!((at(0.1, 0.5) - 55.0).abs() < 4.0);
    assert!((at(1.0, 1.8) - 110.0).abs() < 4.0);
}

#[test]
fn drive_and_wobble_stay_in_range() {
    let settings = r#""drive": 1, "wobble": 1, "wobble_steps": 2, "damping": 0.3, "detune": 0.6, "level": 1, "growl": 1, "vowel": 1"#;
    let controls = Controls::new();
    controls.matrix.set_contribution(0, 1.0);
    controls
        .matrix
        .set_amount(0, Destination::BassBrightness, 1.0);
    let (output, _) = play(&sound("0 - ~3 - 0 . 0 0", settings), 4.0, &controls);
    assert!(output.iter().all(|s| s.is_finite() && s.abs() <= 1.0));
    assert!(peak(&output) > 0.2);
}

#[test]
fn soloing_the_bass_silences_the_rest() {
    let controls = Controls::new();
    controls.set_solo(Some(Part::Arp));
    let (output, _) = play(&sound("0 - - -", ""), 1.0, &controls);
    assert!(peak(&output) < 0.001);
}

#[test]
fn broken_steps_are_rejected() {
    for bass in ["x", "~", "15", "-1", "0 b"] {
        assert!(Patch::from_json(&sound(bass, "")).is_err(), "{bass}");
    }
}

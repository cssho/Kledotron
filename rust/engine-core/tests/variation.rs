//! 時間変化。長く流しても壊れず、録画の間は変わらないこと。

use engine_core::{Controls, Engine, Patch};

const RATE: usize = 48_000;
const BLOCK: usize = 480;

fn preset(name: &str, variation: &str) -> Patch {
    let path = format!(
        "{}/../../app/src/main/assets/presets/{name}.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let mut json: serde_json::Value =
        serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap();
    json["sound"]["variation"] = variation.into();
    Patch::from_json(&json["sound"].to_string()).unwrap()
}

/// 鳴り始めた音(ステップ、メッセージ)と、ブロックごとの様子。
struct Take {
    notes: Vec<(u32, [u8; 3])>,
    levels: Vec<(u32, f32)>,
    /// 伸びているパッドの和音。
    held: Vec<(u32, Vec<u8>)>,
}

/// `at` の 20 ステップ前に頼まれた録画を、1 回分はさむ。
fn play(patch: &Patch, steps: u32, recording: Option<(u32, u32)>) -> Take {
    let controls = Controls::new();
    controls.set_patch(patch);
    let mut engine = Engine::new(RATE as f32);
    engine.set_playing(true);
    let mut take = Take {
        notes: Vec::new(),
        levels: Vec::new(),
        held: Vec::new(),
    };
    while engine.song_step() < steps {
        if let Some((start, length)) = recording {
            let step = engine.song_step();
            if (start - 20..start + length).contains(&step) {
                controls.set_loop(start, length, 0);
            } else {
                controls.set_loop(0, 0, 0);
            }
        }
        let mut block = [0.0; BLOCK];
        engine.render(&mut block, 1, &controls);
        assert!(block.iter().all(|s| s.is_finite() && s.abs() <= 1.0));
        let step = engine.song_step();
        let power = block.iter().map(|s| s * s).sum::<f32>() / BLOCK as f32;
        take.levels.push((step, power));
        take.held
            .push((step, engine.held_pad().map(|m| m[1]).collect()));
        let on = engine.notes().iter().map(|n| n.message);
        let on = on.filter(|m| m[0] & 0xF0 == 0x90 && m[2] > 0);
        take.notes.extend(on.map(|m| (step, m)));
    }
    take
}

fn bar(take: &Take, from: u32) -> Vec<(u32, [u8; 3])> {
    let notes = take.notes.iter();
    notes
        .filter(|(step, _)| (from..from + 16).contains(step))
        .map(|(step, message)| (step - from, *message))
        .collect()
}

fn lap_level(take: &Take, lap: u32) -> f32 {
    let inside = |step: &u32| (lap * 128 + 32..(lap + 1) * 128).contains(step);
    let levels = take.levels.iter().filter(|(step, _)| inside(step));
    let (sum, count) = levels.fold((0.0, 0), |(s, n), (_, l)| (s + l, n + 1));
    10.0 * (sum / count as f32).log10()
}

#[test]
fn off_is_the_song_as_written_and_the_first_lap_never_changes() {
    let off = play(&preset("neon", "off"), 256, None);
    let wide = play(&preset("neon", "wide"), 256, None);
    let first = |take: &Take| -> Vec<_> {
        let notes = take.notes.iter().filter(|(step, _)| *step < 128);
        notes.copied().collect()
    };
    assert_eq!(first(&off), first(&wide));
    assert_ne!(off.notes, wide.notes);
}

#[test]
fn every_song_keeps_sounding_while_it_changes() {
    // 盛り上がりと、引く楽器が違う静かな所の、全部を通る。
    std::thread::scope(|scope| {
        for name in [
            "neon", "dawn", "circuit", "drift", "crown", "outage", "street", "window", "march",
            "roar", "garden", "shore", "sunny", "alley", "ballroom",
        ] {
            scope.spawn(move || {
                let take = play(&preset(name, "wide"), 128 * 13, None);
                let written = lap_level(&take, 0);
                let levels: Vec<f32> = (0..13).map(|lap| lap_level(&take, lap) - written).collect();
                println!("{name}: {levels:.1?}");
                assert!(
                    levels.iter().all(|l| (-7.0..4.0).contains(l)),
                    "{name}: {levels:?}"
                );
            });
        }
    });
}

#[test]
fn a_recording_in_the_middle_is_the_song_as_written() {
    // 静かな所と、キーが移っている所の途中で録り始める。
    for (name, lap) in [("neon", 4), ("garden", 8), ("window", 24), ("roar", 12)] {
        let start = lap * 128;
        let take = play(&preset(name, "wide"), start + 160, Some((start, 128)));
        // 頭の前の 1 小節は、前半で元に戻す。後半は、終わりの小節と同じになる。
        let half = |from| -> Vec<_> {
            let notes = bar(&take, from).into_iter();
            notes.filter(|(step, _)| *step >= 8).collect()
        };
        let (before, end) = (half(start - 16), half(start + 112));
        assert!(!end.is_empty());
        assert_eq!(before, end, "{name}");

        let chord = |take: &Take, at: u32| {
            let mut held = take.held.iter();
            held.find(|(step, _)| *step == at).unwrap().1.clone()
        };
        let off = play(&preset(name, "off"), 32, None);
        assert_eq!(chord(&take, start + 2), chord(&off, 2), "{name}");
    }
}

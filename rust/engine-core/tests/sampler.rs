use engine_core::{Controls, Destination, Engine, Part, Patch};

const RATE: f32 = 48_000.0;
/// 1 拍は 24000 フレーム。サンプル以外は鳴らない。
const QUIET: &str = r#"{"tempo":120,"patterns":{"arp":". . . .","sample_1":"PATTERN"},"pad":{"level":0},
    "effects":{"reverb_level":0},"samples":[SAMPLES]}"#;

fn patch(samples: &str, pattern: &str) -> Patch {
    let json = QUIET.replace("SAMPLES", samples);
    Patch::from_json(&json.replace("PATTERN", pattern)).unwrap()
}

/// 440 Hz のサイン波。
fn tone(seconds: f32, rate: f32) -> Vec<f32> {
    (0..(seconds * rate) as usize)
        .map(|i| (i as f32 * 440.0 / rate * std::f32::consts::TAU).sin() * 0.5)
        .collect()
}

fn render(controls: &Controls, seconds: f32, mut each: impl FnMut(usize)) -> Vec<f32> {
    let mut engine = Engine::new(RATE);
    engine.set_playing(true);
    let mut out = vec![0.0; (seconds * RATE) as usize * 2];
    for (block, chunk) in out.chunks_mut(192 * 2).enumerate() {
        each(block);
        engine.render(chunk, 2, controls);
    }
    out.chunks(2).map(|f| f[0]).collect()
}

fn peak(samples: &[f32]) -> f32 {
    samples.iter().fold(0.0, |m, s| m.max(s.abs()))
}

fn largest_step(samples: &[f32]) -> f32 {
    samples
        .windows(2)
        .fold(0.0, |m, w| m.max((w[1] - w[0]).abs()))
}

fn crossings(samples: &[f32]) -> usize {
    samples
        .windows(2)
        .filter(|w| w[0] <= 0.0 && w[1] > 0.0)
        .count()
}

#[test]
fn a_sample_sounds_only_on_its_steps() {
    let controls = Controls::new();
    controls.samples.load("a", &tone(0.1, RATE), 48_000);
    controls.set_patch(&patch(r#"{"name":"a"}"#, "....x..........."));
    let out = render(&controls, 2.0, |_| {});
    assert_eq!(peak(&out[..23_000]), 0.0);
    assert!(peak(&out[24_000..28_800]) > 0.1);
    assert!(peak(&out[34_000..90_000]) < 1e-4);
}

#[test]
fn the_pitch_follows_the_source_rate_and_the_setting() {
    for (rate, pitch, expected) in [(48_000, 0, 440), (24_000, 0, 440), (48_000, 12, 880)] {
        let controls = Controls::new();
        controls.samples.load("a", &tone(3.0, rate as f32), rate);
        let json = format!(r#"{{"name":"a","sound":{{"pitch":{pitch}}}}}"#);
        controls.set_patch(&patch(&json, "x..............."));
        let out = render(&controls, 1.2, |_| {});
        let count = crossings(&out[4_800..52_800]);
        assert!(count.abs_diff(expected) <= 2, "{rate} {pitch}: {count}");
    }
}

#[test]
fn reverse_plays_the_end_first_and_the_range_is_respected() {
    // 前半は無音、後半だけ鳴る音。
    let mut half = vec![0.0; 12_000];
    half.extend(tone(0.25, RATE));
    let levels = |sound: &str| {
        let controls = Controls::new();
        controls.samples.load("a", &half, 48_000);
        let json = format!(r#"{{"name":"a","sound":{sound}}}"#);
        controls.set_patch(&patch(&json, "x..............."));
        let out = render(&controls, 0.6, |_| {});
        [
            peak(&out[500..11_000]) > 0.05,
            peak(&out[13_500..23_000]) > 0.05,
        ]
    };
    assert_eq!(levels("{}"), [false, true]);
    assert_eq!(levels(r#"{"reverse":1}"#), [true, false]);
    assert_eq!(levels(r#"{"end":0.5}"#), [false, false]);
    assert_eq!(levels(r#"{"start":0.5}"#), [true, false]);
}

#[test]
fn repeated_hits_switching_and_replacing_do_not_click() {
    let controls = Controls::new();
    controls.samples.load("a", &tone(2.0, RATE), 48_000);
    let first = patch(r#"{"name":"a"}"#, "xxxxxxxxxxxxxxxx");
    let second = patch(r#"{"name":"b"}"#, "x...");
    controls.set_patch(&first);
    let out = render(&controls, 6.0, |block| match block {
        500 => {
            controls.samples.load("b", &tone(1.0, RATE), 48_000);
            controls.set_patch(&second);
        }
        1000 => controls.set_patch(&first),
        _ => {}
    });
    assert!(peak(&out[60_000..]) > 0.1);
    // 440 Hz のままなら、隣との差は大きさの 6% ほど。
    let step = largest_step(&out);
    assert!(step < 0.08, "{step}");
}

#[test]
fn a_missing_sample_and_a_replaced_buffer_are_harmless() {
    let controls = Controls::new();
    controls.set_patch(&patch(r#"{"name":"gone"}"#, "x..."));
    let out = render(&controls, 3.0, |block| {
        // 鳴っている途中で、置き場を全部入れ替える。
        if block > 380 && block % 7 == 0 {
            controls
                .samples
                .load(&format!("n{block}"), &tone(0.5, RATE), 48_000);
        }
        if block == 280 {
            controls.samples.load("gone", &tone(2.0, RATE), 48_000);
        }
    });
    assert_eq!(peak(&out[..48_000]), 0.0);
    assert!(out.iter().all(|s| s.is_finite()) && peak(&out) > 0.1);
}

#[test]
fn soloing_another_part_mutes_samples() {
    let controls = Controls::new();
    controls.samples.load("a", &tone(1.0, RATE), 48_000);
    controls.set_patch(&patch(r#"{"name":"a"}"#, "x..."));
    controls.set_solo(Some(Part::Bass));
    assert_eq!(peak(&render(&controls, 1.0, |_| {})), 0.0);
    controls.set_solo(Some(Part::Samples));
    assert!(peak(&render(&controls, 1.0, |_| {})) > 0.1);
}

#[test]
fn a_loaded_sample_does_not_change_other_songs() {
    let json = r#"{"patterns":{"arp":"0 1 2 3","kick":"x..."}}"#;
    let (plain, loaded) = (Controls::new(), Controls::new());
    loaded.samples.load("a", &tone(1.0, RATE), 48_000);
    for controls in [&plain, &loaded] {
        controls.set_patch(&Patch::from_json(json).unwrap());
    }
    assert_eq!(render(&plain, 2.0, |_| {}), render(&loaded, 2.0, |_| {}));
}

/// 440 Hz の音が、コードごとにどの高さで鳴るか。
#[test]
fn singing_follows_the_chord() {
    let controls = Controls::new();
    controls.samples.load("a", &tone(4.0, RATE), 48_000);
    // C(C E G)と D(D F A)を 1 小節ずつ。A4 = 440 Hz に近いのは、G4 と A4。
    let json = r#"{"tempo":120,"root":"C","mode":"ionian","pad":{"level":0},"effects":{"reverb_level":0},
        "chords":[{"degree":1,"tones":3,"bars":1},{"degree":2,"tones":3,"bars":1}],
        "patterns":{"arp":". . . .","sample_1":"x..............."},
        "samples":[{"name":"a","mode":"sing","sound":{"root":69}}]}"#;
    controls.set_patch(&Patch::from_json(json).unwrap());
    let mut notes = Vec::new();
    let mut engine = Engine::new(RATE);
    engine.set_playing(true);
    let mut out = vec![0.0; RATE as usize * 4 * 2];
    for chunk in out.chunks_mut(192 * 2) {
        engine.render(chunk, 2, &controls);
        notes.extend(engine.notes().iter().map(|e| e.message));
    }
    let left: Vec<f32> = out.chunks(2).map(|f| f[0]).collect();
    let hertz = |from: usize| crossings(&left[from..from + 48_000]);
    assert!(hertz(20_000).abs_diff(392) <= 2, "{}", hertz(20_000));
    assert!(hertz(116_000).abs_diff(440) <= 2, "{}", hertz(116_000));
    let sung: Vec<_> = notes
        .iter()
        .filter(|m| m[0] == 0x93)
        .map(|m| m[1])
        .collect();
    assert_eq!(sung, [67, 69]);
}

#[test]
fn a_flowing_sound_never_stops_and_keeps_its_size() {
    let controls = Controls::new();
    // 雨のような雑音。
    let mut seed = 1_u32;
    let noise: Vec<f32> = (0..96_000)
        .map(|_| {
            seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
            (seed >> 8) as f32 / (1 << 24) as f32 - 0.5
        })
        .collect();
    controls.samples.load("a", &noise, 48_000);
    controls.set_patch(&patch(r#"{"name":"a","mode":"flow"}"#, "...."));
    let out = render(&controls, 12.0, |_| {});
    let sizes: Vec<f32> = out[48_000..]
        .chunks(9_600)
        .map(|part| (part.iter().map(|s| s * s).sum::<f32>() / part.len() as f32).sqrt())
        .collect();
    let (least, most) = sizes
        .iter()
        .fold((f32::MAX, 0.0_f32), |(a, b), s| (a.min(*s), b.max(*s)));
    assert!(least > 0.05 && most / least < 1.2, "{least} {most}");
}

#[test]
fn a_flowing_sound_ends_when_the_mode_changes() {
    let controls = Controls::new();
    controls.samples.load("a", &tone(4.0, RATE), 48_000);
    controls.set_patch(&patch(r#"{"name":"a","mode":"flow"}"#, "...."));
    let still = patch(r#"{"name":"a","mode":"hit"}"#, "....");
    let out = render(&controls, 4.0, |block| {
        if block == 250 {
            controls.edit_patch(&still);
        }
    });
    assert!(peak(&out[40_000..48_000]) > 0.1);
    assert!(peak(&out[96_000..]) < 1e-3);
    assert!(largest_step(&out) < 0.08);
}

#[test]
fn sensors_change_the_volume_and_how_often_it_sounds() {
    let hits = |density: f32| {
        let controls = Controls::new();
        controls.samples.load("a", &tone(0.03, RATE), 48_000);
        controls.set_patch(&patch(r#"{"name":"a"}"#, "x.x."));
        controls
            .matrix
            .set_amount(0, Destination::SampleDensity, 1.0);
        controls.matrix.set_contribution(0, density);
        let out = render(&controls, 16.0, |_| {});
        out.chunks(6_000).filter(|c| peak(c) > 0.02).count()
    };
    let (few, usual, many) = (hits(-1.0), hits(0.0), hits(1.0));
    assert!(few < 20 && usual == 64 && many > 76, "{few} {usual} {many}");

    let controls = Controls::new();
    controls.samples.load("a", &tone(1.0, RATE), 48_000);
    controls.set_patch(&patch(r#"{"name":"a"}"#, "x..."));
    controls
        .matrix
        .set_amount(0, Destination::SampleVolume, -1.0);
    controls.matrix.set_contribution(0, 1.0);
    assert!(peak(&render(&controls, 1.0, |_| {})) < 1e-3);
}

use engine_core::{Controls, Destination, Engine, Patch};
use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::Cell;

thread_local! {
    static ALLOCATIONS: Cell<usize> = const { Cell::new(0) };
}

struct CountingAllocator;

// SAFETY: 数えるだけで、実際の処理は System に任せる。
unsafe impl GlobalAlloc for CountingAllocator {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        ALLOCATIONS.with(|c| c.set(c.get() + 1));
        System.alloc(layout)
    }
    unsafe fn dealloc(&self, ptr: *mut u8, layout: Layout) {
        ALLOCATIONS.with(|c| c.set(c.get() + 1));
        System.dealloc(ptr, layout)
    }
}

#[global_allocator]
static ALLOCATOR: CountingAllocator = CountingAllocator;

const RATE: f32 = 48_000.0;

/// 全ブロックを鳴らす、にぎやかなパッチ。
const BUSY: &str = r#"{
    "tempo": 104,
    "chords": [{"degree":1,"tones":4,"bars":1},{"degree":6,"tones":5,"bars":1}],
    "patterns": {
        "arp": "0 1 2 3+ 4 3 2 1 0 . 1 3 5 4 3+ 2",
        "kick": "X...X...X...X...", "snare": "....X.......X..x", "hat": "o.x.o.x.o.x.o.xx",
        "sample_1": "x.x.", "sample_2": "..x"
    },
    "pad": {"attack": 0.1, "delay": 0.2}, "drums": {"delay": 0.2, "reverb": 0.4},
    "samples": [{"name": "hit", "mode": "sing"}, {"name": "hit", "mode": "flow", "sound": {"decay": 0.2, "reverse": 1}}],
    "effects": {"delay_feedback": 0.7, "reverb_seconds": 5}
}"#;
/// 雰囲気もテンポも大きく違うパッチ。
const CALM: &str = r#"{
    "tempo": 60, "root": "D", "mode": "lydian",
    "chords": [{"degree":2,"tones":3,"bars":2}],
    "patterns": {"arp": "0 . . . . . 2+ . . . . . 1 . . ."},
    "pad": {"soft": 1, "register": 62}, "arp": {"soft": 1, "decay": 2, "sub": 0.5},
    "effects": {"delay_steps": 6, "reverb_seconds": 9}
}"#;

fn controls(json: &str) -> Controls {
    let controls = Controls::new();
    controls.set_patch(&Patch::from_json(json).unwrap());
    controls
}

fn playing_engine(rate: f32) -> Engine {
    let mut engine = Engine::new(rate);
    engine.set_playing(true);
    engine
}

fn peak(samples: &[f32]) -> f32 {
    samples.iter().fold(0.0, |m, s| m.max(s.abs()))
}

fn slope(samples: &[f32]) -> f32 {
    samples
        .windows(2)
        .fold(0.0, |m, w| m.max((w[1] - w[0]).abs()))
}

/// 全送り先へ、時間とともに端から端まで飛ぶ変調をかけ、パッチと声部も変えながら鳴らす。
fn render_with_jumps(
    engine: &mut Engine,
    controls: &Controls,
    patches: &[Patch; 2],
    out: &mut [f32],
) {
    for (index, destination) in Destination::ALL.into_iter().enumerate() {
        controls.matrix.set_amount(index, destination, 1.0);
    }
    for (block, chunk) in out.chunks_mut(960 * 2).enumerate() {
        for index in 0..Destination::ALL.len() {
            let high = (block / (index + 3)) % 2 == 0;
            controls
                .matrix
                .set_contribution(index, if high { 1.0 } else { -1.0 });
        }
        if block % 70 == 0 {
            let patch = &patches[block / 70 % 2];
            // 曲の切り替えと、曲の途中での書き換えを交互に試す。
            if block / 140 % 2 == 0 {
                controls.set_patch(patch);
            } else {
                controls.edit_patch(patch);
            }
        }
        controls.set_pad_voices(&[1.0, 0.8, 0.6, 0.4, 0.3, 0.2, 0.1, 0.1][..block / 50 % 8]);
        engine.render(chunk, 2, controls);
    }
}

fn both_patches() -> [Patch; 2] {
    [BUSY, CALM].map(|json| Patch::from_json(json).unwrap())
}

#[test]
fn extreme_modulation_never_clips_or_breaks() {
    for rate in [44_100.0, 48_000.0] {
        let mut out = vec![0.0; rate as usize * 2 * 60];
        let (mut engine, controls) = (playing_engine(rate), Controls::new());
        render_with_jumps(&mut engine, &controls, &both_patches(), &mut out);
        assert!(out.iter().all(|s| s.is_finite()));
        let peak = peak(&out);
        assert!((0.3..0.99).contains(&peak), "peak {peak}");
    }
}

/// `from` から `to` へ変えた時の跳びが、どちらかのまま鳴らし続けた時の波形の傾きを超えないこと。
fn assert_no_click(name: &str, from: impl Fn(&Controls), to: impl Fn(&Controls)) {
    let render = |first: &dyn Fn(&Controls), second: &dyn Fn(&Controls)| {
        let (mut engine, controls) = (playing_engine(RATE), controls(BUSY));
        let mut out = vec![0.0; 48_000 * 8];
        let (before, after) = out.split_at_mut(48_000 * 3 + 3000);
        first(&controls);
        engine.render(before, 1, &controls);
        second(&controls);
        engine.render(after, 1, &controls);
        slope(&out)
    };
    let usual = render(&from, &from).max(render(&to, &to));
    let changed = render(&from, &to);
    assert!(changed <= usual * 1.2, "{name}: {changed} > {usual}");
}

#[test]
fn sudden_modulation_changes_do_not_click() {
    std::thread::scope(|scope| {
        for destination in Destination::ALL {
            scope.spawn(move || {
                let set = |value: f32| {
                    move |controls: &Controls| {
                        controls.matrix.set_amount(0, destination, 1.0);
                        controls.matrix.set_contribution(0, value);
                    }
                };
                for (from, to) in [(-1.0, 1.0), (1.0, -1.0), (0.0, 1.0), (0.0, -1.0)] {
                    let name = format!("{destination:?} {from}->{to}");
                    assert_no_click(&name, set(from), set(to));
                }
            });
        }
    });
}

#[test]
fn switching_patches_does_not_click() {
    let set = |json: &'static str| {
        move |controls: &Controls| controls.set_patch(&Patch::from_json(json).unwrap())
    };
    assert_no_click("busy to calm", set(BUSY), set(CALM));
    assert_no_click("calm to busy", set(CALM), set(BUSY));
}

#[test]
fn nothing_depends_on_buffer_size() {
    let controls = controls(BUSY);
    for (index, destination) in Destination::ALL.into_iter().enumerate() {
        let amount = if index % 2 == 0 { 0.4 } else { -0.4 };
        controls.matrix.set_contribution(index, 0.6);
        controls.matrix.set_amount(index, destination, amount);
    }
    let render = |sizes: &[usize]| {
        let mut engine = playing_engine(RATE);
        let mut out = vec![0.0; 48_000 * 2 * 6];
        let mut rest = out.as_mut_slice();
        for size in sizes.iter().cycle() {
            if rest.is_empty() {
                break;
            }
            let (head, tail) = rest.split_at_mut((size * 2).min(rest.len()));
            engine.render(head, 2, &controls);
            rest = tail;
        }
        out
    };
    assert!(render(&[1024]) == render(&[1, 96, 192, 441, 7]));
}

/// 密度を変えても、発音は必ず 16 分音符の頭にそろう。
#[test]
fn notes_start_on_the_grid() {
    let dry = r#"{
        "tempo": 100, "patterns": {"arp": "0 . . . 1 . . . 2 . . . 1 . . ."},
        "pad": {"level": 0}, "drums": {"level": 0},
        "arp": {"decay": 0.03, "delay": 0, "reverb": 0}
    }"#;
    for density in [-0.5, 0.0, 0.5] {
        let controls = controls(dry);
        controls.matrix.set_contribution(0, density);
        controls.matrix.set_amount(0, Destination::ArpDensity, 1.0);
        let mut out = vec![0.0; 48_000 * 60];
        playing_engine(RATE).render(&mut out, 1, &controls);
        // 1 ステップは 7200 フレーム。次の音の前には、ほぼ消えている。
        let sounding = |s: &[f32]| peak(s) > 0.02;
        let mut notes = 0;
        for step in out.as_chunks::<7200>().0 {
            assert!(!sounding(&step[6000..]), "a note started late");
            notes += usize::from(sounding(&step[..2000]));
        }
        let expected = if density < 0.0 {
            20..95
        } else if density > 0.0 {
            200..300
        } else {
            100..101
        };
        assert!(
            expected.contains(&notes),
            "density {density}: {notes} notes"
        );
    }
}

#[test]
fn left_and_right_differ_but_stay_balanced() {
    let mut out = vec![0.0; 48_000 * 2 * 20];
    playing_engine(RATE).render(&mut out, 2, &controls(BUSY));
    assert!(out.chunks(2).any(|f| (f[0] - f[1]).abs() > 0.05));
    let power = |side: usize| out.iter().skip(side).step_by(2).map(|s| s * s).sum::<f32>();
    let db = 10.0 * (power(0) / power(1)).log10();
    assert!(db.abs() < 1.5, "{db} dB");
}

/// 発音の直前、直後、音の途中など、どの時点で止めても、残響ごと自然に消えること。
#[test]
fn stop_fades_out_smoothly_at_any_moment() {
    let controls = controls(BUSY);
    for stop_at in (96_000..144_000).step_by(1997) {
        let mut engine = playing_engine(RATE);
        let mut before = vec![0.0; stop_at];
        engine.render(&mut before, 1, &controls);
        engine.set_playing(false);
        let mut after = vec![0.0; 24_000];
        engine.render(&mut after, 1, &controls);

        let usual = slope(&before[24_000..]);
        assert!((after[0] - before[stop_at - 1]).abs() <= usual);
        assert!(slope(&after) <= usual);
        // すぐには消えず、0.3 秒後には完全な無音になる。
        assert!(peak(&after[4_800..5_760]) > 0.0);
        assert!(peak(&after[12_000..]) < 0.15);
        assert!(after[14_410..].iter().all(|s| *s == 0.0));
        assert!(engine.is_silent());
    }
}

#[test]
fn restarting_during_the_fade_brings_the_sound_back() {
    let controls = controls(BUSY);
    let mut engine = playing_engine(RATE);
    let mut out = vec![0.0; 24_000];
    engine.render(&mut out, 1, &controls);
    engine.set_playing(false);
    engine.render(&mut out[..4_800], 1, &controls);
    assert!(!engine.is_silent());
    engine.set_playing(true);
    engine.render(&mut out, 1, &controls);
    assert!(peak(&out) > 0.2);
}

#[test]
fn a_gentle_start_waits_then_plays_the_song_from_its_head() {
    let controls = controls(BUSY);
    let second = RATE as usize;
    let (mut plain, mut gentle) = (vec![0.0; second * 6], vec![0.0; second * 7]);
    playing_engine(RATE).render(&mut plain, 1, &controls);
    let mut engine = playing_engine(RATE);
    engine.enter_gently();
    engine.render(&mut gentle, 1, &controls);

    assert_eq!(peak(&gentle[..second]), 0.0);
    // 待った後は、同じ曲が頭から、小さい音で始まる。
    let (head, soft) = (&plain[..second / 2], &gentle[second..second * 3 / 2]);
    assert!(peak(soft) > 0.0);
    assert!(peak(soft) < peak(head) * 0.2);
    // 大きくなった後は、ふつうに始めた時と同じ音になる。
    let (full, risen) = (&plain[second * 3..], &gentle[second * 4..]);
    assert!(full.iter().zip(risen).all(|(a, b)| (a - b).abs() < 1e-3));
}

#[test]
fn stopping_during_the_gentle_wait_cancels_it() {
    let controls = controls(BUSY);
    let mut engine = playing_engine(RATE);
    let mut out = vec![0.0; 4_800];
    engine.enter_gently();
    engine.render(&mut out, 1, &controls);
    engine.set_playing(false);
    engine.render(&mut out, 1, &controls);
    assert!(engine.is_silent());
    engine.set_playing(true);
    engine.render(&mut out, 1, &controls);
    assert!(peak(&out) > 0.05);
}

#[test]
fn render_does_not_touch_the_allocator() {
    let (mut engine, controls, patches) = (playing_engine(RATE), Controls::new(), both_patches());
    controls.samples.load("hit", &[0.3; 20_000], 44_100);
    let mut out = vec![0.0_f32; 1920 * 500];
    let before = ALLOCATIONS.with(Cell::get);
    render_with_jumps(&mut engine, &controls, &patches, &mut out);
    assert_eq!(ALLOCATIONS.with(Cell::get), before);
}

#[test]
fn bar_position_follows_the_steps_and_restarts_with_a_patch() {
    let controls = controls(BUSY);
    let mut engine = playing_engine(RATE);
    let mut out = [0.0; 128];
    let per_frame = 104.0 * 4.0 / 60.0 / RATE;
    let mut last = engine.bar_position();
    assert_eq!(last, 0.0);
    let mut run = |engine: &mut Engine, blocks: usize, per_frame: f32| {
        let mut restarts = 0;
        for _ in 0..blocks {
            engine.render(&mut out, 2, &controls);
            let now = engine.bar_position();
            assert!((0.0..16.0).contains(&now), "{now}");
            let moved = (now - last).rem_euclid(16.0);
            if (moved - 64.0 * per_frame).abs() > 0.02 {
                restarts += 1;
            }
            last = now;
        }
        restarts
    };
    assert_eq!(run(&mut engine, 6000, per_frame), 0);
    // 切り替えは拍の頭で 1 回だけ。その前後は、それぞれのテンポで進む。
    controls.set_patch(&Patch::from_json(CALM).unwrap());
    let calm = 60.0 * 4.0 / 60.0 / RATE;
    assert!(run(&mut engine, 1000, per_frame) <= 1);
    assert_eq!(run(&mut engine, 3000, calm), 0);
}

/// 1 秒ずつ `seconds` 回鳴らす。`change` は各回の前に呼ぶ。
fn render_seconds(
    controls: &Controls,
    seconds: usize,
    mut change: impl FnMut(usize, &Engine),
) -> Vec<f32> {
    let mut engine = playing_engine(RATE);
    let mut out = Vec::new();
    for second in 0..seconds {
        change(second, &engine);
        let mut block = vec![0.0; RATE as usize * 2];
        for part in block.chunks_mut(192 * 2) {
            engine.render(part, 2, controls);
        }
        out.extend(block);
    }
    out
}

#[test]
fn editing_nothing_changes_nothing() {
    let plain = render_seconds(&controls(BUSY), 6, |_, _| {});
    let edited = controls(BUSY);
    let patch = Patch::from_json(BUSY).unwrap();
    assert!(plain == render_seconds(&edited, 6, |_, _| edited.edit_patch(&patch)));
}

#[test]
fn editing_keeps_the_place_and_switching_restarts() {
    let steps = |switch: bool| {
        let controls = controls(BUSY);
        let edited = Patch::from_json(&BUSY.replace("\"degree\":1", "\"degree\":4")).unwrap();
        let mut steps = Vec::new();
        render_seconds(&controls, 6, |second, engine| {
            steps.push(engine.song_step());
            match (second, switch) {
                (3, true) => controls.set_patch(&edited),
                (3, false) => controls.edit_patch(&edited),
                _ => {}
            }
        });
        steps
    };
    let edited = steps(false);
    assert!(
        edited.windows(2).all(|w| (6..=8).contains(&(w[1] - w[0]))),
        "{edited:?}"
    );
    let switched = steps(true);
    assert_eq!(edited[..4], switched[..4]);
    assert!(switched[4] < 8, "{switched:?}");
}

#[test]
fn an_edited_chord_sounds_from_the_next_beat() {
    // 1 つのコードが 4 小節(8 秒)続くので、編集しなければパッドは鳴り直さない。
    let json = r#"{"tempo":120,"chords":[{"degree":1,"tones":3,"bars":4}],
        "patterns":{"arp":". . . ."},"pad":{"attack":0.01}}"#;
    let plain = render_seconds(&controls(json), 3, |_, _| {});
    let edited = controls(json);
    let patch = Patch::from_json(&json.replace("\"degree\":1", "\"degree\":4")).unwrap();
    let out = render_seconds(&edited, 3, |second, _| {
        if second == 1 {
            edited.edit_patch(&patch);
        }
    });
    let changed = plain.iter().zip(&out).position(|(a, b)| a != b).unwrap() / 2;
    let beat = RATE as usize / 2;
    assert!((beat * 2..=beat * 3 + 100).contains(&changed), "{changed}");
}

#[test]
fn every_midi_note_is_stopped() {
    let (mut engine, controls) = (playing_engine(RATE), Controls::new());
    let mut held = std::collections::HashSet::new();
    let mut counts = [0; 16];
    let mut check = |engine: &Engine, held: &mut std::collections::HashSet<[u8; 2]>| {
        let mut last = 0;
        for event in engine.notes() {
            let [status, note, velocity] = event.message;
            let (kind, channel) = (status & 0xF0, status & 0x0F);
            assert!(event.frame >= last && note < 128 && velocity < 128);
            last = event.frame;
            if kind == 0x90 {
                assert!(
                    velocity > 0 && held.insert([channel, note]),
                    "{event:?} twice"
                );
                counts[usize::from(channel)] += 1;
            } else {
                assert!(
                    kind == 0x80 && held.remove(&[channel, note]),
                    "{event:?} alone"
                );
            }
        }
    };
    let patches = both_patches();
    let mut block = vec![0.0; 960 * 2];
    for i in 0..60 * 50 {
        for index in 0..Destination::ALL.len() {
            controls
                .matrix
                .set_amount(index, Destination::ALL[index], 1.0);
            let high = (i / (index * 7 + 11)) % 2 == 0;
            controls
                .matrix
                .set_contribution(index, if high { 1.0 } else { -1.0 });
        }
        if i % 70 == 0 {
            controls.edit_patch(&patches[i / 70 % 2]);
        }
        controls.set_pad_voices(&[1.0, 0.8, 0.6, 0.4, 0.3, 0.2][..i / 50 % 7]);
        engine.set_playing(i % 400 < 390);
        engine.render(&mut block, 2, &controls);
        check(&engine, &mut held);
        let chord: std::collections::HashSet<_> =
            engine.held_pad().map(|[_, note, _]| [0, note]).collect();
        let expected = held.iter().copied().filter(|[channel, _]| *channel == 0);
        assert_eq!(chord, expected.collect());
        assert!(i % 400 < 390 || held.is_empty(), "{held:?} after stopping");
    }
    assert!(
        counts[0] > 20 && counts[1] > 100 && counts[9] > 100,
        "{counts:?}"
    );
}

#[test]
fn midi_notes_match_the_music() {
    let json = r#"{"tempo":120,"chords":[{"degree":1,"tones":3,"bars":4}],
        "patterns":{"arp":"0 . . . 1 . . .","kick":"X.......","snare":"....x..."}}"#;
    let controls = controls(json);
    let mut engine = playing_engine(RATE);
    let mut block = vec![0.0; 96_000 * 2];
    engine.render(&mut block, 2, &controls);
    let on = |channel: u8| -> Vec<_> {
        let events = engine.notes().iter();
        let events = events.filter(|e| e.message[0] == 0x90 | channel);
        events.map(|e| (e.frame / 100, e.message[1])).collect()
    };
    // 120 BPM の 16 分音符は 6000 フレーム。
    assert_eq!(on(1), [(0, 57), (240, 60), (480, 57), (720, 60)]);
    assert_eq!(on(9), [(0, 36), (240, 38), (480, 36), (720, 38)]);
    assert_eq!(on(0), [(0, 45), (0, 57), (0, 60), (0, 64)]);
}

/// 8 小節続く和音と、休みのないアルペジオ。
const STEADY: &str = r#"{"tempo":120,"chords":[{"degree":1,"tones":3,"bars":8}],
    "patterns":{"arp":"0 1 2 1","kick":"X..."},"pad":{"attack":0.05}}"#;

fn with_sound(json: &str, part: &str, items: &str) -> Patch {
    let mut value: serde_json::Value = serde_json::from_str(json).unwrap();
    let items: serde_json::Value = serde_json::from_str(items).unwrap();
    for (name, item) in items.as_object().unwrap() {
        value[part][name] = item.clone();
    }
    Patch::from_json(&value.to_string()).unwrap()
}

/// `change` を `at` 秒後にかけた時、何もしない時と音が変わり始めるまでの秒数。
fn delay_until_heard(json: &str, at: f32, change: impl Fn(&Controls)) -> Option<f32> {
    let render = |changes: bool| {
        let (mut engine, controls) = (playing_engine(RATE), controls(json));
        let mut out = vec![0.0; RATE as usize * 5 * 2];
        let (before, after) = out.split_at_mut((RATE * at) as usize * 2);
        engine.render(before, 2, &controls);
        if changes {
            change(&controls);
        }
        for part in after.chunks_mut(192 * 2) {
            engine.render(part, 2, &controls);
        }
        after.to_vec()
    };
    let (plain, changed) = (render(false), render(true));
    let first = plain.iter().zip(&changed).position(|(a, b)| a != b)?;
    Some(first as f32 / 2.0 / RATE)
}

#[test]
fn timbre_changes_without_waiting_for_a_beat() {
    // 拍は 0.5 秒ごと。拍のすぐ後に変える。
    for (part, items) in [
        ("pad", r#"{"level":0.1}"#),
        ("pad", r#"{"cutoff":4000}"#),
        ("arp", r#"{"cutoff":4000}"#),
        ("effects", r#"{"reverb_cutoff":900}"#),
        ("effects", r#"{"delay_steps":5}"#),
    ] {
        let edited = with_sound(STEADY, part, items);
        let heard = delay_until_heard(STEADY, 2.02, |c| c.edit_patch(&edited)).unwrap();
        assert!(heard < 0.01, "{part} {items}: {heard}");
    }
    // 鳴らし直さないと聞こえないものは、次の拍で鳴らし直す。
    for items in [r#"{"attack":2}"#, r#"{"detune":0.4}"#, r#"{"register":64}"#] {
        let edited = with_sound(STEADY, "pad", items);
        let heard = delay_until_heard(STEADY, 2.02, |c| c.edit_patch(&edited)).unwrap();
        assert!((0.4..0.5).contains(&heard), "{items}: {heard}");
    }
}

#[test]
fn timbre_edits_do_not_leak_into_the_song_being_left() {
    let (calm, edited) = (
        Patch::from_json(CALM).unwrap(),
        with_sound(CALM, "effects", r#"{"reverb_level":0}"#),
    );
    let heard = delay_until_heard(STEADY, 2.02, |c| {
        c.set_patch(&calm);
        c.edit_patch(&edited);
    });
    assert!((0.4..0.5).contains(&heard.unwrap()), "{heard:?}");
}

#[test]
fn timbre_edits_settle_on_the_same_sound() {
    let edited = with_sound(BUSY, "pad", r#"{"cutoff":3000,"level":0.9}"#);
    let controls = controls(BUSY);
    let mut steps = Vec::new();
    render_seconds(&controls, 6, |second, engine| {
        steps.push(engine.song_step());
        if second > 2 {
            controls.edit_patch(&edited);
        }
    });
    assert!(steps.windows(2).all(|w| (6..=8).contains(&(w[1] - w[0]))));
}

#[test]
fn dragging_any_timbre_item_does_not_click_or_break() {
    let ends = [
        (
            "pad",
            r#"{"level":0,"attack":0.01,"release":0.05,"cutoff":80,"damping":0.3,"register":48,"detune":0,"soft":0,"delay":0,"reverb":0}"#,
            r#"{"level":1,"attack":8,"release":10,"cutoff":12000,"damping":2,"register":72,"detune":0.5,"soft":1,"delay":1,"reverb":1}"#,
        ),
        (
            "arp",
            r#"{"level":0,"attack":0.002,"decay":0.03,"cutoff":80,"sweep":0,"damping":0.3,"register":45,"soft":0,"sub":0,"width":0,"delay":0,"reverb":0}"#,
            r#"{"level":1,"attack":1,"decay":4,"cutoff":12000,"sweep":12000,"damping":2,"register":81,"soft":1,"sub":1,"width":1,"delay":1,"reverb":1}"#,
        ),
        (
            "drums",
            r#"{"level":0,"cutoff":200,"kick":0,"snare":0,"hat":0,"kick_decay":0.03,"snare_decay":0.02,"hat_decay":0.005,"delay":0,"reverb":0}"#,
            r#"{"level":1,"cutoff":18000,"kick":1,"snare":1,"hat":1,"kick_decay":1,"snare_decay":1,"hat_decay":0.5,"delay":1,"reverb":1}"#,
        ),
        (
            "effects",
            r#"{"delay_steps":1,"delay_feedback":0,"delay_cutoff":300,"reverb_level":0,"reverb_seconds":0.3,"reverb_cutoff":500,"drive":0,"chorus":0,"phaser":0,"gate":0}"#,
            r#"{"delay_steps":8,"delay_feedback":0.85,"delay_cutoff":16000,"reverb_level":1,"reverb_seconds":12,"reverb_cutoff":16000,"drive":1,"chorus":1,"phaser":1,"gate":1}"#,
        ),
    ];
    std::thread::scope(|scope| {
        for (part, low, high) in ends {
            let (low, high): (serde_json::Value, serde_json::Value) = (
                serde_json::from_str(low).unwrap(),
                serde_json::from_str(high).unwrap(),
            );
            for (name, value) in low.as_object().unwrap().clone() {
                let high = high[&name].clone();
                scope.spawn(move || {
                    let ends = [&value, &high]
                        .map(|v| with_sound(BUSY, part, &format!(r#"{{"{name}":{v}}}"#)));
                    for (from, to) in [(0, 1), (1, 0)] {
                        assert_no_click(
                            &format!("{part}.{name} {from}->{to}"),
                            |c| c.edit_patch(&ends[from]),
                            |c| c.edit_patch(&ends[to]),
                        );
                    }
                    // 指で速く往復させた時。
                    let controls = controls(BUSY);
                    let mut engine = playing_engine(RATE);
                    let mut out = vec![0.0; 800 * 2];
                    for turn in 0..240 {
                        controls.edit_patch(&ends[turn / 3 % 2]);
                        engine.render(&mut out, 2, &controls);
                        assert!(out.iter().all(|s| s.is_finite() && s.abs() < 0.99));
                    }
                });
            }
        }
    });
}

#[test]
fn solo_leaves_only_one_part_and_comes_back() {
    use engine_core::Part;
    let dry = r#"{"tempo":120,"chords":[{"degree":1,"tones":3,"bars":8}],"patterns":{PATTERNS},
        "pad":{"level":PAD,"reverb":0},"arp":{"delay":0,"reverb":0},"drums":{"reverb":0}}"#;
    let song = |patterns: &str, pad: &str| dry.replace("PATTERNS", patterns).replace("PAD", pad);
    let all = song(r#""arp":"0 1 2 1","kick":"X...""#, "0.5");
    let alone = [
        (Part::Pad, song(r#""arp":".""#, "0.5")),
        (Part::Arp, song(r#""arp":"0 1 2 1""#, "0")),
        (Part::Drums, song(r#""arp":".","kick":"X...""#, "0")),
    ];
    let rms = |s: &[f32]| (s.iter().map(|s| s * s).sum::<f32>() / s.len() as f32).sqrt();
    let second = RATE as usize * 2;
    let plain = render_seconds(&controls(&all), 6, |_, _| {});
    for (part, json) in alone {
        let soloed = controls(&all);
        let out = render_seconds(&soloed, 6, |s, _| {
            soloed.set_solo((2..4).contains(&s).then_some(part));
        });
        let expected = render_seconds(&controls(&json), 6, |_, _| {});
        let range = second * 3..second * 4;
        let error: Vec<f32> = out[range.clone()]
            .iter()
            .zip(&expected[range.clone()])
            .map(|(a, b)| a - b)
            .collect();
        assert!(rms(&error) < rms(&expected[range]) * 0.02, "{part:?}");
        let last = second * 5..second * 6;
        let error: Vec<f32> = out[last.clone()]
            .iter()
            .zip(&plain[last.clone()])
            .map(|(a, b)| a - b)
            .collect();
        assert!(
            rms(&error) < rms(&plain[last]) * 0.02,
            "{part:?} did not come back"
        );
    }
}

#[test]
fn master_effects_change_the_sound_without_changing_its_size_much() {
    let render = |effects: &str| {
        let controls = controls(BUSY);
        controls.set_patch(&with_sound(BUSY, "effects", effects));
        let mut engine = playing_engine(RATE);
        let mut out = vec![0.0; RATE as usize * 2 * 6];
        let before = ALLOCATIONS.with(Cell::get);
        for chunk in out.chunks_mut(960 * 2) {
            engine.render(chunk, 2, &controls);
        }
        assert_eq!(ALLOCATIONS.with(Cell::get), before, "{effects}");
        assert!(out.iter().all(|s| s.is_finite() && s.abs() < 0.99));
        out
    };
    let rms = |samples: &[f32]| {
        (samples.iter().map(|s| s * s).sum::<f32>() / samples.len() as f32).sqrt()
    };
    let plain = render("{}");
    for (effects, most) in [
        (r#"{"drive":1}"#, 3.0),
        (r#"{"crush":1}"#, 3.0),
        (r#"{"chorus":1}"#, 3.0),
        (r#"{"phaser":1}"#, 3.0),
        // 半分の時間は閉じるので、その分は小さくなる。
        (r#"{"gate":1}"#, 6.0),
        (
            r#"{"drive":1,"crush":1,"chorus":1,"phaser":1,"phaser_steps":3,"gate":1,"gate_steps":1}"#,
            7.0,
        ),
    ] {
        let wet = render(effects);
        let change = 20.0 * (rms(&wet) / rms(&plain)).log10();
        println!("{effects} {change:.1} dB");
        assert!(change.abs() < most, "{effects}: {change} dB");
        let difference: Vec<f32> = wet.iter().zip(&plain).map(|(a, b)| a - b).collect();
        assert!(rms(&difference) > rms(&plain) * 0.1, "{effects}");
    }
}

#[test]
fn sources_move_the_effects_only_while_they_are_away_from_rest() {
    let render = |destination: Option<Destination>, contribution: f32| {
        let controls = controls(BUSY);
        if let Some(destination) = destination {
            controls.matrix.set_amount(0, destination, 1.0);
            controls.matrix.set_contribution(0, contribution);
        }
        let mut engine = playing_engine(RATE);
        let mut out = vec![0.0; RATE as usize * 2 * 3];
        for chunk in out.chunks_mut(960 * 2) {
            engine.render(chunk, 2, &controls);
        }
        assert!(out.iter().all(|s| s.is_finite() && s.abs() < 0.99));
        out
    };
    let plain = render(None, 0.0);
    for destination in [
        Destination::Drive,
        Destination::Crush,
        Destination::Chorus,
        Destination::Phaser,
        Destination::Gate,
        Destination::DelayFeedback,
    ] {
        assert!(render(Some(destination), 0.0) == plain, "{destination:?}");
        let moved = render(Some(destination), 1.0);
        let changed = moved.iter().zip(&plain).map(|(a, b)| (a - b).abs());
        assert!(changed.fold(0.0, f32::max) > 0.05, "{destination:?}");
        // もとが 0 のエフェクトは、逆向きに動かしても 0 のまま。
        if destination != Destination::DelayFeedback {
            assert!(render(Some(destination), -1.0) == plain, "{destination:?}");
        }
    }
}

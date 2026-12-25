use engine_core::{Destination, Engine, ModMatrix};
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

/// 何もつながっていないマトリクス。
static EMPTY: ModMatrix = ModMatrix::new();

const RATES: [f32; 2] = [44_100.0, 48_000.0];

fn play(sample_rate: f32, seconds: f32) -> Vec<f32> {
    let mut engine = Engine::new(sample_rate);
    engine.set_playing(true);
    let mut out = vec![0.0; (sample_rate * seconds) as usize];
    engine.render(&mut out, 1, &EMPTY);
    out
}

#[test]
fn output_is_finite_and_within_range() {
    for rate in RATES {
        let out = play(rate, 20.0);
        let peak = out.iter().fold(0.0_f32, |m, s| m.max(s.abs()));
        assert!(out.iter().all(|s| s.is_finite()));
        assert!((0.2..=1.0).contains(&peak), "peak {peak}");
    }
}

#[test]
fn phrase_never_falls_silent() {
    for rate in RATES {
        for window in play(rate, 20.0).chunks_exact((rate * 0.1) as usize) {
            let rms = (window.iter().map(|s| s * s).sum::<f32>() / window.len() as f32).sqrt();
            assert!(rms > 0.003, "rms {rms}");
        }
    }
}

/// ノコギリ波は音が鳴っている間、通常でも 0.18 程度の傾きを持つ。
/// 発音の瞬間は前の音が減衰しているので、それよりずっと滑らかなはずである。
#[test]
fn note_onsets_do_not_click() {
    for rate in RATES {
        let out = play(rate, 20.0);
        let step_frames = (rate * 0.15) as usize; // 100 BPM の 16 分音符
        let onset_frames = (rate * 0.001) as usize;
        for i in 1..out.len() {
            let jump = (out[i] - out[i - 1]).abs();
            let limit = if i % step_frames < onset_frames {
                0.1
            } else {
                0.2
            };
            assert!(jump < limit, "frame {i}: jump {jump}");
        }
    }
}

#[test]
fn buffer_size_does_not_change_the_sound() {
    let expected = play(48_000.0, 5.0);
    let mut engine = Engine::new(48_000.0);
    engine.set_playing(true);
    let mut actual = vec![0.0; expected.len()];
    let mut rest = actual.as_mut_slice();
    for size in [1, 96, 192, 441, 1024].into_iter().cycle() {
        if rest.is_empty() {
            break;
        }
        let (head, tail) = rest.split_at_mut(size.min(rest.len()));
        engine.render(head, 1, &EMPTY);
        rest = tail;
    }
    assert_eq!(expected, actual);
}

#[test]
fn all_channels_carry_the_same_signal() {
    let mut engine = Engine::new(48_000.0);
    engine.set_playing(true);
    let mut out = vec![0.0; 9600];
    engine.render(&mut out, 2, &EMPTY);
    assert!(out.chunks(2).all(|f| f[0] == f[1]));
    assert!(out.iter().any(|s| *s != 0.0));
}

fn peak(samples: &[f32]) -> f32 {
    samples.iter().fold(0.0, |m, s| m.max(s.abs()))
}

/// 発音の直前、直後、音の途中など、どの時点で止めても自然に消えること。
#[test]
fn stop_fades_out_smoothly_at_any_moment() {
    let rate = 48_000.0;
    for stop_at in (24_000..72_000).step_by(997) {
        let mut engine = Engine::new(rate);
        engine.set_playing(true);
        let mut before = vec![0.0; stop_at];
        engine.render(&mut before, 1, &EMPTY);
        engine.set_playing(false);
        let mut after = vec![0.0; 24_000];
        engine.render(&mut after, 1, &EMPTY);

        assert!((after[0] - before[stop_at - 1]).abs() < 0.2);
        // 発音の立ち上がりが終わった後は、新しい音が鳴らずに小さくなり続ける。
        let peaks: Vec<f32> = after[480..].chunks(960).map(peak).collect();
        assert!(
            peaks.windows(2).all(|w| w[1] <= w[0] * 1.05),
            "{stop_at}: {peaks:?}"
        );
        // すぐには消えず、0.3 秒後には完全な無音になる。
        assert!(peak(&after[4_800..5_760]) > 0.0);
        assert!(after[14_410..].iter().all(|s| *s == 0.0));
        assert!(engine.is_silent());
    }
}

#[test]
fn restarting_during_the_fade_brings_the_sound_back() {
    let mut engine = Engine::new(48_000.0);
    let mut out = vec![0.0; 24_000];
    engine.set_playing(true);
    engine.render(&mut out, 1, &EMPTY);
    engine.set_playing(false);
    engine.render(&mut out[..4_800], 1, &EMPTY);
    assert!(!engine.is_silent());
    engine.set_playing(true);
    engine.render(&mut out, 1, &EMPTY);
    assert!(peak(&out) > 0.2);
}

#[test]
fn render_does_not_touch_the_allocator() {
    let mut engine = Engine::new(48_000.0);
    engine.set_playing(true);
    let mut out = [0.0_f32; 384];
    let before = ALLOCATIONS.with(Cell::get);
    for _ in 0..2_000 {
        engine.render(&mut out, 2, &EMPTY);
    }
    assert_eq!(ALLOCATIONS.with(Cell::get), before);
}

/// 全送り先へ、時間とともに端から端まで飛ぶ変調をかけて鳴らす。
fn render_with_jumps(engine: &mut Engine, matrix: &ModMatrix, out: &mut [f32], channels: usize) {
    for (index, destination) in Destination::ALL.into_iter().enumerate() {
        matrix.set_amount(index, destination, 1.0);
    }
    for (block, chunk) in out.chunks_mut(960 * channels).enumerate() {
        for index in 0..Destination::ALL.len() {
            let high = (block / (index + 3)) % 2 == 0;
            matrix.set_contribution(index, if high { 1.0 } else { -1.0 });
        }
        engine.render(chunk, channels, matrix);
    }
}

#[test]
fn extreme_modulation_never_clips_or_breaks() {
    for rate in RATES {
        let mut engine = Engine::new(rate);
        engine.set_playing(true);
        let mut out = vec![0.0; rate as usize * 30];
        render_with_jumps(&mut engine, &ModMatrix::new(), &mut out, 1);
        assert!(out.iter().all(|s| s.is_finite()));
        let peak = peak(&out);
        assert!((0.3..1.0).contains(&peak), "peak {peak}");
    }
}

#[test]
fn sudden_modulation_changes_do_not_click() {
    let rate = 48_000.0;
    for destination in Destination::ALL {
        for (from, to) in [(-1.0, 1.0), (1.0, -1.0), (0.0, 1.0), (0.0, -1.0)] {
            let matrix = ModMatrix::new();
            matrix.set_amount(0, destination, 1.0);
            let mut engine = Engine::new(rate);
            engine.set_playing(true);
            matrix.set_contribution(0, from);
            let mut before = vec![0.0; 48_000 + 3000];
            engine.render(&mut before, 1, &matrix);
            matrix.set_contribution(0, to);
            let mut after = vec![0.0; 48_000];
            engine.render(&mut after, 1, &matrix);

            // 切り替えの直後の跳びが、前後の普通の波形の傾きより大きくならない。
            let slope = |s: &[f32]| {
                s.windows(2)
                    .fold(0.0_f32, |m, w| m.max((w[1] - w[0]).abs()))
            };
            let usual = slope(&before[24_000..])
                .max(slope(&after[4800..]))
                .max(0.02);
            let seam = (after[0] - before[before.len() - 1]).abs();
            let jump = seam.max(slope(&after[..480]));
            assert!(
                jump <= usual * 1.1,
                "{destination:?} {from}->{to}: {jump} > {usual}"
            );
        }
    }
}

#[test]
fn modulated_sound_does_not_depend_on_buffer_size() {
    let matrix = ModMatrix::new();
    for (index, destination) in Destination::ALL.into_iter().enumerate() {
        matrix.set_contribution(index, 0.6);
        matrix.set_amount(index, destination, if index % 2 == 0 { 0.7 } else { -0.7 });
    }
    let render = |size: usize| {
        let mut engine = Engine::new(48_000.0);
        engine.set_playing(true);
        let mut out = vec![0.0; 48_000 * 5];
        for chunk in out.chunks_mut(size) {
            engine.render(chunk, 1, &matrix);
        }
        out
    };
    assert_eq!(render(96), render(1024));
}

#[test]
fn modulated_render_does_not_touch_the_allocator() {
    let matrix = ModMatrix::new();
    let mut engine = Engine::new(48_000.0);
    engine.set_playing(true);
    let mut out = [0.0_f32; 1920 * 50];
    let before = ALLOCATIONS.with(Cell::get);
    render_with_jumps(&mut engine, &matrix, &mut out, 2);
    assert_eq!(ALLOCATIONS.with(Cell::get), before);
}

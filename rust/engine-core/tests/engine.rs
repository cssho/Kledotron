use engine_core::{Engine, FADE_SECONDS};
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

const RATES: [f32; 2] = [44_100.0, 48_000.0];

fn play(sample_rate: f32, seconds: f32) -> Vec<f32> {
    let mut engine = Engine::new(sample_rate);
    engine.set_playing(true);
    let mut out = vec![0.0; (sample_rate * seconds) as usize];
    engine.render(&mut out, 1);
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
        engine.render(head, 1);
        rest = tail;
    }
    assert_eq!(expected, actual);
}

#[test]
fn all_channels_carry_the_same_signal() {
    let mut engine = Engine::new(48_000.0);
    engine.set_playing(true);
    let mut out = vec![0.0; 9600];
    engine.render(&mut out, 2);
    assert!(out.chunks(2).all(|f| f[0] == f[1]));
    assert!(out.iter().any(|s| *s != 0.0));
}

#[test]
fn stop_fades_to_silence_without_a_click() {
    let rate = 48_000.0;
    let mut engine = Engine::new(rate);
    engine.set_playing(true);
    let mut before = vec![0.0; 24_000];
    engine.render(&mut before, 1);
    engine.set_playing(false);
    let fade_frames = (rate * FADE_SECONDS) as usize + 2;
    let mut after = vec![0.0; fade_frames + 1000];
    engine.render(&mut after, 1);
    assert!((after[0] - before[before.len() - 1]).abs() < 0.15);
    assert!(after[fade_frames..].iter().all(|s| *s == 0.0));
}

#[test]
fn render_does_not_touch_the_allocator() {
    let mut engine = Engine::new(48_000.0);
    engine.set_playing(true);
    let mut out = [0.0_f32; 384];
    let before = ALLOCATIONS.with(Cell::get);
    for _ in 0..2_000 {
        engine.render(&mut out, 2);
    }
    assert_eq!(ALLOCATIONS.with(Cell::get), before);
}

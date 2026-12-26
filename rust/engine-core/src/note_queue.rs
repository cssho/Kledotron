//! 音声側が書き、MIDI を送る側が読む、固定長の列。どちらも待たされない。

use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};

const CAPACITY: u32 = 512;
/// 鳴っている音を全部止める合図(MIDI のシステムリセット)。
pub const RELEASE_ALL: [u8; 3] = [0xFF, 0, 0];
const BAR_POSITION: u8 = 0xFE;

/// 小節の中での位置(0 以上 16 未満)を、音と同じ列に流すためのメッセージ。1/4096 ステップまで表せる。
pub fn bar_message(position: f32) -> [u8; 3] {
    let [low, high] = ((position * 4096.0) as u16).to_le_bytes();
    [BAR_POSITION, low, high]
}

/// 書く側と読む側は、それぞれ 1 つのスレッドだけ。
pub struct NoteQueue {
    slots: [Slot; CAPACITY as usize],
    written: AtomicU32,
    read: AtomicU32,
    /// 満杯で捨てたものがあるか。音が止まらなくなるのを防ぐため、次に書く前に全部止める。
    has_lost: AtomicBool,
}

struct Slot {
    nanos: AtomicU64,
    message: AtomicU32,
}

impl NoteQueue {
    pub const fn new() -> Self {
        Self {
            slots: [const {
                Slot {
                    nanos: AtomicU64::new(0),
                    message: AtomicU32::new(0),
                }
            }; CAPACITY as usize],
            written: AtomicU32::new(0),
            read: AtomicU32::new(0),
            has_lost: AtomicBool::new(false),
        }
    }

    /// `nanos` は、その音が耳に届く時刻。
    pub fn push(&self, nanos: u64, message: [u8; 3]) {
        if self.has_lost.load(Ordering::Relaxed) {
            let recovered = self.try_push(nanos, RELEASE_ALL);
            self.has_lost.store(!recovered, Ordering::Relaxed);
        }
        if !self.try_push(nanos, message) {
            self.has_lost.store(true, Ordering::Relaxed);
        }
    }

    fn try_push(&self, nanos: u64, [status, note, velocity]: [u8; 3]) -> bool {
        let written = self.written.load(Ordering::Relaxed);
        if written.wrapping_sub(self.read.load(Ordering::Acquire)) == CAPACITY {
            return false;
        }
        let slot = &self.slots[(written % CAPACITY) as usize];
        slot.nanos.store(nanos, Ordering::Relaxed);
        let message = u32::from_le_bytes([status, note, velocity, 0]);
        slot.message.store(message, Ordering::Relaxed);
        self.written
            .store(written.wrapping_add(1), Ordering::Release);
        true
    }

    pub fn pop(&self) -> Option<(u64, [u8; 3])> {
        let read = self.read.load(Ordering::Relaxed);
        if read == self.written.load(Ordering::Acquire) {
            return None;
        }
        let slot = &self.slots[(read % CAPACITY) as usize];
        let nanos = slot.nanos.load(Ordering::Relaxed);
        let [status, note, velocity, _] = slot.message.load(Ordering::Relaxed).to_le_bytes();
        self.read.store(read.wrapping_add(1), Ordering::Release);
        Some((nanos, [status, note, velocity]))
    }
}

impl Default for NoteQueue {
    fn default() -> Self {
        Self::new()
    }
}

/// フレームの番号を、耳に届く時刻に直す。
///
/// 端末が教える時刻は毎回少しずつぶれるので、ならして音の間隔をそろえる。
pub struct PlaybackClock {
    nanos_per_frame: f64,
    frames: u64,
    /// 0 番目のフレームが耳に届く時刻。
    origin: Option<f64>,
    /// 今まとめて作っている分の、先頭の時刻。
    start: u64,
    latest: u64,
}

impl PlaybackClock {
    /// これより大きくずれたら、出力先の切り替えなどとみなして一度に合わせる。
    const JUMP_NANOS: f64 = 50e6;
    const SMOOTHING: f64 = 0.02;

    pub fn new(sample_rate: u32) -> Self {
        Self {
            nanos_per_frame: 1e9 / f64::from(sample_rate),
            frames: 0,
            origin: None,
            start: 0,
            latest: 0,
        }
    }

    /// `frames` 個をまとめて作るたびに呼ぶ。`nanos` は、その先頭が耳に届くはずの時刻。
    pub fn begin(&mut self, nanos: u64, frames: usize) {
        let elapsed = self.frames as f64 * self.nanos_per_frame;
        let measured = nanos as f64 - elapsed;
        let origin = match self.origin {
            Some(origin) if (measured - origin).abs() < Self::JUMP_NANOS => {
                origin + (measured - origin) * Self::SMOOTHING
            }
            _ => measured,
        };
        self.origin = Some(origin);
        self.frames += frames as u64;
        self.start = (origin + elapsed).max(0.0) as u64;
    }

    /// 今まとめて作っている分の `frame` 番目が、耳に届く時刻。
    ///
    /// 時刻を合わせ直しても音の順番が入れ替わらないように、前に返した時刻より戻さない。
    pub fn time_of(&mut self, frame: u32) -> u64 {
        let time = self.start + (f64::from(frame) * self.nanos_per_frame) as u64;
        self.latest = self.latest.max(time);
        self.latest
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_bar_position_survives_the_message() {
        for position in [0.0, 0.25, 7.5, 15.999] {
            let [status, low, high] = bar_message(position);
            let restored = f32::from(u16::from_le_bytes([low, high])) / 4096.0;
            assert!(status == 0xFE && (restored - position).abs() < 0.001);
        }
    }

    #[test]
    fn messages_cross_threads_in_order() {
        let queue = NoteQueue::new();
        std::thread::scope(|scope| {
            scope.spawn(|| {
                for i in 0..100_000_u64 {
                    while queue.written.load(Ordering::Relaxed) - queue.read.load(Ordering::Relaxed)
                        == CAPACITY
                    {
                        std::thread::yield_now();
                    }
                    queue.push(i, [0x90, (i % 128) as u8, 1]);
                }
            });
            let mut expected = 0;
            while expected < 100_000 {
                if let Some(event) = queue.pop() {
                    assert_eq!(event, (expected, [0x90, (expected % 128) as u8, 1]));
                    expected += 1;
                }
            }
        });
    }

    #[test]
    fn losing_messages_releases_everything() {
        let queue = NoteQueue::new();
        for i in 0..u64::from(CAPACITY) + 5 {
            queue.push(i, [0x90, 1, 1]);
        }
        for _ in 0..10 {
            queue.pop();
        }
        queue.push(1000, [0x90, 2, 1]);
        let rest: Vec<_> = std::iter::from_fn(|| queue.pop()).collect();
        assert_eq!(
            rest[rest.len() - 2..],
            [(1000, RELEASE_ALL), (1000, [0x90, 2, 1])]
        );
    }

    #[test]
    fn uneven_reports_become_even_times() {
        let mut clock = PlaybackClock::new(48_000);
        let block = 480;
        clock.begin(1_000_000_000, block);
        let mut previous = clock.time_of(0);
        for i in 1..500_u64 {
            // 10 ミリ秒ごとの報告が、前後に 3 ミリ秒ぶれる。
            let wobble = if i % 2 == 0 {
                3_000_000
            } else {
                -3_000_000_i64
            };
            let measured = (1_000_000_000 + i * 10_000_000).saturating_add_signed(wobble);
            clock.begin(measured, block);
            let now = clock.time_of(0);
            assert!((now - previous).abs_diff(10_000_000) < 150_000);
            previous = now;
        }
    }

    #[test]
    fn times_never_go_back() {
        let mut clock = PlaybackClock::new(48_000);
        clock.begin(1_000_000_000, 480);
        let last = clock.time_of(479);
        // 出力先が変わって、遅れが急に短くなった。
        clock.begin(900_000_000, 480);
        assert_eq!(clock.time_of(0), last);
        clock.begin(1_010_000_000, 480);
        assert!(clock.time_of(0) >= last);
    }
}

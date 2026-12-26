//! 音声側が書き、録音する側が読む、固定長の音の列。どちらも待たされない。

use std::sync::atomic::{AtomicU32, AtomicU64, Ordering};

/// ためておける長さ(フレーム)。48 kHz で約 2.7 秒。
const CAPACITY: u32 = 1 << 17;
/// 一度に読む長さの上限(フレーム)。
pub const MAX_BLOCK: usize = 1024;
const BLOCKS: u32 = 2048;

/// ステレオの音と、それが耳に届く時刻。書く側と読む側は、それぞれ 1 つのスレッドだけ。
pub struct SampleRing {
    samples: [AtomicU64; CAPACITY as usize],
    blocks: [Block; BLOCKS as usize],
    samples_written: AtomicU32,
    samples_read: AtomicU32,
    blocks_written: AtomicU32,
    blocks_read: AtomicU32,
    lost: AtomicU32,
}

struct Block {
    nanos: AtomicU64,
    frames: AtomicU32,
}

impl SampleRing {
    pub const fn new() -> Self {
        Self {
            samples: [const { AtomicU64::new(0) }; CAPACITY as usize],
            blocks: [const {
                Block {
                    nanos: AtomicU64::new(0),
                    frames: AtomicU32::new(0),
                }
            }; BLOCKS as usize],
            samples_written: AtomicU32::new(0),
            samples_read: AtomicU32::new(0),
            blocks_written: AtomicU32::new(0),
            blocks_read: AtomicU32::new(0),
            lost: AtomicU32::new(0),
        }
    }

    /// 左右交互の音を書く。`nanos` は先頭が耳に届く時刻。読む側が遅れて入りきらない分は捨てる。
    pub fn push(&self, nanos: u64, sample_rate: u32, stereo: &[f32]) {
        for (i, chunk) in stereo.chunks(MAX_BLOCK * 2).enumerate() {
            let offset = (i * MAX_BLOCK) as u64 * 1_000_000_000 / u64::from(sample_rate.max(1));
            self.push_block(nanos + offset, chunk);
        }
    }

    fn push_block(&self, nanos: u64, stereo: &[f32]) {
        let frames = (stereo.len() / 2) as u32;
        let block = self.blocks_written.load(Ordering::Relaxed);
        let start = self.samples_written.load(Ordering::Relaxed);
        let has_block = block.wrapping_sub(self.blocks_read.load(Ordering::Acquire)) < BLOCKS;
        let used = start.wrapping_sub(self.samples_read.load(Ordering::Acquire));
        if !has_block || used + frames > CAPACITY {
            self.lost.fetch_add(frames, Ordering::Relaxed);
            return;
        }
        for (i, frame) in stereo.as_chunks::<2>().0.iter().enumerate() {
            let bits = u64::from(frame[0].to_bits()) << 32 | u64::from(frame[1].to_bits());
            let slot = start.wrapping_add(i as u32) % CAPACITY;
            self.samples[slot as usize].store(bits, Ordering::Relaxed);
        }
        self.samples_written
            .store(start.wrapping_add(frames), Ordering::Relaxed);
        let slot = &self.blocks[(block % BLOCKS) as usize];
        slot.nanos.store(nanos, Ordering::Relaxed);
        slot.frames.store(frames, Ordering::Relaxed);
        // 音を書き終えたことも、これで読む側に伝わる。
        self.blocks_written
            .store(block.wrapping_add(1), Ordering::Release);
    }

    /// 次のひとまとまりを左右交互に書き、先頭が耳に届く時刻とフレーム数を返す。
    pub fn pop(&self, stereo: &mut [f32; MAX_BLOCK * 2]) -> Option<(u64, usize)> {
        let block = self.blocks_read.load(Ordering::Relaxed);
        if block == self.blocks_written.load(Ordering::Acquire) {
            return None;
        }
        let slot = &self.blocks[(block % BLOCKS) as usize];
        let nanos = slot.nanos.load(Ordering::Relaxed);
        let frames = slot.frames.load(Ordering::Relaxed);
        let start = self.samples_read.load(Ordering::Relaxed);
        for (i, frame) in stereo
            .as_chunks_mut::<2>()
            .0
            .iter_mut()
            .take(frames as usize)
            .enumerate()
        {
            let slot = start.wrapping_add(i as u32) % CAPACITY;
            let bits = self.samples[slot as usize].load(Ordering::Relaxed);
            frame[0] = f32::from_bits((bits >> 32) as u32);
            frame[1] = f32::from_bits(bits as u32);
        }
        self.samples_read
            .store(start.wrapping_add(frames), Ordering::Release);
        self.blocks_read
            .store(block.wrapping_add(1), Ordering::Release);
        Some((nanos, frames as usize))
    }

    /// 前回読んでから捨てたフレームの数。
    pub fn take_lost(&self) -> u32 {
        self.lost.swap(0, Ordering::Relaxed)
    }
}

impl Default for SampleRing {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    static RING: SampleRing = SampleRing::new();
    static FULL: SampleRing = SampleRing::new();

    #[test]
    fn samples_cross_threads_in_order() {
        const FRAMES: usize = 1_000_000;
        std::thread::scope(|scope| {
            scope.spawn(|| {
                let mut next = 0;
                for size in (1..).map(|i| 1 + i * 37 % 1500) {
                    let size = usize::min(size, FRAMES - next);
                    if size == 0 {
                        return;
                    }
                    let stereo: Vec<f32> = (next..next + size)
                        .flat_map(|i| [i as f32, -(i as f32)])
                        .collect();
                    // 読む側が追いつくのを待つ。
                    while RING
                        .samples_written
                        .load(Ordering::Relaxed)
                        .wrapping_sub(RING.samples_read.load(Ordering::Relaxed))
                        > CAPACITY / 2
                    {
                        std::thread::yield_now();
                    }
                    RING.push(next as u64 * 1000, 1_000_000, &stereo);
                    next += size;
                }
            });
            let mut buffer = [0.0; MAX_BLOCK * 2];
            let mut expected = 0;
            while expected < FRAMES {
                let Some((nanos, frames)) = RING.pop(&mut buffer) else {
                    std::thread::yield_now();
                    continue;
                };
                assert_eq!(nanos, expected as u64 * 1000);
                for frame in buffer.as_chunks::<2>().0.iter().take(frames) {
                    assert_eq!(*frame, [expected as f32, -(expected as f32)]);
                    expected += 1;
                }
            }
        });
        assert_eq!(RING.take_lost(), 0);
    }

    #[test]
    fn a_full_ring_counts_what_it_drops_and_recovers() {
        let block = [0.5; MAX_BLOCK * 2];
        let fits = CAPACITY as usize / MAX_BLOCK;
        for i in 0..fits + 3 {
            FULL.push(i as u64, 48_000, &block);
        }
        assert_eq!(FULL.take_lost() as usize, 3 * MAX_BLOCK);
        let mut buffer = [0.0; MAX_BLOCK * 2];
        for i in 0..fits {
            assert_eq!(FULL.pop(&mut buffer), Some((i as u64, MAX_BLOCK)));
        }
        assert_eq!(FULL.pop(&mut buffer), None);
        FULL.push(99, 48_000, &[1.0, 2.0]);
        assert_eq!(FULL.pop(&mut buffer), Some((99, 1)));
        assert_eq!(buffer[..2], [1.0, 2.0]);
    }
}

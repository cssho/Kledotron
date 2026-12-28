//! 画面側が書き、音声側が読む値。音声側はロックを取らず、待たされることもない。

use crate::ear::VoiceRing;
use crate::harmony::MAX_PAD_VOICES;
use crate::modulation::AtomicF32;
use crate::sampler::SampleBank;
use crate::{ModMatrix, Patch};
use bytemuck::Zeroable;
use std::sync::atomic::{fence, AtomicU32, Ordering};
use std::sync::Mutex;

/// 1 つだけを聴けるパート。
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u32)]
pub enum Part {
    Pad = 1,
    Arp,
    Drums,
    Bass,
    Samples,
}

impl Part {
    pub const ALL: [Self; 5] = [Self::Pad, Self::Arp, Self::Drums, Self::Bass, Self::Samples];
}

pub struct Controls {
    pub matrix: ModMatrix,
    /// マイクの音。ボコーダーが歌う。
    pub voice: VoiceRing,
    /// 録った音やファイルの音。パッチが名前で指す。
    pub samples: SampleBank,
    pub(crate) patch: PatchCell,
    pad_voices: [AtomicF32; MAX_PAD_VOICES],
    /// [`Part`] の番号。0 なら全部を鳴らす。
    solo: AtomicU32,
    loop_start: AtomicU32,
    /// 0 なら、くり返す録音をしていない。
    loop_length: AtomicU32,
    loop_kept: AtomicU32,
    /// [`Leave`] の番号。
    leave: AtomicU32,
    /// [`Join`] の番号。
    join: AtomicU32,
    /// 曲を終えて、音量が 0 になったら 1。音声側だけが書く。
    has_left: AtomicU32,
    /// パッチの代わりに使う時間変化の番号に 1 を足したもの。0 なら、パッチのとおり。
    variation: AtomicU32,
}

/// 曲を替える前に、今の曲をどう終えるか。
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u32)]
pub enum Leave {
    /// 終えない。小さくしていたら、元の音量へ戻す。
    Stay = 0,
    /// ひと回りが終わるのを待って、ゆっくり消す。
    AtLapEnd,
    /// すぐに、短く消す。
    Now,
    /// 次に届いた別の曲を、今の曲が消えて一息おいてから、頭から始める。1 度使うと `Stay` に戻る。
    Pass,
}

/// 前の曲と次の曲の、つなぎ方。
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u32)]
pub enum Join {
    /// 音量を下げ、次の曲を上げる。
    Fade = 0,
    /// 高い音から削っていき、次の曲を低い音から開く。
    Filter,
    /// 最後の音をくり返しながら遠ざけ、その響きの上で次の曲を始める。
    Echo,
}

/// くり返し再生するための録音。頭のステップは、曲の頭から数える。
#[derive(Clone, Copy, PartialEq)]
pub(crate) struct Loop {
    pub start: u32,
    pub length: u32,
    /// 両端でも効きを弱めないソース。番号のビットを立てる。
    pub kept: u32,
}

impl Controls {
    pub const fn new() -> Self {
        Self {
            matrix: ModMatrix::new(),
            voice: VoiceRing::new(),
            samples: SampleBank::new(),
            patch: PatchCell::new(),
            pad_voices: [const { AtomicF32::zero() }; MAX_PAD_VOICES],
            solo: AtomicU32::new(0),
            loop_start: AtomicU32::new(0),
            loop_length: AtomicU32::new(0),
            loop_kept: AtomicU32::new(0),
            leave: AtomicU32::new(0),
            join: AtomicU32::new(0),
            has_left: AtomicU32::new(0),
            variation: AtomicU32::new(0),
        }
    }

    /// 今の曲を終わらせる。消えたら [`Self::has_left`] が真になる。
    ///
    /// 次のパッチを渡してから `Stay` にすると、その曲が小さい音から始まる。
    pub fn set_leave(&self, leave: Leave) {
        self.leave.store(leave as u32, Ordering::Release);
    }

    pub fn set_join(&self, join: Join) {
        self.join.store(join as u32, Ordering::Relaxed);
    }

    pub(crate) fn join(&self) -> Join {
        match self.join.load(Ordering::Relaxed) {
            1 => Join::Filter,
            2 => Join::Echo,
            _ => Join::Fade,
        }
    }

    pub fn has_left(&self) -> bool {
        self.has_left.load(Ordering::Relaxed) != 0
    }

    /// `Pass` で頼まれた曲を始めた。その間に別の頼みが来ていたら、そちらを残す。
    pub(crate) fn finish_pass(&self) {
        let (pass, stay) = (Leave::Pass as u32, Leave::Stay as u32);
        let _ = self
            .leave
            .compare_exchange(pass, stay, Ordering::AcqRel, Ordering::Relaxed);
    }

    pub(crate) fn leave(&self) -> Leave {
        match self.leave.load(Ordering::Acquire) {
            1 => Leave::AtLapEnd,
            2 => Leave::Now,
            3 => Leave::Pass,
            _ => Leave::Stay,
        }
    }

    pub(crate) fn report_left(&self, has_left: bool) {
        self.has_left.store(has_left.into(), Ordering::Relaxed);
    }

    /// どの曲も、パッチの値の代わりに `level`(0 = なし、1 = 少し、2 = 大きく)で変化させる。`None` ならパッチに従う。
    pub fn set_variation(&self, level: Option<u32>) {
        self.variation
            .store(level.map_or(0, |l| l.min(2) + 1), Ordering::Relaxed);
    }

    pub(crate) fn variation(&self) -> Option<u32> {
        self.variation.load(Ordering::Relaxed).checked_sub(1)
    }

    /// 別の曲に切り替える。次の拍で、曲の頭から始まる。
    pub fn set_patch(&self, patch: &Patch) {
        self.patch.store(patch, true);
    }

    /// 今の曲を書き換える。曲の中での位置はそのまま進む。
    ///
    /// 音色はすぐに変わり、キー、進行、リズムは次の拍から変わる。
    pub fn edit_patch(&self, patch: &Patch) {
        self.patch.store(patch, false);
    }

    /// `part` だけを聴かせる。`None` なら全部を鳴らす。
    pub fn set_solo(&self, part: Option<Part>) {
        self.solo
            .store(part.map_or(0, |p| p as u32), Ordering::Relaxed);
    }

    /// 曲の頭から数えて `start` から `length` ステップを、くり返しても終わりと頭がつながるように鳴らす。
    ///
    /// 頭の 1 小節前より早く呼ぶ。`kept` のビットが立っているソースは、両端でも効かせる。
    pub fn set_loop(&self, start: u32, length: u32, kept: u32) {
        self.clear_loop();
        self.loop_start.store(start, Ordering::Relaxed);
        self.loop_kept.store(kept, Ordering::Relaxed);
        self.loop_length.store(length, Ordering::Release);
    }

    pub fn clear_loop(&self) {
        self.loop_length.store(0, Ordering::Release);
    }

    pub(crate) fn current_loop(&self) -> Option<Loop> {
        let length = self.loop_length.load(Ordering::Acquire);
        (length > 0).then(|| Loop {
            start: self.loop_start.load(Ordering::Relaxed),
            length,
            kept: self.loop_kept.load(Ordering::Relaxed),
        })
    }

    pub(crate) fn solo(&self) -> Option<Part> {
        let number = self.solo.load(Ordering::Relaxed);
        Part::ALL.into_iter().find(|p| *p as u32 == number)
    }

    /// パッドの声部ごとの音量(0〜1)。渡した数が声部の数になる。空なら標準の和音に戻る。
    pub fn set_pad_voices(&self, levels: &[f32]) {
        for (i, cell) in self.pad_voices.iter().enumerate() {
            cell.store(levels.get(i).map_or(0.0, |v| v.clamp(0.0, 1.0)));
        }
    }

    pub(crate) fn pad_voices(&self) -> [f32; MAX_PAD_VOICES] {
        std::array::from_fn(|i| self.pad_voices[i].load())
    }
}

impl Default for Controls {
    fn default() -> Self {
        Self::new()
    }
}

const WORDS: usize = size_of::<Patch>() / size_of::<u32>();

/// 版番号で守られたパッチ。書いている途中は版番号が奇数になる。
pub(crate) struct PatchCell {
    version: AtomicU32,
    words: [AtomicU32; WORDS],
    /// これまでに渡した曲の数。書く側どうしの順番待ちを兼ね、音声側は触らない。
    songs: Mutex<u32>,
}

impl PatchCell {
    const fn new() -> Self {
        Self {
            version: AtomicU32::new(0),
            words: [const { AtomicU32::new(0) }; WORDS],
            songs: Mutex::new(0),
        }
    }

    fn store(&self, patch: &Patch, is_new_song: bool) {
        let mut songs = self.songs.lock().unwrap_or_else(|e| e.into_inner());
        if is_new_song {
            *songs = songs.wrapping_add(1);
        }
        let patch = Patch {
            song: *songs,
            ..*patch
        };
        let version = self.version.load(Ordering::Relaxed);
        self.version
            .store(version.wrapping_add(1), Ordering::Relaxed);
        fence(Ordering::Release);
        let words: &[u32] = bytemuck::cast_slice(bytemuck::bytes_of(&patch));
        for (cell, word) in self.words.iter().zip(words) {
            cell.store(*word, Ordering::Relaxed);
        }
        self.version
            .store(version.wrapping_add(2), Ordering::Release);
    }

    /// `seen` より新しいパッチがあれば読む。書いている途中なら、次の機会に任せる。
    pub(crate) fn load_newer(&self, seen: &mut u32) -> Option<Patch> {
        let version = self.version.load(Ordering::Acquire);
        if version == *seen || version % 2 == 1 {
            return None;
        }
        let mut patch = Patch::zeroed();
        let words: &mut [u32] = bytemuck::cast_slice_mut(bytemuck::bytes_of_mut(&mut patch));
        for (word, cell) in words.iter_mut().zip(&self.words) {
            *word = cell.load(Ordering::Relaxed);
        }
        fence(Ordering::Acquire);
        if self.version.load(Ordering::Relaxed) != version {
            return None;
        }
        *seen = version;
        Some(patch)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::AtomicBool;

    #[test]
    fn a_patch_is_delivered_once() {
        let cell = PatchCell::new();
        let mut seen = 0;
        assert_eq!(cell.load_newer(&mut seen), None);
        cell.store(&Patch::default(), false);
        assert_eq!(cell.load_newer(&mut seen), Some(Patch::default()));
        assert_eq!(cell.load_newer(&mut seen), None);
    }

    #[test]
    fn half_written_patches_are_never_seen() {
        let uniform = |value: u32| {
            let mut patch = Patch::zeroed();
            bytemuck::cast_slice_mut::<u8, u32>(bytemuck::bytes_of_mut(&mut patch)).fill(value);
            patch
        };
        let (cell, done) = (PatchCell::new(), AtomicBool::new(false));
        std::thread::scope(|scope| {
            scope.spawn(|| {
                (0..200_000).for_each(|i| cell.store(&uniform(i), false));
                done.store(true, Ordering::Release);
            });
            let (mut seen, mut received) = (0, 0);
            loop {
                let finished = done.load(Ordering::Acquire);
                if let Some(patch) = cell.load_newer(&mut seen) {
                    let words: &[u32] = bytemuck::cast_slice(bytemuck::bytes_of(&patch));
                    // 最後の 1 語は、書く側が付ける曲の番号。
                    assert!(words[..WORDS - 1].iter().all(|w| *w == words[0]));
                    received += 1;
                }
                if finished {
                    break;
                }
            }
            assert!(received > 0);
        });
    }
}

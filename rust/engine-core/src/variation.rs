//! 長く流しても飽きないように、ひと回りごとに変える内容。
//!
//! 何回り目かだけで決まるので、同じパッチを頭から流せば、いつも同じ順に変わる。

use crate::harmony::Key;
use crate::patch::{BassStep, ChordStep};
use crate::{Destination, Patch};

pub const VARIATION_NAMES: [&str; 3] = ["off", "slight", "wide"];
const SLIGHT: u32 = 1;

/// 短い進行は、この長さになるまでくり返して、ひと回りとする。
const LEAST_LAP_BEATS: u64 = 32;
/// 楽器の出入りは、普通、盛り上がり、普通、静かの順にくり返す。
const SECTIONS: u64 = 4;
/// キーを移す間隔の目安。
const SLIGHT_KEY_SECONDS: f32 = 240.0;
const WIDE_KEY_SECONDS: f32 = 150.0;
const MAX_SWAPS: usize = 2;
/// これより小さいパッドは、打楽器の代わりに曲を支えられない。
const FAINT_PAD: f32 = 0.2;

type Offsets = [f32; Destination::ALL.len()];

const PEAK: &[(Destination, f32)] = &[
    (Destination::DrumDensity, 0.35),
    (Destination::ArpDensity, 0.35),
    (Destination::PadBrightness, 0.25),
    (Destination::ArpBrightness, 0.3),
    (Destination::BassBrightness, 0.3),
];
/// 静かな所は、引く楽器を回ごとに変える。最後は、ベースのある曲だけで使う。
const QUIET: [&[(Destination, f32)]; 3] = [
    &[
        (Destination::DrumVolume, -0.9),
        (Destination::ArpBrightness, -0.2),
        (Destination::ReverbDepth, 0.1),
    ],
    &[
        (Destination::ArpDensity, -0.6),
        (Destination::ArpBrightness, -0.3),
        (Destination::DrumDensity, -0.3),
    ],
    &[
        (Destination::BassVolume, -0.9),
        (Destination::DrumBrightness, -0.4),
        (Destination::PadBrightness, -0.3),
    ],
];

/// ひと回りの間の、パッチからの違い。
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Variation {
    /// 送り先ごとに、変調へ足す量。
    pub offsets: Offsets,
    /// キーを動かす半音数。
    pub transpose: i32,
    /// 差し替えるコードの始まり(曲の頭からの拍)と、代わりのコード。
    swaps: [Option<(u64, ChordStep)>; MAX_SWAPS],
}

impl Variation {
    pub const NONE: Self = Self {
        offsets: [0.0; Destination::ALL.len()],
        transpose: 0,
        swaps: [None; MAX_SWAPS],
    };

    /// `lap` 回り目の変化。`turn` は、変化を始めてから何回り目か(0 はパッチのまま)。
    pub fn plan(patch: &Patch, lap: u64, turn: u64) -> Self {
        let mut plan = Self::NONE;
        if patch.variation == 0 || turn == 0 {
            return plan;
        }
        let amount = if patch.variation == SLIGHT { 0.5 } else { 1.0 };
        for (destination, offset) in section(patch, turn) {
            plan.offsets[*destination as usize] = offset * amount;
        }
        // 打楽器が主役の曲で全部引くと、音がなくなったように聞こえる。
        if patch.pad_sound.level < FAINT_PAD {
            plan.offsets[Destination::DrumVolume as usize] *= 0.5;
        }
        plan.transpose = transpose(patch, turn);
        plan.swap_chords(patch, lap * lap_beats(patch), turn);
        plan
    }

    /// 曲の頭から数えた拍で鳴るコードと、そのコードの何拍目か。
    pub fn chord_at(&self, patch: &Patch, beat: u64) -> (ChordStep, u64) {
        let (written, passed) = patch.chord_at(beat);
        let swap = self.swaps.iter().flatten();
        let swap = swap.into_iter().find(|(start, _)| *start == beat - passed);
        (swap.map_or(*written, |(_, chord)| *chord), passed)
    }

    pub fn key(&self, patch: &Patch) -> Key {
        let root = (patch.root + self.transpose).rem_euclid(12);
        Key::new(root, patch.mode as usize, patch.melody)
    }

    /// 進行が書き換わったら、前の進行に合わせて選んだコードは使わない。
    pub fn forget_swaps(&mut self) {
        self.swaps = [None; MAX_SWAPS];
    }

    /// 骨組みが残るように、最後の 1 回の進行の、頭でないコードだけを差し替える。
    fn swap_chords(&mut self, patch: &Patch, lap_start: u64, turn: u64) {
        let count = patch.chord_count as usize;
        let wanted = match (patch.variation, pick(turn, 1, 4)) {
            (SLIGHT, 0 | 1) => 1,
            (SLIGHT, _) | (_, 0) => 0,
            (_, 1) => 1,
            _ => MAX_SWAPS,
        };
        if count < 2 {
            return;
        }
        let last = lap_start + lap_beats(patch) - progression_beats(patch);
        let first = 1 + pick(turn, 2, count as u64 - 1) as usize;
        for (i, swap) in self.swaps[..wanted].iter_mut().enumerate() {
            // 2 つめは、離れた所から選ぶ。隣り合うと、骨組みが分からなくなる。
            let slot = 1 + (first - 1 + i * (count / 2)) % (count - 1);
            if i > 0 && slot.abs_diff(first) < 2 {
                break;
            }
            let start: u32 = patch.chords[..slot].iter().map(|c| c.beats).sum();
            *swap = similar_chord(patch, slot, turn).map(|c| (last + u64::from(start), c));
        }
    }
}

/// ひと回りの長さ(拍)。必ず進行の長さの整数倍になる。
pub fn lap_beats(patch: &Patch) -> u64 {
    let progression = progression_beats(patch);
    progression * LEAST_LAP_BEATS.div_ceil(progression)
}

fn progression_beats(patch: &Patch) -> u64 {
    let chords = &patch.chords[..patch.chord_count as usize];
    chords.iter().map(|c| u64::from(c.beats)).sum()
}

fn section(patch: &Patch, turn: u64) -> &'static [(Destination, f32)] {
    match turn % SECTIONS {
        1 => PEAK,
        3 => {
            let bass = &patch.bass[..patch.bass_len as usize];
            let has_bass = bass.iter().any(|s| s.kind != BassStep::REST);
            QUIET[(turn / SECTIONS) as usize % if has_bass { 3 } else { 2 }]
        }
        _ => &[],
    }
}

/// 数分に 1 回、盛り上がりに合わせて近い調へ移り、しばらくして戻る。
fn transpose(patch: &Patch, turn: u64) -> i32 {
    let is_slight = patch.variation == SLIGHT;
    let seconds = if is_slight {
        SLIGHT_KEY_SECONDS
    } else {
        WIDE_KEY_SECONDS
    };
    let lap_seconds = lap_beats(patch) as f32 * 60.0 / patch.tempo;
    let cycle = (seconds / lap_seconds / SECTIONS as f32).round().max(1.0) as u64 * SECTIONS;
    let away = if cycle > 2 * SECTIONS { 7 } else { 3 };
    if turn % cycle < cycle - away {
        return 0;
    }
    // 4 度上と 5 度上は、スケールの音が 1 つしか変わらない。
    let near: &[i32] = if is_slight { &[5, -5] } else { &[5, -5, 2, -2] };
    near[pick(turn / cycle, 3, near.len() as u64) as usize]
}

/// `slot` 番目の代わりに置ける、響きの近いコード。前後と同じになるものと、減三和音は選ばない。
fn similar_chord(patch: &Patch, slot: usize, turn: u64) -> Option<ChordStep> {
    let count = patch.chord_count as usize;
    let key = Key::new(patch.root, patch.mode as usize, patch.melody);
    let written = patch.chords[slot];
    let chord = key.chord_for(&written);
    let before = key.chord_for(&patch.chords[slot - 1]);
    let after = key.chord_for(&patch.chords[(slot + 1) % count]);

    // 都節音階には、スケールから作ったコードが合わないので、曲の中のコードだけを使う。
    let uses_scale = !key.allows_clash();
    let least = if uses_scale { 2 } else { 1 };
    let from_scale = (0..7).filter(|_| uses_scale).map(|degree| ChordStep {
        degree,
        shift: 0,
        quality: 0,
        ..written
    });
    let from_song = patch.chords[..count].iter().map(|c| ChordStep {
        beats: written.beats,
        ..*c
    });
    let fits = |step: &ChordStep| {
        let other = key.chord_for(step);
        let shared = other.shared_with(&chord);
        shared >= least
            && other.root() != chord.root()
            && other.root() != before.root()
            && other.root() != after.root()
            && !other.is_diminished()
    };
    let mut found = [None; 16];
    let mut len = 0;
    for step in from_scale.chain(from_song).filter(fits) {
        if let Some(place) = found.get_mut(len) {
            *place = Some(step);
            len += 1;
        }
    }
    if len == 0 {
        return None;
    }
    found[pick(turn, 4 + slot as u64, len as u64) as usize]
}

/// `turn` と `salt` から決まる、0 以上 `count` 未満の番号。
fn pick(turn: u64, salt: u64, count: u64) -> u64 {
    let mut x = turn.wrapping_mul(0x9E37_79B9_7F4A_7C15) ^ salt.wrapping_mul(0xD1B5_4A32_D192_ED03);
    x = (x ^ (x >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    x = (x ^ (x >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    (x ^ (x >> 31)) % count
}

#[cfg(test)]
mod tests {
    use super::*;

    fn patch(variation: &str, chords: &str) -> Patch {
        let chords: Vec<String> = chords
            .split(' ')
            .map(|d| format!(r#"{{"degree":{d},"tones":3,"bars":2}}"#))
            .collect();
        let json = format!(
            r#"{{"tempo":100,"variation":"{variation}","chords":[{}]}}"#,
            chords.join(",")
        );
        Patch::from_json(&json).unwrap()
    }

    #[test]
    fn off_and_the_first_lap_change_nothing() {
        let off = patch("off", "1 6 3 7");
        assert!((0..200).all(|lap| Variation::plan(&off, lap, lap) == Variation::NONE));
        let wide = patch("wide", "1 6 3 7");
        assert_eq!(Variation::plan(&wide, 0, 0), Variation::NONE);
    }

    #[test]
    fn short_progressions_repeat_until_a_lap_is_long_enough() {
        assert_eq!(lap_beats(&patch("wide", "1")), 32);
        assert_eq!(lap_beats(&patch("wide", "1 4 5")), 48);
        assert_eq!(lap_beats(&patch("wide", "1 6 3 7 1")), 40);
    }

    #[test]
    fn the_key_leaves_for_a_while_and_comes_back() {
        for name in ["slight", "wide"] {
            let patch = patch(name, "1 6 3 7");
            let keys: Vec<i32> = (0..200)
                .map(|lap| Variation::plan(&patch, lap, lap).transpose)
                .collect();
            let away = keys.iter().filter(|k| **k != 0).count();
            assert!((20..120).contains(&away), "{name}: {away}");
            assert!(keys[..5].iter().all(|k| *k == 0));
            let leaves = keys.windows(2).filter(|w| w[0] == 0 && w[1] != 0).count();
            let returns = keys.windows(2).filter(|w| w[0] != 0 && w[1] == 0).count();
            assert!(leaves > 2 && leaves.abs_diff(returns) <= 1);
        }
    }

    #[test]
    fn swapped_chords_keep_the_frame_and_the_timing() {
        for (name, range) in [("slight", 60..140), ("wide", 110..190)] {
            let patch = patch(name, "1 6 3 7");
            let mut changed = 0;
            for lap in 1..200 {
                let plan = Variation::plan(&patch, lap, lap);
                let mut differs = false;
                for beat in lap * 32..(lap + 1) * 32 {
                    let (written, passed) = patch.chord_at(beat);
                    let (now, now_passed) = plan.chord_at(&patch, beat);
                    assert_eq!((passed, written.beats), (now_passed, now.beats));
                    differs |= now != *written;
                }
                assert_eq!(plan.chord_at(&patch, lap * 32).0, patch.chords[0]);
                changed += usize::from(differs);
            }
            assert!(range.contains(&changed), "{name}: {changed}");
        }
    }

    #[test]
    fn songs_without_bass_never_get_a_part_that_changes_nothing() {
        let patch = patch("wide", "1 6 3 7");
        let bass = Destination::BassVolume as usize;
        assert!((0..100).all(|lap| Variation::plan(&patch, lap, lap).offsets[bass] == 0.0));
    }
}

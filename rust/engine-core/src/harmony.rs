//! キー、コード、和音の配置。全ボイスの音の高さは、必ずここを通って決まる。

use crate::patch::ChordStep;
use crate::quantizer::{Quantizer, Scale};

pub const MAX_PAD_VOICES: usize = 6;
pub const MIN_PAD_VOICES: usize = 3;
const MAX_CHORD_TONES: usize = 5;

/// 長音階を始点だけ変えた 6 つの旋法と、短音階 2 つ。並びは [`MODE_NAMES`] の順。
const MODES: [[i32; 7]; 8] = [
    [0, 2, 4, 5, 7, 9, 11],
    [0, 2, 3, 5, 7, 9, 10],
    [0, 1, 3, 5, 7, 8, 10],
    [0, 2, 4, 6, 7, 9, 11],
    [0, 2, 4, 5, 7, 9, 10],
    [0, 2, 3, 5, 7, 8, 10],
    [0, 2, 3, 5, 7, 8, 11],
    [0, 2, 3, 5, 7, 9, 11],
];
pub const MODE_NAMES: [&str; MODES.len()] = [
    "ionian",
    "dorian",
    "phrygian",
    "lydian",
    "mixolydian",
    "aeolian",
    "harmonic_minor",
    "melodic_minor",
];

/// スケールに関係なく選べるコード。ルートからの半音数を並べる。
const QUALITIES: [&[i32]; 9] = [
    &[0, 4, 7],
    &[0, 3, 7],
    &[0, 4, 7, 10],
    &[0, 4, 7, 11],
    &[0, 3, 7, 10],
    &[0, 3, 6, 10],
    &[0, 3, 6],
    &[0, 4, 8],
    &[0, 5, 7],
];
pub const QUALITY_NAMES: [&str; QUALITIES.len()] = [
    "maj", "min", "7", "maj7", "m7", "m7b5", "dim", "aug", "sus4",
];

/// ルートと旋法。
#[derive(Clone, Copy)]
pub struct Key {
    scale: Quantizer,
    /// メロディの経過音に使う音。
    melody: Quantizer,
    /// 経過音が、コードと半音でぶつかってもよいか。
    allows_clash: bool,
}

impl Key {
    /// `root` は 0(C)〜11(B)、`mode` は [`MODE_NAMES`] の番号。
    ///
    /// `melody` が 0 なら、メロディにはどのコードとも合いやすい 5 音だけを使う。1 ならスケールの全部、2 なら都節音階。
    pub fn new(root: i32, mode: usize, melody: u32) -> Self {
        let scale = &MODES[mode.min(MODES.len() - 1)];
        let allows_clash = melody == 2;
        let melody = if allows_clash {
            Scale::MIYAKO
        } else if melody == 1 {
            Scale(scale)
        } else if scale[2] == 4 {
            Scale::MAJOR_PENTATONIC
        } else if scale[6] == 10 {
            Scale::MINOR_PENTATONIC
        } else {
            Scale::MINOR_WITH_LEADING_TONE
        };
        Self {
            scale: Quantizer::new(root, Scale(scale)),
            melody: Quantizer::new(root, melody),
            allows_clash,
        }
    }

    pub fn allows_clash(&self) -> bool {
        self.allows_clash
    }

    /// スケールの `degree` 番目(0 始まり)から、1 つおきに `tones` 個重ねたコード。
    pub fn chord(&self, degree: i32, tones: usize) -> Chord {
        let mut classes = [0; MAX_CHORD_TONES];
        let len = tones.clamp(3, MAX_CHORD_TONES);
        for (i, class) in classes[..len].iter_mut().enumerate() {
            *class = self.scale.midi_note(degree + 2 * i as i32).rem_euclid(12);
        }
        Chord {
            classes,
            len,
            is_rootless: false,
        }
    }

    /// 進行に書かれたコード。スケールの外の音を含むこともある。
    pub fn chord_for(&self, step: &ChordStep) -> Chord {
        let quality = (step.quality as usize)
            .checked_sub(1)
            .and_then(|i| QUALITIES.get(i));
        let Some(intervals) = quality else {
            let mut chord = self.chord(step.degree, step.tones as usize);
            for class in &mut chord.classes[..chord.len] {
                *class = (*class + step.shift).rem_euclid(12);
            }
            return chord;
        };
        let root = self.scale.midi_note(step.degree) + step.shift;
        let mut classes = [0; MAX_CHORD_TONES];
        for (class, interval) in classes.iter_mut().zip(*intervals) {
            *class = (root + interval).rem_euclid(12);
        }
        Chord {
            classes,
            len: intervals.len(),
            is_rootless: intervals.len() > 3,
        }
    }

    /// ベースの音。コードのルートから、スケールを `degree` 段上がる。ルートは `register` から 1 オクターブの中に置く。
    pub fn bass_note(&self, step: &ChordStep, register: i32, degree: i32) -> i32 {
        let root = self.scale.midi_note(step.degree);
        let base = register + (root + step.shift - register).rem_euclid(12);
        base + self.scale.midi_note(step.degree + degree) - root
    }

    /// アルペジオの音。`register` 以上で最初のコードトーンから数えて `index` 番目。
    ///
    /// `shift` を加えると 5 音の並びに沿って動く。`on_chord` ならコードトーンに合わせ、
    /// そうでなければ、コードと半音でぶつかる時だけ合わせる。
    pub fn melody_note(
        &self,
        chord: &Chord,
        register: i32,
        index: i32,
        shift: i32,
        on_chord: bool,
    ) -> i32 {
        let base = chord.nth_above(register, index);
        if shift == 0 {
            return base;
        }
        let note = self
            .melody
            .midi_note(self.melody.degree_below(base) + shift);
        if on_chord || (!self.allows_clash && chord.clashes_with(note)) {
            chord.nearest(note)
        } else {
            note
        }
    }
}

/// コードに含まれる音(オクターブを区別しない)。先頭がルート。
#[derive(Clone, Copy, PartialEq)]
pub struct Chord {
    classes: [i32; MAX_CHORD_TONES],
    len: usize,
    /// 上の声部でルートをくり返さず、響きを決める音を必ず入れる。
    is_rootless: bool,
}

impl Chord {
    pub fn contains(&self, note: i32) -> bool {
        self.classes[..self.len].contains(&note.rem_euclid(12))
    }

    pub fn root(&self) -> i32 {
        self.classes[0]
    }

    /// `other` にもある音の数。
    pub fn shared_with(&self, other: &Self) -> usize {
        let own = &self.classes[..self.len];
        own.iter().filter(|class| other.contains(**class)).count()
    }

    pub fn is_diminished(&self) -> bool {
        (self.classes[2] - self.classes[0]).rem_euclid(12) == 6
    }

    fn clashes_with(&self, note: i32) -> bool {
        !self.contains(note) && (self.contains(note - 1) || self.contains(note + 1))
    }

    /// `note` にいちばん近いコードトーン。
    pub fn nearest(&self, note: i32) -> i32 {
        (0..12)
            .flat_map(|d| [note - d, note + d])
            .find(|n| self.contains(*n))
            .unwrap_or(note)
    }

    /// `note` 以上のコードトーンを下から数えて `index` 番目(0 始まり)。負なら下へ数える。
    fn nth_above(&self, note: i32, index: i32) -> i32 {
        let (direction, mut left) = if index < 0 { (-1, -index) } else { (1, index) };
        let mut current = (note..note + 12)
            .find(|n| self.contains(*n))
            .unwrap_or(note);
        while left > 0 {
            current += direction;
            if self.contains(current) {
                left -= 1;
            }
        }
        current
    }

    /// パッドの和音の配置。先頭がルートの低音で、残りは `register` から上へ積む。
    ///
    /// どのコードも同じ高さから積むので、コードが変わっても各声部は近い音へ移る。
    pub fn voicing(&self, register: i32, voices: usize) -> ([i32; MAX_PAD_VOICES], usize) {
        let count = voices.clamp(MIN_PAD_VOICES, MAX_PAD_VOICES);
        let mut notes = [0; MAX_PAD_VOICES];
        notes[0] = (register - 16..register - 4)
            .find(|n| n.rem_euclid(12) == self.classes[0])
            .unwrap_or(register - 12);
        let mut candidates = (register..)
            .filter(|n| self.contains(*n))
            .filter(|n| !self.is_rootless || n.rem_euclid(12) != self.classes[0])
            .scan(i32::MIN, |previous, note| {
                // 半音で隣り合う音は、濁るので重ねない。
                let clear = note > previous.saturating_add(1);
                if clear {
                    *previous = note;
                }
                Some(clear.then_some(note))
            });
        for note in &mut notes[1..count] {
            *note = candidates.by_ref().flatten().next().unwrap_or(register);
        }
        (notes, count)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// すべてのキー、旋法、コードの組を試す。
    fn all_chords() -> impl Iterator<Item = (Key, Chord, i32, usize)> {
        all_keys().flat_map(|(key, root, mode)| {
            (0..7).flat_map(move |degree| {
                (3..=5).map(move |tones| (key, key.chord(degree, tones), root, mode))
            })
        })
    }

    fn all_keys() -> impl Iterator<Item = (Key, i32, usize)> {
        (0..12).flat_map(|root| {
            (0..MODES.len()).flat_map(move |mode| {
                [0, 1].map(|melody| (Key::new(root, mode, melody), root, mode))
            })
        })
    }

    /// 種類やずらしを指定した、スケールの外の音も含むコード。
    fn chromatic_chords() -> impl Iterator<Item = (Key, Chord)> {
        all_keys().flat_map(|(key, ..)| {
            (0..7 * 3 * (QUALITIES.len() as u32 + 1)).map(move |i| {
                let step = ChordStep {
                    degree: (i % 7) as i32,
                    shift: (i / 7 % 3) as i32 - 1,
                    quality: i / 21,
                    tones: 4,
                    beats: 4,
                };
                (key, key.chord_for(&step))
            })
        })
    }

    #[test]
    fn chords_can_leave_the_scale() {
        let a_minor = Key::new(9, 5, 0);
        let chord = |degree, shift, quality: &str| {
            let quality = QUALITY_NAMES.iter().position(|q| *q == quality);
            let chord = a_minor.chord_for(&ChordStep {
                degree,
                shift,
                quality: quality.map_or(0, |i| i as u32 + 1),
                tones: 3,
                beats: 4,
            });
            chord.classes[..chord.len].to_vec()
        };
        assert_eq!(chord(0, 0, ""), [9, 0, 4]); // Am
        assert_eq!(chord(4, 0, "7"), [4, 8, 11, 2]); // E7
        assert_eq!(chord(1, -1, "maj7"), [10, 2, 5, 9]); // Bbmaj7
        assert_eq!(chord(0, 1, ""), [10, 1, 5]); // Bbm
    }

    #[test]
    fn melody_never_clashes_with_any_chord() {
        for (key, chord) in chromatic_chords() {
            for index in -3..8 {
                for shift in -8..=8 {
                    let note = key.melody_note(&chord, 60, index, shift, false);
                    assert!(!chord.clashes_with(note));
                    let note = key.melody_note(&chord, 60, index, shift, true);
                    assert!(chord.contains(note));
                }
            }
        }
    }

    #[test]
    fn familiar_chords() {
        let a_minor = Key::new(9, 5, 0);
        assert_eq!(a_minor.chord(0, 3).classes[..3], [9, 0, 4]); // Am
        assert_eq!(a_minor.chord(5, 4).classes[..4], [5, 9, 0, 4]); // Fmaj7
        let (notes, count) = a_minor.chord(0, 3).voicing(60, 4);
        assert_eq!(notes[..count], [45, 60, 64, 69]);
    }

    #[test]
    fn melody_always_stays_in_the_scale() {
        for (key, chord, root, mode) in all_chords() {
            for index in -3..8 {
                for shift in -8..=8 {
                    for on_chord in [true, false] {
                        let note = key.melody_note(&chord, 60, index, shift, on_chord);
                        assert!(MODES[mode].contains(&(note - root).rem_euclid(12)));
                        assert!(chord.contains(note) || !(on_chord || chord.clashes_with(note)));
                    }
                }
            }
        }
    }

    #[test]
    fn voicings_are_clear_and_keep_the_root_in_the_bass() {
        let chords = all_chords().map(|(_, chord, ..)| chord);
        for chord in chords.chain(chromatic_chords().map(|(_, chord)| chord)) {
            for register in 48..=76 {
                for voices in 0..9 {
                    let (notes, count) = chord.voicing(register, voices);
                    assert!((3..=6).contains(&count));
                    assert_eq!(notes[0].rem_euclid(12), chord.classes[0]);
                    assert!(notes[..count].iter().all(|n| chord.contains(*n)));
                    assert!(notes[..count].windows(2).all(|w| w[1] - w[0] >= 2));
                }
            }
        }
    }

    #[test]
    fn upper_voices_move_by_small_steps() {
        for mode in 0..MODES.len() {
            let key = Key::new(0, mode, 0);
            for (from, to) in (0..49).map(|i| (i / 7, i % 7)) {
                let (a, _) = key.chord(from, 4).voicing(60, 4);
                let (b, _) = key.chord(to, 4).voicing(60, 4);
                for voice in 1..4 {
                    assert!((a[voice] - b[voice]).abs() <= 6, "{a:?} -> {b:?}");
                }
            }
        }
    }

    #[test]
    fn miyako_melody_keeps_its_half_steps() {
        let key = Key::new(2, 2, 2);
        let step = ChordStep {
            degree: 0,
            shift: 0,
            quality: 9,
            tones: 3,
            beats: 4,
        };
        let chord = key.chord_for(&step);
        // レ、ソ、ラの、1 つ上の経過音。
        let passing = [0, 1, 2].map(|i| key.melody_note(&chord, 62, i, 1, false));
        assert_eq!(passing, [63, 69, 70]);
    }
}

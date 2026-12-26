//! キー、コード、和音の配置。全ボイスの音の高さは、必ずここを通って決まる。

use crate::quantizer::{Quantizer, Scale};

pub const MAX_PAD_VOICES: usize = 6;
pub const MIN_PAD_VOICES: usize = 3;
const MAX_CHORD_TONES: usize = 5;

/// 長音階を始点だけ変えた 6 つの旋法。並びは `Mode` の名前の順。
const MODES: [[i32; 7]; 6] = [
    [0, 2, 4, 5, 7, 9, 11],
    [0, 2, 3, 5, 7, 9, 10],
    [0, 1, 3, 5, 7, 8, 10],
    [0, 2, 4, 6, 7, 9, 11],
    [0, 2, 4, 5, 7, 9, 10],
    [0, 2, 3, 5, 7, 8, 10],
];
pub const MODE_NAMES: [&str; MODES.len()] = [
    "ionian",
    "dorian",
    "phrygian",
    "lydian",
    "mixolydian",
    "aeolian",
];

/// ルートと旋法。
#[derive(Clone, Copy)]
pub struct Key {
    scale: Quantizer,
    /// メロディの経過音に使う、どのコードとも合いやすい 5 音。
    melody: Quantizer,
}

impl Key {
    /// `root` は 0(C)〜11(B)、`mode` は [`MODE_NAMES`] の番号。
    pub fn new(root: i32, mode: usize) -> Self {
        let scale = &MODES[mode.min(MODES.len() - 1)];
        let melody = if scale[2] == 3 {
            Scale::MINOR_PENTATONIC
        } else {
            Scale::MAJOR_PENTATONIC
        };
        Self {
            scale: Quantizer::new(root, Scale(scale)),
            melody: Quantizer::new(root, melody),
        }
    }

    /// スケールの `degree` 番目(0 始まり)から、1 つおきに `tones` 個重ねたコード。
    pub fn chord(&self, degree: i32, tones: usize) -> Chord {
        let mut classes = [0; MAX_CHORD_TONES];
        let len = tones.clamp(3, MAX_CHORD_TONES);
        for (i, class) in classes[..len].iter_mut().enumerate() {
            *class = self.scale.midi_note(degree + 2 * i as i32).rem_euclid(12);
        }
        Chord { classes, len }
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
        if on_chord || chord.clashes_with(note) {
            chord.nearest(note)
        } else {
            note
        }
    }
}

/// コードに含まれる音(オクターブを区別しない)。先頭がルート。
#[derive(Clone, Copy)]
pub struct Chord {
    classes: [i32; MAX_CHORD_TONES],
    len: usize,
}

impl Chord {
    pub fn contains(&self, note: i32) -> bool {
        self.classes[..self.len].contains(&note.rem_euclid(12))
    }

    fn clashes_with(&self, note: i32) -> bool {
        !self.contains(note) && (self.contains(note - 1) || self.contains(note + 1))
    }

    fn nearest(&self, note: i32) -> i32 {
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
        let mut candidates =
            (register..)
                .filter(|n| self.contains(*n))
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
        (0..12).flat_map(|root| {
            (0..MODES.len()).flat_map(move |mode| {
                let key = Key::new(root, mode);
                (0..7).flat_map(move |degree| {
                    (3..=5).map(move |tones| (key, key.chord(degree, tones), root, mode))
                })
            })
        })
    }

    #[test]
    fn familiar_chords() {
        let a_minor = Key::new(9, 5);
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
        for (_, chord, ..) in all_chords() {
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
            let key = Key::new(0, mode);
            for (from, to) in (0..49).map(|i| (i / 7, i % 7)) {
                let (a, _) = key.chord(from, 4).voicing(60, 4);
                let (b, _) = key.chord(to, 4).voicing(60, 4);
                for voice in 1..4 {
                    assert!((a[voice] - b[voice]).abs() <= 5, "{a:?} -> {b:?}");
                }
            }
        }
    }
}

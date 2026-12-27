/// 1 オクターブ内の音を、ルートからの半音数で昇順に並べたもの。
#[derive(Clone, Copy)]
pub struct Scale(pub &'static [i32]);

impl Scale {
    pub const MINOR_PENTATONIC: Self = Self(&[0, 3, 5, 7, 10]);
    /// 7 番目の音が半音高い短音階で、`MINOR_PENTATONIC` の代わりに使う。
    pub const MINOR_WITH_LEADING_TONE: Self = Self(&[0, 3, 5, 7, 11]);
    /// 都節音階。半音の隣り合う所が、特徴になる。
    pub const MIYAKO: Self = Self(&[0, 1, 5, 7, 8]);
    pub const MAJOR_PENTATONIC: Self = Self(&[0, 2, 4, 7, 9]);
}

/// 「スケール内の何番目の音か」を実際の音高に変える。
#[derive(Clone, Copy)]
pub struct Quantizer {
    root_midi: i32,
    scale: Scale,
}

impl Quantizer {
    pub const fn new(root_midi: i32, scale: Scale) -> Self {
        Self { root_midi, scale }
    }

    /// 度数 0 がルート。範囲を越えた度数と負の度数は、オクターブを移す。
    pub fn midi_note(&self, degree: i32) -> i32 {
        let len = self.scale.0.len() as i32;
        let octave = degree.div_euclid(len);
        let index = degree.rem_euclid(len) as usize;
        self.root_midi + octave * 12 + self.scale.0[index]
    }

    /// その音以下で一番近い、スケール内の度数。
    pub fn degree_below(&self, note: i32) -> i32 {
        let semitones = note - self.root_midi;
        let within = semitones.rem_euclid(12);
        let index = self.scale.0.iter().filter(|s| **s <= within).count() as i32 - 1;
        semitones.div_euclid(12) * self.scale.0.len() as i32 + index
    }
}

pub fn midi_to_hz(note: i32) -> f32 {
    440.0 * 2.0_f32.powf((note - 69) as f32 / 12.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    const A_MINOR: Quantizer = Quantizer::new(57, Scale::MINOR_PENTATONIC);

    #[test]
    fn every_degree_is_in_the_scale_and_ascending() {
        for degree in -20..20 {
            let semitone = (A_MINOR.midi_note(degree) - 57).rem_euclid(12);
            assert!([0, 3, 5, 7, 10].contains(&semitone));
            assert!(A_MINOR.midi_note(degree + 1) > A_MINOR.midi_note(degree));
        }
    }

    #[test]
    fn octave_boundaries() {
        for (degree, note) in [(0, 57), (4, 67), (5, 69), (-1, 55), (-5, 45)] {
            assert_eq!(A_MINOR.midi_note(degree), note);
            assert_eq!(A_MINOR.degree_below(note), degree);
        }
        assert_eq!(A_MINOR.degree_below(59), 0);
    }

    #[test]
    fn frequency_matches_concert_pitch() {
        assert!((midi_to_hz(69) - 440.0).abs() < 0.001);
        assert!((midi_to_hz(60) - 261.6256).abs() < 0.001);
    }
}

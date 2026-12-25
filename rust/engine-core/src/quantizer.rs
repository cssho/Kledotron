/// 1 オクターブ内の音を、ルートからの半音数で昇順に並べたもの。
pub struct Scale(&'static [i32]);

impl Scale {
    pub const MINOR_PENTATONIC: Self = Self(&[0, 3, 5, 7, 10]);
}

/// 「スケール内の何番目の音か」を実際の音高に変える。
pub struct Quantizer {
    root_midi: i32,
    scale: Scale,
}

impl Quantizer {
    pub fn new(root_midi: i32, scale: Scale) -> Self {
        Self { root_midi, scale }
    }

    /// 度数 0 がルート。範囲を越えた度数と負の度数は、オクターブを移す。
    pub fn midi_note(&self, degree: i32) -> i32 {
        let len = self.scale.0.len() as i32;
        let octave = degree.div_euclid(len);
        let index = degree.rem_euclid(len) as usize;
        self.root_midi + octave * 12 + self.scale.0[index]
    }

    pub fn frequency(&self, degree: i32) -> f32 {
        midi_to_hz(self.midi_note(degree))
    }
}

pub fn midi_to_hz(note: i32) -> f32 {
    440.0 * 2.0_f32.powf((note - 69) as f32 / 12.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn a_minor() -> Quantizer {
        Quantizer::new(57, Scale::MINOR_PENTATONIC)
    }

    #[test]
    fn every_degree_is_in_the_scale_and_ascending() {
        let q = a_minor();
        for degree in -20..20 {
            let semitone = (q.midi_note(degree) - 57).rem_euclid(12);
            assert!([0, 3, 5, 7, 10].contains(&semitone));
            assert!(q.midi_note(degree + 1) > q.midi_note(degree));
        }
    }

    #[test]
    fn octave_boundaries() {
        let q = a_minor();
        assert_eq!(q.midi_note(0), 57);
        assert_eq!(q.midi_note(4), 67);
        assert_eq!(q.midi_note(5), 69);
        assert_eq!(q.midi_note(-1), 55);
        assert_eq!(q.midi_note(-5), 45);
    }

    #[test]
    fn frequency_matches_concert_pitch() {
        assert!((a_minor().frequency(5) - 440.0).abs() < 0.001);
        assert!((midi_to_hz(60) - 261.6256).abs() < 0.001);
    }
}

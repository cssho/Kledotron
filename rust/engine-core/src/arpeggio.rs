use crate::dsp::pan_gains;
use crate::patch::ArpSound;
use crate::voice::Voice;

/// 前の音の余韻に、次の音を重ねられる数。
const VOICES: usize = 3;
/// 音ごとの左右の位置。
const PANS: [f32; VOICES] = [-1.0, 1.0, 0.0];

/// 短い音の分散和音。
pub struct Arpeggio {
    voices: [Voice; VOICES],
    gains: [[f32; 2]; VOICES],
    next_voice: usize,
}

impl Arpeggio {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            voices: std::array::from_fn(|_| Voice::new(sample_rate)),
            gains: [pan_gains(0.0); VOICES],
            next_voice: 0,
        }
    }

    pub fn note_on(&mut self, frequency: f32, velocity: f32, sound: &ArpSound) {
        self.voices[self.next_voice].note_on(frequency, velocity, sound);
        self.next_voice = (self.next_voice + 1) % VOICES;
    }

    pub fn control(&mut self, brightness: f32, width: f32) {
        for ((voice, gains), pan) in self.voices.iter_mut().zip(&mut self.gains).zip(PANS) {
            voice.control(brightness);
            *gains = pan_gains(pan * width);
        }
    }

    pub fn next_frame(&mut self) -> [f32; 2] {
        let mut out = [0.0; 2];
        for (voice, gains) in self.voices.iter_mut().zip(&self.gains) {
            let sample = voice.next_sample();
            out[0] += sample * gains[0];
            out[1] += sample * gains[1];
        }
        out
    }
}

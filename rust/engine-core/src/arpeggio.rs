use crate::dsp::pan_gains;
use crate::patch::ArpSound;
use crate::voice::Voice;

/// 前の音の余韻に、次の音を重ねられる数。
const VOICES: usize = 3;
/// 音ごとの左右の位置。
const PANS: [f32; VOICES] = [-1.0, 1.0, 0.0];

/// 重ねる音の強さ。
const DOUBLE_VELOCITY: f32 = 0.6;

/// 短い音の分散和音。
pub struct Arpeggio {
    voices: [Voice; VOICES],
    gains: [[f32; 2]; VOICES],
    next_voice: usize,
    /// 1 オクターブ上に重ねる音。元の音の余韻を切らないように、別に持つ。
    double: Voice,
}

impl Arpeggio {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            voices: std::array::from_fn(|_| Voice::new(sample_rate)),
            gains: [pan_gains(0.0); VOICES],
            next_voice: 0,
            double: Voice::new(sample_rate),
        }
    }

    pub fn note_on(&mut self, frequency: f32, velocity: f32, sound: &ArpSound) {
        self.voices[self.next_voice].note_on(frequency, velocity, sound);
        self.next_voice = (self.next_voice + 1) % VOICES;
    }

    /// 1 オクターブ上の音を重ねて、にぎやかにする。
    pub fn double(&mut self, frequency: f32, velocity: f32, sound: &ArpSound) {
        self.double
            .note_on(frequency * 2.0, velocity * DOUBLE_VELOCITY, sound);
    }

    /// 鳴っている音の音色を変える。
    pub fn follow(&mut self, sound: &ArpSound) {
        self.double.follow(sound);
        for voice in &mut self.voices {
            voice.follow(sound);
        }
    }

    pub fn control(&mut self, brightness: f32, width: f32) {
        self.double.control(brightness);
        for ((voice, gains), pan) in self.voices.iter_mut().zip(&mut self.gains).zip(PANS) {
            voice.control(brightness);
            *gains = pan_gains(pan * width);
        }
    }

    pub fn next_frame(&mut self) -> [f32; 2] {
        let mut out = [self.double.next_sample(); 2];
        for (voice, gains) in self.voices.iter_mut().zip(&self.gains) {
            let sample = voice.next_sample();
            out[0] += sample * gains[0];
            out[1] += sample * gains[1];
        }
        out
    }
}

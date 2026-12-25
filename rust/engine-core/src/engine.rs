use crate::{Clock, Phrase, Quantizer, Scale, Voice};

const BPM: f32 = 100.0;
const ROOT_A3: i32 = 57;
const OUTPUT_GAIN: f32 = 0.45;

/// 再生と停止の切り替えにかける時間。
pub const FADE_SECONDS: f32 = 0.03;

/// クロック、フレーズ、クオンタイザ、ボイスをつないで音を作る。
///
/// `render` は音声コールバックから呼ばれる。メモリ確保、ロック、入出力をしない。
pub struct Engine {
    clock: Clock,
    phrase: Phrase,
    quantizer: Quantizer,
    voice: Voice,
    playing: bool,
    fade: f32,
    fade_step: f32,
}

impl Engine {
    /// 停止した状態で作る。
    pub fn new(sample_rate: f32) -> Self {
        Self {
            clock: Clock::new(sample_rate, BPM),
            phrase: Phrase::DEFAULT,
            quantizer: Quantizer::new(ROOT_A3, Scale::MINOR_PENTATONIC),
            voice: Voice::new(sample_rate),
            playing: false,
            fade: 0.0,
            fade_step: 1.0 / (FADE_SECONDS * sample_rate),
        }
    }

    pub fn set_playing(&mut self, playing: bool) {
        self.playing = playing;
    }

    /// インターリーブ形式のバッファを埋める。全チャンネルに同じ音を出す。
    pub fn render(&mut self, output: &mut [f32], channels: usize) {
        for frame in output.chunks_mut(channels) {
            frame.fill(self.next_sample());
        }
    }

    fn next_sample(&mut self) -> f32 {
        if self.playing {
            self.fade = (self.fade + self.fade_step).min(1.0);
        } else {
            self.fade = (self.fade - self.fade_step).max(0.0);
            if self.fade == 0.0 {
                return 0.0;
            }
        }
        if let Some(degree) = self.clock.tick().and_then(|s| self.phrase.degree_at(s)) {
            self.voice.note_on(self.quantizer.frequency(degree));
        }
        self.voice.next_sample() * OUTPUT_GAIN * self.fade
    }
}

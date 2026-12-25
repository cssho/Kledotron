use crate::{Clock, Phrase, Quantizer, Scale, Voice};

const BPM: f32 = 100.0;
const ROOT_A3: i32 = 57;
const OUTPUT_GAIN: f32 = 0.45;

/// 最初の音の立ち上がりを鈍らせないように、鳴り始めは短くする。
const FADE_IN_SECONDS: f32 = 0.01;
/// 音がぶつ切りに聞こえないように、停止は余韻を残して消す。
const FADE_OUT_SECONDS: f32 = 0.3;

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
    fade_in_step: f32,
    fade_out_step: f32,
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
            fade_in_step: 1.0 / (FADE_IN_SECONDS * sample_rate),
            fade_out_step: 1.0 / (FADE_OUT_SECONDS * sample_rate),
        }
    }

    pub fn set_playing(&mut self, playing: bool) {
        self.playing = playing;
    }

    /// 停止のフェードが終わり、無音だけを出しているか。
    pub fn is_silent(&self) -> bool {
        !self.playing && self.fade == 0.0
    }

    /// インターリーブ形式のバッファを埋める。全チャンネルに同じ音を出す。
    pub fn render(&mut self, output: &mut [f32], channels: usize) {
        for frame in output.chunks_mut(channels) {
            frame.fill(self.next_sample());
        }
    }

    fn next_sample(&mut self) -> f32 {
        if self.playing {
            self.fade = (self.fade + self.fade_in_step).min(1.0);
        } else {
            self.fade = (self.fade - self.fade_out_step).max(0.0);
            if self.fade == 0.0 {
                return 0.0;
            }
        }
        if let Some(degree) = self.clock.tick().and_then(|s| self.phrase.degree_at(s)) {
            // 消えていく途中で次の音が鳴ると、切れ方が不自然になる。
            if self.playing {
                self.voice.note_on(self.quantizer.frequency(degree));
            }
        }
        // 両端の傾きが 0 の曲線で、消え際の角をなくす。
        let gain = self.fade * self.fade * (3.0 - 2.0 * self.fade);
        self.voice.next_sample() * OUTPUT_GAIN * gain
    }
}

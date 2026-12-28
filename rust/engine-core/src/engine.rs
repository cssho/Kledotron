use crate::arpeggio::Arpeggio;
use crate::bass::Bass;
use crate::clock::Clock;
use crate::controls::{Leave, Loop};
use crate::delay::Delay;
use crate::dsp::{Random, Smoothed, CONTROL_FRAMES};
use crate::ear::Ear;
use crate::harmony::{Chord, Key, MAX_PAD_VOICES, MIN_PAD_VOICES};
use crate::limiter::Limiter;
use crate::loop_fade;
use crate::master::{Master, Place};
use crate::notes::{NoteEvent, Notes};
use crate::pad::Pad;
use crate::patch::{ArpStep, BassStep, Effects, SampleSlot, Timbre, DRUMS, SAMPLES};
use crate::percussion::Percussion;
use crate::quantizer::midi_to_hz;
use crate::reverb::Reverb;
use crate::sampler::{SampleBank, Sampler};
use crate::transition::Transition;
use crate::variation::{lap_beats, Variation};
use crate::vocoder::Vocoder;
use crate::{Controls, Destination, ModMatrix, Part, Patch};

const STEPS_PER_BEAT: u64 = 4;
const STEPS_PER_BAR: u64 = 16;

const PAD_GAIN: f32 = 0.22;
const ARP_GAIN: f32 = 0.5;
const DRUM_GAIN: f32 = 0.7;
const BASS_GAIN: f32 = 0.6;
const SAMPLE_GAIN: f32 = 0.9;
const REVERB_GAIN: f32 = 0.5;
const VOCODER_GAIN: f32 = 2.0;
const VOCODER_REVERB: f32 = 0.25;

const TEMPO_DOWN: f32 = 0.4;
const TEMPO_UP: f32 = 0.6;
const PAD_RANGE_SEMITONES: f32 = 12.0;
const ARP_RANGE_DEGREES: f32 = 7.0;
const VOLUME_BOOST: f32 = 1.0;
const BRIGHTER_OCTAVES: f32 = 3.5;
/// 暗くする側は、広げすぎると音そのものが消える。
const DARKER_OCTAVES: f32 = 2.5;
const SEND_BOOST: f32 = 1.5;
/// アルペジオの送り量を増やすと、くり返しの回数も増える。
const FEEDBACK_BOOST: f32 = 0.45;
const MAX_FEEDBACK: f32 = 0.85;
/// 変調で動かす歪みとローファイの幅。曲全体にかかるので、端まで動かしても曲が崩れないようにする。
const ROUGH_RANGE: f32 = 0.6;
/// リバーブを深くすると、響きが大きく長くなり、元の音は奥へ下がる。
const REVERB_BOOST: f32 = 2.4;
const REVERB_LENGTH_OCTAVES: f32 = 1.6;
const REVERB_DRY_CUT: f32 = 0.65;
/// 密度を最小にしても、音が完全にはなくならないようにする。
const MAX_DROP_PROBABILITY: f32 = 0.9;
const DEFAULT_PAD_VOICES: usize = 4;

/// 拍の頭と、それ以外のアルペジオの強さ。
const ACCENTED: f32 = 1.0;
const UNACCENTED: f32 = 0.78;
/// 密度を上げた時に、オクターブ上の音を重ねる確率。
const DOUBLE_PROBABILITY: f32 = 0.9;
/// 密度を上げた時に、休みの所へ足す打楽器の確率と強さ。並びは、パッチの `drums` と同じ。
const FILLS: [(f32, f32); DRUMS] = [
    (0.4, 0.65),
    (0.5, 0.45),
    (1.0, 0.7),
    (0.2, 0.5),
    (0.25, 0.6),
    (0.4, 0.55),
];

/// 密度を上げた時に、休みの所へ足すベースの確率と強さ。
const BASS_FILL: (f32, f32) = (0.7, 0.75);
const SAMPLE_FILL: (f32, f32) = (0.4, 0.5);

/// ソースの値は 50 Hz で届くので、その段差が聞こえない程度にならす。
const CONTROL_SMOOTHING_SECONDS: f32 = 0.03;
const TEMPO_SMOOTHING_SECONDS: f32 = 0.4;
/// くり返す録音を途中でやめた時に、センサーの効きが戻る長さ。
const SHARE_SECONDS: f32 = 0.2;

/// 楽器の出入りが、いっぱいまで動く長さ。録画の頭の前の 1 小節で戻し終える。
const SECTION_SECONDS: f32 = 1.2;
/// これより長く伸びるキックは低音を兼ねるので、キーと一緒に動かす。
const TUNED_KICK_SECONDS: f32 = 0.4;

/// 最初の音の立ち上がりを鈍らせないように、鳴り始めは短くする。
const FADE_IN_SECONDS: f32 = 0.01;
/// 自動で鳴り始める時に、無音で待つ長さ。端末のスピーカーが起き、センサーの値が落ち着くのを待つ。
const GENTLE_WAIT_SECONDS: f32 = 1.0;
/// 自動で鳴り始める時に、いきなり大きな音を出さないように、ゆっくり大きくする長さ。
const GENTLE_FADE_IN_SECONDS: f32 = 2.5;
/// 音がぶつ切りに聞こえないように、停止は余韻を残して消す。
const FADE_OUT_SECONDS: f32 = 0.3;

/// クロック、進行、4 つのボイス、エフェクトをつないで音を作る。
///
/// `render` は音声コールバックから呼ばれる。メモリ確保、ロック、入出力をしない。
pub struct Engine {
    clock: Clock,
    patch: Patch,
    patch_version: u32,
    next_patch: Option<Patch>,
    /// 向かっている音色。`patch` の音色は、滑らかにここへ近づく。
    timbre: Timbre,
    timbre_rate: f32,
    key: Key,
    chord: Chord,
    /// 編集でコードが変わり、まだパッドを鳴らし直していない。
    is_chord_edited: bool,
    /// 鳴らし直さないと聞こえないパッドの音色が変わり、まだ鳴らし直していない。
    is_pad_edited: bool,
    /// 今のひと回りの、パッチからの違い。
    variation: Variation,
    /// 時間変化を始めたのが、何回り目か。
    varies_from: Option<u64>,
    /// 楽器の出入りで変調へ足している量。`variation` の値へ滑らかに近づく。
    section: [f32; Destination::ALL.len()],
    /// 今のパッチが始まったステップ。
    song_start: u64,
    last_arp_index: i32,
    /// センサーなどの効き。くり返す録音の両端でだけ、1 より小さくなる。
    share: f32,
    current_loop: Option<Loop>,
    /// くり返す録音の、頭の 1 小節前での乱数。最後の 1 小節で、同じ音を鳴らすのに使う。
    before_loop: Option<([Random; 3], i32)>,
    sample_rate: f32,
    random: Random,
    /// ベースと、後から足した打楽器に使う。前からある曲の音が変わらないように、乱数の列を分ける。
    extra_random: Random,
    sample_random: Random,
    pad: Pad,
    bass: Bass,
    arpeggio: Arpeggio,
    percussion: Percussion,
    sampler: Sampler,
    ear: Ear,
    vocoder: Vocoder,
    delay: Delay,
    reverb: Reverb,
    master: Master,
    limiter: Limiter,
    notes: Notes,
    mix: Mix,
    tempo: Smoothed,
    control_countdown: usize,
    playing: bool,
    fade: f32,
    fade_in_step: f32,
    /// 鳴り始めるまでに、無音で待つフレーム数。
    wait: u32,
    fade_out_step: f32,
    transition: Transition,
    /// パッチの代わりに使う時間変化。
    wanted_variation: Option<u32>,
}

impl Engine {
    /// 停止した状態で作る。
    pub fn new(sample_rate: f32) -> Self {
        let patch = Patch::default();
        let (key, chord) = harmony_at(&patch, &Variation::NONE, 0);
        Self {
            clock: Clock::new(sample_rate, patch.tempo),
            patch,
            patch_version: 0,
            next_patch: None,
            timbre: patch.timbre(),
            timbre_rate: 1.0
                - (-(CONTROL_FRAMES as f32) / (CONTROL_SMOOTHING_SECONDS * sample_rate)).exp(),
            key,
            chord,
            is_chord_edited: false,
            is_pad_edited: false,
            variation: Variation::NONE,
            varies_from: None,
            section: [0.0; Destination::ALL.len()],
            song_start: 0,
            last_arp_index: 0,
            share: 1.0,
            current_loop: None,
            before_loop: None,
            sample_rate,
            random: Random::new(0x9E37_79B9),
            extra_random: Random::new(0x51ED_270B),
            sample_random: Random::new(0x2545_F491),
            pad: Pad::new(sample_rate),
            bass: Bass::new(sample_rate),
            arpeggio: Arpeggio::new(sample_rate),
            percussion: Percussion::new(sample_rate),
            sampler: Sampler::new(sample_rate),
            ear: Ear::new(sample_rate),
            vocoder: Vocoder::new(sample_rate),
            delay: Delay::new(sample_rate),
            reverb: Reverb::new(sample_rate),
            master: Master::new(sample_rate),
            limiter: Limiter::new(sample_rate),
            notes: Notes::new(sample_rate),
            mix: Mix::new(sample_rate),
            tempo: Smoothed::new(sample_rate, TEMPO_SMOOTHING_SECONDS),
            control_countdown: 0,
            playing: false,
            fade: 0.0,
            fade_in_step: 1.0 / (FADE_IN_SECONDS * sample_rate),
            wait: 0,
            fade_out_step: 1.0 / (FADE_OUT_SECONDS * sample_rate),
            transition: Transition::new(sample_rate),
            wanted_variation: None,
        }
    }

    pub fn set_playing(&mut self, playing: bool) {
        self.playing = playing;
        if !playing {
            self.wait = 0;
            self.fade_in_step = 1.0 / (FADE_IN_SECONDS * self.sample_rate);
        }
    }

    /// 次の鳴り始めだけ、一拍おいてから、曲の頭をゆっくり大きくする。鳴らす前に呼ぶ。
    pub fn enter_gently(&mut self) {
        self.wait = (GENTLE_WAIT_SECONDS * self.sample_rate) as u32;
        self.fade_in_step = 1.0 / (GENTLE_FADE_IN_SECONDS * self.sample_rate);
    }

    /// 直前の `render` で鳴らした音と止めた音。起きた順に並ぶ。
    pub fn notes(&self) -> &[NoteEvent] {
        self.notes.events()
    }

    /// 今伸びているパッドの和音。途中から音を読み始める側に、最初の形を渡すのに使う。
    pub fn held_pad(&self) -> impl Iterator<Item = [u8; 3]> + '_ {
        self.notes.held_pad()
    }

    /// 停止のフェードが終わり、無音だけを出しているか。
    pub fn is_silent(&self) -> bool {
        !self.playing && self.fade == 0.0
    }

    /// 今の小節の中での位置(0 以上 16 未満)。単位は 16 分音符。
    pub fn bar_position(&self) -> f32 {
        let position = self.clock.position() - self.song_start as f64;
        // f32 に丸めた時に、小節の長さちょうどになるのを防ぐ。
        position.rem_euclid(STEPS_PER_BAR as f64) as f32 % STEPS_PER_BAR as f32
    }

    /// 曲の頭から数えた、今のステップ。
    pub fn song_step(&self) -> u32 {
        (self.clock.position() - self.song_start as f64).max(0.0) as u32
    }

    /// 1 秒に進む 16 分音符の数。
    /// 曲と曲の間の、無音の所か。
    pub fn is_between_songs(&self) -> bool {
        self.transition.is_between()
    }

    pub fn steps_per_second(&self) -> f32 {
        self.clock.steps_per_second() as f32
    }

    /// インターリーブ形式のバッファを埋める。1 チャンネルなら左右を混ぜる。
    pub fn render(&mut self, output: &mut [f32], channels: usize, controls: &Controls) {
        // パッチより先に読む。逆だと、次の曲が届く前に、前の曲の音量が戻ることがある。
        self.transition
            .follow(controls.leave(), controls.join(), self.steps_per_second());
        self.wanted_variation = controls.variation();
        if let Some(patch) = controls.patch.load_newer(&mut self.patch_version) {
            // 別の曲が拍を待っている間は、今の曲の音色を変えない。
            if patch.song == self.patch.song {
                self.edit_timbre(patch.timbre());
            }
            self.next_patch = Some(patch);
        }
        self.notes.begin();
        if !self.playing {
            self.notes.release_all();
        }
        self.follow_loop(controls.current_loop(), output.len() / channels.max(1));
        self.follow_section(output.len() / channels.max(1));
        let mut targets = Targets::read(
            controls,
            self.share,
            self.current_loop.map_or(0, |l| l.kept),
        );
        targets.add(&self.section);
        if self.fade == 0.0 {
            self.transition.rest();
        }
        let is_replaced = self.next_patch.is_some_and(|p| p.song != self.patch.song);
        // パッチより後に読む。パッチは、頼みごとの後に届く。
        let passes = controls.leave() == Leave::Pass;
        let is_ready = if passes {
            self.transition.pass(is_replaced)
        } else {
            self.transition.is_silent() && is_replaced
        };
        if self.fade == 0.0 || is_ready {
            // 鳴り始めは、前の値から滑らせずに今の値で始める。
            self.sampler.silence();
            if let Some(patch) = self.next_patch.take() {
                self.take_patch(patch, self.clock.next_step());
            }
            if passes && is_replaced {
                self.transition.arrive();
                controls.finish_pass();
            }
            let steps = self.patch.effects.delay_steps;
            self.patch.set_timbre(&self.timbre);
            if self.patch.effects.delay_steps != steps {
                self.delay.switch_to(self.delay_frames());
            }
            self.mix.each(&self.patch, &targets, Smoothed::jump_to);
            self.tempo.jump_to(targets.get(Destination::Tempo));
        }
        let sings = self.patch.effects.vocoder > 0.0 || !self.vocoder.is_silent();
        if sings {
            let frames = output.len() / channels.max(1);
            self.ear.prepare(&controls.voice, frames);
        }
        for frame in output.chunks_mut(channels) {
            let voice = sings.then(|| self.ear.next(&controls.voice));
            let [left, right] = self.next_frame(&targets, voice, &controls.samples);
            self.notes.advance();
            match frame {
                [mono] => *mono = (left + right) * 0.5,
                [l, r, rest @ ..] => {
                    (*l, *r) = (left, right);
                    rest.fill(0.0);
                }
                [] => {}
            }
        }
        controls.report_left(self.transition.has_left());
    }

    fn follow_loop(&mut self, next: Option<Loop>, frames: usize) {
        if next != self.current_loop {
            self.before_loop = None;
        }
        // つまみの扱いが途中で変わらないように、効きが戻るまでは前の録音を覚えておく。
        if next.is_some() || self.share == 1.0 {
            self.current_loop = next;
        }
        let position = self.clock.position() - self.song_start as f64;
        let target = next.map_or(1.0, |l| {
            loop_fade::share_at(position - f64::from(l.start), f64::from(l.length))
        });
        let most = frames as f32 / (SHARE_SECONDS * self.sample_rate);
        self.share += (target - self.share).clamp(-most, most);
        if (self.share - target).abs() < 1e-6 {
            self.share = target;
        }
    }

    fn follow_section(&mut self, frames: usize) {
        let most = frames as f32 / (SECTION_SECONDS * self.sample_rate);
        for (now, target) in self.section.iter_mut().zip(self.variation.offsets) {
            *now += (target - *now).clamp(-most, most);
        }
    }

    /// 拍ごとに、時間変化を進める。変わるのはひと回りの頭だけで、戻す時はすぐに戻す。
    fn vary(&mut self, position: u64) {
        let beat = position / STEPS_PER_BEAT;
        let patch = Patch {
            variation: self.wanted_variation.unwrap_or(self.patch.variation),
            ..self.patch
        };
        if patch.variation == 0 {
            self.varies_from = None;
        }
        // くり返す録音は、パッチのとおりに録る。
        if patch.variation == 0 || self.current_loop.is_some() {
            if self.variation != Variation::NONE {
                self.variation = Variation::NONE;
                let before = self.chord;
                (self.key, self.chord) = harmony_at(&self.patch, &self.variation, beat);
                self.is_chord_edited |= self.chord != before;
            }
            return;
        }
        let length = lap_beats(&patch);
        let lap = beat / length;
        let from = *self.varies_from.get_or_insert(lap);
        if beat.is_multiple_of(length) {
            self.variation = Variation::plan(&patch, lap, lap.saturating_sub(from));
        }
    }

    /// 乱数で決まる音も、録音の頭の直前と終わりで同じにする。
    fn repeat_loop_end(&mut self, position: u64) {
        let Some(current) = self.current_loop else {
            return;
        };
        let lead = (loop_fade::LEAD_STEPS as u64).min(u64::from(current.length));
        let before_start = position + lead;
        let start = u64::from(current.start);
        if before_start == start {
            let randoms = [self.random, self.extra_random, self.sample_random];
            self.before_loop = Some((randoms, self.last_arp_index));
        } else if before_start == start + u64::from(current.length) {
            if let Some((randoms, index)) = self.before_loop.take() {
                [self.random, self.extra_random, self.sample_random] = randoms;
                self.last_arp_index = index;
            }
        }
    }

    fn next_frame(&mut self, targets: &Targets, voice: Option<f32>, bank: &SampleBank) -> [f32; 2] {
        if self.playing {
            // 待つ間は拍を進めないので、曲は頭から始まる。
            if self.wait > 0 {
                self.wait -= 1;
                return [0.0; 2];
            }
            self.fade = (self.fade + self.fade_in_step).min(1.0);
        } else {
            self.fade = (self.fade - self.fade_out_step).max(0.0);
            if self.fade == 0.0 {
                return [0.0; 2];
            }
        }
        if self.control_countdown == 0 {
            self.control_countdown = CONTROL_FRAMES;
            self.control(targets, bank);
        }
        self.control_countdown -= 1;
        if let Some(step) = self.clock.tick() {
            // 消えていく途中で次の音が鳴ると、切れ方が不自然になる。
            if self.playing {
                self.play_step(step, targets, bank);
            }
        }

        let mixed = self.mix_voices(voice, bank);
        let frame = self.master.process(mixed);
        // 両端の傾きが 0 の曲線で、消え際の角をなくす。
        let fade = self.fade * self.fade * (3.0 - 2.0 * self.fade);
        let frame = self.transition.process(frame, self.next_patch.is_some());
        self.limiter.process(frame).map(|sample| sample * fade)
    }

    /// 重い計算をまとめて行う。間のフレームは、各ブロックが直線でつなぐ。
    fn control(&mut self, targets: &Targets, bank: &SampleBank) {
        self.follow_timbre();
        self.mix.each(&self.patch, targets, Smoothed::retarget);
        self.tempo.retarget(targets.get(Destination::Tempo));
        // 区間の終わりの値まで進める。テンポはフレームごとに変えなくても聞き分けられない。
        for _ in 0..CONTROL_FRAMES {
            self.tempo.advance();
        }
        let bpm = self.patch.tempo * tempo_ratio(self.tempo.value());
        self.clock.set_bpm(bpm);

        let (mix, effects) = (&self.mix, &self.patch.effects);
        self.pad.control(mix.pad_cutoff.value(), CONTROL_FRAMES);
        self.arpeggio
            .control(mix.arp_brightness.value(), self.patch.arp_sound.width);
        let position = self.clock.position() - self.song_start as f64;
        self.bass.control(
            mix.bass_brightness.value(),
            mix.bass_wobble.value(),
            self.patch.wobble_turn(position.max(0.0)),
        );
        self.percussion.control(mix.drum_cutoff.value().exp2());
        let cutoffs = mix.samples.each_ref().map(|s| s.cutoff.value().exp2());
        if self.playing {
            self.sampler.flow(&self.patch.samples, bank);
        }
        self.sampler.control(cutoffs, bank);
        let is_heard = targets.solo.is_none();
        self.vocoder
            .control(if is_heard { effects.vocoder } else { 0.0 });
        self.delay.follow(self.delay_frames());
        self.delay
            .control(mix.feedback.value(), effects.delay_cutoff);
        let seconds = mix.reverb_seconds.value();
        self.reverb
            .control(seconds, effects.reverb_cutoff, CONTROL_FRAMES);
        let place = Place {
            position: position.max(0.0),
            lap: (lap_beats(&self.patch) * STEPS_PER_BEAT) as f64,
        };
        let moved = |amount: f32, d, range: f32| (amount + targets.get(d) * range).clamp(0.0, 1.0);
        let effects = Effects {
            drive: moved(effects.drive, Destination::Drive, ROUGH_RANGE),
            crush: moved(effects.crush, Destination::Crush, ROUGH_RANGE),
            chorus: moved(effects.chorus, Destination::Chorus, 1.0),
            phaser: moved(effects.phaser, Destination::Phaser, 1.0),
            gate: moved(effects.gate, Destination::Gate, 1.0),
            ..*effects
        };
        self.master.control(&effects, place);
    }

    fn delay_frames(&self) -> f32 {
        self.patch.effects.delay_steps * self.clock.frames_per_step() as f32
    }

    fn mix_voices(&mut self, voice: Option<f32>, bank: &SampleBank) -> [f32; 2] {
        let mix = &mut self.mix;
        mix.advance();
        let sound = &self.patch.pad_sound;
        let pad = self
            .pad
            .next_frame(mix.pad_attack.value(), mix.pad_release.value(), sound)
            .map(|s| s * mix.pad_level.value());
        let arp = self
            .arpeggio
            .next_frame()
            .map(|s| s * mix.arp_level.value());
        let bass = self.bass.next_sample() * mix.bass_level.value();
        let hits = self.percussion.next_sample();
        let drums = hits * mix.drum_level.value();

        let send = |sends: [&Smoothed; 4]| {
            let [pad_send, arp_send, drum_send, bass_send] = sends.map(Smoothed::value);
            [0, 1].map(|i| {
                pad[i] * pad_send + arp[i] * arp_send + drums * drum_send + bass * bass_send
            })
        };
        let mut to_delay = send([
            &mix.pad_delay,
            &mix.arp_delay,
            &mix.drum_delay,
            &mix.bass_delay,
        ]);
        // 使わない曲では、計算に触れない。
        let samples = self.sampler.is_sounding().then(|| {
            let mut sums = [0.0; 3];
            let slots = self.patch.samples.iter().zip(&mix.samples);
            for (sample, (slot, mix)) in self.sampler.next_samples(bank).iter().zip(slots) {
                let mut sample = sample * mix.level.value();
                if slot.mode == SampleSlot::FLOW {
                    // 拍に合わない音は、くり返す録音の両端で消して、つながるようにする。
                    sample *= self.share;
                }
                sums[0] += sample;
                sums[1] += sample * mix.delay.value();
                sums[2] += sample * mix.reverb.value();
            }
            sums
        });
        if let Some([_, delayed, _]) = samples {
            to_delay = to_delay.map(|input| input + delayed);
        }
        let echo = self.delay.process(to_delay);
        let mut to_reverb = send([
            &mix.pad_reverb,
            &mix.arp_reverb,
            &mix.drum_reverb,
            &mix.bass_reverb,
        ]);
        for (input, echo) in to_reverb.iter_mut().zip(echo) {
            // くり返しの音も少し響かせて、原音となじませる。
            *input += echo * 0.25;
        }
        if let Some([_, _, wet]) = samples {
            to_reverb = to_reverb.map(|input| input + wet);
        }
        // くり返す録音の両端では、つながるように声も消す。
        let sung = voice.map_or(0.0, |voice| {
            self.vocoder.next_sample(voice) * VOCODER_GAIN * self.share
        });
        if voice.is_some() {
            to_reverb = to_reverb.map(|input| input + sung * VOCODER_REVERB);
        }
        let tail = self.reverb.process(to_reverb);
        [0, 1].map(|i| {
            let mut dry = pad[i] + arp[i] + drums + echo[i] + bass;
            if voice.is_some() {
                dry += sung;
            }
            if let Some([direct, ..]) = samples {
                dry += direct;
            }
            dry * mix.dry_level.value() + tail[i] * mix.reverb_level.value()
        })
    }

    fn edit_timbre(&mut self, timbre: Timbre) {
        let (old, new) = (&self.timbre.pad, &timbre.pad);
        self.is_pad_edited |= old.attack != new.attack || old.detune != new.detune;
        self.is_chord_edited |= old.register != new.register;
        self.timbre = timbre;
        self.patch.pad_sound.register = timbre.pad.register;
        self.patch.arp_sound.register = timbre.arp.register;
        self.patch.bass_sound.register = timbre.bass.register;
        self.patch.bass_sound.wobble_steps = timbre.bass.wobble_steps;
    }

    fn follow_timbre(&mut self) {
        let mut now = self.patch.timbre();
        if now == self.timbre {
            return;
        }
        now.approach(&self.timbre, self.timbre_rate);
        let steps = self.timbre.effects.delay_steps;
        let changes_steps = now.effects.delay_steps != steps && !self.delay.is_switching();
        if changes_steps {
            now.effects.delay_steps = steps;
        }
        self.patch.set_timbre(&now);
        self.arpeggio.follow(&now.arp);
        self.bass.follow(&now.bass);
        if changes_steps {
            self.delay.switch_to(self.delay_frames());
        }
    }

    fn take_patch(&mut self, patch: Patch, step: u64) {
        if patch.song != self.patch.song {
            self.start_patch(patch, step);
            return;
        }
        // 音色は `follow_timbre` が動かしている途中なので、そのまま続ける。
        let timbre = self.patch.timbre();
        if patch.chords != self.patch.chords || patch.mode != self.patch.mode {
            self.variation.forget_swaps();
        }
        self.patch = patch;
        self.patch.set_timbre(&timbre);
        self.clock.set_swing(patch.swing, self.song_start);
        let before = self.chord;
        (self.key, self.chord) = harmony_at(
            &patch,
            &self.variation,
            (step - self.song_start) / STEPS_PER_BEAT,
        );
        self.is_chord_edited |= self.chord != before;
    }

    fn start_patch(&mut self, patch: Patch, step: u64) {
        self.is_chord_edited = false;
        self.is_pad_edited = false;
        self.sampler.release();
        self.timbre = patch.timbre();
        self.patch = patch;
        self.variation = Variation::NONE;
        self.varies_from = None;
        self.song_start = step;
        self.clock.set_swing(self.patch.swing, step);
        self.clock
            .set_bpm(patch.tempo * tempo_ratio(self.tempo.value()));
        self.delay.switch_to(self.delay_frames());
    }

    fn play_step(&mut self, step: u64, targets: &Targets, bank: &SampleBank) {
        if step.is_multiple_of(STEPS_PER_BEAT) {
            let song = self.patch.song;
            let is_passing = self.transition.is_passing();
            // 一息おいてから始める曲は、拍では替えない。
            let next = self.next_patch.take_if(|p| !is_passing || p.song == song);
            if let Some(patch) = next {
                self.take_patch(patch, step);
            }
        }
        let position = step - self.song_start;
        self.repeat_loop_end(position);
        if position.is_multiple_of(STEPS_PER_BEAT) {
            let is_lap_start = (position / STEPS_PER_BEAT).is_multiple_of(lap_beats(&self.patch));
            if is_lap_start {
                self.transition.reach_lap_end(self.steps_per_second());
            }
            self.vary(position);
            self.play_pad(position, targets);
            self.vocoder.sing(&self.chord);
        }
        self.play_arpeggio(position, targets);
        self.play_bass(position, targets);
        self.play_drums(position, targets);
        self.play_samples(position, targets, bank);
    }

    fn play_bass(&mut self, position: u64, targets: &Targets) {
        let density = targets.get(Destination::BassDensity);
        let chance = self.extra_random.next();
        let steps = &self.patch.bass[..self.patch.bass_len as usize];
        let written = steps[(position % u64::from(self.patch.bass_len)) as usize];
        if written.kind == BassStep::HOLD {
            return;
        }
        let is_rest = written.kind == BassStep::REST;
        let is_used = steps.iter().any(|step| step.kind != BassStep::REST);
        let plays = if is_rest {
            is_used && chance < density * BASS_FILL.0
        } else {
            chance >= -density * MAX_DROP_PROBABILITY
        };
        if !plays {
            self.bass.note_off();
            self.notes.rest_bass();
            return;
        }
        let sound = &self.patch.bass_sound;
        let beat = position / STEPS_PER_BEAT;
        let (chord, _) = self.variation.chord_at(&self.patch, beat);
        let note = self
            .key
            .bass_note(&chord, sound.register as i32, written.degree)
            + written.shift;
        let velocity = if is_rest { BASS_FILL.1 } else { 1.0 };
        let slides = written.kind == BassStep::SLIDE;
        self.bass.note_on(note, velocity, slides, sound);
        self.notes.bass(note, velocity);
    }

    fn play_pad(&mut self, position: u64, targets: &Targets) {
        let density = targets.get(Destination::PadDensity);
        let chance = self.random.next();
        let beat = position / STEPS_PER_BEAT;
        let is_new = position.is_multiple_of(STEPS_PER_BEAT) && self.patch.chord_at(beat).1 == 0;
        if is_new {
            (self.key, self.chord) = harmony_at(&self.patch, &self.variation, beat);
            if chance < -density * MAX_DROP_PROBABILITY {
                self.pad.rest();
                self.notes.rest_pad();
                return;
            }
        }
        let is_edited = std::mem::take(&mut self.is_chord_edited);
        let is_accented = !is_new && !is_edited && chance < density;
        let restrike = std::mem::take(&mut self.is_pad_edited) || is_accented;
        if is_new || is_edited || restrike {
            let sound = &self.patch.pad_sound;
            let shift = targets.get(Destination::PadPitch) * PAD_RANGE_SEMITONES;
            let register = (sound.register + shift).round() as i32;
            let (levels, count) = &targets.pad_voices;
            let (notes, _) = self.chord.voicing(register, *count);
            self.pad.play(&notes, levels, sound, restrike);
            if is_accented {
                self.pad.accent();
            }
            self.notes.pad(&notes, levels, restrike);
        }
    }

    fn play_arpeggio(&mut self, position: u64, targets: &Targets) {
        let density = targets.get(Destination::ArpDensity);
        let (chance, doubling) = (self.random.next(), self.random.next());
        let written = self.patch.arp[(position % u64::from(self.patch.arp_len)) as usize];
        let is_rest = written.kind == ArpStep::REST;
        let plays = if is_rest {
            chance < density
        } else {
            chance >= -density * MAX_DROP_PROBABILITY
        };
        if !is_rest {
            self.last_arp_index = written.index;
        }
        if !plays {
            return;
        }
        // 休符を埋める時は、直前の音をくり返す。
        let on_beat = position.is_multiple_of(STEPS_PER_BEAT);
        let passing = i32::from(written.kind == ArpStep::PASSING);
        let shift = (targets.get(Destination::ArpPitch) * ARP_RANGE_DEGREES).round() as i32;
        let sound = &self.patch.arp_sound;
        let tone = |above: i32| {
            self.key.melody_note(
                &self.chord,
                sound.register as i32,
                self.last_arp_index + above,
                shift + passing,
                on_beat || passing == 0,
            )
        };
        let note = tone(0) - i32::from(written.kind == ArpStep::FLAT && !is_rest);
        let stab = (written.kind == ArpStep::STAB).then(|| [tone(1), tone(2)]);
        let velocity = if on_beat { ACCENTED } else { UNACCENTED };
        self.arpeggio.note_on(midi_to_hz(note), velocity, sound);
        self.notes.arpeggio(note, velocity, sound.decay);
        if let Some(rest) = stab {
            for note in rest {
                self.arpeggio.note_on(midi_to_hz(note), velocity, sound);
            }
            self.notes.stab(rest, velocity, sound.decay);
        }
        // 休符のない並びでも、密度を上げた違いが分かるようにする。
        if doubling < density * DOUBLE_PROBABILITY {
            self.arpeggio.double(midi_to_hz(note), velocity, sound);
            self.notes.double(note + 12, velocity, sound.decay);
        }
    }

    fn play_samples(&mut self, position: u64, targets: &Targets, bank: &SampleBank) {
        let density = targets.get(Destination::SampleDensity);
        for (index, slot) in self.patch.samples.iter().enumerate() {
            let chance = self.sample_random.next();
            if slot.id == 0 || slot.mode == SampleSlot::FLOW {
                continue;
            }
            let written = slot.steps[(position % u64::from(slot.len)) as usize];
            let is_used = slot.steps.iter().any(|v| *v > 0.0);
            let velocity = if written > 0.0 && chance >= -density * MAX_DROP_PROBABILITY {
                written
            } else if written == 0.0 && is_used && chance < density * SAMPLE_FILL.0 {
                SAMPLE_FILL.1
            } else {
                continue;
            };
            let sound = &slot.sound;
            if slot.mode == SampleSlot::SING {
                let note = self
                    .chord
                    .nearest((sound.root + sound.pitch).round() as i32);
                let semitones = note as f32 - sound.root;
                let sung = self.sampler.play(index, velocity, semitones, slot, bank);
                if let Some(seconds) = sung {
                    self.notes.sample(index, note, velocity, seconds);
                }
            } else {
                self.sampler.play(index, velocity, sound.pitch, slot, bank);
            }
        }
    }

    fn play_drums(&mut self, position: u64, targets: &Targets) {
        let density = targets.get(Destination::DrumDensity);
        let mut sound = self.patch.drum_sound;
        if self.variation.transpose != 0 && sound.kick_decay >= TUNED_KICK_SECONDS {
            sound.kick_tone *= (self.variation.transpose as f32 / 12.0).exp2();
        }
        for drum in 0..self.patch.drums.len() {
            let index = (position % u64::from(self.patch.drum_len[drum])) as usize;
            // 後から足した楽器は、前からある曲の乱数の列を進めない。
            let random = if drum < 3 {
                &mut self.random
            } else {
                &mut self.extra_random
            };
            let chance = random.next();
            let velocity = self.patch.drums[drum][index];
            let hit = if velocity > 0.0 {
                (chance >= -density * MAX_DROP_PROBABILITY).then_some(velocity)
            } else {
                // もともと使わない楽器は足さない。キックは裏拍までにして、骨組みを保つ。
                let (probability, velocity) = FILLS[drum];
                let is_used = self.patch.drums[drum].iter().any(|v| *v > 0.0);
                let fits = drum != Percussion::KICK || position.is_multiple_of(2);
                (is_used && fits && chance < density * probability).then_some(velocity)
            };
            if let Some(velocity) = hit {
                self.percussion.hit(drum, velocity, &sound);
                self.notes.drum(drum, velocity);
            }
        }
    }
}

fn harmony_at(patch: &Patch, variation: &Variation, beat: u64) -> (Key, Chord) {
    let key = variation.key(patch);
    let (step, _) = variation.chord_at(patch, beat);
    (key, key.chord_for(&step))
}

/// ブロックごとの音量、明るさ、送り量。どれも滑らかに変わる。
struct Mix {
    pad_level: Smoothed,
    pad_cutoff: Smoothed,
    pad_attack: Smoothed,
    pad_release: Smoothed,
    pad_delay: Smoothed,
    pad_reverb: Smoothed,
    arp_level: Smoothed,
    arp_brightness: Smoothed,
    arp_delay: Smoothed,
    arp_reverb: Smoothed,
    drum_level: Smoothed,
    drum_cutoff: Smoothed,
    drum_delay: Smoothed,
    drum_reverb: Smoothed,
    bass_level: Smoothed,
    bass_brightness: Smoothed,
    bass_wobble: Smoothed,
    bass_delay: Smoothed,
    bass_reverb: Smoothed,
    reverb_level: Smoothed,
    reverb_seconds: Smoothed,
    dry_level: Smoothed,
    feedback: Smoothed,
    samples: [SampleMix; SAMPLES],
    sample_rate: f32,
}

struct SampleMix {
    level: Smoothed,
    cutoff: Smoothed,
    delay: Smoothed,
    reverb: Smoothed,
}

impl Mix {
    fn new(sample_rate: f32) -> Self {
        let new = || Smoothed::new(sample_rate, CONTROL_SMOOTHING_SECONDS);
        Self {
            pad_level: new(),
            pad_cutoff: new(),
            pad_attack: new(),
            pad_release: new(),
            pad_delay: new(),
            pad_reverb: new(),
            arp_level: new(),
            arp_brightness: new(),
            arp_delay: new(),
            arp_reverb: new(),
            drum_level: new(),
            drum_cutoff: new(),
            drum_delay: new(),
            drum_reverb: new(),
            bass_level: new(),
            bass_brightness: new(),
            bass_wobble: new(),
            bass_delay: new(),
            bass_reverb: new(),
            reverb_level: new(),
            reverb_seconds: new(),
            dry_level: new(),
            feedback: new(),
            samples: std::array::from_fn(|_| SampleMix {
                level: new(),
                cutoff: new(),
                delay: new(),
                reverb: new(),
            }),
            sample_rate,
        }
    }

    /// パッチと変調から目標値を決め、`set` で渡す。
    fn each(&mut self, patch: &Patch, targets: &Targets, set: fn(&mut Smoothed, f32)) {
        use Destination as D;
        let (pad, arp, drums) = (&patch.pad_sound, &patch.arp_sound, &patch.drum_sound);
        let volume = |level: f32, d| level * volume_gain(targets.get(d));
        let audible = |part| {
            if targets.solo.is_none_or(|solo| solo == part) {
                1.0
            } else {
                0.0
            }
        };
        let octaves = |d| {
            let amount = targets.get(d);
            amount
                * if amount < 0.0 {
                    DARKER_OCTAVES
                } else {
                    BRIGHTER_OCTAVES
                }
        };
        let send = |amount: f32, d| send_amount(amount, targets.get(d));
        let rate = |seconds: f32| 1.0 / (seconds * self.sample_rate);

        set(
            &mut self.pad_level,
            PAD_GAIN * audible(Part::Pad) * volume(pad.level, D::PadVolume),
        );
        set(
            &mut self.pad_cutoff,
            pad.cutoff.log2() + octaves(D::PadBrightness),
        );
        // 1 フレームごとの割合。とても小さいので、滑らかにせずそのまま使う。
        self.pad_attack.jump_to(rate(pad.attack));
        self.pad_release.jump_to(rate(pad.release));
        set(&mut self.pad_delay, send(pad.delay, D::PadSend));
        set(&mut self.pad_reverb, send(pad.reverb, D::PadSend));

        set(
            &mut self.arp_level,
            ARP_GAIN * audible(Part::Arp) * volume(arp.level, D::ArpVolume),
        );
        set(&mut self.arp_brightness, octaves(D::ArpBrightness));
        set(&mut self.arp_delay, send(arp.delay, D::ArpSend));
        set(&mut self.arp_reverb, send(arp.reverb, D::ArpSend));

        set(
            &mut self.drum_level,
            DRUM_GAIN * audible(Part::Drums) * volume(drums.level, D::DrumVolume),
        );
        set(
            &mut self.drum_cutoff,
            drums.cutoff.log2() + octaves(D::DrumBrightness),
        );
        set(&mut self.drum_delay, send(drums.delay, D::DrumSend));
        set(&mut self.drum_reverb, send(drums.reverb, D::DrumSend));

        let bass = &patch.bass_sound;
        set(
            &mut self.bass_level,
            BASS_GAIN * audible(Part::Bass) * volume(bass.level, D::BassVolume),
        );
        set(&mut self.bass_brightness, octaves(D::BassBrightness));
        set(
            &mut self.bass_wobble,
            bass.wobble + targets.get(D::BassWobble),
        );
        set(&mut self.bass_delay, send(bass.delay, D::BassSend));
        set(&mut self.bass_reverb, send(bass.reverb, D::BassSend));

        for (mix, slot) in self.samples.iter_mut().zip(&patch.samples) {
            let sound = &slot.sound;
            let level = volume(sound.level, D::SampleVolume);
            set(&mut mix.level, SAMPLE_GAIN * audible(Part::Samples) * level);
            set(
                &mut mix.cutoff,
                sound.cutoff.log2() + octaves(D::SampleBrightness),
            );
            set(&mut mix.delay, sound.delay);
            set(&mut mix.reverb, sound.reverb);
        }

        let depth = targets.get(D::ReverbDepth);
        let level = if depth < 0.0 {
            patch.effects.reverb_level * (1.0 + depth)
        } else {
            patch.effects.reverb_level + depth * REVERB_BOOST
        };
        set(&mut self.dry_level, 1.0 - depth.max(0.0) * REVERB_DRY_CUT);
        let more_echo = targets.get(D::ArpSend).max(0.0) * FEEDBACK_BOOST;
        let repeats = targets.get(D::DelayFeedback);
        let feedback = if repeats < 0.0 {
            patch.effects.delay_feedback * (1.0 + repeats)
        } else {
            patch.effects.delay_feedback + repeats * FEEDBACK_BOOST
        };
        let feedback = (feedback + more_echo).min(MAX_FEEDBACK);
        set(&mut self.feedback, feedback);
        set(&mut self.reverb_level, REVERB_GAIN * level);
        // 深くすると、大きくなるだけでなく長く残る。
        set(
            &mut self.reverb_seconds,
            patch.effects.reverb_seconds * (depth * REVERB_LENGTH_OCTAVES).exp2(),
        );
    }

    fn advance(&mut self) {
        for value in [
            &mut self.pad_level,
            &mut self.pad_cutoff,
            &mut self.pad_delay,
            &mut self.pad_reverb,
            &mut self.arp_level,
            &mut self.arp_brightness,
            &mut self.arp_delay,
            &mut self.arp_reverb,
            &mut self.drum_level,
            &mut self.drum_cutoff,
            &mut self.drum_delay,
            &mut self.drum_reverb,
            &mut self.bass_level,
            &mut self.bass_brightness,
            &mut self.bass_wobble,
            &mut self.bass_delay,
            &mut self.bass_reverb,
            &mut self.reverb_level,
            &mut self.reverb_seconds,
            &mut self.dry_level,
            &mut self.feedback,
        ] {
            value.advance();
        }
        for mix in &mut self.samples {
            for value in [
                &mut mix.level,
                &mut mix.cutoff,
                &mut mix.delay,
                &mut mix.reverb,
            ] {
                value.advance();
            }
        }
    }
}

/// 各送り先に届いている変調(-1〜+1)と、パッドの声部。変調が 0 でパッチのとおりの音。
struct Targets {
    modulation: [f32; Destination::ALL.len()],
    pad_voices: ([f32; MAX_PAD_VOICES], usize),
    solo: Option<Part>,
}

impl Targets {
    /// `share` は効き。`kept` のソースには掛けない。
    fn read(controls: &Controls, share: f32, kept: u32) -> Self {
        let matrix: &ModMatrix = &controls.matrix;
        Self {
            modulation: Destination::ALL.map(|d| matrix.faded(d, share, kept)),
            pad_voices: balance_voices(fade_voices(controls.pad_voices(), share)),
            solo: controls.solo(),
        }
    }

    /// 0 の所は、値を 1 ビットも変えない。
    fn add(&mut self, offsets: &[f32; Destination::ALL.len()]) {
        for (value, offset) in self.modulation.iter_mut().zip(offsets) {
            if *offset != 0.0 {
                *value = (*value + offset).clamp(-1.0, 1.0);
            }
        }
    }

    fn get(&self, destination: Destination) -> f32 {
        self.modulation[destination as usize]
    }
}

/// 声部の数が変わっても、和音全体の大きさが変わらないようにそろえる。
/// 効きが弱い時は、いつもの声部に近づける。
fn fade_voices(given: [f32; MAX_PAD_VOICES], share: f32) -> [f32; MAX_PAD_VOICES] {
    if share == 1.0 || given.iter().all(|v| *v <= 0.0) {
        return given;
    }
    std::array::from_fn(|i| {
        let usual = if i < DEFAULT_PAD_VOICES { 1.0 } else { 0.0 };
        given[i] * share + usual * (1.0 - share)
    })
}

fn balance_voices(given: [f32; MAX_PAD_VOICES]) -> ([f32; MAX_PAD_VOICES], usize) {
    let (mut levels, mut count) = (given, given.iter().filter(|v| **v > 0.0).count());
    if count == 0 {
        count = DEFAULT_PAD_VOICES;
        levels[..count].fill(1.0);
    } else if count < MIN_PAD_VOICES {
        count = MIN_PAD_VOICES;
        let strongest = levels.iter().copied().fold(0.0, f32::max);
        for level in levels[..count].iter_mut().filter(|v| **v == 0.0) {
            *level = strongest * 0.5;
        }
    }
    let power: f32 = levels[..count].iter().map(|v| v * v).sum();
    let gain = (DEFAULT_PAD_VOICES as f32 / power).sqrt();
    (levels.map(|v| v * gain), count)
}

fn volume_gain(modulation: f32) -> f32 {
    1.0 + modulation * if modulation < 0.0 { 1.0 } else { VOLUME_BOOST }
}

fn send_amount(base: f32, modulation: f32) -> f32 {
    if modulation < 0.0 {
        base * (1.0 + modulation)
    } else {
        base + modulation * SEND_BOOST
    }
}

fn tempo_ratio(modulation: f32) -> f32 {
    1.0 + modulation
        * if modulation < 0.0 {
            TEMPO_DOWN
        } else {
            TEMPO_UP
        }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ranges_match_the_specification() {
        let near = |a: f32, b: f32| assert!((a - b).abs() < 1e-6, "{a} != {b}");
        for (modulation, tempo, volume) in [(-1.0, 0.6, 0.0), (0.0, 1.0, 1.0), (1.0, 1.6, 2.0)] {
            near(tempo_ratio(modulation), tempo);
            near(volume_gain(modulation), volume);
        }
        near(send_amount(0.4, -1.0), 0.0);
        near(send_amount(0.4, 0.0), 0.4);
    }

    #[test]
    fn chord_loudness_does_not_depend_on_the_number_of_voices() {
        for given in [
            [0.0; 6],
            [0.9, 0.0, 0.0, 0.0, 0.0, 0.0],
            [0.9, 0.5, 0.3, 0.2, 0.1, 0.1],
        ] {
            let (levels, count) = balance_voices(given);
            assert!((MIN_PAD_VOICES..=MAX_PAD_VOICES).contains(&count));
            assert!(levels[..count].iter().all(|v| *v > 0.0));
            assert!(levels[count..].iter().all(|v| *v == 0.0));
            let power: f32 = levels.iter().map(|v| v * v).sum();
            assert!((power - 4.0).abs() < 1e-4);
        }
    }
}

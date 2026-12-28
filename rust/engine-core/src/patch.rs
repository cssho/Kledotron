//! 1 曲分の音の設定。JSON から読み、音声側へは固定長の数値の並びとして渡す。

use crate::harmony::{MODE_NAMES, QUALITY_NAMES};
use crate::sampler::sample_id;
use crate::variation::VARIATION_NAMES;
use bytemuck::{Pod, Zeroable};
use serde::Deserialize;

pub const MAX_CHORDS: usize = 8;
pub const MAX_STEPS: usize = 32;
pub const DRUMS: usize = 6;
/// 1 つのパッチに入れられる、録った音やファイルの音の数。
pub const SAMPLES: usize = 2;
const SAMPLE_MODE_NAMES: [&str; 3] = ["hit", "sing", "flow"];
const MELODY_NAMES: [&str; 3] = ["safe", "scale", "miyako"];
const NOTE_NAMES: [&str; 12] = [
    "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B",
];

/// すべての項目を 4 バイトの数値だけにして、隙間なく並べる。
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
#[repr(C)]
pub struct Patch {
    pub tempo: f32,
    /// 16 分音符の裏を遅らせる割合。
    pub swing: f32,
    pub root: i32,
    pub mode: u32,
    /// メロディの経過音に使う音。0 なら安全な 5 音、1 ならスケールの全部、2 なら都節音階。
    pub melody: u32,
    /// 時間とともに変わる大きさ。[`VARIATION_NAMES`] の番号で、0 なら変えない。
    pub variation: u32,
    pub chord_count: u32,
    pub chords: [ChordStep; MAX_CHORDS],
    pub arp_len: u32,
    pub arp: [ArpStep; MAX_STEPS],
    pub bass_len: u32,
    pub bass: [BassStep; MAX_STEPS],
    pub wobble_len: u32,
    /// そのステップから始まるうねりの、1 回の長さ(16 分音符の数)。0 は、前のうねりを続ける。
    pub wobble: [f32; MAX_STEPS],
    /// 楽器ごとの、くり返しの長さ。
    pub drum_len: [u32; DRUMS],
    /// キック、スネア、ハイハットの順の、ステップごとの強さ。0 は休み。
    pub drums: [[f32; MAX_STEPS]; DRUMS],
    pub pad_sound: PadSound,
    pub arp_sound: ArpSound,
    pub drum_sound: DrumSound,
    pub bass_sound: BassSound,
    pub samples: [SampleSlot; SAMPLES],
    pub effects: Effects,
    /// 何曲目か。`Controls` が付ける。前と同じなら、曲を頭に戻さない。
    pub(crate) song: u32,
}

/// 録った音やファイルの音と、その鳴らし方。
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
#[repr(C)]
pub struct SampleSlot {
    /// 名前から作った番号。0 なら使わない。
    pub id: u32,
    /// 鳴らし方。[`SampleSlot::HIT`] など。
    pub mode: u32,
    pub sound: SampleSound,
    pub len: u32,
    /// ステップごとの強さ。0 は休み。
    pub steps: [f32; MAX_STEPS],
}

impl SampleSlot {
    /// ステップで鳴らす。
    pub const HIT: u32 = 0;
    /// ステップで、いちばん近いコードトーンに高さを合わせて鳴らす。
    pub const SING: u32 = 1;
    /// 拍に合わせず、くり返して流す。
    pub const FLOW: u32 = 2;
}

#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
#[repr(C)]
pub struct ChordStep {
    /// 0 始まりの度数。
    pub degree: i32,
    /// ルートを半音でずらす量。
    pub shift: i32,
    /// 0 ならスケールの音を重ねる。1 以上なら [`QUALITY_NAMES`] の番号に 1 を足した値。
    pub quality: u32,
    pub tones: u32,
    pub beats: u32,
}

#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
#[repr(C)]
pub struct ArpStep {
    pub kind: u32,
    /// 下から何番目のコードトーンか。
    pub index: i32,
}

impl ArpStep {
    pub const REST: u32 = 0;
    pub const CHORD: u32 = 1;
    /// `index` 番目のコードトーンの、1 つ上の経過音。
    pub const PASSING: u32 = 2;
    /// コードトーンを半音下げる。5 度につけると、不安定な響きになる。
    pub const FLAT: u32 = 3;
    /// `index` 番目から上へ 3 つのコードトーンを、同時に打つ。
    pub const STAB: u32 = 4;
}

#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
#[repr(C)]
pub struct BassStep {
    pub kind: u32,
    /// コードのルートから、スケールを何段上がるか。
    pub degree: i32,
    /// さらに半音でずらす量。
    pub shift: i32,
}

impl BassStep {
    pub const REST: u32 = 0;
    pub const HIT: u32 = 1;
    /// 前の音を切らずに、高さだけを滑らせる。
    pub const SLIDE: u32 = 2;
    /// 前の音を伸ばす。
    pub const HOLD: u32 = 3;
}

/// 残りがこれより小さくなったら、目標の値に合わせる。範囲の幅に対する割合。
const SNAP: f32 = 1.0e-4;

/// 数値だけの設定。JSON で省いた項目は初期値になり、範囲の外の値は端に収める。
macro_rules! sound {
    ($(#[$meta:meta])* $name:ident { $($(#[$field_meta:meta])* $field:ident: $default:expr, $min:expr, $max:expr;)* }) => {
        $(#[$meta])*
        #[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable, Deserialize)]
        #[serde(default, deny_unknown_fields)]
        #[repr(C)]
        pub struct $name { $($(#[$field_meta])* pub $field: f32,)* }

        impl Default for $name {
            fn default() -> Self {
                Self { $($field: $default,)* }
            }
        }

        impl $name {
            fn clamped(self) -> Self {
                Self { $($field: self.$field.clamp($min, $max),)* }
            }

            /// `target` へ `rate` の割合だけ近づける。十分に近ければ一致させる。
            fn approach(&mut self, target: &Self, rate: f32) {
                $(
                    let distance = target.$field - self.$field;
                    if distance.abs() <= ($max - $min) * SNAP {
                        self.$field = target.$field;
                    } else {
                        self.$field += distance * rate;
                    }
                )*
            }
        }
    };
}

sound!(PadSound {
    level: 0.5, 0.0, 1.0;
    attack: 0.8, 0.01, 8.0;
    release: 1.5, 0.05, 10.0;
    cutoff: 900.0, 80.0, 12_000.0;
    /// 小さいほど、カットオフ付近が強調される。
    damping: 1.2, 0.3, 2.0;
    /// 和音を積み始める高さ(MIDI ノート番号)。
    register: 57.0, 48.0, 72.0;
    /// 2 つの波形のずれ(半音)。
    detune: 0.12, 0.0, 0.5;
    /// 0 で明るいノコギリ波、1 で丸い三角波。
    soft: 0.0, 0.0, 1.0;
    delay: 0.0, 0.0, 1.0;
    reverb: 0.4, 0.0, 1.0;
});

sound!(ArpSound {
    level: 0.5, 0.0, 1.0;
    attack: 0.004, 0.002, 1.0;
    decay: 0.25, 0.03, 4.0;
    cutoff: 350.0, 80.0, 12_000.0;
    /// 音の出だしでフィルターが開く幅(Hz)。
    sweep: 2600.0, 0.0, 12_000.0;
    damping: 1.2, 0.3, 2.0;
    register: 57.0, 45.0, 81.0;
    soft: 0.0, 0.0, 1.0;
    /// 1 オクターブ下の音を混ぜる量。
    sub: 0.0, 0.0, 1.0;
    /// 発振器の音を、はじいた弦の音に置き換える量。
    pluck: 0.0, 0.0, 1.0;
    /// 音ごとの左右の広がり。
    width: 0.4, 0.0, 1.0;
    delay: 0.3, 0.0, 1.0;
    reverb: 0.2, 0.0, 1.0;
});

sound!(DrumSound {
    level: 0.5, 0.0, 1.0;
    cutoff: 12_000.0, 200.0, 18_000.0;
    kick: 1.0, 0.0, 1.0;
    snare: 0.7, 0.0, 1.0;
    hat: 0.4, 0.0, 1.0;
    kick_decay: 0.22, 0.03, 1.0;
    snare_decay: 0.14, 0.02, 1.0;
    hat_decay: 0.035, 0.005, 0.5;
    delay: 0.0, 0.0, 1.0;
    reverb: 0.1, 0.0, 1.0;
    clap: 0.6, 0.0, 1.0;
    clap_decay: 0.12, 0.02, 1.0;
    open_hat: 0.4, 0.0, 1.0;
    open_hat_decay: 0.25, 0.03, 1.5;
    cowbell: 0.4, 0.0, 1.0;
    cowbell_decay: 0.12, 0.02, 1.0;
    /// キックが落ち着く高さ(Hz)。
    kick_tone: 50.0, 30.0, 120.0;
    /// キックの出だしが高くなる幅(Hz)。
    kick_sweep: 260.0, 0.0, 600.0;
    /// カウベルの、2 つの音の高い方(Hz)。低い方は、比を保って付いてくる。
    cowbell_tone: 800.0, 500.0, 1200.0;
    /// スネアに重ねる、2 つめの胴の音。
    snare_ring: 0.0, 0.0, 1.0;
    /// ハイハットを、雑音から、ずれた矩形波を重ねた金属の音へ近づける量。
    hat_metal: 0.0, 0.0, 1.0;
});

sound!(BassSound {
    level: 0.5, 0.0, 1.0;
    attack: 0.004, 0.002, 0.5;
    /// 鳴り始めてから、`sustain` の大きさに落ち着くまで。
    decay: 0.5, 0.03, 8.0;
    /// 伸ばしている間の大きさ。0 なら、伸ばしても消えていく。
    sustain: 0.6, 0.0, 1.0;
    release: 0.06, 0.01, 2.0;
    cutoff: 400.0, 40.0, 12_000.0;
    /// 音の出だしでフィルターが開く幅(Hz)。
    sweep: 600.0, 0.0, 12_000.0;
    damping: 1.2, 0.3, 2.0;
    register: 28.0, 24.0, 48.0;
    /// 2 つの波形のずれ(半音)。
    detune: 0.1, 0.0, 1.0;
    soft: 0.0, 0.0, 1.0;
    /// 低いサイン波を混ぜる量。
    sub: 0.5, 0.0, 1.0;
    drive: 0.0, 0.0, 1.0;
    /// 高さを滑らせる時間。
    glide: 0.08, 0.005, 1.0;
    /// フィルターが開いたり閉じたりする深さ。
    wobble: 0.0, 0.0, 1.0;
    /// うねり 1 回の長さ(16 分音符の数)。
    wobble_steps: 4.0, 1.0, 16.0;
    /// 周波数の変調で、金属的にうなる量。
    growl: 0.0, 0.0, 1.0;
    /// うねりに合わせて口を動かすような、声に近い響きの量。
    vowel: 0.0, 0.0, 1.0;
    delay: 0.0, 0.0, 1.0;
    reverb: 0.0, 0.0, 1.0;
});

sound!(SampleSound {
    level: 0.6, 0.0, 1.0;
    /// 使う範囲の両端。音全体の長さに対する割合。
    start: 0.0, 0.0, 1.0;
    end: 1.0, 0.0, 1.0;
    /// 高さをずらす量(半音)。長さも一緒に変わる。
    pitch: 0.0, -24.0, 24.0;
    /// もとの音の高さ(MIDI ノート番号)。歌わせる時に使う。
    root: 60.0, 24.0, 96.0;
    cutoff: 18_000.0, 200.0, 18_000.0;
    /// 小さくなって消えるまで。いちばん長くすると、弱めずに最後まで鳴らす。
    decay: 8.0, 0.02, 8.0;
    /// 0.5 以上なら、後ろから鳴らす。
    reverse: 0.0, 0.0, 1.0;
    delay: 0.0, 0.0, 1.0;
    reverb: 0.15, 0.0, 1.0;
});

sound!(Effects {
    /// くり返しの間隔(16 分音符の数)。
    delay_steps: 3.0, 1.0, 8.0;
    delay_feedback: 0.4, 0.0, 0.85;
    /// くり返すたびに、これより高い音を削る(Hz)。
    delay_cutoff: 3500.0, 300.0, 16_000.0;
    reverb_level: 0.6, 0.0, 1.0;
    /// 残響が 60 dB 小さくなるまでの秒数。
    reverb_seconds: 2.5, 0.3, 12.0;
    reverb_cutoff: 5000.0, 500.0, 16_000.0;
    /// マイクの声を、コードの和音で歌わせる大きさ。
    vocoder: 0.0, 0.0, 1.0;
    drive: 0.0, 0.0, 1.0;
    crush: 0.0, 0.0, 1.0;
    chorus: 0.0, 0.0, 1.0;
    phaser: 0.0, 0.0, 1.0;
    /// うねり 1 回の長さ(16 分音符の数)。
    phaser_steps: 16.0, 1.0, 32.0;
    /// 音を拍に合わせて刻む深さ。
    gate: 0.0, 0.0, 1.0;
    /// 開いて閉じるまでの長さ(16 分音符の数)。
    gate_steps: 2.0, 1.0, 8.0;
});

/// 音色の部分。曲の途中で変えると、拍を待たずに滑らかに移る。
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Timbre {
    pub pad: PadSound,
    pub arp: ArpSound,
    pub drums: DrumSound,
    pub bass: BassSound,
    pub samples: [SampleSound; SAMPLES],
    pub effects: Effects,
}

impl Timbre {
    /// `target` へ近づける。高さとくり返しの間隔は、途中の値に意味がないので動かさない。
    pub fn approach(&mut self, target: &Self, rate: f32) {
        let before = *self;
        self.pad.approach(&target.pad, rate);
        self.arp.approach(&target.arp, rate);
        self.drums.approach(&target.drums, rate);
        self.bass.approach(&target.bass, rate);
        self.effects.approach(&target.effects, rate);
        for (now, target) in self.samples.iter_mut().zip(&target.samples) {
            now.approach(target, rate);
            // 鳴らし始めにだけ読む値は、すぐに合わせる。
            *now = SampleSound {
                level: now.level,
                cutoff: now.cutoff,
                delay: now.delay,
                reverb: now.reverb,
                ..*target
            };
        }
        self.pad.register = before.pad.register;
        self.arp.register = before.arp.register;
        self.bass.register = before.bass.register;
        self.bass.wobble_steps = before.bass.wobble_steps;
        self.effects.delay_steps = before.effects.delay_steps;
        self.effects.phaser_steps = target.effects.phaser_steps;
        self.effects.gate_steps = target.effects.gate_steps;
    }
}

impl Patch {
    pub(crate) fn timbre(&self) -> Timbre {
        Timbre {
            pad: self.pad_sound,
            arp: self.arp_sound,
            drums: self.drum_sound,
            bass: self.bass_sound,
            samples: self.samples.map(|s| s.sound),
            effects: self.effects,
        }
    }

    pub(crate) fn set_timbre(&mut self, timbre: &Timbre) {
        self.pad_sound = timbre.pad;
        self.arp_sound = timbre.arp;
        self.drum_sound = timbre.drums;
        self.bass_sound = timbre.bass;
        for (slot, sound) in self.samples.iter_mut().zip(timbre.samples) {
            slot.sound = sound;
        }
        self.effects = timbre.effects;
    }

    /// パッチの `sound` の部分を読む。
    pub fn from_json(json: &str) -> Result<Self, String> {
        serde_json::from_str::<SoundJson>(json)
            .map_err(|e| e.to_string())?
            .into_patch()
    }

    /// 曲の頭から `position` ステップの所が、うねり 1 回の中のどこか(0〜1)。
    pub fn wobble_turn(&self, position: f64) -> f32 {
        let written = &self.wobble[..self.wobble_len as usize];
        let scale = f64::from(self.bass_sound.wobble_steps.max(0.5));
        let step = position as u64;
        for back in 0..=step.min(written.len() as u64 - 1) {
            let start = step - back;
            let steps = written[(start % written.len() as u64) as usize];
            if steps > 0.0 {
                let length = f64::from(steps) * scale / 4.0;
                return ((position - start as f64) / length).fract() as f32;
            }
        }
        (position / scale).fract() as f32
    }

    /// 曲の先頭から数えた拍で鳴るコードと、そのコードの何拍目か。
    pub fn chord_at(&self, beat: u64) -> (&ChordStep, u64) {
        let chords = &self.chords[..self.chord_count as usize];
        let total: u64 = chords.iter().map(|c| u64::from(c.beats)).sum();
        let mut left = beat % total;
        for chord in chords {
            let beats = u64::from(chord.beats);
            if left < beats {
                return (chord, left);
            }
            left -= beats;
        }
        unreachable!("the remainder is always inside the progression")
    }
}

impl Default for Patch {
    /// パッチがまだ届いていない時の音。
    fn default() -> Self {
        SoundJson::default()
            .into_patch()
            .expect("the default patch is valid")
    }
}

#[derive(Deserialize)]
#[serde(default, deny_unknown_fields)]
struct SoundJson {
    tempo: f32,
    swing: f32,
    root: String,
    mode: String,
    melody: String,
    variation: String,
    chords: Vec<ChordJson>,
    patterns: PatternsJson,
    pad: PadSound,
    arp: ArpSound,
    drums: DrumSound,
    bass: BassSound,
    samples: Vec<SampleJson>,
    effects: Effects,
}

#[derive(Deserialize)]
#[serde(default, deny_unknown_fields)]
struct SampleJson {
    /// 音の名前。空なら使わない。
    name: String,
    /// 画面に出す名前。音には使わない。
    #[serde(rename = "label")]
    _label: String,
    mode: String,
    sound: SampleSound,
}

impl Default for SampleJson {
    fn default() -> Self {
        Self {
            name: String::new(),
            _label: String::new(),
            mode: SAMPLE_MODE_NAMES[0].into(),
            sound: SampleSound::default(),
        }
    }
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct ChordJson {
    /// 1 始まりの度数。
    degree: i32,
    /// `quality` がある時は使わない。
    tones: u32,
    /// 長さは、小節(4 拍)と拍を足したもの。片方は省ける。
    #[serde(default)]
    bars: u32,
    #[serde(default)]
    beats: u32,
    /// ルートを半音上げるなら 1、下げるなら -1。
    #[serde(default)]
    shift: i32,
    /// コードの種類。省くと、スケールの音を `tones` 個重ねる。
    #[serde(default)]
    quality: Option<String>,
}

/// 16 分音符ごとの並び。長さは 1〜32 で、並びごとに違ってよい。
#[derive(Default, Deserialize)]
#[serde(default, deny_unknown_fields)]
struct PatternsJson {
    /// 空白で区切る。数字はコードトーンの番号、末尾の `+` は経過音、`b` は半音下、`.` は休み。
    arp: String,
    /// 空白で区切る。数字はコードのルートから上がる段数で、`7` が 1 オクターブ上。末尾の `b` は半音下げる。
    /// 頭の `~` は滑らせる、`-` は前の音を伸ばす、`.` は休み。
    bass: String,
    /// 空白で区切る。数字は、そこから始まるうねり 1 回の長さ(16 分音符の数)で、`wobble_steps` が 4 の時の値。
    /// `.` は前のうねりを続ける。空なら、ずっと `wobble_steps` の長さでうねる。
    wobble: String,
    /// 1 文字が 1 ステップ。`X` 強い、`x` 普通、`o` 弱い、`.` 休み。
    kick: String,
    snare: String,
    hat: String,
    clap: String,
    open_hat: String,
    cowbell: String,
    sample_1: String,
    sample_2: String,
}

impl Default for SoundJson {
    fn default() -> Self {
        Self {
            tempo: 100.0,
            swing: 0.0,
            root: "A".into(),
            mode: "aeolian".into(),
            melody: MELODY_NAMES[0].into(),
            variation: VARIATION_NAMES[0].into(),
            chords: vec![ChordJson {
                degree: 1,
                tones: 3,
                bars: 1,
                beats: 0,
                shift: 0,
                quality: None,
            }],
            patterns: PatternsJson {
                arp: "0 . 1 . 2 . 3 . 2 . 1 . 2 . 1 .".into(),
                ..PatternsJson::default()
            },
            pad: PadSound::default(),
            arp: ArpSound::default(),
            drums: DrumSound::default(),
            bass: BassSound::default(),
            samples: Vec::new(),
            effects: Effects::default(),
        }
    }
}

impl SoundJson {
    fn into_patch(self) -> Result<Patch, String> {
        let mut patch = Patch::zeroed();
        patch.tempo = self.tempo.clamp(40.0, 180.0);
        patch.swing = self.swing.clamp(0.0, 0.5);
        patch.root = position(&NOTE_NAMES, &self.root)? as i32;
        patch.mode = position(&MODE_NAMES, &self.mode)? as u32;
        patch.melody = position(&MELODY_NAMES, &self.melody)? as u32;
        patch.variation = position(&VARIATION_NAMES, &self.variation)? as u32;

        if !(1..=MAX_CHORDS).contains(&self.chords.len()) {
            return Err(format!("{} chords", self.chords.len()));
        }
        patch.chord_count = self.chords.len() as u32;
        for (step, chord) in patch.chords.iter_mut().zip(&self.chords) {
            let beats = chord.bars.saturating_mul(4).saturating_add(chord.beats);
            if !(1..=7).contains(&chord.degree)
                || !(3..=5).contains(&chord.tones)
                || !(1..=64).contains(&beats)
                || !(-1..=1).contains(&chord.shift)
            {
                return Err("chord out of range".into());
            }
            let quality = match &chord.quality {
                Some(name) => position(&QUALITY_NAMES, name)? as u32 + 1,
                None => 0,
            };
            *step = ChordStep {
                degree: chord.degree - 1,
                shift: chord.shift,
                quality,
                tones: chord.tones,
                beats,
            };
        }

        let mut arp = self.patterns.arp.split_whitespace().map(parse_arp_step);
        patch.arp_len = fill(&mut patch.arp, &mut arp)?;
        let mut bass = self.patterns.bass.split_whitespace().map(parse_bass_step);
        patch.bass_len = fill(&mut patch.bass, &mut bass)?;
        let mut wobble = self.patterns.wobble.split_whitespace().map(parse_wobble);
        patch.wobble_len = fill(&mut patch.wobble, &mut wobble)?;
        let drums = [
            &self.patterns.kick,
            &self.patterns.snare,
            &self.patterns.hat,
            &self.patterns.clap,
            &self.patterns.open_hat,
            &self.patterns.cowbell,
        ];
        let rows = patch.drums.iter_mut().zip(&mut patch.drum_len);
        for ((row, len), pattern) in rows.zip(drums) {
            *len = fill(row, &mut pattern.chars().map(parse_drum_step))?;
        }

        if self.samples.len() > SAMPLES {
            return Err(format!("{} samples", self.samples.len()));
        }
        let patterns = [&self.patterns.sample_1, &self.patterns.sample_2];
        for (index, (slot, pattern)) in patch.samples.iter_mut().zip(patterns).enumerate() {
            let empty = SampleJson::default();
            let written = self.samples.get(index).unwrap_or(&empty);
            slot.id = sample_id(&written.name);
            slot.mode = position(&SAMPLE_MODE_NAMES, &written.mode)? as u32;
            slot.sound = written.sound.clamped();
            let mut steps = pattern.chars().map(parse_drum_step);
            slot.len = fill(&mut slot.steps, &mut steps)?;
        }

        patch.pad_sound = self.pad.clamped();
        patch.arp_sound = self.arp.clamped();
        patch.drum_sound = self.drums.clamped();
        patch.bass_sound = self.bass.clamped();
        patch.effects = self.effects.clamped();
        Ok(patch)
    }
}

fn position(names: &[&str], name: &str) -> Result<usize, String> {
    names
        .iter()
        .position(|n| *n == name)
        .ok_or_else(|| format!("unknown name: {name}"))
}

/// 並びを書き込んで、長さを返す。空なら、休みだけの 16 ステップになる。
fn fill<T>(
    row: &mut [T],
    steps: &mut dyn Iterator<Item = Result<T, String>>,
) -> Result<u32, String> {
    let mut len = 0;
    for step in steps {
        *row.get_mut(len).ok_or("pattern too long")? = step?;
        len += 1;
    }
    Ok(if len == 0 { 16 } else { len as u32 })
}

fn parse_bass_step(token: &str) -> Result<BassStep, String> {
    let step = |kind, degree, shift| BassStep {
        kind,
        degree,
        shift,
    };
    match token {
        "." => return Ok(BassStep::zeroed()),
        "-" => return Ok(step(BassStep::HOLD, 0, 0)),
        _ => {}
    }
    let (rest, kind) = match token.strip_prefix('~') {
        Some(rest) => (rest, BassStep::SLIDE),
        None => (token, BassStep::HIT),
    };
    let (digits, shift) = match rest.strip_suffix('b') {
        Some(digits) => (digits, -1),
        None => (rest, 0),
    };
    match digits.parse() {
        Ok(degree @ 0..=14) => Ok(step(kind, degree, shift)),
        _ => Err(format!("unknown bass step: {token}")),
    }
}

fn parse_wobble(token: &str) -> Result<f32, String> {
    if token == "." {
        return Ok(0.0);
    }
    match token.parse() {
        Ok(steps) if (0.5..=16.0).contains(&steps) => Ok(steps),
        _ => Err(format!("bad wobble: {token}")),
    }
}

fn parse_arp_step(token: &str) -> Result<ArpStep, String> {
    if token == "." {
        return Ok(ArpStep::zeroed());
    }
    let (digits, kind) = if let Some(digits) = token.strip_suffix('+') {
        (digits, ArpStep::PASSING)
    } else if let Some(digits) = token.strip_suffix('b') {
        (digits, ArpStep::FLAT)
    } else if let Some(digits) = token.strip_suffix('*') {
        (digits, ArpStep::STAB)
    } else {
        (token, ArpStep::CHORD)
    };
    match digits.parse() {
        Ok(index @ -7..=9) => Ok(ArpStep { kind, index }),
        _ => Err(format!("bad arpeggio step: {token}")),
    }
}

fn parse_drum_step(c: char) -> Result<f32, String> {
    match c {
        'X' => Ok(1.0),
        'x' => Ok(0.7),
        'o' => Ok(0.4),
        '.' => Ok(0.0),
        _ => Err(format!("bad drum step: {c}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn omitted_items_use_defaults_and_extremes_are_limited() {
        assert_eq!(Patch::from_json("{}"), Ok(Patch::default()));
        let patch = Patch::from_json(r#"{"pad":{"level":9},"effects":{"delay_feedback":2}}"#);
        let patch = patch.unwrap();
        assert_eq!(patch.pad_sound.level, 1.0);
        assert_eq!(patch.effects.delay_feedback, 0.85);
    }

    #[test]
    fn written_wobbles_start_open_and_change_speed() {
        let json = r#"{"bass":{"wobble_steps":4},"patterns":{"wobble":"4 . . . 2 . 1 ."}}"#;
        let patch = Patch::from_json(json).unwrap();
        let turns =
            [0.0, 1.0, 3.0, 4.0, 5.0, 6.0, 6.5, 7.25, 8.0, 12.5].map(|p| patch.wobble_turn(p));
        assert_eq!(
            turns,
            [0.0, 0.25, 0.75, 0.0, 0.5, 0.0, 0.5, 0.25, 0.0, 0.25]
        );

        // 書いていなければ、曲の頭から同じ長さでくり返す。
        let plain = Patch::from_json(r#"{"bass":{"wobble_steps":6}}"#).unwrap();
        assert_eq!(plain.wobble_turn(21.0), 0.5);
        assert!(Patch::from_json(r#"{"patterns":{"wobble":"0"}}"#).is_err());
    }

    #[test]
    fn bad_patches_are_rejected() {
        for json in [
            "",
            r#"{"unknown":1}"#,
            r#"{"root":"H"}"#,
            r#"{"chords":[]}"#,
            r#"{"chords":[{"degree":8,"tones":3,"bars":1}]}"#,
            r#"{"chords":[{"degree":1,"tones":3,"bars":0}]}"#,
            r#"{"chords":[{"degree":1,"tones":3,"bars":1,"shift":2}]}"#,
            r#"{"chords":[{"degree":1,"tones":3,"bars":1,"quality":"m9"}]}"#,
            r#"{"melody":"all"}"#,
            r#"{"variation":"huge"}"#,
            r#"{"samples":[{},{},{}]}"#,
            r#"{"samples":[{"file":"a"}]}"#,
            r#"{"samples":[{"mode":"shout"}]}"#,
            r#"{"patterns":{"sample_1":"x?"}}"#,
            r#"{"patterns":{"kick":"................................."}}"#,
            r#"{"patterns":{"arp":"a . . . . . . . . . . . . . . ."}}"#,
        ] {
            assert!(Patch::from_json(json).is_err(), "{json}");
        }
    }

    #[test]
    fn each_pattern_keeps_its_own_length() {
        let json = r#"{"patterns":{"arp":"0 1 2","kick":"X...x","snare":"","hat":"o.o.o.o"}}"#;
        let patch = Patch::from_json(json).unwrap();
        assert_eq!((patch.arp_len, &patch.drum_len[..3]), (3, &[5, 16, 7][..]));
    }

    #[test]
    fn progression_loops() {
        let json =
            r#"{"chords":[{"degree":1,"tones":3,"bars":2},{"degree":6,"tones":4,"bars":1}]}"#;
        let patch = Patch::from_json(json).unwrap();
        let degrees: Vec<_> = (0..6).map(|bar| patch.chord_at(bar * 4).0.degree).collect();
        assert_eq!(degrees, [0, 0, 5, 0, 0, 5]);
        assert_eq!(patch.chord_at(4 * 4).1, 4);
    }

    #[test]
    fn a_chord_can_be_shorter_than_a_bar() {
        let json = r#"{"chords":[{"degree":1,"tones":3,"beats":3},{"degree":6,"tones":4,"beats":1},
            {"degree":2,"tones":3,"bars":1,"beats":2}]}"#;
        let patch = Patch::from_json(json).unwrap();
        let degrees: Vec<_> = (0..11).map(|b| patch.chord_at(b).0.degree).collect();
        assert_eq!(degrees, [0, 0, 0, 5, 1, 1, 1, 1, 1, 1, 0]);
    }
}

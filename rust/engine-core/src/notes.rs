//! 鳴らした音を、MIDI で外へ送るために書き出す。メモリ確保、ロック、入出力をしない。

use crate::harmony::MAX_PAD_VOICES;
use crate::patch::{DRUMS, SAMPLES};

const PAD_CHANNEL: u8 = 0;
const ARP_CHANNEL: u8 = 1;
const BASS_CHANNEL: u8 = 2;
const SAMPLE_CHANNEL: u8 = 3;
const DRUM_CHANNEL: u8 = 9;
/// General MIDI での、キック、スネア、ハイハット、クラップ、オープンハット、カウベルの番号。
const DRUM_NOTES: [u8; DRUMS] = [36, 38, 42, 39, 46, 56];
const DRUM_SECONDS: f32 = 0.05;

const NOTE_ON: u8 = 0x90;
const NOTE_OFF: u8 = 0x80;
/// 一度の `render` で書き出せる数。あふれる時は、鳴らす方だけを捨てる。
const CAPACITY: usize = 128;
/// 止める音のために空けておく数。一度に鳴っている音の数より多い。
const RESERVED: usize = 32;

/// MIDI のメッセージと、それが起きたフレーム(`render` の先頭から数える)。
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct NoteEvent {
    pub frame: u32,
    pub message: [u8; 3],
}

pub(crate) struct Notes {
    events: [NoteEvent; CAPACITY],
    len: usize,
    frame: u32,
    sample_rate: f32,
    pad: [Held; MAX_PAD_VOICES],
    /// アルペジオの音と、1 オクターブ上に重ねる音。
    arp: [Held; 4],
    drums: [Held; DRUMS],
    bass: Option<u8>,
    /// 歌わせているサンプル。
    samples: [Held; SAMPLES],
}

/// 鳴っている音。`frames_left` が 0 になったら止める。
#[derive(Clone, Copy, Default)]
struct Held {
    note: Option<u8>,
    frames_left: u32,
}

impl Notes {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            events: [NoteEvent {
                frame: 0,
                message: [0; 3],
            }; CAPACITY],
            len: 0,
            frame: 0,
            sample_rate,
            pad: [Held::default(); MAX_PAD_VOICES],
            arp: [Held::default(); 4],
            drums: [Held::default(); DRUMS],
            bass: None,
            samples: [Held::default(); SAMPLES],
        }
    }

    pub fn events(&self) -> &[NoteEvent] {
        &self.events[..self.len]
    }

    /// 今鳴っているパッドの音を、鳴らした時と同じメッセージで返す。
    pub fn held_pad(&self) -> impl Iterator<Item = [u8; 3]> + '_ {
        let notes = self.pad.iter().filter_map(|held| held.note);
        notes.map(|note| [NOTE_ON | PAD_CHANNEL, note, 100])
    }

    /// 新しい `render` を始める。
    pub fn begin(&mut self) {
        self.len = 0;
        self.frame = 0;
    }

    /// 1 フレーム進め、時間の来た音を止める。
    pub fn advance(&mut self) {
        self.frame += 1;
        for i in 0..self.arp.len() {
            if self.arp[i].is_over() {
                let note = self.arp[i].note.take();
                self.stop(ARP_CHANNEL, note);
            }
        }
        for i in 0..self.drums.len() {
            if self.drums[i].is_over() {
                let note = self.drums[i].note.take();
                self.stop(DRUM_CHANNEL, note);
            }
        }
        for i in 0..self.samples.len() {
            if self.samples[i].is_over() {
                let note = self.samples[i].note.take();
                self.stop(SAMPLE_CHANNEL, note);
            }
        }
    }

    /// 和音を変える。同じ音が続く声部は、鳴らし直す時以外はそのまま伸ばす。
    pub fn pad(
        &mut self,
        notes: &[i32; MAX_PAD_VOICES],
        levels: &[f32; MAX_PAD_VOICES],
        restrike: bool,
    ) {
        let next: [Option<u8>; MAX_PAD_VOICES] =
            std::array::from_fn(|i| midi_note(notes[i]).filter(|_| levels[i] > 0.0));
        let keeps = |held: &Held, next: Option<u8>| !restrike && held.note == next;
        // 別の声部が同じ音へ移ることがあるので、先に全部止める。
        for (i, next) in next.into_iter().enumerate() {
            if !keeps(&self.pad[i], next) {
                let note = self.pad[i].note.take();
                self.stop(PAD_CHANNEL, note);
            }
        }
        for (i, next) in next.into_iter().enumerate() {
            if self.pad[i].note.is_none() {
                self.pad[i].note = self.start(PAD_CHANNEL, next, levels[i] * 0.8);
            }
        }
    }

    pub fn rest_pad(&mut self) {
        for i in 0..self.pad.len() {
            let note = self.pad[i].note.take();
            self.stop(PAD_CHANNEL, note);
        }
    }

    pub fn arpeggio(&mut self, note: i32, velocity: f32, seconds: f32) {
        self.rest_arpeggio();
        self.arp[0] = self.start_for(ARP_CHANNEL, midi_note(note), velocity * 0.85, seconds);
    }

    /// 1 オクターブ上に重ねる音。[`Self::arpeggio`] のすぐ後に呼ぶ。
    pub fn double(&mut self, note: i32, velocity: f32, seconds: f32) {
        self.arp[1] = self.start_for(ARP_CHANNEL, midi_note(note), velocity * 0.5, seconds);
    }

    /// 和音として同時に打つ、残りの音。[`Self::arpeggio`] のすぐ後に呼ぶ。
    pub fn stab(&mut self, notes: [i32; 2], velocity: f32, seconds: f32) {
        for (held, note) in [2, 3].into_iter().zip(notes) {
            self.arp[held] = self.start_for(ARP_CHANNEL, midi_note(note), velocity * 0.85, seconds);
        }
    }

    /// 前の音を止めて、次に [`Self::rest_bass`] を呼ぶまで伸ばす。
    pub fn bass(&mut self, note: i32, velocity: f32) {
        self.rest_bass();
        self.bass = self.start(BASS_CHANNEL, midi_note(note), velocity * 0.9);
    }

    pub fn rest_bass(&mut self) {
        let note = self.bass.take();
        self.stop(BASS_CHANNEL, note);
    }

    pub fn drum(&mut self, drum: usize, velocity: f32) {
        let note = self.drums[drum].note.take();
        self.stop(DRUM_CHANNEL, note);
        let note = Some(DRUM_NOTES[drum]);
        self.drums[drum] = self.start_for(DRUM_CHANNEL, note, velocity, DRUM_SECONDS);
    }

    pub fn sample(&mut self, index: usize, note: i32, velocity: f32, seconds: f32) {
        let held = self.samples[index].note.take();
        self.stop(SAMPLE_CHANNEL, held);
        // 2 つが同じ音を歌う時は、片方だけを送る。
        let note = midi_note(note).filter(|n| self.samples.iter().all(|s| s.note != Some(*n)));
        self.samples[index] = self.start_for(SAMPLE_CHANNEL, note, velocity, seconds);
    }

    /// 鳴っている音を全部止める。
    pub fn release_all(&mut self) {
        self.rest_pad();
        self.rest_arpeggio();
        self.rest_bass();
        for i in 0..self.drums.len() {
            let note = self.drums[i].note.take();
            self.stop(DRUM_CHANNEL, note);
        }
        for i in 0..self.samples.len() {
            let note = self.samples[i].note.take();
            self.stop(SAMPLE_CHANNEL, note);
        }
    }

    fn rest_arpeggio(&mut self) {
        for i in 0..self.arp.len() {
            let note = self.arp[i].note.take();
            self.stop(ARP_CHANNEL, note);
        }
    }

    fn start_for(&mut self, channel: u8, note: Option<u8>, velocity: f32, seconds: f32) -> Held {
        Held {
            note: self.start(channel, note, velocity),
            frames_left: ((seconds * self.sample_rate) as u32).max(1),
        }
    }

    /// 書き出せた時だけ、鳴らした音を返す。
    fn start(&mut self, channel: u8, note: Option<u8>, velocity: f32) -> Option<u8> {
        let note = note.filter(|_| self.len < CAPACITY - RESERVED)?;
        let velocity = (velocity * 127.0).clamp(1.0, 127.0) as u8;
        self.push([NOTE_ON | channel, note, velocity]);
        Some(note)
    }

    fn stop(&mut self, channel: u8, note: Option<u8>) {
        if let Some(note) = note {
            self.push([NOTE_OFF | channel, note, 0]);
        }
    }

    fn push(&mut self, message: [u8; 3]) {
        if let Some(slot) = self.events.get_mut(self.len) {
            *slot = NoteEvent {
                frame: self.frame,
                message,
            };
            self.len += 1;
        }
    }
}

impl Held {
    fn is_over(&mut self) -> bool {
        self.frames_left = self.frames_left.saturating_sub(1);
        self.note.is_some() && self.frames_left == 0
    }
}

fn midi_note(note: i32) -> Option<u8> {
    u8::try_from(note).ok().filter(|n| *n < 128)
}

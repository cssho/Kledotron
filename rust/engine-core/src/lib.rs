//! 音楽ロジックと音声処理。Android に依存せず、PC 上でテストできる。

mod arpeggio;
mod bass;
mod clock;
mod controls;
mod delay;
mod dsp;
mod ear;
mod engine;
mod harmony;
mod limiter;
mod listener;
mod loop_fade;
mod modulation;
mod note_queue;
mod notes;
mod pad;
mod patch;
mod percussion;
mod quantizer;
mod rain;
mod reverb;
mod sample_ring;
mod string;
mod variation;
mod vocoder;
mod voice;

pub use controls::{Controls, Part};
pub use ear::VoiceRing;
pub use engine::Engine;
pub use harmony::MAX_PAD_VOICES;
pub use listener::Listener;
pub use modulation::{Destination, ModMatrix, MAX_SOURCES};
pub use note_queue::{bar_message, NoteQueue, PlaybackClock, RELEASE_ALL};
pub use notes::NoteEvent;
pub use patch::Patch;
pub use sample_ring::{SampleRing, MAX_BLOCK};

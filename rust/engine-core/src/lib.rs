//! 音楽ロジックと音の合成。Android に依存しないので PC 上でテストできる。

mod clock;
mod engine;
mod modulation;
mod phrase;
mod quantizer;
mod voice;

pub use clock::Clock;
pub use engine::Engine;
pub use modulation::{Destination, ModMatrix, MAX_SOURCES};
pub use phrase::Phrase;
pub use quantizer::{midi_to_hz, Quantizer, Scale};
pub use voice::Voice;

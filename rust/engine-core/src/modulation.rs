use std::sync::atomic::{AtomicU32, Ordering};

pub const MAX_SOURCES: usize = 32;
const DESTINATIONS: usize = 5;

/// 変調の送り先。番号は Kotlin 側の `Destination` の並びと一致させる。
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(usize)]
pub enum Destination {
    Pitch = 0,
    Volume = 1,
    Brightness = 2,
    Density = 3,
    Tempo = 4,
}

impl Destination {
    pub const ALL: [Self; DESTINATIONS] = [
        Self::Pitch,
        Self::Volume,
        Self::Brightness,
        Self::Density,
        Self::Tempo,
    ];

    pub fn from_index(index: usize) -> Option<Self> {
        Self::ALL.get(index).copied()
    }
}

/// 接続マトリクス。ソースの寄与と、「ソース × 送り先」ごとの量を持つ。
///
/// すべて固定長の atomic なので、画面側が書いている間も、音声側はロックなしで読める。
/// 量が 0 の組は、つながっていないのと同じ。
pub struct ModMatrix {
    contributions: [AtomicF32; MAX_SOURCES],
    amounts: [[AtomicF32; DESTINATIONS]; MAX_SOURCES],
}

impl ModMatrix {
    pub const fn new() -> Self {
        Self {
            contributions: [const { AtomicF32::zero() }; MAX_SOURCES],
            amounts: [const { [const { AtomicF32::zero() }; DESTINATIONS] }; MAX_SOURCES],
        }
    }

    /// ソースが今どれだけ動いているか(-1〜+1)。0 は「変化なし」。
    pub fn set_contribution(&self, source: usize, value: f32) {
        if let Some(cell) = self.contributions.get(source) {
            cell.store(sanitize(value));
        }
    }

    /// 接続の量(-1〜+1)。0 で接続を切る。
    pub fn set_amount(&self, source: usize, destination: Destination, amount: f32) {
        if let Some(row) = self.amounts.get(source) {
            row[destination as usize].store(sanitize(amount));
        }
    }

    /// 送り先に届く変調の合計(-1〜+1)。
    pub fn modulation(&self, destination: Destination) -> f32 {
        self.contributions
            .iter()
            .zip(&self.amounts)
            .map(|(value, row)| value.load() * row[destination as usize].load())
            .sum::<f32>()
            .clamp(-1.0, 1.0)
    }
}

impl Default for ModMatrix {
    fn default() -> Self {
        Self::new()
    }
}

fn sanitize(value: f32) -> f32 {
    if value.is_finite() {
        value.clamp(-1.0, 1.0)
    } else {
        0.0
    }
}

struct AtomicF32(AtomicU32);

impl AtomicF32 {
    const fn zero() -> Self {
        Self(AtomicU32::new(0)) // 0.0_f32 のビット列は 0
    }

    fn load(&self) -> f32 {
        f32::from_bits(self.0.load(Ordering::Relaxed))
    }

    fn store(&self, value: f32) {
        self.0.store(value.to_bits(), Ordering::Relaxed);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unconnected_matrix_does_nothing() {
        let matrix = ModMatrix::new();
        matrix.set_contribution(0, 1.0);
        assert!(Destination::ALL
            .iter()
            .all(|d| matrix.modulation(*d) == 0.0));
    }

    #[test]
    fn sources_and_destinations_combine_freely() {
        let matrix = ModMatrix::new();
        matrix.set_contribution(0, 0.5);
        matrix.set_contribution(3, -0.5);
        matrix.set_amount(0, Destination::Pitch, 1.0);
        matrix.set_amount(0, Destination::Volume, -0.5);
        matrix.set_amount(3, Destination::Pitch, 0.5);
        assert_eq!(matrix.modulation(Destination::Pitch), 0.25);
        assert_eq!(matrix.modulation(Destination::Volume), -0.25);
        assert_eq!(matrix.modulation(Destination::Tempo), 0.0);
        matrix.set_amount(0, Destination::Pitch, 0.0);
        assert_eq!(matrix.modulation(Destination::Pitch), -0.25);
    }

    #[test]
    fn result_is_limited_and_bad_input_is_ignored() {
        let matrix = ModMatrix::new();
        for source in 0..MAX_SOURCES + 5 {
            matrix.set_contribution(source, 9.0);
            matrix.set_amount(source, Destination::Tempo, 9.0);
        }
        assert_eq!(matrix.modulation(Destination::Tempo), 1.0);
        for bad in [f32::NAN, f32::INFINITY] {
            matrix.set_contribution(0, bad);
            assert!(matrix.modulation(Destination::Tempo).is_finite());
        }
        assert_eq!(Destination::from_index(5), None);
    }
}

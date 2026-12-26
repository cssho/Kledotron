//! 届いたメッセージを数え、おかしな所を見つける。

use std::collections::BTreeMap;
use std::fmt::Write;

const NOTE_NAMES: [&str; 12] = [
    "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B",
];
const ARP_CHANNEL: u8 = 1;

#[derive(Default)]
pub struct Report {
    /// 鳴っている音と、その出だしの時刻。
    held: BTreeMap<(u8, u8), u64>,
    counts: BTreeMap<u8, usize>,
    longest: BTreeMap<u8, u64>,
    arp_starts: Vec<u64>,
    /// 鳴っている音を、止めずにもう一度鳴らした数。
    repeated: usize,
    /// 鳴っていない音を止めた数。途中から受け始めた時は、1 以上になることがある。
    unmatched: usize,
    unknown: usize,
}

impl Report {
    /// 数えて、画面に出す 1 行を返す。
    pub fn add(&mut self, micros: u64, message: &[u8]) -> String {
        let time = micros as f64 / 1e6;
        let (kind, channel, note, velocity) = match *message {
            [status @ 0x80..=0x9F, note, velocity] => {
                (status & 0xF0, status & 0x0F, note, velocity)
            }
            _ => {
                self.unknown += 1;
                return format!("{time:9.3}  不明 {message:02X?}");
            }
        };
        let (part, name) = (part_name(channel), note_name(channel, note));
        if kind == 0x90 && velocity > 0 {
            *self.counts.entry(channel).or_default() += 1;
            if self.held.insert((channel, note), micros).is_some() {
                self.repeated += 1;
            }
            if channel == ARP_CHANNEL {
                self.arp_starts.push(micros);
            }
            format!("{time:9.3}  {part}  {name:<5} 強さ {velocity}")
        } else {
            match self.held.remove(&(channel, note)) {
                Some(start) => {
                    let longest = self.longest.entry(channel).or_default();
                    *longest = (*longest).max(micros.saturating_sub(start));
                }
                None => self.unmatched += 1,
            }
            format!("{time:9.3}  {part}  {name:<5} 止める")
        }
    }

    pub fn summary(&self, steps_per_second: Option<f64>) -> String {
        let mut text = String::from("\n--- まとめ ---\n");
        for (channel, count) in &self.counts {
            let longest = self.longest.get(channel).copied().unwrap_or(0) as f64 / 1e6;
            let part = part_name(*channel);
            let _ = writeln!(text, "{part}: {count} 音(一番長い音 {longest:.2} 秒)");
        }
        let held: Vec<_> = self.held.keys().map(|(c, n)| note_name(*c, *n)).collect();
        let _ = writeln!(text, "鳴ったままの音: {} {held:?}", held.len());
        let _ = writeln!(text, "止める前に重ねた音: {}", self.repeated);
        let _ = writeln!(text, "相手のない「止める」: {}", self.unmatched);
        let _ = writeln!(text, "知らないメッセージやチャンネル: {}", self.strangers());
        if let Some((average, worst)) = steps_per_second.and_then(|s| self.grid_errors(s)) {
            let _ = writeln!(
                text,
                "マス目からのずれ: 平均 {average:.1} ミリ秒、最大 {worst:.1} ミリ秒"
            );
        }
        text
    }

    fn strangers(&self) -> usize {
        let known = |channel: u8| matches!(channel, 0 | 1 | 9);
        let elsewhere = self.counts.iter().filter(|(c, _)| !known(**c));
        self.unknown + elsewhere.map(|(_, n)| n).sum::<usize>()
    }

    /// アルペジオの出だしに一番よく合うマス目を求め、そこからのずれをミリ秒で返す。
    fn grid_errors(&self, steps_per_second: f64) -> Option<(f64, f64)> {
        let starts: Vec<f64> = self.arp_starts.iter().map(|t| *t as f64 / 1e3).collect();
        if starts.len() < 8 {
            return None;
        }
        let step = 1e3 / steps_per_second;
        let mut index = 0.0;
        let mut points = vec![(0.0, starts[0])];
        for pair in starts.windows(2) {
            index += ((pair[1] - pair[0]) / step).round();
            points.push((index, pair[1]));
        }
        let count = points.len() as f64;
        let (mean_x, mean_y) = points
            .iter()
            .fold((0.0, 0.0), |m, p| (m.0 + p.0 / count, m.1 + p.1 / count));
        let (product, square) = points.iter().fold((0.0, 0.0), |s, (x, y)| {
            let x = x - mean_x;
            (s.0 + x * (y - mean_y), s.1 + x * x)
        });
        let slope = product / square;
        let errors = points
            .iter()
            .map(|(x, y)| (y - mean_y - slope * (x - mean_x)).abs());
        Some((
            errors.clone().sum::<f64>() / count,
            errors.fold(0.0, f64::max),
        ))
    }
}

fn part_name(channel: u8) -> String {
    match channel {
        0 => "パッド".into(),
        1 => "アルペジオ".into(),
        9 => "打楽器".into(),
        other => format!("チャンネル {}", other + 1),
    }
}

fn note_name(channel: u8, note: u8) -> String {
    match (channel, note) {
        (9, 36) => "キック".into(),
        (9, 38) => "スネア".into(),
        (9, 42) => "ハイハット".into(),
        _ => format!(
            "{}{}",
            NOTE_NAMES[usize::from(note % 12)],
            i32::from(note) / 12 - 1
        ),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn problems_are_counted() {
        let mut report = Report::default();
        report.add(0, &[0x90, 60, 100]);
        report.add(1_000_000, &[0x90, 60, 100]);
        report.add(2_000_000, &[0x80, 60, 0]);
        report.add(2_000_000, &[0x80, 61, 0]);
        report.add(3_000_000, &[0x91, 69, 90]);
        report.add(3_000_000, &[0x95, 1, 90]);
        report.add(3_000_000, &[0xF8]);
        assert_eq!((report.repeated, report.unmatched), (1, 1));
        assert_eq!((report.held.len(), report.strangers()), (2, 2));
        assert!(report.summary(None).contains("A4"));
    }

    #[test]
    fn uneven_starts_are_measured() {
        let mut report = Report::default();
        // 100 ミリ秒のマス目。1 つおきに休み、1 つだけ 9 ミリ秒遅れる。
        for i in 0..100_u64 {
            let late = if i == 50 { 9_000 } else { 0 };
            report.add(i * 200_000 + late, &[0x91, 69, 90]);
        }
        let (average, worst) = report.grid_errors(10.0).unwrap();
        assert!(
            average < 0.5 && (8.0..9.5).contains(&worst),
            "{average} {worst}"
        );
    }
}

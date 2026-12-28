//! 曲を替える時に、前の曲がきちんと消えてから、次の曲が小さい音で始まること。

use engine_core::{Controls, Engine, Join, Leave, Patch};

const RATE: usize = 48_000;
const BLOCK: usize = 480;

fn preset(name: &str) -> Patch {
    let path = format!(
        "{}/../../app/src/main/assets/presets/{name}.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let json: serde_json::Value =
        serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap();
    Patch::from_json(&json["sound"].to_string()).unwrap()
}

struct Player {
    engine: Engine,
    controls: Controls,
}

impl Player {
    fn new(patch: &Patch) -> Self {
        let controls = Controls::new();
        controls.set_patch(patch);
        let mut engine = Engine::new(RATE as f32);
        engine.set_playing(true);
        Self { engine, controls }
    }

    /// 10 ミリ秒分を鳴らし、一番大きい音量を返す。
    fn step(&mut self) -> f32 {
        let mut block = [0.0; BLOCK];
        self.engine.render(&mut block, 1, &self.controls);
        block.iter().fold(0.0, |peak: f32, s| peak.max(s.abs()))
    }

    fn peak(&mut self, blocks: usize) -> f32 {
        (0..blocks).fold(0.0, |peak: f32, _| peak.max(self.step()))
    }

    /// 消え終わるまでのブロック数。
    fn wait_until_left(&mut self, most: usize) -> usize {
        (1..=most)
            .find(|_| {
                self.step();
                self.controls.has_left()
            })
            .expect("the song never left")
    }
}

#[test]
fn a_song_leaves_after_its_lap_and_the_next_one_rises() {
    let mut player = Player::new(&preset("neon"));
    let normal = player.peak(300);
    player.controls.set_leave(Leave::AtLapEnd);
    while player.engine.song_step() < 127 {
        assert!(!player.controls.has_left());
        player.step();
    }
    let blocks = player.wait_until_left(700);
    assert!((390..=440).contains(&blocks), "{blocks}");
    // 次の曲を渡すまで、静かなまま待つ。
    assert_eq!(player.peak(100), 0.0);

    player.controls.set_patch(&preset("street"));
    player.controls.set_leave(Leave::Stay);
    assert!(player.peak(20) < normal * 0.2);
    player.peak(200);
    assert!(player.peak(300) > normal * 0.3);
    assert!(player.engine.song_step() < 60);
    assert!(!player.controls.has_left());
}

#[test]
fn a_song_can_leave_at_once_and_come_back() {
    let mut player = Player::new(&preset("neon"));
    player.peak(100);
    player.controls.set_leave(Leave::Now);
    let blocks = player.wait_until_left(200);
    assert!((95..=105).contains(&blocks), "{blocks}");
    player.controls.set_leave(Leave::Stay);
    assert!(player.peak(400) > 0.05);
}

#[test]
fn stopping_while_leaving_does_not_leave_the_next_start_silent() {
    let mut player = Player::new(&preset("neon"));
    player.peak(100);
    player.controls.set_leave(Leave::Now);
    player.wait_until_left(200);
    player.engine.set_playing(false);
    player.peak(50);
    player.controls.set_leave(Leave::Stay);
    player.engine.set_playing(true);
    assert!(player.peak(30) > 0.02);
}

#[test]
fn one_variation_can_be_used_for_every_song() {
    let notes = |level: Option<u32>| {
        let mut player = Player::new(&preset("neon"));
        player.controls.set_variation(level);
        let mut peaks = Vec::new();
        while player.engine.song_step() < 128 * 3 {
            let peak = player.step();
            if player.engine.song_step() >= 128 {
                peaks.push(peak);
            }
        }
        peaks
    };
    assert_eq!(notes(None), notes(Some(0)));
    assert_ne!(notes(None), notes(Some(1)));
}

/// 全体の大きさと、高い音の大きさ(2 回差を取り、低い音をほぼ消す)。
fn tone(player: &mut Player, blocks: usize) -> (f32, f32) {
    let (mut all, mut high, mut last, mut older) = (0.0, 0.0, 0.0, 0.0);
    for _ in 0..blocks {
        let mut block = [0.0; BLOCK];
        player.engine.render(&mut block, 1, &player.controls);
        for sample in block {
            all += sample * sample;
            high += (sample - 2.0 * last + older).powi(2);
            older = last;
            last = sample;
        }
    }
    (all.sqrt(), high.sqrt())
}

#[test]
fn a_filter_takes_the_treble_first_and_opens_on_the_next_song() {
    let mut player = Player::new(&preset("neon"));
    player.controls.set_join(Join::Filter);
    player.peak(300);
    let (_, bright) = tone(&mut player, 50);
    player.controls.set_leave(Leave::Now);
    player.peak(100);
    let (level, dark) = tone(&mut player, 40);
    assert!(
        level > 0.1 && dark < bright * 0.3,
        "{level} {dark} {bright}"
    );
    player.wait_until_left(80);
    player.controls.set_patch(&preset("street"));
    player.controls.set_leave(Leave::Stay);
    let (_, dark) = tone(&mut player, 100);
    player.peak(250);
    let (_, bright) = tone(&mut player, 100);
    assert!(dark < bright * 0.3, "{dark} {bright}");
}

#[test]
fn an_echo_rings_on_and_the_next_song_starts_over_it() {
    let mut player = Player::new(&preset("neon"));
    player.controls.set_join(Join::Echo);
    player.peak(300);
    player.controls.set_leave(Leave::Now);
    player.peak(65);
    // 曲は止まり、くり返しだけが小さくなっていく。
    let early = player.peak(40);
    player.wait_until_left(60);
    let late = player.peak(40);
    assert!(late > 0.001 && late < early, "{late} {early}");
    player.controls.set_patch(&preset("street"));
    player.controls.set_leave(Leave::Stay);
    assert!(player.peak(60) > 0.1);
}

#[test]
fn every_join_is_free_of_jumps_and_ends_as_the_plain_song() {
    for join in [Join::Fade, Join::Filter, Join::Echo] {
        for leave in [Leave::Now, Leave::AtLapEnd] {
            let mut player = Player::new(&preset("garden"));
            player.controls.set_join(join);
            player.peak(200);
            player.controls.set_leave(leave);
            player.wait_until_left(4000);
            player.controls.set_patch(&preset("dawn"));
            player.controls.set_leave(Leave::Stay);
            let peak = player.peak(600);
            assert!(peak.is_finite() && peak <= 1.0 && peak > 0.05, "{join:?}");
            assert!(!player.controls.has_left());
        }
    }
}

#[test]
fn passing_fades_out_and_starts_the_next_song_from_its_top() {
    let mut player = Player::new(&preset("neon"));
    let normal = player.peak(300);
    player.controls.set_leave(Leave::Pass);
    player.controls.set_patch(&preset("street"));
    // 1.5 秒で消えるまでは、元の曲のまま。拍でも替わらない。
    let before = player.engine.song_step();
    assert!(player.peak(60) > normal * 0.2);
    player.peak(85);
    assert!(player.engine.song_step() > before);
    player.peak(10);
    assert!(player.engine.is_between_songs());
    assert_eq!(player.peak(60), 0.0);
    // 次の曲は、頭から元の大きさで始まる。
    player.peak(10);
    assert!(player.engine.song_step() <= 1);
    assert!(player.peak(20) > normal * 0.3);
    assert!(!player.engine.is_between_songs());

    // 1 度きり。次に選んだ曲は、いつもどおり拍で替わる。
    player.controls.set_patch(&preset("window"));
    player.peak(100);
    assert!(!player.engine.is_between_songs());
    assert!(player.engine.song_step() < 8);
}

#[test]
fn passing_while_stopped_starts_at_once() {
    let mut player = Player::new(&preset("neon"));
    player.peak(100);
    player.controls.set_leave(Leave::Pass);
    player.controls.set_patch(&preset("street"));
    player.peak(20);
    player.engine.set_playing(false);
    player.peak(200);
    player.engine.set_playing(true);
    assert!(player.peak(20) > 0.1);
}

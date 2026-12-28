//! 曲を替える時の、前の曲の消し方と、次の曲の出し方。

use crate::controls::{Join, Leave};
use crate::dsp::{Filter, CONTROL_FRAMES};

/// 切り替わる途中の、フィルターの一番低い所と高い所。
const CLOSED_HZ: f32 = 90.0;
const OPEN_HZ: f32 = 17_000.0;
/// 小さいほど、カットオフ付近が強調される。
const DAMPING: f32 = 0.9;
/// フィルターが、残りのこの割合まで閉じたら、音量も下げる。
const FILTER_FADE: f32 = 0.2;

const ECHO_BUFFER_SECONDS: f32 = 1.0;
/// くり返す間隔。付点 8 分音符。
const ECHO_STEPS: f32 = 3.0;
const ECHO_FEEDBACK: f32 = 0.66;
const ECHO_GAIN: f32 = 0.85;
/// くり返すたびに、高い音を減らす。
const ECHO_DARKEN: f32 = 0.45;
/// 次の曲が始まってから、残りの響きを消すまで。
const ECHO_TAIL_SECONDS: f32 = 2.5;

/// 秒数。
struct Times {
    /// 前の曲を、そのまま鳴らし続ける。エコーでは、この間の音をくり返す。
    hold: f32,
    leave: f32,
    /// 消えてから、次の曲を始めるまで。
    rest: f32,
    arrive: f32,
}

/// BGM の始めと終わり。一息おく間に、音の出力先も替える。
const PASS: Times = Times {
    hold: 0.0,
    leave: 1.5,
    rest: 0.7,
    arrive: 0.02,
};

impl Times {
    fn of(join: Join, is_hurried: bool) -> Self {
        let (hold, leave, rest, arrive) = match (join, is_hurried) {
            (Join::Fade, false) => (0.0, 4.0, 0.0, 2.0),
            (Join::Fade, true) => (0.0, 1.0, 0.0, 2.0),
            (Join::Filter, false) => (0.0, 6.0, 0.0, 4.0),
            (Join::Filter, true) => (0.0, 2.0, 0.0, 3.0),
            (Join::Echo, false) => (1.0, 0.1, 1.6, 0.1),
            (Join::Echo, true) => (0.5, 0.1, 0.9, 0.1),
        };
        Self {
            hold,
            leave,
            rest,
            arrive,
        }
    }
}

pub struct Transition {
    sample_rate: f32,
    join: Join,
    leave: Leave,
    is_leaving: bool,
    /// [`Leave::Pass`] で替えている。次の曲が元の音量になるまで続く。
    is_passing: bool,
    /// 終え始めてからの秒数。
    elapsed: f32,
    /// 前後の曲がどれだけ出ているか。ふだんは 1。
    level: f32,
    filters: [Filter; 2],
    countdown: usize,
    echo: Echo,
}

impl Transition {
    pub fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            join: Join::Fade,
            leave: Leave::Stay,
            is_leaving: false,
            is_passing: false,
            elapsed: 0.0,
            level: 1.0,
            filters: Default::default(),
            countdown: 0,
            echo: Echo::new(sample_rate),
        }
    }

    /// ブロックの頭で、頼まれていることを受け取る。
    pub fn follow(&mut self, leave: Leave, join: Join, steps_per_second: f32) {
        self.leave = leave;
        self.join = join;
        if matches!(leave, Leave::AtLapEnd | Leave::Now) {
            self.is_passing = false;
        }
        match leave {
            Leave::Pass => {}
            Leave::Stay => self.is_leaving = false,
            Leave::AtLapEnd => {}
            Leave::Now => self.begin(steps_per_second),
        }
    }

    pub fn reach_lap_end(&mut self, steps_per_second: f32) {
        if self.leave == Leave::AtLapEnd {
            self.begin(steps_per_second);
        }
    }

    fn begin(&mut self, steps_per_second: f32) {
        if self.is_leaving {
            return;
        }
        self.is_leaving = true;
        self.elapsed = 0.0;
        if self.join == Join::Echo {
            self.echo.begin(ECHO_STEPS / steps_per_second.max(0.1));
        }
    }

    /// `Pass` で頼まれている間、ブロックごとに呼ぶ。`waits` は、次の曲が届いていること。
    /// 次の曲を始めてよくなったら true を返す。
    pub fn pass(&mut self, waits: bool) -> bool {
        if waits && !self.is_leaving {
            self.is_leaving = true;
            self.elapsed = 0.0;
        }
        self.is_passing |= waits;
        self.is_leaving &= waits;
        waits && self.is_silent() && self.elapsed >= PASS.leave + PASS.rest
    }

    /// 次の曲を始めた。
    pub fn arrive(&mut self) {
        self.is_leaving = false;
    }

    pub fn is_passing(&self) -> bool {
        self.is_passing
    }

    /// `Pass` の途中で、どちらの曲も出ていないか。
    pub fn is_between(&self) -> bool {
        self.is_passing && self.is_silent()
    }

    fn times(&self) -> Times {
        if self.is_passing {
            PASS
        } else {
            Times::of(self.join, self.leave == Leave::Now)
        }
    }

    /// 演奏が止まっている間に呼ぶ。次に鳴らす時は、普通の音量から始める。
    pub fn rest(&mut self) {
        self.echo.gain = 0.0;
        if matches!(self.leave, Leave::Stay | Leave::Pass) {
            self.is_leaving = false;
            self.is_passing = false;
            self.level = 1.0;
        }
    }

    /// 前の曲が消えて、次の曲を始めてよいか。
    pub fn has_left(&self) -> bool {
        let times = self.times();
        self.is_leaving
            && !self.is_passing
            && self.is_silent()
            && self.elapsed >= times.hold + times.leave + times.rest
    }

    /// 前の曲も次の曲も出ていないか。エコーの響きは残っていることがある。
    pub fn is_silent(&self) -> bool {
        self.level == 0.0
    }

    /// `waits` は、次の曲がまだ始まっていないこと。その間は、前の曲を戻さない。
    pub fn process(&mut self, frame: [f32; 2], waits: bool) -> [f32; 2] {
        if self.level == 1.0 && !self.is_leaving && self.echo.gain == 0.0 {
            return frame;
        }
        let times = self.times();
        let second = 1.0 / self.sample_rate;
        if self.is_leaving {
            self.elapsed += second;
            if self.elapsed >= times.hold {
                self.level = (self.level - second / times.leave).max(0.0);
            }
        } else {
            if !waits {
                self.level = (self.level + second / times.arrive).min(1.0);
                self.is_passing &= self.level < 1.0;
            }
        }
        if !self.is_leaving || self.is_passing {
            self.echo.gain = (self.echo.gain - second * ECHO_GAIN / ECHO_TAIL_SECONDS).max(0.0);
        }
        let dry = match self.join {
            _ if self.is_passing => frame.map(|s| s * smooth(self.level)),
            Join::Fade | Join::Echo => frame.map(|s| s * smooth(self.level)),
            Join::Filter => self.filter(frame),
        };
        if self.echo.gain == 0.0 {
            return dry;
        }
        let input = if self.is_leaving && !self.is_passing {
            dry
        } else {
            [0.0; 2]
        };
        let wet = self.echo.process(input);
        [dry[0] + wet[0], dry[1] + wet[1]]
    }

    fn filter(&mut self, frame: [f32; 2]) -> [f32; 2] {
        if self.level == 1.0 {
            self.filters = Default::default();
            self.countdown = 0;
            return frame;
        }
        if self.countdown == 0 {
            self.countdown = CONTROL_FRAMES;
            let cutoff = CLOSED_HZ * (OPEN_HZ / CLOSED_HZ).powf(self.level);
            for filter in &mut self.filters {
                filter.set_cutoff(cutoff, self.sample_rate);
            }
        }
        self.countdown -= 1;
        // かけ始めと終わりで音が跳ばないように、元の音から少しずつ移る。
        let wet = ((1.0 - self.level) / 0.05).min(1.0);
        let volume = smooth((self.level / FILTER_FADE).min(1.0));
        std::array::from_fn(|i| {
            let low = self.filters[i].process(frame[i], DAMPING).low;
            (frame[i] + (low - frame[i]) * wet) * volume
        })
    }
}

/// 両端の傾きが 0 の曲線。
fn smooth(x: f32) -> f32 {
    x * x * (3.0 - 2.0 * x)
}

struct Echo {
    buffer: Vec<[f32; 2]>,
    position: usize,
    length: usize,
    dark: [f32; 2],
    gain: f32,
    sample_rate: f32,
}

impl Echo {
    fn new(sample_rate: f32) -> Self {
        Self {
            buffer: vec![[0.0; 2]; (ECHO_BUFFER_SECONDS * sample_rate) as usize],
            position: 0,
            length: 1,
            dark: [0.0; 2],
            gain: 0.0,
            sample_rate,
        }
    }

    fn begin(&mut self, seconds: f32) {
        self.length = ((seconds * self.sample_rate) as usize).clamp(1, self.buffer.len());
        self.buffer.fill([0.0; 2]);
        self.position = 0;
        self.dark = [0.0; 2];
        self.gain = ECHO_GAIN;
    }

    fn process(&mut self, input: [f32; 2]) -> [f32; 2] {
        let old = self.buffer[self.position];
        for i in 0..2 {
            self.dark[i] += (old[i] - self.dark[i]) * ECHO_DARKEN;
        }
        // 左右を入れ替えながら返し、くり返しに広がりを出す。
        self.buffer[self.position] = [
            input[0] + self.dark[1] * ECHO_FEEDBACK,
            input[1] + self.dark[0] * ECHO_FEEDBACK,
        ];
        self.position = (self.position + 1) % self.length;
        old.map(|s| s * self.gain)
    }
}

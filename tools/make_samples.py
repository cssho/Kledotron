"""内蔵プリセットのサンプルを作る。録音や素材集は使わず、計算だけで音にする。

リポジトリの直下から: python tools/make_samples.py
"""
import array
import math
import random
import wave
from pathlib import Path

FOLDER = Path("app/src/main/assets/samples")
TAU = 2 * math.pi


def write(name, rate, samples):
    peak = max(map(abs, samples))
    pcm = array.array("h", (round(s / peak * 0.8 * 32767) for s in samples))
    with wave.open(str(FOLDER / f"{name}.wav"), "wb") as out:
        out.setparams((1, 2, rate, 0, "NONE", ""))
        out.writeframes(pcm.tobytes())


def choir(rate=32_000, seconds=2.6, hertz=220.0):
    """「あー」と歌う、少しずつずれた 4 人の声。高さは A3。"""
    rand = random.Random(5)
    # 口の形で決まる、強く響く高さ、幅、強さ。
    formants = ((760, 90, 1.0), (1180, 110, 0.55), (2750, 170, 0.18), (3500, 220, 0.08))
    out = [0.0] * int(rate * seconds)
    for cents, delay in ((-9, 0.0), (-3, 0.03), (4, 0.015), (10, 0.045)):
        base = hertz * 2 ** (cents / 1200)
        count = int(7_000 / base)
        gains = [
            sum(a / (1 + ((n * base - f) / w) ** 2) for f, w, a in formants) + 0.04 / n
            for n in range(1, count + 1)
        ]
        speed, start, phase = rand.uniform(4.6, 5.6), rand.random(), rand.random()
        for i in range(len(out)):
            t = i / rate - delay
            if t <= 0:
                continue
            vibrato = 0.005 * math.sin(TAU * (speed * t + start)) * min(1.0, t / 0.6)
            phase += base * (1 + vibrato) / rate
            shape = min(1.0, t / 0.12) * min(1.0, max(0.0, seconds - 0.05 - t) / 1.4)
            out[i] += shape**1.3 * sum(
                g * math.sin(TAU * phase * (n + 1)) for n, g in enumerate(gains)
            )
    breath = 0.0
    for i in range(len(out)):
        t = i / rate
        breath += (rand.uniform(-1, 1) - breath) * 0.5
        out[i] += breath * 0.05 * min(1.0, t / 0.05) * max(0.0, 1 - t / seconds)
    return rate, out


def shore(rate=24_000, seconds=8.0):
    """寄せて返す波。低いうなりと、砕ける泡の音を重ねる。"""
    rand = random.Random(11)
    low = lower = hiss = 0.0
    out = []
    for i in range(int(rate * seconds)):
        t = i / rate
        # 4 秒ごとに寄せる。すばやく高まり、ゆっくり引く。
        turn = (t / 4.0 + 0.15) % 1.0
        swell = turn / 0.3 if turn < 0.3 else 1 - (turn - 0.3) / 0.7
        swell = swell * swell * (3 - 2 * swell)
        noise = rand.uniform(-1, 1)
        low += (noise - low) * 0.05
        lower += (low - lower) * 0.05
        cut = 0.12 + 0.35 * swell
        hiss += (noise - hiss) * cut
        # 小さなスピーカーでも聞こえるように、うなりは控えめにする。
        out.append(lower * 1.2 * (0.5 + 0.5 * swell) + (hiss - low) * (0.1 + 0.6 * swell**2))
    return rate, out


def tom(rate=32_000, seconds=0.75, hertz=118.0):
    """胴の鳴る太鼓。叩いた瞬間だけ高く、皮の響きが重なる。"""
    rand = random.Random(11)
    # 皮の響きの高さの比、強さ、消えるまでの速さ。
    modes = ((1.0, 1.0, 6.5), (1.59, 0.5, 11.0), (2.14, 0.28, 16.0), (2.65, 0.16, 22.0), (3.5, 0.08, 34.0))
    out, turns, low = [], 0.0, 0.0
    for i in range(int(rate * seconds)):
        t = i / rate
        turns += hertz * (1 + 0.45 * math.exp(-t * 38)) / rate
        skin = sum(a * math.exp(-t * d) * math.sin(TAU * turns * r) for r, a, d in modes)
        low += 0.35 * (rand.uniform(-1, 1) - low)
        stick = low * 1.1 * math.exp(-t * 130)
        out.append(math.tanh(1.5 * (skin * min(1, t * 1500) + stick)) * min(1, (seconds - t) * 20))
    return rate, out


if __name__ == "__main__":
    for name, (rate, samples) in {"choir": choir(), "shore": shore(), "tom": tom()}.items():
        write(name, rate, samples)

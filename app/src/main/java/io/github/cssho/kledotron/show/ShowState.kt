package io.github.cssho.kledotron.show

import kotlin.math.exp
import kotlin.math.pow

private const val STRIKES = 256
private const val PITCH_CLASSES = 12
/** ディレイのくり返しを絵にする回数の上限。 */
private const val MOST_ECHOES = 4
private const val FAINTEST = 0.04f
/** ベースがふつう鳴る、一番低い音(MIDI ノート番号)。 */
internal const val LOWEST_BASS = 28
private const val MIDI_NOTES = 128

enum class Voice { PAD, ARPEGGIO, BASS, KICK, SNARE, HAT }

/** 鳴った音。[nanos] は耳に届く時刻で、まだ先のこともある。 */
class Strike {
    var voice = Voice.PAD
    var nanos = Long.MIN_VALUE
    var note = 0
    var velocity = 0f
    /** 音ごとに違う 0〜1 の値。散らばりに使う。同じ音なら、いつ描いても同じ。 */
    var seed = 0f
}

/** くり返しの設定。[seconds] ごとに [feedback] 倍で弱まり、最初の強さは [send]。 */
data class Echo(val seconds: Float = 0f, val feedback: Float = 0f, val send: Float = 0f)

/**
 * 鳴った音から決まる、絵の状態。
 *
 * 音は耳に届くより前に渡されるので、時刻が来るまでためておく。描く側は、描く時刻だけを渡せばよい。
 */
class ShowState {
    private val strikes = Array(STRIKES) { Strike() }
    private var written = 0
    private val waiting = ArrayDeque<Pair<Long, Int>>()
    private val held = BooleanArray(MIDI_NOTES)
    private var lastNanos = 0L

    /** パッドの和音の、一番低い音から数えた半音ごとの強さ(0〜1)。なめらかに移る。 */
    val chord = FloatArray(PITCH_CLASSES)
    /** パッドの一番低い音の、オクターブを除いた高さ(0〜11)。なめらかに移る。 */
    var root = 0f
        private set
    /** パッドが鳴っている強さ(0〜1)。 */
    var padLevel = 0f
        private set

    var echo = Echo()
    /** 輪が和音に追いつく速さ(1 秒あたり)。 */
    var chordSpeed = 5f

    /** [message] は MIDI と同じ 3 バイトで、下の桁から順に入っている。 */
    fun onNote(nanos: Long, message: Int) {
        val status = message and 0xFF
        val channel = status and 0x0F
        val note = message shr 8 and 0x7F
        val velocity = message shr 16 and 0x7F
        val isOn = status and 0xF0 == NOTE_ON && velocity > 0
        if (status == RELEASE_ALL || channel == PAD_CHANNEL) waiting.addLast(nanos to message)
        if (status == RELEASE_ALL || !isOn) return
        val voice = when (channel) {
            PAD_CHANNEL -> Voice.PAD
            ARP_CHANNEL, SAMPLE_CHANNEL -> Voice.ARPEGGIO
            BASS_CHANNEL -> Voice.BASS
            else -> when (note) {
                KICK_NOTE -> Voice.KICK
                SNARE_NOTE, CLAP_NOTE -> Voice.SNARE
                else -> Voice.HAT
            }
        }
        val strike = strikes[written.mod(STRIKES)]
        strike.voice = voice
        strike.nanos = nanos
        strike.note = note
        strike.velocity = velocity / 127f
        strike.seed = (written * GOLDEN).mod(1f)
        written = (written + 1).mod(STRIKES * PERIOD)
    }

    /** [nanos] の時点まで進める。 */
    fun advance(nanos: Long) {
        val seconds = ((nanos - lastNanos) / 1e9f).coerceIn(0f, 0.1f)
        lastNanos = nanos
        while (waiting.isNotEmpty() && waiting.first().first <= nanos) {
            val message = waiting.removeFirst().second
            if (message and 0xFF == RELEASE_ALL) {
                held.fill(false)
            } else {
                held[message shr 8 and 0x7F] = message and 0xF0 == NOTE_ON && message shr 16 and 0x7F > 0
            }
        }
        val lowest = held.indexOf(true)
        val ease = 1f - exp(-seconds * chordSpeed)
        padLevel += ((if (lowest < 0) 0f else 1f) - padLevel) * ease
        // 何も鳴っていない間は、最後の形のまま薄くなる。
        if (lowest < 0) return
        for (interval in 0 until PITCH_CLASSES) {
            val isIn = (lowest + interval until MIDI_NOTES step PITCH_CLASSES).any { held[it] }
            chord[interval] += ((if (isIn) 1f else 0f) - chord[interval]) * ease
        }
        val turn = (lowest % PITCH_CLASSES - root + PITCH_CLASSES * 1.5f).mod(PITCH_CLASSES.toFloat()) - PITCH_CLASSES / 2
        root = (root + turn * ease).mod(PITCH_CLASSES.toFloat())
    }

    /** [voice] の、鳴ってから [longest] 秒たっていない音を順に渡す。 */
    inline fun each(voice: Voice, nanos: Long, longest: Float, draw: (strike: Strike, age: Float) -> Unit) {
        for (index in 0 until size) {
            val strike = at(index)
            if (strike.voice != voice) continue
            val age = ageOf(strike, nanos)
            if (age in 0f..longest) draw(strike, age)
        }
    }

    /** [each] と同じ。ディレイのくり返しも、弱い音として渡す。 */
    inline fun eachWithEchoes(
        voice: Voice,
        nanos: Long,
        longest: Float,
        draw: (strike: Strike, age: Float, strength: Float) -> Unit,
    ) {
        each(voice, nanos, longest + longestEcho) { strike, age ->
            for (repeat in 0..echoes) {
                val since = age - repeat * echo.seconds
                if (since in 0f..longest) draw(strike, since, strengthOf(repeat))
            }
        }
    }

    // 以下は、上の inline 関数から使うために公開している。
    @PublishedApi internal val size get() = strikes.size

    @PublishedApi internal fun at(index: Int) = strikes[index]

    @PublishedApi internal fun ageOf(strike: Strike, nanos: Long) =
        if (strike.nanos == Long.MIN_VALUE) -1f else (nanos - strike.nanos) / 1e9f

    @PublishedApi internal fun strengthOf(repeat: Int) =
        if (repeat == 0) 1f else echo.send * echo.feedback.pow(repeat - 1)

    /** 見える強さが残る、くり返しの回数。 */
    @PublishedApi internal val echoes: Int
        get() = if (echo.seconds <= 0f) 0 else (1..MOST_ECHOES).takeWhile { strengthOf(it) > FAINTEST }.size

    @PublishedApi internal val longestEcho get() = echoes * echo.seconds

    private companion object {
        const val NOTE_ON = 0x90
        const val RELEASE_ALL = 0xFF
        const val PAD_CHANNEL = 0
        const val ARP_CHANNEL = 1
        const val BASS_CHANNEL = 2
const val SAMPLE_CHANNEL = 3
        const val KICK_NOTE = 36
        const val SNARE_NOTE = 38
        const val CLAP_NOTE = 39
        const val GOLDEN = 0.618034f
        const val PERIOD = 1024
    }
}

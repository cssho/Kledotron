package io.github.cssho.kledotron.audio

import android.content.Context

/** 並びは Rust 側の `Status` の値と一致させる。 */
enum class EngineStatus { STOPPED, PLAYING, ERROR }

/** [NativeEngine.takeSamples] で一度に読むフレーム数の上限。Rust 側の `MAX_BLOCK` と合わせる。 */
const val SAMPLE_BLOCK = 1024

/** Rust の音声エンジン(rust/engine-android)への入口。どの関数も呼び出し元を待たせない。 */
object NativeEngine {
    init {
        System.loadLibrary("kledotron")
    }

    /** プロセスごとに 1 回だけ、ほかの関数より先に呼ぶ。 */
    external fun init(applicationContext: Context)

    /** [isGentle] なら、一拍おいてから、曲の頭をゆっくり大きくする。 */
    external fun start(isGentle: Boolean)

    external fun stop()

    /** 反応の速さより、途切れにくさを優先するか。触って演奏しない間に使う。替える時に、音が一瞬だけ下がる。 */
    external fun setRelaxed(isRelaxed: Boolean)

    /** 起動してから音が途切れた回数。 */
    external fun xrunCount(): Int

    /** 今の小節の中での位置(0 以上 16 未満)。単位は 16 分音符。 */
    external fun barPosition(): Float

    /** 曲の頭から数えた、今のステップ(16 分音符)。 */
    external fun songStep(): Int

    /** 今のテンポで、1 秒に進む 16 分音符の数。 */
    external fun stepsPerSecond(): Float

    /** MIDI の送り先があるか。ある間だけ、鳴らした音を [takeNotes] で読めるようにためておく。 */
    external fun setSendsNotes(sends: Boolean)

    /**
     * 鳴らした音を、時刻(System.nanoTime と同じ時計で、耳に届く時)とメッセージの組で書き、組の数を返す。
     *
     * 1 つのスレッドだけから呼ぶ。
     */
    external fun takeNotes(buffer: LongArray): Int

    /** ショー画面が音を読むか。読む間だけ、鳴らした音を [takeShowNotes] で読めるようにためておく。 */
    external fun setShowsNotes(shows: Boolean)

    /** [takeNotes] と同じ形で、ショー画面のための音を書く。1 つのスレッドだけから呼ぶ。 */
    external fun takeShowNotes(buffer: LongArray): Int

    /**
     * 曲の頭から数えた [start] から [length] ステップを、くり返しても終わりと頭がつながるように鳴らす。
     *
     * 頭の 1 小節前より早く呼ぶ。[length] が 0 なら、やめる。
     * @param keptSources 両端でも効きを弱めないソース。番号のビットを立てる。
     */
    external fun setLoop(start: Int, length: Int, keptSources: Int)

    /** マイクを聞き始める、またはやめる。マイクの許可がある時だけ呼ぶ。 */
    external fun listen(listens: Boolean)

    /** 使うマイクの、Android での番号。0 なら Android に任せる。聞いている途中なら、開き直す。 */
    external fun useMicrophone(id: Int)

    /** マイクの音の大きさ(dB)。聞いていない間は NaN。 */
    external fun heardLevel(): Float

    /** マイクの音の明るさ(Hz の対数、底は 2)。聞いていない間と、まだ音がない間は NaN。 */
    external fun heardTone(): Float

    /** 録音する間だけ、鳴らした音を [takeSamples] で読めるようにためておく。 */
    external fun setRecording(isRecording: Boolean)

    /**
     * 録音した次のひとまとまりを、16 ビットの左右交互で書く。1 つのスレッドだけから呼ぶ。
     *
     * @param stereo [SAMPLE_BLOCK] フレーム分の長さが要る。
     * @param time 先頭に、最初のフレームが耳に届く時刻(System.nanoTime と同じ時計)を書く。
     * @return 書いたフレーム数。なければ 0。
     */
    external fun takeSamples(stereo: ShortArray, time: LongArray): Int

    /** 前回読んでから、読むのが間に合わずに捨てたフレームの数。 */
    external fun takeLostSamples(): Int

    /** Cast で送る間だけ、鳴らした音を [takeCastSamples] で読めるようにためておく。 */
    external fun setCasting(isCasting: Boolean)

    /** 端末からだけ、音を出さない。録音と Cast には、そのまま届く。 */
    external fun setMuted(isMuted: Boolean)

    /** 今の曲を終わらせる。0 = 終えない、1 = ひと回りの終わりで、2 = すぐに、3 = 次に届く曲を、消えてから頭で始める。 */
    external fun setLeave(leave: Int)

    /** 曲のつなぎ方。0 = フェード、1 = フィルター、2 = エコー。 */
    external fun setJoin(join: Int)

    /** [setLeave] で頼んだ曲が、消え終わったか。 */
    external fun hasLeft(): Boolean

    /** どの曲にも使う時間変化。0 = なし、1 = 少し、2 = 大きく。負なら、曲ごとの設定に従う。 */
    external fun setVariation(level: Int)

    /** [takeSamples] と同じ形で、Cast の機器へ送る音を書く。1 つのスレッドだけから呼ぶ。 */
    external fun takeCastSamples(stereo: ShortArray): Int

    /** 今の出力の、1 秒あたりのフレーム数。まだ開いていなければ 0。 */
    external fun sampleRate(): Int

    private external fun takeLoad(): Int

    /** 前回読んでからの音の途切れと負荷。負荷は、音を作るのに使える時間に対する割合。 */
    fun takeReport(): String {
        val load = takeLoad()
        return "xrunCount=${xrunCount()} averageLoad=${load shr 16}% peakLoad=${load and 0xFFFF}% heard=${heardLevel()}dB"
    }

    /**
     * パッチの `sound` の部分を JSON で渡す。音色はすぐに、ほかは次の拍から変わる。読めなければ false。
     *
     * [restarts] なら曲の頭から始め、そうでなければ今の位置のまま書き換える。
     */
    external fun setSound(json: String, restarts: Boolean): Boolean

    /** 鳴らさずに、[setSound] が受け取れる中身かだけを調べる。 */
    external fun canPlay(json: String): Boolean

    /** エンジンに [name] の音があるか。あれば、使ったことにして残りやすくする。 */
    external fun keepSample(name: String): Boolean

    /** 1 チャンネルの音を渡す。8 秒(48 kHz)より長い分は捨てる。画面のスレッドでは呼ばない。 */
    external fun loadSample(name: String, samples: ShortArray, rate: Int)

    /** 1 つのパートだけを聴かせる。[part] は Rust 側の `Part` の並び順で、負の数なら全部を鳴らす。 */
    external fun setSolo(part: Int)

    /** 全ソースの寄与(-1〜+1)を、[SourceRegistry][io.github.cssho.kledotron.source.SourceRegistry] の並び順で渡す。 */
    external fun setContributions(values: FloatArray)

    /** パッドの声部ごとの音量(0〜1)。渡した数が声部の数になり、空なら標準の和音に戻る。 */
    external fun setPadVoices(levels: FloatArray)

    /** 接続の量(-1〜+1)。0 で切れる。[destination] は `Destination` の並び順。 */
    external fun setAmount(source: Int, destination: Int, amount: Float)

    private external fun status(): Int

    val currentStatus: EngineStatus
        get() = EngineStatus.entries[status()]
}

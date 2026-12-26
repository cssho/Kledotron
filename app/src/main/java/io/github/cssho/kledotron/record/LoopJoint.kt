package io.github.cssho.kledotron.record

/**
 * くり返し再生した時に、終わりと始まりの音がつながるようにする。
 *
 * 始まりの直前の [fade] フレームを取っておき、終わりの同じ長さをそこへ溶かす。
 * 圧縮は前後の音も使うので、終わりの後に続ける音([tail])には始まりの音を使い、始まりの前の [lead] フレームも渡す。
 */
class LoopJoint(private val fade: Int, private val after: Int, private val lead: Int, private val channels: Int) {
    private val before = ShortArray(fade * channels)

    /** 終わりの後に続ける [after] フレーム。 */
    val tail = ShortArray(after * channels)

    /**
     * [samples] の [from] から [count] フレームを、つながるように書き換える。
     *
     * @param position 始まりの [fade] フレーム前を 0 とする、最初のフレームの位置。
     * @param end 終わりの位置。
     * @return 先頭から捨てるフレーム数。始まりより [lead] フレーム以上前の音は、渡さない。
     */
    fun pass(samples: ShortArray, from: Int, count: Int, position: Long, end: Long): Int {
        for (i in 0 until count) {
            val place = position + i
            val intoFade = place - (end - fade)
            for (channel in 0 until channels) {
                val at = (from + i) * channels + channel
                when {
                    place < fade -> before[place.toInt() * channels + channel] = samples[at]
                    place < fade + after -> tail[(place - fade).toInt() * channels + channel] = samples[at]
                    intoFade in 0 until fade -> {
                        val share = (intoFade + 1f) / fade
                        val old = before[intoFade.toInt() * channels + channel]
                        samples[at] = (samples[at] * (1 - share) + old * share).toInt().toShort()
                    }
                }
            }
        }
        return (fade - lead - position).coerceIn(0, count.toLong()).toInt()
    }
}

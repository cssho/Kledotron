package io.github.cssho.kledotron.play

import kotlin.random.Random

/** BGM で流す曲の順番。シャッフルでは、全部を流し終えるまで同じ曲をくり返さない。 */
class BgmQueue(private val random: Random = Random.Default) {
    private val played = mutableSetOf<String>()

    /** 今の曲から流し始める。 */
    fun start(current: String?) {
        played.clear()
        if (current != null) played += current
    }

    /** 次の曲。流す曲がなければ null。1 曲だけなら、同じ曲を返す。 */
    fun next(songs: List<String>, current: String?, shuffles: Boolean): String? {
        if (!shuffles) return songs.getOrNull((songs.indexOf(current) + 1) % songs.size.coerceAtLeast(1))
        val rest = songs - played
        val candidates = rest.ifEmpty {
            played.clear()
            (songs - setOfNotNull(current)).ifEmpty { songs }
        }
        return candidates.randomOrNull(random)?.also { played += it }
    }
}

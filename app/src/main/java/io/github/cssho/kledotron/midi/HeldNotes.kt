package io.github.cssho.kledotron.midi

private const val NOTE_OFF = 0x80
private const val NOTES = 128

/** 送った音のうち、まだ止めていないもの。つながりが切れる前に、全部止めるために使う。 */
class HeldNotes {
    private val held = sortedSetOf<Int>()

    val isEmpty get() = held.isEmpty()

    /**
     * [message] は、下の桁から順に、種類とチャンネル、音の番号、強さ。
     *
     * 送る前から鳴っていた音を止めるだけのものなら、送る必要がないので false を返す。
     */
    fun track(message: Int): Boolean {
        val key = (message and 0x0F) * NOTES + (message shr 8 and 0x7F)
        if (message and 0xF0 == NOTE_OFF) return held.remove(key)
        held += key
        return true
    }

    /** 鳴っている音を全部止めるメッセージ。 */
    fun releases(): List<Int> = held.map { NOTE_OFF or (it / NOTES) or ((it % NOTES) shl 8) }

    fun clear() = held.clear()
}

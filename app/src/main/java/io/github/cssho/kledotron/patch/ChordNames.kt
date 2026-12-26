package io.github.cssho.kledotron.patch

import kotlin.math.abs

private const val LETTERS = "CDEFGAB"
private val NATURALS = listOf(0, 2, 4, 5, 7, 9, 11)
private val ROMAN = listOf("I", "II", "III", "IV", "V", "VI", "VII")

/** 音名。文字の番号(C が 0)と、♯(正)や ♭(負)の数で表す。 */
private data class Spelling(val letter: Int, val accidental: Int) {
    override fun toString() = LETTERS[letter] + (if (accidental < 0) "♭" else "♯").repeat(abs(accidental))
}

/** [pitch] を、[letter] の文字を使って書く。 */
private fun spell(letter: Int, pitch: Int) = Spelling(letter, (pitch - NATURALS[letter] + 6).mod(12) - 6)

/** スケールの [degree] 番目(0 始まり)の音名。度数が進むごとに、文字も 1 つ進める。 */
private fun Spelling.degree(scale: ScaleType, root: Int, degree: Int, shift: Int = 0) =
    spell((letter + degree) % 7, root + scale.steps[degree] + shift)

/** スケール全体の ♯ と ♭ が一番少なくなるルートの書き方。 */
private fun rootSpelling(root: Int, scale: ScaleType): Spelling =
    LETTERS.indices.map { spell(it, root) }
        .filter { abs(it.accidental) <= 1 }
        .minBy { spelling -> (0..6).sumOf { abs(spelling.degree(scale, root, it).accidental) } }

fun rootName(root: Int, scale: ScaleType): String = rootSpelling(root, scale).toString()

fun degreeName(degree: Int): String = ROMAN[degree - 1]

/** 「Am7」のようなコードの名前。 */
fun Theory.nameOf(chord: ChordStep): String {
    val degree = chord.degree - 1
    val name = rootSpelling(root, scale).degree(scale, root, degree, chord.shift)
    return "$name${suffixOf(chord.quality?.intervals ?: scale.stacked(degree, chord.tones))}"
}

/** スケールの音を 1 つおきに重ねた時の、ルートからの半音数。 */
private fun ScaleType.stacked(degree: Int, tones: Int): List<Int> =
    (0 until tones).map { (steps[(degree + 2 * it) % 7] - steps[degree]).mod(12) }

private fun suffixOf(intervals: List<Int>): String {
    val seventh = when (intervals.take(4)) {
        listOf(0, 4, 7) -> ""
        listOf(0, 3, 7) -> "m"
        listOf(0, 3, 6) -> "dim"
        listOf(0, 4, 8) -> "aug"
        listOf(0, 5, 7) -> "sus4"
        listOf(0, 4, 7, 10) -> "7"
        listOf(0, 4, 7, 11) -> "maj7"
        listOf(0, 3, 7, 10) -> "m7"
        listOf(0, 3, 7, 11) -> "m(maj7)"
        listOf(0, 3, 6, 10) -> "m7♭5"
        listOf(0, 3, 6, 9) -> "dim7"
        listOf(0, 4, 8, 11) -> "maj7♯5"
        listOf(0, 4, 8, 10) -> "7♯5"
        else -> "?"
    }
    return when (intervals.getOrNull(4)) {
        null -> seventh
        1 -> "$seventh(♭9)"
        3 -> "$seventh(♯9)"
        else -> seventh.replaceFirst("7", "9")
    }
}

fun Quality.label(): String = suffixOf(intervals).ifEmpty { "maj" }

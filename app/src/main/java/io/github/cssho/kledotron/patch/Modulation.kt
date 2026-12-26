package io.github.cssho.kledotron.patch

import kotlin.math.abs

/** 1 つのソースが [section] をどれだけ動かしているか(-1〜1)。つながった送り先の中で、一番大きい動き。 */
fun Patch.linkMovement(sourceId: String, section: Section, contribution: Float): Float {
    var largest = 0f
    for ((route, amount) in connections) {
        if (route.sourceId == sourceId && route.destination.section == section) {
            val movement = contribution * amount
            if (abs(movement) > abs(largest)) largest = movement
        }
    }
    return largest.coerceIn(-1f, 1f)
}

/** 送り先ごとの変調の合計(-1〜1)を [sums] に入れる。並びは [Destination] の順。 */
fun Map<Route, Float>.movementsInto(sums: FloatArray, contributionOf: (String) -> Float) {
    sums.fill(0f)
    for ((route, amount) in this) sums[route.destination.ordinal] += contributionOf(route.sourceId) * amount
    for (i in sums.indices) sums[i] = sums[i].coerceIn(-1f, 1f)
}

/** [section] に届いている変調の大きさ(0〜1)。音と同じように、送り先ごとに合計してから比べる。 */
fun Patch.sectionLevel(section: Section, contributionOf: (String) -> Float): Float {
    val sums = FloatArray(Destination.entries.size)
    for ((route, amount) in connections) {
        if (route.destination.section == section) {
            sums[route.destination.ordinal] += contributionOf(route.sourceId) * amount
        }
    }
    return sums.maxOf(::abs).coerceAtMost(1f)
}

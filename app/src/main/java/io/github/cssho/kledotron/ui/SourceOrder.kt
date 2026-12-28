package io.github.cssho.kledotron.ui

/**
 * 並べ方を決めていない曲での、センサーの順。つなぎ先の順に並べると、線が交わらない。
 *
 * @param placeOf つながっているものの、受け口の並びでの位置。
 * @param last 最後に回すもの。タッチの値は絵の上の点で見えているので、後ろのページでよい。
 */
fun automaticOrder(used: List<String>, placeOf: Map<String, Double>, last: Set<String>): List<String> =
    used.filter { it in placeOf }.sortedWith(compareBy({ it in last }, { placeOf.getValue(it) }))

/** [order] のうち今使えるもの。音に効いているものは、並びになくても後ろに足して、必ず見せる。 */
fun presentOrder(order: List<String>, used: List<String>, connected: Set<String>): List<String> =
    order.filter { it in used } + used.filter { it in connected && it !in order }

/** [item] を、[to] 番目に移す。 */
fun <T> List<T>.moved(item: T, to: Int): List<T> =
    if (item !in this) this else (this - item).toMutableList().also { it.add(to.coerceIn(0, it.size), item) }

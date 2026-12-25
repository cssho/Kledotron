package io.github.cssho.kledotron.patch

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val VERSION = 1

fun Patch.toJson(): String = JSONObject()
    .put("version", VERSION)
    .put(
        "connections",
        JSONArray(
            connections.map { (route, amount) ->
                JSONObject()
                    .put("source", route.sourceId)
                    .put("destination", route.destination.id)
                    .put("amount", amount.toDouble())
            },
        ),
    )
    .toString()

/** 知らないソースや送り先は読み飛ばす。全体が壊れていれば null。 */
fun patchFromJson(json: String, knownSources: Set<String>): Patch? = try {
    val connections = JSONObject(json).getJSONArray("connections")
    (0 until connections.length()).fold(Patch()) { patch, index ->
        val item = connections.getJSONObject(index)
        val sourceId = item.getString("source")
        val destination = Destination.entries.find { it.id == item.getString("destination") }
        val amount = item.getDouble("amount").toFloat()
        if (sourceId in knownSources && destination != null && amount.isFinite()) {
            patch.with(Route(sourceId, destination), amount)
        } else {
            patch
        }
    }
} catch (_: JSONException) {
    null
}

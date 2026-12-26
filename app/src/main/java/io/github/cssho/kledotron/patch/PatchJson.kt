package io.github.cssho.kledotron.patch

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val VERSION = 2
private const val HEX = 16
private val COLOR = Regex("#[0-9A-Fa-f]{6}")

/** 送り先が 1 つの音だけだった版 1 の名前。今のアルペジオに当たる。 */
private val VERSION_1_DESTINATIONS = mapOf(
    "pitch" to Destination.ARP_PITCH,
    "volume" to Destination.ARP_VOLUME,
    "brightness" to Destination.ARP_BRIGHTNESS,
    "density" to Destination.ARP_DENSITY,
    "tempo" to Destination.TEMPO,
)

/** 版 1 で、最初からつないであった接続。 */
private val VERSION_1_INITIAL = mapOf(
    Route("touch_x", Destination.ARP_PITCH) to 1f,
    Route("touch_y", Destination.ARP_BRIGHTNESS) to 1f,
    Route("shake", Destination.ARP_DENSITY) to 1f,
)

fun Patch.toJson(): String = JSONObject()
    .put("version", VERSION)
    .put("name", name)
    .put("color", color?.let { "#%06X".format(it) })
    .put("sound", JSONObject(sound))
    .put("macros", JSONArray(macros.map { JSONObject().put("name", it.name).put("position", it.position.toDouble()) }))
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

/** 知らないソースや送り先は読み飛ばす。全体が壊れているか、版 1 なら null。 */
fun patchFromJson(json: String, knownSources: Set<String>): Patch? = readJson(json) { root ->
    val macros = root.optJSONArray("macros") ?: JSONArray()
    Patch(
        name = root.getString("name"),
        sound = root.getJSONObject("sound").toString(),
        macros = (0 until macros.length()).map { index ->
            val macro = macros.getJSONObject(index)
            Macro(macro.getString("name"), macro.optDouble("position", 0.5).toFloat().coerceIn(0f, 1f))
        },
        connections = readConnections(root, knownSources) { id -> Destination.entries.find { it.id == id } },
        color = root.optString("color").takeIf(COLOR::matches)?.drop(1)?.toInt(HEX),
    )
}

/**
 * 版 1 で保存した接続を、今の送り先に読み替える。
 *
 * ユーザーが何も変えていなければ引き継ぐ必要がないので、null を返す。
 */
fun version1Connections(json: String, knownSources: Set<String>): Map<Route, Float>? = readJson(json) { root ->
    if (root.optInt("version") != 1) return@readJson null
    readConnections(root, knownSources, VERSION_1_DESTINATIONS::get).takeIf { it != VERSION_1_INITIAL }
}

private fun <T> readJson(json: String, read: (JSONObject) -> T?): T? = try {
    read(JSONObject(json))
} catch (_: JSONException) {
    null
}

private fun readConnections(
    root: JSONObject,
    knownSources: Set<String>,
    findDestination: (String) -> Destination?,
): Map<Route, Float> = buildMap {
    val connections = root.getJSONArray("connections")
    for (index in 0 until connections.length()) {
        val item = connections.getJSONObject(index)
        val sourceId = item.getString("source")
        val destination = findDestination(item.getString("destination"))
        val amount = item.getDouble("amount").toFloat()
        if (sourceId in knownSources && destination != null && amount.isFinite()) {
            put(Route(sourceId, destination), amount.coerceIn(-1f, 1f))
        }
    }
}

package io.github.cssho.kledotron.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.cssho.kledotron.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** アプリと、使っているライブラリの条件。一覧は `tools/make_licenses.py` で作る。 */
class LicenseItem(val name: String, val license: String, val lines: List<String>)

fun licensesFromJson(json: String): List<LicenseItem> {
    val root = JSONObject(json)
    val texts = root.getJSONArray("texts")
    // 同じ全文を使うものが多いので、行に分けたものを使い回す。
    val lines = List(texts.length()) { texts.getString(it).lines() }
    val items = root.getJSONArray("items")
    return List(items.length()) {
        val item = items.getJSONObject(it)
        LicenseItem(item.getString("name"), item.getString("license"), lines[item.getInt("text")])
    }
}

private fun readLicenses(context: Context) =
    licensesFromJson(context.assets.open("licenses.json").bufferedReader().use { it.readText() })

/** 一覧から名前を押すと、全文を出す。 */
@Composable
fun LicenseDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val items by produceState(emptyList<LicenseItem>()) { value = withContext(Dispatchers.IO) { readLicenses(context) } }
    var shown by remember { mutableStateOf<LicenseItem?>(null) }
    val current = shown
    val back = { if (shown == null) onClose() else shown = null }
    AlertDialog(
        onDismissRequest = back,
        modifier = DialogFrame,
        title = { Text(current?.name ?: stringResource(R.string.licenses)) },
        text = {
            BackHandler(onBack = back)
            if (current == null) {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(items) { LicenseRow(it) { shown = it } }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(current.lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = {
            TextAction(onClick = back) { Text(stringResource(if (current == null) R.string.close else R.string.back)) }
        },
    )
}

@Composable
private fun LicenseRow(item: LicenseItem, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = LeastHeight),
        Arrangement.Center,
    ) {
        Text(item.name)
        Text(item.license, color = QuietText, style = MaterialTheme.typography.bodySmall)
    }
}

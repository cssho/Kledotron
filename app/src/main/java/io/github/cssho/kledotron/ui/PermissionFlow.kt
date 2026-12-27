package io.github.cssho.kledotron.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.cssho.kledotron.R

private enum class Step { NONE, EXPLAIN, DENIED }

/** 許可が要るソースごとの、求める許可と説明。 */
enum class PermissionRequest(
    /** 先頭の許可があれば使える。 */
    val permissions: List<String>,
    @param:StringRes val explainTitle: Int,
    @param:StringRes val explain: Int,
    @param:StringRes val deniedTitle: Int,
    @param:StringRes val denied: Int,
) {
    // Android 12 以降は、正確な位置とおおよその位置を一緒に求める必要がある。
    WIFI_SCAN(
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        R.string.wifi_scan_explain_title,
        R.string.wifi_scan_explain,
        R.string.wifi_scan_denied_title,
        R.string.wifi_scan_denied,
    ),
    MICROPHONE(
        listOf(Manifest.permission.RECORD_AUDIO),
        R.string.mic_explain_title,
        R.string.mic_explain,
        R.string.mic_denied_title,
        R.string.mic_denied,
    ),
    VOCODER(
        listOf(Manifest.permission.RECORD_AUDIO),
        R.string.vocoder_explain_title,
        R.string.vocoder_explain,
        R.string.vocoder_denied_title,
        R.string.vocoder_denied,
    ),
    RECORD_SAMPLE(
        listOf(Manifest.permission.RECORD_AUDIO),
        R.string.sample_explain_title,
        R.string.sample_explain,
        R.string.sample_denied_title,
        R.string.sample_denied,
    ),

    /** Android 17 から要る。[needsLocalNetwork] の時だけ求める。 */
    @SuppressLint("InlinedApi")
    CAST(
        listOf(Manifest.permission.ACCESS_LOCAL_NETWORK),
        R.string.cast_explain_title,
        R.string.cast_explain,
        R.string.cast_denied_title,
        R.string.cast_denied,
    ),
}

/** 同じネットワークの機器と通信するのに、許可が要り、まだもらっていないか。 */
fun needsLocalNetwork(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
    context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

/**
 * ソースを有効にする流れ。理由を説明してから許可を求める。
 *
 * @return 流れを始める関数。
 */
@Composable
fun rememberPermissionFlow(request: PermissionRequest, onGranted: () -> Unit): () -> Unit {
    var step by rememberSaveable { mutableStateOf(Step.NONE) }
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted ->
        if (granted[request.permissions.first()] == true) onGranted() else step = Step.DENIED
    }

    when (step) {
        Step.NONE -> Unit
        Step.EXPLAIN -> PermissionDialog(
            title = request.explainTitle,
            message = request.explain,
            confirm = R.string.permission_continue,
            onDismiss = { step = Step.NONE },
        ) {
            launcher.launch(request.permissions.toTypedArray())
        }
        Step.DENIED -> PermissionDialog(
            title = request.deniedTitle,
            message = request.denied,
            confirm = R.string.open_settings,
            onDismiss = { step = Step.NONE },
        ) {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }
    }
    return { step = Step.EXPLAIN }
}

@Composable
private fun PermissionDialog(
    @StringRes title: Int,
    @StringRes message: Int,
    @StringRes confirm: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = DialogFrame,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(message)) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) { Text(stringResource(confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.not_now)) } },
    )
}

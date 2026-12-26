package io.github.cssho.kledotron.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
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

/**
 * 周辺 WiFi を有効にする流れ。理由を説明してから位置情報の許可を求める。
 *
 * @return 流れを始める関数。
 */
@Composable
fun rememberWifiScanPermissionFlow(onGranted: () -> Unit): () -> Unit {
    var step by rememberSaveable { mutableStateOf(Step.NONE) }
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) onGranted() else step = Step.DENIED
    }

    when (step) {
        Step.NONE -> Unit
        Step.EXPLAIN -> PermissionDialog(
            title = R.string.wifi_scan_explain_title,
            message = R.string.wifi_scan_explain,
            confirm = R.string.wifi_scan_continue,
            onDismiss = { step = Step.NONE },
        ) {
            // Android 12 以降は、正確な位置とおおよその位置を一緒に求める必要がある。
            launcher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
        Step.DENIED -> PermissionDialog(
            title = R.string.wifi_scan_denied_title,
            message = R.string.wifi_scan_denied,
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

package io.github.cssho.kledotron.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val ButtonPadding = PaddingValues(horizontal = 16.dp)

/** 枠だけのボタン。角の丸さは、ほかの項目とそろえる。 */
@Composable
fun FrameButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    container: Color = Color.Transparent,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) = OutlinedButton(
    onClick,
    modifier,
    enabled,
    ItemShape,
    ButtonDefaults.outlinedButtonColors(
        containerColor = container,
        contentColor = Color.White,
        disabledContainerColor = container,
        disabledContentColor = DisabledText,
    ),
    border = BorderStroke(1.dp, QuietLine),
    contentPadding = contentPadding,
    content = content,
)

/** その画面で一番よく使うボタン。1 つの画面に 1 つだけ置く。 */
@Composable
fun MainButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = Button(
    onClick,
    modifier,
    enabled,
    shape = ItemShape,
    colors = ButtonDefaults.buttonColors(containerColor = MainFill, contentColor = Color.Black),
    contentPadding = ButtonPadding,
    content = content,
)

/** 文字だけのボタン。オレンジは音を動かすものに使うので、ここでは白にする。 */
@Composable
fun TextAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) = TextButton(
    onClick,
    modifier,
    enabled,
    ItemShape,
    ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = DisabledText),
    contentPadding = contentPadding,
    content = content,
)

/** 入か切の印。押すのは行の全体なので、ここでは受け取らない。 */
@Composable
fun SwitchMark(isOn: Boolean) = Switch(
    isOn,
    onCheckedChange = null,
    colors = SwitchDefaults.colors(
        checkedThumbColor = Color.Black,
        checkedTrackColor = MainFill,
        uncheckedThumbColor = MarkLine,
        uncheckedTrackColor = Color.Transparent,
        uncheckedBorderColor = MarkLine,
    ),
)

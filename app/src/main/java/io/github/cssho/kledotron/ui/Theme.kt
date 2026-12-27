package io.github.cssho.kledotron.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.source.Origin

val EnvironmentColor = Color(0xFF00E5FF)
val UserColor = Color(0xFFFF9100)

/** シアンは環境由来の信号、オレンジはユーザーの操作。 */
val Origin.color get() = if (this == Origin.USER) UserColor else EnvironmentColor

/** 光っていない線。メーターの目盛りや、つながっていない枠。 */
val QuietLine = Color(0xFF333333)
/** 補足の文字。黒地で読める明るさを保つ。 */
val QuietText = Color(0xFF9E9E9E)

/** 押せないボタンの文字。押せないことが分かり、読める明るさにする。 */
val DisabledText = Color(0xFF6E6E6E)
/** 拍の頭など、光らせずに見分けさせる線。 */
val MarkLine = Color(0xFF5A5A5A)
/** 選んでいる所の面。 */
val SelectedFill = Color(0xFF2C2C2C)
/** 一番よく使うボタンの面。 */
val MainFill = Color(0xFFF2F2F2)

val ItemShape = RoundedCornerShape(10.dp)

/** 黒地から一段上がった面。 */
val Panel = Color(0xFF141414)

private val Colors = darkColorScheme(
    primary = UserColor,
    onPrimary = Color.Black,
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerHigh = Panel,
    surfaceContainerHighest = Panel,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFD0D0D0),
    outline = MarkLine,
    outlineVariant = QuietLine,
)

@Composable
fun KledotronTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = Colors, shapes = Shapes(extraLarge = RoundedCornerShape(20.dp)), content = content)

/** ダイアログの枠。黒地の画面と見分けられるように、細い線で囲む。 */
val DialogFrame: Modifier
    @Composable get() = Modifier.border(1.dp, QuietLine, AlertDialogDefaults.shape)

package io.github.cssho.kledotron.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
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
    // 部品の初期の色。オレンジは音を動かす値だけなので、そこで決めて使う。
    primary = MainFill,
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

/** 値が変わっても文字が揺れないように、数字の幅をそろえる。 */
private val Letters = Typography().run {
    fun TextStyle.even() = copy(fontFeatureSettings = "tnum")
    copy(
        displayLarge = displayLarge.even(),
        displayMedium = displayMedium.even(),
        displaySmall = displaySmall.even(),
        headlineLarge = headlineLarge.even(),
        headlineMedium = headlineMedium.even(),
        headlineSmall = headlineSmall.even(),
        titleLarge = titleLarge.even(),
        titleMedium = titleMedium.even(),
        titleSmall = titleSmall.even(),
        bodyLarge = bodyLarge.even(),
        bodyMedium = bodyMedium.even(),
        bodySmall = bodySmall.even(),
        labelLarge = labelLarge.even(),
        labelMedium = labelMedium.even(),
        labelSmall = labelSmall.even(),
    )
}

/** 動きの長さ(ミリ秒)。押した返事、引き出しなどの移動、映像と操作の出入りの順。 */
const val QUICK_MILLIS = 150
const val MOVE_MILLIS = 250
const val SLOW_MILLIS = 600

@Composable
fun KledotronTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = Colors, typography = Letters, shapes = Shapes(extraLarge = RoundedCornerShape(20.dp)), content = content)

/** ダイアログの枠。黒地の画面と見分けられるように、細い線で囲む。 */
val DialogFrame: Modifier
    @Composable get() = Modifier.border(1.dp, QuietLine, AlertDialogDefaults.shape)

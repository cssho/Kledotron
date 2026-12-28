package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** ボタンに使う記号。24 四方に、同じ太さの線で描く。 */
object Symbols {
    val ChevronDown = symbol("M6,9 L12,15 L18,9")
    val ChevronUp = symbol("M6,15 L12,9 L18,15")
    val Close = symbol("M6,6 L18,18 M18,6 L6,18")
    val Play = symbol(fill = "M8,5 L19,12 L8,19 Z")
    val Pause = symbol(fill = "M7,5.5 h3.5 v13 h-3.5 Z M13.5,5.5 h3.5 v13 h-3.5 Z")
    val Stop = symbol(fill = "M6.5,6.5 h11 v11 h-11 Z")
    val Microphone = symbol("M12,3 A3,3 0 0 1 15,6 V11 A3,3 0 0 1 9,11 V6 A3,3 0 0 1 12,3 Z M5.5,11 A6.5,6.5 0 0 0 18.5,11 M12,17.5 V21 M8.5,21 H15.5")
    val Record = symbol(fill = circle(12f, 12f, 6f))

    /** 隣の、演奏を止める [Stop] と見分けられるように、丸で囲む。 */
    val StopRecording = symbol(circle(12f, 12f, 9f), "M8.75,8.75 h6.5 v6.5 h-6.5 Z")
    val Settings = symbol(gear() + circle(12f, 12f, 3f))
    val Video = symbol("M4.5,6.5 H13.5 A1.5,1.5 0 0 1 15,8 V16 A1.5,1.5 0 0 1 13.5,17.5 H4.5 A1.5,1.5 0 0 1 3,16 V8 A1.5,1.5 0 0 1 4.5,6.5 Z M15,11 L21,7.5 V16.5 L15,13")
    val Next = symbol(fill = "M6,5.5 L15.5,12 L6,18.5 Z M16,5.5 h2.5 v13 h-2.5 Z")

    /** 曲の一覧と音符。曲を順に流す。 */
    val Bgm = symbol("M4,6 H14 M4,11 H12 M4,16 H9 M18,17 V6 L21.5,8" + circle(15.5f, 17f, 2.5f))
    val Left = symbol("M20,12 H4 M10,6 L4,12 L10,18")
    val Right = symbol("M4,12 H20 M14,6 L20,12 L14,18")
    val Add = symbol("M12,5 V19 M5,12 H19")
    val Trash = symbol("M4,7 H20 M9,7 V4 H15 V7 M6,7 L7,20 H17 L18,7 M10,11 V16 M14,11 V16")
    val Share = symbol(circle(18f, 5f, 2.5f) + circle(6f, 12f, 2.5f) + circle(18f, 19f, 2.5f) + "M8.2,10.8 L15.8,6.2 M8.2,13.2 L15.8,17.8")

    /** 差し込み口から抜けたプラグ。つなぎを外す。 */
    val Unplug = symbol("M1,12 H2.5 M7,7.5 V16.5 A4.5,4.5 0 0 1 7,7.5 Z M7,10 H10 M7,14 H10 M17,7.5 V16.5 A4.5,4.5 0 0 0 17,7.5 Z M21.5,12 H23")
}

private const val SIZE = 24f

private fun symbol(line: String? = null, fill: String? = null) = ImageVector.Builder(
    defaultWidth = SIZE.dp,
    defaultHeight = SIZE.dp,
    viewportWidth = SIZE,
    viewportHeight = SIZE,
).apply {
    val white = SolidColor(Color.White)
    if (line != null) {
        addPath(
            addPathNodes(line),
            stroke = white,
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    if (fill != null) addPath(addPathNodes(fill), fill = white)
}.build()

private fun circle(x: Float, y: Float, radius: Float) =
    "M${x - radius},$y A$radius,$radius 0 1 1 ${x + radius},$y A$radius,$radius 0 1 1 ${x - radius},$y Z "

/** 歯が 8 つの歯車の輪郭。 */
private fun gear(): String {
    val turn = 2 * PI / 8
    val corners = (0 until 8).flatMap { tooth ->
        // 歯の付け根から先へ、先から付け根へ。
        listOf(-0.30 to 7.0, -0.19 to 9.6, 0.19 to 9.6, 0.30 to 7.0).map { (shift, radius) ->
            val angle = (tooth + shift) * turn
            "${(12 + radius * cos(angle)).toFloat()},${(12 + radius * sin(angle)).toFloat()}"
        }
    }
    return corners.joinToString(" L", prefix = "M", postfix = " Z ")
}

/** @param label 読み上げる名前。隣に同じ意味の文字がある時は null。 */
@Composable
fun Symbol(image: ImageVector, @StringRes label: Int?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, size: Dp = 24.dp) =
    Icon(image, label?.let { stringResource(it) }, modifier.size(size), tint)

/** 枠のない、記号だけのボタン。 */
@Composable
fun SymbolAction(image: ImageVector, @StringRes label: Int, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    IconButton(
        onClick,
        modifier.size(48.dp),
        enabled,
        IconButtonDefaults.iconButtonColors(contentColor = Color.White, disabledContentColor = DisabledText),
    ) { Symbol(image, label) }

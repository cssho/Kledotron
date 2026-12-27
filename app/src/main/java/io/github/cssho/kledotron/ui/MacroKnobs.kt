package io.github.cssho.kledotron.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.source.MacroSource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val KnobSize = 68.dp
/** 端から端まで回すのに必要な、指の移動量。つまみより広く取り、細かく合わせられるようにする。 */
private val FullTurn = 260.dp
/** つまみの真上(-90 度)が真ん中。左右に 135 度ずつ回る。 */
private const val TOP = -90f
private const val CENTER = 0.5f
/** 真ん中のそばでは、ぴったり真ん中に止める。 */
private const val SNAP = 0.02f

/** パッチごとに名前と効き方が変わる、3 つのつまみ。 */
@Composable
fun MacroKnobs(macros: List<MacroSource>, holder: PatchHolder, anchors: Anchors, wiring: Wiring, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth()) {
        macros.forEachIndexed { index, macro ->
            Knob(
                position = { macro.position },
                label = macro.displayName,
                dialModifier = Modifier.anchor(anchors, Part.Dial(macro.id)),
                onChange = {
                    wiring.heldId = macro.id
                    macro.moveTo(it)
                    holder.setMacroPosition(index, macro.position)
                },
                onChangeFinished = {
                    wiring.heldId = null
                    holder.saveLastState()
                },
                onSelect = { wiring.select(macro.id) },
                // 回す操作より先に受け取り、長押しの後のなぞりは、回さずに線を引く。
                modifier = Modifier.weight(1f),
                wiringModifier = Modifier.drawsWireAfterLongPress(macro.id, wiring, anchors),
            )
        }
    }
}

/**
 * 上か右へなぞると増え、下か左へなぞると減る。2 回タップで真ん中に戻る。
 *
 * 名前や周りの余白も含めて、どこからなぞり始めてもよい。触っただけでは値は動かない。
 *
 * @param position 描く時に読む。回している間、部品を作り直さないため。
 */
@Composable
private fun Knob(
    position: () -> Float,
    label: String,
    dialModifier: Modifier,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    wiringModifier: Modifier = Modifier,
) {
    val select by rememberUpdatedState(onSelect)
    val currentPosition by rememberUpdatedState(position)
    // 読み上げ用の情報の更新は重いので、1% 刻みで伝える。
    val spokenPosition by remember { derivedStateOf { (currentPosition() * 100).roundToInt() / 100f } }
    val change by rememberUpdatedState(onChange)
    val finish by rememberUpdatedState(onChangeFinished)
    Column(
        modifier
            .pointerInput(Unit) {
                // 真ん中に止めている間も指の動きを数え、なぞり続ければ抜け出せるようにする。
                var dragged = CENTER
                detectDragGestures(
                    onDragStart = { dragged = currentPosition() },
                    onDragEnd = { finish() },
                    onDragCancel = { finish() },
                ) { pointer, amount ->
                    pointer.consume()
                    dragged = (dragged + (amount.x - amount.y) / FullTurn.toPx()).coerceIn(0f, 1f)
                    change(if (abs(dragged - CENTER) < SNAP) CENTER else dragged)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { select() },
                    onDoubleTap = {
                        change(CENTER)
                        finish()
                    },
                )
            }
            .then(wiringModifier)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                onClick {
                    select()
                    true
                }
                progressBarRangeInfo = ProgressBarRangeInfo(spokenPosition, 0f..1f)
                setProgress {
                    change(it)
                    finish()
                    true
                }
            },
        verticalArrangement = Arrangement.spacedBy((-10).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        KnobDial(position, dialModifier)
        Text(
            label,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun KnobDial(position: () -> Float, modifier: Modifier) {
    GlowCanvas(changes = { position().let {} }, modifier.size(KnobSize), blurStrength = 0.5f) {
        val radius = scope.size.minDimension / 2 - with(scope) { 6.dp.toPx() }
        val turn = (position() - CENTER) * DIAL_SWEEP
        dialTrack(radius)
        if (turn != 0f) arc(scope.center, radius, TOP, turn, UserColor, 1f, 3.dp)

        val angle = (TOP + turn) * PI.toFloat() / 180f
        val direction = Offset(cos(angle), sin(angle))
        line(scope.center + direction * (radius * 0.35f), scope.center + direction * (radius * 0.75f), UserColor, 1f, 3.dp)
    }
}

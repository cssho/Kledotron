package io.github.cssho.kledotron.show

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.createBitmap

private const val TITLE_SIZE = 30f
private const val NAME_SIZE = 42f
private const val MOST_NAME_WIDTH = 760

/** 隅に入れる、アプリ名とパッチ名の画像。 */
fun captionImage(appName: String, patchName: String): Bitmap {
    val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 255, 255, 255)
        textSize = TITLE_SIZE
        letterSpacing = 0.28f
    }
    val name = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 255, 255, 255)
        textSize = NAME_SIZE
        typeface = Typeface.create(Typeface.DEFAULT, 500, false)
        letterSpacing = 0.04f
    }
    // 長い名前は、入る所までで切る。
    val fits = name.breakText(patchName, true, MOST_NAME_WIDTH.toFloat(), null)
    val shown = if (fits < patchName.length) patchName.take((fits - 1).coerceAtLeast(0)) + "…" else patchName
    val width = maxOf(title.measureText(appName), name.measureText(shown)).toInt() + 4
    val image = createBitmap(width, (TITLE_SIZE + NAME_SIZE * 1.7f).toInt())
    with(Canvas(image)) {
        drawText(appName, 0f, TITLE_SIZE, title)
        drawText(shown, 0f, TITLE_SIZE + NAME_SIZE * 1.25f, name)
    }
    return image
}

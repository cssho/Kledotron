package io.github.cssho.kledotron.show

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private const val EGL_RECORDABLE_ANDROID = 0x3142
private const val GL_HALF_FLOAT_COLORS = "GL_EXT_color_buffer_half_float"
private const val GL_FLOAT_COLORS = "GL_EXT_color_buffer_float"

/** 1 つのスレッドで使う、OpenGL の描く場所。 */
class ShowEgl {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    /** 画面がない間も、画像を作れるようにする。 */
    private val idle: EGLSurface

    init {
        check(EGL14.eglInitialize(display, null, 0, null, 0)) { "eglInitialize failed" }
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, IntArray(1), 0)
        config = checkNotNull(found[0]) { "no EGL config" }
        val version = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, version, 0)
        val tiny = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        idle = EGL14.eglCreatePbufferSurface(display, config, tiny, 0)
        check(use(idle)) { "eglMakeCurrent failed" }
    }

    fun open(surface: Surface): EGLSurface =
        EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)

    fun close(surface: EGLSurface) {
        use(idle)
        EGL14.eglDestroySurface(display, surface)
    }

    fun use(surface: EGLSurface): Boolean = EGL14.eglMakeCurrent(display, surface, surface, context)

    fun useNone() = use(idle)

    fun show(surface: EGLSurface): Boolean = EGL14.eglSwapBuffers(display, surface)

    fun setTime(surface: EGLSurface, nanos: Long) = EGLExt.eglPresentationTimeANDROID(display, surface, nanos)

    fun setInterval(frames: Int) = EGL14.eglSwapInterval(display, frames)

    fun widthOf(surface: EGLSurface) = query(surface, EGL14.EGL_WIDTH)

    fun heightOf(surface: EGLSurface) = query(surface, EGL14.EGL_HEIGHT)

    private fun query(surface: EGLSurface, name: Int) =
        IntArray(1).also { EGL14.eglQuerySurface(display, surface, name, it, 0) }[0]

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, idle)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}

private class Program(vertex: String, fragment: String) {
    private val id = glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        for ((type, source) in listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment)) {
            val shader = glCreateShader(type)
            glShaderSource(shader, source)
            glCompileShader(shader)
            val result = IntArray(1)
            glGetShaderiv(shader, GL_COMPILE_STATUS, result, 0)
            check(result[0] != 0) { "shader: ${glGetShaderInfoLog(shader)}" }
            glAttachShader(id, shader)
            glDeleteShader(shader)
        }
        glLinkProgram(id)
        val result = IntArray(1)
        glGetProgramiv(id, GL_LINK_STATUS, result, 0)
        check(result[0] != 0) { "program: ${glGetProgramInfoLog(id)}" }
    }

    fun use() = glUseProgram(id)

    fun set(name: String, value: Float) = glUniform1f(place(name), value)

    fun set(name: String, x: Float, y: Float) = glUniform2f(place(name), x, y)

    fun set(name: String, x: Float, y: Float, z: Float) = glUniform3f(place(name), x, y, z)

    fun set(name: String, unit: Int, image: Image) = set(name, unit, image.texture)

    fun set(name: String, unit: Int, texture: Int) {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(GL_TEXTURE_2D, texture)
        glUniform1i(place(name), unit)
    }

    private fun place(name: String) = places.getOrPut(name) { glGetUniformLocation(id, name) }
}

/** 描き込める画像。 */
private class Image(val width: Int, val height: Int, isDeep: Boolean) {
    val texture: Int
    val frame: Int

    init {
        val ids = IntArray(1)
        glGenTextures(1, ids, 0)
        texture = ids[0]
        glBindTexture(GL_TEXTURE_2D, texture)
        glTexStorage2D(GL_TEXTURE_2D, 1, if (isDeep) GL_RGBA16F else GL_RGBA8, width, height)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glGenFramebuffers(1, ids, 0)
        frame = ids[0]
        glBindFramebuffer(GL_FRAMEBUFFER, frame)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "framebuffer is incomplete" }
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
    }

    /** 前の中身は使わない。タイル型の GPU で、読み戻しを省く。 */
    fun target() {
        glBindFramebuffer(GL_FRAMEBUFFER, frame)
        glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, intArrayOf(GL_COLOR_ATTACHMENT0), 0)
        glViewport(0, 0, width, height)
    }
}

/** [Light] の線を、残像とにじみを付けて 1 枚の絵にする。 */
class ShowPainter(private val width: Int, private val height: Int) {
    private val isDeep = glGetString(GL_EXTENSIONS).orEmpty().let { GL_FLOAT_COLORS in it || GL_HALF_FLOAT_COLORS in it }
    private val line = Program(LINE_VERTEX, LINE_FRAGMENT)
    private val fade = Program(FULL_VERTEX, TRAIL_FRAGMENT)
    private val blur = Program(FULL_VERTEX, BLUR_FRAGMENT)
    private val compose = Program(FULL_VERTEX, COMPOSE_FRAGMENT)

    private val writing = Program(CAPTION_VERTEX, CAPTION_FRAGMENT)

    private val lines = Image(width, height, isDeep)
    private var trail = Image(width / 2, height / 2, isDeep)
    private var nextTrail = Image(width / 2, height / 2, isDeep)
    private val near = List(2) { Image(width / 4, height / 4, isDeep) }
    private val far = List(2) { Image(width / 12, height / 12, isDeep) }
    private val result = Image(width, height, isDeep = false)
    private val still = Program(FULL_VERTEX, CAPTION_FRAGMENT)
    private val kept = Image(width, height, isDeep = false)

    private val caption = IntArray(1)
    private var captionWidth = 0
    private var captionHeight = 0

    private val shape = IntArray(1)
    private val empty = IntArray(1)
    private val buffers = IntArray(2)

    init {
        glGenVertexArrays(1, empty, 0)
        glGenVertexArrays(1, shape, 0)
        glGenBuffers(2, buffers, 0)
        glBindVertexArray(shape[0])
        val corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        corners.put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).flip()
        glBindBuffer(GL_ARRAY_BUFFER, buffers[0])
        glBufferData(GL_ARRAY_BUFFER, 32, corners, GL_STATIC_DRAW)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, 0)
        glBindBuffer(GL_ARRAY_BUFFER, buffers[1])
        var offset = 0
        for ((place, size) in listOf(1 to 4, 2 to 4, 3 to 4)) {
            glEnableVertexAttribArray(place)
            glVertexAttribPointer(place, size, GL_FLOAT, false, Light.FLOATS * 4, offset * 4)
            glVertexAttribDivisor(place, 1)
            offset += size
        }
        glBindVertexArray(0)
        glDisable(GL_DEPTH_TEST)
    }

    fun setCaption(image: Bitmap?) {
        captionWidth = image?.width ?: 0
        captionHeight = image?.height ?: 0
        if (image == null) return
        if (caption[0] == 0) glGenTextures(1, caption, 0)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, caption[0])
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, image, 0)
    }

    private fun writeCaption() {
        if (captionWidth == 0) return
        glEnable(GL_BLEND)
        glBlendEquation(GL_FUNC_ADD)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        writing.use()
        writing.set("image", 0, caption[0])
        writing.set("low", CAPTION_LEFT * 2f / width - 1f, CAPTION_BOTTOM * 2f / height - 1f)
        writing.set("high", (CAPTION_LEFT + captionWidth) * 2f / width - 1f, (CAPTION_BOTTOM + captionHeight) * 2f / height - 1f)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        glDisable(GL_BLEND)
    }

    /** @param seconds 前に描いてからの時間。残像の弱まり方に使う。 */
    fun paint(light: Light, stage: Stage, seconds: Float, seed: Float) {
        lines.target()
        glClearColor(0f, 0f, 0f, 0f)
        glClear(GL_COLOR_BUFFER_BIT)
        glEnable(GL_BLEND)
        // つなぎ目や重なりが、そこだけ明るくならないようにする。
        glBlendEquation(GL_MAX)
        line.use()
        line.set("scale", 1f / HALF_WIDTH, 1f)
        line.set("pixel", 2f / height)
        glBindVertexArray(shape[0])
        glBindBuffer(GL_ARRAY_BUFFER, buffers[1])
        glBufferData(GL_ARRAY_BUFFER, light.count * Light.FLOATS * 4, light.flip(), GL_STREAM_DRAW)
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, light.count)
        glDisable(GL_BLEND)
        glBindVertexArray(empty[0])

        nextTrail.target()
        fade.use()
        fade.set("before", 0, trail)
        fade.set("now", 1, lines)
        fade.set("decay", exp(-seconds * (TRAIL_FADE - TRAIL_LINGER * stage.texture.linger) * (1f - TRAIL_REVERB * stage.reverb)))
        val pull = if (stage.isMoving) seconds else 0f
        fade.set("spread", 1f - pull * stage.trailSpread)
        val swirl = pull * (TRAIL_SWIRL + 1.2f * stage.spin) * stage.trailSwirl
        fade.set("swirl", cos(swirl), sin(swirl))
        fill()
        trail = nextTrail.also { nextTrail = trail }

        blur.use()
        blurInto(trail, near, 1f)
        blurInto(near[1], far, 1f)

        result.target()
        compose.use()
        compose.set("lines", 0, lines)
        compose.set("trail", 1, trail)
        compose.set("near", 2, near[1])
        compose.set("far", 3, far[1])
        compose.set("seed", seed)
        val glow = GLOW * (0.5f + 0.35f * stage.padBrightness)
        val sky = GLOW * stage.ambientLight * 0.6f
        val cyan = Tint.Environment
        compose.set(
            "glow",
            stage.tint.red * glow + cyan.red * sky,
            stage.tint.green * glow + cyan.green * sky,
            stage.tint.blue * glow + cyan.blue * sky,
        )
        fill()
        writeCaption()
    }

    private fun blurInto(from: Image, pair: List<Image>, step: Float) {
        val (across, down) = pair
        across.target()
        blur.set("image", 0, from)
        blur.set("offset", step / across.width, 0f)
        fill()
        down.target()
        blur.set("image", 0, across)
        blur.set("offset", 0f, step / down.height)
        fill()
    }

    private fun fill() = glDrawArrays(GL_TRIANGLES, 0, 3)

    /** 今の絵を取っておく。 */
    fun keep() {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, result.frame)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, kept.frame)
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST)
    }

    /** 取っておいた絵を、[share] の割合で今の絵に重ねる。 */
    fun mixKept(share: Float) {
        glBindFramebuffer(GL_FRAMEBUFFER, result.frame)
        glViewport(0, 0, width, height)
        glEnable(GL_BLEND)
        glBlendEquation(GL_FUNC_ADD)
        glBlendColor(0f, 0f, 0f, share)
        glBlendFunc(GL_CONSTANT_ALPHA, GL_ONE_MINUS_CONSTANT_ALPHA)
        still.use()
        still.set("image", 0, kept)
        fill()
        glDisable(GL_BLEND)
    }

    /** できた絵を、今の描く場所いっぱいに写す。 */
    fun copyTo(targetWidth: Int, targetHeight: Int) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, result.frame)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)
        glBlitFramebuffer(0, 0, width, height, 0, 0, targetWidth, targetHeight, GL_COLOR_BUFFER_BIT, GL_LINEAR)
    }

    private companion object {
        const val TRAIL_FADE = 5f
        const val TRAIL_LINGER = 3.4f
        /** 残響が深いほど、残像を長くする。 */
        const val TRAIL_REVERB = 0.45f
        const val TRAIL_SWIRL = 0.14f
        const val GLOW = 0.1f
        /** 投稿アプリの説明文に隠れにくい高さにする(px)。 */
        const val CAPTION_LEFT = 90f
        const val CAPTION_BOTTOM = 380f
    }
}

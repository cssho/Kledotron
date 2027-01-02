package io.github.cssho.kledotron.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.cssho.kledotron.Language
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.Settings
import io.github.cssho.kledotron.audio.NativeEngine
import io.github.cssho.kledotron.midi.MidiOutput
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.shownName
import io.github.cssho.kledotron.play.Bgm
import io.github.cssho.kledotron.play.Playback
import io.github.cssho.kledotron.record.SoundRecording
import io.github.cssho.kledotron.sample.SampleStore
import io.github.cssho.kledotron.sample.SampleStudio
import io.github.cssho.kledotron.show.HideSystemBars
import io.github.cssho.kledotron.show.Loop
import io.github.cssho.kledotron.show.Recording
import io.github.cssho.kledotron.show.RecordingMessage
import io.github.cssho.kledotron.show.Review
import io.github.cssho.kledotron.show.ShowScreen
import io.github.cssho.kledotron.show.SoundButton
import io.github.cssho.kledotron.show.captionImage
import io.github.cssho.kledotron.show.rememberShowRenderer
import io.github.cssho.kledotron.songs.News
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import io.github.cssho.kledotron.ui.MainButton
import io.github.cssho.kledotron.ui.Symbol
import io.github.cssho.kledotron.ui.SymbolAction
import io.github.cssho.kledotron.ui.Symbols
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** メーターの描き直しは 30 回/秒程度に抑え、電力を使いすぎないようにする。 */
private const val METER_FRAME_MILLIS = 33L
/** 縦画面で、全部のソースが一度に見える列の数。 */
private const val METER_COLUMNS = 5
/** 横長でも、これより低い画面(横向きのスマホ)では、一番下の並びを絵の下に移し、操作に高さを全部使う。 */
private val ShortScreen = 480.dp
private val NarrowestMeter = 60.dp
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    playback: Playback,
    bgm: Bgm,
    news: News,
    sources: SourceRegistry,
    patchHolder: PatchHolder,
    settings: Settings,
    midi: MidiOutput,
    sound: SoundRecording,
    studio: SampleStudio,
    samples: SampleStore,
    onShowing: (Boolean) -> Unit,
    onLanguage: (Language) -> Unit,
    onEnable: (Source) -> Unit,
) {
    var isShowing by rememberSaveable { mutableStateOf(false) }
    /** 絵だけの画面を開いて、すぐに録画する長さ。 */
    var loop by remember { mutableStateOf<Loop?>(null) }
    LaunchedEffect(isShowing) { onShowing(isShowing) }
    var hasCaption by rememberSaveable { mutableStateOf(true) }
    var rounds by rememberSaveable { mutableIntStateOf(1) }
    val options = PictureOptions(settings.picture, hasCaption, settings::choosePicture) { hasCaption = it }
    val renderer = rememberShowRenderer(sources, patchHolder, settings.picture)
    val isPlaying = playback.isPlaying
    val onToggle = playback::toggle
    val recorded = sound.state
    if (recorded is Recording.Saved) {
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            Review(recorded, isPlaying, onToggle, onClose = sound::dismiss)
        }
        return
    }
    val wiring = remember { Wiring(patchHolder) }
    val drawer = rememberDrawer()
    // 曲を替えたら、前の曲のつながりを開いたままにしない。
    LaunchedEffect(patchHolder.currentId) { wiring.close() }
    val isIdle = !wiring.isOpen && !drawer.isOpen
    val isReadyToRest = isPlaying && !isShowing && !playback.hasError && isIdle && settings.hasSeenGuide
    val rest = rememberRest(isReadyToRest, settings.restSeconds)
    if (isShowing) {
        ShowScreen(
            renderer,
            sources,
            patchHolder,
            hasCaption,
            loop,
            isPlaying,
            onToggle,
            onClose = { isShowing = false },
        )
        return
    }
    if (bgm.isOn) {
        BgmScreen(bgm, playback, renderer, sources, patchHolder, settings.picture, settings.bgmCaption)
        return
    }
    val frame = rememberMeterFrame()
    val animationFrame = rememberAnimationFrame(isPlaying)
    val songStep = remember(isPlaying) {
        derivedStateOf {
            frame.longValue
            if (isPlaying) NativeEngine.songStep() else null
        }
    }
    val tools = remember(songStep) { EditorTools(sources, settings, studio, samples, songStep) }
    BackHandler(enabled = wiring.isOpen, onBack = wiring::close)
    BackHandler(enabled = drawer.isOpen, onBack = drawer::close)

    val isResting = rest.isResting
    /** 更新内容で選んだ曲の ID。 */
    var wanted by remember { mutableStateOf<String?>(null) }
    val canShowNews = isIdle && !isResting && settings.hasSeenGuide && recorded != Recording.Running
    LaunchedEffect(news.isUnseen, canShowNews) {
        if (news.isUnseen && canShowNews) {
            drawer.open(Sheet.News)
            news.see()
        }
    }
    if (isResting) HideSystemBars()
    val appName = stringResource(R.string.app_name)
    val patchName = patchHolder.shownName
    LaunchedEffect(isResting, patchName, hasCaption) { renderer.setCaption(if (isResting && hasCaption) captionImage(appName, patchName) else null) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).then(rest.watching)) {
        val isWide = maxWidth > maxHeight
        val isShort = isWide && maxHeight < ShortScreen
        val density = LocalDensity.current
        var controlsTop by remember { mutableStateOf(0.dp) }
        var footerTop by remember { mutableStateOf(0.dp) }
        var headerBottom by remember { mutableStateOf(0.dp) }
        val places = remember { GuidePlaces() }
        // つながっていなければ、なぞっても何も変わらないので示さない。
        val touches = listOf(sources.touchX, sources.touchY).filter { it in sources.shown }.map { it.id }
        val showsPosition = patchHolder.connections.keys.any { it.sourceId in touches }
        Backdrop(renderer, sources, isWide, isResting, headerBottom, controlsTop, if (isShort) footerTop else 0.dp, showsPosition)
        // 絵だけの間は時計などを隠すので、出入りのたびに操作の位置がずれないようにする。
        val margins = Modifier.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)).imePadding()
        val status = @Composable {
            Resting(!isResting) {
                Box(Modifier.onGloballyPositioned { headerBottom = with(density) { (it.positionInRoot().y + it.size.height).toDp() } }) {
                    PatchPicker(patchHolder, wanted, { wanted = null }, nameModifier = Modifier.onGloballyPositioned { places.song = it.boundsInRoot() })
                }
            }
            RecordingMessage(recorded, sound::dismiss)
            if (playback.hasError) Text(stringResource(R.string.audio_error), color = MaterialTheme.colorScheme.error)
        }
        val footer = @Composable { Footer(isPlaying, onToggle, drawer) { SoundButton(sound, isPlaying) } }
        val footerInControls = footer.takeIf { !isShort }
        val controls = @Composable { modifier: Modifier ->
            BoxWithConstraints(modifier) {
                val available = maxHeight
                val place = if (isWide) Modifier.align(Alignment.CenterEnd).width(wideControls(maxWidth)) else Modifier.align(Alignment.BottomCenter)
                Box(place) {
                    Resting(!isResting) {
                        val scroll = rememberScrollState()
                        // 画面に収まらない時も、つなぐ面を見せる。引いている間は、狙っているパートを動かさない。
                        val showsPanel = wiring.isOpen && wiring.pointer == null
                        LaunchedEffect(showsPanel) { if (showsPanel) scroll.animateScrollTo(if (sources.macros.any { it.id == wiring.sourceId }) scroll.maxValue else 0) }
                        Box(Modifier.onGloballyPositioned { controlsTop = with(density) { it.positionInRoot().y.toDp() } }) {
                            // 上の余白は、受け口の枠の光が、スクロールの境目で切れないようにするため。
                            PlayControls(
                                sources,
                                patchHolder,
                                settings,
                                wiring,
                                drawer,
                                available,
                                isPlaying,
                                frame,
                                animationFrame,
                                onEnable,
                                scroll,
                                places,
                                Modifier.padding(top = 8.dp),
                                sheet = {
                                    when (it) {
                                        is Sheet.Part -> PartSheet(drawer, it.section, patchHolder, tools, available, isWide, footerInControls)
                                        Sheet.Record -> DrawerSheet(drawer, available, isWide, footerInControls, { DrawerTitle(R.string.show_record) }, action = {
                                            RecordActions(
                                                patchHolder,
                                                rounds,
                                                isRecordingSound = sound.state == Recording.Running,
                                                onRecord = {
                                                    loop = it
                                                    isShowing = true
                                                    drawer.close()
                                                },
                                                // 見え方を確かめてから録れるように、戻った時も開いたままにする。
                                                onPictureOnly = {
                                                    loop = null
                                                    isShowing = true
                                                },
                                            )
                                        }) {
                                            RecordEditor(options, patchHolder, rounds, onRounds = { rounds = it })
                                        }
                                        Sheet.Bgm -> DrawerSheet(drawer, available, isWide, footerInControls, { DrawerTitle(R.string.bgm_title) }, action = {
                                            BgmActions(settings, patchHolder, sound.state == Recording.Running) {
                                                drawer.close()
                                                playback.startBgm(it)
                                            }
                                        }) {
                                            BgmEditor(settings, patchHolder)
                                        }
                                        Sheet.News -> DrawerSheet(drawer, available, isWide, footerInControls, { DrawerTitle(R.string.news_title) }) {
                                            NewsEditor(news, patchHolder) { wanted = it }
                                        }
                                        Sheet.Settings -> DrawerSheet(drawer, available, isWide, footerInControls, { DrawerTitle(R.string.tab_settings) }) {
                                            SettingsEditor(options, sources, settings, midi, playback, frame, onLanguage, onEnable, { drawer.open(Sheet.News) }) {
                                                drawer.close()
                                                settings.seeGuide(false)
                                            }
                                        }
                                    }
                                },
                                footer = footerInControls,
                            )
                        }
                    }
                }
            }
        }
        if (isWide) {
            // 曲名は絵の側だけに置き、操作は画面の上まで使う。
            BoxWithConstraints(margins.padding(16.dp)) {
                // 引き出しの面は、操作の幅より 16 dp 広い。
                val beside = Modifier.width(maxWidth - wideControls(maxWidth) - 32.dp)
                controls(Modifier.fillMaxSize())
                Column(beside, Arrangement.spacedBy(12.dp)) { status() }
                if (isShort) {
                    Box(beside.align(Alignment.BottomStart)) {
                        Resting(!isResting) {
                            Box(Modifier.onGloballyPositioned { footerTop = with(density) { it.positionInRoot().y.toDp() } }) { footer() }
                        }
                    }
                }
            }
        } else {
            Column(margins.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                status()
                controls(Modifier.weight(1f).fillMaxWidth())
            }
        }
        // 使ってみている間は、じゃまをしない。
        if (!settings.hasSeenGuide && isIdle && controlsTop > 0.dp) {
            val right = places.controls?.takeIf { isWide }?.let { with(density) { it.left.toDp() } } ?: maxWidth
            val bottom = when {
                !isWide -> controlsTop
                isShort -> footerTop
                else -> maxHeight
            }
            Guide(places, DpRect(8.dp, headerBottom + 8.dp, right - 8.dp, bottom - 8.dp)) { settings.seeGuide(true) }
        }
    }
}

/** 一番下の並び。録音の時間が出て幅が変わっても、ほかのボタンが動かないように、左右に分ける。 */
@Composable
private fun Footer(isPlaying: Boolean, onToggle: () -> Unit, drawer: Drawer, recordButton: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        SymbolAction(Symbols.Settings, R.string.tab_settings, { drawer.toggle(Sheet.Settings) })
        SymbolAction(Symbols.Video, R.string.show_record, { drawer.toggle(Sheet.Record) })
        SymbolAction(Symbols.Bgm, R.string.bgm_title, { drawer.toggle(Sheet.Bgm) })
        Spacer(Modifier.weight(1f))
        recordButton()
        val symbol: @Composable RowScope.() -> Unit = {
            if (isPlaying) Symbol(Symbols.Stop, R.string.stop) else Symbol(Symbols.Play, R.string.play)
        }
        // 白いボタンは 1 つだけにする。録画と BGM の引き出しでは、中の開始ボタンに譲る。
        val yields = drawer.sheet == Sheet.Record || drawer.sheet == Sheet.Bgm
        if (yields) FrameButton(onToggle, content = symbol) else MainButton(onToggle, content = symbol)
    }

/** 流れる動きのための時計。止めている間と、端末の設定で動きを切っている間は 0。 */
@Composable
private fun rememberAnimationFrame(isRunning: Boolean): LongState {
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(isRunning) {
        val motion = coroutineContext[MotionDurationScale]
        snapshotFlow { isRunning && motion?.scaleFactor != 0f }.collectLatest { isMoving ->
            frame.longValue = 0L
            // 画面の更新のたびに描く。120 回/秒の端末で 60 回に間引くと、間隔が不ぞろいになってカクつく。
            while (isMoving) withFrameNanos { frame.longValue = it }
        }
    }
    return frame
}

@Composable
private fun rememberMeterFrame(): LongState {
    val frame = remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        // delay は画面を消しても止まらない。離れている間も描き直しを続けて、電池を使ってしまう。
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // withFrameNanos で待つと、描かない時も画面の更新(120 回/秒など)のたびに処理が動く。
                delay(METER_FRAME_MILLIS)
                frame.longValue++
            }
        }
    }
    return frame
}

package com.cronosmanager.app.ui.components

import dev.chrisbanes.haze.haze
import androidx.compose.runtime.key
import androidx.compose.runtime.CompositionLocalProvider
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.cronosmanager.app.data.AppPrefs
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeState
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning

fun onAccentColor(): Color {
    val avg = (CronosBlue.luminance() + CronosCyan.luminance()) * 0.5f
    return if (avg > 0.45f) Color(0xFF0A0D14) else Color.White
}

/** Theme-aware hairline border/divider color (crisp across Light, Dark, AMOLED, and Material You). */
fun glassHairlineColor(alpha: Float = 0.09f): Color =
    if (IsLightTheme) Color(0xFF0F172A).copy(alpha = (alpha * 1.35f).coerceAtMost(0.24f))
    else Color.White.copy(alpha = alpha)

/** Theme-aware track/background fill for progress bars, segmented rails, and disabled surfaces. */
fun glassTrackColor(alpha: Float = 0.08f): Color =
    if (IsLightTheme) Color(0xFF0F172A).copy(alpha = (alpha * 1.25f).coerceAtMost(0.18f))
    else Color.White.copy(alpha = alpha)

/** Theme-aware high-contrast marker/dot color on glass surfaces. */
fun glassMarkerColor(alpha: Float = 0.85f): Color =
    if (IsLightTheme) Color(0xFF0F172A).copy(alpha = (alpha * 0.85f).coerceAtMost(0.85f))
    else Color.White.copy(alpha = alpha)

class SheetContentSlot(val draw: @Composable ColumnScope.() -> Unit)

class SheetOverlayEntry(
    val key: Any,
    val dismissState: State<() -> Unit>,
    val glowState: State<Color>,
    val paddingState: State<PaddingValues>,
    val slotState: State<SheetContentSlot>,
)

class SheetOverlayHost {
    val entries = mutableStateListOf<SheetOverlayEntry>()

    fun push(entry: SheetOverlayEntry) {
        entries.removeAll { it.key == entry.key }
        entries.add(entry)
    }

    fun remove(key: Any) {
        entries.removeAll { it.key == key }
    }
}

class FloatingFabSlot(val draw: @Composable BoxScope.(HazeState?) -> Unit)

class FloatingFabHost {
    var slot by mutableStateOf<FloatingFabSlot?>(null)
}

/** Tracks active fullscreen overlays (Text Editor, File Diff) so BottomNav & FAB hide cleanly. */
class ChromeVisibilityHost {
    private val blockers = mutableStateListOf<Any>()
    val hideBottomChrome: Boolean get() = blockers.isNotEmpty()

    fun acquire(token: Any) {
        if (token !in blockers) blockers.add(token)
    }

    fun release(token: Any) {
        blockers.remove(token)
    }
}

val LocalContentHazeState = compositionLocalOf<HazeState?> { null }
val LocalSheetOverlayHost = compositionLocalOf<SheetOverlayHost?> { null }
val LocalFloatingFabHost = compositionLocalOf<FloatingFabHost?> { null }
val LocalChromeVisibilityHost = compositionLocalOf<ChromeVisibilityHost?> { null }

/**
 * Provides in-window Haze smoked-blur and 120Hz swipe-down CronosBottomSheet hosting for
 * standalone activities (Photo Viewer, PDF Viewer, External Text Viewer) so every sheet
 * matches Cronos Manager's frosted glass look with zero solid fallbacks.
 */
@Composable
fun CronosSmokedActivityHost(
    modifier: Modifier = Modifier,
    overlay: @Composable BoxScope.(HazeState) -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val hazeState = remember { HazeState() }
    val sheetHost = remember { SheetOverlayHost() }
    CompositionLocalProvider(
        LocalContentHazeState provides hazeState,
        LocalSheetOverlayHost provides sheetHost,
    ) {
        val hasActiveSheets = sheetHost.entries.isNotEmpty()
        val contentMod = if (hasActiveSheets) {
            Modifier.fillMaxSize().haze(state = hazeState)
        } else {
            Modifier.fillMaxSize()
        }
        Box(modifier = modifier.fillMaxSize()) {
            Box(modifier = contentMod) {
                content()
            }
            overlay(hazeState)
            sheetHost.entries.forEach { entry ->
                key(entry.key) {
                    CronosBottomSheetSurface(
                        entry = entry,
                        hazeState = hazeState,
                    )
                }
            }
        }
    }
}

fun cronosSpecularBorder(isLight: Boolean): Brush = if (isLight) {
    Brush.verticalGradient(
        listOf(
            Color(0xFF0F172A).copy(alpha = 0.18f),
            Color(0xFF0F172A).copy(alpha = 0.08f),
            Color(0xFF0F172A).copy(alpha = 0.20f),
        ),
    )
} else {
    Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.36f),
            Color.White.copy(alpha = 0.10f),
            Color.White.copy(alpha = 0.24f),
        ),
    )
}

fun cronosSheetHazeStyle(isLight: Boolean): HazeStyle = HazeStyle(
    backgroundColor = if (isLight) Color(0xFFF2F5FA) else Color.Black,
    tints = listOf(
        HazeTint(
            if (isLight) Color(0xFFF2F5FA).copy(alpha = 0.74f)
            else Color.Black.copy(alpha = 0.50f),
        ),
    ),
    blurRadius = 24.dp,
)

/** Shared neutral card surface matching Pure Material, Light, AMOLED Obsidian, and Dark Glass. */
fun Modifier.cronosCardSurface(
    shape: RoundedCornerShape = RoundedCornerShape(22.dp),
    glow: Color = CronosBlue,
): Modifier = when {
    AppPrefs.themeMode == ThemeMode.PureMaterial -> this
        .clip(shape)
        .background(SolidSurface)
        .border(0.8.dp, SolidSurfaceRim, shape)

    IsLightTheme -> this
        .clip(shape)
        .background(Color.White.copy(alpha = 0.90f))
        .border(
            width = 0.9.dp,
            color = if (glow == CronosBlue) Color(0xFF0F172A).copy(alpha = 0.09f) else glow.copy(alpha = 0.30f),
            shape = shape,
        )

    AppPrefs.amoled -> this
        .clip(shape)
        .background(Color(0xFF0A0A0A).copy(alpha = 0.90f))
        .border(
            width = 0.8.dp,
            color = if (glow == CronosBlue) Color.White.copy(alpha = 0.09f) else glow.copy(alpha = 0.24f),
            shape = shape,
        )

    else -> this
        .clip(shape)
        .background(Color(0xFF121212).copy(alpha = 0.88f))
        .border(
            width = 0.8.dp,
            color = if (glow == CronosBlue) Color.White.copy(alpha = 0.10f) else glow.copy(alpha = 0.24f),
            shape = shape,
        )
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(22.dp),
    glow: Color = CronosBlue,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .cronosCardSurface(shape = shape, glow = glow)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
fun GlassModalCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(26.dp),
    glow: Color = CronosCyan,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    useHaze: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val hazeState = if (useHaze) LocalContentHazeState.current else null
    val surfaceModifier = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> Modifier
            .clip(shape)
            .background(SolidSurface)
            .border(0.8.dp, SolidSurfaceRim, shape)

        hazeState != null -> Modifier
            .shadow(elevation = if (IsLightTheme) 16.dp else 22.dp, shape = shape, clip = false)
            .clip(shape)
            .hazeChild(
                state = hazeState,
                style = cronosSheetHazeStyle(IsLightTheme),
            )
            .border(1.dp, cronosSpecularBorder(IsLightTheme), shape)

        IsLightTheme -> Modifier
            .clip(shape)
            .background(Color(0xFFF6F8FC).copy(alpha = 0.97f))
            .border(0.9.dp, glow.copy(alpha = 0.28f), shape)

        AppPrefs.amoled -> Modifier
            .clip(shape)
            .background(Color(0xFF0A0A0A).copy(alpha = 0.96f))
            .border(1.dp, cronosSpecularBorder(false), shape)

        else -> Modifier
            .clip(shape)
            .background(Color(0xFF121212).copy(alpha = 0.96f))
            .border(1.dp, cronosSpecularBorder(false), shape)
    }

    Column(
        modifier = modifier
            .then(surfaceModifier)
            .padding(contentPadding),
        content = content,
    )
}

@NonSkippableComposable
@Composable
fun CronosBottomSheet(
    onDismissRequest: () -> Unit,
    glow: Color = CronosCyan,
    contentPadding: PaddingValues = PaddingValues(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 18.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val host = LocalSheetOverlayHost.current
    if (host != null) {
        val dismissState = rememberUpdatedState(onDismissRequest)
        val glowState = rememberUpdatedState(glow)
        val paddingState = rememberUpdatedState(contentPadding)
        val slotState = rememberUpdatedState(SheetContentSlot(content))
        val entry = remember {
            SheetOverlayEntry(
                key = Any(),
                dismissState = dismissState,
                glowState = glowState,
                paddingState = paddingState,
                slotState = slotState,
            )
        }
        DisposableEffect(host, entry) {
            host.push(entry)
            onDispose {
                host.remove(entry.key)
            }
        }
        return
    }

    val sheetShape = RoundedCornerShape(28.dp)
    val cfg = LocalConfiguration.current
    val isLandscape = cfg.screenWidthDp > cfg.screenHeightDp
    val maxSheetHeight = (cfg.screenHeightDp * if (isLandscape) 0.90f else 0.80f).dp
    val maxSheetWidth = if (isLandscape || cfg.screenWidthDp >= 600) 680.dp else 540.dp
    val sheetBg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        IsLightTheme -> Color(0xFFF6F8FC).copy(alpha = 0.98f)
        AppPrefs.amoled -> Color(0xFF0A0A0A).copy(alpha = 0.97f)
        else -> Color(0xFF121212).copy(alpha = 0.97f)
    }
    val sheetBorderBrush = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        Brush.verticalGradient(listOf(SolidSurfaceRim, SolidSurfaceRim))
    } else {
        cronosSpecularBorder(IsLightTheme)
    }
    val handleColor = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.20f) else Color.White.copy(alpha = 0.26f)

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            decorFitsSystemWindows = true,
        ),
    ) {
        val view = LocalView.current
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window
            if (window != null) {
                window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                window.setDimAmount(0.56f)
                window.setGravity(Gravity.BOTTOM)
                window.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .displayCutoutPadding()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 12.dp, end = 12.dp, bottom = if (isLandscape) 8.dp else 18.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = maxSheetWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .sheetSlideIn()
                    .clip(sheetShape)
                    .background(sheetBg)
                    .border(1.dp, sheetBorderBrush, sheetShape)
                    .animateContentSize(
                        animationSpec = spring(dampingRatio = 0.84f, stiffness = 440f),
                    )
                    .padding(contentPadding),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 12.dp)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(handleColor),
                )
                content()
            }
        }
    }
}

@Composable
fun CronosBottomSheetSurface(
    entry: SheetOverlayEntry,
    hazeState: HazeState?,
    windowBlurTier: WindowBlurTier = WindowBlurTier.None,
) {
    val sheetShape = RoundedCornerShape(28.dp)
    val cfg = LocalConfiguration.current
    val isLandscape = cfg.screenWidthDp > cfg.screenHeightDp
    val maxSheetHeight = (cfg.screenHeightDp * if (isLandscape) 0.92f else 0.82f).dp
    val maxSheetWidth = if (isLandscape || cfg.screenWidthDp >= 600) 680.dp else 540.dp
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(density) { 104.dp.toPx() }
    val dismissVelocityPx = with(density) { 820.dp.toPx() }

    val scrimInteraction = remember { MutableInteractionSource() }
    val sheetInteraction = remember { MutableInteractionSource() }
    val scrimProgress = remember { Animatable(if (MotionPrefs.enabled) 0f else 1f) }
    var dragPx by remember { mutableFloatStateOf(0f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }
    var scrimOrigin by remember { mutableStateOf(Offset.Zero) }
    var sheetCutout by remember { mutableStateOf<Rect?>(null) }
    val cutoutPath = remember { Path() }
    val sheetCornerPx = with(density) { 28.dp.toPx() }
    var dismissing by remember { mutableStateOf(false) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var semBlurApplied by remember(windowBlurTier) { mutableStateOf(false) }
    val useSemBlur = hazeState == null &&
        AppPrefs.themeMode != ThemeMode.PureMaterial &&
        windowBlurTier == WindowBlurTier.SamsungSemBlur
    val hasActiveWindowBlur = (windowBlurTier == WindowBlurTier.AndroidCrossWindow) ||
        (useSemBlur && semBlurApplied)
    val slideStartPx = with(density) { 96.dp.toPx() }
    val maxOverscrollPx = with(density) { 16.dp.toPx() }
    val entranceProgress = remember { Animatable(if (MotionPrefs.enabled) 0f else 1f) }
    var entranceCancelled by remember { mutableStateOf(!MotionPrefs.enabled) }
    var entranceJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) {
        if (MotionPrefs.enabled) {
            entranceJob = launch {
                entranceProgress.animateTo(1f, CronosMotion.iosSheetSpring())
                entranceCancelled = true
            }
            scrimProgress.animateTo(1f, tween(170, easing = CronosMotion.EmphasizedDecelerate))
        } else {
            entranceProgress.snapTo(1f)
            scrimProgress.snapTo(1f)
        }
    }

    fun cancelEntranceForTakeover() {
        if (!entranceCancelled) {
            val remainingEnterPx = (1f - entranceProgress.value) * slideStartPx
            entranceCancelled = true
            entranceJob?.cancel()
            entranceJob = null
            if (remainingEnterPx > 0.5f) {
                dragPx += remainingEnterPx
            }
        }
    }

    fun applyDragDelta(delta: Float, allowRubberBand: Boolean = true): Float {
        if (dismissing) return 0f
        settleJob?.cancel()
        settleJob = null
        cancelEntranceForTakeover()
        val prev = dragPx
        val candidate = prev + delta
        // iOS-style upward rubber-band only on direct sheet drag; nested scroll clamps cleanly at 0f
        val next = if (candidate < 0f) {
            if (allowRubberBand) {
                val damped = if (prev < 0f) prev + delta * 0.16f else candidate * 0.16f
                damped.coerceIn(-maxOverscrollPx, 0f)
            } else {
                0f
            }
        } else {
            candidate
        }
        dragPx = next
        return next - prev
    }

    fun animateToDismiss(initialVelocity: Float = 0f) {
        if (dismissing) return
        cancelEntranceForTakeover()
        dismissing = true
        settleJob?.cancel()
        val start = dragPx
        val target = (sheetHeightPx.takeIf { it > 0f } ?: 680f) + 84f
        settleJob = scope.launch {
            if (MotionPrefs.enabled) {
                launch { scrimProgress.animateTo(0f, tween(CronosMotion.Fast, easing = CronosMotion.EmphasizedAccelerate)) }
                animate(
                    initialValue = start,
                    targetValue = target,
                    initialVelocity = initialVelocity.coerceAtLeast(0f),
                    animationSpec = CronosMotion.iosDismissSpring(),
                ) { value, _ -> dragPx = value }
            } else {
                scrimProgress.snapTo(0f)
                dragPx = target
            }
            entry.dismissState.value.invoke()
            // If the caller declined dismissal (e.g. an active busy operation), spring back cleanly
            delay(60)
            dismissing = false
            if (MotionPrefs.enabled) {
                launch { scrimProgress.animateTo(1f, tween(CronosMotion.Fast)) }
                animate(
                    initialValue = dragPx,
                    targetValue = 0f,
                    animationSpec = CronosMotion.iosSheetSpring(),
                ) { value, _ -> dragPx = value }
            } else {
                scrimProgress.snapTo(1f)
                dragPx = 0f
            }
        }
    }

    fun settleDrag(velocityY: Float) {
        if (dismissing || dragPx == 0f) return
        val threshold = if (sheetHeightPx > 0f) {
            minOf(dismissThresholdPx, sheetHeightPx * 0.28f)
        } else {
            dismissThresholdPx
        }
        if (dragPx > 0f && (velocityY > dismissVelocityPx || dragPx > threshold)) {
            animateToDismiss(initialVelocity = velocityY)
        } else {
            settleJob?.cancel()
            val start = dragPx
            settleJob = scope.launch {
                if (MotionPrefs.enabled) {
                    animate(
                        initialValue = start,
                        targetValue = 0f,
                        initialVelocity = velocityY,
                        animationSpec = CronosMotion.iosSheetSpring(),
                    ) { value, _ -> dragPx = value }
                } else {
                    dragPx = 0f
                }
            }
        }
    }

    BackHandler(enabled = true) {
        animateToDismiss()
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (dragPx > 0f && available.y < 0f) {
                    val consumedY = applyDragDelta(available.y, allowRubberBand = false)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    val consumedY = applyDragDelta(available.y, allowRubberBand = false)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dragPx != 0f) {
                    settleDrag(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val dragState = rememberDraggableState { delta ->
        applyDragDelta(delta)
    }

    val targetScrim = if (IsLightTheme) 0.28f else 0.48f
    val sheetBorderBrush = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        Brush.verticalGradient(listOf(SolidSurfaceRim, SolidSurfaceRim))
    } else {
        cronosSpecularBorder(IsLightTheme)
    }
    val handleColor = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.30f)
    val surfaceMod = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> Modifier
            .shadow(elevation = 16.dp, shape = sheetShape, clip = false)
            .clip(sheetShape)
            .background(SolidSurface)
            .border(0.8.dp, SolidSurfaceRim, sheetShape)

        hazeState != null -> Modifier
            .shadow(elevation = if (IsLightTheme) 16.dp else 22.dp, shape = sheetShape, clip = false)
            .clip(sheetShape)
            .hazeChild(
                state = hazeState,
                style = cronosSheetHazeStyle(IsLightTheme),
            )
            .border(1.dp, sheetBorderBrush, sheetShape)

        hasActiveWindowBlur -> Modifier
            .clip(sheetShape)
            .background(
                if (IsLightTheme) Color(0xFFF2F5FA).copy(alpha = 0.66f)
                else Color(0xFF060606).copy(alpha = 0.42f),
            )
            .border(1.dp, sheetBorderBrush, sheetShape)

        else -> Modifier
            .shadow(elevation = if (IsLightTheme) 16.dp else 22.dp, shape = sheetShape, clip = false)
            .clip(sheetShape)
            .background(
                if (IsLightTheme) Color(0xFFF2F5FA).copy(alpha = 0.97f)
                else Color(0xFF0B0B0B).copy(alpha = 0.97f),
            )
            .border(1.dp, sheetBorderBrush, sheetShape)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords -> scrimOrigin = coords.positionInRoot() }
            .drawBehind {
                val dragFrac = if (sheetHeightPx > 0f) (dragPx / sheetHeightPx).coerceIn(0f, 1f) else 0f
                val scrimAlpha = (targetScrim * scrimProgress.value * (1f - dragFrac)).coerceIn(0f, 1f)
                if (scrimAlpha > 0.002f) {
                    val hole = sheetCutout
                    if (hasActiveWindowBlur && hole != null && hole.width > 0f && hole.height > 0f) {
                        cutoutPath.reset()
                        cutoutPath.addRoundRect(
                            RoundRect(
                                rect = hole,
                                cornerRadius = CornerRadius(sheetCornerPx, sheetCornerPx),
                            ),
                        )
                        clipPath(cutoutPath, clipOp = ClipOp.Difference) {
                            drawRect(Color.Black.copy(alpha = scrimAlpha))
                        }
                    } else {
                        drawRect(Color.Black.copy(alpha = scrimAlpha))
                    }
                }
            }
            .clickable(
                interactionSource = scrimInteraction,
                indication = null,
                onClick = { animateToDismiss() },
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .displayCutoutPadding()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 12.dp, end = 12.dp, bottom = if (isLandscape) 8.dp else 16.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val containerMod = Modifier
                .widthIn(max = maxSheetWidth)
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .then(
                    if (useSemBlur) {
                        Modifier.offset {
                            val enterY = if (entranceCancelled) 0f else (1f - entranceProgress.value) * slideStartPx
                            IntOffset(0, (dragPx + enterY).roundToInt())
                        }
                    } else {
                        Modifier.graphicsLayer {
                            val t = if (entranceCancelled) 1f else entranceProgress.value
                            val enterY = (1f - t) * slideStartPx
                            val enterScale = if (t < 0.999f) 0.965f + (0.035f * t) else 1f
                            val dragFrac = if (sheetHeightPx > 0f && dragPx > 0f) {
                                (dragPx / sheetHeightPx).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            val combinedScale = enterScale * (1f - dragFrac * 0.025f)
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                            alpha = if (t < 0.999f) (t * 1.6f).coerceIn(0f, 1f) else 1f
                            translationY = enterY + dragPx
                            scaleX = combinedScale
                            scaleY = combinedScale
                        }
                    },
                )
                .onGloballyPositioned { coords ->
                    val h = coords.size.height.toFloat()
                    if (sheetHeightPx != h) sheetHeightPx = h
                    if (hasActiveWindowBlur) {
                        val pos = coords.positionInRoot() - scrimOrigin
                        val nextRect = Rect(
                            left = pos.x,
                            top = pos.y,
                            right = pos.x + coords.size.width.toFloat(),
                            bottom = pos.y + h,
                        )
                        if (sheetCutout != nextRect) sheetCutout = nextRect
                    }
                }
                .nestedScroll(nestedScrollConnection)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity -> settleDrag(velocity) },
                )
                .animateContentSize(
                    animationSpec = if (MotionPrefs.enabled) CronosMotion.iosSpatialSpring() else tween(0),
                )

            Box(modifier = containerMod) {
                if (useSemBlur) {
                    SamsungSemBlurBackdrop(
                        enabled = !dismissing,
                        cornerRadius = 28.dp,
                        modifier = Modifier.matchParentSize(),
                        onAppliedChanged = { applied -> semBlurApplied = applied },
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(surfaceMod)
                        .clickable(
                            interactionSource = sheetInteraction,
                            indication = null,
                            onClick = {},
                        )
                        .padding(entry.paddingState.value),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp, bottom = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(42.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(handleColor),
                        )
                    }
                    entry.slotState.value.draw(this)
                }
            }
        }
    }
}

@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val fgColor by animateColorAsState(
        targetValue = if (enabled) onAccentColor() else TextSecondary,
        animationSpec = CronosMotion.fastTween(),
        label = "primaryBtnFg",
    )
    val startBg by animateColorAsState(
        targetValue = if (enabled) CronosBlue else glassTrackColor(0.08f),
        animationSpec = CronosMotion.fastTween(),
        label = "primaryBtnStart",
    )
    val endBg by animateColorAsState(
        targetValue = if (enabled) CronosCyan else glassTrackColor(0.05f),
        animationSpec = CronosMotion.fastTween(),
        label = "primaryBtnEnd",
    )
    val rimColor by animateColorAsState(
        targetValue = if (enabled) glassHairlineColor(0.22f) else glassHairlineColor(0.09f),
        animationSpec = CronosMotion.fastTween(),
        label = "primaryBtnRim",
    )
    Row(
        modifier = modifier
            .heightIn(min = 50.dp)
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(startBg, endBg)))
            .border(0.9.dp, if (enabled) cronosSpecularBorder(IsLightTheme) else Brush.linearGradient(listOf(rimColor, rimColor)), shape)
            .bounceClick(enabled = enabled, pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = fgColor,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SecondaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val contentColor by animateColorAsState(
        targetValue = if (enabled) TextPrimary else TextSecondary,
        animationSpec = CronosMotion.fastTween(),
        label = "secondaryBtnFg",
    )
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (IsLightTheme) Color.Black.copy(alpha = if (enabled) 0.055f else 0.03f) else GlassWhite.copy(alpha = if (enabled) 0.08f else 0.04f))
            .border(0.8.dp, glassHairlineColor(if (enabled) 0.12f else 0.07f), shape)
            .bounceClick(enabled = enabled, pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = contentColor,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun GlassChip(
    text: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(50)
    val bgColor by animateColorAsState(
        targetValue = if (selected) CronosBlue.copy(alpha = 0.24f) else GlassWhite.copy(alpha = 0.06f),
        animationSpec = CronosMotion.fastTween(),
        label = "chipBg",
    )
    val rimColor by animateColorAsState(
        targetValue = if (selected) CronosCyan.copy(alpha = 0.55f) else glassHairlineColor(0.11f),
        animationSpec = CronosMotion.fastTween(),
        label = "chipRim",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) TextPrimary else TextSecondary,
        animationSpec = CronosMotion.fastTween(),
        label = "chipLabel",
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(0.8.dp, rimColor, shape)
            .then(
                if (onClick != null) {
                    Modifier.bounceClick(pressedScale = 0.93f, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = labelColor,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            BackCircle(onClick = onBack)
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
        }
    }
}

@Composable
fun BackCircle(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(GlassWhite.copy(alpha = 0.08f))
            .border(0.8.dp, glassHairlineColor(0.13f), CircleShape)
            .bounceClick(pressedScale = 0.90f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Back",
            tint = TextPrimary,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary.copy(alpha = 0.85f),
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = CronosCyan,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun PlanBar(
    free: Long,
    needed: Long,
    keepFree: Long,
    fits: Boolean,
    modifier: Modifier = Modifier,
) {
    val required = (needed + keepFree).coerceAtLeast(1L)
    val scale = maxOf(maxOf(free, required), 1L).toFloat()
    val spec = if (MotionPrefs.enabled) spring<Float>(dampingRatio = 0.80f, stiffness = 360f) else tween(0)
    val needFractionState = animateFloatAsState(targetValue = (needed.toFloat() / scale).coerceIn(0f, 1f), animationSpec = spec, label = "planNeed")
    val keepFractionState = animateFloatAsState(targetValue = (keepFree.toFloat() / scale).coerceIn(0f, 1f), animationSpec = spec, label = "planKeep")
    val freeFractionState = animateFloatAsState(targetValue = (free.toFloat() / scale).coerceIn(0f, 1f), animationSpec = spec, label = "planFree")
    val trackColor = glassTrackColor(0.08f)
    val needColors = remember(fits, CronosBlue, CronosCyan) {
        if (fits) listOf(CronosBlue, CronosCyan) else listOf(Danger.copy(alpha = 0.90f), Warning)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(12.dp)
            .drawWithCache {
                val radius = size.height / 2f
                val cr = CornerRadius(radius)
                val needBrush = Brush.horizontalGradient(needColors)
                onDrawBehind {
                    val needFraction = needFractionState.value
                    val keepFraction = keepFractionState.value
                    val freeFraction = freeFractionState.value
                    drawRoundRect(
                        color = trackColor,
                        cornerRadius = cr,
                    )
                    val needWidth = size.width * needFraction
                    val keepWidth = size.width * keepFraction
                    if (needWidth > 0f) {
                        drawRoundRect(
                            brush = needBrush,
                            size = Size(needWidth.coerceAtLeast(0f), size.height),
                            cornerRadius = cr,
                        )
                    }
        if (keepWidth > 0f) {
            val gap = if (needWidth > 0f) 2.dp.toPx() else 0f
            drawRoundRect(
                color = Warning.copy(alpha = 0.62f),
                topLeft = Offset((needWidth + gap).coerceAtMost(size.width), 0f),
                size = Size((keepWidth - gap).coerceAtLeast(0f), size.height),
                cornerRadius = CornerRadius(radius),
            )
        }
        val freeX = (size.width * freeFraction).coerceIn(0f, size.width)
        drawLine(
            color = glassMarkerColor(0.90f),
            start = Offset(freeX, 0f),
            end = Offset(freeX, size.height),
            strokeWidth = 1.8.dp.toPx(),
        )
                    }
            },
    )
}

@Composable
fun CheckingOverlay(
    message: String = "Checking space and safety",
    detail: String = "Nothing has been changed yet.",
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(interactionSource = interaction, indication = null, onClick = {}),
        contentAlignment = Alignment.Center,
    ) {
        GlassModalCard(modifier = Modifier.widthIn(max = 320.dp).sheetSlideIn(), useHaze = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CronosLatticeLoader(
                    modifier = Modifier.size(30.dp),
                    status = CronosStatusState.Running,
                    color = CronosCyan,
                )
                Spacer(Modifier.width(15.dp))
                Column {
                    CronosShimmerText(
                        text = message,
                        style = MaterialTheme.typography.titleMedium,
                        baseColor = TextPrimary,
                        shineColor = CronosCyan,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color = Success,
    modifier: Modifier = Modifier,
) {
    val animatedColor by animateColorAsState(
        targetValue = color,
        animationSpec = if (MotionPrefs.enabled) tween(200) else tween(0),
        label = "statusPillColor",
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(animatedColor.copy(alpha = 0.14f))
            .border(0.8.dp, animatedColor.copy(alpha = 0.34f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(6.dp).clip(CircleShape).background(animatedColor))
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = animatedColor,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}

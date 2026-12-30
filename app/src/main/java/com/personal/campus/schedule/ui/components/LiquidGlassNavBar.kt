package com.personal.campus.schedule.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassConfig
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

data class LiquidNavItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

/**
 * Interactive floating Liquid Glass bottom navigation capsule (V1.4.1 1:1 Direct-Tracking Engine):
 * - Translucent neutral smoked-gray glass (Dark) and milky-white glass (Light) allowing
 *   blurred background course colors to shine naturally through on API 31+ devices.
 * - `.pointerInput` is placed BEFORE `.graphicsLayer` so touch coordinates stay in stable,
 *   untransformed layout space without coordinate feedback drift.
 * - During active dragging, droplet center updates synchronously 1:1 via Draw-phase float state
 *   (zero mid-drag `animateTo` cancellation lag, zero per-frame coroutine churn, zero recomposition).
 * - Elastic rubber-band resistance & capsule deformation activate cleanly at the outer boundaries;
 *   on pointer release, natural spring physics snap the droplet to the target tab and commit ONCE.
 */
@Composable
fun InteractiveLiquidGlassNavBar(
    items: List<LiquidNavItem>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    backdropLayer: GraphicsLayer?,
    modifier: Modifier = Modifier
) {
    val colors = LocalLiquidGlassColors.current
    val config = LocalLiquidGlassConfig.current
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelectIndex)
    val itemCount = items.size.coerceAtLeast(1)

    // Physical layout measurement (untransformed layout coordinates)
    var barSize by remember { mutableStateOf(IntSize.Zero) }
    var posInRoot by remember { mutableStateOf(Offset.Zero) }

    // Interaction state (preview index updates live on drag; navigation commits ONLY on release)
    var isTouching by remember { mutableStateOf(false) }
    var dragPreviewIndex by remember { mutableIntStateOf(selectedIndex) }
    val activeVisualIndex = if (isTouching) dragPreviewIndex else selectedIndex

    // Synchronous Draw/GraphicsLayer-phase state used during active drag -> 1:1 tracking, zero lag, zero recomposition
    var isDirectTracking by remember { mutableStateOf(false) }
    var directLensCenterX by remember { mutableFloatStateOf(0f) }
    var directBarTx by remember { mutableFloatStateOf(0f) }
    var directBarTy by remember { mutableFloatStateOf(0f) }
    var directBarSx by remember { mutableFloatStateOf(1f) }
    var directBarSy by remember { mutableFloatStateOf(1f) }
    var directLensSx by remember { mutableFloatStateOf(1f) }
    var directLensSy by remember { mutableFloatStateOf(1f) }

    // Spring-driven Animatables used ONLY for press bloom, release snap, and external tab transitions
    val barTranslateX = remember { Animatable(0f) }
    val barTranslateY = remember { Animatable(0f) }
    val barScaleX = remember { Animatable(1f) }
    val barScaleY = remember { Animatable(1f) }
    val lensCenterX = remember { Animatable(0f) }
    val lensScaleX = remember { Animatable(1f) }
    val lensScaleY = remember { Animatable(1f) }
    val lensIntensity = remember { Animatable(0f) }

    var activeReboundJob by remember { mutableStateOf<Job?>(null) }

    val horizontalInsetPx = with(density) { 6.dp.toPx() }
    val maxEdgePullXPx = with(density) { 10.dp.toPx() }
    val maxPullYPx = with(density) { 3.5.dp.toPx() }
    val dragActivateSlopPx = with(density) { 3.dp.toPx() }
    val blurPx = with(density) { config.navBlurRadius.toPx() }
    val useLiveBlur = config.liveBlurEnabled &&
        backdropLayer != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        config.navBlurRadius > 0.dp

    fun fireTickHaptic() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(code)
    }

    fun fireConfirmHaptic() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
        view.performHapticFeedback(code)
    }

    // Keep droplet center synced when tab changes externally (initial mount / widget launch / back navigation)
    LaunchedEffect(selectedIndex, barSize.width) {
        if (!isTouching && !isDirectTracking && barSize.width > 0) {
            dragPreviewIndex = selectedIndex
            val metrics = LiquidNavDragMath.computeMetrics(barSize.width.toFloat(), horizontalInsetPx, itemCount)
            val targetX = LiquidNavDragMath.tabCenterFor(selectedIndex, metrics)
            if (lensCenterX.value <= 0f) {
                lensCenterX.snapTo(targetX)
                directLensCenterX = targetX
            } else if (abs(lensCenterX.targetValue - targetX) > 0.5f) {
                lensCenterX.animateTo(
                    targetValue = targetX,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 460f)
                )
            }
        }
    }

    // High-clarity neutral smoked-gray (Dark) / milky-white (Light) translucency over live blur
    val (fillTop, fillBottom) = if (useLiveBlur) {
        if (colors.isDark) {
            Color(0x6E27272C) to Color(0x5E141418)
        } else {
            Color(0x94FFFFFF) to Color(0x7CF2F2F6)
        }
    } else {
        colors.navPillFillTop to colors.navPillFillBottom
    }

    val perimeterBorder = remember(colors) {
        Brush.verticalGradient(
            colors = listOf(
                colors.borderTopLeft,
                colors.borderMiddle,
                colors.borderBottomRight
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 324.dp)
            .height(64.dp)
            .onSizeChanged { barSize = it }
            .onGloballyPositioned { coords ->
                posInRoot = coords.positionInRoot()
            }
            // CRITICAL: pointerInput MUST precede graphicsLayer so touch coordinates remain in
            // untransformed layout space without scale/translation feedback distortion!
            .pointerInput(itemCount) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()

                    val widthPx = size.width.toFloat().coerceAtLeast(1f)
                    val heightPx = size.height.toFloat().coerceAtLeast(1f)
                    val metrics = LiquidNavDragMath.computeMetrics(widthPx, horizontalInsetPx, itemCount)

                    // Cancel any in-flight rebound smoothly while capturing its live visual coordinates
                    activeReboundJob?.cancel()
                    activeReboundJob = null

                    val startIndex = LiquidNavDragMath.computeHoveredIndex(
                        xPx = down.position.x,
                        metrics = metrics,
                        previousIndex = currentSelectedIndex
                    )
                    val firstCenter = LiquidNavDragMath.tabCenterFor(startIndex, metrics)
                    val startingLensX = if (isDirectTracking && directLensCenterX > 0f) {
                        directLensCenterX
                    } else if (lensCenterX.value > 0f) {
                        lensCenterX.value
                    } else {
                        LiquidNavDragMath.tabCenterFor(currentSelectedIndex, metrics)
                    }

                    directLensCenterX = startingLensX
                    directBarTx = if (isDirectTracking) directBarTx else barTranslateX.value
                    directBarTy = if (isDirectTracking) directBarTy else barTranslateY.value
                    directBarSx = if (isDirectTracking) directBarSx else barScaleX.value
                    directBarSy = if (isDirectTracking) directBarSy else barScaleY.value
                    directLensSx = if (isDirectTracking) directLensSx else lensScaleX.value
                    directLensSy = if (isDirectTracking) directLensSy else lensScaleY.value

                    isTouching = true
                    dragPreviewIndex = startIndex

                    if (startIndex != currentSelectedIndex) {
                        fireTickHaptic()
                    }

                    // Smooth press bloom & gentle initial glide to pressed tab (cancelled immediately once dragging starts)
                    var pressGlideJob: Job? = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        launch { lensIntensity.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) }
                        launch { lensCenterX.animateTo(firstCenter, spring(dampingRatio = 0.78f, stiffness = 760f)) }
                        launch { barScaleX.animateTo(1.022f, spring(dampingRatio = 0.78f, stiffness = 620f)) }
                        launch { barScaleY.animateTo(1.018f, spring(dampingRatio = 0.78f, stiffness = 620f)) }
                    }
                    var holdRelaxJob: Job? = null

                    var hasDragged = false
                    var lastX = down.position.x
                    var lastTimeMs = down.uptimeMillis
                    var smoothedVx = 0f
                    var committed = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()

                            if (change == null) {
                                committed = false
                                break
                            }
                            if (!change.pressed) {
                                committed = change.changedToUp()
                                if (committed) change.consume()
                                break
                            }

                            val curX = change.position.x
                            val curY = change.position.y
                            val nowMs = change.uptimeMillis
                            val dtMs = (nowMs - lastTimeMs).coerceAtLeast(1L)
                            val instVx = ((curX - lastX) / dtMs) * 1000f
                            smoothedVx = smoothedVx * 0.45f + instVx * 0.55f
                            lastX = curX
                            lastTimeMs = nowMs

                            if (!hasDragged && abs(curX - down.position.x) >= dragActivateSlopPx) {
                                hasDragged = true
                                pressGlideJob?.cancel()
                                pressGlideJob = null
                                // Hand off seamlessly to synchronous 1:1 direct tracking with zero visual jump
                                directBarTx = barTranslateX.value
                                directBarTy = barTranslateY.value
                                directBarSx = barScaleX.value
                                directBarSy = barScaleY.value
                                directLensSx = lensScaleX.value
                                directLensSy = lensScaleY.value
                                isDirectTracking = true
                                if (lensIntensity.value < 0.99f) {
                                    scope.launch {
                                        lensIntensity.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow))
                                    }
                                }
                            }

                            if (hasDragged) {
                                change.consume()

                                val frame = LiquidNavDragMath.evaluateDragFrame(
                                    fingerX = curX,
                                    fingerY = curY,
                                    barHeightPx = heightPx,
                                    velocityXPxPerSec = smoothedVx,
                                    metrics = metrics,
                                    previousHoverIndex = dragPreviewIndex,
                                    maxEdgePullXPx = maxEdgePullXPx,
                                    maxPullYPx = maxPullYPx
                                )

                                if (frame.hoveredIndex != dragPreviewIndex) {
                                    dragPreviewIndex = frame.hoveredIndex
                                    fireTickHaptic()
                                }

                                // 1:1 IMMEDIATE lens position update (ZERO spring lag, ZERO coroutine spawn!)
                                directLensCenterX = frame.lensCenterX

                                // Lightweight frame-rate-independent smoothing ONLY for secondary jelly deformation
                                val alpha = (1f - exp(-dtMs / 28f)).coerceIn(0.18f, 0.85f)
                                directBarTx += (frame.targetBarTranslateX - directBarTx) * alpha
                                directBarTy += (frame.targetBarTranslateY - directBarTy) * alpha
                                directBarSx += (frame.targetBarScaleX - directBarSx) * alpha
                                directBarSy += (frame.targetBarScaleY - directBarSy) * alpha
                                directLensSx += (frame.targetLensScaleX - directLensSx) * alpha
                                directLensSy += (frame.targetLensScaleY - directLensSy) * alpha

                                // Relax velocity-induced stretch smoothly if finger pauses in place
                                holdRelaxJob?.cancel()
                                val pausedOverPull = frame.overPullNormalized
                                holdRelaxJob = scope.launch {
                                    delay(85L)
                                    if (isDirectTracking) {
                                        val edgeStretch = abs(pausedOverPull) * 0.09f
                                        directLensSx = 1.03f + edgeStretch
                                        directLensSy = 1.015f - edgeStretch * 0.30f
                                        smoothedVx = 0f
                                    }
                                }
                            }
                        }
                    } finally {
                        // Runs on normal release AND on Android ACTION_CANCEL coroutine reset!
                        pressGlideJob?.cancel()
                        holdRelaxJob?.cancel()

                        val releaseLensX = if (hasDragged) directLensCenterX else lensCenterX.value
                        val releaseBarTx = if (hasDragged) directBarTx else barTranslateX.value
                        val releaseBarTy = if (hasDragged) directBarTy else barTranslateY.value
                        val releaseBarSx = if (hasDragged) directBarSx else barScaleX.value
                        val releaseBarSy = if (hasDragged) directBarSy else barScaleY.value
                        val releaseLensSx = if (hasDragged) directLensSx else lensScaleX.value
                        val releaseLensSy = if (hasDragged) directLensSy else lensScaleY.value

                        val finalIndex = LiquidNavDragMath.resolveSnapTargetIndex(
                            lensCenterX = releaseLensX,
                            releaseVelocityXPxPerSec = smoothedVx,
                            metrics = metrics,
                            hoveredIndex = dragPreviewIndex,
                            fallbackSelectedIndex = currentSelectedIndex,
                            committed = committed,
                            wasDragged = hasDragged
                        )

                        isTouching = false
                        dragPreviewIndex = finalIndex

                        val snapCenter = LiquidNavDragMath.tabCenterFor(finalIndex, metrics)
                        val reboundSpring = spring<Float>(dampingRatio = 0.56f, stiffness = 380f)
                        val lensSnapSpring = spring<Float>(dampingRatio = 0.68f, stiffness = 520f)
                        val releaseVx = if (hasDragged && committed) {
                            smoothedVx.coerceIn(-2200f, 2200f)
                        } else {
                            0f
                        }

                        activeReboundJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            // Sync Animatable values to exact final drag coordinates BEFORE switching off
                            // direct tracking so there is zero 1-frame visual jump on pointer release.
                            lensCenterX.snapTo(releaseLensX)
                            barTranslateX.snapTo(releaseBarTx)
                            barTranslateY.snapTo(releaseBarTy)
                            barScaleX.snapTo(releaseBarSx)
                            barScaleY.snapTo(releaseBarSy)
                            lensScaleX.snapTo(releaseLensSx)
                            lensScaleY.snapTo(releaseLensSy)
                            isDirectTracking = false

                            launch { barTranslateX.animateTo(0f, reboundSpring) }
                            launch { barTranslateY.animateTo(0f, reboundSpring) }
                            launch { barScaleX.animateTo(1f, reboundSpring) }
                            launch { barScaleY.animateTo(1f, reboundSpring) }
                            launch {
                                lensCenterX.animateTo(
                                    targetValue = snapCenter,
                                    animationSpec = lensSnapSpring,
                                    initialVelocity = releaseVx
                                )
                            }
                            launch { lensScaleX.animateTo(1f, reboundSpring) }
                            launch { lensScaleY.animateTo(1f, reboundSpring) }
                            launch { lensIntensity.animateTo(0f, tween(durationMillis = 260)) }
                        }

                        if (committed && finalIndex != currentSelectedIndex) {
                            fireConfirmHaptic()
                            currentOnSelect(finalIndex)
                        }
                    }
                }
            }
            .graphicsLayer {
                translationX = if (isDirectTracking) directBarTx else barTranslateX.value
                translationY = if (isDirectTracking) directBarTy else barTranslateY.value
                scaleX = if (isDirectTracking) directBarSx else barScaleX.value
                scaleY = if (isDirectTracking) directBarSy else barScaleY.value
            }
            .shadow(
                elevation = if (isTouching) 22.dp else 16.dp,
                shape = CircleShape,
                ambientColor = colors.shadowColor,
                spotColor = colors.shadowColor,
                clip = false
            )
            .clip(CircleShape)
    ) {
        // Layer 1: Live hardware backdrop blur (courses behind the smoked/milky glass glow warmly through!)
        val liveBackdrop = if (useLiveBlur) backdropLayer else null
        if (liveBackdrop != null) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        clip = true
                        renderEffect = BlurEffect(
                            radiusX = blurPx,
                            radiusY = blurPx,
                            edgeTreatment = TileMode.Clamp
                        )
                    }
            ) {
                if (liveBackdrop.size.width > 0 && liveBackdrop.size.height > 0) {
                    val tx = if (isDirectTracking) directBarTx else barTranslateX.value
                    val ty = if (isDirectTracking) directBarTy else barTranslateY.value
                    translate(
                        left = -(posInRoot.x + tx),
                        top = -(posInRoot.y + ty)
                    ) {
                        drawLayer(liveBackdrop)
                    }
                }
            }
        }

        // Layer 2: Neutral Smoked-Gray (Dark) / Milky-White (Light) Glass Shell + Specular Rim & Bottom Bounce
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val baseFill = Brush.verticalGradient(listOf(fillTop, fillBottom))
                    val topSpecular = Brush.verticalGradient(
                        colors = listOf(colors.topSheen, Color.Transparent),
                        startY = 0f,
                        endY = size.height * 0.32f
                    )
                    val bottomBounce = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, colors.bottomReflection),
                        startY = size.height * 0.74f,
                        endY = size.height
                    )
                    onDrawBehind {
                        drawRect(baseFill)
                        drawRect(topSpecular)
                        drawRect(bottomBounce)
                    }
                }
                .border(width = 0.95.dp, brush = perimeterBorder, shape = CircleShape)
        )

        // Layer 3: Convex Crystal Liquid-Glass Droplet Lens (1:1 during drag, smooth spring snap on release)
        Canvas(modifier = Modifier.matchParentSize()) {
            val intensity = lensIntensity.value
            if (intensity > 0.01f && size.width > 0f) {
                val metrics = LiquidNavDragMath.computeMetrics(size.width, horizontalInsetPx, itemCount)
                val baseLensW = (metrics.slotWidthPx * 0.86f)
                    .coerceAtLeast(66.dp.toPx())
                    .coerceAtMost(metrics.slotWidthPx * 0.96f)
                val baseLensH = size.height - 9.dp.toPx()
                val curScaleX = if (isDirectTracking) directLensSx else lensScaleX.value
                val curScaleY = if (isDirectTracking) directLensSy else lensScaleY.value
                val lensW = (baseLensW * curScaleX).coerceAtMost(size.width - 6.dp.toPx())
                val lensH = baseLensH * curScaleY
                val rawCx = if (isDirectTracking) directLensCenterX else lensCenterX.value
                val cx = if (rawCx > 0f) rawCx else LiquidNavDragMath.tabCenterFor(activeVisualIndex, metrics)
                val left = LiquidNavDragMath.computeDropletLeftPx(
                    lensCenterX = cx,
                    lensWidthPx = lensW,
                    barWidthPx = size.width,
                    edgeMarginPx = 3.dp.toPx()
                )
                val top = (size.height - lensH) / 2f
                val corner = CornerRadius(lensH / 2f, lensH / 2f)

                // Translucent curved glass body
                val dropletBody = Brush.verticalGradient(
                    colors = if (colors.isDark) {
                        listOf(
                            Color.White.copy(alpha = 0.24f * intensity),
                            Color.White.copy(alpha = 0.09f * intensity),
                            Color.White.copy(alpha = 0.17f * intensity)
                        )
                    } else {
                        listOf(
                            Color.White.copy(alpha = 0.86f * intensity),
                            Color.White.copy(alpha = 0.42f * intensity),
                            Color.White.copy(alpha = 0.68f * intensity)
                        )
                    },
                    startY = top,
                    endY = top + lensH
                )
                drawRoundRect(
                    brush = dropletBody,
                    topLeft = Offset(left, top),
                    size = Size(lensW, lensH),
                    cornerRadius = corner
                )

                // Inner convex top refraction bloom
                val innerGlow = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (if (colors.isDark) 0.22f else 0.55f) * intensity),
                        Color.Transparent
                    ),
                    center = Offset(left + lensW * 0.5f, top + lensH * 0.18f),
                    radius = lensW * 0.58f
                )
                drawRoundRect(
                    brush = innerGlow,
                    topLeft = Offset(left, top),
                    size = Size(lensW, lensH),
                    cornerRadius = corner
                )

                // Crisp refractive perimeter rim (bright top + bottom bounce, soft sides)
                val dropletRim = Brush.verticalGradient(
                    colors = if (colors.isDark) {
                        listOf(
                            Color.White.copy(alpha = 0.58f * intensity),
                            Color.White.copy(alpha = 0.14f * intensity),
                            Color.White.copy(alpha = 0.36f * intensity)
                        )
                    } else {
                        listOf(
                            Color.White.copy(alpha = 0.98f * intensity),
                            Color.Black.copy(alpha = 0.09f * intensity),
                            Color.White.copy(alpha = 0.88f * intensity)
                        )
                    },
                    startY = top,
                    endY = top + lensH
                )
                drawRoundRect(
                    brush = dropletRim,
                    topLeft = Offset(left, top),
                    size = Size(lensW, lensH),
                    cornerRadius = corner,
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }

        // Layer 4: Tab Icons (High-Contrast Solid Active vs Low-Contrast Linear Outlined Inactive)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { idx, item ->
                val isHighlighted = idx == activeVisualIndex
                val isCommittedSelected = idx == selectedIndex
                val activeColor = if (colors.isDark) Color.White else Color(0xFF111114)
                val inactiveColor = if (colors.isDark) Color(0x88FFFFFF) else Color(0x78141418)

                val tint by animateColorAsState(
                    targetValue = if (isHighlighted) activeColor else inactiveColor,
                    animationSpec = tween(durationMillis = 120),
                    label = "nav_tint_$idx"
                )
                val itemScale by animateFloatAsState(
                    targetValue = when {
                        isHighlighted && isTouching -> 1.15f
                        isHighlighted -> 1.04f
                        else -> 0.96f
                    },
                    animationSpec = spring(dampingRatio = 0.56f, stiffness = 480f),
                    label = "nav_scale_$idx"
                )
                val itemLiftPx by animateFloatAsState(
                    targetValue = if (isHighlighted && isTouching) with(density) { (-1.5).dp.toPx() } else 0f,
                    animationSpec = spring(dampingRatio = 0.62f, stiffness = 480f),
                    label = "nav_lift_$idx"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            role = Role.Tab
                            selected = isCommittedSelected
                            contentDescription = item.label
                            onClick {
                                if (idx != currentSelectedIndex) {
                                    fireConfirmHaptic()
                                    currentOnSelect(idx)
                                }
                                true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.graphicsLayer {
                            translationY = itemLiftPx
                            scaleX = itemScale
                            scaleY = itemScale
                        }
                    ) {
                        Icon(
                            imageVector = if (isHighlighted) item.selectedIcon else item.unselectedIcon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = item.label,
                            fontSize = 10.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = if (isHighlighted) FontWeight.SemiBold else FontWeight.Normal,
                            color = tint,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

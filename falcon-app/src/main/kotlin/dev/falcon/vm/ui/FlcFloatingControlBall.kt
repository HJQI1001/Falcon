package dev.falcon.vm.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.falcon.vm.FlcCtlClient
import dev.falcon.vm.FlcGuestSurfaceView.TopEdgeConflictPolicy
import dev.falcon.vm.fusion.FlcFusionSessionStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 长条悬浮菜单可展开的水滴弹窗页签 */
private enum class FlcDropletTab(val key: String, val label: String, val accent: Color) {
    TASKS("tasks", "任务", Color(0xFFA78BFA)),
    IME("ime", "输入法", Color(0xFF38BDF8)),
    REFRESH("refresh", "刷新率", Color(0xFF22C55E)),
    TOP_EDGE("top_edge", "顶边", Color(0xFF38BDF8)),
    TERMINAL("terminal", "终端", Color(0xFFE6EDF3)),
    FUSION("fusion", "融合", Color(0xFFF59E0B)),
    SHUTDOWN("shutdown", "关机", Color(0xFFEF4444));

    companion object {
        fun fromKey(key: String?): FlcDropletTab? = entries.firstOrNull { it.key == key }
    }
}

/**
 * 构造带水滴圆头凸起的小窗口轮廓路径：
 * - 当长条菜单在屏幕下半区时，小窗口弹出在其上方，凸起位于底边（bulgeOnBottom = true）；
 * - 当长条菜单在屏幕上半区时，小窗口弹出在其下方，凸起位于顶边（bulgeOnBottom = false）；
 * - 采用三次贝塞尔曲线平滑过渡颈部与圆头，无尖角折线。
 */
private fun buildDropletPopoverPath(
    size: Size,
    cornerPx: Float,
    bulgeH: Float,
    neckHalfW: Float,
    tipHalfW: Float,
    anchorXFraction: Float,
    bulgeOnBottom: Boolean
): Path {
    val w = size.width
    val h = size.height
    val r = cornerPx.coerceAtMost((w * 0.25f)).coerceAtMost(((h - bulgeH) * 0.45f).coerceAtLeast(1f))
    val bh = bulgeH.coerceAtMost(h * 0.35f).coerceAtLeast(0f)
    val bodyTop = if (bulgeOnBottom) 0f else bh
    val bodyBottom = if (bulgeOnBottom) (h - bh) else h
    val safeNeck = neckHalfW.coerceAtMost(((w - 2f * r) * 0.45f).coerceAtLeast(4f))
    val safeTip = tipHalfW.coerceAtMost(safeNeck * 0.55f)
    val minCx = r + safeNeck
    val maxCx = (w - r - safeNeck).coerceAtLeast(minCx)
    val cx = (w * anchorXFraction).coerceIn(minCx, maxCx)

    return Path().apply {
        // 顶边与可选的上方水滴凸起（从左向右绘制）
        moveTo(r, bodyTop)
        if (!bulgeOnBottom && bh > 0.5f) {
            lineTo(cx - safeNeck, bodyTop)
            cubicTo(
                cx - safeNeck * 0.44f, bodyTop,
                cx - safeTip * 1.18f, bodyTop - bh * 0.36f,
                cx - safeTip, bodyTop - bh * 0.70f
            )
            cubicTo(
                cx - safeTip * 0.56f, 0f,
                cx + safeTip * 0.56f, 0f,
                cx + safeTip, bodyTop - bh * 0.70f
            )
            cubicTo(
                cx + safeTip * 1.18f, bodyTop - bh * 0.36f,
                cx + safeNeck * 0.44f, bodyTop,
                cx + safeNeck, bodyTop
            )
        }
        lineTo(w - r, bodyTop)
        arcTo(Rect(w - 2f * r, bodyTop, w, bodyTop + 2f * r), -90f, 90f, false)

        // 右边与右下圆角
        lineTo(w, bodyBottom - r)
        arcTo(Rect(w - 2f * r, bodyBottom - 2f * r, w, bodyBottom), 0f, 90f, false)

        // 底边与可选的下方水滴凸起（从右向左绘制）
        if (bulgeOnBottom && bh > 0.5f) {
            lineTo(cx + safeNeck, bodyBottom)
            cubicTo(
                cx + safeNeck * 0.44f, bodyBottom,
                cx + safeTip * 1.18f, bodyBottom + bh * 0.36f,
                cx + safeTip, bodyBottom + bh * 0.70f
            )
            cubicTo(
                cx + safeTip * 0.56f, h,
                cx - safeTip * 0.56f, h,
                cx - safeTip, bodyBottom + bh * 0.70f
            )
            cubicTo(
                cx - safeTip * 1.18f, bodyBottom + bh * 0.36f,
                cx - safeNeck * 0.44f, bodyBottom,
                cx - safeNeck, bodyBottom
            )
        }
        lineTo(r, bodyBottom)
        arcTo(Rect(0f, bodyBottom - 2f * r, 2f * r, bodyBottom), 90f, 90f, false)

        // 左边与左上圆角
        lineTo(0f, bodyTop + r)
        arcTo(Rect(0f, bodyTop, 2f * r, bodyTop + 2f * r), 180f, 90f, false)
        close()
    }
}

private class FlcDropletPopoverShape(
    private val cornerPx: Float,
    private val bulgePx: Float,
    private val neckHalfPx: Float,
    private val tipHalfPx: Float,
    private val anchorXFraction: Float,
    private val bulgeOnBottom: Boolean
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        return Outline.Generic(
            buildDropletPopoverPath(
                size = size,
                cornerPx = cornerPx,
                bulgeH = bulgePx,
                neckHalfW = neckHalfPx,
                tipHalfW = tipHalfPx,
                anchorXFraction = anchorXFraction,
                bulgeOnBottom = bulgeOnBottom
            )
        )
    }
}

/**
 * FlcFloatingControlBallOverlay —— 全屏系统画面上的可拖动贴边悬浮球与长条状水滴控制台：
 * - 短按悬浮球：切换系统返回键归属（虚拟机返回 ↔ 宿主机返回）；
 * - 长按悬浮球：展开长条状胶囊菜单栏（返回 / 桌面 / 任务 / 输入法 / 刷新率 / 顶边 / 终端 / 关机）；
 * - 点击子选项后弹出水滴状小窗口，窗体朝向长条菜单一侧被平滑吸引成圆头凸起并对齐被点击项。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlcFloatingControlBallOverlay(
    backMode: FlcUiPreferences.BackMode,
    imeMode: FlcUiPreferences.ImeMode,
    currentPaceHz: Int,
    supportedHzList: List<Int>,
    topEdgePolicy: TopEdgeConflictPolicy,
    fusionSessions: List<FlcFusionSessionStore.FusionSession>,
    toastMessage: String?,
    pulseTrigger: Int,
    menuOpen: Boolean,
    terminalOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onTerminalOpenChange: (Boolean) -> Unit,
    onToggleBackMode: () -> Unit,
    onSendBack: () -> Unit,
    onSendHome: () -> Unit,
    onSendRecents: () -> Unit,
    onOpenFusionSession: (Int) -> Unit,
    onToggleImeMode: () -> Unit,
    onSelectPaceHz: (Int) -> Unit,
    onSelectTopEdgePolicy: (TopEdgeConflictPolicy) -> Unit,
    onPullGuestShade: () -> Unit,
    onConfirmShutdown: () -> Unit,
    audioMuted: Boolean = false,
    onToggleAudioMuted: () -> Unit = {},
    onRunLiveGfxDemo: ((Int) -> Unit)? = null,
    ballOpacity: Float = 0.90f,
    bottomGestureOptimize: Boolean = true,
    extraFusionSection: (@Composable ColumnScope.() -> Unit)? = null,
    initialPopover: String? = null
) {
    val ctx = LocalContext.current
    val ksuColors = LocalFlcColors.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val barScrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    val ballSizeDp = 46.dp
    val edgePadDp = 8.dp
    val barHeightDp = 64.dp
    val barMarginDp = 12.dp
    val popoverGapDp = 6.dp
    val bulgeHeightDp = 15.dp
    val cornerRadiusDp = 22.dp
    val neckHalfDp = 26.dp
    val tipHalfDp = 7.5.dp

    val ballPx = with(density) { ballSizeDp.toPx() }
    val padPx = with(density) { edgePadDp.toPx() }
    val barHeightPx = with(density) { barHeightDp.toPx() }
    val barMarginPx = with(density) { barMarginDp.toPx() }
    val popoverGapPx = with(density) { popoverGapDp.toPx() }
    val bulgePx = with(density) { bulgeHeightDp.toPx() }
    val cornerPx = with(density) { cornerRadiusDp.toPx() }
    val neckHalfPx = with(density) { neckHalfDp.toPx() }
    val tipHalfPx = with(density) { tipHalfDp.toPx() }

    var sideRight by remember { mutableStateOf(FlcUiPreferences.isBallSideRight(ctx)) }
    var yFrac by remember { mutableFloatStateOf(FlcUiPreferences.getBallYFraction(ctx)) }
    var dragging by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var interactSeq by remember { mutableIntStateOf(0) }
    var dimmed by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf<FlcDropletTab?>(null) }

    val itemCentersX = remember { mutableStateMapOf<FlcDropletTab, Float>() }
    var rootOriginX by remember { mutableFloatStateOf(0f) }
    var popoverLeftX by remember { mutableFloatStateOf(barMarginPx) }
    var popoverWidthPx by remember { mutableFloatStateOf(1f) }
    var barWidthPx by remember { mutableFloatStateOf(1f) }
    var barLeftX by remember { mutableFloatStateOf(barMarginPx) }

    var termLog by remember { mutableStateOf("Falcon Guest 终端（直连 ctl.sock）\n") }
    var termInput by remember { mutableStateOf("") }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // 同步外部调试参数与返回键关闭状态
    LaunchedEffect(menuOpen, initialPopover) {
        if (!menuOpen) {
            activeTab = null
        } else {
            val mapped = FlcDropletTab.fromKey(initialPopover)
            if (mapped != null) {
                activeTab = mapped
                onTerminalOpenChange(mapped == FlcDropletTab.TERMINAL)
            }
        }
    }

    LaunchedEffect(terminalOpen) {
        if (!terminalOpen && activeTab == FlcDropletTab.TERMINAL) {
            activeTab = null
        }
    }

    // 空闲 3 秒后悬浮球半透明退隐，减少对全屏系统画面的遮挡
    LaunchedEffect(interactSeq, menuOpen, terminalOpen, dragging, pulseTrigger) {
        dimmed = false
        if (!menuOpen && !terminalOpen && !dragging) {
            delay(3000L)
            dimmed = true
        }
    }

    val latestBackToggle by rememberUpdatedState(onToggleBackMode)
    val latestMenuOpen by rememberUpdatedState(onMenuOpenChange)
    val ringColor = if (backMode == FlcUiPreferences.BackMode.GUEST) Color(0xFF38BDF8) else Color(0xFFF59E0B)

    fun selectTab(tab: FlcDropletTab) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val next = if (activeTab == tab) null else tab
        activeTab = next
        onTerminalOpenChange(next == FlcDropletTab.TERMINAL)
        if (next == FlcDropletTab.TASKS) {
            onSendRecents()
        }
    }

    fun closeAll() {
        activeTab = null
        onTerminalOpenChange(false)
        onMenuOpenChange(false)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                rootOriginX = coords.positionInRoot().x
            }
    ) {
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        val minY = (maxH * 0.14f).coerceAtLeast(padPx)
        val maxY = (maxH * 0.86f).coerceAtLeast(minY)
        val snappedX = if (sideRight) (maxW - ballPx - padPx).coerceAtLeast(padPx) else padPx
        val snappedY = (maxH * yFrac).coerceIn(minY, maxY)
        val curX = if (dragging) dragX else snappedX
        val curY = if (dragging) dragY else snappedY

        // 按悬浮球垂直位置决定长条菜单位于下半区（弹窗向上）还是上半区（弹窗向下）
        val popoverAbove = yFrac >= 0.48f
        val barTopPx = if (popoverAbove) {
            val bottomSafe = with(density) { (if (bottomGestureOptimize) 34.dp else 24.dp).toPx() }
            (maxH * yFrac).coerceIn(maxH * 0.62f, (maxH - barHeightPx - bottomSafe).coerceAtLeast(maxH * 0.62f))
        } else {
            val topSafe = with(density) { 54.dp.toPx() }
            (maxH * yFrac).coerceIn(topSafe, (maxH * 0.28f).coerceAtLeast(topSafe))
        }
        val barTopDp = with(density) { barTopPx.toDp() }
        val popoverMaxHeightDp = with(density) {
            val raw = if (popoverAbove) {
                (barTopPx - popoverGapPx - with(density) { 46.dp.toPx() })
            } else {
                (maxH - barTopPx - barHeightPx - popoverGapPx - with(density) { 28.dp.toPx() })
            }
            raw.coerceAtLeast(with(density) { 120.dp.toPx() }).toDp()
        }

        val currentTab = activeTab
        val rawCenterX = currentTab?.let { itemCentersX[it] } ?: (popoverLeftX + popoverWidthPx * 0.5f)
        val targetAnchorFrac = if (popoverWidthPx > 1f) {
            ((rawCenterX - popoverLeftX) / popoverWidthPx).coerceIn(0.14f, 0.86f)
        } else 0.5f
        // 首次打开等待真实宽度测得后再直接吸附目标中心，避免错位；切换页签时再弹性滑动
        val anchorAnim = remember { Animatable(0.5f) }
        var prevTab by remember { mutableStateOf<FlcDropletTab?>(null) }
        LaunchedEffect(currentTab, targetAnchorFrac, popoverWidthPx) {
            if (currentTab == null) {
                prevTab = null
            } else if (popoverWidthPx <= 1f || !itemCentersX.containsKey(currentTab)) {
                return@LaunchedEffect
            } else if (prevTab == null) {
                anchorAnim.snapTo(targetAnchorFrac)
                prevTab = currentTab
            } else {
                prevTab = currentTab
                anchorAnim.animateTo(
                    targetValue = targetAnchorFrac,
                    animationSpec = spring(
                        dampingRatio = 0.62f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }
        val anchorFrac = anchorAnim.value
        val barDotLocalX = ((rawCenterX - barLeftX) - with(density) { 2.5.dp.toPx() })
            .coerceIn(with(density) { 16.dp.toPx() }, (barWidthPx - with(density) { 22.dp.toPx() }).coerceAtLeast(with(density) { 16.dp.toPx() }))

        // 悬浮球本体：支持自由拖动贴边、短按切换返回归属、长按弹出长条状控制台
        if (!menuOpen) {
            Surface(
                modifier = Modifier
                    .offset { IntOffset(curX.roundToInt(), curY.roundToInt()) }
                    .size(ballSizeDp)
                    .alpha(if (dragging) 1f else if (dimmed) (ballOpacity * 0.52f).coerceIn(0.32f, 0.72f) else ballOpacity.coerceIn(0.45f, 1f))
                    .pointerInput(maxW, maxH) {
                        detectTapGestures(
                            onTap = {
                                interactSeq++
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                latestBackToggle()
                            },
                            onLongPress = {
                                interactSeq++
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                latestMenuOpen(true)
                            }
                        )
                    }
                    .pointerInput(maxW, maxH) {
                        detectDragGestures(
                            onDragStart = {
                                interactSeq++
                                dragging = true
                                dragX = snappedX
                                dragY = snappedY
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragX = (dragX + amount.x).coerceIn(padPx, (maxW - ballPx - padPx).coerceAtLeast(padPx))
                                dragY = (dragY + amount.y).coerceIn(minY, maxY)
                            },
                            onDragEnd = {
                                dragging = false
                                val centerX = dragX + ballPx / 2f
                                sideRight = centerX >= maxW / 2f
                                yFrac = if (maxH > 0f) (dragY / maxH).coerceIn(0.14f, 0.86f) else 0.56f
                                FlcUiPreferences.saveBallPosition(ctx, sideRight, yFrac)
                                interactSeq++
                            },
                            onDragCancel = {
                                dragging = false
                                interactSeq++
                            }
                        )
                    }
                    .clip(CircleShape),
                shape = CircleShape,
                color = Color(0xF01C2330),
                border = BorderStroke(1.8.dp, ringColor),
                shadowElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = backMode.badge,
                        color = ringColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 14.sp
                    )
                    Text(
                        text = "↩",
                        color = Color(0xFFF3F4F6),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 13.sp
                    )
                }
            }
        }

        // 底部短提示胶囊
        AnimatedVisibility(
            visible = !toastMessage.isNullOrEmpty() && !menuOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xE6161B22),
                border = BorderStroke(1.dp, ringColor.copy(alpha = 0.6f))
            ) {
                Text(
                    text = toastMessage ?: "",
                    color = Color(0xFFE6EDF3),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        // 长按展开的长条状胶囊控制栏 + 水滴状子窗口
        AnimatedVisibility(
            visible = menuOpen,
            enter = fadeIn(animationSpec = spring(stiffness = 480f)),
            exit = fadeOut(animationSpec = spring(stiffness = 520f)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x5A000000))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { closeAll() }
            ) {
                // 水滴状子窗口（紧贴长条上方或下方，凸起朝向被点选项）
                val popTopConstraintModifier = if (popoverAbove) {
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = barMarginDp)
                        .offset {
                            IntOffset(0, 0)
                        }
                } else {
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = barMarginDp)
                }

                var measuredPopHeightPx by remember { mutableFloatStateOf(0f) }
                val popOffsetY = if (popoverAbove) {
                    (barTopPx - popoverGapPx - measuredPopHeightPx).coerceAtLeast(with(density) { 42.dp.toPx() })
                } else {
                    barTopPx + barHeightPx + popoverGapPx
                }

                Box(
                    modifier = popTopConstraintModifier
                        .fillMaxWidth()
                        .offset { IntOffset(0, popOffsetY.roundToInt()) }
                        .onGloballyPositioned { coords ->
                            popoverLeftX = coords.positionInRoot().x - rootOriginX
                            popoverWidthPx = coords.size.width.toFloat().coerceAtLeast(1f)
                            measuredPopHeightPx = coords.size.height.toFloat()
                        },
                    contentAlignment = if (popoverAbove) Alignment.BottomCenter else Alignment.TopCenter
                ) {
                    AnimatedVisibility(
                        visible = currentTab != null,
                        enter = scaleIn(
                            initialScale = 0.72f,
                            transformOrigin = TransformOrigin(anchorFrac, if (popoverAbove) 1f else 0f),
                            animationSpec = spring(dampingRatio = 0.58f, stiffness = 420f)
                        ) + fadeIn(animationSpec = spring(stiffness = 500f)),
                        exit = scaleOut(
                            targetScale = 0.78f,
                            transformOrigin = TransformOrigin(anchorFrac, if (popoverAbove) 1f else 0f),
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 560f)
                        ) + fadeOut(animationSpec = spring(stiffness = 620f))
                    ) {
                        val shownTab = currentTab ?: FlcDropletTab.REFRESH
                        val dropletShape = remember(cornerPx, bulgePx, neckHalfPx, tipHalfPx, anchorFrac, popoverAbove) {
                            FlcDropletPopoverShape(
                                cornerPx = cornerPx,
                                bulgePx = bulgePx,
                                neckHalfPx = neckHalfPx,
                                tipHalfPx = tipHalfPx,
                                anchorXFraction = anchorFrac,
                                bulgeOnBottom = popoverAbove
                            )
                        }
                        val strokeColor = shownTab.accent.copy(alpha = 0.62f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = popoverMaxHeightDp)
                                .shadow(elevation = 14.dp, shape = dropletShape, clip = false)
                                .clip(dropletShape)
                                .background(Color(0xF5141A24))
                                .drawWithContent {
                                    drawContent()
                                    val outlinePath = buildDropletPopoverPath(
                                        size = size,
                                        cornerPx = cornerPx,
                                        bulgeH = bulgePx,
                                        neckHalfW = neckHalfPx,
                                        tipHalfW = tipHalfPx,
                                        anchorXFraction = anchorFrac,
                                        bulgeOnBottom = popoverAbove
                                    )
                                    drawPath(
                                        path = outlinePath,
                                        color = strokeColor,
                                        style = Stroke(width = 1.25.dp.toPx())
                                    )
                                }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {}
                                .padding(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = if (popoverAbove) 14.dp else 14.dp + bulgeHeightDp,
                                    bottom = if (popoverAbove) 14.dp + bulgeHeightDp else 14.dp
                                )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                when (shownTab) {
                                    FlcDropletTab.TASKS -> {
                                        PopoverHeader(
                                            title = "多任务与融合会话",
                                            subtitle = "已向虚拟机发送多任务键 · ${fusionSessions.size} 个会话",
                                            accent = shownTab.accent
                                        )
                                        if (fusionSessions.isEmpty()) {
                                            Text(
                                                text = "当前没有附加融合会话，可先在主界面「融合」页新建独立任务卡片。",
                                                color = Color(0xFF94A3B8),
                                                fontSize = 12.sp
                                            )
                                        } else {
                                            fusionSessions.forEach { s ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(Color(0xFF0E131B))
                                                        .clickable {
                                                            onOpenFusionSession(s.sessionId)
                                                            closeAll()
                                                        }
                                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "#${s.sessionId} ${s.label}",
                                                        color = Color(0xFFE6EDF3),
                                                        fontSize = 13.sp,
                                                        modifier = Modifier.weight(1f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = s.sinkMode,
                                                        color = if (s.sinkMode == "DISPLAY") Color(0xFF22C55E) else Color(0xFFF59E0B),
                                                        fontSize = 10.sp,
                                                        fontFamily = FontFamily.Monospace
                                                    )
                                                }
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { onSendRecents() },
                                            border = BorderStroke(1.dp, shownTab.accent.copy(alpha = 0.5f)),
                                            shape = RoundedCornerShape(999.dp)
                                        ) {
                                            Text("再次发送多任务键", color = shownTab.accent, fontSize = 12.sp)
                                        }
                                    }

                                    FlcDropletTab.IME -> {
                                        PopoverHeader(
                                            title = "输入法切换",
                                            subtitle = "当前：${imeMode.label}",
                                            accent = shownTab.accent
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            ImeChoicePill(
                                                title = "宿主中文桥接",
                                                subtitle = "使用宿主机输入法",
                                                selected = imeMode == FlcUiPreferences.ImeMode.HOST_BRIDGE,
                                                accent = Color(0xFF38BDF8),
                                                modifier = Modifier.weight(1f),
                                                onClick = {
                                                    if (imeMode != FlcUiPreferences.ImeMode.HOST_BRIDGE) {
                                                        onToggleImeMode()
                                                    }
                                                    closeAll()
                                                }
                                            )
                                            ImeChoicePill(
                                                title = "虚拟机原生",
                                                subtitle = "切换至 Guest 键盘",
                                                selected = imeMode == FlcUiPreferences.ImeMode.GUEST_NATIVE,
                                                accent = Color(0xFFF59E0B),
                                                modifier = Modifier.weight(1f),
                                                onClick = {
                                                    if (imeMode != FlcUiPreferences.ImeMode.GUEST_NATIVE) {
                                                        onToggleImeMode()
                                                    }
                                                    closeAll()
                                                }
                                            )
                                        }
                                    }

                                    FlcDropletTab.REFRESH -> {
                                        PopoverHeader(
                                            title = "屏幕刷新率",
                                            subtitle = "当前目标：${currentPaceHz}Hz（按本机物理上限自动钳制）",
                                            accent = shownTab.accent
                                        )
                                        val hzItems = (listOf(30) + supportedHzList + listOf(currentPaceHz))
                                            .filter { it > 0 }
                                            .distinct()
                                            .sorted()
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            hzItems.forEach { hz ->
                                                val selected = hz == currentPaceHz
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = if (selected) Color(0xFF0C2A1E) else Color(0xFF0E131B),
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (selected) Color(0xFF22C55E) else Color(0xFF2B3442)
                                                    ),
                                                    modifier = Modifier.clickable { onSelectPaceHz(hz) }
                                                ) {
                                                    Text(
                                                        text = "${hz}Hz",
                                                        color = if (selected) Color(0xFF4ADE80) else Color(0xFFCBD5E1),
                                                        fontSize = 13.sp,
                                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                        fontFamily = FontFamily.Monospace,
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                                    )
                                                }
                                            }
                                        }
                                        if (onRunLiveGfxDemo != null) {
                                            Button(
                                                onClick = {
                                                    onRunLiveGfxDemo(currentPaceHz)
                                                    closeAll()
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = ksuColors.accent),
                                                shape = RoundedCornerShape(999.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = "立即运行 ${currentPaceHz}Hz 实测画面",
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    FlcDropletTab.TOP_EDGE -> {
                                        PopoverHeader(
                                            title = "顶边通知栏防冲突",
                                            subtitle = "避免下拉宿主机状态栏与虚拟机状态栏互抢",
                                            accent = shownTab.accent
                                        )
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            TopEdgeConflictPolicy.entries.forEach { pol ->
                                                val selected = pol == topEdgePolicy
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (selected) Color(0xFF0C2D48) else Color(0xFF0E131B),
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (selected) Color(0xFF38BDF8) else Color(0xFF2B3442)
                                                    ),
                                                    modifier = Modifier.clickable { onSelectTopEdgePolicy(pol) }
                                                ) {
                                                    Text(
                                                        text = pol.shortLabel,
                                                        color = if (selected) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                                                        fontSize = 12.sp,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                closeAll()
                                                onPullGuestShade()
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "立即下拉虚拟机通知栏",
                                                color = Color(0xFF061621),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }

                                    FlcDropletTab.TERMINAL -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Guest 终端",
                                                color = Color(0xFFE6EDF3),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            listOf("id", "ps -A", "STATUS").forEach { quick ->
                                                TextButton(
                                                    onClick = {
                                                        val cmd = if (quick == "STATUS") "" else quick
                                                        val code = if (quick == "STATUS") FlcCtlClient.CMD_STATUS else FlcCtlClient.CMD_SH_STDIN
                                                        termLog += "$ $quick\n"
                                                        Thread {
                                                            val (rc, body) = FlcCtlClient.call(ctx.filesDir.absolutePath, code, cmd)
                                                            val snippet = "${body.trimEnd()}\n[rc=$rc]\n"
                                                            mainHandler.post { termLog = (termLog + snippet).takeLast(6000) }
                                                        }.start()
                                                    }
                                                ) {
                                                    Text(quick, fontSize = 11.sp, color = Color(0xFF38BDF8))
                                                }
                                            }
                                        }
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(148.dp),
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFF090C10),
                                            border = BorderStroke(1.dp, Color(0xFF262E3B))
                                        ) {
                                            Text(
                                                text = termLog,
                                                color = Color(0xFFD1D5DB),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                lineHeight = 15.sp,
                                                modifier = Modifier
                                                    .padding(8.dp)
                                                    .verticalScroll(rememberScrollState())
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = termInput,
                                                onValueChange = { termInput = it },
                                                singleLine = true,
                                                textStyle = androidx.compose.ui.text.TextStyle(
                                                    color = Color(0xFFE6EDF3),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 12.sp
                                                ),
                                                label = { Text("输入 Guest 命令", fontSize = 11.sp) },
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = Color(0xFF38BDF8),
                                                    unfocusedBorderColor = Color(0xFF262E3B),
                                                    focusedLabelColor = Color(0xFF38BDF8),
                                                    unfocusedLabelColor = Color(0xFF8B949E)
                                                ),
                                                modifier = Modifier.weight(1f)
                                            )
                                            Button(
                                                onClick = {
                                                    val cmd = termInput.trim()
                                                    if (cmd.isNotEmpty()) {
                                                        termInput = ""
                                                        termLog += "$ $cmd\n"
                                                        Thread {
                                                            val (rc, body) = FlcCtlClient.call(ctx.filesDir.absolutePath, FlcCtlClient.CMD_SH_STDIN, cmd)
                                                            val snippet = body.trimEnd() + "\n[rc=$rc]\n"
                                                            mainHandler.post { termLog = (termLog + snippet).takeLast(6000) }
                                                        }.start()
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.Send,
                                                    contentDescription = "执行",
                                                    tint = Color(0xFF061621),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }

                                    FlcDropletTab.FUSION -> {
                                        PopoverHeader(
                                            title = "融合卡片选项",
                                            subtitle = "独立任务卡片与桌面快捷方式控制",
                                            accent = shownTab.accent
                                        )
                                        extraFusionSection?.invoke(this)
                                    }

                                    FlcDropletTab.SHUTDOWN -> {
                                        PopoverHeader(
                                            title = "停止虚拟机引擎？",
                                            subtitle = "将唤醒冻结子进程并安全停止 Guest 服务，返回实例库。",
                                            accent = shownTab.accent
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { activeTab = null },
                                                border = BorderStroke(1.dp, Color(0xFF2B3442)),
                                                shape = RoundedCornerShape(999.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("取消", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                                            }
                                            Button(
                                                onClick = {
                                                    closeAll()
                                                    onConfirmShutdown()
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                                                shape = RoundedCornerShape(999.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("确认停止", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 长条状胶囊控制栏主体
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = barMarginDp)
                        .offset { IntOffset(0, barTopDp.roundToPx()) }
                        .onGloballyPositioned { coords ->
                            barLeftX = coords.positionInRoot().x - rootOriginX
                            barWidthPx = coords.size.width.toFloat().coerceAtLeast(1f)
                        }
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(barHeightDp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {},
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xF212161E),
                        border = BorderStroke(1.dp, Color(0xFF2D3849)),
                        shadowElevation = 10.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 8.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                    .drawWithContent {
                                        drawContent()
                                        // 边缘窄渐隐遮罩（滚动后左缘同步柔和过渡，避免硬切文字）
                                        drawRect(
                                            brush = if (barScrollState.canScrollBackward) {
                                                Brush.horizontalGradient(
                                                    0.0f to Color.Transparent,
                                                    0.05f to Color.Black,
                                                    0.93f to Color.Black,
                                                    1.0f to Color.Transparent
                                                )
                                            } else {
                                                Brush.horizontalGradient(
                                                    0.93f to Color.Black,
                                                    1.0f to Color.Transparent
                                                )
                                            },
                                            blendMode = BlendMode.DstIn
                                        )
                                    }
                                    .horizontalScroll(barScrollState)
                                    .padding(end = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                CapsuleBarButton(
                                    label = "返回",
                                    accent = Color(0xFF38BDF8),
                                    selected = false,
                                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                                    onClick = {
                                        onSendBack()
                                        closeAll()
                                    }
                                )
                                CapsuleBarButton(
                                    label = "桌面",
                                    accent = Color(0xFF22C55E),
                                    selected = false,
                                    icon = Icons.Filled.Home,
                                    onClick = {
                                        onSendHome()
                                        closeAll()
                                    }
                                )
                                CapsuleBarButton(
                                    label = "任务",
                                    accent = FlcDropletTab.TASKS.accent,
                                    selected = activeTab == FlcDropletTab.TASKS,
                                    icon = Icons.AutoMirrored.Filled.List,
                                    modifier = Modifier.onGloballyPositioned { coords ->
                                        itemCentersX[FlcDropletTab.TASKS] =
                                            (coords.positionInRoot().x - rootOriginX) + coords.size.width / 2f
                                    },
                                    onClick = { selectTab(FlcDropletTab.TASKS) }
                                )
                                CapsuleBarButton(
                                    label = "输入法",
                                    accent = FlcDropletTab.IME.accent,
                                    selected = activeTab == FlcDropletTab.IME,
                                    icon = Icons.Filled.Edit,
                                    modifier = Modifier.onGloballyPositioned { coords ->
                                        itemCentersX[FlcDropletTab.IME] =
                                            (coords.positionInRoot().x - rootOriginX) + coords.size.width / 2f
                                    },
                                    onClick = { selectTab(FlcDropletTab.IME) }
                                )
                                CapsuleBarButton(
                                    label = "${currentPaceHz}Hz",
                                    accent = FlcDropletTab.REFRESH.accent,
                                    selected = activeTab == FlcDropletTab.REFRESH,
                                    icon = Icons.Filled.Refresh,
                                    modifier = Modifier.onGloballyPositioned { coords ->
                                        itemCentersX[FlcDropletTab.REFRESH] =
                                            (coords.positionInRoot().x - rootOriginX) + coords.size.width / 2f
                                    },
                                    onClick = { selectTab(FlcDropletTab.REFRESH) }
                                )
                                CapsuleBarButton(
                                    label = "顶边",
                                    accent = FlcDropletTab.TOP_EDGE.accent,
                                    selected = activeTab == FlcDropletTab.TOP_EDGE,
                                    customGlyph = { glyphColor -> TopBarSplitGlyph(color = glyphColor) },
                                    modifier = Modifier.onGloballyPositioned { coords ->
                                        itemCentersX[FlcDropletTab.TOP_EDGE] =
                                            (coords.positionInRoot().x - rootOriginX) + coords.size.width / 2f
                                    },
                                    onClick = { selectTab(FlcDropletTab.TOP_EDGE) }
                                )
                                CapsuleBarButton(
                                    label = "终端",
                                    accent = FlcDropletTab.TERMINAL.accent,
                                    selected = activeTab == FlcDropletTab.TERMINAL,
                                    icon = Icons.Filled.Build,
                                    modifier = Modifier.onGloballyPositioned { coords ->
                                        itemCentersX[FlcDropletTab.TERMINAL] =
                                            (coords.positionInRoot().x - rootOriginX) + coords.size.width / 2f
                                    },
                                    onClick = { selectTab(FlcDropletTab.TERMINAL) }
                                )
                                if (extraFusionSection != null) {
                                    CapsuleBarButton(
                                        label = "融合",
                                        accent = FlcDropletTab.FUSION.accent,
                                        selected = activeTab == FlcDropletTab.FUSION,
                                        icon = Icons.Filled.Star,
                                        modifier = Modifier.onGloballyPositioned { coords ->
                                            itemCentersX[FlcDropletTab.FUSION] =
                                                (coords.positionInRoot().x - rootOriginX) + coords.size.width / 2f
                                        },
                                        onClick = { selectTab(FlcDropletTab.FUSION) }
                                    )
                                }
                                CapsuleBarButton(
                                    label = if (audioMuted) "已静音" else "静音",
                                    accent = if (audioMuted) Color(0xFFF59E0B) else ksuColors.accent,
                                    selected = audioMuted,
                                    customGlyph = { glyphColor -> MiuixSpeakerGlyph(muted = audioMuted, color = glyphColor) },
                                    onClick = { onToggleAudioMuted() }
                                )
                                CapsuleBarButton(
                                    label = "关机",
                                    accent = FlcDropletTab.SHUTDOWN.accent,
                                    selected = activeTab == FlcDropletTab.SHUTDOWN,
                                    customGlyph = { glyphColor -> PowerGlyph(color = glyphColor) },
                                    modifier = Modifier.onGloballyPositioned { coords ->
                                        itemCentersX[FlcDropletTab.SHUTDOWN] =
                                            (coords.positionInRoot().x - rootOriginX) + coords.size.width / 2f
                                    },
                                    onClick = { selectTab(FlcDropletTab.SHUTDOWN) }
                                )
                            }

                            // 显式横向滚动指示按钮：点击可在“更多工具（终端/静音/关机）”与首端之间平滑滚动
                            if (barScrollState.canScrollForward || barScrollState.canScrollBackward) {
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            val target = if (barScrollState.canScrollForward) barScrollState.maxValue else 0
                                            barScrollState.animateScrollTo(target)
                                        }
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = "展开更多工具",
                                        tint = ksuColors.accent,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .rotate(if (barScrollState.canScrollForward) 0f else 180f)
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .width(1.dp)
                                    .height(26.dp)
                                    .background(Color(0xFF2D3849))
                            )
                            IconButton(
                                onClick = { closeAll() },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "收起菜单栏",
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // 朝向水滴凸起的吸附亮点，稳落于胶囊内侧边缘
                    if (currentTab != null) {
                        Box(
                            modifier = Modifier
                                .offset {
                                    val dotY = if (popoverAbove) {
                                        with(density) { 3.dp.roundToPx() }
                                    } else {
                                        (barHeightPx - with(density) { 8.dp.toPx() }).roundToInt()
                                    }
                                    IntOffset(barDotLocalX.roundToInt(), dotY)
                                }
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(currentTab.accent)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CapsuleBarButton(
    label: String,
    accent: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    customGlyph: (@Composable (Color) -> Unit)? = null,
    onClick: () -> Unit
) {
    val contentColor = if (selected) accent else Color(0xFFDDE5EE)
    val bgColor = if (selected) accent.copy(alpha = 0.16f) else Color.Transparent
    val border = if (selected) BorderStroke(1.dp, accent.copy(alpha = 0.55f)) else null
    Surface(
        modifier = modifier
            .padding(vertical = 6.dp)
            .widthIn(min = 40.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        border = border
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            if (customGlyph != null) {
                customGlyph(if (selected) accent else accent.copy(alpha = 0.88f))
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) accent else contentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = label,
                color = if (selected) accent else Color(0xFFB8C4D2),
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/** 顶栏分区的双段式矢量图标（替代易混淆的通知铃铛） */
@Composable
private fun TopBarSplitGlyph(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.11f, cap = StrokeCap.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.12f, h * 0.16f),
            size = Size(w * 0.76f, h * 0.68f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.16f, w * 0.16f),
            style = stroke
        )
        drawLine(
            color = color,
            start = Offset(w * 0.16f, h * 0.42f),
            end = Offset(w * 0.84f, h * 0.42f),
            strokeWidth = w * 0.10f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(w * 0.50f, h * 0.18f),
            end = Offset(w * 0.50f, h * 0.42f),
            strokeWidth = w * 0.10f,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun PowerGlyph(color: Color) {
    Canvas(modifier = Modifier.size(17.dp)) {
        val strokePx = 1.8.dp.toPx()
        val inset = strokePx
        drawArc(
            color = color,
            startAngle = -52f,
            sweepAngle = 284f,
            useCenter = false,
            topLeft = Offset(inset, inset + 1.dp.toPx()),
            size = Size(size.width - inset * 2f, size.height - inset * 2f - 1.dp.toPx()),
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
        drawLine(
            color = color,
            start = Offset(size.width / 2f, inset * 0.5f),
            end = Offset(size.width / 2f, size.height * 0.50f),
            strokeWidth = strokePx,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun PopoverHeader(
    title: String,
    subtitle: String,
    accent: Color
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = title,
                color = Color(0xFFE6EDF3),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = subtitle,
            color = Color(0xFF94A3B8),
            fontSize = 11.sp
        )
    }
}

@Composable
private fun ImeChoicePill(
    title: String,
    subtitle: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) accent.copy(alpha = 0.14f) else Color(0xFF0E131B),
        border = BorderStroke(1.dp, if (selected) accent else Color(0xFF2B3442))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = if (selected) accent else Color(0xFFE6EDF3),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                text = subtitle,
                color = Color(0xFF94A3B8),
                fontSize = 10.sp,
                maxLines = 1
            )
        }
    }
}

/** 顶边防冲突内侧手势热区与首次 3 秒淡出引导条（供全屏系统与融合会话复用） */
@Composable
fun TopEdgeAntiConflictLayer(
    policy: TopEdgeConflictPolicy,
    showHint: Boolean,
    onGuestPullDown: () -> Unit
) {
    val guestFrac = when (policy) {
        TopEdgeConflictPolicy.SPLIT_LEFT_HOST_RIGHT_GUEST -> 0.42f..1.0f
        TopEdgeConflictPolicy.SPLIT_LEFT_GUEST_RIGHT_HOST -> 0.0f..0.58f
        TopEdgeConflictPolicy.HOST_ONLY_TOP_EDGE -> null
        TopEdgeConflictPolicy.IMMERSIVE_GUEST_FIRST -> 0.0f..1.0f
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val totalW = maxWidth
        val density = LocalDensity.current
        val triggerPx = with(density) { 22.dp.toPx() }
        var dragAccum by remember { mutableFloatStateOf(0f) }
        var fired by remember { mutableStateOf(false) }

        // 在宿主机物理状态栏边缘下方（18dp~48dp）放置虚拟机下拉热区，互不抢占
        if (guestFrac != null) {
            val startX = totalW * guestFrac.start
            val spanW = totalW * (guestFrac.endInclusive - guestFrac.start)
            Box(
                modifier = Modifier
                    .offset(x = startX, y = 18.dp)
                    .width(spanW)
                    .height(30.dp)
                    .pointerInput(policy) {
                        detectDragGestures(
                            onDragStart = {
                                dragAccum = 0f
                                fired = false
                            },
                            onDrag = { change, amount ->
                                if (!fired && amount.y > 0f) {
                                    dragAccum += amount.y
                                    if (dragAccum >= triggerPx) {
                                        fired = true
                                        change.consume()
                                        onGuestPullDown()
                                    }
                                }
                            },
                            onDragEnd = { dragAccum = 0f; fired = false },
                            onDragCancel = { dragAccum = 0f; fired = false }
                        )
                    }
            )
        }

        // 进入全屏时短暂提示左右分区含义，3 秒后自动淡出不遮挡画面
        AnimatedVisibility(
            visible = showHint,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xCC0E1116),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f))
            ) {
                val hintText = when (policy) {
                    TopEdgeConflictPolicy.SPLIT_LEFT_HOST_RIGHT_GUEST -> "顶边左：宿主通知栏  |  右内侧下滑：虚拟机通知栏"
                    TopEdgeConflictPolicy.SPLIT_LEFT_GUEST_RIGHT_HOST -> "顶边左内侧下滑：虚拟机通知栏  |  右：宿主通知栏"
                    TopEdgeConflictPolicy.HOST_ONLY_TOP_EDGE -> "顶边全归宿主 · 虚拟机通知栏请在悬浮球打开"
                    TopEdgeConflictPolicy.IMMERSIVE_GUEST_FIRST -> "沉浸优先 · 宿主机通知栏请贴顶边连续下拉"
                }
                Text(
                    text = hintText,
                    color = Color(0xFFE6EDF3),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }
    }
}

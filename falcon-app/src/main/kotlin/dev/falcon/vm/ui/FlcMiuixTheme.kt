package dev.falcon.vm.ui

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * FlcMiuixTheme —— 原创 GPLv3 的 Miuix 风格视觉系统与基础组件库。
 * 提供浅色 / 深色 / AMOLED 纯黑三套底色与 8 种可选主色，统一卡片圆角、分隔线、状态英雄卡与矢量图标。
 */
enum class FlcColorMode(val prefValue: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色"),
    AMOLED("amoled", "AMOLED 纯黑");

    companion object {
        fun fromPref(value: String?): FlcColorMode =
            entries.firstOrNull { it.prefValue == value } ?: SYSTEM
    }
}

/** 8 套可选全局主强调色 */
enum class FlcKeyColor(val prefValue: String, val label: String, val colorLong: Long) {
    BLUE("blue", "海蓝", 0xFF3482FF),
    GREEN("green", "翠绿", 0xFF36D167),
    INDIGO("indigo", "靛紫", 0xFF6B63FF),
    CRIMSON("crimson", "绯红", 0xFFE5484D),
    AMBER("amber", "琥珀", 0xFFF59E0B),
    CYAN("cyan", "青碧", 0xFF06B6D4),
    ROSE("rose", "玫瑰", 0xFFEC4899),
    SLATE("slate", "石墨", 0xFF64748B);

    val color: Color get() = Color(colorLong)

    companion object {
        fun fromPref(value: String?): FlcKeyColor =
            entries.firstOrNull { it.prefValue == value } ?: BLUE
    }
}

@Immutable
data class FlcColors(
    val isDark: Boolean,
    val canvas: Color,
    val card: Color,
    val cardSubtle: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentSoft: Color,
    val heroOkBg: Color,
    val heroOkFg: Color,
    val heroOkAccent: Color,
    val heroWarnBg: Color,
    val heroWarnFg: Color,
    val heroIdleBg: Color,
    val heroIdleFg: Color,
    val danger: Color,
    val dangerSoft: Color,
    val success: Color,
    val warning: Color
)

private fun flcBuildColors(dark: Boolean, amoled: Boolean, keyColor: FlcKeyColor): FlcColors {
    val accent = keyColor.color
    return if (!dark) {
        FlcColors(
            isDark = false,
            canvas = Color(0xFFF7F7F7),
            card = Color(0xFFFFFFFF),
            cardSubtle = Color(0xFFF0F2F5),
            divider = Color(0xFFE6E8EC),
            textPrimary = Color(0xFF111827),
            textSecondary = Color(0xFF6B7280),
            accent = accent,
            accentSoft = accent.copy(alpha = 0.13f),
            heroOkBg = Color(0xFFDFFAE4),
            heroOkFg = Color(0xFF0E6027),
            heroOkAccent = Color(0xFF2BB656),
            heroWarnBg = Color(0xFFFEF3C7),
            heroWarnFg = Color(0xFF92400E),
            heroIdleBg = Color(0xFFFFFFFF),
            heroIdleFg = Color(0xFF111827),
            danger = Color(0xFFDC2626),
            dangerSoft = Color(0xFFFEE2E2),
            success = Color(0xFF16A34A),
            warning = Color(0xFFD97706)
        )
    } else if (amoled) {
        FlcColors(
            isDark = true,
            canvas = Color(0xFF000000),
            card = Color(0xFF121214),
            cardSubtle = Color(0xFF1A1A1E),
            divider = Color(0xFF232328),
            textPrimary = Color(0xFFF3F4F6),
            textSecondary = Color(0xFF9CA3AF),
            accent = accent,
            accentSoft = accent.copy(alpha = 0.22f),
            heroOkBg = Color(0xFF0D2618),
            heroOkFg = Color(0xFF62E68A),
            heroOkAccent = Color(0xFF36D167),
            heroWarnBg = Color(0xFF30230D),
            heroWarnFg = Color(0xFFFBBF24),
            heroIdleBg = Color(0xFF121214),
            heroIdleFg = Color(0xFFF3F4F6),
            danger = Color(0xFFF87171),
            dangerSoft = Color(0xFF3B181A),
            success = Color(0xFF36D167),
            warning = Color(0xFFF59E0B)
        )
    } else {
        FlcColors(
            isDark = true,
            canvas = Color(0xFF0D0E10),
            card = Color(0xFF1C1C1E),
            cardSubtle = Color(0xFF242427),
            divider = Color(0xFF2C2C30),
            textPrimary = Color(0xFFF3F4F6),
            textSecondary = Color(0xFF9CA3AF),
            accent = accent,
            accentSoft = accent.copy(alpha = 0.22f),
            heroOkBg = Color(0xFF143220),
            heroOkFg = Color(0xFF62E68A),
            heroOkAccent = Color(0xFF36D167),
            heroWarnBg = Color(0xFF362811),
            heroWarnFg = Color(0xFFFBBF24),
            heroIdleBg = Color(0xFF1C1C1E),
            heroIdleFg = Color(0xFFF3F4F6),
            danger = Color(0xFFF87171),
            dangerSoft = Color(0xFF3B181A),
            success = Color(0xFF36D167),
            warning = Color(0xFFF59E0B)
        )
    }
}

val LocalFlcColors = staticCompositionLocalOf {
    flcBuildColors(dark = false, amoled = false, keyColor = FlcKeyColor.BLUE)
}

/** 根级 Miuix 主题容器，自动同步状态栏与导航栏明暗反差 */
@Composable
fun FlcMiuixTheme(
    colorMode: FlcColorMode = FlcColorMode.SYSTEM,
    keyColor: FlcKeyColor = FlcKeyColor.BLUE,
    syncSystemBars: Boolean = true,
    content: @Composable () -> Unit
) {
    val sysDark = isSystemInDarkTheme()
    val useDark = when (colorMode) {
        FlcColorMode.SYSTEM -> sysDark
        FlcColorMode.LIGHT -> false
        FlcColorMode.DARK, FlcColorMode.AMOLED -> true
    }
    val useAmoled = colorMode == FlcColorMode.AMOLED
    val colors = flcBuildColors(useDark, useAmoled, keyColor)

    val m3Scheme = if (useDark) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = Color.White,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.textPrimary,
            background = colors.canvas,
            onBackground = colors.textPrimary,
            surface = colors.card,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.cardSubtle,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.divider,
            error = colors.danger
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = Color.White,
            primaryContainer = colors.accentSoft,
            onPrimaryContainer = colors.accent,
            background = colors.canvas,
            onBackground = colors.textPrimary,
            surface = colors.card,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.cardSubtle,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.divider,
            error = colors.danger
        )
    }

    val view = LocalView.current
    if (syncSystemBars && !view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val win = activity.window
            @Suppress("DEPRECATION")
            win.statusBarColor = colors.canvas.toArgb()
            @Suppress("DEPRECATION")
            win.navigationBarColor = colors.canvas.toArgb()
            val ctrl = WindowCompat.getInsetsController(win, view)
            ctrl.isAppearanceLightStatusBars = !useDark
            ctrl.isAppearanceLightNavigationBars = !useDark
        }
    }

    CompositionLocalProvider(LocalFlcColors provides colors) {
        MaterialTheme(colorScheme = m3Scheme, content = content)
    }
}

/** 统一 16.dp 圆角 Miuix 卡片 */
@Composable
fun FlcCard(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalFlcColors.current.card,
    borderColor: Color = LocalFlcColors.current.divider.copy(alpha = 0.65f),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(0.6.dp, borderColor)
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

/** 分组小标题 */
@Composable
fun FlcSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null
) {
    val c = LocalFlcColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = c.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        if (!trailing.isNullOrEmpty()) {
            Text(
                text = trailing,
                color = c.textSecondary,
                fontSize = 11.sp
            )
        }
    }
}

/** 统一行高 52.dp 的可点击列表行 */
@Composable
fun FlcListRow(
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    showArrow: Boolean = true,
    onClick: (() -> Unit)? = null
) {
    val c = LocalFlcColors.current
    val mod = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    } else {
        Modifier.fillMaxWidth()
    }
    Row(
        modifier = mod
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = c.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrEmpty()) {
                Text(
                    text = subtitle,
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!trailingText.isNullOrEmpty()) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = trailingText,
                color = c.textSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showArrow && onClick != null) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = c.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** 统一开关行 */
@Composable
fun FlcSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val c = LocalFlcColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .heightIn(min = 54.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = c.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            if (!subtitle.isNullOrEmpty()) {
                Text(
                    text = subtitle,
                    color = c.textSecondary,
                    fontSize = 12.sp
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = c.accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = if (c.isDark) Color(0xFF3A3A3E) else Color(0xFFD1D5DB),
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

/** 紧凑圆角状态徽章 */
@Composable
fun MiuixPill(
    text: String,
    fg: Color,
    bg: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 细线分割线 */
@Composable
fun MiuixDivider(modifier: Modifier = Modifier) {
    val c = LocalFlcColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(0.6.dp)
            .background(c.divider)
    )
}

/** 首页标志性状态英雄卡：右下角大尺寸半透明几何盾徽水印，左下角模式标签 */
@Composable
fun MiuixStatusHeroCard(
    statusTitle: String,
    statusSubtitle: String,
    modeTag: String,
    running: Boolean,
    safeMode: Boolean,
    onPrimaryClick: () -> Unit,
    primaryBtnLabel: String,
    modifier: Modifier = Modifier
) {
    val c = LocalFlcColors.current
    val bg = when {
        running && safeMode -> c.heroWarnBg
        running -> c.heroOkBg
        safeMode -> c.heroWarnBg
        else -> c.heroIdleBg
    }
    val fg = when {
        running && safeMode -> c.heroWarnFg
        running -> c.heroOkFg
        safeMode -> c.heroWarnFg
        else -> c.heroIdleFg
    }
    val wmColor = when {
        running && safeMode -> c.warning.copy(alpha = 0.20f)
        running -> c.heroOkAccent.copy(alpha = 0.22f)
        safeMode -> c.warning.copy(alpha = 0.16f)
        else -> c.accent.copy(alpha = 0.11f)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds(),
        shape = RoundedCornerShape(18.dp),
        color = bg,
        border = BorderStroke(0.8.dp, if (running) fg.copy(alpha = 0.20f) else c.divider)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .padding(horizontal = 18.dp, vertical = 13.dp)
        ) {
            // 右下角斜置水印盾牌（纯 Canvas 绘制，零第三方图标依赖）
            Canvas(
                modifier = Modifier
                    .size(116.dp)
                    .align(Alignment.BottomEnd)
                    .offset(x = 22.dp, y = 24.dp)
                    .rotate(-12f)
            ) {
                val w = size.width
                val h = size.height
                val shield = Path().apply {
                    moveTo(w * 0.50f, h * 0.06f)
                    lineTo(w * 0.90f, h * 0.22f)
                    cubicTo(w * 0.90f, h * 0.58f, w * 0.72f, h * 0.84f, w * 0.50f, h * 0.95f)
                    cubicTo(w * 0.28f, h * 0.84f, w * 0.10f, h * 0.58f, w * 0.10f, h * 0.22f)
                    close()
                }
                drawPath(shield, color = wmColor, style = Stroke(width = w * 0.08f, join = StrokeJoin.Round))
                if (running) {
                    val ck = Path().apply {
                        moveTo(w * 0.30f, h * 0.50f)
                        lineTo(w * 0.45f, h * 0.65f)
                        lineTo(w * 0.72f, h * 0.35f)
                    }
                    drawPath(ck, color = wmColor, style = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                } else {
                    drawCircle(color = wmColor, radius = w * 0.12f, center = Offset(w * 0.50f, h * 0.48f))
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (running) (if (safeMode) c.warning else c.heroOkAccent) else c.textSecondary)
                    )
                    Text(
                        text = statusTitle,
                        color = fg,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = statusSubtitle,
                    color = if (running || safeMode) fg.copy(alpha = 0.84f) else c.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                Spacer(modifier = Modifier.height(0.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MiuixPill(
                        text = modeTag,
                        fg = fg,
                        bg = if (running || safeMode) fg.copy(alpha = 0.12f) else c.cardSubtle
                    )
                    Button(
                        onClick = onPrimaryClick,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = when {
                                running && safeMode -> c.warning
                                running && c.isDark -> Color(0xFF1B873F)
                                running -> c.heroOkAccent
                                else -> c.accent
                            },
                            contentColor = Color.White
                        )
                    ) {
                        Text(primaryBtnLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** 电源图标（顶栏菜单与悬浮控制条复用） */
@Composable
fun MiuixPowerGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(20.dp)) {
        val stroke = size.minDimension * 0.12f
        val pad = stroke * 1.15f
        drawArc(
            color = color,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(pad, pad),
            size = Size(size.width - pad * 2f, size.height - pad * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawLine(
            color = color,
            start = Offset(size.width / 2f, stroke * 0.7f),
            end = Offset(size.width / 2f, size.height * 0.46f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

/** 宿主内存占用环形指示器 */
@Composable
fun MiuixMemoryRing(
    usedRatio: Float,
    accent: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
    ringSizeDp: Int = 44
) {
    val clamped = usedRatio.coerceIn(0f, 1f)
    Canvas(modifier = modifier.size(ringSizeDp.dp)) {
        val stroke = size.minDimension * 0.14f
        val inset = stroke / 2f
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawArc(
            color = accent,
            startAngle = -90f,
            sweepAngle = 360f * clamped,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
    }
}

/** 扬声器/静音矢量图标（供悬浮控制条复用） */
@Composable
fun MiuixSpeakerGlyph(muted: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val cone = Path().apply {
            moveTo(w * 0.14f, h * 0.36f)
            lineTo(w * 0.34f, h * 0.36f)
            lineTo(w * 0.56f, h * 0.18f)
            lineTo(w * 0.56f, h * 0.82f)
            lineTo(w * 0.34f, h * 0.64f)
            lineTo(w * 0.14f, h * 0.64f)
            close()
        }
        drawPath(cone, color = color)
        if (muted) {
            drawLine(
                color = color,
                start = Offset(w * 0.66f, h * 0.34f),
                end = Offset(w * 0.90f, h * 0.66f),
                strokeWidth = w * 0.10f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = color,
                start = Offset(w * 0.90f, h * 0.34f),
                end = Offset(w * 0.66f, h * 0.66f),
                strokeWidth = w * 0.10f,
                cap = StrokeCap.Round
            )
        } else {
            drawArc(
                color = color,
                startAngle = -45f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(w * 0.52f, h * 0.30f),
                size = Size(w * 0.24f, h * 0.40f),
                style = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
            )
            drawArc(
                color = color,
                startAngle = -48f,
                sweepAngle = 96f,
                useCenter = false,
                topLeft = Offset(w * 0.62f, h * 0.18f),
                size = Size(w * 0.28f, h * 0.64f),
                style = Stroke(width = w * 0.08f, cap = StrokeCap.Round)
            )
        }
    }
}

/** 填充占满辅助（确保卡片内部背景一致） */
@Composable
fun MiuixFullscreenCanvas(content: @Composable () -> Unit) {
    val c = LocalFlcColors.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.canvas)
    ) {
        content()
    }
}

package dev.falcon.vm.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.falcon.vm.FlcGuestSurfaceView
import dev.falcon.vm.FlcPpkDetector

/**
 * FlcVmLibraryScreen —— 首页（Miuix 状态英雄卡 + 双列硬件监控 + 主实例 120Hz 预览卡 + 快捷操作）。
 * 全部指标实时取自 FlcVmRuntimeSnapshot 与 FlcVmConfigStore，零写死假数据。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlcVmLibraryScreen(
    snap: FlcVmRuntimeSnapshot,
    config: FlcVmConfigStore.VmConfig,
    surfaceView: FlcGuestSurfaceView,
    onRefresh: () -> Unit,
    onStartGuest: () -> Unit,
    onStopGuest: () -> Unit,
    onColdReboot: () -> Unit,
    onToggleSafeMode: (Boolean) -> Unit,
    onEnterFullscreen: () -> Unit,
    onRunLiveDemo: (Int) -> Unit,
    onOpenDetail: (Int) -> Unit,
    onImportRom: () -> Unit,
    onScanHostClone: () -> Unit,
    onJumpSuperuser: () -> Unit,
    onOpenLogs: () -> Unit
) {
    val c = LocalFlcColors.current
    val ctx = LocalContext.current
    var powerMenuOpen by remember { mutableStateOf(false) }
    var ppkExpanded by remember { mutableStateOf(false) }

    val activeHz = if (snap.clampedHz > 0) snap.clampedHz else config.refreshHz
    val osTitle = if (snap.guestAndroidRelease.isNotEmpty()) {
        "Android ${snap.guestAndroidRelease}"
    } else {
        "Guest 系统"
    }
    val memUsedRatio = if (snap.memTotalMb > 0L) {
        ((snap.memTotalMb - snap.memAvailMb).toFloat() / snap.memTotalMb.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    MiuixFullscreenCanvas {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 顶部大标题栏与电源动作菜单
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 0.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Falcon",
                        color = c.textPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$osTitle · 目标 ${activeHz}Hz · ${snap.hostPageSize}B 页",
                        color = c.textSecondary,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新状态", tint = c.textPrimary)
                }
                Box {
                    IconButton(onClick = { powerMenuOpen = true }) {
                        MiuixPowerGlyph(color = if (snap.running) c.heroOkAccent else c.textPrimary)
                    }
                    DropdownMenu(
                        expanded = powerMenuOpen,
                        onDismissRequest = { powerMenuOpen = false },
                        containerColor = c.card
                    ) {
                        DropdownMenuItem(
                            text = { Text("启动虚拟机", color = c.textPrimary) },
                            onClick = {
                                powerMenuOpen = false
                                onStartGuest()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("冷重启引擎", color = c.textPrimary) },
                            onClick = {
                                powerMenuOpen = false
                                onColdReboot()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("停止虚拟机", color = c.danger) },
                            onClick = {
                                powerMenuOpen = false
                                onStopGuest()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (snap.safeModeEnabled) "退出安全模式" else "进入安全模式",
                                    color = c.warning
                                )
                            },
                            onClick = {
                                powerMenuOpen = false
                                onToggleSafeMode(!snap.safeModeEnabled)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("刷新运行态", color = c.textPrimary) },
                            onClick = {
                                powerMenuOpen = false
                                onRefresh()
                            }
                        )
                    }
                }
            }

            // 标志性状态英雄卡
            val heroTitle = when {
                snap.running && snap.ready -> "运行中 · $osTitle"
                snap.running -> "启动中 · $osTitle"
                else -> "未启动 · $osTitle"
            }
            val heroSub = when {
                snap.running && snap.ready -> buildString {
                    append(snap.backendSelected.uppercase())
                    append(" · ")
                    append(snap.gpuBackend.uppercase())
                    if (snap.zeroCopy) append(" 零拷贝")
                    append(" · ${activeHz}Hz")
                    if (snap.guestSdkInt.isNotEmpty()) append(" · SDK ${snap.guestSdkInt}")
                    if (snap.guestBuildId.isNotEmpty()) append("\n构建号 ${snap.guestBuildId}")
                }
                snap.running -> "正在等待引擎就绪（目标节拍 ${activeHz}Hz）"
                else -> "点按右侧启动引擎，默认 ${config.refreshHz}Hz（上限 ${snap.maxSupportedHz}Hz 自动钳制）"
            }
            val heroTag = when {
                snap.safeModeEnabled -> "安全模式"
                snap.running && snap.ready -> "已就绪"
                snap.running -> "启动中"
                else -> "待机"
            }
            MiuixStatusHeroCard(
                statusTitle = heroTitle,
                statusSubtitle = heroSub,
                modeTag = heroTag,
                running = snap.running,
                safeMode = snap.safeModeEnabled,
                primaryBtnLabel = if (snap.running) "进入画面" else "启动引擎",
                onPrimaryClick = { if (snap.running) onEnterFullscreen() else onStartGuest() }
            )

            // PPK 进程数限制提示条（仅未解除时展开警告卡）
            if (snap.ppkState == FlcPpkDetector.NOT_LIFTED) {
                FlcCard(
                    containerColor = c.heroWarnBg,
                    borderColor = c.warning.copy(alpha = 0.35f)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { ppkExpanded = !ppkExpanded },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(18.dp))
                            Text(
                                text = "检测到 PPK 幻影进程限制（点击展开命令）",
                                color = c.heroWarnFg,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (ppkExpanded) {
                            val cmd = "adb shell device_config put activity_manager max_phantom_processes 2147483647"
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = c.card,
                                border = BorderStroke(0.6.dp, c.warning.copy(alpha = 0.3f))
                            ) {
                                Text(
                                    text = cmd,
                                    color = c.textPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                            TextButton(
                                onClick = {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("ppk_cmd", cmd))
                                    Toast.makeText(ctx, "已复制 ADB 解除命令", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text("一键复制 ADB 命令", color = c.warning, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // 双列硬件与运行槽位统计卡
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FlcCard(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MiuixMemoryRing(
                            usedRatio = memUsedRatio,
                            accent = c.accent,
                            trackColor = c.cardSubtle,
                            ringSizeDp = 38
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("宿主可用内存", color = c.textSecondary, fontSize = 11.sp, maxLines = 1)
                            Text(
                                text = if (snap.memAvailMb > 0L) "${snap.memAvailMb} MiB" else "-",
                                color = c.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = "共 ${snap.memTotalMb}M",
                                color = c.textSecondary,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                            Text(
                                text = snap.memTierLabel.substringBefore('_'),
                                color = c.accent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
                FlcCard(modifier = Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text("运行槽位与帧率", color = c.textSecondary, fontSize = 11.sp)
                        Text(
                            text = "${activeHz} / ${snap.maxSupportedHz} Hz",
                            color = c.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "VPID ${snap.vpidLive} · Binder ${snap.binderTxnTotal}",
                            color = c.textSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "丢帧 ${snap.framesDropped} · 呈现 ${snap.framesPresented}",
                            color = if (snap.framesDropped == 0L) c.success else c.danger,
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            // 门禁拦截警告
            if (snap.gateError.isNotEmpty()) {
                FlcCard(
                    containerColor = c.dangerSoft,
                    borderColor = c.danger.copy(alpha = 0.4f)
                ) {
                    Text(
                        text = "启动门禁提示：${snap.gateError}",
                        color = c.danger,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            // 主实例卡片（实时 FlcGuestSurfaceView 预览 + 120Hz 实测 + 全功能入口）
            FlcSectionHeader(title = "主虚拟机实例", trailing = "存储 ${FlcVmStorageTools.formatBytes(snap.storageBreakdown.rootfsBytes)}")
            FlcCard {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(c.accentSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = snap.guestAndroidRelease.ifEmpty { "A" },
                                color = c.accent,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = config.instanceName,
                                    color = c.textPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { onOpenDetail(0) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Text("详情 ›", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Text(
                                text = "$osTitle · ${config.resolutionPreset.replace('x', '×')} · ${config.dpi} DPI",
                                color = c.textSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 1
                            )
                        }
                    }

                    // 1:1 实时渲染预览窗口（3 行分区避免徽章与文本重叠，同时保持首屏露出 4 按钮）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(96.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(0.8.dp, c.divider, RoundedCornerShape(12.dp))
                            .background(Color(0xFF12161E))
                            .clickable(onClick = onEnterFullscreen)
                    ) {
                        AndroidView(
                            factory = {
                                (surfaceView.parent as? ViewGroup)?.removeView(surfaceView)
                                surfaceView
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        val showIdleMask = !snap.ready || snap.framesPresented == 0L
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(if (showIdleMask) Color(0xC412161E) else Color.Transparent)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xAA111827))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(if (snap.ready) Color(0xFF36D167) else Color(0xFF9CA3AF))
                                        )
                                        Text(
                                            text = if (snap.ready) "点击全屏操作" else "实时预览槽",
                                            color = Color(0xFFE5E7EB),
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MiuixPill(
                                        text = "${activeHz}Hz",
                                        fg = Color.White,
                                        bg = c.accent.copy(alpha = 0.88f)
                                    )
                                    MiuixPill(
                                        text = snap.gpuBackend.uppercase(),
                                        fg = Color.White,
                                        bg = Color(0xAA111827)
                                    )
                                }
                            }
                            if (showIdleMask) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = when {
                                            snap.ready -> "系统已就绪 · 点下方 120Hz 实测查看画面"
                                            snap.running -> "正在等待 Guest 就绪..."
                                            else -> "引擎待机中 · 点击进入全屏画面"
                                        },
                                        color = Color(0xFFE5E7EB),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "默认 ${activeHz}Hz · ${if (snap.ppkState == FlcPpkDetector.LIFTED) "PPK 已解除" else "PPK ${snap.ppkState}"}",
                                        color = Color(0xFF9CA3AF),
                                        fontSize = 10.5.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // 实例主操作按钮组（紧凑单排布局确保首屏完整露出）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onEnterFullscreen,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("进入系统", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onRunLiveDemo(activeHz) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.8.dp, c.accent.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("${activeHz}Hz 实测", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { if (snap.running) onStopGuest() else onStartGuest() },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.8.dp, if (snap.running) c.danger.copy(alpha = 0.5f) else c.divider),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (snap.running) "停止" else "启动",
                                color = if (snap.running) c.danger else c.textPrimary,
                                fontSize = 11.5.sp,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = { onOpenDetail(2) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.8.dp, c.divider),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("配置", color = c.textPrimary, fontSize = 11.5.sp, maxLines = 1)
                        }
                    }
                }
            }

            // 常用功能与扩展入口卡（对应全功能按钮）
            FlcSectionHeader(title = "快捷工具与系统管理")
            FlcCard {
                FlcListRow(
                    title = "导入本地 ROM / GSI 镜像",
                    subtitle = "校验 ZIP / Sparse / EXT4 / EROFS / Zstd / XZ 文件头与空间",
                    trailingText = "本地选择",
                    onClick = onImportRom
                )
                MiuixDivider()
                FlcListRow(
                    title = "免 Root 克隆本机系统体检",
                    subtitle = "只读检测当前宿主系统闭包完整性",
                    trailingText = snap.cloneStatus,
                    onClick = onScanHostClone
                )
                MiuixDivider()
                FlcListRow(
                    title = "超级用户与模块",
                    subtitle = "UID 授权策略、Overlay 模块与 Zygisk 管理",
                    trailingText = "${snap.ksuRuleCount} 授权 · ${snap.moduleEnabledCount}/${snap.moduleCount} 模块",
                    onClick = onJumpSuperuser
                )
                MiuixDivider()
                FlcListRow(
                    title = "实例详情与操作中心",
                    subtitle = "恢复快照、PhoneInjection 封存、代理、端口映射与设备映射",
                    trailingText = "4 选项卡",
                    onClick = { onOpenDetail(1) }
                )
                MiuixDivider()
                FlcListRow(
                    title = "实时日志与运行诊断",
                    subtitle = "查看 guest.log、崩溃记录、帧率节拍与 GPU 统计",
                    trailingText = "查看",
                    onClick = onOpenLogs
                )
            }

            // 底部小状态条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Build, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
                Text(
                    text = "纯本地离线可控 · 零商业后台 · GPLv3 · SHA ${snap.diagCommitSha.ifEmpty { "-" }}",
                    color = c.textSecondary,
                    fontSize = 11.sp
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

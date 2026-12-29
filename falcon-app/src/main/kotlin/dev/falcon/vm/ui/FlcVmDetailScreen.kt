package dev.falcon.vm.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.falcon.vm.FlcGuestSurfaceView.TopEdgeConflictPolicy
import dev.falcon.vm.diag.FlcCrashReportBundle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * FlcVmDetailScreen —— 实例详情 4 选项卡（概览 / 操作 / 配置 / 快照）。
 * 完整承接全部控制项、配置校验、端口映射、代理设置、安全模式、封存、克隆、脱敏导出与快照管理。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlcVmDetailScreen(
    snap: FlcVmRuntimeSnapshot,
    config: FlcVmConfigStore.VmConfig,
    deviceMapping: FlcVmConfigStore.DeviceMappingConfig,
    topEdgePolicy: TopEdgeConflictPolicy,
    backMode: FlcUiPreferences.BackMode,
    imeMode: FlcUiPreferences.ImeMode,
    selectedSubTab: Int,
    lastBundleResult: FlcCrashReportBundle.BundleResult?,
    onSelectSubTab: (Int) -> Unit,
    onBack: () -> Unit,
    onUpdateConfig: (FlcVmConfigStore.VmConfig) -> Unit,
    onChangeTopEdgePolicy: (TopEdgeConflictPolicy) -> Unit,
    onChangeBackMode: (FlcUiPreferences.BackMode) -> Unit,
    onChangeImeMode: (FlcUiPreferences.ImeMode) -> Unit,
    onChangeRefreshHz: (Int) -> Unit,
    onStartGuest: () -> Unit,
    onStopGuest: () -> Unit,
    onColdReboot: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onRunLiveDemo: (Int) -> Unit,
    onToggleSafeMode: (Boolean) -> Unit,
    onImportModuleZip: () -> Unit,
    onReloadOverlay: () -> Unit,
    onPickPhoneInjApk: () -> Unit,
    onTogglePhoneInjEnabled: (Boolean) -> Unit,
    onClearPhoneInj: () -> Unit,
    onImportRom: () -> Unit,
    onScanHostClone: () -> Unit,
    onAssembleClone: () -> Unit,
    onClearClone: () -> Unit,
    onExportDiagBundle: () -> Unit,
    onShareDiagBundle: (String) -> Unit,
    onClearSafeCache: () -> Unit,
    onPinBackup: (String, Boolean) -> Unit,
    onPruneBackups: () -> Unit,
    onOpenDeviceMapping: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenTerminal: () -> Unit,
    onSyncBgFreezeSec: (Int) -> Unit
) {
    val c = LocalFlcColors.current
    val ctx = LocalContext.current
    var showRenameDialog by remember { mutableStateOf(false) }
    var showCustomResDialog by remember { mutableStateOf(false) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var showAddPortDialog by remember { mutableStateOf(false) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }

    val activeHz = if (snap.clampedHz > 0) snap.clampedHz else config.refreshHz

    MiuixFullscreenCanvas {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部导航条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = c.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = config.instanceName,
                        color = c.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Android ${snap.guestAndroidRelease.ifEmpty { "-" }} · ${activeHz}Hz · ${if (snap.running) "运行中" else "已停止"}",
                        color = c.textSecondary,
                        fontSize = 11.sp
                    )
                }
                IconButton(onClick = { showRenameDialog = true }) {
                    Icon(Icons.Filled.Edit, contentDescription = "重命名", tint = c.textPrimary, modifier = Modifier.size(20.dp))
                }
                OutlinedButton(
                    onClick = { if (snap.running) onStopGuest() else onStartGuest() },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(0.8.dp, if (snap.running) c.danger.copy(alpha = 0.5f) else c.accent),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (snap.running) "停止" else "启动",
                        color = if (snap.running) c.danger else c.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 4 段式 Miuix 分段页签
            val subTabs = listOf("概览", "操作", "配置", "快照")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.cardSubtle)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                subTabs.forEachIndexed { idx, label ->
                    val selected = selectedSubTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) c.card else Color.Transparent)
                            .clickable { onSelectSubTab(idx) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (selected) c.accent else c.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedSubTab) {
                    0 -> {
                        // 概览页
                        FlcSectionHeader(title = "系统信息")
                        FlcCard {
                            FlcListRow("实例名称", trailingText = config.instanceName, onClick = { showRenameDialog = true })
                            MiuixDivider()
                            FlcListRow("Guest 系统", trailingText = "Android ${snap.guestAndroidRelease.ifEmpty { "-" }} (SDK ${snap.guestSdkInt.ifEmpty { "-" }})", showArrow = false)
                            MiuixDivider()
                            FlcListRow("系统构建号", trailingText = snap.guestBuildId.ifEmpty { "-" }, showArrow = false)
                            MiuixDivider()
                            FlcListRow("架构 / 宿主页大小", trailingText = "${snap.guestArch} / ${snap.hostPageSize}B", showArrow = false)
                            MiuixDivider()
                            FlcListRow("执行后端", subtitle = snap.backendReason.ifEmpty { null }, trailingText = snap.backendSelected.uppercase(), showArrow = false)
                            MiuixDivider()
                            FlcListRow("安全模式", trailingText = if (snap.safeModeEnabled) "已开启（禁用模块与 Root）" else "正常", showArrow = false)
                            MiuixDivider()
                            val rootfsDisplay = if (snap.rootfsText.startsWith("rootfs verified:")) {
                                "已核验 · " + snap.rootfsText.removePrefix("rootfs verified:").trim().replace("files", "个文件")
                            } else {
                                snap.rootfsText
                            }
                            FlcListRow("Rootfs 核验", subtitle = rootfsDisplay, showArrow = false)
                        }

                        FlcSectionHeader(title = "显示与 120Hz 实时指标")
                        FlcCard {
                            FlcListRow("当前节拍 / 宿主上限", trailingText = "${activeHz}Hz / ${snap.maxSupportedHz}Hz", showArrow = false)
                            MiuixDivider()
                            FlcListRow("图形后端 / 零拷贝", trailingText = "${snap.gpuBackend.uppercase()} / ${if (snap.zeroCopy) "是" else "否"}", showArrow = false)
                            MiuixDivider()
                            FlcListRow("已呈现帧 / 丢帧", trailingText = "${snap.framesPresented} / ${snap.framesDropped}", showArrow = false)
                            MiuixDivider()
                            FlcListRow(
                                "宿主 VSync 实测",
                                trailingText = if (snap.hostVsyncHz > 0.0) String.format(Locale.US, "%.1f Hz", snap.hostVsyncHz) else "-",
                                showArrow = false
                            )
                            MiuixDivider()
                            FlcListRow("离屏槽模式 / 切换次数", trailingText = "${snap.sinkMode} / ${snap.sinkSwitches}", showArrow = false)
                            MiuixDivider()
                            Box(modifier = Modifier.padding(14.dp)) {
                                Button(
                                    onClick = { onRunLiveDemo(activeHz) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                                ) {
                                    Text("运行 ${activeHz}Hz 实测画面", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        val sb = snap.storageBreakdown
                        FlcSectionHeader(
                            title = "真实存储空间占用",
                            trailing = "宿主可用 ${FlcVmStorageTools.formatBytes(sb.hostFreeBytes)}"
                        )
                        FlcCard {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val sum = sb.totalUsedBytes.coerceAtLeast(1L).toFloat()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(c.cardSubtle)
                                ) {
                                    Box(modifier = Modifier.weight((sb.rootfsBytes / sum).coerceAtLeast(0.02f)).height(8.dp).background(c.accent))
                                    if (sb.modulesBytes > 0L) {
                                        Box(modifier = Modifier.weight((sb.modulesBytes / sum).coerceAtLeast(0.02f)).height(8.dp).background(c.success))
                                    }
                                    if (sb.snapshotsBytes > 0L) {
                                        Box(modifier = Modifier.weight((sb.snapshotsBytes / sum).coerceAtLeast(0.02f)).height(8.dp).background(c.warning))
                                    }
                                }
                                if (sb.lowSpaceWarning) {
                                    Text("警告：宿主可用空间不足 128 MiB，请先清理缓存。", color = c.danger, fontSize = 12.sp)
                                }
                            }
                            MiuixDivider()
                            FlcListRow("Guest Rootfs", trailingText = FlcVmStorageTools.formatBytes(sb.rootfsBytes), showArrow = false)
                            MiuixDivider()
                            FlcListRow("模块目录", trailingText = FlcVmStorageTools.formatBytes(sb.modulesBytes), showArrow = false)
                            MiuixDivider()
                            FlcListRow("回滚快照", trailingText = FlcVmStorageTools.formatBytes(sb.snapshotsBytes), showArrow = false)
                            MiuixDivider()
                            FlcListRow("日志与诊断", trailingText = FlcVmStorageTools.formatBytes(sb.logsBytes + sb.diagBytes), showArrow = false)
                            MiuixDivider()
                            FlcListRow("可清理缓存", trailingText = FlcVmStorageTools.formatBytes(sb.cacheBytes), onClick = { showClearCacheConfirm = true })
                        }

                        FlcCard {
                            FlcListRow("查看实时运行日志", subtitle = "guest.log / 崩溃 / 恢复 / 节拍 JSON", onClick = onOpenLogs)
                            MiuixDivider()
                            FlcListRow("打开 Guest 交互终端", subtitle = "跳转至超级用户 → 终端", onClick = onOpenTerminal)
                        }
                    }

                    1 -> {
                        // 操作页（全量参考操作按钮）
                        FlcSectionHeader(title = "电源与画面")
                        FlcCard {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = onStartGuest,
                                        enabled = !snap.running,
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                                    ) { Text("启动引擎", fontSize = 12.sp) }
                                    OutlinedButton(
                                        onClick = onColdReboot,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(0.8.dp, c.divider)
                                    ) { Text("冷重启", color = c.textPrimary, fontSize = 12.sp) }
                                    OutlinedButton(
                                        onClick = onStopGuest,
                                        enabled = snap.running,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(0.8.dp, c.danger.copy(alpha = 0.5f))
                                    ) { Text("停止引擎", color = c.danger, fontSize = 12.sp) }
                                    OutlinedButton(
                                        onClick = onEnterFullscreen,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(0.8.dp, c.accent.copy(alpha = 0.5f))
                                    ) { Text("全屏系统画面", color = c.accent, fontSize = 12.sp) }
                                    OutlinedButton(
                                        onClick = { onRunLiveDemo(activeHz) },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(0.8.dp, c.success.copy(alpha = 0.6f))
                                    ) { Text("运行 ${activeHz}Hz 实测", color = c.success, fontSize = 12.sp) }
                                }
                            }
                        }

                        FlcSectionHeader(title = "Root、模块与安全封存")
                        FlcCard {
                            FlcSwitchRow(
                                title = "防变砖安全模式",
                                subtitle = "下次冷启动跳过全部模块、Overlay 与 Root 授权，保留数据",
                                checked = snap.safeModeEnabled,
                                onCheckedChange = onToggleSafeMode
                            )
                            MiuixDivider()
                            FlcListRow(
                                title = "导入模块 ZIP 安装",
                                subtitle = "执行防 Zip Slip 与体积校验，自动同步 Overlay",
                                trailingText = "${snap.moduleCount} 个",
                                onClick = onImportModuleZip
                            )
                            MiuixDivider()
                            FlcListRow(
                                title = "重载 Overlay 分层",
                                subtitle = "向运行中引擎下发 CMD_OVL_RELOAD",
                                onClick = onReloadOverlay
                            )
                            MiuixDivider()
                            FlcListRow(
                                title = "PhoneInjection 扫描与封存",
                                subtitle = "选择本地 APK 解析并生成只读 Whiteout 封存层",
                                trailingText = "${snap.phoneInjCount} 条",
                                onClick = onPickPhoneInjApk
                            )
                            if (snap.phoneInjCount > 0) {
                                MiuixDivider()
                                FlcSwitchRow(
                                    title = "启用封存层",
                                    subtitle = if (snap.phoneInjActive) "当前生效中" else "已停用或被安全模式抑制",
                                    checked = snap.phoneInjEnabled,
                                    onCheckedChange = onTogglePhoneInjEnabled
                                )
                                MiuixDivider()
                                FlcListRow(
                                    title = "清空封存计划",
                                    subtitle = "不修改原始系统包，仅移除封存标记",
                                    trailingText = "清空",
                                    onClick = onClearPhoneInj
                                )
                            }
                        }

                        FlcSectionHeader(title = "本地 ROM 与本机克隆")
                        FlcCard {
                            FlcListRow(
                                title = "导入本地 ROM / GSI 校验",
                                subtitle = "校验 ZIP / Sparse / EXT4 / EROFS / Zstd / XZ 镜像头",
                                onClick = onImportRom
                            )
                            MiuixDivider()
                            FlcListRow(
                                title = "免 Root 本机克隆体检",
                                subtitle = "只读扫描宿主系统依赖闭包",
                                trailingText = "${snap.cloneStatus} (${snap.cloneClosureCount})",
                                onClick = onScanHostClone
                            )
                            if (snap.cloneStatus == "CLONE_READY") {
                                MiuixDivider()
                                FlcListRow(
                                    title = "组装只读克隆闭包",
                                    subtitle = "将已完成体检的文件闭包整理为只读目录",
                                    onClick = onAssembleClone
                                )
                            }
                            if (snap.cloneStatus != "NONE") {
                                MiuixDivider()
                                FlcListRow(
                                    title = "清理克隆报告与缓存",
                                    trailingText = "清理",
                                    onClick = onClearClone
                                )
                            }
                        }

                        FlcSectionHeader(title = "诊断导出与维护")
                        FlcCard {
                            FlcListRow(
                                title = "导出脱敏诊断包",
                                subtitle = "fail-closed 先脱敏再扫描残留敏感串；指纹 ${snap.diagLatestFp.ifEmpty { "-" }}",
                                trailingText = "${snap.diagBundleCount} 份",
                                onClick = onExportDiagBundle
                            )
                            if (lastBundleResult != null || snap.diagLeakBlocked) {
                                MiuixDivider()
                                val blocked = snap.diagLeakBlocked || (lastBundleResult?.leakDetected == true)
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (blocked) {
                                        Text(
                                            text = "泄露门禁拦截：检测到残留敏感信息，已禁止落盘、分享与生成 Issue 链接。",
                                            color = c.danger,
                                            fontSize = 12.sp
                                        )
                                    } else if (lastBundleResult != null && lastBundleResult.ok) {
                                        Text(
                                            text = "已导出：${lastBundleResult.fileName} · 指纹 ${lastBundleResult.stackFingerprint}",
                                            color = c.success,
                                            fontSize = 12.sp
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = { onShareDiagBundle(lastBundleResult.contentUri) },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("系统分享", fontSize = 12.sp)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    cm.setPrimaryClip(ClipData.newPlainText("issue_url", lastBundleResult.issueUrl))
                                                    Toast.makeText(ctx, "已复制预填 Issue 链接", Toast.LENGTH_SHORT).show()
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("复制 Issue 链接", fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                            MiuixDivider()
                            FlcListRow(
                                title = "清理安全缓存",
                                subtitle = "仅清理导出包与暂存目录，当前 ${FlcVmStorageTools.formatBytes(snap.storageBreakdown.cacheBytes)}",
                                trailingText = "清理",
                                onClick = { showClearCacheConfirm = true }
                            )
                        }
                    }

                    2 -> {
                        // 配置页（全量本地持久化配置）
                        FlcSectionHeader(title = "显示与刷新率（默认 120Hz）", trailing = "上限 ${snap.maxSupportedHz}Hz")
                        FlcCard {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("目标刷新率（超出宿主上限将自动钳制）", color = c.textSecondary, fontSize = 12.sp)
                                val hzChoices = listOf(30, 45, 48, 50, 60, 90, 120, 144, 185)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    hzChoices.forEach { hz ->
                                        val isCurrent = activeHz == hz
                                        val overCap = hz > snap.maxSupportedHz
                                        val label = if (overCap) "${hz}→${snap.maxSupportedHz}" else "${hz}Hz"
                                        ChoiceChipPill(
                                            text = label,
                                            selected = isCurrent,
                                            onClick = {
                                                onChangeRefreshHz(hz)
                                                onUpdateConfig(config.copy(refreshHz = hz))
                                            }
                                        )
                                    }
                                }

                                MiuixDivider(modifier = Modifier.padding(horizontal = 0.dp))
                                Text("分辨率预设（已持久化，待 Phase 6 图形层接管）", color = c.textSecondary, fontSize = 12.sp)
                                val resPresets = listOf("720x1280", "1080x1920", "1080x2400", "1440x3200", "CUSTOM")
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    resPresets.forEach { preset ->
                                        val lbl = if (preset == "CUSTOM") "自定义(${config.customWidth}×${config.customHeight})" else preset.replace('x', '×')
                                        ChoiceChipPill(
                                            text = lbl,
                                            selected = config.resolutionPreset == preset,
                                            onClick = {
                                                if (preset == "CUSTOM") {
                                                    showCustomResDialog = true
                                                } else {
                                                    onUpdateConfig(config.copy(resolutionPreset = preset))
                                                }
                                            }
                                        )
                                    }
                                }

                                Text("DPI 密度", color = c.textSecondary, fontSize = 12.sp)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(240, 320, 420, 480, 560).forEach { dpi ->
                                        ChoiceChipPill(
                                            text = "$dpi",
                                            selected = config.dpi == dpi,
                                            onClick = { onUpdateConfig(config.copy(dpi = dpi)) }
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("显示缩放比例", color = c.textPrimary, fontSize = 13.sp)
                                    Text("${config.displayScalePct}%", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Slider(
                                    value = config.displayScalePct.toFloat(),
                                    onValueChange = { onUpdateConfig(config.copy(displayScalePct = it.toInt())) },
                                    valueRange = 75f..125f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = c.accent,
                                        activeTrackColor = c.accent,
                                        inactiveTrackColor = c.cardSubtle
                                    )
                                )

                                Text("状态栏高度适配", color = c.textSecondary, fontSize = 12.sp)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(0 to "自动", 24 to "24dp", 28 to "28dp", 36 to "36dp", 48 to "48dp").forEach { (v, lbl) ->
                                        ChoiceChipPill(
                                            text = lbl,
                                            selected = config.statusBarHeightDp == v,
                                            onClick = { onUpdateConfig(config.copy(statusBarHeightDp = v)) }
                                        )
                                    }
                                }

                                Text("图形后端偏好（冷启动生效）", color = c.textSecondary, fontSize = 12.sp)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf("auto" to "自动安全", "gles" to "GLES", "vk" to "Vulkan 调试").forEach { (k, lbl) ->
                                        ChoiceChipPill(
                                            text = lbl,
                                            selected = config.gpuBackendPref == k,
                                            onClick = { onUpdateConfig(config.copy(gpuBackendPref = k)) }
                                        )
                                    }
                                }
                            }
                            MiuixDivider()
                            FlcSwitchRow(
                                title = "底部手势避让优化",
                                subtitle = "悬浮球停靠底部时自动留出安全手势高度",
                                checked = config.bottomGestureOptimize,
                                onCheckedChange = { onUpdateConfig(config.copy(bottomGestureOptimize = it)) }
                            )
                            MiuixDivider()
                            FlcSwitchRow(
                                title = "屏幕常亮",
                                checked = config.keepScreenOn,
                                onCheckedChange = { onUpdateConfig(config.copy(keepScreenOn = it)) }
                            )
                        }

                        FlcSectionHeader(title = "顶边防冲突与悬浮球")
                        FlcCard {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // 顶边分区可视化示意条
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(22.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                ) {
                                    val leftColor = when (topEdgePolicy) {
                                        TopEdgeConflictPolicy.SPLIT_LEFT_GUEST_RIGHT_HOST,
                                        TopEdgeConflictPolicy.IMMERSIVE_GUEST_FIRST -> c.accent
                                        else -> Color(0xFF4B5563)
                                    }
                                    val rightColor = when (topEdgePolicy) {
                                        TopEdgeConflictPolicy.SPLIT_LEFT_HOST_RIGHT_GUEST,
                                        TopEdgeConflictPolicy.IMMERSIVE_GUEST_FIRST -> c.accent
                                        else -> Color(0xFF4B5563)
                                    }
                                    Box(
                                        modifier = Modifier.weight(1f).height(22.dp).background(leftColor),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (leftColor == c.accent) "虚拟机顶栏" else "宿主顶栏",
                                            color = Color.White,
                                            fontSize = 10.sp
                                        )
                                    }
                                    Box(
                                        modifier = Modifier.weight(1f).height(22.dp).background(rightColor),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (rightColor == c.accent) "虚拟机顶栏" else "宿主顶栏",
                                            color = Color.White,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TopEdgeConflictPolicy.entries.forEach { policy ->
                                        ChoiceChipPill(
                                            text = policy.shortLabel,
                                            selected = topEdgePolicy == policy,
                                            onClick = { onChangeTopEdgePolicy(policy) }
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("悬浮球静息透明度", color = c.textPrimary, fontSize = 13.sp)
                                    Text("${config.floatingBallOpacity}%", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Slider(
                                    value = config.floatingBallOpacity.toFloat(),
                                    onValueChange = { onUpdateConfig(config.copy(floatingBallOpacity = it.toInt())) },
                                    valueRange = 40f..100f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = c.accent,
                                        activeTrackColor = c.accent,
                                        inactiveTrackColor = c.cardSubtle
                                    )
                                )
                                Text("短按返回默认归属", color = c.textSecondary, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FlcUiPreferences.BackMode.entries.forEach { bm ->
                                        ChoiceChipPill(text = bm.label, selected = backMode == bm, onClick = { onChangeBackMode(bm) })
                                    }
                                }
                                Text("中文输入法通道", color = c.textSecondary, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FlcUiPreferences.ImeMode.entries.forEach { im ->
                                        ChoiceChipPill(text = im.label, selected = imeMode == im, onClick = { onChangeImeMode(im) })
                                    }
                                }
                            }
                            MiuixDivider()
                            FlcSwitchRow(
                                title = "启用全屏悬浮球",
                                checked = config.floatingBallEnabled,
                                onCheckedChange = { onUpdateConfig(config.copy(floatingBallEnabled = it)) }
                            )
                            MiuixDivider()
                            FlcSwitchRow(
                                title = "音频静音",
                                checked = config.audioMuted,
                                onCheckedChange = { onUpdateConfig(config.copy(audioMuted = it)) }
                            )
                        }

                        FlcSectionHeader(title = "网络、代理、端口映射与剪贴板")
                        FlcCard {
                            FlcSwitchRow(
                                title = "虚拟机网络",
                                subtitle = "配置已保存，待 Phase 6 完整系统启动后生效",
                                checked = config.networkEnabled,
                                onCheckedChange = { onUpdateConfig(config.copy(networkEnabled = it)) }
                            )
                            MiuixDivider()
                            FlcSwitchRow(
                                title = "宿主与虚拟机共享剪贴板",
                                checked = config.sharedClipboard,
                                onCheckedChange = { onUpdateConfig(config.copy(sharedClipboard = it)) }
                            )
                            MiuixDivider()
                            FlcListRow(
                                title = "HTTP / SOCKS 代理配置",
                                subtitle = if (config.proxyEnabled && config.proxyHost.isNotBlank()) "${config.proxyHost}:${config.proxyPort}（冷启动生效）" else "未启用",
                                trailingText = if (config.proxyEnabled) "已开" else "关闭",
                                onClick = { showProxyDialog = true }
                            )
                            MiuixDivider()
                            FlcListRow(
                                title = "端口映射规则",
                                subtitle = "校验宿主端口 1024..65535，冷启动写入 guest_net_prefs.json",
                                trailingText = "${config.portMappings.size} 条 / 添加",
                                onClick = { showAddPortDialog = true }
                            )
                            config.portMappings.forEach { rule ->
                                MiuixDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${rule.protocol} ${rule.hostPort} → ${rule.guestPort}",
                                            color = c.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = if (rule.allowLan) "允许局域网访问" else "仅本机回环",
                                            color = c.textSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { en ->
                                            val updated = config.portMappings.map { if (it.id == rule.id) it.copy(enabled = en) else it }
                                            onUpdateConfig(config.copy(portMappings = updated))
                                        },
                                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.accent)
                                    )
                                    IconButton(onClick = {
                                        val updated = config.portMappings.filterNot { it.id == rule.id }
                                        onUpdateConfig(config.copy(portMappings = updated))
                                    }) {
                                        Icon(Icons.Filled.Delete, contentDescription = "删除规则", tint = c.danger, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }

                        FlcSectionHeader(title = "硬件设备映射")
                        FlcCard {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    MiuixPill("电池:${deviceMapping.batteryMode.label}", c.accent, c.accentSoft)
                                    MiuixPill("Wi-Fi:${deviceMapping.wifiMode.label}", c.accent, c.accentSoft)
                                    MiuixPill("蜂窝:${deviceMapping.cellularMode.label}", c.accent, c.accentSoft)
                                    MiuixPill("蓝牙:${deviceMapping.bluetoothMode.label}", c.textSecondary, c.cardSubtle)
                                    MiuixPill("定位:${deviceMapping.locationMode.label}", c.accent, c.accentSoft)
                                    MiuixPill("相机:${deviceMapping.cameraMode.label}", c.textSecondary, c.cardSubtle)
                                }
                                Text(
                                    text = "配置已保存至 device_mapping.json，待 Phase 6 完整系统 HAL 启动后自动生效。",
                                    color = c.textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            MiuixDivider()
                            FlcListRow(
                                title = "编辑全部设备映射",
                                subtitle = "电池 / Wi-Fi / 蜂窝 / 蓝牙 / GNSS / 相机 / 麦 / 传感器 / 振动",
                                onClick = onOpenDeviceMapping
                            )
                        }

                        FlcSectionHeader(title = "系统策略与省电")
                        FlcCard {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("SELinux 策略偏好（冷启动生效）", color = c.textSecondary, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("permissive" to "Permissive", "enforcing" to "Enforcing").forEach { (k, lbl) ->
                                        ChoiceChipPill(
                                            text = lbl,
                                            selected = config.selinuxMode == k,
                                            onClick = { onUpdateConfig(config.copy(selinuxMode = k)) }
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("后台空闲冻结计时", color = c.textPrimary, fontSize = 13.sp)
                                    Text("${config.bgFreezeTimeoutSec}s", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Slider(
                                    value = config.bgFreezeTimeoutSec.toFloat(),
                                    onValueChange = { onUpdateConfig(config.copy(bgFreezeTimeoutSec = it.toInt())) },
                                    onValueChangeFinished = { onSyncBgFreezeSec(config.bgFreezeTimeoutSec) },
                                    valueRange = 5f..300f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = c.accent,
                                        activeTrackColor = c.accent,
                                        inactiveTrackColor = c.cardSubtle
                                    )
                                )
                            }
                            MiuixDivider()
                            FlcSwitchRow(
                                title = "打开应用自动启动引擎",
                                checked = config.autoStartOnOpen,
                                onCheckedChange = { onUpdateConfig(config.copy(autoStartOnOpen = it)) }
                            )
                        }
                    }

                    else -> {
                        // 快照页
                        FlcSectionHeader(title = "回滚快照保留策略")
                        FlcCard {
                            FlcListRow("连续冷启成功计数", trailingText = "${snap.coldBootOkCount} 次（清理阈值 3 次）", showArrow = false)
                            MiuixDivider()
                            FlcListRow("默认保留期", trailingText = "7 天（置顶永不自动清理）", showArrow = false)
                            MiuixDivider()
                            FlcListRow(
                                title = "立即执行过期快照清理",
                                subtitle = "仅清理未置顶且满足 7 天 + 3 次成功冷启条件的旧备份",
                                trailingText = "执行",
                                onClick = onPruneBackups
                            )
                        }

                        FlcSectionHeader(title = "事务回滚备份", trailing = "${snap.backups.size} 份")
                        if (snap.backups.isEmpty()) {
                            FlcCard {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text("暂无回滚快照", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = "安装模块或应用声明式补丁时，事务系统会自动保存一份回滚快照供变砖恢复使用。",
                                        color = c.textSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        } else {
                            val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
                            FlcCard {
                                snap.backups.forEachIndexed { idx, bk ->
                                    if (idx > 0) MiuixDivider()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(bk.snapshotId, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${bk.kind} · 事务 ${bk.txnId}", color = c.textSecondary, fontSize = 11.sp)
                                            Text(fmt.format(Date(bk.createdAtMs)), color = c.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                        }
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("置顶", color = c.textSecondary, fontSize = 10.sp)
                                            Switch(
                                                checked = bk.pinnedByUser,
                                                onCheckedChange = { pin -> onPinBackup(bk.snapshotId, pin) },
                                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.accent)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        FlcCard(containerColor = c.cardSubtle) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("实时内存挂起快照说明", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "运行态内存休眠与秒级恢复快照需要完整系统桌面进程模型就绪，将在 Phase 6 后接入。",
                                    color = c.textSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }

    if (showRenameDialog) {
        var nameInput by remember { mutableStateOf(config.instanceName) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = c.card,
            title = { Text("重命名实例", color = c.textPrimary) },
            text = {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it.take(32) },
                    label = { Text("实例显示名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = nameInput.trim()
                    if (clean.isNotEmpty()) {
                        onUpdateConfig(config.copy(instanceName = clean))
                    }
                    showRenameDialog = false
                }) { Text("保存", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("取消", color = c.textSecondary) }
            }
        )
    }

    if (showCustomResDialog) {
        var wText by remember { mutableStateOf(config.customWidth.toString()) }
        var hText by remember { mutableStateOf(config.customHeight.toString()) }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showCustomResDialog = false },
            containerColor = c.card,
            title = { Text("自定义分辨率", color = c.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = wText, onValueChange = { wText = it }, label = { Text("宽度 (480..2160)") }, singleLine = true)
                    OutlinedTextField(value = hText, onValueChange = { hText = it }, label = { Text("高度 (640..3840)") }, singleLine = true)
                    if (err != null) Text(err!!, color = c.danger, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val w = wText.toIntOrNull()
                    val h = hText.toIntOrNull()
                    if (w == null || h == null || w !in 480..2160 || h !in 640..3840) {
                        err = "请输入有效宽高范围"
                    } else {
                        onUpdateConfig(config.copy(resolutionPreset = "CUSTOM", customWidth = w, customHeight = h))
                        showCustomResDialog = false
                    }
                }) { Text("保存", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { showCustomResDialog = false }) { Text("取消", color = c.textSecondary) }
            }
        )
    }

    if (showProxyDialog) {
        ProxyConfigDialog(
            enabledInit = config.proxyEnabled,
            hostInit = config.proxyHost,
            portInit = config.proxyPort,
            onDismiss = { showProxyDialog = false },
            onSave = { en, host, port ->
                onUpdateConfig(config.copy(proxyEnabled = en, proxyHost = host, proxyPort = port))
                showProxyDialog = false
            }
        )
    }

    if (showAddPortDialog) {
        AddPortMappingDialog(
            existing = config.portMappings,
            onDismiss = { showAddPortDialog = false },
            onAdd = { rule ->
                onUpdateConfig(config.copy(portMappings = config.portMappings + rule))
                showAddPortDialog = false
            }
        )
    }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            containerColor = c.card,
            title = { Text("确认清理安全缓存", color = c.textPrimary) },
            text = { Text("仅删除诊断导出包与导入暂存文件，绝不会修改 rootfs、模块与任何用户配置。", color = c.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    onClearSafeCache()
                    showClearCacheConfirm = false
                }) { Text("确认清理", color = c.danger) }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) { Text("取消", color = c.textSecondary) }
            }
        )
    }
}

/** 复用型圆角选择标签 */
@Composable
fun ChoiceChipPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val c = LocalFlcColors.current
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = if (selected) c.accent else c.cardSubtle,
        border = BorderStroke(0.6.dp, if (selected) c.accent else c.divider)
    ) {
        Text(
            text = text,
            color = if (selected) Color.White else c.textPrimary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

/** 代理配置校验弹窗（供详情页与全局设置页共用） */
@Composable
fun ProxyConfigDialog(
    enabledInit: Boolean,
    hostInit: String,
    portInit: Int,
    onDismiss: () -> Unit,
    onSave: (Boolean, String, Int) -> Unit
) {
    val c = LocalFlcColors.current
    var enabled by remember { mutableStateOf(enabledInit) }
    var host by remember { mutableStateOf(hostInit) }
    var portText by remember { mutableStateOf(portInit.toString()) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = { Text("HTTP / SOCKS 代理设置", color = c.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlcSwitchRow(title = "启用代理", checked = enabled, onCheckedChange = { enabled = it })
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("主机名或 IP") },
                    supportingText = { Text("例如 127.0.0.1，不含协议前缀") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it },
                    label = { Text("端口 (1..65535)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (err != null) Text(err!!, color = c.danger, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val p = portText.toIntOrNull() ?: -1
                if (enabled) {
                    val v = FlcVmConfigStore.validateProxy(host, p)
                    if (v != null) {
                        err = v
                        return@TextButton
                    }
                }
                onSave(enabled, host.trim(), if (p in 1..65535) p else 7890)
            }) { Text("保存", color = c.accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = c.textSecondary) }
        }
    )
}

/** 新增端口映射规则弹窗（供详情页与全局设置页共用） */
@Composable
fun AddPortMappingDialog(
    existing: List<FlcVmConfigStore.PortMappingRule>,
    onDismiss: () -> Unit,
    onAdd: (FlcVmConfigStore.PortMappingRule) -> Unit
) {
    val c = LocalFlcColors.current
    var proto by remember { mutableStateOf("TCP") }
    var hostPortText by remember { mutableStateOf("8080") }
    var guestPortText by remember { mutableStateOf("8080") }
    var allowLan by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var seq by remember { mutableIntStateOf(existing.size + 1) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp))
                Text("新增端口映射", color = c.textPrimary)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChipPill("TCP", selected = proto == "TCP", onClick = { proto = "TCP" })
                    ChoiceChipPill("UDP", selected = proto == "UDP", onClick = { proto = "UDP" })
                }
                OutlinedTextField(value = hostPortText, onValueChange = { hostPortText = it }, label = { Text("宿主端口 (1024..65535)") }, singleLine = true)
                OutlinedTextField(value = guestPortText, onValueChange = { guestPortText = it }, label = { Text("虚拟机端口 (1..65535)") }, singleLine = true)
                FlcSwitchRow(title = "允许局域网访问", checked = allowLan, onCheckedChange = { allowLan = it })
                if (err != null) Text(err!!, color = c.danger, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val hp = hostPortText.toIntOrNull() ?: -1
                val gp = guestPortText.toIntOrNull() ?: -1
                val rule = FlcVmConfigStore.PortMappingRule(
                    id = "pm_${System.currentTimeMillis()}_$seq",
                    protocol = proto,
                    hostPort = hp,
                    guestPort = gp,
                    allowLan = allowLan,
                    enabled = true
                )
                seq++
                val v = FlcVmConfigStore.validatePortRule(rule, existing)
                if (v != null) {
                    err = v
                } else {
                    onAdd(rule)
                }
            }) { Text("添加", color = c.accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = c.textSecondary) }
        }
    )
}

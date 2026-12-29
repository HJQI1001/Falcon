package dev.falcon.vm.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.falcon.vm.BuildConfig
import dev.falcon.vm.FlcGuestSurfaceView.TopEdgeConflictPolicy
import dev.falcon.vm.FlcPpkDetector

/**
 * FlcGlobalSettingsScreen —— 全局设置中心（外观与主色、默认 120Hz 显示与交互、网络与设备映射、
 * 宿主权限、日志查看器、诊断合规与关于），并导出可复用的 DeviceMappingEditorDialog 与 LogViewerDialog。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlcGlobalSettingsScreen(
    snap: FlcVmRuntimeSnapshot,
    config: FlcVmConfigStore.VmConfig,
    deviceMapping: FlcVmConfigStore.DeviceMappingConfig,
    colorMode: FlcColorMode,
    keyColor: FlcKeyColor,
    topEdgePolicy: TopEdgeConflictPolicy,
    backMode: FlcUiPreferences.BackMode,
    imeMode: FlcUiPreferences.ImeMode,
    onChangeColorMode: (FlcColorMode) -> Unit,
    onChangeKeyColor: (FlcKeyColor) -> Unit,
    onUpdateConfig: (FlcVmConfigStore.VmConfig) -> Unit,
    onChangeRefreshHz: (Int) -> Unit,
    onChangeTopEdgePolicy: (TopEdgeConflictPolicy) -> Unit,
    onChangeBackMode: (FlcUiPreferences.BackMode) -> Unit,
    onChangeImeMode: (FlcUiPreferences.ImeMode) -> Unit,
    onOpenDeviceMapping: () -> Unit,
    onOpenLogs: () -> Unit,
    onExportDiagBundle: () -> Unit,
    onClearSafeCache: () -> Unit,
    onResetConfig: () -> Unit,
    onSyncBgFreezeSec: (Int) -> Unit
) {
    val c = LocalFlcColors.current
    val ctx = LocalContext.current
    var showProxyDialog by remember { mutableStateOf(false) }
    var showAddPortDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    val activeHz = if (snap.clampedHz > 0) snap.clampedHz else config.refreshHz

    MiuixFullscreenCanvas {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp)) {
                Text("设置", color = c.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("全局默认配置 · 全部实时本地持久化", color = c.textSecondary, fontSize = 12.sp)
            }

            // 外观与主题色板
            FlcSectionHeader(title = "外观与主题")
            FlcCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("明暗模式", color = c.textSecondary, fontSize = 12.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FlcColorMode.entries.forEach { mode ->
                            ChoiceChipPill(
                                text = mode.label,
                                selected = colorMode == mode,
                                onClick = { onChangeColorMode(mode) }
                            )
                        }
                    }
                    MiuixDivider(modifier = Modifier.padding(horizontal = 0.dp))
                    Text("全局主强调色", color = c.textSecondary, fontSize = 12.sp)
                    // 均分 4×2 网格，避免 6+2 孤行失衡
                    val swatchRows = FlcKeyColor.entries.chunked(4)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        swatchRows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                rowItems.forEach { kc ->
                                    val selected = keyColor == kc
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(kc.color)
                                            .then(
                                                if (selected) Modifier.border(2.5.dp, c.textPrimary, CircleShape)
                                                else Modifier.border(1.dp, c.divider, CircleShape)
                                            )
                                            .clickable { onChangeKeyColor(kc) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (selected) {
                                            Icon(Icons.Filled.Check, contentDescription = kc.label, tint = Color.White, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 全局默认显示与交互
            FlcSectionHeader(title = "全局默认显示与交互", trailing = "当前 ${activeHz}Hz")
            FlcCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("默认刷新率（出厂默认 120Hz）", color = c.textSecondary, fontSize = 12.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(30, 60, 90, 120, 144, 185).forEach { hz ->
                            val label = if (hz > snap.maxSupportedHz) "${hz}→${snap.maxSupportedHz}" else "${hz}Hz"
                            ChoiceChipPill(
                                text = label,
                                selected = activeHz == hz,
                                onClick = {
                                    onChangeRefreshHz(hz)
                                    onUpdateConfig(config.copy(refreshHz = hz))
                                }
                            )
                        }
                    }
                    Text("默认顶边防冲突模式", color = c.textSecondary, fontSize = 12.sp)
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
                    Text("默认返回键归属与输入法", color = c.textSecondary, fontSize = 12.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FlcUiPreferences.BackMode.entries.forEach { bm ->
                            ChoiceChipPill(bm.label, selected = backMode == bm, onClick = { onChangeBackMode(bm) })
                        }
                        FlcUiPreferences.ImeMode.entries.forEach { im ->
                            ChoiceChipPill(im.shortLabel, selected = imeMode == im, onClick = { onChangeImeMode(im) })
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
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
                }
                MiuixDivider()
                FlcSwitchRow(
                    title = "默认启用全屏悬浮球",
                    checked = config.floatingBallEnabled,
                    onCheckedChange = { onUpdateConfig(config.copy(floatingBallEnabled = it)) }
                )
                MiuixDivider()
                FlcSwitchRow(
                    title = "底部手势避让优化",
                    checked = config.bottomGestureOptimize,
                    onCheckedChange = { onUpdateConfig(config.copy(bottomGestureOptimize = it)) }
                )
                MiuixDivider()
                FlcSwitchRow(
                    title = "保持屏幕常亮",
                    checked = config.keepScreenOn,
                    onCheckedChange = { onUpdateConfig(config.copy(keepScreenOn = it)) }
                )
            }

            // 全局默认网络与设备映射
            FlcSectionHeader(title = "网络与全局硬件映射")
            FlcCard {
                FlcSwitchRow(
                    title = "默认启用虚拟网络",
                    subtitle = "配置已保存，待 Phase 6 完整系统启动后生效",
                    checked = config.networkEnabled,
                    onCheckedChange = { onUpdateConfig(config.copy(networkEnabled = it)) }
                )
                MiuixDivider()
                FlcSwitchRow(
                    title = "默认共享剪贴板",
                    checked = config.sharedClipboard,
                    onCheckedChange = { onUpdateConfig(config.copy(sharedClipboard = it)) }
                )
                MiuixDivider()
                FlcListRow(
                    title = "全局 HTTP / SOCKS 代理",
                    subtitle = if (config.proxyEnabled && config.proxyHost.isNotBlank()) "${config.proxyHost}:${config.proxyPort}" else "未启用",
                    onClick = { showProxyDialog = true }
                )
                MiuixDivider()
                FlcListRow(
                    title = "全局端口映射规则",
                    trailingText = "${config.portMappings.size} 条",
                    onClick = { showAddPortDialog = true }
                )
                MiuixDivider()
                FlcListRow(
                    title = "全局设备映射（9 项传感器与外设）",
                    subtitle = "电池:${deviceMapping.batteryMode.label} · Wi-Fi:${deviceMapping.wifiMode.label} · 定位:${deviceMapping.locationMode.label}",
                    onClick = onOpenDeviceMapping
                )
                MiuixDivider()
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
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
            }

            // 宿主状态与日志
            FlcSectionHeader(title = "宿主权限、环境与日志")
            FlcCard {
                FlcListRow(
                    title = "PPK 幻影进程限制状态",
                    subtitle = if (snap.ppkState == FlcPpkDetector.NOT_LIFTED) "点击复制 ADB 解除命令" else "当前来源：${snap.ppkSource.ifEmpty { "-" }}",
                    trailingText = snap.ppkState,
                    onClick = {
                        val cmd = "adb shell device_config put activity_manager max_phantom_processes 2147483647"
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("ppk_cmd", cmd))
                        Toast.makeText(ctx, "已复制 ADB 命令", Toast.LENGTH_SHORT).show()
                    }
                )
                MiuixDivider()
                FlcListRow("宿主架构与页大小", trailingText = "${snap.guestArch} · ${snap.hostPageSize}B", showArrow = false)
                MiuixDivider()
                FlcListRow("内存档位", trailingText = "${snap.memTierLabel} (${snap.memTotalMb} MiB)", showArrow = false)
                MiuixDivider()
                FlcListRow("打开实时日志查看器", subtitle = "guest.log / 崩溃记录 / 恢复日志 / 节拍与 GPU JSON", onClick = onOpenLogs)
            }

            // 诊断与安全维护
            FlcSectionHeader(title = "诊断与安全维护")
            FlcCard {
                FlcListRow("导出脱敏诊断包", subtitle = "fail-closed 残留敏感串扫描保护", trailingText = "${snap.diagBundleCount} 份", onClick = onExportDiagBundle)
                MiuixDivider()
                FlcListRow("清理安全缓存", subtitle = "当前 ${FlcVmStorageTools.formatBytes(snap.storageBreakdown.cacheBytes)}", onClick = onClearSafeCache)
                MiuixDivider()
                FlcListRow("恢复默认全局配置", subtitle = "重置显示、代理与悬浮球设置（不删 rootfs）", trailingText = "重置", onClick = { showResetConfirm = true })
            }

            // 关于信息
            FlcSectionHeader(title = "关于 Falcon")
            FlcCard {
                FlcListRow("构建提交 SHA", trailingText = BuildConfig.GIT_COMMIT_SHA, showArrow = false)
                MiuixDivider()
                FlcListRow("开源许可协议", subtitle = "核心引擎 GPLv3 · 社区规则 MIT，详见 LICENSE 与 NOTICE", trailingText = "GPLv3", showArrow = false)
                MiuixDivider()
                FlcListRow("数据与隐私边界", subtitle = "纯本地离线可控，零远程账号、零广告、零商业服务后台", trailingText = "纯本地", showArrow = false)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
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

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = c.card,
            title = { Text("恢复默认配置", color = c.textPrimary) },
            text = { Text("将把刷新率恢复至 120Hz 并清空自定义代理和端口映射，不会删除 rootfs、模块或 KSU 策略。", color = c.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    onResetConfig()
                    showResetConfirm = false
                }) { Text("确认重置", color = c.danger) }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消", color = c.textSecondary) }
            }
        )
    }
}

/** 完整 9 项设备映射编辑弹窗（含严格输入范围校验） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceMappingEditorDialog(
    initial: FlcVmConfigStore.DeviceMappingConfig,
    onDismiss: () -> Unit,
    onSave: (FlcVmConfigStore.DeviceMappingConfig) -> String?
) {
    val c = LocalFlcColors.current
    var st by remember { mutableStateOf(initial) }
    var err by remember { mutableStateOf<String?>(null) }

    var batLvl by remember { mutableStateOf(initial.batteryLevel.toString()) }
    var batTemp by remember { mutableStateOf(initial.batteryTempC.toString()) }
    var wifiFreq by remember { mutableStateOf(initial.wifiFreqMhz.toString()) }
    var wifiRssi by remember { mutableStateOf(initial.wifiRssi.toString()) }
    var cellDbm by remember { mutableStateOf(initial.cellDbm.toString()) }
    var latText by remember { mutableStateOf(initial.gpsLat.toString()) }
    var lonText by remember { mutableStateOf(initial.gpsLon.toString()) }
    var accText by remember { mutableStateOf(initial.gpsAccM.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = {
            Column {
                Text("硬件与外设映射", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("保存至 device_mapping.json，待 Phase 6 HAL 接管", color = c.textSecondary, fontSize = 11.sp)
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "↕ 上下滑动配置全部 9 项外设",
                    color = c.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.divider))
                Box(modifier = Modifier.fillMaxWidth().height(340.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 8.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                MappingModeSelector("电池", st.batteryMode) { st = st.copy(batteryMode = it) }
                if (st.batteryMode == FlcVmConfigStore.MappingMode.VIRTUAL) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = batLvl, onValueChange = { batLvl = it }, label = { Text("电量%") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = batTemp, onValueChange = { batTemp = it }, label = { Text("温度°C") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    FlcSwitchRow("模拟充电状态", checked = st.batteryCharging, onCheckedChange = { st = st.copy(batteryCharging = it) })
                }

                MiuixDivider(modifier = Modifier.padding(horizontal = 0.dp))
                MappingModeSelector("Wi-Fi", st.wifiMode) { st = st.copy(wifiMode = it) }
                if (st.wifiMode == FlcVmConfigStore.MappingMode.VIRTUAL) {
                    OutlinedTextField(value = st.wifiSsid, onValueChange = { st = st.copy(wifiSsid = it.take(32)) }, label = { Text("SSID") }, singleLine = true)
                    OutlinedTextField(value = st.wifiBssid, onValueChange = { st = st.copy(wifiBssid = it) }, label = { Text("BSSID") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = wifiFreq, onValueChange = { wifiFreq = it }, label = { Text("频率MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = wifiRssi, onValueChange = { wifiRssi = it }, label = { Text("RSSI") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                }

                MiuixDivider(modifier = Modifier.padding(horizontal = 0.dp))
                MappingModeSelector("蜂窝网络", st.cellularMode) { st = st.copy(cellularMode = it) }
                if (st.cellularMode == FlcVmConfigStore.MappingMode.VIRTUAL) {
                    OutlinedTextField(value = st.cellOperator, onValueChange = { st = st.copy(cellOperator = it.take(24)) }, label = { Text("运营商") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = st.cellMcc, onValueChange = { st = st.copy(cellMcc = it.take(3)) }, label = { Text("MCC") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = st.cellMnc, onValueChange = { st = st.copy(cellMnc = it.take(3)) }, label = { Text("MNC") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = cellDbm, onValueChange = { cellDbm = it }, label = { Text("dBm") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("5G_NR", "LTE", "WCDMA").forEach { rat ->
                            ChoiceChipPill(rat, selected = st.cellRat == rat, onClick = { st = st.copy(cellRat = rat) })
                        }
                    }
                }

                MiuixDivider(modifier = Modifier.padding(horizontal = 0.dp))
                MappingModeSelector("蓝牙", st.bluetoothMode) { st = st.copy(bluetoothMode = it) }
                if (st.bluetoothMode == FlcVmConfigStore.MappingMode.VIRTUAL) {
                    OutlinedTextField(value = st.btName, onValueChange = { st = st.copy(btName = it.take(32)) }, label = { Text("蓝牙名称") }, singleLine = true)
                    OutlinedTextField(value = st.btMac, onValueChange = { st = st.copy(btMac = it) }, label = { Text("蓝牙 MAC") }, singleLine = true)
                }

                MiuixDivider(modifier = Modifier.padding(horizontal = 0.dp))
                MappingModeSelector("定位 GNSS", st.locationMode) { st = st.copy(locationMode = it) }
                if (st.locationMode == FlcVmConfigStore.MappingMode.VIRTUAL) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = latText, onValueChange = { latText = it }, label = { Text("纬度") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = lonText, onValueChange = { lonText = it }, label = { Text("经度") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = accText, onValueChange = { accText = it }, label = { Text("定位精度 (米)") }, singleLine = true)
                }

                MiuixDivider(modifier = Modifier.padding(horizontal = 0.dp))
                MappingModeSelector("相机", st.cameraMode) { st = st.copy(cameraMode = it) }
                MappingModeSelector("麦克风", st.microphoneMode) { st = st.copy(microphoneMode = it) }
                MappingModeSelector("传感器", st.sensorsMode) { st = st.copy(sensorsMode = it) }
                MappingModeSelector("振动器", st.vibratorMode) { st = st.copy(vibratorMode = it) }

                if (err != null) {
                    Text(err!!, color = c.danger, fontSize = 12.sp)
                }
                    }
                    // 底部渐变遮罩提示可继续向下滑动，避免输入框边框被硬切
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, c.card)))
                    )
                }
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.divider))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val candidate = st.copy(
                    batteryLevel = batLvl.toIntOrNull() ?: -1,
                    batteryTempC = batTemp.toIntOrNull() ?: -1,
                    wifiFreqMhz = wifiFreq.toIntOrNull() ?: -1,
                    wifiRssi = wifiRssi.toIntOrNull() ?: 0,
                    cellDbm = cellDbm.toIntOrNull() ?: 0,
                    gpsLat = latText.toDoubleOrNull() ?: 999.0,
                    gpsLon = lonText.toDoubleOrNull() ?: 999.0,
                    gpsAccM = accText.toDoubleOrNull() ?: -1.0
                )
                val saveErr = onSave(candidate)
                if (saveErr != null) {
                    err = saveErr
                } else {
                    onDismiss()
                }
            }) { Text("校验并保存", color = c.accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = c.textSecondary) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MappingModeSelector(
    label: String,
    current: FlcVmConfigStore.MappingMode,
    onSelect: (FlcVmConfigStore.MappingMode) -> Unit
) {
    val c = LocalFlcColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FlcVmConfigStore.MappingMode.entries.forEach { mode ->
                ChoiceChipPill(mode.label, selected = current == mode, onClick = { onSelect(mode) })
            }
        }
    }
}

/** 实时日志查看器弹窗（支持多日志源切换与一键复制） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogViewerDialog(
    onDismiss: () -> Unit
) {
    val c = LocalFlcColors.current
    val ctx = LocalContext.current
    var source by remember { mutableStateOf("guest") }
    val content = remember(source) { FlcVmStorageTools.readLogLines(ctx, source) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = { Text("实时日志查看器", color = c.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "guest" to "guest.log",
                        "crash" to "崩溃",
                        "recovery" to "恢复",
                        "pace" to "节拍JSON",
                        "gpu" to "GPUJSON"
                    ).forEach { (k, lbl) ->
                        ChoiceChipPill(lbl, selected = source == k, onClick = { source = k })
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF0A0D12),
                    border = BorderStroke(0.6.dp, c.divider),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                ) {
                    Text(
                        text = content,
                        color = Color(0xFFD1D5DB),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("flc_log", content))
                Toast.makeText(ctx, "已复制当前日志", Toast.LENGTH_SHORT).show()
            }) { Text("复制", color = c.accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = c.textSecondary) }
        }
    )
}

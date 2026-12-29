package dev.falcon.vm

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.falcon.vm.bridge.FlcGuestBridgeController
import dev.falcon.vm.clone.FlcHostSystemCloner
import dev.falcon.vm.diag.FlcCrashReportBundle
import dev.falcon.vm.fusion.FlcFusionAppActivity
import dev.falcon.vm.fusion.FlcFusionSessionStore
import dev.falcon.vm.fusion.FlcFusionShortcutManager
import dev.falcon.vm.ksu.FlcKsuRepository
import dev.falcon.vm.ksu.FlcModuleInstaller
import dev.falcon.vm.ui.DeviceMappingEditorDialog
import dev.falcon.vm.ui.FlcFusionScreen
import dev.falcon.vm.ui.FlcGlobalSettingsScreen
import dev.falcon.vm.ui.FlcGuestDisplayActivity
import dev.falcon.vm.ui.FlcColorMode
import dev.falcon.vm.ui.FlcKeyColor
import dev.falcon.vm.ui.FlcMiuixTheme
import dev.falcon.vm.ui.LocalFlcColors
import dev.falcon.vm.ui.LogViewerDialog
import dev.falcon.vm.ui.FlcSuperuserScreen
import dev.falcon.vm.ui.FlcUiPreferences
import dev.falcon.vm.ui.FlcVmConfigStore
import dev.falcon.vm.ui.FlcVmDetailScreen
import dev.falcon.vm.ui.FlcVmLibraryScreen
import dev.falcon.vm.ui.FlcVmRuntimeSnapshot
import dev.falcon.vm.ui.FlcVmSnapshotReader
import dev.falcon.vm.ui.FlcVmStorageTools
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FlcMainActivity —— Falcon Miuix 风格宿主主界面。
 * 底部 4 页签：虚拟机 / 超级用户 / 融合 / 设置；并承载实例详情 4 子页签与全局工具弹窗。
 * 完整保留 autostart、GPU/后端调试开关、快捷方式/通知唤醒与三 Activity 前后台租约契约。
 */
class FlcMainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_DEBUG_TAB = "pc.ui.tab"
        const val EXTRA_DEBUG_DETAIL = "pc.ui.detail"
        const val EXTRA_DEBUG_SUBTAB = "pc.ui.subtab"
        const val EXTRA_DEBUG_THEME = "pc.ui.theme"
        const val EXTRA_DEBUG_DIALOG = "pc.ui.dialog"
        private val startedCount = java.util.concurrent.atomic.AtomicInteger(0)

        /** 进程内主界面是否处于可见前台状态 */
        fun hasStartedMainUi(): Boolean = startedCount.get() > 0
    }

    private lateinit var surfaceView: FlcGuestSurfaceView
    private val ui = Handler(Looper.getMainLooper())
    private val rootfsWorker = Executors.newSingleThreadExecutor()
    private val rootfsBusy = AtomicBoolean(false)

    private var snapState by mutableStateOf(FlcVmRuntimeSnapshot())
    private var vmConfig by mutableStateOf(FlcVmConfigStore.VmConfig())
    private var deviceMapping by mutableStateOf(FlcVmConfigStore.DeviceMappingConfig())
    private var selectedTab by mutableIntStateOf(0)
    private var showDetailScreen by mutableStateOf(false)
    private var selectedDetailSubTab by mutableIntStateOf(0)
    private var superuserSubTab by mutableIntStateOf(0)
    private var terminalLog by mutableStateOf("Falcon Guest 终端\n")
    private var colorMode by mutableStateOf(FlcColorMode.SYSTEM)
    private var keyColor by mutableStateOf(FlcKeyColor.BLUE)
    private var topEdgePolicy by mutableStateOf(FlcGuestSurfaceView.TopEdgeConflictPolicy.SPLIT_LEFT_HOST_RIGHT_GUEST)
    private var defaultBackMode by mutableStateOf(FlcUiPreferences.BackMode.GUEST)
    private var imeMode by mutableStateOf(FlcUiPreferences.ImeMode.HOST_BRIDGE)
    private var showDeviceMappingDialog by mutableStateOf(false)
    private var showLogDialog by mutableStateOf(false)
    private var lastRomInspect by mutableStateOf<FlcVmStorageTools.RomInspectResult?>(null)
    private var lastBundleResult by mutableStateOf<FlcCrashReportBundle.BundleResult?>(null)
    private var cachedRootfsText = "rootfs: checking..."
    private var cachedStorage: FlcVmStorageTools.StorageBreakdown? = null
    private var lastPpk: FlcPpkDetector.Result? = null
    private var pollTick = 0

    // 通过系统文件选择器安全导入 ROM / 模块 ZIP / 待扫描 APK
    private val romDocPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) inspectRomUri(uri)
    }
    private val modZipPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) installModuleUri(uri)
    }
    private val apkDocPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scanPhoneInjApkUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        colorMode = FlcUiPreferences.getColorMode(this)
        keyColor = FlcUiPreferences.getKeyColor(this)
        topEdgePolicy = FlcUiPreferences.getTopEdgePolicy(this)
        defaultBackMode = FlcUiPreferences.getDefaultBackMode(this)
        imeMode = FlcUiPreferences.getImeMode(this)
        vmConfig = FlcVmConfigStore.loadConfig(this)
        deviceMapping = FlcVmConfigStore.loadDeviceMapping(this)

        if (vmConfig.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        surfaceView = FlcGuestSurfaceView(this).apply {
            topEdgePolicy = this@FlcMainActivity.topEdgePolicy
            setTargetPaceHz(vmConfig.refreshHz)
        }

        applyPaceExtra(intent)
        applyDebugUiExtras(intent)
        if (!handleShortcutIntent(intent) && !handleBridgeWakeIntent(intent)) {
            FlcQaActionHook.handleIntent(applicationContext, intent, rootfsWorker, this)
        }
        FlcPpkDetector.addListener(ppkListener)
        refreshBanner(forceVerifyRootfs = true)

        setContent {
            FlcMiuixTheme(colorMode = colorMode, keyColor = keyColor) {
                val c = LocalFlcColors.current
                LaunchedEffect(Unit) {
                    while (true) {
                        pollTick++
                        pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = (pollTick % 6 == 1))
                        delay(1500L)
                    }
                }
                Scaffold(
                    containerColor = c.canvas,
                    bottomBar = {
                        if (!showDetailScreen) {
                            NavigationBar(
                                containerColor = c.card,
                                tonalElevation = 0.dp
                            ) {
                                val navItems = listOf(
                                    Triple("虚拟机", Icons.Filled.Home, 0),
                                    Triple("超级用户", Icons.Filled.Lock, 1),
                                    Triple("融合", Icons.AutoMirrored.Filled.List, 2),
                                    Triple("设置", Icons.Filled.Settings, 3)
                                )
                                navItems.forEach { (title, icon, idx) ->
                                    NavigationBarItem(
                                        selected = selectedTab == idx,
                                        onClick = { selectedTab = idx },
                                        icon = { Icon(icon, contentDescription = title) },
                                        label = { Text(title, fontSize = 11.sp) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = c.accent,
                                            selectedTextColor = c.accent,
                                            indicatorColor = c.accentSoft,
                                            unselectedIconColor = c.textSecondary,
                                            unselectedTextColor = c.textSecondary
                                        )
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (showDetailScreen) {
                            FlcVmDetailScreen(
                                snap = snapState,
                                config = vmConfig,
                                deviceMapping = deviceMapping,
                                topEdgePolicy = topEdgePolicy,
                                backMode = defaultBackMode,
                                imeMode = imeMode,
                                selectedSubTab = selectedDetailSubTab,
                                lastBundleResult = lastBundleResult,
                                onSelectSubTab = { selectedDetailSubTab = it },
                                onBack = { showDetailScreen = false },
                                onUpdateConfig = { updateVmConfig(it) },
                                onChangeTopEdgePolicy = { changeTopEdge(it) },
                                onChangeBackMode = { changeBackMode(it) },
                                onChangeImeMode = { changeImeMode(it) },
                                onChangeRefreshHz = { changeRefreshHz(it) },
                                onStartGuest = { startGuest() },
                                onStopGuest = { stopGuestService() },
                                onColdReboot = { coldRebootGuest() },
                                onEnterFullscreen = { enterFullscreen() },
                                onRunLiveDemo = { hz -> runLiveDemoAndOpen(hz) },
                                onToggleSafeMode = { toggleSafeMode(it) },
                                onImportModuleZip = {
                                    modZipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                },
                                onReloadOverlay = { reloadOverlay() },
                                onPickPhoneInjApk = {
                                    apkDocPicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
                                },
                                onTogglePhoneInjEnabled = { en ->
                                    rootfsWorker.execute {
                                        val ok = FlcPhoneInjectionAnalyzer.setEnabled(this@FlcMainActivity, en)
                                        ui.post {
                                            Toast.makeText(this@FlcMainActivity, if (ok) "封存状态已更新" else "无可用封存计划", Toast.LENGTH_SHORT).show()
                                            pollRuntimeSnapshot(verifyRootfs = false)
                                        }
                                    }
                                },
                                onClearPhoneInj = {
                                    rootfsWorker.execute {
                                        FlcPhoneInjectionAnalyzer.clearPlan(this@FlcMainActivity)
                                        ui.post {
                                            Toast.makeText(this@FlcMainActivity, "已清空封存计划", Toast.LENGTH_SHORT).show()
                                            pollRuntimeSnapshot(verifyRootfs = false)
                                        }
                                    }
                                },
                                onImportRom = {
                                    romDocPicker.launch(arrayOf("*/*"))
                                },
                                onScanHostClone = { scanHostClone() },
                                onAssembleClone = {
                                    Toast.makeText(this@FlcMainActivity, "正在组装只读克隆闭包...", Toast.LENGTH_SHORT).show()
                                    rootfsWorker.execute {
                                        val r = FlcHostSystemCloner.assembleIfReady(this@FlcMainActivity)
                                        ui.post {
                                            Toast.makeText(this@FlcMainActivity, "${r.status}：${r.summary}", Toast.LENGTH_LONG).show()
                                            pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = true)
                                        }
                                    }
                                },
                                onClearClone = {
                                    rootfsWorker.execute {
                                        FlcHostSystemCloner.clear(this@FlcMainActivity)
                                        ui.post {
                                            Toast.makeText(this@FlcMainActivity, "已清理克隆报告", Toast.LENGTH_SHORT).show()
                                            pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = true)
                                        }
                                    }
                                },
                                onExportDiagBundle = { exportDiagBundle() },
                                onShareDiagBundle = { uri ->
                                    try {
                                        val si = FlcCrashReportBundle.buildShareIntent(this@FlcMainActivity, uri)
                                        startActivity(Intent.createChooser(si, "分享脱敏诊断包"))
                                    } catch (t: Throwable) {
                                        Toast.makeText(this@FlcMainActivity, "分享失败：${t.message}", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onClearSafeCache = { clearSafeCache() },
                                onPinBackup = { sid, pin ->
                                    rootfsWorker.execute {
                                        FlcRecoveryManager.setBackupPinned(this@FlcMainActivity, sid, pin)
                                        ui.post { pollRuntimeSnapshot(verifyRootfs = false) }
                                    }
                                },
                                onPruneBackups = {
                                    rootfsWorker.execute {
                                        val n = FlcRecoveryManager.pruneExpiredBackupsOnShutdown(this@FlcMainActivity)
                                        ui.post {
                                            Toast.makeText(this@FlcMainActivity, "已清理过期快照 $n 份", Toast.LENGTH_SHORT).show()
                                            pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = true)
                                        }
                                    }
                                },
                                onOpenDeviceMapping = { showDeviceMappingDialog = true },
                                onOpenLogs = { showLogDialog = true },
                                onOpenTerminal = {
                                    showDetailScreen = false
                                    selectedTab = 1
                                    superuserSubTab = 2
                                },
                                onSyncBgFreezeSec = { syncBgFreezeSec(it) }
                            )
                        } else {
                            when (selectedTab) {
                                0 -> FlcVmLibraryScreen(
                                    snap = snapState,
                                    config = vmConfig,
                                    surfaceView = surfaceView,
                                    onRefresh = { refreshBanner(forceVerifyRootfs = true) },
                                    onStartGuest = { startGuest() },
                                    onStopGuest = { stopGuestService() },
                                    onColdReboot = { coldRebootGuest() },
                                    onToggleSafeMode = { toggleSafeMode(it) },
                                    onEnterFullscreen = { enterFullscreen() },
                                    onRunLiveDemo = { hz -> runLiveDemoAndOpen(hz) },
                                    onOpenDetail = { sub ->
                                        selectedDetailSubTab = sub
                                        showDetailScreen = true
                                    },
                                    onImportRom = { romDocPicker.launch(arrayOf("*/*")) },
                                    onScanHostClone = { scanHostClone() },
                                    onJumpSuperuser = {
                                        selectedTab = 1
                                        superuserSubTab = 0
                                    },
                                    onOpenLogs = { showLogDialog = true }
                                )
                                1 -> FlcSuperuserScreen(
                                    snap = snapState,
                                    selectedSubTab = superuserSubTab,
                                    terminalLog = terminalLog,
                                    onSelectSubTab = { superuserSubTab = it },
                                    onSaveKsuPolicy = { policy ->
                                        rootfsWorker.execute {
                                            val r = FlcKsuRepository.saveAndSync(this@FlcMainActivity, policy)
                                            ui.post {
                                                Toast.makeText(this@FlcMainActivity, r.message, Toast.LENGTH_SHORT).show()
                                                pollRuntimeSnapshot(verifyRootfs = false)
                                            }
                                        }
                                    },
                                    onSyncKsuNow = {
                                        rootfsWorker.execute {
                                            val cur = FlcKsuRepository.load(this@FlcMainActivity)
                                            val r = FlcKsuRepository.saveAndSync(this@FlcMainActivity, cur)
                                            ui.post {
                                                Toast.makeText(this@FlcMainActivity, r.message, Toast.LENGTH_SHORT).show()
                                                pollRuntimeSnapshot(verifyRootfs = false)
                                            }
                                        }
                                    },
                                    onImportModuleZip = {
                                        modZipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                    },
                                    onToggleModule = { id, en ->
                                        rootfsWorker.execute {
                                            val ok = FlcModuleInstaller.setEnabled(this@FlcMainActivity, id, en)
                                            ui.post {
                                                Toast.makeText(this@FlcMainActivity, if (ok) "模块状态已更新" else "操作失败", Toast.LENGTH_SHORT).show()
                                                pollRuntimeSnapshot(verifyRootfs = false)
                                            }
                                        }
                                    },
                                    onUninstallModule = { id ->
                                        rootfsWorker.execute {
                                            val ok = FlcModuleInstaller.uninstall(this@FlcMainActivity, id)
                                            ui.post {
                                                Toast.makeText(this@FlcMainActivity, if (ok) "模块已卸载" else "卸载失败", Toast.LENGTH_SHORT).show()
                                                pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = true)
                                            }
                                        }
                                    },
                                    onReloadOverlay = { reloadOverlay() },
                                    onRunShell = { cmd -> runCmd(cmd, FlcCtlClient.CMD_SH_STDIN) },
                                    onRunStatus = { runCmd(null, FlcCtlClient.CMD_STATUS) },
                                    onRunLiveDemo = { hz -> runLiveDemoAndOpen(hz) },
                                    onClearLog = { terminalLog = "" }
                                )
                                2 -> FlcFusionScreen(
                                    snap = snapState,
                                    imeMode = imeMode,
                                    sharedClipboard = vmConfig.sharedClipboard,
                                    onCreateSession = { label, vuid, stealth ->
                                        rootfsWorker.execute {
                                            val flags = if (stealth) FlcFusionSessionStore.FLAG_STEALTH_BG else 0
                                            val res = FlcFusionSessionStore.create(this@FlcMainActivity, vuid, 0, flags, label)
                                            ui.post {
                                                Toast.makeText(
                                                    this@FlcMainActivity,
                                                    if (res.ok) "已创建融合会话" else "创建失败：${res.error}",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                pollRuntimeSnapshot(verifyRootfs = false)
                                            }
                                        }
                                    },
                                    onOpenSession = { sid ->
                                        startActivity(FlcFusionAppActivity.createLaunchIntent(this@FlcMainActivity, sid))
                                    },
                                    onToggleStealth = { sid, oldFlags, stealth ->
                                        rootfsWorker.execute {
                                            val nextFlags = if (stealth) {
                                                oldFlags or FlcFusionSessionStore.FLAG_STEALTH_BG
                                            } else {
                                                oldFlags and FlcFusionSessionStore.FLAG_STEALTH_BG.inv()
                                            }
                                            val s = FlcFusionSessionStore.getSession(this@FlcMainActivity, sid)
                                            val upd = FlcFusionSessionStore.update(this@FlcMainActivity, sid, flags = nextFlags)
                                            if (s != null && s.hostTaskId > 0) {
                                                FlcFusionAppActivity.applyExcludeFromRecentsForTask(this@FlcMainActivity, s.hostTaskId, stealth)
                                            }
                                            ui.post {
                                                Toast.makeText(
                                                    this@FlcMainActivity,
                                                    if (upd.ok) "隐身状态已更新" else "更新失败：${upd.error}",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                pollRuntimeSnapshot(verifyRootfs = false)
                                            }
                                        }
                                    },
                                    onPinShortcut = { sid ->
                                        rootfsWorker.execute {
                                            val s = FlcFusionSessionStore.getSession(this@FlcMainActivity, sid)
                                            if (s != null) {
                                                val r = FlcFusionShortcutManager.requestPinShortcut(this@FlcMainActivity, s)
                                                ui.post {
                                                    Toast.makeText(this@FlcMainActivity, "快捷方式状态：${r.status}", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    },
                                    onDestroySession = { sid ->
                                        rootfsWorker.execute {
                                            val r = FlcFusionSessionStore.destroy(this@FlcMainActivity, sid)
                                            ui.post {
                                                Toast.makeText(
                                                    this@FlcMainActivity,
                                                    if (r.ok) "已销毁会话 #$sid" else "销毁失败：${r.error}",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                pollRuntimeSnapshot(verifyRootfs = false)
                                            }
                                        }
                                    },
                                    onSendTestNotification = { sid ->
                                        val rc = FlcGuestBridgeController.postNotification(
                                            this@FlcMainActivity,
                                            sid,
                                            901,
                                            "Falcon 桥接测试",
                                            "点击可立即唤醒对应融合会话"
                                        )
                                        Toast.makeText(
                                            this@FlcMainActivity,
                                            if (rc == 0) "已投递代理测试通知" else "投递失败 rc=$rc",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    onClearBridgeNotifications = {
                                        FlcGuestBridgeController.clearAllNotifications(this@FlcMainActivity)
                                        Toast.makeText(this@FlcMainActivity, "已清理代理通知与分享暂存", Toast.LENGTH_SHORT).show()
                                    }
                                )
                                else -> FlcGlobalSettingsScreen(
                                    snap = snapState,
                                    config = vmConfig,
                                    deviceMapping = deviceMapping,
                                    colorMode = colorMode,
                                    keyColor = keyColor,
                                    topEdgePolicy = topEdgePolicy,
                                    backMode = defaultBackMode,
                                    imeMode = imeMode,
                                    onChangeColorMode = { m ->
                                        colorMode = m
                                        FlcUiPreferences.setColorMode(this@FlcMainActivity, m)
                                    },
                                    onChangeKeyColor = { kc ->
                                        keyColor = kc
                                        FlcUiPreferences.setKeyColor(this@FlcMainActivity, kc)
                                    },
                                    onUpdateConfig = { updateVmConfig(it) },
                                    onChangeRefreshHz = { changeRefreshHz(it) },
                                    onChangeTopEdgePolicy = { changeTopEdge(it) },
                                    onChangeBackMode = { changeBackMode(it) },
                                    onChangeImeMode = { changeImeMode(it) },
                                    onOpenDeviceMapping = { showDeviceMappingDialog = true },
                                    onOpenLogs = { showLogDialog = true },
                                    onExportDiagBundle = { exportDiagBundle() },
                                    onClearSafeCache = { clearSafeCache() },
                                    onResetConfig = {
                                        val def = FlcVmConfigStore.resetConfig(this@FlcMainActivity)
                                        vmConfig = def
                                        surfaceView.setTargetPaceHz(def.refreshHz)
                                        Toast.makeText(this@FlcMainActivity, "已恢复默认全局配置（120Hz）", Toast.LENGTH_SHORT).show()
                                    },
                                    onSyncBgFreezeSec = { syncBgFreezeSec(it) }
                                )
                            }
                        }
                    }
                }

                if (showDeviceMappingDialog) {
                    DeviceMappingEditorDialog(
                        initial = deviceMapping,
                        onDismiss = { showDeviceMappingDialog = false },
                        onSave = { candidate ->
                            val err = FlcVmConfigStore.saveDeviceMapping(this@FlcMainActivity, candidate)
                            if (err == null) {
                                deviceMapping = candidate
                                Toast.makeText(this@FlcMainActivity, "设备映射已校验并保存", Toast.LENGTH_SHORT).show()
                            }
                            err
                        }
                    )
                }

                if (showLogDialog) {
                    LogViewerDialog(onDismiss = { showLogDialog = false })
                }

                lastRomInspect?.let { r ->
                    AlertDialog(
                        onDismissRequest = { lastRomInspect = null },
                        containerColor = c.card,
                        title = { Text("本地镜像校验结果", color = c.textPrimary) },
                        text = {
                            Text(
                                text = "文件：${r.displayName}\n" +
                                    "大小：${FlcVmStorageTools.formatBytes(r.sizeBytes)}\n" +
                                    "识别格式：${r.formatLabel}\n" +
                                    "宿主可用空间：${FlcVmStorageTools.formatBytes(r.hostFreeBytes)}\n" +
                                    "结论：${r.detail}",
                                color = c.textSecondary,
                                fontSize = 13.sp
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { lastRomInspect = null }) {
                                Text("知道了", color = c.accent)
                            }
                        }
                    )
                }
            }
        }

        if (intent?.getBooleanExtra("autostart", false) == true || vmConfig.autoStartOnOpen) {
            startGuest(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyPaceExtra(intent)
        applyDebugUiExtras(intent)
        if (!handleShortcutIntent(intent) && !handleBridgeWakeIntent(intent)) {
            FlcQaActionHook.handleIntent(applicationContext, intent, rootfsWorker, this)
        }
        if (intent.getBooleanExtra("autostart", false)) startGuest(intent)
    }

    /** 仅 debuggable 包支持通过 Intent extra 切换界面状态做真机截图验收 */
    private fun applyDebugUiExtras(srcIntent: Intent?) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable || srcIntent == null) return
        val tab = srcIntent.getIntExtra(EXTRA_DEBUG_TAB, -1)
            .takeIf { it >= 0 }
            ?: srcIntent.getStringExtra(EXTRA_DEBUG_TAB)?.toIntOrNull()
            ?: -1
        if (tab in 0..3) selectedTab = tab
        if (srcIntent.hasExtra(EXTRA_DEBUG_DETAIL)) {
            showDetailScreen = srcIntent.getBooleanExtra(EXTRA_DEBUG_DETAIL, false)
        }
        val sub = srcIntent.getIntExtra(EXTRA_DEBUG_SUBTAB, -1)
            .takeIf { it >= 0 }
            ?: srcIntent.getStringExtra(EXTRA_DEBUG_SUBTAB)?.toIntOrNull()
            ?: -1
        if (sub in 0..3) {
            selectedDetailSubTab = sub
            superuserSubTab = sub.coerceIn(0, 2)
        }
        srcIntent.getStringExtra(EXTRA_DEBUG_THEME)?.let {
            val m = FlcColorMode.fromPref(it)
            colorMode = m
            FlcUiPreferences.setColorMode(this, m)
        }
        srcIntent.getStringExtra(EXTRA_DEBUG_DIALOG)?.let { dlg ->
            when (dlg) {
                "device_mapping" -> showDeviceMappingDialog = true
                "logs" -> showLogDialog = true
                "none" -> {
                    showDeviceMappingDialog = false
                    showLogDialog = false
                }
            }
        }
    }

    private fun updateVmConfig(next: FlcVmConfigStore.VmConfig) {
        vmConfig = next
        if (next.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        rootfsWorker.execute { FlcVmConfigStore.saveConfig(this@FlcMainActivity, next) }
    }

    private fun changeTopEdge(policy: FlcGuestSurfaceView.TopEdgeConflictPolicy) {
        topEdgePolicy = policy
        surfaceView.topEdgePolicy = policy
        FlcUiPreferences.setTopEdgePolicy(this, policy)
    }

    private fun changeBackMode(mode: FlcUiPreferences.BackMode) {
        defaultBackMode = mode
        FlcUiPreferences.setDefaultBackMode(this, mode)
    }

    private fun changeImeMode(mode: FlcUiPreferences.ImeMode) {
        imeMode = mode
        FlcUiPreferences.setImeMode(this, mode)
    }

    private fun changeRefreshHz(hz: Int) {
        val clean = if (hz <= 0) FlcUiPreferences.DEFAULT_REFRESH_HZ else hz
        FlcUiPreferences.setPreferredRefreshHz(this, clean)
        surfaceView.setTargetPaceHz(clean)
        updateVmConfig(vmConfig.copy(refreshHz = clean))
    }

    private fun syncBgFreezeSec(sec: Int) {
        if (!FlcGuestService.isRunning()) return
        val clamped = sec.coerceIn(5, 300)
        rootfsWorker.execute {
            FlcCtlClient.call(filesDir.absolutePath, FlcCtlClient.CMD_APP_FREEZE, "timeout_sec=$clamped")
        }
    }

    private fun enterFullscreen() {
        if (!FlcGuestService.isRunning()) startGuest()
        startActivity(Intent(this, FlcGuestDisplayActivity::class.java))
    }

    private fun runLiveDemoAndOpen(hz: Int) {
        val target = if (hz <= 0) FlcUiPreferences.DEFAULT_REFRESH_HZ else hz
        if (!FlcGuestService.isRunning()) startGuest()
        rootfsWorker.execute {
            val cmd = "pkill -x flc_gfxdemo 2>/dev/null; /data/local/tmp/flc_gfxdemo --sec 20 --fps $target >/dev/null 2>&1 &"
            FlcCtlClient.call(filesDir.absolutePath, FlcCtlClient.CMD_SH_STDIN, cmd)
        }
        val di = Intent(this, FlcGuestDisplayActivity::class.java)
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) di.putExtra(FlcGuestDisplayActivity.EXTRA_DEBUG_AUTO_DEMO, true)
        startActivity(di)
    }

    private fun toggleSafeMode(enable: Boolean) {
        rootfsWorker.execute {
            val ok = if (enable) FlcSafeMode.disableAllPatchesAndRoot(this) else FlcSafeMode.clear(this)
            ui.post {
                Toast.makeText(
                    this,
                    if (ok) (if (enable) "已开启安全模式（冷启动生效）" else "已关闭安全模式") else "切换失败",
                    Toast.LENGTH_SHORT
                ).show()
                pollRuntimeSnapshot(verifyRootfs = false)
            }
        }
    }

    private fun reloadOverlay() {
        rootfsWorker.execute {
            val (rc, body) = FlcKsuRepository.reloadOverlay(this)
            ui.post {
                Toast.makeText(this, "Overlay 重载 rc=$rc", Toast.LENGTH_SHORT).show()
                append("overlay reload [rc=$rc] ${body.trim()}")
            }
        }
    }

    private fun coldRebootGuest() {
        stopGuestService()
        ui.postDelayed({ startGuest() }, 1200L)
    }

    private fun scanHostClone() {
        Toast.makeText(this, "正在免 Root 只读体检本机...", Toast.LENGTH_SHORT).show()
        rootfsWorker.execute {
            val r = FlcHostSystemCloner.scan(this)
            ui.post {
                Toast.makeText(this, "${r.status}：${r.summary}", Toast.LENGTH_LONG).show()
                pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = true)
            }
        }
    }

    private fun exportDiagBundle() {
        rootfsWorker.execute {
            val res = FlcCrashReportBundle.generateBundle(this, "")
            ui.post {
                lastBundleResult = res
                val tip = if (res.ok && !res.leakDetected) "已导出脱敏包：${res.fileName}" else "检测到残留敏感信息，已拦截导出"
                Toast.makeText(this, tip, Toast.LENGTH_LONG).show()
                pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = true)
            }
        }
    }

    private fun clearSafeCache() {
        rootfsWorker.execute {
            val freed = FlcVmStorageTools.clearSafeCaches(this)
            ui.post {
                Toast.makeText(this, "已清理安全缓存 ${FlcVmStorageTools.formatBytes(freed)}", Toast.LENGTH_SHORT).show()
                pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = true)
            }
        }
    }

    private fun inspectRomUri(uri: Uri) {
        Toast.makeText(this, "正在校验镜像文件头...", Toast.LENGTH_SHORT).show()
        rootfsWorker.execute {
            val res = FlcVmStorageTools.inspectLocalImageUri(this, uri)
            ui.post { lastRomInspect = res }
        }
    }

    private fun installModuleUri(uri: Uri) {
        Toast.makeText(this, "正在校验并安装模块...", Toast.LENGTH_SHORT).show()
        rootfsWorker.execute {
            val tmp = FlcVmStorageTools.stageUriToTempFile(this, uri, "mod")
            val msg = if (tmp == null) {
                "读取模块失败或超出体积上限"
            } else {
                try {
                    FlcModuleInstaller.install(this, tmp).message
                } finally {
                    tmp.delete()
                }
            }
            ui.post {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                pollRuntimeSnapshot(verifyRootfs = false, refreshStorage = true)
            }
        }
    }

    private fun scanPhoneInjApkUri(uri: Uri) {
        Toast.makeText(this, "正在分析所选 APK...", Toast.LENGTH_SHORT).show()
        rootfsWorker.execute {
            val tmp = FlcVmStorageTools.stageUriToTempFile(this, uri, "inj")
            val msg = if (tmp == null) {
                "读取 APK 失败或超出体积上限"
            } else {
                try {
                    val targetGuest = "/system/app/${tmp.nameWithoutExtension.take(24)}/${tmp.nameWithoutExtension.take(24)}.apk"
                    val res = FlcPhoneInjectionAnalyzer.analyzeAndSeal(this, tmp, targetGuest)
                    if (res.matched) "已封存：${res.reason}" else "未命中封存特征：${res.reason}"
                } finally {
                    tmp.delete()
                }
            }
            ui.post {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                pollRuntimeSnapshot(verifyRootfs = false)
            }
        }
    }

    /** 处理代理通知点击唤醒：校验仅含整型 session_id/notify_id，立即解冻并拉起会话卡片 */
    private fun handleBridgeWakeIntent(srcIntent: Intent?): Boolean {
        if (srcIntent == null || srcIntent.action != FlcGuestBridgeController.ACTION_NOTIFY_WAKE) return false
        val sk = FlcGuestBridgeController.EXTRA_SESSION_ID
        val nk = FlcGuestBridgeController.EXTRA_NOTIFY_ID
        val keys = srcIntent.extras?.keySet() ?: return true
        if (!keys.all { it == sk || it == nk }) {
            append("bridge wake rejected: unexpected extras")
            return true
        }
        val sid = srcIntent.getIntExtra(sk, 0)
        val nid = srcIntent.getIntExtra(nk, 0)
        val app = applicationContext
        rootfsWorker.execute {
            val (sweepRc, sweepBody) = FlcCtlClient.call(app.filesDir.absolutePath, FlcCtlClient.CMD_APP_FREEZE, "action=sweep")
            val (bgRc, _) = FlcCtlClient.call(app.filesDir.absolutePath, FlcCtlClient.CMD_APP_LIFECYCLE, "bg=0")
            val resumed = try { JSONObject(sweepBody).optInt("resumed", 0) } catch (_: Throwable) { 0 }
            val session = if (sid in 1..FlcFusionSessionStore.MAX_SESSIONS) {
                FlcFusionSessionStore.getSession(app, sid)
            } else null
            if (session != null) FlcFusionSessionStore.focus(app, sid)
            try {
                val diagDir = File(app.filesDir, "diag").apply { mkdirs() }
                val dst = File(diagDir, "bridge_wake_last.json")
                val tmp = File(diagDir, "bridge_wake_last.json.tmp")
                tmp.writeText(
                    JSONObject()
                        .put("sessionId", sid)
                        .put("notifyId", nid)
                        .put("sweepRc", sweepRc)
                        .put("sweepResumed", resumed)
                        .put("bg0Rc", bgRc)
                        .put("sessionFound", session != null)
                        .toString(),
                    Charsets.UTF_8
                )
                tmp.renameTo(dst)
            } catch (_: Throwable) {}
            runOnUiThread {
                if (!isDestroyed && !isFinishing && session != null) {
                    startActivity(FlcFusionAppActivity.createLaunchIntent(this, sid))
                }
            }
        }
        return true
    }

    /** 处理受控桌面快捷方式分发：仅接受单一整型会话 ID，内部转跳独立多任务卡片 */
    private fun handleShortcutIntent(srcIntent: Intent?): Boolean {
        if (srcIntent == null || srcIntent.action != FlcFusionShortcutManager.ACTION_LAUNCH_SHORTCUT) return false
        val key = FlcFusionShortcutManager.EXTRA_SHORTCUT_SESSION_ID
        val keys = srcIntent.extras?.keySet() ?: return true
        if (!keys.all { it == key }) {
            append("shortcut rejected: unexpected extras")
            return true
        }
        val sid = srcIntent.getIntExtra(key, 0)
        if (sid !in 1..FlcFusionSessionStore.MAX_SESSIONS) {
            append("shortcut rejected: invalid session")
            return true
        }
        val app = applicationContext
        rootfsWorker.execute {
            val session = FlcFusionSessionStore.getSession(app, sid)
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    if (session == null) append("shortcut session #$sid not found")
                    else startActivity(FlcFusionAppActivity.createLaunchIntent(this, sid))
                }
            }
        }
        return true
    }

    /** 仅 debuggable 包接受 pc.pace.hz 目标档位参数（如 30/60/90/120/144/185） */
    private fun applyPaceExtra(srcIntent: Intent?) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable || srcIntent == null) return
        val hz = srcIntent.getIntExtra("pc.pace.hz", 0).takeIf { it > 0 }
            ?: srcIntent.getStringExtra("pc.pace.hz")?.toIntOrNull()
            ?: 0
        if (hz > 0) {
            surfaceView.setTargetPaceHz(hz)
            vmConfig = vmConfig.copy(refreshHz = hz)
        }
    }

    override fun onStart() {
        super.onStart()
        startedCount.incrementAndGet()
        notifyLifecycle(inBackground = false)
    }

    override fun onResume() {
        super.onResume()
        colorMode = FlcUiPreferences.getColorMode(this)
        keyColor = FlcUiPreferences.getKeyColor(this)
        topEdgePolicy = FlcUiPreferences.getTopEdgePolicy(this)
        defaultBackMode = FlcUiPreferences.getDefaultBackMode(this)
        imeMode = FlcUiPreferences.getImeMode(this)
        vmConfig = FlcVmConfigStore.loadConfig(this)
        deviceMapping = FlcVmConfigStore.loadDeviceMapping(this)
        surfaceView.topEdgePolicy = topEdgePolicy
        surfaceView.setTargetPaceHz(vmConfig.refreshHz)
        surfaceView.acquireDisplayLease()
        refreshBanner(forceVerifyRootfs = false)
    }

    override fun onStop() {
        surfaceView.yieldDisplayLease()
        val rem = startedCount.decrementAndGet().coerceAtLeast(0)
        if (rem == 0) startedCount.set(0)
        if (rem == 0 && !FlcGuestDisplayActivity.hasStartedDisplayUi() && !FlcFusionAppActivity.hasStartedFusionUi()) {
            notifyLifecycle(inBackground = true)
        }
        super.onStop()
    }

    private fun notifyLifecycle(inBackground: Boolean) {
        if (!FlcGuestService.isRunning()) return
        val files = filesDir.absolutePath
        val payload = if (inBackground) "bg=1" else "bg=0"
        Thread {
            try { FlcCtlClient.call(files, FlcCtlClient.CMD_APP_LIFECYCLE, payload) } catch (_: Throwable) {}
        }.start()
    }

    private val ppkListener: (FlcPpkDetector.Result) -> Unit = { r ->
        ui.post {
            lastPpk = r
            pollRuntimeSnapshot(verifyRootfs = false)
        }
    }

    override fun onDestroy() {
        FlcPpkDetector.removeListener(ppkListener)
        rootfsWorker.shutdown()
        super.onDestroy()
    }

    private fun startGuest(srcIntent: Intent? = null) {
        try { File(filesDir, "run/gpu_session.txt").delete() } catch (_: Throwable) {}
        val si = Intent(this, FlcGuestService::class.java).setAction(FlcGuestService.ACTION_START)
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable && srcIntent != null) {
            srcIntent.getStringExtra(FlcGuestService.EXTRA_GPU_FORCE)?.let { si.putExtra(FlcGuestService.EXTRA_GPU_FORCE, it) }
            srcIntent.getStringExtra(FlcGuestService.EXTRA_GPU_CRASH_PROBE)?.let { si.putExtra(FlcGuestService.EXTRA_GPU_CRASH_PROBE, it) }
            srcIntent.getStringExtra(FlcGuestService.EXTRA_BACKEND)?.let { si.putExtra(FlcGuestService.EXTRA_BACKEND, it) }
        } else if (vmConfig.gpuBackendPref == "gles" || vmConfig.gpuBackendPref == "vk") {
            if (isDebuggable) si.putExtra(FlcGuestService.EXTRA_GPU_FORCE, vmConfig.gpuBackendPref)
        }
        startForegroundService(si)
        append("start requested")
        ui.postDelayed({ refreshBanner(forceVerifyRootfs = false) }, 1500)
        ui.postDelayed({ refreshBanner(forceVerifyRootfs = false) }, 3500)
    }

    private fun stopGuestService() {
        startService(Intent(this, FlcGuestService::class.java).setAction(FlcGuestService.ACTION_STOP))
        append("stop requested")
        ui.postDelayed({ pollRuntimeSnapshot(verifyRootfs = false) }, 1000)
    }

    private fun refreshBanner(forceVerifyRootfs: Boolean) {
        lastPpk = FlcPpkDetector.detect(this)
        pollRuntimeSnapshot(verifyRootfs = forceVerifyRootfs, refreshStorage = true)
    }

    private fun pollRuntimeSnapshot(verifyRootfs: Boolean, refreshStorage: Boolean = false) {
        if (verifyRootfs && !rootfsBusy.compareAndSet(false, true)) return
        val app = applicationContext
        val ppkSnapshot = lastPpk
        val stCache = if (refreshStorage) null else cachedStorage
        rootfsWorker.execute {
            try {
                val next = FlcVmSnapshotReader.collect(
                    ctx = app,
                    verifyRootfs = verifyRootfs,
                    cachedRootfsText = cachedRootfsText,
                    cachedPpk = ppkSnapshot,
                    cachedStorage = stCache
                )
                cachedRootfsText = next.rootfsText
                cachedStorage = next.storageBreakdown
                ui.post {
                    if (!isDestroyed) snapState = next
                }
            } finally {
                if (verifyRootfs) rootfsBusy.set(false)
            }
        }
    }

    private fun runCmd(cmd: String?, code: Int) {
        if (cmd != null) append("$ $cmd")
        Thread {
            val (st, body) = FlcCtlClient.call(filesDir.absolutePath, code, cmd ?: "")
            ui.post { append(body.trimEnd() + "\n[rc=$st]") }
        }.start()
    }

    private fun append(s: String) {
        val next = terminalLog + s + "\n"
        terminalLog = if (next.length > 12000) next.takeLast(12000) else next
    }
}

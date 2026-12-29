package dev.falcon.vm.fusion

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.falcon.vm.FlcCtlClient
import dev.falcon.vm.FlcGuestService
import dev.falcon.vm.FlcGuestSurfaceView
import dev.falcon.vm.FlcGuestSurfaceView.TopEdgeConflictPolicy
import dev.falcon.vm.bridge.FlcGuestImeBridgeView
import dev.falcon.vm.ui.FlcFloatingControlBallOverlay
import dev.falcon.vm.ui.FlcGuestNavDispatcher
import dev.falcon.vm.ui.FlcColorMode
import dev.falcon.vm.ui.FlcKeyColor
import dev.falcon.vm.ui.FlcMiuixTheme
import dev.falcon.vm.ui.TopEdgeAntiConflictLayer
import dev.falcon.vm.ui.FlcUiPreferences
import dev.falcon.vm.ui.FlcVmConfigStore
import dev.falcon.vm.ui.FlcVmRuntimeSnapshot
import dev.falcon.vm.ui.FlcVmSnapshotReader
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * FlcFusionAppActivity —— 融合模式独立多任务卡片宿主页面（documentLaunchMode="intoExisting"）。
 * 采用纯全屏 Compose 容器 + 共用可拖动悬浮球 + 顶边防冲突层，并在悬浮菜单中扩展隐身卡片与桌面快捷方式。
 */
class FlcFusionAppActivity : ComponentActivity() {
    companion object {
        const val ACTION_OPEN_SESSION = "dev.falcon.vm.OPEN_FUSION_SESSION"
        const val EXTRA_SESSION_ID = "pc.fusion.session_id"
        private val startedCount = AtomicInteger(0)

        /** 构造按会话隔离的文档启动意图，保证每个会话拥有独立多任务卡片且再次打开复用原卡 */
        fun createLaunchIntent(ctx: Context, sessionId: Int): Intent {
            require(sessionId in 1..FlcFusionSessionStore.MAX_SESSIONS) { "invalid sessionId=$sessionId" }
            return Intent(ctx, FlcFusionAppActivity::class.java).apply {
                action = ACTION_OPEN_SESSION
                data = Uri.parse("falcon-fusion://session/$sessionId")
                putExtra(EXTRA_SESSION_ID, sessionId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        /** 按目标 Task ID 动态开关最近任务卡片隐身状态（excludeFromRecents） */
        fun applyExcludeFromRecentsForTask(ctx: Context, targetTaskId: Int, exclude: Boolean): Boolean {
            val am = ctx.getSystemService(ActivityManager::class.java) ?: return false
            for (appTask in am.appTasks) {
                val info = try { appTask.taskInfo } catch (_: Throwable) { null } ?: continue
                if (info.taskId == targetTaskId) {
                    return try {
                        appTask.setExcludeFromRecents(exclude)
                        true
                    } catch (_: Throwable) {
                        false
                    }
                }
            }
            return false
        }

        /** 采集当前应用全部最近任务卡片快照（供验收与状态排查核对） */
        fun inspectAppTasksJson(ctx: Context): JSONArray {
            val arr = JSONArray()
            val am = ctx.getSystemService(ActivityManager::class.java) ?: return arr
            for (appTask in am.appTasks) {
                val info = try { appTask.taskInfo } catch (_: Throwable) { continue }
                val baseIntent = info.baseIntent
                val exclude = (baseIntent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS) != 0
                arr.put(
                    JSONObject()
                        .put("taskId", info.taskId)
                        .put("baseIntentData", baseIntent.dataString ?: "")
                        .put("baseIntentClass", baseIntent.component?.className ?: "")
                        .put("excludeFromRecents", exclude)
                        .put("numActivities", info.numActivities)
                )
            }
            return arr
        }

        /** 移除全部 FlcFusionAppActivity 独立文档卡片 */
        fun finishAllFusionTasks(ctx: Context): Int {
            val am = ctx.getSystemService(ActivityManager::class.java) ?: return 0
            var removed = 0
            for (appTask in am.appTasks) {
                val info = try { appTask.taskInfo } catch (_: Throwable) { continue }
                val cls = info.baseIntent.component?.className ?: ""
                if (cls.endsWith(".fusion.FlcFusionAppActivity")) {
                    try {
                        appTask.finishAndRemoveTask()
                        removed++
                    } catch (_: Throwable) {}
                }
            }
            return removed
        }

        fun hasStartedFusionUi(): Boolean = startedCount.get() > 0
    }

    private val worker = Executors.newSingleThreadExecutor()
    private var sessionId: Int = 0
    private var sessionLabel: String = ""
    private var currentFlags: Int = 0
    private var stealthBg by mutableStateOf(false)
    private var snapState by mutableStateOf(FlcVmRuntimeSnapshot())
    private var backMode by mutableStateOf(FlcUiPreferences.BackMode.GUEST)
    private var imeMode by mutableStateOf(FlcUiPreferences.ImeMode.HOST_BRIDGE)
    private var topEdgePolicy by mutableStateOf(TopEdgeConflictPolicy.SPLIT_LEFT_HOST_RIGHT_GUEST)
    private var currentPaceHz by mutableIntStateOf(FlcUiPreferences.DEFAULT_REFRESH_HZ)
    private var colorMode by mutableStateOf(FlcColorMode.SYSTEM)
    private var keyColor by mutableStateOf(FlcKeyColor.BLUE)
    private var audioMuted by mutableStateOf(false)
    private var ballOpacity by mutableStateOf(0.90f)
    private var bottomGestureOptimize by mutableStateOf(true)
    private var menuOpen by mutableStateOf(false)
    private var terminalOpen by mutableStateOf(false)
    private var toastText by mutableStateOf<String?>(null)
    private var pulseTrigger by mutableIntStateOf(0)
    private var showTopGuide by mutableStateOf(true)
    private var toastSeq = 0
    private var cachedPpk: dev.falcon.vm.FlcPpkDetector.Result? = null

    private lateinit var imeBridgeView: FlcGuestImeBridgeView
    private lateinit var surfaceView: FlcGuestSurfaceView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterImmersiveMode()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        sessionId = parseSessionId(intent)
        if (sessionId !in 1..FlcFusionSessionStore.MAX_SESSIONS) {
            finish()
            return
        }

        backMode = FlcUiPreferences.getDefaultBackMode(this)
        imeMode = FlcUiPreferences.getImeMode(this)
        topEdgePolicy = FlcUiPreferences.getTopEdgePolicy(this)
        colorMode = FlcUiPreferences.getColorMode(this)
        keyColor = FlcUiPreferences.getKeyColor(this)
        val cfg = FlcVmConfigStore.loadConfig(this)
        audioMuted = cfg.audioMuted
        ballOpacity = cfg.floatingBallOpacity / 100f
        bottomGestureOptimize = cfg.bottomGestureOptimize

        imeBridgeView = FlcGuestImeBridgeView(this).apply {
            sessionId = this@FlcFusionAppActivity.sessionId
        }
        surfaceView = FlcGuestSurfaceView(this).apply {
            setFusionSessionId(sessionId)
            topEdgeSuppressionEnabled = true
            this.topEdgePolicy = this@FlcFusionAppActivity.topEdgePolicy
            val savedHz = FlcUiPreferences.getPreferredRefreshHz(this@FlcFusionAppActivity)
            if (savedHz > 0) setTargetPaceHz(savedHz)
            currentPaceHz = getRequestedPaceHz()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    terminalOpen -> terminalOpen = false
                    menuOpen -> menuOpen = false
                    backMode == FlcUiPreferences.BackMode.GUEST -> {
                        FlcGuestNavDispatcher.sendBack(this@FlcFusionAppActivity)
                        pulseTrigger++
                        showBriefToast("已向虚拟机发送返回键")
                    }
                    else -> finish()
                }
            }
        })

        setContent {
            FlcMiuixTheme(colorMode = colorMode, keyColor = keyColor, syncSystemBars = false) {
                LaunchedEffect(Unit) {
                    delay(3000L)
                    showTopGuide = false
                }
                LaunchedEffect(Unit) {
                    while (true) {
                        pollSnapshot()
                        delay(1500L)
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF000000))
                ) {
                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                (surfaceView.parent as? ViewGroup)?.removeView(surfaceView)
                                (imeBridgeView.parent as? ViewGroup)?.removeView(imeBridgeView)
                                addView(imeBridgeView, FrameLayout.LayoutParams(1, 1))
                                addView(
                                    surfaceView,
                                    FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                )
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    TopEdgeAntiConflictLayer(
                        policy = topEdgePolicy,
                        showHint = showTopGuide && !menuOpen && !terminalOpen,
                        onGuestPullDown = {
                            val fx = when (topEdgePolicy) {
                                TopEdgeConflictPolicy.SPLIT_LEFT_HOST_RIGHT_GUEST -> 0.72f
                                TopEdgeConflictPolicy.SPLIT_LEFT_GUEST_RIGHT_HOST -> 0.28f
                                else -> 0.50f
                            }
                            surfaceView.injectTopSwipeToGuest(fx)
                            showBriefToast("已下拉虚拟机通知栏")
                        }
                    )

                    FlcFloatingControlBallOverlay(
                        backMode = backMode,
                        imeMode = imeMode,
                        currentPaceHz = if (snapState.clampedHz > 0) snapState.clampedHz else currentPaceHz,
                        supportedHzList = snapState.supportedHzList,
                        topEdgePolicy = topEdgePolicy,
                        fusionSessions = snapState.fusionSessions,
                        toastMessage = toastText,
                        pulseTrigger = pulseTrigger,
                        menuOpen = menuOpen,
                        terminalOpen = terminalOpen,
                        onMenuOpenChange = { menuOpen = it },
                        onTerminalOpenChange = { terminalOpen = it },
                        onToggleBackMode = {
                            val next = backMode.toggled()
                            backMode = next
                            FlcUiPreferences.setDefaultBackMode(this@FlcFusionAppActivity, next)
                            showBriefToast("返回键 → ${next.label}")
                        },
                        onSendBack = { FlcGuestNavDispatcher.sendBack(this@FlcFusionAppActivity) },
                        onSendHome = { FlcGuestNavDispatcher.sendHome(this@FlcFusionAppActivity) },
                        onSendRecents = { FlcGuestNavDispatcher.sendRecents(this@FlcFusionAppActivity) },
                        onOpenFusionSession = { sid ->
                            startActivity(createLaunchIntent(this@FlcFusionAppActivity, sid))
                        },
                        onToggleImeMode = {
                            val next = imeMode.toggled()
                            imeMode = next
                            FlcUiPreferences.setImeMode(this@FlcFusionAppActivity, next)
                            if (next == FlcUiPreferences.ImeMode.HOST_BRIDGE) {
                                imeBridgeView.post { imeBridgeView.showSoftKeyboard() }
                                showBriefToast("输入法 → 宿主中文桥接")
                            } else {
                                val imm = getSystemService(InputMethodManager::class.java)
                                imm?.hideSoftInputFromWindow(imeBridgeView.windowToken, 0)
                                FlcGuestImeBridgeView.closeConnection()
                                surfaceView.requestFocus()
                                showBriefToast("输入法 → 虚拟机原生")
                            }
                        },
                        onSelectPaceHz = { hz ->
                            currentPaceHz = hz
                            FlcUiPreferences.setPreferredRefreshHz(this@FlcFusionAppActivity, hz)
                            surfaceView.setTargetPaceHz(hz)
                        },
                        onSelectTopEdgePolicy = { policy ->
                            topEdgePolicy = policy
                            surfaceView.topEdgePolicy = policy
                            FlcUiPreferences.setTopEdgePolicy(this@FlcFusionAppActivity, policy)
                            showTopGuide = true
                        },
                        onPullGuestShade = {
                            surfaceView.injectTopSwipeToGuest(0.50f)
                        },
                        onConfirmShutdown = { closeSession() },
                        audioMuted = audioMuted,
                        onToggleAudioMuted = {
                            val next = !audioMuted
                            audioMuted = next
                            val curCfg = FlcVmConfigStore.loadConfig(this@FlcFusionAppActivity)
                            FlcVmConfigStore.saveConfig(this@FlcFusionAppActivity, curCfg.copy(audioMuted = next))
                            showBriefToast(if (next) "已静音（已保存偏好）" else "已取消静音")
                        },
                        onRunLiveGfxDemo = { hz ->
                            Thread {
                                val cmd = "pkill -x flc_gfxdemo 2>/dev/null; /data/local/tmp/flc_gfxdemo --sec 20 --fps $hz >/dev/null 2>&1 &"
                                FlcCtlClient.call(filesDir.absolutePath, FlcCtlClient.CMD_SH_STDIN, cmd)
                            }.start()
                            showBriefToast("已启动 ${hz}Hz 实测画面")
                        },
                        ballOpacity = ballOpacity,
                        bottomGestureOptimize = bottomGestureOptimize,
                        extraFusionSection = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { toggleStealth() },
                                    border = BorderStroke(1.dp, if (stealthBg) Color(0xFFF59E0B) else Color(0xFF262E3B)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = if (stealthBg) "隐身卡片：开" else "隐身卡片：关",
                                        color = if (stealthBg) Color(0xFFF59E0B) else Color(0xFFE6EDF3),
                                        fontSize = 11.sp
                                    )
                                }
                                OutlinedButton(
                                    onClick = { pinCurrentShortcut() },
                                    border = BorderStroke(1.dp, Color(0xFF262E3B)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("固定桌面", color = Color(0xFF38BDF8), fontSize = 11.sp)
                                }
                            }
                        }
                    )
                }
            }
        }

        bindSessionMetadata()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val nextId = parseSessionId(intent)
        if (nextId in 1..FlcFusionSessionStore.MAX_SESSIONS && nextId != sessionId) {
            sessionId = nextId
            imeBridgeView.sessionId = nextId
            surfaceView.setFusionSessionId(sessionId)
        }
        bindSessionMetadata()
    }

    override fun onStart() {
        super.onStart()
        startedCount.incrementAndGet()
        notifySupervisorBg(inBackground = false)
    }

    override fun onResume() {
        super.onResume()
        enterImmersiveMode()
        cachedPpk = dev.falcon.vm.FlcPpkDetector.detect(this)
        surfaceView.acquireDisplayLease()
        surfaceView.setOffscreenSink(false)
        val sid = sessionId
        val app = applicationContext
        Thread {
            if (sid in 1..FlcFusionSessionStore.MAX_SESSIONS) {
                FlcFusionSessionStore.focus(app, sid)
            }
        }.start()
    }

    override fun onStop() {
        surfaceView.yieldDisplayLease()
        val remaining = startedCount.decrementAndGet().coerceAtLeast(0)
        if (remaining == 0) startedCount.set(0)
        val sid = sessionId
        val app = applicationContext
        Thread {
            if (sid in 1..FlcFusionSessionStore.MAX_SESSIONS) {
                FlcFusionSessionStore.background(app, sid)
            }
            if (remaining == 0 && !dev.falcon.vm.FlcMainActivity.hasStartedMainUi() &&
                !dev.falcon.vm.ui.FlcGuestDisplayActivity.hasStartedDisplayUi() &&
                FlcGuestService.isRunning()
            ) {
                try { FlcCtlClient.call(app.filesDir.absolutePath, FlcCtlClient.CMD_APP_LIFECYCLE, "bg=1") } catch (_: Throwable) {}
            }
        }.start()
        super.onStop()
    }

    override fun onDestroy() {
        surfaceView.yieldDisplayLease()
        worker.shutdown()
        super.onDestroy()
    }

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctrl.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
    }

    private fun parseSessionId(src: Intent?): Int {
        if (src == null) return 0
        val extra = src.getIntExtra(EXTRA_SESSION_ID, 0)
        if (extra in 1..FlcFusionSessionStore.MAX_SESSIONS) return extra
        val seg = src.data?.lastPathSegment?.toIntOrNull() ?: 0
        return if (seg in 1..FlcFusionSessionStore.MAX_SESSIONS) seg else 0
    }

    private fun bindSessionMetadata() {
        val sid = sessionId
        val tid = taskId
        val app = applicationContext
        Thread {
            val session = FlcFusionSessionStore.getSession(app, sid)
            val label = session?.label?.ifEmpty { "会话$sid" } ?: "会话$sid"
            val flags = session?.flags ?: 0
            val stealth = (flags and FlcFusionSessionStore.FLAG_STEALTH_BG) != 0
            FlcFusionSessionStore.update(app, sid, taskId = tid)
            val applied = applyExcludeFromRecentsForTask(app, tid, stealth)
            val snap = FlcFusionSessionStore.list(app)
            FlcFusionShortcutManager.syncDynamicShortcuts(app, snap.sessions)
            writeSessionDiag(app, sid, tid, stealth, applied, label)
            runOnUiThread {
                if (!isDestroyed) {
                    sessionLabel = label
                    currentFlags = flags
                    stealthBg = stealth
                    setTaskDescription(ActivityManager.TaskDescription.Builder().setLabel("Falcon · $label").build())
                }
            }
        }.start()
    }

    private fun toggleStealth() {
        val sid = sessionId
        val tid = taskId
        val nextStealth = !stealthBg
        val nextFlags = if (nextStealth) {
            currentFlags or FlcFusionSessionStore.FLAG_STEALTH_BG
        } else {
            currentFlags and FlcFusionSessionStore.FLAG_STEALTH_BG.inv()
        }
        val app = applicationContext
        Thread {
            val snap = FlcFusionSessionStore.update(app, sid, taskId = tid, flags = nextFlags)
            val applied = applyExcludeFromRecentsForTask(app, tid, nextStealth)
            writeSessionDiag(app, sid, tid, nextStealth, applied, sessionLabel)
            runOnUiThread {
                if (!isDestroyed) {
                    currentFlags = nextFlags
                    stealthBg = nextStealth
                    val msg = if (snap.ok && applied) {
                        "已切换隐身: $nextStealth"
                    } else {
                        "隐身更新失败(ok=${snap.ok}, applied=$applied)"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun pinCurrentShortcut() {
        val sid = sessionId
        val app = applicationContext
        Thread {
            val session = FlcFusionSessionStore.getSession(app, sid)
                ?: FlcFusionSessionStore.FusionSession(
                    sessionId = sid,
                    vuid = 10000 + sid,
                    hostTaskId = taskId,
                    virtualDisplayId = sid,
                    reportedDisplayId = 0,
                    flags = currentFlags,
                    state = FlcFusionSessionStore.STATE_FOREGROUND,
                    sinkMode = "DISPLAY",
                    label = sessionLabel.ifEmpty { "会话$sid" }
                )
            val res = FlcFusionShortcutManager.requestPinShortcut(app, session)
            runOnUiThread {
                if (!isDestroyed) {
                    Toast.makeText(this, "快捷方式状态: ${res.status}", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun closeSession() {
        val sid = sessionId
        val app = applicationContext
        surfaceView.yieldDisplayLease()
        Thread {
            FlcFusionSessionStore.destroy(app, sid)
            val snap = FlcFusionSessionStore.list(app)
            FlcFusionShortcutManager.syncDynamicShortcuts(app, snap.sessions)
        }.start()
        finishAndRemoveTask()
    }

    private fun notifySupervisorBg(inBackground: Boolean) {
        if (!FlcGuestService.isRunning()) return
        val files = filesDir.absolutePath
        val payload = if (inBackground) "bg=1" else "bg=0"
        Thread {
            try { FlcCtlClient.call(files, FlcCtlClient.CMD_APP_LIFECYCLE, payload) } catch (_: Throwable) {}
        }.start()
    }

    private fun pollSnapshot() {
        val app = applicationContext
        val ppkSnap = cachedPpk
        worker.execute {
            val next = FlcVmSnapshotReader.collect(
                app,
                verifyRootfs = false,
                cachedRootfsText = snapState.rootfsText,
                cachedPpk = ppkSnap
            )
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    snapState = next
                }
            }
        }
    }

    private fun showBriefToast(msg: String) {
        toastText = msg
        val cur = ++toastSeq
        window.decorView.postDelayed({
            if (toastSeq == cur && !isDestroyed) toastText = null
        }, 1800L)
    }

    private fun writeSessionDiag(
        app: Context,
        sid: Int,
        tid: Int,
        stealth: Boolean,
        applied: Boolean,
        label: String
    ) {
        try {
            val dir = File(app.filesDir, "diag").apply { mkdirs() }
            val dst = File(dir, "fusion_ui_session_$sid.json")
            val tmp = File(dir, "fusion_ui_session_$sid.json.tmp")
            val obj = JSONObject()
                .put("sessionId", sid)
                .put("taskId", tid)
                .put("excludeFromRecents", stealth)
                .put("excludeApplied", applied)
                .put("reportedDisplayId", 0)
                .put("stealth", stealth)
                .put("label", label)
            tmp.writeText(obj.toString(), Charsets.UTF_8)
            tmp.renameTo(dst)
        } catch (_: Throwable) {}
    }
}

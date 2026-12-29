package dev.falcon.vm.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import dev.falcon.vm.FlcPpkDetector
import dev.falcon.vm.bridge.FlcGuestImeBridgeView
import dev.falcon.vm.fusion.FlcFusionAppActivity
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.Executors

/**
 * FlcGuestDisplayActivity —— 纯全屏虚拟机系统画面承载页（android:exported="false"）。
 * 1:1 透传 FlcGuestSurfaceView 真实渲染画面（默认 120Hz 节拍），叠加 FlcFloatingControlBall
 * 贴边悬浮球、水滴式长条控制栏与顶边防冲突热区，就绪后零遮挡直出 Guest 原生帧。
 */
class FlcGuestDisplayActivity : ComponentActivity() {
    companion object {
        const val EXTRA_DEBUG_OPEN_MENU = "pc.ui.open_menu"
        const val EXTRA_DEBUG_OPEN_POPOVER = "pc.ui.open_popover"
        const val EXTRA_DEBUG_AUTO_DEMO = "pc.ui.auto_demo"
        private val startedCount = java.util.concurrent.atomic.AtomicInteger(0)

        /** 进程内全屏虚拟机画面页是否处于可见前台状态 */
        fun hasStartedDisplayUi(): Boolean = startedCount.get() > 0
    }

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var surfaceView: FlcGuestSurfaceView
    private lateinit var imeBridgeView: FlcGuestImeBridgeView

    private var snapState by mutableStateOf(FlcVmRuntimeSnapshot())
    private var backMode by mutableStateOf(FlcUiPreferences.BackMode.GUEST)
    private var imeMode by mutableStateOf(FlcUiPreferences.ImeMode.HOST_BRIDGE)
    private var topEdgePolicy by mutableStateOf(TopEdgeConflictPolicy.SPLIT_LEFT_HOST_RIGHT_GUEST)
    private var colorMode by mutableStateOf(FlcColorMode.SYSTEM)
    private var keyColor by mutableStateOf(FlcKeyColor.BLUE)
    private var currentPaceHz by mutableIntStateOf(FlcUiPreferences.DEFAULT_REFRESH_HZ)
    private var audioMuted by mutableStateOf(false)
    private var ballEnabled by mutableStateOf(true)
    private var ballOpacity by mutableStateOf(0.90f)
    private var bottomGestureOptimize by mutableStateOf(true)
    private var menuOpen by mutableStateOf(false)
    private var initialPopover by mutableStateOf<String?>(null)
    private var terminalOpen by mutableStateOf(false)
    private var toastText by mutableStateOf<String?>(null)
    private var pulseTrigger by mutableIntStateOf(0)
    private var showTopGuide by mutableStateOf(true)
    private var toastSeq = 0
    private var cachedPpk: FlcPpkDetector.Result? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterImmersiveMode()

        colorMode = FlcUiPreferences.getColorMode(this)
        keyColor = FlcUiPreferences.getKeyColor(this)
        backMode = FlcUiPreferences.getDefaultBackMode(this)
        imeMode = FlcUiPreferences.getImeMode(this)
        topEdgePolicy = FlcUiPreferences.getTopEdgePolicy(this)

        val cfg = FlcVmConfigStore.loadConfig(this)
        if (cfg.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        audioMuted = cfg.audioMuted
        ballEnabled = cfg.floatingBallEnabled
        ballOpacity = cfg.floatingBallOpacity / 100f
        bottomGestureOptimize = cfg.bottomGestureOptimize

        surfaceView = FlcGuestSurfaceView(this).apply {
            topEdgeSuppressionEnabled = true
            this.topEdgePolicy = this@FlcGuestDisplayActivity.topEdgePolicy
            val savedHz = FlcUiPreferences.getPreferredRefreshHz(this@FlcGuestDisplayActivity)
            setTargetPaceHz(savedHz)
            currentPaceHz = getRequestedPaceHz()
        }
        imeBridgeView = FlcGuestImeBridgeView(this).apply {
            sessionId = 0
        }

        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            val pop = intent?.getStringExtra(EXTRA_DEBUG_OPEN_POPOVER)?.takeIf { it.isNotBlank() }
            if (pop != null) {
                initialPopover = pop
                menuOpen = true
            } else if (intent?.getBooleanExtra(EXTRA_DEBUG_OPEN_MENU, false) == true) {
                initialPopover = null
                menuOpen = true
            }
            if (intent?.getBooleanExtra(EXTRA_DEBUG_AUTO_DEMO, false) == true) {
                triggerLiveGfxDemo(currentPaceHz)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    terminalOpen -> terminalOpen = false
                    menuOpen -> menuOpen = false
                    backMode == FlcUiPreferences.BackMode.GUEST -> {
                        FlcGuestNavDispatcher.sendBack(this@FlcGuestDisplayActivity)
                        pulseTrigger++
                        showBriefToast("已向虚拟机发送返回键（短按悬浮球切宿主）")
                    }
                    else -> finish()
                }
            }
        })

        FlcUiPreferences.incrementTopGuideShownCount(this)

        setContent {
            FlcMiuixTheme(colorMode = colorMode, keyColor = keyColor, syncSystemBars = false) {
                val ksuColors = LocalFlcColors.current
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

                    // 真实等待蒙层：引擎未就绪时如实展示版本、后端与 guest.log，就绪后自动淡出
                    AnimatedVisibility(
                        visible = !snapState.ready,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xEC0D0E10))
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color(0xFF1C1C1E),
                                border = BorderStroke(0.8.dp, Color(0xFF2C2C30)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = if (snapState.running) "正在等待系统就绪..." else "引擎尚未启动",
                                        color = Color(0xFFF3F4F6),
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Android ${snapState.guestAndroidRelease.ifEmpty { "-" }} · SDK ${snapState.guestSdkInt.ifEmpty { "-" }} · 目标 ${currentPaceHz}Hz · ${snapState.gpuBackend.uppercase()}",
                                        color = Color(0xFF9CA3AF),
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    if (snapState.gateError.isNotEmpty()) {
                                        Text(
                                            text = "门禁拦截：${snapState.gateError}",
                                            color = Color(0xFFF87171),
                                            fontSize = 12.sp
                                        )
                                    } else if (snapState.guestLogTail.isNotEmpty()) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = Color(0xFF0A0D12),
                                            border = BorderStroke(0.6.dp, Color(0xFF2C2C30)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = snapState.guestLogTail.joinToString("\n"),
                                                color = Color(0xFF9CA3AF),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp,
                                                lineHeight = 14.sp,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (!snapState.running) {
                                            Button(
                                                onClick = { startGuestService() },
                                                colors = ButtonDefaults.buttonColors(containerColor = ksuColors.accent),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("启动引擎", color = Color.White, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { finish() },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("返回主页", color = Color(0xFFF3F4F6))
                                        }
                                    }
                                }
                            }
                        }
                    }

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

                    if (ballEnabled) {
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
                            onMenuOpenChange = {
                                menuOpen = it
                                if (!it) initialPopover = null
                            },
                            onTerminalOpenChange = { terminalOpen = it },
                            initialPopover = initialPopover,
                            onToggleBackMode = {
                                val next = backMode.toggled()
                                backMode = next
                                FlcUiPreferences.setDefaultBackMode(this@FlcGuestDisplayActivity, next)
                                showBriefToast("返回键 → ${next.label}")
                            },
                            onSendBack = {
                                FlcGuestNavDispatcher.sendBack(this@FlcGuestDisplayActivity)
                                showBriefToast("已发送虚拟机返回")
                            },
                            onSendHome = {
                                FlcGuestNavDispatcher.sendHome(this@FlcGuestDisplayActivity)
                                showBriefToast("已发送虚拟机桌面")
                            },
                            onSendRecents = {
                                FlcGuestNavDispatcher.sendRecents(this@FlcGuestDisplayActivity)
                            },
                            onOpenFusionSession = { sid ->
                                startActivity(FlcFusionAppActivity.createLaunchIntent(this@FlcGuestDisplayActivity, sid))
                            },
                            onToggleImeMode = {
                                val next = imeMode.toggled()
                                imeMode = next
                                FlcUiPreferences.setImeMode(this@FlcGuestDisplayActivity, next)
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
                                FlcUiPreferences.setPreferredRefreshHz(this@FlcGuestDisplayActivity, hz)
                                val cur = FlcVmConfigStore.loadConfig(this@FlcGuestDisplayActivity)
                                FlcVmConfigStore.saveConfig(this@FlcGuestDisplayActivity, cur.copy(refreshHz = hz))
                                surfaceView.setTargetPaceHz(hz)
                                showBriefToast("刷新率目标 → ${hz}Hz")
                            },
                            onSelectTopEdgePolicy = { policy ->
                                topEdgePolicy = policy
                                surfaceView.topEdgePolicy = policy
                                FlcUiPreferences.setTopEdgePolicy(this@FlcGuestDisplayActivity, policy)
                                showTopGuide = true
                                showBriefToast("顶边防冲突 → ${policy.label}")
                            },
                            onPullGuestShade = {
                                surfaceView.injectTopSwipeToGuest(0.50f)
                                showBriefToast("已下拉虚拟机通知栏")
                            },
                            onConfirmShutdown = {
                                startService(
                                    Intent(this@FlcGuestDisplayActivity, FlcGuestService::class.java)
                                        .setAction(FlcGuestService.ACTION_STOP)
                                )
                                finish()
                            },
                            audioMuted = audioMuted,
                            onToggleAudioMuted = {
                                val next = !audioMuted
                                audioMuted = next
                                val cur = FlcVmConfigStore.loadConfig(this@FlcGuestDisplayActivity)
                                FlcVmConfigStore.saveConfig(this@FlcGuestDisplayActivity, cur.copy(audioMuted = next))
                                showBriefToast(if (next) "已静音（偏好已保存）" else "已取消静音")
                            },
                            onRunLiveGfxDemo = { hz -> triggerLiveGfxDemo(hz) },
                            ballOpacity = ballOpacity,
                            bottomGestureOptimize = bottomGestureOptimize
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            val pop = intent.getStringExtra(EXTRA_DEBUG_OPEN_POPOVER)?.takeIf { it.isNotBlank() }
            if (pop != null) {
                initialPopover = pop
                menuOpen = true
            } else if (intent.getBooleanExtra(EXTRA_DEBUG_OPEN_MENU, false)) {
                initialPopover = null
                menuOpen = true
            }
            if (intent.getBooleanExtra(EXTRA_DEBUG_AUTO_DEMO, false)) {
                triggerLiveGfxDemo(currentPaceHz)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        startedCount.incrementAndGet()
        notifyLifecycle(inBackground = false)
    }

    override fun onResume() {
        super.onResume()
        enterImmersiveMode()
        cachedPpk = FlcPpkDetector.detect(this)
        val cfg = FlcVmConfigStore.loadConfig(this)
        audioMuted = cfg.audioMuted
        ballEnabled = cfg.floatingBallEnabled
        ballOpacity = cfg.floatingBallOpacity / 100f
        bottomGestureOptimize = cfg.bottomGestureOptimize
        surfaceView.acquireDisplayLease()
        pollSnapshot()
    }

    override fun onStop() {
        surfaceView.yieldDisplayLease()
        val rem = startedCount.decrementAndGet().coerceAtLeast(0)
        if (rem == 0) startedCount.set(0)
        if (rem == 0 && !dev.falcon.vm.FlcMainActivity.hasStartedMainUi() && !FlcFusionAppActivity.hasStartedFusionUi()) {
            notifyLifecycle(inBackground = true)
        }
        super.onStop()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctrl.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
    }

    private fun startGuestService() {
        try { File(filesDir, "run/gpu_session.txt").delete() } catch (_: Throwable) {}
        startForegroundService(Intent(this, FlcGuestService::class.java).setAction(FlcGuestService.ACTION_START))
        showBriefToast("正在启动引擎...")
    }

    private fun triggerLiveGfxDemo(hz: Int) {
        val target = if (hz <= 0) FlcUiPreferences.DEFAULT_REFRESH_HZ else hz
        Thread {
            val cmd = "pkill -x flc_gfxdemo 2>/dev/null; /data/local/tmp/flc_gfxdemo --sec 20 --fps $target >/dev/null 2>&1 &"
            val (rc, _) = FlcCtlClient.call(filesDir.absolutePath, FlcCtlClient.CMD_SH_STDIN, cmd)
            runOnUiThread {
                if (!isDestroyed) {
                    showBriefToast(if (rc == 0) "正在以 ${target}Hz 渲染实时画面" else "引擎未就绪，请稍候重试")
                }
            }
        }.start()
    }

    private fun notifyLifecycle(inBackground: Boolean) {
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
                cachedPpk = ppkSnap,
                cachedStorage = snapState.storageBreakdown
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
            if (toastSeq == cur && !isDestroyed) {
                toastText = null
            }
        }, 1800L)
    }
}

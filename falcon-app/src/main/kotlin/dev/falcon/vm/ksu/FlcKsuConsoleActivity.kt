package dev.falcon.vm.ksu

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.falcon.vm.FlcCtlClient
import dev.falcon.vm.ui.FlcColorMode
import dev.falcon.vm.ui.FlcKeyColor
import dev.falcon.vm.ui.FlcMiuixTheme
import dev.falcon.vm.ui.FlcSuperuserScreen
import dev.falcon.vm.ui.FlcUiPreferences
import dev.falcon.vm.ui.FlcVmRuntimeSnapshot
import dev.falcon.vm.ui.FlcVmSnapshotReader
import dev.falcon.vm.ui.FlcVmStorageTools
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

/**
 * FlcKsuConsoleActivity —— 独立超级用户与模块控制台入口（exported="false"）。
 * 统一复用 Miuix 风格的 FlcSuperuserScreen，保持与主界面完全一致的策略与视觉规范。
 */
class FlcKsuConsoleActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var snapState by mutableStateOf(FlcVmRuntimeSnapshot())
    private var subTab by mutableIntStateOf(0)
    private var terminalLog by mutableStateOf("Falcon Guest 终端\n")
    private var colorMode by mutableStateOf(FlcColorMode.SYSTEM)
    private var keyColor by mutableStateOf(FlcKeyColor.BLUE)

    private val moduleZipPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) installModuleFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        colorMode = FlcUiPreferences.getColorMode(this)
        keyColor = FlcUiPreferences.getKeyColor(this)
        pollSnapshot()

        setContent {
            FlcMiuixTheme(colorMode = colorMode, keyColor = keyColor) {
                LaunchedEffect(Unit) {
                    while (true) {
                        pollSnapshot()
                        delay(2000L)
                    }
                }
                FlcSuperuserScreen(
                    snap = snapState,
                    selectedSubTab = subTab,
                    terminalLog = terminalLog,
                    showBackButton = true,
                    onBack = { finish() },
                    onSelectSubTab = { subTab = it },
                    onSaveKsuPolicy = { policy ->
                        worker.execute {
                            val r = FlcKsuRepository.saveAndSync(this@FlcKsuConsoleActivity, policy)
                            ui.post {
                                Toast.makeText(this@FlcKsuConsoleActivity, r.message, Toast.LENGTH_SHORT).show()
                                pollSnapshot()
                            }
                        }
                    },
                    onSyncKsuNow = {
                        worker.execute {
                            val cur = FlcKsuRepository.load(this@FlcKsuConsoleActivity)
                            val r = FlcKsuRepository.saveAndSync(this@FlcKsuConsoleActivity, cur)
                            ui.post {
                                Toast.makeText(this@FlcKsuConsoleActivity, r.message, Toast.LENGTH_SHORT).show()
                                pollSnapshot()
                            }
                        }
                    },
                    onImportModuleZip = {
                        moduleZipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                    onToggleModule = { id, en ->
                        worker.execute {
                            val ok = FlcModuleInstaller.setEnabled(this@FlcKsuConsoleActivity, id, en)
                            ui.post {
                                Toast.makeText(this@FlcKsuConsoleActivity, if (ok) "模块状态已更新" else "操作失败", Toast.LENGTH_SHORT).show()
                                pollSnapshot()
                            }
                        }
                    },
                    onUninstallModule = { id ->
                        worker.execute {
                            val ok = FlcModuleInstaller.uninstall(this@FlcKsuConsoleActivity, id)
                            ui.post {
                                Toast.makeText(this@FlcKsuConsoleActivity, if (ok) "模块已卸载" else "卸载失败", Toast.LENGTH_SHORT).show()
                                pollSnapshot()
                            }
                        }
                    },
                    onReloadOverlay = {
                        worker.execute {
                            val (rc, _) = FlcKsuRepository.reloadOverlay(this@FlcKsuConsoleActivity)
                            ui.post {
                                Toast.makeText(this@FlcKsuConsoleActivity, "Overlay 重载 rc=$rc", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onRunShell = { cmd -> runCmd(cmd, FlcCtlClient.CMD_SH_STDIN) },
                    onRunStatus = { runCmd(null, FlcCtlClient.CMD_STATUS) },
                    onRunLiveDemo = { hz ->
                        val cmd = "pkill -x flc_gfxdemo 2>/dev/null; /data/local/tmp/flc_gfxdemo --sec 20 --fps $hz >/dev/null 2>&1 &"
                        runCmd(cmd, FlcCtlClient.CMD_SH_STDIN)
                        startActivity(Intent(this@FlcKsuConsoleActivity, dev.falcon.vm.ui.FlcGuestDisplayActivity::class.java))
                    },
                    onClearLog = { terminalLog = "" }
                )
            }
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun installModuleFromUri(uri: Uri) {
        Toast.makeText(this, "正在校验并安装模块...", Toast.LENGTH_SHORT).show()
        worker.execute {
            val tmp = FlcVmStorageTools.stageUriToTempFile(this, uri, "mod")
            val msg = if (tmp == null) {
                "读取所选模块失败或超过体积上限"
            } else {
                try {
                    val res = FlcModuleInstaller.install(this, tmp)
                    res.message
                } finally {
                    tmp.delete()
                }
            }
            ui.post {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                pollSnapshot()
            }
        }
    }

    private fun runCmd(cmd: String?, code: Int) {
        if (cmd != null) terminalLog = (terminalLog + "$ $cmd\n").takeLast(12000)
        worker.execute {
            val (rc, body) = FlcCtlClient.call(filesDir.absolutePath, code, cmd ?: "")
            ui.post {
                terminalLog = (terminalLog + body.trimEnd() + "\n[rc=$rc]\n").takeLast(12000)
            }
        }
    }

    private fun pollSnapshot() {
        val app = applicationContext
        worker.execute {
            val next = FlcVmSnapshotReader.collect(app, verifyRootfs = false, cachedRootfsText = snapState.rootfsText)
            ui.post {
                if (!isDestroyed) snapState = next
            }
        }
    }
}

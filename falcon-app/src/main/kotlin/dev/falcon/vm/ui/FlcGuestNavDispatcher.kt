package dev.falcon.vm.ui

import android.content.Context
import dev.falcon.vm.FlcCtlClient
import dev.falcon.vm.FlcGuestService
import org.json.JSONObject
import java.io.File

/**
 * FlcGuestNavDispatcher —— 将返回 / 主页 / 多任务导航按键异步派发给 Guest，
 * 并原子落盘最近一次派发记录供真机核查与状态排查使用。
 */
object FlcGuestNavDispatcher {
    const val KEYCODE_HOME = 3
    const val KEYCODE_BACK = 4
    const val KEYCODE_APP_SWITCH = 187

    fun sendBack(ctx: Context, onResult: ((Int) -> Unit)? = null) =
        dispatchKey(ctx, "back", KEYCODE_BACK, onResult)

    fun sendHome(ctx: Context, onResult: ((Int) -> Unit)? = null) =
        dispatchKey(ctx, "home", KEYCODE_HOME, onResult)

    fun sendRecents(ctx: Context, onResult: ((Int) -> Unit)? = null) =
        dispatchKey(ctx, "recents", KEYCODE_APP_SWITCH, onResult)

    private fun dispatchKey(ctx: Context, action: String, keycode: Int, onResult: ((Int) -> Unit)?) {
        val app = ctx.applicationContext
        Thread({
            val running = FlcGuestService.isRunning()
            val rc = if (running) {
                val cmd = "if [ -x /system/bin/input ]; then /system/bin/input keyevent $keycode; else echo guest_key_$keycode; fi"
                FlcCtlClient.call(app.filesDir.absolutePath, FlcCtlClient.CMD_SH_STDIN, cmd).first
            } else {
                -1
            }
            writeReceipt(app, action, keycode, rc, running)
            onResult?.invoke(rc)
        }, "pc-guest-nav-$action").start()
    }

    private fun writeReceipt(ctx: Context, action: String, keycode: Int, rc: Int, running: Boolean) {
        try {
            val dir = File(ctx.filesDir, "diag").apply { mkdirs() }
            val dst = File(dir, "ui_nav_last.json")
            val tmp = File(dir, "ui_nav_last.json.tmp")
            val body = JSONObject()
                .put("action", action)
                .put("keycode", keycode)
                .put("rc", rc)
                .put("guest_running", running)
                .put("timestamp_ms", System.currentTimeMillis())
                .toString()
            tmp.writeText(body, Charsets.UTF_8)
            if (!tmp.renameTo(dst)) {
                dst.writeText(body, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Throwable) {}
    }
}

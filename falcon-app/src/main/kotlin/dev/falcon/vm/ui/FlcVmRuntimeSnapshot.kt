package dev.falcon.vm.ui

import android.content.Context
import android.system.Os
import android.system.OsConstants
import dev.falcon.vm.FlcCtlClient
import dev.falcon.vm.FlcGuestService
import dev.falcon.vm.FlcPhoneInjectionAnalyzer
import dev.falcon.vm.FlcPpkDetector
import dev.falcon.vm.FlcRecoveryManager
import dev.falcon.vm.FlcRootfsInstaller
import dev.falcon.vm.FlcSafeMode
import dev.falcon.vm.clone.FlcHostSystemCloner
import dev.falcon.vm.diag.FlcCrashReportBundle
import dev.falcon.vm.fusion.FlcFusionSessionStore
import dev.falcon.vm.ksu.FlcKsuRepository
import dev.falcon.vm.ksu.FlcModuleInstaller
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * FlcVmRuntimeSnapshot —— 汇总宿主机与虚拟机全部真实运行态数据（后台线程采集，零编造字段）。
 * 新增读取 Guest rootfs 的 Android 版本/SDK/Build ID 与真实存储占用拆解。
 */
data class FlcVmRuntimeSnapshot(
    val running: Boolean = false,
    val ready: Boolean = false,
    val initPid: Int = 0,
    val binderdPid: Int = 0,
    val guestPid: Int = 0,
    val backendSelected: String = "-",
    val backendReason: String = "",
    val gvisorPresent: Boolean = false,
    val hostPageSize: Int = 0,
    val gpuBackend: String = "-",
    val gpuRenderer: String = "-",
    val zeroCopy: Boolean = false,
    val sinkMode: String = "-",
    val clampedHz: Int = 0,
    val maxSupportedHz: Int = 120,
    val supportedHzList: List<Int> = listOf(30, 60, 90, 120),
    val framesRendered: Long = 0,
    val framesDropped: Long = 0,
    val framesPresented: Long = 0,
    val crcBad: Int = 0,
    val maxRestoreUs: Long = 0,
    val sinkSwitches: Long = 0,
    val hostVsyncHz: Double = 0.0,
    val vpidLive: Int = 0,
    val vpidZombie: Int = 0,
    val binderTxnTotal: Long = 0,
    val binderTxnFailed: Long = 0,
    val ppkState: String = "UNKNOWN",
    val ppkSource: String = "",
    val rootfsText: String = "rootfs: checking...",
    val guestAndroidRelease: String = "",
    val guestSdkInt: String = "",
    val guestBuildId: String = "",
    val guestArch: String = "arm64-v8a",
    val gateError: String = "",
    val safeModeEnabled: Boolean = false,
    val memTotalMb: Long = 0,
    val memAvailMb: Long = 0,
    val memTierLabel: String = "-",
    val fusionCount: Int = 0,
    val fusionActiveId: Int = 0,
    val fusionSessions: List<FlcFusionSessionStore.FusionSession> = emptyList(),
    val ksuRuleCount: Int = 0,
    val ksuLegacyPrctl: Boolean = false,
    val ksuProfiles: List<FlcKsuRepository.KsuProfile> = emptyList(),
    val moduleCount: Int = 0,
    val moduleEnabledCount: Int = 0,
    val modules: List<FlcModuleInstaller.ModuleInfo> = emptyList(),
    val backupCount: Int = 0,
    val coldBootOkCount: Int = 0,
    val backups: List<FlcRecoveryManager.BackupInfo> = emptyList(),
    val phoneInjCount: Int = 0,
    val phoneInjActive: Boolean = false,
    val phoneInjEnabled: Boolean = false,
    val cloneStatus: String = "NONE",
    val cloneClosureCount: Int = 0,
    val diagCommitSha: String = "",
    val diagBundleCount: Int = 0,
    val diagLatestFile: String = "",
    val diagLatestFp: String = "",
    val diagLeakBlocked: Boolean = false,
    val storageBreakdown: FlcVmStorageTools.StorageBreakdown = FlcVmStorageTools.StorageBreakdown(),
    val guestLogTail: List<String> = emptyList()
)

object FlcVmSnapshotReader {
    private fun readJson(f: File): JSONObject? {
        if (!f.isFile) return null
        return try { JSONObject(f.readText(Charsets.UTF_8)) } catch (_: Throwable) { null }
    }

    private fun readMemInfoMb(): Pair<Long, Long> {
        return try {
            var totalKb = 0L
            var availKb = 0L
            File("/proc/meminfo").forEachLine { line ->
                if (line.startsWith("MemTotal:")) {
                    totalKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                } else if (line.startsWith("MemAvailable:")) {
                    availKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                }
            }
            Pair(totalKb / 1024L, availKb / 1024L)
        } catch (_: Throwable) {
            Pair(0L, 0L)
        }
    }

    private fun memTierForMb(totalMb: Long): String {
        if (totalMb <= 0L) return "-"
        return when {
            totalMb <= 6144L -> "low_6g"
            totalMb <= 10240L -> "balanced_8g"
            else -> "flagship_12g"
        }
    }

    private fun readBuildProps(rootfsDir: File): Triple<String, String, String> {
        val propFile = File(rootfsDir, "system/build.prop")
        if (!propFile.isFile) return Triple("", "", "")
        var rel = ""
        var sdk = ""
        var bid = ""
        return try {
            propFile.forEachLine(Charsets.UTF_8) { raw ->
                val line = raw.trim()
                when {
                    line.startsWith("ro.build.version.release=") -> rel = line.substringAfter('=').trim()
                    line.startsWith("ro.build.version.sdk=") -> sdk = line.substringAfter('=').trim()
                    line.startsWith("ro.build.id=") -> bid = line.substringAfter('=').trim()
                }
            }
            Triple(rel, sdk, bid)
        } catch (_: Throwable) {
            Triple("", "", "")
        }
    }

    private fun readGuestLogTail(f: File, maxLines: Int = 8): List<String> {
        if (!f.isFile) return emptyList()
        return try {
            f.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .takeLast(maxLines)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseHzList(arr: JSONArray?): List<Int> {
        if (arr == null || arr.length() == 0) return emptyList()
        val list = mutableListOf<Int>()
        for (i in 0 until arr.length()) {
            val v = arr.optInt(i, 0)
            if (v > 0) list.add(v)
        }
        return list.distinct().sorted()
    }

    /** 完整采集一次当前真实状态（必须在后台线程调用） */
    fun collect(
        ctx: Context,
        verifyRootfs: Boolean = true,
        cachedRootfsText: String = "rootfs: checking...",
        cachedPpk: FlcPpkDetector.Result? = null,
        cachedStorage: FlcVmStorageTools.StorageBreakdown? = null
    ): FlcVmRuntimeSnapshot {
        val files = ctx.filesDir
        val diagDir = File(files, "diag")
        val runDir = File(files, "run")

        val running = FlcGuestService.isRunning()
        val pids = readJson(File(runDir, "pids.json"))
        val backend = readJson(File(diagDir, "backend.json"))
        val gpuBe = readJson(File(diagDir, "gpu_backend.json"))
        val gpuSlot = readJson(File(diagDir, "gpu_slot_stats.json"))
        val pace = readJson(File(diagDir, "display_pace.json"))
        val vpid = readJson(File(diagDir, "vpid.json"))
        val binderd = readJson(File(diagDir, "binderd.json"))
        val gateJson = readJson(File(diagDir, "rootfs_gate.json"))

        var gateError = gateJson?.optString("gate_error", "") ?: ""
        if (running && gateError.isEmpty()) {
            try {
                val (st, body) = FlcCtlClient.call(files.absolutePath, FlcCtlClient.CMD_STATUS)
                if (st == 0) {
                    val m = Regex("\"gate\"\\s*:\\s*\"([^\"]*)\"").find(body)
                    if (m != null) gateError = m.groupValues[1]
                }
            } catch (_: Throwable) {}
        }

        val pageSize = try { Os.sysconf(OsConstants._SC_PAGESIZE).toInt() } catch (_: Throwable) { 0 }
        val (totalMb, availMb) = readMemInfoMb()
        val ppk = cachedPpk ?: FlcPpkDetector.detect(ctx)
        val rootfsText = if (verifyRootfs) {
            try { FlcRootfsInstaller.verifyRootfs(ctx) } catch (t: Throwable) { "rootfs check failed: $t" }
        } else {
            cachedRootfsText
        }
        val (guestRel, guestSdk, guestBid) = readBuildProps(FlcRootfsInstaller.rootfsDir(ctx))

        val supportedHz = parseHzList(pace?.optJSONArray("supported_hz_list"))
            .ifEmpty {
                val cap = gpuSlot?.optInt("max_supported_hz", 0)?.takeIf { it > 0 } ?: 120
                listOf(30, 60, 90, 120).filter { it <= cap }
            }
        val maxHz = (pace?.optInt("max_supported_hz", 0) ?: 0)
            .takeIf { it > 0 }
            ?: (gpuSlot?.optInt("max_supported_hz", 0) ?: 0).takeIf { it > 0 }
            ?: (supportedHz.maxOrNull() ?: 120)

        val fusionSnap = try { FlcFusionSessionStore.list(ctx) } catch (_: Throwable) {
            FlcFusionSessionStore.FusionSnapshot(false, -1, 4, 0, 0, 0L, 0, false, emptyList(), "unavailable", "")
        }
        val ksuPolicy = try { FlcKsuRepository.load(ctx) } catch (_: Throwable) { FlcKsuRepository.KsuPolicy() }
        val mods = try { FlcModuleInstaller.listModules(ctx) } catch (_: Throwable) { emptyList() }
        val retention = try { FlcRecoveryManager.loadRetention(ctx) } catch (_: Throwable) {
            FlcRecoveryManager.RetentionState()
        }
        val piObj = try { JSONObject(FlcPhoneInjectionAnalyzer.statusJson(ctx)) } catch (_: Throwable) { JSONObject() }
        val cloneObj = try { JSONObject(FlcHostSystemCloner.statusJson(ctx)) } catch (_: Throwable) { JSONObject() }
        val diagObj = try { JSONObject(FlcCrashReportBundle.statusJson(ctx)) } catch (_: Throwable) { JSONObject() }
        val storage = cachedStorage ?: try {
            FlcVmStorageTools.computeBreakdown(ctx)
        } catch (_: Throwable) {
            FlcVmStorageTools.StorageBreakdown()
        }

        return FlcVmRuntimeSnapshot(
            running = running,
            ready = running && (pids?.optInt("ready", 0) == 1),
            initPid = pids?.optInt("init_pid", 0) ?: 0,
            binderdPid = pids?.optInt("binderd_pid", 0) ?: 0,
            guestPid = pids?.optInt("guest_pid", 0) ?: 0,
            backendSelected = backend?.optString("selected", "-") ?: "-",
            backendReason = backend?.optString("reason", "") ?: "",
            gvisorPresent = backend?.optBoolean("gvisor_bin_present", false) ?: false,
            hostPageSize = backend?.optInt("host_page_size", pageSize) ?: pageSize,
            gpuBackend = gpuBe?.optString("backend", gpuSlot?.optString("backend", "-") ?: "-") ?: "-",
            gpuRenderer = gpuSlot?.optString("renderer", "-") ?: "-",
            zeroCopy = gpuBe?.optBoolean("zero_copy", false) ?: false,
            sinkMode = gpuBe?.optString("sink_mode", gpuSlot?.optString("sink_mode", "-") ?: "-") ?: "-",
            clampedHz = pace?.optInt("clamped_hz", gpuBe?.optInt("pace_clamped_hz", 0) ?: 0) ?: 0,
            maxSupportedHz = maxHz,
            supportedHzList = supportedHz,
            framesRendered = gpuSlot?.optLong("frames_rendered", 0L) ?: 0L,
            framesDropped = gpuSlot?.optLong("frames_dropped", 0L) ?: 0L,
            framesPresented = gpuBe?.optLong("frames_presented", 0L) ?: 0L,
            crcBad = gpuBe?.optInt("crc_bad", 0) ?: 0,
            maxRestoreUs = gpuSlot?.optLong("max_display_restore_us", 0L) ?: 0L,
            sinkSwitches = gpuSlot?.optLong("sink_switches", 0L) ?: 0L,
            hostVsyncHz = pace?.optDouble("host_vsync_hz", 0.0) ?: 0.0,
            vpidLive = vpid?.optInt("live", 0) ?: 0,
            vpidZombie = vpid?.optInt("zombie", 0) ?: 0,
            binderTxnTotal = binderd?.optLong("txn_total", 0L) ?: 0L,
            binderTxnFailed = binderd?.optLong("txn_failed", 0L) ?: 0L,
            ppkState = ppk.state,
            ppkSource = ppk.source,
            rootfsText = rootfsText,
            guestAndroidRelease = guestRel,
            guestSdkInt = guestSdk,
            guestBuildId = guestBid,
            gateError = gateError,
            safeModeEnabled = FlcSafeMode.isEnabled(ctx),
            memTotalMb = totalMb,
            memAvailMb = availMb,
            memTierLabel = memTierForMb(totalMb),
            fusionCount = fusionSnap.count,
            fusionActiveId = fusionSnap.activeSessionId,
            fusionSessions = fusionSnap.sessions,
            ksuRuleCount = ksuPolicy.profiles.size,
            ksuLegacyPrctl = ksuPolicy.legacyPrctl,
            ksuProfiles = ksuPolicy.profiles,
            moduleCount = mods.size,
            moduleEnabledCount = mods.count { it.enabled },
            modules = mods,
            backupCount = retention.backups.size,
            coldBootOkCount = retention.successfulColdBoots,
            backups = retention.backups,
            phoneInjCount = piObj.optInt("entryCount", 0),
            phoneInjActive = piObj.optBoolean("active", false),
            phoneInjEnabled = piObj.optBoolean("enabled", false),
            cloneStatus = cloneObj.optString("status", "NONE"),
            cloneClosureCount = cloneObj.optInt("closureFileCount", 0),
            diagCommitSha = diagObj.optString("gitCommitSha", ""),
            diagBundleCount = diagObj.optInt("bundleCount", 0),
            diagLatestFile = diagObj.optString("latestFile", ""),
            diagLatestFp = diagObj.optString("latestFingerprint", ""),
            diagLeakBlocked = diagObj.optBoolean("lastLeakBlocked", false),
            storageBreakdown = storage,
            guestLogTail = readGuestLogTail(File(files, "logs/guest.log"))
        )
    }
}

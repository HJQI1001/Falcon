package dev.falcon.vm.ui

import android.content.Context
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * FlcVmConfigStore —— 全局与实例本地配置原子存储（files/config/vm_config.json 与 device_mapping.json）。
 * 覆盖显示参数（默认 120Hz）、悬浮球与顶边防冲突、网络/代理/端口映射、剪贴板与完整硬件设备映射；
 * 所有输入均执行严格合法性校验，仅保存在 App 私有目录（0600）。
 */
object FlcVmConfigStore {
    private const val CFG_DIR = "config"
    private const val VM_CFG_FILE = "vm_config.json"
    private const val DEV_MAP_FILE = "device_mapping.json"
    private const val NET_RUN_FILE = "run/guest_net_prefs.json"

    private val MAC_RE = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")
    private val HOST_RE = Regex("^[A-Za-z0-9._:-]{1,128}$")
    private val DIGITS_3 = Regex("^[0-9]{3}$")
    private val DIGITS_2_3 = Regex("^[0-9]{2,3}$")

    enum class MappingMode(val key: String, val label: String) {
        HOST("host", "宿主机透传"),
        VIRTUAL("virtual", "虚拟设备"),
        DISABLED("disabled", "禁用");

        companion object {
            fun fromKey(v: String?): MappingMode =
                entries.firstOrNull { it.key == v } ?: HOST
        }
    }

    data class PortMappingRule(
        val id: String,
        val protocol: String = "TCP",
        val hostPort: Int = 8080,
        val guestPort: Int = 8080,
        val allowLan: Boolean = false,
        val enabled: Boolean = true
    )

    data class DeviceMappingConfig(
        val batteryMode: MappingMode = MappingMode.VIRTUAL,
        val batteryLevel: Int = 86,
        val batteryCharging: Boolean = false,
        val batteryTempC: Int = 29,
        val wifiMode: MappingMode = MappingMode.VIRTUAL,
        val wifiSsid: String = "FalconWiFi",
        val wifiBssid: String = "02:00:00:00:01:02",
        val wifiFreqMhz: Int = 5180,
        val wifiRssi: Int = -52,
        val cellularMode: MappingMode = MappingMode.VIRTUAL,
        val cellOperator: String = "FalconNet",
        val cellMcc: String = "460",
        val cellMnc: String = "01",
        val cellRat: String = "5G_NR",
        val cellDbm: Int = -82,
        val bluetoothMode: MappingMode = MappingMode.DISABLED,
        val btName: String = "Falcon-BT",
        val btMac: String = "02:00:00:00:03:04",
        val locationMode: MappingMode = MappingMode.VIRTUAL,
        val gpsLat: Double = 39.9042,
        val gpsLon: Double = 116.4074,
        val gpsAltM: Double = 45.0,
        val gpsAccM: Double = 8.0,
        val cameraMode: MappingMode = MappingMode.DISABLED,
        val microphoneMode: MappingMode = MappingMode.HOST,
        val sensorsMode: MappingMode = MappingMode.HOST,
        val vibratorMode: MappingMode = MappingMode.HOST
    )

    data class VmConfig(
        val instanceName: String = "Android 17 主实例",
        val resolutionPreset: String = "720x1280",
        val customWidth: Int = 720,
        val customHeight: Int = 1280,
        val dpi: Int = 320,
        val refreshHz: Int = FlcUiPreferences.DEFAULT_REFRESH_HZ,
        val displayScalePct: Int = 100,
        val statusBarHeightDp: Int = 28,
        val bottomGestureOptimize: Boolean = true,
        val keepScreenOn: Boolean = true,
        val gpuBackendPref: String = "auto",
        val audioMuted: Boolean = false,
        val floatingBallEnabled: Boolean = true,
        val floatingBallOpacity: Int = 88,
        val networkEnabled: Boolean = true,
        val proxyEnabled: Boolean = false,
        val proxyHost: String = "",
        val proxyPort: Int = 7890,
        val portMappings: List<PortMappingRule> = emptyList(),
        val sharedClipboard: Boolean = true,
        val selinuxMode: String = "permissive",
        val autoStartOnOpen: Boolean = false,
        val bgFreezeTimeoutSec: Int = 30
    )

    private fun cfgFile(ctx: Context): File = File(File(ctx.filesDir, CFG_DIR), VM_CFG_FILE)
    private fun devMapFile(ctx: Context): File = File(File(ctx.filesDir, CFG_DIR), DEV_MAP_FILE)
    private fun netRunFile(ctx: Context): File = File(ctx.filesDir, NET_RUN_FILE)

    private fun writeAtomic(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp.${android.os.Process.myPid()}")
        FileOutputStream(tmp).use { fos ->
            fos.write(text.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        try { Os.chmod(tmp.absolutePath, 0b110_000_000) } catch (_: Throwable) {}
        if (!tmp.renameTo(target)) {
            target.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** 校验代理地址与端口（启用时 host 必须合法且不含协议头） */
    fun validateProxy(host: String, port: Int): String? {
        val h = host.trim()
        if (h.isEmpty()) return "代理主机不能为空"
        if (h.contains("://") || h.contains("/") || h.contains(" ")) return "请填写纯主机或 IP（不含协议前缀）"
        if (!HOST_RE.matches(h)) return "代理主机包含非法字符"
        if (port !in 1..65535) return "代理端口须在 1..65535 范围内"
        return null
    }

    /** 校验端口映射规则，禁止特权宿主端口与同协议冲突 */
    fun validatePortRule(rule: PortMappingRule, existing: List<PortMappingRule>): String? {
        val proto = rule.protocol.uppercase()
        if (proto != "TCP" && proto != "UDP") return "协议仅支持 TCP 或 UDP"
        if (rule.hostPort !in 1024..65535) return "宿主端口须在 1024..65535 范围内"
        if (rule.guestPort !in 1..65535) return "虚拟机端口须在 1..65535 范围内"
        val dup = existing.any {
            it.id != rule.id && it.protocol.equals(proto, ignoreCase = true) && it.hostPort == rule.hostPort
        }
        if (dup) return "$proto 宿主端口 ${rule.hostPort} 已存在映射"
        return null
    }

    /** 校验全量虚拟硬件映射字段范围 */
    fun validateDeviceMapping(m: DeviceMappingConfig): String? {
        if (m.batteryLevel !in 0..100) return "电量须在 0..100 之间"
        if (m.batteryTempC !in 15..55) return "电池温度须在 15..55°C 之间"
        if (m.wifiMode == MappingMode.VIRTUAL) {
            if (m.wifiSsid.isBlank() || m.wifiSsid.length > 32) return "Wi-Fi SSID 长度须为 1..32"
            if (!MAC_RE.matches(m.wifiBssid)) return "Wi-Fi BSSID 格式须为 XX:XX:XX:XX:XX:XX"
            if (m.wifiFreqMhz !in 2412..5825) return "Wi-Fi 频率须在 2412..5825 MHz 之间"
            if (m.wifiRssi !in -100..-20) return "Wi-Fi 信号强度须在 -100..-20 dBm 之间"
        }
        if (m.cellularMode == MappingMode.VIRTUAL) {
            if (m.cellOperator.isBlank() || m.cellOperator.length > 24) return "运营商名称长度须为 1..24"
            if (!DIGITS_3.matches(m.cellMcc)) return "MCC 须为 3 位数字"
            if (!DIGITS_2_3.matches(m.cellMnc)) return "MNC 须为 2..3 位数字"
            if (m.cellRat !in setOf("5G_NR", "LTE", "WCDMA")) return "网络制式无效"
            if (m.cellDbm !in -120..-50) return "蜂窝信号须在 -120..-50 dBm 之间"
        }
        if (m.bluetoothMode == MappingMode.VIRTUAL) {
            if (m.btName.isBlank() || m.btName.length > 32) return "蓝牙名称长度须为 1..32"
            if (!MAC_RE.matches(m.btMac)) return "蓝牙地址格式须为 XX:XX:XX:XX:XX:XX"
        }
        if (m.locationMode == MappingMode.VIRTUAL) {
            if (m.gpsLat !in -90.0..90.0) return "纬度须在 -90..90 之间"
            if (m.gpsLon !in -180.0..180.0) return "经度须在 -180..180 之间"
            if (m.gpsAccM !in 1.0..100.0) return "定位精度须在 1..100 米之间"
        }
        return null
    }

    fun loadConfig(ctx: Context): VmConfig {
        val f = cfgFile(ctx)
        if (!f.isFile) return VmConfig(refreshHz = FlcUiPreferences.getPreferredRefreshHz(ctx))
        return try {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            val rules = mutableListOf<PortMappingRule>()
            val arr = o.optJSONArray("portMappings") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                rules.add(
                    PortMappingRule(
                        id = it.optString("id", "pm_$i"),
                        protocol = it.optString("protocol", "TCP"),
                        hostPort = it.optInt("hostPort", 8080),
                        guestPort = it.optInt("guestPort", 8080),
                        allowLan = it.optBoolean("allowLan", false),
                        enabled = it.optBoolean("enabled", true)
                    )
                )
            }
            VmConfig(
                instanceName = o.optString("instanceName", "Android 17 主实例").ifBlank { "Android 17 主实例" },
                resolutionPreset = o.optString("resolutionPreset", "720x1280"),
                customWidth = o.optInt("customWidth", 720).coerceIn(480, 2160),
                customHeight = o.optInt("customHeight", 1280).coerceIn(640, 3840),
                dpi = o.optInt("dpi", 320).coerceIn(160, 640),
                refreshHz = o.optInt("refreshHz", FlcUiPreferences.DEFAULT_REFRESH_HZ).let {
                    if (it <= 0) FlcUiPreferences.DEFAULT_REFRESH_HZ else it
                },
                displayScalePct = o.optInt("displayScalePct", 100).coerceIn(75, 125),
                statusBarHeightDp = o.optInt("statusBarHeightDp", 28).coerceIn(0, 56),
                bottomGestureOptimize = o.optBoolean("bottomGestureOptimize", true),
                keepScreenOn = o.optBoolean("keepScreenOn", true),
                gpuBackendPref = o.optString("gpuBackendPref", "auto"),
                audioMuted = o.optBoolean("audioMuted", false),
                floatingBallEnabled = o.optBoolean("floatingBallEnabled", true),
                floatingBallOpacity = o.optInt("floatingBallOpacity", 88).coerceIn(40, 100),
                networkEnabled = o.optBoolean("networkEnabled", true),
                proxyEnabled = o.optBoolean("proxyEnabled", false),
                proxyHost = o.optString("proxyHost", ""),
                proxyPort = o.optInt("proxyPort", 7890).coerceIn(1, 65535),
                portMappings = rules,
                sharedClipboard = o.optBoolean("sharedClipboard", true),
                selinuxMode = o.optString("selinuxMode", "permissive"),
                autoStartOnOpen = o.optBoolean("autoStartOnOpen", false),
                bgFreezeTimeoutSec = o.optInt("bgFreezeTimeoutSec", 30).coerceIn(5, 300)
            )
        } catch (_: Throwable) {
            VmConfig(refreshHz = FlcUiPreferences.getPreferredRefreshHz(ctx))
        }
    }

    /** 原子落盘配置并同步冷启动网络偏好摘要 */
    fun saveConfig(ctx: Context, cfg: VmConfig): Boolean {
        return try {
            val rulesArr = JSONArray()
            for (r in cfg.portMappings) {
                rulesArr.put(
                    JSONObject()
                        .put("id", r.id)
                        .put("protocol", r.protocol.uppercase())
                        .put("hostPort", r.hostPort)
                        .put("guestPort", r.guestPort)
                        .put("allowLan", r.allowLan)
                        .put("enabled", r.enabled)
                )
            }
            val obj = JSONObject()
                .put("schemaVersion", 1)
                .put("instanceName", cfg.instanceName.trim().take(32).ifEmpty { "Android 17 主实例" })
                .put("resolutionPreset", cfg.resolutionPreset)
                .put("customWidth", cfg.customWidth.coerceIn(480, 2160))
                .put("customHeight", cfg.customHeight.coerceIn(640, 3840))
                .put("dpi", cfg.dpi.coerceIn(160, 640))
                .put("refreshHz", cfg.refreshHz.coerceIn(30, 185))
                .put("displayScalePct", cfg.displayScalePct.coerceIn(75, 125))
                .put("statusBarHeightDp", cfg.statusBarHeightDp.coerceIn(0, 56))
                .put("bottomGestureOptimize", cfg.bottomGestureOptimize)
                .put("keepScreenOn", cfg.keepScreenOn)
                .put("gpuBackendPref", cfg.gpuBackendPref)
                .put("audioMuted", cfg.audioMuted)
                .put("floatingBallEnabled", cfg.floatingBallEnabled)
                .put("floatingBallOpacity", cfg.floatingBallOpacity.coerceIn(40, 100))
                .put("networkEnabled", cfg.networkEnabled)
                .put("proxyEnabled", cfg.proxyEnabled)
                .put("proxyHost", cfg.proxyHost.trim())
                .put("proxyPort", cfg.proxyPort.coerceIn(1, 65535))
                .put("portMappings", rulesArr)
                .put("sharedClipboard", cfg.sharedClipboard)
                .put("selinuxMode", cfg.selinuxMode)
                .put("autoStartOnOpen", cfg.autoStartOnOpen)
                .put("bgFreezeTimeoutSec", cfg.bgFreezeTimeoutSec.coerceIn(5, 300))
                .put("updatedAtMs", System.currentTimeMillis())
            writeAtomic(cfgFile(ctx), obj.toString(2) + "\n")
            val netSummary = JSONObject()
                .put("networkEnabled", cfg.networkEnabled)
                .put("proxyEnabled", cfg.proxyEnabled)
                .put("proxyHost", cfg.proxyHost.trim())
                .put("proxyPort", cfg.proxyPort.coerceIn(1, 65535))
                .put("portMappings", rulesArr)
                .put("sharedClipboard", cfg.sharedClipboard)
                .toString(2) + "\n"
            writeAtomic(netRunFile(ctx), netSummary)
            FlcUiPreferences.setPreferredRefreshHz(ctx, cfg.refreshHz)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun resetConfig(ctx: Context): VmConfig {
        val def = VmConfig()
        saveConfig(ctx, def)
        return def
    }

    fun loadDeviceMapping(ctx: Context): DeviceMappingConfig {
        val f = devMapFile(ctx)
        if (!f.isFile) return DeviceMappingConfig()
        return try {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            DeviceMappingConfig(
                batteryMode = MappingMode.fromKey(o.optString("batteryMode", "virtual")),
                batteryLevel = o.optInt("batteryLevel", 86).coerceIn(0, 100),
                batteryCharging = o.optBoolean("batteryCharging", false),
                batteryTempC = o.optInt("batteryTempC", 29).coerceIn(15, 55),
                wifiMode = MappingMode.fromKey(o.optString("wifiMode", "virtual")),
                wifiSsid = o.optString("wifiSsid", "FalconWiFi"),
                wifiBssid = o.optString("wifiBssid", "02:00:00:00:01:02"),
                wifiFreqMhz = o.optInt("wifiFreqMhz", 5180).coerceIn(2412, 5825),
                wifiRssi = o.optInt("wifiRssi", -52).coerceIn(-100, -20),
                cellularMode = MappingMode.fromKey(o.optString("cellularMode", "virtual")),
                cellOperator = o.optString("cellOperator", "FalconNet"),
                cellMcc = o.optString("cellMcc", "460"),
                cellMnc = o.optString("cellMnc", "01"),
                cellRat = o.optString("cellRat", "5G_NR"),
                cellDbm = o.optInt("cellDbm", -82).coerceIn(-120, -50),
                bluetoothMode = MappingMode.fromKey(o.optString("bluetoothMode", "disabled")),
                btName = o.optString("btName", "Falcon-BT"),
                btMac = o.optString("btMac", "02:00:00:00:03:04"),
                locationMode = MappingMode.fromKey(o.optString("locationMode", "virtual")),
                gpsLat = o.optDouble("gpsLat", 39.9042).coerceIn(-90.0, 90.0),
                gpsLon = o.optDouble("gpsLon", 116.4074).coerceIn(-180.0, 180.0),
                gpsAltM = o.optDouble("gpsAltM", 45.0),
                gpsAccM = o.optDouble("gpsAccM", 8.0).coerceIn(1.0, 100.0),
                cameraMode = MappingMode.fromKey(o.optString("cameraMode", "disabled")),
                microphoneMode = MappingMode.fromKey(o.optString("microphoneMode", "host")),
                sensorsMode = MappingMode.fromKey(o.optString("sensorsMode", "host")),
                vibratorMode = MappingMode.fromKey(o.optString("vibratorMode", "host"))
            )
        } catch (_: Throwable) {
            DeviceMappingConfig()
        }
    }

    /** 校验并原子保存完整设备映射 JSON，供后续 HAL 接入直接读取 */
    fun saveDeviceMapping(ctx: Context, m: DeviceMappingConfig): String? {
        val err = validateDeviceMapping(m)
        if (err != null) return err
        return try {
            val obj = JSONObject()
                .put("schemaVersion", 1)
                .put("batteryMode", m.batteryMode.key)
                .put("batteryLevel", m.batteryLevel)
                .put("batteryCharging", m.batteryCharging)
                .put("batteryTempC", m.batteryTempC)
                .put("wifiMode", m.wifiMode.key)
                .put("wifiSsid", m.wifiSsid.trim())
                .put("wifiBssid", m.wifiBssid.trim().uppercase())
                .put("wifiFreqMhz", m.wifiFreqMhz)
                .put("wifiRssi", m.wifiRssi)
                .put("cellularMode", m.cellularMode.key)
                .put("cellOperator", m.cellOperator.trim())
                .put("cellMcc", m.cellMcc.trim())
                .put("cellMnc", m.cellMnc.trim())
                .put("cellRat", m.cellRat)
                .put("cellDbm", m.cellDbm)
                .put("bluetoothMode", m.bluetoothMode.key)
                .put("btName", m.btName.trim())
                .put("btMac", m.btMac.trim().uppercase())
                .put("locationMode", m.locationMode.key)
                .put("gpsLat", m.gpsLat)
                .put("gpsLon", m.gpsLon)
                .put("gpsAltM", m.gpsAltM)
                .put("gpsAccM", m.gpsAccM)
                .put("cameraMode", m.cameraMode.key)
                .put("microphoneMode", m.microphoneMode.key)
                .put("sensorsMode", m.sensorsMode.key)
                .put("vibratorMode", m.vibratorMode.key)
                .put("updatedAtMs", System.currentTimeMillis())
            writeAtomic(devMapFile(ctx), obj.toString(2) + "\n")
            null
        } catch (t: Throwable) {
            "保存设备映射失败：${t.message ?: t.javaClass.simpleName}"
        }
    }
}

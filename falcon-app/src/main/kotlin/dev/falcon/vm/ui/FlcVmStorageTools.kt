package dev.falcon.vm.ui

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * FlcVmStorageTools —— 真实存储空间分析、本地 ROM/GSI 镜像魔数校验、SAF 暂存拷贝、
 * 运行日志读取与安全缓存清理工具（绝不触碰 rootfs、模块与 KSU 策略）。
 */
object FlcVmStorageTools {
    private const val MIN_FREE_BYTES = 128L * 1024L * 1024L
    private const val MAX_STAGE_BYTES = 128L * 1024L * 1024L
    private const val MAGIC_PROBE_LEN = 1200

    data class StorageBreakdown(
        val rootfsBytes: Long = 0L,
        val modulesBytes: Long = 0L,
        val snapshotsBytes: Long = 0L,
        val logsBytes: Long = 0L,
        val diagBytes: Long = 0L,
        val cacheBytes: Long = 0L,
        val hostFreeBytes: Long = 0L,
        val lowSpaceWarning: Boolean = false
    ) {
        val totalUsedBytes: Long
            get() = rootfsBytes + modulesBytes + snapshotsBytes + logsBytes + diagBytes + cacheBytes
    }

    data class RomInspectResult(
        val ok: Boolean,
        val displayName: String,
        val sizeBytes: Long,
        val formatLabel: String,
        val hostFreeBytes: Long,
        val canStage: Boolean,
        val detail: String
    )

    private fun dirSize(target: File): Long {
        if (!target.exists()) return 0L
        if (target.isFile) return target.length()
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(target)
        var visited = 0
        while (stack.isNotEmpty() && visited < 12000) {
            val cur = stack.removeLast()
            visited++
            val children = cur.listFiles() ?: continue
            for (c in children) {
                if (c.isFile) {
                    total += c.length()
                } else if (c.isDirectory) {
                    stack.addLast(c)
                }
            }
        }
        return total
    }

    private fun hostFreeBytes(dir: File): Long {
        return try {
            val st = StatFs(dir.absolutePath)
            st.availableBytes
        } catch (_: Throwable) {
            0L
        }
    }

    /** 统计 App 私有目录各类资产真实体积（须在后台线程调用） */
    fun computeBreakdown(ctx: Context): StorageBreakdown {
        val f = ctx.filesDir
        val rootfs = dirSize(File(f, "guest"))
        val mods = dirSize(File(f, "modules"))
        val snaps = dirSize(File(f, "instances/default/txn"))
        val logs = dirSize(File(f, "logs"))
        val diag = dirSize(File(f, "diag"))
        val cache = dirSize(File(ctx.cacheDir, "diag_exports")) +
            dirSize(File(ctx.cacheDir, "share_staging")) +
            dirSize(File(ctx.cacheDir, "import_staging"))
        val free = hostFreeBytes(f)
        return StorageBreakdown(
            rootfsBytes = rootfs,
            modulesBytes = mods,
            snapshotsBytes = snaps,
            logsBytes = logs,
            diagBytes = diag,
            cacheBytes = cache,
            hostFreeBytes = free,
            lowSpaceWarning = free in 1 until MIN_FREE_BYTES
        )
    }

    private fun detectFormat(head: ByteArray, len: Int): String {
        if (len >= 4) {
            val b0 = head[0].toInt() and 0xFF
            val b1 = head[1].toInt() and 0xFF
            val b2 = head[2].toInt() and 0xFF
            val b3 = head[3].toInt() and 0xFF
            if (b0 == 0x50 && b1 == 0x4B && b2 == 0x03 && b3 == 0x04) return "ZIP 归档 (GSI / 模块包)"
            if (b0 == 0x3A && b1 == 0xFF && b2 == 0x26 && b3 == 0xED) return "Android Sparse 镜像"
            if (b0 == 0x28 && b1 == 0xB5 && b2 == 0x2F && b3 == 0xFD) return "Zstandard 压缩归档"
            if (b0 == 0x1F && b1 == 0x8B) return "GZIP 压缩归档"
            if (len >= 6 && b0 == 0xFD && b1 == 0x37 && b2 == 0x7A && b3 == 0x58 &&
                (head[4].toInt() and 0xFF) == 0x5A && (head[5].toInt() and 0xFF) == 0x00
            ) return "XZ 压缩镜像"
        }
        if (len >= 1028) {
            val m0 = head[1024].toInt() and 0xFF
            val m1 = head[1025].toInt() and 0xFF
            val m2 = head[1026].toInt() and 0xFF
            val m3 = head[1027].toInt() and 0xFF
            if (m0 == 0xE2 && m1 == 0xE1 && m2 == 0xF5 && m3 == 0xE0) return "EROFS 只读系统镜像"
        }
        if (len >= 1082) {
            val e0 = head[1080].toInt() and 0xFF
            val e1 = head[1081].toInt() and 0xFF
            if (e0 == 0x53 && e1 == 0xEF) return "EXT4 文件系统镜像"
        }
        return "未知格式（无法识别镜像文件头）"
    }

    private fun queryDisplayInfo(ctx: Context, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment ?: "image.bin"
        var size = -1L
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        } catch (_: Throwable) {}
        return Pair(name, size)
    }

    /** 校验本地 ROM/GSI 镜像头部魔数与宿主剩余空间，并记录最近一次检查报告 */
    fun inspectLocalImageUri(ctx: Context, uri: Uri): RomInspectResult {
        val (name, reportedSize) = queryDisplayInfo(ctx, uri)
        val free = hostFreeBytes(ctx.filesDir)
        val head = ByteArray(MAGIC_PROBE_LEN)
        var readLen = 0
        try {
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                while (readLen < MAGIC_PROBE_LEN) {
                    val r = ins.read(head, readLen, MAGIC_PROBE_LEN - readLen)
                    if (r <= 0) break
                    readLen += r
                }
            } ?: return RomInspectResult(false, name, reportedSize, "读取失败", free, false, "无法打开所选文件流")
        } catch (t: Throwable) {
            return RomInspectResult(false, name, reportedSize, "读取异常", free, false, t.message ?: "无法读取文件")
        }
        val fmt = detectFormat(head, readLen)
        val known = !fmt.startsWith("未知格式")
        val hasSpace = free >= MIN_FREE_BYTES && (reportedSize <= 0L || free >= reportedSize / 2L + MIN_FREE_BYTES)
        val detail = when {
            !known -> "文件头未命中 ZIP/Sparse/EXT4/EROFS/Zstd/XZ 特征，已拒绝导入"
            !hasSpace -> "宿主可用空间不足（需保留至少 128 MiB 缓冲）"
            else -> "文件头校验通过；当前引擎已就绪运行本地 rootfs，完整镜像自动解包导入将于后续版本开放"
        }
        val res = RomInspectResult(
            ok = known,
            displayName = name,
            sizeBytes = reportedSize.coerceAtLeast(0L),
            formatLabel = fmt,
            hostFreeBytes = free,
            canStage = known && hasSpace,
            detail = detail
        )
        try {
            val out = File(File(ctx.filesDir, "config").apply { mkdirs() }, "last_rom_inspect.json")
            out.writeText(
                JSONObject()
                    .put("name", res.displayName)
                    .put("sizeBytes", res.sizeBytes)
                    .put("format", res.formatLabel)
                    .put("ok", res.ok)
                    .put("canStage", res.canStage)
                    .put("hostFreeBytes", res.hostFreeBytes)
                    .put("timestampMs", System.currentTimeMillis())
                    .toString(2) + "\n",
                Charsets.UTF_8
            )
        } catch (_: Throwable) {}
        return res
    }

    /** 将 SAF 选中的模块 ZIP 或 APK 安全拷贝至 cache/import_staging/（严格体积上限保护） */
    fun stageUriToTempFile(ctx: Context, uri: Uri, prefix: String, maxBytes: Long = MAX_STAGE_BYTES): File? {
        val dir = File(ctx.cacheDir, "import_staging").apply { mkdirs() }
        val (rawName, _) = queryDisplayInfo(ctx, uri)
        val safe = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48).ifEmpty { "item.bin" }
        val dst = File(dir, "${prefix}_${System.currentTimeMillis()}_$safe")
        return try {
            var total = 0L
            val buf = ByteArray(16384)
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                FileOutputStream(dst).use { fos ->
                    while (true) {
                        val r = ins.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > maxBytes) {
                            dst.delete()
                            return null
                        }
                        fos.write(buf, 0, r)
                    }
                    fos.fd.sync()
                }
            } ?: return null
            if (total == 0L) {
                dst.delete()
                null
            } else {
                dst
            }
        } catch (_: Throwable) {
            if (dst.exists()) dst.delete()
            null
        }
    }

    /** 读取指定日志源尾部内容供内置日志查看器展示 */
    fun readLogLines(ctx: Context, sourceKey: String, maxLines: Int = 140): String {
        val file = when (sourceKey) {
            "crash" -> File(ctx.filesDir, "diag/last_crash.log")
            "recovery" -> File(ctx.filesDir, "instances/default/txn/recovery-install.log")
            "pace" -> File(ctx.filesDir, "diag/display_pace.json")
            "gpu" -> File(ctx.filesDir, "diag/gpu_slot_stats.json")
            else -> File(ctx.filesDir, "logs/guest.log")
        }
        if (!file.isFile) return "暂无记录（${file.name} 不存在）"
        return try {
            val lines = file.readLines(Charsets.UTF_8)
            if (lines.isEmpty()) "文件为空（${file.name}）" else lines.takeLast(maxLines).joinToString("\n")
        } catch (t: Throwable) {
            "读取失败：${t.message}"
        }
    }

    /** 仅清理导出与导入暂存缓存，绝不删除 rootfs、模块与用户配置 */
    fun clearSafeCaches(ctx: Context): Long {
        val dirs = listOf(
            File(ctx.cacheDir, "diag_exports"),
            File(ctx.cacheDir, "share_staging"),
            File(ctx.cacheDir, "import_staging")
        )
        var freed = 0L
        for (d in dirs) {
            if (d.exists()) {
                freed += dirSize(d)
                d.deleteRecursively()
            }
        }
        return freed
    }

    /** 人类可读字节数格式化 */
    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "${bytes.coerceAtLeast(0L)} B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KiB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MiB", mb)
        return String.format(Locale.US, "%.2f GiB", mb / 1024.0)
    }
}

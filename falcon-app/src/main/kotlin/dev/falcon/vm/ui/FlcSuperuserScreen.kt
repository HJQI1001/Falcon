package dev.falcon.vm.ui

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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.falcon.vm.ksu.FlcKsuRepository

/**
 * FlcSuperuserScreen —— 统一超级用户、模块管理与交互式 Guest 终端视图。
 * 同时供 FlcMainActivity 的“超级用户”选项卡与独立 FlcKsuConsoleActivity 复用。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlcSuperuserScreen(
    snap: FlcVmRuntimeSnapshot,
    selectedSubTab: Int,
    terminalLog: String,
    showBackButton: Boolean = false,
    onBack: () -> Unit = {},
    onSelectSubTab: (Int) -> Unit,
    onSaveKsuPolicy: (FlcKsuRepository.KsuPolicy) -> Unit,
    onSyncKsuNow: () -> Unit,
    onImportModuleZip: () -> Unit,
    onToggleModule: (String, Boolean) -> Unit,
    onUninstallModule: (String) -> Unit,
    onReloadOverlay: () -> Unit,
    onRunShell: (String) -> Unit,
    onRunStatus: () -> Unit,
    onRunLiveDemo: (Int) -> Unit,
    onClearLog: () -> Unit
) {
    val c = LocalFlcColors.current
    var showAddProfileDialog by remember { mutableStateOf(false) }
    var deleteModuleTarget by remember { mutableStateOf<String?>(null) }
    var cmdInput by remember { mutableStateOf("") }

    MiuixFullscreenCanvas {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部标题栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (showBackButton) 8.dp else 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showBackButton) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = c.textPrimary)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "超级用户",
                        color = c.textPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${snap.ksuRuleCount} 条 UID 策略 · ${snap.moduleEnabledCount}/${snap.moduleCount} 模块已启用",
                        color = c.textSecondary,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = onSyncKsuNow) {
                    Icon(Icons.Filled.Refresh, contentDescription = "同步策略", tint = c.textPrimary)
                }
            }

            // 3 段式切换栏
            val tabs = listOf("授权应用", "模块", "终端")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.cardSubtle)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                tabs.forEachIndexed { idx, label ->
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

            if (selectedSubTab == 2) {
                // 终端面板：独立滚动区 + 固定底部输入条
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val activeHz = if (snap.clampedHz > 0) snap.clampedHz else FlcUiPreferences.DEFAULT_REFRESH_HZ
                        ChoiceChipPill("Android 版本", false) {
                            onRunShell("getprop ro.build.version.release; getprop ro.build.version.sdk; getprop ro.build.id")
                        }
                        ChoiceChipPill("${activeHz}Hz 画面测试", false) {
                            onRunLiveDemo(activeHz)
                        }
                        ChoiceChipPill("引擎状态", false) { onRunStatus() }
                        ChoiceChipPill("进程列表", false) { onRunShell("ps -ef | head -n 20") }
                        ChoiceChipPill("清空输出", false) { onClearLog() }
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF0A0D12),
                        border = BorderStroke(0.6.dp, c.divider)
                    ) {
                        Text(
                            text = terminalLog.ifEmpty { "等待执行命令..." },
                            color = Color(0xFFD1D5DB),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = cmdInput,
                            onValueChange = { cmdInput = it },
                            label = { Text("输入 Guest Shell 命令") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val cmd = cmdInput.trim()
                                if (cmd.isNotEmpty()) {
                                    onRunShell(cmd)
                                    cmdInput = ""
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text("执行", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (snap.safeModeEnabled) {
                        FlcCard(containerColor = c.heroWarnBg, borderColor = c.warning.copy(alpha = 0.4f)) {
                            Text(
                                text = "当前处于安全模式，所有 Root 提权与模块 Overlay 层均已暂时抑制（原有配置未删除）。",
                                color = c.heroWarnFg,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }

                    if (selectedSubTab == 0) {
                        FlcCard {
                            FlcSwitchRow(
                                title = "Legacy prctl 兼容模式",
                                subtitle = "默认关闭，仅旧协议探测工具按需开启",
                                checked = snap.ksuLegacyPrctl,
                                onCheckedChange = { en ->
                                    onSaveKsuPolicy(
                                        FlcKsuRepository.KsuPolicy(
                                            legacyPrctl = en,
                                            profiles = snap.ksuProfiles
                                        )
                                    )
                                }
                            )
                            MiuixDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { showAddProfileDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("添加 UID 授权", fontSize = 13.sp)
                                }
                                OutlinedButton(
                                    onClick = onSyncKsuNow,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(0.8.dp, c.divider)
                                ) {
                                    Text("重新同步", color = c.textPrimary, fontSize = 13.sp)
                                }
                            }
                        }

                        FlcSectionHeader(title = "已保存 UID 策略", trailing = "零磁盘 su · 纯宿主管控")
                        if (snap.ksuProfiles.isEmpty()) {
                            FlcCard {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text("暂无授权应用", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("Guest 磁盘不放置 su 二进制；如需授权，请点击上方按钮添加目标 UID。", color = c.textSecondary, fontSize = 12.sp)
                                }
                            }
                        } else {
                            snap.ksuProfiles.forEach { prof ->
                                val allowSu = (prof.flags and FlcKsuRepository.FLAG_ALLOW_SU) != 0
                                val umountMod = (prof.flags and FlcKsuRepository.FLAG_UMOUNT_MODULES) != 0
                                FlcCard {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            MiuixPill("UID ${prof.uid}", c.accent, c.accentSoft)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = prof.packageName.ifEmpty { "uid_${prof.uid}" },
                                                    color = c.textPrimary,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "目标 ${prof.targetUid}:${prof.targetGid} · ${prof.selinuxDomain}",
                                                    color = c.textSecondary,
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }
                                            IconButton(onClick = {
                                                val kept = snap.ksuProfiles.filterNot { it.uid == prof.uid }
                                                onSaveKsuPolicy(FlcKsuRepository.KsuPolicy(snap.ksuLegacyPrctl, kept))
                                            }) {
                                                Icon(Icons.Filled.Delete, contentDescription = "删除授权", tint = c.danger, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            ChoiceChipPill("允许提权", selected = allowSu) {
                                                val nf = if (allowSu) prof.flags and FlcKsuRepository.FLAG_ALLOW_SU.inv() else prof.flags or FlcKsuRepository.FLAG_ALLOW_SU
                                                val upd = snap.ksuProfiles.map { if (it.uid == prof.uid) it.copy(flags = nf) else it }
                                                onSaveKsuPolicy(FlcKsuRepository.KsuPolicy(snap.ksuLegacyPrctl, upd))
                                            }
                                            ChoiceChipPill("隐藏模块挂载", selected = umountMod) {
                                                val nf = if (umountMod) prof.flags and FlcKsuRepository.FLAG_UMOUNT_MODULES.inv() else prof.flags or FlcKsuRepository.FLAG_UMOUNT_MODULES
                                                val upd = snap.ksuProfiles.map { if (it.uid == prof.uid) it.copy(flags = nf) else it }
                                                onSaveKsuPolicy(FlcKsuRepository.KsuPolicy(snap.ksuLegacyPrctl, upd))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // 模块页
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onImportModuleZip,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("安装模块 ZIP", fontSize = 13.sp)
                            }
                            OutlinedButton(
                                onClick = onReloadOverlay,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(0.8.dp, c.divider)
                            ) {
                                Text("重载 Overlay", color = c.textPrimary, fontSize = 13.sp)
                            }
                        }

                        if (snap.modules.isEmpty()) {
                            FlcCard {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text("暂无已安装模块", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("支持标准 module.prop 模块 ZIP，安装过程自动执行防路径穿越与体积上限校验。", color = c.textSecondary, fontSize = 12.sp)
                                }
                            }
                        } else {
                            snap.modules.forEach { mod ->
                                FlcCard {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(mod.name, color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                                Text("${mod.id} · ${mod.version} · 作者 ${mod.author}", color = c.textSecondary, fontSize = 11.sp)
                                            }
                                            Switch(
                                                checked = mod.enabled,
                                                onCheckedChange = { en -> onToggleModule(mod.id, en) },
                                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.accent)
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                if (mod.hasOverlay) MiuixPill("Overlay", c.accent, c.accentSoft)
                                                if (mod.hasZygisk) MiuixPill("Zygisk", c.success, c.heroOkBg)
                                            }
                                            TextButton(onClick = { deleteModuleTarget = mod.id }) {
                                                Text("卸载", color = c.danger, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }
    }

    if (showAddProfileDialog) {
        var uidText by remember { mutableStateOf("2000") }
        var pkgText by remember { mutableStateOf("com.android.shell") }
        var domText by remember { mutableStateOf("u:r:shell:s0") }
        var allowSu by remember { mutableStateOf(true) }
        var umountMod by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showAddProfileDialog = false },
            containerColor = c.card,
            title = { Text("添加 UID 授权策略", color = c.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = uidText, onValueChange = { uidText = it }, label = { Text("目标 UID") }, singleLine = true)
                    OutlinedTextField(value = pkgText, onValueChange = { pkgText = it }, label = { Text("应用包名（可选标识）") }, singleLine = true)
                    OutlinedTextField(value = domText, onValueChange = { domText = it }, label = { Text("SELinux 域") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChipPill("允许提权", selected = allowSu, onClick = { allowSu = !allowSu })
                        ChoiceChipPill("隐藏模块挂载", selected = umountMod, onClick = { umountMod = !umountMod })
                    }
                    if (err != null) Text(err!!, color = c.danger, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val uid = uidText.toIntOrNull()
                    if (uid == null || uid < 0) {
                        err = "UID 必须为非负整数"
                        return@TextButton
                    }
                    var flags = 0
                    if (allowSu) flags = flags or FlcKsuRepository.FLAG_ALLOW_SU
                    if (umountMod) flags = flags or FlcKsuRepository.FLAG_UMOUNT_MODULES
                    val newProf = FlcKsuRepository.KsuProfile(
                        uid = uid,
                        flags = flags,
                        packageName = pkgText.trim(),
                        selinuxDomain = domText.trim().ifEmpty { "u:r:shell:s0" }
                    )
                    val merged = snap.ksuProfiles.filterNot { it.uid == uid } + newProf
                    val policy = FlcKsuRepository.KsuPolicy(snap.ksuLegacyPrctl, merged)
                    val v = FlcKsuRepository.validate(policy)
                    if (v != null) {
                        err = v
                    } else {
                        onSaveKsuPolicy(policy)
                        showAddProfileDialog = false
                    }
                }) { Text("保存并同步", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { showAddProfileDialog = false }) { Text("取消", color = c.textSecondary) }
            }
        )
    }

    if (deleteModuleTarget != null) {
        val targetId = deleteModuleTarget!!
        AlertDialog(
            onDismissRequest = { deleteModuleTarget = null },
            containerColor = c.card,
            title = { Text("卸载模块", color = c.textPrimary) },
            text = { Text("确认卸载模块 $targetId 并重载 Overlay 分层？", color = c.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    onUninstallModule(targetId)
                    deleteModuleTarget = null
                }) { Text("确认卸载", color = c.danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleteModuleTarget = null }) { Text("取消", color = c.textSecondary) }
            }
        )
    }
}

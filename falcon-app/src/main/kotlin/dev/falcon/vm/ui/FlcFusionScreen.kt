package dev.falcon.vm.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.falcon.vm.fusion.FlcFusionSessionStore

/**
 * FlcFusionScreen —— Miuix 风格的融合多任务窗口与宿主桥接测试页面。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlcFusionScreen(
    snap: FlcVmRuntimeSnapshot,
    imeMode: FlcUiPreferences.ImeMode,
    sharedClipboard: Boolean,
    onCreateSession: (String, Int, Boolean) -> Unit,
    onOpenSession: (Int) -> Unit,
    onToggleStealth: (Int, Int, Boolean) -> Unit,
    onPinShortcut: (Int) -> Unit,
    onDestroySession: (Int) -> Unit,
    onSendTestNotification: (Int) -> Unit,
    onClearBridgeNotifications: () -> Unit
) {
    val c = LocalFlcColors.current
    var showCreateDialog by remember { mutableStateOf(false) }

    MiuixFullscreenCanvas {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("融合窗口", color = c.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("独立多任务卡片与宿主通知 / 输入法桥接", color = c.textSecondary, fontSize = 12.sp)
                }
                Button(
                    onClick = { showCreateDialog = true },
                    enabled = snap.fusionCount < FlcFusionSessionStore.MAX_SESSIONS,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("新建", fontSize = 13.sp)
                }
            }

            // 概览统计卡
            FlcCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("活跃会话槽位", color = c.textSecondary, fontSize = 12.sp)
                        Text("${snap.fusionCount} / ${FlcFusionSessionStore.MAX_SESSIONS}", color = c.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiuixPill(
                            text = if (imeMode == FlcUiPreferences.ImeMode.HOST_BRIDGE) "中文桥接" else "原生输入",
                            fg = c.accent,
                            bg = c.accentSoft
                        )
                        MiuixPill(
                            text = if (sharedClipboard) "剪贴板开" else "剪贴板关",
                            fg = if (sharedClipboard) c.success else c.textSecondary,
                            bg = if (sharedClipboard) c.heroOkBg else c.cardSubtle
                        )
                    }
                }
            }

            FlcSectionHeader(title = "会话列表")
            if (snap.fusionSessions.isEmpty()) {
                FlcCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("暂无融合会话", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("点击右上角“新建”创建独立文档卡片窗口，支持隐身后台与桌面快捷方式固定。", color = c.textSecondary, fontSize = 12.sp)
                    }
                }
            } else {
                snap.fusionSessions.forEach { s ->
                    val stealth = (s.flags and FlcFusionSessionStore.FLAG_STEALTH_BG) != 0
                    val active = s.sessionId == snap.fusionActiveId
                    FlcCard {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(s.label.ifEmpty { "会话 #${s.sessionId}" }, color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                        if (active) MiuixPill("前台", c.heroOkFg, c.heroOkBg)
                                    }
                                    Text("ID #${s.sessionId} · VUID ${s.vuid} · Task ${s.hostTaskId}", color = c.textSecondary, fontSize = 11.sp)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("隐身卡片", color = c.textSecondary, fontSize = 10.sp)
                                    Switch(
                                        checked = stealth,
                                        onCheckedChange = { onToggleStealth(s.sessionId, s.flags, it) },
                                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.warning)
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Button(
                                    onClick = { onOpenSession(s.sessionId) },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = Color.White)
                                ) { Text("打开窗口", fontSize = 12.sp) }
                                OutlinedButton(
                                    onClick = { onPinShortcut(s.sessionId) },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(0.8.dp, c.divider)
                                ) { Text("固定桌面", color = c.textPrimary, fontSize = 12.sp) }
                                OutlinedButton(
                                    onClick = { onDestroySession(s.sessionId) },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(0.8.dp, c.danger.copy(alpha = 0.5f))
                                ) { Text("销毁", color = c.danger, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }

            FlcSectionHeader(title = "宿主桥接自测")
            FlcCard {
                FlcListRow(
                    title = "发送代理通知测试",
                    subtitle = "投递受控不可变 PendingIntent 通知，点击可一键唤醒融合会话",
                    onClick = {
                        val sid = snap.fusionActiveId.takeIf { it > 0 } ?: (snap.fusionSessions.firstOrNull()?.sessionId ?: 0)
                        onSendTestNotification(sid)
                    }
                )
                MiuixDivider()
                FlcListRow(
                    title = "清理桥接通知与共享缓存",
                    subtitle = "取消已投递代理通知并清空 share_staging 临时目录",
                    onClick = onClearBridgeNotifications
                )
                MiuixDivider()
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.Notifications, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(15.dp))
                    Text("仅放行 https / mailto / geo 受控链接，零显式外部组件调用。", color = c.textSecondary, fontSize = 11.sp)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }

    if (showCreateDialog) {
        var label by remember { mutableStateOf("融合窗口 ${snap.fusionCount + 1}") }
        var vuidText by remember { mutableStateOf("1000") }
        var stealth by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = c.card,
            title = { Text("新建融合会话", color = c.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = label, onValueChange = { label = it.take(24) }, label = { Text("会话标签") }, singleLine = true)
                    OutlinedTextField(value = vuidText, onValueChange = { vuidText = it }, label = { Text("虚拟 UID") }, singleLine = true)
                    FlcSwitchRow(title = "从最近任务隐身", checked = stealth, onCheckedChange = { stealth = it })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val vuid = vuidText.toIntOrNull()?.coerceAtLeast(0) ?: 1000
                    onCreateSession(label.trim().ifEmpty { "融合窗口" }, vuid, stealth)
                    showCreateDialog = false
                }) { Text("创建", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("取消", color = c.textSecondary) }
            }
        )
    }
}

package dev.codexpocket.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import org.json.JSONObject

/** A status alone has neither a decision target nor trustworthy command content. */
@Composable internal fun ApprovalSyncNotice(enabled: Boolean, onRefresh: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("approval-sync-notice"),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.small
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PocketIcon("权限", Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text("等待电脑同步审批", style = MaterialTheme.typography.labelLarge)
                Text("若刷新后仍没有详情，请在电脑上处理。", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onRefresh, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("刷新")
            }
        }
    }
}

@Composable
internal fun CommandApprovalNode(
    request: JSONObject, connectedToSteps: Boolean, expanded: Boolean?, onToggle: () -> Unit
) {
    val colors = PocketWorkspaceColors
    val line = colors.accent.copy(alpha = .24f)
    val title = (request.optJSONObject("params")?.opt("reason") as? String)
        ?.takeIf { it.isNotBlank() } ?: "执行终端命令"
    val toggle = if (expanded == null) Modifier else Modifier.clickable(onClick = onToggle)
        .semantics { contentDescription = if (expanded) "收起执行过程" else "展开执行过程" }
    Row(Modifier.fillMaxWidth().then(toggle).heightIn(min = 50.dp).drawBehind {
        val x = if (layoutDirection == LayoutDirection.Ltr) 18.dp.toPx() else size.width - 18.dp.toPx()
        if (connectedToSteps) drawLine(line, Offset(x, 0f), Offset(x, size.height / 2 - 12.dp.toPx()), 1.5.dp.toPx())
    }.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(23.dp).background(colors.waitingFace, CircleShape), contentAlignment = Alignment.Center) {
                Box(Modifier.size(16.dp).background(colors.waiting, CircleShape), contentAlignment = Alignment.Center) {
                    Text("!", fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 13.sp, color = colors.waitingFace)
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        Text(title, Modifier.weight(1f), color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Text("等待你审批", color = colors.waiting, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (expanded == false) {
            CompositionLocalProvider(LocalContentColor provides colors.muted) {
                PocketIcon("下拉", Modifier.size(16.dp))
            }
        }
    }
}

private val powerShellCommand = Regex("""(?i)^(?:pwsh|powershell)(?:\.exe)?(?:\s|$)""")

@Composable
internal fun CommandApprovalPreview(request: JSONObject, model: PocketModel, review: () -> Unit) {
    val params = request.optJSONObject("params") ?: JSONObject()
    val command = (params.opt("command") as? String)?.takeIf { it.isNotBlank() }
    val directory = (params.opt("cwd") as? String)?.takeIf { it.isNotBlank() }
    val decisions = approvalDecisions(request)
    val enabled = model.canRespond(request)
    val colors = PocketWorkspaceColors
    var commandFits by remember(command) { mutableStateOf(false) }
    var directoryFits by remember(directory) { mutableStateOf(false) }
    val canAllowHere = command != null && commandFits && command.none { it == '\n' || it == '\r' } &&
        (directory == null || directoryFits) && params.isNull("networkApprovalContext") && "accept" in decisions
    val title = if (powerShellCommand.containsMatchIn(command.orEmpty().trimStart())) "PowerShell" else "终端命令"
    Surface(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp).pocketShadow(RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp), color = colors.base, contentColor = colors.ink,
        border = BorderStroke(1.dp, colors.accent.copy(alpha = .18f))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                PocketIcon("终端", Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    Text(model.profile?.computerName() ?: "电脑", color = colors.muted,
                        fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (canAllowHere) {
                    TextButton(onClick = review, contentPadding = PaddingValues(6.dp),
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("查看详情", fontSize = 12.sp) }
                }
            }
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                color = colors.control, contentColor = colors.ink) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (command != null) SelectionContainer {
                        Text(command, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 22.sp,
                            maxLines = 3, overflow = TextOverflow.Ellipsis, onTextLayout = { commandFits = !it.hasVisualOverflow })
                    } else Text(if (!params.isNull("networkApprovalContext")) "请核对网络目标" else "电脑未提供完整命令",
                        fontSize = 13.sp, color = colors.muted)
                    if (directory != null) Text("目录：$directory", fontSize = 12.sp, lineHeight = 17.sp, color = colors.muted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, onTextLayout = { directoryFits = !it.hasVisualOverflow })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if ("decline" in decisions) {
                    Button(onClick = { model.approve(request, "decline") }, enabled = enabled, shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.control, contentColor = colors.ink),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = PaddingValues(6.dp)) {
                        Text("拒绝执行", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Button(onClick = { if (canAllowHere) model.approve(request, "accept") else review() },
                    enabled = !canAllowHere || enabled, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1.35f).heightIn(min = 48.dp), contentPadding = PaddingValues(6.dp)) {
                    Text(when {
                        canAllowHere -> "允许本次"
                        !enabled || "accept" !in decisions -> "查看详情"
                        else -> "查看并审批"
                    }, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable internal fun CommandApprovalDetails(request: JSONObject, model: PocketModel, close: () -> Unit) {
    val params = request.optJSONObject("params") ?: JSONObject()
    val command = (params.opt("command") as? String)?.takeIf { it.isNotBlank() }
    val directory = (params.opt("cwd") as? String)?.takeIf { it.isNotBlank() }
    val reason = (params.opt("reason") as? String)?.takeIf { it.isNotBlank() }
    val network = params.optJSONObject("networkApprovalContext")
    val choices = approvalDecisions(request)
    val canDecline = "decline" in choices
    val canAllowOnce = "accept" in choices
    val enabled = model.canRespond(request)
    val colors = MaterialTheme.colorScheme
    // Kept outside saved state. An exchanged request or subscription must start a fresh review.
    val review = remember { ScrollState(0) }
    val density = LocalDensity.current
    val compact = LocalConfiguration.current.screenHeightDp < 680
    val atEnd by remember { derivedStateOf { review.value == review.maxValue } }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val light = colors.surface.luminance() > .5f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
        }
        CompositionLocalProvider(LocalDensity provides density) {
            Surface(Modifier.fillMaxSize(), color = colors.surface) {
                Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp).heightIn(min = if (compact) 48.dp else 60.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        CompositionLocalProvider(LocalContentColor provides colors.primary) {
                            PocketIcon("终端", Modifier.size(23.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("审批详情", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        PocketAction("关闭", "关闭审批详情", onClick = close)
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                    // Stop the review at the final content pixel, without an extra swipe through empty space.
                    Column(Modifier.weight(1f).fillMaxWidth().padding(bottom = if (compact) 8.dp else 16.dp).testTag("command-review")
                        .verticalScroll(review).padding(horizontal = if (compact) 14.dp else 18.dp).padding(top = if (compact) 8.dp else 16.dp),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PocketIcon("电脑", Modifier.size(18.dp))
                            Text(model.profile?.computerName() ?: "电脑", style = MaterialTheme.typography.titleMedium)
                        }
                        reason?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                        if (!params.isNull("networkApprovalContext")) {
                            val host = network?.approvalHost()
                            val protocol = (network?.opt("protocol") as? String)?.takeIf { it.isNotBlank() }
                            Text(if (host == null) "电脑未提供完整网络目标，请在电脑上核对。"
                                else "网络目标：$host" + (protocol?.let { "（$it）" } ?: ""),
                                color = colors.tertiary, fontWeight = FontWeight.Medium)
                        }
                        if (command != null) {
                            Text("完整命令", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerLow) {
                                SelectionContainer {
                                    Text(command, Modifier.fillMaxWidth().padding(if (compact) 8.dp else 12.dp).testTag("full-terminal-command"),
                                        fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = if (compact) 20.sp else 21.sp)
                                }
                            }
                        } else if (params.isNull("networkApprovalContext")) {
                            Text("电脑未提供完整命令，请在电脑上核对。", color = colors.tertiary)
                        }
                        directory?.let {
                            Text("工作目录", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                            SelectionContainer {
                                Text(it, Modifier.fillMaxWidth(), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                        ApprovalDecisionList(request, model, separateActions = true, onSubmitted = close)
                    }
                    if (canDecline || canAllowOnce) {
                        HorizontalDivider(color = colors.outlineVariant)
                        Column(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (canAllowOnce || !enabled) Text(when {
                                !enabled -> "当前无法提交，请返回对话刷新后核对。"
                                !atEnd -> "请滑到末尾，核对完整内容后再允许。"
                                else -> "仅允许这一次，不保存授权规则。"
                            }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (canDecline) OutlinedButton(
                                    onClick = { model.approve(request, "decline"); close() }, enabled = enabled,
                                    shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(6.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("decline-command")
                                ) { Text("拒绝") }
                                if (canAllowOnce) Button(
                                    onClick = { model.approve(request, "accept"); close() }, enabled = enabled && atEnd,
                                    shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(6.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("accept-command-once")
                                ) { Text("允许一次") }
                            }
                        }
                    }
                }
            }
        }
    }
}

package dev.codexpocket.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object PocketWorkspaceColors {
    private val dark: Boolean @Composable get() = MaterialTheme.colorScheme.background.luminance() < .4f
    val base: Color @Composable get() = if (dark) Color(0xff10141c) else Color.White
    val ink: Color @Composable get() = if (dark) Color(0xffe8f1ff) else Color(0xff10213b)
    val muted: Color @Composable get() = if (dark) Color(0xffb0c4df) else Color(0xff485f7e)
    val accent: Color @Composable get() = if (dark) Color(0xff91c1ff) else Color(0xff005ed3)
    val track: Color @Composable get() = if (dark) Color(0xff202d40) else Color(0xffdfeaf6)
    val selected: Color @Composable get() = if (dark) Color(0xff32455c) else Color.White
    val rule: Color @Composable get() = if (dark) Color(0xff2b3a4d) else Color(0xffdce7f3)
    val bubble: Color @Composable get() = if (dark) Color(0xff203d63) else Color(0xffdcebff)
    val control: Color @Composable get() = if (dark) Color(0xff1b2534) else Color(0xfff0f5fb)
    val softBlue: Color @Composable get() = if (dark) Color(0xff223751) else Color(0xffeaf3ff)
    val good: Color @Composable get() = if (dark) Color(0xff73dbad) else Color(0xff13734f)
    val waiting: Color @Composable get() = if (dark) Color(0xffffcb80) else Color(0xff995000)
    val waitingFace: Color @Composable get() = if (dark) Color(0xff49351e) else Color(0xfffff0d7)
    val accentFace: Color @Composable get() = if (dark) Color(0xff203c5c) else Color(0xffe6f1ff)
    val independent: Color @Composable get() = if (dark) Color(0xffd9bdff) else Color(0xff6b32aa)
    val independentFace: Color @Composable get() = if (dark) Color(0xff392750) else Color(0xfff0e5ff)
    val top: Color @Composable get() = if (dark) Color(0xff162d49) else Color(0xffd5e8ff)
    val bottom: Color @Composable get() = if (dark) Color(0xff18273c) else Color(0xffeaf4ff)
}

@Composable
internal fun Modifier.workspaceWash(): Modifier {
    val base = PocketWorkspaceColors.base
    val top = PocketWorkspaceColors.top
    val bottom = PocketWorkspaceColors.bottom
    return drawWithCache {
        val height = size.height.coerceAtLeast(1f)
        val brush = Brush.verticalGradient(
            0f to top, minOf(.48f, 255.dp.toPx() / height) to base,
            maxOf(.52f, 1f - 182.dp.toPx() / height) to base, 1f to bottom
        )
        onDrawBehind { drawRect(brush) }
    }
}

internal fun Modifier.pocketShadow(shape: RoundedCornerShape) = shadow(
    elevation = 6.dp, shape = shape, clip = false,
    ambientColor = Color(0xff5380b2), spotColor = Color(0xff6593c4)
)

@Composable
internal fun WorkspaceAction(icon: String, description: String, round: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
        Surface(
            modifier = Modifier.size(42.dp), shape = CircleShape,
            color = if (round) PocketWorkspaceColors.base.copy(alpha = .75f) else Color.Transparent,
            contentColor = PocketWorkspaceColors.ink,
            border = if (round) BorderStroke(1.dp, PocketWorkspaceColors.base) else null
        ) {
            Box(contentAlignment = Alignment.Center) {
                PocketIcon(icon, if (icon == "更多") Modifier.rotate(90f) else Modifier)
            }
        }
    }
}

@Composable
internal fun DirectoryTopBar(model: PocketModel, onComputers: () -> Unit, onMenu: () -> Unit, onTasks: () -> Unit) {
    val paired = model.profile != null
    var petOpen by rememberSaveable { mutableStateOf(false) }
    val showPet = paired && !model.pairing && petSetting(PetOptions.IN_APP)
    Row(
        Modifier.statusBarsPadding().fillMaxWidth().heightIn(min = 68.dp).padding(start = if (showPet) 10.dp else 20.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val largeText = LocalDensity.current.fontScale > 1.2f
        if (showPet) PetHeader(model) { petOpen = true } else {
            Image(painterResource(R.drawable.codex_mark), contentDescription = null, modifier = Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)))
            Spacer(Modifier.width(11.dp))
            Text("Codex Pocket", Modifier.weight(1f), color = PocketWorkspaceColors.ink, fontSize = if (largeText) 15.sp else 18.sp,
                letterSpacing = (-.45).sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (paired) {
            Box(Modifier.widthIn(max = if (largeText) 112.dp else 132.dp)) {
                ConnectionBadge(model, compact = true, directoryStyle = true, onClick = onComputers)
            }
            if (!model.pairing) WorkspaceAction("更多", "工作空间选项", round = false, onClick = onMenu)
        }
    }
    // Keep the settings open when the user hides the header cat.
    if (paired && !model.pairing && petOpen) PetSheet(model,onTasks) { petOpen = false }
}

@Composable
private fun ActivityIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(23.dp)) {
        val s = size.minDimension
        val points = listOf(.08f to .52f, .28f to .52f, .39f to .1f, .56f to .91f, .69f to .34f, .76f to .52f, .92f to .52f)
        points.zipWithNext { a, b ->
            drawLine(color, Offset(s * a.first, s * a.second), Offset(s * b.first, s * b.second), 1.55.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun WorkspaceNavigation(tab: Int, onNavigate: (Int) -> Unit) {
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 16.dp),
        contentAlignment = Alignment.Center) {
        Surface(
            Modifier.widthIn(max = 516.dp).fillMaxWidth().pocketShadow(CircleShape), shape = CircleShape,
            color = PocketWorkspaceColors.base.copy(alpha = .96f),
            border = BorderStroke(1.dp, PocketWorkspaceColors.base)
        ) {
            Row(Modifier.padding(6.dp).selectableGroup()) {
                listOf("项目", "动态", "工具", "设置").forEachIndexed { index, label ->
                    val active = index == tab
                    val description = when (index) {
                        0 -> "项目列表"
                        1 -> "查看任务动态"
                        2 -> "打开工作空间工具"
                        else -> "打开设置"
                    }
                    val tint = if (active) PocketWorkspaceColors.accent else PocketWorkspaceColors.muted
                    Column(
                        Modifier.weight(1f).heightIn(min = 62.dp).clip(CircleShape)
                            .background(if (active) PocketWorkspaceColors.accentFace else Color.Transparent)
                            .selectable(active, role = Role.Tab) { onNavigate(index) }
                            .semantics { contentDescription = description }.padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
                    ) {
                        CompositionLocalProvider(LocalContentColor provides tint) {
                            when {
                                index == 1 -> ActivityIcon()
                                index == 0 && active -> Box(Modifier.size(23.dp), contentAlignment = Alignment.Center) {
                                    WorkspaceFolder(0, tint = tint)
                                }
                                else -> PocketIcon(label, Modifier.size(23.dp))
                            }
                            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConversationTopBar(
    model: PocketModel, title: String, source: String, label: String?, activity: ThreadActivity,
    stale: Boolean, keyboardOpen: Boolean, onComputers: () -> Unit, onBack: () -> Unit,
    onConfigure: () -> Unit, onMenu: () -> Unit
) {
    val colors = PocketWorkspaceColors
    val accent = when {
        stale -> colors.muted
        activity.waiting -> colors.waiting
        activity == ThreadActivity.ERROR -> MaterialTheme.colorScheme.error
        activity.inFlight -> colors.accent
        else -> colors.muted
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        val wide = maxWidth >= 350.dp && LocalDensity.current.fontScale <= 1.2f
        val showBadge = activity.actionable && !stale && label != null && wide && !keyboardOpen
        val separateComputer = !wide && !keyboardOpen
        Row(Modifier.fillMaxWidth().heightIn(min = if (keyboardOpen) 60.dp else 84.dp),
            verticalAlignment = Alignment.CenterVertically) {
            WorkspaceAction("返回", "返回项目", onClick = onBack)
            Spacer(Modifier.width(if (wide) 12.dp else 4.dp))
            Column(Modifier.weight(1f).padding(top = if (keyboardOpen) 4.dp else 10.dp)) {
                Row(Modifier.fillMaxWidth().offset(y = if (wide && !keyboardOpen) 6.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f, fill = !showBadge).testTag("chat-title"),
                        fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, color = colors.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (showBadge) {
                        Spacer(Modifier.width(10.dp))
                        val face = when {
                            activity.waiting -> colors.waitingFace
                            activity == ThreadActivity.ERROR -> MaterialTheme.colorScheme.errorContainer
                            else -> colors.accentFace
                        }
                        Text(if (activity == ThreadActivity.APPROVAL) "待审批" else label.orEmpty(),
                            Modifier.background(face, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
                            color = accent, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                Row(Modifier.fillMaxWidth().offset(y = if (wide && !keyboardOpen) (-4).dp else 0.dp).heightIn(min = if (keyboardOpen || separateComputer) 24.dp else 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(source, Modifier.weight(1f, false).testTag("chat-source"), fontSize = 13.sp,
                        lineHeight = 18.sp, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (label != null && !showBadge) {
                        Text(" · $label", fontSize = 13.sp, lineHeight = 18.sp, color = accent,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!keyboardOpen && !separateComputer) {
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.widthIn(max = 110.dp)) {
                            ConnectionBadge(model, compact = true, onClick = onComputers)
                        }
                    }
                }
                if (separateComputer) ConnectionBadge(model, onClick = onComputers)
            }
            if (keyboardOpen) PocketAction("运行配置", "打开模型与权限设置面板",
                enabled = model.connected && !model.loadingThread && !model.busy, onClick = onConfigure)
            WorkspaceAction("更多", "对话更多操作", onClick = onMenu)
        }
    }
}

package dev.codexpocket.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val sections = listOf(
    "all" to "全部账号", "pending" to "待审批", "deleted" to "已删除",
    "security" to "安全提醒", "events" to "操作记录"
)
private val states = listOf(
    "all" to "全部状态", "active" to "正常", "pending" to "待审批",
    "expired" to "到期", "disabled" to "停用", "rejected" to "未通过"
)

@Composable
internal fun AdminPhoneIcon() {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(16.dp).semantics { contentDescription = "手机设备" }) {
        val s = size.minDimension
        drawRoundRect(tint, Offset(.24f*s, .08f*s), Size(.52f*s, .84f*s),
            CornerRadius(.09f*s), style = Stroke(.08f*s))
        drawCircle(tint, .05f*s, Offset(.5f*s, .79f*s))
    }
}

@Composable
internal fun AdminToolbar(
    section: String, onSection: (String) -> Unit, pending: Int, alerts: Int,
    query: String, onQuery: (String) -> Unit, busy: Boolean, onRefresh: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val hint = when (section) {
        "deleted" -> "搜索已删除账号"
        "all", "pending" -> "搜索账号或设备"
        else -> "搜索账号或记录"
    }
    Column(
        // Keep the search field reachable in landscape with the keyboard open.
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AdminSections(section, pending, alerts) {
            focus.clearFocus()
            if (it != section) onSection(it)
        }
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BasicTextField(
                value = query, onValueChange = onQuery,
                modifier = Modifier.weight(1f).testTag("admin-search")
                    .semantics { contentDescription = hint },
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                singleLine = true, cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                decorationBox = { input ->
                    Row(
                        Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(15.dp))
                            .heightIn(min = 48.dp).padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                            PocketIcon("搜索", Modifier.size(18.dp))
                            BoxWithConstraints(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                if (query.isEmpty()) {
                                    val unit = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.fontSize.toDp() }
                                    val placeholder = listOf(hint, hint.removePrefix("搜索")).firstOrNull {
                                        unit * it.length + 2.dp <= maxWidth
                                    } ?: "搜索"
                                    Text(placeholder, Modifier.fillMaxWidth().testTag("admin-search-hint"),
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                                input()
                            }
                            if (query.isNotEmpty()) PocketAction("关闭", "清空搜索") { onQuery("") }
                        }
                    }
                }
            )
            TextButton(
                onClick = { focus.clearFocus(); onRefresh() }, enabled = !busy,
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) {
                PocketIcon("刷新", Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("刷新")
            }
        }
    }
}

@Composable
private fun AdminSections(selected: String, pending: Int, alerts: Int, onClick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val selection = if (colors.background.luminance() < .5f) colors.primaryContainer else colors.surface
    val counts = mapOf("pending" to pending, "security" to alerts)
    val unit = with(LocalDensity.current) { 13.sp.toDp().value }
    // Reserve room for at least one digit, even when the inbox is empty.
    val widths = sections.associate { (id, label) ->
        val count = counts[id]?.let { it.toString().length * .65f * unit + 4f } ?: 0f
        id to maxOf(48f, unit * label.length + count + 8f)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth.value < widths.values.sum() + 8f
        val rows = if (stacked) sections.chunked(3) else listOf(sections)
        Column(
            Modifier.fillMaxWidth().selectableGroup()
                .background(colors.surfaceContainerHigh, RoundedCornerShape(if (stacked) 20.dp else 28.dp))
                .padding(4.dp)
        ) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    row.forEach { (id, label) ->
                        val active = selected == id
                        val count = counts[id]?.takeIf { it > 0 }
                        val tint by animateColorAsState(
                            if (active) selection else Color.Transparent, label = "账号分类选中项"
                        )
                        val shape = RoundedCornerShape(if (stacked) 16.dp else 24.dp)
                        Row(
                            Modifier.weight(widths.getValue(id)).heightIn(min = 48.dp)
                                .clip(shape).background(tint).testTag("admin-tab-$id")
                                .selectable(active, role = Role.Tab) { onClick(id) }
                                .semantics {
                                    if (count != null) stateDescription = if (id == "security")
                                        "${count} 条未处理提醒" else "${count} 个待审批申请"
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            // Round up the CJK label width so fractional pixels cannot clip the last glyph.
                            Text(
                                label, Modifier.width((unit * label.length + 2f).dp), style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) colors.primary else colors.onSurfaceVariant
                            )
                            if (count != null) Text(
                                count.toString(), Modifier.padding(start = 4.dp),
                                style = MaterialTheme.typography.labelMedium, color = colors.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdminResultsHeader(
    count: String, state: String?, onState: (String) -> Unit,
    showCreate: Boolean, enabled: Boolean, onCreate: () -> Unit
) {
    var stateMenu by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(count, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state != null) Box {
                TextButton(
                    onClick = { focus.clearFocus(); stateMenu = true },
                    modifier = Modifier.testTag("admin-state-menu"),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text(states.first { it.first == state }.second)
                    PocketIcon("下拉", Modifier.size(16.dp))
                }
                DropdownMenu(expanded = stateMenu, onDismissRequest = { stateMenu = false }) {
                    states.forEach { (id, label) ->
                        DropdownMenuItem(
                            text = { Text(label) }, onClick = { onState(id); stateMenu = false },
                            modifier = Modifier.testTag("admin-state-$id"),
                            trailingIcon = if (state == id) {{ PocketIcon("检查", Modifier.size(18.dp)) }} else null
                        )
                    }
                }
            }
        }
        if (showCreate) {
            Button(
                onClick = { focus.clearFocus(); onCreate() }, enabled = enabled,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                PocketIcon("新增", Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("新建账号")
            }
        }
    }
}

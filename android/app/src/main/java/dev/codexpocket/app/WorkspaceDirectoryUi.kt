package dev.codexpocket.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun WorkspaceHeading(
    archived: Boolean, activity: Boolean, canCreate: Boolean,
    onSearch: () -> Unit, onCreate: () -> Unit, onMore: () -> Unit
) {
    val colors = PocketWorkspaceColors
    val ink = colors.ink
    val accent = colors.accent
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val scale = LocalDensity.current.fontScale
        val compact = maxWidth < 324.dp || scale > 1.2f
        val titleSize = when {
            maxWidth < 324.dp && scale > 1.35f -> 20.sp
            compact -> 23.sp
            else -> 28.sp
        }
        Row(
            Modifier.fillMaxWidth().padding(top = if (activity) 4.dp else 2.dp, bottom = if (activity) 8.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)
        ) {
            if (!activity) Text(
                if (archived) "已归档" else "工作空间", Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                fontSize = titleSize, lineHeight = titleSize * 1.22f, color = ink, fontWeight = FontWeight.Bold
            )
            val searchShape = RoundedCornerShape(50)
            val searchWidth = if (activity) Modifier.weight(1f) else Modifier.width(48.dp)
            Box(
                searchWidth.heightIn(min = 48.dp).clip(searchShape).clickable(
                    role = Role.Button, onClickLabel = "搜索项目或对话", onClick = onSearch
                ).semantics { contentDescription = "展开搜索" },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    (if (activity) Modifier.fillMaxWidth() else Modifier.width(44.dp))
                        .heightIn(min = 44.dp).background(colors.control, searchShape)
                        .border(1.dp, colors.selected, searchShape)
                        .padding(horizontal = if (activity) 10.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
                ) {
                    CompositionLocalProvider(LocalContentColor provides ink) { PocketIcon("搜索", Modifier.size(22.dp)) }
                    if (activity) Text(if (compact) "搜索" else "搜索项目或对话",
                        Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                }
            }
            Box(
                Modifier.heightIn(min = 48.dp).clip(searchShape).clickable(
                    enabled = canCreate, role = Role.Button, onClick = onCreate
                ).semantics { contentDescription = "新建对话" },
                contentAlignment = Alignment.Center
            ) {
                val foreground = if (canCreate) MaterialTheme.colorScheme.onPrimary else colors.muted
                Row(
                    Modifier.heightIn(min = 44.dp).widthIn(min = if (compact) 76.dp else 90.dp)
                        .background(if (canCreate) accent else colors.track, searchShape)
                        .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
                ) {
                    CompositionLocalProvider(LocalContentColor provides foreground) { PocketIcon("新增", Modifier.size(22.dp)) }
                    Spacer(Modifier.width(5.dp))
                    Text("新建", color = foreground, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (activity) WorkspaceAction("更多", "工作空间选项", round = false, onClick = onMore)
        }
    }
}

@Composable internal fun WorkspaceFolder(index: Int, tint: Color? = null, modifier: Modifier = Modifier) {
    val color = tint ?: when (index % 3) {
        0 -> Color(0xFF3986EB)
        1 -> Color(0xFF34A398)
        else -> Color(0xFF9388DF)
    }
    Canvas(modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        drawPath(Path().apply {
            moveTo(0f, .27f*h)
            quadraticTo(0f, .10f*h, .15f*w, .10f*h)
            lineTo(.32f*w, .10f*h)
            cubicTo(.44f*w, .10f*h, .44f*w, .19f*h, .56f*w, .19f*h)
            lineTo(.86f*w, .19f*h)
            quadraticTo(w, .19f*h, w, .33f*h)
            lineTo(w, .77f*h)
            quadraticTo(w, .90f*h, .86f*w, .90f*h)
            lineTo(.14f*w, .90f*h)
            quadraticTo(0f, .90f*h, 0f, .76f*h)
            close()
        }, color)
        drawRoundRect(Color.White.copy(alpha = .92f), Offset(.09f*w, .28f*h), Size(.82f*w, .07f*h), CornerRadius(.03f*h))
    }
}

/** Draw the selection at the pager's fractional offset so swiping needs no second selection state. */
private fun Modifier.directoryTrack(
    weights: List<Float>, track: Color, selected: Color, page: () -> Float
) = drawWithCache {
    val padding = 3.dp.toPx()
    val unit = size.width / weights.sum()
    val starts = weights.runningFold(0f) { x, weight -> x + weight * unit }
    val radius = CornerRadius(size.height / 2)
    val lift = 1.dp.toPx()
    onDrawBehind {
        drawRoundRect(track, cornerRadius = radius)
        val current = page().coerceIn(0f, weights.lastIndex.toFloat())
        val from = current.toInt()
        val to = (from + 1).coerceAtMost(weights.lastIndex)
        val fraction = current - from
        val start = androidx.compose.ui.util.lerp(starts[from], starts[to], fraction)
        val end = androidx.compose.ui.util.lerp(starts[from+1], starts[to+1], fraction)
        val position = Offset((if (layoutDirection == LayoutDirection.Ltr) start else size.width - end) + padding, padding)
        val face = Size((end - start - padding * 2).coerceAtLeast(0f), size.height - padding * 2)
        drawRoundRect(Color.Black.copy(alpha = .06f), position + Offset(0f, lift), face, radius)
        drawRoundRect(selected, position, face, radius)
    }
}

@Composable internal fun WorkspaceFilters(
    labels: List<String>, counts: List<String>, selected: Int, page: () -> Float, onSelect: (Int) -> Unit
) {
    val colors = PocketWorkspaceColors
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val scale = LocalDensity.current.fontScale
        val stack = scale > 1.05f || maxWidth < 348.dp || counts.any { it.length > 2 }
        val weights = when {
            stack -> labels.map { it.length.toFloat().coerceAtLeast(2.25f) }
            labels.size == 4 -> listOf(2.55f, 2.95f, 3.5f, 3f)
            else -> listOf(2.55f, 2.95f, 3.5f)
        }
        Row(
            Modifier.fillMaxWidth().selectableGroup().directoryTrack(weights, colors.track, colors.selected, page),
            verticalAlignment = Alignment.CenterVertically
        ) {
            labels.forEachIndexed { index, label ->
                val active = index == selected
                val color = if (active) colors.accent else colors.muted
                val weight = if (active) FontWeight.Bold else FontWeight.SemiBold
                val cell = Modifier.weight(weights[index]).heightIn(min = if (stack) 58.dp else 48.dp)
                    .clip(if (stack) RoundedCornerShape(14.dp) else CircleShape)
                    .selectable(active, role = Role.Tab) { onSelect(index) }
                    .semantics {
                        contentDescription = "筛选${label}对话"
                        stateDescription = if (active) "已选中" else "未选中"
                    }
                if (stack) {
                    Column(cell.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelMedium, fontWeight = weight, color = color)
                        Text(counts[index], Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodySmall, fontWeight = weight, color = color)
                    }
                } else {
                    Row(cell, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = weight, color = color)
                        Spacer(Modifier.width(5.dp))
                        Text(counts[index], style = MaterialTheme.typography.labelLarge, fontWeight = weight, color = color)
                    }
                }
            }
        }
    }
}

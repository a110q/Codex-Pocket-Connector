package dev.codexpocket.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

internal fun JSONObject?.hasContextCount(): Boolean =
    this != null && optLong("modelContextWindow", -1L) > 0 &&
        (optJSONObject("last")?.optLong("totalTokens", -1L) ?: -1L) >= 0

@Composable
internal fun ChatContextUsage(usage: JSONObject?, connected: Boolean, hide: () -> Unit) {
    val capacity = usage?.optLong("modelContextWindow", -1L) ?: -1L
    val used = usage?.optJSONObject("last")?.optLong("totalTokens", -1L) ?: -1L
    val fraction = if (usage.hasContextCount()) (used.toDouble() / capacity).coerceAtMost(1.0).toFloat() else null
    val percent = fraction?.let { "${(it * 100).roundToInt()}%" }
    val historical = !connected || usage?.optString("source") in listOf("stored-token-count", "last-known")
    val label = when {
        percent == null -> "上下文暂无统计"
        historical -> "上次上下文已用 $percent"
        else -> "上下文已用 $percent"
    }
    val colors = PocketWorkspaceColors
    val ink = when {
        fraction == null || historical -> colors.muted
        fraction >= .85f -> colors.waiting
        else -> colors.accent
    }
    var details by rememberSaveable { mutableStateOf(false) }
    Surface(onClick = { details = true }, shape = CircleShape, color = androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            CircularProgressIndicator(progress = { fraction ?: 0f }, modifier = Modifier.size(17.dp),
                color = ink, trackColor = colors.muted.copy(alpha = .22f), strokeWidth = 2.5.dp)
            Text(percent ?: "—", fontSize = 11.sp, lineHeight = 15.sp, color = ink, maxLines = 1)
        }
    }
    if (details) AlertDialog(
        onDismissRequest = { details = false },
        title = { Text("上下文占用") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (fraction == null) {
                    Text("电脑暂未提供这条对话的上下文用量。收到统计后会自动显示。")
                } else {
                    Text(if (historical) "上次记录已用 $percent" else "最近一次请求已用 $percent")
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = ink)
                    Text(String.format(Locale.US, "%,d / %,d Token", used, capacity))
                    Text("这是最近一次请求占模型上下文窗口的比例，与账号剩余额度无关。",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { details = false }) { Text("完成") } },
        dismissButton = { TextButton(onClick = { details = false; hide() }) { Text("隐藏占用") } }
    )
}

package com.campusbox.hunau.feature.transactions

import com.campusbox.hunau.ui.*

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.campusbox.hunau.R
import com.campusbox.hunau.ui.campusGlass
import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP

private data class Award(val title: String, val line: String, val icon: Int, val light: Color, val dark: Color)
private val awards = mapOf(
    "food" to Award("老吃家", "干饭这件事，你是专业的。", R.drawable.ic_meal, Color(0xFFA23D06), Color(0xFFFFA876)),
    "water" to Award("水龙王", "农大的热水事业离不开你。", R.drawable.ic_water, Color(0xFF006486), Color(0xFF76D6FF)),
    "power" to Award("供电局VIP", "宿舍的光明由你守护。", R.drawable.ic_service_bolt, Color(0xFF855800), Color(0xFFFFD363))
)
private fun BigDecimal.money() = "¥" + setScale(2, HALF_UP).toPlainString()

@Composable
internal fun TradeSummary(stats: TradeStats, selected: String, expanded: Boolean, toggle: () -> Unit, select: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    val font = MaterialTheme.typography
    val award = stats.winner?.let(awards::get)
    fun Award.tint() = if (isDark) this.dark else light
    val total = stats.sum("1")
    Column(Modifier.fillMaxWidth().campusGlass().animateContentSize(tween(180)).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null, onClick = toggle).heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("本期支出", style = font.labelLarge)
            if (expanded) {
                Spacer(Modifier.weight(1f))
                Text("${stats.records("-1").size} 笔", style = font.labelLarge)
            } else {
                Text(total.money(), Modifier.weight(1f), style = font.titleMedium)
                if (award != null) Text(award.title, color = award.tint(), style = font.labelLarge)
            }
            Icon(painterResource(R.drawable.ic_expand_stats), if (expanded) "收起统计" else "展开统计",
                Modifier.size(20.dp).rotate(if (expanded) 180f else 0f))
        }
        if (expanded) {
            Text(total.money(), style = font.headlineLarge)
            if (award != null) {
                Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(painterResource(award.icon), null, Modifier.size(40.dp), tint = award.tint())
                    Column {
                        Text("本期称号", style = font.labelSmall, color = colors.onSurfaceVariant)
                        Text(award.title, style = font.titleLarge, color = award.tint())
                        Text(award.line, style = font.bodySmall)
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            categories.forEach { id ->
                val tint = awards[id]?.tint() ?: colors.onSurfaceVariant
                val amount = stats.sum(id)
                val portion = if (total.signum() == 0) 0f else amount.divide(total, 5, HALF_UP).toFloat()
                Row(Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null) { select(if (selected == id) "-1" else id) }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(labelFor(id), style = font.labelLarge, color = if (selected == id) tint else colors.onSurface)
                    Box(Modifier.weight(1f).height(6.dp).background(tint.copy(alpha = .12f), CircleShape)) {
                        Spacer(Modifier.fillMaxHeight().fillMaxWidth(portion).background(tint, CircleShape))
                    }
                    Text(amount.money(), style = font.titleSmall)
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("日均支出 ${stats.daily.money()}", Modifier.weight(1f), style = font.labelLarge)
                Text("充值 ${stats.sum("2").money()}", Modifier.weight(1f), style = font.labelLarge)
            }
        }
    }
}

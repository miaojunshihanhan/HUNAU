package com.campusbox.hunau.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp

/**
 * @brief 显示学校名称和当前页面标题
 * @param title 页面标题
 * @param name 持卡人姓名
 * @param studentNumber 学号
 * @return 无
 */
@Composable
internal fun CampusHeader(title: String, name: String? = null, studentNumber: String? = null) {
    Surface(color = androidx.compose.ui.graphics.Color.Transparent,
        shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().campusGlass()) {
        val captionColor = MaterialTheme.colorScheme.primary
        val captionStyle = MaterialTheme.typography.labelLarge
        Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("湖南农业大学", color = captionColor, style = captionStyle)
                Text(title, color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.headlineMedium)
            }
            if (name != null || studentNumber != null) {
                Column(horizontalAlignment = Alignment.End) {
                    name?.let { Text(it, color = captionColor, style = captionStyle) }
                    studentNumber?.let { Text(it, color = captionColor, style = captionStyle) }
                }
            }
        }
    }
}

package com.campusbox.hunau.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CampusDateTimePicker(value: Long?, withTime: Boolean, title: String, close: () -> Unit, save: (Long) -> Unit) {
    val zone = java.time.ZoneId.of("Asia/Shanghai")
    val initial = remember(value) { value?.let { java.time.Instant.ofEpochMilli(it).atZone(zone) } }
    // Material date selection represents a calendar day at UTC midnight.
    val date = rememberDatePickerState(initialSelectedDateMillis = initial?.toLocalDate()?.toEpochDay()?.times(86400000L))
    val time = rememberTimePickerState(initialHour = initial?.hour ?: 9, initialMinute = initial?.minute ?: 0, is24Hour = true)
    var clock by remember { mutableStateOf(false) }
    if (clock) {
        CampusGlassDialog(close) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(title,style = MaterialTheme.typography.titleLarge)
                TimeInput(state = time)
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.End) {
                    TextButton({ clock = false }) { Text("上一步") }
                    TextButton({
                        val day = java.time.LocalDate.ofEpochDay(date.selectedDateMillis!! / 86400000L)
                        save(day.atTime(time.hour,time.minute).atZone(zone).toInstant().toEpochMilli())
                    }) { Text("确定") }
                }
            }
        }
    } else {
        val colors = DatePickerDefaults.colors(containerColor = Color.Transparent)
        CampusGlassDatePickerDialog(onDismissRequest = close, dismissButton = { TextButton(close) { Text("取消") } },
            confirmButton = {
                TextButton({
                    val day = java.time.LocalDate.ofEpochDay(date.selectedDateMillis!! / 86400000L)
                    if (withTime) clock = true else save(day.atStartOfDay(zone).toInstant().toEpochMilli())
                },enabled = date.selectedDateMillis != null) { Text(if (withTime) "下一步" else "确定") }
            }) {
            DatePicker(state = date,colors = colors)
        }
    }
}

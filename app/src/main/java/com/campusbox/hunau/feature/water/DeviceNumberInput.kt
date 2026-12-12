package com.campusbox.hunau.feature.water

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun DeviceNumberInput(value: String, onChange: (String) -> Unit, enabled: Boolean) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("六位设备编号", Modifier.align(Alignment.Start).padding(bottom = 8.dp))
        BasicTextField(value, { digits ->
            if (digits.length <= 6 && digits.all { it in '0'..'9' }) {
                onChange(digits)
                if (digits.length == 6) focus.clearFocus()
            }
        }, modifier = Modifier.widthIn(max = 290.dp).fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "六位设备编号" },
            enabled = enabled, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            decorationBox = { input ->
                Box {
                    Box(Modifier.matchParentSize().alpha(0f)) { input() }
                    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(6) { index ->
                            val active = enabled && focused && index == value.length.coerceAtMost(5)
                            Box(Modifier.weight(1f).height(50.dp).border(1.dp,
                                if (active) colors.primary else colors.outlineVariant, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center) {
                                Text(value.getOrNull(index)?.toString() ?: "·", fontSize = 21.sp,
                                    color = if (index < value.length && enabled) colors.onSurface else colors.outline)
                            }
                        }
                    }
                }
            })
    }
}

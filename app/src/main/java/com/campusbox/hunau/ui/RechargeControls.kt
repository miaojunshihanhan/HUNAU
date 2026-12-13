package com.campusbox.hunau.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

internal fun rechargeYuan(text: String): Int? =
    text.toIntOrNull()?.takeIf { it > 0 && text.all { digit -> digit in '0'..'9' } }

@Composable
internal fun RechargeControls(
    amount: String,
    change: (String) -> Unit,
    enabled: Boolean,
    ready: Boolean,
    confirm: () -> Unit
) {
    val valid = rechargeYuan(amount) != null
    CampusTextField(amount, change, "请输入整数充值金额", enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    if (amount.isNotEmpty() && !valid) Text("请输入大于 0 的整数", color = MaterialTheme.colorScheme.error)
    Button(onClick = confirm, enabled = enabled && ready && valid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32), contentColor = Color.White)
    ) { Text("充值") }
}

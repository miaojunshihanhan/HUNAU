package com.campusbox.hunau.ui

import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import com.campusbox.hunau.R
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@Composable
internal fun CampusIconAction(label: String, onClick: () -> Unit, enabled: Boolean = true,
                             content: @Composable () -> Unit) {
    Box(Modifier.size(48.dp).alpha(if (enabled) 1f else 0.38f)
        .clickable(interactionSource = null, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) { content() }
}

@Composable
internal fun CampusRefreshAction(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    CampusIconAction(label, onClick, enabled) {
        Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(22.dp))
    }
}

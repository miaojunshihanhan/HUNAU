package com.campusbox.hunau.feature.library

import androidx.compose.foundation.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import com.campusbox.hunau.R
import com.campusbox.hunau.navigation.ChildBack
import com.campusbox.hunau.ui.*
import java.time.*

internal fun LazyListScope.bookings(m: LibraryModel, ready: Boolean) = with(m) {
    items(history ?: current) { r ->
        val status=r.status
        val start=Instant.ofEpochMilli(r.startTime.toLongOrNull() ?: 0L).atZone(china)
        CampusRecordSummary("座位 "+r.number,mapOf(0 to "待签到",1 to "使用中",2 to "已退座",
            3 to "暂离",5 to "弹性签到",7 to "已结束")[status] ?: "其他",r.place,"",
            start.toLocalDate().toString()+"  "+clock(r.startTime)+"–"+clock(r.endTime)) {
            if(history==null) {
                when(status) {
                    0 -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CampusActionButton("取消预约",{action(r,"cancel","取消预约")},enabled=ready,destructive=true)
                        CampusActionButton("签到",{action(r,"sign","签到")},enabled=ready)
                    }
                    1,3,5 -> CampusGlassButton("退座",{action(r,"signback","退座")},enabled=ready,compact=true)
                }
            }
        }
    }
}

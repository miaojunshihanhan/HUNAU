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
import com.campusbox.hunau.app.*
import com.campusbox.hunau.navigation.ChildBack
import com.campusbox.hunau.ui.*
import java.time.*

@Composable internal fun TimeDialog(m:LibraryModel,initialStart:Boolean,dismiss:()->Unit) = with(m){
    var draft by remember { mutableStateOf(slot) }
    var editingStart by remember { mutableStateOf(initialStart) }
    val current=if(editingStart)draft.start else draft.end
    var hour by remember { mutableStateOf(current.take(2)) }
    val keyboard=LocalFocusManager.current
    val validHours=hour.toIntOrNull() in 0..23
    // 键盘逐位输入时，中间值可能不开放，不能用它覆盖原本选择的时长。
    var preferredLength by remember { mutableIntStateOf(slot.lengthMinutes()) }
    val validEnds=ends(draft.start)
    fun currentDayValid()=date.atTime(LocalTime.parse(draft.start)).atZone(china)>=ZonedDateTime.now(china)
    var expired by remember(draft.start){mutableStateOf(false)}
    val error=when {
        !validHours -> "请输入 00–23 的小时"
        expired || !currentDayValid() -> "开始时间已过，请重新选择"
        draft.start !in starts -> "开始时间不在可预约时段内"
        draft.end<=draft.start -> "结束时间须晚于开始时间"
        draft.end !in validEnds -> "请检查开放时间、预约时长和暂停时段"
        else -> ""
    }
    fun update(time:String){
        draft=if(editingStart)shiftedSlot(draft,time,if(time in starts)ends(time) else emptyList(),preferredLength)
            else draft.copy(end=time)
        if(!editingStart && time in validEnds)preferredLength=draft.lengthMinutes()
    }
    fun step(isHour:Boolean,delta:Int){
        keyboard.clearFocus()
        val next=if(isHour)(current.take(2).toInt()+delta+24)%24 else current.take(2).toInt()
        hour=next.toString().padStart(2,'0')
        update(hour+if(isHour)current.drop(2) else if(current.endsWith("00"))":30" else ":00")
    }
    CampusGlassAlertDialog(onDismissRequest=dismiss,title={Text("预约时段")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(dateLabel(date)+if(error.isEmpty())" · 共 "+durationLabel(draft) else "")
            CampusRecordTabs(listOf("开始 "+draft.start,"结束 "+draft.end),if(editingStart)0 else 1,true){
                keyboard.clearFocus()
                editingStart=it==0
                hour=(if(editingStart)draft.start else draft.end).take(2)
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                val style=MaterialTheme.typography.headlineMedium.copy(textAlign=TextAlign.Center,
                    fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace)
                @Composable fun digit(isHour:Boolean){
                    val unit=if(isHour)"小时" else "分钟"
                    Column(horizontalAlignment=Alignment.CenterHorizontally){
                        CampusIconAction("增加"+unit,{step(isHour,1)}){Text("▲")}
                        Box(Modifier.size(80.dp,56.dp).campusGlass(14.dp),contentAlignment=Alignment.Center){
                            if(isHour)androidx.compose.foundation.text.BasicTextField(
                                value=hour,onValueChange={ input ->
                                    if(input.length<=2 && input.all { it in '0'..'9' }){
                                        hour=input
                                        if(input.toIntOrNull() in 0..23)update(input.padStart(2,'0')+current.drop(2))
                                    }
                                },singleLine=true,textStyle=style.copy(color=MaterialTheme.colorScheme.onSurface),
                                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number,imeAction=ImeAction.Done),
                                keyboardActions=KeyboardActions(onDone={keyboard.clearFocus()}),
                                modifier=Modifier.fillMaxWidth().onFocusChanged {
                                    if(!it.isFocused && hour.length==1)hour=hour.padStart(2,'0')
                                })
                            else Text(current.takeLast(2),style=style)
                        }
                        CampusIconAction("减少"+unit,{step(isHour,-1)}){Text("▼")}
                    }
                }
                digit(true)
                Text(":",Modifier.padding(horizontal=10.dp),style=style)
                digit(false)
            }
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf(30,60,120,180,240).forEach { length ->
                    val target=plusMinutes(draft.start,length)
                    val allowed=target!=null && target in validEnds && draft.start in starts && currentDayValid() && validHours
                    FilterChip(allowed && draft.end==target,{
                        keyboard.clearFocus()
                        if(target!=null){
                            preferredLength=length
                            draft=draft.copy(end=target)
                            if(!editingStart)hour=target.take(2)
                        }
                    },{Text(if(length==30)"半小时" else "${length/60}小时")},enabled=allowed,colors=campusChoiceColors())
                }
            }
            if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        }
    },confirmButton={TextButton({
        if(!currentDayValid())expired=true else {clearSelection();slot=draft;dismiss()}
    },enabled=error.isEmpty()){Text("确定")}},dismissButton={TextButton(dismiss){Text("取消")}})
}

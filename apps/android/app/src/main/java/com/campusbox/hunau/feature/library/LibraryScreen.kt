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

@Composable
internal fun LibraryScreen(m:LibraryModel,secondary:Boolean,bottom:Dp,back:()->Unit) = with(m) {
    val feedback=LocalFeedback.current
    LaunchedEffect(notice) {
        if(notice.isNotBlank()) {
            feedback.show(notice,when {
                notice.endsWith("成功") -> FeedbackKind.Success
                notice.startsWith("结果待确认") -> FeedbackKind.Pending
                else -> FeedbackKind.Failure
            })
            notice=""
        }
    }
    ChildBack(child,writing,::close) {
        val density=LocalDensity.current
        val keyboard=WindowInsets.ime.getBottom(density)>0
        val bar=if(keyboard)0.dp else WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
        val clearance=if(keyboard)0.dp else bottom+bar
        // 顶部操作固定在安全区内，底部仅在列表末尾留出导航和提交按钮的高度。
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .imePadding().padding(horizontal=16.dp)) {
            val available=(maxHeight-if(full)bar else clearance).coerceAtLeast(0.dp)
            val fraction by androidx.compose.animation.core.animateFloatAsState(when {
                full -> 1f
                available<420.dp -> .18f
                stage==LibraryStage.Result -> .59f
                else -> .36f
            },androidx.compose.animation.core.tween(450),label="模型高度")
            Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(!full)Row(verticalAlignment=Alignment.CenterVertically) {
                    if(child || secondary)CampusBackButton { if(child)close() else if(!writing)back() }
                    Text(if(history!=null)"预约记录" else "图书馆",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    if(stage==LibraryStage.Home && history==null)CampusIconAction("预约记录",{records()},!busy){
                        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_library_history),null,Modifier.size(22.dp))
                    }
                    CampusRefreshAction("刷新",::refresh,!busy)
                }
                val level=if(tab==LibraryTab.Manual)floor else if(tab==LibraryTab.Quick)filter[levels[1]].orEmpty() else ""
                LibraryScene(grid,room.place,floorNumber(level).takeIf { it in 1..4 && tab==LibraryTab.Manual } ?: 0,
                    mode==LibraryMode.Flat,stage==LibraryStage.Result,mode==LibraryMode.Scene,selected,focus,full,{full=!full},{ if(tab==LibraryTab.Manual && !busy)selected=it },
                    Modifier.fillMaxWidth().height(if(full)available else minOf(available*fraction,(available-206.dp).coerceAtLeast(44.dp)))
                        .campusGlass(20.dp).clip(RoundedCornerShape(20.dp)))
                if(!full){
                    if(history==null && stage!=LibraryStage.Result)CampusRecordTabs(listOf("快速预约","座位预约","馆藏查询"),tab.ordinal,!writing,::changeTab)
                    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    LaunchedEffect(problem) {
                        if (problem.isNotBlank()) feedback.show(problem,FeedbackKind.Failure)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()){
                        val confirm=stage==LibraryStage.Result && history==null
                        val match=stage==LibraryStage.Home && tab==LibraryTab.Quick && history==null
                        var actionHeight by remember { mutableStateOf(68.dp) }
                        key(tab,stage,history!=null){
                            LibraryList(m,clearance+12.dp+if(confirm || match)actionHeight else 0.dp)
                        }
                        if(match)CampusActionButton("快速匹配",::quick,
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom=clearance)
                                .onSizeChanged { actionHeight=with(density){it.height.toDp()} }.padding(vertical=8.dp),
                            !busy && problem.isBlank() && slot.start in starts && slot.end in ends(slot.start))
                        if(confirm)CampusActionButton(
                            if(selected=="")"请选择座位" else "确认预约 · "+selected+" 号",
                            {ask(room,selected,slot,tab==LibraryTab.Quick)},
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom=clearance)
                                .onSizeChanged { actionHeight=with(density){it.height.toDp()} }.padding(vertical=8.dp),
                            !busy && selected!="" && problem=="")
                    }
                }
            }
        }
    }
    prompt?.let { p ->
        val cancel=p.booking?.cancelling==true
        CampusGlassAlertDialog(onDismissRequest={prompt=null},title={ Text(if(p.detail!=null)"馆藏详情" else p.title) },text={
            if(p.detail!=null)BookDetails(p.title,p.detail) else if(p.booking!=null) BookingDetails(p.booking) else Text(p.body)
        },dismissButton={
            if(p.confirm!=null)TextButton({prompt=null}) {
                Text(if(cancel)"保留预约" else if(p.booking!=null)"返回修改" else "取消")
            }
        },confirmButton={
            val confirm:()->Unit={prompt=null;p.confirm?.invoke()}
            if(cancel)CampusActionButton("确认取消",confirm,enabled=!busy,destructive=true)
            else TextButton(confirm) {
                Text(if(p.confirm==null)"关闭" else p.title,
                    color=if(p.booking!=null)CampusActionGreen else LocalContentColor.current)
            }
        })
    }
}

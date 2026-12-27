package com.campusbox.hunau.feature.timetable

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import java.time.LocalDate

@Composable
internal fun TimetableLayout(term: Term, week: Int, today: LocalDate, times: Map<Int, Period>,
    bottom: Dp, open: (Lesson) -> Unit) {
    val colors = remember(term) { term.palette() }
    val blocks = remember(term, week) { term.weekLessons(week).blocks() }
    val count = maxOf(10, blocks.flatten().maxOfOrNull { it.node + it.length - 1 } ?: 0)
    val clock = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 0.sp)
    val measure = rememberTextMeasurer()
    val rail = with(androidx.compose.ui.platform.LocalDensity.current) {
        maxOf(30.dp, measure.measure("00:00", clock).size.width.toDp() + 2.dp)
    }
    val primary = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(rail))
            "一二三四五六日".forEachIndexed { index, day ->
                val date = term.start.plusWeeks(week - 1L).plusDays(index.toLong())
                val ink = if (date == today) primary else MaterialTheme.colorScheme.onSurfaceVariant
                Column(Modifier.weight(1f).background(if (date == today) primary.copy(alpha=.11f) else Color.Transparent,
                    RoundedCornerShape(9.dp)).padding(vertical=3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(day.toString(), color=ink, fontWeight=if(date == today) FontWeight.Bold else FontWeight.Medium)
                    Text("${date.monthValue}/${date.dayOfMonth}", style=clock, color=ink)
                }
            }
        }
        Layout(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(top=6.dp, bottom=bottom+8.dp), content = {
            for (i in 1..count) Column(horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.Center) {
                Text(i.toString(), color=primary, fontWeight=FontWeight.SemiBold)
                times[i]?.let {
                    Text(it.start.toString(), style=clock)
                    Text(it.end.toString(), style=clock)
                }
            }
            blocks.forEach { group ->
                Column {
                    group.forEach { lesson ->
                        val tint = colors.getValue(lesson.name)
                        val ink = Color(tint.ink)
                        val shape = RoundedCornerShape(7.dp)
                        val style = MaterialTheme.typography.labelMedium.copy(letterSpacing=0.sp, lineHeight=15.sp)
                        Column(Modifier.weight(1f).fillMaxWidth().padding(1.dp).clip(shape)
                            .background(Color(tint.bg).copy(alpha=.94f)).border(0.7.dp,ink.copy(alpha=.15f),shape)
                            .clickable { open(lesson) }.padding(horizontal=2.dp,vertical=4.dp)) {
                            Text(lesson.name, style=style, color=ink, fontWeight=FontWeight.SemiBold)
                            if(lesson.room.isNotBlank()) Text("@${lesson.room}", style=style, color=ink)
                            if(lesson.teacher.isNotBlank()) Text(lesson.teacher, Modifier.padding(top=4.dp),
                                style=style.copy(fontSize=11.sp), color=ink)
                        }
                    }
                }
            }
        }) { children, constraints ->
            val width = constraints.maxWidth
            val left = rail.roundToPx()
            fun x(day: Int) = left + (day-1)*(width-left)/7
            val heights = IntArray(count) { maxOf(68.dp.roundToPx(), children[it].maxIntrinsicHeight(left)) }
            val cells = blocks.mapIndexed { i, group ->
                val first = group.first()
                val start = first.node-1
                val span = group.maxOf { it.node+it.length-1 } - start
                val w = x(first.day+1)-x(first.day)
                val cell = children[count+i]
                val needed = cell.maxIntrinsicHeight(w) + group.size*2
                val extra = needed - (start until start+span).sumOf { heights[it] }
                if (extra > 0) repeat(span) { heights[start+it] += (extra+span-1)/span }
                Triple(start, span, w)
            }
            val y = heights.runningFold(0, Int::plus)
            val clocks = heights.mapIndexed { i,h -> children[i].measure(Constraints.fixed(left,h)) }
            val cards = cells.mapIndexed { i,(start,span,w) ->
                children[count+i].measure(Constraints.fixed(w,y[start+span]-y[start]))
            }
            layout(width,y.last()) {
                clocks.forEachIndexed { i,p -> p.place(0,y[i]) }
                cards.forEachIndexed { i,p -> p.place(x(blocks[i].first().day), y[cells[i].first]) }
            }
        }
    }
}

package com.campusbox.hunau.feature.timetable

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.content.res.ColorStateList
import android.view.View
import android.widget.RemoteViews
import com.campusbox.hunau.R
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek

abstract class CourseWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CourseReminderScheduler.refresh(context) { result.finish() }
    }
}
class TodayCourseWidget : CourseWidget()
class WeekCourseWidget : CourseWidget()

private fun majorLabel(node: Int): String {
    val major = (node + 1) / 2
    return listOf("一","二","三","四","五","六","七","八","九","十").getOrNull(major - 1)
        ?.plus("大") ?: "第$major 大"
}

internal object CourseWidgets {
    private fun Context.ids(provider: Class<*>) =
        AppWidgetManager.getInstance(this).getAppWidgetIds(ComponentName(this,provider))
    fun installed(ctx: Context) = ctx.ids(TodayCourseWidget::class.java).isNotEmpty() ||
        ctx.ids(WeekCourseWidget::class.java).isNotEmpty()

    fun render(ctx: Context, owner: String?, term: Term?, week: Int, today: LocalDate,
               rows: List<CourseOccurrence>, now: Long,
               todayIds: IntArray = ctx.ids(TodayCourseWidget::class.java),
               weekIds: IntArray = ctx.ids(WeekCourseWidget::class.java),
               publish: (Int,RemoteViews) -> Unit = { id,view ->
                   AppWidgetManager.getInstance(ctx).updateAppWidget(id,view)
               }) = with(ctx) {
        fun RemoteViews.tint(id: Int, color: Int) =
            setColorStateList(id,"setBackgroundTintList",ColorStateList.valueOf(color))
        val colors = term?.palette().orEmpty()
        val first = term?.start?.plusWeeks(week-1L) ?: today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        fun LocalDate.short() = "$monthValue/$dayOfMonth"
        fun base(title: String, empty: String?): RemoteViews {
            val view = RemoteViews(packageName,R.layout.course_widget)
            view.setTextViewText(R.id.heading,title)
            view.setOnClickPendingIntent(R.id.heading, courseTap(week))
            view.setViewVisibility(R.id.empty,if(empty != null) View.VISIBLE else View.GONE)
            view.setTextViewText(R.id.empty,empty.orEmpty())
            view.setOnClickPendingIntent(R.id.empty,courseTap(week))
            return view
        }
        val missing = when {
            owner == null -> "登录后查看课程"
            term == null -> "点击导入课表"
            week !in 1..term.weeks -> "当前不在学期内"
            else -> null
        }
        val day = rows.filter { it.date == today }.sortedBy { it.start ?: Long.MAX_VALUE }
        val agenda = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1)
        val upcoming = day.firstOrNull { (it.start ?: 0) > now }
        day.forEachIndexed { i,row ->
            val item = RemoteViews(packageName,R.layout.course_item)
            val lesson = row.lesson
            val color = colors.getValue(lesson.name)
            val past = (row.end ?: Long.MAX_VALUE) <= now
            val state = when {
                row.start == null || row.end == null -> ""
                past -> "已结束"
                now >= row.start -> "上课中"
                row == upcoming -> "下一节"
                else -> ""
            }
            val slot = if (row.start == null || row.end == null) majorLabel(lesson.node)
                else "${row.start.clock()}–${row.end.clock()}"
            item.setTextViewText(R.id.slot,listOf(slot,state).filter(String::isNotEmpty).joinToString("\n"))
            item.tint(R.id.slot,if(past) 0xffeaeeeb.toInt() else color.bg)
            item.setTextViewText(R.id.name,lesson.name)
            item.setTextViewText(R.id.place,listOf(lesson.room,lesson.teacher).filter(String::isNotBlank).joinToString(" · "))
            for (id in listOf(R.id.slot,R.id.name,R.id.place))
                item.setTextColor(id,if(past) 0xff65766d.toInt() else color.ink)
            item.setOnClickFillInIntent(R.id.lesson_item,Intent())
            agenda.addItem(i.toLong(),item)
        }
        val items = agenda.build()
        for (id in todayIds) {
            val view = base("今日课程     ${today.short()}  周${"一二三四五六日"[today.dayOfWeek.value-1]}",
                missing ?: if(day.isEmpty()) "今天没有课程" else null)
            view.setViewVisibility(R.id.agenda,if(day.isEmpty()) View.GONE else View.VISIBLE)
            view.setRemoteAdapter(R.id.agenda,items)
            val target = courseIntent(week).apply { removeExtra("key"); identifier="agenda/$id" }
            view.setPendingIntentTemplate(R.id.agenda,PendingIntent.getActivity(ctx,id,target,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            publish(id,view)
        }
        if (weekIds.isEmpty()) return@with
        fun column(day: Int) = RemoteViews(packageName,if(day==0) R.layout.course_rail else R.layout.course_day)
        // A list item spans complete lessons. Never split a card at a period boundary.
        val bands = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
        val sorted = rows.sortedBy { it.lesson.node }
        var index = 0
        while (index < sorted.size) {
            val firstIndex = index
            val start = sorted[index].lesson.node
            var end = (start + 1) / 2 * 2
            while (index < sorted.size && sorted[index].lesson.node <= end) {
                val lesson = sorted[index++].lesson
                end = maxOf(end,(lesson.node + lesson.length) / 2 * 2)
            }
            val group = sorted.subList(firstIndex,index)
            val band = RemoteViews(packageName,R.layout.course_band)
            band.removeAllViews(R.id.band)
            val rail = column(0)
            rail.setViewVisibility(R.id.weekday,View.VISIBLE)
            rail.setTextViewText(R.id.weekday,if(majorLabel(start)==majorLabel(end)) majorLabel(start) else "${majorLabel(start)}\n至\n${majorLabel(end)}")
            band.addView(R.id.band,rail)
            for (dayIndex in 1..7) {
                val col = column(dayIndex)
                col.removeAllViews(R.id.day_column)
                for (row in group.filter { it.lesson.day == dayIndex }) {
                    val lesson = row.lesson
                    val last = lesson.node+lesson.length-1
                    val text = buildList {
                        if (majorLabel(lesson.node) != majorLabel(last))
                            add("${majorLabel(lesson.node)}至${majorLabel(last)}")
                        add(lesson.name)
                        if(lesson.room.isNotBlank()) add("@${lesson.room}")
                    }.joinToString("\n")
                    val color = colors.getValue(lesson.name)
                    val cell = RemoteViews(packageName,R.layout.course_cell)
                    cell.tint(R.id.cell,color.bg)
                    cell.setTextColor(R.id.cell,color.ink)
                    cell.setTextViewText(R.id.cell,text)
                    cell.setContentDescription(R.id.cell,"$text ${lesson.teacher}")
                    cell.setOnClickFillInIntent(R.id.cell,Intent())
                    col.addView(R.id.day_column,cell)
                }
                band.addView(R.id.band,col)
            }
            band.setOnClickFillInIntent(R.id.band,Intent())
            bands.addItem(start.toLong(),band)
        }
        val weekItems = bands.build()
        for (id in weekIds) {
            val label = if(missing == null) "第${week}周" else ""
            val view = base("本周课程   $label   ${first.short()}–${first.plusDays(6).short()}",
                missing ?: if(rows.isEmpty()) "本周没有课程" else null)
            val visibility = if(rows.isEmpty()) View.GONE else View.VISIBLE
            view.setViewVisibility(R.id.grid,visibility)
            view.setViewVisibility(R.id.agenda,visibility)
            view.removeAllViews(R.id.grid)
            view.setOnClickPendingIntent(R.id.grid,courseTap(week))
            for (d in 0..7) {
                val header = column(d)
                header.setViewVisibility(R.id.weekday,View.VISIBLE)
                header.setTextViewText(R.id.weekday," 一二三四五六日"[d].toString())
                if (d>0 && first.plusDays(d-1L)==today)
                    header.apply {
                        setInt(R.id.weekday,"setBackgroundResource",R.drawable.course_badge)
                        tint(R.id.weekday,0xffc8e7da.toInt())
                    }
                header.setOnClickPendingIntent(R.id.weekday,courseTap(week))
                view.addView(R.id.grid,header)
            }
            view.setRemoteAdapter(R.id.agenda,weekItems)
            val target = courseIntent(week).apply { removeExtra("key"); identifier="week/$id" }
            view.setPendingIntentTemplate(R.id.agenda,PendingIntent.getActivity(ctx,id,target,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            publish(id,view)
        }
    }
}

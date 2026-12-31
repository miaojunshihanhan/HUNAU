package com.campusbox.hunau.navigation

import com.campusbox.hunau.R

internal enum class Destination(
    val route: String, val title: String, val category: String, val icon: Int, val shortTitle: String = title
) {
    Card("card", "门禁码", "校园卡服务", R.drawable.ic_service_qr),
    Recharge("recharge", "校园卡充值", "校园卡服务", R.drawable.ic_service_yuan),
    Transactions("transactions", "消费记录", "校园卡服务", R.drawable.ic_service_receipt),
    Water("water", "用水服务", "生活服务", R.drawable.ic_water),
    Electricity("electricity", "宿舍电费", "生活服务", R.drawable.ic_service_bolt),
    Repair("repair", "后勤报修", "生活服务", R.drawable.ic_service_wrench),
    Bus("bus", "校园巴士", "生活服务", R.drawable.ic_service_bus),
    Timetable("timetable", "课表", "教务服务", R.drawable.ic_service_calendar),
    Score("score", "成绩查询", "教务服务", R.drawable.ic_service_medal),
    Notices("notices", "学习通知", "教务服务", R.drawable.ic_service_bell),
    Homework("homework", "课程作业", "教务服务", R.drawable.ic_service_book),
    Library("library", "图书馆", "学工服务", R.drawable.ic_service_book),
    Leave("leave", "请假申请", "学工服务", R.drawable.ic_service_leave),
    Survey("survey", "假期去向问卷", "学工服务", R.drawable.ic_service_survey, "问卷"),
    Profile("profile", "更多", "", 0);

    companion object {
        val services = entries.filter { it != Profile }
        val defaults = listOf(Card, Timetable)

        // 旧版以中文标题保存。空串表示用户主动移除所有快捷入口。
        fun dock(value: String?): List<Destination> {
            if (value == null) return defaults
            return value.split(',').mapNotNull { key ->
                when (key) {
                    "考试安排", "学习通通知" -> Notices
                    else -> services.find { it.route == key || it.title == key }
                }
            }.distinct().take(3)
        }
    }
}

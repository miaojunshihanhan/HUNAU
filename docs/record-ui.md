# HUNAU 界面组件复用指南

新页面需要筛选时，先用 RecordFilter 管理弹窗和草稿，再用 FilterOptions 展示单选项。页面持有已生效的条件，负责查询和统计。下面的链接均从本文件跳转到源码。

| 用途 | Android · Jetpack Compose | iOS · SwiftUI |
| --- | --- | --- |
| 筛选入口、弹窗、单选组 | [RecordFilter、FilterOptions](../apps/android/app/src/main/java/com/campusbox/hunau/ui/RecordFilters.kt) | [RecordFilter、FilterOptions](../apps/ios/HUNAU/Services/RecordFilters.swift) |
| 刷新按钮 | [CampusRefreshAction](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusIconAction.kt) | [CampusRefreshAction](../apps/ios/HUNAU/HUNAUTheme.swift) |
| 列表空状态 | [RecordEmpty、recordSpacing](../apps/android/app/src/main/java/com/campusbox/hunau/ui/RecordFilters.kt) | [View.recordEmpty](../apps/ios/HUNAU/Services/RecordFilters.swift) |
| 玻璃效果 | [CampusGlassAlertDialog、CampusGlassDatePickerDialog](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusDialogs.kt) | [View.campusGlass](../apps/ios/HUNAU/HUNAUTheme.swift) |
| 选中态 | [campusChoiceColors](../apps/android/app/src/main/java/com/campusbox/hunau/ui/RecordFilters.kt) 复用 [CampusActionGreen](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusGlass.kt) | [HUNAUColors.action](../apps/ios/HUNAU/HUNAUTheme.swift) |

## 1. 为新页面添加筛选

以下示例给课程列表加一个学期筛选。示例学期可以替换成教务返回的选项。current 是当前值，defaults 是重置目标，两者不同时图标显示筛选已生效。打开弹窗后只编辑草稿，点击「应用筛选」才调用 apply。关闭弹窗会丢弃草稿。

### Android

在 app 模块内导入 com.campusbox.hunau.ui.* 和 androidx.compose.runtime.*。多个字段可以放进同一个不可变 data class，修改时用 copy 保留其他条件。

~~~kotlin
@Composable
private fun TermSelector(onApply: (String) -> Unit) {
    // 空字符串表示全部学期，键用于查询，值用于显示。
    val terms = linkedMapOf("" to "全部学期", "2026-2027-1" to "2026 秋季")
    var term by remember { mutableStateOf("") }
    RecordFilter(
        title = "筛选课程", current = term, defaults = "",
        apply = { id ->
            term = id
            onApply(id) // 在此更新列表，避免每次点选都发请求。
        }
    ) { draft, update ->
        FilterOptions("学期", terms, draft, update) // 只更新弹窗中的草稿。
    }
}
~~~

### iOS

在 HUNAU 应用目标中导入 SwiftUI。RecordFilter 的值须遵循 Equatable。keys 控制排列顺序，labels 提供显示名称，缺少名称时显示键本身。

~~~swift
struct TermSelector: View {
    @State private var term = ""
    let onApply: (String) -> Void

    var body: some View {
        RecordFilter(title: "筛选课程", current: term, defaults: "", apply: { id in
            term = id
            onApply(id) // 仅提交确认后的学期。
        }) { draft in
            // 单字段直接绑定草稿，多字段可以传 draft.term。
            FilterOptions(title: "学期", keys: ["", "2026-2027-1"],
                          labels: ["": "全部学期", "2026-2027-1": "2026 秋季"],
                          selection: draft)
        }
    }
}
~~~

### 在项目中查看多条件组合

- [Android 消费](../apps/android/app/src/main/java/com/campusbox/hunau/feature/payment/Transactions.kt) 和 [iOS 消费](../apps/ios/HUNAU/Services/Transactions.swift) 用 TradeFilter 一次提交起止日期和交易类型。日期决定查询范围，类型从已加载的 TradeStats 中筛选。
- [Android 成绩页](../apps/android/app/src/main/java/com/campusbox/hunau/feature/score/ScoreScreen.kt) 将学期 ID 与 [CourseFilter](../apps/android/app/src/main/java/com/campusbox/hunau/feature/score/ScoreModel.kt) 配对。[iOS 成绩页](../apps/ios/HUNAU/Services/ScoreView.swift) 在草稿中存放学期。两端都用已有学期选择逻辑切换数据，再按课程名或编号、课程性质和考试性质筛选。筛选后按可见行统计课程数和学分，避免把全量平均成绩显示为筛选结果。
- TradeFilter 和 CourseFilter 包含业务规则。新页面可以定义自己的条件类型，继续使用相同的 RecordFilter 和 FilterOptions。

## 2. 统一列表空状态

空状态用于数据加载成功且当前列表为空的场景。保留页面标题和筛选入口，图标下方使用含「暂无」在内的 4 至 5 个字。加载中、请求失败时分别显示进度或错误信息。以下片段放入已有页面，loaded、busy、error、visible 和 hasMore 由页面提供，error 为空值表示没有错误。

~~~kotlin
// Android：列表占满可用区域，空状态作为最后一项参与布局。
val empty = loaded && !busy && error == null && visible.isEmpty()
LazyColumn(Modifier.fillMaxSize(), verticalArrangement = recordSpacing(empty)) {
    item { CampusHeader("学习通知") }
    if (empty) item { RecordEmpty(R.drawable.ic_service_bell, "暂无通知") }
    items(visible) { row -> Text(row.title) }
    // 空列表保留居中提示，隐藏分页按钮。
    if (visible.isNotEmpty() && hasMore && !busy && error == null) {
        item { CampusGlassButton("加载更多", { loadMore() }) }
    }
}
~~~

Android 需要导入 androidx.compose.foundation.lazy.items 及项目的 R。recordSpacing 默认间距为 12.dp，可传第二个参数调整。空间足够时最后一项居中，空间不足时排在标题下方，可随列表滚动。

~~~swift
// iOS：将修饰器挂到整个滚动区域，避免只在某一行内居中。
ScrollView {
    LazyVStack {
        ForEach(visible) { row in Text(row.title) }
        if !visible.isEmpty && hasMore && !busy && error == nil {
            Button("加载更多") { loadMore() }
        }
    }
}
.recordEmpty(loaded && !busy && error == nil && visible.isEmpty, "bell", "暂无通知")
~~~

实际通知分页逻辑见 [NoticeScreen.kt](../apps/android/app/src/main/java/com/campusbox/hunau/feature/notice/NoticeScreen.kt) 和 [NoticeView.swift](../apps/ios/HUNAU/Services/NoticeView.swift)。

| 页面 | Android 图标资源（R.drawable） | iOS 系统图标 | 文案 |
| --- | --- | --- | --- |
| 课程作业 | ic_service_book | book | 暂无作业 |
| 学习通知 | ic_service_bell | bell | 暂无通知 |
| 请假申请 | ic_service_leave | doc.text | 暂无申请 |
| 后勤报修 | ic_service_wrench | wrench.and.screwdriver | 暂无工单 / 暂无草稿 |
| 消费记录 | ic_service_receipt | receipt | 暂无交易 |
| 课程成绩 | ic_service_book | graduationcap | 暂无成绩 |
| 等级考试 | ic_service_medal | medal | 暂无考试 |

## 3. 单独复用选中颜色

FilterOptions 已使用充值按钮的绿色和白色文字。独立切换按钮可参考 [Android 电表切换](../apps/android/app/src/main/java/com/campusbox/hunau/feature/electricity/ElectricityScreen.kt) 和 [iOS 电表切换](../apps/ios/HUNAU/Services/Electricity.swift)。

~~~kotlin
// 仅指定选中颜色，未选中时使用 Material 默认配色。
FilterChip(selected = selected, onClick = { choose() },
    label = { Text("照明") }, colors = campusChoiceColors())
~~~

~~~swift
// 保留电表按钮原有的未选中背景与前景色。
Button("照明") { choose() }
    .buttonStyle(.borderedProminent)
    .tint(selected ? HUNAUColors.action : HUNAUColors.glassTint)
    .foregroundStyle(selected ? Color.white : HUNAUColors.onSurface)
~~~

## 4. 单独复用玻璃弹窗

Android 的 RecordFilter 已调用成绩详情使用的 CampusGlassAlertDialog。需要普通详情弹窗时直接调用它，正文区域内置纵向滚动。日期选择可参照消费页的 TradeFields，将 DatePicker 放入 CampusGlassDatePickerDialog。

~~~kotlin
// visible 由调用页面维护，点外部和点关闭都收起弹窗。
if (visible) CampusGlassAlertDialog(
    onDismissRequest = { visible = false },
    title = { Text("课程详情") },
    confirmButton = { TextButton({ visible = false }) { Text("关闭") } },
    text = { Text(courseName) }
)
~~~

iOS 的 RecordFilter 负责遮罩和居中布局，campusGlass 只提供玻璃外观。要让自定义内容也使用该外观，可将修饰器放在内边距之后。

~~~swift
// 先给内容留白，再绘制玻璃背景，最后留出屏幕边距。
VStack(alignment: .leading, spacing: 12) {
    Text("课程详情").font(.headline)
    Text(courseName)
}
.padding(20)
.campusGlass()
.padding(20)
~~~


## 5. 复用刷新按钮

课程作业、校园巴士都使用 `CampusRefreshAction`。组件提供 48 dp / 48 pt 的居中点击区域、无障碍标签和禁用态。页面负责请求、背景和刷新反馈。校园巴士手动刷新时，Android 用 `PullToRefreshBox`，iOS 在滚动区顶部叠加 `ProgressView`。定时轮询不触发顶部动画。

```kotlin
// 请求期间禁用按钮，成功和失败时都要结束刷新状态。
CampusRefreshAction("刷新校车位置", requestRefresh, enabled = !refreshing)
```

```swift
// 用页面状态驱动顶部进度圈，刷新序号变化时重启请求。
CampusRefreshAction(label: "刷新校车位置", enabled: !refreshing) {
    refreshing = true
    refresh += 1
}
```

## 6. 系统栏与滚动内容

Android 的 [CampusApp](../apps/android/app/src/main/java/com/campusbox/hunau/app/CampusApp.kt) 绘制全屏背景，[CampusNavigation](../apps/android/app/src/main/java/com/campusbox/hunau/navigation/CampusNavigation.kt) 统一处理左右安全区。iOS 的 [View.hunauBackground](../apps/ios/HUNAU/HUNAUTheme.swift) 只让背景延伸至屏幕边缘。固定控件应留在安全区内。

```kotlin
// 在滚动修饰符之后添加安全距离，让首屏标题和末尾操作可见。
Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))) {
    CampusHeader("用水服务")
}
```

```swift
// 保留 ScrollView 自动调整的内容边距，固定底栏使用 safeAreaInset。
ScrollView {
    CampusHeader(title: "用水服务").padding(16)
}
.hunauBackground()
```

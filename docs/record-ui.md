# HUNAU 界面组件复用指南

Android 示例放在 `@Composable` 函数内，导入 `com.campusbox.hunau.ui.*` 和对应的 Compose 类型。iOS 示例放在 SwiftUI 的 `body` 内，`@State` 属性写在视图类型中。将示例里的数据、状态和回调换成页面提供的值。

## CampusActionButton · 主操作按钮

[Android · CampusGlass.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusGlass.kt) · [iOS · CampusButtons.swift](../apps/ios/HUNAU/Shared/UI/CampusButtons.swift)

`enabled` 控制可用状态，`destructive = true` 使用危险操作配色。

### 复用示例

**Android**

```kotlin
// 提交期间防止重复点击。
CampusActionButton("提交", onSubmit, Modifier.fillMaxWidth(), enabled = !busy)
```

**iOS**

```swift
// onSubmit 由调用方提供。
CampusActionButton(label: "提交", action: onSubmit, enabled: !busy)
```

### 复用示例 · 透明悬浮提交区

**Android**

```kotlin
// 只给列表末尾留出操作区高度，滚动时内容能从按钮后方经过。
val density = LocalDensity.current
var height by remember { mutableStateOf(64.dp) }
Box(Modifier.fillMaxSize().imePadding()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = height + 12.dp)) {
        items(rows) { row -> Text(row.title) }
    }
    CampusActionButton("提交", onSubmit,
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .onSizeChanged { height = with(density) { it.height.toDp() } }
            .navigationBarsPadding().padding(8.dp),
        enabled = !busy)
}
```

**iOS**

```swift
// 只给按钮留透明边距，底部安全区随键盘调整。
List(rows) { row in Text(row.title) }
    .safeAreaInset(edge: .bottom, spacing: 0) {
        CampusActionButton(label: "提交", action: onSubmit, enabled: !busy)
            .padding(.horizontal, 16).padding(.vertical, 8)
    }
```

## CampusRecordSummary · Android 记录信息卡

[Android · CampusRecords.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusRecords.kt)

可选的 `actions` 在时间下方、卡片内部显示操作。页面负责判断状态并处理点击，历史记录等只读场景可省略。

```kotlin
CampusRecordSummary(category, status, title, info, time) {
    // 只在允许取消的当前预约中显示红色按钮，点击后由页面弹出确认框。
    if (canCancel) CampusActionButton("取消预约", onCancel, enabled = !busy, destructive = true)
}
```

## CampusGlassButton · 玻璃按钮

[Android · CampusGlass.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusGlass.kt) · [iOS · CampusButtons.swift](../apps/ios/HUNAU/Shared/UI/CampusButtons.swift)

### 复用示例

**Android**

```kotlin
// compact 控制紧凑布局，checked 可选。
CampusGlassButton("加载更多", loadMore, enabled = !busy, compact = true)
```

**iOS**

```swift
// 列表为空时隐藏分页入口。
if !rows.isEmpty && hasMore {
    CampusGlassButton(label: "加载更多", action: loadMore, enabled: !busy, compact: true)
}
```

## CampusRefreshAction · 刷新按钮

[Android · CampusIconAction.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusIconAction.kt) · [iOS · CampusControls.swift](../apps/ios/HUNAU/Shared/UI/CampusControls.swift)

### 复用示例

**Android**

```kotlin
// 标签供屏幕阅读器使用，请求期间禁用。
CampusRefreshAction("刷新列表", refresh, enabled = !refreshing)
```

**iOS**

```swift
// refresh 负责更新刷新状态。
CampusRefreshAction(label: "刷新列表", enabled: !refreshing, action: refresh)
```

## RecordFilter · 筛选弹窗

[Android · RecordFilters.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/RecordFilters.kt) · [iOS · RecordFilters.swift](../apps/ios/HUNAU/Shared/UI/RecordFilters.swift)

`current` 传入已生效条件，`defaults` 指定重置值。打开时同步草稿，选择和重置只修改草稿，关闭时丢弃草稿。仅在 `apply` 中更新列表。

### 复用示例

**Android**

```kotlin
// 多条件可将 current 换成不可变数据类，使用 copy 更新单个字段。
var current by remember { mutableStateOf("") }
RecordFilter("筛选", current, defaults = "", apply = { current = it }) { draft, update ->
    FilterOptions("状态", linkedMapOf("" to "全部", "open" to "进行中"), draft, update)
}
```

**iOS**

```swift
// 多条件可使用遵循 Equatable 的结构体，将字段绑定到 draft 的对应属性。
@State private var current = ""

var body: some View {
    RecordFilter(title: "筛选", current: current, defaults: "", apply: { current = $0 }) { draft in
        FilterOptions(title: "状态", keys: ["", "open"],
                      labels: ["": "全部", "open": "进行中"], selection: draft)
    }
}
```

## FilterOptions · 单选组

[Android · RecordFilters.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/RecordFilters.kt) · [iOS · RecordFilters.swift](../apps/ios/HUNAU/Shared/UI/RecordFilters.swift)

### 复用示例

**Android**

```kotlin
// 键用于保存选择，值用于显示，按插入顺序排列。
var selected by remember { mutableStateOf("a") }
FilterOptions("类型", linkedMapOf("a" to "类型一", "b" to "类型二"), selected) { selected = it }
```

**iOS**

```swift
// keys 控制顺序，selection 绑定当前选项。
@State private var selected = "a"

var body: some View {
    FilterOptions(title: "类型", keys: ["a", "b"],
                  labels: ["a": "类型一", "b": "类型二"], selection: $selected)
}
```

## campusChoiceColors / HUNAUColors.action · 选中配色

[Android · RecordFilters.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/RecordFilters.kt) · [iOS · HUNAUTheme.swift](../apps/ios/HUNAU/Shared/UI/HUNAUTheme.swift)

### 复用示例

**Android**

```kotlin
// 选中时使用绿色背景和白字，未选中时保留默认配色。
FilterChip(selected = selected, onClick = choose,
    label = { Text("选项") }, colors = campusChoiceColors())
```

**iOS**

```swift
// 仅切换选中态的前景色和背景色。
Button("选项", action: choose)
    .buttonStyle(.borderedProminent)
    .tint(selected ? HUNAUColors.action : HUNAUColors.glassTint)
    .foregroundStyle(selected ? Color.white : HUNAUColors.onSurface)
```

## RecordEmpty、recordSpacing / recordEmpty · 列表空状态

[Android · RecordFilters.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/RecordFilters.kt) · [iOS · RecordFilters.swift](../apps/ios/HUNAU/Shared/UI/RecordFilters.swift)

只在加载成功且结果为空时显示。文案以「暂无」开头，共 4 至 5 个字。加载和失败状态分别处理。

### 复用示例

**Android**

```kotlin
// recordSpacing 在空间充足时将最后一项居中，第二个参数是行间距。
val empty = loaded && !busy && error == null && rows.isEmpty()
LazyColumn(Modifier.fillMaxSize(), verticalArrangement = recordSpacing(empty, 12.dp)) {
    items(rows) { row -> Text(row.title) }
    if (empty) item { RecordEmpty(R.drawable.ic_service_receipt, "暂无记录") }
}
```

**iOS**

```swift
// 将空状态挂在整个滚动区域。
ScrollView {
    LazyVStack { ForEach(rows) { row in Text(row.title) } }
}
.recordEmpty(loaded && !busy && error == nil && rows.isEmpty, "doc.text", "暂无记录")
```

## campusGlass · 玻璃背景

[Android · CampusGlass.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusGlass.kt) · [iOS · HUNAUTheme.swift](../apps/ios/HUNAU/Shared/UI/HUNAUTheme.swift)

### 复用示例

**Android**

```kotlin
// 先设置外边距，再绘制背景和内容内边距。
Text("内容", Modifier.padding(16.dp).campusGlass().padding(20.dp))
```

**iOS**

```swift
// 先设置内容内边距，再绘制背景和外边距。
Text("内容").padding(20).campusGlass().padding(16)
```

## CampusGlassAlertDialog · 玻璃弹窗

[Android · CampusDialogs.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusDialogs.kt)

### 复用示例

**Android**

```kotlin
// 外部点击和关闭按钮共用关闭回调。
if (visible) CampusGlassAlertDialog(
    onDismissRequest = close,
    title = { Text("详情") },
    confirmButton = { TextButton(onClick = close) { Text("关闭") } },
    text = { Text(content) }
)
```

## CampusGlassDatePickerDialog · 日期选择弹窗

[Android · CampusDialogs.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusDialogs.kt)

### 复用示例

**Android**

```kotlin
// 在启用 ExperimentalMaterial3Api 的组合函数中调用，选中值为 UTC 毫秒。
if (visible) {
    val picker = rememberDatePickerState()
    CampusGlassDatePickerDialog(
        onDismissRequest = close,
        confirmButton = {
            TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                picker.selectedDateMillis?.let(onDateSelected)
                close()
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    ) { DatePicker(state = picker) }
}
```

## LocalFeedback / campusFeedback · 倒计时悬浮提示

[Android · CampusFeedback.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusFeedback.kt) · [iOS · CampusFeedback.swift](../apps/ios/HUNAU/Shared/UI/CampusFeedback.swift)

成功显示 3 秒，失败和待确认显示 4.5 秒。进度条表示剩余时间，新事件替换旧提示并重新计时。

### 复用示例

**Android**

```kotlin
// 在组合函数中获取宿主，在点击或请求完成回调中触发。
val feedback = LocalFeedback.current
Button(onClick = { feedback.show("操作成功", FeedbackKind.Success) }) { Text("显示提示") }
// 失败回调中调用 feedback.show("操作失败", FeedbackKind.Failure)
// 结果未知时调用 feedback.show("请核对结果", FeedbackKind.Pending)
```

**iOS**

```swift
// 每次创建新的 CampusFeedback，重复文案也会重新计时。
@State private var event: CampusFeedback?

var body: some View {
    Button("显示提示") { event = CampusFeedback("操作成功", .success) }
        .campusFeedback($event)
}
// 失败回调中调用 event = CampusFeedback("操作失败", .failure)
// 结果未知时调用 event = CampusFeedback("请核对结果", .pending)
```

## CampusFeedbackHost / CampusFeedbackBanner · 弹层提示

[Android · CampusFeedback.kt](../apps/android/app/src/main/java/com/campusbox/hunau/ui/CampusFeedback.kt) · [iOS · CampusFeedback.swift](../apps/ios/HUNAU/Shared/UI/CampusFeedback.swift)

### 复用示例

**Android**

```kotlin
// 在弹层内创建独立状态，将宿主放在内容上方。
val feedback = remember { FeedbackState() }
Box(Modifier.fillMaxSize()) {
    Button(onClick = { feedback.show("操作失败", FeedbackKind.Failure) }) { Text("显示提示") }
    CampusFeedbackHost(feedback, Modifier.align(Alignment.TopCenter).statusBarsPadding())
}
```

**iOS**

```swift
// 在弹层根视图挂载横幅。关闭后要显示的提示在父视图 onDismiss 中触发。
@State private var event: CampusFeedback?

var body: some View {
    Button("显示提示") { event = CampusFeedback("操作失败", .failure) }
        .campusFeedback($event, alignment: .top)
}
```

## RepairAttachment · 附件图片

[iOS · RepairDetails.swift](../apps/ios/HUNAU/Features/Repair/RepairDetails.swift)

### 复用示例

**iOS**

```swift
// 传入 RepairAPI 和文件原始元数据。证件图片仅在点击后加载。
RepairAttachment(api: api, file: file, showThumbnail: true)
// 需要删除操作时传入回调。
RepairAttachment(api: api, file: file, remove: onRemove)
```

## ChildBack / NavigationStack · 预测性返回

[Android · CampusNavigation.kt](../apps/android/app/src/main/java/com/campusbox/hunau/navigation/CampusNavigation.kt) · [iOS · CampusNavigationView.swift](../apps/ios/HUNAU/Shared/Navigation/CampusNavigationView.swift)

保留二级页面预测性返回手势。Android 路由返回交给 `NavHost`，页内详情使用 `ChildBack`，避免普通 `BackHandler` 截断手势进度。iOS 保留原生侧滑。取消手势时停留在当前页，完成时只退一级。

### 复用示例

**Android**

```kotlin
// 导入 com.campusbox.hunau.navigation.ChildBack。仅详情接管手势，写入期间保护操作。
ChildBack(enabled = detail != null, writing = submitting, back = { detail = null }) {
    if (detail == null) ListContent() else DetailContent()
}
```

**iOS**

```swift
// 在已有 NavigationStack 内使用系统导航入口。
NavigationLink("查看详情") { DetailContent() }
```

## WindowInsets 与 hunauBackground

[Android · CampusNavigation.kt](../apps/android/app/src/main/java/com/campusbox/hunau/navigation/CampusNavigation.kt) · [iOS · HUNAUTheme.swift](../apps/ios/HUNAU/Shared/UI/HUNAUTheme.swift)

背景铺至屏幕边缘，固定操作留在安全区内。由一层容器处理键盘避让。

### 复用示例

**Android**

```kotlin
// 将安全距离放在滚动区域内，内容可滚过系统栏下方。
Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))) {
    Text("内容")
}
```

**iOS**

```swift
// 保留系统安全区，让背景延伸至屏幕边缘。
ScrollView { Text("内容").padding(16) }
    .hunauBackground()
```

# HUNAU Android 界面规范

## 阅读层级与布局

以「后勤报修 → 工单详情」为参照。先展示页面标题和关键结果，再按任务分组，最后展示操作与辅助信息。使用 HUNAUTheme 和 MaterialTheme.typography。

|用途|样式|字号 / 行高|字重|
|---|---|---|---|
|页面、弹窗标题|titleLarge|22 / 28 sp|中粗|
|分组标题|titleMedium|16 / 24 sp|粗|
|正文、字段值|bodyLarge|16 / 24 sp|常规|
|字段名|bodyMedium|14 / 20 sp|常规|
|时间、辅助说明|labelMedium、bodySmall|12 / 16、13 / 18 sp|中等、常规|
|状态|CampusStatusText|16 / 24 sp|半粗|

页面内边距和分组间距 16dp，组内间距 10dp，横向字段间距 8dp。点击区域至少 48×48dp。使用最小高度，允许文字换行。课表等密集网格按字体缩放调整行高，摘要可省略，点击后展示完整内容。

## 颜色和液态玻璃

全应用固定使用亮色主题，包括系统栏、底部导航和弹窗。禁止跟随系统切换暗色。正文用 onSurface，字段名与辅助信息用 onSurfaceVariant，强调用 primary，错误用 error。状态同时给出文字。保留门禁码白色识别区。普通玻璃容器使用 Modifier.campusGlass()，默认圆角 20dp，对话框 28dp。保留拖动跟随、模糊与折射，不叠加多层玻璃。

## 公共组件

从 com.campusbox.hunau.ui 导入。下表按声明顺序列出参数，带默认值的参数可以省略。

|组件|参数|用途|
|---|---|---|
|CampusGlassButton|label, onClick, modifier = Modifier, enabled = true, compact = false, checked = null|门禁码刷新、重试、新建、可选项|
|CampusActionButton|label, onClick, modifier = Modifier, enabled = true, destructive = false|开水、充值、提交，关水使用 destructive|
|CampusIconAction|label, onClick, enabled = true, content|返回、刷新，label 提供无障碍名称|
|CampusRecordTabs|folders, selected, enabled, onSelect|报修和请假记录分段筛选|
|CampusRecordSummary|category, status, title, info, time, modifier, statusColor|记录列表摘要，状态默认使用主题主色|
|CampusRecordDetails|category, status, title, statusColor, content|记录详情玻璃容器与标题|
|CampusSection|title, content|分隔线、组标题与纵向内容|
|CampusInfoRow|label, value, color = null, long = false|短字段左右分栏，长字段上下排列，空值隐藏|
|CampusStatusText|text, color = MaterialTheme.colorScheme.primary|语义状态|
|CampusGlassDialog|close, content|自定义选择、时间、预览|
|CampusGlassAlertDialog|onDismissRequest, title, confirmButton, dismissButton = null, text = null|详情、确认、删除、版本更新|
|CampusDateTimePicker|value, withTime, title, close, save|报修和请假共用日期时间选择，上海时区，输入输出为毫秒时间戳|
|CampusGlassDatePickerDialog|onDismissRequest, confirmButton, dismissButton, content|日期选择，内部 DatePicker 使用透明底色|

普通确认框正文已支持滚动，禁止再套同方向无限高度滚动容器。自定义弹窗由内容负责滚动。全屏图片和支付收银台保留全屏。确认和取消使用明确的动作文案。

```kotlin
@Composable
internal fun OrderSummary(number: String, note: String, busy: Boolean, refresh: () -> Unit) {
    CampusSection("工单信息") {
        CampusInfoRow("工单编号", number)
        CampusInfoRow("故障说明", note, long = true)
        CampusGlassButton("刷新", refresh, enabled = !busy)
    }
}

@Composable
internal fun ConfirmPayment(close: () -> Unit, pay: () -> Unit, amount: String) {
    CampusGlassAlertDialog(
        onDismissRequest = close,
        title = { Text("确认充值") },
        text = { CampusInfoRow("金额", amount) },
        confirmButton = { TextButton(onClick = pay) { Text("确认充值") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    )
}
```

## 表单和反馈

输入使用 CampusTextField，错误紧邻输入项，金额和单位一起显示。加载时保留原布局并显示进度，禁用重复提交。空状态说明当前无数据，可恢复错误给出重试入口。结果未确认时提示先核实，禁止自动重提。

## 新页面开发约束

- 优先复用公共组件，禁止复制按钮和弹窗样式。新增公共组件时同步更新本文和示例。
- HUNAUTheme 默认关闭 Material 3 涟漪。仅 CampusGlassButton 在组件内部恢复涟漪。自定义 clickable 使用 indication = null，仅需监听按压时传入共享的 interactionSource。禁止业务层自行添加涟漪。
- 凡有独立外形的按钮（实色、玻璃、描边及筛选按钮）共用 campusButtonPress。按下缩至 96% 并加深内阴影，松手轻微超调回弹，取消时平滑复位。
- 充值、开关水等主操作使用 `CampusActionButton("充值", confirm)`，自定义配色使用 `CampusFilledButton(onClick = select, colors = colors) { Text("微信支付") }`。描边按钮使用 `CampusOutlinedButton(onClick = save) { Text("保存草稿") }`，玻璃选择项使用 `Modifier.campusGlassChoice(enabled, onClick)`。
- 禁止随意硬编码字号、颜色和透明度。使用主题样式，特殊图像识别区和状态配色单独验证对比度。

## 验收清单

- [ ] 登录、课表、校园卡、充值、交易、电费、用水、报修和个人中心逐页核对。
- [ ] 系统开启暗色后仍保持亮色。小屏、大字体、键盘弹出时检查换行、遮挡、底部导航和滚动。
- [ ] 检查仅可用的 CampusGlassButton 有涟漪。其他按钮、列表和导航无涟漪。切换及拖动导航时文字无重影。验证加载、空数据、错误和防重复提交。
- [ ] 核对日期选择、确认取消、图片预览与支付返回。运行 gradlew.bat assembleDebug testDebugUnitTest。

## 返回、操作反馈和数据

- 底栏切换保留各页状态，系统返回回到桌面。从「更多」打开的服务使用独立二级路由，返回恢复「更多」的位置。二级页使用轻量位移和淡入淡出，并跟随系统预测性返回进度。
- 充值、缴费、开关水等操作结果只使用 `CampusFeedbackHost` 和 `OperationResult` 倒计时横幅。成功约 3 秒消失，失败与待确认约 4.5 秒消失。流水号等细节按需展开。支付结果不明时提示核对。
- 微信支付选中使用 `#1AAD19`，支付宝使用 `#1677FF`。两者均使用明确的选中标识和 48dp 点击目标。
- 通过 `readRequest` 处理可重复的只读请求。瞬时失败在 400ms、1200ms 后重试。充值、缴费、开关水和提交请求不使用此入口。
- 持久化通过 `CampusLocalStore`。首次启动在 IO 线程迁移旧偏好，登录会话继续使用 Keystore 加密。课表、用水设备号和电表按账号存放。无归属的旧课表独立保留。
- 自动发现新版本时，在液态底栏上方显示版本提示条。点击后打开更新说明弹窗，下滑提示条可收起。提示条复用导航的玻璃背景采样，并以弹性位移、轻微形变和低成本折射完成过渡。

# HUNAU 双端架构

Android 使用 Kotlin 和 Jetpack Compose，iOS 使用 Swift 和 SwiftUI。两端按业务功能划分目录，在现有应用目标内组织代码。本文约定模块职责和跨端行为，具体组件及带注释的调用示例见[组件复用指南](record-ui.md)。

## 代码地图

以下路径分别相对于 [Android 源码根目录](../apps/android/app/src/main/java/com/campusbox/hunau/) 和 [iOS 应用源码根目录](../apps/ios/HUNAU/)。

| 职责 | Android | iOS |
|---|---|---|
| 启动、依赖组装、登录状态切换 | `MainActivity.kt`、`app/CampusApp.kt` | `App/HUNAUApp.swift`、`App/AppEnvironment.swift`、`App/AppRootView.swift` |
| 会话、认证和账号信息 | `core/session` | `Core/Session` |
| 请求参数、错误分类和读取重试 | `core/network` | `Core/Network` |
| 本地数据读写与迁移 | `core/storage` | `Core/Storage` |
| 通知、后台调度 | `core/notification`、`app/BackgroundRefresh.kt` 及各功能的提醒入口 | `Core/Notification`、`App/Study` |
| 服务目录、底栏和页面路由 | `navigation` | `Shared/Navigation` |
| 主题、弹窗和公共交互 | `ui` | `Shared/UI`、`LiquidGlassKit` |
| 教务、学工与校园卡共享访问 | `shared/academic`、`shared/studentaffairs`、`shared/campuscard` | `Shared/Academic`、`Shared/StudentAffairs`、`Shared/CampusCard` |
| 各业务页面、状态、数据和规则 | `feature/<小写功能名>` | `Features/<功能名>` |

功能目录双端对应。账号与设置包含 Login、Profile、Update，学习功能包含 Timetable、Score、Homework、Notice，校园服务包含 Leave、Survey、Bus、Library、Card、Recharge、Transactions、Water、Electricity、Repair。展示分组由服务目录定义。

iOS 的 [Shared](../apps/ios/Shared/) 位于应用目录外，由应用和 [CourseWidgets](../apps/ios/CourseWidgets/) 共用。应用内的 `HUNAU/Shared` 存放主应用共享能力。Xcode 工程使用文件系统同步分组。迁移时保留整个 `apps/ios`，确保 `HUNAU.xcodeproj` 和 `Vendor` 同级，并保留 [SwiftSoup 包清单](../apps/ios/Vendor/SwiftSoup/Package.swift) 和 Sources。

## 调用关系

```text
Screen / View                展示、手势、草稿、页面生命周期
    ↓ 用户事件    ↑ 状态
ViewModel / ObservableObject 协调任务、取消、提交互斥、错误反馈
    ↓
Repository                   多来源选择、结果转换、缓存策略
    ↓
API / Parser / LocalStore    服务协议、解析和持久化
```

简单功能可直接调用 API。出现多数据源、缓存回退或跨接口协调时再提取 Repository。将可独立测试的时间计算、筛选和校验写成纯函数。公共 UI 只处理展示和交互，业务页面或模型决定请求条件、统计口径和生效时机。

同一系统的多个功能复用访问入口。课表和成绩使用 `AcademicGateway`，请假和问卷使用 `StudentClient`。水电、充值、消费记录等按需复用 `CardHome` 和校园卡客户端。新增服务时将共享认证和入口查询放入对应的共享目录，业务字段、写入规则和页面状态留在功能目录。

## 会话与后台工作

- Android 前台、广播和提醒通过 [SessionStore.get(context)](../apps/android/app/src/main/java/com/campusbox/hunau/core/session/SessionStore.kt) 取得同一个进程实例。凭据和 Cookie 沿用 Android Keystore 加密存储。并发续登共享进行中的任务。登录绑定、退出和成功续登会改变会话代次。
- 后台工作开始时取得 `snapshot()`。网络操作在锁外执行，写入基线、更新作业缓存或发通知前先检查协程取消状态，再用 `ifCurrent(snapshot)` 核对会话实例和代次。账号相同也可能已重新登录。账号数据使用既有账号键隔离，避免改名导致旧缓存不可读。
- [BackgroundRefresh](../apps/android/app/src/main/java/com/campusbox/hunau/app/BackgroundRefresh.kt) 串行协调多次启动，每轮并发检查作业、通知和工单。单项失败保留该项上次成功的基线。首次同步建立基线，后续按记录标识或工单状态判定变化。广播通过 `goAsync()` 延长生命周期，综合刷新和作业广播最多等待 8 秒，超时取消任务并在 `finally` 释放广播。阻塞式请求可能稍后才返回，仍需保留提交前检查。
- iOS 由 `HUNAUEnvironment` 组装 `CampusSessionCoordinator`、网络传输和本地存储。`ServiceClient` 按请求开始时的会话代次合并 Cookie。[StudyCenter](../apps/ios/HUNAU/App/Study/StudyCenter.swift) 负责账号激活、刷新任务和深链接。切换会话时取消旧任务并按新账号恢复数据。
- iOS 的 `StudyPlan` 管理课表调整和小组件快照，`HomeworkSync` 合并作业和缓存，`StudyAlertPlan` 根据给定时间计算提醒，`StudyDelivery` 对照已投递和待投递记录更新系统通知。调用方继续使用 `StudyCenter`。

## 请求恢复与写入

1. 对明确允许重复的读取使用 Android 的 `readRequest` 或 iOS 的 `ServiceClient.read`。暂时性网络失败在 400 毫秒和 1.2 秒后各补读一次。取消立即向上传播。解析异常和业务拒绝不进入通用网络重试。
2. 区分业务系统授权和统一身份认证。业务令牌过期由相应访问入口处理。统一会话失效时先核对活动会话和版本，复用并发续登结果。恢复后从授权入口重建读取请求，避免沿用旧 Cookie 或令牌。
3. 预约、取消、问卷提交、充值等写入禁止放入自动重试闭包。提交期间阻止重复点击。业务拒绝展示原因，断网、超时等无法判断是否成功时提示核实结果，只能通过读取查询状态。
4. 接口特有的恢复规则留在对应服务。例如问卷允许对缺失题目或截断的响应补读一次，多选答案使用同名字段逐项编码，提交后按既有规则核验。

## 导航和新增服务

1. 在两端功能目录实现页面，检查并复用现有服务和公共组件。
2. 在 [Destination.kt](../apps/android/app/src/main/java/com/campusbox/hunau/navigation/Destination.kt) 和 [CampusDestination.swift](../apps/ios/HUNAU/Shared/Navigation/CampusDestination.swift) 登记稳定 ID、标题、短标题、图标、分组及可选资格。在 `CampusNavigation` 和 `CampusNavigationView` 绑定页面。更多页和底栏编辑器复用目录，统一传递目标。
3. 底栏按顺序保存稳定 ID。读取历史中文标题及“考试安排”“学习通通知”等别名时，过滤未知项并按首次出现的顺序去重，最多取三项。“更多”固定追加。缺少配置默认展示门禁码和课表，主动清空则仅保留“更多”。
4. 保留课程、作业深链接和页面恢复。Android 二级页面使用 NavHost 预测性返回，页内详情沿用 `ChildBack`。iOS 使用 NavigationStack 和系统侧滑。验证手势预览、取消、完成及从通知进入页面后的返回路径。

## 业务规则

### 图书馆

[Android 图书馆](../apps/android/app/src/main/java/com/campusbox/hunau/feature/library/) 和 [iOS 图书馆](../apps/ios/HUNAU/Features/Library/) 使用 `LibraryState` 文件定义页面、步骤和显示模式等类型。`LibraryModel` 持有可观察状态并协调读写。`BookingView`、`HistoryView`、`CatalogView`、`SlotEditor` 分别处理预约、记录、馆藏和时段编辑。

- `LibraryRepository` 将匹配响应转换为实际房间、时段和座位。Android 使用 `LibraryRoom`、`BookingRecord` 等数据类型，接口配置仍由模型和 API 解析。两端的 API 按房间缓存静态布局，动态占用情况按预约时段查询。保留 OpenGL 和 Metal 的渲染、布局与手势实现。
- `BookingRules` 负责时间范围、暂停时段、座位有效性和历史合并。快速匹配结果页刷新只复核原房间、时段和座位。座位找不到、重复或不可用时禁用确认并提示重新匹配。只有主动重新匹配成功后才替换结果。
- 历史分页按有效预约 ID 保留首次出现的记录，缺少 ID 时逐条保留。读取可以取消，写入期间避免切换流程或重复提交。

当前待签到预约（状态 0）在取消预约右侧提供签到。点击直接提交一次，写入期间两个按钮互斥，取消预约仍需确认。成功后用公共悬浮提示反馈并刷新，业务拒绝显示原因，结果不确定时只回读状态，禁止重发签到。

### 成绩和筛选

[Android 成绩](../apps/android/app/src/main/java/com/campusbox/hunau/feature/score/) 和 [iOS 成绩](../apps/ios/HUNAU/Features/Score/) 通过 `ScoreRepository` 组织按账号持久化的电脑端成绩、学期索引、数据来源及回退条件。`ScoreModel` 协调页面状态和请求，优先获取电脑端全量成绩。刷新失败保留已有电脑端结果，没有电脑端数据时可回退到移动端分学期查询。

成绩页优先从本地存储恢复对应账号最近一次成功的电脑端完整字段、统计和原始更新时间。缓存有效期为 10 分钟，过期后保留展示并走原有查询流程，有电脑端历史时不展示移动端。切换账号或会话代次变化时丢弃旧请求的写入。

登录或恢复会话后，进入主导航时异步检查 WebVPN 票据。缺少票据时预认证到电脑端教务首页，不提前下载成绩，不阻塞首页。预认证失败由正式查询按原有流程恢复。正式查询与预认证复用同一会话，避免同时清理票据。

首次进入课程成绩页且没有可用成绩时，立即查询电脑端，等待预认证的时间也计入首屏计时。800 毫秒内电脑端成功则跳过移动端。超过 800 毫秒仍在等待，或电脑端提前失败且允许回退时，启动一次移动端查询。移动端预览从当前标记所在学期向前查到首个非空结果。标记缺失时按北京时间和可识别的学年学期编号排除未来学期，无法识别时沿用原顺序。移动端先成功就先展示，电脑端成功后替换为全量成绩并取消未完成的移动端任务。移动端失败不改变电脑端重试判定，自动重试只查电脑端，自动预览的选择不覆盖电脑端默认学期，迟到的移动端数据不能覆盖电脑端结果。

电脑端查询暂时失败时保留已显示的成绩。每轮请求结束后等待 1 秒，使用与手动刷新相同的电脑端查询和认证流程继续尝试，不增加等待时间，不并发叠加请求。移动端已返回成绩时静默刷新，电脑端成功后立即替换并停止。仅在课程成绩页可见且联网时自动重试，离开页面、切换至等级考试或进入后台时暂停。明确的登录失败、限流等不可重试错误会停止自动请求。

首次进入和重置均选择最新已知学期，排除“学期未知”和空 ID。电脑端全量数据支持手动选择“全部学期”。`RecordFilter` 和 `FilterOptions` 只修改草稿，应用后统一生效，关闭丢弃。已有全量数据时使用本地筛选。`ScoreRules` 按当前结果计算课程数和总学分，仅在全部学期且无其他筛选时展示全量均分及平均绩点。

### 校园巴士

`BusLocation` 管理定位生命周期，`BusPolling` 负责轮询和失败等待，`BusTracker` 负责车辆状态与轨迹计算。地图、车辆绘制和页面交互保留平台实现。调整轮询时同时检查暂停、恢复、过期车辆、缩放与站点重叠。

## 验证

- Android 在 `apps/android` 运行 `gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest`。涉及数据库、导航或公共交互时，在隔离测试环境执行 `gradlew.bat -PisolatedTest :app:connectedDebugAndroidTest`，确认使用测试包。
- iOS 在 macOS 打开 `apps/ios/HUNAU.xcodeproj`，检查本地 SwiftSoup 解析，构建 HUNAU 并运行 HUNAUTests。涉及小组件时同时检查扩展和共享数据。
- 会话变更覆盖冷启动、并发续登、切换账号和旧请求延迟返回。后台变更覆盖部分失败、超时和通知去重。业务变更覆盖匹配失效、历史分页、筛选取消及重置、缓存回退和写入次数。交互还需检查双端真机、系统栏、安全区和键盘。

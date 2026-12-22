# HUNAU

当前源码版本为 **v1.5（构建号 6）**，共支持 10 项校园服务。

HUNAU 是面向湖南农业大学学生的非官方校园工具，同时提供 Android 和 iOS 客户端。登录后可以出示门禁码、查课表、成绩和学习通知、提交请假申请，也能给校园卡充值、查消费记录、用热水、缴电费和报修。

## 双平台工程

仓库同时包含 Android 和 iOS 工程。Android 工程位于 `apps/android/`，在该目录中使用 Android Studio 打开，或执行 `./gradlew assembleDebug` 构建。iOS 工程位于 `apps/ios/HUNAU.xcodeproj`，使用 Xcode 打开。

两端共用 [apps/Version.xcconfig](apps/Version.xcconfig) 中的版本号。单独复制工程时，请保留此文件与 `android/`、`ios/` 的相对位置。

[下载 HUNAU v1.5](index.html) · [首次登录](#首次登录) · [查看许可证](LICENSE)

## 安装

支持 **Android 12 及以上版本**。请打开[下载页面](index.html)，查看安装包大小、SHA-256 校验值和当前可用下载地址。下载 `.apk` 文件后在手机上打开，按系统提示完成安装。

当前 v1.5 安装包信息如下。

- 文件名：`HUNAU-release-ver1.5.apk`
- 版本：v1.5（versionCode 6）
- 大小：6,941,068 字节（约 6.62 MiB）
- SHA-256：`13a28e35576a95cd9c94367598ec29412981a52969ede9cce3db8de554fdae8c`
- 下载地址：[Cloudflare R2 首选地址](https://pub-fa8bbfa567f84511852b04303cdd9540.r2.dev/HUNAU_releases/HUNAU-release-ver1.5.apk) · [GitHub 官方地址](https://github.com/miaojunshihanhan/HUNAU/releases/download/v1.5/HUNAU-release-ver1.5.apk)

### iOS 安装包

iOS 安装包为 IPA，需要使用 SideStore 或 Sideloadly 签名后安装。IPA 与 APK 位于同一个 Cloudflare R2 目录。

- 文件名：`HUNAU-release-ver1.5.ipa`
- 版本：v1.5
- SHA-256：`1adb6a4ea6a160525552edd16e6118ebdecbba0480f629ef4ed0f813eb0ff25e`
- 下载地址：[Cloudflare R2](https://pub-fa8bbfa567f84511852b04303cdd9540.r2.dev/HUNAU_releases/HUNAU-release-ver1.5.ipa)


## 首次登录

打开应用，在「校园账号登录」页输入学号和学校统一身份认证密码，按页面提示完成验证，点击「登录校园账号」。登录后打开「门禁码」即可扫码通行。

## 校园服务

| 服务 | 使用方法 |
| --- | --- |
| 门禁码 | 打开页面出示门禁码，需要换码时点击「刷新门禁码」。 |
| 课表 | 在课表页从教务系统导入整学期课表（共 20 周），也可以选择 WakeUp 课程表导出的备份文件。左右滑动切换周次，点击课程查看教室、教师和节次。 |
| 宿舍用水 | 可直接进入用水页。设备码优先填入已绑定设备，未绑定时使用上一次成功开启用水的设备。结果和流水号可在页面查看。 |
| 宿舍电费 | 先查看不可充值时段，再选择宿舍房间，查看电费余额。充值时输入整元金额，核对房间和金额后确认，款项从校园卡余额扣除。 |
| 校园卡充值 | 查看不可充值时段，输入金额后选择微信支付或支付宝。返回应用后可刷新并核对到账结果。 |
| 消费记录 | 查看校园卡交易明细，核对消费时间和金额。 |
| 后勤报修 | 选择报修类别，填写故障地点和问题描述，核对后提交报修。 |
| 成绩查询 | 优先查询电脑端教务。临时不可用时保留本次登录的电脑端成绩并显示更新时间，无缓存时可查看标注来源的移动端成绩。 |
| 学习通知 | 按「全部通知」「未读」「已读」筛选，点开通知查看发送人、时间和正文。 |
| 请假申请 | 选择请假类型，填写起止时间和事由，按需添加证明材料后提交申请。 |

在「更多」中可以查看全部服务，选择最多三个常用入口放到底部导航，并调整顺序。图书馆预约暂未开放。

## 检查更新

打开 **更多 → 设置 → 立即检查更新**。启动检查默认开启，每 24 小时最多自动检查一次。两端从 GitHub 正式发布中读取版本号和发布说明，Android 只提示带可用 APK 的版本，iOS 只提示带 IPA 的版本。安装包均从 Cloudflare R2 下载。iOS 下载后还需通过兼容的签名工具安装。

### 发布新版本

1. 将 `apps/Version.xcconfig` 中的 `MARKETING_VERSION` 改为新版本号，例如 `1.6`。按发布平台分别递增 Android 的 `versionCode` 和 iOS 的 `CURRENT_PROJECT_VERSION`，并构建安装包。
2. 先将 `HUNAU-release-ver1.6.apk` 和 `HUNAU-release-ver1.6.ipa` 上传到 R2 的 `HUNAU_releases/` 目录，确认可下载。
3. 在 GitHub 创建 `v1.6` 正式 Release，附上同名安装包并填写发布说明。两个平台共用一个标签。只发安卓时，两处都只上传 APK，iOS 会继续查找上一个带 IPA 的正式版。

## 许可证

本项目代码采用 [GNU GPL v3.0](LICENSE)，许可证允许商业使用，但作者禁止商用。分发修改后的程序时，须保留适用的版权与许可声明、注明修改，并按 GPLv3 的要求提供对应源代码。

## 致谢
本项目的校园相关核心能力实现，大量参考与依赖了开源项目 [chilleast_core](https://github.com/SoilZhu/chilleast_core)，感谢其提供的完整校园服务协议封装、统一会话管理以及教务、图书馆、校园生活等场景的成熟SDK实现，为项目开发节省了大量底层对接成本。

# 更新日志（Changelog）

所有版本变更均按时间倒序记录在此，发版工作流会自动读取对应版本条目同步至 GitHub Releases、`latest.json` 与官网下载页。

## [1.0.15] - 2026-12-04

### 改进
- 统一将设置页的版本显示移至底部「关于」卡片，移除顶部右上角重复版本号：`direct` 渠道显示「检查更新（当前版本 x.y.z）」并可点击检测新版；`play` 渠道仅显示静态「软件版本 x.y.z」，不包含检查更新入口。
- 清洗发版工作流写入 `latest.json` 的更新说明，自动去除 Markdown 符号以优化应用内弹窗可读性。

## [1.0.14] - 2026-12-04

### 新增
- 设置页新增「检查更新」入口（支持点击右上角版本号或列表项检查），并在应用冷启动时静默检查一次新版本（无后台定时任务，支持忽略指定版本）。
- `direct` 渠道新增应用内更新下载、**SHA-256** 完整性校验及 `FileProvider` 系统安装流程（带未知来源安装权限引导与下载失败降级浏览器兜底）。
- 拆分 Gradle `direct` 与 `play` 双渠道构建变体，`play` 渠道完全移除 `REQUEST_INSTALL_PACKAGES` 权限以适配 Google Play 政策要求。
- 新增静态官网下载页（`web/index.html`）及 GitHub Actions 自动构建、发布 GitHub Releases 并同步至 Cloudflare R2（`https://daymark.zhaoy.uk/`）的流水线。

### 改进
- 将 Release 签名密码从 `app/build.gradle` 剥离至环境变量与本地被忽略的 `keystore.properties`，保障开源仓库安全。

## [1.0.13] - 2026-12-03

### 发布基线
- 完成「朝历 1.0.13」全原生 Android Views 实现（包名 `hk.daymark.clock`，`minSdk 26`、`targetSdk 34`）。
- 实装 2025–2027 年香港 1823 官方公众假期双语离线快照、个人与共享休假、`.ics` 文件 / HTTP(S) 网址订阅 / 手机只读日历导入及严格补班匹配。
- 实装五层日期规则求值、横向景深月历翻页、全屏锁屏响铃（Direct Boot 加密重启未解锁前支持）、多闹钟并发队列与 15 秒指数渐强音频播放。
- 通过全部 30 项日期规则对照用例、5 份 iCalendar 导入对照样本及 Android 13 模拟器真机级实测验证。

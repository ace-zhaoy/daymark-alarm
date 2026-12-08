# 朝历 Daymark

**朝历（Daymark）** 是一款专注于「**智能避开假期、休假与自动补班**」的轻量级原生 Android 闹钟应用（包名 `hk.daymark.clock`，Android 8.0+ / API 26+）。纯原生 Android Views 构建，无广告、无后台追踪，支持 Direct Boot 锁屏开机未解锁前准时响铃。

- **下载主页（Cloudflare R2 CDN）**：<https://daymark.zhaoy.uk/>
- **版本归档与源码**：<https://github.com/ace-zhaoy/daymark-alarm/releases>

---

## 核心特性

1. **内置香港官方公众假期（离线可用）**
   - 预置 2025–2027 年香港政府 1823 官方简体/繁体双语公众假期快照，支持有网时后台检查官网更新（失败仍保留已缓存数据）。
2. **多源假期与严格补班识别**
   - 支持 **个人休假**、**共享休假（「我的休假」）**、**本地 `.ics` 文件导入**、**HTTP/HTTPS 订阅地址（含查询参数）** 与 **系统手机日历只读同步**。
   - 完整解析 RFC 5545 `RRULE` / `RDATE` / `EXDATE` / `RECURRENCE-ID` / `THISANDFUTURE`，自动拒绝亚天级高频率规则；重复闹钟精准识别「补班 / 調休上班」并可逐日强制加响或跳过。
3. **五层日程优先级 & 原生交互体验**
   - 首页五天预览汇总全部已启用闹钟。登记休假时可预览影响并单独选择本次要跳过的闹钟。重复闹钟支持只改下一次时间，已结束的一次性闹钟可选日期再响一次。
   - 严格按「关闭 > 手动加响/跳过 > 假期与休假 > 重复闹钟补班 > 星期掩码/一次性日期」顺序求值，支持横向视差缩放月历与 30 天安排总览、一次性冲突校验、跳过下次及撤销。
4. **系统级可靠响铃 & Direct Boot**
   - 使用 `AlarmManager.setAlarmClock` 精确调度与单调时钟防误判；支持设备加密保护区（Direct Boot `boot_rules` 脱敏保存，重启未输密码即可在锁屏响铃）、多闹钟并发队列与 `USAGE_ALARM` 15 秒指数渐强（从目标增益的 5% 起响，兼容系统 `mode_ring_up`）。
5. **应用内更新与多渠道隔离**
   - **`direct` 渠道**（官网 / GitHub Release 分发）：支持冷启动静默检测（仅一次，不设后台定时任务）与设置页手动检查更新，HTTPS 下载后经 **SHA-256** 完整性校验直接拉起系统安装。
   - **`play` 渠道**（Google Play 兼容版）：完全剥离 `REQUEST_INSTALL_PACKAGES` 与 `FileProvider`，保持基础清单精简纯净。

---

## 构建、测试与发版

### 环境基线
- Java 17 · Gradle 8.9 · AGP 8.7.3
- `minSdk 26` · `targetSdk 34` · `compileSdk 35`

### 1. 运行单元测试
```bash
./gradlew testDirectReleaseUnitTest testPlayReleaseUnitTest
```
测试套件覆盖 30 项日期规则对照用例（`D01`–`D30`）、5 份 iCalendar 导入样本、香港简繁双语完整性、Direct Boot 脱敏计划及 `AppUpdater` 校验逻辑。

### 2. 本地签名配置
在项目根目录新建 `keystore.properties`（已被 `.gitignore` 忽略，请勿提交）：
```properties
storeFile=app/daymark-release.jks
storePassword=你的密钥库密码
keyAlias=你的密钥别名
keyPassword=你的密钥密码
```
打包命令：
```bash
# 官网直装版 APK（含应用内更新）
./gradlew assembleDirectRelease

# Google Play 合规 AAB（无安装未知应用权限）
./gradlew bundlePlayRelease
```

### 3. CI 自动发版（GitHub Actions + Cloudflare R2）
推送 `v*` 标签（如 `git tag -a v1.0.14 -m "Release v1.0.14" && git push origin v1.0.14`）将自动执行 [release.yml](.github/workflows/release.yml)：
1. 运行 `direct` 与 `play` 双渠道单元测试并构建签名 APK & AAB；
2. 自动从 [CHANGELOG.md](CHANGELOG.md) 提取对应版本更新日志并发布至 GitHub Releases；
3. 同步上传 `daymark-<version>-direct-release.apk`、`daymark-latest.apk`、`latest.json` 及 [web/index.html](web/index.html) 至 Cloudflare R2，刷新 <https://daymark.zhaoy.uk/>。

补传历史版本时，在 GitHub Actions 的发布工作流选择 `master`，将原标签填入 `archive_tag`。这个入口会先核对当前发布版本，较早标签只补传归档。

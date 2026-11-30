# 开发与发布工作流

## CI

`CI Build` 检查推送到 `main` 的改动和面向 `main` 的 PR，也可在 Actions 手动触发。它使用 JDK 25 和 Android SDK Platform 37.2，执行 `assembleDebug`、Android 单测、`lintDebug` 和导入脚本测试，上传调试 APK，保留 7 天。产物文件名包含版本和 CI 运行序号。

## 发布构建

发布工作流从 `vX.Y.Z` 标签构建同一提交下的已签名 APK，也可在 Actions 手动触发并填写版本号。标签必须与 `app/build.gradle.kts` 的 `versionName` 一致（带不带 `v` 前缀均可），发布说明优先取自根目录 `changelog.md` 中对应的 `## X.Y.Z` 段落，找不到时使用内置的下载说明。应用内日志随包读取同一个文件。

1. 在发布提交中更新 `versionName`、递增 `versionCode`，并记录本次变更。
2. 在 GitHub 仓库的 **Settings → Secrets and variables → Actions** 配置下表的签名 Secrets。
3. 将提交推送到 GitHub，然后推送对应标签。首次发布标签为 `v0.1.0`。
4. 也可以手动运行并填写版本号：工作流会递增 `versionCode`、更新 `versionName`、提交回 `main` 后再构建。
5. 工作流会上传签名 APK 和 SHA-256 校验文件，产物保留 30 天，并直接发布 GitHub Release（非草稿）。

| Secret | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | 发布 keystore 的 Base64 内容 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 发布签名的别名 |
| `KEY_PASSWORD` | 签名密钥密码 |

本地发布构建将 keystore 放在项目根目录的 `release.keystore`，用环境变量提供后三项，再执行 `./gradlew :app:assembleRelease -PreleaseRepository=owner/repository`。正式工作流自动设置更新检查仓库为当前仓库。项目忽略 keystore，请备份正式签名密钥以便未来覆盖安装。

## 提交前

运行单测、Lint 和导入脚本测试。账号、会话 Cookie、抓包、设备日志及签名凭据留在本机。提交前检查 Git 暂存区。

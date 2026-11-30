# 开发与发布工作流

## CI

`CI Build` 检查推送到 `main` 的改动和面向 `main` 的 PR，也可在 Actions 手动触发。它使用 JDK 25 和 Android SDK Platform 37.2，验证 Android 单测、Lint、导入脚本测试，上传调试 APK，保留 7 天。产物文件名包含版本和 CI 运行序号。

## 发布构建

发布工作流从 `vX.Y.Z` 标签构建同一提交下的已签名 APK。标签必须与 `app/build.gradle.kts` 的 `versionName` 一致，发布说明取自根目录 `changelog.md` 中对应的 `## X.Y.Z` 段落。应用内日志随包读取同一个文件。

1. 在发布提交中更新 `versionName`、递增 `versionCode`，并记录本次变更。
2. 在 GitHub 仓库的 **Settings → Secrets and variables → Actions** 配置下表的签名 Secrets。
3. 将提交推送到 GitHub，然后推送对应标签。首次发布标签为 `v0.1.0`。
4. 已有标签也可以在 Actions 中手动选择该标签运行，默认生成草稿。工作流会上传签名 APK 和 SHA-256 校验文件，产物保留 30 天。已经发布的版本不会被同标签覆盖。

| Secret | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | 发布 keystore 的 Base64 内容 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 发布签名的别名 |
| `KEY_PASSWORD` | 签名密钥密码 |

本地发布构建将 keystore 放在项目根目录的 `release.keystore`，用环境变量提供后三项，再执行 `./gradlew :app:assembleRelease -PreleaseRepository=owner/repository`。正式工作流自动设置更新检查仓库为当前仓库。项目忽略 keystore，请备份正式签名密钥以便未来覆盖安装。

首次公开版使用版本名 `0.1.0`、版本代码 `4`，便于同签名的开发包准备升级测试。签名不同的调试版与公开版之间，先导出备份再迁移应用数据。

## 提交前

运行单测、Lint 和导入脚本测试。账号、会话 Cookie、抓包、设备日志及签名凭据留在本机。提交前检查 Git 暂存区。

# NJUScheduleX Android

基于 Miuix 的南京大学课表与校园自动化应用。课表可离线查看，支持教务导入、学习管理和按课表执行的自动化。

## 功能

- **今日与周课表** · 查看当天课程和待办，搜索课名、教师或地点，手工编辑多段排课，调整课程颜色、附加信息、周课表字体和行高。
- **教务导入与同步** · 优先使用南大官方 App 课表，本科教务、本科选课、研究生教务和研究生选课可作为备选。支持的来源可用本机登录会话后台同步，在导入预览中确认与本地修改的冲突。
- **自动化** · 设置首节课闹钟、课程提醒、静音与勿扰、携带清单和课程资料汇总。按设备能力显示安卓实时通知或小米超级岛。
- **学习与桌面组件** · 集中管理待办、考试、复习计划与提醒，可添加今日课程、学习待办和考试倒计时组件。
- **设置与备份** · 支持主题、两种玻璃底栏、宽屏侧栏、中英双语、设置导入导出及 JSON 全量备份与恢复。

## 下载与兼容性

发布后，从仓库右侧的 **Releases** 下载 arm64-v8a 签名 APK。使用相同签名的后续 APK 可以覆盖安装。

Android 13 及以上。小米超级岛需要兼容的 HyperOS 版本及系统授权。高级设置中的 Root 入口限小米、Redmi 和 POCO，Shizuku / Sui 是另一种可选权限来源。后台自动化配置一次后可在手机重启并首次解锁时恢复，提交系统闹钟还取决于时钟应用和所选权限来源。

从主导航顶栏的头像进入校园账号页，可以查看登录状态并设置本机显示名和头像。账号密码与滑块在校方页面输入，首选来源的课表会话会在本机加密保存用于同步。备份不包含会话。会话到期后需重新登录。学校服务可能需要校园网或校方 VPN。

## 构建

需要 JDK 25、Android SDK Platform 37.2，以及仓库中的 Gradle Wrapper。用 Android Studio 生成 `local.properties`，或设置 `ANDROID_HOME`。

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
node --test app/src/test/js/school-extract.test.cjs
```

Windows 上使用 `gradlew.bat`。调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 文档

- [更新日志](changelog.md)
- [开发与发布工作流](docs/WORKFLOW.md)
- [界面规格](docs/UI.md)
- [教务导入与参考资料](docs/RESEARCH.md)

## 开源许可

项目采用 [Apache-2.0](LICENSE)。界面与工作流参考 MiuixGuiTemplate，第三方依赖和参考项目见[第三方许可与致谢](app/src/main/assets/licenses/NOTICES.txt)。应用的「设置 → 关于」可离线查看相关许可。

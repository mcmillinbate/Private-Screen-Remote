# PSR（Private Screen Remote）

PSR 是在 Screen Remote **4.4.3.22 arm64-v8a 官方 release APK** 上做的隐私向改包。本目录只存放改包脚本和注入代码，**不包含**原版或改版 APK：Screen Remote 的 Android 端是闭源软件，请自行从官方 Releases 下载原版 APK 后在本地构建，构建出的 APK 仅供自用。

## 改动

| 项目 | 说明 |
| --- | --- |
| 隐私界面（强制） | 所有 Activity、对话框、弹出层、悬浮窗都强制带 `FLAG_SECURE`：禁止截屏和录屏，最近任务里只显示空白预览。原设置「通用 → 允许录屏」已失效，并被替换成「应用锁」入口。 |
| 从最近任务中隐藏（可选） | 应用锁设置页中的开关，开启后离开 PSR 时它不会出现在最近任务列表中。默认关闭。 |
| 盲点应用锁 | 退出应用、切到后台或灭屏后自动锁定。再次打开时是全屏黑屏，不显示任何内容。在屏幕左半边或右半边按顺序盲点出口令，点击没有任何反馈，然后按返回键确认。口令正确直接进入；错误则提示「再按一次退出」并清空输入，此时不再点击、直接再按一次返回键就退出应用。没有错误次数限制，口令长度不限。 |
| 应用名 / 包名 | 应用名改为 `PSR`，包名改为 `com.psr.app`，FileProvider、startup provider 和动态广播权限也一并改名，因此可以和原版共存。 |
| 图标 | 透明背景上的白色圆环：Android 8+ 用 adaptive icon，并带 monochrome 层，支持主题图标；Android 6–7 用 PNG。 |

应用锁入口：**设置 → 通用 → 应用锁**，原「允许录屏」那一行。在这里设置口令时要输入两遍确认，之后也可以修改口令或关闭应用锁。口令只保存加盐 SHA-256，不存明文，存放在应用私有目录的 `shared_prefs/psr_privacy.xml`。

## 构建

```bash
psr/build.sh /path/to/Screen.Remote-arm64-v8a-4.4.3.22.apk
```

- 需要 bash、curl、unzip、python3、JDK 17+、Maven。apktool、Android build-tools、android.jar 会在首次运行时下载到 `.psr-build/tools/`，该目录已被 git 忽略。
- 产物在 `.psr-build/PSR-arm64-v8a-4.4.3.22.apk`。
- 签名：首次构建会生成 `.psr-build/psr-release.jks` 和对应的密码文件 `psr-release.jks.pass`。**请妥善保存这两个文件**，以后的更新必须用同一把密钥签名，否则无法覆盖安装。也可以通过 `PSR_KEYSTORE`、`PSR_KEY_ALIAS`、`PSR_KS_PASS` 指定自己的密钥。
- 包名改了，签名也不同，PSR 会作为一个新应用安装，原版的数据不会自动迁移。

## 文件

- `build.sh`：完整流水线，依次是解包、打补丁、编译注入代码、打包、对齐、签名。
- `patch.py`：对 smali、清单和资源做的所有修改。每处修改都会校验命中次数，输入版本不对时直接报错退出。
- `inject/java/com/psr/privacy/`：注入的 Java 代码。`PrivacyGuard` 负责窗口安全标志、锁定状态和口令；`LockView` 是黑屏锁窗口；`LockSettingsActivity` 是设置页。
- `inject/smali/`：连接原应用混淆类的胶水代码，即设置行的点击回调。
- `res/`、`make_icon.py`：圆环图标资源及其 PNG 生成脚本。

## 已知限制

- 补丁依赖 4.4.3.22 的混淆类名，例如 `vk3`、`p9`、`kq0`、`d61`、`pk1`。升级原版时需要重新定位这些位置。
- 应用锁只覆盖 PSR 自己的界面。原版的「调试小窗」这类显示在其他应用之上的悬浮窗，在锁定状态下不会被遮住，但它们同样带 `FLAG_SECURE`。
- 跳转到系统页面后（例如文件选择器、系统设置、安装器）再返回，也算离开过应用，会要求重新解锁。
- 原版的匿名统计和每日日志上传开关（设置中可关闭）、GitHub 更新检查、`screen-remote://` URL Scheme 都保持原样。

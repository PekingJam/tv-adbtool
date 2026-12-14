# 电视助手（TV ADB Tool）

用手机通过 WiFi ADB 操作安卓电视：装 APK、往电视输入框打字、遥控按键。

## 功能

- **连接**：填电视 IP（默认 `192.168.0.123`）和端口（默认 `5555`），一键连接，显示电视型号和系统版本。
- **安装应用**：从手机里选一个 APK，流式装到电视上（不落临时文件、不需要电视 Root）。
  优先用 `cmd package install-create/install-write/install-commit`；老系统自动退回
  「sync 推文件 + pm install」。
- **输入文字**：英文/数字走系统 `input text`（电视上什么都不用装）；中文走 ADBKeyboard
  的 base64 广播（App 自带该输入法安装包，一键装好并切为电视默认输入法，可一键切回原输入法）。
- **实时同步**：打开「实时同步（打字即发）」后，手机上边打字电视边出字，只发送改动的部分
  （纯追加发增量，退格/粘贴整段重发）；打开「同步电视端的修改」后每 2 秒读一次电视输入框，
  在电视上改字手机上也会跟着变（靠 `uiautomator dump` 读界面树，电视需要有焦点上的输入框）。
- **遥控按键**：返回 / 主页 / 确定 / 上下左右。
- **一次授权，长期有效**：App 首次启动就生成一对 RSA 密钥并存在自己私有目录（`files/adbkey.pk8`），
  之后每次连接都用同一把密钥。电视上第一次弹「允许 USB 调试」时勾选「一律允许使用这台计算机」，
  以后不会再问。

## 用法

1. 电视打开「开发者选项 → USB 调试 / 网络调试（ADB over network）」，确保 5555 端口可连。
2. 手机和电视连同一个 WiFi。
3. 打开 App，确认 IP/端口，点「连接」。
4. 电视上弹出授权框时勾选「一律允许使用这台计算机」再点「允许」。
5. 之后就能装应用、发文字了。

中文输入需要先点一次「中文输入组件 → 安装并启用」（会装 ADBKeyboard 并切成电视默认输入法）。
不用了可以点「恢复原输入法」。

## 技术要点

- 自己实现 adb 传输层（24 字节报文头 + CNXN/AUTH/OPEN/WRTE/OKAY/CLSE），不依赖
  `adb` 可执行文件、不依赖 Root。
- ADB 认证：把 adbd 发来的 20 字节 token **当作摘要**，拼 SHA-1 的 DigestInfo 后做
  PKCS#1 v1.5 私钥运算（这就是 AOSP 的 `RSA_sign(NID_sha1, token, 20, …)` 语义；
  用 JCA 的 `SHA1withRSA` 会多做一次哈希，adbd 会一直拒签、每次都重新弹授权框）。
  被拒后用 `A_AUTH arg0=3` 把公钥按 AOSP `android_pubkey` 结构（字数、n0inv、模数小端、rr、指数）
  发过去，电视弹框由用户确认。公钥编码与本机 `adb` 自己生成的 `~/.android/adbkey.pub` 逐字节一致。
- 安装走 PackageInstaller 会话，APK 内容从 adb 流式 stdin 灌进 `install-write`，
  安装包不用先放到电视上。
- 中文输入：`am broadcast -a ADB_INPUT_B64 --es msg <base64>` 交给 ADBKeyboard 的
  `InputConnection.commitText`，绕过 `input text` 只能打 ASCII 的限制。

## 构建

```bash
export JAVA_HOME=~/.local/opt/android/jdk17
export ANDROID_HOME=~/.local/opt/android/sdk
./gradlew :core:test          # 纯 JVM 单测：密钥编码、文字转义、地址解析
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease -PRELEASE_STORE_FILE=...   # 正式签名
```

模块：

- `core/`：adb 客户端、RSA 密钥、安装、文字输入（纯 JVM，可单测，也被 CLI 复用）
- `cli/`：命令行验证器（`java -jar cli.jar probe|shell|text|install <host:port>`），
  用来在电脑上直接验证协议，不依赖手机界面
- `app/`：Compose 界面（浅色主题、简体中文）

## 第三方组件

- 内置的 `app/src/main/assets/adbkeyboard.apk` 是 [senzhk/ADBKeyBoard](https://github.com/senzhk/ADBKeyBoard)
  的原版 APK（GPL-2.0），只做原样打包、未修改，用于把中文提交到电视输入框。
  如果要公开分发本仓库/安装包，请自行评估 GPL-2.0 的合规（附带该项目的许可证与源码链接）。

## 许可证

本仓库代码以 MIT 协议发布（见 [LICENSE](LICENSE)）。内置的 ADBKeyboard APK 归其作者所有，遵循 GPL-2.0。

## 常见问题

- **连不上**：确认电视 5555 端口开着（`adb connect <ip>:5555` 在电脑上能连）；电视休眠时 adbd
  可能停。
- **电视一直不弹授权框**：电视上「开发者选项」里的 USB 调试关掉再打开；或先撤销授权再重连。
- **中文打到别的输入框**：ADBKeyboard 是电视当前默认输入法时，文字会进「当前获得焦点的输入框」，
  先点一下电视上的目标输入框再发。

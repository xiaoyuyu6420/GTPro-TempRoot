# GTPro-TempRoot

荣耀 GT Pro（PPG-AN00）**临时 Root**：CVE-2026-99491（Wacom HID `touch_input` UAF）在
MagicOS `11.0.0.125` / 内核 `6.6.139-android15-8-g160d27909d27-abogki586174352-4k` 上的移植，
附带一个通过 [Shizuku](https://github.com/RikkaApps/Shizuku) 运行的 Android App 和一套 adb 脚本。
提权后加载官方 KernelSU LKM，得到 `u:r:ksu:s0` 的 root，重启即失效。

> [!IMPORTANT]
> **适用范围（硬性，不是建议）**
> - **已验证的机型只有 HONOR GT Pro（PPG-AN00）**，系统 `11.0.0.125(SP1C00E125R104P1)`，
>   内核 `6.6.139-android15-8-g160d27909d27-abogki586174352-4k`（`adb shell uname -r`）。
> - 荣耀 WIN / WIN RT 等同平台机型**没有验证过**。只有当 `uname -r` 与上面**逐字符一致**时
>   App 和脚本才会运行；不一致时脚本直接退出（退出码 32），App 禁用按钮并显示不受支持。
> - 漏洞地址和结构体偏移只对这一个内核构建成立。**不要绕过门禁**：带着错误地址运行可能让内核
>   panic、重启或损坏数据。
> - 只在你本人拥有、并同意承担风险的设备上使用。风险自负。

非官方项目，与 HONOR、KernelSU、Shizuku 均无关。

## 它做什么，不做什么

**做的**

- 以 shell（uid 2000）身份运行 exploit：通过 `/dev/uhid` 创建 Wacom 设备对触发 UAF，
  用 kmem trace 引导堆回收，拿到对自身 `cred` 的受控写入；清零 uid/gid、打开 SELinux
  permissive 窗口、补上 `CAP_SYS_MODULE`，然后 `insmod` 官方 KernelSU LKM（android15-6.6）。
- 结束后自动把 SELinux 恢复为 Enforcing、`kptr_restrict` 恢复为 2。
- 收尾时会关闭麦克风的传感器隐私开关。如果你之前手动开过，运行后需要重新打开。
- 落盘的只有 `/data/local/tmp/` 下的几个文件（App 路径还会写 `/data/data/com.gtpro.rootshell/`）。

**不做的**

- 不解锁 Bootloader。
- 不刷写、不修改任何分区或系统文件。
- 不持久化：root 只在本次开机内有效，重启即失效。
- 不保证绕过 Play Integrity、银行 / 游戏风控或厂商的安全检测。

## 已验证到什么程度

| 时间 | 内容 | 用的版本 |
|---|---|---|
| 2026-12-07 | GT Pro 上首次打通：全新开机状态下提权并加载 KernelSU LKM，`su` → `u:r:ksu:s0` | 修复前二进制 |
| 2026-12-08 02:21 | 重启 → 解锁 → PC watcher 自动启动 Shizuku → App 自动 Root，十几秒 | App v2 + 修复前二进制 |
| 2026-12-08 21:16 | 麦克风静音修复版：提权写入链、SELinux / kptr 自动恢复、麦克风不受影响。两次运行都在同一次开机内，模块已加载，所以 `insmod` 返回 `File exists` 属预期 | 最终版二进制 `8f01e58f…` |
| 待完成 | 最终版二进制在“全新开机 → 首次加载 KSU”路径上的完整复测 | App v2.3 |

也就是说：exploit 写入链和收尾逻辑是用最终版二进制验证的；“全新开机首次加载 KSU”这一步目前是用
修复前的二进制验证的，两者在这条路径上的代码相同。未统计成功率。

## 使用

两种方式都需要：设备已解锁（锁屏密码已输入），并能通过 adb 或 Shizuku 以 shell 身份执行命令。

### 前置：确认内核

```sh
adb shell uname -r
# 必须输出：6.6.139-android15-8-g160d27909d27-abogki586174352-4k
```

不是这个输出就到此为止，不要继续。

### 方式 A：adb（不用 App）

从 Release 下载 `GTPro-TempRoot-cli-*.zip`（或自行构建后取 `build/assets/`）：

```sh
adb push cve99491 ksud_patched ks-6.6.ko root99491.sh /data/local/tmp/
adb shell sh /data/local/tmp/root99491.sh
adb shell "printf 'id\nexit\n' | /data/local/tmp/ksud_patched debug su"
```

成功的标志是输出里出现：

```
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0
restored enf=1 kptr=2
```

### 方式 B：Shizuku App

1. 安装 [Shizuku](https://shizuku.rikka.app/)，通过无线调试或 USB 启动它。
2. 安装 [KernelSU 管理器 v3.3.1](https://github.com/tiann/KernelSU/releases/tag/v3.3.1)
   （与本仓库加载的内核模块同版本）。
3. 安装 Release 里的 `GTPro-TempRoot-v*.apk`，打开，阅读并同意“使用前必读”。
4. 授予 Shizuku 权限。之后检测到 Shizuku 在线就会自动 Root（可在页面底部取消勾选），
   或点“一键 Root”。
5. 出现 `ROOT 成功 · uid=0 · u:r:ksu:s0` 后，打开 KernelSU 管理器，给需要 root 的应用授权。

App 首页会显示内核兼容性；内核不符时按钮是禁用的。

### 重启之后

root 已失效，Shizuku 也不再运行。重新启动 Shizuku（无线调试或 adb），App 检测到后会自动再跑一遍。
`scripts/watchdog99491.ps1` 是可选的 PC 端自动化：等设备开机并解锁 → 启动 Shizuku → 拉起 App →
校验 root，失败时回退到 adb 方式。注意回退的 adb 方式不经过 App 的首次声明，运行 watcher 就表示
你已经知道它会直接执行脚本（内核门禁仍然生效）。

### 出错时怎么看日志

日志第一行是 `[*] 117 99491 port stage=pwn`，子进程名显示为 `exp117`。这是从上游继承的字符串，
不影响功能，不代表跑错了版本。

| 日志里出现 | 含义 | 怎么办 |
|---|---|---|
| `[-] no slide` | kmem trace 对 shell 不可用，或内核不匹配 | 内核不符就不要继续 |
| `[-] no cred candidates` / `[-] no live cred` | 竞态没命中，此时尚未发生任何提权写入 | 重试 |
| `[-] verified: slot … not reclaimed` | 堆回收没成功，触发报告**没有**发出 | 重试；连续失败就重启后再试 |
| `[insmod] … File exists (os error 17)` | 本次开机里模块已经加载 | 正常 |
| `[!] avc window failed; falling back to root shell only` | SELinux 窗口没打开，KSU 没有加载 | 重启后重试 |

App 的“分享日志”按钮可以导出完整日志。**发日志前删掉序列号、账号、IP 等个人信息。**

## 工作原理

漏洞本身：Wacom 驱动在配对的 touch 设备被移除后没有清掉 `shared->touch_input`，残留的 pad 设备
继续通过这个悬垂指针上报开关事件。exploit 用 uhid 创建 pen/touch 配对并销毁 touch 一侧，
再用精心构造的 uhid 报告描述符把释放的 `input_dev`（kmalloc-2k）占住，于是
`input_report_switch()` 会往一个由我们指定 `vals` 指针的位置写入 8 个字节。

GT Pro 移植相对上游的主要改动是“验证式写入”：每次写之前都从 kmem trace 里确认 payload 确实
落在目标 slot，否则不发报告。完整说明见 [docs/PRINCIPLE.md](docs/PRINCIPLE.md)。

**不要直接运行 `cve99491` 这个二进制。** 内核门禁在脚本和 App 里，二进制自身不检查内核。绕过脚本
直接执行就失去了这层保护：在别的内核上它通常停在 `[-] no slide`、`[-] no cred candidates` 或
`[-] verified: touch input_dev not captured`，因为要先连续对上三个内核地址才会继续，但这不是可以
依赖的保证。

## 构建

需要 Android SDK（build-tools 34.0.0、platform android-35）、NDK r27（27.0.12077973）、JDK、Python 3。

```sh
./build.sh
```

脚本会：编译 exploit → 下载并校验官方 KernelSU v3.3.1 的 LKM 和管理器 APK、Shizuku API 13.1.5
（全部按 SHA-256 固定）→ 从官方 `ksud` 复现 30 字节的路径补丁 → 打包并签名 APK。产物在 `dist/`，
含 `SHA256SUMS`。第三方构件缓存在 `deps/`，可预先放好以便离线构建。

- exploit 二进制只有在 NDK r27 + `-O2` 下才能**逐字节**复现已验证的 `8f01e58f…`；
  用其他 NDK 编出来的不是验证过的那个二进制，脚本默认拒绝（`GTP_ALLOW_UNVERIFIED_BUILD=1` 可强制）。
- 签名密钥默认放在 `signing/release.jks`（已 gitignore）。它标识你的构建，妥善保管，不要提交。
  可用 `GTP_KEYSTORE` 等环境变量覆盖，见 `build.sh` 头部注释。

```
exploit/   CVE-2026-99491 GT Pro 移植（GPL-2.0-only）及其构建脚本
app/       Shizuku App 源码（纯 Java，无 Gradle）
scripts/   root99491.sh、ksud 补丁、PC watcher
docs/      原理说明、测试指南
NOTICES/   许可证全文
```

## 参与测试

如果你手上的设备内核正好是上面那一个构建，欢迎按 [docs/TESTING.md](docs/TESTING.md) 走一遍并提交
测试反馈。内核不一致的机型请提 issue 说明机型和 `uname -r`，但**不要**自行改门禁去试。

## 许可证与致谢

- 本仓库自有代码（App、脚本、文档）：**GPL-3.0-only**，见 [LICENSE](LICENSE)。
- `exploit/`：**GPL-2.0-only**，衍生自 [woshigenm/CVE-2026-99491](https://github.com/woshigenm/CVE-2026-99491)
  （Copyright (C) 2026 woshigenm），经 [HOneClick](https://github.com/superboyyy/HOneClick) 的
  `exp117.c` 移植而来。保留了上游的许可证和署名。
- [KernelSU](https://github.com/tiann/KernelSU)：GPL-3.0 / GPL-2.0。APK 里的 LKM 是官方 v3.3.1 原件，
  `ksud` 是官方 v3.3.1 原件加一处路径字符串替换。
- [Shizuku](https://github.com/RikkaApps/Shizuku)：Apache-2.0。

详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

*English:* Temporary root for the HONOR GT Pro (PPG-AN00) on MagicOS 11.0.0.125 / kernel
`6.6.139-android15-8-g160d27909d27-abogki586174352-4k`, using CVE-2026-99491 (Wacom HID
use-after-free) and loading the official KernelSU LKM. Verified on that one device only; the app and
scripts refuse any other kernel build (`uname -r` must match exactly). No bootloader unlock, no
partition writes, root is gone after a reboot. Use only on a device you own, at your own risk.

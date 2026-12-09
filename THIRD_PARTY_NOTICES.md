# Third-Party Notices

本仓库自有代码以 GPL-3.0-only 授权（见 [LICENSE](LICENSE)）。以下组件保留各自的版权与许可证，
本项目不以任何方式重新授权它们。

## CVE-2026-99491 exploit（`exploit/`）

| 项目 | 内容 |
|---|---|
| 组件 | `exploit/cve99491-gtpro.c`、`exploit/rdesc_gen.h` |
| 上游 | <https://github.com/woshigenm/CVE-2026-99491>（`src/exp.c`） |
| 版权 | Copyright (C) 2026 woshigenm &lt;woshigenm@gmail.com&gt; |
| 许可证 | GPL-2.0-only，全文见 [NOTICES/GPL-2.0.txt](NOTICES/GPL-2.0.txt)（上游 LICENSE 的原样副本） |
| 中间移植 | HOneClick `native/cve99491/`（`exp117.c` 与 `rdesc_gen.h`），Copyright (c) 2026 superboyyy，
  <https://github.com/superboyyy/HOneClick> |
| 本仓库的修改 | GT Pro / 6.6.139 移植（2026-12-07..08），Copyright (C) 2026 xiaoyuyu6420。改动清单见源文件头部注释 |

关于 HOneClick 这一环的许可证：HOneClick 仓库自己的 LICENSE 是 MIT，但写明只适用于该仓库的原创
部分，其 THIRD_PARTY_NOTICES 也把 `native/cve99491/`（`exp117.c` 与 `rdesc_gen.h`）单独列出，
要求再分发者自行核对上游条款。上游
`woshigenm/CVE-2026-99491` 的 LICENSE 与 README 明确是 GPL-2.0-only；这两个文件是该作品的衍生，
按 GPL-2.0 第 2 条只能以 GPL-2.0 的条款分发。本仓库据此核对，并以 GPL-2.0-only 发布本移植，同时
保留 woshigenm 的版权声明和 superboyyy 的移植署名。

`exploit/` 目录下的文件是上游 GPL-2.0-only 作品的衍生，按同一许可证发布，不属于本仓库自有代码的
GPL-3.0 范围。

## KernelSU

| 项目 | 内容 |
|---|---|
| 组件 | 内核模块 `ks-6.6.ko`（即官方 `lkm-aarch64-android15-6.6_kernelsu.ko`）、`ksud_patched`（由官方管理器 APK 内的 `lib/arm64-v8a/libksud.so` 打补丁得到） |
| 版本 | v3.3.1（versionCode 32680） |
| 来源 | <https://github.com/tiann/KernelSU/releases/tag/v3.3.1> |
| 许可证 | GPL-3.0（用户空间与 Android 组件），内核部分 GPL-2.0；全文见 [NOTICES/GPL-3.0.txt](NOTICES/GPL-3.0.txt) |
| 对应源码 | <https://github.com/tiann/KernelSU/tree/v3.3.1> |

两者都**不在 git 仓库中**：构建脚本从官方 Release 下载并按 SHA-256 校验（APK
`b4a059ac…`、LKM `e57ce23d…`，与 GitHub 公布的 digest 一致）。

- `ks-6.6.ko` 是官方原件，未修改。`ksud insmod` 在加载时调整 vermagic 并完成重定位。
- `ksud_patched` 是对官方 `libksud.so` 的修改版，修改只有一处：把
  `/proc/sys/kernel/kptr_restrict` 这个 30 字节路径字面量替换为 `/data/local/tmp/kptr_restrict_`，
  不改动任何代码。该修改由 [`scripts/patch_ksud.py`](scripts/patch_ksud.py) 复现，输入输出均按
  SHA-256 固定（修改前 `4f7d5fd6…`，修改后 `b96bc1c0…`）；对应源码即上游 v3.3.1 加上该脚本。

随 Release 分发的 APK 含有上述两个二进制，按 GPL-3.0 第 4、6 条以同一 Release 页面提供的
源码（本仓库对应 tag）与上游源码链接作为 Corresponding Source 提供。你可以用本仓库的构建脚本
从官方构件自行重建并签名。

## Shizuku

| 项目 | 内容 |
|---|---|
| 组件 | `dev.rikka.shizuku:api`、`aidl`、`provider`、`shared`（编入 APK 的 `classes.dex`） |
| 版本 | 13.1.5 |
| 来源 | Maven Central |
| 上游 | <https://github.com/RikkaApps/Shizuku> |
| 许可证 | Apache License 2.0，全文见 [NOTICES/Apache-2.0.txt](NOTICES/Apache-2.0.txt) |

## 由固件推导的数据

`exploit/cve99491-gtpro.c` 中的若干链接期地址与结构体偏移，是对 HONOR GT Pro
`11.0.0.125` 固件内核（Linux，GPL-2.0）的 vmlinux / BTF 做反汇编得到的事实性常量，
不包含固件镜像、符号表文件或厂商的专有数据。本仓库不分发任何固件内容。

## 未再分发的组件

KernelSU 管理器 APK 和 Shizuku 管理器 APK 不在本仓库或 Release 中分发，请从各自的官方渠道获取。

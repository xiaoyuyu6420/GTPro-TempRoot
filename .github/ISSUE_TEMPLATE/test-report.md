---
name: 测试反馈
about: 在受支持内核上的运行结果（成功或失败都欢迎）
title: "[测试] <机型> <系统版本> <成功/失败>"
labels: test-report
---

请确认 `adb shell uname -r` 的输出是
`6.6.139-android15-8-g160d27909d27-abogki586174352-4k`。不是的话请不要按本模板提交。

- 机型（`getprop ro.product.model`）：
- 系统版本（`getprop ro.build.display.id`）：
- 内核（`uname -r`）：
- 方式：adb 脚本 / Shizuku App / 两者都试了
- 版本：Release tag 或 commit，App 的话加上 APK 的 SHA-256 前 8 位
- 结果：成功 / 失败
- 从开始到拿到 root 大约多久：
- 运行了几次，成功几次：
- 重启后重跑是否成功：
- 跑完之后：

  - [ ] `id` 显示 `uid=0(root) … u:r:ksu:s0`
  - [ ] `getenforce` 为 `Enforcing`
  - [ ] `/proc/sys/kernel/kptr_restrict` 为 `2`
  - [ ] 麦克风正常
  - [ ] KernelSU 管理器能打开并授权

- 是否出现过重启、闪退、系统风险提示：
- 日志（**已删除序列号、账号、IP 等个人信息**）：

```
在这里粘贴日志
```

---
name: 内核不一致的设备
about: 报告一个不在支持名单里的内核构建（不要改门禁去试）
title: "[未适配] <机型> <uname -r>"
labels: untested-kernel
---

请不要修改门禁后在未适配的内核上运行，也不要在 issue 里贴这样做的结果。

- 机型（`getprop ro.product.model`）：
- 系统版本（`getprop ro.build.display.id`）：
- 内核（`uname -r`）：
- App 或脚本给出的拒绝信息：

适配一个新的内核构建需要重新确定一批内核地址并在真机上验证，不保证会做。

# 测试指南

本文给两类人看：手上是另一台内核相同的 GT Pro（或同构建的其它机型）、想确认能不能用的用户，
以及想复现结果的 GT Pro 用户。内核不一致的设备**不要测**，App 和脚本也会拒绝运行。

## 开始之前

- 备份数据，保证电量充足。
- 确认 `adb shell uname -r` 逐字符等于
  `6.6.139-android15-8-g160d27909d27-abogki586174352-4k`。
- 知道怎么恢复：出任何问题就重启，root 和内核模块都只存在于当前这次开机。

## 记录环境

```sh
adb shell "getprop ro.product.model; getprop ro.build.display.id; uname -r; id"
```

`id` 的组里应当有 `uhid` 和 `readtracefs`。

## 跑一遍

按 [README](../README.md) 的“方式 A：adb”或“方式 B：Shizuku App”操作，选一种即可。
两种都测更好，但请在反馈里写清楚各自的结果。

## 跑完检查

```sh
adb shell "printf 'id\nexit\n' | /data/local/tmp/ksud_patched debug su"
```

- [ ] `id` 输出 `uid=0(root) … context=u:r:ksu:s0`
- [ ] 同一个 root shell 里 `getenforce` 输出 `Enforcing`
- [ ] 同一个 root shell 里 `cat /proc/sys/kernel/kptr_restrict` 输出 `2`
- [ ] 打一个电话或录一段音，确认麦克风正常
- [ ] KernelSU 管理器能打开并显示正常，能给应用授权
- [ ] 没有出现应用闪退、系统风险提示之类异常
- [ ] 重启后手机正常开机，root 已失效
- [ ] 重启后再跑一遍，是否还能成功

## 反馈

用 issue 里的“测试反馈”模板。日志可以用 App 的“分享日志”导出，或者把 adb 方式的终端输出贴上来。

**发之前检查日志。** 内核地址之类的运行时数值没有关系，但请删掉序列号、IMEI、账号、IP、
位置信息。

## 内核不一致的设备

不要改门禁去试。可以提 issue 告诉我们机型、系统版本和 `uname -r`，这样能知道哪些构建值得适配。
适配新构建需要重新确定一批内核地址，见 [PRINCIPLE.md](PRINCIPLE.md) 第 9 节。

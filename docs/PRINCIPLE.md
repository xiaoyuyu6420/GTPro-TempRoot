# 原理说明

本文说明 `exploit/cve99491-gtpro.c` 在 GT Pro 上是怎么工作的，以及 GT Pro 移植相对上游改了什么。
漏洞本身的分析以 [woshigenm/CVE-2026-99491](https://github.com/woshigenm/CVE-2026-99491) 为准；
这里只覆盖理解本仓库代码所需的部分。所有常量都只对内核
`6.6.139-android15-8-g160d27909d27-abogki586174352-4k` 成立。

## 1. 漏洞

Wacom HID 驱动为一对 pen/touch 设备维护一个共享结构，其中缓存了 touch 一侧的
`struct input_dev *`（`shared->touch_input`）。在这个内核上，touch 兄弟设备被销毁时该指针没有被
清空；存活下来的 pad 一侧之后仍通过它调用 `input_report_switch()`，于是向一个已经释放、
或已被别的东西占用的 `input_dev` 写事件。上游已修复（6.6.163 起包含修复），GT Pro
`11.0.0.125` 的内核没有。

攻击者需要控制两点，而 `/dev/uhid` 对 shell 域开放，两点都可控：

- **设备对的创建与销毁**。用相同的 `phys`（`uhid/wacom`）、Wacom 的厂商 ID `0x056a`、
  27QHD 的 pen（`0x032b`）/ touch（`0x032c`）产品 ID 创建两个 uhid 设备，驱动会把它们配成一对。
- **触发报告**。pad 报告（`0x03`）里 `data[2] & 0x04` 是 touch mute 位；驱动据此翻转
  `shared->is_touch_on`，并向 `shared->touch_input` 上报 `SW_MUTE_DEVICE`。

## 2. 写原语

被释放的 `struct input_dev` 在这个内核上是 0x660 字节，落在 kmalloc-2k。uhid 设备创建时驱动会用
`kmemdup` 复制一份报告描述符；把描述符长度选成 1664 字节，同样落在 kmalloc-2k，就可以原位占住
那个 slot。描述符内容按一个伪造的 `input_dev` 布置，真正起作用的字段是 `vals` 指针
（偏移 `0x610`），它就是写入目标。`evbit` / `swbit` 决定写什么：

- **值模式**（`evbit = EV_SW`，`swbit` 含 bit 14）：`input_event_dispose()` 往 `vals` 存入一条
  `struct input_value {u16 type; u16 code; s32 value}`，即 8 字节 `05 00 0e 00 01 00 00 00`
  （`{EV_SW, SW_MUTE_DEVICE, 1}`）。
- **零模式**（`evbit = EV_SYN|EV_SW`，`swbit = 0`）：开关事件因“设备不支持”被丢弃，随后
  `input_sync()` 存入 `input_value(0,0,0)`，即 8 个零字节。

描述符开头是一个非法的 HID long item（`fe ff 00 00`），让 `hid_parse_report()` 失败，
这样占位用的 uhid 设备自己不会再分配 `input_dev`，不会干扰回收。

## 3. 验证式写入（GT Pro 移植的核心改动）

`direct_uaf_write_n()` 每次写入都走同样的流程：

1. 先创建 pen 设备 A，打开 kmem trace，再创建 touch 设备 B。从 trace 里按分配调用点
   （`input_allocate_device` 的 kzalloc 返回地址 + KASLR slide）和大小 0x660 找出 B 的
   `input_dev` 候选地址。某个候选地址之后如果出现过别的调用点的分配记录，说明它已经被释放回
   分配器，排除掉；剩下的就是还活着的那个。找不到就放弃这次写入。
2. 销毁 B。
3. 用 512 个带 payload 描述符的 uhid 设备喷涂（称为一“波”），每波之后回到 trace，
   确认是否有一条 1664 字节的分配恰好落在第 1 步记下的地址。确认之后才继续，最多 200 波。
4. 向 A 发送 1 次 pad 报告，驱动对被占住的 slot 调用 `input_report_switch()`，完成写入。

所以触发报告只会在“那个 slot 里确实是我们的伪造 `input_dev`”时才发出。上游的 5.15 版本靠固定延时
加一次性喷涂，这里换成了由 trace 确认的闭环。

## 4. KASLR 与 cred 定位

**slide。** shell 可以写 `/sys/kernel/tracing/events/kmem/rss_stat/trigger`，用它开关
`kmem_cache_alloc` / `kmalloc` / `kfree` 事件。`timer_create()` 会在 `posix_timers_cache` 上分配
一个 `struct k_itimer`（0x108 字节）；在原始 trace 记录里找到这条分配的调用点地址，它的低 21 位与
链接期地址一致，差值就是 slide。6.6 的原始记录布局是
`[-4 pid][+0 call_site][+8 ptr][+16 bytes_req][+24 bytes_alloc][+32 gfp]`
（6.18 上 `bytes_req` 在 +24，这是移植时必须改的一处）。

**cred。** fork 出一个子进程，exec 自身进入 `wait` 模式，exec 之后它拥有新的 `struct cred`。
父进程从 trace 里按 `prepare_creds` 的分配调用点和子进程 pid 找到这批 cred 的地址。

**live cred。** 对每个候选做一次零写（目标 `cred+0x18`，即 euid/egid），然后问子进程
`geteuid()`；变成 0 的那个就是它当前生效的 cred。

## 5. 提权链

| 步骤 | 写入 | 说明 |
|---|---|---|
| uid / gid | 零写 `cred+0x08` | |
| euid / egid | 零写 `cred+0x18` | |
| fsuid / fsgid | 零写 `cred+0x20` | |
| securebits | 零写 `cred+0x28` | 清掉 `SECURE_NOROOT`，否则 execve 重算能力时 uid 0 进程拿不回能力 |
| SELinux | 零写 `selinux_state - 7` | 8 字节清零正好覆盖 `enforcing`，进入 permissive |
| kptr_restrict | 零写该变量 | 变为 0 |
| cap_effective | 值模式写 `cap_effective - 2` | 见下 |
| cap_bset | 值模式写 `cap_bset - 2` | execve 之后能力按 bounding set 重算，所以它也必须含 `CAP_SYS_MODULE` |
| KSU | 子进程执行 `ksud_patched insmod /data/local/tmp/ks-6.6.ko allow_shell=1` | 加载官方 LKM |

“值模式写字段 - 2”是把那 8 字节往前挪 2 个字节：前 2 字节（`05 00`）落进上一个字段的高位，
后 6 字节让目标字段的低 32 位变成 `0x0001000e`，其中 bit 16 就是 `CAP_SYS_MODULE`
（日志里的 `caps eff=0x1000e`、`bnd=0x1000e`）。每一步之后都会回读子进程的
uid / euid / 能力位来确认写对了地方。

子进程加载模块时留在原进程里（不 exec 自身），因为 execve 会按 bounding set 重算
permitted / effective。

## 6. KernelSU 与 ksud 补丁

**LKM。** KernelSU 官方 Release 里带各个 GKI KMI 的 LKM，GT Pro 的内核是 android15-6.6 KMI，
直接用 `lkm-aarch64-android15-6.6_kernelsu.ko`。它的 vermagic 是 GKI 构建串，与 HONOR 的内核串
不同，但 `ksud insmod` 会在加载前改写 vermagic 并处理重定位，所以不需要自己准备符号表或给模块
打补丁。参数 `allow_shell=1` 允许 shell 用户直接使用 root，脚本随后的 `ksud_patched debug su`
依赖于此。

**ksud。** ksud 3.3.1 初始化时会改写 `/proc/sys/kernel/kptr_restrict`，失败则中止。本工具希望
`kptr_restrict` 只由收尾脚本恢复，所以把官方 `libksud.so` 里这一个路径字面量改成指向
`/data/local/tmp/` 下的一个普通文件。详见 [THIRD_PARTY_NOTICES](../THIRD_PARTY_NOTICES.md) 和
[`scripts/patch_ksud.py`](../scripts/patch_ksud.py)。

## 7. 麦克风静音问题

配对还“活着”的时候，每次 pad 报告都会让内核在**真实的** touch 设备上发出 `SW_MUTE_DEVICE`；
Android 的 `InputManagerService` 把这个开关当作硬件静音键，会静音麦克风并打开传感器隐私。
上游和 117 移植在值模式写入之前会先发 pre-report 来翻转 `is_touch_on` 的状态，每发一次系统就
静音一次。

GT Pro 版本不再发 pre-report（`g_pre_reports = 0`），值模式改成在销毁 touch 设备之后只发 1 次
报告：此时 `shared->touch_input` 已经指向被占住的 slot，事件不会到达任何真实输入设备，系统也就
收不到 `SW_MUTE_DEVICE`。收尾脚本另外执行 `cmd sensor_privacy disable 0 microphone` 兜底；这条命令
会直接关闭麦克风的传感器隐私开关，不管运行前它是开还是关。

## 8. 失败路径与残余风险

| 日志 | 发生了什么 |
|---|---|
| `[-] no slide` | 没拿到 KASLR。没有写过内核内存 |
| `[-] no cred candidates` | 没找到 cred。没有写过内核内存 |
| `[-] no live cred` | 对候选做过 euid 零写探测但都没命中 |
| `[-] verified: … not reclaimed` | 某次写入的回收没成功，触发报告没有发出 |
| `[-] verified: touch input_dev not captured` | touch 设备的 `input_dev` 地址没有从 trace 里抓到。没有写过内核内存 |
| `[!] avc window failed` | SELinux 窗口没打开，KSU 没有加载 |

两点需要知道的残余风险：

- **live cred 探测**会对每个候选 cred 做一次 euid/egid 零写，而此时还不知道哪个是活的。候选来自
  子进程自己的 `prepare_creds` 分配，本机的日志里始终只有一个候选。理论上，如果某个候选对应的内存
  在探测之前已经被回收并分给了别的进程的 cred，那个进程的 euid 会被清零。窗口只有几毫秒，这是从
  上游继承的做法，本移植没有改变。
- **二进制自身不检查内核。** 门禁在 `scripts/root99491.sh` 和 App 里。直接执行 `cve99491` 会绕过
  门禁；在别的内核上它通常停在 `no slide`、`no cred candidates` 或
  `verified: touch input_dev not captured`——动手之前要连续对上三个内核地址（timer 分配点、
  prepare_creds 分配点、input_allocate_device 分配点），但“通常会失败”不是可以依赖的保证。
  请始终通过脚本或 App 运行。

如果在 exploit 之后、收尾之前脚本被打断，SELinux 会停在 Permissive、`kptr_restrict` 停在 0，
直到重启。需要的话可以用 root 手动恢复：

```sh
echo 1 > /sys/fs/selinux/enforce
echo 2 > /proc/sys/kernel/kptr_restrict
```

## 9. 适配别的内核构建

地址和偏移都来自对应固件内核的 vmlinux / BTF，换一个构建就要全部重新确定：几个链接期地址、
`struct input_dev` 与 `struct cred` 的字段偏移和大小、kmem trace 记录布局、
`input_allocate_device` 的分配调用点。确定之后把新内核串同时加进 `scripts/root99491.sh` 和
`app/.../MainActivity.java` 的 `SUPPORTED_KERNELS`，并在真机上验证通过后再发布。
没有验证过的构建不要加进这个名单。

// GTPro-TempRoot - temporary root for HONOR GT Pro via CVE-2026-99491.
// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 xiaoyuyu6420
//
// Drives scripts/root99491.sh (and the exploit binary it runs) as the
// Shizuku shell user.  The kernel gate in this file is deliberate: the
// bundled exploit is only valid for SUPPORTED_KERNELS.
package com.gtpro.rootshell;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    private static final String VERSION = "2.3";
    private static final String TMP = "/data/local/tmp/";
    private static final String[] ASSETS = {"cve99491", "ksud_patched", "ks-6.6.ko", "root99491.sh"};
    private static final String KSU_PKG = "me.weishu.kernelsu";
    private static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";

    /* Hard gate: the bundled exploit is only valid for these kernel builds
     * (the output of `uname -r`).  Keep it in sync with scripts/root99491.sh. */
    private static final String[] SUPPORTED_KERNELS = {
            "6.6.139-android15-8-g160d27909d27-abogki586174352-4k"};
    private static final String PREF_DISCLAIMER = "disclaimer_ok";

    private static final int BG = 0xFF0D1016;
    private static final int CARD = 0xFF161B24;
    private static final int CARD_ALT = 0xFF1D2431;
    private static final int STROKE = 0xFF2A3342;
    private static final int ACCENT = 0xFF4F8CFF;
    private static final int OK = 0xFF35C77B;
    private static final int WARN = 0xFFF5A524;
    private static final int ERR = 0xFFE5484D;
    private static final int TEXT = 0xFFE7ECF5;
    private static final int DIM = 0xFF98A3B3;

    private static final int PENDING = 0, RUNNING = 1, DONE = 2, FAILED = 3;

    private TextView tvShizuku, tvRoot, tvDevice, tvCompat, tvLog, tvLast;
    private final TextView[] stepIcons = new TextView[4];
    private final TextView[] stepTexts = new TextView[4];
    private static final String[] STEP_NAMES = {
            "提取组件到 /data/local/tmp",
            "执行 CVE-2026-99491 exploit",
            "验证 KSU root (u:r:ksu:s0)",
            "恢复 SELinux / kptr_restrict"
    };

    private Button btnRoot, btnVerify, btnKsu, btnShizuku, btnShare, btnClear, btnLicense;
    private CheckBox cbAuto, cbKeepOn, cbOpenManager;
    private ScrollView logScroll;
    private SharedPreferences sp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private boolean autoTriggered;
    private PowerManager.WakeLock wakeLock;

    private volatile String shizukuInfo = "未检测";
    private volatile String rootInfo = "未检测";
    private volatile boolean ksuLoaded;
    private volatile String kernelRel = "";
    private volatile boolean kernelOk;

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable rounded(int color, float radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    private TextView label(String text, float size, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(size);
        tv.setTextColor(color);
        return tv;
    }

    private LinearLayout card() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setBackground(rounded(CARD, 18, STROKE, 1));
        ll.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        ll.setLayoutParams(lp);
        return ll;
    }

    private Button primaryButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rounded(ACCENT, 16, 0, 0));
        b.setPadding(dp(8), dp(14), dp(8), dp(14));
        return b;
    }

    private Button secondaryButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setTextColor(TEXT);
        b.setAllCaps(false);
        b.setBackground(rounded(CARD_ALT, 14, STROKE, 1));
        b.setPadding(dp(4), dp(10), dp(4), dp(10));
        return b;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getPreferences(MODE_PRIVATE);
        Window w = getWindow();
        w.setBackgroundDrawable(rounded(BG, 0, 0, 0));
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);

        buildUi();

        Shizuku.addBinderReceivedListenerSticky(() -> {
            log("Shizuku 服务已连接 (uid=" + Shizuku.getUid() + ", v" + Shizuku.getVersion() + ")");
            refreshKernel();
            refreshStatus();
            maybeAuto();
        });
        Shizuku.addBinderDeadListener(() -> {
            log("Shizuku 服务断开");
            shizukuInfo = "未运行";
            autoTriggered = false; // allow auto mode again on the next connect
            updateCards();
        });
        Shizuku.addRequestPermissionResultListener((code, grant) -> {
            if (grant == 0) {
                log("Shizuku 权限已授予");
                refreshKernel();
                refreshStatus();
                autoTriggered = false;
                maybeAuto();
            } else {
                log("Shizuku 权限被拒绝 (" + grant + ")");
                // Without this reset auto mode would stay dead until the app restarts.
                autoTriggered = false;
            }
        });

        btnRoot.setOnClickListener(v -> {
            if (running) {
                toast("正在运行，请稍候");
                return;
            }
            // Already rooted: a tap would re-run the kernel exploit.  Ask first.
            if (ksuLoaded) {
                new AlertDialog.Builder(this)
                        .setTitle("已经 root")
                        .setMessage("kernelsu 已经加载。继续会从头重跑一遍 exploit 的全部内核写入"
                                + "（加载模块那一步会返回 File exists，属预期）。要继续吗？")
                        .setPositiveButton("重新执行", (d, which) -> startRoot(true))
                        .setNegativeButton("取消", null)
                        .show();
                return;
            }
            startRoot(true);
        });
        btnVerify.setOnClickListener(v -> verifyOnly());
        btnKsu.setOnClickListener(v -> openApp(KSU_PKG, "KernelSU 管理器"));
        btnShizuku.setOnClickListener(v -> openApp(SHIZUKU_PKG, "Shizuku"));
        btnShare.setOnClickListener(v -> shareLog());
        btnClear.setOnClickListener(v -> {
            tvLog.setText("");
            saveLog("");
        });
        btnLicense.setOnClickListener(v -> showLicenses());

        logLastRun();
        refreshKernel();
        refreshStatus();
        ui.postDelayed(this::maybeAuto, 800);
        log("GT Pro Root v" + VERSION + " 就绪");
        if (!sp.getBoolean(PREF_DISCLAIMER, false)) showDisclaimer();
    }

    private void buildUi() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(BG);

        ScrollView page = new ScrollView(this);
        page.setFillViewport(true);
        page.setBackgroundColor(BG);
        page.setClipToPadding(true);
        page.setSaveEnabled(false);
        page.setSaveFromParentEnabled(false);
        screen.addView(page, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        page.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        screen.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
            v.setPadding(0, bars.top, 0, bars.bottom);
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        TextView title = label("GT Pro Root", 26, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title);
        TextView sub = label("Honor GT Pro · CVE-2026-99491 · KernelSU", 12, DIM);
        sub.setPadding(0, dp(2), 0, dp(10));
        header.addView(sub);
        root.addView(header);

        LinearLayout devCard = card();
        tvDevice = label("", 12, DIM);
        tvDevice.setLineSpacing(dp(2), 1f);
        devCard.addView(tvDevice);
        tvCompat = label("", 12, WARN);
        tvCompat.setPadding(0, dp(6), 0, 0);
        devCard.addView(tvCompat);
        devCard.setOnClickListener(v -> {
            // A failed probe is fail-closed; the card is the user's retry.
            if (!kernelOk) {
                toast("重新检测内核中…");
                refreshKernel();
            }
            showKernelInfo();
        });
        root.addView(devCard);
        // os.version is only a provisional hint; `uname -r` through Shizuku is
        // the source of truth (see gateKernel).
        String osVersion = System.getProperty("os.version", "");
        if (isSupportedKernel(osVersion)) {
            kernelRel = osVersion;
            kernelOk = true;
        }
        showDevice();
        updateCompatUi();

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout shizukuCard = card();
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp.rightMargin = dp(5);
        shizukuCard.setLayoutParams(slp);
        shizukuCard.addView(label("SHIZUKU", 10, DIM));
        tvShizuku = label(shizukuInfo, 13, TEXT);
        tvShizuku.setPadding(0, dp(4), 0, 0);
        shizukuCard.addView(tvShizuku);
        shizukuCard.setOnClickListener(v -> showShizukuHelp());
        statusRow.addView(shizukuCard);

        LinearLayout rootCard = card();
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp2.leftMargin = dp(5);
        rootCard.setLayoutParams(slp2);
        rootCard.addView(label("ROOT", 10, DIM));
        tvRoot = label(rootInfo, 13, TEXT);
        tvRoot.setPadding(0, dp(4), 0, 0);
        rootCard.addView(tvRoot);
        statusRow.addView(rootCard);
        root.addView(statusRow);

        LinearLayout stepsCard = card();
        stepsCard.addView(label("进度", 10, DIM));
        for (int i = 0; i < 4; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(5), 0, dp(5));
            TextView icon = new TextView(this);
            icon.setText(String.valueOf(i + 1));
            icon.setTextSize(11);
            icon.setGravity(Gravity.CENTER);
            icon.setTextColor(DIM);
            icon.setBackground(rounded(CARD_ALT, 10, STROKE, 1));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
            ilp.rightMargin = dp(10);
            row.addView(icon, ilp);
            TextView txt = label(STEP_NAMES[i], 12, DIM);
            row.addView(txt, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            stepsCard.addView(row);
            stepIcons[i] = icon;
            stepTexts[i] = txt;
        }
        root.addView(stepsCard);

        LinearLayout logCard = card();
        LinearLayout logHead = new LinearLayout(this);
        logHead.setOrientation(LinearLayout.HORIZONTAL);
        logHead.addView(label("日志", 10, DIM), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        logHead.addView(label("●", 10, OK));
        logCard.addView(logHead);
        logScroll = new ScrollView(this);
        tvLog = label("", 9, 0xFFB8C2D0);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextIsSelectable(true);
        logScroll.addView(tvLog);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svlp.topMargin = dp(6);
        logCard.addView(logScroll, svlp);
        root.addView(logCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(210)));

        btnRoot = primaryButton("一键 Root");

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        btnVerify = secondaryButton("验证 Root");
        btnKsu = secondaryButton("KSU 管理器");
        btnShizuku = secondaryButton("Shizuku");
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bp.rightMargin = dp(6);
        row1.addView(btnVerify, new LinearLayout.LayoutParams(bp));
        row1.addView(btnKsu, new LinearLayout.LayoutParams(bp));
        bp.rightMargin = 0;
        row1.addView(btnShizuku, new LinearLayout.LayoutParams(bp));
        root.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        btnShare = secondaryButton("分享日志");
        btnClear = secondaryButton("清空日志");
        btnLicense = secondaryButton("开源许可");
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bp2.rightMargin = dp(6);
        bp2.topMargin = dp(8);
        row2.addView(btnShare, new LinearLayout.LayoutParams(bp2));
        row2.addView(btnClear, new LinearLayout.LayoutParams(bp2));
        bp2.rightMargin = 0;
        row2.addView(btnLicense, new LinearLayout.LayoutParams(bp2));
        root.addView(row2);

        cbAuto = new CheckBox(this);
        cbAuto.setText("检测到 Shizuku 后自动 Root");
        cbAuto.setTextSize(12);
        cbAuto.setTextColor(DIM);
        cbAuto.setChecked(sp.getBoolean("auto", true));
        cbAuto.setOnCheckedChangeListener((b, c) -> sp.edit().putBoolean("auto", c).apply());
        root.addView(cbAuto);

        cbKeepOn = new CheckBox(this);
        cbKeepOn.setText("保持屏幕常亮");
        cbKeepOn.setTextSize(12);
        cbKeepOn.setTextColor(DIM);
        cbKeepOn.setChecked(sp.getBoolean("keepon", true));
        if (!cbKeepOn.isChecked()) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        cbKeepOn.setOnCheckedChangeListener((b, c) -> {
            sp.edit().putBoolean("keepon", c).apply();
            if (c) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
        root.addView(cbKeepOn);

        cbOpenManager = new CheckBox(this);
        cbOpenManager.setText("成功后打开 KSU 管理器");
        cbOpenManager.setTextSize(12);
        cbOpenManager.setTextColor(DIM);
        cbOpenManager.setChecked(sp.getBoolean("openmgr", true));
        cbOpenManager.setOnCheckedChangeListener((b, c) -> sp.edit().putBoolean("openmgr", c).apply());
        root.addView(cbOpenManager);

        tvLast = label("", 10, DIM);
        tvLast.setPadding(0, dp(4), 0, 0);
        root.addView(tvLast);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(BG);
        View divider = new View(this);
        divider.setBackgroundColor(STROKE);
        bottom.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        LinearLayout btnWrap = new LinearLayout(this);
        btnWrap.setPadding(dp(16), dp(8), dp(16), dp(8));
        btnWrap.addView(btnRoot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bottom.addView(btnWrap);
        screen.addView(bottom, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(screen);
        page.post(() -> page.scrollTo(0, 0));
        page.postDelayed(() -> page.scrollTo(0, 0), 500);
    }

    private void showDevice() {
        String rel = kernelRel;
        tvDevice.setText("设备  " + Build.MANUFACTURER + " " + Build.MODEL
                + "\n系统  Android " + Build.VERSION.RELEASE + " · " + Build.DISPLAY
                + "\n内核  " + (rel.isEmpty() ? "等待 Shizuku 检测" : rel)
                + "\n工具  v" + VERSION + " · 临时 root（重启失效）");
    }

    private void toast(String s) {
        // Safe from worker threads (verify/root run off the UI thread).
        ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());
    }

    private void log(String line) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        ui.post(() -> {
            tvLog.append("[" + ts + "] " + line + "\n");
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
        synchronized (MainActivity.class) {
            try (FileOutputStream fos = new FileOutputStream(new File(getFilesDir(), "root.log"), true)) {
                fos.write((ts + " " + line + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }
    }

    private void saveLog(String s) {
        try (FileOutputStream fos = new FileOutputStream(new File(getFilesDir(), "root.log"))) {
            fos.write(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private void logLastRun() {
        String last = sp.getString("last", "");
        if (!TextUtils.isEmpty(last)) tvLast.setText("上次运行：" + last);
    }

    private void shareLog() {
        String text = tvLog.getText().toString();
        if (text.isEmpty()) {
            toast("日志为空");
            return;
        }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "GT Pro Root 日志");
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, "分享日志"));
    }

    private void openApp(String pkg, String what) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) {
            toast(what + " 未安装/未启用");
            return;
        }
        try {
            startActivity(i);
        } catch (Exception e) {
            toast(what + " 启动失败: " + e.getMessage());
        }
    }

    private void updateCards() {
        tvShizuku.setText(shizukuInfo);
        tvShizuku.setTextColor(shizukuInfo.startsWith("未") ? WARN : OK);
        tvRoot.setText(rootInfo);
        tvRoot.setTextColor(ksuLoaded ? OK : (rootInfo.contains("等待") ? WARN : DIM));
    }

    // ---------------- kernel gate ----------------

    private static boolean isSupportedKernel(String rel) {
        if (rel == null) return false;
        for (String k : SUPPORTED_KERNELS) if (k.equals(rel)) return true;
        return false;
    }

    /**
     * The only source of truth for the gate: {@code uname -r} executed by the
     * Shizuku shell.  Nothing is ever allowed on a guess.
     */
    private boolean gateKernel(boolean verbose) {
        String rel = kernelRel;
        boolean ok = false;
        try {
            Result r = sh(new String[]{"uname", "-r"}, null, TMP);
            rel = r.out.trim();
            ok = r.code == 0 && isSupportedKernel(rel);
        } catch (Exception e) {
            log("内核检测失败: " + e);
        }
        kernelRel = rel;
        kernelOk = ok;
        updateCompatUi();
        // Called from worker threads; dialogs must be built on the UI thread.
        if (!ok && verbose) ui.post(this::showKernelInfo);
        return ok;
    }

    private void refreshKernel() {
        new Thread(() -> {
            String rel = "";
            boolean ok = false;
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == 0) {
                try {
                    Result r = sh(new String[]{"uname", "-r"}, null, TMP);
                    String out = r.out.trim();
                    if (r.code == 0 && !out.isEmpty()) {
                        rel = out;
                        ok = isSupportedKernel(out);
                    }
                } catch (Exception ignored) {
                }
            }
            if (rel.isEmpty()) {
                String osVersion = System.getProperty("os.version", "");
                if (isSupportedKernel(osVersion)) {
                    rel = osVersion;
                    ok = true;
                }
            }
            kernelRel = rel;
            kernelOk = ok;
            log("内核 " + (rel.isEmpty() ? "等待 Shizuku 后检测" : rel + (ok ? " · 受支持" : " · 不受支持")));
            ui.post(this::showDevice);
            updateCompatUi();
        }, "kernel").start();
    }

    private void updateCompatUi() {
        ui.post(() -> {
            boolean known = !kernelRel.isEmpty();
            if (known) {
                tvCompat.setText("兼容性  " + (kernelOk ? "✓ 受支持的内核" : "✗ 不受支持的内核") + "  ·  点此查看");
                tvCompat.setTextColor(kernelOk ? OK : ERR);
            } else {
                tvCompat.setText("兼容性  检测中…");
                tvCompat.setTextColor(WARN);
            }
            if (!running) {
                btnRoot.setEnabled(kernelOk);
                btnRoot.setText(kernelOk ? "一键 Root"
                        : known ? "内核不受支持" : "等待内核检测");
            }
        });
    }

    private void showKernelInfo() {
        String nl = System.lineSeparator();
        StringBuilder list = new StringBuilder();
        for (String k : SUPPORTED_KERNELS) list.append("• ").append(k).append(nl);
        String msg = "当前内核（uname -r）" + nl
                + (kernelRel.isEmpty() ? "尚未检测（需要 Shizuku）" : kernelRel) + nl + nl
                + "受支持的内核" + nl + list;
        if (kernelOk) {
            msg += nl + "可以运行。";
        } else {
            msg += nl + "不受支持。漏洞地址与结构体偏移绑定在上面这一个内核构建上，"
                    + "带着错误地址运行可能导致内核崩溃、重启或数据损坏。"
                    + "App 与脚本都会拒绝执行，请勿绕过。";
        }
        new AlertDialog.Builder(this)
                .setTitle("内核兼容性")
                .setMessage(msg)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void showDisclaimer() {
        String nl = System.lineSeparator();
        String msg = "适用范围" + nl
                + "• 仅适用于 HONOR GT Pro（PPG-AN00，MagicOS 11.0.0.125）等内核为" + nl
                + "  " + SUPPORTED_KERNELS[0] + nl
                + "  的机型。内核不一致时，App 与脚本都会拒绝运行。" + nl + nl
                + "它会做什么" + nl
                + "• 利用 CVE-2026-99491（Wacom HID UAF）提权，并加载 KernelSU 内核模块。" + nl
                + "• 仅本次开机有效，重启即失效；不解锁 Bootloader，不刷写任何分区。" + nl
                + "• 收尾时会关闭麦克风的传感器隐私开关；如果你之前手动开过，运行后需要重新打开。" + nl + nl
                + "风险" + nl
                + "• 这是内核漏洞利用，失败时可能触发内核 panic 并自动重启，请先保存数据。" + nl
                + "• 过程中 SELinux 会短暂 Permissive、kptr_restrict 短暂为 0，结束后自动恢复。" + nl
                + "• Root 状态可能被银行、游戏或系统安全组件检测。" + nl
                + "• 仅限在你本人拥有并同意测试的设备上使用，风险自负。" + nl + nl
                + "继续后，检测到 Shizuku 会自动开始 Root（可在页面底部取消勾选）。";
        new AlertDialog.Builder(this)
                .setTitle("使用前必读")
                .setMessage(msg)
                .setCancelable(false)
                .setPositiveButton("我已了解，继续", (d, w) -> {
                    sp.edit().putBoolean(PREF_DISCLAIMER, true).apply();
                    log("已确认使用声明");
                    maybeAuto();
                })
                .setNegativeButton("退出", (d, w) -> finish())
                .show();
    }

    private void showLicenses() {
        String nl = System.lineSeparator();
        String msg = "本应用自有代码：GPL-3.0-only" + nl + nl
                + "exploit（cve99491）：GPL-2.0-only，衍生自 woshigenm/CVE-2026-99491，"
                + "经 HOneClick（superboyyy）移植" + nl + nl
                + "KernelSU（ksud、内核模块）：GPL-3.0 / GPL-2.0，github.com/tiann/KernelSU；"
                + "其中 ksud 仅修改了一个路径字符串" + nl + nl
                + "Shizuku API：Apache-2.0，github.com/RikkaApps/Shizuku" + nl + nl
                + "完整许可文本与第三方声明见项目仓库的 NOTICES/ 目录与 THIRD_PARTY_NOTICES.md。";
        new AlertDialog.Builder(this)
                .setTitle("开源许可")
                .setMessage(msg)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void setStep(int idx, int state, String text) {
        ui.post(() -> {
            TextView icon = stepIcons[idx];
            TextView label = stepTexts[idx];
            label.setText(text != null ? text : STEP_NAMES[idx]);
            switch (state) {
                case RUNNING:
                    icon.setText("…");
                    icon.setTextColor(ACCENT);
                    icon.setBackground(rounded(ACCENT, 10, 0, 0));
                    label.setTextColor(TEXT);
                    break;
                case DONE:
                    icon.setText("✓");
                    icon.setTextColor(Color.WHITE);
                    icon.setBackground(rounded(OK, 10, 0, 0));
                    label.setTextColor(OK);
                    break;
                case FAILED:
                    icon.setText("!");
                    icon.setTextColor(Color.WHITE);
                    icon.setBackground(rounded(ERR, 10, 0, 0));
                    label.setTextColor(ERR);
                    break;
                default:
                    icon.setText(String.valueOf(idx + 1));
                    icon.setTextColor(DIM);
                    icon.setBackground(rounded(CARD_ALT, 10, STROKE, 1));
                    label.setTextColor(DIM);
            }
        });
    }

    private void resetSteps() {
        for (int i = 0; i < 4; i++) setStep(i, PENDING, null);
    }

    private IShizukuService service() {
        return IShizukuService.Stub.asInterface(Shizuku.getBinder());
    }

    private static final class Result {
        int code;
        String out = "";
        String err = "";
    }

    private Result sh(String[] cmd, byte[] stdin, String dir) throws Exception {
        IShizukuService svc = service();
        IRemoteProcess proc = svc.newProcess(cmd, null, dir);
        if (stdin != null) {
            try (OutputStream os = new ParcelFileDescriptor.AutoCloseOutputStream(proc.getOutputStream())) {
                os.write(stdin);
                os.flush();
            }
        } else {
            new ParcelFileDescriptor.AutoCloseOutputStream(proc.getOutputStream()).close();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread t1 = reader(new ParcelFileDescriptor.AutoCloseInputStream(proc.getInputStream()), out);
        Thread t2 = reader(new ParcelFileDescriptor.AutoCloseInputStream(proc.getErrorStream()), err);
        t1.start();
        t2.start();
        Result r = new Result();
        r.code = proc.waitFor();
        t1.join();
        t2.join();
        r.out = out.toString("UTF-8");
        r.err = err.toString("UTF-8");
        return r;
    }

    private static Thread reader(final InputStream in, final ByteArrayOutputStream sink) {
        return new Thread(() -> {
            byte[] buf = new byte[8192];
            try {
                int n;
                while ((n = in.read(buf)) > 0) sink.write(buf, 0, n);
            } catch (Exception ignored) {
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
        });
    }

    private interface LineSink {
        void line(String s);
    }

    private void stream(String[] cmd, String dir, LineSink sink) throws Exception {
        IShizukuService svc = service();
        IRemoteProcess proc = svc.newProcess(cmd, null, dir);
        new ParcelFileDescriptor.AutoCloseOutputStream(proc.getOutputStream()).close();
        Thread t1 = pipe(new ParcelFileDescriptor.AutoCloseInputStream(proc.getInputStream()), sink);
        Thread t2 = pipe(new ParcelFileDescriptor.AutoCloseInputStream(proc.getErrorStream()), sink);
        t1.start();
        t2.start();
        int code = proc.waitFor();
        t1.join();
        t2.join();
        log("(exit=" + code + ")");
    }

    private Thread pipe(final InputStream in, final LineSink sink) {
        return new Thread(() -> {
            byte[] buf = new byte[4096];
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            try {
                int n;
                while ((n = in.read(buf)) > 0) {
                    for (int i = 0; i < n; i++) {
                        byte b = buf[i];
                        if (b == '\n') {
                            String s = line.toString("UTF-8").replace("\r", "");
                            if (!s.isEmpty()) sink.line(s);
                            line.reset();
                        } else if (b != '\r') {
                            line.write(b);
                        }
                    }
                }
                if (line.size() > 0) sink.line(line.toString("UTF-8"));
            } catch (Exception ignored) {
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
        });
    }

    private void pushAsset(String name, String dest, boolean always) throws Exception {
        byte[] data;
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] tmp = new byte[65536];
            int n;
            while ((n = in.read(tmp)) > 0) buf.write(tmp, 0, n);
            data = buf.toByteArray();
        }
        if (!always) {
            // Skip only if the file on the device is byte-identical to the
            // bundled one (a size check would accept a corrupted push).
            StringBuilder hex = new StringBuilder();
            for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(data))
                hex.append(String.format("%02x", b));
            Result have = sh(new String[]{"sh", "-c",
                    "sha256sum " + dest + " 2>/dev/null | cut -d' ' -f1"}, null, TMP);
            if (have.code == 0 && have.out.trim().equalsIgnoreCase(hex.toString())) {
                log("已存在（校验一致），跳过推送 " + name);
                return;
            }
        } else {
            log("强制重推 " + name);
        }
        log("推送 " + name + " (" + data.length + " B)");
        byte[] b64 = Base64.encodeToString(data, Base64.NO_WRAP).getBytes(StandardCharsets.US_ASCII);
        Result r = sh(new String[]{"sh", "-c",
                "base64 -d > " + dest + " && chmod 755 " + dest}, b64, TMP);
        if (r.code != 0) throw new IllegalStateException("推送 " + name + " 失败: " + r.err);
    }

    private void refreshStatus() {
        new Thread(() -> {
            String sInfo;
            String rInfo = "未 root";
            boolean ksu = false;
            if (!Shizuku.pingBinder()) {
                sInfo = "未运行 · 点此启动";
                rInfo = "需要 Shizuku";
            } else {
                int perm = Shizuku.checkSelfPermission();
                sInfo = "已连接 · uid " + Shizuku.getUid() + " · v" + Shizuku.getVersion()
                        + (perm == 0 ? " · 已授权" : " · 未授权");
                if (perm != 0) {
                    rInfo = "等待授权";
                } else {
                    try {
                        Result g = sh(new String[]{"sh", "-c",
                                "grep -c '^kernelsu ' /proc/modules"}, null, TMP);
                        ksu = g.code == 0 && !g.out.trim().equals("0");
                        if (ksu) {
                            Result ex = sh(new String[]{"sh", "-c",
                                    "test -x " + TMP + "ksud_patched && echo yes"}, null, TMP);
                            if (ex.out.contains("yes")) {
                                Result id = suCheck();
                                String t = (id.out + id.err).trim();
                                rInfo = t.contains("uid=0") ? "已 root · u:r:ksu:s0" : "KSU 已加载";
                            } else {
                                rInfo = "KSU 已加载";
                            }
                        }
                    } catch (Exception e) {
                        rInfo = "检测失败";
                    }
                }
            }
            final String fs = sInfo;
            final String fr = rInfo;
            final boolean fk = ksu;
            ui.post(() -> {
                shizukuInfo = fs;
                rootInfo = fr;
                ksuLoaded = fk;
                updateCards();
            });
        }, "status").start();
    }

    private Result suCheck() throws Exception {
        return sh(new String[]{"sh", "-c",
                "printf 'id\\nexit\\n' | " + TMP + "ksud_patched debug su"}, null, TMP);
    }

    private void verifyOnly() {
        if (running) {
            toast("正在运行，请稍候");
            return;
        }
        if (!Shizuku.pingBinder()) {
            toast("Shizuku 未就绪");
            return;
        }
        new Thread(() -> {
            try {
                Result id = suCheck();
                String t = (id.out + id.err).trim();
                log("验证: " + t.replace("\n", " | "));
                toast(t.contains("uid=0") ? "Root 正常" : "未拿到 root");
            } catch (Exception e) {
                log("验证失败: " + e);
            }
            refreshStatus();
        }, "verify").start();
    }

    private void showShizukuHelp() {
        String nl = System.lineSeparator();
        String msg = "Shizuku 在未 root 的设备上不会开机自启。每次重启后需要通过 adb 重新启动：" + nl + nl
                + "1) 打开无线调试（或连接 USB），按 Shizuku 内的说明通过 adb 启动；" + nl
                + "2) 项目 scripts/watchdog99491.ps1 可以在 PC 上自动完成这一步；" + nl
                + "3) 若当前已经有 root（KSU 已加载），可以直接用下面的按钮，以 root 身份启动 Shizuku。" + nl + nl
                + "启动成功后，如果 kernelsu 还没加载，本 App 会自动开始 Root。";
        new AlertDialog.Builder(this)
                .setTitle("启动 Shizuku")
                .setMessage(msg)
                .setPositiveButton("用当前 root 启动", (d, w) -> startShizukuWithRoot())
                .setNegativeButton("关闭", null)
                .show();
    }

    private void startShizukuWithRoot() {
        new Thread(() -> {
            try {
                Result ext = sh(new String[]{"sh", "-c",
                        "test -x " + TMP + "ksud_patched && echo yes"}, null, TMP);
                if (!ext.out.contains("yes")) {
                    log("没有 ksud_patched：请先通过 adb 启动 Shizuku，或先跑一次一键 Root 提取组件");
                    return;
                }
                String nl = System.lineSeparator();
                String cmd = "P=$(pm path moe.shizuku.privileged.api | cut -d: -f2)" + nl
                        + "L=${P%/base.apk}/lib/arm64/libshizuku.so" + nl
                        + "$L" + nl + "exit" + nl;
                log("用当前 root 启动 Shizuku…");
                Result r = sh(new String[]{"sh", "-c", TMP + "ksud_patched debug su"},
                        cmd.getBytes(StandardCharsets.UTF_8), TMP);
                String out = (r.out + r.err).trim();
                if (!out.isEmpty()) log(out.replace(nl, " | "));
                Thread.sleep(2500);
                refreshStatus();
                maybeAuto();
            } catch (Throwable e) {
                log("启动 Shizuku 失败: " + e);
            }
        }, "shizuku-start").start();
    }

    private void maybeAuto() {
        if (running || autoTriggered) return;
        // Never automatic before the user has read and accepted the notice.
        if (!sp.getBoolean(PREF_DISCLAIMER, false)) return;
        if (cbAuto == null || !cbAuto.isChecked()) return;
        if (!Shizuku.pingBinder()) return;
        autoTriggered = true;
        if (Shizuku.checkSelfPermission() != 0) {
            log("自动模式：请求 Shizuku 权限");
            Shizuku.requestPermission(0);
            return;
        }
        new Thread(() -> {
            try {
                if (!gateKernel(true)) {
                    log("内核不受支持，已阻止自动 Root");
                    refreshStatus();
                    return;
                }
                Result g = sh(new String[]{"sh", "-c",
                        "grep -c '^kernelsu ' /proc/modules"}, null, TMP);
                if (g.code == 0 && !g.out.trim().equals("0")) {
                    log("已检测到 kernelsu，跳过自动 Root");
                    refreshStatus();
                    return;
                }
            } catch (Exception ignored) {}
            ui.post(() -> startRoot(false));
        }, "auto").start();
    }

    private void startRoot(boolean force) {
        if (running) return;
        if (!Shizuku.pingBinder()) {
            toast("Shizuku 未运行，请先用 adb/PC 启动");
            return;
        }
        if (Shizuku.checkSelfPermission() != 0) {
            log("请求 Shizuku 权限…");
            Shizuku.requestPermission(0);
            return;
        }
        if (!sp.getBoolean(PREF_DISCLAIMER, false)) {
            showDisclaimer();
            return;
        }
        running = true;
        btnRoot.setEnabled(false);
        btnRoot.setText("运行中…");
        resetSteps();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GTProRoot:exploit");
        wakeLock.acquire(15 * 60 * 1000L);
        final long t0 = System.currentTimeMillis();

        new Thread(() -> {
            boolean ok = false;
            try {
                if (!gateKernel(true)) {
                    log("✗ 内核不受支持，已拒绝运行");
                    setStep(1, FAILED, "内核不受支持，未执行");
                    return;
                }
                if (!force) {
                    Result g = sh(new String[]{"sh", "-c",
                            "grep -c '^kernelsu ' /proc/modules"}, null, TMP);
                    if (g.code == 0 && !g.out.trim().equals("0")) {
                        log("已 root（kernelsu 已加载），跳过。需要强制重跑请点按钮。");
                        setStep(1, DONE, "已 root，跳过执行");
                        ok = true;
                        return;
                    }
                }
                log("=== 1/4 提取组件（通过 Shizuku uid=" + Shizuku.getUid() + "）===");
                setStep(0, RUNNING, null);
                for (String a : ASSETS) pushAsset(a, TMP + a,
                        a.equals("cve99491") || a.equals("root99491.sh"));
                sh(new String[]{"sh", "-c", "printf 0 > " + TMP + "kptr_restrict_"}, null, TMP);
                setStep(0, DONE, null);

                log("=== 2/4 执行 exploit ===");
                setStep(1, RUNNING, null);
                final boolean[] sawCred = {false};
                final boolean[] sawSel = {false};
                final boolean[] skipped = {false};
                // The script itself skips when the module is already loaded;
                // only an explicit manual run forces the exploit again.
                String[] cmd = force
                        ? new String[]{"sh", "-c", "FORCE=1 sh " + TMP + "root99491.sh"}
                        : new String[]{"sh", TMP + "root99491.sh"};
                if (force) log("手动运行：即使模块已加载也会重新执行 exploit");
                stream(cmd, TMP, s -> {
                    log(s);
                    if (s.contains("live cred")) sawCred[0] = true;
                    if (s.contains("kernelsu is already loaded")) skipped[0] = true;
                    if (s.contains("selinux_state-7")) sawSel[0] = true;
                    if (s.contains("restored enf=")) setStep(3, DONE, "SELinux 已恢复 (" + s + ")");
                });
                setStep(1, (sawCred[0] || skipped[0]) ? DONE : FAILED,
                        skipped[0] ? "模块已加载，脚本跳过执行"
                                : sawCred[0] ? "cred 已零写 / caps 已提升" : null);

                log("=== 3/4 验证 root ===");
                setStep(2, RUNNING, null);
                Result id = suCheck();
                String t = (id.out + id.err).trim();
                log(t.replace("\n", " | "));
                ok = t.contains("uid=0");
                setStep(2, ok ? DONE : FAILED, ok ? "uid=0 · u:r:ksu:s0" : "未拿到 uid=0");
                if (sawSel[0]) setStep(3, DONE, "SELinux 已恢复");
                if (!ok) setStep(3, PENDING, null);

                String result = ok ? "成功" : "失败";
                long secs = (System.currentTimeMillis() - t0) / 1000;
                String last = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date())
                        + " · " + result + " · " + secs + "s";
                sp.edit().putString("last", last).apply();
                ui.post(() -> tvLast.setText("上次运行：" + last));
                if (ok) {
                    log("★★★ ROOT 成功 · uid=0 · u:r:ksu:s0 ★★★");
                    if (cbOpenManager != null && cbOpenManager.isChecked()) {
                        ui.postDelayed(() -> openApp(KSU_PKG, "KernelSU 管理器"), 800);
                    }
                } else {
                    log("✗ 未拿到 root，请查看日志后重试");
                }
            } catch (Throwable e) {
                log("✗ 失败: " + e);
                setStep(1, FAILED, String.valueOf(e));
            } finally {
                running = false;
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                updateCompatUi();
                refreshStatus();
            }
        }, "gtpro-root").start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    }
}

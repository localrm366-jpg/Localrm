package com.qingting.player;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * 自动更新。只访问下面这一个地址；安装时系统会核对签名，
 * 签名与当前版本不同的安装包无法覆盖安装。
 */
public class Updater extends BroadcastReceiver {
    private static final String BASE =
            "https://raw.githubusercontent.com/localrm366-jpg/Localrm/release/";
    private static final long EVERY_MS = 6 * 60 * 60 * 1000L;
    private static final String QUIET = "quiet";

    /** 已下载、可以安装的版本名；没有则为 null。以下字段只在主线程访问。 */
    static String readyVersion;
    static String status = "";
    private static File readyFile;
    private static boolean busy;
    private static boolean askedQuietly;

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("update", Context.MODE_PRIVATE);
    }

    static boolean auto(Context c) { return p(c).getBoolean("auto", true); }

    static void setAuto(Context c, boolean on) { p(c).edit().putBoolean("auto", on).apply(); }

    static String version(Context c) {
        PackageInfo i = info(c);
        return i == null ? "" : i.versionName;
    }

    private static PackageInfo info(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    // ---------- 检查和下载 ----------

    static void check(Context any, boolean byUser) {
        Context c = any.getApplicationContext();
        PackageInfo me = info(c);
        if (busy || me == null) return;
        if (!byUser && (!auto(c) || (readyFile == null
                && System.currentTimeMillis() - p(c).getLong("checked", 0) < EVERY_MS
                && !new File(c.getCacheDir(), "update.apk").exists()))) return;
        if (!byUser && readyFile != null) return;
        busy = true;
        if (byUser) say("正在检查");
        new Thread(() -> {
            String message;
            File file = null;
            String name = null;
            try {
                File apk = new File(c.getCacheDir(), "update.apk");
                JSONObject latest = new JSONObject(new String(get(BASE + "version.json"), "UTF-8"));
                p(c).edit().putLong("checked", System.currentTimeMillis()).apply();
                if (latest.getInt("versionCode") <= me.versionCode) {
                    apk.delete();
                    message = "已是最新版本";
                } else {
                    String want = latest.getString("sha256");
                    if (!apk.exists() || !want.equals(sha256(read(new FileInputStream(apk))))) {
                        byte[] data = get(BASE + latest.getString("file"));
                        if (!want.equals(sha256(data))) throw new IOException("sha256");
                        try (FileOutputStream out = new FileOutputStream(apk)) {
                            out.write(data);
                        }
                    }
                    file = apk;
                    name = latest.getString("versionName");
                    message = "新版 " + name + " 已下载";
                }
            } catch (Exception e) {
                message = "检查失败，请确认网络后再试";
            }
            String text = message, version = name;
            File ready = file;
            new Handler(Looper.getMainLooper()).post(() -> {
                busy = false;
                readyFile = ready;
                readyVersion = version;
                say(text);
            });
        }).start();
    }

    private static byte[] get(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15_000);
        h.setReadTimeout(30_000);
        h.setUseCaches(false);
        try {
            if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
            return read(h.getInputStream());
        } finally {
            h.disconnect();
        }
    }

    static byte[] read(InputStream source) throws IOException {
        try (InputStream in = source) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static String sha256(byte[] data) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(data)) b.append(String.format("%02x", x));
        return b.toString();
    }

    private static void say(String s) {
        status = s;
        for (Runnable r : PlayerService.listeners) r.run();
    }

    // ---------- 安装 ----------

    /** 用户点了更新。首次需要允许「清听」安装应用。 */
    static void install(Context c) {
        if (readyFile == null) return;
        if (!c.getPackageManager().canRequestPackageInstalls()) {
            App.outside = true;
            say("请打开「允许来自此来源的应用」，返回后再点更新");
            c.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + c.getPackageName())));
            return;
        }
        commit(c, false);
    }

    /** 离开 App 且没在放歌时：Android 12 以上、由清听自己装过一次后，可以不打扰地更新。 */
    static void installQuietly(Context c) {
        if (Build.VERSION.SDK_INT < 31 || readyFile == null || askedQuietly || !auto(c)) return;
        if (PlayerService.self != null && PlayerService.self.isPlaying()) return;
        if (!c.getPackageManager().canRequestPackageInstalls()) return;
        try {
            String by = c.getPackageManager().getInstallSourceInfo(c.getPackageName())
                    .getInstallingPackageName();
            if (!c.getPackageName().equals(by)) return;
        } catch (PackageManager.NameNotFoundException e) {
            return;
        }
        askedQuietly = true;
        commit(c, true);
    }

    private static void commit(Context any, boolean quiet) {
        Context c = any.getApplicationContext();
        File apk = readyFile;
        if (!quiet) say("正在安装");
        new Thread(() -> {
            try {
                PackageInstaller installer = c.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(c.getPackageName());
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                }
                int id = installer.createSession(params);
                try (PackageInstaller.Session s = installer.openSession(id)) {
                    try (OutputStream out = s.openWrite("apk", 0, apk.length())) {
                        out.write(read(new FileInputStream(apk)));
                        s.fsync(out);
                    }
                    // 系统要往里面填结果，所以必须可变；目标写明是本应用自己
                    int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
                    Intent back = new Intent(c, Updater.class).putExtra(QUIET, quiet);
                    s.commit(PendingIntent.getBroadcast(c, id, back,
                            mutable | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
                }
            } catch (IOException | RuntimeException e) {
                new Handler(Looper.getMainLooper()).post(() -> say("安装没有成功，请稍后再试"));
            }
        }).start();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context c, Intent i) {
        int result = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (result == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null && !i.getBooleanExtra(QUIET, false)) {
                App.outside = true;
                c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        } else if (result == PackageInstaller.STATUS_FAILURE_ABORTED) {
            say("已取消更新");
        } else if (result == PackageInstaller.STATUS_FAILURE_CONFLICT
                || result == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
            say("安装包签名不符，已拒绝");
        } else if (result != PackageInstaller.STATUS_SUCCESS) {
            say("安装没有成功，请稍后再试");
        }
    }
}

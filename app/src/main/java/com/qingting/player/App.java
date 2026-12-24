package com.qingting.player;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/** 知道 App 是否在前台；离开时自动备份、安装已下载的更新。 */
public class App extends Application implements Application.ActivityLifecycleCallbacks {
    /** 正在使用系统的选择文件、设置等页面，稍后还会回来，此时不能自动安装更新。 */
    static boolean outside;

    private final Handler main = new Handler(Looper.getMainLooper());
    private int visible;

    @Override
    public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    private final Runnable left = () -> {
        if (visible > 0) return;
        Backup.auto(this);
        if (!outside) Updater.installQuietly(this);
    };

    @Override public void onActivityStarted(Activity a) {
        visible++;
        outside = false;
        main.removeCallbacks(left);
    }

    @Override public void onActivityStopped(Activity a) {
        visible--;
        if (visible == 0) main.postDelayed(left, 1500);
    }

    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityResumed(Activity a) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) {}
}

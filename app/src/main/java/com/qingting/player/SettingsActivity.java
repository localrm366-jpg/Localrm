package com.qingting.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Google 账号备份和自动更新。 */
public class SettingsActivity extends Activity {
    private static final int CREATE = 1, OPEN = 2;
    private final Runnable onChange = this::refresh;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.settings);
        findViewById(R.id.settings_back).setOnClickListener(v -> finish());
        findViewById(R.id.backup_connect).setOnClickListener(v -> choose(
                new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, "qingting-backup.json"), CREATE));
        findViewById(R.id.backup_restore).setOnClickListener(v -> choose(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), OPEN));
        findViewById(R.id.backup_now).setOnClickListener(v -> Backup.now(this, ok -> {
            toast(ok ? "已备份" : "备份没有成功，请确认网络和音乐权限");
            refresh();
        }));
        findViewById(R.id.backup_off).setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("断开备份？").setMessage("云端的备份文件会保留，只是不再自动更新。")
                .setNegativeButton("取消", null)
                .setPositiveButton("断开", (d, i) -> {
                    Backup.disconnect(this);
                    refresh();
                }).show());

        Switch auto = findViewById(R.id.update_auto);
        auto.setChecked(Updater.auto(this));
        auto.setOnCheckedChangeListener((v, on) -> Updater.setAuto(this, on));
        findViewById(R.id.update_check).setOnClickListener(v -> {
            if (Updater.readyVersion != null) Updater.install(this);
            else Updater.check(this, true);
        });
    }

    private void choose(Intent i, int code) {
        try {
            App.outside = true;
            startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), code);
        } catch (ActivityNotFoundException e) {
            toast("这台手机没有文件选择器");
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (uri == null) return;
        toast(code == OPEN ? "正在恢复" : "正在备份");
        Backup.connect(this, uri, code == OPEN, message -> {
            toast(message);
            refresh();
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        PlayerService.listeners.add(onChange);
        refresh();
    }

    @Override
    protected void onStop() {
        PlayerService.listeners.remove(onChange);
        super.onStop();
    }

    private void refresh() {
        boolean on = Backup.target(this) != null;
        ((TextView) findViewById(R.id.backup_status)).setText(Backup.status(this));
        ((TextView) findViewById(R.id.backup_connect)).setText(on ? "换一个备份位置" : "连接 Google 云端硬盘");
        findViewById(R.id.backup_now).setVisibility(on ? View.VISIBLE : View.GONE);
        findViewById(R.id.backup_off).setVisibility(on ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.update_status)).setText("当前版本 " + Updater.version(this)
                + (Updater.status.isEmpty() ? "" : "\n" + Updater.status));
        ((TextView) findViewById(R.id.update_check)).setText(
                Updater.readyVersion == null ? "检查更新" : "更新到 " + Updater.readyVersion);
    }

    private void toast(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show();
    }
}

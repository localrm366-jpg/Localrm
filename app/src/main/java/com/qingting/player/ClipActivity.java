package com.qingting.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** 剪出歌曲的一段，另存为新的音乐文件。 */
public class ClipActivity extends Activity {
    static final String ID = "id", TITLE = "title", ARTIST = "artist", DURATION = "duration";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean gone = new AtomicBoolean();
    private AtomicBoolean saving;
    private Song song;
    private WaveView wave;
    private TextView startText, endText, length, save;
    private ImageView play;
    private MediaPlayer player;
    private boolean ready;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.clip);
        song = new Song(getIntent().getLongExtra(ID, -1), 0, getIntent().getStringExtra(TITLE),
                getIntent().getStringExtra(ARTIST), getIntent().getLongExtra(DURATION, 0), "", 0);
        ((TextView) findViewById(R.id.clip_title)).setText(song.title);
        wave = findViewById(R.id.wave);
        startText = findViewById(R.id.clip_start);
        endText = findViewById(R.id.clip_end);
        length = findViewById(R.id.clip_length);
        save = findViewById(R.id.clip_save);
        play = findViewById(R.id.clip_play);
        if (song.duration < 2 * WaveView.MIN_MS) {
            toast("这首歌太短，没法剪辑");
            finish();
            return;
        }
        wave.total = song.duration;
        wave.end = song.duration;
        if (state != null) {
            wave.end = state.getLong("end", song.duration);
            wave.start = state.getLong("start");
        }
        wave.listener = (startMoved, finished) -> {
            stopPreview();
            paint();
        };
        findViewById(R.id.clip_close).setOnClickListener(v -> onBackPressed());
        findViewById(R.id.start_less).setOnClickListener(v -> nudge(true, -100));
        findViewById(R.id.start_more).setOnClickListener(v -> nudge(true, 100));
        findViewById(R.id.end_less).setOnClickListener(v -> nudge(false, -100));
        findViewById(R.id.end_more).setOnClickListener(v -> nudge(false, 100));
        play.setOnClickListener(v -> preview());
        save.setOnClickListener(v -> askSave());
        paint();

        player = new MediaPlayer();
        try {
            player.setDataSource(this, song.uri());
            player.setOnPreparedListener(p -> ready = true);
            player.setOnCompletionListener(p -> stopPreview());
            player.setOnErrorListener((p, a, b) -> {
                ready = false;
                stopPreview();
                return true;
            });
            player.prepareAsync();
        } catch (IOException | RuntimeException e) {
            toast("打不开这个文件");
        }
        new Thread(() -> {
            try {
                Clipper.peaks(getApplicationContext(), song, wave.peaks, gone, wave::postInvalidate);
            } catch (IOException e) {
                // 画不出波形也能按时间剪
            }
        }).start();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("start", wave.start);
        out.putLong("end", wave.end);
    }

    @Override
    protected void onStop() {
        stopPreview();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        gone.set(true);
        if (saving != null) saving.set(true);
        main.removeCallbacksAndMessages(null);
        if (player != null) player.release();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (saving == null) {
            super.onBackPressed();
            return;
        }
        new AlertDialog.Builder(this).setTitle("正在保存，要取消吗？")
                .setNegativeButton("继续保存", null)
                .setPositiveButton("取消保存", (d, i) -> finish()).show();
    }

    private void nudge(boolean start, long by) {
        stopPreview();
        if (start) wave.setStart(wave.start + by);
        else wave.setEnd(wave.end + by);
        paint();
    }

    private void paint() {
        startText.setText(time(wave.start));
        endText.setText(time(wave.end));
        length.setText("剪出 " + time(wave.end - wave.start));
    }

    // ---------- 试听 ----------

    private void preview() {
        if (!ready) return;
        if (player.isPlaying()) {
            stopPreview();
            return;
        }
        if (PlayerService.self != null && PlayerService.self.isPlaying()) PlayerService.self.pause();
        player.seekTo(wave.start, MediaPlayer.SEEK_CLOSEST);
        player.start();
        play.setImageResource(R.drawable.ic_pause);
        play.setContentDescription("停止试听");
        main.post(follow);
    }

    private void stopPreview() {
        main.removeCallbacks(follow);
        if (ready && player.isPlaying()) player.pause();
        wave.cursor = -1;
        wave.invalidate();
        play.setImageResource(R.drawable.ic_play);
        play.setContentDescription("试听");
    }

    private final Runnable follow = new Runnable() {
        @Override public void run() {
            int at = player.getCurrentPosition();
            if (at >= wave.end) {
                stopPreview();
                return;
            }
            wave.cursor = Math.max(wave.start, at);
            wave.invalidate();
            main.postDelayed(this, 40);
        }
    };

    // ---------- 保存 ----------

    private void askSave() {
        if (saving != null) return;
        stopPreview();
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            return;
        }
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(song.title + " 剪辑");
        input.selectAll();
        FrameLayout box = new FrameLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new AlertDialog.Builder(this).setTitle("保存为新歌曲").setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, i) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) toast("请输入名称");
                    else save(name.length() > 80 ? name.substring(0, 80) : name);
                }).show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) askSave();
        else toast("需要存储权限才能保存");
    }

    private void save(String name) {
        AtomicBoolean cancel = saving = new AtomicBoolean();
        boolean fadeIn = ((CheckBox) findViewById(R.id.fade_in)).isChecked();
        boolean fadeOut = ((CheckBox) findViewById(R.id.fade_out)).isChecked();
        long start = wave.start, end = wave.end;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        save.setText("正在保存");
        int[] shown = {0};
        new Thread(() -> {
            Uri made = null;
            boolean failed = false;
            try {
                made = Clipper.save(getApplicationContext(), song, name, start, end, fadeIn, fadeOut, cancel, p -> {
                    if (p == shown[0]) return;
                    shown[0] = p;
                    main.post(() -> { if (saving == cancel) save.setText("正在保存 " + p + "%"); });
                });
            } catch (IOException | RuntimeException e) {
                failed = true;
            }
            boolean ok = made != null, bad = failed;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (gone.get()) return;
                saving = null;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                save.setText("保存为新歌曲");
                if (ok) {
                    toast("已保存「" + name + "」，在「全部」里可以找到");
                    finish();
                } else if (bad) {
                    toast("保存没有成功，可能是空间不足或格式不支持");
                }
            });
        }).start();
    }

    private static String time(long ms) {
        return String.format(Locale.ROOT, "%d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10);
    }

    private void toast(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show();
    }
}

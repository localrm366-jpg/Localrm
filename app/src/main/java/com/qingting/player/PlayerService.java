package com.qingting.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 后台播放、通知栏控制、耳机按键、音频焦点都在这里。 */
public class PlayerService extends Service {
    static final String TOGGLE = "com.qingting.player.TOGGLE";
    static final String NEXT = "com.qingting.player.NEXT";
    static final String PREV = "com.qingting.player.PREV";
    static final String STOP = "com.qingting.player.STOP";
    static final String PLAY_LIST = "com.qingting.player.PLAY_LIST";

    private static final String CHANNEL = "playback";
    private static final int NOTE_ID = 1;
    private static final long IDLE_CLOSE_MS = 30 * 60 * 1000L;

    /** 正在运行的服务；没有运行时为 null。只在主线程访问。 */
    static PlayerService self;
    static final Set<Runnable> listeners = new CopyOnWriteArraySet<>();
    private static List<Song> requestedList;
    private static Song requestedSong;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focus;

    private List<Song> queue = new ArrayList<>();   // 原始顺序
    private List<Song> order = new ArrayList<>();   // 实际播放顺序（可能已打乱）
    private int index;
    private volatile Song current;
    private Bitmap art;
    private boolean playing;            // 用户希望正在播放
    private boolean prepared;
    private boolean resumeOnFocus;
    private int startAt;
    private int errors;
    private boolean broken;             // 当前文件打不开
    private int audioSession;
    private final Sound sound = new Sound();

    // ---------- 供界面和组件调用 ----------

    static void playList(Context c, List<Song> list, Song song) {
        requestedList = new ArrayList<>(list);
        requestedSong = song;
        send(c, PLAY_LIST);
    }

    static void send(Context c, String action) {
        c.startForegroundService(new Intent(c, PlayerService.class).setAction(action));
    }

    static PendingIntent pending(Context c, String action) {
        Intent i = new Intent(c, PlayerService.class).setAction(action);
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        return STOP.equals(action)
                ? PendingIntent.getService(c, 0, i, flags)
                : PendingIntent.getForegroundService(c, 0, i, flags);
    }

    /** 收藏等状态变化后，刷新通知、组件和界面。 */
    static void changed(Context c) {
        if (self != null && self.current != null) {
            self.publish();
        } else {
            Widget.update(c);
            for (Runnable r : listeners) r.run();
        }
    }

    /** 列表换了顺序：若正在播放的就是这个列表，下一首跟着新顺序走。 */
    static void reordered(Context c, List<Song> songs) {
        Set<Long> now = new HashSet<>();
        for (Song s : songs) now.add(s.id);
        if (songs.isEmpty() || !now.equals(new HashSet<>(Store.queue(c)))) return;
        Store.saveQueue(c, songs);
        if (self == null || self.current == null) return;
        self.queue = new ArrayList<>(songs);
        if (!Store.shuffle(c)) self.buildOrder(self.current);
    }

    static void soundChanged() {
        if (self != null) self.sound.apply(self);
    }

    boolean hasEqualizer() { return sound.hasEqualizer(); }

    Song current() { return current; }

    boolean isPlaying() { return playing; }

    int position() { return prepared ? player.getCurrentPosition() : startAt; }

    // ---------- 生命周期 ----------

    @Override
    public void onCreate() {
        super.onCreate();
        self = this;
        audio = getSystemService(AudioManager.class);
        NotificationChannel ch = new NotificationChannel(
                CHANNEL, "正在播放", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);

        audioSession = audio.generateAudioSessionId();
        sound.attach(audioSession);
        sound.apply(this);

        player = new MediaPlayer();
        player.setOnPreparedListener(mp -> {
            prepared = true;
            errors = 0;
            if (startAt > 0) mp.seekTo(startAt);
            if (playing) mp.start();
            publish();
        });
        player.setOnCompletionListener(mp -> {
            if (prepared) onFinished();
        });
        player.setOnErrorListener((mp, what, extra) -> {
            onBroken();
            return true;
        });

        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(this::onFocus, main)
                .build();

        session = new MediaSession(this, "qingting");
        session.setSessionActivity(openApp(this));
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { step(1); }
            @Override public void onSkipToPrevious() { previous(); }
            @Override public void onSeekTo(long ms) { seek((int) ms); }
            @Override public void onStop() { close(); }
            @Override public void onCustomAction(String action, Bundle extras) {
                if (Widget.FAV.equals(action) && current != null) {
                    Store.toggleFav(PlayerService.this, current.id);
                    publish();
                } else if (STOP.equals(action)) {
                    close();
                }
            }
        }, main);
        session.setActive(true);

        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? STOP : intent.getAction();
        if (STOP.equals(action)) {
            close();
            return START_NOT_STICKY;
        }
        goForeground();   // 必须尽快调用，否则系统会判定超时

        if (PLAY_LIST.equals(action)) {
            if (requestedList != null) {
                queue = requestedList;
                Song s = requestedSong;
                requestedList = null;
                requestedSong = null;
                Store.saveQueue(this, queue);
                buildOrder(s);
                load(s, 0, true);
            }
            return START_NOT_STICKY;
        }

        boolean fresh = current == null;
        if (fresh && !restore()) {
            Toast.makeText(this, "没有可播放的歌曲，请先打开 App", Toast.LENGTH_LONG).show();
            close();
            return START_NOT_STICKY;
        }
        if (NEXT.equals(action)) step(1);
        else if (PREV.equals(action)) { if (fresh) step(-1); else previous(); }
        else if (fresh) load(current, Store.pos(this), true);
        else toggle();
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (!playing) close();   // 从最近任务划掉：正在放就继续，暂停中就退出
    }

    @Override
    public void onDestroy() {
        savePosition();
        main.removeCallbacksAndMessages(null);
        unregisterReceiver(noisy);
        audio.abandonAudioFocusRequest(focus);
        session.release();
        sound.release();
        player.release();
        io.shutdownNow();
        playing = false;
        self = null;
        Widget.update(this);
        for (Runnable r : listeners) r.run();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    // ---------- 播放控制 ----------

    void toggle() { if (playing) pause(); else play(); }

    void play() {
        if (current == null) return;
        if (broken) {
            load(current, 0, true);
            return;
        }
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            Toast.makeText(this, "声音正被其他应用占用", Toast.LENGTH_SHORT).show();
            playing = false;
            publish();
            return;
        }
        resumeOnFocus = false;
        playing = true;
        main.removeCallbacks(idleClose);
        if (prepared) player.start();
        publish();
    }

    void pause() {
        resumeOnFocus = false;
        pauseKeepingFocus();
    }

    private void pauseKeepingFocus() {
        playing = false;
        if (prepared && player.isPlaying()) player.pause();
        savePosition();
        main.removeCallbacks(idleClose);
        main.postDelayed(idleClose, IDLE_CLOSE_MS);
        publish();
    }

    void seek(int ms) {
        startAt = ms;
        if (prepared) player.seekTo(ms);
        Store.savePos(this, ms);
        publish();
    }

    void previous() {
        if (position() > 3000) seek(0);
        else step(-1);
    }

    void step(int by) {
        if (order.isEmpty()) return;
        index = Math.floorMod(index + by, order.size());
        load(order.get(index), 0, true);
    }

    void setShuffle(boolean on) {
        Store.setShuffle(this, on);
        if (current != null) buildOrder(current);
        publish();
    }

    void close() {
        playing = false;
        if (prepared && player.isPlaying()) player.pause();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void onFinished() {
        int repeat = Store.repeat(this);
        if (repeat == Store.REPEAT_ONE) {
            load(current, 0, true);
        } else if (repeat == Store.REPEAT_ALL || index < order.size() - 1) {
            step(1);
        } else {
            index = 0;
            load(order.get(0), 0, false);
        }
    }

    /** 文件损坏或已删除：跳到下一首，连续失败几次就停下。 */
    private void onBroken() {
        prepared = false;
        broken = true;
        if (!playing) {
            publish();
            return;
        }
        errors++;
        if (errors < Math.min(5, order.size())) {
            step(1);
        } else {
            errors = 0;
            Toast.makeText(this, "无法播放这些文件", Toast.LENGTH_SHORT).show();
            pause();
        }
    }

    private void load(Song s, int from, boolean autoplay) {
        boolean sameSong = s.equals(current);
        current = s;
        startAt = from;
        prepared = false;
        broken = false;
        playing = false;
        if (!sameSong) art = null;
        Store.saveNow(this, s);
        Store.savePos(this, from);
        player.reset();
        try {
            player.setAudioSessionId(audioSession);   // 固定会话，换歌后音效仍有效
            player.setAudioAttributes(attrs);
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            player.setDataSource(this, s.uri());
            player.prepareAsync();
        } catch (IOException | RuntimeException e) {
            main.post(() -> { if (s == current && !prepared) onBroken(); });
        }
        if (autoplay) play();
        else pause();
        loadArt(s);
        main.removeCallbacks(saveTick);
        main.postDelayed(saveTick, 10_000);
    }

    private void loadArt(Song s) {
        io.execute(() -> {
            if (!s.equals(current)) return;
            Bitmap b = Library.art(this, s, 512);
            boolean saved = b != null && Store.writeCover(this, b);
            main.post(() -> {
                if (self != this || !s.equals(current)) return;
                art = b;
                Store.setCoverId(this, saved ? s.id : -1);
                publish();
            });
        });
    }

    private void buildOrder(Song first) {
        order = new ArrayList<>(queue);
        if (Store.shuffle(this)) {
            order.remove(first);
            Collections.shuffle(order);
            order.add(0, first);
        }
        index = Math.max(0, order.indexOf(first));
    }

    /** App 被系统清理后，从通知或桌面组件点播放时恢复上次的队列。 */
    private boolean restore() {
        List<Song> lib = Library.load(this);
        if (lib.isEmpty()) return false;
        Map<Long, Song> byId = new HashMap<>();
        for (Song s : lib) byId.put(s.id, s);
        queue = new ArrayList<>();
        for (Long id : Store.queue(this)) {
            Song s = byId.get(id);
            if (s != null) queue.add(s);
        }
        Song last = byId.get(Store.nowId(this));
        if (queue.isEmpty() || (last != null && !queue.contains(last))) queue = lib;
        if (last == null) {
            last = queue.get(0);
            Store.savePos(this, 0);
        }
        current = last;
        buildOrder(last);
        return true;
    }

    private void savePosition() {
        if (current != null) Store.savePos(this, position());
    }

    private final Runnable idleClose = this::close;

    private final Runnable saveTick = new Runnable() {
        @Override public void run() {
            if (playing) savePosition();
            main.postDelayed(this, 10_000);
        }
    };

    // ---------- 来电、其他应用、拔耳机 ----------

    private void onFocus(int change) {
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            if (resumeOnFocus) play();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS) {
            pause();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            boolean was = playing;
            pauseKeepingFocus();
            resumeOnFocus = was;
        }
        // 短暂提示音（CAN_DUCK）由系统自动压低音量
    }

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    // ---------- 通知栏 ----------

    static PendingIntent openApp(Context c) {
        return PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void publish() {
        if (current == null) return;
        boolean fav = Store.isFav(this, current.id);

        MediaMetadata.Builder m = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, current.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, current.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, current.duration);
        if (art != null) m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(m.build());

        // Android 13 及以上，通知栏按钮由这里决定
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO)
                .addCustomAction(new PlaybackState.CustomAction.Builder(
                        Widget.FAV, fav ? "取消最爱" : "加入最爱",
                        fav ? R.drawable.ic_heart : R.drawable.ic_heart_outline).build())
                .addCustomAction(new PlaybackState.CustomAction.Builder(
                        STOP, "关闭", R.drawable.ic_close).build())
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        position(), playing ? 1f : 0f)
                .build());

        getSystemService(NotificationManager.class).notify(NOTE_ID, notification());
        Widget.update(this);
        for (Runnable r : listeners) r.run();
    }

    private void goForeground() {
        Notification n = notification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTE_ID, n);
        }
    }

    private Notification notification() {
        boolean fav = current != null && Store.isFav(this, current.id);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(current == null ? "清听" : current.title)
                .setContentText(current == null ? "正在准备" : current.artist)
                .setContentIntent(openApp(this))
                .setDeleteIntent(pending(this, STOP))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setOngoing(playing)
                .addAction(action(fav ? R.drawable.ic_heart : R.drawable.ic_heart_outline,
                        fav ? "取消最爱" : "加入最爱", Widget.favIntent(this)))
                .addAction(action(R.drawable.ic_prev, "上一首", pending(this, PREV)))
                .addAction(action(playing ? R.drawable.ic_pause : R.drawable.ic_play,
                        playing ? "暂停" : "播放", pending(this, TOGGLE)))
                .addAction(action(R.drawable.ic_next, "下一首", pending(this, NEXT)))
                .addAction(action(R.drawable.ic_close, "关闭", pending(this, STOP)))
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(1, 2, 3));
        if (art != null) b.setLargeIcon(art);
        return b.build();
    }

    private Notification.Action action(int icon, String label, PendingIntent pi) {
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build();
    }
}

package com.qingting.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;

/** 音效：设置保存在本机，播放时套用到播放器的音频会话。 */
final class Sound {
    /** 界面上固定的五个频段；实际频段因手机而异，套用时按频率换算。 */
    static final int[] HZ = {60, 230, 910, 3600, 14000};
    static final String[] HZ_LABEL = {"60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz"};
    static final int MAX_DB = 12;

    static final String[] PRESET = {"原声", "流行", "摇滚", "古典", "爵士", "人声", "电子", "重低音", "清亮"};
    static final int[][] PRESET_DB = {
            {0, 0, 0, 0, 0},
            {-1, 2, 4, 2, -1},
            {5, 3, -1, 3, 5},
            {4, 2, -1, 2, 3},
            {3, 1, -1, 2, 4},
            {-3, 0, 4, 4, 1},
            {5, 3, 0, 2, 4},
            {8, 5, 0, 0, 0},
            {0, 0, 1, 4, 6}
    };

    static final String BASS = "bass", SURROUND = "surround", LOUD = "loud";

    private Equalizer eq;
    private BassBoost bass;
    private Virtualizer surround;
    private LoudnessEnhancer loud;

    // ---------- 设置 ----------

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("sound", Context.MODE_PRIVATE);
    }

    static boolean on(Context c) { return p(c).getBoolean("on", false); }

    static void setOn(Context c, boolean on) { p(c).edit().putBoolean("on", on).apply(); }

    static int[] bands(Context c) {
        int[] db = new int[HZ.length];
        for (int i = 0; i < db.length; i++) db[i] = p(c).getInt("band" + i, 0);
        return db;
    }

    static void setBands(Context c, int[] db) {
        SharedPreferences.Editor e = p(c).edit();
        for (int i = 0; i < db.length; i++) e.putInt("band" + i, db[i]);
        e.apply();
    }

    /** 0 到 100。 */
    static int level(Context c, String key) { return p(c).getInt(key, 0); }

    static void setLevel(Context c, String key, int value) { p(c).edit().putInt(key, value).apply(); }

    // ---------- 套用 ----------

    /** 有些手机缺少其中某种音效，逐个尝试，缺了就跳过。 */
    void attach(int audioSession) {
        try { eq = new Equalizer(0, audioSession); } catch (RuntimeException ignored) { }
        try { bass = new BassBoost(0, audioSession); } catch (RuntimeException ignored) { }
        try { surround = new Virtualizer(0, audioSession); } catch (RuntimeException ignored) { }
        try { loud = new LoudnessEnhancer(audioSession); } catch (RuntimeException ignored) { }
    }

    boolean hasEqualizer() { return eq != null; }

    void apply(Context c) {
        boolean on = on(c);
        if (eq != null) {
            try {
                int[] db = bands(c);
                short[] range = eq.getBandLevelRange();
                for (short b = 0; b < eq.getNumberOfBands(); b++) {
                    int mb = Math.round(gainAt(db, eq.getCenterFreq(b) / 1000f) * 100);
                    eq.setBandLevel(b, (short) Math.max(range[0], Math.min(range[1], mb)));
                }
                eq.setEnabled(on);
            } catch (RuntimeException ignored) { }
        }
        int b = level(c, BASS), s = level(c, SURROUND), l = level(c, LOUD);
        if (bass != null) {
            try {
                bass.setStrength((short) (b * 10));
                bass.setEnabled(on && b > 0);
            } catch (RuntimeException ignored) { }
        }
        if (surround != null) {
            try {
                surround.setStrength((short) (s * 10));
                surround.setEnabled(on && s > 0);
            } catch (RuntimeException ignored) { }
        }
        if (loud != null) {
            try {
                loud.setTargetGain(l * 10);   // 最多 +10 dB
                loud.setEnabled(on && l > 0);
            } catch (RuntimeException ignored) { }
        }
    }

    void release() {
        for (AudioEffect e : new AudioEffect[]{eq, bass, surround, loud}) {
            if (e != null) e.release();
        }
    }

    /** 在五个频段之间按对数频率插值，返回某频率的增益（dB）。 */
    static float gainAt(int[] db, float hz) {
        if (hz <= HZ[0]) return db[0];
        for (int i = 1; i < HZ.length; i++) {
            if (hz <= HZ[i]) {
                double t = Math.log(hz / HZ[i - 1]) / Math.log((double) HZ[i] / HZ[i - 1]);
                return (float) (db[i - 1] + (db[i] - db[i - 1]) * t);
            }
        }
        return db[db.length - 1];
    }
}

package com.qingting.player;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** 音效调整页面，改动立即生效。 */
public class SoundActivity extends Activity {
    private final SeekBar[] bandBars = new SeekBar[Sound.HZ.length];
    private final TextView[] chips = new TextView[Sound.PRESET.length];
    private Switch power;
    private int[] db;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.sound);
        db = Sound.bands(this);
        findViewById(R.id.sound_back).setOnClickListener(v -> finish());

        PlayerService p = PlayerService.self;
        findViewById(R.id.sound_missing).setVisibility(
                p != null && !p.hasEqualizer() ? View.VISIBLE : View.GONE);

        power = findViewById(R.id.sound_on);
        power.setChecked(Sound.on(this));
        power.setOnCheckedChangeListener((v, on) -> {
            Sound.setOn(this, on);
            PlayerService.soundChanged();
        });

        LinearLayout presets = findViewById(R.id.presets);
        for (int i = 0; i < chips.length; i++) {
            int[] preset = Sound.PRESET_DB[i];
            TextView chip = (TextView) getLayoutInflater().inflate(R.layout.chip, presets, false);
            chip.setText(Sound.PRESET[i]);
            chip.setOnClickListener(v -> {
                db = preset.clone();
                for (int b = 0; b < db.length; b++) bandBars[b].setProgress(db[b] + Sound.MAX_DB);
                saveBands();
            });
            presets.addView(chip);
            chips[i] = chip;
        }

        LinearLayout bands = findViewById(R.id.bands);
        for (int i = 0; i < bandBars.length; i++) {
            int band = i;
            bandBars[i] = slider(bands, Sound.HZ_LABEL[i], 2 * Sound.MAX_DB, db[i] + Sound.MAX_DB,
                    v -> {
                        int d = v - Sound.MAX_DB;
                        return (d > 0 ? "+" : "") + d + " dB";
                    },
                    v -> {
                        db[band] = v - Sound.MAX_DB;
                        saveBands();
                    });
        }

        LinearLayout extras = findViewById(R.id.extras);
        level(extras, "低音增强", Sound.BASS);
        level(extras, "环绕声", Sound.SURROUND);
        level(extras, "响度", Sound.LOUD);
        paintChips();
    }

    private void level(LinearLayout parent, String label, String key) {
        slider(parent, label, 100, Sound.level(this, key), v -> v + "%", v -> {
            Sound.setLevel(this, key, v);
            used();
        });
    }

    private SeekBar slider(LinearLayout parent, String label, int max, int value,
                           IntFunction<String> format, IntConsumer onUser) {
        View row = getLayoutInflater().inflate(R.layout.slider, parent, false);
        ((TextView) row.findViewById(R.id.slider_label)).setText(label);
        TextView text = row.findViewById(R.id.slider_value);
        SeekBar bar = row.findViewById(R.id.slider_bar);
        bar.setContentDescription(label);
        bar.setSaveEnabled(false);   // 每行用同一个 id，状态由 Sound 保存
        bar.setMax(max);
        bar.setProgress(value);
        text.setText(format.apply(value));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean byUser) {
                text.setText(format.apply(v));
                if (byUser) onUser.accept(v);
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        parent.addView(row);
        return bar;
    }

    private void saveBands() {
        Sound.setBands(this, db);
        paintChips();
        used();
    }

    /** 一动滑块或预设，就自动打开音效总开关。 */
    private void used() {
        if (!power.isChecked()) power.setChecked(true);
        else PlayerService.soundChanged();
    }

    private void paintChips() {
        for (int i = 0; i < chips.length; i++) {
            chips[i].setSelected(Arrays.equals(db, Sound.PRESET_DB[i]));
        }
    }
}

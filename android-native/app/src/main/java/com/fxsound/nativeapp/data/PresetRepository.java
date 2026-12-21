package com.fxsound.nativeapp.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Arrays;
import java.util.List;

/**
 * Official FxSound-inspired preset bank + SharedPreferences state persistence.
 * Zero external JSON library dependencies for minimal APK size and instant startup.
 */
public final class PresetRepository {
    private static final String PREFS_NAME = "fxsound_native_prefs";
    private static final String KEY_POWERED = "powered";
    private static final String KEY_AUTO_HEADROOM = "auto_headroom";
    private static final String KEY_PRESET_ID = "preset_id";
    private static final String KEY_CLARITY = "clarity";
    private static final String KEY_AMBIENCE = "ambience";
    private static final String KEY_SURROUND = "surround";
    private static final String KEY_DYNAMIC = "dynamic";
    private static final String KEY_BASS = "bass";
    private static final String KEY_PERF_MULT = "perf_multiplier";
    private static final String KEY_EQ_PREFIX = "eq_";

    public static final List<FxPreset> BUILT_IN_PRESETS = Arrays.asList(
            new FxPreset("general", "General", "Core", 5f, 3f, 3f, 4f, 4f,
                    new float[]{2.0f, 1.5f, 0.5f, 0.0f, 0.5f, 1.5f, 2.0f, 2.5f, 2.0f}),
            new FxPreset("music", "Music", "Media", 6f, 4f, 5f, 5f, 5f,
                    new float[]{3.5f, 2.5f, 0.5f, -0.5f, 0.0f, 1.5f, 2.5f, 3.0f, 2.5f}),
            new FxPreset("movies", "Movies", "Media", 6f, 6f, 8f, 7f, 6f,
                    new float[]{4.0f, 3.0f, 0.0f, 1.0f, 2.0f, 2.5f, 2.0f, 1.5f, 1.0f}),
            new FxPreset("gaming", "Gaming", "Media", 7f, 4f, 9f, 8f, 5f,
                    new float[]{3.0f, 1.5f, -1.0f, 0.5f, 2.0f, 3.5f, 4.0f, 3.0f, 2.0f}),
            new FxPreset("voice", "Voice", "Voice", 6f, 0f, 0f, 6f, 0f,
                    new float[]{-4.0f, -2.5f, -0.5f, 1.5f, 3.5f, 4.0f, 2.5f, 0.5f, -1.0f}),
            new FxPreset("bass-boost", "Bass Boost", "Core", 4f, 2f, 3f, 5f, 9f,
                    new float[]{7.5f, 5.5f, 2.0f, 0.0f, 0.0f, 1.0f, 1.5f, 2.0f, 1.5f}),
            new FxPreset("volume-boost", "Volume Boost", "Utility", 5f, 1f, 2f, 10f, 3f,
                    new float[]{2.0f, 2.0f, 1.5f, 2.0f, 2.5f, 3.0f, 2.5f, 2.0f, 1.5f}),
            new FxPreset("streaming", "Streaming Video", "Media", 5f, 3f, 5f, 6f, 4f,
                    new float[]{1.5f, 1.0f, 0.0f, 1.5f, 2.5f, 2.5f, 2.0f, 1.5f, 1.0f}),
            new FxPreset("transcription", "Transcription", "Voice", 8f, 0f, 0f, 8f, 0f,
                    new float[]{-8.0f, -5.0f, -1.0f, 2.5f, 5.0f, 5.5f, 3.5f, -1.5f, -4.0f}),
            new FxPreset("flat", "Flat", "Utility", 0f, 0f, 0f, 0f, 0f,
                    new float[]{0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f})
    );

    private final SharedPreferences prefs;

    public PresetRepository(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public FxPreset findById(String id) {
        for (FxPreset p : BUILT_IN_PRESETS) {
            if (p.id.equals(id)) return p;
        }
        return BUILT_IN_PRESETS.get(0);
    }

    public int indexOfId(String id) {
        for (int i = 0; i < BUILT_IN_PRESETS.size(); i++) {
            if (BUILT_IN_PRESETS.get(i).id.equals(id)) return i;
        }
        return 0;
    }

    public boolean loadPowered() {
        return prefs.getBoolean(KEY_POWERED, true);
    }

    public boolean loadAutoHeadroom() {
        return prefs.getBoolean(KEY_AUTO_HEADROOM, true);
    }

    public String loadActivePresetId() {
        return prefs.getString(KEY_PRESET_ID, "general");
    }

    public boolean hasSavedPerfMultiplier() {
        return prefs.contains(KEY_PERF_MULT);
    }

    public float loadPerfMultiplier(float fallback) {
        return prefs.getFloat(KEY_PERF_MULT, fallback);
    }

    public void savePerfMultiplier(float mult) {
        prefs.edit().putFloat(KEY_PERF_MULT, mult).apply();
    }

    public FxPreset loadCurrentState() {
        FxPreset def = BUILT_IN_PRESETS.get(0);
        float[] eq = new float[FxPreset.EQ_BAND_COUNT];
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            eq[i] = prefs.getFloat(KEY_EQ_PREFIX + i, def.eqGains[i]);
        }
        return new FxPreset(
                loadActivePresetId(),
                findById(loadActivePresetId()).name,
                "Active",
                prefs.getFloat(KEY_CLARITY, def.clarity),
                prefs.getFloat(KEY_AMBIENCE, def.ambience),
                prefs.getFloat(KEY_SURROUND, def.surround),
                prefs.getFloat(KEY_DYNAMIC, def.dynamicBoost),
                prefs.getFloat(KEY_BASS, def.bassBoost),
                eq
        );
    }

    public void saveState(
            boolean powered,
            boolean autoHeadroom,
            String presetId,
            float[] effects,
            float[] eqGains
    ) {
        SharedPreferences.Editor ed = prefs.edit()
                .putBoolean(KEY_POWERED, powered)
                .putBoolean(KEY_AUTO_HEADROOM, autoHeadroom)
                .putString(KEY_PRESET_ID, presetId)
                .putFloat(KEY_CLARITY, effects[0])
                .putFloat(KEY_AMBIENCE, effects[1])
                .putFloat(KEY_SURROUND, effects[2])
                .putFloat(KEY_DYNAMIC, effects[3])
                .putFloat(KEY_BASS, effects[4]);
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            ed.putFloat(KEY_EQ_PREFIX + i, eqGains[i]);
        }
        ed.apply();
    }
}

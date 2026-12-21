package com.fxsound.nativeapp.data;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * OpenFx preset bank + SharedPreferences state & custom preset persistence.
 * Supports creating, overwriting, finding by name, and deleting custom presets.
 * Uses only built-in org.json (zero external dependencies) for minimal APK size.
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
    private static final String KEY_EQ_FREQ_PREFIX = "eq_freq_";
    private static final String KEY_CUSTOM_PRESETS = "custom_presets_json";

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

    public List<FxPreset> getAllPresets() {
        List<FxPreset> all = new ArrayList<>(BUILT_IN_PRESETS);
        all.addAll(loadCustomPresets());
        return all;
    }

    public boolean isBuiltIn(String id) {
        if (id == null) return false;
        for (FxPreset p : BUILT_IN_PRESETS) {
            if (p.id.equals(id)) return true;
        }
        return false;
    }

    public boolean isCustomPreset(String id) {
        if (id == null || isBuiltIn(id)) return false;
        for (FxPreset p : loadCustomPresets()) {
            if (p.id.equals(id)) return true;
        }
        return false;
    }

    public FxPreset findCustomByName(String name) {
        if (name == null) return null;
        String clean = name.trim();
        if (clean.isEmpty()) return null;
        for (FxPreset p : loadCustomPresets()) {
            if (p.name.trim().equalsIgnoreCase(clean)) {
                return p;
            }
        }
        return null;
    }

    public List<FxPreset> loadCustomPresets() {
        List<FxPreset> out = new ArrayList<>();
        String json = prefs.getString(KEY_CUSTOM_PRESETS, null);
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                float[] eq = new float[FxPreset.EQ_BAND_COUNT];
                float[] fq = FxPreset.DEFAULT_EQ_FREQS.clone();
                JSONArray gArr = o.optJSONArray("eq");
                JSONArray fArr = o.optJSONArray("fq");
                for (int b = 0; b < FxPreset.EQ_BAND_COUNT; b++) {
                    if (gArr != null && b < gArr.length()) {
                        eq[b] = (float) gArr.optDouble(b, 0);
                    }
                    if (fArr != null && b < fArr.length()) {
                        fq[b] = FxPreset.clampFreq((float) fArr.optDouble(b, fq[b]), fq[b]);
                    }
                }
                out.add(new FxPreset(
                        o.optString("id", "custom-legacy-" + i),
                        o.optString("name", "Custom"),
                        "Custom",
                        (float) o.optDouble("cl", 0),
                        (float) o.optDouble("am", 0),
                        (float) o.optDouble("su", 0),
                        (float) o.optDouble("dy", 0),
                        (float) o.optDouble("ba", 0),
                        eq, fq
                ));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public void addCustomPreset(FxPreset preset) {
        List<FxPreset> custom = loadCustomPresets();
        custom.add(0, preset);
        saveCustomPresets(custom);
    }

    public boolean updateCustomPreset(FxPreset updated) {
        if (updated == null || isBuiltIn(updated.id)) return false;
        List<FxPreset> custom = loadCustomPresets();
        for (int i = 0; i < custom.size(); i++) {
            if (custom.get(i).id.equals(updated.id)) {
                custom.set(i, updated);
                saveCustomPresets(custom);
                return true;
            }
        }
        // Fallback if preset wasn't found yet: store it cleanly
        custom.add(0, updated);
        saveCustomPresets(custom);
        return true;
    }

    public boolean deleteCustomPreset(String id) {
        if (id == null || isBuiltIn(id)) return false;
        List<FxPreset> custom = loadCustomPresets();
        for (int i = 0; i < custom.size(); i++) {
            if (custom.get(i).id.equals(id)) {
                custom.remove(i);
                saveCustomPresets(custom);
                return true;
            }
        }
        return false;
    }

    private void saveCustomPresets(List<FxPreset> custom) {
        try {
            JSONArray arr = new JSONArray();
            for (FxPreset p : custom) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.name);
                o.put("cl", FxPreset.clamp(p.clarity, 0f, 10f));
                o.put("am", FxPreset.clamp(p.ambience, 0f, 10f));
                o.put("su", FxPreset.clamp(p.surround, 0f, 10f));
                o.put("dy", FxPreset.clamp(p.dynamicBoost, 0f, 10f));
                o.put("ba", FxPreset.clamp(p.bassBoost, 0f, 10f));
                JSONArray gArr = new JSONArray();
                JSONArray fArr = new JSONArray();
                for (int b = 0; b < FxPreset.EQ_BAND_COUNT; b++) {
                    gArr.put(FxPreset.clamp(p.eqGains[b], -12f, 12f));
                    fArr.put(FxPreset.clampFreq(p.eqFreqs[b], FxPreset.DEFAULT_EQ_FREQS[b]));
                }
                o.put("eq", gArr);
                o.put("fq", fArr);
                arr.put(o);
            }
            prefs.edit().putString(KEY_CUSTOM_PRESETS, arr.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public FxPreset findById(String id) {
        for (FxPreset p : getAllPresets()) {
            if (p.id.equals(id)) return p;
        }
        return BUILT_IN_PRESETS.get(0);
    }

    public int indexOfId(String id) {
        List<FxPreset> all = getAllPresets();
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id.equals(id)) return i;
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
        return FxPreset.clamp(prefs.getFloat(KEY_PERF_MULT, fallback), 0.5f, 4.0f);
    }

    public void savePerfMultiplier(float mult) {
        prefs.edit().putFloat(KEY_PERF_MULT, FxPreset.clamp(mult, 0.5f, 4.0f)).apply();
    }

    public FxPreset loadCurrentState() {
        FxPreset def = BUILT_IN_PRESETS.get(0);
        float[] eq = new float[FxPreset.EQ_BAND_COUNT];
        float[] fq = new float[FxPreset.EQ_BAND_COUNT];
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            eq[i] = FxPreset.clamp(prefs.getFloat(KEY_EQ_PREFIX + i, def.eqGains[i]), -12f, 12f);
            fq[i] = FxPreset.clampFreq(
                    prefs.getFloat(KEY_EQ_FREQ_PREFIX + i, FxPreset.DEFAULT_EQ_FREQS[i]),
                    FxPreset.DEFAULT_EQ_FREQS[i]
            );
        }
        String activeId = loadActivePresetId();
        FxPreset matched = findById(activeId);
        return new FxPreset(
                matched.id,
                matched.name,
                "Active",
                prefs.getFloat(KEY_CLARITY, def.clarity),
                prefs.getFloat(KEY_AMBIENCE, def.ambience),
                prefs.getFloat(KEY_SURROUND, def.surround),
                prefs.getFloat(KEY_DYNAMIC, def.dynamicBoost),
                prefs.getFloat(KEY_BASS, def.bassBoost),
                eq,
                fq
        );
    }

    public void saveState(
            boolean powered,
            boolean autoHeadroom,
            String presetId,
            float[] effects,
            float[] eqGains
    ) {
        saveState(powered, autoHeadroom, presetId, effects, eqGains, null);
    }

    public void saveState(
            boolean powered,
            boolean autoHeadroom,
            String presetId,
            float[] effects,
            float[] eqGains,
            float[] eqFreqs
    ) {
        SharedPreferences.Editor ed = prefs.edit()
                .putBoolean(KEY_POWERED, powered)
                .putBoolean(KEY_AUTO_HEADROOM, autoHeadroom)
                .putString(KEY_PRESET_ID, presetId != null ? presetId : "general")
                .putFloat(KEY_CLARITY, FxPreset.clamp(effects[0], 0f, 10f))
                .putFloat(KEY_AMBIENCE, FxPreset.clamp(effects[1], 0f, 10f))
                .putFloat(KEY_SURROUND, FxPreset.clamp(effects[2], 0f, 10f))
                .putFloat(KEY_DYNAMIC, FxPreset.clamp(effects[3], 0f, 10f))
                .putFloat(KEY_BASS, FxPreset.clamp(effects[4], 0f, 10f));
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            ed.putFloat(KEY_EQ_PREFIX + i, FxPreset.clamp(eqGains[i], -12f, 12f));
            if (eqFreqs != null && i < eqFreqs.length) {
                ed.putFloat(KEY_EQ_FREQ_PREFIX + i, FxPreset.clampFreq(eqFreqs[i], FxPreset.DEFAULT_EQ_FREQS[i]));
            }
        }
        ed.apply();
    }
}

package com.fxsound.nativeapp.data;

import java.util.Locale;

/**
 * Immutable representation of an OpenFx preset (5 signature effects + 9-band EQ gains & frequencies).
 * EQ band center frequencies are clamped to [MIN_EQ_FREQ, MAX_EQ_FREQ] (60 Hz – 18 kHz).
 */
public final class FxPreset {
    public static final int EQ_BAND_COUNT = 9;
    public static final float MIN_EQ_FREQ = 60f;
    public static final float MAX_EQ_FREQ = 18000f;
    public static final float[] DEFAULT_EQ_FREQS = {
            86f, 172f, 344f, 689f, 1400f, 2800f, 5500f, 11000f, 16000f
    };
    public static final String[] DEFAULT_EQ_LABELS = {
            "86", "172", "344", "689", "1.4k", "2.8k", "5.5k", "11k", "16k"
    };

    public final String id;
    public final String name;
    public final String category;
    public final float clarity;      // 0..10
    public final float ambience;     // 0..10
    public final float surround;     // 0..10
    public final float dynamicBoost; // 0..10
    public final float bassBoost;    // 0..10
    public final float[] eqGains;    // 9 values, -12..+12 dB
    public final float[] eqFreqs;    // 9 center frequencies, 60..18000 Hz

    public FxPreset(
            String id,
            String name,
            String category,
            float clarity,
            float ambience,
            float surround,
            float dynamicBoost,
            float bassBoost,
            float[] eqGains
    ) {
        this(id, name, category, clarity, ambience, surround, dynamicBoost, bassBoost, eqGains, DEFAULT_EQ_FREQS);
    }

    public FxPreset(
            String id,
            String name,
            String category,
            float clarity,
            float ambience,
            float surround,
            float dynamicBoost,
            float bassBoost,
            float[] eqGains,
            float[] eqFreqs
    ) {
        this.id = (id != null && !id.trim().isEmpty()) ? id.trim() : "custom-0";
        this.name = (name != null && !name.trim().isEmpty()) ? name.trim() : "Custom Preset";
        this.category = (category != null && !category.trim().isEmpty()) ? category.trim() : "Custom";
        this.clarity = clamp(clarity, 0f, 10f);
        this.ambience = clamp(ambience, 0f, 10f);
        this.surround = clamp(surround, 0f, 10f);
        this.dynamicBoost = clamp(dynamicBoost, 0f, 10f);
        this.bassBoost = clamp(bassBoost, 0f, 10f);
        this.eqGains = new float[EQ_BAND_COUNT];
        this.eqFreqs = new float[EQ_BAND_COUNT];
        for (int i = 0; i < EQ_BAND_COUNT; i++) {
            float g = (eqGains != null && i < eqGains.length) ? eqGains[i] : 0f;
            this.eqGains[i] = clamp(g, -12f, 12f);
            float f = (eqFreqs != null && i < eqFreqs.length) ? eqFreqs[i] : DEFAULT_EQ_FREQS[i];
            this.eqFreqs[i] = clampFreq(f, DEFAULT_EQ_FREQS[i]);
        }
    }

    public static float clampFreq(float hz, float fallback) {
        if (Float.isNaN(hz) || Float.isInfinite(hz)) {
            return Math.round(clamp(fallback, MIN_EQ_FREQ, MAX_EQ_FREQ));
        }
        return Math.round(clamp(hz, MIN_EQ_FREQ, MAX_EQ_FREQ));
    }

    public static String formatFreqLabel(float hz) {
        float safe = (Float.isNaN(hz) || Float.isInfinite(hz)) ? 1000f : hz;
        if (safe >= 1000f) {
            float k = safe / 1000f;
            if (Math.abs(k - Math.round(k)) < 0.05f) {
                return String.format(Locale.US, "%dk", Math.round(k));
            }
            return String.format(Locale.US, "%.1fk", k);
        }
        return String.format(Locale.US, "%d", Math.round(safe));
    }

    public static float clamp(float v, float min, float max) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return min;
        return Math.max(min, Math.min(max, v));
    }
}

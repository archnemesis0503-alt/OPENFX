package com.fxsound.nativeapp.data;

/**
 * Immutable representation of an FxSound preset (5 signature effects + 9-band EQ).
 */
public final class FxPreset {
    public static final int EQ_BAND_COUNT = 9;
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
        this.id = id;
        this.name = name;
        this.category = category;
        this.clarity = clamp(clarity, 0f, 10f);
        this.ambience = clamp(ambience, 0f, 10f);
        this.surround = clamp(surround, 0f, 10f);
        this.dynamicBoost = clamp(dynamicBoost, 0f, 10f);
        this.bassBoost = clamp(bassBoost, 0f, 10f);
        this.eqGains = new float[EQ_BAND_COUNT];
        for (int i = 0; i < EQ_BAND_COUNT; i++) {
            this.eqGains[i] = clamp(i < eqGains.length ? eqGains[i] : 0f, -12f, 12f);
        }
    }

    public static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}

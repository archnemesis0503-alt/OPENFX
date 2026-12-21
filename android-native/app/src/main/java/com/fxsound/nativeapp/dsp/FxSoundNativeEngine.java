package com.fxsound.nativeapp.dsp;

import android.annotation.TargetApi;
import android.app.ActivityManager;
import android.content.Context;
import android.media.AudioManager;
import android.media.audiofx.BassBoost;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.Equalizer;
import android.media.audiofx.PresetReverb;
import android.media.audiofx.Virtualizer;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;

import com.fxsound.nativeapp.data.FxPreset;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ultra-low-latency Native Android SDK DSP Engine for OpenFx v1.0 by Defunct Studios.
 *
 * Android Go & broad-device optimizations:
 * 1. API 28+ (Android 9–15 & newer Android Go): uses hardware-offloaded DynamicsProcessing
 *    inside Android's native audioserver (zero Java PCM copy loop).
 * 2. API 21–27 (Android 5.0–8.1 Go) or fallback if DynamicsProcessing fails on low-RAM devices:
 *    gracefully falls back to android.media.audiofx.Equalizer + BassBoost + Virtualizer.
 * 3. Detects ActivityManager.isLowRamDevice() (Android Go flag) and defaults Eco mode (0.5x),
 *    disabling MBC & PresetReverb to minimize RAM & CPU strain.
 * 4. Runs all binder IPC updates on a dedicated HandlerThread with THREAD_PRIORITY_AUDIO.
 */
public final class FxSoundNativeEngine {
    public static final int FX_CLARITY = 0;
    public static final int FX_AMBIENCE = 1;
    public static final int FX_SURROUND = 2;
    public static final int FX_DYNAMIC = 3;
    public static final int FX_BASS = 4;

    private static final int PRIORITY = 100;
    private static final float[] EQ_CUTOFFS = {
            122f, 243f, 487f, 980f, 1980f, 3920f, 7800f, 13200f, 20000f
    };
    private static final float[] POST_EQ_CUTOFFS = {180f, 6200f, 20000f};
    private static final float[] MBC_CUTOFFS = {220f, 2800f, 20000f};

    private static volatile FxSoundNativeEngine instance;

    private final HandlerThread dspThread;
    private final Handler dspHandler;
    private final Map<Integer, SessionRack> sessions = new ConcurrentHashMap<>();

    // Cached state (written on UI/caller, read on DSP thread)
    private volatile boolean powered = true;
    private volatile boolean autoHeadroom = true;
    private volatile float perfMultiplier;
    private volatile String activeBackend = "Initializing";
    private final boolean lowRamDevice;
    private final float[] effects = {5f, 3f, 3f, 4f, 4f};
    private final float[] eqGains = {2.0f, 1.5f, 0.5f, 0.0f, 0.5f, 1.5f, 2.0f, 2.5f, 2.0f};
    private final float[] eqFreqs = FxPreset.DEFAULT_EQ_FREQS.clone();

    // Real native hardware audio metrics
    private final int nativeSampleRateHz;
    private final int nativeFramesPerBuffer;
    private final float estimatedBufferLatencyMs;

    /**
     * Isolated API 28+ wrapper so older Android Go (API 21–27) VMs never resolve
     * DynamicsProcessing classes when loading SessionRack.
     */
    @TargetApi(Build.VERSION_CODES.P)
    private static final class DynamicsRack {
        final DynamicsProcessing dp;
        final DynamicsProcessing.EqBand[] preEqBands = new DynamicsProcessing.EqBand[FxPreset.EQ_BAND_COUNT];
        final DynamicsProcessing.EqBand[] postEqBands = new DynamicsProcessing.EqBand[3];
        final DynamicsProcessing.MbcBand[] mbcBands = new DynamicsProcessing.MbcBand[3];
        final DynamicsProcessing.Limiter limiter;

        DynamicsRack(int sessionId) {
            for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
                preEqBands[i] = new DynamicsProcessing.EqBand(true, EQ_CUTOFFS[i], 0f);
            }
            for (int i = 0; i < 3; i++) {
                postEqBands[i] = new DynamicsProcessing.EqBand(true, POST_EQ_CUTOFFS[i], 0f);
                mbcBands[i] = new DynamicsProcessing.MbcBand(
                        true,
                        MBC_CUTOFFS[i],
                        1.0f,
                        65.0f,
                        2.5f,
                        -22.0f,
                        6.0f,
                        -75.0f,
                        1.0f,
                        0.0f,
                        0.0f
                );
            }
            limiter = new DynamicsProcessing.Limiter(true, true, 0, 0.5f, 45.0f, 18.0f, -1.2f, 0.0f);

            DynamicsProcessing.Config config = new DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    true,
                    FxPreset.EQ_BAND_COUNT,
                    true,
                    3,
                    true,
                    3,
                    true
            ).build();

            dp = new DynamicsProcessing(PRIORITY, sessionId, config);
            dp.setEnabled(true);
        }

        void apply(boolean isPowered, boolean isAutoHeadroom, float perfMultiplier, float[] fx, float[] eq, float[] freqs) {
            dp.setEnabled(isPowered);
            if (!isPowered) return;

            boolean ecoMode = perfMultiplier <= 0.5f;
            float inputGainDb = 0f;
            if (isAutoHeadroom) {
                float maxEq = 0f;
                for (float g : eq) {
                    if (g > maxEq) maxEq = g;
                }
                float est = maxEq * 0.45f + fx[FX_BASS] * 0.25f + fx[FX_CLARITY] * 0.15f;
                inputGainDb = -Math.min(9.0f, est);
            }
            dp.setInputGainAllChannelsTo(inputGainDb);

            // Pair and sort (freq, gain) ascending so out-of-order custom band frequencies
            // always produce strictly increasing cutoffs required by Android DynamicsProcessing.
            float[][] pairs = new float[FxPreset.EQ_BAND_COUNT][2];
            for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
                pairs[i][0] = FxPreset.clampFreq(freqs[i], FxPreset.DEFAULT_EQ_FREQS[i]);
                pairs[i][1] = FxPreset.clamp(eq[i], -12f, 12f);
            }
            Arrays.sort(pairs, Comparator.comparingDouble(a -> a[0]));

            float prevCutoff = FxPreset.MIN_EQ_FREQ;
            for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
                float cutoff;
                if (i == FxPreset.EQ_BAND_COUNT - 1) {
                    cutoff = 20000f;
                } else {
                    float f0 = pairs[i][0];
                    float f1 = Math.max(f0 + 1f, pairs[i + 1][0]);
                    float maxAllowed = 19950f - (FxPreset.EQ_BAND_COUNT - 2 - i) * 5f;
                    cutoff = (float) Math.sqrt(f0 * f1); // geometric midpoint
                    cutoff = Math.max(prevCutoff + 5f, Math.min(maxAllowed, cutoff));
                }
                prevCutoff = cutoff;
                DynamicsProcessing.EqBand band = preEqBands[i];
                band.setCutoffFrequency(cutoff);
                band.setGain(pairs[i][1]);
                dp.setPreEqBandAllChannelsTo(i, band);
            }

            float bassNorm = fx[FX_BASS] / 10f;
            float clarityNorm = fx[FX_CLARITY] / 10f;
            postEqBands[0].setGain(bassNorm * 6.5f);
            postEqBands[1].setGain(clarityNorm * 3.8f);
            postEqBands[2].setGain(clarityNorm * 6.0f);
            for (int i = 0; i < 3; i++) {
                dp.setPostEqBandAllChannelsTo(i, postEqBands[i]);
            }

            float dynNorm = fx[FX_DYNAMIC] / 10f;
            for (int i = 0; i < 3; i++) {
                DynamicsProcessing.MbcBand mbc = mbcBands[i];
                mbc.setEnabled(!ecoMode && dynNorm > 0.02f);
                mbc.setThreshold(-10.0f - dynNorm * 22.0f);
                mbc.setRatio(1.2f + dynNorm * 4.2f);
                mbc.setAttackTime(Math.max(0.8f, 3.0f - dynNorm * 2.0f));
                mbc.setPostGain(dynNorm * 4.2f);
                dp.setMbcBandAllChannelsTo(i, mbc);
            }

            dp.setLimiterAllChannelsTo(limiter);
        }

        void release() {
            try {
                dp.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class SessionRack {
        final int sessionId;
        DynamicsRack dynamicsRack;
        Equalizer legacyEq;
        BassBoost bassBoost;
        Virtualizer virtualizer;
        PresetReverb reverb;
        final String backendName;

        SessionRack(int sessionId, boolean preferLightweight) {
            this.sessionId = sessionId;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    dynamicsRack = new DynamicsRack(sessionId);
                } catch (Throwable ignored) {
                    dynamicsRack = null;
                }
            }

            // Universal Android Go / API 21–27 Equalizer fallback whenever DynamicsProcessing isn't active
            if (dynamicsRack == null) {
                try {
                    legacyEq = new Equalizer(PRIORITY, sessionId);
                    legacyEq.setEnabled(true);
                } catch (Throwable ignored) {
                    legacyEq = null;
                }
            }

            try {
                bassBoost = new BassBoost(PRIORITY, sessionId);
                bassBoost.setEnabled(true);
            } catch (Throwable ignored) {
                bassBoost = null;
            }

            try {
                virtualizer = new Virtualizer(PRIORITY, sessionId);
                virtualizer.setEnabled(true);
            } catch (Throwable ignored) {
                virtualizer = null;
            }

            // Skip PresetReverb initialization entirely on low-RAM Android Go devices to save memory
            if (!preferLightweight) {
                try {
                    reverb = new PresetReverb(PRIORITY, sessionId);
                    reverb.setPreset(PresetReverb.PRESET_NONE);
                    reverb.setEnabled(false);
                } catch (Throwable ignored) {
                    reverb = null;
                }
            }

            if (dynamicsRack != null) {
                backendName = preferLightweight ? "DynamicsProcessing (Eco)" : "DynamicsProcessing";
            } else if (legacyEq != null) {
                backendName = "Legacy EQ (Android Go)";
            } else {
                backendName = "Bass/Virtualizer";
            }
        }

        void apply(boolean isPowered, boolean isAutoHeadroom, float perfMultiplier, float[] fx, float[] eq, float[] freqs) {
            if (dynamicsRack != null) {
                try {
                    dynamicsRack.apply(isPowered, isAutoHeadroom, perfMultiplier, fx, eq, freqs);
                } catch (Throwable ignored) {
                }
            } else if (legacyEq != null) {
                applyLegacyEq(isPowered, isAutoHeadroom, fx, eq, freqs);
            }

            if (bassBoost != null && bassBoost.getStrengthSupported()) {
                try {
                    bassBoost.setEnabled(isPowered && fx[FX_BASS] > 0.1f);
                    bassBoost.setStrength((short) Math.round((fx[FX_BASS] / 10f) * 850f));
                } catch (Throwable ignored) {
                }
            }

            if (virtualizer != null && virtualizer.getStrengthSupported()) {
                try {
                    virtualizer.setEnabled(isPowered && fx[FX_SURROUND] > 0.1f);
                    virtualizer.setStrength((short) Math.round((fx[FX_SURROUND] / 10f) * 1000f));
                } catch (Throwable ignored) {
                }
            }

            if (reverb != null) {
                try {
                    float amb = fx[FX_AMBIENCE];
                    if (!isPowered || perfMultiplier <= 0.5f || amb < 0.5f) {
                        reverb.setPreset(PresetReverb.PRESET_NONE);
                        reverb.setEnabled(false);
                    } else {
                        short preset;
                        if (amb < 3.0f) preset = PresetReverb.PRESET_SMALLROOM;
                        else if (amb < 5.5f) preset = PresetReverb.PRESET_MEDIUMROOM;
                        else if (amb < 8.0f) preset = PresetReverb.PRESET_MEDIUMHALL;
                        else preset = PresetReverb.PRESET_LARGEHALL;
                        reverb.setPreset(preset);
                        reverb.setEnabled(true);
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        private void applyLegacyEq(boolean isPowered, boolean isAutoHeadroom, float[] fx, float[] eq, float[] freqs) {
            try {
                legacyEq.setEnabled(isPowered);
                if (!isPowered) return;

                short bands = legacyEq.getNumberOfBands();
                short[] range = legacyEq.getBandLevelRange();
                short minMb = range[0];
                short maxMb = range[1];

                float headroomOffsetDb = 0f;
                if (isAutoHeadroom) {
                    float maxEq = 0f;
                    for (float g : eq) {
                        if (g > maxEq) maxEq = g;
                    }
                    headroomOffsetDb = -Math.min(6.0f, maxEq * 0.3f + fx[FX_BASS] * 0.15f);
                }

                float clarityBoostDb = (fx[FX_CLARITY] / 10f) * 3.0f;
                float bassShelfDb = (fx[FX_BASS] / 10f) * 2.5f;

                for (short b = 0; b < bands; b++) {
                    int centerHz = legacyEq.getCenterFreq(b) / 1000;
                    // Nearest of OpenFx's 9 EQ bands (logarithmic distance against custom center freqs)
                    int nearestIdx = 0;
                    double bestDist = Double.MAX_VALUE;
                    for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
                        float bandFreq = FxPreset.clampFreq(freqs[i], FxPreset.DEFAULT_EQ_FREQS[i]);
                        double dist = Math.abs(Math.log(Math.max(FxPreset.MIN_EQ_FREQ, centerHz) / (double) bandFreq));
                        if (dist < bestDist) {
                            bestDist = dist;
                            nearestIdx = i;
                        }
                    }

                    float targetDb = eq[nearestIdx] + headroomOffsetDb;
                    if (centerHz < 200) targetDb += bassShelfDb;
                    if (centerHz > 2500) targetDb += clarityBoostDb;

                    int millibels = Math.round(targetDb * 100f);
                    short clamped = (short) Math.max(minMb, Math.min(maxMb, millibels));
                    legacyEq.setBandLevel(b, clamped);
                }
            } catch (Throwable ignored) {
            }
        }

        void release() {
            if (dynamicsRack != null) dynamicsRack.release();
            if (legacyEq != null) try { legacyEq.release(); } catch (Throwable ignored) {}
            if (bassBoost != null) try { bassBoost.release(); } catch (Throwable ignored) {}
            if (virtualizer != null) try { virtualizer.release(); } catch (Throwable ignored) {}
            if (reverb != null) try { reverb.release(); } catch (Throwable ignored) {}
        }
    }

    public static FxSoundNativeEngine getInstance(Context context) {
        if (instance == null) {
            synchronized (FxSoundNativeEngine.class) {
                if (instance == null) {
                    instance = new FxSoundNativeEngine(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private FxSoundNativeEngine(Context context) {
        ActivityManager activityManager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        this.lowRamDevice = activityManager != null && activityManager.isLowRamDevice();
        this.perfMultiplier = this.lowRamDevice ? 0.5f : 1.0f;

        this.dspThread = new HandlerThread("OpenFx-DSP", Process.THREAD_PRIORITY_AUDIO);
        this.dspThread.start();
        this.dspHandler = new Handler(dspThread.getLooper());

        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        int sr = 48000;
        int frames = this.lowRamDevice ? 256 : 192;
        if (am != null) {
            String srProp = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE);
            String frProp = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER);
            if (srProp != null) try { sr = Integer.parseInt(srProp); } catch (NumberFormatException ignored) {}
            if (frProp != null) try { frames = Integer.parseInt(frProp); } catch (NumberFormatException ignored) {}
        }
        this.nativeSampleRateHz = sr;
        this.nativeFramesPerBuffer = frames;
        this.estimatedBufferLatencyMs = (frames * 1000f) / Math.max(1, sr);

        // Attach to global output mix (session 0) for system-wide enhancement
        attachSession(0);
    }

    public boolean isLowRamDevice() {
        return lowRamDevice;
    }

    public String getBackendLabel() {
        return activeBackend;
    }

    public void attachSession(int sessionId) {
        final float[] fxSnap = effects.clone();
        final float[] eqSnap = eqGains.clone();
        final float[] fqSnap = eqFreqs.clone();
        dspHandler.post(() -> {
            if (sessions.containsKey(sessionId)) return;
            SessionRack rack = new SessionRack(sessionId, lowRamDevice);
            sessions.put(sessionId, rack);
            if (sessionId == 0) {
                activeBackend = rack.backendName;
            }
            rack.apply(powered, autoHeadroom, perfMultiplier, fxSnap, eqSnap, fqSnap);
        });
    }

    public void detachSession(int sessionId) {
        if (sessionId == 0) return;
        dspHandler.post(() -> {
            SessionRack removed = sessions.remove(sessionId);
            if (removed != null) {
                removed.release();
            }
        });
    }

    public void setPowered(boolean on) {
        this.powered = on;
        dispatchApply();
    }

    public boolean isPowered() {
        return powered;
    }

    public void setAutoHeadroom(boolean enabled) {
        this.autoHeadroom = enabled;
        dispatchApply();
    }

    public void setPerformanceMultiplier(float multiplier) {
        this.perfMultiplier = FxPreset.clamp(multiplier, 0.5f, 4.0f);
        dispatchApply();
    }

    public float getPerformanceMultiplier() {
        return perfMultiplier;
    }

    public void setEffect(int index, float value) {
        if (index < 0 || index >= effects.length) return;
        effects[index] = FxPreset.clamp(value, 0f, 10f);
        dispatchApply();
    }

    public void setEqGain(int index, float db) {
        if (index < 0 || index >= eqGains.length) return;
        eqGains[index] = FxPreset.clamp(db, -12f, 12f);
        dispatchApply();
    }

    public void setEqFreq(int index, float hz) {
        if (index < 0 || index >= eqFreqs.length) return;
        eqFreqs[index] = FxPreset.clampFreq(hz, FxPreset.DEFAULT_EQ_FREQS[index]);
        dispatchApply();
    }

    public void applyPreset(FxPreset preset) {
        if (preset == null) return;
        effects[FX_CLARITY] = FxPreset.clamp(preset.clarity, 0f, 10f);
        effects[FX_AMBIENCE] = FxPreset.clamp(preset.ambience, 0f, 10f);
        effects[FX_SURROUND] = FxPreset.clamp(preset.surround, 0f, 10f);
        effects[FX_DYNAMIC] = FxPreset.clamp(preset.dynamicBoost, 0f, 10f);
        effects[FX_BASS] = FxPreset.clamp(preset.bassBoost, 0f, 10f);
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            eqGains[i] = FxPreset.clamp(preset.eqGains[i], -12f, 12f);
            eqFreqs[i] = FxPreset.clampFreq(preset.eqFreqs[i], FxPreset.DEFAULT_EQ_FREQS[i]);
        }
        dispatchApply();
    }

    public float[] getEffectsSnapshot() {
        return effects.clone();
    }

    public float[] getEqGainsSnapshot() {
        return eqGains.clone();
    }

    public float[] getEqFreqsSnapshot() {
        return eqFreqs.clone();
    }

    public int getNativeSampleRateHz() {
        return nativeSampleRateHz;
    }

    public int getNativeFramesPerBuffer() {
        return nativeFramesPerBuffer;
    }

    public float getEstimatedBufferLatencyMs() {
        return estimatedBufferLatencyMs;
    }

    public int getActiveSessionCount() {
        return sessions.size();
    }

    private void dispatchApply() {
        final boolean isOn = powered;
        final boolean isAuto = autoHeadroom;
        final float perf = perfMultiplier;
        final float[] fxSnap = effects.clone();
        final float[] eqSnap = eqGains.clone();
        final float[] fqSnap = eqFreqs.clone();
        dspHandler.post(() -> {
            for (SessionRack rack : sessions.values()) {
                rack.apply(isOn, isAuto, perf, fxSnap, eqSnap, fqSnap);
            }
        });
    }

    public void releaseAll() {
        dspHandler.post(() -> {
            for (SessionRack rack : sessions.values()) {
                rack.release();
            }
            sessions.clear();
            dspThread.quitSafely();
        });
    }
}

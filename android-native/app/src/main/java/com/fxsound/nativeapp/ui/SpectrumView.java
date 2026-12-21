package com.fxsound.nativeapp.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.media.audiofx.Visualizer;
import android.util.AttributeSet;
import android.view.View;

import com.fxsound.nativeapp.data.FxPreset;

/**
 * Hardware-accelerated FxSound Spectrum Analyzer & Live Composite EQ Curve View.
 * Attaches to Android's Visualizer API on session 0 when RECORD_AUDIO is granted,
 * and smoothly decays peak bars at display refresh rate with zero allocations per frame.
 */
public final class SpectrumView extends View {
    private static final int BAR_COUNT = 36;
    private static final float LOG_MIN = (float) Math.log10(45.0);
    private static final float LOG_MAX = (float) Math.log10(20000.0);

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baseBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint peakPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path curvePath = new Path();
    private final RectF barRect = new RectF();

    private final float[] levels = new float[BAR_COUNT];
    private final float[] peaks = new float[BAR_COUNT];
    private final float[] eqGains = new float[FxPreset.EQ_BAND_COUNT];
    private final float[] eqFreqs = FxPreset.DEFAULT_EQ_FREQS.clone();
    private float bassBoost = 4f;
    private float clarity = 5f;
    private boolean powered = true;

    private Visualizer visualizer;
    private boolean ecoDisabled = false;
    private boolean lightCapture = true;
    private final float density;

    public void setPerformanceMultiplier(float multiplier) {
        this.ecoDisabled = multiplier <= 0.5f;
        this.lightCapture = multiplier <= 1.0f;
        if (ecoDisabled) {
            stopVisualizer();
            for (int i = 0; i < BAR_COUNT; i++) {
                levels[i] = 0f;
                peaks[i] = 0f;
            }
            postInvalidateOnAnimation();
        }
    }

    public SpectrumView(Context context) {
        this(context, null);
    }

    public SpectrumView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;

        setBackgroundColor(0xFF121317);

        gridPaint.setColor(0x12FFFFFF);
        gridPaint.setStrokeWidth(1f * density);

        baseBarPaint.setColor(0x0AFFFFFF);
        barPaint.setColor(0xB8E63946);
        peakPaint.setColor(0x88F8FAFC);

        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeWidth(2.2f * density);
        curvePaint.setStrokeJoin(Paint.Join.ROUND);
        curvePaint.setColor(0xFFE63946);

        nodeFillPaint.setColor(0xFF121317);
        nodeStrokePaint.setStyle(Paint.Style.STROKE);
        nodeStrokePaint.setStrokeWidth(1.5f * density);
        nodeStrokePaint.setColor(0xFFF3F4F6);
    }

    public void updateCurve(boolean powered, float[] gains, float bass, float clarity) {
        updateCurve(powered, gains, FxPreset.DEFAULT_EQ_FREQS, bass, clarity);
    }

    public void updateCurve(boolean powered, float[] gains, float[] freqs, float bass, float clarity) {
        this.powered = powered;
        if (gains != null) {
            for (int i = 0; i < Math.min(FxPreset.EQ_BAND_COUNT, gains.length); i++) {
                this.eqGains[i] = FxPreset.clamp(gains[i], -12f, 12f);
            }
        }
        if (freqs != null) {
            for (int i = 0; i < Math.min(FxPreset.EQ_BAND_COUNT, freqs.length); i++) {
                this.eqFreqs[i] = FxPreset.clampFreq(freqs[i], FxPreset.DEFAULT_EQ_FREQS[i]);
            }
        }
        this.bassBoost = FxPreset.clamp(bass, 0f, 10f);
        this.clarity = FxPreset.clamp(clarity, 0f, 10f);
        barPaint.setColor(powered ? 0xB8E63946 : 0x58828896);
        curvePaint.setColor(powered ? 0xFFE63946 : 0xFF58647A);
        nodeStrokePaint.setColor(powered ? 0xFFF3F4F6 : 0xFF647086);
        postInvalidateOnAnimation();
    }

    public void startVisualizer() {
        stopVisualizer();
        if (ecoDisabled) return;
        try {
            int[] range = Visualizer.getCaptureSizeRange();
            int captureSize = lightCapture ? Math.max(range[0], Math.min(256, range[1])) : range[1];
            visualizer = new Visualizer(0);
            visualizer.setCaptureSize(captureSize);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer v, byte[] waveform, int samplingRate) {
                }

                @Override
                public void onFftDataCapture(Visualizer v, byte[] fft, int samplingRate) {
                    if (fft == null || fft.length < 4) return;
                    int bins = fft.length / 2;
                    for (int i = 0; i < BAR_COUNT; i++) {
                        int start = Math.max(1, (int) Math.pow(bins, (float) i / BAR_COUNT));
                        int end = Math.min(bins - 1, Math.max(start, (int) Math.pow(bins, (float) (i + 1) / BAR_COUNT)));
                        float sum = 0f;
                        int count = 0;
                        for (int k = start; k <= end; k++) {
                            int re = fft[2 * k];
                            int im = fft[2 * k + 1];
                            float mag = (float) Math.hypot(re, im) / 128f;
                            sum += mag;
                            count++;
                        }
                        float val = count > 0 ? Math.min(1f, (sum / count) * 1.65f) : 0f;
                        levels[i] = Math.max(val, levels[i] * 0.72f);
                        peaks[i] = Math.max(levels[i], Math.max(0f, peaks[i] - 0.018f));
                    }
                    postInvalidateOnAnimation();
                }
            }, Visualizer.getMaxCaptureRate() / 2, false, true);
            visualizer.setEnabled(true);
        } catch (Throwable ignored) {
            visualizer = null;
        }
    }

    public void stopVisualizer() {
        if (visualizer != null) {
            try {
                visualizer.setEnabled(false);
                visualizer.release();
            } catch (Throwable ignored) {
            }
            visualizer = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopVisualizer();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float padX = 12f * density;
        float padTop = 14f * density;
        float padBottom = 14f * density;
        float plotW = Math.max(10f, w - padX * 2f);
        float plotH = Math.max(10f, h - padTop - padBottom);
        float midY = padTop + plotH * 0.5f;

        // Horizontal 0 dB center line
        canvas.drawLine(padX, midY, padX + plotW, midY, gridPaint);

        // Rounded red spectrum bars
        float gap = 3f * density;
        float barW = Math.max(2f, (plotW - gap * (BAR_COUNT - 1)) / BAR_COUNT);
        float radius = Math.min(barW * 0.5f, 3f * density);
        for (int i = 0; i < BAR_COUNT; i++) {
            float x = padX + i * (barW + gap);
            // Resting baseline bar
            canvas.drawRect(x, padTop + plotH - 3f * density, x + barW, padTop + plotH, baseBarPaint);

            float bh = levels[i] * plotH * 0.9f;
            if (bh > 2f) {
                barRect.set(x, padTop + plotH - bh, x + barW, padTop + plotH);
                canvas.drawRoundRect(barRect, radius, radius, barPaint);
            }
            if (!ecoDisabled) {
                float ph = peaks[i] * plotH * 0.9f;
                if (ph > 4f) {
                    canvas.drawRect(x, padTop + plotH - ph - 2f * density, x + barW, padTop + plotH - ph, peakPaint);
                }
            }
        }

        // Composite EQ + Tone curve
        curvePath.reset();
        int samples = ecoDisabled ? 48 : 96;
        for (int i = 0; i < samples; i++) {
            float t = (float) i / (samples - 1);
            float freq = (float) Math.pow(10, LOG_MIN + t * (LOG_MAX - LOG_MIN));
            float db = 0f;
            if (powered) {
                for (int b = 0; b < FxPreset.EQ_BAND_COUNT; b++) {
                    float bandFreq = Math.max(FxPreset.MIN_EQ_FREQ, eqFreqs[b]);
                    float oct = (float) (Math.log(freq / bandFreq) / Math.log(2.0));
                    db += eqGains[b] * (float) Math.exp(-(oct * oct) / 0.42);
                }
                if (freq < 180f) {
                    db += (bassBoost / 10f) * 6.5f * Math.min(1f, (180f - freq) / 140f);
                }
                if (freq > 2400f) {
                    db += (clarity / 10f) * 5.0f * Math.min(1f, (float) (Math.log(freq / 2400f) / Math.log(2.0)) / 2.2f);
                }
            }
            db = Math.max(-16f, Math.min(16f, db));
            float x = padX + t * plotW;
            float y = midY - (db / 16f) * (plotH * 0.48f);
            if (i == 0) curvePath.moveTo(x, y);
            else curvePath.lineTo(x, y);
        }
        canvas.drawPath(curvePath, curvePaint);

        // EQ node markers
        for (int b = 0; b < FxPreset.EQ_BAND_COUNT; b++) {
            float bandFreq = Math.max(FxPreset.MIN_EQ_FREQ, eqFreqs[b]);
            float logPos = ((float) Math.log10(bandFreq) - LOG_MIN) / (LOG_MAX - LOG_MIN);
            float x = padX + Math.max(0f, Math.min(1f, logPos)) * plotW;
            float g = powered ? eqGains[b] : 0f;
            float y = midY - (g / 16f) * (plotH * 0.48f);
            canvas.drawCircle(x, y, 3.2f * density, nodeFillPaint);
            canvas.drawCircle(x, y, 3.2f * density, nodeStrokePaint);
        }
    }
}

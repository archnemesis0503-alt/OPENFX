package com.fxsound.nativeapp.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * Hardware-accelerated vertical fader matching the original FxSound desktop UI.
 * Supports both 0..10 Effects mode (bottom-up fill) and -12..+12 dB EQ mode (center-zero fill)
 * with zero per-frame allocations and double-tap reset.
 */
public final class VerticalFaderView extends View {
    public interface OnValueChangeListener {
        void onValueChanged(float value, boolean fromUser);
    }

    public interface OnLabelClickListener {
        void onLabelClicked();
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valueTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();

    private final GestureDetector gestureDetector;

    private float minVal = 0f;
    private float maxVal = 10f;
    private float value = 0f;
    private float defaultValue = 0f;
    private float step = 0.5f;
    private boolean bipolar = false;
    private boolean powered = true;
    private String label = "";
    private OnValueChangeListener listener;
    private OnLabelClickListener labelClickListener;
    private boolean touchingLabel = false;

    private final float density;

    public VerticalFaderView(Context context) {
        this(context, null);
    }

    public VerticalFaderView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;

        trackPaint.setColor(0xFF262830);
        fillPaint.setColor(0xFFE63946);
        thumbPaint.setColor(0xFFF3F4F6);
        thumbStrokePaint.setStyle(Paint.Style.STROKE);
        thumbStrokePaint.setStrokeWidth(2f * density);
        thumbStrokePaint.setColor(0xFFE63946);

        tickPaint.setColor(0xFF3A3D49);
        tickPaint.setStrokeWidth(1f * density);

        valueTextPaint.setColor(0xFFE8EDF5);
        valueTextPaint.setTextAlign(Paint.Align.CENTER);
        valueTextPaint.setTextSize(10.5f * density);
        valueTextPaint.setTypeface(android.graphics.Typeface.MONOSPACE);

        labelTextPaint.setColor(0xFFB4BAC6);
        labelTextPaint.setTextAlign(Paint.Align.CENTER);
        labelTextPaint.setTextSize(10.5f * density);

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                setValue(defaultValue, true);
                return true;
            }
        });
    }

    public void configure(String label, float min, float max, float step, float defVal, boolean bipolar) {
        this.label = label;
        this.minVal = min;
        this.maxVal = max;
        this.step = step;
        this.defaultValue = defVal;
        this.bipolar = bipolar;
        invalidate();
    }

    public void setListener(OnValueChangeListener listener) {
        this.listener = listener;
    }

    public void setLabel(String newLabel) {
        this.label = (newLabel != null) ? newLabel : "";
        invalidate();
    }

    public void setOnLabelClickListener(OnLabelClickListener l) {
        this.labelClickListener = l;
        labelTextPaint.setUnderlineText(l != null);
        invalidate();
    }

    public void setPowered(boolean powered) {
        this.powered = powered;
        fillPaint.setColor(powered ? 0xFFE63946 : 0xFF555A66);
        thumbPaint.setColor(powered ? 0xFFF3F4F6 : 0xFF8A909E);
        thumbStrokePaint.setColor(powered ? 0xFFE63946 : 0xFF3C404A);
        valueTextPaint.setColor(powered ? 0xFFE8EDF5 : 0xFF6E7482);
        labelTextPaint.setColor(powered ? 0xFFC4C9D4 : 0xFF6E7482);
        invalidate();
    }

    public void setValue(float newValue, boolean notify) {
        if (Float.isNaN(newValue) || Float.isInfinite(newValue)) return;
        float clamped = Math.max(minVal, Math.min(maxVal, newValue));
        if (step > 0f) {
            clamped = Math.round(clamped / step) * step;
        }
        if (bipolar && Math.abs(clamped) < 0.26f) {
            clamped = 0f;
        }
        if (Math.abs(clamped - this.value) > 0.001f) {
            this.value = clamped;
            if (notify && listener != null) {
                listener.onValueChanged(this.value, true);
            }
            invalidate();
        }
    }

    public float getValue() {
        return value;
    }

    private float getTrackTop() {
        return 26f * density;
    }

    private float getTrackBottom() {
        return Math.max(getTrackTop() + 40f * density, getHeight() - 32f * density);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float cx = w * 0.5f;
        float top = getTrackTop();
        float bottom = getTrackBottom();
        float h = bottom - top;
        float halfTrack = (bipolar ? 2.5f : 3f) * density;

        // Top numeric readout
        String numStr;
        if (bipolar) {
            if (value > 0f) numStr = (value % 1f == 0f) ? String.format(Locale.US, "+%.0f", value) : String.format(Locale.US, "+%.1f", value);
            else numStr = (value % 1f == 0f) ? String.format(Locale.US, "%.0f", value) : String.format(Locale.US, "%.1f", value);
        } else {
            numStr = (value % 1f == 0f) ? String.format(Locale.US, "%.0f", value) : String.format(Locale.US, "%.1f", value);
        }
        canvas.drawText(numStr, cx, 15f * density, valueTextPaint);

        // Center 0 dB line for bipolar EQ faders
        if (bipolar) {
            float midY = top + h * 0.5f;
            canvas.drawLine(cx - 10f * density, midY, cx + 10f * density, midY, tickPaint);
        }

        // Matte track groove
        trackRect.set(cx - halfTrack, top, cx + halfTrack, bottom);
        canvas.drawRoundRect(trackRect, halfTrack, halfTrack, trackPaint);

        // Active fill
        float norm = (value - minVal) / Math.max(0.001f, maxVal - minVal);
        float thumbY = bottom - norm * h;
        if (bipolar) {
            float midY = top + h * 0.5f;
            fillRect.set(cx - halfTrack, Math.min(midY, thumbY), cx + halfTrack, Math.max(midY, thumbY));
        } else {
            fillRect.set(cx - halfTrack, thumbY, cx + halfTrack, bottom);
        }
        canvas.drawRoundRect(fillRect, halfTrack, halfTrack, fillPaint);

        // Signature circular knob thumb
        float r = (bipolar ? 7f : 8f) * density;
        canvas.drawCircle(cx, thumbY, r, thumbPaint);
        canvas.drawCircle(cx, thumbY, r, thumbStrokePaint);

        // Label below track
        canvas.drawText(label, cx, getHeight() - 10f * density, labelTextPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float labelTop = getTrackBottom() + 1f * density;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (labelClickListener != null && event.getY() >= labelTop) {
                    touchingLabel = true;
                    return true;
                }
                touchingLabel = false;
                gestureDetector.onTouchEvent(event);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                updateFromY(event.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (touchingLabel) return true;
                gestureDetector.onTouchEvent(event);
                updateFromY(event.getY());
                return true;
            case MotionEvent.ACTION_UP:
                if (touchingLabel) {
                    touchingLabel = false;
                    if (labelClickListener != null && event.getY() >= labelTop - 8f * density) {
                        labelClickListener.onLabelClicked();
                    }
                    performClick();
                    return true;
                }
                gestureDetector.onTouchEvent(event);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                touchingLabel = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void updateFromY(float y) {
        float top = getTrackTop();
        float bottom = getTrackBottom();
        float norm = 1f - Math.max(0f, Math.min(1f, (y - top) / Math.max(1f, bottom - top)));
        float val = minVal + norm * (maxVal - minVal);
        setValue(val, true);
    }
}

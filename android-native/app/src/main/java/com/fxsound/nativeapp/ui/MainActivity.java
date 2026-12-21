package com.fxsound.nativeapp.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.fxsound.nativeapp.R;
import com.fxsound.nativeapp.data.FxPreset;
import com.fxsound.nativeapp.data.PresetRepository;
import com.fxsound.nativeapp.dsp.FxSoundNativeEngine;
import com.fxsound.nativeapp.service.FxSoundService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Native Java FxSound MainActivity styled after the original FxSound desktop app.
 * Uses pure hardware-accelerated Android SDK Views with zero WebView overhead.
 */
public final class MainActivity extends AppCompatActivity {
    private static final int REQ_AUDIO_PERM = 2001;

    private static final String[] EFFECT_LABELS = {
            "Clarity", "Ambience", "Surround", "Dyn Boost", "Bass"
    };

    private FxSoundNativeEngine engine;
    private PresetRepository repo;

    private ImageButton powerButton;
    private Spinner presetSpinner;
    private TextView statusLabel;
    private TextView hardwareInfo;
    private SpectrumView spectrumView;
    private LinearLayout effectsContainer;
    private LinearLayout eqContainer;
    private Button tabEffects;
    private Button tabEq;
    private Button autoGainBtn;
    private Button perfBtn;
    private Button resetBtn;

    private final VerticalFaderView[] effectFaders = new VerticalFaderView[5];
    private final VerticalFaderView[] eqFaders = new VerticalFaderView[FxPreset.EQ_BAND_COUNT];

    private static final float[] PERF_STEPS = { 0.5f, 1.0f, 2.0f, 4.0f };
    private int perfIndex = 1; // Default 1x Light (auto-switches to 0.5x Eco on Android Go)

    private boolean powered = true;
    private boolean autoHeadroom = true;
    private String activePresetId = "general";
    private boolean suppressSpinnerCallback = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        repo = new PresetRepository(this);
        engine = FxSoundNativeEngine.getInstance(this);

        bindViews();
        restoreStateAndBuildFaders();
        setupPresetSpinner();
        setupControls();
        startDspService();
        requestOptionalPermissionsAndStartVisualizer();
    }

    private void bindViews() {
        powerButton = findViewById(R.id.btn_power);
        presetSpinner = findViewById(R.id.spinner_preset);
        statusLabel = findViewById(R.id.text_status);
        hardwareInfo = findViewById(R.id.text_hardware_info);
        spectrumView = findViewById(R.id.spectrum_view);
        effectsContainer = findViewById(R.id.container_effects);
        eqContainer = findViewById(R.id.container_eq);
        tabEffects = findViewById(R.id.tab_effects);
        tabEq = findViewById(R.id.tab_eq);
        autoGainBtn = findViewById(R.id.btn_auto_gain);
        perfBtn = findViewById(R.id.btn_perf);
        resetBtn = findViewById(R.id.btn_reset);
    }

    private void restoreStateAndBuildFaders() {
        powered = repo.loadPowered();
        autoHeadroom = repo.loadAutoHeadroom();
        activePresetId = repo.loadActivePresetId();
        FxPreset saved = repo.loadCurrentState();

        engine.applyPreset(saved);
        engine.setAutoHeadroom(autoHeadroom);
        engine.setPowered(powered);

        float[] savedFx = engine.getEffectsSnapshot();
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            VerticalFaderView fader = new VerticalFaderView(this);
            fader.configure(EFFECT_LABELS[i], 0f, 10f, 0.5f, 0f, false);
            fader.setValue(savedFx[i], false);
            fader.setPowered(powered);
            fader.setListener((val, fromUser) -> {
                if (!fromUser) return;
                engine.setEffect(idx, val);
                persistAndRefreshVisualizer();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
            );
            effectsContainer.addView(fader, lp);
            effectFaders[i] = fader;
        }

        float[] savedEq = engine.getEqGainsSnapshot();
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            final int idx = i;
            VerticalFaderView fader = new VerticalFaderView(this);
            fader.configure(FxPreset.DEFAULT_EQ_LABELS[i], -12f, 12f, 0.5f, 0f, true);
            fader.setValue(savedEq[i], false);
            fader.setPowered(powered);
            fader.setListener((val, fromUser) -> {
                if (!fromUser) return;
                engine.setEqGain(idx, val);
                persistAndRefreshVisualizer();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
            );
            eqContainer.addView(fader, lp);
            eqFaders[i] = fader;
        }

        float initialPerf = repo.hasSavedPerfMultiplier()
                ? repo.loadPerfMultiplier(engine.isLowRamDevice() ? 0.5f : 1.0f)
                : (engine.isLowRamDevice() ? 0.5f : 1.0f);
        perfIndex = 1;
        for (int i = 0; i < PERF_STEPS.length; i++) {
            if (Math.abs(PERF_STEPS[i] - initialPerf) < 0.1f) {
                perfIndex = i;
                break;
            }
        }

        hardwareInfo.setText(String.format(
                Locale.US,
                "%.1f kHz · %d frames · %.1f ms · %s",
                engine.getNativeSampleRateHz() / 1000f,
                engine.getNativeFramesPerBuffer(),
                engine.getEstimatedBufferLatencyMs(),
                engine.isLowRamDevice() ? "Android Go Eco" : (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? "DynamicsProcessing" : "Legacy EQ")
        ));

        applyPerformanceMultiplier(PERF_STEPS[perfIndex]);
        updatePowerUi();
        updateAutoGainUi();
        refreshVisualizerCurve();
    }

    private void setupPresetSpinner() {
        List<String> names = new ArrayList<>();
        for (FxPreset p : PresetRepository.BUILT_IN_PRESETS) {
            names.add(p.name);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this,
                R.layout.item_preset_spinner,
                names
        );
        adapter.setDropDownViewResource(R.layout.item_preset_dropdown);
        presetSpinner.setAdapter(adapter);
        suppressSpinnerCallback = true;
        presetSpinner.setSelection(repo.indexOfId(activePresetId), false);
        suppressSpinnerCallback = false;

        presetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (suppressSpinnerCallback) return;
                FxPreset preset = PresetRepository.BUILT_IN_PRESETS.get(pos);
                activePresetId = preset.id;
                engine.applyPreset(preset);
                syncFadersFromEngine();
                persistAndRefreshVisualizer();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void setupControls() {
        powerButton.setOnClickListener(v -> {
            powered = !powered;
            engine.setPowered(powered);
            for (VerticalFaderView f : effectFaders) f.setPowered(powered);
            for (VerticalFaderView f : eqFaders) f.setPowered(powered);
            updatePowerUi();
            persistAndRefreshVisualizer();
        });

        // Phone tabs swap between 5 vertical Effects and 9 vertical EQ faders
        if (tabEffects != null && tabEq != null) {
            tabEffects.setOnClickListener(v -> showPanel(true));
            tabEq.setOnClickListener(v -> showPanel(false));
            showPanel(true);
        }

        autoGainBtn.setOnClickListener(v -> {
            autoHeadroom = !autoHeadroom;
            engine.setAutoHeadroom(autoHeadroom);
            updateAutoGainUi();
            persistAndRefreshVisualizer();
        });

        perfBtn.setOnClickListener(v -> {
            perfIndex = (perfIndex + 1) % PERF_STEPS.length;
            repo.savePerfMultiplier(PERF_STEPS[perfIndex]);
            applyPerformanceMultiplier(PERF_STEPS[perfIndex]);
        });

        resetBtn.setOnClickListener(v -> {
            FxPreset flat = repo.findById("flat");
            activePresetId = flat.id;
            engine.applyPreset(flat);
            suppressSpinnerCallback = true;
            presetSpinner.setSelection(repo.indexOfId(flat.id), false);
            suppressSpinnerCallback = false;
            syncFadersFromEngine();
            persistAndRefreshVisualizer();
        });
    }

    private void applyPerformanceMultiplier(float mult) {
        engine.setPerformanceMultiplier(mult);
        spectrumView.setPerformanceMultiplier(mult);
        String label = mult == 0.5f ? "0.5× Eco"
                : mult == 1.0f ? "1× Light"
                : mult == 2.0f ? "2× Std"
                : "4× Max";
        perfBtn.setText("Perf: " + label);
        perfBtn.setTextColor(mult <= 0.5f ? 0xFFF5B4BA : 0xFFF3F4F6);
        refreshVisualizerCurve();
    }

    private void showPanel(boolean showEffects) {
        effectsContainer.setVisibility(showEffects ? View.VISIBLE : View.GONE);
        eqContainer.setVisibility(showEffects ? View.GONE : View.VISIBLE);
        tabEffects.setTextColor(showEffects ? 0xFFE63946 : 0xFF8E95A4);
        tabEq.setTextColor(showEffects ? 0xFF8E95A4 : 0xFFE63946);
    }

    private void syncFadersFromEngine() {
        float[] fx = engine.getEffectsSnapshot();
        float[] eq = engine.getEqGainsSnapshot();
        for (int i = 0; i < 5; i++) effectFaders[i].setValue(fx[i], false);
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) eqFaders[i].setValue(eq[i], false);
    }

    private void updatePowerUi() {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(powered ? 0xFFE63946 : 0xFF22242C);
        bg.setStroke(
                Math.round(getResources().getDisplayMetrics().density * 1.5f),
                powered ? 0xFFF05A66 : 0xFF343742
        );
        powerButton.setBackground(bg);
        statusLabel.setText(powered ? "Enhanced" : "Bypassed");
        statusLabel.setTextColor(powered ? 0xFFE63946 : 0xFF8E95A4);
    }

    private void updateAutoGainUi() {
        autoGainBtn.setText(autoHeadroom ? "Auto Gain: On" : "Auto Gain: Off");
        autoGainBtn.setTextColor(autoHeadroom ? 0xFFF5B4BA : 0xFF8E95A4);
    }

    private void persistAndRefreshVisualizer() {
        repo.saveState(
                powered,
                autoHeadroom,
                activePresetId,
                engine.getEffectsSnapshot(),
                engine.getEqGainsSnapshot()
        );
        refreshVisualizerCurve();
    }

    private void refreshVisualizerCurve() {
        float[] fx = engine.getEffectsSnapshot();
        spectrumView.updateCurve(
                powered,
                engine.getEqGainsSnapshot(),
                fx[FxSoundNativeEngine.FX_BASS],
                fx[FxSoundNativeEngine.FX_CLARITY]
        );
    }

    private void startDspService() {
        Intent svc = new Intent(this, FxSoundService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    private void requestOptionalPermissionsAndStartVisualizer() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            spectrumView.startVisualizer();
        } else {
            List<String> reqs = new ArrayList<>();
            reqs.add(Manifest.permission.RECORD_AUDIO);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                reqs.add(Manifest.permission.POST_NOTIFICATIONS);
            }
            requestPermissions(reqs.toArray(new String[0]), REQ_AUDIO_PERM);
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            @NonNull String[] permissions,
            @NonNull int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO_PERM
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            spectrumView.startVisualizer();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            spectrumView.startVisualizer();
        }
    }

    @Override
    protected void onPause() {
        spectrumView.stopVisualizer();
        super.onPause();
    }
}

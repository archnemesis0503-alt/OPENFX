package com.fxsound.nativeapp.ui;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.fxsound.nativeapp.R;
import com.fxsound.nativeapp.data.FacPresetParser;
import com.fxsound.nativeapp.data.FxPreset;
import com.fxsound.nativeapp.data.PresetRepository;
import com.fxsound.nativeapp.dsp.FxSoundNativeEngine;
import com.fxsound.nativeapp.service.FxSoundService;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Native Java OpenFx v1.0 MainActivity by Defunct Studios.
 * Supports .fac / XML / JSON preset upload (zero storage permission via SAF),
 * creating/overwriting/deleting custom presets, and per-band adjustable EQ
 * center frequencies (60 Hz – 18 kHz).
 */
public final class MainActivity extends AppCompatActivity {
    private static final int REQ_AUDIO_PERM = 2001;
    private static final int REQ_PICK_PRESET = 2002;
    private static final double MIN_LOG_HZ = Math.log10(FxPreset.MIN_EQ_FREQ);
    private static final double MAX_LOG_HZ = Math.log10(FxPreset.MAX_EQ_FREQ);

    private static final String[] EFFECT_LABELS = {
            "Clarity", "Ambience", "Surround", "Dyn Boost", "Bass"
    };

    private FxSoundNativeEngine engine;
    private PresetRepository repo;
    private List<FxPreset> presetList = new ArrayList<>();
    private ArrayAdapter<String> spinnerAdapter;

    private ImageButton powerButton;
    private Spinner presetSpinner;
    private TextView statusLabel;
    private TextView hardwareInfo;
    private SpectrumView spectrumView;
    private LinearLayout effectsContainer;
    private LinearLayout eqContainer;
    private Button tabEffects;
    private Button tabEq;
    private Button importFacBtn;
    private Button savePresetBtn;
    private Button autoGainBtn;
    private Button perfBtn;
    private Button resetBtn;

    private final VerticalFaderView[] effectFaders = new VerticalFaderView[5];
    private final VerticalFaderView[] eqFaders = new VerticalFaderView[FxPreset.EQ_BAND_COUNT];

    private static final float[] PERF_STEPS = { 0.5f, 1.0f, 2.0f, 4.0f };
    private int perfIndex = 1;

    private boolean powered = true;
    private boolean autoHeadroom = true;
    private boolean isModified = false;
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
        importFacBtn = findViewById(R.id.btn_import_fac);
        savePresetBtn = findViewById(R.id.btn_save_preset);
        autoGainBtn = findViewById(R.id.btn_auto_gain);
        perfBtn = findViewById(R.id.btn_perf);
        resetBtn = findViewById(R.id.btn_reset);
    }

    private void restoreStateAndBuildFaders() {
        powered = repo.loadPowered();
        autoHeadroom = repo.loadAutoHeadroom();
        FxPreset saved = repo.loadCurrentState();
        activePresetId = saved.id;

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
                isModified = true;
                updatePowerUi();
                persistAndRefreshVisualizer();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
            );
            effectsContainer.addView(fader, lp);
            effectFaders[i] = fader;
        }

        float[] savedEq = engine.getEqGainsSnapshot();
        float[] savedFreqs = engine.getEqFreqsSnapshot();
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            final int idx = i;
            VerticalFaderView fader = new VerticalFaderView(this);
            fader.configure(FxPreset.formatFreqLabel(savedFreqs[i]), -12f, 12f, 0.5f, 0f, true);
            fader.setValue(savedEq[i], false);
            fader.setPowered(powered);
            fader.setListener((val, fromUser) -> {
                if (!fromUser) return;
                engine.setEqGain(idx, val);
                isModified = true;
                updatePowerUi();
                persistAndRefreshVisualizer();
            });
            // Tapping the frequency label lets the user adjust band Hz (60 Hz – 18 kHz)
            fader.setOnLabelClickListener(() -> showFrequencyDialog(idx));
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
        spinnerAdapter = new ArrayAdapter<>(
                this,
                R.layout.item_preset_spinner,
                new ArrayList<>()
        );
        spinnerAdapter.setDropDownViewResource(R.layout.item_preset_dropdown);
        presetSpinner.setAdapter(spinnerAdapter);
        reloadPresetSpinner(activePresetId);

        presetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (suppressSpinnerCallback || pos < 0 || pos >= presetList.size()) return;
                FxPreset preset = presetList.get(pos);
                activePresetId = preset.id;
                isModified = false;
                engine.applyPreset(preset);
                syncFadersFromEngine();
                updatePowerUi();
                persistAndRefreshVisualizer();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void reloadPresetSpinner(String selectId) {
        presetList = repo.getAllPresets();
        List<String> names = new ArrayList<>(presetList.size());
        int selIdx = 0;
        for (int i = 0; i < presetList.size(); i++) {
            FxPreset p = presetList.get(i);
            names.add(p.name);
            if (p.id.equals(selectId)) selIdx = i;
        }
        suppressSpinnerCallback = true;
        spinnerAdapter.clear();
        spinnerAdapter.addAll(names);
        spinnerAdapter.notifyDataSetChanged();
        if (!presetList.isEmpty()) {
            presetSpinner.setSelection(selIdx, false);
        }
        suppressSpinnerCallback = false;
    }

    private int indexInPresetList(String id) {
        for (int i = 0; i < presetList.size(); i++) {
            if (presetList.get(i).id.equals(id)) return i;
        }
        return 0;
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

        if (tabEffects != null && tabEq != null) {
            tabEffects.setOnClickListener(v -> showPanel(true));
            tabEq.setOnClickListener(v -> showPanel(false));
            showPanel(true);
        }

        importFacBtn.setOnClickListener(v -> openPresetFilePicker());
        savePresetBtn.setOnClickListener(v -> showSavePresetDialog());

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
            isModified = false;
            engine.applyPreset(flat);
            suppressSpinnerCallback = true;
            presetSpinner.setSelection(indexInPresetList(flat.id), false);
            suppressSpinnerCallback = false;
            syncFadersFromEngine();
            updatePowerUi();
            persistAndRefreshVisualizer();
        });
    }

    @SuppressWarnings("deprecation")
    private void openPresetFilePicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setType("*/*");
            startActivityForResult(intent, REQ_PICK_PRESET);
        } catch (Throwable e) {
            Toast.makeText(this, "No file picker found on this device.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_PRESET && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importPresetFromUri(data.getData());
        }
    }

    private void importPresetFromUri(Uri uri) {
        try {
            String raw = readTextFromUri(uri);
            String fileName = queryFileName(uri);
            String baseName = fileName.replaceAll("(?i)\\.(fac|xml|json|txt)$", "");
            FxPreset imported = FacPresetParser.parse(raw, baseName);

            FxPreset existing = repo.findCustomByName(imported.name);
            if (existing != null) {
                promptImportCollision(imported, existing);
            } else {
                commitImportedPreset(imported, false);
            }
        } catch (Throwable err) {
            String msg = err.getMessage() != null ? err.getMessage() : "Could not read preset file.";
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        }
    }

    private void promptImportCollision(final FxPreset imported, final FxPreset existing) {
        new AlertDialog.Builder(this)
                .setTitle("Preset \"" + existing.name + "\" exists")
                .setMessage("Do you want to overwrite your existing preset or save the imported file as a new preset?")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Save New", (d, w) -> commitImportedPreset(imported, false))
                .setPositiveButton("Overwrite", (d, w) -> {
                    FxPreset overwritten = new FxPreset(
                            existing.id,
                            existing.name,
                            "Custom",
                            imported.clarity, imported.ambience, imported.surround,
                            imported.dynamicBoost, imported.bassBoost,
                            imported.eqGains, imported.eqFreqs
                    );
                    commitImportedPreset(overwritten, true);
                })
                .show();
    }

    private void commitImportedPreset(FxPreset preset, boolean overwrite) {
        if (overwrite) {
            repo.updateCustomPreset(preset);
        } else {
            repo.addCustomPreset(preset);
        }
        activePresetId = preset.id;
        isModified = false;
        engine.applyPreset(preset);
        reloadPresetSpinner(preset.id);
        syncFadersFromEngine();
        updatePowerUi();
        persistAndRefreshVisualizer();
        String msg = String.format(
                Locale.US,
                "%s \"%s\" (%s–%s Hz)",
                overwrite ? "Updated" : "Imported",
                preset.name,
                FxPreset.formatFreqLabel(preset.eqFreqs[0]),
                FxPreset.formatFreqLabel(preset.eqFreqs[FxPreset.EQ_BAND_COUNT - 1])
        );
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private String readTextFromUri(Uri uri) throws Exception {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new IllegalStateException("Cannot open selected file.");
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > 512 * 1024) {
                    throw new IllegalArgumentException("File is too large for a preset (max 512 KB).");
                }
                bos.write(buf, 0, n);
            }
            byte[] bytes = bos.toByteArray();
            if (bytes.length == 0) {
                throw new IllegalArgumentException("Selected preset file is empty.");
            }
            // Handle UTF-16LE / UTF-16BE / UTF-8 BOMs from Windows FxSound exports
            if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
                return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
            }
            if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
                return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
            }
            int offset = 0;
            if (bytes.length >= 3
                    && (bytes[0] & 0xFF) == 0xEF
                    && (bytes[1] & 0xFF) == 0xBB
                    && (bytes[2] & 0xFF) == 0xBF) {
                offset = 3;
            }
            // Reject obvious binary files containing null bytes
            int scanLen = Math.min(bytes.length, 1024);
            for (int i = offset; i < scanLen; i++) {
                if (bytes[i] == 0) {
                    throw new IllegalArgumentException("This file appears to be binary, not a text/XML/JSON preset.");
                }
            }
            return new String(bytes, offset, bytes.length - offset, StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    private String queryFileName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = c.getString(idx);
                    if (name != null && !name.trim().isEmpty()) {
                        return name.trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return "Imported Preset";
    }

    private FxPreset snapshotAsPreset(String id, String name) {
        float[] fx = engine.getEffectsSnapshot();
        return new FxPreset(
                id,
                name,
                "Custom",
                fx[0], fx[1], fx[2], fx[3], fx[4],
                engine.getEqGainsSnapshot(),
                engine.getEqFreqsSnapshot()
        );
    }

    private void showSavePresetDialog() {
        final FxPreset active = repo.findById(activePresetId);
        final boolean activeIsCustom = repo.isCustomPreset(activePresetId);

        float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(20 * d), Math.round(12 * d), Math.round(20 * d), Math.round(4 * d));

        final EditText input = new EditText(this);
        input.setHint("e.g. Late Night Bass");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        if (activeIsCustom) {
            input.setText(active.name);
            input.setSelection(active.name.length());
        }
        box.addView(input);

        if (activeIsCustom) {
            final TextView hint = new TextView(this);
            hint.setTextSize(12f);
            hint.setPadding(0, Math.round(8 * d), 0, 0);
            hint.setText("Tip: Tap \"Overwrite\" to update \"" + active.name + "\", or \"Save New\" to create another preset.");
            box.addView(hint);
        } else {
            final TextView hint = new TextView(this);
            hint.setTextSize(12f);
            hint.setPadding(0, Math.round(8 * d), 0, 0);
            hint.setText("Built-in presets stay protected. Saving creates a custom preset.");
            box.addView(hint);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(activeIsCustom ? "Save or Overwrite Preset" : "Save Custom Preset")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save New", (dlg, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "Please enter a preset name.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (name.length() > 32) name = name.substring(0, 32);

                    FxPreset dup = repo.findCustomByName(name);
                    if (dup != null) {
                        confirmOverwriteOrDuplicate(dup, name);
                    } else {
                        saveNewCustomPreset(name);
                    }
                });

        if (activeIsCustom) {
            builder.setNeutralButton("Overwrite", (dlg, w) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) name = active.name;
                if (name.length() > 32) name = name.substring(0, 32);
                overwriteCustomPreset(active.id, name);
            });
        }

        final AlertDialog[] dialogHolder = new AlertDialog[1];
        if (activeIsCustom) {
            final TextView deleteLink = new TextView(this);
            deleteLink.setText("Delete \"" + active.name + "\"");
            deleteLink.setTextColor(0xFFEF4444);
            deleteLink.setTextSize(12.5f);
            deleteLink.setPadding(0, Math.round(14 * d), 0, Math.round(4 * d));
            deleteLink.setOnClickListener(v -> {
                if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                confirmDeletePreset(active);
            });
            box.addView(deleteLink);
        }

        AlertDialog dialog = builder.create();
        dialogHolder[0] = dialog;
        dialog.show();
    }

    private void confirmOverwriteOrDuplicate(final FxPreset existing, final String desiredName) {
        new AlertDialog.Builder(this)
                .setTitle("\"" + existing.name + "\" already exists")
                .setMessage("Overwrite this preset with your current EQ and effects, or create a separate preset?")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Create Copy", (d, w) -> saveNewCustomPreset(desiredName))
                .setPositiveButton("Overwrite", (d, w) -> overwriteCustomPreset(existing.id, desiredName))
                .show();
    }

    private void confirmDeletePreset(final FxPreset target) {
        new AlertDialog.Builder(this)
                .setTitle("Delete \"" + target.name + "\"?")
                .setMessage("This removes the custom preset from this device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> {
                    if (repo.deleteCustomPreset(target.id)) {
                        FxPreset fallback = repo.findById("general");
                        activePresetId = fallback.id;
                        isModified = false;
                        engine.applyPreset(fallback);
                        reloadPresetSpinner(fallback.id);
                        syncFadersFromEngine();
                        updatePowerUi();
                        persistAndRefreshVisualizer();
                        Toast.makeText(this, "Deleted \"" + target.name + "\"", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void saveNewCustomPreset(String name) {
        FxPreset custom = snapshotAsPreset(FacPresetParser.nextCustomId(), name);
        repo.addCustomPreset(custom);
        activePresetId = custom.id;
        isModified = false;
        reloadPresetSpinner(custom.id);
        updatePowerUi();
        persistAndRefreshVisualizer();
        Toast.makeText(this, "Saved \"" + custom.name + "\"", Toast.LENGTH_SHORT).show();
    }

    private void overwriteCustomPreset(String id, String name) {
        FxPreset updated = snapshotAsPreset(id, name);
        repo.updateCustomPreset(updated);
        activePresetId = updated.id;
        isModified = false;
        reloadPresetSpinner(updated.id);
        updatePowerUi();
        persistAndRefreshVisualizer();
        Toast.makeText(this, "Updated \"" + updated.name + "\"", Toast.LENGTH_SHORT).show();
    }

    private void showFrequencyDialog(final int bandIdx) {
        float[] freqs = engine.getEqFreqsSnapshot();
        final float currentHz = FxPreset.clampFreq(freqs[bandIdx], FxPreset.DEFAULT_EQ_FREQS[bandIdx]);
        final float defaultHz = FxPreset.DEFAULT_EQ_FREQS[bandIdx];
        final float[] pendingHz = { currentHz };
        final boolean[] updatingFromSlider = { false };

        float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(20 * d), Math.round(14 * d), Math.round(20 * d), Math.round(6 * d));

        final TextView readout = new TextView(this);
        readout.setTextSize(16f);
        readout.setText(String.format(Locale.US, "%d Hz  (min 60 Hz · max 18 kHz)", Math.round(currentHz)));
        box.addView(readout);

        final SeekBar slider = new SeekBar(this);
        slider.setMax(1000);
        slider.setProgress(hzToProgress(currentHz));
        box.addView(slider);

        final EditText hzInput = new EditText(this);
        hzInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        hzInput.setHint("60 – 18000 Hz");
        hzInput.setText(String.valueOf(Math.round(currentHz)));
        hzInput.setSelection(hzInput.getText().length());
        box.addView(hzInput);

        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                float hz = progressToHz(progress);
                pendingHz[0] = hz;
                updatingFromSlider[0] = true;
                readout.setText(String.format(Locale.US, "%d Hz  (min 60 Hz · max 18 kHz)", Math.round(hz)));
                String txt = String.valueOf(Math.round(hz));
                hzInput.setText(txt);
                hzInput.setSelection(txt.length());
                updatingFromSlider[0] = false;
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {}

            @Override
            public void onStopTrackingTouch(SeekBar sb) {}
        });

        new AlertDialog.Builder(this)
                .setTitle("Band " + (bandIdx + 1) + " Frequency")
                .setView(box)
                .setNeutralButton("Reset (" + FxPreset.formatFreqLabel(defaultHz) + ")", (dialog, which) -> applyBandFreq(bandIdx, defaultHz))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Apply", (dialog, which) -> {
                    float chosen = pendingHz[0];
                    if (!updatingFromSlider[0]) {
                        try {
                            String typed = hzInput.getText().toString().trim();
                            if (!typed.isEmpty()) chosen = Float.parseFloat(typed);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    float clamped = FxPreset.clampFreq(chosen, defaultHz);
                    if (chosen < FxPreset.MIN_EQ_FREQ) {
                        Toast.makeText(this, "Lowest adjustable frequency is 60 Hz.", Toast.LENGTH_SHORT).show();
                    } else if (chosen > FxPreset.MAX_EQ_FREQ) {
                        Toast.makeText(this, "Highest adjustable frequency is 18000 Hz.", Toast.LENGTH_SHORT).show();
                    }
                    applyBandFreq(bandIdx, clamped);
                })
                .show();
    }

    private void applyBandFreq(int idx, float hz) {
        float safe = FxPreset.clampFreq(hz, FxPreset.DEFAULT_EQ_FREQS[idx]);
        engine.setEqFreq(idx, safe);
        eqFaders[idx].setLabel(FxPreset.formatFreqLabel(safe));
        isModified = true;
        updatePowerUi();
        persistAndRefreshVisualizer();
    }

    private int hzToProgress(float hz) {
        double safe = Math.max(FxPreset.MIN_EQ_FREQ, Math.min(FxPreset.MAX_EQ_FREQ, hz));
        double log = Math.log10(safe);
        return (int) Math.round(((log - MIN_LOG_HZ) / (MAX_LOG_HZ - MIN_LOG_HZ)) * 1000.0);
    }

    private float progressToHz(int progress) {
        int clamped = Math.max(0, Math.min(1000, progress));
        double log = MIN_LOG_HZ + (clamped / 1000.0) * (MAX_LOG_HZ - MIN_LOG_HZ);
        return FxPreset.clampFreq((float) Math.pow(10.0, log), FxPreset.MIN_EQ_FREQ);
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
        float[] fq = engine.getEqFreqsSnapshot();
        for (int i = 0; i < 5; i++) effectFaders[i].setValue(fx[i], false);
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            eqFaders[i].setValue(eq[i], false);
            eqFaders[i].setLabel(FxPreset.formatFreqLabel(fq[i]));
        }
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
        String label = powered ? "Enhanced" : "Bypassed";
        if (isModified) label += " · Modified";
        statusLabel.setText(label);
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
                engine.getEqGainsSnapshot(),
                engine.getEqFreqsSnapshot()
        );
        refreshVisualizerCurve();
    }

    private void refreshVisualizerCurve() {
        float[] fx = engine.getEffectsSnapshot();
        spectrumView.updateCurve(
                powered,
                engine.getEqGainsSnapshot(),
                engine.getEqFreqsSnapshot(),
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

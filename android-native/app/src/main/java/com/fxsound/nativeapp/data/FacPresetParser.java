package com.fxsound.nativeapp.data;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zero-dependency parser for OpenFx v1.0 supporting:
 * 1. Official FxSound Desktop .fac plain-text format (CLASS1, Main 0..5 on 0..127 scale, CF / Boost/Cut EQ)
 * 2. XML .fac exports (<fxsound_preset>, <clarity>, <band id freq gain>) including 10-band XML
 * 3. JSON preset exports (org.json, built into Android SDK)
 * 4. key=value text snippets (with optional freq0/cf0/hz0 per-band frequencies)
 *
 * Preserves each band's individual EQ frequency, clamped to [60 Hz, 18000 Hz].
 */
public final class FacPresetParser {
    private static final AtomicInteger ID_SEQ = new AtomicInteger(0);

    private static final Pattern CLASS_HEADER = Pattern.compile("^CLASS\\d+\\s*:", Pattern.CASE_INSENSITIVE);
    private static final Pattern MAIN_PATTERN = Pattern.compile("^(-?\\d+(?:\\.\\d+)?(?:e[+-]?\\d+)?)\\s*:\\s*Main\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CF_PATTERN_A = Pattern.compile("^(-?\\d+(?:\\.\\d+)?(?:e[+-]?\\d+)?)\\s*:\\s*(?:CF|Center\\s*Freq(?:uency)?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CF_PATTERN_B = Pattern.compile("^(?:CF|Center\\s*Freq(?:uency)?)\\s*[:=]\\s*(-?\\d+(?:\\.\\d+)?(?:e[+-]?\\d+)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern GAIN_PATTERN_A = Pattern.compile("^(-?\\d+(?:\\.\\d+)?(?:e[+-]?\\d+)?)\\s*:\\s*Boost/Cut\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern GAIN_PATTERN_B = Pattern.compile("^Boost/Cut\\s*[:=]\\s*(-?\\d+(?:\\.\\d+)?(?:e[+-]?\\d+)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERSION_PATTERN = Pattern.compile("^\\d+\\s*:\\s*Version", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBERED_LINE = Pattern.compile("^-?\\d+(?:\\.\\d+)?\\s*:");
    private static final Pattern EQ_SECTION_PATTERN = Pattern.compile("Number\\s+of\\s+EQ\\s+Bands|:\\s*EQ\\s*$|:\\s*Graphic\\s+EQ", Pattern.CASE_INSENSITIVE);
    private static final Pattern EQ_FLAG_PATTERN = Pattern.compile("^(\\d+)\\s*:\\s*On/Off\\s+Flag", Pattern.CASE_INSENSITIVE);
    private static final Pattern KV_PATTERN = Pattern.compile("([a-zA-Z0-9_]+)\\s*[:=]\\s*(-?\\d+(?:\\.\\d+)?)");

    private FacPresetParser() {
    }

    public static String nextCustomId() {
        return "custom-" + System.currentTimeMillis() + "-" + ID_SEQ.incrementAndGet();
    }

    public static FxPreset parse(String rawText, String fallbackName) throws Exception {
        if (rawText == null) {
            throw new IllegalArgumentException("Preset file is empty.");
        }
        String trimmed = stripBom(rawText).trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Preset file is empty.");
        }
        String safeFallback = (fallbackName != null && !fallbackName.trim().isEmpty())
                ? fallbackName.trim()
                : "Imported Preset";

        if (trimmed.startsWith("{")) {
            return parseJson(trimmed, safeFallback);
        }
        String lower = trimmed.toLowerCase(Locale.US);
        if (lower.contains("class1") || lower.contains("main 0") || lower.contains("number of eq bands") || lower.contains("boost/cut")) {
            return parseOfficialFac(trimmed, safeFallback);
        }
        if (trimmed.contains("<") && trimmed.contains(">")) {
            return parseXml(trimmed, safeFallback);
        }
        return parseKeyValue(trimmed, safeFallback);
    }

    private static String stripBom(String s) {
        if (!s.isEmpty() && s.charAt(0) == '\uFEFF') {
            return s.substring(1);
        }
        return s;
    }

    private static FxPreset parseOfficialFac(String text, String fallbackName) {
        String[] rawLines = text.split("\\r?\\n");
        List<String> lines = new ArrayList<>();
        for (String l : rawLines) {
            String t = l.trim();
            if (!t.isEmpty()) lines.add(t);
        }

        String name = fallbackName;
        boolean hasOfficialHeader = false;
        for (int i = 0; i < lines.size() - 1; i++) {
            if (CLASS_HEADER.matcher(lines.get(i)).find()) {
                hasOfficialHeader = true;
            }
            if (VERSION_PATTERN.matcher(lines.get(i)).find()) {
                hasOfficialHeader = true;
                String candidate = lines.get(i + 1);
                if (!NUMBERED_LINE.matcher(candidate).find()) {
                    name = candidate;
                }
                break;
            }
        }

        Map<Integer, Float> mains = new HashMap<>();
        List<float[]> bands = new ArrayList<>();
        Float pendingFreq = null;
        Float pendingGain = null;
        boolean inEqSection = false;
        boolean eqDisabled = false;

        for (String line : lines) {
            Matcher mm = MAIN_PATTERN.matcher(line);
            if (mm.find()) {
                int idx = parseSafeInt(mm.group(2), -1);
                float val = parseSafeFloat(mm.group(1), Float.NaN);
                if (idx >= 0 && !Float.isNaN(val) && !Float.isInfinite(val)) {
                    mains.put(idx, val);
                }
                continue;
            }

            if (EQ_SECTION_PATTERN.matcher(line).find()) {
                inEqSection = true;
                continue;
            }

            // Only read On/Off Flag inside the EQ section before the first band
            // (official .fac files have separate On/Off Flags for Clarity, Ambience, etc.)
            if (inEqSection && bands.isEmpty()) {
                Matcher ef = EQ_FLAG_PATTERN.matcher(line);
                if (ef.find()) {
                    eqDisabled = parseSafeInt(ef.group(1), 1) == 0;
                    continue;
                }
            }

            Float cfVal = matchFloat(CF_PATTERN_A, CF_PATTERN_B, line);
            if (cfVal != null) {
                inEqSection = true;
                if (pendingFreq != null) {
                    bands.add(new float[]{pendingFreq, pendingGain != null ? pendingGain : 0f});
                    pendingGain = null;
                }
                pendingFreq = cfVal;
                if (pendingGain != null) {
                    bands.add(new float[]{pendingFreq, pendingGain});
                    pendingFreq = null;
                    pendingGain = null;
                }
                continue;
            }

            Float gmVal = matchFloat(GAIN_PATTERN_A, GAIN_PATTERN_B, line);
            if (gmVal != null) {
                inEqSection = true;
                if (pendingFreq != null) {
                    bands.add(new float[]{pendingFreq, gmVal});
                    pendingFreq = null;
                    pendingGain = null;
                } else if (pendingGain != null) {
                    float fallbackF = FxPreset.DEFAULT_EQ_FREQS[Math.min(bands.size(), FxPreset.EQ_BAND_COUNT - 1)];
                    bands.add(new float[]{fallbackF, pendingGain});
                    pendingGain = gmVal;
                } else {
                    pendingGain = gmVal;
                }
            }
        }
        if (pendingGain != null) {
            float f = pendingFreq != null
                    ? pendingFreq
                    : FxPreset.DEFAULT_EQ_FREQS[Math.min(bands.size(), FxPreset.EQ_BAND_COUNT - 1)];
            bands.add(new float[]{f, pendingGain});
        }

        float maxMain = 0f;
        for (float v : mains.values()) {
            if (v > maxMain) maxMain = v;
        }
        boolean use127Scale = hasOfficialHeader || maxMain > 10f;

        float clarity = scaleMain(mains.get(0), use127Scale);
        float ambience = scaleMain(mains.get(1), use127Scale);
        float surround = scaleMain(mains.get(2), use127Scale);
        float dynamicBoost = scaleMain(mains.get(3), use127Scale);
        float bassBoost = scaleMain(mains.get(4), use127Scale);

        float[] eqFreqs;
        float[] eqGains;
        if (eqDisabled || bands.isEmpty()) {
            eqFreqs = FxPreset.DEFAULT_EQ_FREQS.clone();
            eqGains = new float[FxPreset.EQ_BAND_COUNT];
        } else {
            float[][] fitted = fitBandsToNine(bands);
            eqFreqs = fitted[0];
            eqGains = fitted[1];
        }

        return new FxPreset(
                nextCustomId(),
                trimName(name, fallbackName),
                "Custom",
                clarity, ambience, surround, dynamicBoost, bassBoost,
                eqGains, eqFreqs
        );
    }

    /**
     * Fits any number of parsed (freq, gain) EQ bands into 9 OpenFx bands while preserving
     * each band's individual center frequency (clamped to 60 Hz – 18 kHz).
     */
    private static float[][] fitBandsToNine(List<float[]> rawBands) {
        float[] eqFreqs = FxPreset.DEFAULT_EQ_FREQS.clone();
        float[] eqGains = new float[FxPreset.EQ_BAND_COUNT];
        if (rawBands.isEmpty()) {
            return new float[][]{eqFreqs, eqGains};
        }

        List<float[]> working = new ArrayList<>(rawBands.size());
        for (float[] b : rawBands) {
            float f = FxPreset.clampFreq(b[0], 1000f);
            float g = snapHalf(FxPreset.clamp(b[1], -12f, 12f));
            working.add(new float[]{f, g});
        }
        Collections.sort(working, Comparator.comparingDouble(a -> a[0]));

        if (working.size() > FxPreset.EQ_BAND_COUNT) {
            // Merge only the closest adjacent pair in log-frequency space so other bands keep exact Hz
            while (working.size() > FxPreset.EQ_BAND_COUNT) {
                int bestIdx = 0;
                double bestDist = Double.MAX_VALUE;
                for (int i = 0; i < working.size() - 1; i++) {
                    double dist = Math.log10(working.get(i + 1)[0]) - Math.log10(working.get(i)[0]);
                    if (dist < bestDist) {
                        bestDist = dist;
                        bestIdx = i;
                    }
                }
                float[] a = working.get(bestIdx);
                float[] b = working.get(bestIdx + 1);
                double wA = Math.abs(a[1]) + 0.5;
                double wB = Math.abs(b[1]) + 0.5;
                double logF = (Math.log10(a[0]) * wA + Math.log10(b[0]) * wB) / (wA + wB);
                float mergedFreq = FxPreset.clampFreq((float) Math.pow(10.0, logF), a[0]);
                float mergedGain = snapHalf(FxPreset.clamp((a[1] + b[1]) * 0.5f, -12f, 12f));
                working.set(bestIdx, new float[]{mergedFreq, mergedGain});
                working.remove(bestIdx + 1);
            }
        } else if (working.size() < FxPreset.EQ_BAND_COUNT) {
            // Preserve every parsed band's exact Hz & gain; add 0 dB filler bands farthest away
            List<Float> candidates = new ArrayList<>();
            for (float d : FxPreset.DEFAULT_EQ_FREQS) candidates.add(d);
            while (working.size() < FxPreset.EQ_BAND_COUNT && !candidates.isEmpty()) {
                int bestCandIdx = 0;
                double maxMinDist = -1.0;
                for (int c = 0; c < candidates.size(); c++) {
                    double cLog = Math.log10(candidates.get(c));
                    double minDist = Double.MAX_VALUE;
                    for (float[] ex : working) {
                        minDist = Math.min(minDist, Math.abs(cLog - Math.log10(ex[0])));
                    }
                    if (minDist > maxMinDist) {
                        maxMinDist = minDist;
                        bestCandIdx = c;
                    }
                }
                float picked = candidates.remove(bestCandIdx);
                working.add(new float[]{FxPreset.clampFreq(picked, 1000f), 0f});
            }
            Collections.sort(working, Comparator.comparingDouble(a -> a[0]));
        }

        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            eqFreqs[i] = working.get(i)[0];
            eqGains[i] = working.get(i)[1];
        }
        return new float[][]{eqFreqs, eqGains};
    }

    private static FxPreset parseJson(String text, String fallbackName) throws Exception {
        JSONObject root = new JSONObject(text);
        String name = root.optString("name", fallbackName);
        JSONObject settings = root.has("settings") ? root.getJSONObject("settings") : root;
        JSONObject fx = settings.has("effects") ? settings.getJSONObject("effects") : new JSONObject();

        float clarity = scale010((float) fx.optDouble("clarity", 0));
        float ambience = scale010((float) fx.optDouble("ambience", 0));
        float surround = scale010((float) fx.optDouble("surround", 0));
        float dynamicBoost = scale010((float) fx.optDouble("dynamicBoost", 0));
        float bassBoost = scale010((float) fx.optDouble("bassBoost", 0));

        float[] eqGains = new float[FxPreset.EQ_BAND_COUNT];
        float[] eqFreqs = FxPreset.DEFAULT_EQ_FREQS.clone();
        JSONArray gArr = settings.optJSONArray("eqGains");
        if (gArr != null) {
            for (int i = 0; i < Math.min(FxPreset.EQ_BAND_COUNT, gArr.length()); i++) {
                eqGains[i] = snapHalf(FxPreset.clamp((float) gArr.optDouble(i, 0), -12f, 12f));
            }
        }
        JSONArray fArr = settings.optJSONArray("eqFreqs");
        if (fArr != null) {
            for (int i = 0; i < Math.min(FxPreset.EQ_BAND_COUNT, fArr.length()); i++) {
                eqFreqs[i] = FxPreset.clampFreq((float) fArr.optDouble(i, eqFreqs[i]), eqFreqs[i]);
            }
        }

        return new FxPreset(
                nextCustomId(),
                trimName(name, fallbackName),
                "Custom",
                clarity, ambience, surround, dynamicBoost, bassBoost,
                eqGains, eqFreqs
        );
    }

    private static FxPreset parseXml(String text, String fallbackName) throws Exception {
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        XmlPullParser p = factory.newPullParser();
        p.setInput(new StringReader(text));

        String name = fallbackName;
        float clarity = 0, ambience = 0, surround = 0, dynamicBoost = 0, bassBoost = 0;
        List<float[]> xmlBands = new ArrayList<>();

        int event = p.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String tag = p.getName().toLowerCase(Locale.US);
                if (tag.equals("fxsound_preset") || tag.equals("preset")) {
                    String nAttr = p.getAttributeValue(null, "name");
                    if (nAttr != null && !nAttr.trim().isEmpty()) name = nAttr.trim();
                } else if (tag.equals("name")) {
                    String txt = p.nextText();
                    if (txt != null && !txt.trim().isEmpty()) name = txt.trim();
                } else if (tag.equals("clarity") || tag.equals("fidelity") || tag.equals("fx_fidelity")) {
                    clarity = parsePercentOrTen(p.getAttributeValue(null, "value"), p);
                } else if (tag.equals("ambience") || tag.equals("fx_ambience")) {
                    ambience = parsePercentOrTen(p.getAttributeValue(null, "value"), p);
                } else if (tag.equals("surround") || tag.equals("surround_sound") || tag.equals("fx_surround")) {
                    surround = parsePercentOrTen(p.getAttributeValue(null, "value"), p);
                } else if (tag.equals("dynamic_boost") || tag.equals("dynboost") || tag.equals("fx_dynboost")) {
                    dynamicBoost = parsePercentOrTen(p.getAttributeValue(null, "value"), p);
                } else if (tag.equals("bass_boost") || tag.equals("hyperbass") || tag.equals("fx_hyperbass")) {
                    bassBoost = parsePercentOrTen(p.getAttributeValue(null, "value"), p);
                } else if (tag.equals("band") || tag.startsWith("eq_band_") || tag.startsWith("band_")) {
                    String gStr = p.getAttributeValue(null, "gain");
                    if (gStr == null) gStr = p.getAttributeValue(null, "value");
                    String fStr = p.getAttributeValue(null, "frequency");
                    if (fStr == null) fStr = p.getAttributeValue(null, "freq");
                    if (fStr == null) fStr = p.getAttributeValue(null, "cf");
                    if (fStr == null) fStr = p.getAttributeValue(null, "hz");
                    float defFreq = FxPreset.DEFAULT_EQ_FREQS[Math.min(xmlBands.size(), FxPreset.EQ_BAND_COUNT - 1)];
                    float freq = fStr != null ? parseSafeFloat(fStr, defFreq) : defFreq;
                    float gain = gStr != null ? parseSafeFloat(gStr, 0f) : 0f;
                    xmlBands.add(new float[]{freq, gain});
                }
            }
            event = p.next();
        }

        float[][] fitted = fitBandsToNine(xmlBands);

        return new FxPreset(
                nextCustomId(),
                trimName(name, fallbackName),
                "Custom",
                clarity, ambience, surround, dynamicBoost, bassBoost,
                fitted[1], fitted[0]
        );
    }

    private static FxPreset parseKeyValue(String text, String fallbackName) {
        Map<String, Float> kv = new HashMap<>();
        for (String line : text.split("\\r?\\n")) {
            Matcher m = KV_PATTERN.matcher(line);
            while (m.find()) {
                float val = parseSafeFloat(m.group(2), Float.NaN);
                if (!Float.isNaN(val) && !Float.isInfinite(val)) {
                    kv.put(m.group(1).toLowerCase(Locale.US), val);
                }
            }
        }
        if (kv.isEmpty()) {
            throw new IllegalArgumentException("Unrecognized preset format. Choose a .fac, .xml, or .json preset.");
        }
        float[] eqGains = new float[FxPreset.EQ_BAND_COUNT];
        float[] eqFreqs = FxPreset.DEFAULT_EQ_FREQS.clone();
        for (int i = 0; i < FxPreset.EQ_BAND_COUNT; i++) {
            Float v = firstOf(kv, "eq" + i, "band" + i, "band_" + (i + 1), "eq_" + (i + 1));
            if (v != null) eqGains[i] = snapHalf(FxPreset.clamp(v, -12f, 12f));
            Float f = firstOf(kv, "freq" + i, "freq_" + (i + 1), "f" + i, "hz" + i, "cf" + i, "cf_" + (i + 1));
            if (f != null) eqFreqs[i] = FxPreset.clampFreq(f, eqFreqs[i]);
        }
        return new FxPreset(
                nextCustomId(),
                trimName(fallbackName, "Imported Preset"),
                "Custom",
                scale010(firstOrZero(kv, "clarity", "fidelity", "fx_fidelity")),
                scale010(firstOrZero(kv, "ambience", "fx_ambience")),
                scale010(firstOrZero(kv, "surround", "surround_sound", "fx_surround")),
                scale010(firstOrZero(kv, "dynamicboost", "dynamic_boost", "dynboost", "fx_dynboost")),
                scale010(firstOrZero(kv, "bassboost", "bass_boost", "hyperbass", "fx_hyperbass")),
                eqGains,
                eqFreqs
        );
    }

    private static Float matchFloat(Pattern a, Pattern b, String line) {
        Matcher ma = a.matcher(line);
        if (ma.find()) {
            float v = parseSafeFloat(ma.group(1), Float.NaN);
            return Float.isNaN(v) || Float.isInfinite(v) ? null : v;
        }
        Matcher mb = b.matcher(line);
        if (mb.find()) {
            float v = parseSafeFloat(mb.group(1), Float.NaN);
            return Float.isNaN(v) || Float.isInfinite(v) ? null : v;
        }
        return null;
    }

    private static float parsePercentOrTen(String attrVal, XmlPullParser p) {
        String raw = attrVal;
        if (raw == null) {
            try {
                raw = p.nextText();
            } catch (Exception ignored) {
                raw = "0";
            }
        }
        float v = parseSafeFloat(raw, 0f);
        return scale010(v);
    }

    private static float parseSafeFloat(String s, float def) {
        if (s == null) return def;
        try {
            float v = Float.parseFloat(s.trim());
            return (Float.isNaN(v) || Float.isInfinite(v)) ? def : v;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static int parseSafeInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static float scaleMain(Float raw, boolean use127Scale) {
        if (raw == null || Float.isNaN(raw) || Float.isInfinite(raw)) return 0f;
        float normalized = use127Scale ? (raw / 127f) * 10f : raw;
        return snapHalf(FxPreset.clamp(normalized, 0f, 10f));
    }

    private static float scale010(float raw) {
        if (Float.isNaN(raw) || Float.isInfinite(raw)) return 0f;
        float normalized = raw > 10f ? raw / 10f : raw;
        return snapHalf(FxPreset.clamp(normalized, 0f, 10f));
    }

    private static float snapHalf(float v) {
        return Math.round(v * 2f) / 2f;
    }

    private static Float firstOf(Map<String, Float> map, String... keys) {
        for (String k : keys) {
            if (map.containsKey(k)) return map.get(k);
        }
        return null;
    }

    private static float firstOrZero(Map<String, Float> map, String... keys) {
        Float v = firstOf(map, keys);
        return v != null ? v : 0f;
    }

    private static String trimName(String name, String fallback) {
        String clean = (name != null ? name.trim() : "");
        if (clean.isEmpty()) clean = fallback;
        return clean.length() > 32 ? clean.substring(0, 32) : clean;
    }
}

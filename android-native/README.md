# OpenFx v1.0 — Native Android & Android Go (Java SDK)

**Developer:** Defunct Studios  
**Version:** 1.0  
**License:** GNU Affero General Public License v3.0 (AGPL-3.0) — upstream credit to **FxSound LLC** (`fxsound2/fxsound-app`)  
**Compatibility:** Android 5.0+ (API 21) through Android 15, including **Android Go Edition** (`armeabi-v7a` 32-bit & low-RAM auto-Eco mode)

## Dual-Backend Low-Latency Audio Engine
- **Android 9+ (API 28+):** Hardware-offloaded `android.media.audiofx.DynamicsProcessing` (9-band Pre-EQ, 3-band Dynamic Boost MBC, Post-EQ tone shelf, brickwall safety limiter)
- **Android 5.0–8.1 Go (API 21–27):** Automatic lightweight fallback to `android.media.audiofx.Equalizer` + `BassBoost` + `Virtualizer`
- **Android Go Auto-Eco:** Detects `ActivityManager.isLowRamDevice()` and automatically switches to **0.5× Eco** mode (skips `PresetReverb`, MBC, and `Visualizer` capture)

## Compile in Android Studio
1. Extract `OpenFx-Native-Android.zip`.
2. Open **Android Studio** → **Open** → select the `android-native` folder (NOT the parent folder).
3. Wait for Gradle Sync (if prompted to install Android SDK Platform **35** or **JDK 17**, click **Install** / **Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK = 17**).
4. To build an installable APK:
   - **Quick test APK:** Menu → **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
   - **Optimized small Android Go APK:** Open the Android Studio **Terminal** tab and run:
     ```bash
     ./gradlew assembleRelease
     ```
     (or `gradle assembleRelease` if using a system Gradle installation).
5. Find your APKs inside `android-native/app/build/outputs/apk/release/`:
   - `app-armeabi-v7a-release.apk` — smallest APK for 32-bit **Android Go** phones
   - `app-arm64-v8a-release.apk` — modern 64-bit Android phones
   - `app-universal-release.apk` — works on all devices

## Compile Automatically on GitHub
Push this repository to GitHub (keeping `.github/workflows/build-native-apk.yml`) and open the **Actions** tab to download the `OpenFx-Android-APKs` artifact containing all debug and release split APKs.

# WAYNCYPER v1.6

Offline & local peer-to-peer chat, encrypted voice/video calls, groups, built-in AI 1 + downloadable AI 2 (SmolLM2), notification bar direct replies, App Lock, emoji & in-chat camera, and silent background mode for Android 10+.

## Key Features
- **Two Offline AI Modes on Home**:
  - **AI 1 (Built-in)**: Lightweight offline AI compiled right into the APK (0 extra MB) for instant chat, message drafting, summaries, math, unit conversions, and tips.
  - **AI 2 (SmolLM2 Neural LLM)**: Download `SmolLM2-135M` (~105 MB) or `SmolLM2-360M` (~271 MB) in-app over Wi-Fi when you want real on-device LLM conversations powered by `llama.cpp`.
- **Fonts, Themes, Last Seen & Push Notifications in Settings**: Choose color themes, custom font styles & sizes, online/last-seen privacy toggles, and granular push notification controls (sound, vibration, previews, friend-online alerts).
- **Notification Bar Direct Reply & Silent Background**: Reply directly from notifications while running silently without *"WAYNCYPER is running"* in the bar when idle.
- **Auto-Online Wi-Fi & Bluetooth Discovery**: Nearby WAYNCYPER users appear online automatically without PIN prompts using ECDH P-256 + AES-256-GCM encryption.
- **App Lock, In-Chat Emoji, Camera & Enhanced Bluetooth Calls**: PIN + biometric lock, emoji picker + reactions, photo/video camera, and hardware AEC/noise-suppressed Bluetooth calls.

---

## Build APK Automatically on GitHub (No PC Required)

This project includes `.github/workflows/build-apk.yml`, which builds installable **Debug** and **Release** APKs on GitHub Actions automatically:

1. Extract `WAYNCYPER_fixed.zip` and upload the contents of the `WAYNCYPER/` folder (including the hidden `.github/workflows/build-apk.yml` file) to your GitHub repository.
2. Open your repository on GitHub and click the **Actions** tab.
3. Click **Build WAYNCYPER APK** (runs automatically on every push, or click **Run workflow** manually).
4. Once finished, download **`WAYNCYPER-apks`** at the bottom of the workflow summary to get `WAYNCYPER-debug.apk` and `WAYNCYPER-release.apk`.

### Optional: Production Release Signing Secrets
To sign `WAYNCYPER-release.apk` with your own Play/Release keystore in GitHub (**Settings → Secrets and variables → Actions**):
- `KEYSTORE_BASE64`: Base64-encoded `.jks` keystore (`base64 -w0 release.jks`)
- `KEYSTORE_PASSWORD`: Keystore password
- `KEY_ALIAS`: Key alias
- `KEY_PASSWORD`: Key password

If no secrets are configured, the workflow automatically signs `WAYNCYPER-release.apk` with a debug-keystore fallback so you can install it directly on Android.

### Optional: Build Locally in Android Studio
Open the `WAYNCYPER` folder in Android Studio (Koala or newer), let Gradle sync, and run or build the APK from **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

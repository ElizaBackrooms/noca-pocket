# NOCA Pocket — Native Android App (Kotlin + Jetpack Compose)

This directory contains the complete native Android Studio project recreating NVIDIA NOCA (Open Computer Agent) for Android phones (API 26–35) with offline local model support, OpenShell sandbox policies, real Android AccessibilityService control, direct **Google Gemini phone app handoff**, and **NVIDIA Developer Program (NIM 1M context)** + multi-provider cloud routing.

## Build the Real Installable APK

### Option A — Auto-Build APK in the Cloud (No Android Studio needed)
1. Push this folder (or sync the repo) to GitHub.
2. Open the **Actions** tab → **Build NOCA Pocket Android APK** → **Run workflow**.
3. Download the `noca-pocket-android-debug-apk` artifact (`app-debug.apk`) directly onto your Android phone and tap it to install.

### Option B — Build Locally in Android Studio
1. Open the `android/` folder in **Android Studio Ladybug (2024.2+)** or newer (JDK 17, Android SDK 35).
2. Copy `local.properties.example` to `local.properties` (keep your `sdk.dir` line) and optionally add your provider keys (`NVIDIA_API_KEY`, `GEMINI_API_KEY`, `OPENAI_API_KEY`, `OPENROUTER_API_KEY`, `ANTHROPIC_API_KEY`, or `CUSTOM_OPENAI_BASE_URL` / `CUSTOM_OPENAI_API_KEY`).
3. Let Gradle sync dependencies, then click **Build > Build Bundle(s) / APK(s) > Build APK(s)** (or run `gradle assembleDebug` if Gradle is installed globally).
4. Install onto your Android phone over USB debugging:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

## Full Phone Takeover, Voice Control, Gemini App Bridge & Offline Models

1. **Google Gemini App on Phone (`com.google.android.apps.bard`)**:
   - `AndroidManifest.xml` declares `<queries>` visibility for `com.google.android.apps.bard` and `com.google.android.googlequicksearchbox`.
   - Use **Send to Gemini App** in the Agent tab or the **Google Gemini Phone App Bridge** card in the **Device** tab to launch Gemini, trigger Voice Assist, or hand off prompts/screenshots via Android Intents.
2. **In-App Encrypted API Key Vault (Android Keystore AES-256-GCM)**:
   - Open the **Router** tab on your Android phone to add your **NVIDIA Developer Program** (`nvapi-...`), **Gemini**, **OpenAI**, **OpenRouter**, **Anthropic**, or **Custom HTTPS** keys directly inside the app.
   - Keys are encrypted at rest via AndroidX `EncryptedSharedPreferences` backed by Android Keystore `AES256_GCM`, excluded from cloud/USB backup (`allowBackup="false"` + `data_extraction_rules.xml`), write-only in UI state, and protected by `FLAG_SECURE` against screenshots.
   - You can also optionally pre-seed keys at build time in `android/local.properties`.
3. **Android Accessibility Bridge**: Open the **Device** tab inside the app and tap **Open Android Accessibility Settings** to enable **NOCA Pocket Controller**.
4. **Offline Local Model (Termux + llama.cpp)**:
   - Run `llama-server -m ~/models/nemotron-mini-4b-q4_k_m.gguf --host 127.0.0.1 --port 11434 -c 4096` in Termux.
   - `network_security_config.xml` allows cleartext HTTP strictly to `127.0.0.1` / `localhost` while keeping HTTPS enforced for external endpoints.
5. **Direct On-Device GGUF Import**: Tap **Import Local .gguf Checkpoint** in the **Router** tab to copy and verify `.gguf` weights directly into app-private storage.

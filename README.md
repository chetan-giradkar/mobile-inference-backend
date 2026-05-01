# mobile-inference-backend (Android)

> On-device LLM inference backend for Android. Exposes a local HTTP API compatible with Ollama-style clients.

Minimal Android app that runs an on-device LLM and exposes a local HTTP API on the device loopback address. The listen **port**, **inference backend** (CPU / GPU / auto), **sampler settings**, and optional **multimodal** flags are configured in the in-app **Settings** screen and persisted with DataStore.

## Features

- Run LiteRT-LM models locally on Android
- REST API on localhost (`GET /health`, `POST /v1/chat`)
- Pick models from anywhere on device via Storage Access Framework
- Persistent foreground service keeps inference alive
- Multimodal support (vision, audio, thinking channel)
- Transcript logging for debugging

## API

- `GET /health` → `{"status":"ok"}`
- `POST /v1/chat` with body:

```json
{ "prompt": "Hello", "max_tokens": 200 }
```

`max_tokens` in the JSON body is accepted for compatibility; generation limits are primarily controlled from **Settings** (max tokens for the engine).

Response:

```json
{ "response": "..." }
```

If **Thinking channel** is enabled in Settings and the model emits thought data, the response may also include:

```json
{ "response": "...", "thinking": "..." }
```

The `thinking` field is omitted when empty or when the option is off.

## Models

The app supports two ways to use LiteRT-LM compatible **`.litertlm`** files.

### Option 1: Pick from device storage (recommended)

1. Download a `.litertlm` model to the device (for example into **Downloads**).
2. Open the app and tap **Pick model from device storage**.
3. In the system file picker, choose your `.litertlm` file.
4. The app keeps a **persistent read URI** (Storage Access Framework). On **Start**, the model is **copied once** into `…/files/picked_models/` under the same Android/data tree (LiteRT’s native loader requires a normal file path, not a `content://` stream). Later starts reuse that file when the size still matches. The original can stay in Downloads; delete the copy from **picked_models** if you need to reclaim space.
5. The picked model appears in the model list as **[External]** and is remembered across restarts until you revoke access in system settings, move/delete the file, or clear that preference.

If the original file is moved or deleted, pick it again (or use Option 2). No broad storage permission is required for picking files this way.

### Option 2: Copy into app storage

Copy `.litertlm` files into:

`/storage/emulated/0/Android/data/com.sidework.mobileinferencebackend/files/models/`

With **adb**:

```bash
adb push model.litertlm /storage/emulated/0/Android/data/com.sidework.mobileinferencebackend/files/models/
```

Then open the app, tap **Refresh models** if needed, select the file, adjust **Settings** if needed, and press **Start**.

## Debugging

App logs use the tag **`MobileInference`**. From a machine with `adb`:

```bash
adb logcat -s MobileInference
```

The main screen includes a control to **copy** that filter string to the clipboard for convenience.

## Build (Docker)

If you don't want to install Java/Gradle locally, you can build using a containerized Android SDK.

PowerShell:

```powershell
docker run --rm `
  -v "${PWD}:/workspace" `
  -w /workspace `
  ghcr.io/android/sdk:latest `
  bash -lc "sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew assembleDebug"
```

If Docker Desktop is set to Windows containers, use a Windows Android image (or switch Docker Desktop back to Linux containers).

## License

Licensed under the Apache License 2.0. See [LICENSE](LICENSE) for details.

# mobile-inference-backend (Android)

Minimal Android app that runs an on-device LLM and exposes a local HTTP API on the device loopback address. The listen **port**, **inference backend** (CPU / GPU / auto), **sampler settings**, and optional **multimodal** flags are configured in the in-app **Settings** screen and persisted with DataStore.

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

Copy LiteRT-LM compatible **`.litertlm`** model files into:

`/storage/emulated/0/Android/data/com.sidework.mobileinferencebackend/files/models/`

Then open the app, select a model, adjust **Settings** if needed, and press **Start**.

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


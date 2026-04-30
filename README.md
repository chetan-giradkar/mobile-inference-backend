# mobile-inference-backend (Android)

Minimal Android app that runs an on-device LLM and exposes a local HTTP API on `127.0.0.1:11434`.

## API

- `GET /health` → `{"status":"ok"}`
- `POST /v1/chat` with body:

```json
{ "prompt": "Hello", "max_tokens": 200 }
```

Response:

```json
{ "response": "..." }
```

## Models

Copy a LiteRT-LM compatible model file into:

`/storage/emulated/0/Android/data/com.sidework.mobileinferencebackend/files/models/`

Then open the app, select it, and press **Start**.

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


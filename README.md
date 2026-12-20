# MILA — Android AI Assistant

MILA is being rebuilt as an Android-first personal AI assistant. The previous Windows/Python desktop application has been retired from the active repository.

## Android app

The Android project lives in `android/` and is built with Kotlin, Jetpack Compose and Gradle.

### Planned capabilities
- Russian-language chat and conversation history.
- Voice input and female text-to-speech output.
- Offline-capable local features and a pluggable AI provider for online or local-network inference.
- Android actions only through explicit permissions and user confirmation where required.
- Reminders, timers and alarms using Android APIs.
- Dark sci-fi interface with an animated assistant core.

### Build
Open the **Actions** tab and run **Build MILA Android APK**, or push a change under `android/`. The workflow builds a debug APK and publishes it as an artifact.

The current APK workflow is for development/testing. A signed release build and real AI provider configuration will be added after the Android app foundation is implemented.

## Important
Ollama is not an Android app runtime. If you want to use an Ollama model running on your PC, the Android app must connect to that PC over the local network. Fully offline on-device AI requires a compatible mobile inference runtime and model.


# MILA — Android AI Assistant

MILA is an Android-first personal AI assistant built with Kotlin and Jetpack Compose.

## Android app

The Android project lives in `android/`.

### Current capabilities
- Russian-language chat with conversation history stored on the device.
- Voice input and Android text-to-speech (works with the installed RuVoice TTS engine).
- Offline text chat using the on-device Qwen3-0.6B model through Google's LiteRT-LM runtime.
- Online DeepSeek chat remains available when an API key and internet connection are configured; local inference is used when the online request is unavailable.
- Android actions through explicit permissions and Android APIs.
- Camera and screen analysis currently require the online vision provider.
- Dark sci-fi interface.

### On-device AI model
Open **Profile → Local neural network · Offline** and tap **Download model**. MILA downloads the Qwen3-0.6B LiteRT-LM model (approximately 328 MiB) once into private app storage. After that, the text model can run without an internet connection or API key.

The model is published by LiteRT Community under the Apache 2.0 license:
https://huggingface.co/litert-community/Qwen3-0.6B

The LiteRT-LM runtime is provided by Google:
https://developers.google.com/edge/litert-lm/android

### Build
Open the **Actions** tab and run **Build MILA Android APK**, or push a change under `android/`. The workflow builds a debug APK and publishes it as an artifact.

This is a development build. Test the local model on the target phone after installing the APK; actual speed and memory use depend on the phone's chipset and Android build.

## Important
The local model is a compact text assistant. Offline camera/screen understanding, offline speech recognition, and background wake-word reliability are separate features and are not implied by the local text model.


## MILA Android 0.8.0

- Голосовое распознавание использует системную службу Android без принудительного offline-режима, который мог отключать распознавание при отсутствии русской офлайн-модели.
- Ответы идут сначала через DeepSeek Flash с серверным веб-поиском по необходимости; локальная Qwen3 0.6B используется как резерв без сети.
- Локальная модель больше не загружается автоматически при старте приложения, чтобы не замедлять голосовой диалог и не занимать память без необходимости.

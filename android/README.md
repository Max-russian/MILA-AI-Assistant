# MILA for Android

Android companion app for the existing MILA project. The Windows application remains in the repository root.

## Current milestone

- Native Android app using Kotlin and Jetpack Compose.
- Dark MILA home screen prototype.
- GitHub Actions workflow for building a debug APK.
- Minimum Android version: Android 8.0 (API 26).

The current screen is a UI prototype. Voice recognition, chat inference, persistent memory, and device actions are not connected yet.

## Build APK on GitHub

1. Open the repository's **Actions** tab.
2. Select **Build MILA Android APK**.
3. Open the latest successful run.
4. Download the **MILA-debug-apk** artifact.

The APK is a debug build for testing. A release APK and signing configuration will be added later. Never store signing passwords or API keys in source files.

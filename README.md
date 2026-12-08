# Manual Camera (Android)

Android Studio project using Kotlin + Camera2 API.

## Build
1. Open this folder in Android Studio (recent version).
2. Allow Gradle sync and install Android SDK Platform 35 if prompted.
3. Connect an Android phone, enable USB debugging, or use an emulator with a camera.
4. Select Build > Build Bundle(s) / APK(s) > Build APK(s).

## Controls
- Exposure: nanoseconds.
- ISO: sensor sensitivity.
- Zoom: crop-based digital zoom.
- Video bitrate: encoder target in bits/second.
- Photo and MP4 video are saved in the device gallery.

## Important hardware limitations
The app clamps exposure and ISO to the ranges reported by the selected camera. Zoom is limited by the camera's maximum digital zoom. The app requests 1920x1080 at 30 fps for video; some devices may not support this exact combination. Manual exposure requires a camera that supports disabling automatic exposure. Optical lens switching/zoom is not guaranteed: Camera2 reports device-specific capabilities.

This is a starter implementation, not a guarantee of professional-camera behavior on every Android model. It has not been built or tested on your specific phone. For production use, add camera capability checks for supported output sizes, session recovery, orientation handling, and robust file-descriptor cleanup.

## GitHub Actions build
The `.github/workflows/android.yml` workflow builds a debug APK on pushes to
`main`/`master` and on manual workflow dispatch. After the run completes,
download `ManualCamera-debug-apk` from the run's Artifacts section.

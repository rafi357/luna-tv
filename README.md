# Luna TV

A small, unofficial Kotlin Android TV wrapper for **https://luna.amazon.com** using the system's hardware-accelerated Android WebView. No Compose, AndroidX, browser engine bundle, analytics, JavaScript bridge, or native media/player dependency. Kotlin's standard library is the only runtime library added by the build.

## Build the debug APK

1. Install **JDK 17 or 21** and the Android SDK (Android Studio's SDK Manager is sufficient). Install **Android SDK Platform 35**, **Build-Tools 35.0.0**, and **Platform-Tools**. Accept the SDK licenses with `sdkmanager --licenses` if using command-line tools.
2. Extract/open this project. Point `ANDROID_HOME` at your SDK, or create an untracked `local.properties` file containing `sdk.dir=/absolute/path/to/Android/Sdk`. Android Studio can create this file automatically.
3. From the project directory on macOS/Linux:

   ```sh
   chmod +x gradlew
   ./gradlew assembleDebug
   ```

   On Windows use `gradlew.bat assembleDebug`. The wrapper downloads the pinned Gradle version; no global Gradle installation is needed. The first build needs internet access for dependencies.

4. The debug-signed, installable APK is:

   ```text
   app/build/outputs/apk/debug/app-debug.apk
   ```

Optional checks:

```sh
./gradlew testDebugUnitTest lintDebug
```

The unit tests check the trust boundary for DRM and capture permissions, including lookalike domains. They do not exercise a real WebView or Luna stream. Release builds enable code/resource shrinking; supply your own release signing configuration before distributing one. Debug signing keys are local to the build machine, so APKs built on different machines may need uninstalling before installing a differently signed build (uninstalling erases saved app data).

## Sideload onto Nvidia Shield

1. On Shield, open **Settings → Device Preferences → About**, then select **Build** seven times to enable developer options (menu names vary by Shield software).
2. Enable **Network debugging** in Developer options. Find the Shield's IP address in network settings and put the computer and Shield on the same network. Alternatively, use USB debugging and an appropriate USB connection.
3. With Android Platform-Tools on your computer's PATH, replace `SHIELD_IP` below:

   ```sh
   adb connect SHIELD_IP:5555
   adb devices
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   adb shell am start -n com.example.lunatv/.MainActivity
   ```

   Accept the debugging authorization prompt on the TV. For USB, omit `adb connect`. The launcher entry is **Luna TV** and has a 320×180 placeholder TV banner.
4. Sign into Amazon in the app. Use the remote cursor and the Shield on-screen keyboard, or a paired keyboard/mouse. Pair your controller in Shield settings, launch a game, and test both sticks, triggers, D-pad, buttons, audio, and voice chat if used.

`adb install -r` preserves app data when the signing key is unchanged. Cookies and site storage survive normal restarts; clearing app data or uninstalling removes them. Amazon can still expire a session or require another sign-in. Disable network debugging when you no longer need it.

## Remote and controller controls

| Input | Behavior |
| --- | --- |
| Remote **Menu**, or hold **OK / D-pad center** for 650 ms | Toggle virtual cursor |
| D-pad with cursor on | Move cursor; hold to accelerate; at top/bottom edge, scroll under the cursor |
| Short remote OK with cursor on | Tap at cursor, including sign-in fields |
| Short remote OK with cursor off | Send a normal center-key click to WebView on release |
| D-pad with cursor off | Native WebView focus/navigation |
| Gamepad buttons, joystick and trigger events | Forward unchanged to the active WebView; controller B stays a game button |
| Android **Back** | Guard suspected gameplay; otherwise go through WebView history, then close sign-in popups; always confirm app exit |

The initial focus in the exit dialog is **Stay**. Home remains an Android system action. Gamepad inputs bypass the cursor, including controller D-pads. Some composite remotes advertise gamepad capabilities and may need device-specific input classification changes in `isController()` after testing.

There is no official WebView API for identifying a Luna game session. Back protection uses fullscreen state, media elements (including accessible frames), and controller activity in the previous two minutes. It conservatively treats inaccessible frames or an unresponsive renderer as possible gameplay. **Every app exit requires confirmation**, even if stream detection misses a stream. Ordinary history navigation can still interrupt an undetected stream; use **Stay** if unsure. Backgrounding with Home is controlled by Android and may suspend/disconnect a stream.

## Implementation and permissions

- Android 8.0+ / API 26, compile/target API 35, landscape, Leanback launcher, optional touchscreen, fullscreen immersive mode, hardware acceleration, and keep-screen-on while the activity is visible.
- Loads Luna directly with a Windows desktop Chrome 143 UA. JavaScript, DOM storage, legacy database storage, third-party cookies, and gesture-free media playback are enabled. The WebView provider persists WebStorage internally; there is no WebStorage flush API. Cookies are explicitly flushed on completed loads and lifecycle transitions.
- Uses `LOAD_DEFAULT`, with zoom controls and scrollbars disabled. WebRTC and platform DRM use the system WebView; there is no separate low-latency switch, codec override, or DRM bypass. No forced software rendering or extra compositing layer is used.
- **All HTTPS navigations**, including `*.amazon.com`, `*.cloudfront.net`, and other Amazon sign-in redirects, stay inside WebView. User-initiated sign-in windows open as child WebViews in the app to preserve `window.opener`. Insecure HTTP and external app schemes are blocked. TLS validation remains enabled.
- Protected-media identity requests are allowed only for HTTPS `amazon.com` and its subdomains. Microphone/camera requests are limited to HTTPS `luna.amazon.com` and its subdomains and require Android runtime approval. These are **capture** permissions, not prerequisites for ordinary video/audio playback. Unknown resources and other origins are denied. CloudFront navigation does not grant its tenants device permissions.
- Persistent storage stays in the app sandbox and is excluded from Android backups. Debug builds permit WebView inspection; release builds disable it. Signing out uses Amazon's own UI.
- If a WebView renderer dies, the failed view is detached/destroyed and a native **Reload Luna** dialog recreates it. Reload preserves disk storage but cannot restore a disconnected game stream.

## Known Luna / WebView limitations

This wrapper is a compatibility experiment, not an Amazon-supported Luna browser. Desktop UA spoofing may get past a browser check, but cannot supply missing APIs, codecs, Widevine/CDM capability, or browser certification. Amazon can reject Android WebView, embedded sign-in, UA/client-hint mismatches, or a DRM license request despite these settings. Login flows requiring an external app or a non-user-initiated popup may not work.

HTML5 Gamepad API exposure and mappings vary with the Shield firmware, controller, and installed WebView provider. Passing Android events unchanged enables the provider's normal handling; it cannot force WebView to implement the Gamepad API. Remote cursor taps also do not guarantee support for pointer lock or relative-mouse gameplay. This app does not emulate a gamepad in JavaScript.

Hardware acceleration enables the GPU-backed WebView compositor; actual video decode acceleration, codecs, stream resolution, latency, frame pacing, and WebRTC behavior depend on the provider and device. A standalone Chromium-based browser (including a compatible Kiwi build) can expose different gamepad, media, DRM, fullscreen, or pointer-lock features and may perform differently. This wrapper cannot promise matching latency or compatibility. Update Shield firmware and its supported WebView provider, then test actual Luna playback. No Shield/controller/DRM playback validation has been performed in the build environment.

## Project map

```text
luna-tv/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradlew / gradlew.bat
├── gradle/wrapper/                 # Wrapper JAR, pinned distribution/checksum
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── java/com/example/lunatv/
        │   │   ├── MainActivity.kt
        │   │   ├── OriginPolicy.kt
        │   │   └── VirtualCursorView.kt
        │   └── res/
        │       ├── layout/activity_main.xml
        │       ├── drawable-nodpi/tv_banner.png  # 320×180 placeholder
        │       ├── drawable/icon_*.xml
        │       ├── mipmap-anydpi-v26/ic_launcher.xml
        │       └── values/                     # App name/theme
        └── test/java/com/example/lunatv/OriginPolicyTest.kt
```

Replace the placeholder banner/icon before publishing. The app is not affiliated with Amazon or Nvidia.

## Build verification

`assembleDebug`, `testDebugUnitTest`, and `lintDebug` succeeded with JDK 17. Both permission-policy tests passed. Lint reported 0 errors and 6 warnings: the intentional newer Back attribute/landscape lock, backup-rule guidance for newer Android versions, a redundant icon version qualifier, possible background overdraw, and an optional monochrome launcher icon. The debug APK's v2 signature and packaged Leanback launcher, banner, minSdk 26, and targetSdk 35 were verified with Android build tools. This is build/static validation, not a Shield playback test.

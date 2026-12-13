# Super Simple Chat for Android

The Android app keeps workspaces, conversations, and calls in a native Kotlin and Jetpack Compose interface. It uses the same Super Simple Chat server and account as the web app.

## Build and test

Install a JDK, Android SDK Platform 37.1, and Android Platform Tools. Set `JAVA_HOME` and `ANDROID_HOME` for the shell, or set `sdk.dir` in `android/local.properties`. The minimum device version is Android 8.0.

Run these commands from the repository root.

```sh
cd android
./gradlew :app:assembleDebug :app:testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The build uses the pinned Videocalls source under `vendor/videocalls`. To test changes from a local Videocalls checkout, pass `-PvideocallsDir=/path/to/videocalls/sdk/android` to Gradle.

Run `make test` and `npm run test:browser` from the repository root when changing the app.

## Connect to a server

The app starts at `https://app.supersimple.chat`. Tap the server address on the sign-in screen to enter a self-hosted server's HTTPS address. While signed in, open Preferences to change servers. Each server keeps its own sign-in and recent conversations on the device.

To test a server listening on your computer's loopback address, forward its port over USB and enter `http://127.0.0.1:8081` in the server picker.

```sh
adb reverse tcp:8081 tcp:8081
```

The app accepts HTTP for local addresses after confirmation. Android 17 and later ask for local network permission when you connect to a local server.

Share text or files to Super Simple Chat from another Android app. Choose a conversation and confirm to send. Sharing a Super Simple Chat conversation or invitation link opens it in the app.

## Notifications

Turn on **Android notifications** in Preferences and grant Android's notification permission. With a supported UnifiedPush distributor, the app can receive activity and direct-message call alerts in the background. Install a distributor and, if you have several, use **Choose push distributor** in Preferences. Self-hosted deployments must enable their distributor origins in the server configuration. See the [Android push setup guide](../docs/guides/identity-notifications.md#android-push).

Android's scheduled work checks for unread activity as a fallback, so alerts can be delayed. Timely incoming call alerts while the app is closed require a working push registration. Activity and unread counts update while the app is open.

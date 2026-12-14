# Super Simple Chat for Android

The Android app keeps workspaces, conversations, and calls in a native Kotlin and Jetpack Compose interface. It uses the same Super Simple Chat server and account as the web app.

## Build and test

Install a JDK, Android SDK Platform 37.1, and Android Platform Tools. The Videocalls build also uses Android NDK 29.0.14206865 and CMake 3.22.1. Set `JAVA_HOME` and `ANDROID_HOME` for the shell, or set `sdk.dir` in `android/local.properties`. The minimum device version is Android 8.0.

Run these commands from the repository root.

```sh
cd android
./gradlew :app:assembleDebug :app:testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run `./gradlew :app:connectedDebugAndroidTest` from `android/` with a device or emulator attached to check account storage and session isolation.

The build uses the pinned Videocalls source under `vendor/videocalls`. To test changes from a local Videocalls checkout, pass `-PvideocallsDir=/path/to/videocalls/sdk/android` to Gradle.

Run `make test` and `npm run test:browser` from the repository root when changing the app.

## Release an APK

Use `make release-android name=v0.1.0` from the repository root, or `make release name=v0.1.0` from `android/`. The command builds a signed APK, tags the pushed `main` commit as `android-v0.1.0`, and attaches the APK to that GitHub release.

Authenticate the GitHub CLI and export `SSC_ANDROID_KEYSTORE` (the absolute path to the release keystore), `SSC_ANDROID_KEYSTORE_PASSWORD`, `SSC_ANDROID_KEY_ALIAS`, and `SSC_ANDROID_KEY_PASSWORD`. Use the same release signing key across versions so existing APK installations can update in place.

For releases with an in-app announcement, add the notes to `pwa/src/release-notes.json` under the Android tag before releasing. Minor and patch version numbers can each range from 0 to 999.

## Connect to a server

The app starts at `https://app.supersimple.chat`. Tap the server address on the sign-in screen to enter a self-hosted server's HTTPS address. While signed in, open Preferences to change servers. Each server keeps its own sign-in and recent conversations on the device.

To test a server listening on your computer's loopback address, forward its port over USB and enter `http://127.0.0.1:8081` in the server picker.

```sh
adb reverse tcp:8081 tcp:8081
```

The app accepts HTTP for local addresses after confirmation. Android 17 and later ask for local network permission when you connect to a local server.

For Google or organization sign-in, confirm your account in the browser, then tap **Open Super Simple Chat**. Self-hosted servers need the [Android sign-in routes and migrations](../docs/guides/identity-notifications.md#sign-in-from-android).

On older servers, **Continue in browser** signs you in to the web app. Browsers that support a separate sign-in tab may ask you to choose your Google account again.

Share text or files to Super Simple Chat from another Android app. Choose a conversation and confirm to send. Sharing a Super Simple Chat conversation or invitation link opens it in the app.

## Calls

When your server has Videocalls enabled, open a conversation and use **Call options** to start a voice or video call. Use **Join call** to enter an ongoing call. Android asks for microphone and camera access when you need them. You can join without granting either permission.

Camera background blur and starting call recordings are available in the web app. In a video call or a call with recording enabled, open **More call options** and choose **Open conversation in browser**. Confirm to leave the Android call and open its conversation. Join from the browser when you are ready. Recordings posted to the call thread can be played on Android.

When testing a self-hosted Videocalls deployment, use separate accounts to start a call from Android and join from a browser, then switch roles. Check that the phone can reach the node’s advertised media address or TURN relay. `adb reverse` forwards TCP for chat and signaling. Direct UDP media still needs a reachable address. See the [Videocalls Android integration checklist](vendor/videocalls/README.md) for media and lifecycle checks.

## Notifications

Turn on **Android notifications** in Preferences and grant Android's notification permission. If your device has Google Play Services, the app can receive Web Push through Google's built-in delivery option. On other devices, install a UnifiedPush distributor supported by your server. Use **Choose push distributor** in Preferences to change the delivery option. See the [Android push setup guide](../docs/guides/identity-notifications.md#android-push).

Each workspace controls which messages trigger alerts. The default includes direct and group messages, mentions, and followed threads. Use **Mute conversation** in conversation details to keep a conversation’s unread history without its alerts. When available, notifications offer **Reply** and **Mark read**. Preview text follows the workspace preference, and Android's lock screen settings control what appears while locked. Incoming calls offer **Answer** and **Decline**.

Android's scheduled work checks for unread activity every 15 minutes or later when the device is idle. Timely incoming calls while the app is closed require a working push registration. Removing the app from Recents can still allow push. Android's **Force stop** blocks background delivery until you open the app again. Use **Android notification settings** to manage the sound and visibility of each notification category.

To build without the embedded Google delivery option, add `-PsscEmbeddedFcm=false` to the Gradle command.

### Verify background delivery

Use a disposable server database and two test accounts. Generate a separate VAPID key with `supersimplechat push-keygen` and use it in `SSC_VAPID_KEY_FILE`. Set `SSC_PUSH_SUBJECT` to a contact URI and allow only `https://fcm.googleapis.com` in `SSC_UNIFIED_PUSH_ORIGINS`. Connect a Play Services phone to the test server, grant notification permission, and confirm background push is active in Preferences. A server on your computer can use the USB forwarding above. Calls also need a reachable Videocalls fixture.

After removing the app from Recents, send a DM from the second account. Verify the alert arrives, send an inline reply, and check that it appears once in the sender's conversation. Send another message to check **Mark read**, then mute the conversation and confirm a new message appears in unread history without an alert. Use a second workspace to check independent notification choices. With the phone locked, check that private previews follow device settings.

Start a call from the other account while the app is in the background. Check **Answer** and **Decline** on separate calls, then end a call from the caller’s side and verify the incoming alert clears. Check that an unanswered invite expires. Sign out from the test account and verify that new activity no longer alerts the phone. Remove the disposable server database and its VAPID key after testing.

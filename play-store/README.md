# Google Play listing

Default language is English (United States). Copy the text inside each block into the corresponding Play Console field.

## App name

```text
Super Simple Chat
```

## Short description

```text
Team messaging, file sharing, and calls on the server your team chooses.
```

## Full description

```text
Keep team conversations, files, and decisions within reach. Super Simple Chat brings your workspace to Android and lets you connect to the server your team chooses.

Give each project a channel. Reply in a thread to keep the discussion close to the decision, or send a direct message when you need a quick answer. Share a file from your phone, save a message for later, or search the workspace when you need to find it again.

Pick up a conversation in a voice or video call. Share your screen to show teammates what you’re working on. Calls and screen sharing are available when your workspace server has Videocalls enabled.

Turn on Android notifications for activity and incoming-call alerts when your server supports push.

Sign in to your existing Super Simple Chat workspace. If your team hosts its own instance, enter its server address on the sign-in screen. The Android and browser apps use the same workspace.

Super Simple Chat is open source. Teams that run their own server choose where their workspace data is stored.
```

## What’s new

```text
Super Simple Chat is available on Android. Sign in to your workspace to use channels, direct messages, threads, search, and file sharing. Join voice and video calls and share your screen when your workspace has calls enabled.
```

Use the release text for the first Android listing. [Play Console release notes](https://support.google.com/googleplay/android-developer/answer/9859348?hl=en)

## Store details

| Field | Value |
| --- | --- |
| App type | App |
| Suggested category | Communication |
| Package | `chat.supersimple.app` |
| Support email | [info@supersimple.chat](mailto:info@supersimple.chat) |
| Website | [supersimple.chat](https://supersimple.chat/) |
| Source and license | [Super Simple Chat on GitHub](https://github.com/mattmezza/supersimple.chat) · [MIT license](../LICENSE) |

## Graphics

| Play Console field | File | Alt text |
| --- | --- | --- |
| App icon | [app-icon.png](graphics/app-icon.png) | Two overlapping white and light blue speech bubbles on a cobalt blue background. |
| Feature graphic | [feature-graphic.png](graphics/feature-graphic.png) | Two frosted blue speech bubbles beside the words “Team chat you can keep. For the server you choose.” |

The app icon uses the existing speech-bubble mark from [the project icon](../pwa/public/icon-512.png) on a full-bleed background. Upload the 512 × 512 RGBA PNG. The feature graphic uses original Runware FLUX.3 Klein artwork and typeset Geist text. Upload the 1024 × 500 RGB PNG. [Play preview asset requirements](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en) · [Play icon design specification](https://developer.android.com/distribute/google-play/resources/icon-design-specifications) · [Runware model API](https://runware.ai/docs/models-api/introduction)

## Phone screenshots

Upload in this order.

| File | Alt text |
| --- | --- |
| [01-workspace.png](graphics/phone/01-workspace.png) | Evergreen Studio workspace with channels, unread counts, and direct messages. |
| [02-conversation.png](graphics/phone/02-conversation.png) | Design channel with team updates, emoji reactions, and a link to the replies. |
| [03-thread.png](graphics/phone/03-thread.png) | A design review thread showing the original message, reply count, and reply composer. |
| [04-call.png](graphics/phone/04-call.png) | An active voice call with two participant tiles and controls for microphone, camera, screen sharing, audio output, and hangup. |
| [05-notifications.png](graphics/phone/05-notifications.png) | Dark-mode notification settings for the Android device, the workspace, and an email digest. |

Each 1080 × 1920 RGB PNG uses an app-window capture from the native Android build on a Samsung phone. The Evergreen Studio workspace uses fictional participants and messages. The navy frame and captions sit outside the captured app UI. Preview the gallery in Play Console to check text readability and order. [Play screenshot requirements](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en)

The [submission checklist](submission.md) covers app access, policy and permission declarations, and release packaging.

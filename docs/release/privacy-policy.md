# Commentary Mic privacy policy

Commentary Mic works entirely on your phone. It has no account, no analytics, no ads, and no network access: the app does not request the `INTERNET` permission, so it cannot send anything anywhere.

## What the app handles

- **Your voice.** The microphone signal is played to the speaker or headphones you choose and recorded to a file. It is processed on the phone only.
- **Recordings.** Takes are saved in the app's own storage and, if you choose a folder, copied there. They leave the phone only when you share them yourself, through Android's share sheet, to an app you pick.
- **Settings and session history.** Your choices (devices, mode, quality, haptics) and a log of past sessions (device names, timings, dropped-audio counters) are stored on the phone. The log never leaves the phone unless you tap "Share report" in Diagnostics and pick where to send it.

Uninstalling the app deletes its own storage. Recordings already copied to your folder stay there until you delete them.

## Permissions and why

| Permission | Why |
|---|---|
| Microphone (`RECORD_AUDIO`) | To hear you, for live monitoring and recording. |
| Foreground service, microphone type | To keep the microphone on during a tap-to-toggle session when you leave the app or turn the screen off. |
| Notifications, promoted notifications | To show the live session notification with a Stop button. |
| Vibration | For the optional haptic feedback, which you can turn off in Settings. |

The app asks for folder access through Android's folder picker. It can reach only the folder you choose.

## Contact

Questions about this policy: see the store listing for the developer's contact address.

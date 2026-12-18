# Foreground service declaration: microphone

## Declared type

`android:foregroundServiceType="microphone"` on `.service.SessionService`.

## Justification for Play Console

Commentary Mic is a live talk-over tool for commentators and presenters. In tap-to-toggle mode the user starts a session and keeps talking while the phone sits in a pocket or on a stand with the screen off. During that session the app must keep capturing the microphone, playing it to the chosen speaker or headphones, and recording it.

- The service starts only from a visible user action: a tap on the talk key.
- It runs only while the session is live and stops itself when the session ends, whether by the notification's Stop button, the in-app key, an interruption such as a phone call, or a lost device.
- Hold-to-talk sessions need a finger on the screen, so they never use the service.
- While it runs, an ongoing notification shows the session, its elapsed time, and a Stop action.

Without this service Android silences a backgrounded app's microphone, and the recording would be silently ruined.

## Demo video script (about 45 s)

1. Open the app on the Live tab. Show the microphone and speaker selection. *(5 s)*
2. Switch to "Tap to toggle", tap the talk key, and speak. Show the key turn to "On air" and the level meter move. *(10 s)*
3. Press Home, then lock the screen. Keep speaking for a few seconds. *(10 s)*
4. Wake the screen and pull down the notification shade: show the session notification with the timer and Stop. *(8 s)*
5. Tap Stop in the notification. Open the app, go to Recordings, and play the take to show that the audio recorded while the screen was off. *(12 s)*

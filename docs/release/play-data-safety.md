# Play Console data safety answers

| Question | Answer |
|---|---|
| Does the app collect or share any of the required user data types? | **No.** |
| Is all user data encrypted in transit? | Not applicable: the app sends no data. It has no `INTERNET` permission. |
| Do you provide a way for users to request that their data be deleted? | Not applicable: no data reaches the developer. Users delete recordings in the app, and uninstalling removes app storage. |

## Notes for the reviewer

- Audio and recordings are processed and stored on the device only (Google's definition of "processed ephemerally / on device": not collected).
- Sharing a recording or the diagnostics report happens only through the system share sheet, started by the user, to an app the user picks. Google's guidance treats user-initiated sharing of this kind as not collection.

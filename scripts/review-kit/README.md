# Review kit

The owner reviews work in Chess preview, the side-by-side debug build (`scripts/preview-build.sh`), by voice. They hold a finger on any screen for a second and talk. When they let go, the memo is saved with the spot they touched, a screenshot and the last 15 seconds of what they did. A watcher on the Mac pulls it and transcribes it. With `--notify`, it sends the start of the transcript, the screen name and the memo's folder to a Claude session. Nothing leaves the phone and the Mac.

The kit exists only in Chess preview. `scripts/preview-build.sh --review [REF]` layers it onto a throwaway copy of any ref that has Chess's `MenuRow`, `MenuLine` and `NoticeLine` rows. The ref does not need to contain the kit. Chess's release build, Light's builder and the repo's own debug build never compile it (`BoundaryTest`).

## On the phone

- **Hold to talk.** Hold one finger still for a second (`HOLD_MS`) anywhere. A tick and a "Listening" marker show that it is recording. Let go to stop. Chess has no long-press of its own, so nothing is taken from it. Once the hold starts, the rest of the touch goes to the kit, so the row or button under the finger does not open. The board is the exception: it ignores consumed touches, so a hold on a square also selects it, as a tap would.
- **Review.** When the Mac has pushed a list, Home shows "Review · 2" in its top right corner. The number counts the items not yet done. The page lists each item's title, what to look at and where to find it. Tap an item to choose it, go there, then hold and talk. Memos belong to the chosen item. Before one is chosen, they belong to the first open item whose `screen` is the screen held. An item shows done once it has a memo.
- **First memo.** If the microphone isn't allowed yet, LightOS asks. `review-kit.py install` grants it ahead of time.

## On the Mac

Run it with the Python that has `whisper` (mise's 3.11). It also needs `ffmpeg` and `adb`.

```sh
scripts/review-kit/review-kit.py install tool/build/preview/chess-preview-lp3-review-<sha>.apk
scripts/review-kit/review-push review.json
scripts/review-kit/review-kit.py watch --out <private dir> --notify <rex block>
```

The device is `LP3_SERIAL`, otherwise the one attached Light Phone III. Every adb call names it with `-s` and touches only `com.yarosz.chess.preview`. Installs, pulls and pushes take the LP3 lease through `lp3-lease.sh` (the lp3 plugin's lp3-device skill, or `LP3_LEASE_SH`) for the few seconds they need. While anyone else holds it, the watcher skips the round, listing included. `install` refuses an APK that isn't `com.yarosz.chess.preview`. A pulled memo stays in `<out>/.incoming` until it is filed, so a failure retries instead of losing it.

Each memo lands in `<out>/<yyyyMMdd-HHmmss>/`. Keep `<out>` out of any public repo.

| File | What it holds |
| --- | --- |
| `memo.wav` | The memo, 16 kHz mono |
| `transcript.txt` | Whisper's transcript (`small`, English; `REVIEW_WHISPER_MODEL` picks another), or a note that the memo was silent |
| `shot.png` | The screen at the moment the hold began, before the marker drew |
| `frames.gif` | About one frame a second, a third of full size, for the 15 seconds before the hold |
| `trail.json` | Taps, drags, keys (the wheel by name) and screens over those 15 seconds. `atMs` counts from the hold |
| `item.json` | The screen (its class), the spot in pixels and as a fraction, the length, the build and the review item |

`--notify` sends one line per memo to a Rex block: the item, the screen, the spot, the length, the start of the transcript and the folder. A memo under 1.5 s with no words is a stray hold: it is filed and logged but not announced.

## review.json

```json
{
  "items": [
    {
      "id": "fax-diagram",
      "title": "Fax number diagram",
      "ask": "Does the diagram read as your fax number at a glance?",
      "screen": "FaxScreen",
      "where": "Settings, then Your fax number"
    }
  ]
}
```

`id`, `title` and `ask` are required. `screen` is the class name of the screen the item is about. A memo made there joins the item even if it wasn't chosen. `where` tells the owner how to get there. The kit can't open a screen itself, because most Chess screens need objects only Chess's own screens hold. A new push replaces the list. Done marks stay with the item ids (`files/review/done.txt` on the phone).

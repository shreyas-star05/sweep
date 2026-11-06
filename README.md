# 🧹 Sweep

Tinder for your gallery. Swipe right to keep, left to bin. Free up storage one flick at a time.
Fully offline: the app has **no internet permission**, so nothing ever leaves the phone.

## Install on your phone
1. Open the latest release in this repo (Releases → newest "Sweep build").
2. Download **Sweep.apk** on your Android phone (Android 11 or newer) and open it.
3. Allow "Install unknown apps" for your browser if asked.

Every push to `main` builds a new APK automatically. New builds install over the old one and keep your data.

## How it works
| Gesture / button | What it does |
|---|---|
| Swipe right / ✓ | Keep |
| Swipe left / ✕ | Queue for the bin (sent to Android's recycle bin at the end of the session, 30 days to restore) |
| ↶ | Rewind, unlimited within a session |
| ⏰ Later | Review-later pile |
| 🕓 Delete later | Probably-junk pile, bin it in one go later |
| 💖 / double-tap | Favourite (never suggested for binning) |
| 📁 Album | Moves the file to `Pictures/<album>` so it shows as an album in any gallery |
| Tap a video | Play / pause |

**Smart Sweep** ranks the deck by how likely you are to bin each item. It learns from your swipes on two signals:
- Traits: source app and folder, size, age, video length, blurry, dark, text-heavy, faces, look-alikes.
- Looks: a small on-device picture fingerprint, so things that look like what you binned come up next.

**Look-alikes** groups burst shots and duplicates, pre-selects the sharpest, and bins the rest in one tap.

**No-popup mode** (Android 12+): grant "Media management" so bins and album moves apply without Android's confirmation sheet.

## Build it yourself
Open the folder in Android Studio and press Run, or `./gradlew assembleRelease`.

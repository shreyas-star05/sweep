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

**Pull the rest** deletes a whole event at once. Hold any photo while swiping (or open 🧲 Pull the rest and tap one):
- **Same event**: everything shot around that time, up to a 4-hour gap, plus WhatsApp copies friends sent in the following week that look like it.
- **Looks the same**: matching pictures from any date (same place, chats, documents, repeated forwards).
- Sure matches start ticked, unsure ones don't. Favourites and photos you already kept are never ticked for you.
- **Undo** brings the whole batch back, for as long as it's in the recycle bin.

The first time, Sweep reads your gallery once in the background with a small model built into the app. Mass bins don't teach Smart Sweep.

**Best of me** finds your best photos of yourself. Tap 4 or 5 clear photos of you, alone, and it goes through the gallery once:
- Finds your face, and drops shots that are blurry, dark, cut off, tiny or have your eyes closed.
- Scores the rest on the picture itself (learned from photo contests), sharpness, light, eyes, smile, framing and how far you're turned.
- Shows only the best one of each moment; tap it to see the others. **Just me** or **Anyone with me** is a switch.
- Hearts and "Not this one" move the scoring towards your taste. "Best" means well shot, so treat it as a shortlist.

Faces are kept as numbers in the app's own storage on the phone, and go when you uninstall it.

**Look-alikes** groups burst shots and duplicates, pre-selects the sharpest, and bins the rest in one tap.

**No-popup mode** (Android 12+): grant "Media management" so bins and album moves apply without Android's confirmation sheet.

## Credits
`looks.tflite` is Google's MobileNet V3 Small image embedder from [tflite-support](https://github.com/tensorflow/tflite-support) (Apache License 2.0), run with LiteRT.

Best of me runs four more small models, all offline:
- `faces.tflite`: [YuNet](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet) (MIT)
- `who.tflite`: [MobileFaceNet](https://github.com/sirius-ai/MobileFaceNet_TF) (Apache 2.0)
- `mesh.tflite`: Face Mesh from [MediaPipe](https://github.com/google-ai-edge/mediapipe) (Apache 2.0)
- `taste.tflite`: the aesthetic model of [image-quality-assessment](https://github.com/idealo/image-quality-assessment) by idealo (Apache 2.0)

They were converted to TensorFlow Lite for Sweep; nothing else about them was changed. `bash tests/run.sh` checks the scoring rules.

## Build it yourself
Open the folder in Android Studio and press Run, or `./gradlew assembleRelease`.

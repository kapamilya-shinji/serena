# Kapamilya Serena Guide

Two modules:

- `:guide-core`, a library without a screen. It sees, finds directions, decides what is worth saying, and talks. Everything the guide can do is here.
- `:guide`, the app. A thin shell around the library: buttons, settings, permission, download.

It is an aid. It misses things and mistakes things. It never says that a way is free, and a host must not turn "nothing found" into "nothing there".

## Using the library in another app

`settings.gradle.kts` already includes the module. In the host:

```kotlin
implementation(project(":guide-core"))
```

The host brings ONNX Runtime 1.28.0 itself (`scripts/fetch_ort_java.sh`), as `:app` and `:guide` do. The library adds these permissions to the merged manifest: `CAMERA`, `VIBRATE`, `INTERNET`, `ACCESS_NETWORK_STATE`. It works from Android 8 (API 26). All objects below are created and used on the main thread and cost nothing until they are started.

### Data first

```kotlin
val models = GuideModels(context)              // or GuideModels(context, GuideModels.DETECTOR_ONLY)
if (!models.ready()) {
    // Tell the size (models.missingBytes()); if models.metered(), ask first.
    // Then, off the main thread:
    models.download { percent -> }
}
```

About 85 MB for everything, 15 MB for the detector alone. The files come from the branch `models/serena-guide` at a fixed commit and are checked by SHA-256. **That branch must never be deleted or rewritten**: installed apps download from it. Each app keeps its own copy.

The host also asks for the camera permission, with the reason (`R.string.guide_permission_why`), and shows `R.string.guide_safety_note` before the first use.

### The whole guide, talking

```kotlin
val guide = GuideSession(context, speaker, models = models)
guide.level = ReadingLevel.PEOPLE_AND_BACKGROUND   // PEOPLE, PEOPLE_AND_BACKGROUND, IMPORTANT, ALL; also while running
guide.start()
guide.tell(Side.BEHIND); guide.tellAll(); guide.readWriting(); guide.repeat()
guide.startPanel()                                 // finger reading; stops the guide, and the other way round
guide.stop()
guide.close()                                      // for good
```

`speaker` is a `GuideSpeaker`, four short members. Serena passes her own voice: `speak(text, urgent)`, `busy`, `stop()`, `close()`. While `busy` is true the guide keeps quiet, except for a new danger (`urgent`). `SystemGuideSpeaker` is for apps without a voice of their own.

### Only seeing, the host talks

```kotlin
val engine = GuideEngine(context, models)
engine.level = ReadingLevel.IMPORTANT
engine.onNotice = { notice -> }                    // covered lens, camera taken, hot phone ... these must be told
engine.start()
engine.around()                                    // List<Sighting>, most pressing first; call it when you want to talk
engine.view(Side.LEFT)                             // SEEN_NOW, SEEN_BEFORE, NOT_SEEN
engine.stop()
```

A `Sighting` has `thing`, `direction` (eight directions) and `relativeDeg` (0 = ahead, positive = right), `nearness` (null = cannot tell), `confidence` (0 to 1), `collision` (NONE, IN_THE_WAY, COMING_CLOSER), `inView`, `ageMs`, `text`. `Narrator(level).next(now, sightings)` picks what to say next without repeating itself, and `GuidePhrases` puts it into words in five languages; both are optional.

### Only traffic lights (Serena Map)

```kotlin
val models = GuideModels(context, GuideModels.DETECTOR_ONLY)
val engine = GuideEngine(context, models).apply { detectorOnly = true; useFrontCamera = false }
engine.start()
val lights = engine.around().filter { it.thing == Thing.TRAFFIC_LIGHT && it.inView }
// direction, relativeDeg, confidence
```

There is no colour in it, and there must be no "you can cross" in the words around it. Many lights are missed (see below), so silence does not mean that there is none.

### Good to know

- One camera, one user: when another app takes the camera, the engine stops and gives `CAMERA_TAKEN`. It does not take the camera back by itself.
- Seeing behind with the selfie camera needs CameraX to itself. Set `engine.onlyCameraUser = true` when no other part of the host has CameraX bound at that moment (the engine then calls `unbindAll()` first). Without it, the engine uses the back camera alone after any earlier one-camera use.
- `start()` and `stop()` never throw. Problems come as `GuideNotice`.
- Android gives the camera only to an app in front, or to a foreground service of type `camera` that was started from the front. `:guide` therefore stops, and says so, when it leaves the screen. A host that wants to go on needs such a service.
- CameraX's own colour conversion is not used, because `:app` leaves its native library out. `Picture.fromYuv` does it.

## How it sees

| Part | Model | How often (cool phone) |
|---|---|---|
| Things that move, furniture, traffic lights | D-FINE nano, 640 px | about five times a second at most |
| Stairs, doors, walls, road, pavement, platform | EoMT small, 480 x 640, 8 bit | every 2.5 s, only after moving or turning |
| Writing | PP-OCRv6 small | every 3 s at level ALL, or on request |
| Hand and fingertip | MediaPipe palm and hand landmarks | finger reading only |

Behind: with a phone that can run both cameras at once, the selfie camera sees past the user. Otherwise the guide remembers what it saw while the user turned round, says how old it is, and drops it after a while or after some steps.

Distance is a word (right beside, near, a little ahead, far), guessed from size and from where a thing meets the ground. It is not measured, so no number is spoken. `Sighting.measuredMeters` is there for a depth source later.

Heat: from a battery of 42 °C, or a thermal status of "moderate", the eyes look half as often; from 46 °C or "severe" only the detector is left, slowly, and the user is told.

## Measured

On photos that were not used for training, with the settings the app uses. Things that take up at least 1 % of the picture, traffic lights at least 3 % of its height. "Missed" = it was there and was not named. "Wrong" = named, and not there. **Nothing here was measured on a phone or while walking.**

Fast detector, 1,499 pictures of COCO val2017. Scene model, 556 of them, marked (s).

| | Times there | Missed | Wrong |
|---|---|---|---|
| Person | 1823 | 3 % | 3 % |
| Car, bus, lorry | 455 | 6 % | 9 % |
| Motorcycle | 96 | 7 % | 3 % |
| Bicycle | 162 | 18 % | 10 % |
| Train | 79 | 11 % | 11 % |
| Traffic light | 462 | 29 % | 18 % |
| Chair | 248 | 34 % | 20 % |
| Table | 130 | 26 % | 42 % |
| Bench | 93 | 37 % | 26 % |
| Dog | 69 | 15 % | 14 % |
| Stairs (s) | 174 | 22 % | 19 % |
| Door (s) | 225 | 21 % | 34 % |
| Station platform (s) | 91 | 31 % | 36 % |
| Road (s) | | 15 % | 21 % |
| Pavement (s) | | 30 % | 20 % |
| Railway track (s) | | 14 % | 9 % |
| Water (s) | | 25 % | 11 % |

Stairs, doors and platforms are named already when the model is in doubt (limits 0.10, 0.20 and 0.10 instead of 0.50), because missing them is worse than naming them once too often. Before that, with the same photos, stairs were missed 55 % of the time (wrong 8 %), doors 43 % (16 %), platforms 68 % (19 %). They come with a low `confidence`, the words say "looks like", and the guide looks a second time before it says so. Stairs were named on 3 % of the pictures without stairs, doors on 6 % of those without doors, platforms on 5 % of those without one. These rows are from COCO val2017 (437 pictures for stairs and doors, 641 for platforms) and Open Images (207).

One look on one photo. While walking the guide looks again and again, which should find more, but that is not measured. "Wrong" also counts things that the photos' own notes forgot.

On a desktop processor with two threads: detector about 0.15 s, scene 0.65 s, writing 0.1 to 0.3 s. On the phone, "How is it running" in the app reads out the real times and the battery temperature.

### Finger reading

26 photos of real panels (microwaves, washing machines, remote controls, calculators, telephones), 130 times a finger drawn onto a label, picture shaken, turned and tilted.

| | Times |
|---|---|
| Right name, said plainly | 65 |
| Wrong name, said plainly | 4 |
| Right name, said with "maybe" | 26 |
| Wrong name, said with "maybe" | 18 |
| "Between ... and ..." | 4 |
| "No writing near" | 12 |
| "I cannot see the panel" | 1 |

### Not covered

Single steps, kerbs, holes, wet floors, glass, overhanging branches and signs at head height are not looked for. Poles and lamp posts are not named by the current models.

Tried and left out: training the fast detector further on 14,400 pictures with stairs, doors, lamp posts, bins, wheelchairs and ladders. The new kinds stayed weak (at a usable limit, half or more missed) and some old ones got a little worse.

## Licences

All allow use in this project. D-FINE nano (ustc-community/dfine-nano-coco): Apache 2.0. EoMT small (tue-mps/coco_panoptic_eomt_small_640_2x): MIT, on DINOv2, Apache 2.0. PP-OCRv6: Apache 2.0. MediaPipe hand models, from OpenCV Zoo: Apache 2.0. ONNX Runtime: MIT. COCO annotations: CC BY 4.0. Open Images boxes (tests): CC BY 4.0, pictures CC BY 2.0.

Left out on purpose: Ultralytics YOLO (AGPL), models trained on Cityscapes or ADE20K (no commercial use), and services that need a sign-up.

## Changing things

- Words: the table in `tools/serena-guide/make_strings.py`, then run it. Tagalog and Cebuano are separate columns; keep them apart.
- Models: `tools/serena-guide/publish_models.sh <folder> "message"` adds a commit to `models/serena-guide` and writes the new sizes and checksums into `ModelFiles.kt`.

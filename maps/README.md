# Kapamilya Serena Maps (`com.kapamilya.serena.maps`)

A map app that is used by ear: search, "where am I", "what is around me", and turn-by-turn guidance on foot,
by bicycle and by car. Map data © OpenStreetMap contributors. No account, no API key, no paid service.

There is deliberately no picture of a map. Everything is text and speech, so nothing depends on seeing,
and the OpenStreetMap tile servers are not used at all.

## Rules for this app
- Never say or suggest that it is safe to cross, in any language.
- Traffic signals: only that they are there and about how far ("In about 40 metres there are traffic lights. Please be careful."). Never a colour.
- Say only what the map data says. When the map does not say it (signals, stairs, entrances), say that the map does not say it.
- Directions are relative ("front right") or compass directions. Clock positions are not used (see PROJECT_POLICY.md).
- Tagalog (`values-tl`) and Cebuano (`values-b+ceb`) are never mixed. `SpokenWalkTest.languagesAreNotMixed` checks this.

## Traffic lights: map and camera
The map part works by itself during the guidance. The camera part is a screen of its own (`ui/SignalCameraActivity`), because
Android gives the camera only to an app in front. It uses the detector of `:guide-core` (see `docs/serena-guide.md`),
downloads its data (15 MB) only after asking, keeps the pictures on the phone and stops, and says so, when the screen is left.

- `core/SignalEye` decides what may be said. One picture is never enough. With a mapped light within 80 m in the same
  direction, 3 pictures over 0.6 s are; without one, 6 pictures over 1.5 s with a mean score of 0.60, and then the
  sentence says "maybe".
- The camera cannot measure how far away a light is. A distance is only said when it comes from the map, and it says so.
- "Not found" always comes with "there can still be one". No colour and no "go", in any language: `SignalCameraTest.neverAColourOrGo`.
- Pedestrian lights and car lights are not told apart. The note at the first start says so.

### Measured (December 2026, on a computer, with the real detector, `Surroundings` and `SignalEye`)
None of these pictures is from Japan, and nothing here was measured on a phone. The labels in the videos are ours, by eye.

| Pictures | One picture is enough | As the app does it |
|---|---|---|
| 16 car videos, 46 minutes, UK ([UK-Road-DashCam](https://huggingface.co/datasets/aap9002/UK-Road-DashCam), MIT), without a map | 137 announcements, 95 wrong, 5 unclear | 43 announcements, 5 wrong |
| of these the 4 videos that were not used to choose the limits (country roads without any traffic light) | 12 announcements, all wrong | 2, both wrong (low sun in the lens) |
| places with traffic lights in the videos, as far as any setting found them: 31 | | spoken at 27 |
| 736 photos from the kerb, Shanghai ([PTL](https://github.com/samuelyu2002/ImVisible), MIT), score 0.45 | light missed in 53 of 682 photos; where the crossing had none, 6 of 54 showed car lights | |
| COCO val2017, lights of at least 3 % of the picture height, score 0.45 | 33 % of 462 missed; in 31 of 174 pictures with an answer COCO has no traffic light | |

What was taken for a traffic light: speed cameras and signs from behind, a flashing crossing beacon, low sun in the lens.
The "without maybe" case could not be measured, because it needs a map position for every picture.


## Code
- `core/` plain Kotlin without Android: geometry, routes, Valhalla / OSRM / Overpass answers, and `NavEngine`,
  which decides what is said when. Tested by `NavEngineTest` and `MapDataTest`.
- `net/` the map servers. `nav/` positions, compass, voice and the foreground service. `ui/` the screens.
- `core/SignalEye` and `ui/SignalCameraActivity`: traffic lights with the camera, tested by `SignalEyeTest` and `SignalCameraTest`.
- `Phrases.kt` turns events into sentences in five languages.
- `SpokenWalkTest` runs the real screens and a whole walk on the computer and writes what is said to `build/reports/maps`.
- `LiveServersTest` asks the real servers a few questions, only with `MAPS_LIVE=1`.

## Map servers and their rules (read December 2026)
The list is in `services.json`. The app reads it from the main branch once a day, so a server can be changed or
switched off without a new version.

| Used for | Server | Rules that matter |
|---|---|---|
| Routes | Valhalla on `valhalla1.openstreetmap.de` (FOSSGIS), OSRM on `routing.openstreetmap.de` as a fallback | [At most one request per second, no heavy use, name the app, show the credit and a "fix the map" link](https://routing.openstreetmap.de/about.html). [Published apps are asked to say hello in the Valhalla GitHub Discussions and to send `X-Client-Id`](https://github.com/valhalla/valhalla#demo-server) |
| Search | Nominatim (OpenStreetMap Foundation) | [One request per second **for all users of the app together**, only when the user asks, no search-as-you-type, cache answers, be able to switch servers](https://operations.osmfoundation.org/policies/nominatim/) |
| Around me, crosswalks, stairs | Overpass API | [About 10,000 requests and 1 GB a day; an app for the general public should run its own server](https://dev.overpass-api.de/overpass-doc/en/preface/commons.html) |
| House numbers | The phone's own address search (Android `Geocoder`, mostly Google) | Can be switched off in the settings |

These servers are fine for testing and a small number of users. Before the app is offered to many people, routes,
search and Overpass need a server of our own or routing on the phone.

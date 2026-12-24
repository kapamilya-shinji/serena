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

## Code
- `core/` plain Kotlin without Android: geometry, routes, Valhalla / OSRM / Overpass answers, and `NavEngine`,
  which decides what is said when. Tested by `NavEngineTest` and `MapDataTest`.
- `net/` the map servers. `nav/` positions, compass, voice and the foreground service. `ui/` the screens.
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

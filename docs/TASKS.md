# Nook — task list

Personal Android app to control every smart device at home from one place.
Status: **planning**. Nothing gets built until the go-ahead.

Mockups: https://claude.ai/artifact/AFUMnqe4fK5gs3TCoMKdLj

## Decided

- **Name:** Nook
- **Icon:** concept A "Alcove": arched doorway outline in amber with a warm glowing dot inside, on warm charcoal.
- **Wordmark:** "Nook" in Fraunces 600 (soft serif), amber on dark.
- **Tagline:** "Everything in your nook."
- **TV quick launch:** Penumbra Plus (exact name), YouTube, Spotify.
- **Look:** "Warm dark": warm charcoal background, rounded tiles that glow in the device's real colour when on, controls low on the screen for one-thumb use, night mode that dims and drops blue after 22:00.
- **Platform:** Android only (native Kotlin). Runs on the phone itself; no hub or server at home.
- **Rooms:** devices belong to rooms; the room switcher stays hidden while there is only one (Bedroom).
- **TV (TCL Google TV):** controlled directly over Wi-Fi (Android TV Remote protocol, one-time pairing code). **Power on/off always goes through the HomeMate IR blaster** (reliable from fully off).
- **Scenes:** only **Movie** for now = bulb off, TV backlight on, TV on. No Sleep scene (too situational); everything else manual.
- **Geyser:** "turn off after" timer (15/30/45/60 min), auto-off encouraged.
- **IR honesty:** IR-only devices (fan, TV backlight) show "Last sent · …", never a fake on/off state.

## Devices

| Device | How Nook talks to it | State known? |
|---|---|---|
| Philips WiZ bulb | Directly over Wi-Fi (local) | Yes |
| Tapo P110 plug → **Geyser** (1 plug now, more later; P110 reports power use) | Directly over Wi-Fi after a one-time TP-Link login | Yes |
| TCL Google TV | Directly over Wi-Fi; power via IR | Yes (except power-on) |
| Fan | HomeMate IR blaster (via Tuya cloud) | No: last command only |
| TV backlight LEDs (only on/off set up; defaults to red) | HomeMate IR blaster (via Tuya cloud) | No: last command only |

## Open questions

- [ ] HomeMate: confirm it links to Tuya (Tuya developer account + app-account link). Fallback: re-pair blaster into Smart Life.

## Mockups (v1 complete)

- [x] Home, Bulb, Fan, TV, Night mode, Icon, Wordmark, Palette (v1)
- [x] TV v2: direct control (real on/off, app shortcuts Penumbra Plus / YouTube / Spotify, real volume, keyboard)
- [x] Geyser detail (on/off, auto-off timer, power use if the model reports it)
- [x] ~~TV backlight detail~~: not needed (on/off only, tap the tile)
- [x] Settings (accounts, rooms, night mode time)
- [x] Add device flow
- [x] Movie scene screen

## Build backlog (not started)

1. App skeleton: Kotlin + Jetpack Compose, Nook theme, Home screen with tiles. GitHub Actions builds an installable APK.
2. WiZ bulb: discover, on/off, brightness, white temperature, colour.
3. Tapo P110 plug: login, discover, on/off, live power reading.
4. Google TV: pairing, state, D-pad, volume, app launch, keyboard.
5. HomeMate via Tuya: account link, list remotes, send fan/LED/TV-power keys.
6. "All off" with undo.
7. Scenes: Movie (bulb off, LEDs on, TV on). Custom scenes later.
8. Night mode.
9. Later: home-screen widget, Quick Settings tiles, timers, energy history, more rooms.

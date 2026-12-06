# Nook — task list

Personal Android app to control every smart device at home from one place.
Status: **sunset (2026-12-06)** at the user's request after the 0.2.108 real-device test ("Not working"). Release job removed from CI. The user deletes the 3 GitHub releases (v0.1.103, v0.1.105, v0.2.108) and their tags, and the 4 NOOK_* signing secrets, in GitHub (this session isn't allowed to). Nothing further is planned.

Mockups: https://claude.ai/artifact/AFUMnqe4fK5gs3TCoMKdLj

## Decided

### Brand and look
- **Name:** Nook. **Icon:** concept A "Alcove" (amber arch outline, warm glowing dot, warm charcoal). **Wordmark:** "Nook" in Fraunces 600. **Tagline:** "Everything in your nook."
- **Look:** "Warm dark": warm charcoal, rounded tiles that glow in the device's real colour when on, controls low on the screen for one-thumb use. Night mode: one dimmed, no-blue theme after 22:00.

### Platform and delivery
- **Android only**, native Kotlin + Jetpack Compose. Target phone: Samsung S25 Ultra (One UI 9). Runs on the phone; no hub at home.
- **In-app updater from build 1.** GitHub Actions builds a signed APK on each release; Nook checks GitHub Releases when opened, plus a "Check for updates" button in Settings. Shows what changed, downloads, then Android's Install prompt (one tap; unavoidable for sideloaded apps). First install is manual, once.
- **Signing key** lives in GitHub secrets; the user keeps a backup copy. Losing it = no more updates without an uninstall.
- **Repo is public**: no secrets, keys, logins or home IP addresses are ever committed. Everything sensitive is entered in the app and stored encrypted on the phone (Android Keystore), excluded from backups.

### Device behaviour
- **TV (TCL Google TV):** controlled directly over Wi-Fi (Android TV Remote protocol, one-time pairing code). **Power via the IR blaster**, but only sent when the TV reports off/unreachable, because IR power is a toggle. Quick launch: Penumbra Plus, YouTube, Spotify (step 7 adds picking any installed app). Tile shows "Now playing": the app currently open (app name, not the show title).
- **Fan (IR):** one power *toggle* + direct speed buttons (pressing a speed turns it on at that speed). So:
  - "Fan on" = send last used speed (always lands on).
  - "Fan off" (All off, sleep timer) = send speed 1, then power: guaranteed off from any state (brief blip if it was already off).
  - Fan sleep timer (low priority).
- **TV backlight LEDs (IR):** separate On and Off buttons (red default), so on/off is always exact. Tap the tile; no detail screen.
- **Geyser (Tapo P110 plug):**
  - "Turn off after" 15/30/45/60 min, set **on the plug's own countdown timer** so it fires even if the phone is off or away.
  - Safety cap: always off after 60 min unless the user changes it.
  - Live watts, plus energy and cost: today / this month in kWh and ₹. Default rate ₹5.80 per unit (BESCOM domestic FY 2026-27, from desiutility.com, unverified against the KERC order; excludes fixed charge and surcharges). Editable in Settings.
  - No schedules (user's hours vary).
- **IR honesty:** the fan shows "Last sent · …", never a fake on/off state.
- **Scenes:** only **Movie** = bulb off, LEDs on, TV on (power only if it's off). Hard-coded; no scene editor in v1.
- **All off:** bulb, geyser, TV (if on), LEDs (exact Off), fan (speed 1 + power). With undo.

### Reliability
- Optimistic UI: tile changes on tap; if the device doesn't confirm in ~2 s it reverts and says "Couldn't reach …".
- Devices tracked by hardware ID (MAC / device ID), not IP, and rediscovered if the address changes. Router IP reservation: not needed.
- HomeMate: try **local** Tuya control (device key fetched once from Tuya cloud) first; Tuya cloud as fallback.
- Off home Wi-Fi: local-only tiles grey out "Not on home Wi-Fi". Remote control via cloud where possible (see backlog).
- "Copy debug log" in Settings for remote debugging.
- Debug-only fake devices so every screen can be tested without hardware; a short real-device checklist per release.
- One module per brand, isolated, so a vendor firmware change only breaks one part.
- No background polling; talk to devices only when the app, widget or a Quick Settings tile is used.

### Rooms and setup
- Rooms exist in the data model; no room UI until a second room exists (Bedroom only now).
- First-run setup wizard (link TP-Link, link Tuya/HomeMate, pair TV, find bulb); re-runnable from Settings. Replaces a full "add device" screen for v1.

## Devices

| Device | How Nook talks to it | State known? |
|---|---|---|
| Philips WiZ bulb | Directly over Wi-Fi (local UDP) | Yes |
| Tapo P110 plug → **Geyser** (1 now, more later) | Directly over Wi-Fi after a one-time TP-Link login | Yes, plus live watts and energy history |
| TCL Google TV | Directly over Wi-Fi; power via IR when off | Yes |
| Fan | HomeMate IR blaster (Tuya local, cloud fallback) | No: last command only |
| TV backlight LEDs (red) | HomeMate IR blaster (Tuya local, cloud fallback) | Exact on/off commands, state assumed |

## Open questions

- [x] HomeMate: the HomeMate app **can't** link to a Tuya developer project (its scanner doesn't accept the authorization QR). Done instead: blaster re-paired into **Smart Life**, remotes added there (Fan first), Smart Life account linked to the Tuya project (India data center); new remotes sync automatically.
- [ ] HomeMate local control: does its firmware allow it? Answered by trying during step 6.

## Mockups (v1 complete)

- [x] Home, Bulb, Fan, TV v2, Night mode, Geyser, Movie, Add device, Settings, Icon, Wordmark, Palette
- [ ] Update after decisions above: Geyser energy/cost section and safety cap; TV "Now playing"; widget and Quick Settings tiles; first-run setup wizard; Settings → electricity rate, debug log.

## Build plan

Each step ends with a release the user installs through the in-app updater and tests with a short checklist.

> Steps 2–5 shipped together in Nook 0.1.105 ("0.2"). Version numbers still read 0.1.x; switch the release tag/version name to 0.2.x next build.

1. ✅ **Foundations** (released 0.1.103): project skeleton, Nook theme and icon, Home with tiles on fake devices, encrypted settings store, debug log, GitHub Actions signed build + Release, **in-app updater**. Needs: signing key in GitHub secrets.
2. ✅ **WiZ bulb:** discover, on/off, brightness, white temperature, colour, presets.
3. ✅ **Tapo P110 / Geyser:** TP-Link login, discover, on/off, live watts, on-plug countdown timer + 60 min safety cap, energy + ₹ cost.
4. ✅ **Google TV:** pairing code, real on/off, Now playing, D-pad, volume, keyboard, app shortcuts.
5. ✅ **Widget + Quick Settings tiles:** home-screen widget (required) with tiles; QS tiles for Geyser, TV power, Bedside bulb (Fan joins with step 6).
6. ✅ **HomeMate via Tuya:** guided Tuya developer setup (via Smart Life), account link, list remotes, **cloud control for now (local Tuya control still to do)**, fan (speeds, safe off) and LEDs (on/off), TV power fallback.
7. ✅ **TV debugging-port link** (optional extra on top of the TV Remote driver; same access Afterglow uses). Nook connects to the TV's debugging port 5555 on the home Wi-Fi (dadb; USB debugging on, "Always allow" Nook's key once on the TV; key stored encrypted on the phone).
   - **Exact off:** `KEYCODE_SLEEP` (only ever turns the TV off). Used by All off and Movie.
   - **App picker:** list installed apps, choose shortcuts (Penumbra Plus picked from the list; replaces "learn the open app"), launch any app by package.
   - **Real Now playing:** title and play/pause from the TV's media sessions, not just the app name.
   - **Typing** into any app's search box (`input text`, small throttled chunks, like Afterglow).
   - If debugging gets switched off (firmware updates do this), say so clearly and fall back to the TV Remote driver. Power-on still via IR / TV Remote.
   - Note: anyone on the home Wi-Fi can *ask* for debugging access; the TV must allow each device. Same exposure as Afterglow's takeover.
8. ✅ **Movie scene and All off** (with the safe-toggle logic above) + undo (8 s snackbar; restores only what changed, only where exact). Code: `app/nook/scenes/`.
9. ✅ **Night mode** + first-run setup wizard polish.
10. **Away from home:** Geyser via TP-Link cloud, fan/LEDs/TV power via Tuya cloud. Bulb and TV direct controls stay home-only.
11. **Small extras:** fan sleep timer; TV sleep timer from the phone, combined with the fan's into one bedtime action (needs step 7).

**Later / parked:** scene editor, room UI, schedules, phone volume keys for the TV.

## Afterglow (the user's TV launcher, repo aviato28/afterglow) — later, changes on the Afterglow side

Afterglow's phone companion (QR + local web server) is being scrapped, so Nook does **not** depend on it; step 7 talks to the TV's debugging port directly. These ideas need Afterglow itself to change, and are parked until the Tuya step (6) lands:
- **Room controls from the TV remote:** Bulb and Movie tiles in Afterglow's quick panel; a learned remote button runs Movie. WiZ is plain local UDP, so Afterglow can drive the bulb itself; LEDs/fan would need Tuya on the TV too (heavier).
- **Automatic cinema lighting:** when playback starts on the TV, dim the bulb (and LEDs on). Lives in Afterglow, because Nook does no background work.
- **Shared sleep timer:** Afterglow's TV sleep timer and Nook's fan timer end together.

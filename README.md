# Cadence

An offline music player and DJ app for Android, built with Jetpack Compose and Media3.
Your music never leaves your phone. The app has no ads, no account and no tracking.

**Current version: 1.8.1**

---

## Contents
- [Music player](#music-player)
- [DJ decks](#dj-decks)
- [Auto DJ](#auto-dj)
- [Listening modes](#listening-modes)
- [Visualizer](#visualizer)
- [Radio](#radio)
- [Make it yours](#make-it-yours)
- [Android Auto](#android-auto)
- [Get the APK](#get-the-apk)
- [Community themes](#community-themes)
- [Build and signing](#build-and-signing)

---

## Music player
- **Library:** songs, albums, artists, genres and a folder tree, with sorting and a fast-scroll thumb.
- **Now playing:** a modular player screen (see [Make it yours](#make-it-yours)), precise seek bar, song info, and favourites.
- **Equalizer:** a 5+ band EQ with a live curve, 12 presets, bass boost, surround (virtualizer) and loudness.
- **Playlists:** create, rename, delete and drag to reorder; add songs with a searchable picker; save the queue as a playlist.
- **Smart lists:** Favorites, Recently added, Recently played, Most played and Not played.
- **Queue:** drag to reorder, remove songs, or jump to any song. You can sort it by title, artist, album, length, random or **harmonic order** (by key and tempo).
- **Search** across songs, albums and artists. It ignores accents.
- **Other playback tools:** a sleep timer with fade-out, playback speed, play next and add to queue.
- **Volume levelling:** optional loudness normalisation keeps every song at a similar volume.
- **Crash details:** if the app ever crashes, it saves the details on your phone only. You can share or delete them under **Settings → Data**.
- **System controls:** notification, lock-screen and Bluetooth controls. The app resumes your last queue.
- **If a song can't play,** the app says why in plain language and moves on to the next one.
- **Formats:** plays MP3, AAC/M4A, **FLAC**, **WAV**, OGG, Opus, AIFF and more. It also handles "Open with" from file managers.

## DJ decks
A full-screen, landscape two-deck setup in a **Neon Club** style, laid out like a rekordbox performance screen. Open it from **More → DJ decks**.

| Section | What you get |
|---|---|
| Deck info | Title and artist (tap to load), tempo with pitch %, **key in its Camelot colour** with a dot showing how well it mixes with the other deck, a **phrase countdown** (e.g. "DROP 7.3" bars.beats to the next drop), and remaining time that flashes red in the last 30 seconds |
| Waveforms | Two large waveforms drawn like the Auto DJ screen (lows in the middle, mids and highs outside, 8-bar phrase lines), stacked on the same time scale with a **phase meter** between them so you can see the beats line up. **CLEAN** white or rekordbox-style **3-band colours** (blue lows, orange mids, white highs), hot-cue flags, loop region and memory cue. **Pinch to zoom**, double-tap to reset, drag to nudge (playing) or scrub (paused). Drawn from 100 slices a second, so single kicks and hats stay sharp when zoomed in. Above and below, a phrase-coloured overview of the whole track; tap it to jump |
| Decks | Jog wheels with spinning artwork, a position ring with loop arc and cue marker that flashes red near the end. Turn a jog while playing to nudge, while paused to scrub. Play, CUE (CDJ-style), pitch fader (±4 / 8 / 16 %) and SYNC (tempo + beat phase). A synced deck **stays locked** to the other one until you touch its jog, waveform or pitch, and SYNC also matches half and double tempo (e.g. 87 with 174 BPM) |
| Scratching | With **VINYL** on, the platter behaves like a record: touch it and the sound stops, move it and the song plays forwards or backwards at the speed of your hand, let go and it spins back up. A hard flick back gives a **backspin**. The rim still nudges. With **slip** on, letting go returns to where the song would have been. Scratches go through the deck's EQ, filter, echo and faders |
| Performance pads | 8 pads per deck with five modes: **Hot Cue** (A–H, saved per song; set automatically and labelled by phrase: START, BUILD, DROP, BREAK, OUTRO), **Beat Loop** (¼ to 32 beats), **Beat Jump** (±1, 4, 16, 32), **Roll** (1/16 to 8, with slip) and **Key Shift** (−3 to +3, original, match) |
| Loops | **Seamless, sample-accurate loops** that stay on the beat of a synced deck: no gap on repeat and no drift. CDJ-style auto loop (½ · LOOP n · ×2). Without slip, leaving a loop plays on from where you are; with slip, it jumps to where the track would have been |
| Modern features | **Key sync** (press again for the original key), **slip mode**, **quantize**, a **smart crossfader** (swaps bass and filters the outgoing deck) and a **cut** curve for scratch-style mixing |
| Mixer | 3-band EQ with full kill, filter (low-pass ↔ high-pass), channel faders, level meters, quick **INST / VOX** stems (an approximation based on stereo placement and frequency, not AI separation), and **Beat FX** echo per channel with beat length (¼ to 1) and depth |
| Loading | Tap a deck's title. **MATCHES** suggests songs whose key and tempo fit the other deck |

When you leave the decks, a song playing on deck B moves to the main player without a gap.

## Auto DJ
Mixes your queue like a DJ:
- **Beat-matched transitions:** tempo-matched (pitch kept), beat-aligned and phrase-aware (starts on 8-bar boundaries).
- **Analysis on the phone:** BPM, musical key (Camelot), intro and outro, sections and a waveform for each song, computed offline. The beat grid follows kicks, snares and chord changes, so off-beat hi-hats and bass don't throw it off.
- **Transition styles:** Auto, Blend, Bass swap, Filter sweep, Echo out and Cut.
- **Manual control:** mix now, extend by 8 bars, skip, or take over the crossfader.

## Listening modes
One tap changes the queue, the screen layout and how playback behaves. Tap the mode again to get your own settings back. Nothing is based on location or sensors.

| Mode | What it does |
|---|---|
| Sleep | Calm songs, the volume slowly lowers, then playback stops |
| Walk | Steady tempo, big controls, a long queue that never runs out |
| Gym | High energy, intros skipped, no gaps |
| Drive | Familiar songs, huge buttons, even loudness, Android Auto |
| Focus | Smooth energy, no loudness jumps, long blends |
| Party | DJ mixing in harmonic order; the music never stops |

## Visualizer
**MilkDrop**, the classic Winamp visualizer, rendered by [Butterchurn](https://github.com/jberg/butterchurn) (MIT) with its community preset packs, hundreds of presets in all.
- **Reacts to the music:** it uses the audio the app is playing, with no microphone needed.
- **Preset changes:** presets change automatically every 15 s to 2 min, or with every new song. Double-tap for a random preset.
- **Choosing presets:** mark favourites, show favourites only, or search the full list.
- **Quality:** Battery saver, Balanced or Sharpest.

## Radio
- **DI.fm:** all channels, using your own DI.fm Premium listen key (enter it in the Radio tab).
- **SomaFM:** all channels.
- **World:** search thousands of stations through radio-browser.info.

## Make it yours
- **Modular player:** move, resize (S / M / L / XL), hide and configure each part of the player: artwork, title, BPM & key, live spectrum, action buttons, seek bar, playback buttons, up next and modes.
- **Playback buttons you choose:** pick which buttons appear and in what order (previous, next, ±10/30 s, shuffle, repeat, EQ, sleep, DJ, visualizer, speed…).
- **Animated artwork:** still, breathes with the beat, slow zoom, or spinning vinyl.
- **Home dashboard:** rearrange and resize widgets: now playing, modes, shortcuts, recent, favorites, on repeat, recently added and stats.
- **Ready-made layouts:** Standard, Headphones, Home listening and Driving.
- **Tab bar:** choose which tabs show and their order.
- **Gestures:** assign swipes, double-tap and long-press on the player.
- **Button styles:** Minimal, Neon, Solid, Glass and Hi-Fi. Each restyles the play button, controls, seek bar, tab bar and artwork; Hi-Fi adds hardware keys, amber LEDs and an LCD title.
- **Themes:**
  - **AMOLED black** or dark grey background.
  - **Dynamic accent colour:** a fixed colour, from the album art, or from your wallpaper (Android 12+).
  - Share or import a theme, or a whole layout, as text.

## Android Auto
Browse Listening modes, Shuffle all, Favorites, Recently played, Playlists, Albums and Artists, and search by voice, from your car's screen.
Because the APK isn't installed from the Play Store, turn on **Unknown sources** in Android Auto's developer settings first. To find them, open Android Auto settings and tap *Version* 10 times; the developer settings are then in the ⋮ menu.

## Works with other apps
Cadence's media session lets other apps show and control what's playing, for example the Road Buddy navigation app.
- Songs: play, pause, next and previous, plus title, artist and artwork.
- Radio: other apps can switch to the previous or next station with the custom session commands
  `com.cadence.player.NEXT_STATION` and `com.cadence.player.PREVIOUS_STATION`.
- Radio song: the song a station is playing (from its stream title) is sent to connected apps with
  `com.cadence.player.RADIO_NOW_PLAYING_CHANGED`, and can be asked for with `com.cadence.player.GET_RADIO_NOW_PLAYING`.
  Both carry it under the `com.cadence.player.RADIO_NOW_PLAYING` key.

## Get the APK
Every push to `main` builds a signed release APK with GitHub Actions.
1. Open the [**Releases**](../../releases) page and download the latest `Cadence-N.apk`.
2. Open it on your phone and allow installs from your browser when asked.
3. New versions install over the old one, and your playlists and settings are kept.

To try it on a PC, run the same APK in an Android emulator (Android Studio's emulator, or BlueStacks). Drag the APK onto the emulator window to install it.

## Community themes
Themes in [`themes/index.json`](themes/index.json) appear in the app under **More → Themes & layout → Community themes**.
To add yours, tap **Share theme** in the app, add the JSON to that file and open a pull request. The [themes README](themes/README.md) lists the fields.

## Build and signing
- **Requirements:** Kotlin 2.0, Android Gradle Plugin 8.7, compile SDK 35, target SDK 34, minimum SDK 26 (Android 8.0).
- **Building:** open the project in Android Studio and press **Run**, or run `./gradlew assembleRelease`.
- **Checks:** every build first runs automatic tests for loops, sync, key matching, beat detection and waveforms. Each new build is then tried on an Android emulator, and its screenshots and report go to the `test-screenshots` branch.
- **Signing:** release builds are signed with a key kept in two repository secrets, never in the code: `CADENCE_KEYSTORE_BASE64` (the keystore, base64-encoded) and `CADENCE_KEYSTORE_PASSWORD`. Local builds without them are signed with the Android debug key.

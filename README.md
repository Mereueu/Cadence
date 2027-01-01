# Cadence

An offline music player and DJ app for Android, built with Jetpack Compose and Media3.
Your music never leaves your phone. The app has no ads, no account and no tracking.

**Current version: 2.2.3**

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
- **Afterglow look:** the album cover glows softly behind every screen, five labelled tabs (Home, Library, Player, DJ, Search), and a mini player whose cover grows into the full player.
- **Now playing:** the song's own waveform is the seek bar, with BPM and key. Swipe the player down to close it. You can also build your own player screen (see [Make it yours](#make-it-yours)).
- **Equalizer:** a 5+ band EQ with a live curve, 12 presets, bass boost, surround (virtualizer) and loudness.
- **Playlists:** create, rename, delete and drag to reorder; add songs with a searchable picker; save the queue as a playlist.
- **Smart lists:** Favorites, Recently added, Recently played, Most played and Not played.
- **Queue:** drag to reorder, remove songs, or jump to any song. You can sort it by title, artist, album, length, random or **harmonic order** (by key and tempo).
- **Lyrics** that follow the song: from the song itself, from an `.lrc` file, or typed in by you. Tap a line to jump there. Looking them up on [lrclib.net](https://lrclib.net) is optional and off until you turn it on; only title, artist, album and length are sent.
- **Song info editor:** title, artist, album, genre, year, track number and cover, saved in the music file itself. Cadence changes a copy, checks it, and only then replaces the original.
- **Home Screen widget** in two sizes, with cover, playback buttons and favorite.
- **Backup and restore:** playlists, favorites, play counts, hot cues, lyrics, layout and settings in one file. Restoring adds to what is there. Your DI.fm key is left out.
- **Search** across songs, albums and artists. It ignores accents.
- **Other playback tools:** a sleep timer with fade-out, playback speed, play next and add to queue.
- **Volume levelling:** optional loudness normalisation keeps every song at a similar volume.
- **Crash details:** if the app ever crashes, it saves the details on your phone only. You can share or delete them under **Settings → Data**.
- **System controls:** notification, lock-screen and Bluetooth controls. The app resumes your last queue.
- **If a song can't play,** the app says why in plain language and moves on to the next one.
- **Formats:** plays MP3, AAC/M4A, **FLAC**, **WAV**, OGG, Opus, AIFF and more. It also handles "Open with" from file managers.

## DJ decks
A full-screen, landscape two-deck setup: moving waveforms across the top, a **blue deck A** and a **green deck B** with big metal platters, and large PLAY, CUE and SYNC keys. Open it from the **DJ** tab or **DJ decks** on Home.

Tabs along the bottom open the rest without hiding the waveforms, the keys or the crossfader.

| Section | What you get |
|---|---|
| Deck info | Title and artist (tap to choose a song), a **phrase countdown** (e.g. "DROP 7.3" bars.beats to the next drop), the **key** (red when it clashes with the other deck) and the time left, flashing red in the last 30 seconds |
| Waveforms | Both songs on the same time scale, bass inside and treble outside, with a **gauge** between them showing how the beats line up. Three colour schemes. Drawn from 100 slices a second, so single kicks and hats stay sharp. **Pinch to zoom**, double-tap to reset, drag to nudge (playing) or scrub (paused). Below, the whole song with its phrases in colour; tap it to jump |
| Platters | With **VINYL** on, the platter behaves like a record: touch it and the sound stops, move it and the song plays forwards or backwards at the speed of your hand, let go and it spins back up. A hard flick back gives a **backspin**. The rim nudges. With **slip** on, letting go returns to where the song would have been. Scratches go through the deck's EQ, filter, echo and faders |
| Deck controls | 3-band EQ with full kill, tempo fader (±4 / 8 / 16 %), volume, PLAY, CUE (CDJ-style), quantize and SYNC (tempo and beat). A synced deck **stays locked** to the other until you touch its platter, waveform or tempo. SYNC also matches half and double tempo (87 with 174 BPM) |
| Loops | **Seamless, sample-accurate loops** that stay on the beat of a synced deck: no gap on repeat and no drift. Always on screen: ½ · loop · ×2 |
| Songs tab | **Good matches** for the song that is playing (by key and tempo), all songs, favorites and recently added, each with BPM, key and **A / B** buttons to load it. Plus search |
| Hot cues, Loops, Rolls, Jump, Key | 8 big pads per deck: hot cues A–H (saved per song; placed and named automatically: START, BUILD, DROP, BREAK, OUTRO), loops from ¼ to 32 beats, rolls from 1/16, beat jump ±1 to 32, and key shift −3 to +3 or matched to the other deck (press again for the original key) |
| FX tab | Beat-synced **echo** with length and depth, **filter**, **slip**, and quick vocals-only / music-only (an approximation based on stereo placement and frequency, not AI separation) |
| REC | Records what you hear, scratches and effects included, and saves it as an M4A in **Music/Cadence mixes**, with a track list. Listen again under **Library → My mixes** |
| Visuals | The [visuals](#visualizer) play between the decks and follow both songs. Tap for another one, hold to switch them off |
| Crossfader | **Smart fade** swaps bass and filters the outgoing deck; **Fast cut** opens at once, for scratching |

When you leave the decks, a song playing on deck B moves to the main player without a gap.

## Auto DJ
Plays your queue as one continuous mix.
- **Lines up the next song first.** It runs along unheard until its beats sit exactly on the beats of the song you hear, checked against the real kicks in both songs. Only then does the mix begin.
- **Mixes with the EQ, like a DJ.** The highs and mids of the song that leaves go down while those of the new one open up, and the bass changes hands on the bar, so there is never a double bass.
- **Picks the right place.** Mixes start on a phrase, and the bass of the next song arrives just when it is handed over. Cadence compares many possible places, so that the music never thins out during a mix.
- **Never stops the new song.** The player that brought it in simply plays on with the rest of your queue.
- **Knows when not to blend.** Songs too far apart in tempo change with an echo on the bar. Songs whose keys clash keep their melodies apart.
- **Evens out** the loudness between two songs, and lets the tempo drift back to normal afterwards, too slowly to notice.
- **Transitions:** Auto, Smooth EQ, Bass swap, Filter sweep, Echo out, Cut. Mixes of 4 to 32 bars, tempo matching up to ±12%.
- **Live controls:** Mix now, +8 bars, Skip, and a crossfader you can take over at any time.

### Auto mix
Choose up to 200 songs, one by one or a whole playlist. Cadence listens to them and finds the best order by key, tempo and energy, then mixes them. Choose how the energy moves (build up, waves, steady, wind down), set the first song, take songs out, and play the mix or save it as a playlist.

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
Three kinds of visuals, all moving to the music the app is playing, with no microphone needed:
- **MilkDrop**, the classic Winamp visualizer: hundreds of community presets, rendered by [Butterchurn](https://github.com/jberg/butterchurn) (MIT).
- **Fosfora:** 15 visuals from [Fosfora](https://github.com/kevinraymond/fosfora) by Kevin Raymond (MIT or Apache-2.0), translated to WebGL with `scripts/fosfora-convert.py`.
- **Your own:** add GIFs, pictures and MP4 or WebM videos. They pulse with the beat.

Show all of them or one kind only. They change by themselves every 15 s to 2 min, or with every new song; double-tap for a random one. Mark favorites, search the full list, and choose between Battery saver, Balanced and Sharpest.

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
- **Looks:** Afterglow is the standard look. The classic styles Minimal, Neon, Solid, Glass and Hi-Fi are under **Themes & layout**, with the compact icon tab bar. Each restyles the play button, controls, seek bar, tab bar and artwork; Hi-Fi adds hardware keys, amber LEDs and an LCD title.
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
- **Checks:** every build first runs automatic tests for loops, sync, key matching, beat detection, waveforms, recording, lyrics and backups. Each new build is then tried on an Android emulator, and its screenshots and report go to the `test-screenshots` branch.
- **Libraries:** song info is read and written with [JAudiotagger](https://www.jthink.net/jaudiotagger/) (LGPL).
- **Signing:** release builds are signed with a key kept in two repository secrets, never in the code: `CADENCE_KEYSTORE_BASE64` (the keystore, base64-encoded) and `CADENCE_KEYSTORE_PASSWORD`. Local builds without them are signed with the Android debug key.

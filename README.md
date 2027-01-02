# Handheld Studio

Your handheld's photos, songs and saves on your Android phone.

- **Game Boy Camera:** get the photos off, keep them, edit, print, and put them back on the cartridge
- **LSDj:** play, edit and back up your songs, and add your own sample kits
- **DSi and 3DS:** their photos, and the 3DS's 3D photos and videos, from the SD card or over Wi-Fi
- **Other Game Boy games:** back up and restore their saves

![The cartridge's photos, the library, one photo, and joining a panorama](docs/app.png)

*(The photos in these pictures are made up.)*

## What you need

- An Android 10+ phone
- **For cartridges:** a **GBxCart RW** (v1.4 or newer) with [Lesserkuma's firmware](https://github.com/Lesserkuma/FlashGBX) and a USB OTG cable. FlashGBX on a computer installs the firmware. GBFlash and Joey Jr should work too, but nobody has tried them yet. No reader? Backups (`.sav`) work too
- **For LSDj:** your own LSDj game file (`.gb`), to play and edit songs
- **For DSi and 3DS:** the console's SD card in the phone or a card reader, or a New 3DS or homebrew 3DS on the same Wi-Fi
- **For an EZ-Flash Junior** with firmware 6, **or an EverDrive GB** (the first one, or a copy of it): their SD card is read and written straight through the reader. Slow, but handy without a card reader
- **For an Analogue Pocket:** its SD card, for screenshots, Game Boy Camera photos and LSDj songs (new, not tried with a real one yet)

## Start

1. Install the APK from [Releases](../../releases/latest). It updates itself after that.
2. Plug in the reader with a cartridge in it, and allow USB. Or open a backup, a DSi or 3DS photo or your LSDj game file with **Open a file…**. No reader yet? **Try sample photos** shows what it does.
3. What's on it appears. Tap a photo to view, save or share it. Hold one and slide to pick more.

**Coming from GBCam 0.5.4 or older?** In the old app, Settings → Version & backup → Back up. Then Restore… in this one.

## What it does

**Game Boy Camera**
- **Photos:** all 30, the Game Face, deleted photos and ones the camera just wrote over. Save or share them up to 10× with sharp pixels, in any palette, frame or border, and in the shape a post or story wants (square, 4:5, 9:16, 3:2: filled out round it, never cut). Palettes from Lospec links, .hex, .pal and .gpl files.
- **The camera's album:** delete, recover and undo; put photos back on the cartridge; write comments and hotspots; turn any picture into a camera photo.
- **Library:** keep photos on the phone, so you can empty the cartridge and shoot again. Search, tags, favorites, and a bin with undo.
- **Combine:** color from red, green and blue filter shots, HDR, panoramas, montages, contact sheets, GIFs and MP4s. All can be edited or split again later. GIFs open as animations too.
- **Draw:** full screen, laid out like Mario Paint: pen, spray, lines, rectangles, circles, fills, eraser, text and stamps, on a photo, a border of your own or a blank sheet. In the photo's four shades, or in any color with the color picker. Copy or cut out a piece, turn it, keep it as a stamp of your own. Stamps snap to the middle and the edges, show how far they are from each edge while you move them, and the arrows move them a pixel at a time. Open your own Mario Paint game file and its music plays while you draw (or pick the theme's own music, or none). Turn your phone on its side for more room, here, in the Mario Paint song editor and in LSDj.
- **Live camera:** see what the camera sees, on your phone. Take pictures, HDR and time-lapses, or stream it to OBS.
- **Print:** Brother QL and PT label printers and the Epson TM-T70II, over Wi-Fi or USB, calibrated for your paper. Only the QL-710W has been tried so far.
- **gb-printer-web:** export to it and import from it.
- **Mario Paint:** open its save (.srm or .sav, from a flash cart or emulator) to get the drawing, the animation and the song. Play and export songs (M4A, WAV, MIDI), or make your own on a staff and put them into your save: it works right away on instruments of our own. Drag a note up or down to change its pitch. Open your own game file for the game's instruments and its four songs, and to use its stamps, letters, colors and fill patterns in Draw, its font in Retro mode and its coloring pages. Both are found on an SD card too. Photos and animations also go the other way, into the save you open (the old one is kept in Download). An animation can take a song along when you save it as a video. Its pictures have their own tab in the Library.

**LSDj**
- List, save, add, rename and delete songs on the cartridge, a backup or a flash cart's SD card. **Save to** puts a song back on the cart, the card or a file.
- Play them as LSDj does, and save them as M4A, WAV, MIDI, a hUGETracker song or one file per channel.
- Run your own LSDj in the app with on-screen buttons, and edit songs as on the console. Its controls are a tap away, with optional shortcut buttons (copy, paste, clone, solo…) and each channel's wave under the screen: tap one to mute it, hold it for only that one.
- **Play LSDj with real buttons:** a game controller or keyboard, over Bluetooth or USB, with every button where you want it.
- **Go back** to how your song was a few minutes ago, when you've deleted the wrong thing.
- Record a set as one file, or every channel as its own.
- **MIDI into LSDj** over USB: set its SYNC to MIDI to follow a clock, or to KEYBD to play notes (new, not tried with real gear yet).
- Record a set, and hear it back before you save it.
- Put your own samples into its kits, from a sound file or the microphone.
- Bring back deleted songs and repair damaged saves.
- **Remix or join songs:** pick one or more (GBS, VGM, hUGETracker, Trackerboy, Furnace, MIDI or LSDj), put them in order, cut out the parts you want, leave out channels you don't need and listen. It becomes one new LSDj song, and the app shows how much space is left in it. Needs your own LSDj 9.4. Samples stay behind.
- **New LSDj save:** any LSDj song in a save of its own, for a cart or emulator.
- **LSDj copies** (off by default, Settings → Songs): copy, rename, delete or update the LSDj files on a flash cart's SD card, for carts that keep one save per game.

**More music**
- Read Carillon's songs from its cartridge or its save, and keep them as GBS files.
- Play GBS files, VGM files (.vgm, .vgz: DefleMask and others make them), hUGETracker songs (.uge, also GB Studio's), Trackerboy songs (.tbm) and Furnace songs for one Game Boy (.fur), from the phone, an SD card or a zip, and save them as M4A, WAV, MIDI, GBS, one for hUGETracker or one file per channel.
- Open MIDI files as Game Boy songs, or play your own on a MIDI keyboard over USB, keep it and remix it (new, not tried with a real keyboard yet).
- Game soundtracks in a zip play in the album's order, with the names from its .m3u lists.

**Player**
- Shuffle, repeat, one album only, favorites and playlists, a sleep timer, and how often a song loops before the next one. It keeps playing in the background, with Android's own controls.
- **Sound:** take the sharp edge off, turn channels off, or play them on a piano, music box, flute, strings, organ, guitar, bass or drums. It's in what you save, too.
- **Scope:** see what each channel does while it plays. Tap a wave to mute it, hold it to hear only that one.

**DSi and 3DS**
- 3D photos and videos as a wiggle, for VR, cross-eyed, a 3D TV or 3D glasses.
- Read them off the SD card, or over Wi-Fi from a New 3DS or a 3DS with homebrew.
- Take your own 3D photos with the phone, and put any 3D picture on the card for a 3DS to show.

**And**
- Open, edit and write back `.sav` backups; back up and restore other games' saves; back up a nanoloop one, two or mono (new, not tried on a real one yet); back up the whole app. If your phone backs up to your Google account, Android takes Handheld Studio along by itself (up to Android's 25 MB per app: game files and 3D copies stay out) and puts it back on a new phone.
- Eight languages: English, Spanish, Dutch, German, French, Portuguese, Italian and Japanese.

The Songs page shows up once you've opened a song, or your LSDj or Mario Paint game file, and 3D photos once you have some. There's more to find.

## Is it safe?

Before it changes anything, Handheld Studio checks that the cartridge still holds what's on screen, and it reads back what it wrote. Deleting can be undone, like on the camera. Erasing everything can save a backup first.

## Something not working?

- **Nothing happens when you plug in:** check that OTG is on, and that the reader has Lesserkuma's firmware.
- **Reading stops or looks wrong:** clean the cartridge's contacts, or turn off **Fast reading** in Settings → Cartridge.
- **Live camera stays off:** it needs a GBxCart RW with firmware L16 or newer.
- **A Brother QL shows up as a drive:** turn off its Editor Lite button.

## Help wanted

Got one of these? Open an issue.

- **GB Operator:** a recording of its USB traffic, or one to borrow.
- **Bluetooth photo and label printers:** someone to test with.
- **Translations:** native speakers to read [words.txt](app/src/main/assets/words.txt), one line per text. New languages are welcome too.

## Build

```
./gradlew assembleRelease
```

## Credits

GPL-3.0, like [FlashGBX](https://github.com/Lesserkuma/FlashGBX) by Lesserkuma: the USB protocol, save layout, palettes, reading Game Boy Advance cartridges and the FlashGBX frame come from it. [jCIFS](https://www.jcifs.org) (LGPL-2.1) reads a New 3DS over Wi-Fi. LSDj song handling follows [liblsdj](https://github.com/stijnfrishert/libLSDJ) (MIT) by Stijn Frishert, and its sample kits [LSDPatcher](https://github.com/jkotlinski/lsdpatch) (MIT) by Johan Kotlinski and Florian Dormont. MIDI goes into LSDj the way [Arduinoboy](https://github.com/trash80/Arduinoboy) by Timothy Lamb (trash80) sends it. The Game Boy sound chip that plays the songs is a port of [SameBoy](https://github.com/LIJI32/SameBoy)'s (Expat/MIT) by Lior Halphon. GBS files are read the way [gbsplay](https://github.com/mmitch/gbsplay) by Tobias Diedrich and Christian Garbs does. hUGETracker songs play as [hUGEDriver](https://github.com/SuperDisk/hUGEDriver) plays them, and are read as [hUGETracker](https://github.com/SuperDisk/hUGETracker) reads them, both by SuperDisk (public domain). How [nanoloop](https://www.nanoloop.com), by Oliver Wittchow, keeps its music was worked out from its own update files; none of it is in here. Carillon, by Aleksi Eeben, is played by the player in its own save, called [as its manual says](https://gbdev.gg8.se/files/musictools/Aleksi%20Eeben/). How an EZ-Flash Junior reads its SD card comes from [ezgb](https://github.com/lukesau/ezgb) by lukesau. What an Analogue Pocket keeps where on its card comes from [Analogue's own docs](https://www.analogue.co/developer/docs) and [pocket-sync](https://github.com/neil-morrison44/pocket-sync) by neil-morrison44. VGM files are read as [their specification](https://vgmrips.net/wiki/VGM_Specification) says. [Trackerboy](https://github.com/stoneface86/trackerboy) songs are read and played as its [libtrackerboy](https://github.com/stoneface86/libtrackerboy) (MIT) by stoneface does, and [Furnace](https://github.com/tildearrow/furnace) songs as Furnace (GPL-2.0 or later) by tildearrow and contributors does. Names and comments in the save follow [gb-printer-web](https://github.com/HerrZatacke/gb-printer-web) (MIT) by Andreas Hahn and the notes of [Raphaël Boichot](https://github.com/Raphael-Boichot). Mario Paint's save and songs were worked out by HertzDevil, B00daW and Jangler on NESdev and in ansbaradigeidfran's [Art Extractor](https://hackaday.io/project/192149-snes-mario-paint-art-extractor); its songs play after [Fullsnes](https://problemkaputt.de/fullsnes.htm) by Martin Korth and [ares](https://ares-emu.net) by Near. Also uses [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT), and follows [brother_ql](https://github.com/pklaus/brother_ql) (GPL-3.0) and [ptouch](https://pypi.org/project/ptouch/) (LGPL-2.1) by Nicolai Buchwitz for printing. The screen look follows Harlequin's Game Boy shader for [libretro](https://github.com/libretro/glsl-shaders) (GPL-3.0) and grain measurements from the Brick Boy emulator. Smooth pixels uses the Scale2x / Scale3x rules (AdvanceMAME); the Color and Advance screens use the usual emulator colour corrections. Built with AndroidX, Compose and Material icons (Apache-2.0). The license texts are in the app: Settings → Version & backup → Everyone and licenses.

A fan project, not affiliated with Nintendo, insideGadgets or Lesserkuma. Game Boy, Game Boy Camera, Super Game Boy, Mario Paint and Nintendo 3DS are trademarks of Nintendo, named here only to say what Handheld Studio works with. The looks, sounds and animations are Handheld Studio's own; no game or console files come with it.

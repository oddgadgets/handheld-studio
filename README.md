# Handheld Studio

Your handheld's photos, songs and saves on your Android phone.

- **Game Boy Camera:** get the photos off, keep them, edit, print, and put them back on the cartridge
- **LSDj:** play, edit and back up your songs, and add your own sample kits
- **DSi and 3DS:** their photos, and the 3DS's 3D photos and videos, from the SD card or over Wi-Fi
- **Other Game Boy games:** back up and restore their saves

![The cartridge's photos, the library, one photo, and joining a panorama](docs/app.png)

*(Everything in these pictures is made up.)*

## What you need

- An Android 10+ phone
- **For cartridges:** a **GBxCart RW** (v1.4 or newer) with [Lesserkuma's firmware](https://github.com/Lesserkuma/FlashGBX) and a USB OTG cable. FlashGBX on a computer installs the firmware. GBFlash and Joey Jr should work too, but nobody has tried them yet. No reader? Backups (`.sav`) work too
- **For LSDj:** your own LSDj game file (`.gb`), to play and edit songs
- **For DSi and 3DS:** the console's SD card in the phone or a card reader, or a New 3DS or homebrew 3DS on the same Wi-Fi
- **For an EZ-Flash Junior** with firmware 6, **or an EverDrive GB** (the first one, or a copy of it): their SD card is read and written straight through the reader. Slow, but handy without a card reader
- **For an Analogue Pocket:** its SD card, for screenshots, Game Boy Camera photos and LSDj songs (new, not tried with a real one yet)

## Start

1. Install the APK from [Releases](../../releases/latest). It updates itself after that.
2. Plug in the reader with a cartridge in it, and allow USB. Or open a backup, a DSi or 3DS photo or your LSDj game file with **Open a file…**.
3. What's on it appears. Tap a photo to view, save or share it. Hold one and slide to pick more.

**Coming from GBCam 0.5.4 or older?** In the old app, Settings → Version & backup → Back up. Then Restore… in this one.

## What it does

**Game Boy Camera**
- **Photos:** all 30, the Game Face, deleted ones and ones the camera just wrote over. Save or share them up to 10× with sharp pixels, in any palette, frame or border, and in a post's shape (square, 4:5, 9:16, 3:2; filled out, never cut). Palettes from Lospec, .hex, .pal and .gpl.
- **The camera's album:** delete, recover and undo, put photos back, write comments and hotspots, and turn any picture into a camera photo.
- **Library:** keep photos on the phone, so you can empty the cartridge and shoot again. Search, tags, favorites and a bin.
- **Combine:** color from red, green and blue filter shots, HDR, panoramas, montages, contact sheets, GIFs and MP4s. Edit or split them again later.
- **Draw:** pens, shapes, fills, text and stamps on a photo, a border or a blank page, in four shades or any color. Stamps snap to the middle and show how far they are from each edge.
- **Live camera:** see what the camera sees, take pictures, HDR and time-lapses, or stream it to OBS.
- **Print** on Brother QL and PT label printers and the Epson TM-T70II, over Wi-Fi or USB. Only the QL-710W has been tried.
- **gb-printer-web:** export to it and import from it.

**Mario Paint**
- Open its save (.srm or .sav) for the drawing, the animation and the song, and put photos and animations back into it (the old save is kept).
- Make songs on a staff and play them on instruments of our own, or the game's with your game file. That file also brings its stamps, letters, colors, patterns, coloring pages and drawing music.

![Drawing, making a Mario Paint song, and the Songs page](docs/more.png)

**LSDj**
- List, save, add, rename and delete songs on the cartridge, a backup or a flash cart's SD card. Bring back deleted songs and repair damaged saves.
- Play songs and save them as M4A, WAV, MIDI, hUGETracker or one file per channel.
- Run your own LSDj in the app, on screen or with a controller or keyboard. Optional shortcut buttons, each channel's wave to mute it, and **Go back** to how your song was a few minutes ago.
- Record a set, as one file or one per channel, and hear it before you save it.
- Your own samples in its kits, from a file or the microphone.
- **Remix or join:** turn GBS, VGM, hUGETracker, Trackerboy, Furnace, MIDI or LSDj songs into one new LSDj song. Needs your own LSDj 9.4.
- **MIDI in** over USB: follow a clock or play notes (not tried with real gear yet).

**More music**
- Play GBS, VGM, hUGETracker, Trackerboy and Furnace songs and Carillon's cartridge, from the phone, an SD card or a zip. Soundtracks play in their album's order.
- A player with shuffle, playlists, a sleep timer and background play. Play the channels on other instruments, or mute them.

**DSi and 3DS**
- 3D photos and videos as a wiggle, for VR, cross-eyed, a 3D TV or 3D glasses.
- Off the SD card, or over Wi-Fi from a New 3DS or one with homebrew.
- Take 3D photos with your phone, and put any 3D picture on the card for a 3DS.

**And**
- Back up and restore other games' saves, and nanoloop one, two and mono (not tried on a real one yet).
- Back up the whole app. If your phone backs up to Google, Android takes Handheld Studio along by itself (game files and 3D copies stay out).
- English, Spanish, Dutch, German, French, Portuguese, Italian and Japanese.

Pages like Songs and 3D photos show up once you have something for them.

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

GPL-3.0, like [FlashGBX](https://github.com/Lesserkuma/FlashGBX) by Lesserkuma: the USB protocol, save layout, palettes, reading Game Boy Advance cartridges and the FlashGBX frame come from it. [jCIFS](https://www.jcifs.org) (LGPL-2.1) reads a New 3DS over Wi-Fi. LSDj song handling follows [liblsdj](https://github.com/stijnfrishert/libLSDJ) (MIT) by Stijn Frishert, and its sample kits [LSDPatcher](https://github.com/jkotlinski/lsdpatch) (MIT) by Johan Kotlinski and Florian Dormont. MIDI goes into LSDj the way [Arduinoboy](https://github.com/trash80/Arduinoboy) by Timothy Lamb (trash80) sends it. The Game Boy sound chip that plays the songs is a port of [SameBoy](https://github.com/LIJI32/SameBoy)'s (Expat/MIT) by Lior Halphon. GBS files are read the way [gbsplay](https://github.com/mmitch/gbsplay) by Tobias Diedrich and Christian Garbs does. hUGETracker songs play as [hUGEDriver](https://github.com/SuperDisk/hUGEDriver) plays them, and are read as [hUGETracker](https://github.com/SuperDisk/hUGETracker) reads them, both by SuperDisk (public domain). How [nanoloop](https://www.nanoloop.com), by Oliver Wittchow, keeps its music was worked out from its own update files; none of it is in here. Carillon, by Aleksi Eeben, is played by the player in its own save, called [as its manual says](https://gbdev.gg8.se/files/musictools/Aleksi%20Eeben/). How an EZ-Flash Junior reads its SD card comes from [ezgb](https://github.com/lukesau/ezgb) by lukesau. What an Analogue Pocket keeps where on its card comes from [Analogue's own docs](https://www.analogue.co/developer/docs) and [pocket-sync](https://github.com/neil-morrison44/pocket-sync) by neil-morrison44. VGM files are read as [their specification](https://vgmrips.net/wiki/VGM_Specification) says. [Trackerboy](https://github.com/stoneface86/trackerboy) songs are read and played as its [libtrackerboy](https://github.com/stoneface86/libtrackerboy) (MIT) by stoneface does, and [Furnace](https://github.com/tildearrow/furnace) songs as Furnace (GPL-2.0 or later) by tildearrow and contributors does. Names and comments in the save follow [gb-printer-web](https://github.com/HerrZatacke/gb-printer-web) (MIT) by Andreas Hahn and the notes of [Raphaël Boichot](https://github.com/Raphael-Boichot). Mario Paint's save and songs were worked out by HertzDevil, B00daW and Jangler on NESdev and in ansbaradigeidfran's [Art Extractor](https://hackaday.io/project/192149-snes-mario-paint-art-extractor); its songs play after [Fullsnes](https://problemkaputt.de/fullsnes.htm) by Martin Korth and [ares](https://ares-emu.net) by Near. Also uses [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT), and follows [brother_ql](https://github.com/pklaus/brother_ql) (GPL-3.0) and [ptouch](https://pypi.org/project/ptouch/) (LGPL-2.1) by Nicolai Buchwitz for printing. The screen look follows Harlequin's Game Boy shader for [libretro](https://github.com/libretro/glsl-shaders) (GPL-3.0) and grain measurements from the Brick Boy emulator. Smooth pixels uses the Scale2x / Scale3x rules (AdvanceMAME); the Color and Advance screens use the usual emulator colour corrections. Built with AndroidX, Compose and Material icons (Apache-2.0). The license texts are in the app: Settings → About → Everyone and licenses.

A fan project, not affiliated with Nintendo, insideGadgets or Lesserkuma. Game Boy, Game Boy Camera, Super Game Boy, Mario Paint and Nintendo 3DS are trademarks of Nintendo, named here only to say what Handheld Studio works with. The looks, sounds and animations are Handheld Studio's own; no game or console files come with it.

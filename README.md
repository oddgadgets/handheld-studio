# Handheld Studio

Get the photos off your Game Boy Camera and onto your Android phone, with a USB cartridge reader.

![The cartridge's photos, the library, one photo, and joining a panorama](docs/app.png)

*(The photos in these pictures are made up.)*

## What you need

- A Game Boy Camera, or a backup of one (a `.sav` file)
- A **GBxCart RW** (v1.4 or newer) with [Lesserkuma's firmware](https://github.com/Lesserkuma/FlashGBX). FlashGBX on a computer installs it. GBFlash and Joey Jr should work too, but nobody has tried them yet
- An Android 10+ phone and a USB OTG cable

## Start

1. Install the APK from [Releases](../../releases/latest). It updates itself after that.
2. Plug in the reader with the camera in it, and allow USB.
3. Your photos appear. Tap one to view, save or share it. Hold one and slide to pick more.

**Coming from GBCam 0.5.4 or older?** In the old app, Settings → Version & backup → Back up. Then Restore… in this one.

## What it does

- **Photos:** all 30, the Game Face, deleted photos and ones the camera just wrote over. Save or share them up to 10× with sharp pixels, in any palette, frame or border.
- **The camera's album:** delete, recover and undo; put photos back on the cartridge; write comments and hotspots; turn any picture into a camera photo.
- **Library:** keep photos on the phone, so you can empty the cartridge and shoot again. Tags, favorites, and a bin with undo.
- **Combine:** color from red, green and blue filter shots, HDR, panoramas, montages, contact sheets, GIFs and MP4s. All can be edited or split again later.
- **Draw:** pen, fill, text and stamps in four shades, on a photo or a border of your own.
- **Live camera:** see what the camera sees, on your phone. Take pictures, HDR and time-lapses, or stream it to OBS.
- **Print:** Brother QL and PT label printers and the Epson TM-T70II, over Wi-Fi or USB, calibrated for your paper. Only the QL-710W has been tried so far.
- **Backups:** open, edit and write back `.sav` files, back up other games' saves, and back up the whole app.
- **gb-printer-web:** export to it and import from it.
- **LSDj:** play, edit and back up songs, save them as audio, add your own sample kits.
- **3D photos** from a DS or 3DS: view them, export them for VR, a 3D TV or glasses, or take your own.
- **Eight languages:** English, Spanish, Dutch, German, French, Portuguese, Italian and Japanese.

Some of this shows up only once you've used what it's for. There's more to find.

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

GPL-3.0, like [FlashGBX](https://github.com/Lesserkuma/FlashGBX) by Lesserkuma: the USB protocol, save layout, palettes and the FlashGBX frame come from it. [jCIFS](https://www.jcifs.org) (LGPL-2.1) reads a New 3DS over Wi-Fi. LSDj song handling follows [liblsdj](https://github.com/stijnfrishert/libLSDJ) (MIT) by Stijn Frishert, and its sample kits [LSDPatcher](https://github.com/jkotlinski/lsdpatch) (MIT) by Johan Kotlinski and Florian Dormont. The Game Boy sound chip that plays LSDj songs is a port of [SameBoy](https://github.com/LIJI32/SameBoy)'s (Expat/MIT) by Lior Halphon. Names and comments in the save follow [gb-printer-web](https://github.com/HerrZatacke/gb-printer-web) (MIT) by Andreas Hahn and the notes of [Raphaël Boichot](https://github.com/Raphael-Boichot). Also uses [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT), and follows [brother_ql](https://github.com/pklaus/brother_ql) (GPL-3.0) and [ptouch](https://pypi.org/project/ptouch/) (LGPL-2.1) by Nicolai Buchwitz for printing. The screen look follows Harlequin's Game Boy shader for [libretro](https://github.com/libretro/glsl-shaders) (GPL-3.0) and grain measurements from the Brick Boy emulator. Smooth pixels uses the Scale2x / Scale3x rules (AdvanceMAME); the Color and Advance screens use the usual emulator colour corrections. Built with AndroidX, Compose and Material icons (Apache-2.0). The license texts are in the app: Settings → Version & backup → Everyone and licenses.

A fan project, not affiliated with Nintendo, insideGadgets or Lesserkuma. Game Boy, Game Boy Camera, Super Game Boy and Nintendo 3DS are trademarks of Nintendo, named here only to say what Handheld Studio works with. The looks, sounds and animations are Handheld Studio's own; no game or console files come with it.

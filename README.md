# Handheld Studio

Get your Game Boy Camera photos onto your Android phone, over USB.

![The cartridge's photos, the library, one photo, and joining a panorama](docs/app.png)

*(The photos in these pictures are made up.)*

## What you need

- A Game Boy Camera
- A **GBxCart RW** cart reader (v1.4 or newer) with [Lesserkuma's firmware](https://github.com/Lesserkuma/FlashGBX). FlashGBX on a computer installs it
- An Android 10+ phone and a USB OTG cable

GBFlash and Joey Jr readers should work too, but nobody has tried them yet.

## Start

1. Install the APK from [Releases](../../releases/latest). After that it updates itself.
2. Plug in the reader with the camera in it. Allow USB when Android asks.
3. Your photos appear. Tap one to look at it, save it or share it. Hold one and slide to select more.

**Had version 0.5.4 or older?** Since 0.6.0 it is a new install next to the old one, which can't update to it. In the old app, go to Settings → Version & backup → Back up. Install the new one, pick Restore… there and choose that backup, then uninstall the old app.

## What it does

**Photos**
- Reads the 30 photos, the Game Face, the last seen image, deleted photos, and photos the camera just overwrote
- Palettes, frames and borders (yours too), saved at 1× to 10× with sharp pixels. Frames grow with a panorama
- **Rotate** in the viewer for photos taken with the Game Boy on its side: saved, shared and shown that way
- **Favorites**: the star in the viewer, or on a selection; **Favorites** in the Library shows just those (3D photos too)
- **Hotspots**: the camera's own game of places on a photo that lead to another one. Place up to five, pick where each goes, its effect and its sound, try them in Handheld Studio, and write them to the cartridge or a backup
- **Comments**: write or change the comment with a photo (27 letters, the camera's own alphabet), on the cartridge, in a backup or in the Library; Put on cartridge takes it along
- **Photo details**: who took it, their comment, traded or not, as the Game Boy Camera wrote it down (Japanese cameras too), and the exposure time for Photo! and PXLR. Under the photo in the viewer
- **Tags**: name your own (Holiday, Cats…) in the viewer or on a selection, and tap one in the Library to see only those. Save all and Share all then take just those
- **For gb-printer-web** (Save all, or Save on a selection): the photos as one file its Import opens, with their comments, tags, colors and rotation; palettes and frames can still be changed there. The other way round, **Open a backup…** takes a file of its Export: the photos go to the library with all of that
- Settings → **Palettes** → **Share** sends a palette as text; **Add…** takes one from there, from Lospec or from gb-printer-web
- Super Game Boy borders, the camera's 18 frames, its tall ones and Photo! frames: read them off your own cartridges, or open game files (Super Game Boy files too)
- Game Boy Player borders from your own start-up disc image (.iso or .ciso), with the picture unstretched or stretched
- Your own borders: a picture (covering or repeated, Super Game Boy or Player size), or drawn in four shades, thin or wide, with patterns, stamps and text
- In the photo viewer, hold Frame or Border to switch it off (or back on)
- Draw on photos in their four shades: pen, fill, text (also in the camera's own letters and kanji, once read), stamps (the camera's own, once read off your cartridge or ROM file), mirror; or start from a blank page or the camera's own lined paper and calendar (Paper). Drag a stamp or text to move it
- Screen looks: the original Game Boy screen, Pocket, Light, Color, Advance and Advance SP screens (each comes with its console's unlock), an old tube TV (RGB to composite cable, NTSC or PAL), Smooth pixels (rounded pixel-art edges) and Soft

**Library**
- Keeps photos on the phone, so you can empty the cartridge and keep shooting
- **Move all to the library** does both in one go
- Puts photos back on the cartridge, and turns any picture into a Game Boy Camera photo
- Removed photos stay in the bin for 24 hours
- Photos deleted off the SD card go to the same bin: they stay marked deleted, with **Recover** (back onto the card) and **Delete forever**, even after the card comes out. The bin time is one setting for everything (Settings → **Bin**).

**Combine**
- **Color**: three shots through red, green and blue filters become one color picture; a fourth without a filter can go in as brightness, Multiply, Screen, Overlay or Soft light
- **Game saves**: put any game in the reader (nanoloop, Pokémon, …) to back up its save, or put a backup on it
- **Merge**: double exposure, HDR, panorama (finds where the photos overlap), montage (halves, quarters, or eyes, nose and mouth from different faces, like the camera's own) a contact sheet (a whole roll on one picture, to save, share or print) or a looping GIF or MP4. Lighter-and-darker runs of one shot (Photo!'s bracketing) are offered as an HDR set
- Everything can be edited or split again later

**Camera**
- See live what the Game Boy Camera sees, on your phone. Exposure by itself, or by hand in fine steps from 0.24 ms to 1 s (each color filter keeps its own)
- **HDR**: 3 or 5 shots at different exposures in one tap, kept as one photo you can still split or edit
- Or use the phone's camera with the Game Boy Camera's limits
- **Stream** makes it a camera for OBS on your computer. Anyone on your Wi-Fi can watch while it's on

**Print**
- Brother QL-710W, Brother PT-E550W and Epson TM-T70II, over Wi-Fi or USB
- **Calibrate** gets the light and the dark grey right for your paper, by eye or from a photo of a test strip
- Only the QL-710W has been tried so far

**LSDj songs**
- Hidden until you open your own LSDj game file (`.gb`) through **Open a backup…**. Settings → Extras hides it again or deletes its data; the same goes for 3D. Then the **Songs** page shows up: put LSDj in the reader and it lists the songs in its save
- Save or share songs as `.lsdsng`, add `.lsdsng` songs into free slots, delete songs, back up the whole save
- No cartridge? **Add songs…** keeps `.lsdsng` files in Handheld Studio, and LSDj opens with them in its file list
- **Open in LSDj** (tap a song, or the **LSDj** button): the real LSDj on a built-in Game Boy or Game Boy Color, with a handheld or TV screen look and a border if you like
- **Play**: plays a song the way LSDj does, on Handheld Studio's built-in Game Boy. It uses the LSDj game file you opened, kept only on the phone. The music bar skips between songs and can add the Game Boy's own hum. **Audio** saves or shares a song as M4A, WAV or MIDI: the notes for music software, a track for each channel (**Once** stops a looping song where it starts over), whole or **Each channel** as a file of its own (PU1, PU2, WAV, NOI, all the same length); **Record** on the music bar keeps what you hear, skips included, to share or save. In the Player theme there's optional **Menu music** (Settings → Sounds), which steps aside while LSDj plays
- **Kits**: put your own samples into LSDj without a computer. Pick sound files (WAV, MP3, M4A…) or record one with the phone's microphone, and they are trimmed, made as loud as they can be and turned into LSDj samples; see which songs play a kit, listen, rename, delete, undo. **Newer LSDj…** moves your kits, fonts and palettes to another version. Save, share or put the new game file on the SD card; the old one there is left alone. Not tried on a real Game Boy yet
- **LSDj**: runs your own LSDj right in Handheld Studio, with on-screen Game Boy buttons: edit songs exactly as on the console, hear them live, record while you play. Leaving writes your changes back to the cartridge or backup. A kept or SD card song opens on its own and is kept in Handheld Studio
- **Kept in Handheld Studio**: keep songs in the app, play or share them from there, put them back on a cartridge with one tap
- **SD card…**: allow a flash cart's microSD card (EZ-Flash Junior, EverDrive) once, and its LSDj saves are found by themselves: whole saves (`.sav`, `.srm`), one-song saves (32 KB) and song files (`.lsdsng`, `.lsdprj`). One-song files can be saved, shared or added to the open save
- **Rename**, **Move up** and **Move down** in a song's ⋮ menu. **Add songs…** also takes a whole save: it adds the songs you do not have yet, as many as fit
- **Damaged saves and deleted songs**: a save LSDj no longer knows opens as a repaired copy, a damaged song keeps everything but its bad block, and deleted songs are listed while they are still there, to play, keep or put back
- Also works on an LSDj `.sav` backup. Only the free blocks and the list are written; the songs already there stay as they are
- Not tried on a real LSDj cartridge yet: back up first

**3D photos**
- Hidden until you open a DS photo: a 3D photo (`.MPO`) or a DSi / 3DS camera photo (`HNI_0001.JPG`) through **Open a backup…** or Add a picture…. Then the **DS photos** page shows up: pick the 3DS or DSi's SD card there and it lists its 3D photos and its flat photos; a flat one opens in Add a picture
- The Dual theme (unlocked by 3D photos) has its own controls (pill buttons, On / Off pills, a grey Settings page with a Back tab), a page of squares drifting diagonally, light or dark (Settings → Look → Dark mode) and its own menu music (Settings → Sounds → Menu music; a calmer tune in Settings) that follows what you do: each page its own mix, instruments joining as you take colour shots, drums while you slide for a 3D photo, its own tune while something is being made.
- Photos you take in 3D or open one by one stay on the page: taken ones are in Download/Handheld Studio/3D, opened ones are copied into Handheld Studio
- The SD card works like the cartridge: **SD card** on the Cartridge page (or Open SD card… in the menu) opens a card there: its DS photos, its LSDj (the Songs page; its LSDj game file unlocks it) and its games. One card for everything, the Songs page uses the same one. Games on the card (`.gb`, `.gbc`, `.sfc`) are offered for their frames and borders (**Frames from N games**), read only when you tap it. Hold to pick, then **Keep** copies them into DS photos, your own on the phone (a mark shows which are kept already), or Delete removes them from the card (a 3D photo's flat copy too).
- Once picked, a card put in (or a card reader plugged in) opens by itself, like the cartridge with **Read when plugged in**, and its photos come in with the same load-in effect as a cartridge read. Opening the SD card reads its photos once, newest first (Settings → Extras → **Read from the SD card**: 100, 500 or all), so they stay there to look at, keep, save and share after the card comes out.
- **3D photos** is a tab of the Library (it opens there while an SD card is open; tap **Library** again in the bar to flip between Photos and 3D photos), and works like the Library: the same grid, picking, bin with Undo and viewer (wiggle, GIF, VR, red / cyan), no printing. Card photos you have already are marked, even after a 3DS rewrote them. Settings → Extras → **Wiggle 3D tiles** (off by default) makes the tiles show both eyes in turn. Pick some and **To SD card** (3DS size, quick to open, or full size, sharper when zoomed in) puts them where a 3DS shows them (`DCIM/nnnNIN03`, as `HNI_nnnn.MPO` with its flat `.JPG`). Ones a 3DS didn't take are written the way a 3DS writes its photos (640 × 480, or 480 × 640 when upright, or full size up to 3024 tall; filled, no black bars), or it wouldn't list them: a 3DS shows only photos carrying its own camera details.
- **Smooth** wiggles for any 3D photo: Handheld Studio works out what is between the two pictures, so it moves instead of jumping. A photo it can't make out (bare walls, glass) stays as it was
- **Slide show** (in an opened photo): all photos one after another over the whole screen, 3D ones as the wiggle, cross-eyed, for a 3D TV or glasses, whichever is picked. Swipe for the next, tap to stop
- **New 3DS over Wi-Fi** (menu → 3DS over Wi-Fi, or on 3D photos): open System Settings → Data Management → microSD Management on the console, and fill in the name, user name and password you set there. Handheld Studio brings in what is new, and while it is open it does so by itself whenever the console shows up. It only reads: nothing on the card changes. Photos you removed do not come back. The login stays on this phone and is not in a backup
- **Any 3DS with homebrew** the same way: pick **Homebrew** there and open [ftpd](https://github.com/mtheall/ftpd) on the console, on the same Wi-Fi. Handheld Studio finds it by itself; a login is only asked for if you set one in ftpd
- **3D videos** from a 3DS play with their sound. Tap someone and the depth follows them. Photos and videos can be exported for VR, cross-eyed or parallel viewing, a 3D TV (side by side or top and bottom), 3D glasses (red / cyan, red / blue, red / green, green / magenta, amber / blue), as 2D or as a wiggle GIF: pick one under **Export as** to see it first, then Export or Share; Slow, Normal and Fast (or the Speed slider in between) set how fast the eyes take turns. Tap what should stay still, then **Set point**: that depth is kept per photo (on a video, pause on the moment you want) (Undo goes back), and To SD card hands it to the 3DS; **Point** shows or hides the cross on it. 3D tiles wiggle and video tiles play a few moments, with a film mark (both can be turned off in Settings).
- The viewer remembers your last **Export as** pick.
- **Swap** in the viewer turns a pair that came in the wrong way round (depth inside out) the right way, for that photo: in the viewer, its tile and everything made from it. **Share** sends a 3D photo as a file, so chat apps keep both eyes instead of turning it into a flat JPEG.
- **3D from elsewhere:** open or share a side-by-side, top-and-bottom, striped (interlaced) or red / cyan picture or video with Handheld Studio. It shows its guess as a wiggle, you can change it, and it becomes a 3DS photo or video (red / cyan ones come back in grey). Sharing several 3D photos sends one `.zip`, which Handheld Studio opens back. 3D screenshots from a homebrew 3DS (Luma3DS: open the `_top` and `_top_right` files together, or a zip of them), a left and a right picture (`name_L`, `name_R`) and spatial photos (HEIC with both eyes in it) become 3D photos too.
- When one eye came out brighter than the other, wiggles even it out, so they don't flash.
- **Time-lapse** on the Camera page: a picture every 5 seconds to 5 minutes, kept as one animation (up to 300 pictures). Leave the app open with the camera running
- Once a 3D photo has been opened, the Camera page has **3D**, in every look. Hold the phone upright or sideways: Shoot (after a 3-2-1, which you can turn off) and slide the phone right about a hand's width. You see it first, then **Keep** it or **Retake**. The shots in between make its wiggle GIF smoother. While it shoots the first picture stays faintly over the live one, an arrow travels to "enough" and it stops by itself. Handheld Studio picks the two frames best apart where the phone stayed straightest, levels out any tilt and saves a 3D photo (`HNI_nnnn.MPO`) to Download/Handheld Studio/3D; **To SD card** puts it on the 3DS's card.
- **Wiggle GIF or MP4**: the two eyes take turns. Tap what should stay still; the Speed slider sets how fast; in color or as a Game Boy photo (keep it in the library like any animation)
- **For VR**: a side-by-side picture (left eye left, `_SBS_LR.jpg`) for a headset's 3D photo viewer. On a Quest, the built-in gallery shows it flat; use a viewer that does side-by-side photos
- **Cross-eyed**: side by side with the eyes swapped, to see in 3D by crossing your eyes; optional dots (in a strip above the picture) to line them up on: cross until you see three, and look at the middle one. Cross-eyed, 3D TV and glasses are lined up on your still point, so it sits at screen depth
- **Parallel**: the same two pictures without the swap, to look straight through instead of crossing your eyes
- **3D glasses**: red / cyan and four other pairs

**And**
- In English, Spanish, Dutch, German, French, Portuguese, Italian and Japanese: like your phone, or pick one in Settings → Look → **Language**
- **Retro mode**: the whole app in Game Boy style, with sounds, effects and boot intros (Settings → Look). It unlocks with your first camera read; each console unlocks its own intro and theme when you load its games (Game Boy, Color, Advance, Super Game Boy borders, Game Boy Player disc, 3D photos from a 3DS). Pick a console under Theme: its colours, font, screen grid, top bar and boxes, and its intro if Intro is on. The Super and Player themes have their own menus along the bottom; Player is a dark glassy look with photos as cubes; Dual is light and rounded, with a row of app tiles at the bottom. Color and Advance photos default to that console's screen. Once your camera cartridge or ROM has been read, Settings → Look → Font can write the app in one of the camera's own fonts (its lettering, handwritten or italic; experimental), and Draw's Text, its stamps and symbols come from it too. They're kept on your phone only. The camera's own built-in pictures (its sample photos, lined paper, a calendar) can be copied into the Library with Library → **Camera pictures…**. Opening a Photo! ROM brings its two fonts into Draw's Text and its little icons into the stamps. Emoji you type in Draw become four-shade pixel art. Themes also give the plain look its accents
- **Copy photos to another backup**, or from an open backup onto the cartridge
- `.sav` backups: save, open, edit and write back
- **Back up Handheld Studio itself** (Settings → Version & backup): photos, bin, borders, palettes, songs, 3D and settings in one file in Download. Restore adds what is missing and keeps what you have
- Reads Game Boy Printer emulators and Photo! rolls

## Is it safe?

Handheld Studio checks that the camera still holds the photos on screen before it changes anything, and reads back what it wrote. Deleting works like on the camera: you can undo it. Erasing everything can save a backup first.

## Something not working?

- **Nothing happens when you plug in**: check that OTG is on in your phone's settings, and that the reader has Lesserkuma's firmware.
- **Reading stops or looks wrong**: clean the cartridge's contacts, or turn off **Fast reading** in Settings → Cartridge.
- **Live view stays off**: it needs a GBxCart RW with firmware L16 or newer.
- **A Brother QL shows up as a drive**: turn off its Editor Lite button.
- **Photos from before version 0.2.24** are in the `CamDump` folders, newer ones in `Handheld Studio`.

## Help wanted

I don't have these, so I can't add or test them myself. Got one? Open an issue.

- **GB Operator**: a recording of its USB traffic, or one to borrow or donate.
- **Bluetooth photo and label printers**: someone to test with.
- **Spanish, Dutch, German, French, Portuguese, Italian and Japanese**: native speakers to read the texts ([words.txt](app/src/main/assets/words.txt), one line each). Other languages are welcome too.

## Build

```
./gradlew assembleRelease
```

## Credits

GPL-3.0, like [FlashGBX](https://github.com/Lesserkuma/FlashGBX) by Lesserkuma: the USB protocol, save layout, palettes and the FlashGBX frame come from it. [jCIFS](https://www.jcifs.org) (LGPL-2.1) reads a New 3DS over Wi-Fi. LSDj song handling follows [liblsdj](https://github.com/stijnfrishert/libLSDJ) (MIT) by Stijn Frishert, and its sample kits [LSDPatcher](https://github.com/jkotlinski/lsdpatch) (MIT) by Johan Kotlinski and Florian Dormont. The Game Boy sound chip that plays LSDj songs is a port of [SameBoy](https://github.com/LIJI32/SameBoy)'s (Expat/MIT) by Lior Halphon. Names and comments in the save follow [gb-printer-web](https://github.com/HerrZatacke/gb-printer-web) (MIT) by Andreas Hahn and the notes of [Raphaël Boichot](https://github.com/Raphael-Boichot). Also uses [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT), and follows [brother_ql](https://github.com/pklaus/brother_ql) (GPL-3.0) and [ptouch](https://pypi.org/project/ptouch/) (LGPL-2.1) by Nicolai Buchwitz for printing. The screen look follows Harlequin's Game Boy shader for [libretro](https://github.com/libretro/glsl-shaders) (GPL-3.0) and grain measurements from the Brick Boy emulator. Smooth pixels uses the Scale2x / Scale3x rules (AdvanceMAME); the Color and Advance screens use the usual emulator colour corrections. Built with AndroidX, Compose and Material icons (Apache-2.0). The license texts are in the app: Settings → Version & backup → Everyone and licenses.

A fan project, not affiliated with Nintendo, insideGadgets or Lesserkuma. Game Boy, Game Boy Camera, Super Game Boy and Nintendo 3DS are trademarks of Nintendo, named here only to say what Handheld Studio works with. The looks, sounds and animations are Handheld Studio's own; no game or console files come with it.

# Play listing of the watch face - English

The text of the three store fields for the watch face's own page on Google Play, `com.sza.streamsplayer.watchface`. It is
written from what the package draws (`watchface/src/main/res/raw/watchface.xml`) and from [POSITIONING.md](../../POSITIONING.md)
section 4, where the watch face is an optional, separate package. The Russian text is
[PLAY_LISTING_WATCHFACE-ru.md](PLAY_LISTING_WATCHFACE-ru.md) and the Ukrainian
[PLAY_LISTING_WATCHFACE-uk.md](PLAY_LISTING_WATCHFACE-uk.md); the headings are the console's field names in all three. Limits:
title 30 characters, short description 80, full description 4000; the gate `tools/promotion/assert-promotion.ps1` holds them.
The icon and the feature graphic are renders of the face capture `face-capture-480.png` beside this file - one capture of
the real face on a Wear OS emulator, never a drawing of it, because Play judges a watch face icon against the face itself
(S0099, WO-G4) - by `tools/store/render-store-assets.ps1`: `icon-watchface-512.png` and `feature-graphic-watchface-1024x500.png`
beside this file.

## Title

StreamsPlayer Watch Face

## Short description

A Wear OS watch face with a large clock, moving waves and six buttons

## Full description

The StreamsPlayer watch face puts a large clock on your Wear OS watch, over waves that move with your wrist.

Clock and date
The time follows the 12 or 24-hour setting of your watch, with the weekday, the day and the month beneath it. In always-on mode the face keeps a thin dim clock, the date and an outline of the waves.

Waves and particles
Blue waves run across the face and small particles drift over them. Tilt your wrist and the particles follow it.

Battery
A bar at the top of the dial shows the charge of the watch and turns green while the watch is charging.

The StreamsPlayer symbol
Between the two top buttons sits the StreamsPlayer symbol: a white play triangle on a sound wave.

Six buttons
Two buttons at the top and four at the bottom of the dial show what you choose in the watch face editor. A button with nothing assigned stays invisible, so the face never shows an empty slot.

One tap to StreamsPlayer
Tap the time to open the StreamsPlayer Wear OS app, when it is installed.

Requirements
A round watch with Wear OS 6 or newer. The watch face is a separate package and works on its own; the StreamsPlayer Wear OS app and the phone app are optional.

Privacy
The watch face has no code of its own, asks for no permission and collects no data.

Interface languages: English, Russian and Ukrainian.

## Console fields (2026-11-13)

The app `com.sza.streamsplayer.watchface` exists in the Play Console with category Personalization, contact `sza@ukr.net`,
every App content item complete and the Wear OS form factor added; its default listing is empty until the owner pastes these
fields from this file and its two translations (S0072 step 4): App name, short and full description in en-US (default),
ru-RU and uk. Graphics: the two PNGs named above. Wear OS screenshots are 1:1 and at least 384 pixels; they are taken from a
watch showing the face, never drawn (S0072 step 4). The website stays empty until the landing answers (S0045).

# Play - the reach record of the first release (S0047 A4)

The baseline every later Google Play release is compared with. A release never **shrinks reach** (canon invariant 2): no
higher `minSdk`, no dropped ABI, no new required device feature, no country removed, no higher age rating, no language
removed from the listing. A release that must shrink one of them is the owner's decision, written under "Decisions that
narrow reach" below before the upload, never an accident of a build.

The record is read from the tree of 2026-11-15 and the console record of 2026-11-13 ([PLAY_DATA_SAFETY.md](PLAY_DATA_SAFETY.md)).
Levels live in `gradle/libs.versions.toml` (`min-sdk-*`, `target-sdk`, `compile-sdk`); the manifests are
`phone/src/main/AndroidManifest.xml`, `wear/src/main/AndroidManifest.xml` and `watchface/src/main/AndroidManifest.xml`.

## Per module

| Module | Application id | Console listing | Variant that ships | `minSdk` | `targetSdk` | Device class | Required hardware feature |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `phone` | `com.sza.streamsplayer` | `StreamsPlayer: Internet Radio` | `store` | 26 (Android 8.0) | 36 | phones and tablets | none (`android.hardware.camera` is declared `required="false"`) |
| `wear` | `com.sza.streamsplayer` | the same listing, as its Wear OS form-factor release | `store` | 28 (Android 9) | 36 | Wear OS watches | `android.hardware.type.watch` |
| `watchface` | `com.sza.streamsplayer.watchface` | `StreamsPlayer Watch Face`, its own listing | the one release type (no variants) | 36 (Wear OS 6, Watch Face Format version 4) | 36 | round Wear OS 6 watches | `android.hardware.type.watch` |

- The phone and the watch share one application id because the Data Layer requires it (`CLAUDE.md` section 3); both
  application ids are frozen once the first package ships.
- The watch face's floor is the reach it has: only a watch on Wear OS 6 or newer installs it, and the listing says so in
  its own text. Raising it above 36 is a narrowing decision.
- `compileSdk` is 37 and is not reach: it changes with the toolchain, not with the devices served.
- The `noLegal` variant has no Play channel (S0010 decision В39) and is outside this record.

## ABIs

No module declares `abiFilters` or an `ndk` block, so every bundle carries the native libraries of every ABI its
dependencies ship, and Play serves each device the split of its own ABI. Dropping an ABI, or adding a dependency that
ships fewer ABIs than the current set, narrows reach. The list of native libraries in the first bundle and their
alignment against Play's current page-size rule are read from the built bundle at the upload (S0047 A2), and the result is
appended to "First upload" below.

## Countries, languages, price

| Dimension | Baseline | Why |
| --- | --- | --- |
| Countries | every country and region the console offers, for both listings | S0047 input D4, the recommended answer; the console's country list is read on the upload day and appended to "First upload" |
| Listing languages | `en-US` (default), `ru-RU`, `uk` | the product ships EN, RU and UK in one edit on every surface (canon invariant 17); other interface languages show English |
| Price | Free, no in-app products, no ads | S0047 input D8; Play never turns a free app into a paid one |
| Age rating, main app | ESRB Teen, PEGI Parental guidance, USK 16, ClassInd 16, IARC 12+ (target audience 18 and over) | the fresh questionnaire of 2026-11-13, answers in [PLAY_DATA_SAFETY.md](PLAY_DATA_SAFETY.md) |
| Age rating, watch face | ESRB Everyone, PEGI 3, USK all ages, ClassInd all ages, IARC 3+ (target audience 13 and over) | the same record |

A higher age rating narrows who may install: a change to what the catalog or the broadcast exposes is re-rated by a fresh
questionnaire (canon invariant 15), and the new rating is compared with this table before the upload.

## How a later release is compared

1. Build a universal APK from each bundle (`bundletool build-apks --mode=universal`) and inspect it with `aapt2 dump badging` alongside `bundletool dump manifest` and `gradle/libs.versions.toml` (`tools/release/check-play-upload.ps1`, `GOOGLE-PLAY` rule 9); compare `minSdk`, `targetSdk`, required `uses-feature` entries (including implied features such as `uses-implied-feature`), and the native-library ABIs with the baseline in `tools/release/play-history.json` and the table above.
2. Read the console's Device catalog for the new bundle against the figure recorded under "First upload" (and keep country selection recorded in [PLAY_RELEASE_RECORD.md](PLAY_RELEASE_RECORD.md)).
3. Any difference that narrows reach stops the upload until it is a decision below; a difference that widens reach is
   appended to the table in the same edit as the release.

## Decisions that narrow reach

None. The first release is the baseline.

## First upload

The pre-flight sweep for the [first production submission](PLAY_RELEASE_RECORD.md#4-uploaded-bundles-mappings-and-versioncode-history-rules-5-7-10) recorded this local artifact evidence on 2026-11-21:

| Module | `minSdk` | `targetSdk` | Native ABIs from the universal APK | 16 KB APK alignment |
| --- | --- | --- | --- | --- |
| `phone` | 26 | 36 | `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` | PASS |
| `wear` | 28 | 36 | `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` | PASS |
| `watchface` | 36 | 36 | No native libraries reported | PASS |

The supported device counts, saved country selection, and version codes of the accepted bundles are pending Play Console read-back. Keep the machine reach baseline tied to those verified artifacts.

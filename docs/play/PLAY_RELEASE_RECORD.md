# Google Play release record (`GOOGLE-PLAY` 0.6)

Rung-1 release record for StreamsPlayer Android under `GOOGLE-PLAY` sections 4, 8 and 10. Holds the console app identifiers, signing choice and key fingerprints, target-API floors, country selection, internal-testing join links, uploaded bundle history, console track read-backs, review batches and submission activity, claim-by-claim verdicts and release-note blocks.

Related records (each kept in one place):

- [PLAY_DATA_SAFETY.md](PLAY_DATA_SAFETY.md) - App content answers, Data safety flows, foreground-service purpose facts and the 2026-11-13 console record
- [PLAY_REACH.md](PLAY_REACH.md) - reach baseline (`minSdk`, `targetSdk`, `uses-feature`, ABIs, countries, languages, age ratings)
- [PLAY_LISTING.md](PLAY_LISTING.md), [-ru](PLAY_LISTING-ru.md), [-uk](PLAY_LISTING-uk.md) - listing source for `com.sza.streamsplayer`
- [PLAY_LISTING_WATCHFACE.md](PLAY_LISTING_WATCHFACE.md), [-ru](PLAY_LISTING_WATCHFACE-ru.md), [-uk](PLAY_LISTING_WATCHFACE-uk.md) - listing source for `com.sza.streamsplayer.watchface`

The [release ledger](../releases/RELEASES.md) records the first production submissions for both apps. The tracks, submission IDs and review verdicts are pending Console read-back.

## 1. Console apps, signing choice and key fingerprints (rules 1-4)

Owner personal Play Console account: `8446656778368889827`. Keystore store outside this repository: `P:\ANDROID\StreamsPlayer_credentials\` (`CLAUDE.md` section 3).

| Console app | Application id | Console app id | Signing choice | App signing key SHA-256 | Upload key SHA-256 | State |
| --- | --- | --- | --- | --- | --- | --- |
| StreamsPlayer: Internet Radio (`phone`, `wear`) | `com.sza.streamsplayer` | `4972961129584993008` | Play App Signing with product's own key imported + separate upload key registered in the same save (`CLAUDE.md` section 3; `S0047` D1 = (a), 2026-11-17) | `61:CF:02:09:34:0F:65:D1:27:29:1F:AE:DE:EE:64:E9:98:EC:C5:DF:A4:B9:F0:4A:79:E0:84:CB:22:F1:F4:97` - chosen 2026-11-17 (the S0010 keystore, alias `streamsplayer`, RSA 4096); not imported yet, the console holds the Google-generated draft key until the first-upload Change key | `A8:68:0E:EA:C0:A2:2C:F3:F0:B1:C7:8B:8D:2B:98:1A:BE:5E:68:D0:B6:62:9E:B3:49:BB:D0:C3:87:8B:FB:D0` - created 2026-11-17 (alias `upload`, RSA 2048, certificate `upload_certificate.pem` in the keystore store); not registered yet | Draft, 0 uploads |
| StreamsPlayer Watch Face (`watchface`) | `com.sza.streamsplayer.watchface` | `4976077107533670611` | Play App Signing with product's own key imported + separate upload key registered in the same save (`CLAUDE.md` section 3; `S0047` D1 = (a), 2026-11-17) | `61:CF:02:09:34:0F:65:D1:27:29:1F:AE:DE:EE:64:E9:98:EC:C5:DF:A4:B9:F0:4A:79:E0:84:CB:22:F1:F4:97` - the same key, chosen 2026-11-17; not imported yet (its own `pepk` export with this app's encryption key), the console holds the Google-generated draft key until the first-upload Change key | `A8:68:0E:EA:C0:A2:2C:F3:F0:B1:C7:8B:8D:2B:98:1A:BE:5E:68:D0:B6:62:9E:B3:49:BB:D0:C3:87:8B:FB:D0` - the same upload key, created 2026-11-17; not registered yet | Draft, 0 uploads |

Operator reminder (rule 4): `pepk.jar` fails on Oracle JDK with `NoSuchAlgorithmException` for `RSA/NONE/OAEPWithSHA1AndMGF1Padding`; run it on OpenJDK or with a signed `bcprov-jdk18on` jar first on the classpath, reading passwords from a local properties file inside the script without printing or echoing them.

### Key state from 2026-11-17 (supersedes the "not imported" and "not registered" words of the table above)

- **App signing key imported in both console apps on 2026-11-17.** `pepk` (Oracle JDK 21 with `bcprov-jdk18on-1.81` first on the classpath) exported `streamsplayer_release.keystore` once per app with that app's own encryption public key (the two keys differ); each zip carries `encryptedPrivateKey` and `certificate.pem`, and the certificate reads `61:CF:..:F4:97`. The owner attached the zips and saved; the App signing page of `4972961129584993008` and of `4976077107533670611` shows `61:CF:02:09:34:0F:65:D1:27:29:1F:AE:DE:EE:64:E9:98:EC:C5:DF:A4:B9:F0:4A:79:E0:84:CB:22:F1:F4:97` as the app signing key, install base 0. The exports and the encryption keys are kept in `P:\ANDROID\StreamsPlayer_credentials\play-export\` (outside every git tree).
- **Upload key: the app signing key until 2026-11-19, then the separate key.** The upload certificate was not attached in the same save (`GOOGLE-PLAY` rule 3), so both apps read `61:CF:..:F4:97` as the upload key. A reset to `upload_certificate.pem` (`A8:68:0E:EA:..:FB:D0`, reason "Other") was requested the same day in both apps; the console says the new upload key "will become valid on November 19, 2026 at 4:20 PM" (main app) and "4:21 PM" (watch face). Bundles signed with the separate upload key are uploaded only after that moment; a bundle signed with the product key before it would be accepted but would not follow the owner's decision of `CLAUDE.md` section 3.
- **Console read 2026-11-20 (attended pass, owner's Chrome, read only).** The App signing page of `4972961129584993008` and of `4976077107533670611` shows the app signing key as "In use", install base 0.0%, and its Digital Asset Links JSON names the package and `61:CF:02:09:34:0F:65:D1:27:29:1F:AE:DE:EE:64:E9:98:EC:C5:DF:A4:B9:F0:4A:79:E0:84:CB:22:F1:F4:97` - equal to the table above, so the import of 2026-11-17 stands in both apps. The upload key section shows "Request reset" enabled (no reset pending); its fingerprint sits behind a copy button the page does not print, so `A8:68:..:FB:D0` as the active upload key is proved by the first bundle upload, not by this read.

### Pass record (2026-11-17, release keys, canon session on the owner's order "сделай все ключи сам, не стесняйся")

- Created 2026-11-17 by the agent on the owner's order, in the keystore store above: the upload keystore `keystores\upload-keystore.p12` (PKCS12, alias `upload`, `CN=StreamsPlayer upload, O=SZA`, RSA 2048, SHA384withRSA, valid to 2054-04-04), its `keystores\keystore.properties` and the public certificate `upload_certificate.pem`. One upload key serves both console apps.
- Reused unchanged: the app signing key `keystores\streamsplayer_release.keystore` (alias `streamsplayer`, RSA 4096, SHA384withRSA, valid to 2054-02-25) with `keystores\keystore.properties_release_REFERENCE`; the repo-root `keystore.properties` keeps naming it for the sideload APKs.
- The Play bundles take the upload key through the `STREAMSPLAYER_KEYSTORE_PROPERTIES` variable for that run only (no Gradle property). Off-machine copy `C:\GD\Private\StreamsPlayer_credentials`: 0 of 6 SHA-256 mismatches. An independent verification passed (15 of 15 checks).
- Waiting, one-way, on the owner's order only: per console app, the `pepk` import of the app signing key and the registration of `upload_certificate.pem` in the same save (rules 2-4); then the key cells above move from "not imported / not registered" to registered. Not built, not tested until the release. Detail: the `S0047` pass record of 2026-11-17.

## 2. Target-API floors (rule 8)

Re-read Play's target-API page before each release and update both this table and `tools/release/play-history.json`.

| Form factor | Play floor | Date read | Source | Current `targetSdk` (`gradle/libs.versions.toml`) |
| --- | --- | --- | --- | --- |
| Phone / tablet | API 36 (enforced 2026-08-31) | 2026-11-16 | `GOOGLE-PLAY` 0.1 rule 8 (read 2026-09-21; re-check in Play Console on upload day) | 36 |
| Wear OS (`wear`, `watchface`) | API 35 (enforced 2026-08-31; 64-bit native 2026-09-15) | 2026-11-16 | `GOOGLE-PLAY` 0.1 rule 8 (read 2026-09-21; re-check in Play Console on upload day) | 36 |

## 3. Countries and internal-testing join links (rules 13-14)

| Console app | Countries decision | Saved console count | Internal-testing join link (`https://play.google.com/apps/internaltest/<track id>`) |
| --- | --- | --- | --- |
| `com.sza.streamsplayer` | Every country and region Play Console offers ([PLAY_REACH.md](PLAY_REACH.md), `S0047` D4) | 177 countries / regions plus "rest of world", saved as a draft production change not yet sent for review (Publishing overview, read 2026-11-20) | pending first internal-testing release (`S0047` C1; phone and Wear OS first publish through internal testing) |
| `com.sza.streamsplayer.watchface` | Every country and region Play Console offers ([PLAY_REACH.md](PLAY_REACH.md), `S0047` D4) | 177 countries / regions plus "rest of world", saved as a draft production change not yet sent for review (Publishing overview, read 2026-11-20) | pending first internal-testing release (`S0047` C1 / `S0072` step 7) |

## 4. Uploaded bundles, mappings and versionCode history (rules 5-7, 10)

`phone` and `wear` share one `versionCode` space under `com.sza.streamsplayer` (`PACKAGE-VERSIONING` bands `0..5` and `6..9` respectively); `watchface` has its own space under `com.sza.streamsplayer.watchface`. Expect Play's "significantly higher than your previous version code" error on each track's first upload of a timestamp-derived code and clear it with **Proceed anyway** (rule 7). Keep every `.aab` and `proguard.map` / `mapping.txt` named with its `versionCode` (rule 5). Neither `phone` nor `wear` carries own C/C++ native code (only AndroidX library `.so` artifacts across all four ABIs; rule 10 warning, if shown on bundle upload, is non-blocking).

| Date | App | Module | Variant | `versionName` | `versionCode` | Bundle SHA-256 | Mapping archive | Track |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-11-21 | `com.sza.streamsplayer` | `phone` | `store` | `2.61.1210.302` | `261121030` | `A84B69AA467B38B6F6F5493FF35E6236F9F1EB309E06BBCFA24D3B245FCFF427` | `phone-261121030/mapping.txt` | `production` |
| 2026-11-21 | `com.sza.streamsplayer` | `wear` | `store` | `2.61.1210.302` | `261121036` | `36F7A3FBB4426C6775A688E772101072C20CB105892B0BD492B196C993C5BCBA` | `wear-261121036/mapping.txt` | `wear:production` |
| 2026-11-21 | `com.sza.streamsplayer.watchface` | `watchface` | `release` | `2.61.1210.302` | `261121030` | `AE6877D634432140EAD68ED796C596D7AE87483A23F0A895F5A92CD3E506612C` | `watchface-261121030/mapping.txt` | `wear:production` |

The local upload archive hashes matched the signed bundles in the 2026-11-21 pre-flight PASS. The track column comes from the release ledger. Confirm the version codes on the tracks in Play Console before populating the machine upload history.

## 5. Console tracks, publishing mode and public read-back (rules 12, 15, 18, 20)

The release ledger records Play Developer API upload and Console submission for the first production release. Follow the [Play Developer API release procedure](#9-play-developer-api-release-procedure) for subsequent writes. Tracks per `versionCode` and the Console publishing mode are recorded here after read-back. Read public availability with `tools/release/read-play-public.ps1`. Record each Play channel step through `tools/harness.ps1 releases/release-ledger publish` (or `confirm`) per `RELEASE-LEDGER`. Rule 12 keeps Wear OS opt-in after Wear OS screenshots in all listing languages and a Wear OS bundle on a testing track. Rule 15 requires reading back the track after a cancellation restores the prior release record.

| Date | App | Track | VersionCodes | Publishing / commit mode | Public read-back (`read-play-public.ps1`) |
| --- | --- | --- | --- | --- | --- |
| 2026-11-16 | `com.sza.streamsplayer`, `com.sza.streamsplayer.watchface` | none | none | Console UI drafts; managed publishing state read on send | expected 404 across all 6 `hl=en\|ru\|uk` pages until production approval |
| 2026-11-20 | `com.sza.streamsplayer`, `com.sza.streamsplayer.watchface` | none | none | Managed publishing off; "Send app for review" locked until the dashboard release tasks are done | not read (no production release exists) |
| 2026-11-21 | `com.sza.streamsplayer`, `com.sza.streamsplayer.watchface` | production tracks recorded in section 4 | Console read-back pending | Submission recorded in release ledger; edit ID, commit guard and managed publishing read-back pending | HTTP 404 for both apps in `en`, `ru`, `uk` at 13:52 CET |

Console read 2026-11-20 (attended pass, owner's Chrome): the Publishing overview of each app lists, as changes not yet submitted, the production countries, the three store listing languages, the App content items (content rating, target audience, privacy policy URL, ads, Data safety, health apps) and the store settings category (Music & Audio for `com.sza.streamsplayer`, Personalization for the watch face); "What you've told us" lists the sign-in details, advertising ID, government apps and financial features answers. The overview prints a value for the privacy policy URL, the target age (18 and older for the main app, 13 and older for the watch face), the category and the sign-in answer, and those equal the "Console record" of `PLAY_DATA_SAFETY.md`; the other items (content rating, ads, health apps, advertising ID, government apps, financial features) are listed as changed without their answers and were not opened. The Data safety wizard of `com.sza.streamsplayer` was walked step by step without saving and equals `PLAY_DATA_SAFETY.md`: data collection "Yes", encrypted in transit "Yes", "My app does not allow users to create an account", login with accounts created outside the app "Yes" with the exchange-server description and the account-deletion URL of the source, data deletion request "Yes"; exactly three data types selected (User IDs, Files and docs, Device or other IDs), each Completed; the store listing preview reads "No data shared with third parties" and, for each of the three types, "Optional", "App functionality". The watch face's Data safety form was not walked. The three-language title, short description and full description of both default listings were compared with the sources of `PLAY_LISTING*.md` and `PLAY_LISTING_WATCHFACE*.md` by SHA-256: titles and short descriptions were equal; the full descriptions were not - three paragraphs ("Your own channels", "Live broadcast", "Privacy") of the main listing in en-US, ru-RU and uk and the section "The StreamsPlayer symbol" of the watch face listing in the same three languages had been edited in the sources after the console entry. All six were saved as drafts from the sources the same day (console text re-read after a page reload: all 18 fields equal their sources). Not sent for review.

## 6. Review batches and submission activity (rules 16-17, 28-31)

Everything unsent in one console app travels together on **Send changes for review**; `com.sza.streamsplayer.watchface` is a separate app and batch by construction. Use **Save for later** on a group header only if an artifact must be held out of the batch (rule 17). One release is one submission (rule 28: record each Play Console Submission activity id with its changes and status; a cancelled submission is a recorded decision, never a way to add a forgotten change). Nothing is committed while a submission of the same console app is in review, so split batches run in sequence (rule 29). No expedited review exists; plan for up to seven days and report a submission past seven days to Play support by submission id rather than resubmitting (rule 30). Under `GOOGLE-PLAY` 0.6 section 10 (rule 31), StreamsPlayer Android records **Shape 1 (One salvo)**: a phone release that carries a changed watch puts the phone track, the Wear OS track, the release notes and the changed listing into one edit committed once (rule 28), and the watch face (`com.sza.streamsplayer.watchface`) is committed in the same sitting right after. A watch with no material change since its last release is left out and the phone goes alone; a release that must not wait on a watch review leaves the watch out; a watch release between phone releases is its own submission; and rule 29 still holds.

| Batch / Submission id | Date | App | Change count | Managed publishing | Contents | Status |
| --- | --- | --- | --- | --- | --- | --- |
| Console ID pending | 2026-11-21 | `com.sza.streamsplayer` | pending read-back | pending read-back | Phone and Wear OS production entries in the release ledger | Sent for review per release ledger |
| Console ID pending | 2026-11-21 | `com.sza.streamsplayer.watchface` | pending read-back | pending read-back | Watch-face Wear OS production entry in the release ledger | Sent for review per release ledger |

## 7. Review verdicts and claim carriers (rule 21)

Record every Play verdict with its date, routing id, named `versionCode`s, and one carrier ticket per claim.

| Date | App | Routing id | VersionCodes | Verdict | Claim | Carrier ticket |
| --- | --- | --- | --- | --- | --- | --- |
| - | - | - | - | - | - | no verdict received yet |

## 8. Release notes (`GOOGLE-PLAY` rule 26)

One block per listing language using exact Play Console codes (`en-US`, `ru-RU`, `uk` - never `uk-UA`), each within 500 characters. Validated by `tools/release/check-play-upload.ps1 -CheckReleaseNotes`.

### en-US

Initial Google Play release of StreamsPlayer for Android and Wear OS: internet radio, live HLS/DASH video, RTSP camera streams, personal playlists, and live broadcast from microphone, camera, screen or file.

### ru-RU

Первый выпуск StreamsPlayer для Android и Wear OS в Google Play: интернет-радио, live-видео HLS/DASH, потоки RTSP-камер, собственные плейлисты и прямые трансляции с микрофона, камеры, экрана или из файла.

### uk

Перший випуск StreamsPlayer для Android і Wear OS у Google Play: інтернет-радіо, live-відео HLS/DASH, потоки RTSP-камер, власні списки відтворення та прямі трансляції з мікрофона, камери, екрана чи з файла.

## 9. Play Developer API release procedure

Use the Play Developer API for signed AAB transfer. App content and the required review or publishing actions use Play Console. Apply the canon's Google Play procedure (section 7) and `GOOGLE-PLAY` 0.6 sections 8-10.

**Current release.** The local ledger records `2.61.1210.302` as pending on three production tracks. STRMOB-0047 owns reconciliation of the two review batches, accepted artifacts, edit receipts and declaration history. Confirm those facts in Play before using them to populate `tools/release/play-history.json` or to authorize a new API edit. Preserve the recorded submissions while their state is being reconciled.

### Prepare the batches

| Bundle | Application ID | Internal testing | Production |
| --- | --- | --- | --- |
| Phone `storeRelease` | `com.sza.streamsplayer` | `internal` | `production` |
| Wear OS `storeRelease` | `com.sza.streamsplayer` | `wear:internal` | `wear:production` |
| Watch face `release` | `com.sza.streamsplayer.watchface` | `wear:internal` | `wear:production` |

1. Bind the owner's exact release order to the written pre-flight PASS for the version. Match the signed AAB hashes, upload signer, app IDs and version codes. Confirm monotonic codes across the app, reach, current target-API floors and the authorized track IDs. Use internal testing for the first test package and apply rules 28-31 to any separate Wear submission.
2. Prepare one batch JSON per app with `packageName` and a `releases` array. Put phone and Wear OS in the same batch when both are in scope for one release. Put the watch face in a separate batch. Each entry supplies `track`, approved `status`, `aab`, `versionName`, `versionCode` and `notesFile`. Paths are relative to the batch JSON or absolute. Supply StreamsPlayer metadata from the approved artifacts. Use version-specific notes for each app in Play's tagged text format (`en-US`, `ru-RU`, `uk`, up to 500 characters each). For approved listing changes, supply `listingRoot` in the publisher's locale-directory format using the StreamsPlayer listing sources.
3. Use the current guarded FastMediaSorter publisher from its checkout. From that checkout, preview each batch in the foreground. Repeat the command for the watch-face batch when it ships.

   ```powershell
   pwsh -NoProfile -File scripts/release/publish-play-release.ps1 -Batch $batchPath -WhatIf
   ```

   Compare the app ID, tracks, statuses, versions, AAB hashes and notes languages with the approved release. Keep the exact emitted `Planned operations` array. An API track status of `draft` still requires a commit.

### Before opening a publishing edit

1. Confirm app-specific upload and commit permissions for the service account. Set `SZA_PLAY_SERVICE_ACCOUNT_JSON` to its key file outside all repositories. Check that the client can send the review guard. Treat track-read success as read evidence only.
2. Record accepted prior-artifact evidence for the exact app. Stop before API upload when this evidence is missing. If a bootstrap is needed, require a documented procedure and separate owner authorization for the exact release and each Play write.
3. Compare the merged release manifest with the confirmed prior artifact. Save and confirm each required new foreground-service declaration in App content before API writes. Stop if the form is unavailable or cannot save. If an edit is already open, delete it or let it expire before a Console save. Reserve draft and held commits for releases that have cleared these first-use checks. Keep first-AAB acceptance and declaration visibility unverified wherever the release record lacks direct evidence.
4. Coordinate one release session per application ID across publishers, Console writes and transient-edit track readers, including the shared release-ledger probe. Complete and delete discovery edits before opening the publishing edit. Verify the pending Console batch and stop when its contents differ from the authorized release.
5. Prepare the publisher's preflight JSON with `packageName`, the exact `operations` array, and references in `authorization`, `acceptedArtifact` and `manifestComparison`. Include a `newForegroundServices` object mapping each new type to its saved declaration evidence. Use an empty object after confirming the manifest adds none. The versioned sweep provides artifact evidence. The JSON also requires these Play and authorization observations.

### Commit and read back

1. Once authorized, use the confirmed `-Batch` and `-Preflight` files in an attended foreground session. Reuse a Play library version code only when the stored AAB hash matches. The publisher stages the authorized artifacts and validates the edit when Play permits it. At the prompt before each commit request, inspect Publishing overview for pending changes and app-wide review, then confirm the exact app, edit and commit mode. Stop if review is active or unknown, pending changes differ, or the client cannot send `changesInReviewBehavior=ERROR_IF_IN_REVIEW`.
2. Allow one successful commit per app for the release. The automatic request and the held fallback both carry `changesInReviewBehavior=ERROR_IF_IN_REVIEW`. Use `changesNotSentForReview=true` only after the rule 18 refusal that specifically requires it. `CHANGES_ALREADY_IN_REVIEW` stops the release. A held change is sent for review in Console only on the owner's exact authorization, after confirming the app state again.
3. Keep the edit ID, approved batch, application ID, review observation, guard, commit mode and result. An invalidated edit requires reconciliation of the other edit or Console action. If a commit result is uncertain, stop and independently read back the outcome before another write. Resolve the publisher's pending receipt only after confirming the outcome. Record one review batch and submission ID per app for the authorized release.
4. After the publishing edit ends, confirm the configured tracks, version codes, rollout status and release-note locales. Record the track and observation time for any available `applications.tracks.releases.list` lifecycle result. Use Publishing overview for the app-wide batch and review, Policy status and App content for claims and declarations, and the store page and served artifact for public availability. Record StreamsPlayer events in its own release ledger and prove an update over a real prior install when applicable.

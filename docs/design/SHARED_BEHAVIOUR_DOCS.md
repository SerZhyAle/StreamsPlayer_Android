# Shared behaviour documents - the family topic table (S0080)

**Date:** 2026-11-14, ticket S0080 (T10 added the same day by the manifest backfill; restated 2026-11-18 after S0081 D1 landed and S0127/S0129/S0130/S0132 implemented their features). Contracts read: `STREAM-BANK` 2.5,
`LIVE-BROADCAST` 1.6, `USER-PLAYLIST` 0.12, `DEVICE-EXCHANGE` 1.11; the registry's `contract` field rests on `DOC-INTERNAL-QUALITY` 0.13 item X.

The family products document the same behaviours in three separate corpora: the help pages of this app
(`docs/help/content/`, in EN/RU/UK), the recipes, howtos and portal pages of FastMediaSorter, and the help pages of
StreamsPlayer for Windows. This table is the one record of which page documents which behaviour, so that a behaviour
fact is never compared by memory again. Sibling documents are read-only for this repository; contract citations carry
the contract id and section, never a path.

A row exists for each behaviour this product and at least one sibling ship documentation for. The feature-parity
manifest of S0081 (`docs/feature-parity.jsonl`) carries no group field, so the topics are the behaviour groups its
records fall into, read by what each record documents. Mapping against the closed S0081 manifest (`Implemented`
2026-11-14, `pendingD1` empty, 226 FMS records in scope + 3 `sp-only` rows = 229 rows): of its 188 active
(non-`not-applicable`) FMS records (173 `present`, 15 `gap`), 142 `non-wear*` phone-side records fall under T1 to T6
and T8 to T9 (including the four S0127 shortcut/widget records under T1/T2, the S0132 PiP toggle under T3, and
`own-channel-category` and `refresh-offline-rule` under T1), and 46 `wear*` watch-side records fall under T6
(`wear-os.phone-camera-on-the-watch`, S0129), T7 and T8 (watch broadcast, receiving/exchange, and
`wear-os.watch-listen-and-record`, S0130), and T10 (35 remaining watch Streams records; `wear-os.watch-plays-the-account-s-broadcast-list-through`
became `not-applicable` in S0098). Every cell cites the file that
carries the topic, `no page` where a product ships no documentation of it. Where a fact of a topic is bound by a contract, the
Contract column names the document or section that states it; the registry records of the pages of this product name the
same bindings in their `contract` field (the per-page record is this table, the registry field is the union of its
pages, `DOC-INTERNAL-QUALITY` 0.13 item X).

The Drift watch column names the ported files whose carry or decide can change what these texts state: a carried or
decided drift row of `docs/port-ledger.jsonl` names the topic row it may change, and the carry tickets' audits cite
that row.

## 1. Topic table

| Topic | Contract | This product | FastMediaSorter | StreamsPlayer for Windows | Drift watch |
| --- | --- | --- | --- | --- | --- |
| T1 Catalog and filters (search, kinds, list and grid, channel pictures, catalog update, home-screen shortcuts and channel widget) | `STREAM-BANK 03`, `STREAM-BANK 05` (s5 filtering, s6 sort, s7 session, s8 pin) | [catalog](../help/content/catalog.json) (`channel-actions`), [filter and sort](../help/content/filter-and-sort.json), [settings](../help/content/settings.json) (`catalogRefresh`), [widget setup](../help/content/widget-setup.json), [README](../../README.md), [Play listing](../play/PLAY_LISTING.md) | `docs/content/recipes/streams-channel-catalog-browsing.md`, `docs/content/recipes/streams-channel-pictures-and-badges.md`, `docs/content/recipes/streams-shortcuts-widget-and-panel.md` | `docs/help/en/main.html`, `docs/help/en/settings.html` | `phone/src/main/java/com/sza/streamsplayer/data/streams/StreamCatalogFacetNormalizer.kt`, `phone/src/main/java/com/sza/streamsplayer/domain/streams/facets/StreamFacetVocabulary.kt`, `phone/src/main/java/com/sza/streamsplayer/domain/streams/facets/StreamFacetFolding.kt`, `phone/src/main/java/com/sza/streamsplayer/ui/streams/helpers/StreamShortcutPinManager.kt`, `phone/src/main/java/com/sza/streamsplayer/widget/StreamPlayLaunchActivity.kt` |
| T2 Radio playback and background play (radio bar, ICY track title, sleep timer) | `STREAM-BANK 06` (s2 inline audio, s2.2 ICY, s2.3 exit) | [catalog](../help/content/catalog.json) (`radio-bar`, `sleep-timer`), [README](../../README.md), [Play listing](../play/PLAY_LISTING.md) | no page of radio background play (the reference and its exit dialog are `STREAM-BANK 06` s2.3; the closest page is `docs/content/recipes/streams-live-stream-playback.md`) | `docs/help/en/main.html` (`e-now-playing`, `e-transport`, `e-sleep-timer`) | `phone/src/main/java/com/sza/streamsplayer/ui/streams/helpers/StreamInlineAudioManager.kt`, `phone/src/main/java/com/sza/streamsplayer/core/playback/resilience/StreamInlineRetryPolicy.kt`, `phone/src/main/java/com/sza/streamsplayer/core/playback/resilience/StreamServiceRetryPolicy.kt` |
| T3 Live video and RTSP (fullscreen player, HLS/DASH/RTSP, buffering and reconnect, tracks, PiP) | `STREAM-BANK 06` (s1 routing, s4 buffer, s5 recovery, s9 protocols), `STREAM-BANK 07` | [player](../help/content/player.json), [settings](../help/content/settings.json) (`pip`), [add channel](../help/content/edit-channel.json), [catalog](../help/content/catalog.json) (`channels`), [README](../../README.md), [Play listing](../play/PLAY_LISTING.md) | `docs/content/recipes/streams-live-stream-playback.md`, `docs/content/recipes/streams-hls-dash-buffering.md` | `docs/help/en/player.html`, `docs/PLAYBACK_RESILIENCE.md`, `docs/help/en/main.html` (`e-filter-media`) | `phone/src/main/java/com/sza/streamsplayer/ui/player/helpers/StreamPlaybackHelper.kt`, `phone/src/main/java/com/sza/streamsplayer/core/playback/resilience/StreamVideoRetryPolicy.kt`, `phone/src/main/java/com/sza/streamsplayer/core/playback/resilience/StreamStallRule.kt`, `phone/src/main/java/com/sza/streamsplayer/ui/player/helpers/BandwidthAdaptiveLoadControl.kt`, `phone/src/main/java/com/sza/streamsplayer/ui/player/helpers/StreamQualityStepDownController.kt`, `phone/src/main/java/com/sza/streamsplayer/ui/player/helpers/PictureInPictureManager.kt` |
| T4 Pins and collections (pin to top, pinned-only, curated collections) | `STREAM-BANK 03` (s8 curated collections), `STREAM-BANK 05` (s5, s8 pin) | [catalog](../help/content/catalog.json) (`pin`), [filter and sort](../help/content/filter-and-sort.json) (`collection`, `pinned-only`), [Play listing](../play/PLAY_LISTING.md) | `docs/content/recipes/streams-favorites-and-epg.md`, `docs/content/recipes/streams-channel-catalog-browsing.md` | `docs/help/en/main.html` (`e-pin`, `e-filter-collection`), `docs/help/en/player.html` | `phone/src/main/java/com/sza/streamsplayer/data/repository/StreamSourceRepository.kt`, `phone/src/main/java/com/sza/streamsplayer/domain/usecase/streams/ObserveStreamCollectionsUseCase.kt` |
| T5 Playlist import (M3U import from an address, merge and refusal behaviour) | `USER-PLAYLIST` (s2, s4, s6, s8, s9) | [catalog](../help/content/catalog.json) (`import-playlist`), [Play listing](../play/PLAY_LISTING.md) | `docs/content/recipes/streams-custom-m3u-playlists.md` | `docs/help/en/settings.html` (`e-import-file`, `e-import-url`) | `phone/src/main/java/com/sza/streamsplayer/domain/usecase/streams/ImportStreamPlaylistUseCase.kt`, `phone/src/main/java/com/sza/streamsplayer/data/repository/M3uPlaylistParser.kt` |
| T6 Phone broadcast (microphone and camera modes, settings, share, phone camera on watch) | `LIVE-BROADCAST` (s1 producer, s2 audio shape), `DEVICE-EXCHANGE` (s29 items DS-DU announce) | [broadcast](../help/content/broadcast.json), [broadcast settings](../help/content/broadcast-settings.json), [settings](../help/content/settings.json) (`watchCameraStandby`), [watch](../help/content/watch.json) (`phone-camera`), [README](../../README.md), [Play listing](../play/PLAY_LISTING.md) | `docs/content/recipes/player-casting-and-broadcast.md`, `docs/media-exchange-portal/broadcast-start.md`, `docs/content/recipes/wear-wrist-mini-apps-and-tools.md` | `docs/help/en/broadcast.html` | `phone/src/main/java/com/sza/streamsplayer/domain/model/BroadcastSettings.kt`, `phone/src/main/java/com/sza/streamsplayer/broadcast/RtspEndpointAddress.kt`, `wear/src/main/java/com/sza/streamsplayer/wear/ui/phonecamera/PhoneCameraScreen.kt` |
| T7 Watch broadcast (microphone broadcast from the watch, four listeners, QR, tile, listen-and-record from phone) | `LIVE-BROADCAST` (s2.2 watch audio), `DEVICE-EXCHANGE` (s3 item CH cap) | [watch](../help/content/watch.json) (`broadcast`, `qr`, `tile`, step 5), [README](../../README.md) | `docs/content/recipes/wear-watch-listening-and-broadcast.md`, `docs/howto/watch-broadcast.md`, `docs/media-exchange-portal/broadcast-start.md` | no page (the Windows product has no watch) | `wear/src/main/java/com/sza/streamsplayer/wear/service/helpers/LiveAudioLanServer.kt`, `wear/src/main/java/com/sza/streamsplayer/wear/domain/broadcast/WearExchangeListenerCap.kt`, `wear/src/main/java/com/sza/streamsplayer/wear/ui/listen/ListenRequestScreen.kt` |
| T8 Receiving a broadcast (link, file, QR, descriptor endpoints, cert pinning, play or ask) | `LIVE-BROADCAST` (s1 consumer, s4 hand-off), `DEVICE-EXCHANGE` (s7.7 endpoint order, s7.8 cast, item BK cert) | [catalog](../help/content/catalog.json) (`import-broadcast`), [exchange](../help/content/exchange.json) (`broadcasts`, `play-immediately`), [QR scanner](../help/content/qr-scanner.json), [README](../../README.md) | `docs/media-exchange-portal/broadcast-receive.md`, `docs/howto/watch-broadcast.md`, `docs/content/recipes/streams-tv-watch-vr-and-broadcast.md` | `docs/help/en/broadcasts.html`, `docs/help/en/broadcast-audio.html`, `docs/help/en/exchange-diagnosis.html` | `exchange-core/src/main/kotlin/com/sza/streamsplayer/data/broadcast/BroadcastEndpointDto.kt`, `phone/src/main/java/com/sza/streamsplayer/domain/model/ExchangeEndpoint.kt` |
| T9 Device exchange (connection string or QR sign-in, account life: password change, sign out, guest, watch enrollment) | `DEVICE-EXCHANGE` (s5 accounts, s7 wire, s9 lists) | [exchange](../help/content/exchange.json), [README](../../README.md) | `docs/media-exchange-portal/exchange-accounts.md`, `docs/media-exchange-portal/exchange-server-purpose.md`, `docs/media-exchange-portal/account-deletion.md` | `docs/help/en/settings.html` (exchange sign-in), `docs/help/en/broadcasts.html` (`e-status`), `docs/help/en/exchange-diagnosis.html` | `exchange-core/src/main/kotlin/com/sza/streamsplayer/data/exchange/session/DeviceExchangeAccountClient.kt` |
| T10 Streams on the watch (the watch's own channel list, search, filter and sort, players, pins from the phone, tile, channel pictures) | `STREAM-BANK 01` (phone-transfer origin), `STREAM-BANK 03` (catalog format) | [watch](../help/content/watch.json) (`channels`, `player`, `tile`, `pictures`), [README](../../README.md), [Play listing](../play/PLAY_LISTING.md) | `docs/content/recipes/wear-wrist-stream-player.md`, `docs/content/recipes/wear-watch-players-and-viewers.md`, `docs/content/recipes/wear-tiles-and-complications.md` | no page (the Windows product has no watch) | `wear/src/main/java/com/sza/streamsplayer/wear/domain/usecase/ImportWearStreamCatalogUseCase.kt`, `wear/src/main/java/com/sza/streamsplayer/wear/ui/streams/StreamsViewModel.kt`, `wear/src/main/java/com/sza/streamsplayer/wear/ui/streams/StreamsScreen.kt`, `wear/src/main/java/com/sza/streamsplayer/wear/domain/model/WearStreamUsage.kt` |

The playbook: a change to a behaviour of a topic row lands in every cell of the row in one edit, in the house style,
as a shipped present-tense fact; the `contract` values of the registry records say the same binding; a drift row whose
carry changes a documented fact names the row here in its decide or carry record. The gate
`tools/docs/assert-shared-behaviour-topics.ps1` holds the table honest: the topic keys complete, every code-span
citation of a sibling or a ledger row resolving, every contract citation naming an id this repository holds a pointer
to, and every `contract` value of the registry naming a contract id and, where STREAM-BANK names a document, a
document of the catalog.

## 2. Divergence read, 2026-11-14

The per-topic comparison of the statements of fact and the terms, with the verdict per row, is kept in the ticket
folder of S0080 ([divergence](../../PLAN/DONE/STRMOB-0080_family-docs-behaviour-parity/)) with the full reading reports in EN.
Summary and routing:

| Verdict | Rows | Route |
| --- | --- | --- |
| This product wrong (text) | 12 | Fixed in the help sources, the README and the Play listing, EN/RU/UK in the same edit (table 3) |
| This product wrong (behaviour, not text) | 2 | Recorded as dated candidate deviations for the conformance flow of S0082 (table 4) |
| A sibling wrong | 3, plus 2 offered notes | Routed per the owner decision D1 of 2026-11-14: captured as drafts for the sibling's queue, key `fms-a` |
| Both right, different by design | 27 | No change; the reason is stated per row in the ticket folder |
| Contract silent | 8 | Listed for the canon session with the proposed wording or the reason no contract text is proposed (section 5) |

### 3. This product's wrong texts, fixed in this edit

| Row | Was | Is |
| --- | --- | --- |
| T1 search | "Matches the channel name." | Matches the title, the topic or the language of a channel. |
| T1 display mode | "The choice is remembered." | The choice lasts while the app is open. |
| T1 category example | "Music, news, talk and so on" | The catalog's rubrics (radio, live TV and so on) |
| T2 sleep timer | "the button shows the minutes left" | The button counts the time down (minutes and seconds). |
| T4 pin order | "in the order you pinned it" | The last channel you pinned sits first. |
| T3 PiP | "Where the phone cannot do it, the app says so." | The button is there only when the phone can do it. |
| T5 Play listing | "import a playlist file" | Import a playlist by its address. |
| T4 Play listing | "pin your favourites and group them into collections" | Pin your favourites and browse the ready-made collections. |
| T9 sign out | "the server forgets this phone" (unconditional) | When the server is reachable it forgets this phone; if it is not, the phone forgets by itself and the entry stays on the server until another device signs it out. |
| T10 watch purpose line | "The watch takes its channels from your phone." | The watch loads the channel catalog itself and adds the channels your phone sends. |
| T10 watch kind filter | "The Own filter" and "Under Own" | The Mine filter and "Under Mine", the name the watch shows (RU "Мои", UK "Мої"). |
| T7 watch listen-and-record | "The watch shows the request: Allow turns its microphone on and Decline refuses." (unconditional) | Depending on the edition of the watch app, the watch either shows the request (Allow/Decline in the store edition) or starts at once (releases-page edition). |

The two Play listing sentences of the T4 and T5 rows (playlist import, collections) were carried by two more sources of
this product, corrected in the same pass: the landing copy deck `docs/site/landing-copy.json` (EN, RU and UK) and
attribute A2 of `POSITIONING.md` ("a playlist imports from its address"). The display mode sentence of the T1 row is
fixed in the EN block of `docs/help/content/catalog.json` as it is in RU and UK. The search sentence of the widget
setup page stays: that screen filters by the title only, and its text says so.

### 4. Behaviour deviations the texts state correctly

Two shipped behaviours state their own code but not the contract's rule; no text is changed by that finding (the text
stays a shipped fact), and each is a developer-facing conformance finding with a date, carried by the conformance flow
(S0082), never silently:

- The catalog offer on open (`STREAM-BANK 05` s7.1 states a 6-hour throttle; `StreamsCatalogRefreshPolicy` offers
  whenever a newer list is published and the offer was not closed - S0659, S4459).
- The RECENT sort (`STREAM-BANK 05` s6 states `addedAt`; the shipped comparator is `lastPlayedAt` descending, with
  `addedAt` as the fallback).

### 5. Contract-silent findings, listed for the canon session

Each needs contract text that no document carries today; the exact wording proposed for each is in
`canon-findings.md` of the ticket folder (blocks C1 to C8, in the order of the list below, with C4 and C5 together).
No catalog or sibling file was edited from here.

1. The audience word of a broadcast (listeners here and in FastMediaSorter, receivers in the Windows help;
   `DEVICE-EXCHANGE` s2 item CW fixes no word for it).
2. The hand-off file word (descriptor here and in FastMediaSorter, description file in the Windows help;
   `LIVE-BROADCAST` s3 uses both in one line).
3. Password enrolment of a noLegal watch edition (`DEVICE-EXCHANGE` s5.2 names password or pairing code; items CF and
   CG bind only the hand-over, which carries no password).
4. Whether the Android sibling's display name in family texts is Fast Media Sorter & Organizer (item CX keeps names
   but spells none).
5. Whether the Windows edition self-styles STREAMS Player (item CX does not letter-case the names).
6. The word for a pinned channel (favourites here; FastMediaSorter also has a separate star list named Favorites;
   the vocabulary decision left the pin and collection words to the products).
7. The transport of a plain rtsp:// channel: FastMediaSorter and the Windows product force RTP over TCP, this product
   uses the engine defaults, and no user text of the family states it. This one is an owner decision on behaviour
   parity (build it, or accept the difference and say so in a contract sentence), not a wording finding.
8. The Streams screen of the watch: `STREAM-BANK` documents 06 and 07 state that Wear has no Streams, while the watch app
   of this product and of FastMediaSorter ships one (the channel list, kind, topic, language and collection filters, the
   default usage sort, pins merged from the phone, the players). No document binds its behaviour, so the two products'
   texts about it can only be compared with each other.

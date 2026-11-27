# Family look parity matrix - StreamsPlayer for Android

```contract
id: FAMILY-LOOK-PARITY
version: 1.0
status: active
scope: StreamsPlayer Android (phone, Wear OS, watch face) against the two family references
author: S0079 (owner's parity order of 2026-11-13)
```

## 1. What this holds

The owner's ordered state of 2026-11-13: the apps of the family "look more or less the same" and
move together. This matrix says, concept by concept, what each surface shows today, so the sameness
is a checked fact and not an impression. It is the review artifact of the open S0004 layout approval
together with the evidence captures of `temp/S0079/` (section 6).

The **parity set**: this product's phone app (`:phone`), Wear OS app (`:wear`) and watch face
(`:watchface`), and, read-only, the two family references - StreamsPlayer for Windows
(`P:\WINDOWS\Streams_Player`) and FastMediaSorter for Android (`P:\ANDROID\FastMediaSorter_mob_v2`,
modules `app_v2`, `wear`, `watchface`) on the screens that ship the same function.

The **strictness** ("more or less"): terminology, icon ids and colour roles match across the set;
layout may differ by form factor; spacing and the type scale are not compared.

Every cell is filled from reading the named source, not from memory. Label values are quoted
verbatim per locale (EN / RU / UK). What could not be read statically is marked, and no conformance
is claimed beyond this evidence: the UNIFIED-UI and ICONOGRAPHY registry rows stay `partial` until
capture, contrast and accessibility evidence exists (the rule of `docs/contracts/UNIFIED-UI.md`).

The static, measurable part of the matrix - the paired phone and Wear label strings - is held by
`tools/docs/assert-look-parity.ps1` with the accepted-debt baseline `tools/docs/look-parity-baseline.txt`
(section 5). The four pillar words on which the family itself is split are proposed to the owner by
S0082 (`stream-catalog/PROPOSAL-2026-11-13-shared-user-facing-vocabulary.md`); until that answer,
the matrix records the split and the gate holds only this product's two surfaces to each other.

Reading sources: `phone/src/main/res/values{,-ru,-uk}/strings.xml`,
`wear/src/main/res/values{,-ru,-uk}/strings.xml`, `watchface/src/main/res/values*/strings.xml`,
`docs/PHONE_SHELL_ICON_MAP.md`, `docs/design/UI_SIZE_PROFILE.md`, `docs/TERMBASE.json`, and the two
sibling trees (read-only), read 2026-11-14. The wear label fixes this matrix records were made in
the same edit; their keys are named in the divergence list.

## 2. Matrix

### 2.1 Channel row (a row of the catalog list)

| Surface | Words | Icon | Colour | Source |
| --- | --- | --- | --- | --- |
| Phone | row: channel title; sections `Device broadcasts`, `Pinned` / `Закреплённые` / `Закріплені`, `Channels` / `Каналы` / `Канали`; playing marker `Playing` / `Воспроизведение` / `Відтворення` and paused marker `Paused` / `Пауза` / `Пауза` (`STRMOB-0185`); status words `Verified online` / `Проверено онлайн` / `Перевірено онлайн`, `Last playback failed`, `Not played yet`, `Not confirmed online` / `Не подтверждено онлайн` / `Не підтверджено онлайн` (S0105, STRMOB-0185, STRMOB-0204) | `media.play` / `media.pause` on the active row; `action.pin`, `nav.more` per row; `ic_check_circle`, `ic_stream_status_failed`, `ic_stop`, `ic_stream_status_unknown` bullets before the title; 16:9 grid tiles with live captured frames over preview/logo/favicon artwork | primary-coloured `StandardToolbar` + 6 accent themes; `colorOnSurface`/`colorOnSurfaceVariant`; `stream_status_ok` `#FF2E7D32`, `stream_status_failed` `#FFC62828`, `stream_status_unknown` `#FFF9A825` | `docs/PHONE_SHELL_ICON_MAP.md`; `phone/src/main/res/values/strings*.xml`; `StreamSourceAdapter.kt`; `StreamGridAdapter.kt` |
| Wear | row: stream title, favicon, bitrate | content-kind colours on icons | `color_media_*` wear palette, mirrored from the phone's icon-tinting scheme by name (S2003 ADR-3) | `wear/src/main/res/values/colors.xml`; `wear/.../ui/streams/StreamsScreen.kt` |
| Watch face | not applicable | - | - | `docs/design/UI_SIZE_PROFILE.md` section 4 |
| Windows | row: stream title; status words `Verified online` / `Доступен` / `Перевірено онлайн`, `Last playback failed`, `Not played yet`; section headers `Pinned` / `Закреплённые` / `Закріплені` and `Channels` / `Каналы` / `Канали`; counter `Channels: {0}` | `Icon.media.play` (success role), `Icon.media.stop` (danger role); `Icon.action.pin` / `Icon.action.pin--off` | role brushes only (`SuccessBrush`, `DangerBrush`, `WarningBrush`), status dot per outcome | `MainWindow.xaml:552-570,380-395`; `ChannelRow.cs:364-445`; `Localization.en.xaml` |
| FastMediaSorter | row: stream title; sections `Channels` / `Каналы` / `Канали` and `Pinned` / `Закреплённые` / `Закріплені`; screen title `Streams` / `Трансляции` / `Трансляції`; status words `Verified online` / `Проверено онлайн` / `Перевірено онлайн`, `Last playback failed`, `Not played yet` | `ic_check_circle`, `ic_stream_status_failed`, `ic_stop`, `ic_stream_status_unknown` bullets; row pin `ic_pin`/`ic_pin_outline` | `success_color` `#FF2E7D32`, `error_color` `#FFD32F2F`, `stream_status_unknown` `#FFF9A825`; pin tint `colorPrimary` | `app_v2/src/main/res/values/strings.xml` (2741-2742, 2265-2267); `StreamSourceAdapter.kt:312-352`; `values/colors.xml:504-506` |

Verdict: the row anatomy (title, kind glyph, pin, per-row action) is the same shape on every
catalog; the family status words match where the status exists (`No signal`, the verified/failed
pair). The screen noun is the S0082 pillar question (D1).

### 2.2 Play and pause control

| Surface | Words | Icon | Colour | Source |
| --- | --- | --- | --- | --- |
| Phone | `Play` / `Воспроизвести` / `Відтворити`; `Pause` / `Пауза` | `media.play`, `media.pause` | theme tint | `phone/src/main/res/values/strings.xml` (`action_play`, `action_pause`); `PHONE_SHELL_ICON_MAP.md` |
| Wear | `Play` / `Воспроизвести` / `Відтворити`; `Pause` / `Пауза` - equal to the phone per locale (gate pairs `play`, `pause`) | wear player transport | theme | `wear/src/main/res/values/strings.xml` (`play`, `pause`) |
| Watch face | not applicable | - | - | `UI_SIZE_PROFILE.md` section 4 |
| Windows | `Play` / `Воспроизвести` / `Відтворити`; `Stop` / `Стоп` / `Стоп`; no pause control (play/stop transport), paused state as text `Paused: {0}` / `Пауза: {0}` | `Icon.media.play`, `Icon.media.stop`, `Icon.media.mute`/`Icon.media.volume` | success / danger role brushes | `Localization.en.xaml`; `App.xaml:1040-1078`; `PlayerWindow.xaml:44-103` |
| FastMediaSorter | `Play` / `Воспроизвести` / `Відтворити`; play/pause toggle `Play/Pause` / `Воспроизвести / пауза` | `ic_play`, `ic_pause`, Media3 runtime glyph in `exo_play_pause` | `?attr/colorControlNormal`, overlay tint selector | `app_v2/.../values/strings.xml:132,1408`; `custom_player_controls.xml:109-124` |

Verdict: the family word is `Play` / `Воспроизвести` / `Відтворити` on all five surfaces (gate-held
between phone and wear). Windows has no pause control - intentional: the desktop transport is
play/stop with a paused status text.

### 2.3 Live indicator

| Surface | Words | Icon | Colour | Source |
| --- | --- | --- | --- | --- |
| Phone | playing marker `Playing` / `Воспроизведение` / `Відтворення` on rows; broadcast state lines on Broadcast Control (`On the exchange server %1$s` family); `No signal` / `Нет сигнала` / `Немає сигналу` | `media.play` marker; no dedicated live badge | theme | `phone/src/main/res/values/strings.xml` (`playback_playing`, `broadcast_publish_state_*`, `streams_no_signal`) |
| Wear | broadcast live label `On air` / `Вещание идёт` / `Мовлення триває` | wear broadcast screen | theme | `wear/src/main/res/values/strings.xml:673` (`wear_broadcast_live_label`) |
| Watch face | not applicable | - | - | - |
| Windows | catalog label `Live` / `Прямой эфир` / `Прямий ефір`; player `On air: {0}` / `В эфире: {0}` / `В ефірі: {0}`; `No signal` / `Нет сигнала` / `Немає сигналу` | `Icon.feature.live-broadcast` header button, danger tint while live | danger role while live; fixed signal-health stripe colours | `ChannelRow.cs:421-432`; `PlayerWindow.NowPlaying.cs:69`; `SignalHealthAppearance.cs`; `Localization.en.xaml` |
| FastMediaSorter | grid/list badge `Live` / `Живая` / `Наживо`; `No signal` / `Нет сигнала` / `Немає сигналу` | live badge reuses the pin pill; status bullets | badge ground `#FFC62828`, white text | `strings_exchange.xml:363/365`; `item_stream_grid_cell.xml:83-99`; `colors.xml:529` |

Verdict: `No signal` is the same three words on phone, Windows and FastMediaSorter. The
running-broadcast word differs on every surface (`On air`, `Live`/`Прямой эфир`, `Live`/`Живая`) -
family divergence D3, owner decision via S0082.

### 2.4 Error and offline state

| Surface | Words | Source |
| --- | --- | --- |
| Phone | `Stream unavailable` / `Трансляция недоступна` / `Трансляція недоступна`; `Connecting..` / `Подключение..` / `Підключення..`; `Reconnecting..` / `Восстановление соединения..` / `Відновлення з'єднання..`; `Buffering..` / `Буферизация..` / `Буферизація..` | `phone/src/main/res/values/strings.xml` (`streams_unavailable_title`, `playback_connecting`, `stream_wait_reconnecting`, `stream_wait_buffering`) |
| Wear | `Watch is offline. Reconnect, then try again.` (watch-centric); `Retry` / `Повторить` / `Повторити`; state rows `Could not load this. Retry, or go back.` | `wear/src/main/res/values/strings.xml` (`wear_stream_channel_offline`, `retry`, `wear_state_error`) |
| Windows | `Stream unavailable` / `Поток недоступен` / `Потік недоступний`; `Connecting…`; `Reconnecting… (attempt {0} of {1})`; `Buffering…` / `Буферизация…`; offline play refusals | `Localization.en.xaml` (`StreamUnavailableTitle`, `PlayerNotice*`, `Buffering`); `PlaybackFailureDialog.xaml` |
| FastMediaSorter | `Stream unavailable` / `Трансляция недоступна` / `Трансляція недоступна`; `No connection` / `Нет связи` / `Немає мережі`; `Buffering..` / `Буферизация..` / `Буферизація..`; `Reconnecting..`; `Broadcast ended` | `app_v2/.../values/strings.xml:2312-2313,3086-3087,2419-2420,4618` |

Verdict: `Stream unavailable` and the buffering/reconnecting words are one family lineage (phone,
FastMediaSorter and Windows share the donor wording; the wear rows re-say it from the watch's
point of view - intentional). The retry word is split (D4, baselined).

### 2.5 Filters and sort

| Surface | Words | Icon | Source |
| --- | --- | --- | --- |
| Phone | Filter dialog (`dialog_streams_filter.xml`) with searchable pickers for collection, category, language, topic, country and `SettingsToggleRow` `Pinned only`; separate Sort dialog (`Name/Topic/Language/Country/Recent`); search-row kind toggles (`Video`, `Radio`, `Own`, `Recent`) with reversible Video -> Grid auto-switch; `Clear filters` / `Сбросить фильтры` / `Скинути фільтри` | `action.filter` (`ic_filter` / `ic_filter_active`), `ic_sort`, `ic_video`, `ic_audio`, `ic_edit`, `ic_history`; grid/list `ic_view_grid`, `ic_view_list` | `phone/src/main/res/values/strings*.xml`; `dialog_streams_filter.xml`; `StreamsFilterDialogManager.kt` |
| Wear | filter sheet: kinds `Radio` / `Радио` / `Радіо`, `Video` / `Видео` / `Відео`, `Mine` / `Мои` / `Мої` (re-pointed to the phone's words 2026-11-14, this ticket); facets `Рубрика`, `Язык`/`Мова`, `Коллекции`/`Колекції`; sorts `Name (A-Z)`, `By media type`, `Most used`; `Clear filters` equal to the phone per locale (gate pairs `kind-*`, `clear-filters`, `topic-header`, `language-header`, `collections-*`) | wear refine menu | `wear/src/main/res/values/strings.xml` (`wear_streams_filter_*`, `wear_streams_sort_*`); `StreamsViewModel.kt:890` |
| Windows | panel `Filters and sorting` / `Фильтры и сортировка` / `Фільтри та сортування`; media facet `All` / `Audio` / `Аудио` / `Аудіо`, `Video` / `Видео` / `Відео`, `My streams` / `Свои трансляции` / `Свої трансляції`; sorts `Name/Topic/Language/Country/Recently added`; quick filter buttons | `Icon.action.filter`, `Icon.content.video`, `Icon.content.audio`, `Icon.source.own` | `Localization.en.xaml`; `App.xaml:1013-1042` |
| FastMediaSorter | `Filter` / `Фильтр`, `Sort` / `Сортировка`; chips `Audio` / `Аудио` / `Аудіо`, `Video` / `Видео` / `Відео`, `Own` / `Свои` / `Власні` (manually added, as the phone's `Mine`); sorts `By name/topic/language/country/Recently added`; facets `Рубрика`, `Подборка`/`Добірка`; `Clear filters` / `Сбросить фильтры` / `Скинути фільтри` | `ic_filter`, `ic_sort`, `ic_video`, `ic_audio`, `ic_edit` | `app_v2/.../strings.xml:2298-2320,4004-4005`; `activity_streams.xml:101-129` |

*The phone sheet's own title string is `filter_and_sort` (`Filter &amp; Sort`).

Verdict: the facet header words `Рубрика` and `Язык`/`Мова` now match phone, wear and
FastMediaSorter (Windows says `Topic`/`Тема` - its own wording, D5). The kind chips and the
collection word are the S0082 pillar split (D2, D6); within this product phone and wear match after
this ticket's fixes. The sort option sets differ by data model (intentional: the wear catalog has
no country facet; the phone has no direction sorts). The phone shows rubric values as canonical ids
while FastMediaSorter, the wear and Windows localize them - closed by S0102: the phone's rubric
catalog, labels in EN, RU and UK (the wear's words), the Filter & Sort rubric row, the list rows, the
sort and the active-filter bar.

### 2.6 Pins

| Surface | Words | Icon | Source |
| --- | --- | --- | --- |
| Phone | `Pin` / `Закрепить` / `Закріпити`; `Unpin` / `Открепить` / `Відкріпити`; `Pinned only` | `action.pin` outline and filled states | `phone/src/main/res/values/strings.xml` (`action_pin`, `action_unpin`, `pinned_only`); `PHONE_SHELL_ICON_MAP.md` |
| Wear | `Pin channel` / `Закрепить канал` / `Закріпити канал`; `Unpin channel` (player screen; qualifier, gate-baselined) | wear player | `wear/src/main/res/values/strings.xml:572-573` |
| Windows | `Pin` / `Закрепить` / `Закріпити`; `Unpin` / `Открепить` / `Відкріпити`; `Pinned` section | `Icon.action.pin` / `Icon.action.pin--off` | `Localization.en.xaml` (`MenuPin`, `MenuUnpin`, `PinnedSectionHeader`); `MainWindow.xaml:595-625` |
| FastMediaSorter | `Pin` / `Закрепить` / `Закріпити`; `Unpin`; badge `Pinned` / `Закреплён` / `Закріплено`; `Pinned only` | `ic_pin` / `ic_pin_outline`, tint `colorPrimary` pinned | `app_v2/.../strings.xml:2639-2641,2421`; `StreamSourceAdapter.kt:339-352` |

Verdict: the family pin words are identical on phone, Windows and FastMediaSorter; the wear player
adds the object qualifier - intentional on a screen where no row names the object (baselined, D4).

### 2.7 Collections

| Surface | Words | Source |
| --- | --- | --- |
| Phone | `Collections` / `Коллекции` / `Колекції`; `All collections` / `Все коллекции` / `Усі колекції` | `phone/src/main/res/values/strings.xml` (`collections`, `all_collections`); `StreamCollectionNameResolver` |
| Wear | filter rows `Коллекции` / `Колекції` header and `Все коллекции` / `Усі колекції` (re-pointed to the phone's words 2026-11-14; gate pairs `collections-header`, `collections-all`) | `wear/src/main/res/values/strings.xml:720-721` |
| Windows | manage window `Collections` / `Подборки` / `Добірки`; player variant `коллекция` / `колекція` | `Localization.en.xaml` (`CollectionManageTitle`, `PlayerCollectionsEmpty`) |
| FastMediaSorter | filter facet only: `Collection` / `Подборка` / `Добірка`; no collection screen | `app_v2/.../strings.xml:2749-2750` |

Verdict: EN matches everywhere. RU/UK split: `Подборки`/`Добірки` (Windows, FastMediaSorter) vs
`Коллекции`/`Колекції` (phone, wear after this ticket) - family divergence D6, owner decision via
S0082; the wear keys re-point in one edit if the answer picks the siblings' word.

### 2.8 Broadcast start

| Surface | Words | Icon | Source |
| --- | --- | --- | --- |
| Phone | `Start broadcast` / `Начать вещание` / `Почати мовлення`; mode rows `Audio only`, `Camera + audio`, `Camera only` | `feature.live-broadcast` | `phone/src/main/res/values/strings.xml` (`broadcast_entry_start`); `activity_broadcast_control.xml:195` |
| Wear | `Start broadcast` / `Начать вещание` / `Почати мовлення` - equal to the phone per locale (gate pair `broadcast-start`) | wear broadcast screen | `wear/src/main/res/values/strings.xml:671` |
| Windows | consent `Allow this PC to broadcast` / `Разрешить трансляцию с этого ПК`; per-source `Broadcast screen/camera/microphone/system sound` | `Icon.feature.live-broadcast` | `Localization.en.xaml` (`BroadcastAllow`, `Broadcast*Start`); `BroadcastWindow.xaml.cs:212-215` |
| FastMediaSorter | `Start broadcast` / `Начать вещание` / `Почати мовлення` (the port source of the phone's key) | `ic_live_broadcast` | `app_v2/.../strings.xml:3962`; `activity_broadcast_control.xml:117-127` |

Verdict: matched across the family (the phone carried FastMediaSorter's exact keys); Windows phrases
per source - intentional.

### 2.9 Broadcast stop

| Surface | Words | Source |
| --- | --- | --- |
| Phone | notification action `Stop` / `Остановить` / `Зупинити` (gate pair `broadcast-stop`); control-room command `Stop Broadcast` / `Остановить вещание` / `Зупинити мовлення` | `phone/src/main/res/values/strings.xml` (`broadcast_action_stop`, `broadcast_control_stop`) |
| Wear | `Stop` / `Остановить` / `Зупинити` - equal to the notification action per locale | `wear/src/main/res/values/strings.xml:675` |
| Windows | per-source `Stop` / `Остановить` / `Зупинити`; window-wide `Stop all` / `Остановить всё` / `Зупинити все` | `Localization.en.xaml` (`BroadcastStopShort`, `BroadcastStopAll`); `BroadcastSourceCard.xaml:48` |
| FastMediaSorter | `Stop Broadcast` / `Остановить вещание` / `Зупинити мовлення`; notification `Stop` / `Остановить` | `app_v2/.../strings.xml:4045,3826` |

Verdict: the family stop verb `Остановить` / `Зупинити` matches everywhere; the screen-level
qualifier (`Stop Broadcast`, `Stop all`) differs by surface - intentional.

### 2.10 Broadcast share

| Surface | Words | Source |
| --- | --- | --- |
| Phone | `Copy Link` / `Копировать ссылку` / `Копіювати посилання`; `Send to` / `Отправить` / `Надіслати`; `Export File`; QR content descriptions | `phone/src/main/res/values/strings.xml` (`broadcast_share_*`) |
| Wear | `Show QR code` / `Показать QR-код` / `Показати QR-код` with caption `Scan this on the listening device` | `wear/src/main/res/values/strings.xml:676-677` |
| Windows | share menu `Share` / `Поделиться` / `Поділитися`: `Copy link` / `Копировать ссылку` / `Копіювати посилання`, `Copy password`, `Show QR code`, `Save description file`; `Cast to your own device` | `BroadcastLiveMenuBuilder.cs:86-160`; `Localization.en.xaml` |
| FastMediaSorter | `Copy Link` / `Копировать ссылку` / `Копіювати посилання`; `Send to` / `Отправить`; QR (the port source of the phone's keys) | `app_v2/.../strings.xml:4060,3967-3968` |

Verdict: the copy-link words match on phone, FastMediaSorter and Windows; the wear share surface is
the QR screen (its only share shape on a watch) - intentional.

### 2.11 Consent and permission dialogs

| Surface | Words | Source |
| --- | --- | --- |
| Phone | watch asks for the camera: `Your watch wants to see this camera` / `Часы просят показать камеру` / `Годинник просить показати камеру`, action `Allow` / `Разрешить` / `Дозволити`; incoming cast `Incoming broadcast` with `Play` / `Decline`; permission sentences `Live Broadcast needs microphone access to send audio` family | `phone/src/main/res/values/strings.xml` (`camera_session_consent_*`, `cast_offer_*`, `broadcast_permission_*`) |
| Wear | phone asks to listen: `The phone asks to listen`, `Allow` / `Decline`; permission onboarding steps (media, microphone, notifications, heart rate, activity, nearby), each with its reason; `Allow` / `Skip` | `wear/src/main/res/values/strings.xml` (`wear_listen_request_*`, `wear_onboarding_*`) |
| Windows | incoming cast: native message box `Cast request` / `Запрос трансляции`, default No; certificate trust prompts; privacy disclosures per source | `MainWindow.Exchange.cs:294-329`; `Localization.en.xaml` (`ExchangeCast*`, `BroadcastTrustPrompt`, `*Privacy`) |
| FastMediaSorter | the same consent keys the phone carries (the port source); cast dialog `Accept` / `Принять` / `Прийняти`, `Decline` / `Отклонить` / `Відхилити` | `strings_exchange.xml`; `app_v2/.../strings.xml` (`exchange_cast_*`) |

Verdict: the question-then-Allow/Decline shape is the family pattern. The accept word differs
(`Allow` vs `Accept`/`Принять` vs `Play`) per direction and product - intentional (each names its
own action), recorded for S0082's consent-words pass.

### 2.12 About and branding

| Surface | Words | Colour | Source |
| --- | --- | --- | --- |
| Phone | name `StreamsPlayer` (untranslated); About destination rows: description, version, `MIT License`, `Privacy policy`, `Documentation and help`, `Official portal`, `Support and issue tracker`, `Export diagnostic report`, `Source code repository`, `Components and libraries`, `Related products` | glyph `app.info`, monochrome rail | `phone/src/main/res/values/strings.xml` (`about_*`); `UI_SIZE_PROFILE.md` section 5 |
| Wear | name `StreamsPlayer`; `About` / `О программе` / `Про програму` (re-pointed to the phone's word 2026-11-14); version and build rows, send-logs, web portal rows; no license/privacy rows | - | `wear/src/main/res/values/strings.xml` (`app_name`, `about`, `version`, `build_number`) |
| Watch face | name `StreamsPlayer`; editor slot labels naming dial positions, not providers; the brand emblem (the Windows icon) between the top slots | `brand_accent` `#FF0B82EB` = the wave lane 1 colour and the wear tile accent (S1677) | `watchface/src/main/res/values/strings.xml`; `watchface/.../values/colors.xml`; `watchface/src/main/res/raw/watchface.xml` (`brand_emblem`) |
| Windows | name localized: `STREAMS Player` / `Трансляции` / `Трансляції`; About page rows: Version, Author, `MIT Licence`, Instructions, Source code, Website, Privacy, Media exchange, Author page, Send logs | role brushes; `AccentMarkBrush` `#FF2364AA` | `ProductInfo.cs`; `SettingsWindow.xaml:190-193,685-740`; `Localization.en.xaml`; `ThemeService.cs:15-56` |
| FastMediaSorter | name `Fast Media Sorter & Organizer` (all locales); wear module `FastMedia Wear`; watch face `FastMediaSorter`; About is a collapsible Settings section `All about this application` with rows (User Guide, Privacy, Open Source Licenses, How-To Guides, extensions, permissions, system info) | `?attr/` theme attributes; success/error colours as above | `app_v2/src/main/res/values/strings.xml:3`; `fragment_settings_general.xml:1288-1399` |

Verdict: this product carries one name, `StreamsPlayer`, in every locale (the one-name rule of
`POSITIONING.md` section 2) - the Windows reference localizes its name, and FastMediaSorter names
each of its three packages differently; family naming stays the owner's. The About row sets
overlap (license, privacy, docs, support, diagnostics); the wear About is minimal on purpose - the
policy and license live in the phone app and the hosted pages it opens. The unused donor wordmark
and slogan strings of the wear module (`wear_brand_wordmark` `Fast Media Sorter`,
`wear_brand_slogan` `All mine, here!` / `Всё моё тут!` / `Усе моє тут!`) were removed in this edit -
defect fixed (D7). The product symbol is one picture across the family since 2026-11-19 (owner): the
Windows icon - the white play triangle on the mint sound wave on the navy plate `#FF092749` - whose vector master is
copied byte for byte into `assets/identity/master/mark.svg` (STRMOB-0193, 2026-11-23) and turned by
`tools/store/derive-launcher-icons.ps1` into the phone and wear launcher icons and the watch face emblem, and by
`tools/store/render-store-assets.ps1` into the listing graphics. The UI
accent stays per platform: one blue across the Android family (`#FF0B82EB`, the wave lanes and the tile), `#FF2364AA` on
the Windows desktop - intentional, recorded.

## 3. Divergence list

| # | Divergence | Verdict |
| --- | --- | --- |
| D1 | The catalog noun: phone `channels` (`Каналы`), wear was `streams` (`Трансляции`), FastMediaSorter screen `Streams` with `Channels` sections, Windows `Channels` sections and `No streams yet` empty text | fixed for this product's two surfaces by S0101, 2026-11-14: the wear catalog vocabulary (`wear_section_streams`, `wear_streams_section_enabled`, `wear_streams_empty`, `wear_streams_updating`, `wear_streams_update_failed`, `wear_streams_search`, `wear_streams_filter`, `wear_streams_sort`, `wear_streams_empty_filtered`, `wear_setting_streams_section`, 3 locales) moved to the phone's word, the term base entry `channel` and the Windows section header; the `search-catalog` baseline line is deleted. The siblings' split is not decided by any family table (the catalog's decision of 2026-11-13 leaves the words with the products) |
| D2 | The audio kind chip: phone `Radio` / `Радио` / `Радіо`, FastMediaSorter and Windows `Audio` / `Аудио` / `Аудіо` | owner decision via S0082; wear re-pointed to the phone's word 2026-11-14 (`wear_streams_filter_kind_audio`, 3 locales) - fixed for this product's two surfaces, re-points in one edit if the owner picks the siblings' word |
| D3 | The running-broadcast word: wear `On air` / `Вещание идёт`, Windows `Live` / `Прямой эфир` + `On air: {0}` / `В эфире: {0}`, FastMediaSorter badge `Live` / `Живая` / `Наживо` | owner decision via S0082 (the term base already keeps `в эфире` as the screen word for a running broadcast and retires the bare noun); no change here |
| D4 | Two label qualifiers: wear `Pin channel`/`Unpin channel` (player screen), and the retry word (phone `Повторить попытку` carried from FastMediaSorter; wear and Windows `Повторить`/`Повторити`) | intentional for the pin qualifier; retry baselined in the gate until S0082 settles the verb (`retry|ru`, `retry|uk`) |
| D5 | The topic header in the Windows reference (`Topic` / `Тема`) vs `Рубрика` on phone, wear (after this fix) and FastMediaSorter | intentional: the Windows UI is its own record; this product's surfaces agree |
| D6 | The collection word RU/UK: `Подборки`/`Добірки` (Windows manage window, FastMediaSorter facet) vs `Коллекции`/`Колекції` (phone, wear after this fix) | owner decision via S0082; wear re-pointed to the phone's words 2026-11-14 (`wear_streams_filter_collections_header`, `_all`) |
| D7 | Unused donor brand strings in the wear module: `wear_brand_wordmark` `Fast Media Sorter`, `wear_brand_slogan` `All mine, here!` | defect fixed here: removed from `values`, `values-ru`, `values-uk` (no code referenced them; grep 2026-11-14) |
| D8 | Wear clear-filters and About wording: `Снять фильтры`/`Зняти фільтри` vs the phone's `Сбросить фильтры`/`Скинути фільтри`; `О приложении`/`Про застосунок` vs the phone's `О программе`/`Про програму`; wear `Повтор` | defect fixed here: `wear_streams_clear_filters`, `about`, `retry` (ru) re-pointed to the phone's words; `wear_streams_filter_topic_header`/`_all` re-pointed (`Рубрика`) |
| D9 | Wear kind chips `Own` / `Свои` / `Власні` vs the phone's `Mine` / `Мои` / `Мої` (both mean manually added channels) | defect fixed here: `wear_streams_filter_kind_own` re-pointed to the phone's word (D2's sibling); the family word goes with S0082 |
| D10 | The phone showed rubric values as canonical English ids; FastMediaSorter, the wear and Windows localize them | defect fixed by S0102: `StreamTopicRubricCatalog` (ported) and the 32 `streams_rubric_*` strings carry the wear's words; ids stay canonical in storage, folding and descriptors |
| D11 | The wear About has no license/privacy rows; the phone and Windows Abouts do | intentional: the watch surfaces open the phone app and the hosted pages for policy; Wear OS About convention stays minimal |
| D12 | The Windows UI accent `#FF2364AA` vs the Android family's `#FF0B82EB` (tile, watch face waves) | intentional per platform; recorded for the family colour question S0082 may fold in. The launcher icons left this row on 2026-11-19: they carry the Windows icon itself on its navy plate (`#FF092749` since STRMOB-0193, the plate of the Windows vector master) |

## 4. Pillar words awaiting the owner (S0082)

`Radio` vs `Audio` (D2); the running-broadcast word (D3); the collection word (D6). The catalog
noun (D1) is `channels` on both of this product's surfaces since S0101. The gate holds only this
product's phone and wear to each other; the
cross-product cells above are the evidence table the S0082 proposal answers against. The wear keys
named in D2, D6, D8, D9 re-point in one edit per answer.

## 5. The static gate

`pwsh -NoProfile -File tools/docs/assert-look-parity.ps1` (0.335 s, 2026-11-14, measured with
`-CommittedBaseline`; exit 2 until `tools/docs/look-parity-baseline.txt` is in `HEAD`) holds the 52
paired label strings of `tools/docs/look-parity-concepts.json` equal per locale (EN, RU, UK) between
the phone and the wear app: play, pause, broadcast start and stop, refresh catalog, clear filters,
the collection and topic and language facet headers, the three kind chips, settings, about, cancel,
retry, the catalog search, pin and unpin, and the 32 rubric names (S0102). The baseline (4 lines, 2026-11-14) accepts the catalog
noun split (D1), the pin qualifiers and the retry verb (D4); it only falls. Run it whenever a
user-visible label of a shared concept changes in the phone or the wear app, and when a family
terminology decision lands.

## 6. Evidence captures

Release-class: the capture rig runs of `tools/help/` and `tools/audit/` (each README states the
command) on a phone emulator and a Wear emulator, light and dark. Captures live in `temp/S0079/`
(not committed); until then: "not captured until the release". Planned names:

| Concept | Phone | Wear |
| --- | --- | --- |
| Channel row, play and pause, pins, collections, filters and sort | `catalog-phone-{light,dark}.png` | `catalog-wear-{light,dark}.png` |
| Live indicator, error and offline state | `player-error-phone-{light,dark}.png` | `player-error-wear-{light,dark}.png` |
| Broadcast start, stop and share | `broadcast-phone-{light,dark}.png` | `broadcast-wear-{light,dark}.png` |
| Consent and permission dialogs | `consent-phone-{light,dark}.png` | `consent-wear-{light,dark}.png` |
| About and branding | `about-phone-{light,dark}.png` | `about-wear-{light,dark}.png` |

The watch face needs no separate captures for this matrix: every cell that names it is
`not applicable` except branding, which the launcher and the watch face artwork show.

## 7. Re-check after S0077

The order note of this ticket: S0077 carries the shared-resource drift (the three phone string
files are its largest source) and S0076 carries the wear module's drift. Rows of this matrix whose
label a carry may re-word - the broadcast set of 2.8-2.10, the consent set of 2.11, the About rows -
are re-read when those tickets land, and the gate runs again. No cell here is read from a source
that S0076 or S0077 holds open at the time of reading.

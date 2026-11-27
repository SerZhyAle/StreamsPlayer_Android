# tools/audit - the S0025 dynamic audit rig

Host-side instruments that read a device from outside the app process (S0025 sections 6-8). Nothing here
changes product behaviour, and nothing runs inside a release build. Run folders live under `temp/S0025/<run-id>/`
(gitignored); only this tooling, the matrix in the ticket, the journal row and the findings ledger
`docs/audit/findings.jsonl` (decision 14.5, 2026-11-08) are committed.

## Release self-tests

```
pwsh -NoProfile -File tools/audit/run-selftests.ps1 [-Serial emulator-5556]
```

The pre-release sweep runs these checks. Between releases their duration is unmeasured, so record this command as a
RELEASE item rather than running it. Three steps, all run, aggregated FAIL > COULD NOT VERIFY > PASS: the coverage gate's fixtures, the rig's fixture
suite (plus live synthetic-subject checks with `-Serial`), and the coverage gate on the real pair. A gate or an
instrument that has not run since its last change is itself unverified.

## Exit codes - CHECK-VERDICT

Every script ends with one verdict line, last on stdout: `0` within budget or collected, `1` inspected and
defective, `2` could not verify and never a pass. A script documents only the codes it can reach; none of them raises
an advisory (`3`) or waits on a lock (`4`). The two self-tests print the test verdict line of `CHECK-VERDICT` 0.14 item A
(`run=N skipped=M`, further `key=value` tokens after them).

| Script | Codes | Verdict line |
| --- | --- | --- |
| `coverage_check.ps1` | 0 1 2 | `coverage: PASS (<n> capabilities, <m> cells)` / `FAIL (<k> gap(s): ..)` / `COULD NOT VERIFY (<what>)` |
| `test-coverage-check.ps1` | 0 1 2 | `coverage-selftest: PASS (run=<n> skipped=0)` / `FAIL (run=<n> skipped=0 failed=<k>)` |
| `rig.py selftest` | 0 1 2 | `rig-selftest: PASS (run=<n> skipped=<m> fixtures=<f> live=<l>)` / `COULD NOT VERIFY (run=<n> skipped=<m>, only fixtures: ..)` |
| `run-selftests.ps1` | 0 1 2 | `audit-selftests: PASS (<n> steps, ..)` - an aggregator: each step's line quoted first, precedence FAIL > COULD NOT VERIFY > PASS |
| `rig.py sample`, `frames`, `latency`, `ping`, `session` | 0 2 | `<script>: PASS (<counts>)` - a collector collects, it does not judge |
| `rig.py big-m3u` | 0 2 | `big-m3u: PASS (<n> entries, <bytes> bytes, sha256 <hex>)` |
| `rig.py evaluate` | 0 1 2 | `scene: PASS (<n> budget row(s) within budget, <k> still hypothesis)` / `FAIL (<rows over budget>)` / `COULD NOT VERIFY (..)` |
| `rig.py phase-a` | 0 1 2 | `phase-a: ..` - the aggregate over its scenes, precedence FAIL > COULD NOT VERIFY > PASS |
| `rig.py phase-b` | 0 1 2 | `phase-b: ..` - the same aggregate over the phase B scenes and outcome checks |
| `rig.py phase-c` | 0 1 2 | `phase-c: ..` - the same aggregate over the phase C scenes; `COULD NOT VERIFY (--watch-serial needs --wear-apk ..)` before any device step |
| `rig.py phase-d` | 0 1 2 | `phase-d: ..` - the same aggregate over the phase D scenes; `COULD NOT VERIFY (--only names an unknown scene ..)` before any device step |
| `rig.py phase-d-long` | 0 1 2 | `phase-d-long: ..` - the same aggregate over the hour windows once the last segment ran; every earlier segment ends `COULD NOT VERIFY (not finished: segment <n> done, next step <step> ..; run the same command again to resume ..)`; `COULD NOT VERIFY (--segment-seconds .. does not fit one 10-minute foreground call ..)` and `(the run folder was started with another plan ..)` before any device step |
| `rig.py fixtures-serve` | 0 2 | `fixtures-serve: PASS (radio fixture served until the stop file or the deadline; <n> self-test checks)` |
| `rig.py tools` | 0 2 | `tools: PASS (ffmpeg <v>, mediamtx <v>)` |
| `rig.py exchange` | 0 2 | `exchange: PASS (<n> self-test checks[ + <f> foreign (LAN port <l>)], port <p>, <k> stream(s))` / `COULD NOT VERIFY (<what>)` |

`tests/test_cli_codes.py` forces every documented code of the entry point through a child process.

## Coverage gate (section 6)

`coverage_check.ps1` reads CLAUDE.md section 1, the scene catalog and the matrix of the S0025 spec, and
`coverage_keywords.json`. Cell grammar: `open (A..E)` (the owning phase), `n/a (<tag>)` (tags declared in the keyword
table), `measured (YYYY-MM-DD; <run-id>)` (a date and the run folder whose `environment.json` holds the command).
The keyword table pins the text of CLAUDE.md section 1 it was reviewed against: when section 1 changes the gate
fails until the table is re-reviewed and the pin regenerated with `coverage_check.ps1 -PrintSection1Hash`.

## Rig (section 7)

`python tools/audit/rig.py <command>` (Python 3.10+, standard library only).

| Command | What it does |
| --- | --- |
| `sample` | resource counters of one package every 5 s into one CSV (`elapsed_s,pss_kib,java_heap_kib,native_heap_kib,threads,fds,alarms,codecs,wakelocks,services,fg_services,cache_kib,files_kib,log_bytes,ok`) |
| `frames` | `dumpsys gfxinfo framestats` polled across a window and merged by vsync: longest main-thread time, longest frame, missed deadlines |
| `latency` | injected input to the first visible UI-tree change, with the instrument's own floor and jitter calibrated first |
| `ping` | main-Looper queue wait of a debug build on the device clock (decision 14.2): `am broadcast` pings, pongs read back from logcat |
| `big-m3u` | the synthetic oversized playlist of SC-10 and SC-20 (decision 14.4): 100,000 entries by default, deterministic, every address under `.invalid` |
| `evaluate` | judge sampler / frames / latency / events inputs against `budgets.json` rows, against the control run |
| `session` | `backup` (verified manifest + fresh snapshot `sp-audit-clean`), `check`, `rollback` (proves itself) |
| `phase-a` | the phase A driver: self-test, backup, control run, baseline scenes, proven rollback, verdict per scene |
| `tools` | the stream-fixture tool cache (decision 14.8.2): download or verify ffmpeg and mediamtx in the gitignored `temp/S0025/tools/` |
| `phase-b` | the phase B driver: the same session frame around the media scenes SC-07, SC-08, SC-09, SC-21, SC-19, SC-20 (with SC-10 and SC-06 P2-P4), played from loopback fixtures; `--only` picks scenes |
| `phase-c` | the phase C driver: the session frame around SC-16 (quick join, wrong password, sign-in, directory), SC-17 (the foreign broadcasts over LAN, RELAY, TUNNEL, then the broadcaster dying), SC-13 with SC-18 (microphone refused, then on air, published, a network drop, stop; the camera) and, with `--watch-serial` and `--wear-apk`, SC-14 on the watch; `--only` picks scenes, `--debug` is driver work without backup or rollback and is never cited |
| `phase-d` | the phase D driver: the session frame around SC-02 (five returns from home and one from recents while the radio plays), SC-03 (back out stopped and playing, the task swiped away), SC-04 (screen off and Doze, stopped and playing), SC-05 (process death and restore, an update installed over the playing app), SC-11 (the channel widget's tap target, both widget updates, the radio and broadcast tiles), SC-12 (every switch: flip, restart, revert, restart) and SC-01 P2-P4 (data wiped, started offline); `--only` picks scenes, `--debug` is driver work without backup or rollback and is never cited |
| `phase-d-long` | the SC-22 hour windows, one resumable segment per call (section "Phase D hour windows"): 1 h stopped after an update installed over the app, then 4.2 h playing after the radio tile and a swipe, screen off; `--stopped-hours`, `--playing-hours`, `--segment-seconds` (at most 580), `--debug` |
| `fixtures-serve` | the radio fixture alone on loopback, detached by `phase-d-long`, until `<run>/fixture-serve.stop` or `--deadline-seconds` |
| `exchange` | the phase C exchange-server fixture on loopback 8772: self-test, then serve `--seconds` (0: self-test only); `--foreign` adds the SC-17 foreign broadcaster on 8773 (`--audio tone` from the tool cache, `synthetic` for the fixture tests) |

## Stream fixtures (phases B-D)

`auditrig/streams.py` serves everything a media scene plays from this host; the emulator reaches it at `10.0.2.2`, so no
scene touches an external network. HTTP on 8770 (`fixtures.m3u`, the big, malformed, oversized and long-name playlists,
an ICY radio paced at its bitrate, live HLS and DASH written by ffmpeg, the fault endpoints `/status/<code>/..`,
`/slow/..`, `/hang/..` and an on-demand outage), the same tree over a self-signed HTTPS on 8771 (certificate generated
per run under the run folder), RTSP on 8554 from mediamtx (interleaved TCP only). Ports 8799 and 8555 stay closed for
the wrong-port faults, `192.0.2.1` is the dead host. Every request is logged to `<run>/fixture-requests.jsonl`, and a
host-side self-test reads seven known values before any scene trusts the fixtures. ffmpeg runs in the folder it writes:
the DASH muxer writes its segments relative to its working directory.

Phase B instruments besides phase A's: the message listener (`uiautomator events`: a Toast never enters the UI tree,
its accessibility event carries the text; an opened dialog counts too - no tree is dumped while it listens), the focused
window (`dumpsys window`), the fixture request log, and the release wait after a stop (codec, wake lock, audio focus,
foreground service). During video the UI thread draws nothing (SurfaceView), so the main-Looper ping is the P1
main-thread number there.

Choices where the spec left room, each reversible by the owner:

- **B-1** is judged on `am start -W` TotalTime (launch start to first frame drawn, device-clock timestamps, so no
  adb floor bracket). The spec's "first catalog frame" wording would need the UI-tree instrument, whose floor
  (~2 s of adb round trip plus one tree read) cannot resolve a 2,000 ms budget - that number stays recorded beside
  the judged one in every `SC-01-events.json` (`cold_start_ms` + `cold_start_floor_ms`). The owner allowed one debug
  probe for this (decision 14.2, 2026-11-08): the main-Looper ping below.
- **Promoted rows** (decision 14.1, 2026-11-08 and 2026-11-14): B-1, B-3, B-5a and B-7b on the phase A baseline, B-4b,
  B-5b, B-6 and B-7a on the phase D hour windows (`l-20261113-1`); each carries `status: promoted`, the promotion date,
  the baseline it was promoted on and the one command that regenerates it; every other row stays a hypothesis. No row
  is a release gate: the pre-release sweep runs the phase A smoke (`-AuditSerial`) as a report.
- **B-4a by load** (decision 14.1, 2026-11-14): `B-4a-radio` (95-140 MiB) judges radio and other audio-only playback
  (SC-02, SC-04, SC-07, SC-17, SC-22), `B-4a-hls` (140-190 MiB) the video streams of SC-08 and SC-09 (HLS, DASH, RTSP);
  both are hypotheses.
- **Main-Looper ping** (decision 14.2): a debug build carries `AuditPingProvider` (`phone/src/debug`), which registers a
  DUMP-guarded receiver on a background thread; each ping posts one message to the main Looper and logs
  `SpAuditPing: pong run=<nonce> seq=<n> queue_ms=<ms> uptime_ms=<uptime>`, both ends stamped on the device clock, so the
  reading has no adb floor. The line carries a stable tag rather than the `S0025:` probe prefix: the instrument is
  permanent (the release smoke uses it) and a ticket-id line exists only while its ticket waits for a manual test.
  A release build has no receiver; no pong reads as could not verify, never as a pass.
- **Frame rows out of timeline order** (IntendedVsync <= HandleInputStart <= SyncQueued <= FrameCompleted violated -
  seen live on 2026-10-24 on the API 35 image as one row after a `gfxinfo reset`) are dropped and counted in
  `dropped_frames`; more than 10% dropped is COULD NOT VERIFY, mirroring the sampler's lost-sample limit.
- **Slope bands** are OLS with the standard error widened for lag-1 autocorrelation (a counter's samples are not
  independent). A growth finding needs the lower bound above zero, above the budget and above the control band.
- **Blank-run overlap** (section 7 item 5) invalidates a claim of *growth*, never a claim of *bounded growth*: a
  band entirely under the budget passes whatever the control run did, because a moving control can only widen what
  the app is blamed for. Read literally, a flat app overlaps a flat control and could never pass; if the owner wants
  the literal reading, `stats.judge_growth` is the one place to change.
- **Log volume** is the size of a streaming `adb logcat` capture, not `logcat -d`: the buffer is a ring and its size is
  not monotonic over hours.
- **Private counters** (fds, cache and store sizes) need `run-as` on a debuggable build, or root; without either they are
  left empty and named in the summary, and a metric with no control band cannot become a leak finding.
- **Control run**: the same sampler on SystemUI with the app force-stopped. The second control of section 7 item 4 (app
  installed, never started) needs a profile on which the app was never launched and is not produced by `phase-a`.
- **UI-tree reads** go through `adb exec-out uiautomator dump /dev/stdout`; `/dev/tty` under `adb shell` delivers nothing
  on API 35. The tree is filtered to the app's package so the status-bar clock cannot make the screen look changed.

Formats were verified on an API 35 `google_apis_playstore` emulator on 2026-10-23; the framestats clock columns were
re-verified live on 2026-10-24 (the corrupt-reset-row rule above came out of that capture). Not yet seen with a live
subject and re-verified by the first scene that produces them: the `media.resource_manager` block of a process holding
a codec, and `isForeground=true` in an activity-services record of a foreground service.

## Exchange fixture (phase C)

`auditrig/exchange.py` is a disposable exchange server for the phase C scenes (SC-13, SC-14, SC-16, SC-17, SC-18): one
account (`sp-audit-owner`, a password drawn per run and kept in memory), TLS on 8772 behind a certificate generated per run
under `<run>/exchange/`, reached by the emulator at `10.0.2.2:8772`. It speaks the client side of `DEVICE-EXCHANGE` as
`:exchange-core` writes it - `enroll` (password or pairing code), `hello`, `keepalive`, `list`, `subscribe` with `changed`
pushes, `broadcast-start` / `-update` / `-end`, `upload` (chunks counted, not kept), `pairing-request`, `revoke`, `bye` -
and refuses anything else with `unsupported`. It is a measuring stand, not a server: it opens no box and seals nothing of
its own, and it relays only the foreign broadcaster below, which seals its own routes.
`connection_string()` writes the `FMSEXCH1:` quick-join text of SC-16; `announce()` puts a foreign broadcast into the
directory for SC-17. Every frame is an event in `<run>/exchange-events.jsonl` on the host wall clock; the password,
tokens, pairing codes and the connection string are never written, and ids appear as 8 hex of their SHA-256 (section 12).
The self-test (11 checks: the presented fingerprint, a wrong password refused, enroll, hello, directory, broadcast start
and end, an upload counted 3 chunks / 31 bytes, revoke, no secret in the log) runs before any scene trusts it.

**Foreign broadcaster (SC-17).** `auditrig/foreign.py` plays another device of the account: `attach()` lists its device
record and three `AUDIO_ONLY` broadcasts, one per transport, so a scene picks the transport by the title it taps -
`SP Audit Foreign LAN` (`HTTP`, served on 8773), `SP Audit Foreign RELAY` (`https://10.0.2.2:8772/v2/b/<id>/stream`, the
pinned exchange port answering the HTTP request the phone's sealed relay proxy sends) and `SP Audit Foreign TUNNEL`
(`fmsx://10.0.2.2:8772/b/<id>/http`: a `connect` frame, `connected`, TLS on the broadcast's own leaf, then the player's
HTTP request inside that session). Each serves one live ADTS AAC loop (`audio/aac`, the type a phone broadcaster sends),
whole frames only, paced at real time with at most 2 s in hand; `--audio tone` encodes a 330 Hz sine with the tool cache's
ffmpeg into `<run>/exchange/`.

The two routes through the server are sealed, as a receiver plays nothing in clear through the server (`DEVICE-EXCHANGE`
item DP): the RELAY endpoint carries `seal {v: 1, key}` and answers `application/x-fmsx-sealed`, chunked, one record per
chunk (a key ring, then one media record per ADTS frame, sealed under the epoch key the ring hands to the relay group key,
item DL); the TUNNEL endpoint carries `seal {v: 1, pin}`, the `SHA256:` pin of a per-run leaf the broadcaster serves inner
TLS with (item DM). The direct LAN endpoint carries no seal. The keys ride the outward descriptor, the form of a descriptor
handed by hand (item DK): the stand holds no device key to seal a record's box to, and a record without a box is left as
delivered. `auditrig/sealed.py` is the cipher and the framing in the standard library (AES-GCM, the record layer, chunked
HTTP, TLS over a byte stream through memory BIOs); `tests/test_sealed.py` reads it against the NIST GCM cases, a .NET
`AesGcm` reading and the relay vectors of the catalog (`e2e-v1.json`). Keys are drawn per run and live in memory only.

The events `media-request` (with `sealed`), `media-first-byte`, `media-end`, `relay-request`, `tunnel-connect`,
`tunnel-tls-open`, `tunnel-tls-failed` and `tunnel-refused` join the exchange log, ids as 8 hex. Its self-test (15 checks:
the LAN answer and body, an unknown LAN id 404; the RELAY head, a key ring first, the ring opening with the group key and
with no other, the media records equal to the loop, no clear frame in the body; the TUNNEL `connected`, the presented leaf
equal to the seal's pin and not the exchange's, the body inside TLS, an unknown tunnel id `unavailable`; the three records
listed, and their seals as item DP says) runs after the exchange's.

**Phase C driver.** `auditrig/phase_c.py` runs the exchange fixture and the foreign broadcaster for the whole session and
reads the app from outside with phase B's instruments plus four: the fixture's event log (enroll, hello, broadcast start and
end, the streams the app holds open at the server, the broadcaster's media events), the first relay chunk the phone uploads
(`upload-first-chunk`, server clock from the Start tap: the on-air number of B-9a), `dumpsys wifi` locks of the package
(B-9b), and the permission-refusal Snackbar read from the UI tree. Choices, each reversible by the owner:

- The fixture offers `sealed` (`exchange.FEATURES`): the client publishes nothing to a server without it (LIVE-BROADCAST item
  DP, `SERVER_NO_E2E`); the fixture stores the sealed box as written and opens none.
- A shared connection string arrives as the share sheet sends it: `am start -a android.intent.action.SEND` on the exported
  import activity with NEW_TASK | CLEAR_TASK - without the flags a second share is dropped on the task the first one left.
- On air is the first relay chunk at the server, not the first LAN byte: the phone's LAN endpoint answers 401 without the
  account pair (the probe records that status), and the watch binds its listener to its Wi-Fi address, which `adb forward`
  cannot reach.
- The watch scene installs the wear APK with `-g`, joins the image's virtual Wi-Fi `AndroidWifi` (after a start without Wi-Fi
  when the watch is not connected: SC-14 P2) and restores both afterwards. Its Data Layer half runs when `--watch-serial` is
  given and the AVDs are paired (the pairing of 2026-11-18): the phone's Connect watch hand-over (one pairing code, the
  password never crosses), the watch's publish to the relay while it plays, the stop, and Help on the phone - the phone's
  radios are off for that last step, so the browser it opens cannot reach the portal address (section 2 item 4).

## Phase D driver

- Playback starts through the app's deep link (`am start -a android.intent.action.VIEW -d <fixture url>` on MainActivity, the
  route the channel widget falls back to): a search for a fixture row on the real catalog costs 67-138 s (F-0004).
- A Quick Settings tile is bound only while the panel shows it: `cmd statusbar click-tile` is sent after
  `cmd statusbar expand-settings`, or the click is dropped.
- SC-01 starts with the network off (`svc wifi/data disable`) after `pm clear`: the catalog server is outside the rig
  (section 2 item 4); the app is force-stopped before the network returns, so nothing is downloaded.
- SC-04 unplugs the battery (`dumpsys battery unplug`) for `dumpsys deviceidle force-idle` and resets both in `finally`.
- SC-05 reads the app's database and settings store on the host (`run-as cat` of `streams.db` with its WAL), and takes the
  `before` copy after the play, because playing writes the channel's history row.
- One session per emulator boot: on the swiftshader image a second session in the same emulator run hung the guest after
  its backup snapshot (seen twice on 2026-11-13, `d-20261113-2` and `-5`), so the phase D sessions each started from a fresh
  boot of the as-found snapshot. Each session fits one 10-minute foreground call; the SC-22 hour windows do not.

## Phase D hour windows

- A headless pass waits for nothing longer than one foreground call of about ten minutes, so `phase-d-long` is resumable:
  each call with the same `--run-id` is one segment that reads `long-state.json`, does the next piece that fits its
  `--segment-seconds`, writes the state back and exits 2 with `not finished` until the last segment judges the run.
  The first segment backs up, runs the control and opens the stopped window; the last stops the radio, judges both
  windows and proves the rollback. A run folder refuses a call with another plan.
- The radio fixture runs between segments as a detached host process (`fixtures-serve`, radio and playlists only, no
  video encoders); it stops on the stop file the last segment writes, on any invalid run, and at its own deadline
  (both windows plus 2 h), so an abandoned run leaves no server behind for long.
- Samples every 30 s on the window's wall clock, appended to `SC-22-<window>.csv`; the log volume runs on across the
  per-segment captures. Warm-up 300 s; the 180 s control run is fitted with no warm-up of its own
  (`evaluate(.., control_warmup_s=0)`).
- The stopped window opens on the first start after the APK is installed over itself (SC-05 P4); the playing window
  opens after the radio tile pauses and resumes the channel (SC-11 P4) and the task is swiped away with the screen
  off (SC-03 P4). A reconnect is a stream opened at the fixture inside the window.
- The radio plays on when its media session is PLAYING or BUFFERING at a checkpoint (never PAUSED or STOPPED): an
  emulator audio sink that fails its writes drains faster than the fixture serves, so the session alternates the two
  (F-0025). The last segment counts the audio HAL's `pcm_writei failed` lines in the window's captures and prints the
  count beside the check; the PLAYING-only count stays recorded at every checkpoint.

## Disposable profile (section 7 item 7)

One emulator family for the audit: AVD `sp_audit_api35` (Pixel 9 skin, API 35 `google_apis_playstore` x86_64), booted
headless on port 5556; for the watch scenes AVD `sp_audit_wear37` (`wearos_large_round`, API 37 `android-wear-signed`
x86_64, decision 14.3), booted headless on a port of its own (5562 on 2026-11-13: booted in 56 s, Play services and
`com.google.android.wearable.app` present). A session backs up the package list, the three settings dumps, the account digest and both
application data directories into `<run>/backup/` with a manifest that is re-hashed before anything runs, saves the
snapshot `sp-audit-clean`, and rolls back in the end. Every device change goes through `Session.install`,
`put_setting` or `push`, which records it in `recovery-manifest.json`; the rollback restores the snapshot, compares
package-list and settings digests with the backup, and checks every recorded change is gone. A rollback that cannot
prove itself fails the session with exit 2 and names what did not restore. `fakes.FakeDevice` forces each of those
outcomes in the fixture suite.

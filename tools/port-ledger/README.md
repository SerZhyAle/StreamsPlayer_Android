# Port ledger and drift check

Handoff section 6a, mechanism 2: this product copies FastMediaSorter's stream, playback and broadcast code
instead of sharing it, and the carry runs in both directions. The ledger (`docs/port-ledger.jsonl`) records
what was copied from which version; the scripts here keep it honest. The drift scripts read FastMediaSorter
and never write to it; the outbound scripts read this tree and hand a change *to* FastMediaSorter only as a
recorded hand-off - the FastMediaSorter tree is never edited from here (S0078).

| Script | When | What it does |
| --- | --- | --- |
| `record-port.ps1 -Source <fms path> -Destination <path here>` | right after porting a file | adds the row with the source's SHA-256 as it is now, and the destination's normalized hash (`destSha256`: LF, `com.sza.streamsplayer` renamed back to `com.sza.fastmediasorter`) |
| `check-drift.ps1 [-History] [-Json]` | on demand, to read the whole list | lists every ported file whose *source* changed since; exit 1 if any is uncarried |
| `check-outbound.ps1 [-Json]` | on demand; the gate's `-Summary` runs it | the other direction: lists every ported file whose *destination* was edited here since its port, backfill or last carry (`EDITED`), or whose `destSha256` is absent (`NO BASE`) - the raw list of outbound candidates; a row whose current destination version carries an `outboundJudgment` (below) is shown as `judged` and is not a finding |
| `judge-outbound.ps1 -Destination <path here> -Note "<why>"` | an edit made here was read and is NOT an outbound change (a product-specific resource, a carry in a local shape; S0107) | writes the judgment next to the ledger row, pinned to the destination's normalized hash as it is now: the row is `judged` (visible, exit 0) while the destination still hashes to it, `EDITED` again after the next edit; refused when there is nothing to judge, no `destSha256`, or a live hand-off row |
| `backfill-outbound.ps1 [-Date]` | once per ledger that predates S0078; idempotent | records `destSha256` with `outboundBaseline: <date>` for every row that has none: from that date on, an edit made here is detectable |
| `assert-port-drift.ps1` | the start and the end of a pass that edits a ported file; CI-style check any time | the gate: judges the same comparison against `port-drift-baseline.txt`; one verdict line, exit 0 / 1 / 2 (below) |
| `assert-port-drift.ps1 -Release` | start of every release (the pre-release sweep runs it) | ignores both baselines: any uncarried row, `UNPORTED` file or `NEW IN FMS` record is a FAIL; exit 0 exactly when `check-drift.ps1`, `check-scope.ps1` and `check-features.ps1` all exit 0 |
| `assert-port-drift.ps1 -CaptureCheck` | any time; the family acceptance runs it as the E4 capture step | answers only "does every new finding have a ticket": exit 0 or 1, nothing is written |
| `assert-port-drift.ps1 -Capture` | any time; the scheduled daily run | files one Draft ticket per area for every new finding that no spec under `PLAN/` lists yet, through the `sza` plugin's spec-draft |
| `register-drift-capture-task.ps1 [-At HH:mm] [-Force \| -Unregister \| -Show \| -WhatIf]` | once, if the owner wants the daily run on this machine | registers the Windows scheduled task `StreamsPlayer-port-drift-capture` that runs `assert-port-drift.ps1 -Capture`; opt-in, nothing registers it for you |
| `assert-port-drift.ps1 -Summary [-WithAge]` | to see where the family stands | uncarried count, count by module, decided and baseline sizes, the newest uncarried change, the findings of `tools/contracts/check-sync.ps1`, the outbound check when it exists; `-WithAge` adds the oldest uncarried change from `git log` (release class, 5.3 s for 160 rows) |
| `record-port.ps1 ... -Refresh` | after carrying a newer version of a file | the row takes the source's current hash and `destSha256`, gets `carriedOn`, drops `outboundBaseline`, and loses any decision and any outbound judgment made about an older version |
| `decide-drift.ps1 -Source <fms path> -Note "<why>"` | a change is deliberately not carried | writes the decision next to the row, pinned to that source version |
| `record-outbound.ps1 -Source <fms path> -Destination <path here> -Summary "<what>" -Kind ...` | an edit made here is judged an outbound candidate (a phase B class 4 or 5) | writes or updates its row in `docs/port-outbound.jsonl`, the hand-off record: destination, source, `destSha256`, summary, kind, channel, `sentOn`, `fmsRef`, status, note |
| `record-outbound.ps1 -Outbound` | the release candidate list, or on demand | lists the hand-off rows not yet sent; exit 1 while at least one is `proposed` (at the release candidate no row stays `proposed` without a note) |
| `write-port-scope.ps1` | after a triage decision or a scope change (S0081) | regenerates `docs/port-scope.jsonl` from `docs/port-scope-decisions.jsonl`: the donor-scope prefixes of the handoff source map plus one excluded or gap row per file or glob; validates reasons, refs and gap tickets, and never writes to FastMediaSorter |
| `check-scope.ps1` | after a triage decision, a carry, or a FastMediaSorter change; with `check-drift.ps1` at the start and end of a pass that touches a ported file | walks the donor scope and accounts for every file: a ledger row, an excluded row or a gap row; lists the rest as `UNPORTED`; exit 0 all accounted for, 1 at least one UNPORTED, 2 could not run |
| `check-features.ps1` | after a manifest or inventory change; the gate calls it (`-DestinationRoot` resolves pointers and gap tickets against another root) | compares the active FastMediaSorter feature records of the scope declared in `docs/feature-parity.jsonl` with the manifest rows: a new id without a row is `NEW IN FMS`, a row without a record is `REMOVED`, a present row's pointer and a gap row's ticket are verified; exit 0 green, 1 findings, 2 could not run |
| `test-port-ledger.ps1` | release; record as a RELEASE item after editing these scripts | self-test on a throw-away tree; touches neither repository |

Paths are relative to their repository root, with forward slashes. The FastMediaSorter root is
`P:\ANDROID\FastMediaSorter_mob_v2` unless `-SourceRoot` or `$env:STREAMSPLAYER_FMS_ROOT` says otherwise.

A decision stops covering a file the moment FastMediaSorter changes it again: the next change is drift until
it is carried or decided too. An empty ledger is in step by definition. Exit codes of `check-drift.ps1`:
0 nothing uncarried, 1 at least one `DRIFT`, `SOURCE GONE` or `NO DEST` row, 2 the check could not run.

Exit codes of `check-outbound.ps1` follow the same shape: 0 nothing listed, 1 at least one `EDITED`,
`NO DEST` or `NO BASE` row, 2 the check could not run. An `EDITED` row is assessed by reading it: an
outbound candidate (record it in `docs/port-outbound.jsonl` via `record-outbound.ps1`), an edit that is not
outbound (judge it with `judge-outbound.ps1`), or a carry whose `-Refresh` is still missing. A behaviour change
is always catalog-first (handoff section 6a rule 3): the catalog is amended before it is implemented anywhere, in
both trees; a hand-off row never replaces that.

A judged-not-outbound edit (S0107) is the other direction's counterpart of a drift decision. `judge-outbound.ps1`
writes `outboundJudgment` (`destSha256`, `note`, `judgedOn`) into the ledger row; `sourceSha256` and `destSha256`
stay as they were, so no carry is stated that did not happen. `check-outbound.ps1` reports the row as `judged`
- one line with the note, counted in the closing line (`OK: no destination edited here (N in step, M judged not
outbound)`) and in `-Json` (`judged`, `judgedRows`) - while the destination still hashes to the pinned value, and
exits 0 when nothing else is listed. A strings, manifest or dimens file always differs from FastMediaSorter's, so
the judgment is made once per version: the next edit made here makes the row `EDITED` again, and calling the script
again replaces the judgment. A row with a hand-off row in `docs/port-outbound.jsonl` other than `declined` cannot be
judged (the two records would say opposite things), `NO BASE` and `NO DEST` are never covered by a judgment, and
a carry (`record-port.ps1 -Refresh`) drops it. `-Summary` of the gate prints the check's closing line, so it shows
the judged count too.

## The scope and feature manifests (S0081)

`docs/port-scope.jsonl` (generated, never hand-edited) says which FastMediaSorter files the standing law
covers: whole packages of the streams sub-program, name rules in the mixed packages, the whole wear and
watch face modules. `docs/port-scope-decisions.jsonl` is the hand-authored triage: excluded rows with a
reason (`sorter-only`, `view-layer-new-from-windows`, `flavor-gated`, `replaced-by-own`, `not-applicable`;
the last two name their deciding source in `ref`) and gap rows with their Draft ticket. Row order is match
precedence: a specific row must come before a broad glob that would swallow it. The ledger rows (ported)
plus the excluded and gap rows must cover every file under the scope; the rest is UNPORTED and
`check-scope.ps1` lists it with exit 1.

`docs/feature-parity.jsonl` carries the same accounting one level up: one row per active FastMediaSorter
feature record of the declared scope (`present` with a pointer that exists, `excluded` with a reason, `gap`
with a ticket, `not-applicable`), plus the `sp-only` rows this product ships beyond FastMediaSorter (the
S0078 outbound input). The scope row declares the areas, the wear keyword rule, the `extras` (records of other
areas that the owner's boundary decision, S0081 D1 of 2026-11-14, placed inside the boundary or decided out of it)
and the `pendingD1` records waiting for such an answer; a declared-but-unrowed pending record is not a finding, and
the list is empty since the answer. A record that FastMediaSorter adds later is `NEW IN FMS` until it has a row; by
the owner's D2 answer a feature found missing that way goes to a later package, not to the first one. Exit codes of
both checks follow `CHECK-VERDICT` section 2: 0 green, 1 findings, 2 could not look.

## The gate and its baseline (S0073)

`port-drift-baseline.txt` holds the drift that was accepted when the gate was introduced, one line per FastMediaSorter source:
`<source path>|<source SHA-256 when accepted>|<date accepted>`. The gate, with the standing of each finding:

| Finding | Meaning | What ends it |
| --- | --- | --- |
| `NEW-DRIFT` | an uncarried row that no baseline line covers - FastMediaSorter changed the file after the line's hash | carry it (`record-port.ps1 -Refresh`) or decide it (`decide-drift.ps1`) |
| `STALE-BASELINE` | a baseline line that covers no uncarried row any more (carried, decided, changed again, or no row) | delete the line: the baseline only falls |
| `BASELINE-RISE` | a baseline line that the copy at `HEAD` lacks | commit the edit with its reason; accepting debt is an act made on purpose |
| `BAD-BASELINE` | a line that is not `<source>\|<sha256 or missing>\|<yyyy-MM-dd>`, or a source named twice | fix the line |
| `UNCARRIED` | `-Release` only: any uncarried row, baseline or not | carry or decide it |
| `UNPORTED` | a donor-scope file that no ledger, excluded or gap row accounts for (S0081; the catalog's `NEW SOURCE`, PORT-LEDGER rule 5) | port it, or write its excluded or gap row in `docs/port-scope-decisions.jsonl` and run `write-port-scope.ps1`; or accept it in the scope baseline |
| `NEW IN FMS` | an active FastMediaSorter feature record of the declared scope with no row in `docs/feature-parity.jsonl` | write the row; or accept it in the scope baseline |
| `REMOVED`, `BROKEN` | a feature row whose record left the scope; a row whose pointer, gap ticket or reason is bad (`check-features.ps1`) | fix the manifest; never accepted by a baseline |

Exit codes follow `CHECK-VERDICT` section 2, the last line on stdout is the verdict line, `assert-port-drift: PASS (..)`, `FAIL (..)` or
`COULD NOT VERIFY (..)`: 0 passed, 1 at least one finding, 2 the gate could not look (no source root, a malformed ledger, no
baseline file, no committed copy of the baseline to compare with - the baseline file must be in `HEAD`, or `-CommittedBaseline`
names a file that stands for it). The baseline is a set baseline (`CHECK-BASELINE` section 3): `-ShowAccepted` lists every row it
covers, and a run always prints how many.

A baseline line covers every uncarried row of its source while the source still hashes to the recorded value; the next
FastMediaSorter change to that file ends the cover, as with a decision.

Scope and features (S0092): the ledger lists only what was ported, so a file or a feature that FastMediaSorter added after the
port is invisible to `check-drift.ps1`. The gate therefore also runs `check-scope.ps1` and `check-features.ps1` against the
manifests of the destination root (`docs/port-scope.jsonl`, `docs/feature-parity.jsonl`; the feature inventory is
`docs/ALL_FEATURES.jsonl` of the source root). `UNPORTED` and `NEW IN FMS` are accepted by a second set baseline,
`port-scope-baseline.txt`, whose lines are `UNPORTED|<source path>|<yyyy-MM-dd>` and `NEW IN FMS|<feature id>|<yyyy-MM-dd>`; it
follows the rules of the drift baseline (`STALE-BASELINE`, `BASELINE-RISE` against its copy at `HEAD`, `BAD-BASELINE`), is read only
when it has a line, and `-Release` ignores it. A manifest that is absent is never a silent pass: the verdict line says
`scope NOT CHECKED` (or `features NOT CHECKED`); a check that cannot run is `COULD NOT VERIFY`. The 30 files of the owner's
boundary decision D1 of S0081 were accepted in `port-scope-baseline.txt` until the owner's answer of 2026-11-14 wrote their
decisions; the baseline holds no line since.

Drift becomes a ticket (S0092): in the default mode every new finding (`NEW-DRIFT`, `UNPORTED`, `NEW IN FMS`) that no spec under
`PLAN/` lists is printed with the exact spec-draft command of the `sza` plugin, one Draft ticket per area (slug
`port-drift-carry-<phone|wear|watchface|exchange-core|other|features>-<yyyymmdd>`, `-2`, `-3` for a second one on the same day),
and its text is written under `temp/port-drift/<yyyymmdd>/` (scratch). A ticket lists its items as `- port-drift-item: <key>`
lines (`DRIFT <source> @ <12 hex of the source hash>`, `UNPORTED <path>`, `NEW IN FMS <id>`), so the tickets are the record and
nothing is captured twice; the next FastMediaSorter change to a source changes the hash in its key and is new again.
`-Capture` runs the commands, `-CaptureCheck` only counts; in these two modes the exit code answers the capture question (0 every
new finding has a ticket, 1 one has none or a capture failed, 2 could not verify) and the plain verdict is still listed above.
Neither combines with `-Release`, and both need the baselines in `HEAD` like the plain gate. The scheduled daily run is opt-in
(`register-drift-capture-task.ps1`); a captured ticket is a Draft that the owner orders or holds.

Run every script as `pwsh -NoProfile -File tools/port-ledger/<script>.ps1 ..` from the repository root.

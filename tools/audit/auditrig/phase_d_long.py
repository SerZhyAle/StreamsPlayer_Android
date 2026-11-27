"""Phase D hour windows (S0025 SC-22, with P4 of SC-03, SC-05 and SC-11): hours stopped, then hours playing, sampled
from outside the process.

A headless pass waits for nothing longer than one foreground call of about ten minutes, so the run is resumable: every
invocation of `rig.py phase-d-long` with the same --run-id is one segment that reads `long-state.json` in the run
folder, does the next piece of work that fits its time budget, writes the state back and exits. The first segment
backs the device up; the last one proves the rollback. Between segments the device keeps running and the radio
fixture keeps serving: it is a detached host process (`rig.py fixtures-serve`) that stops on a stop file or at its
own deadline, so a run abandoned half-way cannot leave a server behind for longer than the run was planned to take.

The two windows:
  stopped   the app started fresh after the APK was installed over itself (SC-05's update), left on the catalog with
            nothing playing; mode `idle` (B-5a, B-5b, B-7b).
  playing   the fixture radio started through the deep link, paused and resumed through the radio tile (SC-11), the
            task then swiped away (SC-03) and the screen switched off: the radio plays on in its service for hours;
            mode `playing` (B-4a-radio, B-4b, B-5a, B-5b, B-7a). The stream count at the fixture shows any reconnect.
"""
import csv
import json
import os
import re
import subprocess
import sys
import time

from . import evaluate as evaluate_module
from . import instruments, latency, session, streams
from . import sampler as sampler_module
from .adb import Adb, find_adb
from .phase_a import ACTIVITY, CONTROL_PACKAGE, PACKAGE, _environment, _sample, _write_json
from .phase_b import check, holds, import_playlist, outcome_verdict, pid_of, playing_sessions, release_after, uid_of, wait_until
from .phase_d import (RADIO_A, RADIO_TILE, _NoSession, app_task_id, clear_crashes, crashes, launch, play_url, state_now,
                      stop_playback, tile)
from .verdict import COULD_NOT_VERIFY, FAIL, PASS, CouldNotVerify

STATE = 'long-state.json'
SERVE_READY = 'fixture-serve.json'
SERVE_STOP = 'fixture-serve.stop'
INTERVAL_S = 30.0
WARMUP_S = 300.0
CONTROL_S = 180.0
RESERVE_S = 40.0  # sampling stops this long before the segment's budget ends
SETUP_NEEDS_S = 420.0  # backup, control run, import, update: the first segment does nothing else
TRANSITION_NEEDS_S = 150.0
FINISH_NEEDS_S = 360.0  # the stop, the release, the judging, the rollback with its snapshot load
STOPPED_ROWS = ('B-5a', 'B-5b', 'B-7b')
PLAYING_ROWS = ('B-4a-radio', 'B-4b', 'B-5a', 'B-5b', 'B-7a')
HAL_WRITE_FAILURE = b'pcm_writei failed'


# ---------------------------------------------------------------- pure pieces (fixture-tested)
def next_step(state, now):
    """What the run does next: setup, sample-stopped, start-playing, sample-playing, finish or done."""
    if state is None:
        return 'setup'
    if state.get('done'):
        return 'done'
    windows = state.get('windows', {})
    if 'playing' in windows:
        return 'sample-playing' if now < windows['playing']['end'] else 'finish'
    if 'stopped' in windows:
        return 'sample-stopped' if now < windows['stopped']['end'] else 'start-playing'
    return 'setup'


def sample_until(window_end, now, segment_left_s):
    """The wall time this segment samples to: the window's end or the segment's budget less the reserve, whichever
    comes first; None when less than one interval is left (the next segment carries on)."""
    until = min(window_end, now + segment_left_s - RESERVE_S)
    return until if until - now >= INTERVAL_S else None


def append_rows(csv_path, rows):
    """Append sampler rows to one window CSV across segments; the header is written once."""
    new = not os.path.isfile(csv_path)
    with open(csv_path, 'a', newline='', encoding='utf-8') as handle:
        writer = csv.writer(handle)
        if new:
            writer.writerow(sampler_module.COLUMNS)
        for row in rows:
            writer.writerow(['' if row[name] is None else row[name] for name in sampler_module.COLUMNS])


def radio_streams(requests_path, since):
    """Radio streams of the fixture log from `since` (wall time): (opened, closed) - a reconnect opens a second."""
    opened = closed = 0
    if not os.path.isfile(requests_path):
        return 0, 0
    with open(requests_path, encoding='utf-8') as handle:
        for line in handle:
            entry = json.loads(line)
            if entry['t'] < since or not entry['path'].startswith('/radio/'):
                continue
            if entry['status'] == 100:
                opened += 1
            elif entry['status'] == 200:
                closed += 1
    return opened, closed


def live_sessions(text):
    """Sessions of the package in `dumpsys media_session` that play on: PLAYING, or BUFFERING while the sink refills.
    An emulator audio sink that fails its writes drains faster than real time, so a live radio alternates the two every
    few seconds (F-0025); a PAUSED or STOPPED session is never counted."""
    return len(re.findall(r'package=' + re.escape(PACKAGE) + r'[\s\S]*?state=PlaybackState \{state=(?:PLAYING|BUFFERING)', text))


def hal_failures(run_dir, window):
    """Audio HAL write failures (`pcm_writei failed`) in a window's log captures: the F-0025 sink artifact, counted
    beside the played-on check so a BUFFERING alternation is read against it."""
    prefix = f'SC-22-{window}.logcat-'
    count = 0
    for name in sorted(os.listdir(run_dir)):
        if name.startswith(prefix):
            with open(os.path.join(run_dir, name), 'rb') as handle:
                count += sum(line.count(HAL_WRITE_FAILURE) for line in handle)
    return count


def log_offset(run_dir, window):
    """Bytes of the earlier segments' log captures of a window: the log volume column runs on across segments."""
    prefix = f'SC-22-{window}.logcat-'
    return sum(os.path.getsize(os.path.join(run_dir, name)) for name in os.listdir(run_dir) if name.startswith(prefix))


def load_state(run_dir):
    path = os.path.join(run_dir, STATE)
    if not os.path.isfile(path):
        return None
    with open(path, encoding='utf-8') as handle:
        return json.load(handle)


def save_state(run_dir, state):
    path = os.path.join(run_dir, STATE)
    with open(path + '.tmp', 'w', encoding='utf-8') as handle:
        json.dump(state, handle, indent=2, sort_keys=True)
    os.replace(path + '.tmp', path)


# ---------------------------------------------------------------- the detached radio fixture
def serve(repo, run_dir, deadline_s):
    """The body of `rig.py fixtures-serve`: the radio fixture on loopback until the stop file or the deadline."""
    fixtures = streams.FixtureServers(repo, run_dir, log=lambda *_: None).start(live=False)
    try:
        checks = fixtures.selftest(live=False)
        _write_json(os.path.join(run_dir, SERVE_READY), {'pid': os.getpid(), 'started': time.time(), 'deadline_s': deadline_s,
                                                         'selftest': checks})
        ends = time.monotonic() + deadline_s
        stop = os.path.join(run_dir, SERVE_STOP)
        while time.monotonic() < ends and not os.path.isfile(stop):
            time.sleep(2)
        reason = 'stop file' if os.path.isfile(stop) else 'deadline'
    finally:
        fixtures.stop()
    return PASS, f'radio fixture served until the {reason}; {len(checks)} self-test checks'


def start_server(repo, run_dir, deadline_s):
    """Start `rig.py fixtures-serve` detached from this process and wait for its ready file."""
    rig = os.path.join(repo, 'tools', 'audit', 'rig.py')
    log = open(os.path.join(run_dir, 'fixture-serve.log'), 'w', encoding='utf-8')
    flags = 0
    if os.name == 'nt':
        flags = subprocess.DETACHED_PROCESS | subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.CREATE_NO_WINDOW
    args = [sys.executable, rig, 'fixtures-serve', '--run-dir', run_dir, '--deadline-seconds', str(int(deadline_s))]
    try:
        process = subprocess.Popen(args, stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, cwd=repo,
                                   creationflags=flags | (subprocess.CREATE_BREAKAWAY_FROM_JOB if os.name == 'nt' else 0))
    except OSError:  # a job that forbids breakaway: still detached, just inside the job
        process = subprocess.Popen(args, stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, cwd=repo, creationflags=flags)
    ready = os.path.join(run_dir, SERVE_READY)
    if wait_until(lambda: os.path.isfile(ready) or process.poll() is not None, 90, 0.5) is None or not os.path.isfile(ready):
        raise CouldNotVerify('the detached radio fixture did not report ready (see fixture-serve.log)')
    with open(ready, encoding='utf-8') as handle:
        return json.load(handle)


def stop_server(run_dir):
    with open(os.path.join(run_dir, SERVE_STOP), 'w', encoding='utf-8') as handle:
        handle.write('stop\n')


def server_alive(run_dir):
    try:
        with open(os.path.join(run_dir, SERVE_READY), encoding='utf-8') as handle:
            pid = json.load(handle)['pid']
    except (OSError, ValueError, KeyError):
        return False
    if os.name == 'nt':
        out = subprocess.run(['tasklist', '/FI', f'PID eq {pid}', '/NH'], capture_output=True, text=True, timeout=20).stdout
        return str(pid) in out
    try:
        os.kill(pid, 0)
        return True
    except OSError:
        return False


# ---------------------------------------------------------------- segments
def _session(adb, run_dir, debug):
    if debug:
        return _NoSession(adb)
    current = session.Session(session.AdbDevice(adb), run_dir, PACKAGE)
    if os.path.isfile(current.recovery_path):
        with open(current.recovery_path, encoding='utf-8') as handle:
            current.recovery = json.load(handle)
    return current


def setup(adb, apk, run_dir, repo, plan, command, debug):
    passed = instruments.live_selftest(adb)
    print(f'instrument self-test: {len(passed)} live checks passed')
    _write_json(os.path.join(run_dir, 'environment.json'), _environment(adb, apk, repo, command))
    deadline = plan['stopped_s'] + plan['playing_s'] + 7200
    ready = start_server(repo, run_dir, deadline)
    print(f'radio fixture (detached, pid {ready["pid"]}, deadline {deadline} s): ' + '; '.join(ready['selftest']))
    current = _session(adb, run_dir, debug)
    if not debug:
        manifest = current.backup()
        print(f'backup verified: {len(manifest["files"])} files, snapshot {manifest["snapshot"]}')
    current.put_setting('system', 'screen_off_timeout', '2147483647')
    adb.shell('input keyevent KEYCODE_WAKEUP')
    adb.shell('wm dismiss-keyguard')
    adb.shell(f'am force-stop {PACKAGE}')
    time.sleep(2)
    print(f'control run: {CONTROL_S:g} s on {CONTROL_PACKAGE}')
    _sample(adb, run_dir, 'control', CONTROL_PACKAGE, CONTROL_S, 'shell')
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(4)
    ui = latency.Ui(adb, PACKAGE)
    toast = import_playlist(adb, ui, f'http://{streams.HOST}:{streams.HTTP_PORT}/fixtures.m3u', 60)
    print(f'fixture import: {toast}')
    if not toast:
        raise CouldNotVerify('the fixture playlist import showed no result message')
    events = {'import_toast': toast}
    # SC-05: the update installed over the app, then the first start after it opens the stopped window
    started = time.monotonic()
    current.install(apk, PACKAGE)
    events['install_ms'] = round((time.monotonic() - started) * 1000.0, 1)
    time.sleep(3)
    clear_crashes(adb)
    events['launch_after_update'] = launch(adb)
    time.sleep(10)
    uid = uid_of(adb)
    events['holds_at_start'] = holds(adb, uid, pid_of(adb))
    now = time.time()
    return {'plan': plan, 'uid': uid, 'base_codecs': events['holds_at_start'].get('codecs') or 0, 'segments': [],
            'windows': {'stopped': {'t0': now, 'end': now + plan['stopped_s']}}, 'events': {'setup': events}}


def sample_window(adb, run_dir, state, window, until):
    """Sample one window from now to `until` (wall time), appended to SC-22-<window>.csv on the window's clock."""
    t0 = state['windows'][window]['t0']
    index = len([s for s in state['segments'] if s.get('window') == window])
    offset = log_offset(run_dir, window)
    tail = sampler_module.LogTail(adb, os.path.join(run_dir, f'SC-22-{window}.logcat-{index:03d}.txt'))
    tail.start()
    sampler = sampler_module.Sampler(adb, PACKAGE, 'auto', None)
    sampler.detect_access()
    rows = []
    try:
        while True:
            row = sampler.sample(time.time() - t0)
            row['log_bytes'] = offset + tail.size()
            rows.append(row)
            append_rows(os.path.join(run_dir, f'SC-22-{window}.csv'), [row])
            next_at = time.time() + INTERVAL_S
            if next_at > until:
                break
            time.sleep(max(0.0, next_at - time.time()))
    finally:
        tail.stop()
    lost = len([r for r in rows if not r['ok']])
    return {'samples': len(rows), 'lost': lost, 'unavailable': dict(sampler.unavailable)}


def checkpoint(adb, run_dir, state, window):
    """What the device shows between two segments: the radio still on one stream, no crash, the server alive."""
    point = {'t': round(time.time(), 1), 'window': window, 'pid': pid_of(adb), 'server_alive': server_alive(run_dir)}
    if window == 'playing':
        point['sessions'] = playing_sessions(adb)
        point['live_sessions'] = live_sessions(adb.shell('dumpsys media_session'))
        point['streams'] = stream_counts(run_dir, state)
    point['crashes'] = crashes(adb)
    return point


def stream_counts(run_dir, state):
    """Streams opened inside the playing window (a reconnect), and streams open now (opened less closed since the play)."""
    path = os.path.join(run_dir, 'fixture-requests.jsonl')
    opened_in_window, _ = radio_streams(path, state['windows']['playing']['t0'])
    opened, closed = radio_streams(path, state['events']['start_playing']['play_from'])
    return {'opened_in_window': opened_in_window, 'open_now': opened - closed}


def start_playing(adb, run_dir, state):
    """SC-11's radio tile and SC-03's swipe on the way into the playing window."""
    events = {'play_from': round(time.time(), 3)}
    adb.shell('input keyevent KEYCODE_WAKEUP')
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    events['play_ms'] = play_url(adb, RADIO_A)
    if events['play_ms'] is None:
        raise CouldNotVerify('the fixture radio did not start through the deep link')
    time.sleep(3)
    events['radio_tile_add'] = tile(adb, 'add-tile', RADIO_TILE)
    time.sleep(2)
    try:
        adb.shell('input keyevent KEYCODE_HOME')
        time.sleep(2)
        tile(adb, 'click-tile', RADIO_TILE)
        events['radio_tile_pause_ms'] = wait_until(lambda: playing_sessions(adb) == 0, 10)
        time.sleep(2)
        tile(adb, 'click-tile', RADIO_TILE)
        events['radio_tile_play_ms'] = wait_until(lambda: playing_sessions(adb) == 1, 15)
        adb.shell('cmd statusbar collapse')
    finally:
        events['radio_tile_remove'] = tile(adb, 'remove-tile', RADIO_TILE)
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    task = app_task_id(adb.shell('dumpsys activity recents'), PACKAGE)
    adb.shell('input keyevent KEYCODE_HOME')
    time.sleep(1)
    if task is not None:
        adb.shell(f'am stack remove {task}')
    events['task_removed'] = task
    time.sleep(8)
    adb.shell('input keyevent KEYCODE_SLEEP')
    time.sleep(2)
    events['after_swipe'] = state_now(adb, state['uid'])
    events['after_swipe']['sessions'] = playing_sessions(adb)
    if not events['after_swipe']['sessions']:
        raise CouldNotVerify('the radio did not play on after the tile and the swipe: the playing window has nothing to sample')
    now = time.time()
    state['windows']['playing'] = {'t0': now, 'end': now + state['plan']['playing_s']}
    state['events']['start_playing'] = events


def finish(adb, run_dir, state, by_id, debug):
    """The stop, the release, the judging of both windows, the server stopped, the rollback."""
    events = {}
    ui = latency.Ui(adb, PACKAGE)
    adb.shell('input keyevent KEYCODE_WAKEUP')
    adb.shell('wm dismiss-keyguard')
    playing = state['windows']['playing']
    events['sessions_at_end'] = playing_sessions(adb)
    events['live_sessions_at_end'] = live_sessions(adb.shell('dumpsys media_session'))
    events['hal_write_failures'] = hal_failures(run_dir, 'playing')
    events['streams'] = stream_counts(run_dir, state)
    events['stop'] = stop_playback(adb, ui)
    events['codec_release_ms'], events['holds_after_stop'] = release_after(adb, state['uid'], state['base_codecs'])
    events['crashes'] = crashes(adb)
    adb.shell(f'am force-stop {PACKAGE}')
    stop_server(run_dir)
    state['events']['finish'] = events
    _write_json(os.path.join(run_dir, 'SC-22-events.json'), state['events'])
    warmup = 0.0 if debug else WARMUP_S  # a debug pass's windows are minutes long
    verdicts = [judge_window('SC-22 stopped window (SC-05 P4)', [by_id[i] for i in STOPPED_ROWS], run_dir, 'stopped', 'idle', warmup),
                judge_window('SC-22 playing window (SC-03 P4, SC-11 P4)', [by_id[i] for i in PLAYING_ROWS], run_dir, 'playing', 'playing', warmup),
                outcome_verdict('SC-22 P1-P3 hour window outcomes', outcome_checks(state), outcome_numbers(state))]
    if debug:
        rollback = 'debug pass: no backup, no rollback - not a session, never cited'
    else:
        try:
            _session(adb, run_dir, debug).rollback()
            rollback = 'rollback proved: snapshot restored, package list and settings digests equal the backup'
        except CouldNotVerify as error:
            verdicts.append({'scene': 'session', 'code': COULD_NOT_VERIFY, 'detail': str(error), 'rows': []})
            rollback = f'rollback did not verify: {error}'
    return verdicts, rollback


def abort(adb, run_dir, debug, reason):
    """An invalid run (section 7 item 5): the server stopped, the device rolled back when a backup exists, the reason kept."""
    print(f'invalid run: {reason}')
    stop_server(run_dir)
    verdicts = [{'scene': 'SC-22', 'code': COULD_NOT_VERIFY, 'detail': f'invalid run: {reason}', 'rows': []}]
    if debug or not os.path.isfile(os.path.join(run_dir, 'backup', 'manifest.json')):
        return verdicts, 'no backup was taken: nothing to roll back' if not debug else 'debug pass: no backup, no rollback - not a session, never cited'
    try:
        _session(adb, run_dir, debug).rollback()
        return verdicts, 'rollback proved: snapshot restored, package list and settings digests equal the backup'
    except CouldNotVerify as error:
        verdicts.append({'scene': 'session', 'code': COULD_NOT_VERIFY, 'detail': str(error), 'rows': []})
        return verdicts, f'rollback did not verify: {error}'


def judge_window(label, rows, run_dir, window, mode, warmup_s=WARMUP_S):
    try:
        control = os.path.join(run_dir, 'control.csv')
        inputs = evaluate_module.load_inputs(sampler_csv=os.path.join(run_dir, f'SC-22-{window}.csv'),
                                             control_csv=control if os.path.isfile(control) else None)
        results = evaluate_module.evaluate(rows, inputs, mode, warmup_s, control_warmup_s=0.0)
        lines = [f'{row["id"]:5} {state.upper():9} {detail}  [{row.get("status", "hypothesis")}] {row["title"]}' for row, state, detail in results]
        code, detail = evaluate_module.judge(results)
    except CouldNotVerify as error:
        lines, code, detail = [f'invalid run: {error}'], COULD_NOT_VERIFY, str(error)
    return {'scene': label, 'code': code, 'detail': detail, 'rows': lines}


def _live(point, plain='sessions'):
    """Sessions playing on at a checkpoint; a state written before the F-0025 follow-up has the PLAYING count only."""
    key = 'live_sessions' if plain == 'sessions' else 'live_' + plain
    return point.get(key, point.get(plain))


def outcome_checks(state):
    events = state['events']
    setup_events, start, end = events.get('setup', {}), events.get('start_playing', {}), events.get('finish', {})
    points = [p for p in state['segments'] if 'checkpoint' in p]
    playing = [p['checkpoint'] for p in points if p['checkpoint']['window'] == 'playing']
    stopped = [p['checkpoint'] for p in points if p['checkpoint']['window'] == 'stopped']
    pids = {p['pid'] for p in playing + stopped if p.get('pid')}
    crashes_seen = sorted({c for p in playing + stopped for c in p.get('crashes', [])} | set(end.get('crashes', [])))
    streams_end = end.get('streams') or {}
    return [
        check('the first start after the update opened the stopped window', setup_events.get('launch_after_update', {}).get('total_ms') is not None,
              json.dumps(setup_events.get('launch_after_update'))),
        check('the radio tile paused and resumed the channel on the way in', start.get('radio_tile_pause_ms') is not None and start.get('radio_tile_play_ms') is not None,
              f'pause {start.get("radio_tile_pause_ms")} ms, resume {start.get("radio_tile_play_ms")} ms'),
        check('the radio played on after the swipe at every checkpoint (PLAYING, or BUFFERING while the sink refills)',
              bool(playing) and all(_live(p) == 1 for p in playing) and _live(end, 'sessions_at_end') == 1,
              'playing on ' + ', '.join(str(_live(p)) for p in playing) + f'; at the end {_live(end, "sessions_at_end")}; PLAYING '
              + ', '.join(str(p.get('sessions')) for p in playing) + f'; audio HAL write failures {end.get("hal_write_failures")}'),
        check('one stream over the whole playing window (no reconnect)', streams_end.get('opened_in_window') == 0 and streams_end.get('open_now') == 1
              and all(p['streams']['open_now'] == 1 for p in playing),
              f'{streams_end.get("opened_in_window")} stream(s) opened inside the window, {streams_end.get("open_now")} open before the stop; '
              'open at the checkpoints ' + ', '.join(str(p['streams']['open_now']) for p in playing)),
        check('one process over both windows (no death, no restart)', len(pids) == 1, ', '.join(sorted(pids)) or 'no pid read'),
        check('the radio fixture served the whole run', all(p.get('server_alive') for p in playing + stopped), 'alive at every checkpoint'
              if all(p.get('server_alive') for p in playing + stopped) else 'gone at a checkpoint'),
        check('the stop after hours releases everything', end.get('codec_release_ms') is not None, json.dumps(end.get('holds_after_stop'))),
        check('no crash of the app over the run', not crashes_seen, '; '.join(crashes_seen[:3]) or 'crash buffer clean'),
    ]


def outcome_numbers(state):
    setup_events, end = state['events'].get('setup', {}), state['events'].get('finish', {})
    return {'launch_after_update': setup_events.get('launch_after_update'), 'install_ms': setup_events.get('install_ms'),
            'stopped_h': round((state['windows']['stopped']['end'] - state['windows']['stopped']['t0']) / 3600.0, 2),
            'playing_h': round((state['windows']['playing']['end'] - state['windows']['playing']['t0']) / 3600.0, 2),
            'codec_release_ms': end.get('codec_release_ms'), 'segments': len(state['segments'])}


def summarize(verdicts, rollback, run_id):
    for entry in verdicts:
        print(f'--- {entry["scene"]}')
        for line in entry['rows']:
            print(f'    {line}')
        print(f'    => exit {entry["code"]}: {entry["detail"]}')
    print(rollback)
    codes = [v['code'] for v in verdicts]
    if FAIL in codes:
        return FAIL, f'{codes.count(FAIL)} hour-window check(s) failed or over budget; run folder temp/S0025/{run_id}'
    if COULD_NOT_VERIFY in codes or not codes:
        return COULD_NOT_VERIFY, f'{codes.count(COULD_NOT_VERIFY)} hour-window check(s) undecided or invalid; run folder temp/S0025/{run_id}'
    return PASS, f'{len(codes)} hour-window check(s) within budget; run folder temp/S0025/{run_id}'


def run_phase_d_long(serial, apk, run_id, repo, stopped_s, playing_s, segment_s, command='', debug=False):
    budget_ends = time.monotonic() + segment_s
    run_dir = os.path.join(repo, 'temp', 'S0025', run_id)
    os.makedirs(run_dir, exist_ok=True)
    state = load_state(run_dir)
    if state is not None and state['plan'] != {'stopped_s': stopped_s, 'playing_s': playing_s, 'debug': debug}:
        return COULD_NOT_VERIFY, f'the run folder was started with another plan ({json.dumps(state["plan"])}); resume it with that plan'
    if next_step(state, time.time()) == 'done':
        return summarize(state['verdicts'], state['rollback'], run_id)
    adb = Adb(serial, find_adb(repo)).require_device()
    by_id = {r['id']: r for r in evaluate_module.load_budgets(os.path.join(repo, 'tools', 'audit', 'budgets.json'))}
    try:
        while True:
            left = budget_ends - time.monotonic()
            step = next_step(state, time.time())
            if step == 'setup':
                state = setup(adb, apk, run_dir, repo, {'stopped_s': stopped_s, 'playing_s': playing_s, 'debug': debug}, command, debug)
                state['segments'].append({'step': 'setup', 't': round(time.time(), 1)})
            elif step in ('sample-stopped', 'sample-playing'):
                window = step.split('-')[1]
                ends_in = state['windows'][window]['end'] - time.time()
                until = sample_until(state['windows'][window]['end'], time.time(), left)
                if until is None and ends_in < INTERVAL_S and ends_in < left - RESERVE_S:
                    time.sleep(max(0.0, ends_in) + 0.5)  # the last stretch of the window is shorter than one interval
                    continue
                if until is None:
                    break
                summary = sample_window(adb, run_dir, state, window, until)
                state['segments'].append({'step': step, 'window': window, 't': round(time.time(), 1), 'summary': summary,
                                          'checkpoint': checkpoint(adb, run_dir, state, window)})
                print(f'{window}: {summary["samples"]} sample(s), {summary["lost"]} lost; window '
                      f'{(time.time() - state["windows"][window]["t0"]) / 3600.0:.2f} of '
                      f'{(state["windows"][window]["end"] - state["windows"][window]["t0"]) / 3600.0:.2f} h')
            elif step == 'start-playing':
                if left < TRANSITION_NEEDS_S:
                    break
                start_playing(adb, run_dir, state)
                state['segments'].append({'step': step, 't': round(time.time(), 1)})
            elif step == 'finish':
                if left < FINISH_NEEDS_S:
                    break
                verdicts, rollback = finish(adb, run_dir, state, by_id, debug)
                state.update(done=True, verdicts=verdicts, rollback=rollback)
                save_state(run_dir, state)
                _write_json(os.path.join(run_dir, 'verdicts.json'), {'verdicts': verdicts, 'rollback': rollback})
                return summarize(verdicts, rollback, run_id)
            save_state(run_dir, state)
    except Exception as error:  # noqa: BLE001 - an invalid run still stops its server and rolls the device back
        reason = str(error) if isinstance(error, CouldNotVerify) else f'{type(error).__name__}: {error}'
        verdicts, rollback = abort(adb, run_dir, debug, reason)
        state = state or {'plan': {'stopped_s': stopped_s, 'playing_s': playing_s, 'debug': debug}, 'segments': [], 'windows': {}}
        state.update(done=True, verdicts=verdicts, rollback=rollback)
        state.setdefault('errors', []).append({'t': round(time.time(), 1), 'error': reason})
        save_state(run_dir, state)
        _write_json(os.path.join(run_dir, 'verdicts.json'), {'verdicts': verdicts, 'rollback': rollback})
        return summarize(verdicts, rollback, run_id)
    save_state(run_dir, state)
    step = next_step(state, time.time())
    windows = state['windows']
    window = 'playing' if 'playing' in windows else 'stopped'
    remaining = max(0.0, windows[window]['end'] - time.time())
    return COULD_NOT_VERIFY, (f'not finished: segment {len(state["segments"])} done, next step {step}, {remaining / 60.0:.0f} min of the '
                              f'{window} window left; run the same command again to resume (temp/S0025/{run_id})')

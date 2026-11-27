"""Phase D driver (S0025 section 11): lifecycle - SC-02 warm start, SC-03 exit, SC-04 sleep and lock, SC-05 switch and
upgrade, SC-11 widgets and tiles, SC-12 settings switches and SC-01 P2-P4 (the first start), against P1-P4. Named by the
owner at the phase C exit (decision 14.8.1, 2026-11-13): store debug build, AVD sp_audit_api35, the loopback stream
fixtures of phase B (streams.py). SC-22's hour-long windows are a separate command (`phase-d-long`), not this one.

Playback in these scenes starts through the app's own deep link (`ACTION_VIEW` of the fixture URL on MainActivity, the
route the channel widget falls back to): the list route was measured in phase B, and on the real catalog a search for a
fixture row costs 67-138 s (F-0004), which no lifecycle scene is about.

Instruments added to phase B's for this phase:
  launch      `am start -W` LaunchState and TotalTime of every return to the app (cold, warm, hot).
  crashes     the `crash` log buffer, cleared before a scene and read after it: a FATAL EXCEPTION of the package.
  notice      `dumpsys notification` - whether a hold (foreground service, wake lock, audio focus) has a notification
              the user can act on.
  data        the app's database and settings store, copied off the device through run-as and read on the host
              (row counts, the settings file digest): what an update or a process death keeps.
  doze        `dumpsys deviceidle force-idle` with the battery unplugged, undone with `unforce` and `battery reset`.
  tiles       `cmd statusbar add-tile / click-tile / remove-tile`.
"""
import hashlib
import json
import os
import re
import sqlite3
import time
import xml.etree.ElementTree as ET

from . import evaluate as evaluate_module
from . import instruments, latency, ping, session, streams
from .adb import Adb, find_adb
from .phase_a import ACTIVITY, CONTROL_PACKAGE, PACKAGE, _environment, _judge_scene, _sample, _write_json
from .phase_b import (RAW_ERROR, Sampling, check, first, focus, holds, import_playlist, nodes, outcome_verdict, pid_of,
                      playing_sessions, radio_title, release_after, tap_node, uid_of, wait_until)
from .phase_c import all_nodes, overflow
from .verdict import COULD_NOT_VERIFY, FAIL, PASS, CouldNotVerify

RADIO_A = streams.HEALTHY[0][1]
WIDGET_ACTIVITY = f'{PACKAGE}/.widget.StreamPlayLaunchActivity'
WIDGET_ACTION = f'{PACKAGE}.action.PLAY_STREAM_HEADLESS'
RADIO_TILE = f'{PACKAGE}/.ui.player.AudioToggleTileService'
BROADCAST_TILE = f'{PACKAGE}/.broadcast.BroadcastTileService'
WIDGET_PROVIDERS = (f'{PACKAGE}/.widget.StreamLaunchWidgetProvider', f'{PACKAGE}/.widget.BroadcastEntryWidgetProvider')
MAIN = 'MainActivity'
SETTINGS = 'SettingsActivity'
SCENE_IDS = ('SC-02', 'SC-03', 'SC-04', 'SC-05', 'SC-11', 'SC-12', 'SC-01')
time_scale = 1.0  # a debug pass shortens the sampling windows; a session always runs at 1.0


def scaled(seconds, floor=20):
    return max(floor, int(seconds * time_scale))


# ---------------------------------------------------------------- pure readers (fixture-tested)
def parse_launch(text):
    """`am start -W` output -> {'state': COLD|WARM|HOT|UNKNOWN, 'total_ms': int or None}."""
    state = re.search(r'LaunchState: (\w+)', text)
    total = re.search(r'TotalTime: (\d+)', text)
    return {'state': state.group(1) if state else 'UNKNOWN', 'total_ms': int(total.group(1)) if total else None}


def parse_crashes(text, package):
    """The crash buffer -> the exception line of every FATAL EXCEPTION of `package`."""
    found = []
    lines = text.splitlines()
    for index, line in enumerate(lines):
        if 'FATAL EXCEPTION' not in line:
            continue
        block = lines[index + 1:index + 4]
        if any(f'Process: {package},' in b for b in block):
            exception = next((b for b in block if re.search(r'\b[\w.$]+(Exception|Error)\b', b) and 'Process:' not in b), '')
            found.append(re.sub(r'^.*?AndroidRuntime:\s*', '', exception).strip())
    return found


def app_task_id(recents_text, package):
    """`dumpsys activity recents` -> the root task id of the package's standard task, or None."""
    for match in re.finditer(r'Recent #\d+: Task\{\w+ #(\d+) type=standard [AI]=(?:\d+:)?([\w.]+)', recents_text):
        if match.group(2) == package:
            return int(match.group(1))
    return None


def held_without_notice(state, notification):
    """True when the package holds something the user cannot see: a foreground service, a wake lock or audio focus
    with no notification of the package to act on."""
    held = bool(state.get('fg_services')) or bool(state.get('wakelocks')) or bool(state.get('audio_focus'))
    return held and not notification


def db_counts(db_path):
    """Rows of the copied database: every source, and the ones the session imported (titles 'SP Audit ..')."""
    connection = sqlite3.connect(f'file:{db_path}?mode=ro', uri=True)
    try:
        total = connection.execute('SELECT COUNT(*) FROM stream_sources').fetchone()[0]
        audit = connection.execute("SELECT COUNT(*) FROM stream_sources WHERE title LIKE 'SP Audit%'").fetchone()[0]
        user_state = connection.execute('SELECT COUNT(*) FROM stream_user_state').fetchone()[0]
    finally:
        connection.close()
    return {'sources': total, 'audit_sources': audit, 'user_state_rows': user_state}


def foreground_service_names(text, package):
    """`dumpsys activity services <pkg>` -> the short class names of the package's foreground services."""
    names = []
    records = [m.start() for m in re.finditer(r'^\s*\* ServiceRecord\{', text, re.M)]
    for index, start in enumerate(records):
        block = text[start:records[index + 1] if index + 1 < len(records) else len(text)]
        match = re.search(r'^\s*\* ServiceRecord\{[^}]* ' + re.escape(package) + r'/([\w.$]+)[\s}]', block, re.M)
        if match and 'isForeground=true' in block:
            names.append(match.group(1).rsplit('.', 1)[-1])
    return names


def switch_state(xml_text, title):
    """(checked, (x, y)) of the settings switch whose description is `title`, or (None, None)."""
    for node in ET.fromstring(xml_text).iter('node'):
        if node.get('package') == PACKAGE and node.get('resource-id', '').endswith('str_switch') and node.get('content-desc') == title:
            left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
            return node.get('checked') == 'true', ((left + right) // 2, (top + bottom) // 2)
    return None, None


# ---------------------------------------------------------------- device helpers
def clear_crashes(adb):
    adb.shell('logcat -b crash -c')


def crashes(adb):
    return parse_crashes(adb.shell('logcat -b crash -d'), PACKAGE)


def notification_shown(adb):
    return f'pkg={PACKAGE}' in adb.shell(f'dumpsys notification --noredact | grep -E "pkg={PACKAGE}" | head -3')


def launch(adb):
    return parse_launch(adb.shell(f'am start -W -n {ACTIVITY}'))


def play_url(adb, url, timeout_s=30):
    """The app's deep link of a stream URL; ms until one PLAYING media session of the package, or None."""
    adb.shell(f'am start -W -a android.intent.action.VIEW -d {url} -n {ACTIVITY}')
    return wait_until(lambda: playing_sessions(adb) >= 1, timeout_s)


def stop_playback(adb, ui):
    """The radio bar's Close on the catalog screen (the app brought to the front first), else the media session's stop."""
    if MAIN not in focus(adb):
        adb.shell(f'am start -W -n {ACTIVITY}')
        time.sleep(2)
    close = first(ui.dump(), id='btnRadioClose')
    if close:
        tap_node(adb, close)
        return 'radio bar Close'
    adb.shell('cmd media_session dispatch stop')
    return 'media session stop'


def state_now(adb, uid):
    state = holds(adb, uid, pid_of(adb))
    state['notification'] = notification_shown(adb)
    state['fg_names'] = foreground_service_names(adb.shell(f'dumpsys activity services {PACKAGE}'), PACKAGE)
    state['pid'] = pid_of(adb)
    return state


def data_probe(adb, run_dir, label):
    """Copy the database (with its WAL) and the settings store off the device and read them on the host."""
    folder = os.path.join(run_dir, f'data-{label}')
    os.makedirs(folder, exist_ok=True)
    for name in ('streams.db', 'streams.db-wal', 'streams.db-shm'):
        data = adb.exec_out_bytes('run-as', PACKAGE, 'cat', f'databases/{name}')
        with open(os.path.join(folder, name), 'wb') as handle:
            handle.write(data)
    store = adb.exec_out_bytes('run-as', PACKAGE, 'cat', 'files/datastore/streamsplayer_settings.preferences_pb')
    counts = db_counts(os.path.join(folder, 'streams.db'))
    counts['settings_sha256'] = hashlib.sha256(store).hexdigest()[:16]
    counts['settings_bytes'] = len(store)
    return counts


def judge_crashes(adb, label):
    found = crashes(adb)
    return check(f'{label}: no crash of the app', not found, '; '.join(found[:3]) or 'crash buffer clean'), found


# ---------------------------------------------------------------- scenes
def scene_warm_start(adb, ui, fixtures, run_dir, by_id, uid):
    """SC-02: radio playing, five returns from the home screen and one from the recents screen."""
    events, checks = {}, []
    clear_crashes(adb)
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    base_codecs = holds(adb, uid, pid_of(adb)).get('codecs') or 0
    events['play_ms'] = play_url(adb, RADIO_A)
    if events['play_ms'] is None:
        raise CouldNotVerify('the fixture radio did not start through the deep link')
    sampling = Sampling(adb, run_dir, 'SC-02-cycles', scaled(150)).start()
    time.sleep(8)
    cycles = []
    for cycle in range(5):
        adb.shell('input keyevent KEYCODE_HOME')
        time.sleep(6)
        background = {'sessions': playing_sessions(adb), 'open_streams': fixtures.open_radio}
        returned = launch(adb)
        time.sleep(3)
        cycles.append({'cycle': cycle, 'background': background, 'launch': returned, 'sessions': playing_sessions(adb),
                       'open_streams': fixtures.open_radio, 'bar': radio_title(ui)})
        time.sleep(8)
    events['cycles'] = cycles
    adb.shell('input keyevent KEYCODE_HOME')
    time.sleep(3)
    adb.shell('input keyevent KEYCODE_APP_SWITCH')
    time.sleep(2.5)
    adb.shell('input tap 540 1200')  # the most recent card, the app's
    events['recents_return_ms'] = wait_until(lambda: MAIN in focus(adb), 10)
    time.sleep(2)
    events['recents_sessions'], events['recents_open_streams'] = playing_sessions(adb), fixtures.open_radio
    events['ping'] = ping.ping(adb, PACKAGE, 20, 0.5)
    sampling.join()
    totals = [c['launch']['total_ms'] for c in cycles if c['launch']['total_ms'] is not None]
    events['warm_total_ms'] = totals
    checks.append(check('playback continues while the app is in the background', all(c['background']['sessions'] == 1 for c in cycles),
                        ', '.join(str(c['background']['sessions']) for c in cycles) + ' PLAYING session(s) per cycle'))
    checks.append(check('every return finds one player and one open stream (no duplicate player)',
                        all(c['sessions'] == 1 and c['open_streams'] == 1 for c in cycles)
                        and events['recents_sessions'] == 1 and events['recents_open_streams'] == 1,
                        '; '.join(f'{c["sessions"]}/{c["open_streams"]}' for c in cycles) + f'; recents {events["recents_sessions"]}/{events["recents_open_streams"]}'))
    checks.append(check('the radio bar reattaches to the playing channel on every return', all(c['bar'].startswith('SP Audit Radio A') for c in cycles),
                        '; '.join(sorted({c['bar'] for c in cycles}))))
    checks.append(check('no return is a cold start (the process was kept)', all(c['launch']['state'] != 'COLD' for c in cycles),
                        ', '.join(c['launch']['state'] for c in cycles)))
    checks.append(check('every warm return is within the cold-start budget B-1 (2,000 ms)', totals and max(totals) <= 2000,
                        f'TotalTime {totals} ms'))
    checks.append(check('the recents screen returns to the catalog', events['recents_return_ms'] is not None, f'{events["recents_return_ms"]} ms'))
    checks.append(check('main-Looper queue wait after the returns within the B-3 stall budget (700 ms)', events['ping']['max_ms'] <= 700,
                        f'ping max {events["ping"]["max_ms"]:g} ms, p95 {events["ping"]["p95_ms"]:g} ms'))
    events['stop'] = stop_playback(adb, ui)
    events['codec_release_ms'], events['holds_after_stop'] = release_after(adb, uid, base_codecs)
    crash_check, events['crashes'] = judge_crashes(adb, 'SC-02')
    checks.append(crash_check)
    path = os.path.join(run_dir, 'SC-02-events.json')
    _write_json(path, events)
    return [_judge_scene('SC-02 P4 warm cycles (sampler)', [by_id[i] for i in ('B-4a-radio', 'B-5a', 'B-5b')], run_dir, 'playing', 30,
                         sampler_csv=sampling.csv, control_csv=os.path.join(run_dir, 'control.csv')),
            _judge_scene('SC-02 P3 release after stop', [by_id['B-6']], run_dir, 'playing', 0,
                         events=path if events['codec_release_ms'] is not None else None),
            outcome_verdict('SC-02 P1-P3 warm start outcomes', checks, {'warm_total_ms': totals, 'recents_return_ms': events['recents_return_ms'],
                                                                         'codec_release_ms': events['codec_release_ms']})]


def scene_exit(adb, ui, fixtures, run_dir, by_id, uid):
    """SC-03: back out stopped, back out playing, the task swiped away while playing, then the stop."""
    events, checks = {}, []
    clear_crashes(adb)
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    base_codecs = holds(adb, uid, pid_of(adb)).get('codecs') or 0
    for _ in range(2):
        adb.shell('input keyevent KEYCODE_BACK')
        time.sleep(1)
    time.sleep(10)
    events['back_stopped'] = state_now(adb, uid)
    checks.append(check('backing out with nothing playing leaves nothing held',
                        not any(events['back_stopped'].get(k) for k in ('fg_services', 'wakelocks', 'audio_focus')), json.dumps(events['back_stopped'])))
    events['play_ms'] = play_url(adb, RADIO_A)
    if events['play_ms'] is None:
        raise CouldNotVerify('the fixture radio did not start through the deep link')
    time.sleep(4)
    for _ in range(2):
        adb.shell('input keyevent KEYCODE_BACK')
        time.sleep(1)
    time.sleep(8)
    events['back_playing'] = state_now(adb, uid)
    events['back_playing']['sessions'], events['back_playing']['open_streams'] = playing_sessions(adb), fixtures.open_radio
    checks.append(check('after backing out while playing nothing is held without a notification',
                        not held_without_notice(events['back_playing'], events['back_playing']['notification']), json.dumps(events['back_playing'])))
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    task = app_task_id(adb.shell('dumpsys activity recents'), PACKAGE)
    if task is None:
        raise CouldNotVerify('the app has no task in the recents list to remove')
    adb.shell('input keyevent KEYCODE_HOME')
    time.sleep(1)
    removed_at = time.monotonic()
    adb.shell(f'am stack remove {task}')
    time.sleep(10)
    events['task_removed'] = state_now(adb, uid)
    events['task_removed']['sessions'], events['task_removed']['open_streams'] = playing_sessions(adb), fixtures.open_radio
    events['task_removed']['after_s'] = round(time.monotonic() - removed_at, 1)
    checks.append(check('after the task is swiped away nothing is held without a notification',
                        not held_without_notice(events['task_removed'], events['task_removed']['notification']), json.dumps(events['task_removed'])))
    checks.append(check('after the task is swiped away at most one stream stays open', fixtures.open_radio <= 1, f'{fixtures.open_radio} open'))
    events['stop'] = stop_playback(adb, ui)
    events['codec_release_ms'], events['holds_after_stop'] = release_after(adb, uid, base_codecs)
    events['notification_after_stop'] = notification_shown(adb)
    checks.append(check('the stop after the swipe releases everything', events['codec_release_ms'] is not None, json.dumps(events['holds_after_stop'])))
    crash_check, events['crashes'] = judge_crashes(adb, 'SC-03')
    checks.append(crash_check)
    path = os.path.join(run_dir, 'SC-03-events.json')
    _write_json(path, events)
    return [_judge_scene('SC-03 P3 release after the exit and stop', [by_id['B-6']], run_dir, 'playing', 0,
                         events=path if events['codec_release_ms'] is not None else None),
            outcome_verdict('SC-03 P1-P4 exit outcomes', checks, {'play_ms': events['play_ms'], 'codec_release_ms': events['codec_release_ms']})]


def scene_sleep(adb, ui, fixtures, run_dir, by_id, uid):
    """SC-04: screen off and Doze, stopped and playing; the return to the app and to the live stream."""
    events, checks = {}, []
    clear_crashes(adb)
    adb.shell('dumpsys battery unplug')
    try:
        adb.shell(f'am start -W -n {ACTIVITY}')
        time.sleep(2)
        base_codecs = holds(adb, uid, pid_of(adb)).get('codecs') or 0
        # stopped
        adb.shell('input keyevent KEYCODE_SLEEP')
        stopped = Sampling(adb, run_dir, 'SC-04-stopped-off', scaled(60)).start()
        time.sleep(scaled(60) // 2)
        events['stopped_screen_off'] = state_now(adb, uid)
        events['doze_stopped'] = adb.shell('dumpsys deviceidle force-idle').strip()
        time.sleep(15)
        events['stopped_doze'] = state_now(adb, uid)
        stopped.join()
        adb.shell('dumpsys deviceidle unforce')
        started = time.monotonic()
        adb.shell('input keyevent KEYCODE_WAKEUP')
        adb.shell('wm dismiss-keyguard')
        events['wake_stopped_ms'] = wait_until(lambda: MAIN in focus(adb), 15)
        events['wake_stopped_total_ms'] = round((time.monotonic() - started) * 1000.0, 1)
        for key in ('stopped_screen_off', 'stopped_doze'):
            checks.append(check(f'{key.replace("_", " ")}: no wake lock, no foreground service, no audio focus',
                                not any(events[key].get(k) for k in ('fg_services', 'wakelocks', 'audio_focus')), json.dumps(events[key])))
        # playing
        events['play_ms'] = play_url(adb, RADIO_A)
        if events['play_ms'] is None:
            raise CouldNotVerify('the fixture radio did not start through the deep link')
        time.sleep(3)
        adb.shell('input keyevent KEYCODE_SLEEP')
        playing = Sampling(adb, run_dir, 'SC-04-playing-off', scaled(150)).start()
        off_at = time.time()
        time.sleep(scaled(150) // 3)
        events['playing_screen_off'] = state_now(adb, uid)
        events['playing_screen_off']['sessions'], events['playing_screen_off']['open_streams'] = playing_sessions(adb), fixtures.open_radio
        events['doze_playing'] = adb.shell('dumpsys deviceidle force-idle').strip()
        time.sleep(scaled(150) // 3)
        events['playing_doze'] = state_now(adb, uid)
        events['playing_doze']['sessions'], events['playing_doze']['open_streams'] = playing_sessions(adb), fixtures.open_radio
        events['radio_requests_while_off'] = len([r for r in fixtures.requests(since=off_at, prefix='/radio/') if r['status'] == 100])
        playing.join()
        adb.shell('dumpsys deviceidle unforce')
        started = time.monotonic()
        adb.shell('input keyevent KEYCODE_WAKEUP')
        adb.shell('wm dismiss-keyguard')
        events['wake_playing_ms'] = wait_until(lambda: MAIN in focus(adb), 15)
        time.sleep(2)
        events['bar_after_wake'] = radio_title(ui)
        events['sessions_after_wake'] = playing_sessions(adb)
        events['ping'] = ping.ping(adb, PACKAGE, 20, 0.5)
        for key in ('playing_screen_off', 'playing_doze'):
            checks.append(check(f'{key.replace("_", " ")}: still playing on one stream', events[key]['sessions'] == 1 and events[key]['open_streams'] == 1,
                                f'{events[key]["sessions"]} PLAYING, {events[key]["open_streams"]} open'))
            checks.append(check(f'{key.replace("_", " ")}: every hold has a notification', not held_without_notice(events[key], events[key]['notification']),
                                json.dumps(events[key])))
        checks.append(check('one stream request over the screen-off and Doze window (no reconnect loop)', events['radio_requests_while_off'] <= 1,
                            f'{events["radio_requests_while_off"]} new stream(s) opened while the screen was off'))
        checks.append(check('after the wake the catalog returns and the channel still plays',
                            events['wake_playing_ms'] is not None and events['sessions_after_wake'] == 1 and events['bar_after_wake'].startswith('SP Audit Radio A'),
                            f'{events["wake_playing_ms"]} ms, {events["sessions_after_wake"]} PLAYING, bar {events["bar_after_wake"]!r}'))
        checks.append(check('main-Looper queue wait after the wake within the B-3 stall budget (700 ms)', events['ping']['max_ms'] <= 700,
                            f'ping max {events["ping"]["max_ms"]:g} ms'))
        events['stop'] = stop_playback(adb, ui)
        events['codec_release_ms'], events['holds_after_stop'] = release_after(adb, uid, base_codecs)
    finally:
        adb.shell('dumpsys deviceidle unforce')
        adb.shell('dumpsys battery reset')
        adb.shell('input keyevent KEYCODE_WAKEUP')
        adb.shell('wm dismiss-keyguard')
    crash_check, events['crashes'] = judge_crashes(adb, 'SC-04')
    checks.append(crash_check)
    path = os.path.join(run_dir, 'SC-04-events.json')
    _write_json(path, events)
    return [_judge_scene('SC-04 P4 stopped, screen off and Doze (sampler)', [by_id[i] for i in ('B-5a', 'B-5b', 'B-7b')], run_dir, 'idle', 10,
                         sampler_csv=stopped.csv, control_csv=os.path.join(run_dir, 'control.csv')),
            _judge_scene('SC-04 P4 playing, screen off and Doze (sampler)', [by_id[i] for i in ('B-4a-radio', 'B-5a', 'B-5b')], run_dir, 'playing', 30,
                         sampler_csv=playing.csv, control_csv=os.path.join(run_dir, 'control.csv')),
            _judge_scene('SC-04 P3 release after stop', [by_id['B-6']], run_dir, 'playing', 0,
                         events=path if events.get('codec_release_ms') is not None else None),
            outcome_verdict('SC-04 P1-P3 sleep and lock outcomes', checks, {k: events.get(k) for k in (
                'wake_stopped_ms', 'wake_playing_ms', 'radio_requests_while_off', 'codec_release_ms')})]


def scene_switch_upgrade(adb, ui, fixtures, run_dir, by_id, uid, current, apk):
    """SC-05: process death in the background and the restore from recents; an update installed over the running app."""
    events, checks = {}, []
    clear_crashes(adb)
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    # process death: a filter chip chosen, the app sent home, its process killed, the task brought back from recents
    chip = first(ui.dump(), id='chipRadio')
    if chip is None:
        raise CouldNotVerify('the Radio filter chip is not on screen')
    tap_node(adb, chip)
    time.sleep(2)
    events['chip_radio_checked_before_kill'] = any(n.get('checked') == 'true' for n in ET.fromstring(ui.dump()).iter('node')
                                                   if n.get('resource-id', '').endswith('chipRadio'))
    if not events['chip_radio_checked_before_kill']:
        raise CouldNotVerify('the Radio filter chip did not take the tap; the restore would have nothing to keep')
    adb.shell('input keyevent KEYCODE_HOME')
    time.sleep(3)
    pid_before = pid_of(adb)
    adb.shell(f'am kill {PACKAGE}')
    time.sleep(2)
    events['killed'] = pid_of(adb) != pid_before
    adb.shell('input keyevent KEYCODE_APP_SWITCH')
    time.sleep(2.5)
    started = time.monotonic()
    adb.shell('input tap 540 1200')
    events['restore_ms'] = wait_until(lambda: MAIN in focus(adb) and first(ui.dump(), id='chipRadio') is not None, 20)
    events['restore_total_ms'] = round((time.monotonic() - started) * 1000.0, 1)
    xml_text = ui.dump()
    radio_chip = [n for n in ET.fromstring(xml_text).iter('node') if n.get('resource-id', '').endswith('chipRadio')]
    events['chip_radio_checked_after_restore'] = bool(radio_chip) and radio_chip[0].get('checked') == 'true'
    checks.append(check('the background process was killed (the restore is a real one)', events['killed'], f'pid {pid_before} -> {pid_of(adb)}'))
    checks.append(check('the restore from recents shows the catalog', events['restore_ms'] is not None, f'{events["restore_ms"]} ms'))
    checks.append(check('the restore keeps the chosen filter chip', events['chip_radio_checked_after_restore'], 'Radio chip checked' if events['chip_radio_checked_after_restore'] else 'Radio chip not checked'))
    all_chip = first(ui.dump(), id='chipAll')
    if all_chip:
        tap_node(adb, all_chip)
        time.sleep(1.5)
    # the update installed over the running app, while it plays
    events['play_ms'] = play_url(adb, RADIO_A)
    time.sleep(3)
    pid_before = pid_of(adb)
    events['data_before'] = data_probe(adb, run_dir, 'before')  # after the play: playing writes the channel's history row
    started = time.monotonic()
    current.install(apk, PACKAGE)
    events['install_ms'] = round((time.monotonic() - started) * 1000.0, 1)
    time.sleep(4)
    events['after_install'] = state_now(adb, uid)
    events['after_install']['sessions'], events['after_install']['open_streams'] = playing_sessions(adb), fixtures.open_radio
    checks.append(check('after the update no orphan notification or hold of the old process',
                        not events['after_install']['notification'] and not held_without_notice(events['after_install'], False),
                        json.dumps(events['after_install'])))
    checks.append(check('after the update no stream stays open at the server', fixtures.open_radio == 0, f'{fixtures.open_radio} open'))
    events['launch_after_update'] = launch(adb)
    time.sleep(3)
    events['data_after'] = data_probe(adb, run_dir, 'after')
    before, after = events['data_before'], events['data_after']
    checks.append(check('the update keeps every channel, the imported ones and the user state',
                        all(before[k] == after[k] for k in ('sources', 'audit_sources', 'user_state_rows')),
                        f'{before["sources"]}/{before["audit_sources"]}/{before["user_state_rows"]} -> {after["sources"]}/{after["audit_sources"]}/{after["user_state_rows"]}'))
    checks.append(check('the update keeps the settings store', before['settings_sha256'] == after['settings_sha256'],
                        f'{before["settings_sha256"]} -> {after["settings_sha256"]}'))
    checks.append(check('the first start after the update is within B-1 (2,000 ms)',
                        (events['launch_after_update']['total_ms'] or 10 ** 9) <= 2000, json.dumps(events['launch_after_update'])))
    crash_check, events['crashes'] = judge_crashes(adb, 'SC-05')
    checks.append(crash_check)
    path = os.path.join(run_dir, 'SC-05-events.json')
    _write_json(path, events)
    return [outcome_verdict('SC-05 P1-P4 process death and update outcomes', checks, {k: events.get(k) for k in (
        'restore_ms', 'install_ms', 'launch_after_update')})]


def tile(adb, verb, component):
    """A tile is bound only while the Quick Settings panel shows it: a click is sent with the panel expanded."""
    if verb == 'click-tile':
        adb.shell('cmd statusbar expand-settings')
        time.sleep(2.5)
    out = adb.shell(f'cmd statusbar {verb} {component}').strip()
    if verb == 'click-tile':
        time.sleep(0.5)
    return out


def scene_widgets(adb, ui, fixtures, run_dir, by_id, uid):
    """SC-11: the channel widget's tap target, both widget update broadcasts, the radio tile and the broadcast tile."""
    events, checks = {}, []
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    base_codecs = holds(adb, uid, pid_of(adb)).get('codecs') or 0
    # the channel widget: its PendingIntent starts StreamPlayLaunchActivity with the channel URL
    clear_crashes(adb)
    adb.shell('input keyevent KEYCODE_HOME')
    time.sleep(2)
    pid_before = pid_of(adb)
    out = adb.shell(f'am start -W -n {WIDGET_ACTIVITY} -a {WIDGET_ACTION} --es extra_stream_url {RADIO_A}')
    events['widget_launch'] = parse_launch(out)
    events['widget_play_ms'] = wait_until(lambda: playing_sessions(adb) >= 1, 20)
    events['widget_crashes'] = crashes(adb)
    events['widget_pid'] = [pid_before, pid_of(adb)]
    checks.append(check('the channel widget tap starts the channel without a crash', events['widget_play_ms'] is not None and not events['widget_crashes'],
                        f'{events["widget_play_ms"]} ms; ' + ('; '.join(events['widget_crashes'][:2]) or 'no crash')))
    if playing_sessions(adb):
        stop_playback(adb, ui)
        release_after(adb, uid, base_codecs)
    # the widget update broadcasts: the work each provider does on an update, no hold left behind
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    clear_crashes(adb)
    for provider in WIDGET_PROVIDERS:
        name = provider.rsplit('.', 1)[-1]
        adb.shell(f'am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n {provider} --eia appWidgetIds 1')
        time.sleep(4)
        events[f'update_{name}'] = state_now(adb, uid)
        checks.append(check(f'{name} update: nothing held afterwards', not any(events[f'update_{name}'].get(k) for k in ('fg_services', 'wakelocks', 'audio_focus')),
                            json.dumps(events[f'update_{name}'])))
    # the radio tile: opens the app with no session; pauses and resumes a playing channel
    events['radio_tile_add'] = tile(adb, 'add-tile', RADIO_TILE)
    time.sleep(2)
    try:
        adb.shell(f'am force-stop {PACKAGE}')
        time.sleep(2)
        adb.shell('input keyevent KEYCODE_HOME')
        time.sleep(1)
        tile(adb, 'click-tile', RADIO_TILE)
        events['radio_tile_open_ms'] = wait_until(lambda: MAIN in focus(adb), 15)
        checks.append(check('the radio tile with no session opens the app', events['radio_tile_open_ms'] is not None, f'{events["radio_tile_open_ms"]} ms'))
        adb.shell('cmd statusbar collapse')
        time.sleep(2)
        events['play_ms'] = play_url(adb, RADIO_A)
        time.sleep(3)
        adb.shell('input keyevent KEYCODE_HOME')
        time.sleep(2)
        tile(adb, 'click-tile', RADIO_TILE)
        events['radio_tile_pause_ms'] = wait_until(lambda: playing_sessions(adb) == 0, 10)
        time.sleep(2)
        tile(adb, 'click-tile', RADIO_TILE)
        events['radio_tile_play_ms'] = wait_until(lambda: playing_sessions(adb) == 1, 15)
        adb.shell('cmd statusbar collapse')
        checks.append(check('the radio tile pauses and resumes the playing channel from the home screen',
                            events['radio_tile_pause_ms'] is not None and events['radio_tile_play_ms'] is not None,
                            f'pause {events["radio_tile_pause_ms"]} ms, resume {events["radio_tile_play_ms"]} ms'))
        stop_playback(adb, ui)
        events['codec_release_ms'], events['holds_after_stop'] = release_after(adb, uid, base_codecs)
    finally:
        events['radio_tile_remove'] = tile(adb, 'remove-tile', RADIO_TILE)
    # the broadcast tile: with broadcasting off it may only open the app, never capture
    events['broadcast_tile_add'] = tile(adb, 'add-tile', BROADCAST_TILE)
    time.sleep(2)
    try:
        tile(adb, 'click-tile', BROADCAST_TILE)
        time.sleep(4)
        events['broadcast_tile_focus'] = focus(adb)
        events['broadcast_tile_state'] = state_now(adb, uid)
        checks.append(check('the broadcast tile starts no capture while live broadcasting is off',
                            'BroadcastCaptureService' not in events['broadcast_tile_state'].get('fg_names', []),
                            f'focus {events["broadcast_tile_focus"]}; {json.dumps(events["broadcast_tile_state"])}'))
        adb.shell('cmd statusbar collapse')
        for _ in range(2):
            if PACKAGE in focus(adb) and MAIN not in focus(adb):
                adb.shell('input keyevent KEYCODE_BACK')
                time.sleep(1)
    finally:
        events['broadcast_tile_remove'] = tile(adb, 'remove-tile', BROADCAST_TILE)
    found = crashes(adb)
    events['crashes_after_widget'] = found
    checks.append(check('SC-11 after the widget step: no crash of the app', not found, '; '.join(found[:3]) or 'crash buffer clean'))
    path = os.path.join(run_dir, 'SC-11-events.json')
    _write_json(path, events)
    verdicts = [outcome_verdict('SC-11 P1-P3 widget and tile outcomes', checks, {k: events.get(k) for k in (
        'widget_play_ms', 'radio_tile_open_ms', 'radio_tile_pause_ms', 'radio_tile_play_ms', 'codec_release_ms')})]
    if events.get('codec_release_ms') is not None:
        verdicts.append(_judge_scene('SC-11 P3 release after the tile stop', [by_id['B-6']], run_dir, 'playing', 0, events=path))
    return verdicts


def open_settings_page(adb, ui, page):
    if SETTINGS not in focus(adb):
        adb.shell(f'am start -W -n {ACTIVITY}')
        time.sleep(2)
        overflow(adb, ui, 'Settings')
        time.sleep(2)
    for _ in range(2):  # from a page back to the rail
        if first(ui.dump(), id='rail_item_title', text=page):
            break
        adb.shell('input keyevent KEYCODE_BACK')
        time.sleep(1.2)
    item = first(ui.dump(), id='rail_item_title', text=page)
    if item is None:
        raise CouldNotVerify(f'the settings rail has no "{page}" page')
    tap_node(adb, item)
    time.sleep(1.5)


def flip(adb, ui, title):
    """Tap a switch; (before, after, ms until the tree shows the new state)."""
    before, point = switch_state(ui.dump(), title)
    if point is None:
        raise CouldNotVerify(f'the switch "{title}" is not on screen')
    adb.shell(f'input tap {point[0]} {point[1]}')
    ms = wait_until(lambda: switch_state(ui.dump(), title)[0] not in (before, None), 8)
    return before, switch_state(ui.dump(), title)[0], ms


SWITCHES = (('General', 'Enable live broadcasting'), ('Broadcast', 'Feedback guard'), ('Broadcast', 'Auto-open share screen'))
DRIVE_SWITCHES = ('Announce via Google Drive: audio', 'Announce via Google Drive: camera')


def read_switches(adb, ui):
    states = {}
    for page, title in SWITCHES:
        open_settings_page(adb, ui, page)
        states[title] = switch_state(ui.dump(), title)[0]
    return states


def scene_settings(adb, ui, fixtures, run_dir, by_id, uid):
    """SC-12: every switch - flip, observe, persist across a process restart, revert, persist again."""
    events, checks = {}, []
    clear_crashes(adb)
    adb.shell(f'am start -W -n {ACTIVITY}')
    time.sleep(2)
    sampling = Sampling(adb, run_dir, 'SC-12-switches', scaled(150)).start()
    original = {}
    flips = []
    open_settings_page(adb, ui, 'General')
    floor = latency.calibrate(ui)  # a static page: the input call plus one tree read is the instrument's floor
    events['floor'] = floor
    for page, title in SWITCHES:
        open_settings_page(adb, ui, page)
        before, after, ms = flip(adb, ui, title)
        original[title] = before
        flips.append({'switch': title, 'before': before, 'after': after, 'ms': ms, 'holds': state_now(adb, uid)})
    events['flips'] = flips
    checks.append(check('every switch flips at the tap', all(f['ms'] is not None for f in flips),
                        '; '.join(f'{f["switch"]} {f["before"]}->{f["after"]} {f["ms"]} ms' for f in flips)))
    checks.append(check('a flip holds nothing (no service, wake lock or audio focus started by a setting)',
                        all(not any(f['holds'].get(k) for k in ('fg_services', 'wakelocks', 'audio_focus')) for f in flips),
                        '; '.join(f'{f["switch"]}: {f["holds"].get("fg_services")}/{f["holds"].get("wakelocks")}' for f in flips)))
    adb.shell(f'am force-stop {PACKAGE}')
    time.sleep(2)
    events['after_restart'] = read_switches(adb, ui)
    checks.append(check('the flipped values survive a process restart', all(events['after_restart'][t] == (not original[t]) for _, t in SWITCHES),
                        json.dumps(events['after_restart'])))
    # the Drive announcements: only reachable with broadcasting on (it is, from the flip above)
    drive = []
    open_settings_page(adb, ui, 'Broadcast')
    for title in DRIVE_SWITCHES:
        before, point = switch_state(ui.dump(), title)
        if point is None:
            drive.append({'switch': title, 'state': 'not on screen'})
            continue
        adb.shell(f'input tap {point[0]} {point[1]}')
        time.sleep(4)
        landed = focus(adb)
        xml_text = ui.dump()
        screen = [n['text'] for n in all_nodes(xml_text) if n['text']][:10]
        cancel = next((n for n in all_nodes(xml_text) if n['text'] == 'Cancel'), None)
        if cancel:  # the consent dialog: what is written to Drive, sign in or not - the user's way out is Cancel
            tap_node(adb, cancel)
            time.sleep(1.5)
        for _ in range(3):
            if SETTINGS in focus(adb):
                break
            adb.shell('input keyevent KEYCODE_BACK')
            time.sleep(1.5)
        after = switch_state(ui.dump(), title)[0]
        if after is not None and after != before:
            _, point = switch_state(ui.dump(), title)
            adb.shell(f'input tap {point[0]} {point[1]}')
            time.sleep(2)
        drive.append({'switch': title, 'before': before, 'after_tap': after, 'focus_after_tap': landed, 'screen': screen,
                      'restored': switch_state(ui.dump(), title)[0] == before, 'raw_terms': RAW_ERROR.findall(' '.join(screen))})
    events['drive'] = drive
    checks.append(check('a Drive announcement switch either flips or says why not, and is back where it was',
                        all(d.get('restored', True) for d in drive) and not any(d.get('raw_terms') for d in drive),
                        '; '.join(f'{d["switch"]}: {d.get("before")}->{d.get("after_tap")} via {d.get("focus_after_tap", "")[-40:]}' for d in drive)))
    # revert in reverse order: the Broadcast page switches need broadcasting on to be shown
    reverts = []
    for page, title in reversed(SWITCHES):
        open_settings_page(adb, ui, page)
        before, after, ms = flip(adb, ui, title)
        reverts.append({'switch': title, 'before': before, 'after': after, 'ms': ms})
    events['reverts'] = reverts
    adb.shell(f'am force-stop {PACKAGE}')
    time.sleep(2)
    events['after_revert_restart'] = read_switches_back(adb, ui, original)
    checks.append(check('every switch reverts and the original values survive a restart (undo path)',
                        events['after_revert_restart'] == original, f'{json.dumps(events["after_revert_restart"])} vs {json.dumps(original)}'))
    adb.shell('input keyevent KEYCODE_BACK')
    sampling.join()
    crash_check, events['crashes'] = judge_crashes(adb, 'SC-12')
    checks.append(crash_check)
    _write_json(os.path.join(run_dir, 'SC-12-events.json'), events)
    flip_ms = [f['ms'] for f in flips + reverts if f['ms'] is not None]
    latency_path = os.path.join(run_dir, 'SC-12-flip-latency.json')
    _write_json(latency_path, {'samples_ms': flip_ms, 'floor_ms': round(floor['floor_ms'], 1), 'jitter_ms': round(floor['jitter_ms'], 1),
                               'note': 'tap to the first tree read showing the new state; floor calibrated on the settings page'})
    return [_judge_scene('SC-12 P1 switch flips (B-2)', [by_id['B-2']], run_dir, 'playing', 0, latency=latency_path),
            _judge_scene('SC-12 P4 settings scene (sampler)', [by_id[i] for i in ('B-5a', 'B-5b', 'B-7b')], run_dir, 'idle', 10,
                         sampler_csv=sampling.csv, control_csv=os.path.join(run_dir, 'control.csv')),
            outcome_verdict('SC-12 P1-P3 settings switch outcomes', checks, {'flip_ms': flip_ms})]


def read_switches_back(adb, ui, original):
    """After the revert broadcasting is off again, so the Broadcast page switches are read with it on for a moment and
    the General switch is put back last; the reading is the values a user finds."""
    states = {}
    open_settings_page(adb, ui, 'General')
    states['Enable live broadcasting'] = switch_state(ui.dump(), 'Enable live broadcasting')[0]
    if states['Enable live broadcasting'] is False:
        _, _, _ = flip(adb, ui, 'Enable live broadcasting')
        open_settings_page(adb, ui, 'Broadcast')
        for _, title in SWITCHES[1:]:
            states[title] = switch_state(ui.dump(), title)[0]
        open_settings_page(adb, ui, 'General')
        flip(adb, ui, 'Enable live broadcasting')
    return states


def scene_first_start(adb, ui, fixtures, run_dir, by_id, uid):
    """SC-01 P2-P4: the app's data cleared (the fresh-install state, permissions reset) and started with no network -
    the catalog server is outside the rig (section 2 item 4) - the notification permission refused if it is asked."""
    events, checks = {}, []
    adb.shell(f'am force-stop {PACKAGE}')
    adb.shell('svc wifi disable')
    adb.shell('svc data disable')
    try:
        time.sleep(3)
        events['pm_clear'] = adb.shell(f'pm clear {PACKAGE}').strip()
        clear_crashes(adb)
        events['launch'] = launch(adb)
        asked = wait_until(lambda: 'permissioncontroller' in focus(adb).lower() or 'GrantPermissions' in focus(adb), 10, 0.5)
        events['permission_asked_ms'] = asked
        if asked is not None:
            events['permission_dialog'] = [n['text'] for n in all_nodes(ui.dump()) if n['text']][:6]
            deny = next((n for n in all_nodes(ui.dump()) if n['text'] in ("Don't allow", 'Don’t allow', 'Deny')), None)
            if deny:
                tap_node(adb, deny)
                time.sleep(2)
        events['first_screen_ms'] = wait_until(lambda: MAIN in focus(adb), 15)
        time.sleep(4)
        screen = [n['text'] for n in nodes(ui.dump()) if n['text']]
        events['first_screen_texts'] = screen[:20]
        sampling = Sampling(adb, run_dir, 'SC-01-first-start', scaled(120)).start()
        time.sleep(scaled(120) // 2)
        events['holds_first_start'] = state_now(adb, uid)
        sampling.join()
        events['holds_after_window'] = state_now(adb, uid)
        events['pid_alive'] = bool(pid_of(adb))
        late = [n['text'] for n in nodes(ui.dump()) if n['text']]  # a failed download may surface late
        events['late_screen_texts'] = late[:20]
        message = ' '.join(screen + late)
        checks.append(check('the first start with no network shows the catalog screen', events['first_screen_ms'] is not None, focus(adb)))
        checks.append(check('the offline first start says the channel list needs a connection, in words, no raw class name or address',
                            bool(re.search(r'(network|internet|connection|offline|download)', message, re.I)) and not RAW_ERROR.findall(message),
                            message[:200]))
        checks.append(check('a refused notification permission leaves the app usable', asked is None or events['first_screen_ms'] is not None,
                            'not asked at the first start' if asked is None else f'asked after {asked} ms, refused'))
        checks.append(check('the offline first start holds nothing', not any(events['holds_after_window'].get(k) for k in ('fg_services', 'wakelocks', 'audio_focus')),
                            json.dumps(events['holds_after_window'])))
        crash_check, events['crashes'] = judge_crashes(adb, 'SC-01')
        checks.append(crash_check)
    finally:
        adb.shell(f'am force-stop {PACKAGE}')  # stopped before the network returns: no external download
        adb.shell('svc wifi enable')
        adb.shell('svc data enable')
        time.sleep(5)
    _write_json(os.path.join(run_dir, 'SC-01-events.json'), events)
    return [_judge_scene('SC-01 P4 offline first start (sampler)', [by_id[i] for i in ('B-5a', 'B-5b')], run_dir, 'idle', 20,
                         sampler_csv=sampling.csv, control_csv=os.path.join(run_dir, 'control.csv')),
            outcome_verdict('SC-01 P2/P3 first start outcomes', checks, {'launch': events['launch'], 'permission_asked_ms': events['permission_asked_ms']})]


# ---------------------------------------------------------------- the session
class _NoSession:
    """The debug pass applies changes directly; nothing is recorded and nothing rolls back."""

    def __init__(self, adb):
        self.adb = adb

    def put_setting(self, namespace, key, value):
        self.adb.shell(f'settings put {namespace} {key} {value}')

    def install(self, apk, package):
        out = self.adb.run('install', '-r', apk)
        if 'Success' not in out:
            raise CouldNotVerify(f'install did not succeed: {out.strip()[:120]}')


def run_phase_d(serial, apk, run_id, repo, control_s=60, command='', only=None, debug=False):
    global time_scale
    time_scale = 0.3 if debug else 1.0
    adb = Adb(serial, find_adb(repo)).require_device()
    run_dir = os.path.join(repo, 'temp', 'S0025', run_id)
    os.makedirs(run_dir, exist_ok=True)
    by_id = {r['id']: r for r in evaluate_module.load_budgets(os.path.join(repo, 'tools', 'audit', 'budgets.json'))}
    passed = instruments.live_selftest(adb)
    print(f'instrument self-test: {len(passed)} live checks passed')
    _write_json(os.path.join(run_dir, 'environment.json'), _environment(adb, apk, repo, command))
    fixtures = streams.FixtureServers(repo, run_dir).start()
    verdicts = []
    try:
        print('fixture self-test: ' + '; '.join(fixtures.selftest()))
        ui = latency.Ui(adb, PACKAGE)

        def steps(current):
            current.put_setting('system', 'screen_off_timeout', '2147483647')
            adb.shell('input keyevent KEYCODE_WAKEUP')
            adb.shell('wm dismiss-keyguard')
            adb.shell(f'am force-stop {PACKAGE}')
            time.sleep(2)
            print(f'control run: {control_s} s on {CONTROL_PACKAGE}')
            _sample(adb, run_dir, 'control', CONTROL_PACKAGE, control_s, 'shell')
            adb.shell(f'am start -W -n {ACTIVITY}')
            time.sleep(4)
            uid = uid_of(adb)
            if only is None or only & {'SC-02', 'SC-03', 'SC-04', 'SC-05', 'SC-11'}:
                toast = import_playlist(adb, ui, f'http://{streams.HOST}:{streams.HTTP_PORT}/fixtures.m3u', 60)
                print(f'fixture import: {toast}')
                if not toast:
                    raise CouldNotVerify('the fixture playlist import showed no result message')
            scenes = [('SC-02', lambda: scene_warm_start(adb, ui, fixtures, run_dir, by_id, uid)),
                      ('SC-03', lambda: scene_exit(adb, ui, fixtures, run_dir, by_id, uid)),
                      ('SC-04', lambda: scene_sleep(adb, ui, fixtures, run_dir, by_id, uid)),
                      ('SC-05', lambda: scene_switch_upgrade(adb, ui, fixtures, run_dir, by_id, uid, current, apk)),
                      ('SC-11', lambda: scene_widgets(adb, ui, fixtures, run_dir, by_id, uid)),
                      ('SC-12', lambda: scene_settings(adb, ui, fixtures, run_dir, by_id, uid)),
                      ('SC-01', lambda: scene_first_start(adb, ui, fixtures, run_dir, by_id, uid))]
            for name, scene in scenes:
                if only and name not in only:
                    continue
                print(f'=== {name}')
                try:
                    verdicts.extend(scene())
                except Exception as error:  # noqa: BLE001 - one scene's failure is recorded, the session goes on
                    error = f'{type(error).__name__}: {error}' if not isinstance(error, CouldNotVerify) else str(error)
                    verdicts.append({'scene': name, 'code': COULD_NOT_VERIFY, 'detail': error, 'rows': []})
                    print(f'  {name} could not verify: {error}')
                    adb.shell('input keyevent KEYCODE_WAKEUP')
                    adb.shell(f'am start -n {ACTIVITY}')
                    time.sleep(3)
                _write_json(os.path.join(run_dir, 'verdicts.partial.json'), {'verdicts': verdicts})
            adb.shell(f'am force-stop {PACKAGE}')
            return PASS, 'scenes ran'

        if debug:
            steps(_NoSession(adb))
            rollback = 'debug pass: no backup, no rollback - not a session, never cited'
        else:
            try:
                session.run_session(session.AdbDevice(adb), run_dir, PACKAGE, steps)
                rollback = 'rollback proved: snapshot restored, package list and settings digests equal the backup'
            except CouldNotVerify as error:
                verdicts.append({'scene': 'session', 'code': COULD_NOT_VERIFY, 'detail': str(error), 'rows': []})
                rollback = f'rollback or session did not verify: {error}'
    finally:
        fixtures.stop()
    _write_json(os.path.join(run_dir, 'verdicts.json'), {'verdicts': verdicts, 'rollback': rollback})
    for entry in verdicts:
        print(f'--- {entry["scene"]}')
        for line in entry['rows']:
            print(f'    {line}')
        print(f'    => exit {entry["code"]}: {entry["detail"]}')
    print(rollback)
    codes = [v['code'] for v in verdicts]
    if FAIL in codes:
        return FAIL, f'{codes.count(FAIL)} scene check(s) failed or over budget; run folder temp/S0025/{run_id}'
    if COULD_NOT_VERIFY in codes or not codes:
        return COULD_NOT_VERIFY, f'{codes.count(COULD_NOT_VERIFY)} scene check(s) undecided or invalid; run folder temp/S0025/{run_id}'
    return PASS, f'{len(codes)} scene check(s) within budget; run folder temp/S0025/{run_id}'

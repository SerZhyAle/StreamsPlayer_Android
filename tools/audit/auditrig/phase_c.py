"""Phase C driver (S0025 section 11): broadcast and exchange - SC-16, SC-17, SC-13, SC-18 on the phone and SC-14 on the
watch, against P1-P4. Named by the owner at the phase B exit (decision 14.8.1, 2026-11-13): store debug build, AVD
sp_audit_api35 for the phone, AVD sp_audit_wear37 for the watch, one pass. The exchange server and the foreign broadcaster
are loopback fixtures (exchange.py, foreign.py); nothing reaches an external network or the owner's account.

Instruments added to phase B's for this phase:
  exchange    the fixture's event log: enroll, hello, broadcast-start / -end, the streams the app holds open at the server,
              and the foreign broadcaster's media-request / -first-byte / -end (the receiver's on-air and teardown moments).
  first byte  the phone's own broadcast read from the host through `adb forward` to the LAN endpoint its directory record
              names: the start-to-on-air number of B-9a, timed from the Start tap.
  wifi lock   `dumpsys wifi` lock entries of the package: the Wi-Fi lease a broadcast holds (B-9b).
  snackbar    the permission-refusal message is a Snackbar inside the app's window, read from the UI tree.
Every scene writes <scene>-events.json; the run folder also holds the sampler CSVs, the exchange event log and verdicts.json.
"""
import json
import os
import re
import socket
import time
import traceback
import urllib.parse

from . import evaluate as evaluate_module
from . import foreign, instruments, latency, ping, session, toolcache
from .adb import Adb, find_adb
from .exchange import ExchangeFixture, short_hash
from .phase_a import ACTIVITY, CONTROL_PACKAGE, PACKAGE, _environment, _judge_scene, _sample, _write_json
from .phase_b import (RAW_ERROR, Sampling, Toasts, center, check, first, focus, holds, nodes, outcome_verdict, pid_of,
                      tap_node, uid_of, wait_until)
from .verdict import COULD_NOT_VERIFY, FAIL, PASS, CouldNotVerify

EXCHANGE = 'ExchangeActivity'
IMPORT = f'{PACKAGE}/.ui.exchange.ExchangeImportActivity'
BROADCAST = 'BroadcastControlActivity'
PLAYER = 'FullscreenPlayerActivity'
WEAR_ACTIVITY = f'{PACKAGE}/.wear.MainActivity'
FORWARD_PORT = 8790
time_scale = 1.0  # a debug pass shortens the sampling windows; a session always runs at 1.0


def scaled(seconds, floor=20):
    return max(floor, int(seconds * time_scale))


# ---------------------------------------------------------------- device helpers
def all_nodes(xml_text):
    """Every node of the dump, any package: the permission dialog belongs to the permission controller."""
    import xml.etree.ElementTree as ET
    out = []
    for node in ET.fromstring(xml_text).iter('node'):
        out.append({'id': node.get('resource-id', '').split('/')[-1], 'text': node.get('text', ''),
                    'desc': node.get('content-desc', ''), 'bounds': node.get('bounds', ''), 'package': node.get('package', '')})
    return out


def find_any(xml_text, **match):
    for node in all_nodes(xml_text):
        if all(node.get(key) == value for key, value in match.items()):
            return node
    return None


def texts(xml_text, node_id):
    return [n['text'] for n in nodes(xml_text) if n['id'] == node_id]


def exchange_host_shown(xml_text):
    return 'Connected' not in texts(xml_text, 'tvAccountStatus') and (
        texts(xml_text, 'etHost') == ['10.0.2.2'] or any('10.0.2.2' in t for t in texts(xml_text, 'tvDestination')))


def overflow(adb, ui, title):
    """From the catalog screen: the overflow menu, then the item titled `title`."""
    more = first(ui.dump(), desc='More options')
    if more is None:
        raise CouldNotVerify('the overflow menu is not on screen')
    tap_node(adb, more)
    time.sleep(1.2)
    item = first(ui.dump(), id='title', text=title)
    if item is None:
        raise CouldNotVerify(f'the menu has no "{title}" item')
    tap_node(adb, item)


def scroll_to(adb, ui, predicate, tries=8, swipe='input swipe 540 1700 540 900 300'):
    """Swipe until `predicate(xml)` returns a node; returns (xml, node)."""
    for _ in range(tries):
        xml_text = ui.dump()
        node = predicate(xml_text)
        if node:
            return xml_text, node
        adb.shell(swipe)
        time.sleep(0.8)
    return None, None


def wifi_locks(adb, uid):
    """Wi-Fi locks the package holds: `dumpsys wifi` lists each held lock with its owner uid."""
    text = adb.shell('dumpsys wifi | grep -iE "WifiLock|lock.*uid"')
    return len([line for line in text.splitlines() if re.search(rf'\buid[=: ]*{uid}\b', line) and 'release' not in line.lower()])


def send_text(adb, text):
    """The SEND intent a share sheet delivers to the exported import activity (SC-16 quick join); never logged. A share
    sheet starts it in a new task (NEW_TASK | CLEAR_TASK); without the flags a second share lands on the task the first
    one left and is dropped as delivered to the top-most instance."""
    return adb.shell(f"am start -a android.intent.action.SEND -t text/plain -f 0x10008000 -n {IMPORT} "
                     f"--es android.intent.extra.TEXT '{text}'")


def first_byte_ms(adb, url, started, timeout_s):
    """Forward a host port to the device-side port of `url` and read until the first body byte: {'ms' from `started`
    (a monotonic stamp) or None, 'status' of the last answer}. The forward is removed afterwards."""
    parts = urllib.parse.urlsplit(url)
    last = {'ms': None, 'status': None}
    if parts.scheme != 'http' or not parts.port:
        last['status'] = f'not an http url with a port ({parts.scheme})'
        return last
    adb.run('forward', f'tcp:{FORWARD_PORT}', f'tcp:{parts.port}', check=False)
    try:
        deadline = time.monotonic() + timeout_s
        while time.monotonic() < deadline:
            try:
                with socket.create_connection(('127.0.0.1', FORWARD_PORT), timeout=3) as sock:
                    path = parts.path + (f'?{parts.query}' if parts.query else '')
                    sock.sendall(f'GET {path} HTTP/1.1\r\nHost: {parts.hostname}\r\nConnection: close\r\n\r\n'.encode())
                    sock.settimeout(5)
                    data = b''
                    while b'\r\n\r\n' not in data:
                        chunk = sock.recv(4096)
                        if not chunk:
                            break
                        data += chunk
                    status = data.split(b' ', 2)[1] if data.startswith(b'HTTP/') else b''
                    last['status'] = status.decode('ascii', 'replace') or 'no HTTP answer'
                    body = data.split(b'\r\n\r\n', 1)[1] if b'\r\n\r\n' in data else b''
                    if status == b'200':
                        if not body:
                            body = sock.recv(1)
                        if body:
                            last['ms'] = round((time.monotonic() - started) * 1000.0, 1)
                            return last
            except OSError as error:
                last['status'] = type(error).__name__
            time.sleep(0.25)
        return last
    finally:
        adb.run('forward', '--remove', f'tcp:{FORWARD_PORT}', check=False)


def open_streams(exchange):
    opened = {e['session'] for e in exchange.events(name='stream-opened')}
    closed = {e['session'] for e in exchange.events(name='closed')}
    return len(opened - closed)


# ---------------------------------------------------------------- SC-16 exchange join
def sign_in(adb, ui, secret, timeout_s=40):
    """Type the secret, tap Sign in, accept the certificate the connection string pinned if the app asks; returns
    (outcome, ms, detail): outcome 'connected', 'error' (the form's error card) or None on timeout. The form can
    re-render after the intent filled it (its own load rewrites the fields), so the password field is waited for,
    not demanded of the first dump."""
    xml_text = ui.dump()
    for _ in range(2):  # a stale pin asks before the form lets itself be signed in: Trust (first pin) or Replace
        dialog = first(xml_text, text='Trust') or first(xml_text, text='Replace')
        if dialog is None:
            break
        tap_node(adb, dialog)
        time.sleep(1.0)
        xml_text = ui.dump()
    field = first(xml_text, id='etSecret')
    for _ in range(20):  # the form can re-render after the intent filled it; the field is polled, not demanded
        if field is not None:
            break
        time.sleep(0.5)
        field = first(ui.dump(), id='etSecret')
    if field is None:
        shown = [n['text'] for n in nodes(ui.dump()) if n['text']][:25]
        ids = [n['id'] for n in nodes(ui.dump()) if n['id']][:40]
        raise CouldNotVerify(f'the sign-in form has no password field; texts {shown}; ids {ids}')
    tap_node(adb, field)
    adb.shell(f"input text '{secret}'")
    adb.shell('input keyevent KEYCODE_BACK')  # the keyboard down, so the button is on screen
    time.sleep(0.8)

    def dismiss_password_saver(xml_text):
        """The password manager of the signed-in account (the pairing prerequisite, 2026-11-17) offers to save
        the fixture's password the moment the field commits - a system dialog that blinds every later dump. The
        session's boot recipe disables the emulator's autofill service; this drain is the backstop."""
        not_now = find_any(xml_text, text='Not now')
        if not_now is None:
            return False
        tap_node(adb, not_now)
        time.sleep(0.5)
        return True
    while dismiss_password_saver(ui.dump()):
        pass
    _, button = scroll_to(adb, ui, lambda x: first(x, id='btnSignIn'), tries=4)
    if button is None:
        raise CouldNotVerify('the sign-in form has no Sign in button')
    trusted = []
    tapped_at = time.time()
    started = last_tap = time.monotonic()
    tap_node(adb, button)
    deadline = started + timeout_s

    def stamp(**more):
        now = time.monotonic()
        return {'trust_dialog_ms': trusted, 'tapped_at': tapped_at, 'ms_from_last_tap': round((now - last_tap) * 1000.0, 1), **more}
    while time.monotonic() < deadline:
        xml_text = ui.dump()
        if dismiss_password_saver(xml_text):
            last_tap = time.monotonic()
            continue
        trust = first(xml_text, text='Trust')
        if trust is not None:
            trusted.append(round((time.monotonic() - started) * 1000.0, 1))
            last_tap = time.monotonic()
            tap_node(adb, trust)
            time.sleep(0.5)
            continue
        if 'Connected' in texts(xml_text, 'tvAccountStatus'):
            return 'connected', round((time.monotonic() - started) * 1000.0, 1), stamp()
        error = texts(xml_text, 'tvError')
        if error and error[0]:
            return 'error', round((time.monotonic() - started) * 1000.0, 1), stamp(text=error[0])
        time.sleep(0.25)
    return None, None, stamp()


def scene_join(adb, ui, exchange, run_dir, by_id, uid):
    """SC-16: a refused string, the quick join by a shared connection string, a wrong password, the sign-in, the
    directory; the connection the app keeps while the account screen is open."""
    events, checks = {}, []
    surfaced = []
    # P2: a text that is not a connection string - one human message, no connection attempt
    since = time.time()
    with Toasts(adb) as toasts:
        started = time.monotonic()
        send_text(adb, 'FMSEXCH1:not-a-connection-string')
        toast = toasts.wait_toast(started, 15)
    events['invalid_string_toast'] = toast
    text = (toast or {}).get('text', '')
    checks.append(check('a refused connection string shows one message', bool(toast), text or 'none within 15 s'))
    checks.append(check('the refusal message carries no raw class name or address', not RAW_ERROR.findall(text), text or 'none'))
    checks.append(check('a refused string opens no connection', not exchange.events(since, 'stream-opened'),
                        f'{len(exchange.events(since, "stream-opened"))} stream(s) opened'))
    if toast:
        surfaced.append(toast['ms'])
    time.sleep(2)
    # P1: the quick join - a shared string fills the form
    started = time.monotonic()
    send_text(adb, exchange.connection_string())
    # a string that arrives by intent fills the host field (the paste path shows the destination line instead)
    events['form_ready_ms'] = wait_until(lambda: EXCHANGE in focus(adb) and exchange_host_shown(ui.dump()), 20)
    checks.append(check('a shared connection string opens the filled sign-in form', events['form_ready_ms'] is not None,
                        f'{events["form_ready_ms"]} ms, focus {focus(adb)}'))
    if events['form_ready_ms'] is None:
        raise CouldNotVerify('the shared connection string did not open the sign-in form')
    form = ui.dump()
    events['form'] = {'destination_line': bool(texts(form, 'tvDestination')), 'fingerprint_hint': bool(texts(form, 'tvFingerprintHint')),
                      'label_hint': bool(texts(form, 'tvLabelHint')), 'login_filled': texts(form, 'etLogin') == ['sp-audit-owner']}
    # P2: a wrong password - the server refuses, the form says so
    since = time.time()
    outcome, ms, detail = sign_in(adb, ui, 'wrong-password-123')
    events['wrong_password'] = {'outcome': outcome, 'ms': ms, **detail}
    events['wrong_password_server'] = [e['event'] for e in exchange.events(since) if e['event'].startswith('enroll')]
    message = detail.get('text', '')
    checks.append(check('a wrong password is refused with a message on the form', outcome == 'error', message or str(outcome)))
    checks.append(check('the wrong-password message carries no raw class name or address', not RAW_ERROR.findall(message), message or 'none'))
    checks.append(check('the server saw the refused enroll', 'enroll-refused' in events['wrong_password_server'],
                        ', '.join(events['wrong_password_server']) or 'no enroll at the server'))
    events['trust_asked_despite_pin'] = bool(detail.get('trust_dialog_ms'))
    checks.append(check('a shared string that carries the fingerprint pins it: no trust question', not events['trust_asked_despite_pin'],
                        f'trust dialog after {detail.get("trust_dialog_ms")} ms; fingerprint hint on the form {events["form"]["fingerprint_hint"]}'))
    if outcome == 'error':
        surfaced.append(detail['ms_from_last_tap'])  # from the last tap (Sign in, or Trust when asked) to the message
    # P1: the right password
    outcome, ms, detail = sign_in(adb, ui, exchange.password)
    accepted = exchange.events(detail['tapped_at'], 'enroll-accepted')
    events['sign_in'] = {'outcome': outcome, 'ms': ms, **detail}
    events['enroll_accepted_ms'] = round((accepted[0]['at'] - detail['tapped_at']) * 1000.0, 1) if accepted else None
    checks.append(check('the sign-in reaches Connected', outcome == 'connected', f'{outcome} after {ms} ms; server enroll {events["enroll_accepted_ms"]} ms'))
    if outcome != 'connected':
        raise CouldNotVerify(f'the sign-in did not reach Connected ({outcome}: {detail})')
    # P1: the directory lists the foreign device's three broadcasts
    started = time.monotonic()
    wanted = set(foreign.TITLES.values())

    def listed():
        seen = set()
        for _ in range(4):
            xml_text = ui.dump()
            seen |= wanted & set(texts(xml_text, 'tvBroadcastTitle'))
            if seen == wanted:
                return True
            adb.shell('input swipe 540 1700 540 900 300')
            time.sleep(0.5)
        return False
    events['directory_ms'] = wait_until(listed, 30, 0.5)
    checks.append(check('the directory lists the three foreign broadcasts', events['directory_ms'] is not None,
                        f'{events["directory_ms"]} ms (a tree read and scroll per poll)'))
    # P1 main thread on the account screen
    events['ping'] = ping.ping(adb, PACKAGE, 20, 0.5)
    checks.append(check('main-Looper queue wait on the account screen within the B-3 stall budget (700 ms)', events['ping']['max_ms'] <= 700,
                        f'ping max {events["ping"]["max_ms"]:g} ms, p95 {events["ping"]["p95_ms"]:g} ms'))
    # P3/P4: what the open account screen holds over a window - connections at the server, fds, threads
    events['open_streams_start'] = open_streams(exchange)
    seconds = scaled(90)
    sampling = Sampling(adb, run_dir, 'SC-16-connected', seconds).start()
    sampling.join()
    events['open_streams_end'] = open_streams(exchange)
    events['keepalives'] = len([e for e in exchange.events(since, 'command') if e.get('kind') == 'keepalive'])
    checks.append(check('the account screen keeps a bounded number of server connections', events['open_streams_end'] <= max(3, events['open_streams_start']),
                        f'{events["open_streams_start"]} -> {events["open_streams_end"]} open, {events["keepalives"]} keepalive(s)'))
    events['error_surface_ms'] = surfaced
    path = os.path.join(run_dir, 'SC-16-events.json')
    _write_json(path, events)
    return [_judge_scene('SC-16 P2 error surfacing (B-10)', [by_id['B-10']], run_dir, 'playing', 0, events=path if surfaced else None),
            _judge_scene('SC-16 P4 account screen open (sampler)', [by_id[i] for i in ('B-5a', 'B-5b')], run_dir, 'idle', 20,
                         sampler_csv=sampling.csv, control_csv=os.path.join(run_dir, 'control.csv')),
            outcome_verdict('SC-16 P1-P3 join outcomes', checks, {k: events.get(k) for k in (
                'form_ready_ms', 'enroll_accepted_ms', 'directory_ms', 'open_streams_start', 'open_streams_end')})]


# ---------------------------------------------------------------- SC-17 receiver playback
def play_row(adb, ui, title):
    xml_text, row = scroll_to(adb, ui, lambda x: first(x, id='tvBroadcastTitle', text=title), tries=6)
    if row is None:
        xml_text, row = scroll_to(adb, ui, lambda x: first(x, id='tvBroadcastTitle', text=title), tries=6,
                                  swipe='input swipe 540 900 540 1700 300')
    if row is None:
        raise CouldNotVerify(f'the directory row "{title}" is not reachable')
    buttons = [n for n in nodes(xml_text) if n['id'] == 'btnPlay']
    if not buttons:
        raise CouldNotVerify(f'the directory row "{title}" has no Play button')
    button = min(buttons, key=lambda n: abs(center(n)[1] - center(row)[1]))
    tap_node(adb, button)


def scene_receive(adb, ui, exchange, broadcaster, run_dir, by_id, uid):
    """SC-17: each foreign broadcast over LAN, RELAY and TUNNEL - open, first byte, decoder, close, teardown at the
    server; one sampled window; then the broadcaster dies under playback (P2)."""
    verdicts, checks, events = [], [], {'transports': {}}
    for transport, title in foreign.TITLES.items():
        if EXCHANGE not in focus(adb):
            raise CouldNotVerify(f'the exchange screen is not in front before {title}')
        base_codecs = holds(adb, uid, pid_of(adb)).get('codecs') or 0
        since = time.time()
        started = time.monotonic()
        play_row(adb, ui, title)
        entry = {'player_focus_ms': wait_until(lambda: PLAYER in focus(adb), 20)}
        first_byte = exchange.wait_event('media-first-byte', since, 30)
        entry['first_byte_ms'] = round((first_byte['at'] - since) * 1000.0, 1) if first_byte else None
        waited = wait_until(lambda: (holds(adb, uid, pid_of(adb)).get('codecs') or 0) > base_codecs, 30)
        entry['codec_open_ms'] = None if waited is None else round((time.monotonic() - started) * 1000.0, 1)  # from the tap
        entry['open_total_ms'] = round((time.monotonic() - started) * 1000.0, 1)
        entry['via'] = sorted({e.get('via') for e in exchange.events(since, 'media-request')} - {None})
        checks.append(check(f'{transport}: the player opens, the broadcaster sends, a decoder starts',
                            entry['player_focus_ms'] is not None and first_byte is not None and entry['codec_open_ms'] is not None,
                            f'focus {entry["player_focus_ms"]} ms, first byte {entry["first_byte_ms"]} ms, decoder {entry["codec_open_ms"]} ms, via {entry["via"]}'))
        seconds = scaled(90) if transport == 'HTTP' else scaled(20, 10)
        sampling = Sampling(adb, run_dir, f'SC-17-{transport}-playing', seconds).start() if transport == 'HTTP' else None
        entry['ping'] = ping.ping(adb, PACKAGE, 10, 0.5)
        if sampling:
            sampling.join()
        else:
            time.sleep(seconds)
        entry['holds_playing'] = holds(adb, uid, pid_of(adb))
        checks.append(check(f'{transport}: main-Looper queue wait during playback within 700 ms', entry['ping']['max_ms'] <= 700,
                            f'ping max {entry["ping"]["max_ms"]:g} ms'))
        closed_at = time.time()
        adb.shell('input keyevent KEYCODE_BACK')
        entry['close_focus_ms'] = wait_until(lambda: PLAYER not in focus(adb), 10)
        ended = exchange.wait_event('media-end', closed_at, 15)
        entry['server_stream_end_ms'] = round((ended['at'] - closed_at) * 1000.0, 1) if ended else None
        from .phase_b import release_after
        entry['codec_release_ms'], entry['holds_after_close'] = release_after(adb, uid, base_codecs)
        checks.append(check(f'{transport}: close ends the stream at the broadcaster and releases the decoder',
                            ended is not None and entry['codec_release_ms'] is not None,
                            f'stream end {entry["server_stream_end_ms"]} ms, release {entry["codec_release_ms"]} ms, {json.dumps(entry["holds_after_close"])}'))
        events['transports'][transport] = entry
        if sampling:
            verdicts.append(_judge_scene(f'SC-17 P4 receiving over {transport} (sampler)', [by_id[i] for i in ('B-4a-radio', 'B-5a', 'B-5b')], run_dir,
                                         'playing', 20, sampler_csv=sampling.csv, control_csv=os.path.join(run_dir, 'control.csv')))
        print(f'  {transport}: {json.dumps({k: v for k, v in entry.items() if k.endswith("_ms")})}')
        time.sleep(2)
    release = [e['codec_release_ms'] for e in events['transports'].values() if e['codec_release_ms'] is not None]
    # P2: the broadcaster disappears while the LAN broadcast plays - the user is told, the app survives
    pid_before = pid_of(adb)
    play_row(adb, ui, foreign.TITLES['HTTP'])
    wait_until(lambda: PLAYER in focus(adb), 20)
    time.sleep(8)
    with Toasts(adb) as toasts:
        started = time.monotonic()
        broadcaster.stop()
        toast = toasts.wait_toast(started, 60)
    screen = ui.dump()
    events['broadcaster_gone'] = {'toast': toast, 'focus': focus(adb), 'screen_texts': [n['text'] for n in nodes(screen) if n['text']][:12]}
    message = (toast or {}).get('text', '') or ' '.join(events['broadcaster_gone']['screen_texts'][-3:])
    checks.append(check('a broadcast that dies under playback is reported to the user', bool(toast), message or 'no message within 60 s'))
    checks.append(check('the report carries no raw class name or address', not RAW_ERROR.findall(message), message or 'none'))
    events['crashed'] = pid_of(adb) != pid_before
    checks.append(check('the process survives the broadcaster dying', not events['crashed'], f'pid {pid_before} -> {pid_of(adb)}'))
    if PLAYER in focus(adb):
        cancel = first(ui.dump(), text='Cancel')
        if cancel:
            tap_node(adb, cancel)
            time.sleep(1)
    if PLAYER in focus(adb):
        adb.shell('input keyevent KEYCODE_BACK')
        time.sleep(2)
    events['codec_release_ms'] = max(release) if release else None
    events['error_surface_ms'] = [toast['ms']] if toast else []
    path = os.path.join(run_dir, 'SC-17-events.json')
    _write_json(path, events)
    verdicts += [_judge_scene('SC-17 P3 release after close (B-6)', [by_id['B-6']], run_dir, 'playing', 0, events=path if release else None),
                 _judge_scene('SC-17 P2 broadcaster gone, error surfacing (B-10)', [by_id['B-10']], run_dir, 'playing', 0,
                              events=path if toast else None),
                 outcome_verdict('SC-17 P1-P3 receiver outcomes', checks)]
    return verdicts


# ---------------------------------------------------------------- SC-13 phone broadcast, SC-18 publish
def own_broadcast(exchange, foreign_device):
    return next((b for b in exchange.broadcasts() if b.get('deviceId') != foreign_device), None)


def lan_url(record):
    descriptor = (record or {}).get('descriptor') or {}
    if isinstance(descriptor, str):
        descriptor = json.loads(descriptor)
    for endpoint in descriptor.get('endpoints') or []:
        if endpoint.get('transport') == 'HTTP' and str(endpoint.get('url', '')).startswith('http://'):
            return endpoint['url']
    url = descriptor.get('url', '')
    return url if url.startswith('http://') else None


def endpoint_transports(record):
    descriptor = (record or {}).get('descriptor') or {}
    if isinstance(descriptor, str):
        descriptor = json.loads(descriptor)
    return [e.get('transport') for e in descriptor.get('endpoints') or []]


def releases_after_stop(adb, uid, timeout_s=20):
    last = {}

    def released():
        state = holds(adb, uid, pid_of(adb))
        state['wifi_locks'] = wifi_locks(adb, uid)
        last.update(state)
        return not state.get('wakelocks') and not state.get('fg_services') and not state['wifi_locks']
    return wait_until(released, timeout_s, 0.25), dict(last)


def one_broadcast(adb, ui, exchange, foreign_device, uid, chip, label, sample_seconds, run_dir, events, checks, flap=False):
    """Start in mode `chip`, measure publish and on-air, hold, optionally flap the network, stop, measure release."""
    xml_text = ui.dump()
    mode = first(xml_text, id=chip)
    if mode is None:
        raise CouldNotVerify(f'the broadcast screen has no {chip} chip')
    tap_node(adb, mode)
    time.sleep(1)
    start = first(ui.dump(), id='btnStartBroadcast')
    if start is None:
        raise CouldNotVerify('the broadcast screen has no Start button')
    entry = {}
    since = time.time()
    started = time.monotonic()
    tap_node(adb, start)
    published = exchange.wait_event('broadcast-started', since, 30)
    entry['published_ms'] = round((published['at'] - since) * 1000.0, 1) if published else None
    record = own_broadcast(exchange, foreign_device)
    url = lan_url(record)
    entry['endpoint_transports'] = endpoint_transports(record)
    entry['sealed_box'] = bool((record or {}).get('sealed'))
    entry['mode'] = (record or {}).get('mode')
    # on air: the first media chunk the phone uploads to the server's relay (server clock, from the tap), and the
    # first body byte its own LAN endpoint serves through adb forward (the LAN endpoint may ask for the account pair)
    uploaded = next((e for e in exchange.events(since, 'upload-first-chunk')), None) or exchange.wait_event('upload-first-chunk', since, 30)
    entry['relay_first_chunk_ms'] = round((uploaded['at'] - since) * 1000.0, 1) if uploaded else None
    entry['lan_first_byte'] = first_byte_ms(adb, url, started, 10) if url else None
    entry['on_air_ms'] = entry['relay_first_chunk_ms'] if entry['relay_first_chunk_ms'] is not None else (entry['lan_first_byte'] or {}).get('ms')
    entry['publish_line_ms'] = wait_until(lambda: any('On the exchange server' in t for t in texts(ui.dump(), 'tvPublishState')), 30, 0.5)
    entry['publish_line'] = texts(ui.dump(), 'tvPublishState')
    checks.append(check(f'{label}: the broadcast goes on air and is published', entry['on_air_ms'] is not None and published is not None,
                        f'on air (first relay chunk at the server) {entry["relay_first_chunk_ms"]} ms, LAN {entry["lan_first_byte"]}, server record {entry["published_ms"]} ms, '
                        f'line {entry["publish_line_ms"]} ms {entry["publish_line"]}, endpoints {entry["endpoint_transports"]}'))
    entry['holds_live'] = holds(adb, uid, pid_of(adb))
    entry['holds_live']['wifi_locks'] = wifi_locks(adb, uid)
    entry['ping'] = ping.ping(adb, PACKAGE, 10, 0.5)
    checks.append(check(f'{label}: main-Looper queue wait while on air within 700 ms', entry['ping']['max_ms'] <= 700,
                        f'ping max {entry["ping"]["max_ms"]:g} ms'))
    sampling = None
    if sample_seconds:
        sampling = Sampling(adb, run_dir, f'SC-13-{label}-live', sample_seconds).start()
        sampling.join()
    else:
        time.sleep(scaled(15, 8))
    if flap:  # SC-18 P2: the network drops for 5 s under a live, published broadcast
        flap_at = time.time()
        adb.shell('svc wifi disable')
        adb.shell('svc data disable')
        time.sleep(5)
        adb.shell('svc wifi enable')
        adb.shell('svc data enable')
        back = time.time()
        entry['flap_hello_ms'] = None
        hello = exchange.wait_event('hello-accepted', back, 60)
        entry['flap_hello_ms'] = round((hello['at'] - back) * 1000.0, 1) if hello else None
        entry['flap_line_ms'] = wait_until(lambda: any('On the exchange server' in t for t in texts(ui.dump(), 'tvPublishState')), 60, 1.0)
        entry['flap_on_server'] = own_broadcast(exchange, foreign_device) is not None
        entry['flap_republished'] = len(exchange.events(flap_at, 'broadcast-started'))
        checks.append(check(f'{label}: after a 5 s network drop the broadcast is back on the server by itself',
                            entry['flap_on_server'] and entry['flap_line_ms'] is not None,
                            f'reconnect {entry["flap_hello_ms"]} ms, line {entry["flap_line_ms"]} ms, record present {entry["flap_on_server"]}, '
                            f'{entry["flap_republished"]} re-publish(es)'))
    stop = first(ui.dump(), id='btnStopBroadcast')
    if stop is None:
        _, stop = scroll_to(adb, ui, lambda x: first(x, id='btnStopBroadcast'), tries=3)
    if stop is None:
        raise CouldNotVerify('the live broadcast has no Stop button on screen')
    stopped_at = time.time()
    tap_node(adb, stop)
    entry['release_ms'], entry['holds_after_stop'] = releases_after_stop(adb, uid)
    ended = exchange.wait_event('broadcast-ended', stopped_at, 15)
    entry['unpublished_ms'] = round((ended['at'] - stopped_at) * 1000.0, 1) if ended else None
    entry['record_gone'] = own_broadcast(exchange, foreign_device) is None
    checks.append(check(f'{label}: stop releases the wake lock, the Wi-Fi lease and the foreground service', entry['release_ms'] is not None,
                        f'{entry["release_ms"]} ms, {json.dumps(entry["holds_after_stop"])}'))
    checks.append(check(f'{label}: stop removes the broadcast from the server', ended is not None and entry['record_gone'],
                        f'broadcast-end {entry["unpublished_ms"]} ms, record gone {entry["record_gone"]}'))
    events[label] = entry
    return sampling


def scene_broadcast(adb, ui, exchange, foreign_device, run_dir, by_id, uid, repo):
    """SC-13 and SC-18: the microphone refused, then granted - on air, published, a network drop, stop; then the camera."""
    events, checks = {}, []
    adb.shell(f'am start -n {ACTIVITY}')
    time.sleep(3)
    overflow(adb, ui, 'Broadcast Control')
    if wait_until(lambda: BROADCAST in focus(adb), 10) is None:
        raise CouldNotVerify('the broadcast screen did not open')
    time.sleep(1.5)
    for pending in range(3):  # a camera request the preview raises on entry is refused here; it is not the scene
        dialog = find_any(ui.dump(), id='permission_deny_button')
        if dialog is None:
            break
        tap_node(adb, dialog)
        time.sleep(1)
    tap_node(adb, first(ui.dump(), id='chipModeAudioOnly'))
    time.sleep(1)
    # P2: the microphone refused
    tap_node(adb, first(ui.dump(), id='btnStartBroadcast'))
    deny = None
    for _ in range(20):
        deny = find_any(ui.dump(), id='permission_deny_button')
        if deny:
            break
        time.sleep(0.25)
    if deny is None:
        raise CouldNotVerify('no permission dialog after Start with the microphone not granted')
    started = time.monotonic()
    tap_node(adb, deny)
    seen = []

    def snackbar():
        found = [t for t in texts(ui.dump(), 'snackbar_text') if t]
        seen.extend(found)
        return bool(found)
    events['refusal_message_ms'] = wait_until(snackbar, 10, 0.2)
    events['refusal_message'] = seen[0] if seen else ''
    events['refusal_published'] = own_broadcast(exchange, foreign_device) is not None
    checks.append(check('a refused microphone says what it blocked', events['refusal_message_ms'] is not None and events['refusal_message'],
                        f'{events["refusal_message"]!r} after {events["refusal_message_ms"]} ms (a tree read per 0.2 s)'))
    checks.append(check('the refusal message carries no raw class name', not RAW_ERROR.findall(events['refusal_message']), events['refusal_message'] or 'none'))
    checks.append(check('a refused start publishes nothing', not events['refusal_published'], f'server record present {events["refusal_published"]}'))
    time.sleep(3)
    for permission in ('RECORD_AUDIO', 'POST_NOTIFICATIONS', 'CAMERA'):
        adb.shell(f'pm grant {PACKAGE} android.permission.{permission}')
    adb.shell('input keyevent KEYCODE_BACK')
    time.sleep(1.5)
    overflow(adb, ui, 'Broadcast Control')
    wait_until(lambda: BROADCAST in focus(adb), 10)
    time.sleep(2)
    sampling = one_broadcast(adb, ui, exchange, foreign_device, uid, 'chipModeAudioOnly', 'microphone', scaled(90), run_dir, events, checks, flap=True)
    time.sleep(3)
    one_broadcast(adb, ui, exchange, foreign_device, uid, 'chipModeVideoAudio', 'camera', 0, run_dir, events, checks)
    adb.shell('input keyevent KEYCODE_BACK')
    on_air = [events[k]['on_air_ms'] for k in ('microphone', 'camera') if k in events and events[k]['on_air_ms'] is not None]
    released = [events[k]['release_ms'] for k in ('microphone', 'camera') if k in events and events[k]['release_ms'] is not None]
    judged = {'broadcast_on_air_ms': on_air, 'broadcast_release_ms': released,
              'error_surface_ms': [events['refusal_message_ms']] if events['refusal_message_ms'] is not None else []}
    path = os.path.join(run_dir, 'SC-13-events.json')
    _write_json(path, {**events, **judged})
    rows = [by_id['B-9a']] if on_air else []
    rows += [by_id['B-9b']] if released else []
    verdicts = [_judge_scene('SC-13 P1/P3 on air and release (B-9)', rows, run_dir, 'playing', 0, events=path if rows else None),
                _judge_scene('SC-13 P2 refusal surfacing (B-10)', [by_id['B-10']], run_dir, 'playing', 0,
                             events=path if judged['error_surface_ms'] else None),
                _judge_scene('SC-13 P4 microphone on air (sampler)', [by_id[i] for i in ('B-5a', 'B-5b')], run_dir, 'playing', 20,
                             sampler_csv=sampling.csv, control_csv=os.path.join(run_dir, 'control.csv')),
                outcome_verdict('SC-13/SC-18 broadcast and publish outcomes', checks, {
                    'on_air_ms': on_air, 'release_ms': released,
                    'published_ms': [events[k].get('published_ms') for k in ('microphone', 'camera') if k in events],
                    'unpublished_ms': [events[k].get('unpublished_ms') for k in ('microphone', 'camera') if k in events],
                    'refusal_message_ms': events['refusal_message_ms']})]
    return verdicts


# ---------------------------------------------------------------- SC-14 watch
WEAR_EXCHANGE_ACTIVITY = f'{PACKAGE}/.ui.exchange.ExchangeActivity'
PAIR_BLOCKER = 'To use your account, open Exchange server on the phone'
PUBLISH_NOTICE = 'Every broadcast of this watch is announced'
ON_SERVER_LINE = 'Broadcast is on the server'
HELP_ON_PHONE = 'Help on the phone'
OPENED_ON_PHONE = 'Channel opened on phone'
WATCH_PAIRED_LINE = 'Watch connected to this account.'

WATCH_NO_WIFI_SWIPE = 'input swipe 200 330 200 150 250'


def screen_texts(xml_text):
    """Every text a dump shows, the watch's Compose tree included (its texts carry no resource ids)."""
    return [n['text'] for n in all_nodes(xml_text) if n['text']]


def enrolled_hashes(exchange):
    """Every device hash the account already enrolled (the phone's own sign-in among them)."""
    return [e.get('device') for e in exchange.events(0, 'enroll-accepted')]


def watch_account_state(xml_text):
    """(relayed, blocked): the watch broadcast screen either shows the account-connected relay line(s) or the
    pair-through-phone blocker - the two never appear together in the screen's own logic."""
    shown = screen_texts(xml_text)
    relayed = any(t.startswith(ON_SERVER_LINE) or t.startswith(PUBLISH_NOTICE) or t == 'Connecting to the server..'
                  for t in shown)
    blocked = any(t.startswith(PAIR_BLOCKER) for t in shown)
    return relayed, blocked


def watch_shown_on_phone(xml_text):
    """The open-on-phone answer dialog: the watch tells the user the phone opened (or holds) the request."""
    for node in all_nodes(xml_text):
        if node['text'] == OPENED_ON_PHONE or node['desc'] == OPENED_ON_PHONE:
            return True
    return False


def watch_button(watch, wui, label, tries=6, swipe=WATCH_NO_WIFI_SWIPE):
    """A labelled chip on the watch screen, scrolled into view."""
    xml_text, node = scroll_to(watch, wui, lambda x: find_any(x, text=label), tries=tries, swipe=swipe)
    if node is None:
        raise CouldNotVerify(f'no {label} on the watch screen: {[n["text"] for n in all_nodes(wui.dump()) if n["text"]]}')
    return node


def wifi_network_ids(adb, ssid='AndroidWifi'):
    """The network ids the emulator holds for its virtual Wi-Fi (`cmd wifi list-networks`; the id after many
    joins is not always 0)."""
    ids = []
    for line in adb.shell('cmd wifi list-networks').splitlines():
        parts = line.split()
        if len(parts) >= 2 and parts[1] == ssid and parts[0].isdigit():
            if parts[0] not in ids:
                ids.append(parts[0])
    return ids


def forget_wifi(adb):
    for net_id in wifi_network_ids(adb):
        adb.shell(f'cmd wifi forget-network {net_id}')


def watch_data_layer(adb, ui, watch, wui, exchange, run_dir, by_id, uid, foreign_device):
    """SC-14, the Data Layer half on the paired AVDs: the account from the phone (the Connect watch hand-over,
    DEVICE-EXCHANGE 5.3 - one pairing code, the phone's own password never crosses), the watch's live broadcast
    published to the server relay as it plays, the stop that releases the lease and drops the record, and Help on
    the phone opening on the phone through the Data Layer. Returns (entry, checks); raises only where the scene
    cannot continue."""
    entry, checks = {}, []
    # the phone's account screen is already open: scene_join (SC-16) ends on it, and ExchangeActivity is not
    # exported, so the rig never starts it directly
    if EXCHANGE not in focus(adb):
        raise CouldNotVerify('the exchange account screen is not in front (did SC-16 run before SC-14?)')
    # the account screen sits idle through the watch half; by hand-over time it can be scrolled down on
    # the directory or mid-refresh, so the screen is scrolled back up and the button is waited for
    for _ in range(4):
        adb.shell('input swipe 540 520 540 1900 300')
        time.sleep(0.6)
    connect = None
    for _ in range(30):
        connect = first(ui.dump(), id='btnConnectWatch')
        if connect is not None:
            break
        time.sleep(1.0)
    if connect is None:
        xml_text = ui.dump()
        ids = [n['id'] for n in nodes(xml_text) if n['id']][:60]
        shown = [n['text'] for n in nodes(xml_text) if n['text']][:30]
        raise CouldNotVerify(f'the exchange account screen shows no Connect watch button; ids {ids}; texts {shown}')
    known = enrolled_hashes(exchange)
    since = time.time()
    tap_node(adb, connect)
    entry['paired_ms'] = wait_until(lambda: WATCH_PAIRED_LINE in texts(ui.dump(), 'tvWatchPairingStatus'), 75)
    status = texts(ui.dump(), 'tvWatchPairingStatus')
    entry['phone_status'] = status[0] if status else ''
    enrol = exchange.wait_event('enroll-accepted', since, 10)
    code = exchange.wait_event('pairing-code-issued', since, 15)
    entry['pairing_code_ms'] = round((code['at'] - since) * 1000.0, 1) if code else None
    entry['watch_enroll_ms'] = round((enrol['at'] - since) * 1000.0, 1) if enrol else None
    entry['enrolled_by_code'] = bool((enrol or {}).get('byPairingCode')) and (enrol or {}).get('device') not in known
    checks.append(check('the phone hands the account to the watch with one tap', entry['paired_ms'] is not None,
                        f'paired line after {entry["paired_ms"]} ms, status {entry["phone_status"]!r}, '
                        f'pairing code at the server {entry["pairing_code_ms"]} ms, watch enrolled {entry["watch_enroll_ms"]} ms'))
    checks.append(check('the watch enrolls by the one-time pairing code, under its own device id',
                        entry['enrolled_by_code'], f'byPairingCode {(enrol or {}).get("byPairingCode")}, '
                        f'device {(enrol or {}).get("device")} against {len(known)} known'))
    if entry['paired_ms'] is None:
        return entry, checks
    # the watch screen shows the account-connected relay line, the blocker gone
    def account_ready():
        relayed, blocked = watch_account_state(wui.dump())
        return relayed and not blocked
    entry['watch_account_ms'] = wait_until(account_ready, 30, 0.5)
    checks.append(check('the account shows on the watch with nothing asked of the watch user',
                        entry['watch_account_ms'] is not None, f'relay line after {entry["watch_account_ms"]} ms'))
    # the live broadcast is published to the relay as it plays (B-9a read on the watch); the button is found
    # first, so the window the numbers cover starts at the tap
    def live():
        return find_any(wui.dump(), desc='The microphone is open and this watch is broadcasting') is not None
    start = watch_button(watch, wui, 'Start broadcast')
    since = time.time()
    tap_node(watch, start)
    entry['on_air_ui_ms'] = wait_until(live, 20, 0.3)
    published = exchange.wait_event('broadcast-started', since, 30)
    entry['published_ms'] = round((published['at'] - since) * 1000.0, 1) if published else None
    uploaded = exchange.wait_event('upload-first-chunk', since, 30)
    entry['relay_first_chunk_ms'] = round((uploaded['at'] - since) * 1000.0, 1) if uploaded else None
    entry['on_air_ms'] = entry['relay_first_chunk_ms'] or entry['published_ms']
    record = own_broadcast(exchange, foreign_device)
    entry['record_is_enrolled_watch'] = record is not None and enrol is not None \
        and short_hash(record.get('deviceId', '')) == enrol.get('device')
    entry['on_server_ms'] = wait_until(lambda: any(t == ON_SERVER_LINE for t in screen_texts(wui.dump())), 30, 0.5)
    checks.append(check('the watch goes on air and its broadcast is published to the relay',
                        entry['on_air_ui_ms'] is not None and published is not None and uploaded is not None,
                        f'on air {entry["on_air_ui_ms"]} ms, server record {entry["published_ms"]} ms, relay chunk '
                        f'{entry["relay_first_chunk_ms"]} ms, line {entry["on_server_ms"]} ms, '
                        f'record of the enrolled watch {entry["record_is_enrolled_watch"]}'))
    sampling = Sampling(watch, run_dir, 'SC-14-paired-live', scaled(45)).start()
    sampling.join()
    stop = watch_button(watch, wui, 'Stop', tries=4, swipe='input swipe 200 150 200 330 250')
    stopped_at = time.time()
    tap_node(watch, stop)
    entry['release_ms'], entry['holds_after_stop'] = releases_after_stop(watch, uid)
    entry['holds_after_stop']['wifi_locks'] = wifi_locks(watch, uid)
    ended = exchange.wait_event('broadcast-ended', stopped_at, 15)
    entry['unpublished_ms'] = round((ended['at'] - stopped_at) * 1000.0, 1) if ended else None
    entry['record_gone'] = own_broadcast(exchange, foreign_device) is None
    checks.append(check('stop on the paired watch releases the wake lock, the Wi-Fi lease and the foreground service',
                        entry['release_ms'] is not None, f'{entry["release_ms"]} ms, {json.dumps(entry["holds_after_stop"])}'))
    checks.append(check('stop removes the record from the server', ended is not None and entry['record_gone'],
                        f'broadcast-end {entry["unpublished_ms"]} ms, record gone {entry["record_gone"]}'))
    # open-on-phone: the phone's radios are off for this step, so the browser the phone opens cannot reach the
    # portal address - the chain the scene measures (watch chip -> Data Layer -> phone activity -> ack -> the
    # watch dialog) is inside the emulator host (section 2 item 4)
    adb.shell('svc wifi disable')
    adb.shell('svc data disable')
    try:
        focus_before = focus(adb)
        tap_node(watch, watch_button(watch, wui, HELP_ON_PHONE))
        opened = time.monotonic()
        entry['opened_on_phone_ms'] = wait_until(lambda: watch_shown_on_phone(wui.dump()), 20, 0.4)
        time.sleep(1)
        entry['phone_focus_before'] = focus_before
        entry['phone_focus_after'] = focus(adb)
        checks.append(check('Help on the phone opens on the phone and the watch says so',
                            entry['opened_on_phone_ms'] is not None and entry['phone_focus_after'] is not None
                            and PACKAGE not in entry['phone_focus_after'] and entry['phone_focus_after'] != focus_before,
                            f'dialog after {entry["opened_on_phone_ms"]} ms, phone focus {focus_before} -> {entry["phone_focus_after"]}'))
    finally:
        adb.shell('svc wifi enable')
        adb.shell('svc data enable')
        entry['radios_restored'] = wait_until(lambda: 'connected to' in adb.shell('cmd wifi status'), 30, 1.0) is not None
    return entry, checks


def scene_watch(watch, wear_apk, run_dir, by_id, adb=None, ui=None, exchange=None, foreign_device=None):
    """SC-14, the watch's own half: install, cold start, the broadcast screen without an account, the microphone on
    air, stop and release. With the paired phone (`adb`, `ui`, `exchange`), the Data Layer half follows: the account
    from the phone, the publish to the relay, the stop, Help on the phone."""
    events, checks = {}, []
    wui = latency.Ui(watch, PACKAGE)
    was_installed = PACKAGE in watch.shell('pm list packages')
    events['was_installed'] = was_installed
    out = watch.run('install', '-r', '-g', wear_apk, check=False, timeout=300)
    if 'Success' not in out:
        raise CouldNotVerify(f'install of the wear APK failed: {out.strip()[:160]}')
    try:
        watch.shell('input keyevent KEYCODE_WAKEUP')
        watch.shell(f'am force-stop {PACKAGE}')
        time.sleep(1)
        launch = watch.shell(f'am start -W -n {WEAR_ACTIVITY}')
        match = re.search(r'TotalTime: (\d+)', launch)
        events['cold_start_ms'] = int(match.group(1)) if match else None
        checks.append(check('the watch app starts', events['cold_start_ms'] is not None, f'{events["cold_start_ms"]} ms (am start -W TotalTime)'))
        time.sleep(3)
        uid = uid_of(watch)
        _, entry = scroll_to(watch, wui, lambda x: find_any(x, text='Broadcast') or find_any(x, text='Live broadcast'),
                             tries=8, swipe='input swipe 200 330 200 120 250')
        events['home_texts'] = [n['text'] for n in all_nodes(wui.dump()) if n['text'] and n['package'] == PACKAGE][:20]
        if entry is None:
            raise CouldNotVerify(f'no broadcast entry on the watch home screen: {events["home_texts"]}')
        tap_node(watch, entry)
        time.sleep(2.5)
        screen = wui.dump()
        events['broadcast_texts'] = [n['text'] for n in all_nodes(screen) if n['text'] and n['package'] == PACKAGE]
        blocker = [t for t in events['broadcast_texts'] if 'phone' in t.lower() or 'network' in t.lower()]
        checks.append(check('without an account the screen says how the watch reaches one', bool(blocker), '; '.join(blocker) or 'no account line'))
        checks.append(check('the account lines carry no raw class name', not any(RAW_ERROR.findall(t) for t in blocker), '; '.join(blocker) or 'none'))
        def start_button():
            _, node = scroll_to(watch, wui, lambda x: find_any(x, text='Start broadcast'), tries=6, swipe='input swipe 200 330 200 150 250')
            if node is None:
                raise CouldNotVerify(f'no Start broadcast on the watch: {[n["text"] for n in all_nodes(wui.dump()) if n["text"]]}')
            return node

        def live():
            xml_text = wui.dump()
            return find_any(xml_text, desc='The microphone is open and this watch is broadcasting') is not None
        # P2: a start without Wi-Fi - the scene needs the watch truly off the network. The paired image
        # auto-joins its virtual Wi-Fi some minutes after boot (first seen 2026-11-18, after the pairing's
        # watch-side account setup), so an already-joined network is forgotten here and the branch's
        # precondition is restored; the scene re-joins below and `wifi_entry` drives the restore in finally.
        status = watch.shell('cmd wifi status')
        events['wifi_entry'] = {'enabled': 'Wifi is enabled' in status, 'connected': 'connected to' in status}
        if events['wifi_entry']['connected']:
            forget_wifi(watch)
            events['wifi_forgotten_for_branch'] = True
            wait_until(lambda: 'connected to' not in watch.shell('cmd wifi status'), 10, 1.0)
            status = watch.shell('cmd wifi status')
        events['wifi_before'] = {'enabled': events['wifi_entry']['enabled'], 'connected': 'connected to' in status}
        seen = []

        def no_wifi_line():
            found = [n['text'] for n in all_nodes(wui.dump()) if n['package'] == PACKAGE and 'wi-fi' in n['text'].lower()]
            seen.extend(found)
            return bool(found)
        if not events['wifi_before']['connected']:
            started = time.monotonic()
            tap_node(watch, start_button())
            events['no_wifi_message_ms'] = wait_until(no_wifi_line, 40, 0.5)
            events['no_wifi_message'] = seen[0] if seen else ''
            events['no_wifi_on_air'] = live()
            checks.append(check('a start without Wi-Fi says why nobody can listen', bool(events['no_wifi_message']),
                                f'{events["no_wifi_message"]!r} after {events["no_wifi_message_ms"]} ms'))
            checks.append(check('the no-Wi-Fi message carries no raw class name', not RAW_ERROR.findall(events['no_wifi_message']),
                                events['no_wifi_message'] or 'none'))
        # the watch joins the emulator's virtual Wi-Fi (undone in the finally below)
        watch.shell('svc wifi enable')
        time.sleep(3)
        watch.shell('cmd wifi start-scan')
        time.sleep(4)
        watch.shell('cmd wifi connect-network AndroidWifi open')
        if wait_until(lambda: 'connected to' in watch.shell('cmd wifi status'), 30, 1.0) is None:
            raise CouldNotVerify('the watch emulator did not join its virtual Wi-Fi')
        time.sleep(3)
        started = time.monotonic()
        tap_node(watch, start_button())
        events['on_air_ui_ms'] = wait_until(live, 20, 0.3)
        checks.append(check('the watch goes on air', events['on_air_ui_ms'] is not None, f'{events["on_air_ui_ms"]} ms to the on-air state (a tree read per 0.3 s)'))
        state = holds(watch, uid, pid_of(watch))
        state['wifi_locks'] = wifi_locks(watch, uid)
        events['holds_live'] = state
        checks.append(check('the watch holds a foreground service while on air', bool(state.get('fg_services')), json.dumps(state)))
        sampling = Sampling(watch, run_dir, 'SC-14-watch-live', scaled(60)).start()
        sampling.join()
        _, stop = scroll_to(watch, wui, lambda x: find_any(x, text='Stop'), tries=4, swipe='input swipe 200 150 200 330 250')
        if stop is None:
            raise CouldNotVerify('no Stop on the live watch broadcast')
        tap_node(watch, stop)
        events['release_ms'], events['holds_after_stop'] = releases_after_stop(watch, uid)
        checks.append(check('stop on the watch releases the wake lock, the Wi-Fi lease and the foreground service', events['release_ms'] is not None,
                            f'{events["release_ms"]} ms, {json.dumps(events["holds_after_stop"])}'))
        dl_checks = []
        if adb is not None and exchange is not None:
            try:
                events['data_layer'], dl_checks = watch_data_layer(adb, ui, watch, wui, exchange, run_dir, by_id, uid,
                                                                   foreign_device)
            except Exception as error:  # noqa: BLE001 - the standalone half's verdicts stand; this half is recorded
                detail = str(error) if isinstance(error, CouldNotVerify) else f'{type(error).__name__}: {error}'
                tail = traceback.format_exc().strip().splitlines()[-3:]
                events['data_layer'] = {'error': detail, 'at': tail}
                dl_checks.append(check('the Data Layer half runs', False, f'{detail} at {tail[-1] if tail else "?"}'))
                print(f'  SC-14 data layer could not verify: {detail} at {tail[-1] if tail else "?"}')
        watch.shell(f'am force-stop {PACKAGE}')
    finally:
        entry = events.get('wifi_entry') or {'enabled': True, 'connected': True}
        forgotten_for_branch = events.get('wifi_forgotten_for_branch')
        if not entry['connected'] and not forgotten_for_branch:
            forget_wifi(watch)
        if not entry['enabled']:
            watch.shell('svc wifi disable')
        if not entry['connected'] or not entry['enabled'] or forgotten_for_branch:
            events['wifi_restored'] = watch.shell('cmd wifi status').splitlines()[0:1]
        if not was_installed:
            watch.run('uninstall', PACKAGE, check=False)
            events['uninstalled'] = PACKAGE not in watch.shell('pm list packages')
    dl = events.get('data_layer') or {}
    releases = [t for t in (events.get('release_ms'), dl.get('release_ms')) if t is not None]
    on_air = [t for t in (dl.get('relay_first_chunk_ms'), dl.get('published_ms')) if t is not None]
    judged = {'broadcast_release_ms': releases,
              'error_surface_ms': [events['no_wifi_message_ms']] if events.get('no_wifi_message_ms') is not None else [],
              'broadcast_on_air_ms': on_air}
    path = os.path.join(run_dir, 'SC-14-events.json')
    _write_json(path, {**events, **judged})
    verdicts = [_judge_scene('SC-14 P2 no-Wi-Fi message (B-10)', [by_id['B-10']], run_dir, 'playing', 0,
                             events=path if judged['error_surface_ms'] else None),
                _judge_scene('SC-14 P3 watch release after stop (B-9b)', [by_id['B-9b']], run_dir, 'playing', 0,
                             events=path if judged['broadcast_release_ms'] else None),
                _judge_scene('SC-14 P4 watch on air (sampler)', [by_id[i] for i in ('B-5a', 'B-5b')], run_dir, 'playing', 10,
                             sampler_csv=sampling.csv),
                outcome_verdict('SC-14 P1-P3 watch outcomes', checks, {k: events.get(k) for k in ('cold_start_ms', 'no_wifi_message_ms', 'on_air_ui_ms', 'release_ms')})]
    if adb is not None and exchange is not None:
        verdicts.append(_judge_scene('SC-14 P1 watch publish on air (B-9a)', [by_id['B-9a']], run_dir, 'playing', 0,
                                     events=path if judged['broadcast_on_air_ms'] else None))
        verdicts.append(outcome_verdict('SC-14 Data Layer outcomes', dl_checks, {k: dl.get(k) for k in (
            'paired_ms', 'watch_account_ms', 'on_air_ms', 'release_ms', 'opened_on_phone_ms')}))
    return verdicts


# ---------------------------------------------------------------- the session
def run_phase_c(serial, apk, run_id, repo, control_s=60, command='', only=None, watch_serial=None, wear_apk=None, debug=False):
    global time_scale
    time_scale = 0.3 if debug else 1.0
    adb = Adb(serial, find_adb(repo)).require_device()
    watch = Adb(watch_serial, find_adb(repo)).require_device() if watch_serial else None
    run_dir = os.path.join(repo, 'temp', 'S0025', run_id)
    os.makedirs(run_dir, exist_ok=True)
    by_id = {r['id']: r for r in evaluate_module.load_budgets(os.path.join(repo, 'tools', 'audit', 'budgets.json'))}
    passed = instruments.live_selftest(adb)
    print(f'instrument self-test: {len(passed)} live checks passed')
    environment = _environment(adb, apk, repo, command)
    if watch is not None:
        environment['watch'] = {key: watch.shell(f'getprop {name}').strip() for key, name in
                                (('sdk', 'ro.build.version.sdk'), ('model', 'ro.product.model'), ('fingerprint', 'ro.build.fingerprint'))}
        environment['wear_apk'] = os.path.relpath(wear_apk, repo) if wear_apk else None
    _write_json(os.path.join(run_dir, 'environment.json'), environment)
    verdicts = []
    exchange = ExchangeFixture(run_dir).start()
    broadcaster = None
    try:
        print(f'exchange self-test: {exchange.selftest()} checks')
        broadcaster = foreign.ForeignBroadcaster(foreign.tone_adts(toolcache.exe(repo, 'ffmpeg'), os.path.join(run_dir, 'exchange'), seconds=60)).start()
        broadcaster.attach(exchange)
        print(f'foreign broadcaster self-test: {broadcaster.selftest()} checks')
        ui = latency.Ui(adb, PACKAGE)

        def steps(current):
            current.put_setting('system', 'screen_off_timeout', '2147483647')
            adb.shell('input keyevent KEYCODE_WAKEUP')
            adb.shell('wm dismiss-keyguard')
            adb.shell('svc wifi enable')
            adb.shell('cmd wifi start-scan')
            time.sleep(2)
            adb.shell('cmd wifi connect-network AndroidWifi open')
            if wait_until(lambda: 'connected to' in adb.shell('cmd wifi status'), 30, 1.0) is None:
                raise CouldNotVerify('the phone emulator did not join its virtual Wi-Fi (the audit image no longer auto-joins)')
            adb.shell(f'am force-stop {PACKAGE}')
            time.sleep(2)
            print(f'control run: {control_s} s on {CONTROL_PACKAGE}')
            _sample(adb, run_dir, 'control', CONTROL_PACKAGE, control_s, 'shell')
            adb.shell(f'am start -W -n {ACTIVITY}')
            time.sleep(4)
            uid = uid_of(adb)
            scenes = [('SC-16', lambda: scene_join(adb, ui, exchange, run_dir, by_id, uid)),
                      ('SC-17', lambda: scene_receive(adb, ui, exchange, broadcaster, run_dir, by_id, uid)),
                      ('SC-13', lambda: scene_broadcast(adb, ui, exchange, broadcaster.device_id, run_dir, by_id, uid, repo))]
            if watch is not None:
                scenes.append(('SC-14', lambda: scene_watch(watch, wear_apk, run_dir, by_id, adb, ui, exchange,
                                                            broadcaster.device_id if broadcaster else None)))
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
        if broadcaster is not None:
            broadcaster.stop()
        exchange.stop()
    _write_json(os.path.join(run_dir, 'verdicts.json'), {'verdicts': verdicts, 'rollback': rollback})
    for entry in verdicts:
        print(f'--- {entry["scene"]}')
        for line in entry['rows']:
            print(f'    {line}')
        print(f'    => exit {entry["code"]}: {entry["detail"]}')
    print(rollback)
    codes = [v['code'] for v in verdicts]
    if any(v['scene'] == 'session' and v['code'] == COULD_NOT_VERIFY for v in verdicts):
        return COULD_NOT_VERIFY, f'session or rollback did not verify; run folder temp/S0025/{run_id}'
    if FAIL in codes:
        return FAIL, f'{codes.count(FAIL)} scene check(s) failed or over budget; run folder temp/S0025/{run_id}'
    if COULD_NOT_VERIFY in codes or not codes:
        return COULD_NOT_VERIFY, f'{codes.count(COULD_NOT_VERIFY)} scene check(s) undecided or invalid; run folder temp/S0025/{run_id}'
    return PASS, f'{len(codes)} scene check(s) within budget; run folder temp/S0025/{run_id}'


class _NoSession:
    """The debug pass applies settings directly; nothing is recorded and nothing rolls back."""

    def __init__(self, adb):
        self.adb = adb

    def put_setting(self, namespace, key, value):
        self.adb.shell(f'settings put {namespace} {key} {value}')

"""Loopback exchange-server fixture of phase C (S0025 section 11 item 3): SC-16 exchange join, SC-17 receiver playback,
SC-18 broadcaster publish and the server half of SC-13 and SC-14 run against a disposable server on this host, which the
emulator reaches at 10.0.2.2, so no scene touches the owner's server, a real account or an external network (section 2
item 4).

What it speaks is the client side of contract DEVICE-EXCHANGE as this product's `:exchange-core` writes it - the frame
of section 7.1 (4-byte big-endian length, one UTF-8 JSON object, `schemaVersion` 2), behind TLS with a self-signed
certificate generated per run (the client pins it on first connect):
  enroll (password or pairing code) -> enrolled | refused bad-credentials
  hello (deviceId + deviceToken)    -> welcome  | refused bad-credentials
  keepalive, list -> directory, subscribe (then `changed` pushes), broadcast-start -> broadcast-started,
  broadcast-update, broadcast-end, upload -> upload-accepted then length-prefixed chunks to a zero length,
  pairing-request -> pairing-code, revoke, bye; anything else -> refused unsupported.
It is a measuring stand, not a server: one account, everything in memory, gone with the run. It does not seal, open
or relay to listeners; a sealed record is stored and listed as the client wrote it.

Every frame the fixture handles is an event in <run>/exchange-events.jsonl (host wall clock `at`, the clock the
scene drivers time their taps with). Privacy (section 12): the password, tokens, pairing codes and the connection
string are never written; a deviceId or broadcastId appears only as the first 8 hex of its SHA-256.
"""
import base64
import hashlib
import json
import os
import secrets
import socket
import ssl
import struct
import threading
import time
import urllib.parse

from .streams import tls_pair
from .verdict import CouldNotVerify

HOST = '10.0.2.2'
EXCHANGE_PORT = 8772
SCHEMA_VERSION = 2
MAX_FRAME_BODY = 16_384  # section 7.1, until the stream is authenticated
MAX_FRAME_BODY_AUTHENTICATED = 262_144  # after welcome or enrolled (section 15 item T)
MAX_UPLOAD_CHUNK = 1_048_576
PREFIX = 'FMSEXCH1:'
LOGIN = 'sp-audit-owner'
KEEPALIVE_SECONDS = 10
STREAM_TIMEOUT_S = 45
# `sealed` is offered because a real server offers it and the client publishes nothing without it (LIVE-BROADCAST
# item DP, SERVER_NO_E2E); the fixture only stores the sealed box the client wrote, as a server does - it opens none.
FEATURES = ('relay', 'tunnel', 'sealed')


def short_hash(text):
    """The redaction of section 12: 8 hex of the SHA-256."""
    return hashlib.sha256(str(text).encode('utf-8')).hexdigest()[:8]


def fingerprint_of(cert_path):
    """`SHA256:<base64 of the leaf DER digest, no padding>` - the form the connection string's `fp` field carries."""
    with open(cert_path, encoding='ascii') as source:
        der = ssl.PEM_cert_to_DER_cert(source.read())
    return 'SHA256:' + base64.b64encode(hashlib.sha256(der).digest()).decode('ascii').rstrip('=')


def connection_string(endpoint, fingerprint=None, name=None, login=None):
    """`FMSEXCH1:x=<host:port>&fp=..&n=..&u=..` as ExchangeConnectionStringCodec.encode writes it (URLEncoder form)."""
    fields = [('x', endpoint)] + [(k, v) for k, v in (('fp', fingerprint), ('n', name), ('u', login)) if v is not None]
    return PREFIX + '&'.join(f'{key}=' + urllib.parse.quote_plus(value, safe='*') for key, value in fields)


def _read_exact(stream, count):
    data = bytearray()
    while len(data) < count:
        chunk = stream.recv(count - len(data))
        if not chunk:
            raise EOFError('stream ended')
        data.extend(chunk)
    return bytes(data)


def read_frame(stream, limit, head=None):
    """One frame; `head` is its 4-byte length prefix when the caller already read it (the RELAY sniff in _serve)."""
    length = struct.unpack('>I', head if head is not None else _read_exact(stream, 4))[0]
    if not 0 < length <= limit:
        raise ValueError(f'frame length {length} out of range')
    frame = json.loads(_read_exact(stream, length))
    if not isinstance(frame, dict) or not isinstance(frame.get('type'), str):
        raise ValueError('frame is not an envelope')
    return frame


def write_frame(stream, kind, **members):
    body = json.dumps(dict(schemaVersion=SCHEMA_VERSION, type=kind, **members), separators=(',', ':')).encode('utf-8')
    stream.sendall(struct.pack('>I', len(body)) + body)


def _iso_now(offset_s=0):
    return time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime(time.time() + offset_s))


class ExchangeFixture:
    """One disposable exchange account on host loopback. Use as a context manager; `selftest()` before a scene."""

    def __init__(self, run_dir, port=EXCHANGE_PORT, bind='127.0.0.1', login=LOGIN, name='SP Audit Exchange'):
        self.run_dir = run_dir
        self.root = os.path.join(run_dir, 'exchange')
        self.port = port
        self.bind = bind
        self.login = login
        self.name = name
        self.password = secrets.token_urlsafe(12)  # per run, in memory only
        self._lock = threading.Lock()
        self._tokens = {}  # deviceId -> token
        self._devices = {}  # deviceId -> device record
        self._broadcasts = {}  # broadcastId -> broadcast record
        self._pairing_codes = set()
        self._subscribers = set()
        self.media = None  # a foreign.ForeignBroadcaster once attached: RELAY requests and TUNNEL streams go to it
        self._revision = 1
        self._events = []
        self._listener = None
        self._thread = None
        self._stopping = threading.Event()
        self.fingerprint = None
        self.context = None

    # -- record ---------------------------------------------------------------------------------------------------------

    def event(self, name, **details):
        entry = dict(event=name, at=time.time(), **details)
        with self._lock:
            self._events.append(entry)
            if self._stopping.is_set() and not os.path.isdir(self.run_dir):
                return entry
            with open(os.path.join(self.run_dir, 'exchange-events.jsonl'), 'a', encoding='utf-8') as out:
                out.write(json.dumps(entry) + '\n')
        return entry

    def events(self, since=0.0, name=None):
        with self._lock:
            return [e for e in self._events if e['at'] >= since and (name is None or e['event'] == name)]

    def wait_event(self, name, since, timeout_s, poll_s=0.05):
        """The first `name` event at or after `since`, or None when `timeout_s` passes."""
        deadline = time.time() + timeout_s
        while time.time() < deadline:
            found = self.events(since, name)
            if found:
                return found[0]
            time.sleep(poll_s)
        return None

    # -- what a scene driver reads -------------------------------------------------------------------------------------

    @property
    def endpoint(self):
        return f'{HOST}:{self.port}'

    def connection_string(self, with_login=True):
        """The quick-join text of SC-16; it holds no secret but is still never logged (section 12)."""
        return connection_string(self.endpoint, self.fingerprint, self.name, self.login if with_login else None)

    def broadcasts(self):
        with self._lock:
            return [dict(b) for b in self._broadcasts.values()]

    def add_device(self, record):
        """List another device on the account (the foreign broadcaster of SC-17); it holds no token."""
        record = dict(record)
        record.setdefault('updatedAt', _iso_now())
        with self._lock:
            self._devices[record['deviceId']] = record
        self.event('device-announced', device=short_hash(record['deviceId']))
        self._push(upserts={'devices': [record]})

    def announce(self, record):
        """Put a foreign broadcast into the directory (SC-17: something for the phone to receive) and push it."""
        record = dict(record)
        record.setdefault('updatedAt', _iso_now())
        with self._lock:
            self._broadcasts[record['broadcastId']] = record
        self.event('broadcast-announced', broadcast=short_hash(record['broadcastId']), mode=record.get('mode'))
        self._push(upserts={'broadcasts': [record]})

    # -- life cycle ------------------------------------------------------------------------------------------------------

    def start(self):
        os.makedirs(self.root, exist_ok=True)
        cert, key = tls_pair(self.root, 'exchange', 'sp-audit-exchange')
        self.fingerprint = fingerprint_of(cert)
        self.context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        self.context.minimum_version = ssl.TLSVersion.TLSv1_2
        self.context.load_cert_chain(cert, key)
        listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        # Windows SO_REUSEADDR would share a port already in use; exclusive use makes a taken port fail the bind
        exclusive = getattr(socket, 'SO_EXCLUSIVEADDRUSE', None)
        listener.setsockopt(socket.SOL_SOCKET, exclusive if exclusive is not None else socket.SO_REUSEADDR, 1)
        try:
            listener.bind((self.bind, self.port))
        except OSError as error:
            listener.close()
            raise CouldNotVerify(f'exchange fixture port {self.port} unavailable: {error}') from error
        listener.listen(16)
        listener.settimeout(0.5)
        self.port = listener.getsockname()[1]
        self._listener = listener
        self._thread = threading.Thread(target=self._accept, name='exchange-accept', daemon=True)
        self._thread.start()
        self.event('listening', port=self.port)
        return self

    def stop(self):
        self._stopping.set()
        if self._listener is not None:
            self._listener.close()
        if self._thread is not None:
            self._thread.join(timeout=5)
        self.event('stopped')

    def __enter__(self):
        return self.start()

    def __exit__(self, *exc):
        self.stop()
        return False

    def _accept(self):
        while not self._stopping.is_set():
            try:
                raw, _ = self._listener.accept()
            except socket.timeout:
                continue
            except OSError:
                return
            threading.Thread(target=self._serve, args=(raw,), name='exchange-stream', daemon=True).start()

    # -- one stream ------------------------------------------------------------------------------------------------------

    def _welcome(self, stream, kind='welcome', **extra):
        write_frame(stream, kind, account=self.login, accountKind='member', keepaliveSeconds=KEEPALIVE_SECONDS,
                    features=list(FEATURES), publicEndpoint=self.endpoint, serverVersion='sp-audit-fixture',
                    **extra)

    def _push(self, upserts=None, removals=None):
        with self._lock:
            self._revision += 1
            revision = self._revision
            subscribers = list(self._subscribers)
        for stream in subscribers:
            try:
                write_frame(stream, 'changed', revision=revision, upserts=upserts or {}, removals=removals or {})
            except OSError:
                with self._lock:
                    self._subscribers.discard(stream)

    def _authenticate(self, stream, sid, head):
        frame = read_frame(stream, MAX_FRAME_BODY, head)
        kind = frame['type']
        if kind == 'connect':  # a TUNNEL consumer: no hello, the broadcast id and the inner scheme only
            broadcast_id = frame.get('broadcastId') or ''
            scheme = frame.get('scheme')
            media = self.media
            if media is None or media.transport_of(broadcast_id) != 'TUNNEL' or scheme != 'http':
                self.event('tunnel-refused', session=sid, broadcast=short_hash(broadcast_id), scheme=scheme)
                write_frame(stream, 'refused', reason='unavailable')
                return None
            self.event('tunnel-connect', session=sid, broadcast=short_hash(broadcast_id), scheme=scheme)
            write_frame(stream, 'connected')
            media.tunnel(stream, broadcast_id, scheme)
            return None
        if kind == 'enroll':
            device_id = frame.get('deviceId') or ''
            with self._lock:
                code = frame.get('pairingCode')
                by_code = code is not None and code in self._pairing_codes
                if by_code:
                    self._pairing_codes.discard(code)
            ok = frame.get('login') == self.login and (frame.get('password') == self.password or by_code)
            if not ok or not device_id:
                self.event('enroll-refused', session=sid, reason='bad-credentials')
                write_frame(stream, 'refused', reason='bad-credentials')
                return None
            token = secrets.token_hex(32)
            record = {key: frame[key] for key in ('deviceId', 'deviceName', 'product', 'productVersion', 'platform',
                                                  'roles', 'receiver', 'capabilities', 'e2eKey') if key in frame}
            record.update(presence='online', updatedAt=_iso_now())
            with self._lock:
                self._tokens[device_id] = token
                self._devices[device_id] = record
            self.event('enroll-accepted', session=sid, device=short_hash(device_id), product=frame.get('product'),
                       platform=frame.get('platform'), roles=frame.get('roles'), byPairingCode=by_code)
            self._welcome(stream, 'enrolled', deviceToken=token)
            return device_id
        if kind == 'hello':
            device_id = frame.get('deviceId') or ''
            with self._lock:
                ok = bool(device_id) and self._tokens.get(device_id) == frame.get('deviceToken')
            if not ok:
                self.event('hello-refused', session=sid, device=short_hash(device_id), reason='bad-credentials')
                write_frame(stream, 'refused', reason='bad-credentials')
                return None
            self.event('hello-accepted', session=sid, device=short_hash(device_id))
            self._welcome(stream)
            return device_id
        self.event('refused', session=sid, kind=kind, reason='unsupported')
        write_frame(stream, 'refused', reason='unsupported')
        return None

    def _upload(self, stream, sid, frame):
        broadcast = short_hash(frame.get('broadcastId', ''))
        write_frame(stream, 'upload-accepted')
        self.event('upload-accepted', session=sid, broadcast=broadcast, contentType=frame.get('contentType'))
        chunks = total = 0
        while True:
            length = struct.unpack('>I', _read_exact(stream, 4))[0]
            if length == 0:
                self.event('upload-end', session=sid, broadcast=broadcast, chunks=chunks, bytes=total, clean=True)
                return
            if length > MAX_UPLOAD_CHUNK:
                raise ValueError(f'upload chunk of {length} bytes')
            _read_exact(stream, length)
            chunks += 1
            total += length
            if chunks == 1:
                self.event('upload-first-chunk', session=sid, broadcast=broadcast, bytes=length)
            elif chunks % 500 == 0:
                self.event('upload-chunks', session=sid, broadcast=broadcast, chunks=chunks, bytes=total)

    def _relay(self, stream, sid):
        from .foreign import read_http_head
        head = 'GET ' + read_http_head(lambda: stream.recv(1))
        parts = head.split('\r\n', 1)[0].split(' ')
        path = parts[1] if len(parts) >= 2 else '/'
        self.event('relay-request', session=sid)
        if self.media is None:
            stream.sendall(b'HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n')
            return
        self.media.respond(path, stream.sendall, 'RELAY')

    def _serve(self, raw):
        sid = secrets.token_hex(4)
        stream = None
        device_id = None
        try:
            stream = self.context.wrap_socket(raw, server_side=True)
            stream.settimeout(STREAM_TIMEOUT_S)
            self.event('stream-opened', session=sid)
            head = _read_exact(stream, 4)
            if head == b'GET ':  # a RELAY consumer speaks HTTP on the same pinned port (SealedRelayProxy)
                self._relay(stream, sid)
                return
            device_id = self._authenticate(stream, sid, head)
            if device_id is None:
                return
            while not self._stopping.is_set():
                frame = read_frame(stream, MAX_FRAME_BODY_AUTHENTICATED)
                kind = frame['type']
                self.event('command', session=sid, kind=kind)
                if kind == 'bye':
                    return
                if kind == 'keepalive':
                    write_frame(stream, 'keepalive')
                elif kind == 'list':
                    with self._lock:
                        snapshot = dict(revision=self._revision, devices=list(self._devices.values()), resources=[],
                                        broadcasts=list(self._broadcasts.values()))
                    write_frame(stream, 'directory', **snapshot)
                elif kind == 'subscribe':
                    with self._lock:
                        self._subscribers.add(stream)
                elif kind == 'broadcast-start':
                    record = dict(frame.get('broadcast') or {})
                    broadcast_id = record.get('broadcastId')
                    if not broadcast_id:
                        write_frame(stream, 'refused', reason='unsupported')
                        continue
                    record.setdefault('deviceId', device_id)
                    record.setdefault('startedAt', _iso_now())
                    record['updatedAt'] = _iso_now()
                    with self._lock:
                        self._broadcasts[broadcast_id] = record
                    self.event('broadcast-started', session=sid, broadcast=short_hash(broadcast_id),
                               mode=record.get('mode'), maxListeners=frame.get('maxListeners'))
                    write_frame(stream, 'broadcast-started', broadcastId=broadcast_id)
                    self._push(upserts={'broadcasts': [record]})
                elif kind == 'broadcast-update':
                    self.event('broadcast-updated', session=sid, maxListeners=frame.get('maxListeners'),
                               hasDescriptor='broadcast' in frame)
                elif kind == 'broadcast-end':
                    broadcast_id = frame.get('broadcastId')
                    with self._lock:
                        ended = [b for b in self._broadcasts
                                 if b == broadcast_id or (broadcast_id is None
                                                          and self._broadcasts[b].get('deviceId') == device_id)]
                        for b in ended:
                            del self._broadcasts[b]
                    self.event('broadcast-ended', session=sid, broadcasts=[short_hash(b) for b in ended])
                    if ended:
                        self._push(removals={'broadcastIds': ended})
                elif kind == 'upload':
                    self._upload(stream, sid, frame)
                    return
                elif kind == 'pairing-request':
                    code = ''.join(secrets.choice('23456789ABCDEFGHJKLMNPQRSTUVWXYZ') for _ in range(8))
                    with self._lock:
                        self._pairing_codes.add(code)
                    self.event('pairing-code-issued', session=sid)
                    # DeviceExchangePairingClient reads exactly these fields: `code` and an ISO instant
                    # `expiresAt` (WearExchangeHandoverValidation.isExpired parses it with Instant.parse).
                    # The self-opinioned `pairingCode`/`expiresInSeconds` shape was never read by the app
                    # (seen 2026-11-18: the hand-over failed with "Pairing answer has no code").
                    write_frame(stream, 'pairing-code', code=code, expiresAt=_iso_now(300))
                elif kind == 'revoke':
                    target = frame.get('deviceId') or device_id
                    with self._lock:
                        self._tokens.pop(target, None)
                        self._devices.pop(target, None)
                    self.event('revoked', session=sid, device=short_hash(target))
                    self._push(removals={'deviceIds': [target]})
                    return
                else:
                    write_frame(stream, 'refused', reason='unsupported')
        except (EOFError, ConnectionError, ssl.SSLError, socket.timeout, OSError) as failure:
            self.event('stream-ended', session=sid, reason=type(failure).__name__)
        except (ValueError, KeyError, struct.error) as failure:
            self.event('protocol-error', session=sid, reason=f'{type(failure).__name__}: {failure}')
        finally:
            with self._lock:
                self._subscribers.discard(stream)
            try:
                (stream or raw).close()
            except OSError:
                pass
            self.event('closed', session=sid)

    # -- self-test -------------------------------------------------------------------------------------------------------

    def selftest(self):
        """Section 7 item 6: a host client walks the round trip a scene relies on and reads back known values.
        Returns the number of checks; any wrong answer raises CouldNotVerify before a scene trusts the fixture."""
        checks = 0
        client = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        client.check_hostname = False
        client.verify_mode = ssl.CERT_NONE  # the app pins the fingerprint; here the fingerprint is compared below

        def opened():
            raw = socket.create_connection(('127.0.0.1', self.port), timeout=5)
            return client.wrap_socket(raw)

        def expect(condition, what):
            nonlocal checks
            if not condition:
                raise CouldNotVerify(f'exchange fixture self-test: {what}')
            checks += 1

        device_id = base64.urlsafe_b64encode(secrets.token_bytes(16)).decode('ascii').rstrip('=')
        enroll = dict(login=self.login, deviceId=device_id, deviceName='sp-audit-selftest', product='sp-audit-selftest',
                      productVersion='0', platform='host', roles=['broadcaster', 'receiver'])
        with opened() as stream:
            presented = 'SHA256:' + base64.b64encode(
                hashlib.sha256(stream.getpeercert(binary_form=True)).digest()).decode('ascii').rstrip('=')
            expect(presented == self.fingerprint, 'presented leaf differs from the connection-string fingerprint')
            write_frame(stream, 'enroll', password='wrong', **enroll)
            expect(read_frame(stream, MAX_FRAME_BODY).get('reason') == 'bad-credentials', 'a wrong password enrolled')
        with opened() as stream:
            write_frame(stream, 'enroll', password=self.password, **enroll)
            answer = read_frame(stream, MAX_FRAME_BODY)
            expect(answer['type'] == 'enrolled' and len(answer.get('deviceToken', '')) == 64, 'enroll not answered')
            token = answer['deviceToken']
            write_frame(stream, 'bye')
        with opened() as stream:
            write_frame(stream, 'hello', deviceId=device_id, deviceToken=token)
            expect(read_frame(stream, MAX_FRAME_BODY)['type'] == 'welcome', 'hello not welcomed')
            write_frame(stream, 'list')
            directory = read_frame(stream, MAX_FRAME_BODY_AUTHENTICATED)
            expect(directory['type'] == 'directory'
                   and any(d['deviceId'] == device_id for d in directory['devices']), 'directory misses the device')
            broadcast_id = secrets.token_hex(8)
            write_frame(stream, 'broadcast-start', maxListeners=4,
                        broadcast=dict(broadcastId=broadcast_id, mode='AUDIO_ONLY', title='selftest', descriptor={}))
            expect(read_frame(stream, MAX_FRAME_BODY_AUTHENTICATED).get('broadcastId') == broadcast_id,
                   'broadcast-start not answered')
            write_frame(stream, 'broadcast-end', broadcastId=broadcast_id)
            write_frame(stream, 'bye')
        with opened() as stream:
            write_frame(stream, 'hello', deviceId=device_id, deviceToken=token)
            read_frame(stream, MAX_FRAME_BODY)
            write_frame(stream, 'upload', broadcastId=broadcast_id, contentType='audio/aac')
            expect(read_frame(stream, MAX_FRAME_BODY_AUTHENTICATED)['type'] == 'upload-accepted', 'upload refused')
            for size in (7, 11, 13):
                stream.sendall(struct.pack('>I', size) + bytes(size))
            stream.sendall(struct.pack('>I', 0))
            stream.recv(1)  # the fixture closes after the clean end
        ended = self.wait_event('upload-end', 0.0, 5)
        expect(ended is not None and ended['chunks'] == 3 and ended['bytes'] == 31, 'upload not counted as 3/31')
        expect(not self.broadcasts(), 'broadcast-end left the broadcast listed')
        with opened() as stream:
            write_frame(stream, 'hello', deviceId=device_id, deviceToken=token)
            read_frame(stream, MAX_FRAME_BODY)
            write_frame(stream, 'revoke', deviceId=device_id)
            stream.recv(1)
        with opened() as stream:
            write_frame(stream, 'hello', deviceId=device_id, deviceToken=token)
            expect(read_frame(stream, MAX_FRAME_BODY).get('reason') == 'bad-credentials', 'a revoked token was welcomed')
        with open(os.path.join(self.run_dir, 'exchange-events.jsonl'), encoding='utf-8') as source:
            log = source.read()
        expect(self.password not in log and token not in log and device_id not in log, 'a secret reached the event log')
        self.event('selftest', checks=checks)
        return checks

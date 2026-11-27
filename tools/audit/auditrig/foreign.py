"""Foreign broadcaster of phase C (S0025 section 4 SC-17 "receiver playback"): something for the phone to receive over
LAN, RELAY and TUNNEL without a second phone, a real account or an external network (section 2 item 4).

It plays the part of another device on the exchange account: its device record and three AUDIO_ONLY broadcasts are
announced into the loopback exchange fixture (exchange.py), one broadcast per transport, so a scene picks the
transport by the title it taps:
  SP Audit Foreign LAN     HTTP   http://10.0.2.2:8773/b/<id>/live.aac         (the LAN endpoint, served here)
  SP Audit Foreign RELAY   RELAY  https://10.0.2.2:8772/v2/b/<id>/stream       (the exchange port, pinned; sealed)
  SP Audit Foreign TUNNEL  TUNNEL fmsx://10.0.2.2:8772/b/<id>/http, inner the LAN url (connect, then TLS, then HTTP)
Every one serves the same live ADTS AAC loop, paced at real time with at most `ahead_s` seconds in hand, the shape a
phone broadcaster's own server sends (`audio/aac`, BroadcastEndpointsBuilder.AUDIO_CONTENT_TYPE).

The two routes through the server are sealed, because a receiver plays nothing in clear through the server (contract
DEVICE-EXCHANGE 27 item DP, carried by S0032): the RELAY endpoint carries `seal {v: 1, key}` and its body is the sealed
record stream of item DL (a key ring, then media records, sealed under an epoch key the ring hands to the relay group
key); the TUNNEL endpoint carries `seal {v: 1, pin}` and, once `connected`, the broadcaster answers as the TLS server on
its own per-run leaf, whose pin the seal names (item DM). The keys ride the outward descriptor, the form of a descriptor
handed by hand (item DK): the stand holds no device key to seal a box to. `sealed.py` holds the cipher and the framing.

Events go to the exchange fixture's log (`media-request`, `media-first-byte`, `media-end`, `tunnel-connect`,
`tunnel-refused`, `tunnel-tls-open`, `tunnel-tls-failed`), host wall clock, ids as 8 hex of their SHA-256 (section 12).
"""
import http.server
import os
import secrets
import socketserver
import ssl
import struct
import subprocess
import threading
import time

from . import sealed
from .streams import tls_pair
from .verdict import CouldNotVerify

HOST = '10.0.2.2'
LAN_PORT = 8773
AUDIO_CONTENT_TYPE = 'audio/aac'
SAMPLE_RATES = (96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
SAMPLES_PER_FRAME = 1024
TITLES = {'HTTP': 'SP Audit Foreign LAN', 'RELAY': 'SP Audit Foreign RELAY', 'TUNNEL': 'SP Audit Foreign TUNNEL'}
DEVICE_NAME = 'SP Audit Foreign Phone'


def adts_frames(data):
    """Offsets and lengths of the ADTS frames of `data`, plus the sample rate of the first; ValueError when it is not
    an unbroken ADTS stream."""
    frames, offset, rate = [], 0, None
    while offset < len(data):
        header = data[offset:offset + 7]
        if len(header) < 7 or header[0] != 0xFF or header[1] & 0xF6 != 0xF0:
            raise ValueError(f'no ADTS sync word at byte {offset}')
        index = (header[2] >> 2) & 0x0F
        if index >= len(SAMPLE_RATES):
            raise ValueError(f'ADTS sampling index {index} at byte {offset}')
        length = ((header[3] & 0x03) << 11) | (header[4] << 3) | (header[5] >> 5)
        if length < 7 or offset + length > len(data):
            raise ValueError(f'ADTS frame length {length} at byte {offset}')
        rate = rate or SAMPLE_RATES[index]
        frames.append((offset, length))
        offset += length
    if not frames:
        raise ValueError('no ADTS frame')
    return frames, rate


def synthetic_adts(seconds, sample_rate=44100, payload=64):
    """Header-valid AAC-LC mono frames with a zero payload: the known-value subject of the fixture's own tests."""
    index = SAMPLE_RATES.index(sample_rate)
    length = 7 + payload
    header = bytes([0xFF, 0xF1, (1 << 6) | (index << 2), (1 << 6) | (length >> 11), (length >> 3) & 0xFF,
                    ((length & 0x07) << 5) | 0x1F, 0xFC])
    count = max(1, round(seconds * sample_rate / SAMPLES_PER_FRAME))
    return (header + bytes(payload)) * count


def tone_adts(ffmpeg, folder, seconds=30, frequency=330):
    """A sine loop encoded by the tool cache's ffmpeg (decision 14.8.2) into `<folder>/foreign-tone.aac`."""
    target = os.path.join(folder, 'foreign-tone.aac')
    if not os.path.isfile(target):
        os.makedirs(folder, exist_ok=True)
        done = subprocess.run([ffmpeg, '-hide_banner', '-loglevel', 'error', '-y', '-f', 'lavfi', '-i',
                               f'sine=frequency={frequency}:duration={seconds}:sample_rate=44100', '-ac', '1',
                               '-c:a', 'aac', '-b:a', '64k', '-f', 'adts', target],
                              capture_output=True, timeout=120, stdin=subprocess.DEVNULL)
        if done.returncode != 0 or not os.path.isfile(target):
            raise CouldNotVerify(f'the foreign tone was not encoded: {done.stderr.decode(errors="replace")[:200]}')
    with open(target, 'rb') as source:
        return source.read()


def _short(text):
    from .exchange import short_hash
    return short_hash(text)


def read_http_head(read_byte, limit=16_384):
    """The request head up to the blank line, read one byte at a time from `read_byte()` (None or b'' at the end)."""
    head = bytearray()
    while not head.endswith(b'\r\n\r\n'):
        byte = read_byte()
        if not byte:
            raise EOFError('request head ended early')
        head.extend(byte)
        if len(head) > limit:
            raise ValueError('request head too large')
    return head.decode('iso-8859-1')


class _LanHandler(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    server_version = 'SpAuditForeign/1'

    def log_message(self, *args):
        pass

    def do_GET(self):
        self.close_connection = True  # one live response per connection, as the response head says
        self.server.broadcaster.respond(self.path, self.wfile.write, 'HTTP')


class _LanServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = False


class ForeignBroadcaster:
    """Another device's three live broadcasts. `start()` serves the LAN port; `attach(exchange)` announces the device
    and the broadcasts and lets the exchange fixture hand RELAY requests and TUNNEL streams here."""

    def __init__(self, audio, port=LAN_PORT, ahead_s=2.0, bind='127.0.0.1'):
        self.audio = audio
        self.frames, self.sample_rate = adts_frames(audio)
        self.frame_s = SAMPLES_PER_FRAME / self.sample_rate
        self.port = port
        self.bind = bind
        self.ahead_s = ahead_s
        self.device_id = 'sp-audit-foreign-' + secrets.token_hex(8)
        self.ids = {transport: secrets.token_hex(8) for transport in TITLES}
        # per run, in memory only: the relay group key and epoch key (item DL), the tunnel's leaf (item DM)
        self.relay_key = secrets.token_bytes(sealed.KEY_LENGTH)
        self.epoch_key = secrets.token_bytes(sealed.KEY_LENGTH)
        self.epoch = 1
        self.tunnel_pin = None
        self._tunnel_context = None
        self.stopping = threading.Event()
        self.exchange = None
        self._server = None
        self._events = []

    # -- record ----------------------------------------------------------------------------------------------------------

    def event(self, name, **details):
        if self.exchange is not None:
            return self.exchange.event(name, **details)
        entry = dict(event=name, at=time.time(), **details)
        self._events.append(entry)
        return entry

    def transport_of(self, broadcast_id):
        return next((t for t, i in self.ids.items() if i == broadcast_id), None)

    # -- life cycle ------------------------------------------------------------------------------------------------------

    def start(self):
        try:
            server = _LanServer((self.bind, self.port), _LanHandler)
        except OSError as error:
            raise CouldNotVerify(f'foreign broadcaster port {self.port} unavailable: {error}') from error
        server.broadcaster = self
        self.port = server.server_address[1]
        self._server = server
        threading.Thread(target=server.serve_forever, name='foreign-lan', daemon=True).start()
        return self

    def stop(self):
        self.stopping.set()
        if self._server is not None:
            self._server.shutdown()
            self._server.server_close()

    def __enter__(self):
        return self.start()

    def __exit__(self, *exc):
        self.stop()
        return False

    # -- what the directory carries --------------------------------------------------------------------------------------

    def lan_url(self, transport='HTTP'):
        return f'http://{HOST}:{self.port}/b/{self.ids[transport]}/live.aac'

    def endpoint(self, transport):
        if transport == 'HTTP':
            return dict(url=self.lan_url(), transport='HTTP', mode='AUDIO_ONLY', audioCodec='aac',
                        sampleRate=self.sample_rate, channels=1, isLive=True, targetLatencyMs=1000)
        public, pin = self.exchange.endpoint, self.exchange.fingerprint
        if transport == 'RELAY':
            return dict(url=f'https://{public}/v2/b/{self.ids[transport]}/stream', transport='RELAY', mode='AUDIO_ONLY',
                        isLive=True, targetLatencyMs=2000, certFingerprint=pin,
                        seal=dict(v=1, key=sealed.b64url(self.relay_key)))
        return dict(url=f'fmsx://{public}/b/{self.ids[transport]}/http', transport='TUNNEL', mode='AUDIO_ONLY',
                    isLive=True, targetLatencyMs=2000, inner=self.lan_url(transport), certFingerprint=pin,
                    seal=dict(v=1, pin=self.tunnel_pin))

    def record(self, transport):
        """A directory broadcast record as DeviceExchangeRecordCodec.decodeBroadcast reads it."""
        endpoint = self.endpoint(transport)
        descriptor = dict(schemaVersion=1, url=endpoint['url'], title=TITLES[transport], mode='AUDIO_ONLY',
                          sourceId=f'sp-audit-foreign-{transport.lower()}', endpoints=[endpoint], isLive=True,
                          targetLatencyMs=endpoint['targetLatencyMs'])
        now = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
        return dict(broadcastId=self.ids[transport], deviceId=self.device_id, title=TITLES[transport], mode='AUDIO_ONLY',
                    startedAt=now, updatedAt=now, descriptor=descriptor)

    def attach(self, exchange):
        self.exchange = exchange
        exchange.media = self
        # the broadcast's own TLS leaf for the tunnel, apart from the exchange's: the seal names its pin
        cert, key = tls_pair(exchange.root, 'foreign-tunnel', 'sp-audit-foreign-tunnel')
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)
        self._tunnel_context = context
        from .exchange import fingerprint_of
        self.tunnel_pin = fingerprint_of(cert)
        exchange.add_device(dict(deviceId=self.device_id, deviceName=DEVICE_NAME, product='streamsplayer-android',
                                 productVersion='sp-audit', platform='android', roles=['broadcaster'],
                                 presence='online'))
        for transport in TITLES:
            exchange.announce(self.record(transport))
        return self

    # -- media -----------------------------------------------------------------------------------------------------------

    def _id_from_path(self, path, via):
        parts = path.split('?', 1)[0].strip('/').split('/')
        if via == 'RELAY':  # v2/b/<id>/stream
            return parts[2] if len(parts) == 4 and parts[:2] == ['v2', 'b'] and parts[3] == 'stream' else None
        return parts[1] if len(parts) == 3 and parts[0] == 'b' and parts[2] == 'live.aac' else None

    def respond(self, path, write, via):
        """Answer one HTTP GET for `path` that arrived over `via` (HTTP, RELAY or TUNNEL) by writing to `write`."""
        broadcast_id = self._id_from_path(path, via)
        transport = self.transport_of(broadcast_id) if broadcast_id is not None else None
        # the LAN port serves the LAN and the TUNNEL broadcast (a tunnel's `inner` is its LAN url); the relay its own
        known = transport is not None and (transport == 'RELAY') == (via == 'RELAY')
        self.event('media-request', via=via, broadcast=_short(broadcast_id or '-'), known=known, sealed=via != 'HTTP')
        try:
            if not known:
                write(b'HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n')
                return 0
            if via == 'RELAY':  # the sealed record stream of item DL, one record per HTTP chunk
                write(f'HTTP/1.1 200 OK\r\nContent-Type: {sealed.CONTENT_TYPE}\r\nCache-Control: no-cache\r\n'
                      'Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n'.encode('ascii'))
            else:
                write(f'HTTP/1.1 200 OK\r\nContent-Type: {AUDIO_CONTENT_TYPE}\r\nCache-Control: no-cache\r\n'
                      'Connection: close\r\n\r\n'.encode('ascii'))
            return self.stream(write, via, broadcast_id)
        except (ConnectionError, OSError):
            return 0

    def sealed_records(self, broadcast_id):
        """The records a relay listener reads, as a function of the next media frame: the key ring and the header-flag
        media record first, the joinable-flag media records after (flag 2, then 1: ADTS has no header, every frame joins)."""
        sent_ring = False

        def records(frame):
            nonlocal sent_ring
            flag = sealed.FLAG_JOINABLE
            out = b''
            if not sent_ring:
                sent_ring, flag = True, sealed.FLAG_HEADER
                out = sealed.encode_key_ring(broadcast_id, self.epoch, AUDIO_CONTENT_TYPE, self.epoch_key,
                                             [self.relay_key], secrets.token_bytes)
            return out + sealed.encode_media(broadcast_id, self.epoch, self.epoch_key, flag, frame, secrets.token_bytes)
        return records

    def stream(self, write, via, broadcast_id, max_seconds=None):
        """Write whole ADTS frames, looping, no more than `ahead_s` ahead of real time; returns the bytes sent. On the
        RELAY every frame is sealed into a record and each write is one HTTP chunk; the count is of clear bytes."""
        sent = count = 0
        started = time.monotonic()
        tag = _short(broadcast_id)
        wrap = self.sealed_records(broadcast_id) if via == 'RELAY' else None
        try:
            while not self.stopping.is_set():
                offset, length = self.frames[count % len(self.frames)]
                frame = self.audio[offset:offset + length]
                write(sealed.http_chunk(wrap(frame)) if wrap else frame)
                if count == 0:
                    self.event('media-first-byte', via=via, broadcast=tag)
                count += 1
                sent += length
                played = count * self.frame_s
                if max_seconds is not None and played >= max_seconds:
                    break
                ahead = played - (time.monotonic() - started)
                if ahead > self.ahead_s:
                    time.sleep(ahead - self.ahead_s)
            if wrap:
                write(b'0\r\n\r\n')  # the zero chunk: the broadcast ended
        except (ConnectionError, OSError):
            pass
        self.event('media-end', via=via, broadcast=tag, frames=count, bytes=sent)
        return sent

    def tunnel(self, stream, broadcast_id, scheme):
        """A TUNNEL `connect` the exchange fixture accepted: the listener starts TLS on the stream (item DM), pinned to
        this broadcast's leaf, and its HTTP request arrives inside that session."""
        tag = _short(broadcast_id)
        inner = sealed.BioTls(self._tunnel_context, stream, server_side=True)
        try:
            inner.handshake()
        except (ssl.SSLError, OSError, EOFError) as error:
            self.event('tunnel-tls-failed', broadcast=tag, error=type(error).__name__)
            return 0
        self.event('tunnel-tls-open', broadcast=tag)
        try:
            head = read_http_head(lambda: inner.recv(1))
            request_line = head.split('\r\n', 1)[0].split(' ')
            path = request_line[1] if len(request_line) >= 2 else '/'
            # the forwarder rewrote host and port of `inner`; the path is the broadcast's own (item J)
            expected = self._id_from_path(path, 'TUNNEL')
            if expected != broadcast_id:
                path = '/-/mismatch'
            return self.respond(path, inner.sendall, 'TUNNEL')
        finally:
            inner.close()

    # -- self-test -------------------------------------------------------------------------------------------------------

    def selftest(self):
        """Known-value readings over every transport before a scene trusts the stand (section 7 item 6)."""
        import socket
        from .exchange import MAX_FRAME_BODY, read_frame, write_frame
        checks = 0

        def expect(condition, what):
            nonlocal checks
            if not condition:
                raise CouldNotVerify(f'foreign broadcaster self-test: {what}')
            checks += 1

        def body_frames(sock_read, want_bytes):
            data = bytearray()
            while b'\r\n\r\n' not in data:
                chunk = sock_read(4096)
                if not chunk:
                    break
                data.extend(chunk)
            head, _, rest = bytes(data).partition(b'\r\n\r\n')
            body = bytearray(rest)
            while len(body) < want_bytes:
                chunk = sock_read(4096)
                if not chunk:
                    break
                body.extend(chunk)
            return head.decode('iso-8859-1'), bytes(body)

        first = self.frames[0][1] + self.frames[1 % len(self.frames)][1]
        with socket.create_connection(('127.0.0.1', self.port), timeout=5) as lan:
            lan.sendall(f'GET /b/{self.ids["HTTP"]}/live.aac HTTP/1.1\r\nHost: x\r\n\r\n'.encode())
            head, body = body_frames(lan.recv, first)
        expect(head.startswith('HTTP/1.1 200') and AUDIO_CONTENT_TYPE in head, f'LAN answered {head[:40]!r}')
        expect(body[:first] == self.audio[:first], 'LAN body is not the loop from its first frame')
        with socket.create_connection(('127.0.0.1', self.port), timeout=5) as lan:
            lan.sendall(b'GET /b/0000/live.aac HTTP/1.1\r\nHost: x\r\n\r\n')
            head, _ = body_frames(lan.recv, 0)
        expect(head.startswith('HTTP/1.1 404'), 'an unknown LAN broadcast was served')
        if self.exchange is None:
            return checks
        client = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        client.check_hostname = False
        client.verify_mode = ssl.CERT_NONE  # the exchange self-test already compared the presented fingerprint

        def opened():
            return client.wrap_socket(socket.create_connection(('127.0.0.1', self.exchange.port), timeout=5))

        # RELAY: the sealed record stream of item DL - a key ring the relay group key opens, media under its epoch key
        relay_id = self.ids['RELAY']
        with opened() as relay:
            relay.sendall(f'GET /v2/b/{relay_id}/stream HTTP/1.1\r\nHost: x\r\n\r\n'.encode())
            raw = bytearray()
            head, rest = b'', b''
            while self._records_in(rest) < 3:  # the key ring and two media records
                chunk = relay.recv(4096)
                if not chunk:
                    break
                raw.extend(chunk)
                head, _, rest = bytes(raw).partition(b'\r\n\r\n')
        head_text = head.decode('iso-8859-1')
        expect(head_text.startswith('HTTP/1.1 200') and sealed.CONTENT_TYPE in head_text
               and 'transfer-encoding: chunked' in head_text.lower(), f'RELAY answered {head_text[:60]!r}')
        records = sealed.split_records(sealed.dechunk(rest))
        expect(len(records) >= 3 and records[0][0] == sealed.TYPE_KEY_RING, 'the RELAY body does not open with a key ring')
        ring = sealed.open_key_ring(relay_id, records[0][1], self.relay_key)
        expect(ring is not None and ring[1] == AUDIO_CONTENT_TYPE and ring[2] == self.epoch_key,
               'the RELAY key ring does not open with the relay group key')
        expect(sealed.open_key_ring(relay_id, records[0][1], secrets.token_bytes(sealed.KEY_LENGTH)) is None,
               'the RELAY key ring opened with another key')
        keys = {ring[0]: ring[2]}
        clear = (sealed.open_media(relay_id, records[1][1], sealed.FLAG_HEADER, keys) or b'') + \
            (sealed.open_media(relay_id, records[2][1], sealed.FLAG_JOINABLE, keys) or b'')
        expect(clear == b''.join(self.audio[o:o + n] for o, n in (self.frames[0], self.frames[1 % len(self.frames)])),
               'the RELAY media records are not the loop from its first frame')
        expect(self.audio[:self.frames[0][1]] not in bytes(raw), 'the RELAY body carries clear audio')
        # TUNNEL: connect, then TLS on the broadcast's own leaf (item DM) whose pin the seal names, then HTTP inside
        inner_client = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        inner_client.check_hostname = False
        inner_client.verify_mode = ssl.CERT_NONE  # the leaf is compared with the seal's pin below, as the listener does
        with opened() as tunnel:
            write_frame(tunnel, 'connect', broadcastId=self.ids['TUNNEL'], scheme='http')
            expect(read_frame(tunnel, MAX_FRAME_BODY)['type'] == 'connected', 'TUNNEL connect not answered')
            inner = sealed.BioTls(inner_client, tunnel, server_side=False)
            inner.handshake()
            presented = sealed.pin_of_der(inner.peer_leaf_der())
            expect(presented == self.tunnel_pin and presented != self.exchange.fingerprint,
                   'the TUNNEL leaf is not the one the seal pins')
            inner.sendall(f'GET /b/{self.ids["TUNNEL"]}/live.aac HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n'.encode())
            head, body = body_frames(inner.recv, first)
        expect(head.startswith('HTTP/1.1 200') and body[:first] == self.audio[:first], 'TUNNEL did not serve the loop')
        with opened() as tunnel:
            write_frame(tunnel, 'connect', broadcastId='0000', scheme='http')
            expect(read_frame(tunnel, MAX_FRAME_BODY).get('reason') == 'unavailable', 'an unknown tunnel connected')
        listed = {b['broadcastId']: b for b in self.exchange.broadcasts()}
        expect(set(self.ids.values()) <= set(listed), 'the directory misses a foreign broadcast')
        seals = {}
        for transport in TITLES:
            for endpoint in listed[self.ids[transport]]['descriptor']['endpoints']:
                seals[endpoint['transport']] = endpoint.get('seal')
        expect(seals['HTTP'] is None and seals['RELAY'] == dict(v=1, key=sealed.b64url(self.relay_key))
               and seals['TUNNEL'] == dict(v=1, pin=self.tunnel_pin),
               'the directory seals are not item DP: direct without, RELAY with a key, TUNNEL with a pin')
        return checks

    @staticmethod
    def _records_in(chunked):
        """How many whole records the chunked bytes read so far hold (0 while the first is cut short)."""
        try:
            return len(sealed.split_records(sealed.dechunk(chunked)))
        except ValueError:
            return 0

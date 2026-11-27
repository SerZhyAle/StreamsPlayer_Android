"""The sealed half of the foreign broadcaster (S0163): what a producer of contract DEVICE-EXCHANGE 27 writes on a `RELAY`
and a `TUNNEL`, so the receiving scenes of phase C walk the same routes a real broadcast takes (item DP: nothing is
played in clear through the server).

Everything here is the Python standard library, because the rig installs nothing:

- AES-GCM (the AEAD of every relay record, item DL) written out here, since `hashlib` and `ssl` expose none. It is a
  measuring stand's tool for a few hundred bytes a second, not a general cipher - and it is checked against the NIST
  GCM test cases, a .NET `AesGcm` reading and the catalog's own relay vectors (tests/test_sealed.py).
- the record layer of a sealed relay body: `len` (4 bytes big-endian, counting the type byte), `type`, body; a key ring
  (`0x4B`) carries the epoch key sealed under each group key, a media record (`0x4D`) carries media sealed under the
  epoch key (`E2eRelayRecords`).
- the chunked HTTP framing the relay answers with, and a TLS session run over any byte stream through memory BIOs - the
  inner TLS of a sealed tunnel (item DM), where the producer is the TLS server on the broadcast's own leaf.
"""
import base64
import hashlib
import hmac
import ssl
import struct

TAG_LENGTH = 16
NONCE_LENGTH = 12
KEY_LENGTH = 32  # a group key and an epoch key
KEY_ID_LENGTH = 8
TYPE_KEY_RING = 0x4B
TYPE_MEDIA = 0x4D
CONTENT_TYPE = 'application/x-fmsx-sealed'
FLAG_PLAIN, FLAG_JOINABLE, FLAG_HEADER = 0, 1, 2
MAX_RECORD_LENGTH = 1_048_576
MAX_RING_ENTRIES = 64
_KEY_ID_LABEL = b'fmsx-relay-v1 key-id'


# -- base64url without padding (E2eBytes.b64url) ---------------------------------------------------------------------------

def b64url(data):
    return base64.urlsafe_b64encode(data).decode('ascii').rstrip('=')


def from_b64url(text):
    if any(c in text for c in '=+/'):
        raise ValueError('not base64url without padding')
    return base64.urlsafe_b64decode(text + '=' * (-len(text) % 4))


# -- AES ---------------------------------------------------------------------------------------------------------------------

def _tables():
    sbox = [0] * 256
    p = q = 1
    while True:
        p = (p ^ ((p << 1) & 0xFF) ^ (0x1B if p & 0x80 else 0)) & 0xFF  # p * 3 in GF(2^8)
        q ^= (q << 1) & 0xFF
        q ^= (q << 2) & 0xFF
        q ^= (q << 4) & 0xFF
        if q & 0x80:
            q ^= 0x09  # q / 3
        rot = lambda value, n: ((value << n) | (value >> (8 - n))) & 0xFF
        sbox[p] = q ^ rot(q, 1) ^ rot(q, 2) ^ rot(q, 3) ^ rot(q, 4) ^ 0x63
        if p == 1:
            break
    sbox[0] = 0x63
    mul2 = [((v << 1) ^ (0x11B if v & 0x80 else 0)) & 0xFF for v in range(256)]
    mul3 = [mul2[v] ^ v for v in range(256)]
    return sbox, mul2, mul3


_SBOX, _MUL2, _MUL3 = _tables()
# state index i = row + 4 * column; ShiftRows moves row r left by r columns
_SHIFT = [(i % 4) + 4 * (((i // 4) + (i % 4)) % 4) for i in range(16)]


def _expand_key(key):
    if len(key) not in (16, 32):
        raise ValueError('an AES key is 16 or 32 bytes')
    nk, rounds = len(key) // 4, {16: 10, 32: 14}[len(key)]
    words = [list(key[4 * i:4 * i + 4]) for i in range(nk)]
    rcon = 1
    for i in range(nk, 4 * (rounds + 1)):
        word = list(words[i - 1])
        if i % nk == 0:
            word = [_SBOX[b] for b in word[1:] + word[:1]]
            word[0] ^= rcon
            rcon = _MUL2[rcon]
        elif nk > 6 and i % nk == 4:
            word = [_SBOX[b] for b in word]
        words.append([a ^ b for a, b in zip(words[i - nk], word)])
    return [sum(words[4 * r:4 * r + 4], []) for r in range(rounds + 1)]


def _encrypt_block(round_keys, block):
    state = [b ^ k for b, k in zip(block, round_keys[0])]
    for number in range(1, len(round_keys)):
        state = [_SBOX[state[source]] for source in _SHIFT]
        if number < len(round_keys) - 1:
            mixed = []
            for column in range(0, 16, 4):
                a0, a1, a2, a3 = state[column:column + 4]
                mixed += [_MUL2[a0] ^ _MUL3[a1] ^ a2 ^ a3, a0 ^ _MUL2[a1] ^ _MUL3[a2] ^ a3,
                          a0 ^ a1 ^ _MUL2[a2] ^ _MUL3[a3], _MUL3[a0] ^ a1 ^ a2 ^ _MUL2[a3]]
            state = mixed
        state = [b ^ k for b, k in zip(state, round_keys[number])]
    return bytes(state)


# -- GCM ---------------------------------------------------------------------------------------------------------------------

_GCM_R = 0xE1 << 120


def _gf_mult(x, y):
    z, v = 0, y
    for i in range(127, -1, -1):
        if (x >> i) & 1:
            z ^= v
        v = (v >> 1) ^ _GCM_R if v & 1 else v >> 1
    return z


def _ghash(h, aad, ciphertext):
    def blocks(data):
        for start in range(0, len(data), 16):
            yield int.from_bytes(data[start:start + 16].ljust(16, b'\0'), 'big')
    y = 0
    for block in blocks(aad):
        y = _gf_mult(y ^ block, h)
    for block in blocks(ciphertext):
        y = _gf_mult(y ^ block, h)
    return _gf_mult(y ^ ((len(aad) * 8) << 64 | len(ciphertext) * 8), h)


def _counter_stream(round_keys, j0, data):
    out = bytearray()
    counter = int.from_bytes(j0, 'big')
    for start in range(0, len(data), 16):
        counter = (counter & ~0xFFFFFFFF) | ((counter + 1) & 0xFFFFFFFF)
        keystream = _encrypt_block(round_keys, counter.to_bytes(16, 'big'))
        out += bytes(a ^ b for a, b in zip(data[start:start + 16], keystream))
    return bytes(out)


def _gcm(key, nonce, aad, data, encrypt):
    if len(nonce) != NONCE_LENGTH:
        raise ValueError('an AES-GCM nonce is 12 bytes')
    round_keys = _expand_key(key)
    h = int.from_bytes(_encrypt_block(round_keys, bytes(16)), 'big')
    j0 = nonce + b'\0\0\0\1'
    mask = _encrypt_block(round_keys, j0)
    if encrypt:
        sealed = _counter_stream(round_keys, j0, data)
        tag = (_ghash(h, aad, sealed) ^ int.from_bytes(mask, 'big')).to_bytes(16, 'big')
        return sealed + tag
    sealed, tag = data[:-TAG_LENGTH], data[-TAG_LENGTH:]
    expected = (_ghash(h, aad, sealed) ^ int.from_bytes(mask, 'big')).to_bytes(16, 'big')
    if not hmac.compare_digest(tag, expected):
        return None
    return _counter_stream(round_keys, j0, sealed)


def seal(key, nonce, aad, plaintext):
    """AES-GCM, 16-byte tag appended (E2eAead.seal)."""
    return _gcm(key, nonce, aad, plaintext, True)


def open_sealed(key, nonce, aad, ciphertext):
    """The plaintext, or None on a failed tag or a ciphertext shorter than the tag (E2eAead.open)."""
    if len(ciphertext) < TAG_LENGTH:
        return None
    return _gcm(key, nonce, aad, ciphertext, False)


# -- the record layer of a sealed relay body (E2eRelayRecords) ---------------------------------------------------------------

def key_id(group_key):
    return hashlib.sha256(_KEY_ID_LABEL + group_key).digest()[:KEY_ID_LENGTH]


def ring_aad(broadcast_id, epoch):
    return f'relay-ring:{broadcast_id}:{epoch}'.encode('utf-8')


def media_aad(broadcast_id, epoch, flag):
    return f'relay-media:{broadcast_id}:{epoch}:{flag}'.encode('utf-8')


def _record(record_type, body):
    return struct.pack('>IB', len(body) + 1, record_type) + body


def encode_key_ring(broadcast_id, epoch, media_type, epoch_key, group_keys, nonce_source):
    """A key ring record: the epoch key sealed under each of `group_keys`. `nonce_source(n)` returns n random bytes."""
    type_bytes = media_type.encode('ascii')
    if len(type_bytes) > 255 or not 1 <= len(group_keys) <= MAX_RING_ENTRIES or len(epoch_key) != KEY_LENGTH:
        raise ValueError('key ring out of bounds')
    body = bytearray(struct.pack('>IB', epoch, len(type_bytes)) + type_bytes + bytes([len(group_keys)]))
    for group_key in group_keys:
        nonce = nonce_source(NONCE_LENGTH)
        body += key_id(group_key) + nonce + seal(group_key, nonce, ring_aad(broadcast_id, epoch), epoch_key)
    return _record(TYPE_KEY_RING, bytes(body))


def encode_media(broadcast_id, epoch, epoch_key, flag, media, nonce_source):
    nonce = nonce_source(NONCE_LENGTH)
    sealed = seal(epoch_key, nonce, media_aad(broadcast_id, epoch, flag), media)
    return _record(TYPE_MEDIA, struct.pack('>I', epoch) + nonce + sealed)


def split_records(payload):
    """(type, body) pairs of a whole payload; ValueError when a length runs out of bounds or past the end."""
    records, offset = [], 0
    while offset < len(payload):
        if offset + 4 > len(payload):
            raise ValueError('record cut short')
        length = struct.unpack_from('>I', payload, offset)[0]
        if length < 1 or length > MAX_RECORD_LENGTH or offset + 4 + length > len(payload):
            raise ValueError(f'record length {length} out of bounds')
        records.append((payload[offset + 4], payload[offset + 5:offset + 4 + length]))
        offset += 4 + length
    return records


def open_key_ring(broadcast_id, body, group_key):
    """(epoch, media type, epoch key) when an entry carries this group key's id and its tag holds, else None."""
    try:
        epoch = struct.unpack_from('>I', body, 0)[0]
        offset = 4
        type_length = body[offset]
        offset += 1
        media_type = body[offset:offset + type_length].decode('ascii')
        offset += type_length
        count = body[offset]
        offset += 1
        entry_length = KEY_ID_LENGTH + NONCE_LENGTH + KEY_LENGTH + TAG_LENGTH
        for index in range(count):
            start = offset + index * entry_length
            if body[start:start + KEY_ID_LENGTH] == key_id(group_key):
                nonce = body[start + KEY_ID_LENGTH:start + KEY_ID_LENGTH + NONCE_LENGTH]
                sealed = body[start + KEY_ID_LENGTH + NONCE_LENGTH:start + entry_length]
                epoch_key = open_sealed(group_key, nonce, ring_aad(broadcast_id, epoch), sealed)
                return None if epoch_key is None else (epoch, media_type, epoch_key)
    except (IndexError, struct.error, UnicodeDecodeError):
        return None
    return None


def open_media(broadcast_id, body, flag, epoch_keys):
    """The clear media of a media record under `flag`, or None when the epoch is unknown or the tag fails."""
    if len(body) < 4 + NONCE_LENGTH + TAG_LENGTH:
        return None
    epoch = struct.unpack_from('>I', body, 0)[0]
    key = epoch_keys.get(epoch)
    if key is None:
        return None
    return open_sealed(key, body[4:4 + NONCE_LENGTH], media_aad(broadcast_id, epoch, flag), body[4 + NONCE_LENGTH:])


# -- HTTP chunked framing and the body a relay listener reads ----------------------------------------------------------------

def http_chunk(data):
    """One HTTP/1.1 chunk, in one piece so a single write carries a whole record."""
    return f'{len(data):x}\r\n'.encode('ascii') + data + b'\r\n'


def dechunk(raw):
    """The body bytes of a complete chunked stream (to the zero chunk, or as far as `raw` goes)."""
    out, offset = bytearray(), 0
    while True:
        end = raw.find(b'\r\n', offset)
        if end < 0:
            return bytes(out)
        size = int(raw[offset:end].split(b';')[0], 16)
        if size == 0 or end + 2 + size > len(raw):
            return bytes(out)
        out += raw[end + 2:end + 2 + size]
        offset = end + 2 + size + 2


# -- TLS over any byte stream ------------------------------------------------------------------------------------------------

def pin_of_der(der):
    """`SHA256:<base64 of the leaf DER digest, no padding>` - the pin a tunnel seal carries (ExchangeCertificateFingerprint)."""
    return 'SHA256:' + base64.b64encode(hashlib.sha256(der).digest()).decode('ascii').rstrip('=')


class BioTls:
    """A TLS session whose bytes travel over `stream` (a socket-like object with recv and sendall), as the inner TLS of
    a sealed tunnel does over the exchange stream (item DM). `context` is a server context for the producer's side
    and a client context for the listener's."""

    def __init__(self, context, stream, server_side):
        self.stream = stream
        self._incoming, self._outgoing = ssl.MemoryBIO(), ssl.MemoryBIO()
        self._tls = context.wrap_bio(self._incoming, self._outgoing, server_side=server_side)

    def _flush(self):
        data = self._outgoing.read()
        if data:
            self.stream.sendall(data)

    def _fill(self):
        data = self.stream.recv(16_384)
        if data:
            self._incoming.write(data)
        else:
            self._incoming.write_eof()

    def handshake(self):
        while True:
            try:
                self._tls.do_handshake()
                self._flush()
                return
            except ssl.SSLWantReadError:
                self._flush()
                self._fill()

    def peer_leaf_der(self):
        return self._tls.getpeercert(binary_form=True)

    def recv(self, count):
        """Up to `count` clear bytes, b'' at the end of the session."""
        while True:
            try:
                return self._tls.read(count)
            except ssl.SSLWantReadError:
                self._flush()
                self._fill()
            except (ssl.SSLZeroReturnError, ssl.SSLEOFError):
                return b''

    def sendall(self, data):
        self._tls.write(data)
        self._flush()

    def close(self):
        try:
            self._tls.unwrap()
        except ssl.SSLError:
            pass
        try:
            self._flush()
        except OSError:
            pass

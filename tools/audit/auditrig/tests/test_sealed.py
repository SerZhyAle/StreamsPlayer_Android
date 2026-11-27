import json
import os
import socket
import ssl
import tempfile
import threading
import unittest

from auditrig import sealed
from auditrig.streams import tls_pair

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), *(['..'] * 4)))
CATALOG_VECTORS = os.path.join(REPO, 'exchange-core', 'src', 'test', 'resources', 'device-exchange', 'e2e-v1.json')
H = bytes.fromhex


class AesGcmTests(unittest.TestCase):
    """The cipher is hand-written, so every reading below comes from outside it: the McGrew-Viega / NIST GCM test
    cases, a .NET `AesGcm` reading, and (further down) the catalog's relay vectors Kotlin opens."""

    def test_nist_aes256_empty_and_one_block(self):
        key, nonce = bytes(32), bytes(12)
        self.assertEqual(sealed.seal(key, nonce, b'', b'').hex(), '530f8afbc74536b9a963b4f1c4cb738b')  # test case 13
        self.assertEqual(sealed.seal(key, nonce, b'', bytes(16)).hex(),  # test case 14
                         'cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919')

    def test_nist_with_aad_for_both_key_lengths(self):
        nonce = H('cafebabefacedbaddecaf888')
        plain = H('d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a721c3c0c95956809532fcf0e2449a6b525'
                  'b16aedf5aa0de657ba637b39')
        aad = H('feedfacedeadbeeffeedfacedeadbeefabaddad2')
        short = H('feffe9928665731c6d6a8f9467308308')
        self.assertEqual(sealed.seal(short, nonce, aad, plain).hex(),  # test case 4
                         '42831ec2217774244b7221b784d0d49ce3aa212f2c02a4e035c17e2329aca12e21d514b25466931c7d8f6a5aac84aa05'
                         '1ba30b396a0aac973d58e0915bc94fbc3221a5db94fae95ae7121a47')
        self.assertEqual(sealed.seal(short + short, nonce, aad, plain).hex(),  # test case 16
                         '522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa8cb08e48590dbb3da7b08b1056828838'
                         'c5f61e6393ba7a0abcc9f66276fc6ece0f4e1768cddf8853bb2d551b')

    def test_dotnet_aesgcm_readings(self):
        nonce, aad = bytes(range(0xA0, 0xAC)), b'relay-media:abc:1:2'
        plain = bytes((i * 7) & 0xFF for i in range(100))
        self.assertEqual(sealed.seal(bytes(range(32)), nonce, aad, plain).hex(),
                         'e61f723859e8288e5a5ac19e5321a2b700db27951e24d8cd34a1903bbb60a7d83291a90a5321592c478322e53d41c1b0'
                         '174c182d0ea360ffc9d19dc300db3709747b4bbaec460e110c1df9159bd5ee93fd3c95e18992c31b861a48e73511df0d'
                         '2f23851eb8d1d145cef389d0765eede05f331ad3')
        self.assertEqual(sealed.seal(bytes(range(16)), nonce, aad, plain).hex(),
                         'aa8136ae62aa193bb247f34d1249d20923995d8d0f84a70e8dbfc72686465d717a44abc4f3e9e67c67c1c4e99be04b99'
                         'ec03122c5ff2ec6c0ab9185741ceb6c431f67d07b7957b3328ec89bf4d3267a97c8e646b33b2d1c079745f452ef39ed9'
                         'a64cd0a98e3386d848ef2527b588ca2c34c5ae75')

    def test_open_returns_the_plaintext_or_none(self):
        key, nonce, aad = bytes(range(32)), bytes(range(12)), b'aad'
        box = sealed.seal(key, nonce, aad, b'known value')
        self.assertEqual(sealed.open_sealed(key, nonce, aad, box), b'known value')
        self.assertIsNone(sealed.open_sealed(key, nonce, b'other', box))  # the AAD is bound
        self.assertIsNone(sealed.open_sealed(bytes(32), nonce, aad, box))
        self.assertIsNone(sealed.open_sealed(key, nonce, aad, box[:-1] + bytes([box[-1] ^ 1])))  # a flipped tag bit
        self.assertIsNone(sealed.open_sealed(key, nonce, aad, box[:5]))  # shorter than the tag
        with self.assertRaises(ValueError):
            sealed.seal(key, nonce[:8], aad, b'x')


class RelayRecordTests(unittest.TestCase):
    def test_the_catalog_relay_vectors_open_to_their_published_clear_bytes(self):
        if not os.path.isfile(CATALOG_VECTORS):
            self.skipTest('the vendored catalog vectors are not beside the rig')
        with open(CATALOG_VECTORS, encoding='utf-8') as source:
            relay = json.load(source)['relay']
        broadcast_id = relay['broadcastId']
        link = H(relay['groupKeys']['link-1'])
        keys = {}
        opened = 0
        for chunk in relay['chunks']:
            clear = []
            for record_type, body in sealed.split_records(sealed.from_b64url(chunk['payload'])):
                if record_type == sealed.TYPE_KEY_RING:
                    epoch, media_type, epoch_key = sealed.open_key_ring(broadcast_id, body, link)
                    self.assertEqual(media_type, relay['mediaType'])
                    self.assertEqual(epoch_key.hex(), relay['epochKeys'][str(epoch)])
                    keys[epoch] = epoch_key
                else:
                    clear.append(sealed.open_media(broadcast_id, body, chunk['flag'], keys).hex())
            self.assertEqual(clear, chunk['clearMedia'])
            opened += len(clear)
        self.assertEqual(opened, 6)

    def test_a_group_key_the_ring_does_not_name_opens_nothing(self):
        relay = self._vectors()
        ring = sealed.split_records(sealed.from_b64url(relay['chunks'][0]['payload']))[0][1]
        self.assertIsNone(sealed.open_key_ring(relay['broadcastId'], ring, bytes(32)))
        self.assertIsNone(sealed.open_key_ring(relay['broadcastId'], ring[:20], H(relay['groupKeys']['link-1'])))

    def test_a_media_record_read_under_the_wrong_flag_fails_its_tag(self):
        relay = self._vectors()
        chunk = next(c for c in relay['chunks'] if c['flag'] == 1)
        body = sealed.split_records(sealed.from_b64url(chunk['payload']))[0][1]
        keys = {chunk['epoch']: H(relay['epochKeys'][str(chunk['epoch'])])}
        self.assertIsNotNone(sealed.open_media(relay['broadcastId'], body, 1, keys))
        self.assertIsNone(sealed.open_media(relay['broadcastId'], body, 0, keys))
        self.assertIsNone(sealed.open_media(relay['broadcastId'], body, 2, keys))
        self.assertIsNone(sealed.open_media(relay['broadcastId'], body, 1, {}))  # an epoch this listener holds no key for

    def _vectors(self):
        if not os.path.isfile(CATALOG_VECTORS):
            self.skipTest('the vendored catalog vectors are not beside the rig')
        with open(CATALOG_VECTORS, encoding='utf-8') as source:
            return json.load(source)['relay']

    def test_what_the_stand_seals_the_listener_opens_and_nothing_else_does(self):
        group, other, epoch_key = bytes(range(32)), bytes(range(1, 33)), bytes(range(2, 34))
        nonces = iter(bytes([n]) * 12 for n in range(1, 50))
        source = lambda size: next(nonces)
        ring = sealed.encode_key_ring('b-1', 7, 'audio/aac', epoch_key, [other, group], source)
        media = sealed.encode_media('b-1', 7, epoch_key, sealed.FLAG_JOINABLE, b'clear frame', source)
        (ring_type, ring_body), (media_type, media_body) = sealed.split_records(ring + media)
        self.assertEqual((ring_type, media_type), (sealed.TYPE_KEY_RING, sealed.TYPE_MEDIA))
        self.assertEqual(sealed.open_key_ring('b-1', ring_body, group), (7, 'audio/aac', epoch_key))
        self.assertEqual(sealed.open_key_ring('b-1', ring_body, other), (7, 'audio/aac', epoch_key))
        self.assertIsNone(sealed.open_key_ring('b-1', ring_body, bytes(32)))
        self.assertIsNone(sealed.open_key_ring('b-2', ring_body, group))  # the broadcast id is bound
        self.assertEqual(sealed.open_media('b-1', media_body, sealed.FLAG_JOINABLE, {7: epoch_key}), b'clear frame')
        self.assertIsNone(sealed.open_media('b-1', media_body, sealed.FLAG_PLAIN, {7: epoch_key}))
        self.assertNotIn(b'clear frame', media)

    def test_records_are_length_prefixed_and_bounded(self):
        self.assertEqual(sealed.split_records(b'\x00\x00\x00\x03\x4d\x01\x02'), [(0x4D, b'\x01\x02')])
        for broken in (b'\x00\x00\x00', b'\x00\x00\x00\x00\x4d', b'\x00\x00\x00\x09\x4d\x01', b'\x7f\xff\xff\xff\x4d'):
            with self.assertRaises(ValueError):
                sealed.split_records(broken)

    def test_the_key_id_is_the_label_digest_prefix(self):
        import hashlib
        self.assertEqual(sealed.key_id(bytes(32)), hashlib.sha256(b'fmsx-relay-v1 key-id' + bytes(32)).digest()[:8])

    def test_chunking_round_trips_and_stops_at_the_zero_chunk(self):
        raw = sealed.http_chunk(b'abc') + sealed.http_chunk(b'x' * 300) + b'0\r\n\r\n' + sealed.http_chunk(b'late')
        self.assertEqual(sealed.dechunk(raw), b'abc' + b'x' * 300)
        self.assertEqual(sealed.dechunk(sealed.http_chunk(b'abc') + b'5\r\nab'), b'abc')  # the last chunk cut short
        self.assertEqual(sealed.http_chunk(b'abc'), b'3\r\nabc\r\n')

    def test_base64url_is_unpadded_and_strict(self):
        self.assertEqual(sealed.b64url(b'\xfb\xff'), '-_8')
        self.assertEqual(sealed.from_b64url('-_8'), b'\xfb\xff')
        for bad in ('-_8=', 'a+b', 'a/b'):
            with self.assertRaises(ValueError):
                sealed.from_b64url(bad)


class BioTlsTests(unittest.TestCase):
    def test_a_session_runs_over_a_plain_stream_and_the_client_reads_the_leaf(self):
        root = tempfile.mkdtemp(prefix='sp-sealed-')
        cert, key = tls_pair(root, 'inner', 'sp-audit-inner-test')
        server_context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        server_context.load_cert_chain(cert, key)
        client_context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        client_context.check_hostname = False
        client_context.verify_mode = ssl.CERT_NONE
        left, right = socket.socketpair()
        left.settimeout(10)
        right.settimeout(10)
        seen = {}

        def serve():
            session = sealed.BioTls(server_context, right, server_side=True)
            session.handshake()
            seen['request'] = session.recv(64)
            session.sendall(b'answer')
            session.close()

        thread = threading.Thread(target=serve, daemon=True)
        thread.start()
        client = sealed.BioTls(client_context, left, server_side=False)
        client.handshake()
        with open(cert, encoding='ascii') as source:
            expected = sealed.pin_of_der(ssl.PEM_cert_to_DER_cert(source.read()))
        self.assertEqual(sealed.pin_of_der(client.peer_leaf_der()), expected)
        client.sendall(b'question')
        self.assertEqual(client.recv(64), b'answer')
        self.assertEqual(client.recv(64), b'')  # the producer closed its side
        thread.join(10)
        self.assertEqual(seen['request'], b'question')
        left.close()
        right.close()


if __name__ == '__main__':
    unittest.main()

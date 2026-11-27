import json
import os
import shutil
import socket
import ssl
import tempfile
import time
import unittest

from auditrig import exchange, foreign, sealed
from auditrig.verdict import CouldNotVerify


class AdtsTests(unittest.TestCase):
    def test_synthetic_frames_parse_back_with_their_rate(self):
        audio = foreign.synthetic_adts(1.0, sample_rate=48000)
        frames, rate = foreign.adts_frames(audio)
        self.assertEqual(rate, 48000)
        self.assertEqual(len(frames), round(48000 / 1024))
        self.assertEqual(frames[1], (71, 71))

    def test_a_broken_stream_is_refused(self):
        audio = foreign.synthetic_adts(0.1)
        with self.assertRaisesRegex(ValueError, 'no ADTS sync word at byte 71'):
            foreign.adts_frames(audio[:71] + b'\0' + audio[72:])
        with self.assertRaisesRegex(ValueError, 'frame length'):
            foreign.adts_frames(audio[:-1])

    def test_the_stream_is_paced_to_real_time(self):
        broadcaster = foreign.ForeignBroadcaster(foreign.synthetic_adts(1.0), ahead_s=0.1)
        sent = []
        started = time.monotonic()
        total = broadcaster.stream(sent.append, 'HTTP', 'x', max_seconds=0.5)
        elapsed = time.monotonic() - started
        self.assertEqual(total, sum(map(len, sent)))
        self.assertGreaterEqual(elapsed, 0.3)  # 0.5 s of audio, at most 0.1 s in hand
        self.assertLess(elapsed, 2.0)
        self.assertTrue(all(chunk[:2] == b'\xff\xf1' for chunk in sent))  # whole frames only


class StandTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.run_dir = tempfile.mkdtemp(prefix='sp-foreign-')
        cls.fixture = exchange.ExchangeFixture(cls.run_dir, port=0).start()
        cls.broadcaster = foreign.ForeignBroadcaster(foreign.synthetic_adts(2.0), port=0).start()
        cls.broadcaster.attach(cls.fixture)

    @classmethod
    def tearDownClass(cls):
        cls.broadcaster.stop()
        cls.fixture.stop()
        shutil.rmtree(cls.run_dir, ignore_errors=True)

    def test_the_selftest_reads_every_transport(self):
        since = time.time()
        self.assertEqual(self.broadcaster.selftest(), 15)
        self.assertEqual(len(self.fixture.events(since, 'tunnel-connect')), 1)
        self.assertEqual(len(self.fixture.events(since, 'tunnel-refused')), 1)
        self.assertEqual(len(self.fixture.events(since, 'tunnel-tls-open')), 1)
        self.assertEqual(self.fixture.events(since, 'tunnel-tls-failed'), [])
        vias = {e['via'] for e in self.fixture.events(since, 'media-first-byte')}
        self.assertEqual(vias, {'HTTP', 'RELAY', 'TUNNEL'})
        # the routes through the server are the sealed ones; the LAN one never is (item DP)
        sealed_by_via = {e['via']: e['sealed'] for e in self.fixture.events(since, 'media-request')}
        self.assertEqual(sealed_by_via, {'HTTP': False, 'RELAY': True, 'TUNNEL': True})

    def test_the_directory_carries_three_records_the_codec_reads(self):
        records = {b['title']: b for b in self.fixture.broadcasts()}
        self.assertEqual(set(records), set(foreign.TITLES.values()))
        for transport, title in foreign.TITLES.items():
            record = records[title]
            for key in ('broadcastId', 'deviceId', 'mode', 'descriptor'):  # decodeBroadcast drops a record without one
                self.assertTrue(record[key], key)
            endpoint = record['descriptor']['endpoints'][0]
            self.assertEqual(endpoint['transport'], transport)
            if transport != 'HTTP':
                self.assertEqual(endpoint['certFingerprint'], self.fixture.fingerprint)
        tunnel = records[foreign.TITLES['TUNNEL']]['descriptor']['endpoints'][0]
        self.assertRegex(tunnel['url'], r'^fmsx://10\.0\.2\.2:\d+/b/[0-9a-f]{16}/http$')
        self.assertTrue(tunnel['inner'].startswith('http://10.0.2.2:'))

    def test_the_routes_through_the_server_carry_the_seal_a_receiver_requires(self):
        """Item DP: a RELAY plays only with a seal of a known version and a 32-byte group key, a TUNNEL only with a known
        seal and its pin, a direct route never carries a seal - BroadcastEndpointResolver.sealAdmits, as written."""
        by_transport = {t: self.fixture_endpoint(t) for t in foreign.TITLES}
        self.assertNotIn('seal', by_transport['HTTP'])
        relay_seal = by_transport['RELAY']['seal']
        self.assertEqual(relay_seal['v'], 1)
        self.assertNotIn('=', relay_seal['key'])  # base64url without padding
        self.assertEqual(len(sealed.from_b64url(relay_seal['key'])), 32)
        self.assertEqual(relay_seal['key'], sealed.b64url(self.broadcaster.relay_key))
        self.assertEqual(by_transport['TUNNEL']['seal'], {'v': 1, 'pin': self.broadcaster.tunnel_pin})
        self.assertRegex(self.broadcaster.tunnel_pin, r'^SHA256:[A-Za-z0-9+/]{43}$')
        self.assertNotEqual(self.broadcaster.tunnel_pin, self.fixture.fingerprint)  # the broadcast's own leaf

    def fixture_endpoint(self, transport):
        records = {b['title']: b for b in self.fixture.broadcasts()}
        return records[foreign.TITLES[transport]]['descriptor']['endpoints'][0]

    def test_a_relay_stream_is_one_record_per_chunk_to_the_zero_chunk(self):
        writes = []
        self.broadcaster.stream(writes.append, 'RELAY', self.broadcaster.ids['RELAY'], max_seconds=0.1)
        self.assertEqual(writes[-1], b'0\r\n\r\n')
        records = [sealed.split_records(sealed.dechunk(w)) for w in writes[:-1]]
        self.assertTrue(all(w[-2:] == b'\r\n' for w in writes[:-1]))
        self.assertEqual([r[0][0] for r in records[:1]], [sealed.TYPE_KEY_RING])  # the first write: the ring...
        self.assertEqual([len(r) for r in records[:2]], [2, 1])  # ...and its first media record; then one each
        self.assertTrue(all(r[-1][0] == sealed.TYPE_MEDIA for r in records))
        first_frame = self.broadcaster.audio[:self.broadcaster.frames[0][1]]
        self.assertTrue(all(first_frame not in w for w in writes))  # no frame of the loop goes out in clear

    def test_the_tunnel_refuses_a_listener_that_does_not_speak_tls(self):
        """The inner TLS is not optional: a clear request on a connected tunnel never reaches the media."""
        since = time.time()
        client = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        client.check_hostname = False
        client.verify_mode = ssl.CERT_NONE
        with client.wrap_socket(socket.create_connection(('127.0.0.1', self.fixture.port), timeout=5)) as tunnel:
            exchange.write_frame(tunnel, 'connect', broadcastId=self.broadcaster.ids['TUNNEL'], scheme='http')
            self.assertEqual(exchange.read_frame(tunnel, exchange.MAX_FRAME_BODY)['type'], 'connected')
            tunnel.sendall(f'GET /b/{self.broadcaster.ids["TUNNEL"]}/live.aac HTTP/1.1\r\nHost: x\r\n\r\n'.encode())
            tunnel.settimeout(3)
            try:
                answer = tunnel.recv(4096)
            except (socket.timeout, OSError):
                answer = b''
            self.assertNotIn(b'HTTP/1.1 200', answer)
        time.sleep(0.2)
        self.assertEqual(len(self.fixture.events(since, 'tunnel-tls-failed')), 1)
        self.assertEqual(self.fixture.events(since, 'media-first-byte'), [])

    def test_the_relay_serves_only_its_own_broadcast(self):
        import ssl
        client = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        client.check_hostname = False
        client.verify_mode = ssl.CERT_NONE
        with client.wrap_socket(socket.create_connection(('127.0.0.1', self.fixture.port), timeout=5)) as relay:
            relay.sendall(f'GET /v2/b/{self.broadcaster.ids["HTTP"]}/stream HTTP/1.1\r\n\r\n'.encode())
            self.assertTrue(relay.recv(64).startswith(b'HTTP/1.1 404'))

    def test_the_log_holds_no_whole_id(self):
        self.broadcaster.selftest()
        with open(os.path.join(self.run_dir, 'exchange-events.jsonl'), encoding='utf-8') as source:
            log = source.read()
        for broadcast_id in self.broadcaster.ids.values():
            self.assertNotIn(broadcast_id, log)
        self.assertNotIn(self.broadcaster.device_id, log)
        self.assertTrue(all(json.loads(line)['event'] for line in log.splitlines()))

    def test_a_taken_lan_port_cannot_verify(self):
        with socket.socket() as taken:
            taken.bind(('127.0.0.1', 0))
            taken.listen(1)
            stand = foreign.ForeignBroadcaster(foreign.synthetic_adts(0.1), port=taken.getsockname()[1])
            with self.assertRaisesRegex(CouldNotVerify, 'foreign broadcaster port'):
                stand.start()


if __name__ == '__main__':
    unittest.main()

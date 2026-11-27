import base64
import time
import os
import secrets
import shutil
import socket
import ssl
import tempfile
import unittest
import urllib.parse

from auditrig import exchange


class ConnectionStringTests(unittest.TestCase):
    def test_the_string_has_the_codec_shape(self):
        text = exchange.connection_string('10.0.2.2:8772', 'SHA256:' + 'A' * 43, 'SP Audit Exchange', 'sp-audit-owner')
        self.assertTrue(text.startswith('FMSEXCH1:x=10.0.2.2%3A8772&fp=SHA256%3A'))
        fields = dict(f.split('=', 1) for f in text[len('FMSEXCH1:'):].split('&'))
        self.assertEqual(list(fields), ['x', 'fp', 'n', 'u'])
        self.assertEqual(urllib.parse.unquote_plus(fields['n']), 'SP Audit Exchange')
        self.assertLessEqual(len(text), 512)  # ExchangeConnectionStringCodec.MAX_TEXT

    def test_absent_fields_are_left_out(self):
        self.assertEqual(exchange.connection_string('h:1'), 'FMSEXCH1:x=h%3A1')

    def test_a_deviceid_is_redacted_to_8_hex(self):
        self.assertRegex(exchange.short_hash('device'), r'^[0-9a-f]{8}$')


class FixtureTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.run_dir = tempfile.mkdtemp(prefix='sp-exchange-')
        cls.fixture = exchange.ExchangeFixture(cls.run_dir, port=0).start()

    @classmethod
    def tearDownClass(cls):
        cls.fixture.stop()
        shutil.rmtree(cls.run_dir, ignore_errors=True)

    def _open(self):
        client = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        client.check_hostname = False
        client.verify_mode = ssl.CERT_NONE
        return client.wrap_socket(socket.create_connection(('127.0.0.1', self.fixture.port), timeout=5))

    def _enrolled(self, **credential):
        device_id = base64.urlsafe_b64encode(secrets.token_bytes(16)).decode().rstrip('=')
        with self._open() as stream:
            exchange.write_frame(stream, 'enroll', login=self.fixture.login, deviceId=device_id, deviceName='t',
                                 product='t', platform='t', roles=['receiver'], **credential)
            return device_id, exchange.read_frame(stream, exchange.MAX_FRAME_BODY)

    def test_the_selftest_reads_every_known_value(self):
        self.assertEqual(self.fixture.selftest(), 11)
        self.assertTrue(self.fixture.fingerprint.startswith('SHA256:'))
        self.assertEqual(len(self.fixture.fingerprint), len('SHA256:') + 43)

    def test_a_pairing_code_enrolls_once(self):
        device_id, answer = self._enrolled(password=self.fixture.password)
        with self._open() as stream:
            exchange.write_frame(stream, 'hello', deviceId=device_id, deviceToken=answer['deviceToken'])
            exchange.read_frame(stream, exchange.MAX_FRAME_BODY)
            exchange.write_frame(stream, 'pairing-request')
            pairing_frame = exchange.read_frame(stream, exchange.MAX_FRAME_BODY_AUTHENTICATED)
        # the client reads `code` and an ISO instant `expiresAt` (DeviceExchangePairingClient); the
        # watch hand-over validates the instant with Instant.parse (WearExchangeHandoverValidation)
        code = pairing_frame['code']
        time.strptime(pairing_frame['expiresAt'], '%Y-%m-%dT%H:%M:%SZ')
        self.assertEqual(self._enrolled(pairingCode=code)[1]['type'], 'enrolled')
        self.assertEqual(self._enrolled(pairingCode=code)[1]['reason'], 'bad-credentials')

    def test_a_subscriber_hears_a_broadcast_start_and_its_end(self):
        device_id, answer = self._enrolled(password=self.fixture.password)
        with self._open() as listener, self._open() as producer:
            for stream in (listener, producer):
                exchange.write_frame(stream, 'hello', deviceId=device_id, deviceToken=answer['deviceToken'])
                exchange.read_frame(stream, exchange.MAX_FRAME_BODY)
            exchange.write_frame(listener, 'subscribe')
            exchange.write_frame(listener, 'keepalive')  # a round trip: the subscription is in place after it
            exchange.read_frame(listener, exchange.MAX_FRAME_BODY_AUTHENTICATED)
            exchange.write_frame(producer, 'broadcast-start', maxListeners=2,
                                 broadcast=dict(broadcastId='b1', mode='AUDIO_ONLY', descriptor={}))
            exchange.read_frame(producer, exchange.MAX_FRAME_BODY_AUTHENTICATED)
            upsert = exchange.read_frame(listener, exchange.MAX_FRAME_BODY_AUTHENTICATED)
            self.assertEqual(upsert['upserts']['broadcasts'][0]['deviceId'], device_id)
            exchange.write_frame(producer, 'broadcast-end', broadcastId='b1')
            removal = exchange.read_frame(listener, exchange.MAX_FRAME_BODY_AUTHENTICATED)
            self.assertEqual(removal['removals'], {'broadcastIds': ['b1']})
            self.assertEqual(removal['revision'], upsert['revision'] + 1)

    def test_a_frame_before_authentication_other_than_enroll_or_hello_is_refused(self):
        with self._open() as stream:
            exchange.write_frame(stream, 'list')
            self.assertEqual(exchange.read_frame(stream, exchange.MAX_FRAME_BODY)['reason'], 'unsupported')

    def test_the_event_log_holds_no_password(self):
        self._enrolled(password=self.fixture.password)
        with open(os.path.join(self.run_dir, 'exchange-events.jsonl'), encoding='utf-8') as log:
            self.assertNotIn(self.fixture.password, log.read())


if __name__ == '__main__':
    unittest.main()

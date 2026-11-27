"""The device-free parts of the phase C driver: what it reads out of a directory record, the server-side connection
count, the sign-in form recognition and the first-byte probe against a known local server."""
import http.server
import json
import socketserver
import threading
import time
import unittest

from auditrig import exchange as exchange_module
from auditrig import phase_c
from auditrig.tests.helpers import tempdir

FORM = ('<hierarchy><node package="com.sza.streamsplayer" resource-id="com.sza.streamsplayer:id/etHost" text="10.0.2.2" '
        'content-desc="" bounds="[0,0][10,10]"/></hierarchy>')
CONNECTED = FORM.replace('etHost', 'tvAccountStatus').replace('10.0.2.2', 'Connected')


class _Body(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        code = 401 if self.path.startswith('/locked') else 200
        self.send_response(code)
        self.send_header('Content-Length', '3' if code == 200 else '0')
        self.end_headers()
        if code == 200:
            self.wfile.write(b'abc')


class _FakeAdb:
    """`adb forward` is a no-op here: the probe's forward port is the local server's own port."""

    def __init__(self):
        self.calls = []

    def run(self, *args, check=True):
        self.calls.append(args)
        return ''


class PhaseCTests(unittest.TestCase):
    def test_the_lan_url_and_the_transports_come_from_the_descriptor_object_or_its_json_text(self):
        endpoints = [{'transport': 'HTTP', 'url': 'http://10.0.2.15:41000/listen'}, {'transport': 'RELAY', 'url': 'https://x/v2/b/1/stream'}]
        as_object = {'descriptor': {'url': 'http://10.0.2.15:41000/listen', 'endpoints': endpoints}}
        as_text = {'descriptor': json.dumps(as_object['descriptor'])}
        for record in (as_object, as_text):
            self.assertEqual(phase_c.lan_url(record), 'http://10.0.2.15:41000/listen')
            self.assertEqual(phase_c.endpoint_transports(record), ['HTTP', 'RELAY'])
        self.assertIsNone(phase_c.lan_url({'descriptor': {'url': 'rtsp://10.0.2.15:8554/live', 'endpoints': []}}))
        self.assertEqual(phase_c.endpoint_transports(None), [])

    def test_open_streams_counts_sessions_opened_and_not_yet_closed_at_the_server(self):
        with tempdir() as d:
            fixture = exchange_module.ExchangeFixture(d, port=0)
            for sid in ('a', 'b', 'c'):
                fixture.event('stream-opened', session=sid)
            fixture.event('closed', session='b')
            self.assertEqual(phase_c.open_streams(fixture), 2)

    def test_the_filled_sign_in_form_is_recognised_and_a_connected_account_is_not_a_form(self):
        self.assertTrue(phase_c.exchange_host_shown(FORM))
        self.assertFalse(phase_c.exchange_host_shown(CONNECTED))

    def test_the_first_byte_probe_reports_200_with_its_time_and_names_a_refusal(self):
        server = socketserver.TCPServer(('127.0.0.1', 0), _Body)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        saved = phase_c.FORWARD_PORT
        try:
            phase_c.FORWARD_PORT = server.server_address[1]
            adb = _FakeAdb()
            started = time.monotonic()
            ok = phase_c.first_byte_ms(adb, f'http://10.0.2.15:{server.server_address[1]}/listen', started, 5)
            self.assertEqual(ok['status'], '200')
            self.assertIsNotNone(ok['ms'])
            locked = phase_c.first_byte_ms(adb, f'http://10.0.2.15:{server.server_address[1]}/locked', time.monotonic(), 0.6)
            self.assertEqual(locked, {'ms': None, 'status': '401'})
            self.assertEqual(phase_c.first_byte_ms(adb, 'rtsp://10.0.2.15:8554/live', started, 1)['ms'], None)
            self.assertIn(('forward', '--remove', f'tcp:{server.server_address[1]}'), adb.calls)
        finally:
            phase_c.FORWARD_PORT = saved
            server.shutdown()
            server.server_close()

    def test_the_fixture_offers_sealed_so_a_publishing_client_does_not_stop_at_server_no_e2e(self):
        self.assertIn('sealed', exchange_module.FEATURES)

    def test_the_watch_account_state_tells_the_relay_line_from_the_pair_through_phone_blocker(self):
        def node(text):
            return f'<hierarchy><node package="com.sza.streamsplayer" text="{text}" content-desc="" bounds="[0,0][10,10]"/></hierarchy>'
        relayed = [
            ('Broadcast is on the server', (True, False)),
            ('Every broadcast of this watch is announced on your exchange server from its start', (True, False)),
            ('Connecting to the server..', (True, False)),
            ('To use your account, open Exchange server on the phone and choose Connect watch.', (False, True)),
            ('Reachable on this network only.', (False, False)),
        ]
        for text, expected in relayed:
            self.assertEqual(phase_c.watch_account_state(node(text)), expected, text)

    def test_the_open_on_phone_answer_dialog_is_recognised_as_text_or_description(self):
        def node(text='', desc=''):
            return (f'<hierarchy><node package="com.sza.streamsplayer" text="{text}" content-desc="{desc}" '
                    'bounds="[0,0][10,10]"/></hierarchy>')
        self.assertTrue(phase_c.watch_shown_on_phone(node(text='Channel opened on phone')))
        self.assertTrue(phase_c.watch_shown_on_phone(node(desc='Channel opened on phone')))
        self.assertFalse(phase_c.watch_shown_on_phone(node(text='Tap the notification on your phone')))
        self.assertFalse(phase_c.watch_shown_on_phone(node()))

    def test_the_enrolled_watch_is_told_from_the_account_by_its_pairing_code_enroll(self):
        with tempdir() as d:
            fixture = exchange_module.ExchangeFixture(d, port=0)
            fixture.event('enroll-accepted', session='phone', device='aaaa1111', byPairingCode=False)
            known = phase_c.enrolled_hashes(fixture)
            self.assertEqual(known, ['aaaa1111'])
            time.sleep(0.05)  # above the Windows clock tick, so `since` cannot fall on the earlier event
            since = time.time()
            # the enroll event carries the device id hashed, as the fixture writes it on a real enroll
            fixture.event('enroll-accepted', session='watch', device=exchange_module.short_hash('w-device'),
                          byPairingCode=True)
            enrol = exchange_module.ExchangeFixture.wait_event(fixture, 'enroll-accepted', since, 1)
            by_code = bool(enrol.get('byPairingCode')) and enrol.get('device') not in known
            self.assertTrue(by_code)
            # the directory record's device id joins the enroll event through short_hash, both sides of it
            self.assertEqual(enrol['device'], exchange_module.short_hash('w-device'))
            self.assertNotEqual(enrol['device'], exchange_module.short_hash('p-device'))


if __name__ == '__main__':
    unittest.main()

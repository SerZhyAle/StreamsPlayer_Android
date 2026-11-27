"""Phase D readers: launch state, the crash buffer, the recents task, holds without a notification, foreground service
names, the copied database and the settings switch state. Inputs are the shapes seen on the API 35 audit image on
2026-11-13."""
import os
import sqlite3
import unittest

from auditrig import phase_d
from auditrig.tests.helpers import tempdir

CRASH = """--------- beginning of crash
11-13 21:18:35.735  4393  4393 E AndroidRuntime: FATAL EXCEPTION: main
11-13 21:18:35.735  4393  4393 E AndroidRuntime: Process: com.sza.streamsplayer, PID: 4393
11-13 21:18:35.735  4393  4393 E AndroidRuntime: java.lang.IllegalStateException: You need to use a Theme.AppCompat theme (or descendant) with this activity.
11-13 21:18:35.735  4393  4393 E AndroidRuntime: 	at androidx.appcompat.app.AppCompatDelegateImpl.createSubDecor(AppCompatDelegateImpl.java:902)
11-13 21:19:00.000  5000  5000 E AndroidRuntime: FATAL EXCEPTION: main
11-13 21:19:00.000  5000  5000 E AndroidRuntime: Process: com.other.app, PID: 5000
11-13 21:19:00.000  5000  5000 E AndroidRuntime: java.lang.NullPointerException
"""

RECENTS = """  * Recent #0: Task{4bf7640 #33 type=standard A=10209:com.sza.streamsplayer}
    taskId=33 rootTaskId=33
  * Recent #1: Task{fee7586 #32 type=home I=com.google.android.apps.nexuslauncher/.NexusLauncherActivity}
"""

SERVICES = """ACTIVITY MANAGER SERVICES (dumpsys activity services)
  User 0 active services:
  * ServiceRecord{c0ffee1 u0 com.sza.streamsplayer/.ui.player.AudioPlaybackService c:com.sza.streamsplayer}
    isForeground=true foregroundId=1001
  * ServiceRecord{c0ffee2 u0 com.sza.streamsplayer/.service.PhoneWearListenerService}
    isForeground=false foregroundId=0
"""

SETTINGS_XML = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0">
<node resource-id="com.sza.streamsplayer:id/str_switch" text="Feedback guard" content-desc="Feedback guard" checkable="true" checked="true" package="com.sza.streamsplayer" bounds="[42,999][168,1125]" />
<node resource-id="com.sza.streamsplayer:id/str_switch" text="Auto-open share screen" content-desc="Auto-open share screen" checkable="true" checked="false" package="com.sza.streamsplayer" bounds="[42,1148][168,1274]" />
</hierarchy>"""


class PhaseDReaders(unittest.TestCase):
    def test_launch_state_and_total_time(self):
        self.assertEqual(phase_d.parse_launch('Status: ok\nLaunchState: HOT\nActivity: x\nTotalTime: 292\nWaitTime: 300\n'),
                         {'state': 'HOT', 'total_ms': 292})
        self.assertEqual(phase_d.parse_launch('Status: ok\nLaunchState: UNKNOWN (0)\n'), {'state': 'UNKNOWN', 'total_ms': None})

    def test_crash_buffer_counts_only_the_package(self):
        found = phase_d.parse_crashes(CRASH, 'com.sza.streamsplayer')
        self.assertEqual(found, ['java.lang.IllegalStateException: You need to use a Theme.AppCompat theme (or descendant) with this activity.'])
        self.assertEqual(phase_d.parse_crashes('--------- beginning of crash\n', 'com.sza.streamsplayer'), [])

    def test_recents_task_of_the_package(self):
        self.assertEqual(phase_d.app_task_id(RECENTS, 'com.sza.streamsplayer'), 33)
        self.assertIsNone(phase_d.app_task_id(RECENTS, 'com.absent'))

    def test_a_hold_needs_a_notification(self):
        playing = {'fg_services': 1, 'wakelocks': 1, 'audio_focus': 1}
        self.assertTrue(phase_d.held_without_notice(playing, False))
        self.assertFalse(phase_d.held_without_notice(playing, True))
        self.assertFalse(phase_d.held_without_notice({'fg_services': 0, 'wakelocks': 0, 'audio_focus': 0}, False))

    def test_foreground_service_names(self):
        self.assertEqual(phase_d.foreground_service_names(SERVICES, 'com.sza.streamsplayer'), ['AudioPlaybackService'])

    def test_switch_state_by_description(self):
        self.assertEqual(phase_d.switch_state(SETTINGS_XML, 'Feedback guard'), (True, (105, 1062)))
        self.assertEqual(phase_d.switch_state(SETTINGS_XML, 'Auto-open share screen')[0], False)
        self.assertEqual(phase_d.switch_state(SETTINGS_XML, 'Absent'), (None, None))

    def test_database_counts(self):
        with tempdir() as folder:
            path = os.path.join(folder, 'streams.db')
            connection = sqlite3.connect(path)
            connection.execute('CREATE TABLE stream_sources (url TEXT, title TEXT)')
            connection.execute('CREATE TABLE stream_user_state (url TEXT)')
            connection.executemany('INSERT INTO stream_sources VALUES (?, ?)', [('a', 'SP Audit Radio A'), ('b', 'Real Radio'), ('c', 'SP Audit HLS')])
            connection.execute("INSERT INTO stream_user_state VALUES ('a')")
            connection.commit()
            connection.close()
            self.assertEqual(phase_d.db_counts(path), {'sources': 3, 'audit_sources': 2, 'user_state_rows': 1})


if __name__ == '__main__':
    unittest.main()

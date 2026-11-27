"""phase-d-long: the step order across segments, the sampling budget of a segment, the window CSV and log volume that
run on across segments, the fixture's stream count, the plan guard and the judging of an hours-long window against a
minutes-long control run."""
import json
import os
import unittest

from auditrig import evaluate, phase_d_long, sampler
from auditrig.tests.helpers import series, tempdir, write_sampler_csv


def row(t, pss):
    values = {name: None for name in sampler.COLUMNS}
    values.update(elapsed_s=t, pss_kib=pss, threads=60, fds=120, cache_kib=100, files_kib=900, ok=1)
    return values


class StepOrder(unittest.TestCase):
    def test_no_state_is_setup(self):
        self.assertEqual(phase_d_long.next_step(None, 0), 'setup')

    def test_stopped_window_then_playing_then_finish(self):
        state = {'windows': {'stopped': {'t0': 0, 'end': 100}}}
        self.assertEqual(phase_d_long.next_step(state, 50), 'sample-stopped')
        self.assertEqual(phase_d_long.next_step(state, 100), 'start-playing')
        state['windows']['playing'] = {'t0': 110, 'end': 200}
        self.assertEqual(phase_d_long.next_step(state, 150), 'sample-playing')
        self.assertEqual(phase_d_long.next_step(state, 201), 'finish')
        state['done'] = True
        self.assertEqual(phase_d_long.next_step(state, 201), 'done')


class SegmentBudget(unittest.TestCase):
    def test_window_end_first(self):
        self.assertEqual(phase_d_long.sample_until(1100, 1000, 500), 1100)

    def test_segment_budget_first_keeps_the_reserve(self):
        self.assertEqual(phase_d_long.sample_until(10 ** 6, 1000, 500), 1000 + 500 - phase_d_long.RESERVE_S)

    def test_less_than_one_interval_left_waits_for_the_next_segment(self):
        self.assertIsNone(phase_d_long.sample_until(10 ** 6, 1000, phase_d_long.RESERVE_S + 10))
        self.assertIsNone(phase_d_long.sample_until(1010, 1000, 500))


class AcrossSegments(unittest.TestCase):
    def test_rows_append_under_one_header(self):
        with tempdir() as d:
            path = os.path.join(d, 'SC-22-playing.csv')
            phase_d_long.append_rows(path, [row(0, 140000), row(30, 140100)])
            phase_d_long.append_rows(path, [row(600, 140200)])
            columns = sampler.read_csv(path)
            self.assertEqual(columns['elapsed_s'], [0.0, 30.0, 600.0])
            self.assertEqual(columns['pss_kib'], [140000.0, 140100.0, 140200.0])

    def test_log_offset_sums_the_earlier_captures_of_one_window(self):
        with tempdir() as d:
            for name, size in (('SC-22-playing.logcat-000.txt', 10), ('SC-22-playing.logcat-001.txt', 5), ('SC-22-stopped.logcat-000.txt', 99)):
                with open(os.path.join(d, name), 'wb') as handle:
                    handle.write(b'x' * size)
            self.assertEqual(phase_d_long.log_offset(d, 'playing'), 15)
            self.assertEqual(phase_d_long.log_offset(d, 'stopped'), 99)

    def test_state_round_trip(self):
        with tempdir() as d:
            self.assertIsNone(phase_d_long.load_state(d))
            phase_d_long.save_state(d, {'plan': {'stopped_s': 1}, 'segments': []})
            self.assertEqual(phase_d_long.load_state(d)['plan'], {'stopped_s': 1})


class FixtureStreams(unittest.TestCase):
    def test_a_reconnect_opens_a_second_stream(self):
        with tempdir() as d:
            path = os.path.join(d, 'fixture-requests.jsonl')
            entries = [{'t': 5, 'path': '/radio/a.mp3', 'status': 100}, {'t': 6, 'path': '/radio/a.mp3', 'status': 200},
                       {'t': 20, 'path': '/radio/a.mp3', 'status': 100}, {'t': 21, 'path': '/fixtures.m3u', 'status': 200},
                       {'t': 900, 'path': '/radio/a.mp3', 'status': 200}, {'t': 901, 'path': '/radio/a.mp3', 'status': 100}]
            with open(path, 'w', encoding='utf-8') as handle:
                handle.write(''.join(json.dumps(e) + '\n' for e in entries))
            self.assertEqual(phase_d_long.radio_streams(path, 10), (2, 1))
            self.assertEqual(phase_d_long.radio_streams(os.path.join(d, 'absent.jsonl'), 0), (0, 0))


class PlanGuard(unittest.TestCase):
    def test_a_folder_started_with_another_plan_is_refused_before_any_device_step(self):
        with tempdir() as d:
            repo = d
            run_dir = os.path.join(repo, 'temp', 'S0025', 'long-x')
            os.makedirs(run_dir)
            phase_d_long.save_state(run_dir, {'plan': {'stopped_s': 3600.0, 'playing_s': 15120.0, 'debug': False}, 'segments': [], 'windows': {}})
            code, detail = phase_d_long.run_phase_d_long('emulator-0', 'x.apk', 'long-x', repo, 60.0, 60.0, 540)
            self.assertEqual(code, 2)
            self.assertIn('another plan', detail)


class HourWindowJudging(unittest.TestCase):
    def test_slope_over_hours_judged_against_a_short_control(self):
        budgets = {r['id']: r for r in evaluate.load_budgets(os.path.join(os.path.dirname(__file__), '..', '..', 'budgets.json'))}
        with tempdir() as d:
            seconds = [i * 30.0 for i in range(int(4.3 * 3600 / 30))]
            write_sampler_csv(os.path.join(d, 'SC-22-playing.csv'), seconds, {
                'pss_kib': series(seconds, 110000, per_hour=200, noise=300), 'threads': [60] * len(seconds),
                'fds': [120] * len(seconds), 'cache_kib': [100] * len(seconds), 'files_kib': [900] * len(seconds)})
            control = [i * 5.0 for i in range(36)]
            write_sampler_csv(os.path.join(d, 'control.csv'), control, {
                'pss_kib': series(control, 9000, noise=50), 'threads': [20] * 36, 'fds': [40] * 36})
            verdict = phase_d_long.judge_window('w', [budgets[i] for i in phase_d_long.PLAYING_ROWS], d, 'playing', 'playing')
            self.assertEqual(verdict['code'], 0, verdict)
            self.assertTrue(any(line.startswith('B-4b  OK') for line in verdict['rows']), verdict['rows'])

    def test_a_window_shorter_than_b4b_needs_is_undecided(self):
        budgets = {r['id']: r for r in evaluate.load_budgets(os.path.join(os.path.dirname(__file__), '..', '..', 'budgets.json'))}
        with tempdir() as d:
            seconds = [i * 30.0 for i in range(int(1.0 * 3600 / 30))]
            write_sampler_csv(os.path.join(d, 'SC-22-playing.csv'), seconds, {'pss_kib': series(seconds, 145000, noise=300)})
            verdict = phase_d_long.judge_window('w', [budgets['B-4b']], d, 'playing', 'playing')
            self.assertEqual(verdict['code'], 2)

    def test_control_warmup_lets_a_short_control_band_count(self):
        budgets = {r['id']: r for r in evaluate.load_budgets(os.path.join(os.path.dirname(__file__), '..', '..', 'budgets.json'))}
        with tempdir() as d:
            seconds = [i * 30.0 for i in range(240)]
            write_sampler_csv(os.path.join(d, 's.csv'), seconds, {'fds': [120 + t / 60.0 for t in seconds]})
            control = [i * 5.0 for i in range(36)]
            write_sampler_csv(os.path.join(d, 'c.csv'), control, {'fds': [40] * 36})
            inputs = evaluate.load_inputs(os.path.join(d, 's.csv'), os.path.join(d, 'c.csv'))
            without = evaluate.evaluate([budgets['B-5a']], inputs, 'playing', 300.0)[0]
            with_control = evaluate.evaluate([budgets['B-5a']], inputs, 'playing', 300.0, control_warmup_s=0.0)[0]
            self.assertEqual(without[1], evaluate.UNDECIDED)
            self.assertEqual(with_control[1], evaluate.OVER)


def _state(playing_points, end):
    points = [{'checkpoint': dict(p, window='playing', pid='5622', server_alive=True, crashes=[],
                                  streams={'open_now': 1})} for p in playing_points]
    return {'segments': points, 'events': {'setup': {}, 'start_playing': {}, 'finish': dict(
        end, streams={'opened_in_window': 0, 'open_now': 1}, codec_release_ms=1141.0)}}


class PlayedOnCheck(unittest.TestCase):
    """F-0025: a radio that alternates BUFFERING and PLAYING on a failing emulator sink plays on; PAUSED does not."""

    DUMP = ('Sessions Stack - have 1 sessions:\n  StreamsPlayer {package=' + phase_d_long.PACKAGE + '}\n'
            '    state=PlaybackState {state=%s(%d), position=0}\n')

    def played_on(self, state):
        return [c for c in phase_d_long.outcome_checks(state) if c['check'].startswith('the radio played on')][0]

    def test_buffering_and_playing_count_paused_does_not(self):
        self.assertEqual(phase_d_long.live_sessions(self.DUMP % ('BUFFERING', 6)), 1)
        self.assertEqual(phase_d_long.live_sessions(self.DUMP % ('PLAYING', 3)), 1)
        self.assertEqual(phase_d_long.live_sessions(self.DUMP % ('PAUSED', 2)), 0)
        self.assertEqual(phase_d_long.live_sessions('no sessions'), 0)

    def test_a_buffering_checkpoint_passes_with_the_hal_count_beside_it(self):
        state = _state([{'sessions': 1, 'live_sessions': 1}, {'sessions': 0, 'live_sessions': 1}],
                       {'sessions_at_end': 0, 'live_sessions_at_end': 1, 'hal_write_failures': 4970})
        result = self.played_on(state)
        self.assertTrue(result['ok'], result)
        self.assertIn('audio HAL write failures 4970', result['detail'])

    def test_a_paused_checkpoint_fails(self):
        state = _state([{'sessions': 1, 'live_sessions': 1}, {'sessions': 0, 'live_sessions': 0}],
                       {'sessions_at_end': 1, 'live_sessions_at_end': 1, 'hal_write_failures': 0})
        self.assertFalse(self.played_on(state)['ok'])

    def test_a_state_written_before_the_follow_up_is_judged_on_playing(self):
        state = _state([{'sessions': 1}, {'sessions': 0}], {'sessions_at_end': 1})
        self.assertFalse(self.played_on(state)['ok'])

    def test_hal_failures_are_counted_over_the_window_captures_only(self):
        with tempdir() as d:
            for name, lines in (('SC-22-playing.logcat-001.txt', 3), ('SC-22-playing.logcat-002.txt', 2), ('SC-22-stopped.logcat-001.txt', 7)):
                with open(os.path.join(d, name), 'wb') as handle:
                    handle.write(b'E audio_hw: pcmWrite: pcm_writei failed with I/O error\n' * lines + b'I other line\n')
            self.assertEqual(phase_d_long.hal_failures(d, 'playing'), 5)


if __name__ == '__main__':
    unittest.main()

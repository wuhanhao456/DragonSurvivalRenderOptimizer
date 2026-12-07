import pathlib, tempfile, unittest
from frame_gc import correlate, frames, gc_events


class FrameGcTest(unittest.TestCase):
    def write(self, folder, name, text):
        path = pathlib.Path(folder) / name; path.write_text(text); return path

    def test_long_frames_are_matched_to_overlapping_gc_pauses_only(self):
        with tempfile.TemporaryDirectory() as folder:
            # Frames end at 10, 20, 120 (100 ms frame), 130, 210 (80 ms frame) ms.
            raw = self.write(folder, 'players-12.csv', 'frame,elapsed_ns,duration_ns\n0,10000000,10000000\n1,20000000,10000000\n'
                             '2,120000000,100000000\n3,130000000,10000000\n4,210000000,80000000\n')
            gc = self.write(folder, 'players-12.gc.csv', 'collector,action,cause,start_ms,duration_ms\n'
                            '"G1 Young Generation","end of minor GC","G1 Evacuation Pause",40,70\n'
                            '"G1 Concurrent GC","end of concurrent GC pause","G1 Remark",400,15\n'
                            '"G1 Young Generation","end of minor GC","G1 Evacuation Pause",-50,5\n')
            result = correlate(frames(raw), gc_events(gc), threshold_ms=50)
            self.assertEqual(2, result['longFrames'])
            self.assertEqual(1, result['longFramesWithGc'])
            first, second = result['frames']
            self.assertEqual((2, 100.0, 70.0), (first['frame'], first['durationMs'], first['gcMs']))
            self.assertEqual('G1 Evacuation Pause', first['gc'][0]['cause'])
            self.assertEqual((4, []), (second['frame'], second['gc']))
            # Events outside the captured window (before 0 or after 210 ms) are not counted.
            self.assertEqual(1, result['gcEvents'])
            self.assertEqual({'events': 1, 'totalMs': 70.0, 'maxMs': 70.0}, result['gcByCollector']['G1 Young Generation / end of minor GC'])

    def test_millisecond_clock_tolerance(self):
        spans = [(0.0, 10.0), (10.0, 70.0)]
        near = [{'collector': 'G1 Young Generation', 'action': 'end of minor GC', 'cause': 'x', 'startMs': 71.5, 'durationMs': 3.0}]
        far = [dict(near[0], startMs=73.0)]
        self.assertEqual(1, correlate(spans, near)['longFramesWithGc'])
        self.assertEqual(0, correlate(spans, far)['longFramesWithGc'])


if __name__ == '__main__':
    unittest.main()

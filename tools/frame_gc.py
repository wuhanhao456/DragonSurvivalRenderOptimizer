"""Match long frames to JVM garbage-collector events recorded beside them (ProbeFrames: <scene>.csv + <scene>.gc.csv).

A frame spans [elapsed - duration, elapsed] on the frame timeline; GC events carry start/duration in wall-clock
milliseconds on the same timeline (millisecond resolution, so a small tolerance is applied). This attributes nothing
by itself: a long frame without an overlapping GC event points elsewhere (shader/chunk work, driver, OS).
"""
import argparse, collections, csv, json, pathlib

TOLERANCE_MS = 2.0


def frames(path):
    with open(path, newline='') as f:
        rows = list(csv.DictReader(f))
    if not rows or [int(r['frame']) for r in rows] != list(range(len(rows))): raise ValueError('Incomplete frame sequence')
    return [((int(r['elapsed_ns']) - int(r['duration_ns'])) / 1e6, int(r['elapsed_ns']) / 1e6) for r in rows]


def gc_events(path):
    with open(path, newline='') as f:
        return [{'collector': r['collector'], 'action': r['action'], 'cause': r['cause'],
                 'startMs': float(r['start_ms']), 'durationMs': float(r['duration_ms'])} for r in csv.DictReader(f)]


def correlate(frame_spans, events, threshold_ms=50.0, tolerance_ms=TOLERANCE_MS):
    end_of_capture = frame_spans[-1][1] if frame_spans else 0.0
    inside = [e for e in events if e['startMs'] + e['durationMs'] >= -tolerance_ms and e['startMs'] <= end_of_capture + tolerance_ms]
    long_frames = []
    for index, (start, end) in enumerate(frame_spans):
        if end - start <= threshold_ms: continue
        overlapping = [e for e in inside if e['startMs'] <= end + tolerance_ms and e['startMs'] + e['durationMs'] >= start - tolerance_ms]
        long_frames.append({'frame': index, 'startMs': round(start, 3), 'durationMs': round(end - start, 3),
                            'gcMs': sum(e['durationMs'] for e in overlapping),
                            'gc': [{k: e[k] for k in ('collector', 'action', 'cause', 'startMs', 'durationMs')} for e in overlapping]})
    groups = collections.defaultdict(lambda: {'events': 0, 'totalMs': 0.0, 'maxMs': 0.0})
    for e in inside:
        g = groups[e['collector'] + ' / ' + e['action']]
        g['events'] += 1; g['totalMs'] += e['durationMs']; g['maxMs'] = max(g['maxMs'], e['durationMs'])
    return {'thresholdMs': threshold_ms, 'capturedMs': round(end_of_capture, 3), 'longFrames': len(long_frames),
            'longFramesWithGc': sum(1 for f in long_frames if f['gc']), 'gcEvents': len(inside),
            'gcByCollector': dict(sorted(groups.items())), 'frames': long_frames}


def main():
    p = argparse.ArgumentParser()
    p.add_argument('frames', type=pathlib.Path, help='<scene>.csv written by ProbeFrames')
    p.add_argument('--gc', type=pathlib.Path, help='Defaults to <scene>.gc.csv beside the frames')
    p.add_argument('--threshold-ms', type=float, default=50.0)
    a = p.parse_args()
    gc = a.gc or a.frames.with_name(a.frames.stem + '.gc.csv')
    print(json.dumps(correlate(frames(a.frames), gc_events(gc), a.threshold_ms), indent=2))


if __name__ == '__main__':
    main()

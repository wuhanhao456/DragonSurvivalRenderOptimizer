package top.wu949.dsbr.optimizer.validation;

import javax.management.NotificationEmitter;
import javax.management.openmbean.CompositeData;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Garbage-collector events reported by the JVM while {@link ProbeFrames} captures a scene, so a long frame can be
 * matched to a GC pause without a profiler. Listeners only run on the JVM's notification thread; nothing is added
 * to the render thread. Times are wall-clock milliseconds relative to the frame timeline origin.
 */
final class ProbeGc {
    private record Event(long startEpochMs, long durationMs, String collector, String action, String cause) {}
    private static final String TYPE = "com.sun.management.gc.notification";
    private static final List<Event> events = new ArrayList<>();
    private static volatile boolean recording;
    private static boolean registered;

    private ProbeGc() {}

    static synchronized void begin() {
        events.clear();
        if (!registered) register();
        recording = true;
    }

    private static void register() {
        registered = true;
        long jvmStart = ManagementFactory.getRuntimeMXBean().getStartTime();
        for (var collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (!(collector instanceof NotificationEmitter emitter)) continue;
            emitter.addNotificationListener((notification, handback) -> {
                if (!recording || !TYPE.equals(notification.getType()) || !(notification.getUserData() instanceof CompositeData data)) return;
                var info = (CompositeData)data.get("gcInfo");
                var event = new Event(jvmStart + (long)info.get("startTime"), (long)info.get("duration"),
                        (String)data.get("gcName"), (String)data.get("gcAction"), (String)data.get("gcCause"));
                synchronized (ProbeGc.class) { if (recording) events.add(event); }
            }, null, null);
        }
    }

    /** Stops recording and writes {@code collector,action,cause,start_ms,duration_ms}; start is relative to {@code origin}. */
    static synchronized void save(Path path, Instant origin) throws IOException {
        recording = false;
        long zero = origin.toEpochMilli();
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write("collector,action,cause,start_ms,duration_ms\n");
            for (var e : events) writer.write(csv(e.collector) + "," + csv(e.action) + "," + csv(e.cause) + "," + (e.startEpochMs - zero) + "," + e.durationMs + "\n");
        }
        events.clear();
    }

    private static String csv(String value) { return '"' + (value == null ? "" : value.replace("\"", "\"\"")) + '"'; }
}

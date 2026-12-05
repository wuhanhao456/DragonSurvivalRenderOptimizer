package top.wu949.dsbr.optimizer;

import org.junit.jupiter.api.Test;
import top.wu949.dsbr.optimizer.diagnostics.Diagnostics;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class LongFramesTest {
    @Test void preservesBoundedSlowFrameEvidenceOutsideTheQuantileReservoir() {
        var diagnostics = new Diagnostics();
        diagnostics.frame(16);
        for (int i = 0; i < 40; i++) diagnostics.frame(100 + i);
        var snapshot = diagnostics.snapshot();
        var slow = (List<?>)snapshot.get("longFrames");
        assertEquals(32, slow.size());
        assertEquals(108d, ((Map<?, ?>)slow.getFirst()).get("intervalMs"));
        var last = (Map<?, ?>)slow.getLast();
        assertEquals(41L, last.get("frame"));
        assertTrue((long)last.get("observedAtEpochMs") > 0);
        assertEquals(41L, snapshot.get("frameSamples"));
    }

    @Test void resetClearsSlowFramesWithoutChangingAnExportedSnapshot() {
        var diagnostics = new Diagnostics();
        diagnostics.frame(545);
        var before = diagnostics.snapshot();
        diagnostics.reset();
        assertEquals(1, ((List<?>)before.get("longFrames")).size());
        assertTrue(((List<?>)diagnostics.snapshot().get("longFrames")).isEmpty());
    }
}

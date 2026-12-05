package top.wu949.dsbr.optimizer;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.junit.jupiter.api.Test;
import top.wu949.dsbr.optimizer.diagnostics.Diagnostics;
import top.wu949.dsbr.optimizer.mixin.GeoRendererMixin;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class CpuFallbackDiagnosticsTest {
    @Test void defaultCpuFallbackReplaysOriginalGeometryOnceWithoutPerBoneMeasurements() {
        var diagnostics = Diagnostics.INSTANCE;
        diagnostics.reset(); diagnostics.detailed(false);
        try {
            var calls = new AtomicInteger();
            Operation<Void> original = arguments -> {
                assertEquals(6, arguments.length);
                assertEquals(123, arguments[3]);
                assertEquals(456, arguments[4]);
                assertEquals(789, arguments[5]);
                calls.incrementAndGet(); return null;
            };
            new GeoRendererMixin() {}.beloong$cubes(null, null, null, 123, 456, 789, original);
            assertEquals(1, calls.get());
            assertTrue(((java.util.Map<?, ?>)diagnostics.snapshot().get("totals")).isEmpty());
        } finally { diagnostics.reset(); diagnostics.detailed(false); }
    }
}

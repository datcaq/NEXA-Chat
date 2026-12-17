package com.nexa.chat.feature.auth.session;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.nexa.chat.feature.auth.session.RotationGate.State.*;
import java.util.concurrent.*;

public class RotationGateTest {
    private final RotationGate gate = new RotationGate();

    @Test public void concurrentTriggersHaveOneOwner() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        Callable<Long> claim = () -> { start.await(3, TimeUnit.SECONDS); return gate.begin(); };
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<Long> a = threads.submit(claim), b = threads.submit(claim);
            assertTrue((a.get() > 0) ^ (b.get() > 0));
        } finally { threads.shutdownNow(); }
    }

    @Test public void offlineBeforeDispatchAllowsManualRetry() {
        assertTrue(gate.finish(gate.begin(), RotationGate.failure(false, false)));
        assertEquals(RETRY, gate.state);
        assertTrue(gate.begin() > 0);
    }

    @Test public void ambiguousServerFailureQuarantinesUntilLogout() {
        assertTrue(gate.finish(gate.begin(), RotationGate.failure(true, false)));
        assertEquals(UNCERTAIN, gate.state);
        assertEquals(-1, gate.begin());
        gate.retire();
        assertTrue(gate.begin() > 0);
    }

    @Test public void profileFailureAfterRotationAllowsNewTokenOnly() {
        assertEquals(RETRY, RotationGate.failure(true, true));
    }

    @Test public void logoutAndSwitchFenceOldResponse() {
        long a = gate.begin();
        gate.retire();
        long b = gate.begin();
        assertFalse(gate.finish(a, IDLE));
        assertTrue(gate.current(b));
        assertTrue(gate.finish(b, IDLE));
        assertFalse(gate.finish(b, IDLE));
    }
}

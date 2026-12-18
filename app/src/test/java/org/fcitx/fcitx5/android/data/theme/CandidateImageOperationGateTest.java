// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;

public class CandidateImageOperationGateTest {
    @Test public void laterResetWinsWhileOldImageIsStillBeingPrepared() throws Exception {
        CandidateImageOperationGate gate = new CandidateImageOperationGate();
        AtomicReference<String> current = new AtomicReference<>("old-image");
        long oldImport = gate.begin();
        CountDownLatch preparing = new CountDownLatch(1), finishPreparation = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> oldResult = worker.submit(() -> {
                preparing.countDown();
                if (!finishPreparation.await(5, TimeUnit.SECONDS)) throw new AssertionError("test timeout");
                return gate.commitIfCurrent(oldImport, () -> current.set("obsolete-import"));
            });
            assertTrue(preparing.await(5, TimeUnit.SECONDS));
            long reset = gate.begin();
            assertTrue(gate.commitIfCurrent(reset, () -> current.set("default")));
            finishPreparation.countDown();
            assertFalse(oldResult.get(5, TimeUnit.SECONDS));
            assertEquals("default", current.get());
        } finally { finishPreparation.countDown(); worker.shutdownNow(); }
    }

    @Test public void cancelledNewChoiceCannotPublishAnOlderImport() {
        CandidateImageOperationGate gate = new CandidateImageOperationGate();
        long oldImport = gate.begin();
        gate.begin(); // New picker is cancelled; it does not commit any replacement.
        assertFalse(gate.commitIfCurrent(oldImport, () -> fail("old import published")));
    }
}

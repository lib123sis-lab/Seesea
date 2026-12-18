/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.backup;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Cooperative in-process gate. Callbacks and FD lifetimes must actually acquire a permit.
 * Does not stop JNI, journal changes, block other processes, or prove restore completeness.
 */
public final class PersonalRestoreWriteGate {
    public static final PersonalRestoreWriteGate APP = new PersonalRestoreWriteGate();
    private final ThreadLocal<Integer> depth = ThreadLocal.withInitial(() -> 0);
    private int handles;
    private Pending pending;

    @FunctionalInterface public interface Action<T> { T run() throws Exception; }

    public <T> T withWriter(Action<T> action) throws Exception {
        int previous = depth.get();
        // A reserved restore drains entire admitted synchronous operations, including nested work.
        if (previous > 0) {
            depth.set(previous + 1);
            try { return action.run(); } finally { depth.set(previous); }
        }
        try (Permit ignored = openHandle()) {
            depth.set(1);
            try { return action.run(); } finally { depth.remove(); }
        }
    }

    /** For externally held file descriptors: close the permit in the descriptor's close callback. */
    public synchronized Permit openHandle() throws IOException {
        if (pending != null) throw new IOException("个人数据恢复正在进行，请稍后重试");
        handles++;
        return new Permit();
    }

    public final class Permit implements AutoCloseable {
        private boolean closed;
        private Permit() { }
        public void requireHeldBy(PersonalRestoreWriteGate expected) throws IOException {
            synchronized (PersonalRestoreWriteGate.this) {
                if (expected != PersonalRestoreWriteGate.this || closed)
                    throw new IOException("个人数据操作凭据已失效");
            }
        }
        @Override public void close() {
            synchronized (PersonalRestoreWriteGate.this) {
                if (closed) return;
                closed = true; handles--;
                PersonalRestoreWriteGate.this.notifyAll();
            }
        }
    }

    public synchronized Pending reserveRestore() throws IOException {
        if (pending != null || depth.get() != 0)
            throw new IOException("已有个人数据操作正在恢复，或当前操作不能等待自身完成");
        pending = new Pending();
        return pending;
    }

    public final class Pending {
        private boolean leased;
        private Pending() { }
        private void requireCurrent() throws IOException {
            if (pending != this || leased) throw new IOException("恢复预留已失效或已交付");
        }
        /** Wait only on an IO thread, without holding native/store locks. Timeout retains reservation. */
        public Lease awaitQuiescent(long timeoutMillis) throws IOException, InterruptedException, TimeoutException {
            if (timeoutMillis <= 0 || timeoutMillis > 60000) throw new IllegalArgumentException("Invalid drain timeout");
            if (depth.get() != 0) throw new IOException("不能在个人数据写入操作内等待恢复");
            final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
            synchronized (PersonalRestoreWriteGate.this) {
                if (Thread.interrupted()) throw new InterruptedException();
                requireCurrent();
                while (handles != 0) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) throw new TimeoutException("请关闭正在编辑个人数据的文件后重试");
                    TimeUnit.NANOSECONDS.timedWait(PersonalRestoreWriteGate.this, remaining);
                    requireCurrent();
                }
                leased = true;
                return new Lease(this);
            }
        }
        /** Safe only before a lease has been handed out: no restore writes have been authorized. */
        public void cancelBeforeApply() throws IOException {
            synchronized (PersonalRestoreWriteGate.this) {
                requireCurrent(); pending = null;
                PersonalRestoreWriteGate.this.notifyAll();
            }
        }
    }

    public final class Lease {
        private final Pending owner;
        private Lease(Pending owner) { this.owner = owner; }
        public void requireHeld() throws IOException {
            synchronized (PersonalRestoreWriteGate.this) {
                if (pending != owner || !owner.leased || handles != 0)
                    throw new IOException("个人数据恢复停写凭据已失效");
            }
        }
        public void releaseAfterVerification() throws IOException {
            synchronized (PersonalRestoreWriteGate.this) {
                requireHeld(); pending = null;
                PersonalRestoreWriteGate.this.notifyAll();
            }
        }
    }
}

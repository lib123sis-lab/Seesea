// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Native-engine pause ownership only. Serialize engine starts against reserve(),
 * drain outside the startup lock, and gate EVERY start/native-dispatch entrypoint.
 * This does not stop preference, database, theme or dictionary-download writers.
 * Failed save/stop stays blocked; no caller receives permission to modify files.
 */
public final class NativeRestorePause {
    public enum State { STARTING, READY, STOPPING, STOPPED }
    public interface Engine {
        State state();
        void save() throws IOException;
        void stop() throws IOException;
    }

    private final Engine engine;
    private final AtomicBoolean held = new AtomicBoolean();
    private Lease owner;
    private Pending pending;
    private int activeCalls;

    public NativeRestorePause(Engine engine) { this.engine = Objects.requireNonNull(engine); }

    // Must not wait on the pause monitor: native save/stop may invoke callbacks
    // that need to inspect this flag before the stopping thread can return.
    public boolean allowsStartup() { return !held.get(); }

    public Lease pause() throws IOException { return reserve().awaitStopped(); }

    /** Reserve while holding the daemon startup lock; drain outside that lock. */
    public synchronized Pending reserve() throws IOException {
        if (held.get()) throw new IOException("已有原生恢复停机任务，禁止重入");
        State before = engine.state();
        if (before != State.READY && before != State.STOPPED)
            throw new IOException("输入引擎正在启动或停止，请稍后重试");
        held.set(true);
        pending = new Pending(before);
        return pending;
    }

    /** Native work owns a permit until its complete suspend operation returns. */
    public synchronized CallPermit tryEnterCall() {
        if (held.get()) return null;
        activeCalls++;
        return new CallPermit();
    }

    public final class CallPermit implements AutoCloseable {
        private boolean closed;
        private CallPermit() { }
        @Override public void close() {
            synchronized (NativeRestorePause.this) {
                if (closed) return;
                closed = true;
                activeCalls--;
                NativeRestorePause.this.notifyAll();
            }
        }
    }

    public final class Pending {
        private final State before;
        private boolean entered;
        private Pending(State before) { this.before = before; }
        public Lease awaitStopped() throws IOException {
            synchronized (NativeRestorePause.this) {
                if (pending != this || entered) throw new IOException("恢复停机申请已失效");
                entered = true;
                while (activeCalls != 0) {
                    try { NativeRestorePause.this.wait(); }
                    catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("等待原生操作结束时被中断，保留停机阻断", e);
                    }
                }
            }
            // No daemon lock or pause monitor while invoking JNI/lifecycle callbacks.
            if (before == State.READY) {
                if (engine.state() != State.READY) throw new IOException("等待期间引擎状态已改变");
                engine.save();
                if (engine.state() != State.READY)
                    throw new IOException("保存期间引擎状态已改变，禁止恢复写入");
                engine.stop();
            }
            synchronized (NativeRestorePause.this) {
                if (engine.state() != State.STOPPED)
                    throw new IOException("输入引擎尚未完全停止，禁止恢复写入");
                owner = new Lease();
                pending = null;
                return owner;
            }
        }
    }

    public synchronized void releaseAfterVerification(Lease lease) throws IOException {
        if (lease == null || owner != lease) throw new IOException("恢复停机凭据不属于当前引擎");
        lease.releaseAfterVerification();
    }

    public final class Lease {
        private Lease() { }

        /** Suitable for the existing file transaction's quiescence callback. */
        public void requireStopped() throws IOException {
            synchronized (NativeRestorePause.this) {
                if (!held.get() || owner != this || engine.state() != State.STOPPED)
                    throw new IOException("恢复停机凭据已失效或引擎仍在运行");
            }
        }

        /**
         * Trusted owner must verify commit/rollback files and persistent journal
         * first. Never call automatically in finally after a failed transaction.
         * Daemon adapter serializes this with resuming registered clients.
         */
        public void releaseAfterVerification() throws IOException {
            synchronized (NativeRestorePause.this) {
                requireStopped();
                owner = null;
                held.set(false);
            }
        }
    }
}

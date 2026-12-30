// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicInteger;

/** One serial owner for model creation/run/close, including rapid hide/reopen. */
public final class RecognitionWorker<M extends AutoCloseable> {
    public enum ResourceState { EMPTY, LOADING, READY, RUNNING, CLOSING, CLOSE_FAILED }
    private static final ThreadLocal<BooleanSupplier> currentJob = new ThreadLocal<>();
    /** Check between native passes, even if the native call consumed an interrupt. */
    public static void checkCurrentJob() {
        BooleanSupplier gate = currentJob.get();
        if (gate != null && !gate.getAsBoolean()) throw new CancellationException("Obsolete handwriting job");
    }
    /** Intermediate results need the same delivery-time guard as the final result. */
    public static Runnable guardedCallback(Runnable callback) {
        BooleanSupplier gate = currentJob.get();
        if (gate == null) throw new IllegalStateException("No handwriting job");
        return () -> { if (gate.getAsBoolean()) callback.run(); };
    }
    public interface Factory<M> { M create() throws Exception; }
    public interface Job<M,R> { R run(M model) throws Exception; }
    private final Factory<M> factory;
    private final Executor callbacks;
    private final Consumer<Throwable> lifecycleError;
    private final ThreadPoolExecutor executor=new ThreadPoolExecutor(0,1,1,TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(),r->{Thread t=new Thread(r,"HandwritingRecognition");t.setDaemon(true);return t;});
    // model is touched exclusively by the serial executor. All control methods run on the UI thread.
    private M model;
    private volatile ResourceState phase=ResourceState.EMPTY;
    private volatile Throwable closeFailure;
    private final AtomicInteger pendingCloses=new AtomicInteger();
    private Future<?> task;
    private volatile long epoch;
    private volatile boolean active;
    public RecognitionWorker(Factory<M> factory,Executor callbackExecutor) {
        this(factory,callbackExecutor,Throwable::printStackTrace);
    }
    public RecognitionWorker(Factory<M> factory,Executor callbackExecutor,Consumer<Throwable> lifecycleError) {
        this.factory=factory;this.callbacks=callbackExecutor;this.lifecycleError=lifecycleError;
    }
    public void activate() {active=true;}
    public ResourceState resourceState() {
        return pendingCloses.get()>0 ? ResourceState.CLOSING : phase;
    }
    public <R> void submit(Job<M,R> job,Consumer<R> success,Consumer<Throwable> error) {
        cancelPending();
        if(!active)return;
        final long token=epoch;
        task=executor.submit(()->{
            final R value;
            try {
                currentJob.set(()->current(token));
                if(!current(token))return;
                if(closeFailure!=null)throw new IllegalStateException("Previous handwriting model did not close; retry release before recognition",closeFailure);
                if(model==null){phase=ResourceState.LOADING;model=factory.create();}
                if(!current(token))return;
                phase=ResourceState.RUNNING;
                value=job.run(model);
            } catch(Exception|LinkageError|OutOfMemoryError failure) {
                // submit() stores uncaught errors in a Future that nobody awaits.
                // A failed model allocation must complete the current UI request too.
                if(current(token))callbacks.execute(()->{if(current(token))error.accept(failure);});
                return;
            } finally {
                phase=closeFailure!=null ? ResourceState.CLOSE_FAILED : model==null ? ResourceState.EMPTY : ResourceState.READY;
                currentJob.remove();
            }
            // Do not report an exception from an inline success callback as a second result.
            if(current(token))callbacks.execute(()->{if(current(token))success.accept(value);});
        });
    }
    private boolean current(long token) {return active && epoch==token;}
    public void cancelPending() {
        epoch++;
        if(task!=null){task.cancel(true);task=null;}
        executor.purge(); // Never clear queued close operations.
    }
    public void release() {
        // Repeated hide/trim notifications must not restart the idle executor. A failed close
        // retains its model and must still accept an explicit retry.
        if (!active && (pendingCloses.get() > 0 || phase == ResourceState.EMPTY)) return;
        active=false;
        cancelPending();
        pendingCloses.incrementAndGet();
        executor.execute(()->{
            try {
                if(model!=null){
                    try{model.close();model=null;closeFailure=null;}
                    catch(Exception|LinkageError failure){closeFailure=failure;lifecycleError.accept(failure);}
                }
            } finally {
                phase=closeFailure!=null ? ResourceState.CLOSE_FAILED : model==null ? ResourceState.EMPTY : ResourceState.READY;
                pendingCloses.decrementAndGet();
            }
        });
    }
}

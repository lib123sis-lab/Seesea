import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker;

public final class RecognitionWorkerTest {
    static final class Model implements AutoCloseable {
        final AtomicInteger live; final CountDownLatch closed;
        volatile boolean running;
        Model(AtomicInteger live,CountDownLatch closed) {this.live=live;this.closed=closed; if(live.incrementAndGet()!=1)throw new AssertionError("Overlapping model sessions");}
        public void close() {RecognitionWorker.checkCurrentJob();if(running)throw new AssertionError("Closed during inference");live.decrementAndGet();closed.countDown();}
    }
    static void await(CountDownLatch latch) throws Exception {if(!latch.await(3,TimeUnit.SECONDS))throw new AssertionError("Timed out");}
    private static Runnable next(LinkedBlockingQueue<Runnable> queue) throws Exception {
        Runnable action=queue.poll(3,TimeUnit.SECONDS);
        if(action==null)throw new AssertionError("Recognition callback never arrived");
        return action;
    }

    private static void memoryFailure(boolean duringLoad) throws Exception {
        LinkedBlockingQueue<Runnable> callbacks=new LinkedBlockingQueue<>();
        AtomicInteger live=new AtomicInteger(), failures=new AtomicInteger(), successes=new AtomicInteger();
        CountDownLatch closed=new CountDownLatch(1);
        AtomicBoolean first=new AtomicBoolean(true);
        OutOfMemoryError simulated=new OutOfMemoryError("simulated model allocation");
        RecognitionWorker<Model> worker=new RecognitionWorker<>(()->{
            if(duringLoad && first.getAndSet(false))throw simulated;
            return new Model(live,closed);
        },callbacks::add);
        worker.activate();
        worker.submit(model->{
            if(duringLoad)throw new AssertionError("Failed load still ran the job");
            throw simulated;
        },r->successes.incrementAndGet(),failure->{
            if(failure!=simulated)throw new AssertionError("Lost allocation error",failure);
            failures.incrementAndGet();
        });
        next(callbacks).run();
        if(failures.get()!=1 || successes.get()!=0)throw new AssertionError("Expected one allocation failure");
        worker.submit(model->"retry",r->successes.incrementAndGet(),failure->failures.incrementAndGet());
        next(callbacks).run();
        if(failures.get()!=1 || successes.get()!=1)throw new AssertionError("Retry did not recover");
        worker.submit(model->{throw simulated;},r->successes.incrementAndGet(),failure->failures.incrementAndGet());
        Runnable obsolete=next(callbacks);
        worker.release();
        obsolete.run();
        await(closed);
        if(failures.get()!=1 || successes.get()!=1 || live.get()!=0 || !callbacks.isEmpty())
            throw new AssertionError("Released allocation failure escaped or model leaked");
    }

    public static void main(String[] args) throws Exception {
        memoryFailure(true);
        memoryFailure(false);
        System.out.println("RecognitionWorker: model load and run allocation failures, single delivery, retry and release passed");
        AtomicInteger live=new AtomicInteger(), stale=new AtomicInteger(), errors=new AtomicInteger(), obsoletePasses=new AtomicInteger();
        LinkedBlockingQueue<Runnable> callbacks=new LinkedBlockingQueue<>();
        CountDownLatch closed=new CountDownLatch(2), entered=new CountDownLatch(1), finish=new CountDownLatch(1), second=new CountDownLatch(1);
        RecognitionWorker<Model> worker=new RecognitionWorker<>(()->new Model(live,closed),callbacks::add);
        worker.activate();
        worker.submit(model->{model.running=true;entered.countDown();while(true){try{finish.await();break;}catch(InterruptedException ignored){}}model.running=false;
            // Native work can consume the interrupt; cancellation must still stop the next pass.
            Thread.interrupted();RecognitionWorker.checkCurrentJob();obsoletePasses.incrementAndGet();return "stale";
        },r->stale.incrementAndGet(),e->errors.incrementAndGet());
        await(entered);
        worker.release(); // A non-interruptible native call must finish before close.
        if(live.get()!=1)throw new AssertionError("Premature close");
        worker.activate();
        worker.submit(model->{second.countDown();return "fresh";},r->{if(!r.equals("fresh"))throw new AssertionError();},e->errors.incrementAndGet());
        finish.countDown();await(second);
        Runnable fresh=callbacks.poll(3,TimeUnit.SECONDS);if(fresh==null)throw new AssertionError("Missing fresh result");fresh.run();
        if(stale.get()!=0 || errors.get()!=0)throw new AssertionError("Stale callback escaped");
        if(obsoletePasses.get()!=0)throw new AssertionError("Cancelled native job started another inference pass");
        RecognitionWorker.checkCurrentJob(); // No task token may leak onto the caller thread.
        CountDownLatch queued=new CountDownLatch(1);
        worker.submit(model->{callbacks.add(RecognitionWorker.guardedCallback(stale::incrementAndGet));queued.countDown();return "stale-ui";},r->stale.incrementAndGet(),e->errors.incrementAndGet());
        await(queued);
        Runnable ui=callbacks.poll(3,TimeUnit.SECONDS);if(ui==null)throw new AssertionError("Missing queued callback");
        Runnable finalUi=callbacks.poll(3,TimeUnit.SECONDS);if(finalUi==null)throw new AssertionError("Missing final callback");worker.cancelPending();ui.run();finalUi.run();
        if(stale.get()!=0)throw new AssertionError("Callback must recheck cancellation on UI thread");
        worker.release();await(closed);
        if(live.get()!=0)throw new AssertionError("Session leak");
        System.out.println("RecognitionWorker: serialized close/reopen, native-pass cancellation despite cleared interrupt, token cleanup, stale worker/UI callbacks passed");
    }
}

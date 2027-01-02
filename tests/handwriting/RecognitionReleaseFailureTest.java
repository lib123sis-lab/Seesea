// SPDX-License-Identifier: LGPL-2.1-or-later
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker;

public final class RecognitionReleaseFailureTest {
    static void await(CountDownLatch latch) throws Exception {
        if(!latch.await(3,TimeUnit.SECONDS))throw new AssertionError("Timed out");
    }
    public static void main(String[] args) throws Exception {
        AtomicInteger created=new AtomicInteger(),closes=new AtomicInteger(),runs=new AtomicInteger();
        CountDownLatch ready=new CountDownLatch(1),failed=new CountDownLatch(1),result=new CountDownLatch(1),closed=new CountDownLatch(1);
        RecognitionWorker<AutoCloseable> worker=new RecognitionWorker<>(()->{
            created.incrementAndGet();return ()->{if(closes.incrementAndGet()==1)throw new Exception("fixture close failure");closed.countDown();};
        },Runnable::run,error->failed.countDown());
        worker.activate();worker.submit(model->"ready",value->ready.countDown(),error->{throw new AssertionError(error);});await(ready);
        worker.release();await(failed);
        RecognitionResourceStateTest.state(worker,RecognitionWorker.ResourceState.CLOSE_FAILED);
        worker.activate();worker.submit(model->{runs.incrementAndGet();return "unsafe";},value->result.countDown(),error->result.countDown());await(result);
        if(created.get()!=1 || runs.get()!=0)throw new AssertionError("Close failure lost the live model or allowed reuse/replacement");
        worker.release();await(closed);
        RecognitionResourceStateTest.state(worker,RecognitionWorker.ResourceState.EMPTY);
        if(closes.get()!=2)throw new AssertionError("Retained model was not retried");
        System.out.println("Recognition release failure: retain owner, block reuse/replacement, explicit release retry passed");
    }
}

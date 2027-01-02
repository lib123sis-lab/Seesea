// SPDX-License-Identifier: LGPL-2.1-or-later
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker;
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker.ResourceState;

public final class RecognitionResourceStateTest {
    static void await(CountDownLatch latch) throws Exception {if(!latch.await(3,TimeUnit.SECONDS))throw new AssertionError("Timed out");}
    static void state(RecognitionWorker<?> worker,ResourceState expected) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while(worker.resourceState()!=expected && System.nanoTime()<deadline)Thread.sleep(1);
        if(worker.resourceState()!=expected)throw new AssertionError("Expected "+expected+" got "+worker.resourceState());
    }
    public static void main(String[] args) throws Exception {
        CountDownLatch loading=new CountDownLatch(1),allowLoad=new CountDownLatch(1),closing=new CountDownLatch(1),allowClose=new CountDownLatch(1);
        AtomicInteger runs=new AtomicInteger();
        RecognitionWorker<AutoCloseable> worker=new RecognitionWorker<>(()->{
            loading.countDown();for(;;)try{allowLoad.await();break;}catch(InterruptedException ignored){}
            return ()->{closing.countDown();allowClose.await();};
        },Runnable::run);
        state(worker,ResourceState.EMPTY);worker.activate();
        worker.submit(model->{runs.incrementAndGet();return "unused";},value->{throw new AssertionError("Stale callback");},error->{throw new AssertionError(error);});
        await(loading);state(worker,ResourceState.LOADING);
        worker.release();state(worker,ResourceState.CLOSING);
        allowLoad.countDown();await(closing);state(worker,ResourceState.CLOSING);
        allowClose.countDown();state(worker,ResourceState.EMPTY);
        if(runs.get()!=0)throw new AssertionError("Cancelled load proceeded to inference");
        System.out.println("Recognition resource state: empty/loading/queued-close/closing/empty; no inference after cancelled load passed");
    }
}

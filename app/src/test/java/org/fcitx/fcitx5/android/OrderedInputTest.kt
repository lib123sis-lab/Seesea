package org.fcitx.fcitx5.android
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.fcitx.fcitx5.android.input.voice.OrderedInput
import org.junit.Assert.*
import org.junit.Test
class OrderedInputTest {
 @Test fun earlierTypingFinishesBeforeInsertionCheck()= runBlocking {
  val queue=Channel<Job>(Channel.UNLIMITED); val worker=launch { for(job in queue){job.start();job.join()} }
  val release=CompletableDeferred<Unit>();var composing=false
  val typing=launch(start=CoroutineStart.LAZY){release.await();composing=true};queue.send(typing)
  val insertion=async { runCatching { OrderedInput.await<Unit,Unit>({ block -> launch(start=CoroutineStart.LAZY){block(Unit)}.also {queue.trySend(it)} }) { check(!composing){"finish composition"} } } }
  yield();assertFalse(insertion.isCompleted);release.complete(Unit)
  assertTrue(insertion.await().isFailure);queue.close();worker.join()
 }
 @Test fun successAndOperationFailureAreReturned()=runBlocking {
  val post:(suspend Unit.()->Unit)->Job={block->launch{block(Unit)}}
  assertEquals("ready",OrderedInput.await<Unit,String>(post){"ready"})
  assertTrue(runCatching{OrderedInput.await<Unit,Unit>(post){error("blocked")}}.isFailure)
 }
 @Test fun cancellationBeforeQueuedOperationDoesNotRunIt()=runBlocking {
  var ran=false;var queued:Job?=null
  val started=CompletableDeferred<Unit>()
  val caller=launch { OrderedInput.await<Unit,Unit>({block->launch(start=CoroutineStart.LAZY){block(Unit)}.also {queued=it;started.complete(Unit)}}){ran=true} }
  started.await();caller.cancelAndJoin();assertFalse(ran);assertTrue(queued!!.isCancelled)
 }
}

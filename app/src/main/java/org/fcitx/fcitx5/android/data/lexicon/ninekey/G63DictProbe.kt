package org.fcitx.fcitx5.android.data.lexicon.ninekey

import android.os.Debug
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.BuildConfig

/** Only entered from an already-authorized fixture NineKeyLocalProbe on its own thread. */
internal object G63DictProbe {
    private val slot = ThreadLocal<Sample?>()
    @Volatile private var enabled = false
    fun current(): Sample? = if (BuildConfig.DEBUG && enabled) slot.get() else null
    fun begin(id: Int): Sample {
        val sample = Sample(id)
        slot.set(sample)
        enabled = true
        return sample
    }
    fun finish(sample: Sample) {
        if (slot.get() !== sample) return
        slot.remove()
        enabled = false
        sample.report()
    }
    const val READ=0; const val SECTION=1; const val KEYS=2; const val POOL=3
    const val ESTIMATE=4; const val SCAN=5; const val SORT=6; const val SELECT=7
    const val LOCK=8
    private val labels=arrayOf("read","sections","keys","pool","estimate","scan","sort","select","lockWait")
    internal data class Stamp(val wall: Long, val cpu: Long)
    internal class Sample(private val id: Int) {
        private val wall=LongArray(labels.size); private val cpu=LongArray(labels.size); private val calls=IntArray(labels.size)
        var hit=0; var miss=0; var absent=0; var degraded=0; var scanned=0; var hits=0
        var assetReads=0; var fileReads=0; var textReads=0
        private var cpuKnown=true
        fun stamp(): Stamp = Stamp(System.nanoTime(), Debug.threadCpuTimeNanos())
        fun stop(stage:Int, start:Stamp?) {
            if(start==null)return
            val endCpu=Debug.threadCpuTimeNanos()
            wall[stage]+=(System.nanoTime()-start.wall).coerceAtLeast(0)
            if(start.cpu>=0 && endCpu>=start.cpu) cpu[stage]+=endCpu-start.cpu else cpuKnown=false
            calls[stage]++
        }
        fun report() {
            val timings=labels.indices.joinToString(" ") { "${labels[it]}=${calls[it]}:${wall[it]/1000}:${cpu[it]/1000}" }
            FixtureTimingTrace.log("G63Probe", "dict id=$id cpuKnown=${if(cpuKnown) 1 else 0} hit=$hit miss=$miss absent=$absent degraded=$degraded asset=$assetReads file=$fileReads text=$textReads scanned=$scanned hits=$hits $timings")
        }
    }
}

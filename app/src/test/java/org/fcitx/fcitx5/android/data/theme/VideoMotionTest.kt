// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class VideoMotionTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun identicalVideoSourcesReuseOneFileButNotDistinctSources() {
        val source = dir.newFile().apply { writeText("frame one") }
        val output = dir.newFolder()
        val first = SharedVideoSource.store(source, output)
        assertEquals(first, SharedVideoSource.store(source, output))
        assertTrue(SharedVideoSource.shared(first.name))
        assertEquals(1, output.listFiles()!!.size)
        source.writeText("frame two")
        assertNotEquals(first, SharedVideoSource.store(source, output))
        assertEquals("frame one", first.readText())
    }

    @Test fun translationIsCompensatedAndFadesAtRest() {
        val motion = VideoMotion()
        fun frame(x: Int) = IntArray(VideoMotion.W * VideoMotion.H) {
            (((it - x) * 61) and 255) * 0x010101
        }
        motion.sample(frame(0))
        motion.sample(frame(1))
        assertTrue(motion.x < 0f)
        assertTrue(motion.x > -.025f)
        repeat(15) { motion.sample(frame(1)) }
        assertEquals(0f, motion.x, .0001f)
    }
}

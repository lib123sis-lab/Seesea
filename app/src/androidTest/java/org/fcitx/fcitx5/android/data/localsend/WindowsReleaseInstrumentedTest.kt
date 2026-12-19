// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class WindowsReleaseInstrumentedTest {
    @Test fun downloadOnRequest() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verifyWindowsDownload") == "true")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("release", ".part", ctx.cacheDir)
        try {
            val release = runBlocking(Dispatchers.IO) {
                WindowsRelease.fetch(file) { line, percent ->
                    if (percent % 10 == 0) android.util.Log.i("WindowsReleaseTest", "source=$line percent=$percent")
                }
            }
            assertEquals(release.size, file.length())
        } finally {
            file.delete()
        }
    }
}

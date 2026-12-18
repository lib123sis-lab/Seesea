// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.content.Intent
import androidx.navigation.fragment.NavHostFragment
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.ComponentLinkFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class LocalSendAndroidPeersInstrumentedTest {
    @Test
    fun longFailureRemainsReadableInTheTransferDialog() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val screen = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_RUN)
                .putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, SettingsRoute.ComponentLink)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MainActivity
        val detail = (1..40).joinToString("\n") { "Transfer diagnostic line $it" } +
            "\nEnd of transfer diagnostics"
        try {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val host = screen.supportFragmentManager.fragments.filterIsInstance<NavHostFragment>().single()
                host.childFragmentManager.executePendingTransactions()
                val page = host.childFragmentManager.primaryNavigationFragment as ComponentLinkFragment
                // Reach the same internal presentation entry point used by both settings pages.
                Class.forName("org.fcitx.fcitx5.android.ui.main.settings.LocalSendTransferFeedbackKt")
                    .getMethod("showLocalSendFileFeedback", androidx.fragment.app.Fragment::class.java,
                        LocalSendSender.Result::class.java)
                    .invoke(null, page, LocalSendSender.Result(0, 1, false, IOException(detail)))
            }
            instrumentation.waitForIdleSync()
            val automation = instrumentation.uiAutomation
            val deadline = android.os.SystemClock.uptimeMillis() + 5_000L
            var fullMessageVisible = false
            do {
                val roots = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("End of transfer diagnostics").orEmpty()
                fullMessageVisible = roots.any { node -> node.text?.toString() == detail }
                if (!fullMessageVisible) android.os.SystemClock.sleep(100)
            } while (!fullMessageVisible && android.os.SystemClock.uptimeMillis() < deadline)
            assertTrue("Dialog should keep the complete error text", fullMessageVisible)
        } finally {
            instrumentation.runOnMainSync { screen.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun sameBuildTransfersBothWaysAndRejectsWrongFingerprint() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File.createTempFile("v058-tls-peers-", ".tmp", context.cacheDir)
        check(root.delete() && root.mkdir())
        val leftIdentity = SelfSignedCertificate.generate("Android test peer left")
        val rightIdentity = SelfSignedCertificate.generate("Android test peer right")
        fun device(identity: SelfSignedCertificate.Identity, port: Int) = LocalSendProtocol.Device(
            alias = "Android test peer",
            version = LocalSendProtocol.PROTOCOL_VERSION,
            deviceModel = "Android test",
            deviceType = "mobile",
            fingerprint = identity.fingerprint,
            port = port,
            protocol = "https",
            host = "127.0.0.1",
            announce = false,
        )
        val leftOutput = root.resolve("left")
        val rightOutput = root.resolve("right")
        var leftPort = 0
        var rightPort = 0
        val leftServer = LocalSendServer(leftIdentity, { device(leftIdentity, leftPort) }, leftOutput, confirm = { true })
        val rightServer = LocalSendServer(rightIdentity, { device(rightIdentity, rightPort) }, rightOutput, confirm = { true })

        try {
            leftPort = leftServer.start(0)
            rightPort = rightServer.start(0)
            val left = device(leftIdentity, leftPort)
            val right = device(rightIdentity, rightPort)
            val fixture = root.resolve("fixture.bin").apply {
                writeBytes(ByteArray(131_073) { (it * 31).toByte() })
            }
            assertThrows(IOException::class.java) {
                LocalSendSender.send(
                    right.copy(fingerprint = left.fingerprint), left, listOf(fixture), identity = leftIdentity,
                )
            }
            assertTrue(rightOutput.list().orEmpty().isEmpty())
            assertEquals(
                LocalSendSender.Result(1, 0, false),
                LocalSendSender.send(right, left, listOf(fixture), identity = leftIdentity),
            )
            assertEquals(
                LocalSendSender.Result(1, 0, false),
                LocalSendSender.send(left, right, listOf(fixture), identity = rightIdentity),
            )
            assertArrayEquals(fixture.readBytes(), leftOutput.resolve(fixture.name).readBytes())
            assertArrayEquals(fixture.readBytes(), rightOutput.resolve(fixture.name).readBytes())
        } finally {
            leftServer.stop()
            rightServer.stop()
            check(root.deleteRecursively())
        }
    }
}


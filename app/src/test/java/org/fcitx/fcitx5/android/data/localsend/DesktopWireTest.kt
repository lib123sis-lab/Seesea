// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.*
import org.junit.Test

class DesktopWireTest {
    @Test fun desktopAndPhoneReadTheSameUploadTickets() {
        val rows = java.io.File("../desktop/clipboard-sync/standalone/localsend-tickets.tsv").readLines()
        assertTrue(rows.size >= 2)
        for (row in rows) {
            val (id, token, payload) = row.split('\t')
            val ticket = requireNotNull(LocalSendProtocol.PrepareUploadResponse.parse(payload))
            assertEquals(token, ticket.fileTokens[id])
        }
    }

    @Test fun confirmationDoesNotApplyToUploadOrCancel() {
        val policy = LocalSendProtocol.Confirmation
        assertTrue(policy.required("/prepare-upload?pin=123"))
        assertTrue(policy.required("/text"))
        assertFalse(policy.required("/upload?name=/text"))
        assertFalse(policy.required("/cancel"))
        assertTrue(policy.TIMEOUT_MS > policy.SECONDS * 1000)
        assertEquals(listOf(403, 408, 409), (200..599).filter(policy::refused))
    }
}

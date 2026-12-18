// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class UserDictImportInstrumentedTest {
    @Test
    fun importsOnlyEligibleRowsIntoAnIsolatedAndroidPreference() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        // An instrumentation-only context has no Application. A unique preference in the
        // target application exercises its real adapter without opening the user's dictionary.
        val preferenceName = "e6-dictionary-fixture-${UUID.randomUUID()}"
        val storage = SharedPreferencesUserDictStorage(app, preferenceName)
        try {
            val store = UserDictStore(storage)
            val original = store.add("行家", "Hangjia", 15).getOrThrow()
            val invalidWeight = UserDictEntry("验收词", "yanshouci", 0)
            val valid = UserDictEntry(" 验收词 ", " YANSHOUCI ", 41)
            val repeated = UserDictEntry("验收词", "yanshouci", 55)
            val otherCode = UserDictEntry("行家", "xingjia", 70)

            val result = store.importEntries(listOf(invalidWeight, valid, repeated, otherCode))

            assertEquals(listOf(UserDictEntry("验收词", "yanshouci", 41), otherCode), result.imported)
            assertEquals(listOf(invalidWeight to UserDictError.WEIGHT_OUT_OF_RANGE), result.legacySkipped)
            assertEquals(listOf(repeated), result.skipped.map { it.first })
            assertEquals(2, result.skippedCount)
            val reloaded = UserDictStore(SharedPreferencesUserDictStorage(app, preferenceName))
            assertEquals(original, reloaded.find("行家", "hangjia"))
            assertEquals(otherCode, reloaded.find("行家", "xingjia"))
            assertEquals(result.imported.first(), reloaded.find("验收词"))

            val rankerStorage = object : UserCandidateRanker.Storage {
                private var payload: String? = null
                override fun read() = payload
                override fun write(content: String) { payload = content }
            }
            val ranker = UserCandidateRanker(rankerStorage)
            val repo = PersonalDictionaryRepository(reloaded, ranker)
            val first = repo.rows().single { it.word == "行家" && it.code == "hangjia" }
            val second = repo.rows().single { it.word == "行家" && it.code == "xingjia" }
            assertEquals(45, repo.updateWeight(first, 45).getOrThrow().weight)
            assertEquals(78, repo.updateWeight(second, 78).getOrThrow().weight)
            assertEquals(mapOf("hangjia" to 4.5, "xingjia" to 7.8), ranker.entries().associate { it.code to it.count })
            assertTrue(repo.remove(first))
            assertNull(reloaded.find("行家", "hangjia"))
            assertEquals(78, reloaded.find("行家", "xingjia")?.weight)
            assertEquals(listOf("xingjia"), ranker.entries().map { it.code })
        } finally {
            if (Build.VERSION.SDK_INT >= 24) app.deleteSharedPreferences(preferenceName)
        }
    }
}

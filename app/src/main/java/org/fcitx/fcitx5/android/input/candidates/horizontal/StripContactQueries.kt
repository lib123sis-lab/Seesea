// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.PhoneCompletion
import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.contacts.ContactsCandidateInjector
import org.fcitx.fcitx5.android.data.contacts.ContactsSuggestion
import org.fcitx.fcitx5.android.data.prefs.CandidateEnhancements
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.bar.UnifiedChipMapping
import org.fcitx.fcitx5.android.input.candidates.UnifiedCandidateSource
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker

internal class ContactQueryGate {
    class Ticket(val session: Long, val prefix: String)
    private var active: Ticket? = null

    fun begin(session: Long, prefix: String): Ticket? {
        if (active?.let { it.session == session && it.prefix == prefix } == true) return null
        return Ticket(session, prefix).also { active = it }
    }

    fun current(ticket: Ticket, session: Long) = ticket === active && ticket.session == session
    fun clear() { active = null }
}

internal class StripContactQueries(private val host: StripCandidateQueries.Host) {
    private fun sensitive() = PasswordFieldPolicy.isSensitive(host.service.currentInputEditorInfo)

    /** 17.4：联系人 chip 的懒注入器与最近一次前缀结果，避免主线程读联系人库。 */
    private var contactInjector: ContactsCandidateInjector? = null
    private var contactsJob: Job? = null
    private val names = ContactQueryGate()
    var contactsWords: List<String> = emptyList()
    private var unifiedSource: UnifiedCandidateSource? = null
    var unifiedWords: List<Pair<String, CandidateChipType>> = emptyList()
    // UnifiedChipMapping shows clipboard text as NORMAL, just like a learned prediction.
    // Keep its literal provenance when the expanded grid remaps the ticket.
    private var literalWords: Set<String> = emptySet()
    fun isLiteral(text: String) = text in literalWords || text in contactsWords

    /**
     * G84：号码补全用的联系人 `(显示名, 号码)` 快照。只在 IO 线程刷新，主线程只读；
     * 姓名只参与内核的记录对应，不进入候选文本。
     */
    @Volatile
    var contactPhonePairs: List<Pair<String, String>> = emptyList()
    private var phoneContactsJob: Job? = null
    private var phoneContactsDigits: String? = null

    fun clearContacts() {
        contactsJob?.cancel()
        names.clear()
        phoneContactsJob?.cancel()
        phoneContactsDigits = null
        contactPhonePairs = emptyList()
        contactsWords = emptyList()
        unifiedWords = emptyList()
        literalWords = emptySet()
    }

    /**
     * 17.4: contact chips for the current 26-key preedit. The contact list is read off the main
     * thread (first read queries the ContactsProvider; later reads hit an in-memory cache), and
     * only the current prefix may publish. Results are appended as [CandidateChipType.CONTACT].
     */
    fun scheduleContacts(preedit: String) {
        // m02074: when the remaining pinyin is empty (everything was committed) or too short to
        // match, cached contact/unified chips from the longer prefix must leave the strip too,
        // otherwise a partial commit keeps showing results for the whole segment.
        if (host.englishMode || preedit.length < 2 || sensitive()) {
            val hadRows = contactsWords.isNotEmpty() || unifiedWords.isNotEmpty()
            clearContacts()
            if (hadRows) host.requestRender()
            return
        }
        val ticket = names.begin(host.service.inputSessionId, preedit) ?: return
        contactsJob?.cancel()
        contactsWords = emptyList()
        unifiedWords = emptyList()
        literalWords = emptySet()
        contactsJob = host.service.lifecycleScope.launch {
            val contactEnabled = runCatching { ContactsSuggestion.isEnabled(host.context) }.getOrDefault(false)
            val injector = if (contactEnabled) {
                contactInjector ?: runCatching {
                    ContactsCandidateInjector.forContext(host.context)
                }.getOrNull()?.also { contactInjector = it }
            } else {
                null
            }
            val words = if (injector == null) emptyList() else withContext(Dispatchers.Default) {
                runCatching { injector.suggest(preedit, ContactsCandidateInjector.DEFAULT_LIMIT) }
                    .getOrDefault(emptyList())
            }
            // 三.3B: query the unified source *after* the injector installed the contact snapshot,
            // otherwise this frame would miss the contacts it just matched.
            val unified = if (unifiedSourcesEnabled()) withContext(Dispatchers.Default) {
                runCatching {
                    val source = unifiedSource ?: runCatching {
                        UnifiedCandidateSource.forContext(
                            host.context,
                            rankerProvider = { UserCandidateRanker.get(host.context) }
                        )
                    }.getOrNull()?.also { unifiedSource = it }
                    source?.query(preedit, UNIFIED_AUX_LIMIT).orEmpty()
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            if (!names.current(ticket, host.service.inputSessionId) || sensitive()) return@launch
            contactsWords = words
            literalWords = unified.asSequence()
                .filter { it.kind == CandidateKind.CLIPBOARD || it.kind == CandidateKind.CONTACT }
                .map { it.text }.toSet()
            unifiedWords = unified.mapNotNull { hit ->
                UnifiedChipMapping.of(hit.kind)?.let { hit.text to it }
            }
            host.requestRender()
        }
    }

    /**
     * G84: 为当前数字串预取「号码前缀 → 完整号码」需要的联系人。
     *
     * 联系人库只能走 IO（首次真读 ContactsProvider），所以先返回空、读回来再请求重画；
     * [ContactsSuggestion] 自身有内存缓存，同一个数字串不会重复读库。同一个数字串只起一次
     * 协程，避免候选条每次重画都重新读联系人。
     */
    fun schedulePhoneContacts(digits: String) {
        if (sensitive()) return
        val session = host.service.inputSessionId
        if (digits.length < PhoneCompletion.MIN_DIGITS) return
        if (!digits.all { it in '0'..'9' }) return
        if (phoneContactsDigits == digits) return
        phoneContactsDigits = digits
        val provider = host.contactsProvider
        phoneContactsJob?.cancel()
        phoneContactsJob = host.service.lifecycleScope.launch {
            val pairs = withContext(Dispatchers.IO) {
                runCatching { provider() }.getOrDefault(emptyList())
            }
            withContext(Dispatchers.Main) {
                // 数字串已经翻页/改长时丢弃这份结果，避免旧前缀的号码顶上来。
                if (phoneContactsDigits != digits || session != host.service.inputSessionId || sensitive()) return@withContext
                contactPhonePairs = pairs
                phoneContactsJob = null
                host.requestRender()
            }
        }
    }

    /** 三.3B: unified aux sources default on; they share the strip preference file. */
    private fun unifiedSourcesEnabled(): Boolean = runCatching {
        host.enhancementPrefs.getBoolean(CandidateEnhancements.PREF_UNIFIED_SOURCES, true)
    }.getOrDefault(true)
}

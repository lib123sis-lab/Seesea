// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.data.contacts

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin
import java.text.Normalizer
import java.util.Locale

/**
 * 17.4 华为小艺联系人联想（做）。
 *
 * 本地读取系统联系人的姓名、电话、邮箱，仅在输入内容是姓名/拼音/首字母/号码前缀时
 * 给出候选。所有数据只缓存在内存里，不写盘、不上传；权限未授予、或用户关闭开关时
 * [suggest] 一律返回空列表，绝不抛异常。
 */
enum class ContactKind {
    NAME, PHONE, EMAIL
}

/** 一条联想候选；[text] 是最终应该上屏的内容。 */
data class ContactCandidate(
    val text: String,
    val displayName: String,
    val kind: ContactKind,
)

/** 从系统联系人库读到的原始记录，电话/邮箱保留原始格式。 */
data class ContactRecord(
    val name: String,
    val phones: List<String> = emptyList(),
    val emails: List<String> = emptyList(),
)

/**
 * 联系人数据来源。生产实现走 [ContactsContract]，测试注入内存实现，
 * 这样 JVM 单测完全不需要真实 ContentResolver/Cursor。
 */
fun interface ContactsRepository {
    fun load(): List<ContactRecord>
}

/**
 * @param repository 联系人来源（生产为系统联系人库）
 * @param romanizer 姓名 -> 全拼/首字母 key；生产用 [HandwritingPinyin] 的读音表
 * @param enabledProvider 用户是否打开“联系人联想”开关
 * @param permissionProvider READ_CONTACTS 是否已授予
 */
class ContactsSuggestion internal constructor(
    private val repository: ContactsRepository,
    private val romanizer: (String) -> List<String> = { emptyList() },
    private val enabledProvider: () -> Boolean = { true },
    private val permissionProvider: () -> Boolean = { true },
) {

    private val lock = Any()

    @Volatile
    private var cached: List<PreparedContact>? = null

    /**
     * 按输入前缀给出联系人候选。排序固定为：姓名 -> 电话 -> 邮箱，同一条内容只出现一次。
     * 关闭开关、没有权限、输入为空或数据读取失败时返回空列表。
     */
    fun suggest(text: String, limit: Int): List<ContactCandidate> {
        if (limit <= 0 || text.isBlank()) return emptyList()
        if (!enabledProvider()) return emptyList()
        if (!permissionProvider()) return emptyList()
        val prepared = cached ?: load() ?: return emptyList()
        return ContactMatcher.suggest(prepared, text, limit)
    }

    /**
     * G84：把缓存里的联系人摊平成 `(显示名, 号码)`，供 [PhoneCompletion] 做号码前缀补全。
     *
     * 显示名只用于调用方内部的记录对应/调试，**不会**出现在候选文本里（隐私）。开关关闭、
     * 没有权限或读库失败时返回空表；读库走 [load]，与 [suggest] 共用同一份缓存，调用方
     * 负责把这里放到 IO 线程（[load] 首次会真的读联系人库）。
     */
    internal fun phonePairs(): List<Pair<String, String>> {
        if (!enabledProvider()) return emptyList()
        if (!permissionProvider()) return emptyList()
        val prepared = cached ?: load() ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (contact in prepared) {
            for (phone in contact.phones) {
                if (phone.isBlank()) continue
                out += contact.name to phone
            }
        }
        return out
    }

    /**
     * G8：自动填充只取**值**，不取姓名。返回去重后的 `(电话号码, 邮箱)` 两份列表；
     * 开关关闭、没有 `READ_CONTACTS`、读库失败时返回两个空列表，绝不抛异常。
     *
     * 与 [suggest] 共用同一份内存缓存，调用方负责放到 IO 线程（首次会真的读联系人库）。
     */
    internal fun autofillValues(): Pair<List<String>, List<String>> {
        val empty = emptyList<String>() to emptyList<String>()
        if (!enabledProvider()) return empty
        if (!permissionProvider()) return empty
        val prepared = cached ?: load() ?: return empty
        val phones = ArrayList<String>()
        val emails = ArrayList<String>()
        for (contact in prepared) {
            for (phone in contact.phones) {
                if (phone.isNotBlank()) phones += phone
            }
            for (email in contact.emails) {
                if (email.isNotBlank()) emails += email
            }
        }
        return phones.distinct() to emails.distinct()
    }

    /** 释放内存缓存；下次 [suggest] 会重新读取联系人。 */
    fun clearCache() {
        cached = null
        synchronized(lock) { cached = null }
    }

    internal fun isLoaded(): Boolean = cached != null

    private fun load(): List<PreparedContact>? {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val records = try {
                repository.load()
            } catch (t: Throwable) {
                // 权限竞态、厂商联系人库异常等都不能让输入法崩溃。
                return null
            }
            return ContactMatcher.prepare(records, romanizer).also { cached = it }
        }
    }

    companion object {
        /** 与 [org.fcitx.fcitx5.android.data.prefs.AppPrefs] 里的开关共用同一个 key。 */
        const val PREF_ENABLED = "contacts_suggestion_enabled"

        private const val REQUEST_READ_CONTACTS = 0x17c4

        /**
         * 权限是否已经问过。Android 只对“第一次”请求弹系统框，之后要么静默拒绝、要么
         * 直接走“不再询问”；我们自己记一下，避免用户每次点开关都重新触发一遍流程。
         */
        const val PREF_PERMISSION_ASKED = "contacts_suggestion_permission_asked"

        fun hasAskedPermission(context: Context): Boolean =
            prefs(context).getBoolean(PREF_PERMISSION_ASKED, false)

        fun markPermissionAsked(context: Context) {
            prefs(context).edit { putBoolean(PREF_PERMISSION_ASKED, true) }
        }

        /** 授权成功后忘掉“问过”的痕迹，下次升级到撤销权限时还能再弹一次系统框。 */
        fun clearPermissionAsked(context: Context) {
            prefs(context).edit { remove(PREF_PERMISSION_ASKED) }
        }

        @Volatile
        private var instance: ContactsSuggestion? = null

        fun getInstance(context: Context): ContactsSuggestion =
            instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }

        private fun create(context: Context): ContactsSuggestion = ContactsSuggestion(
            repository = SystemContactsRepository(context),
            romanizer = { name -> ContactNameRomanizer.keys(name, HandwritingPinyin.readingMap()) },
            enabledProvider = { isEnabled(context) },
            permissionProvider = { hasPermission(context) },
        )

        fun isEnabled(context: Context): Boolean =
            prefs(context).getBoolean(PREF_ENABLED, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            prefs(context).edit { putBoolean(PREF_ENABLED, enabled) }
            if (!enabled) instance?.clearCache()
        }

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED

        /**
         * 权限只申请一次：已授予时直接返回 true；否则发起系统请求并返回 false。
         * 结果由调用方的 onRequestPermissionsResult / ActivityResult 回调处理。
         */
        fun ensurePermission(activity: Activity): Boolean {
            if (hasPermission(activity)) return true
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.READ_CONTACTS),
                REQUEST_READ_CONTACTS
            )
            return false
        }

        /** 用户关闭开关或撤回权限时调用：停用并清空内存缓存。 */
        fun revoke(context: Context) {
            setEnabled(context, false)
            instance?.clearCache()
        }

        fun clearCache(context: Context) {
            instance?.clearCache()
        }

        private fun prefs(context: Context) =
            PreferenceManager.getDefaultSharedPreferences(context)
    }
}

/** 生产实现：一次性读取 Data 表的电话与邮箱行，按联系人聚合。 */
private class SystemContactsRepository(private val context: Context) : ContactsRepository {

    override fun load(): List<ContactRecord> {
        val projection = arrayOf(
            ContactsContract.Data.CONTACT_ID,
            ContactsContract.Data.DISPLAY_NAME,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DATA1,
        )
        val cursor = context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            "${ContactsContract.Data.MIMETYPE} IN (?, ?)",
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
            ),
            null
        ) ?: return emptyList()

        val contacts = LinkedHashMap<Long, MutableContact>()
        cursor.use { c ->
            val idIndex = c.getColumnIndexOrThrow(ContactsContract.Data.CONTACT_ID)
            val nameIndex = c.getColumnIndexOrThrow(ContactsContract.Data.DISPLAY_NAME)
            val mimeIndex = c.getColumnIndexOrThrow(ContactsContract.Data.MIMETYPE)
            val dataIndex = c.getColumnIndexOrThrow(ContactsContract.Data.DATA1)
            while (c.moveToNext()) {
                val id = c.getLong(idIndex)
                val mime = c.getString(mimeIndex)
                val value = c.getString(dataIndex)?.trim().orEmpty()
                if (value.isEmpty()) continue
                val contact = contacts.getOrPut(id) { MutableContact() }
                if (contact.name.isEmpty()) {
                    contact.name = c.getString(nameIndex)?.trim().orEmpty()
                }
                if (mime == ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE) {
                    contact.phones.add(value)
                } else if (mime == ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE) {
                    contact.emails.add(value)
                }
            }
        }
        return contacts.values
            .filter { it.name.isNotEmpty() }
            .map { ContactRecord(it.name, it.phones.distinct(), it.emails.distinct()) }
    }

    private class MutableContact {
        var name: String = ""
        val phones = mutableListOf<String>()
        val emails = mutableListOf<String>()
    }
}

internal data class PreparedContact(
    val name: String,
    val nameLower: String,
    val nameCompact: String,
    val romanKeys: List<String>,
    val phones: List<String>,
    val phoneDigits: List<String>,
    val emails: List<String>,
    val emailLower: List<String>,
)

internal object ContactMatcher {

    const val MIN_PHONE_DIGITS = 3
    const val MIN_EMAIL_PREFIX = 2

    private val separators = charArrayOf('\'', '-', '.', '·', ' ')

    fun prepare(records: List<ContactRecord>, romanizer: (String) -> List<String>): List<PreparedContact> =
        records.mapNotNull { record ->
            val name = record.name.trim()
            if (name.isEmpty()) return@mapNotNull null
            val phones = record.phones.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val emails = record.emails.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            PreparedContact(
                name = name,
                nameLower = name.lowercase(Locale.ROOT),
                nameCompact = compactName(name),
                romanKeys = romanizer(name).map { it.lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct(),
                phones = phones,
                phoneDigits = phones.map { digitsOf(it) },
                emails = emails,
                emailLower = emails.map { it.lowercase(Locale.ROOT) },
            )
        }

    fun suggest(prepared: List<PreparedContact>, text: String, limit: Int): List<ContactCandidate> {
        if (limit <= 0) return emptyList()
        val raw = text.trim()
        if (raw.isEmpty()) return emptyList()
        val lower = raw.lowercase(Locale.ROOT)
        val compact = compactName(raw)
        val digits = digitsOf(raw)
        val emailQuery = raw.contains('@')
        val result = ArrayList<ContactCandidate>(limit.coerceAtMost(16))
        val seen = HashSet<String>()
        for (contact in prepared) {
            if (result.size >= limit) break

            val nameHit = contact.nameLower.startsWith(lower) ||
                (compact.isNotEmpty() && contact.nameCompact.startsWith(compact)) ||
                (compact.isNotEmpty() && contact.romanKeys.any { it.startsWith(compact) })
            if (nameHit && seen.add(contact.name)) {
                result.add(ContactCandidate(contact.name, contact.name, ContactKind.NAME))
                if (result.size >= limit) break
            }

            if (digits.length >= MIN_PHONE_DIGITS) {
                for (index in contact.phones.indices) {
                    if (result.size >= limit) break
                    val phone = contact.phones[index]
                    if (contact.phoneDigits[index].startsWith(digits) && seen.add(phone)) {
                        result.add(ContactCandidate(phone, contact.name, ContactKind.PHONE))
                    }
                }
                if (result.size >= limit) break
            }

            val emailHit = if (emailQuery) {
                contact.emailLower.any { it.startsWith(lower) }
            } else {
                lower.length >= MIN_EMAIL_PREFIX && contact.emailLower.any { it.startsWith(lower) }
            }
            if (emailHit) {
                for (index in contact.emails.indices) {
                    if (result.size >= limit) break
                    val email = contact.emails[index]
                    if (contact.emailLower[index].startsWith(lower) && seen.add(email)) {
                        result.add(ContactCandidate(email, contact.name, ContactKind.EMAIL))
                    }
                }
            }
        }
        return result
    }

    fun digitsOf(value: String): String = buildString {
        for (ch in value) if (ch in '0'..'9') append(ch)
    }

    fun compactName(value: String): String =
        value.lowercase(Locale.ROOT).filterNot { it.isWhitespace() || it in separators }
}

/**
 * 姓名拼音 key：把读音表里的带调拼音（如 zhǎng、lǜ）转成可以键盘输入的
 * 全拼（zhang、lv）与声母首字母（z、l）；英文名按单词取全名与首字母。
 */
internal object ContactNameRomanizer {

    fun isHan(ch: Char): Boolean = ch.code in 0x3400..0x9fff || ch.code in 0xf900..0xfaff

    /** 去掉声调并把 ü 系列统一成 v，和九宫格/全键盘的输入习惯一致。 */
    fun baseSyllable(reading: String): String {
        val keyboardForm = buildString {
            for (ch in reading.lowercase(Locale.ROOT)) {
                append(
                    when (ch) {
                        'ü', 'ǖ', 'ǘ', 'ǚ', 'ǜ' -> 'v'
                        else -> ch
                    }
                )
            }
        }
        val decomposed = Normalizer.normalize(keyboardForm, Normalizer.Form.NFD)
        return buildString {
            for (ch in decomposed) {
                if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) append(ch)
            }
        }
    }

    /**
     * 返回去重后的匹配 key：全拼（zhangsan）与首字母（zs）。
     * 读音表里查不到的字直接跳过，不影响同名的其它字。
     */
    fun keys(name: String, readings: Map<Char, String>): List<String> {
        val full = StringBuilder()
        val initials = StringBuilder()
        var wordStart = true
        for (ch in name) {
            when {
                isHan(ch) -> {
                    val base = readings[ch]?.let { baseSyllable(it) }.orEmpty()
                    if (base.isEmpty()) continue
                    full.append(base)
                    initials.append(base[0])
                    wordStart = true
                }

                ch in 'a'..'z' || ch in 'A'..'Z' -> {
                    val lower = ch.lowercaseChar()
                    full.append(lower)
                    if (wordStart) {
                        initials.append(lower)
                        wordStart = false
                    }
                }

                else -> wordStart = true
            }
        }
        return listOf(full.toString(), initials.toString())
            .filter { it.isNotEmpty() }
            .distinct()
    }
}

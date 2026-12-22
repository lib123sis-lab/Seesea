package org.fcitx.fcitx5.android.data.backup

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

/**
 * 96: turn a restore failure into a short, actionable reason instead of a bare
 * "restore failed". The helper deliberately never returns the exception message: archive
 * parse and crypto errors can embed payload fragments, which must not reach a toast or log.
 */
object BackupRestoreFailure {

    enum class Kind { FORMAT, KEY, CORRUPT, STORAGE, OTHER }

    fun classify(error: Throwable): Kind {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth++ < 24) {
            val message = current.message.orEmpty()
            if (message.contains("ENOSPC") || message.contains("No space left", true)) return Kind.STORAGE
            if (current is java.security.GeneralSecurityException ||
                current is javax.crypto.BadPaddingException ||
                current is javax.crypto.AEADBadTagException ||
                message.contains("tag mismatch", ignoreCase = true) ||
                message.contains("decrypt", ignoreCase = true) ||
                message.contains("密钥") ||
                message.contains("passphrase", ignoreCase = true)
            ) return Kind.KEY
            if ((current is kotlinx.serialization.SerializationException && !message.contains("schemaVersion", true)) ||
                message.contains("备份缺少清单") || message.contains("备份内容不完整") ||
                message.contains("备份内容大小或摘要不符") || message.contains("备份内容超过允许大小") ||
                message.contains("备份中存在清单外文件") ||
                current is org.json.JSONException ||
                current is java.io.EOFException ||
                current is java.util.zip.ZipException ||
                message.contains("corrupt", ignoreCase = true) ||
                message.contains("损坏") ||
                message.contains("inflate", ignoreCase = true)
            ) return Kind.CORRUPT
            if (message.contains("不支持的备份格式版本") ||
                message.contains("由较新版本创建") ||
                message.contains("由較新版本建立") ||
                message.contains("备份版本信息不合法") ||
                message.contains("unsupported backup", ignoreCase = true) ||
                message.contains("schemaVersion", ignoreCase = true)
            ) return Kind.FORMAT
            current = current.cause?.takeIf { it !== current }
        }
        return Kind.OTHER
    }

    @StringRes
    fun message(kind: Kind): Int = when (kind) {
        Kind.FORMAT -> R.string.i18n_link_restore_failed_format
        Kind.KEY -> R.string.i18n_link_restore_failed_key
        Kind.CORRUPT -> R.string.i18n_link_restore_failed_corrupt
        Kind.STORAGE -> R.string.i18n_dict_err_storage
        Kind.OTHER -> R.string.i18n_models_backup_failed
    }
}
package org.fcitx.fcitx5.android.data.backup

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

/**
 * 96: turn a restore failure into a short, actionable reason instead of a bare
 * "restore failed". The helper deliberately never returns the exception message: archive
 * parse and crypto errors can embed payload fragments, which must not reach a toast or log.
 */
object BackupRestoreFailure {

    enum class Kind { FORMAT, KEY, CORRUPT, OTHER }

    fun classify(error: Throwable): Kind {
        var current: Throwable? = error
        while (current != null) {
            val message = current.message.orEmpty()
            if (current is java.security.GeneralSecurityException ||
                current is javax.crypto.BadPaddingException ||
                current is javax.crypto.AEADBadTagException ||
                message.contains("tag mismatch", ignoreCase = true) ||
                message.contains("decrypt", ignoreCase = true) ||
                message.contains("密钥") ||
                message.contains("passphrase", ignoreCase = true)
            ) return Kind.KEY
            if (current is org.json.JSONException ||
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
        Kind.OTHER -> R.string.i18n_models_backup_failed
    }
}
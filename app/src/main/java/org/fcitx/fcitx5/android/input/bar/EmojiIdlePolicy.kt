package org.fcitx.fcitx5.android.input.bar

/** A transient emoji offer never overrides an explicit toolbar or a higher-priority surface. */
internal object EmojiIdlePolicy {
    fun show(offer: Boolean, idle: Boolean, manualToolbar: Boolean, correction: Boolean,
             clipboard: Boolean, inline: Boolean, password: Boolean, english: Boolean): Boolean =
        offer && idle && !manualToolbar && !correction && !clipboard && !inline && !password && !english
}

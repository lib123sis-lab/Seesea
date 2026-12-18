package org.fcitx.fcitx5.android.input.candidates.horizontal

/** A recycled holder is usable only for its current text/index; a held touch also owns its revision. */
internal object CandidateLongPressIdentity {
    fun matches(position: Int, index: Int, text: String, indices: IntArray, texts: Array<String>): Boolean =
        position in indices.indices && position in texts.indices && indices[position] == index && texts[position] == text
    fun touchCurrent(startRevision: Long, currentRevision: Long): Boolean = startRevision == currentRevision
}

/** Main-thread only. Hold visual changes, never the underlying engine or its revision. */
internal class CandidateTouchGate {
    private var pressed = false
    private var deferred = false
    private var owner = 0L
    private var edit = 0L
    private var panel = ""
    private var digits: String? = null
    private var reading: String? = null

    fun begin(owner: Long, edit: Long, panel: String, digits: String?, reading: String?) {
        pressed = true
        this.owner = owner
        this.edit = edit
        this.panel = panel
        this.digits = digits
        this.reading = reading
    }

    fun matches(owner: Long, edit: Long, panel: String, digits: String?, reading: String?): Boolean =
        pressed && this.owner == owner && this.edit == edit && this.panel == panel &&
            this.digits == digits && this.reading == reading

    fun deferRender(): Boolean {
        if (pressed) deferred = true
        return pressed
    }

    fun end(): Boolean {
        val refresh = deferred
        pressed = false
        deferred = false
        panel = ""
        digits = null
        reading = null
        return refresh
    }
}

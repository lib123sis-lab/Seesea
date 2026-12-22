// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Exact whole-word suggestions. Never rewrite the user's literal commit. */
internal object EnglishNames {
    private val names = listOf(
        "iPhone", "iPad", "GitHub", "ChatGPT", "OpenAI", "Android",
        "Windows", "Wi-Fi", "macOS", "YouTube", "Seesea", "USB-C",
        "NVIDIA", "GeForce", "Intel", "Qualcomm", "Snapdragon", "MediaTek", "Pixel",
        "Huawei", "Xiaomi", "Samsung", "Google", "Chrome", "Firefox", "Minecraft",
        "WeChat", "Telegram", "WhatsApp", "Docker", "Kotlin", "Python", "JavaScript",
        "Bluetooth", "AirPods", "MacBook", "Linux", "GitLab", "TypeScript", "Steam",
        "Gradle", "SQLite", "PostgreSQL", "PowerShell", "OneDrive", "Outlook", "Excel", "Word",
        "AndroidTV", "AirPlay", "iCloud", "iMessage", "AirDrop", "ThinkPad", "Surface",
        "Type-C", "DeepSeek", "HarmonyOS", "Redmi", "vivo", "OPPO", "AirPodsPro",
        "App", "VSCode", "OneNote", "PowerPoint",
        "Gmail", "WebView", "VPN", "API", "URL", "JSON", "HTML",
        "DOCX", "XLSX", "PPTX", "ZIP", "PNG", "JPEG", "MP4", "SVG", "CSV",
        "APK", "PDF", "CPU", "GPU", "SSD", "HDMI", "RTX", "AMD", "USB", "AI", "GPT"
    ).associateBy { it.lowercase().replace("-", "") }

    // Only complete Chinese frames followed by an unambiguous, known product.
    // Never treat a partial name or a numeric collision as a literal commit.
    private val frames = mapOf(
        "wozaiyong" to "我在用", "wozaiwan" to "我在玩", "woxiangmai" to "我想买",
        "wode" to "我的", "woyong" to "我用", "dakai" to "打开", "xiazai" to "下载",
        "wozhengzaishiyong" to "我正在使用", "jintiangengxinle" to "今天更新了",
        "lianjie" to "连接", "chakan" to "查看", "fasong" to "发送", "daochu" to "导出",
        "fenxiang" to "分享", "baocunwei" to "保存为", "zhuanhuanwei" to "转换为",
        "anzhuang" to "安装", "gengxin" to "更新", "shiyong" to "使用"
    )
    private val numericFrames = frames.mapKeys { NineKeyCandidateRules.encodeDigits(it.key) }
    private val numericNames = names.filterKeys { it.length >= 4 }
        .entries.groupBy({ NineKeyCandidateRules.encodeDigits(it.key) }, { it.value })

    fun mixed(code: String): String? {
        if (code.length !in 6..30) return null
        val numeric = code.first().isDigit()
        for ((prefix, text) in if (numeric) numericFrames else frames) {
            if (code.length < prefix.length + (if (numeric) 4 else 2) || !code.startsWith(prefix)) continue
            val suffix = code.substring(prefix.length)
            val product = if (numeric) numericNames[suffix]?.singleOrNull() else names[suffix]
            // "ai" is also 爱 and "usb" is a short T9 collision. Never infer either from digits.
            if (product != null && (suffix != "ai" || text in setOf("使用", "我用", "打开"))) return text + product
        }
        return null
    }

    fun canonical(raw: String): String? {
        if (raw.length !in 2..10) return null
        if (raw == "ai") return null
        val key = raw.lowercase()
        return when (key) {
            "wi-fi" -> "Wi-Fi"
            "usb-c" -> "USB-C"
            else -> names[key]
        }
    }
}

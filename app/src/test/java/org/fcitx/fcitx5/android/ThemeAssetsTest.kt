package org.fcitx.fcitx5.android

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ThemeAssetsTest {
    @Test fun publishedSelectionHasOneCharacterAndTwoLocalScenes() {
        val dir = File("src/main/assets/theme")
        for (name in listOf("v057/scenes/penguin.webp", "scenery/anqing.webp",
            "scenery/anqing-motion.webp", "landmark/louvre.jpg", "landmark/nalanda.jpg")) {
            assertTrue(name, File(dir, name).length() > 0)
        }
        for (name in listOf("landmark/nanjing.webp", "landmark/haizi.webp", "landmark/journey.webp",
            "scenery/qiantang.jpg", "scenery/guilin.webp", "scenery/guilin-motion.webp",
            "scenery/erhai.webp", "scenery/erhai-motion.webp", "scenery/putuo.jpg", "landmark/tengwang.webp", "landmark/louvre.webp",
            "landmark/nalanda.webp", "v057/scenes/battlecat.webp", "v057/scenes/fox.webp", "v057/mascots.png")) {
            assertFalse(name, File(dir, name).exists())
        }
    }
}

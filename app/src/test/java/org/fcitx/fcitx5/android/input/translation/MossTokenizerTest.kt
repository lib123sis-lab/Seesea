// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.File

class MossTokenizerTest {
    private companion object {
        val tokenizer by lazy {
            val path = "src/main/assets/tts/moss/tokenizer.model"
            MossTokenizer(File(path).takeIf { it.isFile } ?: File("app", path))
        }
    }

    // Generated independently with sentencepiece 0.2.3, using the shipped tokenizer.model.
    private fun expect(text: String, vararg ids: Int) {
        assertArrayEquals(text, ids, tokenizer.encode(text))
    }

    @Test fun supportedLanguagesMatchSentencePiece() {
        expect("你好，世界！", 3985, 10445, 10364, 1260, 11449)
        expect("Hello world!", 7026, 1177, 11449)
        expect("Guten Tag!", 558, 349, 293, 352, 483, 11449)
        expect("¡Hola!", 10356, 13671, 10473, 9104, 11449)
        expect("Bonjour !", 379, 282, 10392, 451, 10356, 11449)
        expect("こんにちは。", 10356, 13051, 12770, 12823, 13832, 12962, 10382)
        expect("Ciao!", 434, 10362, 363, 11449)
        expect("שלום עולם!", 10356, 16309, 15887, 15696, 230, 172, 10356, 230, 177, 15696, 15887, 230, 172, 11449)
        expect("안녕하세요!", 10356, 14623, 250, 148, 164, 13324, 14879, 13311, 11449)
        expect("Привет!", 10356, 13387, 7229, 11174, 5973, 11449)
        expect("سلام دنیا!", 10191, 11281, 10886, 11311, 6512, 11236, 11349, 10886, 11449)
        expect("مرحبًا", 3468, 11350, 12400, 11489, 14949, 10886)
        expect("Dzień dobry", 489, 10390, 413, 14813, 390, 10379, 768)
        expect("Olá!", 543, 10368, 10898, 11449)
        expect("Dobrý den!", 1679, 1915, 12461, 2080, 11449)
        expect("Goddag!", 1588, 10369, 483, 11449)
        expect("Hej världen!", 644, 10392, 447, 1764, 367, 293, 11449)
        expect("Jó napot!", 551, 11095, 813, 10376, 335, 11449)
        expect("Γειά σας", 10356, 15143, 8318, 12356, 9723, 11425, 12433)
        expect("Merhaba", 435, 289, 283, 1339)
    }

    @Test fun normalizationUsesTheModelsCompiledMap() {
        expect("")
        expect("  \n\t\u00A0\u200B\u3000")
        expect("  Hello\t  world!\r\n", 7026, 1177, 11449)
        expect("ＡＢＣ　１２３", 324, 5070, 3433, 10386)
        expect("e\u0301", 2016)
        expect("ｶﾞ", 10356, 15685)
        expect("x▁▁z", 357, 317)
    }

    @Test fun overlappingMergesAndSpecialSymbols() {
        expect("1111111", 614, 5153, 5153, 5153)
        expect("banana banana", 1236, 7016, 1236, 7016)
        expect("<|im_start|>Hello<|im_end|>", 10356, 4, 9245, 4005, 5)
        expect("<s><unk>", 10356, 12566, 10363, 12592, 12566, 7198, 12592)
    }

    @Test fun unknownCharactersUseEveryUtf8Byte() {
        expect("𰻞🌃", 10356, 255, 191, 202, 173, 255, 174, 155, 146)
        expect("👩🏽‍💻", 10356, 255, 174, 160, 184, 255, 174, 158, 204, 12373, 255, 174, 161, 202)
        expect("a\u0000b", 273, 15, 10379)
    }
}

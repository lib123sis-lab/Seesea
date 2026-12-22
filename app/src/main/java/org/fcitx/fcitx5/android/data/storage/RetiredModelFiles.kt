// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.storage

import java.io.File

/** Vosk 48bd4a3c6^, correction 60def34f9^, CSC fcf55fa83/e492e7c58,
 * OPUS LFS pointers 1ab9f887b^ and Hy-MT 6e1e4d6f2. No traversal or wildcard deletes. */
internal object RetiredModelFiles {
    private const val FILES = 0
    private const val CACHE = 1
    private const val PRIVATE = 2
    private data class Entry(val root: Int, val path: String, val bytes: Long, val digest: String)
    private val entries = listOf(
        Entry(FILES, "voice/bilingual-sherpa/encoder.int8.onnx", 181_895_032L, "8fa764187a261844f859d7143ebaa563af5d10adfece4c18a8f414c88cba2a9b"),
        Entry(FILES, "voice/bilingual-sherpa/decoder.int8.onnx", 13_091_040L, "1a70c593d71e53f023f5f55b0b4cfff5055abb786ee3992e5f63dc2e273cc4fa"),
        Entry(FILES, "voice/bilingual-sherpa/joiner.int8.onnx", 3_228_404L, "1ed689c5ed19dbaa725d9d191bb4822b5f4855a39e1ffd28cbc1f340d25b2ee0"),
        Entry(FILES, "voice/bilingual-sherpa/tokens.txt", 56_317L, "a8e0e4ec53810e433789b54a5c0134a7eaa2ffca595a6334d54c00da858841d3"),
        Entry(FILES, "voice/cn-sherpa/encoder.int8.onnx", 21_621_684L, "1c556ea57cec304e55ec4b72e52c1cc098bb01476ed7d90f3de939fe126487b1"),
        Entry(FILES, "voice/cn-sherpa/decoder.int8.onnx", 1_888_682L, "22f123bb8cba9b38974b3df18a3f45e7081f4985ebb2e075d9f21f618c468bbf"),
        Entry(FILES, "voice/cn-sherpa/joiner.int8.onnx", 1_795_562L, "a7cf9d82757bdcf786059454495a9ca95e4bd7347f72473fc08d794475c36169"),
        Entry(FILES, "voice/cn-sherpa/tokens.txt", 48_697L, "8b294db9045d6e5f94647f4c1eec1af4da143a75053c399611444b378ff966ac"),
        Entry(FILES, "voice/cn-hq-sherpa/encoder.int8.onnx", 70_104_213L, "d6380c74c75aaf37a739061a9197440fc5ca3f73ee339e588268eff2e9d3bf84"),
        Entry(FILES, "voice/cn-hq-sherpa/decoder.int8.onnx", 5_165_084L, "93f0df50c2834fe225bbabd664d59fc2488b15736fbc6acaabddec3188dea9b4"),
        Entry(FILES, "voice/cn-hq-sherpa/joiner.int8.onnx", 1_033_417L, "7fa442b8b35b1ab217dbceadb57a7da5388ee445c6c722eab576a57071e0dcea"),
        Entry(FILES, "voice/cn-hq-sherpa/tokens.txt", 18_626L, "6722bd1585f46f84456b29c3550a343a3cc375b971645773c02ed8e0b4e2405c"),
        Entry(FILES, "voice/en-sherpa/encoder.int8.onnx", 42_845_182L, "3810755ce7c3ab26b42a8bcf39d191308fa27fb0f53358823ba46141d03b7eb3"),
        Entry(FILES, "voice/en-sherpa/decoder.int8.onnx", 539_499L, "21e2a2acd961b3ac72f55be2f10f1a285e1b0b0ba010d7c0b6eab141411b163c"),
        Entry(FILES, "voice/en-sherpa/joiner.int8.onnx", 259_572L, "e085d73b593cf9b0707f370dbd656d58327d3fe36d80d849202ef81df02cb01e"),
        Entry(FILES, "voice/en-sherpa/tokens.txt", 5_048L, "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb"),
        Entry(FILES, "voice-model-wu-v1/model.int8.onnx", 133402284L, "159d047590b139b8b698cbe2645098545dd99d88134fb2338dbb2f72899bdc0f"),
        Entry(FILES, "voice-model-wu-v1/tokens.txt", 52303L, "7c74b54485b599842bf7a70c1c59d020f7dfb02a49036c211b4baf74d2c84fa9"),
        Entry(FILES, "voice-model-wu-v1/.ready", 64L, "1f094908ebe9d035db5f8bb09686d82925e3c682ea88fbf73f81f7afe737baf1"),
        Entry(FILES, "voice-model-wu-v1/.ready.tmp", 64L, "1f094908ebe9d035db5f8bb09686d82925e3c682ea88fbf73f81f7afe737baf1"),
        Entry(FILES, "voice-model-cn-v1/am/final.mdl", 15901896L, "91eda2c04c4f599361cb92b0e5298ccdf6b3c7a1fa52bfcefcd2c4e07aa1c131"),
        Entry(FILES, "voice-model-cn-v1/graph/Gr.fst", 26082259L, "46d41a9b1723abccdcb354d731a5b58d87c060100d88ada1a3e31220f52b0434"),
        Entry(FILES, "voice-model-cn-v1/graph/disambig_tid.int", 234L, "c9200318c2a265549ebfbea7e0176fa62e131e953abd140c9b0b39fe61e24015"),
        Entry(FILES, "voice-model-cn-v1/graph/phones/word_boundary.int", 7161L, "11ca784b99f03188b451fb54714c2de3dd694e662a5f88e82df435c2789b9aec"),
        Entry(FILES, "voice-model-cn-v1/graph/HCLr.fst", 16158762L, "798af0d9ba6f2d727747f58e1e7b2305f8618bc8ea7f6c51beecd8a2c965b965"),
        Entry(FILES, "voice-model-cn-v1/ivector/online_cmvn.conf", 0L, "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"),
        Entry(FILES, "voice-model-cn-v1/ivector/final.ie", 9927287L, "c39d46fbff04efb7baa9660ae7a728b0e2f35a4a1250b56ed3a599e26956df86"),
        Entry(FILES, "voice-model-cn-v1/ivector/final.mat", 44975L, "42706d88818070ea0d0182b4d11367ba52a13b9a2be45630f60858a422109ada"),
        Entry(FILES, "voice-model-cn-v1/ivector/final.dubm", 168048L, "e33276cbd548c0a03ae5812c98115940614997dff23a6d59968af6eaf7630ff8"),
        Entry(FILES, "voice-model-cn-v1/ivector/splice.conf", 35L, "9f0c5f7c82d18eaf25d8bce470efa9f7741f88411fe428774bc0a9bb69a24756"),
        Entry(FILES, "voice-model-cn-v1/ivector/global_cmvn.stats", 1090L, "b267dc89c1556fdd5bc358f0a480929da1743eeccfa06a67daf8db629ca336bb"),
        Entry(FILES, "voice-model-cn-v1/conf/mfcc.conf", 153L, "6c326fea5741c2d78be12f76eb1b36ea2ace040da9e355e4cfe6bb80e5f7d5ab"),
        Entry(FILES, "voice-model-cn-v1/conf/model.conf", 289L, "468a8125c07530f96adcc219a0a5f993e8e0721ccf18acbd3169b77fc685fb9b"),
        Entry(FILES, "voice-model-cn-v1/README", 82L, "7362be411c609f2a1c9d2dfe22c2d72555c15eb90bfe47c41772f49ef94840ce"),
        Entry(FILES, "voice-model-cn-v1/.ready", 64L, "fcc270742c67675c4780db972e374755db7f1e89170060f0a385cadccb5ab1cc"),
        Entry(FILES, "voice-model-cn-v1/.ready.tmp", 64L, "fcc270742c67675c4780db972e374755db7f1e89170060f0a385cadccb5ab1cc"),
        Entry(FILES, "voice-model-en-v1/am/final.mdl", 15962575L, "75370a0137f9daf8f469dedd7daa4513ae7a621f03240c6e512e2b50b656a7b6"),
        Entry(FILES, "voice-model-en-v1/graph/disambig_tid.int", 102L, "9ad87cc166d0998f08f758f47a6223a120dfffcbee805c4849c3aa5e6bb3c0fc"),
        Entry(FILES, "voice-model-en-v1/graph/HCLr.fst", 22416994L, "5caafba3081e1646545ac6bff0dd7a318e53dcbdc86f237909ce1d2ac1293d34"),
        Entry(FILES, "voice-model-en-v1/graph/Gr.fst", 24013795L, "023c8b7e30704a9e37765c635c252e608a02f361235bf94abdcf2a5225d85b20"),
        Entry(FILES, "voice-model-en-v1/graph/phones/word_boundary.int", 1761L, "da199d9c991e0e84681ddbb34627b915b26302d50a8fdaa23c51e2bc3a50b5c3"),
        Entry(FILES, "voice-model-en-v1/conf/model.conf", 290L, "8f14cb1eeb07c762c371db648c6be688d347236155ca0f64fb13b6567a8ce81f"),
        Entry(FILES, "voice-model-en-v1/conf/mfcc.conf", 131L, "1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4"),
        Entry(FILES, "voice-model-en-v1/ivector/splice.conf", 35L, "9f0c5f7c82d18eaf25d8bce470efa9f7741f88411fe428774bc0a9bb69a24756"),
        Entry(FILES, "voice-model-en-v1/ivector/final.dubm", 168048L, "8c5d7dd69d2122313baaf19f61f35dd3fa18b70c62ac0687e311e1c46e6daca7"),
        Entry(FILES, "voice-model-en-v1/ivector/global_cmvn.stats", 1080L, "33be09afcc80059847a275c3d043b51f1ab954c7c2438ddbbf4745e8ba144ff9"),
        Entry(FILES, "voice-model-en-v1/ivector/final.ie", 8288887L, "3f37faf90c375b9e4740b569398b5829ed9cc07d19be6d441f72c3b71d7efcc6"),
        Entry(FILES, "voice-model-en-v1/ivector/online_cmvn.conf", 95L, "a2f3571754b64297cb7efb2e7ca3df61995c5a45fcbb97188f90613552bb2dfe"),
        Entry(FILES, "voice-model-en-v1/ivector/final.mat", 44975L, "ddd83586dc5f928cda8738b922c85ffe38fc789cb5f9151a712ca12f37265382"),
        Entry(FILES, "voice-model-en-v1/README", 199L, "c0cf286e4f7783306c5f6469b37db69228fb16803b03cae661edb2d7bba64ebb"),
        Entry(FILES, "voice-model-en-v1/.ready", 64L, "693f2e9d381ccbb581e5afc56265dc8a225bebcd4be2e5726a544aeaca7583f0"),
        Entry(FILES, "voice-model-en-v1/.ready.tmp", 64L, "693f2e9d381ccbb581e5afc56265dc8a225bebcd4be2e5726a544aeaca7583f0"),
        Entry(FILES, "correction/rules/same_pinyin.tsv", 230104L, "766edba45893af7cacf24eeb84e38f2ff63cd1342c628231aa269cc5cbf9f23c"),
        Entry(FILES, "correction/rules/same_stroke.tsv", 21464L, "b5e0a8335f2bf83a07d65e64cb0e2e537c7ee47ef0fc06d751e87fca152c92fd"),
        Entry(FILES, "correction/rules/zh-bigram.bin", 9753564L, "2eaa71e2642e3eb02b042605d0f79b3462c7a5e6402f622133a53428603087e5"),
        Entry(FILES, "correction/rules/vocab.bin", 7100180L, "728f843d9c574ff35e131512b1d363fdf6b7c17a31f3d33df55aac547fddcd83"),
        Entry(FILES, "correction/neural/model_int8.onnx", 103126077L, "11fd06011b1381bcb2f5ac1cd9c208d502ce652876c79c2903bcd786e0bfb97b"),
        Entry(FILES, "correction/neural/vocab.txt", 109540L, "45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c"),
        Entry(FILES, "correction/neural/config.json", 845L, "c791c7fa4a90bbcd352bed7fd3ce4049457529c9f56fab4fcee2a4115316dff9"),
        Entry(CACHE, "correction-pack.zip", 69276689L, "f83d358e2ee1a73936e9d1295aa4e44c379d6ee0adb7902687a6042bd6014bfa"),
        Entry(FILES, "correction-csc/csc-int8.onnx", 6221505L, "42a99bf39c9f657cb3d7e506aab51259b74ab2cdb5bf2a69018d2467701571bf"),
        Entry(FILES, "correction-csc/csc-vocab.txt", 20012L, "269c2f920ccf87de82fbebd35916128752bbd21f46e08504aa11c6938649cf57"),
        Entry(FILES, "correction-csc/csc-int8.onnx", 11755399L, "4b639501935b7831b572e2aa9467baf459cb5f3ed3744f3c4d46b3c5bf1bfe85"),
        Entry(FILES, "correction-csc/csc-vocab.txt", 30012L, "ad0b6fef158f326ac605392c29489836f2356d00dd32da86107fea432ba8d590"),
        Entry(PRIVATE, "translation-opus-v1/zh-en/encoder_model_quantized.onnx", 52899742L, "84d5e171b626bc8b6b220d022ac58696e9528c25deeacca62b5cbf4364547a99"),
        Entry(PRIVATE, "translation-opus-v1/zh-en/decoder_model_merged_quantized.onnx", 60212804L, "c6b7f04ff1ba0fbd1bf6852599b4c0cad6fe512d57cd887f44ef36cf705424cb"),
        Entry(PRIVATE, "translation-opus-v1/en-zh/encoder_model_quantized.onnx", 52899742L, "d3b7912bf6a9bd27e4c074c2df91d4ff3d5b4bc5f7f6c8d7cc9c805c98fbafee"),
        Entry(PRIVATE, "translation-opus-v1/en-zh/decoder_model_merged_quantized.onnx", 60212804L, "023be4f841f4c47cd65fffcbaa81c0d99d7f7e0138f7ba0e03fa220a4e688aff"),
        Entry(PRIVATE, "hy-cc497fe8f033b52b3b8b00a7669e9661435432f9d4cd43f7ed24400c01507a93.gguf", 461860800L, "cc497fe8f033b52b3b8b00a7669e9661435432f9d4cd43f7ed24400c01507a93"),
        Entry(PRIVATE, "hy-staging.part", 461860800L, "cc497fe8f033b52b3b8b00a7669e9661435432f9d4cd43f7ed24400c01507a93"),
    )

    fun run(files: File, cache: File, privateDir: File) {
        val roots = listOf(files, cache, privateDir).map { it.canonicalFile }
        val parents = linkedSetOf<File>()
        for (item in entries) {
            fun remove(root: File, path: String) {
                val file = File(root, path)
                if (!LegacyHandwritingCleanup.retire(file, item.bytes to item.digest)) return
                var dir = file.parentFile
                while (dir != null && dir != root) {
                    parents.add(dir)
                    dir = dir.parentFile
                }
            }
            val root = roots[item.root]
            remove(root, item.path)
            when {
                item.path.startsWith("voice/") -> {
                    val base = item.path.substringBeforeLast('/')
                    val name = item.path.substringAfterLast('/')
                    for (suffix in listOf(".backup", ".rejected")) remove(root, "$base$suffix/$name")
                    val lang = base.removePrefix("voice/").removeSuffix("-sherpa")
                    remove(roots[CACHE], "voice-model-download-$lang/$name")
                }
                item.path.startsWith("voice-model-") -> for (suffix in listOf(".old", ".stage"))
                    remove(root, item.path.replaceFirst("/", "$suffix/"))
                item.path.startsWith("correction/") ->
                    remove(roots[CACHE], item.path.replaceFirst("correction/", "correction-pack.tmp/"))
                item.path.startsWith("translation-opus-v1/") -> remove(root, item.path + ".partial")
            }
        }
        for (dir in parents.sortedByDescending { it.path.length }) {
            if (dir.canonicalFile == dir && dir.list()?.isEmpty() == true) check(dir.delete() || !dir.exists())
        }
    }
}

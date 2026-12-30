// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class DictationDetailTest {
    @Test fun markIntroducedVehicleOrChangedObjectWithoutConcealingTheTranslation() {
        val altered = listOf(
            "下车后给我打电话。我去接你。" to "下公交车后，给我打电话。我来接你。",
            "上车时记得打卡。" to "上出租车时记得打卡。",
            "去接人的车到了。" to "去接人的大巴到了。",
            "她坐火车回家。" to "她搭高铁回家。",
            "楼下的快递被雨淋湿了。" to "楼下的送货车被雨淋湿了。",
            "帮忙收一下快件。" to "帮忙收一下货车。",
            "窗边那盆薄荷还在吗？" to "窗边的薄荷罐还在吗？",
            "请把两瓶水放回去。" to "请将两箱水放回去。",
            "带上这捆电线。" to "带好电线。",
            "请把那把伞交给老师。" to "请把那件雨衣交给老师。",
            "我坐公交车去，坐地铁回。" to "我坐地铁去，坐公交车回。"
        )
        for ((source, result) in altered) {
            assertEquals(result, true, SpokenChinese.needsReview(source, result))
            assertEquals(result, result, SpokenChinese.backTranslation(source, result))
        }
    }

    @Test fun allowEquivalentNamesAndKeepActionVerbsOutOfClassifierChecks() {
        for ((source, result) in listOf(
            "下车后联系我。" to "下车后，联系我。",
            "我坐公交车回家。" to "我搭公共汽车回家。",
            "我搭出租车到学校。" to "我坐的士到学校。",
            "快递已经到了。" to "包裹已经送达。",
            "把那盆兰花搬出去。" to "把那盆兰花搬到外面。",
            "请把这些内容发给我。" to "请将这些内容发给我。",
            "先把窗户关好。" to "先关好窗户。"
        )) assertEquals(result, false, SpokenChinese.needsReview(source, result))
    }

    @Test fun changedObjectInsideAnOtherwiseIdenticalActionIsMarked() {
        for ((source, result) in listOf(
            "回去前记得给盆栽浇水。" to "回去前记得给锅浇水。",
            "麻烦把相册收好。" to "麻烦把账本收好。",
            "请将牛奶放进冰箱。" to "请将果汁放进冰箱。",
            "先把磁带放回去。等会再拿。" to "先把录像机放回去。等会再拿。",
            "给小狗喂点水。" to "给小猫喂点水。",
            "请给花园里的月季施肥。" to "请给花园里的杜鹃施肥。"
        )) {
            assertEquals(result, true, SpokenChinese.needsReview(source, result))
            assertEquals(result, result, SpokenChinese.backTranslation(source, result))
        }
        for ((source, result) in listOf(
            "请把快递放在门口。" to "请把包裹放在门口。",
            "记得给花浇水。" to "记得给花浇点水。",
            "先把鞋子换好。" to "先换好鞋子。",
            "请给我打电话。" to "请给我打个电话。"
        )) assertEquals(result, false, SpokenChinese.needsReview(source, result))
    }
}

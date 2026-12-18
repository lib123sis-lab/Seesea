// SPDX-License-Identifier: LGPL-2.1-or-later
// Syllable inventory derived from libime pinyindata.cpp, 1bae6919 (1.1.12).
// SPDX-FileCopyrightText: 2017-2017 CSSlayer <wengxt@gmail.com>
package org.fcitx.fcitx5.android.data.pinyin;

import java.util.*;

/** Bounded, explicit syllable disambiguation. Chinese candidates belong to libime. */
public final class NineKeyPinyinModel {
    private static final List<String> SYLLABLES = Collections.unmodifiableList(Arrays.asList(
        "a ai an ang ao ba bai ban bang bao bei ben beng bi bian biang biao bie bin bing bo bong bu ca cai can cang cao ce cen ceng cha chai chan chang chao che chen cheng chi chong chou chu chua chuai chuan chuang chui chun chuo ci cong cou cu cuan cui cun cuo da dai dan dang dao de dei den deng di dia dian diao die din ding diu dong dou du duan dui dun duo e ei en eng er fa fan fang fei fen feng fiao fo fou fu ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo ha hai han hang hao he hei hen heng hong hou hu hua huai huan huang hui hun huo ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun ka kai kan kang kao ke kei ken keng kong kou ku kua kuai kuan kuang kui kun kuo la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu lo long lou lu luan lun luo lv lve m ma mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu n na nai nan nang nao ne nei nen neng ng ni nia nian niang niao nie nin ning niu nong nou nu nuan nun nuo nv nve o ou pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun r ran rang rao re ren reng ri rong rou ru rua ruan rui run ruo sa sai san sang sao se sen seng sha shai shan shang shao she shei shen sheng shi shou shu shua shuai shuan shuang shui shun shuo si song sou su suan sui sun suo ta tai tan tang tao te tei teng ti tian tiao tie ting tong tou tu tuan tui tun tuo wa wai wan wang wei wen weng wo wong wu xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun za zai zan zang zao ze zei zen zeng zha zhai zhan zhang zhao zhe zhei zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi zong zou zu zuan zui zun zuo".split(" ")));
    private String digits = "";
    public static List<String> syllables() { return SYLLABLES; }
    public String digits() { return digits; }
    public boolean append(char digit) {
        if (digit < '2' || digit > '9' || digits.length() >= 6) return false;
        digits += digit;
        return true;
    }
    public boolean backspace() {
        if (digits.isEmpty()) return false;
        digits = digits.substring(0, digits.length() - 1);
        return true;
    }
    public void clear() { digits = ""; }
    public List<String> choices() {
        if (digits.isEmpty()) return Collections.emptyList();
        List<String> result = new ArrayList<>();
        for (String value : SYLLABLES) if (encode(value).equals(digits)) result.add(value);
        return Collections.unmodifiableList(result);
    }
    /** An exact, explicitly chosen syllable, delimited for the original pinyin engine. */
    public String choose(String syllable) {
        if (!choices().contains(syllable)) return "";
        clear();
        return syllable + "'";
    }
    public static String encode(String syllable) {
        StringBuilder result = new StringBuilder();
        for (char letter : syllable.toCharArray()) {
            if (letter < 'a' || letter > 'z') throw new IllegalArgumentException("lowercase pinyin required");
            result.append("22233344455566677778889999".charAt(letter - 'a'));
        }
        return result.toString();
    }
}

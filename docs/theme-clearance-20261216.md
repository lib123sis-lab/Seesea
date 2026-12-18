# Seesea 主题素材复核 · 2026-12-18

现行随包署名见 [主题与影像](../app/src/main/assets/theme/credits.txt)。鲤白享有著作权的原创摄影、动态影像和南看海美术与动作设计采用 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)。海子照片保持原样。冥王星改用 NASA 自然色影像，SHA-256 为 b9a9e150878541b83e9dc3e50b7e8d7855aac8604870f745dcc5f5ac6683da7f。

## 12 月 16 日历史记录

本次以实际 Android 资源为准。风险等级供公开分发前筛查使用，不能替代授权文件。代码许可证不自动覆盖图片、品牌、声音或角色。此次仅更新私人构建。

## 南看海 · 配件替换复核

2026-12-16 用户批准六组配件预览并接入私人构建。下表列出替换前的发现，仅作历史审查。当前版本沿用原站立、眨眼、挥手和睡眠，替换打字、书写、翻译、耳机基础帧及专注、思考扩展姿态。六套工具使用独立的八帧局部光效。保留冰蓝围巾。生成工具为内置 imagegen，参考既有八姿态图，获批透明图 SHA-256 为 b29e0cf9e3ef32d1dfa524fec563a9b7820697d966a98153ca74c11b8ff3d99e。

本轮检查对象为当前应用资源。Git 历史、早期设计截图和外部归档不自动获得公开授权。角色源图和衍生物继续按私人构建管理。

### 替换前的审查

保留角色。用户说明角色由 GPT 绘制。旧生成记录还提到使用早期立像和参考图，注明仅限私人仓库和私人 APK。没有看到允许公开再分发全部参考图、标志或徽章的文件。建议把公开版美术与私人版分开管理，公开仓库历史、示例截图和 APK 都要检查。

|实际图案|出现位置|公开前建议|
|---|---|---|
|笔记本背面的苹果标志|v057/scenes/penguin 第 4 帧、v1 focused、v2 typing|优先替换为无标志、轮廓通用的笔记本。参见 [Apple 指引](https://www.apple.com/legal/intellectual-property/guidelinesfor3rdparties.html)|
|烫金盾徽、中央 H 和分区动物纹样|第 5、6 帧、v1 thinking 和 thinking_8f、v2 reading 和 handwriting|生成记录点名 Hogwarts 风格。未核实与原徽章完全一致。建议整块换成原创海浪或素面封皮，避免仅抹字母。|
|CASIO 字样|v2 calculator、translation|两个序列均改为无品牌通用设备，翻译可用双语卡片。|
|浅蓝围巾、黑色头戴耳机|多帧围巾、第 7 帧耳机|记录提及 UNIQLO、Sony WH-1000XM5，画面未见清晰品牌字样。纯色围巾与常见动作风险较低，耳机可简化为通用造型。|

路径均在 assets/theme 下，v1 和 v2 指 ext/v1/nankanhai 和 ext/v2/nankanhai。处理时覆盖 PNG、WebP、图集及导出源文件。不要仅修改 JSON 描述。挥手、眨眼、睡觉等普通动作不必因上述配件而取消。

[商标法](https://www.samr.gov.cn/zfjcj/tzgg/art/2023/art_cd64845f4ca1434b9f793ef14174f189.html)涉及标志的具体使用方式、来源识别及混淆等因素。道具上出现标志不等于已经构成侵权。具体美术图案的复制、改编及网络传播还需独立考虑[著作权法](https://www.ncac.gov.cn/xxfb/flfg/flfg_532/202103/t20210309_50530.html)。[OpenAI 条款](https://openai.com/policies/row-terms-of-use/)对用户和 OpenAI 之间输出权益的约定不能替代第三方许可。

## 本轮换图

- 南京梧桐街景，用户选定 11:15:49。FFmpeg 从底部裁去 264 像素白条，保留 4096 × 1848 后缩放。安庆江上落日，16:50:33 的原片和配套视频，视频转成无声循环 WebP，后以 tools/theme/stabilize_anqing.py 对齐日轮、舍弃片尾晃动并交叠首尾，保留 21 帧。两组个人素材应在公开前明确许可范围。
- [那烂陀寺 C 主塔近景](https://commons.wikimedia.org/wiki/File:Nalanda_ruins_and_archaeological_site.jpg)，Sarah Jamerson，[CC BY-SA 2.0](https://creativecommons.org/licenses/by-sa/2.0/)，保留署名和许可，改作须同方式共享。
- [卢浮宫 A 黄昏外景](https://commons.wikimedia.org/wiki/File:Cour_Napol%C3%A9on_at_dusk,_Louvre,_Paris.jpg)，Wilfredor，[CC0](https://creativecommons.org/publicdomain/zero/1.0/)。该许可针对摄影作品，未单独核实画面中现代建筑及灯光的其他权利，商业推广前宜另核。
- 已移除刘看山、武斗酷猫的主题入口和打包图集。旧名称用于迁移，历史提交未重写。

## 宇宙六图

[NASA 媒体规范](https://www.nasa.gov/nasa-brand-center/images-and-media/)要求注意第三方素材和背书限制。[JPL 图像使用政策](https://www.jpl.nasa.gov/jpl-image-use-policy/)有适用范围与例外。下列建议针对素材再分发，未取得额外的商业背书或全套 CC0 授权。

|素材与来源|署名与证据|公开建议|
|---|---|---|
|[太阳 SDO/AIA 304 Å](https://sdo.gsfc.nasa.gov/gallery/copyright/)|Courtesy of NASA/SDO and the AIA, EVE, and HMI science teams。2026-12-13 15:48:30 UT，latest 地址会变动。|保留时间与哈希，商用软件装饰用途先确认。|
|[地球 AS17-148-22727](https://www.nasa.gov/image-article/apollo-17-blue-marble/)|NASA/Apollo 17 crew，[公有领域说明](https://commons.wikimedia.org/wiki/File:The_Earth_seen_from_Apollo_17.jpg)|可保留署名分发，避免暗示背书。|
|[月亮 2024 第 0600 帧](https://svs.gsfc.nasa.gov/5187/)|NASA SVS / Ernie Wright / LRO，[SVS 规则](https://svs.gsfc.nasa.gov/help/)|未见该静帧另有限制，可保留署名分发，不含音乐。|
|[木星 PIA04866](https://science.nasa.gov/resource/cassini-jupiter-portrait/)|NASA/JPL/Space Science Institute，[Commons 说明](https://commons.wikimedia.org/wiki/File:Jupiter_close-up_from_Cassini.jpg)|有公有领域依据，保留完整联合署名，公开商业包前建议确认 SSI 权利范围。|
|[火星 PIA00407](https://images.nasa.gov/details/PIA00407)|NASA/JPL，[Commons 说明](https://commons.wikimedia.org/wiki/File:MARS-Viking.jpg)|有公有领域依据，可保留署名分发。|
|[土星 PIA21046](https://science.nasa.gov/resource/saturn-approaching-northern-summer/)|NASA/JPL-Caltech/Space Science Institute，[Commons 说明](https://commons.wikimedia.org/wiki/File:Saturn_-_PIA21046.jpg)|同木星。联合署名本身不能证明存在禁用条款。|

## 资源校验值 SHA-256

- scenery/sun.jpg  4d6972d34eba09f43b38c02046432da53e0d4e798c1f069b5bbf86a1bf4020d8
- scenery/earth.jpg  a68408d781f529434e210cf261c43fb529754659e300bbc9385a71441ecc0a83
- scenery/moon.jpg  61c55a73434f3c3f67b8cf17a1c49e0b8aa1a350af8df83b723b30d35a55bb08
- scenery/jupiter.jpg  15d9cfbd6dfe3e582630246c5f9b56c700d6c4180e7bbb6acbf94f8d4a5c3bcf
- scenery/mars.jpg  77ff162bc69d46c318b2990f7a89d56d5b1a8a95a63555df0c17dbe082bc7e8a
- scenery/saturn.jpg  80a81fcf6719857074be977f0eec86bbe5c304fdc164dcab11836d3488f6b7cf
- landmark/nanjing.webp  07d92d39d2c8eb1dbacfb6117eba49b595f2811631b7e2370f8ea5e979f7ba96
- scenery/anqing.webp  303883ec4c19ec0ada06dc562903f075c98b10dfb6ffe0b4eedd50ab2728126e
- scenery/anqing-motion.webp  55a12532ccba8587cfffe28b97195e4fb08f1bd806376c5164a6af37b5db9007
- landmark/nalanda.jpg  a264f4332013cea4a5a3db1c599866dfa93b9d3c814f98f3e706221707fa1050
- landmark/louvre.jpg  4c38b66e5c82f4e679f32abe3e25d07879a27cba1e5155f9e1a6a8a152f9e068

## 2026-12-17 宇宙主题补充

星座名表示天区，配图是该区域内的深空目标。观测图包含多波段合成或增强色，金星为雷达重建图。保留原图，显示时避开哈雷彗星扫描边框和 HCG 87 拼接空白。以下为来源追踪，公开分发前仍须逐图核对原页完整署名与第三方权利。

|文件|观测对象|来源及署名摘要|
|---|---|---|
|mercury.jpg|[水星 PIA15162](https://science.nasa.gov/photojournal/mercury-globe-0n-180e/)|NASA/JHUAPL/Carnegie Institution of Washington|
|venus.jpg|[金星 Venus-Full_Globe](https://science.nasa.gov/venus/)|NASA/JPL, Magellan|
|uranus.jpg|[天王星 PIA18182](https://science.nasa.gov/uranus/)|NASA/JPL-Caltech|
|neptune.jpg|[海王星 PIA01492](https://science.nasa.gov/photojournal/neptune-full-disk/)|NASA/JPL|
|pluto.jpg|[冥王星 True Colors of Pluto](https://science.nasa.gov/resource/true-colors-of-pluto/)|NASA/JHUAPL/SwRI/Alex Parker|
|halley.jpg|[哈雷彗星 ARC-1986-AC86-0720-4](https://images.nasa.gov/details/ARC-1986-AC86-0720-4)|NASA Ames / Kuiper Airborne Observatory, Charleston County School District CAN DO Project|
|aries.jpg|[白羊座 NGC 1156](https://science.nasa.gov/missions/hubble/hubble-views-a-galactic-marvel/)|ESA/Hubble & NASA, R. B. Tully, R. Jansen, R. Windhorst|
|taurus.jpg|[金牛座 蟹状星云](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-messier-catalog/messier-1/)|NASA, ESA, J. Hester and A. Loll (Arizona State University)|
|gemini.jpg|[双子座 NGC 2392](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-caldwell-catalog/caldwell-39/)|NASA, Andrew Fruchter and the ERO Team|
|cancer.jpg|[巨蟹座 NGC 2775](https://science.nasa.gov/missions/hubble/hubble-spots-feathered-spiral/)|ESA/Hubble & NASA, J. Lee and the PHANGS-HST Team, Judy Schmidt (Geckzilla)|
|leo.jpg|[狮子座 M66](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-messier-catalog/messier-66/)|NASA, ESA, Hubble Heritage (STScI/AURA)-ESA/Hubble Collaboration, Davide De Martin and Robert Gendler|
|virgo.jpg|[处女座 草帽星系](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-messier-catalog/messier-104/)|NASA and The Hubble Heritage Team (STScI/AURA)|
|libra.jpg|[天秤座 NGC 5793](https://science.nasa.gov/missions/hubble/hubble-peers-at-the-heart-of-ngc-5793/)|NASA, ESA and E. Perlman (Florida Institute of Technology)|
|scorpius.jpg|[天蝎座 蝴蝶星云](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-caldwell-catalog/caldwell-69/)|NASA, ESA and the Hubble SM4 ERO Team|
|sagittarius.jpg|[射手座 礁湖星云](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-messier-catalog/messier-8/)|NASA, ESA, M. Mutchler (STScI), Gladys Kober (NASA/Catholic University of America)|
|capricornus.jpg|[摩羯座 HCG 87](https://science.nasa.gov/asset/hubble/hickson-compact-group-87-a-minuet-of-four-galaxies/)|The Hubble Heritage Team (AURA/STScI/NASA)|
|aquarius.png|[水瓶座 螺旋星云](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-caldwell-catalog/caldwell-63/)|NASA, NOAO, ESA, the Hubble Helix Nebula Team, M. Meixner (STScI), T.A. Rector (NRAO)|
|pisces.jpg|[双鱼座 M74](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-messier-catalog/messier-74/)|ESA/Hubble & NASA, R. Chandar|

## 2026-12-17 自然与人文素材更新

用户确认南京、安庆、虎跳峡、三峡、杭州、桂林、信阳、洱海、金华、旅途、海子均为本人拍摄。2026-12-18 已指定上述随包摄影及动态影像署名鲤白，采用 CC BY-SA 4.0。桂林、洱海使用同次拍摄的无声片段，经稳定与首尾交叠处理。海子照片含伍恒山《海子传》序言节选，照片和被摄文字的权利范围分开记录。
柏林苍穹下、巴黎街头、黑塞故居、塞纳河、泰晤士河取自外部摄影作品。现行链接、作者与许可详见 app/src/main/assets/theme/credits.txt。黑塞故居名称按用户选定保留，照片为蒙塔尼奥拉黑塞博物馆入口。

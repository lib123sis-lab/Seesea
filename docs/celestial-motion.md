# 宇宙主题的运动与观测

## 轨道与时标

[行星根数](https://ssd.jpl.nasa.gov/planets/approx_pos.html)与[自转周期](https://ssd.jpl.nasa.gov/planets/phys_par.html)取自 JPL。冻结轨道根数，平近点角随时间线性变化。用牛顿法求解 M = E − e sin E，再以焦点为原点计算 x/a = cos E − e、y/a = √(1 − e²) sin E。轨道面按近心点、轨道倾角、升交点转入参考平面，从参考面上方 30° 观察。各主题独立缩放，轨道和焦点共用同一个投影。图中盘面放大以便看清细节。

|目标|运动依据与呈现|
|---|---|
|地球|地月质心近似，恒星日 0.99726968 天|
|[月球](https://science.nasa.gov/moon/moon-phases/)|地心平均轨道，同步自转。用真近点角与平近点角之差模拟经度天平动，朔望月 29.53059 天控制明暗分界|
|[太阳](https://science.nasa.gov/sun/facts/)|银河系局部近圆轨道，公转取约 2.3 亿年。表面示踪点的角速度按纬度正弦平方在赤道 25 日与极区 36 日之间插值|
|[水星](https://science.nasa.gov/mercury/facts/)|偏心率 0.205636，两次公转约三次自转|
|[金星](https://science.nasa.gov/venus/venus-facts/)|慢速逆向自转，恒星日约 243 天|
|火星|公转 686.98 天，恒星日约 24.62 小时|
|木星|快速自转，采用系统参考周期 0.41354 天|
|[土星](https://science.nasa.gov/saturn/facts/)|自转和环粒子独立。根据[环带半径](https://planetarynames.wr.usgs.gov/Page/Rings?rings=saturn)在 B 环与 A 环各取两个样本，角速度 √(GM/r³)，背面按盘面遮挡|
|[天王星](https://science.nasa.gov/uranus/facts/)|逆行、近横卧。带符号的自转周期与轴线倾角分开处理|
|海王星|公转约 165 年，自转约 16.11 小时|
|[冥王星](https://science.nasa.gov/resource/true-colors-of-pluto/)|大倾角、高偏心率，逆向自转。采用新视野号自然色照片|
|[哈雷彗星](https://science.nasa.gov/solar-system/comets/1p-halley/)|[JPL SBDB](https://ssd-api.jpl.nasa.gov/sbdb.api?sstr=1P&full-prec=true) 历元 JD 2439875.5，倾角 162.19053°、偏心率 0.967935996。蓝色等时轨迹记录经过的位置，离子尾沿背日方向，接近太阳时增强|

用 38 + 10 ln(P/27.32166) 秒表现一个公转周期，P 的单位为天。每个主题内的轨道速度保留开普勒面积定律。自转过快时单独放慢盘面示踪，每圈最短 16 秒。照片保留拍摄时的纹理和光照，示踪点显示可见半球的运动方向。相机角度、示踪点初相、大小及亮度用于视觉呈现。此模型用于展示运动规律，日期和位置不对应实时星历。

## 深空视场

采用[地平式望远镜的视场旋转](https://arxiv.org/abs/2111.02745)。模拟台址北纬 42° 或南纬 54°，从过中天前追踪至过中天后，一秒表现一分钟。时角 H 采用地球恒星日，纬度 φ 和目标赤纬 δ 决定视差角 q = atan2(sin H, tan φ cos δ − sin δ cos H)。过中天时保持原图朝向，循环时交叠两次观测。各目标的照片来自 [随包影像清单](../app/src/main/assets/theme/credits.txt)。

|天区|实拍对象|研究依据|
|---|---|---|
|白羊|NGC 1156|[恒星和电离气体运动](https://arxiv.org/abs/astro-ph/0207510)|
|金牛|M1|[脉冲星周围向外传播的亮纹](https://science.nasa.gov/mission/hubble/science/explore-the-night-sky/hubble-messier-catalog/messier-1/)|
|双子|NGC 2392|[双层膨胀壳](https://ntrs.nasa.gov/citations/19850044834)|
|巨蟹|NGC 2775|[盘内恒星与气体运动](https://research.unipd.it/retrieve/e14fb267-8c97-3de1-e053-1705fe0ac030/1999_AA_342_671_Corsini_DM_Sa.pdf)|
|狮子|M66|[伴星系引力扰动](https://esahubble.org/images/heic1006a/)|
|处女|M104|[核球恒星旋转](https://research.rug.nl/en/publications/the-bulge-of-m-104-stellar-content-and-kinematics/)|
|天秤|NGC 5793|[核区射电观测](https://arxiv.org/abs/1801.06332)|
|天蝎|NGC 6302|[双极叶自行](https://arxiv.org/abs/1105.3381)和[多期喷流](https://arxiv.org/abs/2303.16439)|
|射手|M8|[NGC 6530 星团非对称膨胀](https://arxiv.org/abs/1903.12176)|
|摩羯|HCG 87|[紧凑星系群相互作用](https://science.nasa.gov/image-article/apod-2003-july-31-galaxy-group-hcg-87/)|
|水瓶|NGC 7293|[彗状结与气壳不同的膨胀速度](https://academic.oup.com/mnras/article/281/3/L57/1026141)|
|双鱼|M74|[正面螺旋星系](https://esahubble.org/images/potw2235a/)|

## 局部运动与观测尺度

- 地球、水星、金星、火星、天王星、海王星和冥王星以轨道焦点作为光源。以投影平面的第三个正交分量除以日心距离确定明暗交界线的宽度和符号，阴影背向焦点。保留照片细节，夜面使用半透明遮罩。木星原片已有明显侧光，土星保留原片环影，月相单独按朔望周期计算。
- 泰晤士河反向流动时用向下取整提取循环相位，保证回流与顺流使用相同范围的采样坐标。

- 木星采用[气态巨行星大气观测综述](https://ntrs.nasa.gov/citations/20190001263)汇总的卡西尼飞掠前赤道双峰。南纬 7° 取 140 m/s，北纬 7° 取 100 m/s。按所在纬圈半径换算相对于系统 III 的东向角速度，其他纬度保留参考自转。照片只覆盖可见面。
- 金牛座从[哈勃的 1999 和 2024 年对比影像](https://science.nasa.gov/asset/hubble/crab-nebula-expansion-over-25-years/)第 0、100 帧提取中央 1080 像素方区。SIFT 特征配准到随包原图，1847 对中 1770 对满足 4 像素阈值。对局部对比度均衡后的影像做双向金字塔 Lucas–Kanade 跟踪，保留回投误差不超过 1.2 像素、径向一致度至少 0.92 的 24 个分散样点。用五秒呈现每段 25 年位移，轨迹淡出后重新显示。点位为对比视频的图像估计。其余 11 个深空目标只显示观测视场旋转。
- 泰晤士河塔桥采用[伦敦港潮流方向](https://pla.co.uk/sites/default/files/2024-07/Tideway_Code.pdf)与 [NOAA 半日潮分量](https://tidesandcurrents.noaa.gov/publications/Understanding_Tides_by_Steacy_finalFINAL11_30.pdf)。以 M2 周期 12.4206 小时为基准，压缩到 24.84 秒。积分流速得到位移，憩流期间保留独立的水面波动。初相位取落潮最大流速，未接入实时潮位。

# 南看海主题资产

原图在theme-assets/originals；来源与SHA256在theme-assets/sources.json。原始角色不重新生成。运行时只打包app/src/main/assets/theme/adelie两张透明PNG；不会加载原大图或联网。

在工程根目录安装Pillow后运行：

```bash
python3 tools/theme/pack_assets.py
```

此工具从原表情条透明裁切、等比缩放，输出72×128静态图、432×128六槽图集、六张明确标注的界面设计预览以及两份GIF。图集六槽全部保留，当前动作使用0→2→3→2→0；运行节奏见源码和来源记录。GIF缩短静止间隔便于预览，不能视为Android真实运行截图/性能证据。

纯画板不会出现企鹅纹理；识别只取笔画坐标，不读取主题图。运行时控制在PenguinAvatarView，颜色角色在PenguinTheme，系统状态在ThemeManager，三者与识别/算式逻辑分离。

声明的配色可运行python3 tools/theme/check_contrast.py检查不透明颜色对；不包含透明度、禁用或设备渲染效果。

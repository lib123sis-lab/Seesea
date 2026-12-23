#!/usr/bin/env python3
"""Check settings theme bindings and opaque fallback text colors with no Android runtime."""
from pathlib import Path
from xml.etree import ElementTree

RES = Path(__file__).resolve().parents[2] / "app/src/main/res"
ROLES = {
    "accent": "Primary Secondary Tertiary",
    "accent_soft": "PrimaryContainer SecondaryContainer TertiaryContainer",
    "text": "OnSurface OnPrimaryContainer OnSecondaryContainer OnTertiaryContainer",
    "background": "Surface SurfaceContainerLowest OnPrimary OnSecondary OnTertiary",
    "header": "SurfaceContainerLow SurfaceContainer SurfaceContainerHigh SurfaceContainerHighest SurfaceVariant",
    "secondary": "OnSurfaceVariant ControlNormal Outline",
    "outline": "OutlineVariant",
}


def luminance(color):
    r, g, b = bytes.fromhex(color.removeprefix("#"))
    def linear(channel):
        x = channel / 255
        return x / 12.92 if x <= 0.04045 else ((x + 0.055) / 1.055) ** 2.4
    return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)


def main():
    styles = ElementTree.parse(RES / "values/settings_styles.xml")
    for name in ("Theme.FcitxSettingsTheme", "ThemeOverlay.Fcitx.SettingsPalette"):
        style = styles.find(f"style[@name='{name}']")
        if style is None:
            raise ValueError(name)
        bindings = {node.attrib["name"]: node.text for node in style.findall("item")}
        for color, roles in ROLES.items():
            for role in roles.split():
                if bindings.get("color" + role) != "@color/settings_" + color:
                    raise ValueError(f"{name} color{role} must follow settings_{color}")
    for directory in ("values", "values-night"):
        colors = ElementTree.parse(RES / directory / "settings_colors.xml")
        values = {node.attrib["name"]: node.text for node in colors.findall("color")}
        tones = {}
        for role in ROLES:
            key = "settings_" + role
            expected = "@color/" + key + "_fallback" if directory == "values" else None
            if values.get(key) != expected:
                raise ValueError(f"{directory} overrides dynamic color {key}")
            tones[role] = luminance(values[key + "_fallback"])
        ratios = []
        for fg in ("text", "secondary", "accent"):
            for bg in ("header", "background"):
                low, high = sorted((tones[fg], tones[bg]))
                contrast = (high + 0.05) / (low + 0.05)
                if contrast < 4.5:
                    raise ValueError(f"{directory} {fg} on {bg}: {contrast:.2f}")
                ratios.append(contrast)
        print(f"{directory}: minimum text contrast {min(ratios):.2f}")


if __name__ == "__main__":
    main()

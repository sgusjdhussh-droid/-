#!/usr/bin/env python3
"""Regression checks for Wesal Android color contrast and XML accessibility."""

from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "android/app/src/main/res"


PAIRS = (
    ("text_primary", "bg_app"),
    ("text_primary", "bg_surface"),
    ("text_secondary", "bg_surface"),
    ("text_primary", "brand_primary_soft"),
    ("text_secondary", "brand_primary_soft"),
    ("brand_primary", "brand_primary_soft"),
    ("text_secondary", "bg_pill"),
    ("text_secondary", "bg_surface_elevated"),
    ("text_secondary", "bg_banner"),
    ("brand_primary", "bg_surface_elevated"),
    ("brand_primary", "bg_banner"),
    ("brand_on_primary", "brand_primary"),
    ("settings_tab_text", "settings_tab_background"),
    ("status_read", "bg_app"),
    ("status_online", "bg_surface"),
    ("status_typing", "bg_surface"),
    ("status_typing", "bg_pill"),
    ("status_warn_text", "bg_surface"),
    ("status_warn_text", "bg_app"),
    ("status_danger", "bg_surface"),
    ("text_on_bubble_in_meta", "bubble_in"),
    ("brand_primary", "bubble_in"),
    ("text_on_bubble_out", "bubble_out_start"),
    ("text_on_bubble_out", "bubble_out_end"),
    ("text_on_bubble_out_meta", "bubble_out_start"),
    ("text_on_bubble_out_meta", "bubble_out_end"),
    ("status_read_outgoing", "bubble_out_start"),
    ("status_read_outgoing", "bubble_out_end"),
    ("status_danger_outgoing", "bubble_out_start"),
    ("status_danger_outgoing", "bubble_out_end"),
    ("status_danger_on_warn", "bg_warn"),
    ("text_on_pink_badge", "accent_pink"),
    ("text_on_pink_badge", "accent_pink_end"),
    ("text_on_brand_soft", "brand_primary_soft"),
)


def parse_colors(directory: str) -> dict[str, str]:
    def read(path: Path) -> dict[str, str]:
        root = ET.parse(path).getroot()
        return {
            element.attrib["name"]: (element.text or "").strip()
            for element in root
            if element.tag == "color" and "name" in element.attrib
        }

    # Android night resources override only the tokens they define; merge
    # the default palette first to model normal resource fallback.
    colors = read(RES / "values/colors.xml")
    if directory != "values":
        colors.update(read(RES / directory / "colors.xml"))
    return colors


def relative_luminance(color: str) -> float:
    value = color.removeprefix("#")
    if len(value) == 8:  # ARGB: ignore alpha for these opaque theme tokens.
        value = value[2:]
    if len(value) != 6:
        raise ValueError(f"Expected an opaque #RRGGBB color, got {color!r}")

    channels = [int(value[index:index + 2], 16) / 255 for index in (0, 2, 4)]
    linear = [
        channel / 12.92 if channel <= 0.04045
        else ((channel + 0.055) / 1.055) ** 2.4
        for channel in channels
    ]
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]


def contrast_ratio(foreground: str, background: str) -> float:
    first = relative_luminance(foreground)
    second = relative_luminance(background)
    lighter, darker = max(first, second), min(first, second)
    return (lighter + 0.05) / (darker + 0.05)


class WesalColorContrastTest(unittest.TestCase):
    def test_warning_banner_text_is_legible_over_warning_fill(self) -> None:
        android = "{http://schemas.android.com/apk/res/android}"
        for layout in ("activity_chat.xml", "activity_main.xml"):
            root = ET.parse(RES / "layout" / layout).getroot()
            banner = next(
                element for element in root.iter()
                if element.attrib.get(android + "id") == "@+id/tvOfflineBar"
            )
            background_ref = banner.attrib[android + "background"]
            text_ref = banner.attrib[android + "textColor"]
            self.assertEqual("@color/status_warn", background_ref)
            for directory in ("values", "values-night"):
                palette = parse_colors(directory)
                with self.subTest(layout=layout, theme=directory):
                    background = palette[background_ref.removeprefix("@color/")]
                    foreground = text_ref if text_ref.startswith("#") else palette[text_ref.removeprefix("@color/")]
                    self.assertGreaterEqual(contrast_ratio(foreground, background), 4.5)

    def test_avatar_gradient_palette_keeps_white_initials_legible(self) -> None:
        # UiKit.avatarGradient uses 0.82x and 0.62x RGB shades of each base.
        palette = ("#7C3AED", "#6366F1", "#A855F7", "#D946EF", "#8B5CF6", "#6D28D9", "#9333EA", "#5B5BD6")
        for base in palette:
            shades = []
            for factor in (0.82, 0.62):
                channels = [int(base[index:index + 2], 16) for index in (1, 3, 5)]
                shades.append("#" + "".join(f"{min(255, int(channel * factor)):02X}" for channel in channels))
            with self.subTest(base=base):
                for shade in shades:
                    self.assertGreaterEqual(
                        contrast_ratio("#FFFFFF", shade), 4.5,
                        f"white initials on avatar shade {shade} from {base}",
                    )

    def test_required_pairs_meet_wcag_aa_for_normal_text_in_both_themes(self) -> None:
        for directory in ("values", "values-night"):
            colors = parse_colors(directory)
            for foreground_name, background_name in PAIRS:
                with self.subTest(
                    theme=directory,
                    foreground=foreground_name,
                    background=background_name,
                ):
                    self.assertIn(foreground_name, colors)
                    self.assertIn(background_name, colors)
                    ratio = contrast_ratio(
                        colors[foreground_name], colors[background_name]
                    )
                    self.assertGreaterEqual(ratio, 4.5, f"contrast={ratio:.2f}:1")

    def test_declared_interactive_targets_are_at_least_48dp(self) -> None:
        android = "{http://schemas.android.com/apk/res/android}"
        dimensions: dict[str, str] = {}
        for path in (RES / "values").glob("*.xml"):
            root = ET.parse(path).getroot()
            dimensions.update({
                element.attrib["name"]: (element.text or "").strip()
                for element in root
                if element.tag == "dimen" and "name" in element.attrib
            })

        def dp_value(value: str) -> float | None:
            if value.endswith("dp"):
                try:
                    return float(value[:-2])
                except ValueError:
                    return None
            if value.startswith("@dimen/"):
                return dp_value(dimensions.get(value.split("/", 1)[1], ""))
            return None

        failures = []
        for path in (RES / "layout").glob("*.xml"):
            for element in ET.parse(path).getroot().iter():
                tag = element.tag.rsplit("}", 1)[-1]
                interactive = (
                    tag.endswith("Button")
                    or tag in {"CheckBox", "RadioButton", "Switch", "SwitchCompat", "SwitchMaterial"}
                    or element.attrib.get(android + "clickable") == "true"
                    or element.attrib.get(android + "focusable") == "true"
                    or android + "onClick" in element.attrib
                )
                if not interactive:
                    continue
                view_id = element.attrib.get(android + "id")
                for axis, minimum_axis in (("layout_height", "minHeight"), ("layout_width", "minWidth")):
                    size = dp_value(element.attrib.get(android + axis, ""))
                    minimum = dp_value(element.attrib.get(android + minimum_axis, "")) or 0
                    if size is not None and 0 < size < 48 and minimum < 48:
                        failures.append((path.name, view_id, axis, size))
        self.assertEqual([], failures, f"undersized declared button targets: {failures}")

    def test_xml_clickable_views_are_not_hidden_from_accessibility(self) -> None:
        android = "{http://schemas.android.com/apk/res/android}"
        failures = []
        for path in (RES / "layout").glob("*.xml"):
            for element in ET.parse(path).getroot().iter():
                clickable = element.attrib.get(android + "clickable") == "true" or android + "onClick" in element.attrib
                if clickable and element.attrib.get(android + "importantForAccessibility") == "no":
                    failures.append((path.name, element.attrib.get(android + "id")))
        self.assertEqual([], failures, f"clickable views hidden from accessibility: {failures}")

    def test_clickable_image_views_have_accessible_descriptions(self) -> None:
        android = "{http://schemas.android.com/apk/res/android}"
        failures = []
        for path in (RES / "layout").glob("*.xml"):
            for element in ET.parse(path).getroot().iter():
                tag = element.tag.rsplit("}", 1)[-1]
                is_image = tag in {"ImageView", "ImageButton"} or tag.endswith("ImageView")
                if not is_image:
                    continue
                if element.attrib.get(android + "clickable") != "true" and android + "onClick" not in element.attrib:
                    continue
                description = element.attrib.get(android + "contentDescription", "").strip()
                if not description:
                    failures.append((path.name, element.attrib.get(android + "id")))
        self.assertEqual([], failures, f"clickable image views without descriptions: {failures}")

    def test_xml_clickable_views_are_keyboard_focusable(self) -> None:
        android = "{http://schemas.android.com/apk/res/android}"
        failures = []
        for path in (RES / "layout").glob("*.xml"):
            for element in ET.parse(path).getroot().iter():
                if element.attrib.get(android + "clickable") == "true" and element.attrib.get(android + "focusable") != "true":
                    failures.append((path.name, element.attrib.get(android + "id")))
        self.assertEqual([], failures, f"clickable views not focusable: {failures}")

    def test_image_buttons_have_explicit_accessibility_descriptions(self) -> None:
        android = "{http://schemas.android.com/apk/res/android}"
        failures = []
        for path in (RES / "layout").glob("*.xml"):
            for element in ET.parse(path).getroot().iter():
                if element.tag.rsplit("}", 1)[-1] != "ImageButton":
                    continue
                if android + "contentDescription" not in element.attrib:
                    failures.append((path.name, element.attrib.get(android + "id")))
        self.assertEqual([], failures, f"ImageButtons missing descriptions: {failures}")

    def test_visible_controls_have_static_or_documented_dynamic_labels(self) -> None:
        android = "{http://schemas.android.com/apk/res/android}"
        dynamic_labels = {"cbMember", "btnPersonAction"}
        failures = []
        for path in (RES / "layout").glob("*.xml"):
            for element in ET.parse(path).getroot().iter():
                tag = element.tag.rsplit("}", 1)[-1]
                is_control = (
                    tag.endswith("Button")
                    or tag in {"Button", "ImageButton", "CheckBox", "RadioButton", "Switch", "SwitchCompat", "SwitchMaterial"}
                )
                if not is_control or element.attrib.get(android + "visibility") == "gone":
                    continue
                view_id = element.attrib.get(android + "id", "").split("/")[-1]
                has_label = bool(element.attrib.get(android + "text", "").strip())
                has_description = bool(element.attrib.get(android + "contentDescription", "").strip())
                if not has_label and not has_description and view_id not in dynamic_labels:
                    failures.append((path.name, view_id or tag))
        self.assertEqual([], failures, f"visible controls without accessible labels: {failures}")


if __name__ == "__main__":
    unittest.main(verbosity=2)

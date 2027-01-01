extends RefCounted
## Playful cartoon UI theme for the `assets/ui` visual identity.
##
## The main menu uses the supplied background/logo artwork directly, while the
## controls are built as real Godot controls with this Theme so labels can be
## localised (English + Arabic), profile data stays live, and every action has
## proper hover/focus/press feedback. Palette and shapes follow
## assets/ui/menu/menu_bg_alt.jpeg.
##
## Usage: const Cartoon := preload("res://scripts/cartoon_ui.gd")

const MobileUX := preload("res://scripts/mobile_ux.gd")
const Tokens := preload("res://scripts/ui_tokens.gd")
const HexStyleBox := preload("res://scripts/hex_stylebox.gd")

const FONT_PATH := "res://assets/fonts/game_font.tres"

# Flat cartoon roles used by the refreshed menu and match-setup screens.
# Styles are built from the shared token file so both screens stay identical.
const ROLE_PRIMARY := "primary"
const ROLE_CREAM := "cream"
const ROLE_LILAC := "lilac"
const ROLE_GHOST := "ghost"
const ROLE_CARD := "card"
const ROLE_STEPPER := "stepper"
const ROLE_QUICK := "quick"
const ROLE_ICON := "icon"
const ROLE_DANGER := "danger"

# Shared cartoon button art. Primary actions use the yellow/ribbon pill,
# everything else uses the pink pill. Both are drawn as 9-patch styleboxes so
# they keep their hand-drawn edges at every button size.
const PRIMARY_BTN_TEX := preload("res://assets/ui/menu/primary_button.png")
const SECONDARY_BTN_TEX := preload("res://assets/ui/menu/secondary_button.png")
const SECONDARY_BTN_REGION := Rect2(15, 31, 365, 71)
const BOARD_BG_TEX := preload("res://assets/ui/menu/buttons_bg.png")
# Trimmed to the painted board, dropping the transparent side padding. The
# bottom shadow is part of the art, so it stays in the region.
const BOARD_BG_REGION := Rect2(33, 0, 846, 1143)
# Widgets (settings/shop/results/lobby/pause) use the new purple pin-board.
const WIDGET_BG_TEX := preload("res://assets/ui/menu/rectangleBG.png")
const WIDGET_BG_REGION := Rect2(39, 32, 1276, 710)
# New labelled buttons for every non-main-menu button.
# Teaching / credits sheet: a light lavender pin-board with a ribbon banner
# across the top. Used as a flat (non 9-patch) background behind the two long
# text panels so the ribbon and the pins keep their proportions.
const TEACH_PANEL_TEX := preload("res://assets/ui/menu/teach-panel.png")
const YELLOW_BTN_TEX := preload("res://assets/ui/menu/yellow-btn.png")
const GRAY_BTN_TEX := preload("res://assets/ui/menu/gray-btn.png")
const RED_BTN_TEX := preload("res://assets/ui/menu/red-btn.png")
# The source art carries a wide transparent margin around the painted pill.
# Cropping to the paint before scaling is what keeps the 9-patch from squeezing
# the whole button into the stretched centre slice (which rendered as a thin
# stripe on the LAN panel). One pixel of breathing room keeps the soft outline.
const YELLOW_BTN_REGION := Rect2(40, 99, 544, 224)
const GRAY_BTN_REGION := Rect2(37, 98, 550, 220)
const RED_BTN_REGION := Rect2(50, 76, 524, 265)
# New square artwork for icon-only buttons (reset/back/close/steppers).
const RECT_YELLOW_TEX := preload("res://assets/ui/menu/rectangle-yellow-btn.png")
const RECT_GRAY_TEX := preload("res://assets/ui/menu/rectangle-gray-btn.png")
const RECT_RED_TEX := preload("res://assets/ui/menu/rectangle-red-btn.png")
const RECT_YELLOW_REGION := Rect2(32, 32, 448, 448)
const RECT_GRAY_REGION := Rect2(42, 41, 428, 430)
const RECT_RED_REGION := Rect2(49, 50, 413, 413)

const ICON_DIR := "res://assets/icons/"

const STYLE_PRIMARY := 0
const STYLE_NORMAL := 1
const STYLE_GHOST := 2
const STYLE_DANGER := 3

# Compatibility with UIKit color references. The values come from the shared
# token file so the menu, match setup and every dialog agree on one palette.
const COLOR_PRIMARY := Tokens.YELLOW
const COLOR_DANGER := Tokens.PINK
const COLOR_PANEL := Tokens.PURPLE_PANEL
const COLOR_DIM := Tokens.OVERLAY_DIM
const COLOR_TEXT_DARK := Tokens.INK

const INK := Tokens.INK
const INK_SOFT := Tokens.INK_SOFT
const PURPLE_DARK := Tokens.PURPLE_DARK
const PURPLE := Tokens.PURPLE
const PURPLE_LIGHT := Tokens.PURPLE_LIGHT
const PURPLE_PANEL := Tokens.PURPLE_PANEL
const PINK := Tokens.PINK
const PINK_LIGHT := Tokens.PINK_LIGHT
const YELLOW := Tokens.YELLOW
const YELLOW_LIGHT := Tokens.YELLOW_LIGHT
const CREAM := Tokens.CREAM
const CREAM_HOVER := Tokens.CREAM_HOVER
const WHITE := Tokens.WHITE_WARM
const SKY := Tokens.SKY
const TEXT_ON_PURPLE := Tokens.TEXT_ON_PURPLE
const TEXT_MUTED_ON_PURPLE := Tokens.TEXT_MUTED_ON_PURPLE

static var _theme: Theme
static var _font: Font
static var _icon_cache: Dictionary = {}


static func font() -> Font:
	if _font == null:
		var base = load(FONT_PATH) if ResourceLoader.exists(FONT_PATH) else null
		# game_font.tres pairs the Funplay Arabic display face with an emboldened Noto Sans
		# Arabic fallback for digits, punctuation and Arabic.
		_font = base if base is Font else ThemeDB.fallback_font
	return _font


## Locale direction without assuming the GameManager autoload exists (the menu
## also builds a static preview inside the editor).
static func rtl_ui() -> bool:
	var tree := Engine.get_main_loop() as SceneTree
	if tree == null or tree.root == null:
		return false
	var gm := tree.root.get_node_or_null(^"GameManager")
	if gm != null and gm.has_method("is_rtl"):
		return bool(gm.call("is_rtl"))
	return false


static func stylebox(
	bg: Color,
	radius := 18,
	border := Color(0, 0, 0, 0),
	border_width := 0,
	margin := 12,
	shadow := 0,
	shadow_color := Color(0, 0, 0, 0.24),
	shadow_offset := Vector2(0, 5)
) -> StyleBoxFlat:
	var sb := StyleBoxFlat.new()
	sb.bg_color = bg
	sb.set_corner_radius_all(radius)
	sb.set_border_width_all(border_width)
	sb.border_color = border
	sb.set_content_margin_all(margin)
	sb.anti_aliasing = true
	if shadow > 0:
		sb.shadow_color = shadow_color
		sb.shadow_size = shadow
		sb.shadow_offset = shadow_offset
	return sb


static func theme() -> Theme:
	if _theme != null:
		return _theme
	var th := Theme.new()
	th.default_font = font()
	th.default_font_size = 22

	# Default Button look is the pink secondary pill. Primary, ghost and danger
	# buttons override these styles per instance.
	th.set_stylebox("normal", "Button", _button_box(STYLE_NORMAL, false))
	th.set_stylebox("hover", "Button", _button_box(STYLE_NORMAL, true))
	th.set_stylebox("pressed", "Button", _button_box(STYLE_NORMAL, false, true))
	th.set_stylebox("disabled", "Button", _button_box(STYLE_NORMAL, false, false, true))
	var default_focus := stylebox(Color(0, 0, 0, 0), 20, YELLOW, 4, 0)
	default_focus.expand_margin_left = 2
	default_focus.expand_margin_top = 2
	default_focus.expand_margin_right = 2
	default_focus.expand_margin_bottom = 2
	th.set_stylebox("focus", "Button", default_focus)
	th.set_color("font_color", "Button", INK)
	th.set_color("font_hover_color", "Button", INK)
	th.set_color("font_pressed_color", "Button", INK)
	th.set_color("font_focus_color", "Button", INK)
	th.set_color("font_disabled_color", "Button", Color(0.14, 0.06, 0.25, 0.45))
	th.set_font_size("font_size", "Button", 24)
	th.set_constant("outline_size", "Button", 0)
	th.set_constant("h_separation", "Button", 8)
	th.set_color("font_outline_color", "Button", PURPLE_DARK)
	th.set_color("icon_normal_color", "Button", INK)
	th.set_color("icon_hover_color", "Button", INK)
	th.set_color("icon_pressed_color", "Button", INK)
	th.set_color("icon_focus_color", "Button", INK)

	th.set_color("font_color", "Label", WHITE)
	th.set_font_size("font_size", "Label", 22)

	# CheckButton uses the Button styleboxes as a fallback, which would put a
	# full pill behind its small switch. Keep toggles clean: the switch icon is
	# the only visual, like before the texture pass.
	var empty_toggle := StyleBoxEmpty.new()
	for state in ["normal", "hover", "pressed", "disabled", "focus"]:
		th.set_stylebox(state, "CheckButton", empty_toggle)
	th.set_color("font_color", "CheckButton", WHITE)
	th.set_color("font_hover_color", "CheckButton", YELLOW_LIGHT)
	th.set_color("font_pressed_color", "CheckButton", YELLOW)
	th.set_color("font_focus_color", "CheckButton", YELLOW_LIGHT)
	th.set_font_size("font_size", "CheckButton", 20)

	# Toggle switch art (pill + knob) replaces Godot's tiny default check icon.
	var sw_on := _switch_texture(true)
	var sw_off := _switch_texture(false)
	var sw_on_dis := _switch_texture(true, true)
	var sw_off_dis := _switch_texture(false, true)
	th.set_icon("checked", "CheckButton", sw_on)
	th.set_icon("checked_mirrored", "CheckButton", sw_on)
	th.set_icon("unchecked", "CheckButton", sw_off)
	th.set_icon("unchecked_mirrored", "CheckButton", sw_off)
	th.set_icon("checked_disabled", "CheckButton", sw_on_dis)
	th.set_icon("checked_disabled_mirrored", "CheckButton", sw_on_dis)
	th.set_icon("unchecked_disabled", "CheckButton", sw_off_dis)
	th.set_icon("unchecked_disabled_mirrored", "CheckButton", sw_off_dis)

	# Sliders: a visible rounded track, a yellow fill and a chunky knob.
	th.set_stylebox("slider", "HSlider", stylebox(Color(0.1, 0.03, 0.22, 0.6), 8, Color(1, 1, 1, 0.2), 2, 6))
	th.set_stylebox("grabber_area", "HSlider", stylebox(YELLOW, 8, Color(0, 0, 0, 0), 0, 6))
	th.set_stylebox("grabber_area_highlight", "HSlider", stylebox(YELLOW_LIGHT, 8, Color(0, 0, 0, 0), 0, 6))
	var knob := _knob_texture(YELLOW)
	var knob_hi := _knob_texture(YELLOW_LIGHT)
	th.set_icon("grabber", "HSlider", knob)
	th.set_icon("grabber_highlight", "HSlider", knob_hi)
	th.set_icon("grabber_disabled", "HSlider", _knob_texture(Color(0.6, 0.55, 0.7)))

	th.set_stylebox("panel", "PanelContainer", stylebox(PURPLE_PANEL, 26, PURPLE_DARK, 4, 18, 12, Color(0.05, 0.01, 0.12, 0.4), Vector2(0, 7)))
	th.set_stylebox("panel", "Panel", stylebox(Color(1, 1, 1, 0.14), 14, Color(1, 1, 1, 0.25), 2, 0))

	th.set_stylebox("scroll", "VScrollBar", stylebox(Tokens.SCROLL_TRACK, 8, Color(0, 0, 0, 0), 0, 5))
	th.set_stylebox("grabber", "VScrollBar", stylebox(Tokens.SCROLL_GRABBER, 8, Color(0, 0, 0, 0), 0, 5))
	th.set_stylebox("grabber_highlight", "VScrollBar", stylebox(Tokens.SCROLL_GRABBER_HOVER, 8, Color(0, 0, 0, 0), 0, 5))
	th.set_stylebox("grabber_pressed", "VScrollBar", stylebox(Tokens.SCROLL_GRABBER_PRESSED, 8, Color(0, 0, 0, 0), 0, 5))

	_theme = th
	return _theme


## Anti-aliased coverage (0..1) from a signed distance in pixels.
static func _cov(d: float) -> float:
	return clampf(0.5 - d, 0.0, 1.0)


## Alpha-composite `top` over `base` (straight alpha).
static func _over(base: Color, top: Color) -> Color:
	var oa := top.a + base.a * (1.0 - top.a)
	if oa <= 0.0001:
		return Color(0, 0, 0, 0)
	var rgb := (Vector3(top.r, top.g, top.b) * top.a + Vector3(base.r, base.g, base.b) * base.a * (1.0 - top.a)) / oa
	return Color(rgb.x, rgb.y, rgb.z, oa)


## Pill-shaped on/off switch drawn once at theme-build time (no imported art).
static var _switch_frames: Array[ImageTexture] = []

static func animate_switch(control: CheckButton, on: bool) -> void:
	if MobileUX.should_reduce_motion():
		return
	var previous: Tween = control.get_meta(&"switch_animation") if control.has_meta(&"switch_animation") else null
	if previous != null and previous.is_valid():
		previous.kill()
	var tw := control.create_tween()
	control.set_meta(&"switch_animation", tw)
	var start := float(control.get_meta(&"switch_position", 0.0 if on else 1.0))
	var finish := 1.0 if on else 0.0
	var frame := func(value: float) -> void:
		control.set_meta(&"switch_position", value)
		var index := clampi(roundi(value * 6.0), 0, 6)
		if _switch_frames.is_empty():
			_switch_frames.resize(7)
		if _switch_frames[index] == null:
			_switch_frames[index] = _switch_texture(on, false, float(index) / 6.0)
		var state := "checked" if on else "unchecked"
		for key in [state, state + "_mirrored"]:
			control.add_theme_icon_override(key, _switch_frames[index])
	frame.call(start)
	tw.tween_method(frame, start, finish, 0.17).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)
	tw.tween_callback(func() -> void:
		control.remove_meta(&"switch_position")
		for key in ["checked", "unchecked", "checked_mirrored", "unchecked_mirrored"]:
			control.remove_theme_icon_override(key)
	)


static func _switch_texture(on: bool, disabled := false, slide := -1.0) -> ImageTexture:
	var w := 68
	var h := 38
	var img := Image.create(w, h, false, Image.FORMAT_RGBA8)
	var r := h * 0.5
	var bw := 3.0
	var progress := (1.0 if on else 0.0) if slide < 0.0 else slide
	var fill := Color("#3a225f").lerp(YELLOW, progress)
	var border := Color(1, 1, 1, 0.45).lerp(PURPLE_DARK, progress)
	var knob_fill := WHITE
	var knob_r := r - 6.0
	var kx := lerpf(r, w - r, progress)
	var alpha_mul := 0.45 if disabled else 1.0
	for y in h:
		for x in w:
			var p := Vector2(x + 0.5, y + 0.5)
			var cx := clampf(p.x, r, w - r)
			var d := Vector2(p.x - cx, p.y - r).length()
			var col := Color(border.r, border.g, border.b, _cov(d - r) * border.a)
			col = _over(col, Color(fill.r, fill.g, fill.b, _cov(d - (r - bw))))
			var dk := (p - Vector2(kx, r)).length()
			col = _over(col, Color(PURPLE_DARK.r, PURPLE_DARK.g, PURPLE_DARK.b, _cov(dk - knob_r)))
			col = _over(col, Color(knob_fill.r, knob_fill.g, knob_fill.b, _cov(dk - (knob_r - 2.0))))
			col.a *= alpha_mul
			img.set_pixel(x, y, col)
	return ImageTexture.create_from_image(img)


## Round slider knob with a dark outline.
static func _knob_texture(fill: Color, size := 36) -> ImageTexture:
	var img := Image.create(size, size, false, Image.FORMAT_RGBA8)
	var c := size * 0.5
	for y in size:
		for x in size:
			var d := Vector2(x + 0.5 - c, y + 0.5 - c).length()
			var col := Color(PURPLE_DARK.r, PURPLE_DARK.g, PURPLE_DARK.b, _cov(d - (c - 1.0)))
			col = _over(col, Color(fill.r, fill.g, fill.b, _cov(d - (c - 5.0))))
			col = _over(col, Color(1, 1, 1, 0.55 * _cov(Vector2(x + 0.5 - c * 0.78, y + 0.5 - c * 0.7).length() - size * 0.09)))
			img.set_pixel(x, y, col)
	return ImageTexture.create_from_image(img)


static func _button_box(style: int, hover: bool, pressed := false, disabled := false) -> StyleBoxTexture:
	var tex := GRAY_BTN_TEX
	var region := GRAY_BTN_REGION
	match style:
		STYLE_PRIMARY:
			tex = YELLOW_BTN_TEX
			region = YELLOW_BTN_REGION
		STYLE_DANGER:
			tex = RED_BTN_TEX
			region = RED_BTN_REGION
	var state := "disabled" if disabled else ("pressed" if pressed else ("hover" if hover else "normal"))
	var sb := _art_button_style(tex, region, state, ART_WIDE_EDGE_X, ART_WIDE_EDGE_Y, 16, 4)
	if style == STYLE_GHOST:
		sb.modulate_color = sb.modulate_color.darkened(0.12)
	return sb


## Tiny square/round controls (icon buttons, +/- steppers) cannot use the wide
## pill art without distorting it, so they get a solid chip in the same palette.
static func _compact_button_box(style: int, hover: bool, pressed := false, disabled := false) -> StyleBoxTexture:
	var tex := RECT_GRAY_TEX
	var region := RECT_GRAY_REGION
	match style:
		STYLE_PRIMARY:
			tex = RECT_YELLOW_TEX
			region = RECT_YELLOW_REGION
		STYLE_DANGER:
			tex = RECT_RED_TEX
			region = RECT_RED_REGION
	var state := "disabled" if disabled else ("pressed" if pressed else ("hover" if hover else "normal"))
	return _art_button_style(tex, region, state, ART_SQUARE_EDGE, ART_SQUARE_EDGE, 6, 4)


static func _style_button(b: Button, style: int, compact := false) -> void:
	if compact:
		b.add_theme_stylebox_override("normal", _compact_button_box(style, false))
		b.add_theme_stylebox_override("hover", _compact_button_box(style, true))
		b.add_theme_stylebox_override("pressed", _compact_button_box(style, false, true))
		b.add_theme_stylebox_override("disabled", _compact_button_box(style, false, false, true))
	else:
		b.add_theme_stylebox_override("normal", _button_box(style, false))
		b.add_theme_stylebox_override("hover", _button_box(style, true))
		b.add_theme_stylebox_override("pressed", _button_box(style, false, true))
		b.add_theme_stylebox_override("disabled", _button_box(style, false, false, true))
	var focus_color := PINK if style == STYLE_PRIMARY else YELLOW
	var focus_box := stylebox(Color(0, 0, 0, 0), 20, focus_color, 4, 0)
	focus_box.expand_margin_left = 2
	focus_box.expand_margin_top = 2
	focus_box.expand_margin_right = 2
	focus_box.expand_margin_bottom = 2
	b.add_theme_stylebox_override("focus", focus_box)

	match style:
		STYLE_PRIMARY:
			b.add_theme_color_override("font_color", INK)
			b.add_theme_color_override("font_hover_color", INK)
			b.add_theme_color_override("font_pressed_color", INK)
			b.add_theme_color_override("font_focus_color", INK)
			b.add_theme_color_override("font_disabled_color", Color(INK.r, INK.g, INK.b, 0.45))
			# The light outline eats the thin Arabic fallback glyphs on the
			# yellow pill, so Arabic primary buttons use a clean ink fill.
			if GameManager.is_rtl():
				b.add_theme_color_override("font_outline_color", Color(0, 0, 0, 0))
				b.add_theme_constant_override("outline_size", 0)
			else:
				b.add_theme_color_override("font_outline_color", Color(1, 1, 1, 0.38))
				b.add_theme_constant_override("outline_size", 2)
			b.add_theme_color_override("font_shadow_color", Color(0, 0, 0, 0.18))
			b.add_theme_constant_override("shadow_offset_x", 0)
			b.add_theme_constant_override("shadow_offset_y", 2)
			b.add_theme_font_size_override("font_size", 38)
			for key in ["icon_normal_color", "icon_hover_color", "icon_pressed_color", "icon_focus_color"]:
				b.add_theme_color_override(key, INK)
		STYLE_GHOST:
			b.add_theme_color_override("font_color", WHITE)
			b.add_theme_color_override("font_hover_color", YELLOW_LIGHT)
			b.add_theme_color_override("font_pressed_color", YELLOW)
			b.add_theme_color_override("font_focus_color", YELLOW_LIGHT)
			b.add_theme_color_override("font_disabled_color", Color(1, 1, 1, 0.4))
			b.add_theme_color_override("font_outline_color", PURPLE_DARK)
			b.add_theme_constant_override("outline_size", 4)
			b.add_theme_font_size_override("font_size", 19)
			for key in ["icon_normal_color", "icon_hover_color", "icon_pressed_color", "icon_focus_color"]:
				b.add_theme_color_override(key, WHITE)
		STYLE_DANGER:
			b.add_theme_color_override("font_color", WHITE)
			b.add_theme_color_override("font_hover_color", WHITE)
			b.add_theme_color_override("font_pressed_color", Color(1, 1, 1, 0.9))
			b.add_theme_color_override("font_focus_color", WHITE)
			b.add_theme_color_override("font_disabled_color", Color(1, 1, 1, 0.4))
			b.add_theme_color_override("font_outline_color", PURPLE_DARK)
			b.add_theme_constant_override("outline_size", 4)
			b.add_theme_font_size_override("font_size", 24)
			for key in ["icon_normal_color", "icon_hover_color", "icon_pressed_color", "icon_focus_color"]:
				b.add_theme_color_override(key, WHITE)
		_:
			b.add_theme_color_override("font_color", INK)
			b.add_theme_color_override("font_hover_color", INK)
			b.add_theme_color_override("font_pressed_color", INK)
			b.add_theme_color_override("font_focus_color", INK)
			b.add_theme_color_override("font_disabled_color", Color(INK.r, INK.g, INK.b, 0.45))
			b.add_theme_font_size_override("font_size", 25)
			for key in ["icon_normal_color", "icon_hover_color", "icon_pressed_color", "icon_focus_color"]:
				b.add_theme_color_override(key, INK)
	if MobileUX.high_contrast_enabled():
		var dark_background := style == STYLE_GHOST or style == STYLE_DANGER
		if dark_background:
			# White glyphs on a dark painted pill need a strong keyline, not a
			# second translucent copy of the text.
			b.add_theme_color_override("font_outline_color", Color.BLACK)
			b.add_theme_constant_override("outline_size", 6)
		else:
			# Keep the dark ink fill on light buttons. Avoid a light outline on
			# Arabic primary text, where it can erase thin fallback glyphs.
			for color_name in ["font_color", "font_hover_color", "font_pressed_color", "font_focus_color"]:
				b.add_theme_color_override(color_name, Color("#160a28"))
			if not GameManager.is_rtl():
				b.add_theme_color_override("font_outline_color", Color(1, 1, 1, 0.85))
				b.add_theme_constant_override("outline_size", 1)


## 9-patch wrapper for the original painted button art. The region is optional:
## the primary ribbon keeps its transparent padding because the ribbon ends are
## part of the silhouette, while the secondary pill is trimmed to its paint.
## New supplied button art is 400-600 px tall, but menu buttons are 40-72 px.
## A 9-patch at source resolution would squash the painted bevel into a clump,
## so the art is downscaled ONCE to a UI-sized texture (cached per texture) and
## the 9-patch margins are measured against that small copy.
static var _art_scale_cache: Dictionary = {}
const ART_TARGET_HEIGHT := 96
const ART_WIDE_EDGE_X := 42
const ART_WIDE_EDGE_Y := 22
const ART_SQUARE_EDGE := 24


static func _scaled_art(texture: Texture2D, region: Rect2, target_h := ART_TARGET_HEIGHT) -> Texture2D:
	var key := "%s|%d|%s" % [texture.resource_path, target_h, str(region)]
	var cached: Texture2D = _art_scale_cache.get(key) as Texture2D
	if cached != null:
		return cached
	var img := texture.get_image()
	if img == null:
		return texture
	if region.size.x > 0.0 and region.size.y > 0.0:
		var r := Rect2i(
			int(region.position.x), int(region.position.y),
			int(region.size.x), int(region.size.y)
		)
		r = r.intersection(Rect2i(Vector2i.ZERO, img.get_size()))
		if r.size.x > 0 and r.size.y > 0:
			img = img.get_region(r)
	if img.get_height() > target_h:
		var w := maxi(1, int(round(float(img.get_width()) * float(target_h) / float(img.get_height()))))
		img.resize(w, target_h, Image.INTERPOLATE_LANCZOS)
	var out := ImageTexture.create_from_image(img)
	_art_scale_cache[key] = out
	return out


static func _art_button_style(
	texture: Texture2D,
	region: Rect2,
	state: String,
	edge_x: int,
	edge_y: int,
	content_x: int,
	content_y: int
) -> StyleBoxTexture:
	var sb := StyleBoxTexture.new()
	sb.texture = _scaled_art(texture, region)
	sb.texture_margin_left = edge_x
	sb.texture_margin_right = edge_x
	sb.texture_margin_top = edge_y
	sb.texture_margin_bottom = edge_y
	sb.axis_stretch_horizontal = StyleBoxTexture.AXIS_STRETCH_MODE_STRETCH
	sb.axis_stretch_vertical = StyleBoxTexture.AXIS_STRETCH_MODE_STRETCH
	sb.content_margin_left = content_x
	sb.content_margin_right = content_x
	sb.content_margin_top = content_y
	sb.content_margin_bottom = content_y
	match state:
		"hover":
			sb.modulate_color = Color(1.07, 1.07, 1.07, 1.0)
		"pressed":
			sb.modulate_color = Color(0.88, 0.88, 0.88, 1.0)
			sb.content_margin_top += 2
			sb.content_margin_bottom = maxi(0, sb.content_margin_bottom - 2)
		"disabled":
			sb.modulate_color = Color(0.62, 0.62, 0.62, 0.55)
	return sb


static func _painted_button_style(
	texture: Texture2D,
	region: Rect2,
	edge_x: int,
	edge_y: int,
	content_x: int,
	content_y: int,
	state: String,
	base_tint := Color.WHITE
) -> StyleBoxTexture:
	var sb := StyleBoxTexture.new()
	sb.texture = texture
	if region.size != Vector2.ZERO:
		sb.region_rect = region
	sb.texture_margin_left = edge_x
	sb.texture_margin_right = edge_x
	sb.texture_margin_top = edge_y
	sb.texture_margin_bottom = edge_y
	sb.content_margin_left = content_x
	sb.content_margin_right = content_x
	sb.content_margin_top = content_y
	sb.content_margin_bottom = content_y
	var tint := base_tint
	match state:
		"hover":
			tint = base_tint.lightened(0.07)
		"pressed":
			tint = base_tint.darkened(0.1)
			sb.content_margin_top += 2
			sb.content_margin_bottom = maxi(0, sb.content_margin_bottom - 2)
		"disabled":
			tint = base_tint.darkened(0.35)
			tint.a = 0.55
	sb.modulate_color = tint
	return sb


## A framed painted panel with no built-in content padding. Callers keep their
## own MarginContainer so the paper edge never eats into the card copy.
static func painted_card_style(tint := Tokens.CREAM) -> StyleBoxTexture:
	return _painted_button_style(
		SECONDARY_BTN_TEX,
		SECONDARY_BTN_REGION,
		26,
		16,
		0,
		0,
		"normal",
		tint
	)


## The hand-painted purple board from the original menu, cropped to its paint
## and used as a stretchable 9-patch so the corner tacks and dashed border stay
## crisp at every panel size.
static func board_style() -> StyleBoxTexture:
	var sb := StyleBoxTexture.new()
	sb.texture = WIDGET_BG_TEX
	sb.region_rect = WIDGET_BG_REGION
	# Smaller edges than a literal tack-to-tack crop: the board is usually much
	# wider than its source aspect, and oversized corners turn the tacks into
	# giant blobs. This keeps them as small painted pins at every panel width.
	sb.texture_margin_left = 64
	sb.texture_margin_right = 64
	sb.texture_margin_top = 64
	sb.texture_margin_bottom = 64
	# CardMargin owns the inner padding; leaving the stylebox margins at their
	# default would inherit the 96 px 9-patch edges and squeeze the whole stack.
	sb.content_margin_left = 0
	sb.content_margin_right = 0
	sb.content_margin_top = 0
	sb.content_margin_bottom = 0
	sb.axis_stretch_horizontal = StyleBoxTexture.AXIS_STRETCH_MODE_STRETCH
	sb.axis_stretch_vertical = StyleBoxTexture.AXIS_STRETCH_MODE_STRETCH
	return sb


## Aspect-correct board art for the current card rect. The source is cropped
## around its centre to the card's aspect, then the crop is stretched to fill.
## Because the crop already has the card's aspect, width and height scale by the
## same factor: the tacks stay circular instead of being squashed by a 9-patch.
static func board_style_for_size(card_size: Vector2) -> StyleBoxTexture:
	var sb := StyleBoxTexture.new()
	sb.texture = WIDGET_BG_TEX
	var source := WIDGET_BG_REGION
	var card_aspect := card_size.x / maxf(1.0, card_size.y)
	var source_aspect := source.size.x / source.size.y
	var region := source
	if card_aspect > source_aspect:
		var crop_h := source.size.x / card_aspect
		region = Rect2(
			source.position.x,
			source.position.y + (source.size.y - crop_h) * 0.5,
			source.size.x,
			crop_h
		)
	else:
		var crop_w := source.size.y * card_aspect
		region = Rect2(
			source.position.x + (source.size.x - crop_w) * 0.5,
			source.position.y,
			crop_w,
			source.size.y
		)
	sb.region_rect = region
	sb.texture_margin_left = 0
	sb.texture_margin_right = 0
	sb.texture_margin_top = 0
	sb.texture_margin_bottom = 0
	sb.content_margin_left = 0
	sb.content_margin_right = 0
	sb.content_margin_top = 0
	sb.content_margin_bottom = 0
	sb.axis_stretch_horizontal = StyleBoxTexture.AXIS_STRETCH_MODE_STRETCH
	sb.axis_stretch_vertical = StyleBoxTexture.AXIS_STRETCH_MODE_STRETCH
	return sb


static func board_panel() -> PanelContainer:
	var p := PanelContainer.new()
	p.theme = theme()
	p.add_theme_stylebox_override("panel", board_style())
	return p


## Flat cartoon style used by the redesigned main menu and match setup. Thick
## ink outlines plus a hard (unblurred) offset shadow keep the hand-drawn feel
## while giving the small 9-patch texture pills a rest. `state` is one of
## normal / hover / pressed / disabled.
static func flat_style(role: String, state := "normal", classic := false) -> StyleBox:
	# The two everyday action roles keep the original hand-painted menu art:
	# the yellow ribbon for the hero and the paper pill for secondary actions.
	# Cards, ghosts and steppers stay flat so the new hierarchy and contrast
	# survive; only the surfaces that used to be textured get their art back.
	# Icon-only buttons (back/close) keep a clean circle; stretching a wide
	# ribbon into a 56 px square turns the painted ends into a dark clump.
	if classic and role == ROLE_PRIMARY:
		return _painted_button_style(PRIMARY_BTN_TEX, Rect2(), 46, 22, 34, 6, state)
	if classic and role == ROLE_CREAM:
		return _painted_button_style(SECONDARY_BTN_TEX, SECONDARY_BTN_REGION, 26, 16, 16, 4, state)
	# The Classic setup sheet and the main-menu utility path switch from
	# rounded pills to the requested blocky hexagon. The painted PRIMARY/CREAM
	# ribbons above keep their supplied artwork; these roles are flat surfaces,
	# so a crisp StyleBox hexagon preserves their palette without stretching a
	# texture into the angled ends.
	if classic and role in [ROLE_GHOST, ROLE_CARD, ROLE_QUICK, ROLE_STEPPER]:
		return _hex_flat_style(role, state)
	# Every non-main-menu flat role uses the new supplied artwork:
	# square frames for icon-only controls, wide painted pills for labels.
	if not classic:
		if role == ROLE_ICON:
			return _art_button_style(RECT_YELLOW_TEX, RECT_YELLOW_REGION, state, ART_SQUARE_EDGE, ART_SQUARE_EDGE, 6, 4)
		if role == ROLE_DANGER:
			return _art_button_style(RED_BTN_TEX, RED_BTN_REGION, state, ART_WIDE_EDGE_X, ART_WIDE_EDGE_Y, 14, 4)
		if role == ROLE_PRIMARY:
			return _art_button_style(YELLOW_BTN_TEX, YELLOW_BTN_REGION, state, ART_WIDE_EDGE_X, ART_WIDE_EDGE_Y, 14, 4)
		if role in [ROLE_CREAM, ROLE_LILAC, ROLE_CARD, ROLE_STEPPER, ROLE_GHOST, ROLE_QUICK]:
			return _art_button_style(GRAY_BTN_TEX, GRAY_BTN_REGION, state, ART_WIDE_EDGE_X, ART_WIDE_EDGE_Y, 14, 4)

	var fill := Tokens.CREAM
	var border := Tokens.CREAM_BORDER
	var border_width := Tokens.BORDER_MEDIUM
	var radius := Tokens.RADIUS_CARD
	var pad_x := Tokens.SPACE_M + Tokens.SPACE_XS
	var pad_y := Tokens.SPACE_S
	var shadow := Tokens.SHADOW_BUTTON
	var shadow_color := Tokens.SHADOW_COLOR
	match role:
		ROLE_PRIMARY:
			fill = Tokens.YELLOW
			border_width = Tokens.BORDER_THICK
			radius = Tokens.RADIUS_PILL
			pad_x = Tokens.SPACE_L
			pad_y = Tokens.SPACE_S + Tokens.SPACE_XS
			shadow = Tokens.SHADOW_BUTTON + 3
			border = Tokens.PURPLE_DARK
		ROLE_ICON:
			# Square icon buttons cannot wear the wide ribbon 9-patch; this keeps
			# the same yellow ink outline as a clean circle instead.
			fill = Tokens.YELLOW
			border_width = Tokens.BORDER_THICK
			radius = Tokens.RADIUS_PILL
			pad_x = Tokens.SPACE_S
			pad_y = Tokens.SPACE_S
			shadow = Tokens.SHADOW_CARD
			border = Tokens.PURPLE_DARK
		ROLE_LILAC:
			fill = Tokens.LILAC
			border_width = Tokens.BORDER_THIN
			radius = Tokens.RADIUS_CARD
			pad_x = Tokens.SPACE_M
			pad_y = Tokens.SPACE_S
			shadow = Tokens.SHADOW_BUTTON - 2
		ROLE_GHOST:
			fill = Color(0, 0, 0, 0)
			border = Color(1, 1, 1, 0.34)
			border_width = Tokens.BORDER_THIN
			radius = Tokens.RADIUS_CARD
			pad_x = Tokens.SPACE_M
			pad_y = Tokens.SPACE_S
			shadow = Tokens.SHADOW_CARD
			shadow_color = Tokens.SHADOW_SOFT
		ROLE_CARD:
			fill = Tokens.CREAM
			border_width = Tokens.BORDER_MEDIUM
			radius = Tokens.RADIUS_CARD
			pad_x = Tokens.SPACE_M
			pad_y = Tokens.SPACE_S
			shadow = Tokens.SHADOW_CARD
		ROLE_STEPPER:
			fill = Tokens.LILAC
			border_width = Tokens.BORDER_MEDIUM
			radius = Tokens.RADIUS_PILL
			pad_x = Tokens.SPACE_S
			pad_y = Tokens.SPACE_S
			shadow = Tokens.SHADOW_CARD
		ROLE_QUICK:
			fill = Tokens.PURPLE_DEEP
			border = Tokens.PURPLE_LIGHT
			border_width = Tokens.BORDER_THIN
			radius = Tokens.RADIUS_CARD
			pad_x = Tokens.SPACE_M
			pad_y = Tokens.SPACE_S
			shadow = Tokens.SHADOW_CARD
		ROLE_DANGER:
			fill = Tokens.PINK
			border_width = Tokens.BORDER_THICK
			radius = Tokens.RADIUS_PILL
			pad_x = Tokens.SPACE_L
			pad_y = Tokens.SPACE_S + Tokens.SPACE_XS
			shadow = Tokens.SHADOW_BUTTON + 2
			border = Tokens.PURPLE_DARK

	var shadow_y := shadow
	match state:
		"hover":
			fill = fill.lightened(0.07) if fill.a > 0.0 else Color(1, 1, 1, 0.08)
			if role == ROLE_GHOST:
				border = Color(1, 1, 1, 0.62)
			elif role == ROLE_QUICK:
				border = Tokens.YELLOW
			elif role == ROLE_PRIMARY:
				border = Tokens.YELLOW.darkened(0.05)
			else:
				border = Tokens.INK_SOFT
			shadow_y = shadow + 1
		"pressed":
			fill = fill.darkened(0.10) if fill.a > 0.0 else Color(1, 1, 1, 0.05)
			shadow_y = maxi(1, shadow - 3)
			pad_y += 2
		"disabled":
			fill = Color(0.42, 0.36, 0.52, 0.55)
			border = Color(0.2, 0.12, 0.3, 0.5)
			shadow_y = 2
			shadow_color = Tokens.SHADOW_SOFT

	var sb := StyleBoxFlat.new()
	sb.bg_color = fill
	sb.border_color = border
	sb.set_border_width_all(border_width)
	sb.set_corner_radius_all(radius)
	sb.anti_aliasing = true
	sb.content_margin_left = pad_x
	sb.content_margin_right = pad_x
	sb.content_margin_top = pad_y
	sb.content_margin_bottom = pad_y - (2 if state == "pressed" else 0)
	# A zero blur radius gives the graphic-novel "printed shadow" look.
	sb.shadow_offset = Vector2(0, shadow_y)
	sb.shadow_size = 0
	sb.shadow_color = shadow_color
	return sb


## Hexagon equivalent of the flat roles, used by the Classic sheet and the
## main-menu ghost path. Content margins deliberately push labels and icons
## inward from the angled ends without growing the button.
static func _hex_flat_style(role: String, state: String) -> StyleBox:
	var fill := Color(0, 0, 0, 0)
	var border := Color(1, 1, 1, 0.34)
	var border_width := Tokens.BORDER_THIN
	var corner := 18.0
	var shadow_color := Color(0, 0, 0, 0)
	var shadow_y := 0.0
	var pad_x := 20.0
	var pad_y := 6.0
	var highlight := Color(0, 0, 0, 0)
	match role:
		ROLE_CARD:
			fill = Tokens.CREAM
			border = Tokens.PURPLE_DARK
			border_width = Tokens.BORDER_MEDIUM
			corner = 20.0
			shadow_color = Tokens.SHADOW_COLOR
			shadow_y = Tokens.SHADOW_CARD
			pad_x = 22.0
			pad_y = 6.0
			highlight = Color(1, 1, 1, 0.32)
		ROLE_QUICK:
			fill = Tokens.PURPLE_DEEP
			border = Tokens.PURPLE_LIGHT
			border_width = Tokens.BORDER_THIN
			corner = 22.0
			shadow_color = Tokens.SHADOW_COLOR
			shadow_y = Tokens.SHADOW_CARD
			pad_x = 24.0
			pad_y = 8.0
			highlight = Color(1, 1, 1, 0.10)
		ROLE_STEPPER:
			fill = Tokens.LILAC
			border = Tokens.PURPLE_DARK
			border_width = Tokens.BORDER_MEDIUM
			corner = 10.0
			shadow_color = Tokens.SHADOW_COLOR
			shadow_y = 2.0
			pad_x = 7.0
			pad_y = 4.0
			highlight = Color(1, 1, 1, 0.28)
		_:
			# Ghost: transparent with a white hairline, exactly like the old
			# rounded outline but cut into a hexagon.
			fill = Color(0, 0, 0, 0)
			border = Color(1, 1, 1, 0.34)
			border_width = Tokens.BORDER_THIN
			corner = 16.0
			pad_x = 20.0
			pad_y = 7.0
	match state:
		"hover":
			if role == ROLE_GHOST:
				fill = Color(1, 1, 1, 0.08)
				border = Color(1, 1, 1, 0.62)
			else:
				fill = fill.lightened(0.07)
				border = Tokens.YELLOW if role == ROLE_QUICK else Tokens.INK_SOFT
			shadow_y += 1.0
		"pressed":
			if role == ROLE_GHOST:
				fill = Color(1, 1, 1, 0.05)
			else:
				fill = fill.darkened(0.10)
			shadow_y = maxf(0.0, shadow_y - 2.0)
			pad_y += 2.0
		"disabled":
			if role == ROLE_GHOST:
				fill = Color(0, 0, 0, 0)
				border = Color(1, 1, 1, 0.18)
			else:
				fill = Color(0.42, 0.36, 0.52, 0.55)
				border = Color(0.2, 0.12, 0.3, 0.5)
			shadow_color = Tokens.SHADOW_SOFT
			shadow_y = 2.0
	var sb := HexStyleBox.new()
	sb.fill_color = fill
	sb.border_color = border
	sb.border_width = border_width
	sb.corner = corner
	sb.shadow_color = shadow_color
	sb.shadow_offset = Vector2(0, shadow_y)
	sb.highlight_color = highlight
	sb.content_margin_left = pad_x
	sb.content_margin_right = pad_x
	sb.content_margin_top = pad_y
	sb.content_margin_bottom = pad_y
	return sb


static func _apply_flat_type(b: Button, role: String, classic := false) -> void:
	var text_color := Tokens.INK
	var size := Tokens.FS_SECTION
	match role:
		ROLE_PRIMARY, ROLE_ICON:
			text_color = Tokens.INK
			size = Tokens.FS_PRIMARY
		ROLE_CREAM, ROLE_LILAC, ROLE_CARD, ROLE_STEPPER:
			text_color = Tokens.INK
			size = Tokens.FS_SECTION
		ROLE_GHOST:
			text_color = Tokens.TEXT_ON_PURPLE if classic else Tokens.INK
			size = Tokens.FS_BODY_LARGE
		ROLE_QUICK:
			text_color = Tokens.YELLOW if classic else Tokens.INK
			size = Tokens.FS_SECTION
		ROLE_DANGER:
			text_color = Tokens.WHITE_WARM
			size = Tokens.FS_SECTION
	b.add_theme_font_override("font", font())
	b.add_theme_font_size_override("font_size", size)
	for color_name in [
		"font_color",
		"font_hover_color",
		"font_pressed_color",
		"font_focus_color"
	]:
		b.add_theme_color_override(color_name, text_color)
	b.add_theme_color_override("font_disabled_color", Color(text_color.r, text_color.g, text_color.b, 0.45))
	b.add_theme_color_override("font_outline_color", Color(0, 0, 0, 0))
	b.add_theme_constant_override("outline_size", 0)
	b.add_theme_color_override("font_shadow_color", Color(0, 0, 0, 0.16))
	b.add_theme_constant_override("shadow_offset_x", 0)
	b.add_theme_constant_override("shadow_offset_y", 2)
	if MobileUX.high_contrast_enabled():
		# Match the label treatment: a light glyph gets a dark keyline, and a
		# dark glyph gets a light keyline. This is especially useful on the
		# classic ghost/quick buttons over a moving 3D backdrop.
		var outline := Color.BLACK if text_color.get_luminance() >= 0.5 else Color.WHITE
		b.add_theme_color_override("font_outline_color", outline)
		b.add_theme_constant_override("outline_size", maxi(2, int(float(size) * 0.08)))
	var icon_color := Tokens.INK
	if classic and role == ROLE_GHOST:
		icon_color = Tokens.TEXT_ON_PURPLE
	elif classic and role == ROLE_QUICK:
		icon_color = Tokens.YELLOW
	for icon_color_name in [
		"icon_normal_color",
		"icon_hover_color",
		"icon_pressed_color",
		"icon_focus_color",
		"icon_disabled_color"
	]:
		b.add_theme_color_override(icon_color_name, icon_color)


static func apply_flat_style(b: Button, role: String, classic := false) -> void:
	b.set_meta("flat_role", role)
	b.set_meta("flat_classic", classic)
	for state in ["normal", "hover", "pressed", "disabled"]:
		b.add_theme_stylebox_override(state, flat_style(role, state, classic))
	var focus: StyleBox
	if classic and role in [ROLE_GHOST, ROLE_CARD, ROLE_QUICK, ROLE_STEPPER]:
		var hex_focus := HexStyleBox.new()
		hex_focus.fill_color = Color(0, 0, 0, 0)
		hex_focus.border_color = Tokens.YELLOW
		hex_focus.border_width = Tokens.BORDER_THICK + 1
		# Drawn one step larger and just inside the control rect, because the
		# base StyleBox has no expand margins in this engine build.
		hex_focus.corner = 20.0
		focus = hex_focus
	else:
		var flat_focus := StyleBoxFlat.new()
		flat_focus.bg_color = Color(0, 0, 0, 0)
		flat_focus.border_color = Tokens.YELLOW_LIGHT if role == ROLE_PRIMARY else Tokens.YELLOW
		flat_focus.set_border_width_all(Tokens.BORDER_THICK)
		flat_focus.set_corner_radius_all(Tokens.RADIUS_PILL if role in [ROLE_PRIMARY, ROLE_ICON, ROLE_STEPPER, ROLE_DANGER] else Tokens.RADIUS_CARD)
		flat_focus.expand_margin_left = 3
		flat_focus.expand_margin_top = 3
		flat_focus.expand_margin_right = 3
		flat_focus.expand_margin_bottom = 3
		focus = flat_focus
	b.add_theme_stylebox_override("focus", focus)
	_apply_flat_type(b, role, classic)


## Godot draws a Button's built-in icon at the far content edge while the label
## stays centred, so an icon+label pill looks lopsided (the Reset button was the
## visible casualty). Replace that pair with one centred HBox of child controls.
## The native text/icon stay on the Button for tests, accessibility and minimum
## size, but are painted transparent; a sync pass mirrors any later text/font
## changes into the visible label.
static func _install_centered_content(b: Button, icon_name: String, icon_trailing: bool, rtl: bool) -> void:
	if b.has_meta("cc_label"):
		return
	var font_colors := {}
	for key in ["font_color", "font_hover_color", "font_pressed_color", "font_focus_color", "font_disabled_color"]:
		font_colors[key] = b.get_theme_color(key)
	var icon_colors := {}
	for key in ["icon_normal_color", "icon_hover_color", "icon_pressed_color", "icon_focus_color", "icon_disabled_color"]:
		icon_colors[key] = b.get_theme_color(key)
	b.set_meta("cc_font_colors", font_colors)
	b.set_meta("cc_icon_colors", icon_colors)
	b.set_meta("cc_outline_color", b.get_theme_color("font_outline_color"))
	b.set_meta("cc_outline_size", b.get_theme_constant("outline_size"))
	b.set_meta("cc_shadow_color", b.get_theme_color("font_shadow_color"))
	b.set_meta("cc_shadow_x", b.get_theme_constant("shadow_offset_x"))
	b.set_meta("cc_shadow_y", b.get_theme_constant("shadow_offset_y"))
	b.set_meta("cc_rtl", rtl)
	b.set_meta("cc_icon_trailing", icon_trailing)
	b.set_meta("cc_icon_name", icon_name)

	var pad := MarginContainer.new()
	pad.name = "CenteredPad"
	pad.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	pad.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var sb := b.get_theme_stylebox("normal")
	var pad_x := 14
	var pad_y := 4
	if sb != null:
		pad_x = maxi(8, int(sb.get_margin(SIDE_LEFT)))
		pad_y = maxi(2, int(sb.get_margin(SIDE_TOP)))
	pad.add_theme_constant_override("margin_left", pad_x)
	pad.add_theme_constant_override("margin_right", pad_x)
	pad.add_theme_constant_override("margin_top", pad_y)
	pad.add_theme_constant_override("margin_bottom", pad_y)
	b.add_child(pad)

	var row := HBoxContainer.new()
	row.name = "CenteredRow"
	row.alignment = BoxContainer.ALIGNMENT_CENTER
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.add_theme_constant_override("separation", maxi(6, b.get_theme_constant("h_separation")))
	pad.add_child(row)

	var icon_rect := TextureRect.new()
	icon_rect.name = "CenteredIcon"
	icon_rect.texture = _button_icon_texture(icon_name, rtl)
	icon_rect.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	icon_rect.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	icon_rect.mouse_filter = Control.MOUSE_FILTER_IGNORE
	icon_rect.size_flags_vertical = Control.SIZE_SHRINK_CENTER

	var label := Label.new()
	label.name = "CenteredLabel"
	label.text = b.text
	label.mouse_filter = Control.MOUSE_FILTER_IGNORE
	label.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	label.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	# The painted pill already separates the copy: the ghost button's heavy
	# purple outline reads as a second, offset copy of the text.
	label.add_theme_color_override("font_outline_color", Color(0, 0, 0, 0))
	label.add_theme_constant_override("outline_size", 0)
	label.add_theme_font_override("font", b.get_theme_font("font"))
	label.add_theme_font_size_override("font_size", b.get_theme_font_size("font_size"))

	var icon_left := icon_trailing == rtl
	if icon_left:
		row.add_child(icon_rect)
		row.add_child(label)
	else:
		row.add_child(label)
		row.add_child(icon_rect)

	# Hide the native pair without removing it: b.text keeps working for code
	# and tests, and still contributes the Button's minimum size.
	b.icon = null
	for key in font_colors.keys():
		b.add_theme_color_override(str(key), Color(0, 0, 0, 0))
	b.add_theme_color_override("font_outline_color", Color(0, 0, 0, 0))
	b.add_theme_constant_override("outline_size", 0)
	b.add_theme_color_override("font_shadow_color", Color(0, 0, 0, 0))

	b.set_meta("cc_label", label)
	b.set_meta("cc_icon_rect", icon_rect)
	_sync_centered_content(b)
	# Any of these can signal a text/font change made after creation.
	b.draw.connect(_sync_centered_content.bind(b))
	b.minimum_size_changed.connect(_sync_centered_content.bind(b))
	b.resized.connect(_sync_centered_content.bind(b))


static func _sync_centered_content(b: Button) -> void:
	if b == null or not is_instance_valid(b):
		return
	if not b.has_meta("cc_font_colors"):
		# Not a centred-content button (this build logs get_meta misses).
		return
	var label := b.get_meta("cc_label") as Label
	if label == null or not is_instance_valid(label):
		return
	if label.text != b.text:
		label.text = b.text
	label.visible = not b.text.is_empty()
	label.layout_direction = b.layout_direction
	label.text_direction = (
		Control.TEXT_DIRECTION_RTL if bool(b.get_meta("cc_rtl", false)) else Control.TEXT_DIRECTION_LTR
	)
	var font_size := b.get_theme_font_size("font_size")
	if label.get_theme_font_size("font_size") != font_size:
		label.add_theme_font_size_override("font_size", font_size)
	var font := b.get_theme_font("font")
	if font != null and label.get_theme_font("font") != font:
		label.add_theme_font_override("font", font)
	var state_key := "font_color"
	if b.disabled:
		state_key = "font_disabled_color"
	elif b.is_hovered() or b.has_focus():
		state_key = "font_hover_color"
	var colors: Dictionary = b.get_meta("cc_font_colors", {})
	var color: Color = colors.get(state_key, colors.get("font_color", Tokens.INK))
	label.add_theme_color_override("font_color", color)
	var high_contrast := MobileUX.high_contrast_enabled()
	var outline_color: Color = b.get_meta("cc_outline_color", Color(0, 0, 0, 0))
	var outline_size := int(b.get_meta("cc_outline_size", 0))
	if high_contrast and outline_size > 0:
		label.add_theme_color_override("font_outline_color", outline_color)
		label.add_theme_constant_override("outline_size", outline_size)
	else:
		label.add_theme_color_override("font_outline_color", Color(0, 0, 0, 0))
		label.add_theme_constant_override("outline_size", 0)
	var shadow_color: Color = b.get_meta("cc_shadow_color", Color(0, 0, 0, 0))
	if high_contrast and shadow_color.a > 0.0:
		label.add_theme_color_override("font_shadow_color", shadow_color)
		label.add_theme_constant_override("shadow_offset_x", int(b.get_meta("cc_shadow_x", 0)))
		label.add_theme_constant_override("shadow_offset_y", int(b.get_meta("cc_shadow_y", 0)))
	else:
		label.add_theme_color_override("font_shadow_color", Color(0, 0, 0, 0))
		label.add_theme_constant_override("shadow_offset_x", 0)
		label.add_theme_constant_override("shadow_offset_y", 0)
	# A caller that re-applies a style after creation (a compact _style_button
	# pass, for example) brings the native text colours back. Keep them
	# transparent: the visible copy is this child label, and a half-restored
	# native paint is what produced doubled, ghosted glyphs.
	for key in ["font_color", "font_hover_color", "font_pressed_color", "font_focus_color", "font_disabled_color"]:
		if b.get_theme_color(str(key)).a > 0.0:
			b.add_theme_color_override(str(key), Color(0, 0, 0, 0))
	var icon_rect := b.get_meta("cc_icon_rect", null) as TextureRect
	if icon_rect != null and is_instance_valid(icon_rect):
		var px := mini(
			b.get_theme_constant("icon_max_width"),
			b.get_theme_constant("icon_max_height")
		)
		if px <= 0:
			px = clampi(int(b.custom_minimum_size.y * 0.5), 18, 44)
		if icon_rect.custom_minimum_size.x != float(px):
			icon_rect.custom_minimum_size = Vector2(px, px)
		var icon_state := "icon_normal_color"
		if b.disabled:
			icon_state = "icon_disabled_color"
		elif b.is_hovered() or b.has_focus():
			icon_state = "icon_hover_color"
		var icon_colors: Dictionary = b.get_meta("cc_icon_colors", {})
		# Live theme colour first: callers may re-tint the icon after creation
		# (the header reset chip switches to a black glyph).
		var icon_color: Color = b.get_theme_color(icon_state)
		if icon_color.a <= 0.0:
			icon_color = icon_colors.get(icon_state, icon_colors.get("icon_normal_color", Color.WHITE))
		icon_rect.modulate = icon_color


static func _button_icon_texture(icon_name: String, rtl: bool) -> Texture2D:
	if icon_name == "":
		return null
	var tex := icon(icon_name)
	if rtl and icon_name in ["play", "back", "replay", "refresh"]:
		tex = mirrored_texture(icon_name)
	return tex



static func flat_button(
	text: String,
	on_pressed: Callable = Callable(),
	role := ROLE_CREAM,
	min_size := Vector2(0, 64),
	icon_name := "",
	icon_trailing := true,
	classic := false
) -> Button:
	var b := Button.new()
	b.text = text
	b.theme = theme()
	var target_min := MobileUX.min_touch_size(true)
	b.custom_minimum_size = Vector2(maxf(min_size.x, target_min), maxf(min_size.y, target_min))
	var mobile := false
	if not Engine.is_editor_hint() and SettingsManager != null:
		mobile = SettingsManager.is_mobile()
	b.focus_mode = Control.FOCUS_NONE if mobile else Control.FOCUS_ALL
	b.mouse_default_cursor_shape = Control.CURSOR_POINTING_HAND
	b.tooltip_text = text
	b.accessibility_name = text
	b.alignment = HORIZONTAL_ALIGNMENT_CENTER
	b.clip_text = true
	b.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	apply_flat_style(b, role, classic)
	if icon_name != "":
		var rtl := rtl_ui()
		var tex := icon(icon_name)
		# Forward/back marks are directional. Mirror the bundled artwork in
		# Arabic instead of always pointing to the English "next" side.
		if rtl and icon_name in ["play", "back", "replay", "refresh"]:
			tex = mirrored_texture(icon_name)
		b.icon = tex
		b.expand_icon = true
		var icon_px := 30 if role == ROLE_PRIMARY else 24
		if role == ROLE_STEPPER:
			icon_px = 22
		b.add_theme_constant_override("icon_max_width", icon_px)
		b.add_theme_constant_override("icon_max_height", icon_px)
		b.add_theme_constant_override("h_separation", Tokens.SPACE_S + 2)
		# Leading icons sit on the visual right in RTL; trailing icons sit on
		# the visual left. Button icon_alignment is not auto-mirrored.
		b.icon_alignment = HORIZONTAL_ALIGNMENT_RIGHT if icon_trailing != rtl else HORIZONTAL_ALIGNMENT_LEFT
		if text != "":
			# Button minimum width ignores expanded icons; measure both so a
			# text+icon chip (e.g. RANKED) never collapses to an icon square.
			var line_height := b.get_theme_font_size("font_size")
			var text_width := font().get_string_size(text, HORIZONTAL_ALIGNMENT_LEFT, -1, line_height).x
			var box := b.get_theme_stylebox("normal")
			var box_pad := 0.0
			if box != null:
				box_pad = box.get_margin(SIDE_LEFT) + box.get_margin(SIDE_RIGHT)
			b.custom_minimum_size.x = maxf(
				b.custom_minimum_size.x,
				ceilf(text_width + float(icon_px) + float(Tokens.SPACE_S + 2) + box_pad)
			)
		_install_centered_content(b, icon_name, icon_trailing, rtl)
	b.resized.connect(func() -> void: b.pivot_offset = b.size * 0.5)
	b.mouse_entered.connect(func() -> void:
		AudioManager.hover()
		_hover(b, true)
	)
	b.mouse_exited.connect(func() -> void: _hover(b, false))
	b.focus_entered.connect(func() -> void:
		AudioManager.hover()
		_hover(b, true)
	)
	b.focus_exited.connect(func() -> void: _hover(b, false))
	b.button_down.connect(func() -> void: _squash(b))
	b.button_up.connect(func() -> void: _unsquash(b))
	b.pressed.connect(func() -> void:
		preload("res://scripts/ui_interaction.gd").shine(b)
		if role == ROLE_PRIMARY:
			AudioManager.confirm()
		else:
			AudioManager.click()
		MobileUX.haptic_light()
	)
	if on_pressed.is_valid():
		b.pressed.connect(on_pressed)
	return b


## Flat tab pill for section switches. Deliberately NOT the painted ribbon:
## wide 9-patch ends impose a minimum width that would overflow five short
## Arabic tabs on a phone. The flat shape keeps every label readable.
static func apply_tab_style(b: Button, active: bool, font_size := 14) -> void:
	var fill := Tokens.YELLOW if active else Color(0, 0, 0, 0)
	var border := Tokens.PURPLE_DARK if active else Color(1, 1, 1, 0.34)
	var border_w := Tokens.BORDER_MEDIUM if active else Tokens.BORDER_THIN
	var shadow := Tokens.SHADOW_CARD if active else 0
	for state in ["normal", "hover", "pressed", "disabled"]:
		var state_fill := fill
		var state_border := border
		var shadow_y := 3 if active else 0
		match state:
			"hover":
				state_fill = Tokens.YELLOW_HOVER if active else Color(1, 1, 1, 0.08)
				state_border = Tokens.INK_SOFT if active else Color(1, 1, 1, 0.62)
				shadow_y = 4 if active else 0
			"pressed":
				state_fill = Tokens.YELLOW_PRESSED if active else Color(1, 1, 1, 0.05)
				shadow_y = 1
			"disabled":
				state_fill = Color(0.42, 0.36, 0.52, 0.55)
				state_border = Color(0.2, 0.12, 0.3, 0.5)
				shadow_y = 1
		var sb := stylebox(state_fill, Tokens.RADIUS_PILL, state_border, border_w, 4, shadow, Tokens.SHADOW_SOFT, Vector2(0, shadow_y))
		# Tabs carry a big label: the old 8/4 insets ate a third of the pill.
		sb.content_margin_left = 3
		sb.content_margin_right = 3
		sb.content_margin_top = 2
		sb.content_margin_bottom = 2
		b.add_theme_stylebox_override(state, sb)
	var focus := stylebox(Color(0, 0, 0, 0), Tokens.RADIUS_PILL, Tokens.YELLOW_LIGHT, Tokens.BORDER_THICK, 0)
	focus.expand_margin_left = 2
	focus.expand_margin_top = 2
	focus.expand_margin_right = 2
	focus.expand_margin_bottom = 2
	b.add_theme_stylebox_override("focus", focus)
	var text := Tokens.INK if active else Tokens.TEXT_ON_PURPLE
	for color_name in ["font_color", "font_hover_color", "font_pressed_color", "font_focus_color"]:
		b.add_theme_color_override(color_name, text)
	b.add_theme_color_override("font_disabled_color", Color(text.r, text.g, text.b, 0.5))
	b.add_theme_font_size_override("font_size", font_size)
	b.clip_text = false
	b.text_overrun_behavior = TextServer.OVERRUN_NO_TRIMMING


## Square icon tile for the colour/accessory shops. The icon is the item; a
## tiny badge carries price or owned/equipped state. This replaces long text
## rows so the whole collection scans like a picture grid.
static func accessory_tile(
	icon_name: String,
	label: String,
	badge_icon: String,
	badge_text: String,
	selected: bool,
	owned: bool,
	on_pressed: Callable,
	tile_size := 88.0
) -> Button:
	var b := flat_button("", on_pressed, ROLE_CREAM, Vector2(tile_size, tile_size))
	b.name = "Tile_" + icon_name
	b.clip_text = false
	b.custom_minimum_size = Vector2(tile_size, tile_size)
	b.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var fill := Tokens.CREAM
	if selected:
		fill = Tokens.YELLOW
	elif owned:
		fill = Tokens.LILAC
	for state in ["normal", "hover", "pressed", "disabled"]:
		var tint := fill
		var shadow_y := Tokens.SHADOW_CARD
		var border := Tokens.PURPLE_DARK
		match state:
			"hover":
				tint = fill.lightened(0.07)
				border = Tokens.INK_SOFT
				shadow_y += 1
			"pressed":
				tint = fill.darkened(0.1)
				shadow_y = 1
			"disabled":
				tint = Color(0.42, 0.36, 0.52, 0.55)
				border = Color(0.2, 0.12, 0.3, 0.5)
				shadow_y = 2
		b.add_theme_stylebox_override(state, stylebox(tint, 16, border, 3, 4, 3, Tokens.SHADOW_COLOR, Vector2(0, shadow_y)))
	var focus := stylebox(Color(0, 0, 0, 0), 16, Tokens.YELLOW_LIGHT, 3, 0)
	focus.expand_margin_left = 2
	focus.expand_margin_top = 2
	focus.expand_margin_right = 2
	focus.expand_margin_bottom = 2
	b.add_theme_stylebox_override("focus", focus)
	b.tooltip_text = label
	b.accessibility_name = label
	var content := MarginContainer.new()
	content.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	content.add_theme_constant_override("margin_left", Tokens.SPACE_XS)
	content.add_theme_constant_override("margin_right", Tokens.SPACE_XS)
	content.add_theme_constant_override("margin_top", Tokens.SPACE_S)
	content.add_theme_constant_override("margin_bottom", Tokens.SPACE_S)
	content.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var col := VBoxContainer.new()
	col.alignment = BoxContainer.ALIGNMENT_CENTER
	col.add_theme_constant_override("separation", 2)
	col.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var glyph := icon_rect(icon_name, int(tile_size * 0.46), Tokens.INK)
	glyph.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	# The art must take only its own height: with the default FILL flag it
	# stretched to the tile height and pushed the price badge over the bottom
	# edge (the clipped coin icons in Shop / Accessories).
	glyph.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	col.add_child(glyph)
	if badge_icon != "" or badge_text != "":
		var badge := HBoxContainer.new()
		badge.alignment = BoxContainer.ALIGNMENT_CENTER
		badge.add_theme_constant_override("separation", 2)
		badge.mouse_filter = Control.MOUSE_FILTER_IGNORE
		if badge_icon != "":
			badge.add_child(icon_rect(badge_icon, 14, Tokens.INK))
		if badge_text != "":
			var badge_label := label(badge_text, 14, Tokens.INK)
			badge_label.size_flags_vertical = Control.SIZE_SHRINK_CENTER
			badge.add_child(badge_label)
		col.add_child(badge)
	content.add_child(col)
	b.add_child(content)
	return b


## Bouncy, touch-friendly button with hover/focus lift and a squashy press.
## Enforces minimum touch targets and adds haptic feedback on mobile.
static func button(
	text: String,
	on_pressed: Callable = Callable(),
	style := STYLE_NORMAL,
	min_size := Vector2(280, 62),
	icon_name := ""
) -> Button:
	var b := Button.new()
	b.text = text
	b.theme = theme()
	# Enforce minimum comfortable touch target (56dp) on mobile
	var target_min := MobileUX.min_touch_size(true)
	b.custom_minimum_size = Vector2(maxf(min_size.x, target_min), maxf(min_size.y, target_min))
	b.focus_mode = Control.FOCUS_NONE if SettingsManager.is_mobile() else Control.FOCUS_ALL
	b.mouse_default_cursor_shape = Control.CURSOR_POINTING_HAND
	b.tooltip_text = text
	b.accessibility_name = text
	b.set_meta("cartoon_style", style)
	var compact := min_size.x > 0.0 and min_size.x <= 72.0 and min_size.y <= 72.0
	_style_button(b, style, compact)
	b.resized.connect(func() -> void: b.pivot_offset = b.size * 0.5)
	b.mouse_entered.connect(func() -> void:
		AudioManager.hover()
		_hover(b, true)
	)
	b.mouse_exited.connect(func() -> void: _hover(b, false))
	b.focus_entered.connect(func() -> void:
		AudioManager.hover()
		_hover(b, true)
	)
	b.focus_exited.connect(func() -> void: _hover(b, false))
	b.button_down.connect(func() -> void: _squash(b))
	b.button_up.connect(func() -> void: _unsquash(b))
	b.pressed.connect(func() -> void:
		preload("res://scripts/ui_interaction.gd").shine(b)
		if style == STYLE_PRIMARY:
			AudioManager.confirm()
		else:
			AudioManager.click()
		MobileUX.haptic_light()
	)
	if on_pressed.is_valid():
		b.pressed.connect(on_pressed)
	if icon_name != "":
		set_icon(b, icon_name)
	return b


## Shared icon-only back/close button for every menu header. The arrow is a
## real SVG that is mirrored in Arabic so it points toward the reading origin
## (right) instead of always pointing left. The localised name lives in the
## tooltip/accessibility fields.
static func back_button(on_pressed: Callable, icon_name := "back") -> Button:
	var b := flat_button("", on_pressed, ROLE_ICON, Vector2(56, 56))
	b.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	b.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	b.name = "BackButton" if icon_name == "back" else "CloseButton"
	var rtl := rtl_ui()
	var tex := icon(icon_name)
	if tex != null and icon_name == "back" and rtl:
		tex = mirrored_texture(icon_name)
	# The arrow is a child control, not the native Button icon: the native
	# icon is squeezed by the text/content metrics inside a compact pill and
	# ends up as a tiny dash. A fixed 28 px glyph keeps the back affordance
	# readable at every density.
	var glyph_layer := CenterContainer.new()
	glyph_layer.name = "BackGlyph"
	glyph_layer.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	glyph_layer.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var glyph := TextureRect.new()
	glyph.texture = tex
	glyph.custom_minimum_size = Vector2(28, 28)
	glyph.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	glyph.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	glyph.modulate = Tokens.INK
	glyph.mouse_filter = Control.MOUSE_FILTER_IGNORE
	glyph_layer.add_child(glyph)
	b.add_child(glyph_layer)
	var description := GameManager.t("back") if icon_name == "back" else GameManager.t("close")
	b.tooltip_text = description
	b.accessibility_name = description
	b.set_meta("i18n_key", "back" if icon_name == "back" else "close")
	b.set_meta("back_icon", icon_name)
	return b


## Loads (and caches) an icon from the assets/icons folder. Returns null when missing
## so callers never crash on a typo.
static func icon(icon_name: String) -> Texture2D:
	if icon_name == "":
		return null
	if _icon_cache.has(icon_name):
		return _icon_cache[icon_name]
	var tex: Texture2D = null
	if icon_name == "coin":
		# Supplied coin logo (trimmed) replaces the old vector coin glyph in the
		# HUD, rewards, shops and every text label that asks for a coin icon.
		var coin_path := "res://assets/ui/gameplay/coin-logo.png"
		if ResourceLoader.exists(coin_path):
			var coin_tex := load(coin_path) as Texture2D
			if coin_tex != null:
				tex = _scaled_art(coin_tex, Rect2(2, 0, 1021, 1024), 256)
	else:
		var path := ICON_DIR + icon_name + ".svg"
		if ResourceLoader.exists(path):
			tex = load(path) as Texture2D
	_icon_cache[icon_name] = tex
	return tex


## Horizontally mirrored variant of a bundled SVG, cached. Used for directional
## marks (back arrows, chevrons) so they follow the Arabic RTL direction.
static func mirrored_texture(icon_name: String) -> Texture2D:
	var key := icon_name + "#mirrored"
	if _icon_cache.has(key):
		return _icon_cache[key]
	var source := icon(icon_name)
	if source == null:
		return null
	var img := source.get_image()
	if img == null:
		_icon_cache[key] = source
		return source
	img = img.duplicate()
	img.flip_x()
	var mirrored := ImageTexture.create_from_image(img)
	_icon_cache[key] = mirrored
	return mirrored


## A small chevron drawn at runtime (no extra imported asset). Points right in
## LTR and left in RTL, always away from the card's text.
static func chevron_rect(size := 18, color := INK_SOFT, rtl := false) -> TextureRect:
	var key := "chevron|%d|%s|%s" % [size, color.to_html(), str(rtl)]
	var tex: Texture2D = _icon_cache.get(key, null)
	if tex == null:
		tex = _chevron_texture(size, color, rtl)
		_icon_cache[key] = tex
	var r := TextureRect.new()
	r.texture = tex
	r.custom_minimum_size = Vector2(size, size)
	r.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	r.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	r.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	r.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return r


static func _chevron_texture(size: int, color: Color, rtl: bool) -> ImageTexture:
	var img := Image.create(size, size, false, Image.FORMAT_RGBA8)
	var s := float(size)
	var a := Vector2(s * 0.30, s * 0.20)
	var b := Vector2(s * 0.68, s * 0.50)
	var c := Vector2(s * 0.30, s * 0.80)
	var half_stroke := maxf(1.8, s * 0.11)
	for y in size:
		for x in size:
			var p := Vector2(x + 0.5, y + 0.5)
			var d := minf(_segment_distance(p, a, b), _segment_distance(p, b, c))
			var alpha := _cov(d - half_stroke)
			img.set_pixel(x, y, Color(color.r, color.g, color.b, color.a * alpha))
	if rtl:
		img.flip_x()
	return ImageTexture.create_from_image(img)


static func _segment_distance(p: Vector2, a: Vector2, b: Vector2) -> float:
	var ab := b - a
	var length_sq := ab.length_squared()
	if length_sq <= 0.0001:
		return p.distance_to(a)
	var t := clampf((p - a).dot(ab) / length_sq, 0.0, 1.0)
	return p.distance_to(a + ab * t)


## Puts an icon on a Button and sizes it to the button. Icons are white SVGs, so
## the theme icon colours (set per style) tint them. Text-less buttons centre it.
static func set_icon(b: Button, icon_name: String) -> void:
	if b == null:
		return
	var tex := icon(icon_name)
	if tex == null:
		return
	var height := b.custom_minimum_size.y
	var size := clampi(int(height * 0.52), 22, 44)
	var style := int(b.get_meta("cartoon_style", STYLE_NORMAL))
	if style == STYLE_PRIMARY:
		size = clampi(int(height * 0.6), 26, 52)
	b.add_theme_constant_override("icon_max_width", size)
	b.add_theme_constant_override("icon_max_height", size)
	b.add_theme_constant_override("h_separation", 10)
	b.set_meta("icon_name", icon_name)
	var icon_rect: TextureRect = null
	if b.has_meta("cc_icon_rect"):
		icon_rect = b.get_meta("cc_icon_rect") as TextureRect
	if icon_rect != null and is_instance_valid(icon_rect):
		var rtl := bool(b.get_meta("cc_rtl", false))
		icon_rect.texture = _button_icon_texture(icon_name, rtl)
		b.set_meta("cc_icon_name", icon_name)
		_sync_centered_content(b)
		return
	if b.text != "" and not b.has_meta("cc_label"):
		_install_centered_content(b, icon_name, false, rtl_ui())
		return
	b.icon = tex
	b.expand_icon = true
	if b.text == "":
		b.icon_alignment = HORIZONTAL_ALIGNMENT_CENTER
	else:
		# Keep the left-aligned icon clear of the hand-drawn pill edge.
		var pad := 30.0 if style == STYLE_PRIMARY else 26.0
		for state in ["normal", "hover", "pressed", "disabled"]:
			var sb := b.get_theme_stylebox(state) as StyleBoxTexture
			if sb != null and b.has_theme_stylebox_override(state):
				sb.content_margin_left = pad
				sb.content_margin_right = pad


## Small tinted icon for headings, rows and badges (not clickable).
static func icon_rect(icon_name: String, size := 26, color := Color.WHITE) -> TextureRect:
	var r := TextureRect.new()
	r.texture = icon(icon_name)
	r.custom_minimum_size = Vector2(size, size)
	r.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	r.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	r.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	r.modulate = color
	r.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return r


## Round status dot drawn at runtime as vector-ish art. The bundled fonts do
## not carry a ● glyph, so HUD markers never depend on text symbols.
static var _dot_cache: Dictionary = {}

static func dot_texture(color: Color, size := 24) -> ImageTexture:
	var key := "%s|%d" % [color.to_html(), int(size)]
	if _dot_cache.has(key):
		return _dot_cache[key]
	var tex := _knob_texture(color, int(size))
	_dot_cache[key] = tex
	return tex


static func dot_rect(size := 22, color := Color.WHITE) -> TextureRect:
	var r := TextureRect.new()
	r.texture = dot_texture(color, int(size))
	r.custom_minimum_size = Vector2(size, size)
	r.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	r.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	r.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	r.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return r


## Label with a leading icon: [icon] text. Follows the RTL direction automatically.
static func icon_label(text: String, icon_name: String, size := 22, color := WHITE, align := HORIZONTAL_ALIGNMENT_LEFT, wrap := false) -> HBoxContainer:
	var row := HBoxContainer.new()
	row.add_theme_constant_override("separation", 10)
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	if GameManager.is_rtl():
		row.layout_direction = Control.LAYOUT_DIRECTION_RTL
	if icon(icon_name) != null:
		row.add_child(icon_rect(icon_name, int(size * 1.25), color))
	var l := label(text, size, color, align)
	l.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	if wrap:
		l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	row.add_child(l)
	return row


static func _hover(b: Button, on: bool) -> void:
	if not is_instance_valid(b) or not b.is_inside_tree():
		return
	if MobileUX.should_reduce_motion():
		b.scale = Vector2.ONE
		b.rotation = 0.0
		return
	var previous = b.get_meta("hover_tween") if b.has_meta("hover_tween") else null
	if previous is Tween and previous.is_valid():
		previous.kill()
	var target := Vector2.ONE * (1.035 if on else 1.0)
	var target_rotation := -0.008 if on else 0.0
	var tw := b.create_tween().set_parallel(true)
	b.set_meta("hover_tween", tw)
	tw.tween_property(b, "scale", target, 0.18).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_property(b, "rotation", target_rotation, 0.18).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)


static func _squash(b: Button) -> void:
	if not is_instance_valid(b):
		return
	if MobileUX.should_reduce_motion():
		b.scale = Vector2.ONE
		b.rotation = 0.0
		return
	var previous = b.get_meta("hover_tween") if b.has_meta("hover_tween") else null
	if previous is Tween and previous.is_valid():
		previous.kill()
	var tw := b.create_tween()
	b.set_meta("hover_tween", tw)
	tw.tween_property(b, "scale", Vector2(0.95, 0.95), 0.07).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)


static func _unsquash(b: Button) -> void:
	if not is_instance_valid(b) or not b.is_inside_tree():
		return
	if MobileUX.should_reduce_motion():
		b.scale = Vector2.ONE
		b.rotation = 0.0
		return
	var active := b.is_hovered() or b.has_focus()
	var target := Vector2.ONE * (1.035 if active else 1.0)
	var previous = b.get_meta("hover_tween") if b.has_meta("hover_tween") else null
	if previous is Tween and previous.is_valid():
		previous.kill()
	var tw := b.create_tween().set_parallel(true)
	b.set_meta("hover_tween", tw)
	tw.tween_property(b, "scale", target, 0.22).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_property(b, "rotation", -0.008 if active else 0.0, 0.22).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)


## Light teaching sheet for the "How to play" and Credits panels: a painted
## lavender board behind the copy, with the ribbon banner at the top kept clear
## of the header. Returns a Control; its TeachMargin child is the content slot.
static func teach_panel(top_pad := 150.0) -> Control:
	var root := Control.new()
	root.name = "TeachPanel"
	root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var bg := TextureRect.new()
	bg.name = "TeachBackground"
	bg.texture = TEACH_PANEL_TEX
	bg.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	# The art keeps its own aspect at every panel size, so the pins and the
	# ribbon are never stretched by the window.
	bg.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_COVERED
	bg.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	bg.mouse_filter = Control.MOUSE_FILTER_IGNORE
	root.add_child(bg)
	var margin := MarginContainer.new()
	margin.name = "TeachMargin"
	margin.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	margin.mouse_filter = Control.MOUSE_FILTER_IGNORE
	margin.add_theme_constant_override("margin_left", 52)
	margin.add_theme_constant_override("margin_right", 52)
	margin.add_theme_constant_override("margin_top", int(top_pad))
	margin.add_theme_constant_override("margin_bottom", 48)
	root.add_child(margin)
	return root


static func panel(
	bg := PURPLE_PANEL,
	radius := 26,
	margin := 18,
	border := PURPLE_DARK,
	border_width := 4,
	shadow := 12,
	shadow_color := Color(0.05, 0.01, 0.12, 0.4),
	shadow_offset := Vector2(0, 7)
) -> PanelContainer:
	var p := PanelContainer.new()
	p.theme = theme()
	if bg == PURPLE_PANEL:
		var sb := board_style()
		sb.content_margin_left = margin
		sb.content_margin_right = margin
		sb.content_margin_top = margin
		sb.content_margin_bottom = margin
		# Preserve a soft drop shadow from the flat panel without covering art.
		p.add_theme_stylebox_override("panel", sb)
	else:
		p.add_theme_stylebox_override("panel", stylebox(bg, radius, border, border_width, margin, shadow, shadow_color, shadow_offset))
	return p


static func overlay_panel() -> PanelContainer:
	return panel(PURPLE_PANEL, 26, 20, YELLOW, 3, 14)


## Per-side padding for a board panel. The painted corner pins live inside the
## top/bottom 70 px of the art, so screens that start content at the very top
## (or finish at the very bottom) would draw their header/buttons on top of
## them. The default margin is uniform; this lets a widget reserve extra room
## only where the decoration needs it.
## Hexagon panel body for the Classic setup sheet: same cream/ink language as
## the old rounded card, with the blocky silhouette the user asked for. Content
## padding stays with the caller's MarginContainer.
static func hex_panel(fill: Color, border: Color, corner := 18.0) -> PanelContainer:
	var p := PanelContainer.new()
	p.theme = theme()
	var sb := HexStyleBox.new()
	sb.fill_color = fill
	sb.border_color = border
	sb.border_width = Tokens.BORDER_MEDIUM
	sb.corner = corner
	sb.shadow_color = Tokens.SHADOW_COLOR
	sb.shadow_offset = Vector2(0, Tokens.SHADOW_CARD)
	sb.highlight_color = Color(1, 1, 1, 0.32)
	sb.content_margin_left = 0
	sb.content_margin_right = 0
	sb.content_margin_top = 0
	sb.content_margin_bottom = 0
	p.add_theme_stylebox_override("panel", sb)
	return p


static func set_panel_margins(panel: PanelContainer, top: float, right: float, bottom: float, left: float) -> void:
	if panel == null:
		return
	var sb := panel.get_theme_stylebox("panel")
	if sb == null:
		return
	sb.content_margin_top = top
	sb.content_margin_right = right
	sb.content_margin_bottom = bottom
	sb.content_margin_left = left



static func label(
	text: String,
	size := 22,
	color := WHITE,
	align := HORIZONTAL_ALIGNMENT_CENTER
) -> Label:
	var l := Label.new()
	l.text = text
	l.theme = theme()
	if GameManager.is_rtl():
		# RTL layout already maps logical LEFT to the visual right edge, so the
		# caller's alignment is kept as-is; flipping it here would mirror twice
		# and pin the text to the wrong edge.
		l.layout_direction = Control.LAYOUT_DIRECTION_RTL
		l.text_direction = Control.TEXT_DIRECTION_RTL
	l.horizontal_alignment = align
	l.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	l.add_theme_font_size_override("font_size", size)
	l.add_theme_color_override("font_color", color)
	if MobileUX.high_contrast_enabled():
		var outline := Color.BLACK if color.get_luminance() >= 0.5 else Color.WHITE
		l.add_theme_color_override("font_outline_color", outline)
		l.add_theme_constant_override("outline_size", maxi(3, int(float(size) * 0.12)))
	l.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return l


static func title(text: String, size := 42, color := YELLOW) -> Label:
	var l := label(text, size, color)
	l.add_theme_color_override("font_outline_color", PURPLE_DARK)
	l.add_theme_constant_override("outline_size", maxi(4, int(size * 0.18)))
	l.add_theme_color_override("font_shadow_color", Color(0, 0, 0, 0.3))
	l.add_theme_constant_override("shadow_offset_x", 2)
	l.add_theme_constant_override("shadow_offset_y", 3)
	return l


static func wrapped_label(text: String, size := 20, color := WHITE) -> Label:
	var l := label(text, size, color, HORIZONTAL_ALIGNMENT_LEFT)
	l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	l.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	return l

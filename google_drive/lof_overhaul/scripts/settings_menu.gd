extends Control
## Settings screen. Every control writes straight into SettingsManager, which
## applies the change immediately (render scale, MSAA, audio buses...) and
## saves it. Can be opened from the main menu or from the pause menu.

signal closed

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const ControlsEditor := preload("res://scripts/controls_editor.gd")
const UIKit := preload("res://scripts/ui_kit.gd")
const MobileUX := preload("res://scripts/mobile_ux.gd")
const Tokens := preload("res://scripts/ui_tokens.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const MapPickerScript := preload("res://scripts/map_picker.gd")

## Icon per settings row (keyed by the locale key of its label).
const SETTING_ICONS := {
	"render_scale": "monitor", "shadows": "sun", "effects": "star", "msaa": "eye",
	"master_volume": "speaker", "music_volume": "music", "sfx_volume": "zap",
	"character_volume": "player", "environment_volume": "cloud", "ui_volume": "list",
	"audio_comfort": "audio", "audio_ducking": "audio", "game_audio_muted": "speaker_off", "mute": "speaker_off",
	"voice_enable": "mic", "voice_open_mic": "mic", "voice_volume": "speaker", "mic_gain": "mic",
	"camera_sensitivity": "camera", "camera_distance": "eye", "joystick_size": "joystick",
	"joystick_opacity": "opacity", "joystick_sensitivity": "joystick", "button_size": "punch",
	"button_opacity": "opacity", "swap_controls": "mode",
	"invert_camera": "refresh", "vibration": "vibrate", "aim_line": "target", "auto_jump": "jump", "hitstop": "pause",
	"wall_magnet_enabled": "target", "wall_magnet_strength": "target",
	"screen_shake": "zap", "rotate_maps": "refresh", "reduced_motion": "eye", "high_contrast_ui": "target",
	"team_markers": "group", "adaptive_quality": "monitor",
}
const SECTION_ICONS := {"graphics": "monitor", "audio": "speaker", "voice": "mic", "controls": "gamepad", "gameplay": "flag", "accessibility": "eye"}
const PRESET_ICONS := ["cloud", "monitor", "star", "zap"]

var _preset_buttons: Array = []
var _preset_desc: Label
var _render_slider: HSlider
var _shadow_toggle: CheckButton
var _effects_toggle: CheckButton
var _msaa_toggle: CheckButton
var _confirm: Control = null
var _mic_overlay: Control = null
var _map_picker: Control = null
var _settings_scroll: ScrollContainer
var _pages: Array[Control] = []
var _section_headers: Array[Control] = []
var _nav_buttons: Array[Button] = []
var _active_section := -1


func _ready() -> void:
	process_mode = Node.PROCESS_MODE_ALWAYS
	set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	_build()
	SettingsManager.settings_changed.connect(_on_setting_changed)


func _build() -> void:
	UIKit.dim_background(self, Tokens.OVERLAY_DIM)
	var view := get_viewport().get_visible_rect().size
	var compact := view.x < 960.0 or view.y < 660.0
	var short_view := view.y < 560.0
	# Real padding inside the sheet: the panel stylebox content margin keeps
	# the header, tabs and scrolling pages off the painted border instead of
	# sticking to the edge.
	var panel := Cartoon.panel(
		Tokens.PURPLE_PANEL,
		Tokens.RADIUS_PANEL,
		Tokens.SPACE_M if compact else Tokens.SPACE_L,
		Tokens.PURPLE_DARK,
		Tokens.BORDER_THICK,
		18,
		Tokens.SHADOW_COLOR,
		Vector2(0, 10)
	)
	panel.name = "SettingsPanel"
	# The painted corner pins occupy the top ~65 px and the bottom ~37 px of
	# the board. Reserve that space once here so the title, reset/back buttons
	# and the last settings row never sit on top of a pin.
	Cartoon.set_panel_margins(
		panel,
		84.0 if compact else 92.0,
		Tokens.SPACE_L if compact else 38.0,
		68.0 if compact else 76.0,
		Tokens.SPACE_L if compact else 38.0
	)
	var page_frame := HBoxContainer.new()
	page_frame.name = "SettingsFrame"
	page_frame.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	page_frame.alignment = BoxContainer.ALIGNMENT_CENTER
	add_child(page_frame)
	var page_layer := MarginContainer.new()
	page_layer.name = "SettingsPageLayer"
	var page_margin := Tokens.PAGE_MARGIN_COMPACT if compact else Tokens.PAGE_MARGIN_WIDE
	page_layer.add_theme_constant_override("margin_left", page_margin)
	page_layer.add_theme_constant_override("margin_right", page_margin)
	page_layer.add_theme_constant_override("margin_top", page_margin)
	page_layer.add_theme_constant_override("margin_bottom", page_margin)
	page_layer.size_flags_vertical = Control.SIZE_EXPAND_FILL
	page_frame.add_child(page_layer)
	page_layer.add_child(panel)
	panel.custom_minimum_size.x = clampf(
		view.x - page_margin * 2.0,
		300.0,
		Tokens.PLAY_PANEL_MAX_WIDTH
	)
	var box := UIKit.vbox(Tokens.SPACE_M if not compact else Tokens.SPACE_S + 4)
	panel.add_child(box)

	var view_width := view.x
	var compact_header := view_width < 560.0
	var narrow_header := view_width < 900.0

	# Header runs LTR on purpose: the return arrow keeps the same top-right
	# corner in English and Arabic while the labels manage their own direction.
	var header := BoxContainer.new()
	header.layout_direction = Control.LAYOUT_DIRECTION_LTR
	header.add_theme_constant_override("separation", 8)
	var screen_title := Cartoon.title(GameManager.t("settings"), 26 if compact_header else (34 if narrow_header else 42))
	header.add_child(screen_title)
	header.add_child(UIKit.spacer())
	# Icon-only reset: the circular danger button carries the same "reset all"
	# meaning without a word inside, so the header stays compact in every
	# language. The label lives in the tooltip and accessibility name.
	var reset_button := Cartoon.button(GameManager.t("reset_all"), _ask_reset, Cartoon.STYLE_DANGER, Vector2(64, 54), "reset_bold")
	reset_button.size_flags_horizontal = Control.SIZE_SHRINK_END
	# A heavy black glyph reads on the small red chip; the thin white arrow
	# disappeared into the button art.
	for icon_key in ["icon_normal_color", "icon_hover_color", "icon_pressed_color", "icon_focus_color"]:
		reset_button.add_theme_color_override(icon_key, Tokens.INK)
	Cartoon._style_button(reset_button, Cartoon.STYLE_DANGER, true)
	reset_button.text = ""
	reset_button.tooltip_text = GameManager.t("reset_all")
	reset_button.accessibility_name = GameManager.t("reset_all")
	# Icon buttons stay circular: a square minimum on both axes, not a wide
	# action-pill minimum that the painted texture turns into a lozenge. The
	# vertical shrink keeps the header row from stretching the button into a
	# capsule when the 42 pt title makes the row taller than 56 px.
	reset_button.custom_minimum_size = Vector2(56, 56)
	reset_button.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	header.add_child(reset_button)
	var back_button := Cartoon.back_button(_close)
	back_button.name = "SettingsBack"
	header.add_child(back_button)
	box.add_child(header)

	# Category shortcuts are real page tabs: one dedicated page per category
	# instead of one giant scrolling catalogue.
	var nav := GridContainer.new()
	# Textured pills have a deliberately generous internal margin. Use fewer
	# columns on tablet widths so long English/Arabic labels never spill outside.
	# One column below 760 keeps the strip (and the panel) inside a 640px window.
	nav.columns = 1 if view_width < 760.0 else (2 if view_width < 900.0 else 3)
	nav.add_theme_constant_override("h_separation", 6)
	nav.add_theme_constant_override("v_separation", 6)
	var category_keys := ["graphics", "audio", "voice", "controls", "gameplay", "accessibility"]
	for i in category_keys.size():
		var rtl := GameManager.is_rtl()
		var nav_button := Cartoon.button(GameManager.t(category_keys[i]), _jump_to_section.bind(i), Cartoon.STYLE_GHOST, Vector2(0, 46), str(SECTION_ICONS.get(category_keys[i], "")))
		nav_button.set_meta("section_icon", str(SECTION_ICONS.get(category_keys[i], "")))
		# Arabic category names are longer than the pill can hold at the
		# default 20pt; the smaller face keeps the label inside the capsule.
		nav_button.add_theme_font_size_override("font_size", 17 if rtl else 22)
		nav_button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		nav_button.clip_text = true
		nav_button.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
		nav.add_child(nav_button)
		_nav_buttons.append(nav_button)
	box.add_child(nav)

	for i in category_keys.size():
		var page := _build_page(str(category_keys[i]), view_width)
		page.visible = false
		_pages.append(page)
		box.add_child(page)

	UIKit.add_fade_in(page_frame)
	_show_page(0)


## One dedicated settings page per category. Every existing control lives here;
## nothing is dropped, only regrouped into a balanced grid instead of one long
## scroll.
func _build_page(key: String, view_width: float) -> Control:
	var scroll := preload("res://scripts/touch_scroll_container.gd").new()
	scroll.name = "SettingsPage_%s" % key
	scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	var page := UIKit.vbox(10)
	page.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	scroll.add_child(page)
	UIKit.pad_scroll(scroll, 14)
	page.add_child(_make_section(key))
	match key:
		"graphics":
			_build_graphics_page(page, view_width)
		"audio":
			_build_audio_page(page, view_width)
		"voice":
			_build_voice_page(page, view_width)
		"controls":
			_build_controls_page(page, view_width)
		"gameplay":
			_build_gameplay_page(page, view_width)
		"accessibility":
			_build_accessibility_page(page, view_width)
	_add_setting_dividers(page)
	return scroll


## Thin white rules between settings rows so adjacent options never blur
## together. Every grid cell except the last row gets an underline; the nav
## strip lives outside the pages and is untouched.
func _add_setting_dividers(page: Control) -> void:
	var grids: Array = []
	_collect_grids(page, grids)
	for grid in grids:
		var cols: int = grid.columns
		var children: Array = []
		for c in grid.get_children():
			children.append(c)
		var total: int = children.size()
		if cols <= 0 or total <= cols:
			continue
		var rows: int = int(ceil(float(total) / float(cols)))
		for child in children:
			grid.remove_child(child)
		var rebuilt: Array = []
		for i in total:
			var child: Control = children[i]
			var row: int = int(floor(float(i) / float(cols)))
			if row >= rows - 1:
				rebuilt.append(child)
				continue
			var cell := UIKit.vbox(6)
			cell.size_flags_horizontal = Control.SIZE_EXPAND_FILL
			cell.size_flags_vertical = Control.SIZE_SHRINK_BEGIN
			cell.add_child(child)
			var rule := ColorRect.new()
			rule.color = Color(1, 1, 1, 0.55)
			rule.custom_minimum_size = Vector2(0, 2)
			rule.size_flags_horizontal = Control.SIZE_EXPAND_FILL
			rule.mouse_filter = Control.MOUSE_FILTER_IGNORE
			cell.add_child(rule)
			rebuilt.append(cell)
		for w in rebuilt:
			grid.add_child(w)


func _collect_grids(node: Node, out: Array) -> void:
	for child in node.get_children():
		if child is GridContainer:
			out.append(child)
		_collect_grids(child, out)


## Responsive grid: two balanced columns on wide screens, one stacked column
## when the window or phone is narrow.
func _settings_grid(view_width: float) -> GridContainer:
	var grid := GridContainer.new()
	# A slider row needs ~600px (label + slider + value); two of them plus the
	# separation only fit from 1244px up, so stay single-column below that.
	grid.columns = 1 if view_width < 1244.0 else 2
	grid.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	grid.add_theme_constant_override("h_separation", 24)
	grid.add_theme_constant_override("v_separation", 8)
	return grid


func _grid_add(grid: GridContainer, row: Control) -> void:
	row.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	grid.add_child(row)


func _build_graphics_page(page: VBoxContainer, view_width: float) -> void:
	var compact_settings := view_width < 900.0
	var preset_row := BoxContainer.new()
	preset_row.add_theme_constant_override("separation", 8)
	preset_row.vertical = compact_settings
	preset_row.add_child(Cartoon.label(GameManager.t("preset"), 20, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_LEFT))
	var names := [GameManager.t("low"), GameManager.t("medium"), GameManager.t("high"), GameManager.t("potato")]
	var preset_ids := [SettingsManager.PRESET_LOW, SettingsManager.PRESET_MEDIUM, SettingsManager.PRESET_HIGH, SettingsManager.PRESET_POTATO]
	for i in names.size():
		var b := Cartoon.button(names[i], _on_preset.bind(preset_ids[i]), Cartoon.STYLE_NORMAL, Vector2(0 if compact_settings else 150, 52), PRESET_ICONS[i])
		b.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		b.toggle_mode = true
		b.set_meta("preset", preset_ids[i])
		preset_row.add_child(b)
		_preset_buttons.append(b)
	page.add_child(preset_row)
	_preset_desc = Cartoon.wrapped_label("", 16, Color(1, 1, 1, 0.8))
	_preset_desc.name = "PresetDescription"
	page.add_child(_preset_desc)
	var grid := _settings_grid(view_width)
	var render_row := _slider_row("render_scale", 0.5, 1.0, 0.05, float(SettingsManager.get_setting("render_scale")), func(v: float) -> void: SettingsManager.set_setting("render_scale", v))
	_render_slider = render_row.get_node("Slider")
	_grid_add(grid, render_row)
	var shadow_row := _toggle_row("shadows", bool(SettingsManager.get_setting("shadows")), func(v: bool) -> void: SettingsManager.set_setting("shadows", v))
	_shadow_toggle = shadow_row.get_node("Toggle")
	_grid_add(grid, shadow_row)
	var effects_row := _toggle_row("effects", bool(SettingsManager.get_setting("effects")), func(v: bool) -> void: SettingsManager.set_setting("effects", v))
	_effects_toggle = effects_row.get_node("Toggle")
	_grid_add(grid, effects_row)
	var msaa_row := _toggle_row("msaa", bool(SettingsManager.get_setting("msaa")), func(v: bool) -> void: SettingsManager.set_setting("msaa", v))
	_msaa_toggle = msaa_row.get_node("Toggle")
	_grid_add(grid, msaa_row)
	page.add_child(grid)
	_refresh_preset_buttons()


func _build_audio_page(page: VBoxContainer, view_width: float) -> void:
	var grid := _settings_grid(view_width)
	_grid_add(grid, _slider_row("master_volume", 0.0, 1.0, 0.05, float(SettingsManager.get_setting("master_volume")), func(v: float) -> void: SettingsManager.set_setting("master_volume", v)))
	_grid_add(grid, _slider_row("music_volume", 0.0, 1.0, 0.05, float(SettingsManager.get_setting("music_volume")), func(v: float) -> void: SettingsManager.set_setting("music_volume", v)))
	_grid_add(grid, _slider_row("sfx_volume", 0.0, 1.0, 0.05, float(SettingsManager.get_setting("sfx_volume")), func(v: float) -> void:
		SettingsManager.set_setting("sfx_volume", v)
		AudioManager.play_ui("click", 0.0)
	))
	_grid_add(grid, _slider_row("character_volume", 0.0, 1.0, 0.05, float(SettingsManager.get_setting("character_volume")), func(v: float) -> void: SettingsManager.set_setting("character_volume", v)))
	_grid_add(grid, _slider_row("environment_volume", 0.0, 1.0, 0.05, float(SettingsManager.get_setting("environment_volume")), func(v: float) -> void: SettingsManager.set_setting("environment_volume", v)))
	_grid_add(grid, _slider_row("ui_volume", 0.0, 1.0, 0.05, float(SettingsManager.get_setting("ui_volume")), func(v: float) -> void: SettingsManager.set_setting("ui_volume", v)))
	_grid_add(grid, _toggle_row("audio_comfort", bool(SettingsManager.get_setting("audio_comfort")), func(v: bool) -> void: SettingsManager.set_setting("audio_comfort", v)))
	_grid_add(grid, _toggle_row("audio_ducking", bool(SettingsManager.get_setting("audio_ducking")), func(v: bool) -> void: SettingsManager.set_setting("audio_ducking", v)))
	_grid_add(grid, _toggle_row("game_audio_muted", bool(SettingsManager.get_setting("game_audio_muted")), func(v: bool) -> void: SettingsManager.set_setting("game_audio_muted", v)))
	_grid_add(grid, _toggle_row("mute", bool(SettingsManager.get_setting("muted")), func(v: bool) -> void: SettingsManager.set_setting("muted", v)))
	page.add_child(grid)


func _build_voice_page(page: VBoxContainer, view_width: float) -> void:
	var grid := _settings_grid(view_width)
	_grid_add(grid, _toggle_row("voice_enable", bool(SettingsManager.get_setting("voice_enabled")), func(v: bool) -> void: SettingsManager.set_setting("voice_enabled", v)))
	_grid_add(grid, _toggle_row("voice_open_mic", bool(SettingsManager.get_setting("voice_open_mic")), func(v: bool) -> void: SettingsManager.set_setting("voice_open_mic", v)))
	_grid_add(grid, _slider_row("voice_volume", 0.0, 1.0, 0.05, float(SettingsManager.get_setting("voice_volume")), func(v: float) -> void: SettingsManager.set_setting("voice_volume", v)))
	_grid_add(grid, _slider_row("mic_gain", 0.3, 4.0, 0.1, float(SettingsManager.get_setting("mic_gain")), func(v: float) -> void: SettingsManager.set_setting("mic_gain", v)))
	page.add_child(grid)
	page.add_child(Cartoon.button(GameManager.t("mic_test"), _open_mic_test, Cartoon.STYLE_NORMAL, Vector2(320, 56), "mic"))


func _build_controls_page(page: VBoxContainer, view_width: float) -> void:
	var grid := _settings_grid(view_width)
	_grid_add(grid, _slider_row("camera_sensitivity", 0.3, 2.5, 0.1, float(SettingsManager.get_setting("camera_sensitivity")), func(v: float) -> void: SettingsManager.set_setting("camera_sensitivity", v)))
	_grid_add(grid, _slider_row("camera_distance", 3.5, 10.0, 0.5, float(SettingsManager.get_setting("camera_distance")), func(v: float) -> void: SettingsManager.set_setting("camera_distance", v), " m"))
	_grid_add(grid, _slider_row("joystick_size", 0.5, 1.6, 0.05, float(SettingsManager.get_setting("joystick_size")), func(v: float) -> void: SettingsManager.set_setting("joystick_size", v)))
	_grid_add(grid, _slider_row("joystick_opacity", 0.2, 1.0, 0.05, float(SettingsManager.get_setting("joystick_opacity")), func(v: float) -> void: SettingsManager.set_setting("joystick_opacity", v)))
	_grid_add(grid, _slider_row("joystick_sensitivity", 0.6, 1.6, 0.05, float(SettingsManager.get_setting("joystick_sensitivity")), func(v: float) -> void: SettingsManager.set_setting("joystick_sensitivity", v)))
	_grid_add(grid, _slider_row("button_size", 0.5, 1.6, 0.05, float(SettingsManager.get_setting("button_size")), func(v: float) -> void: SettingsManager.set_setting("button_size", v)))
	_grid_add(grid, _slider_row("button_opacity", 0.2, 1.0, 0.05, float(SettingsManager.get_setting("button_opacity")), func(v: float) -> void: SettingsManager.set_setting("button_opacity", v)))
	var edit_button := Cartoon.button(GameManager.t("controls_edit"), func() -> void: ControlsEditor.open(self), Cartoon.STYLE_NORMAL, Vector2(0, 56), "gamepad")
	edit_button.add_theme_font_size_override("font_size", 22)
	edit_button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	# The label is long in both languages; clipping keeps the grid's minimum
	# width inside the panel instead of pushing the page past the screen edge.
	edit_button.clip_text = true
	edit_button.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	_grid_add(grid, edit_button)
	_grid_add(grid, _toggle_row("swap_controls", bool(SettingsManager.get_setting("controls_swapped")), func(v: bool) -> void: SettingsManager.set_setting("controls_swapped", v)))
	page.add_child(grid)


func _build_gameplay_page(page: VBoxContainer, view_width: float) -> void:
	var grid := _settings_grid(view_width)
	_grid_add(grid, _toggle_row("invert_camera", bool(SettingsManager.get_setting("invert_camera_y")), func(v: bool) -> void: SettingsManager.set_setting("invert_camera_y", v)))
	_grid_add(grid, _toggle_row("vibration", bool(SettingsManager.get_setting("vibration")), func(v: bool) -> void: SettingsManager.set_setting("vibration", v)))
	_grid_add(grid, _toggle_row("auto_jump", bool(SettingsManager.get_setting("auto_jump")), func(v: bool) -> void: SettingsManager.set_setting("auto_jump", v)))
	_grid_add(grid, _toggle_row("wall_magnet_enabled", bool(SettingsManager.get_setting("wall_magnet_enabled")), func(v: bool) -> void: SettingsManager.set_setting("wall_magnet_enabled", v)))
	_grid_add(grid, _slider_row("wall_magnet_strength", 0.0, 1.0, 0.05, float(SettingsManager.get_setting("wall_magnet_strength")), func(v: float) -> void: SettingsManager.set_setting("wall_magnet_strength", v)))
	_grid_add(grid, _toggle_row("aim_line", bool(SettingsManager.get_setting("aim_line")), func(v: bool) -> void: SettingsManager.set_setting("aim_line", v)))
	_grid_add(grid, _toggle_row("hitstop", bool(SettingsManager.get_setting("hitstop")), func(v: bool) -> void: SettingsManager.set_setting("hitstop", v)))
	_grid_add(grid, _toggle_row("screen_shake", bool(SettingsManager.get_setting("screen_shake")), func(v: bool) -> void: SettingsManager.set_setting("screen_shake", v)))
	_grid_add(grid, _toggle_row("rotate_maps", bool(SettingsManager.get_setting("rotate_maps")), func(v: bool) -> void: SettingsManager.set_setting("rotate_maps", v)))
	page.add_child(grid)
	page.add_child(_menu_map_row())
	page.add_child(Cartoon.icon_label(GameManager.t("menu_map_note"), "info", 15, Color(1, 1, 1, 0.72), HORIZONTAL_ALIGNMENT_LEFT, true))


func _menu_map_row() -> BoxContainer:
	var row := BoxContainer.new()
	row.add_theme_constant_override("separation", 10)
	var compact := get_viewport().get_visible_rect().size.x < 760.0
	row.vertical = compact
	var label := Cartoon.icon_label(GameManager.t("menu_map"), "pin", 20, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_LEFT)
	label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	row.add_child(label)
	var map_id := _menu_map_id()
	var button := Cartoon.button(_menu_map_name(map_id), _pick_menu_map, Cartoon.STYLE_NORMAL, Vector2(0 if compact else 300, 56), "pin")
	button.name = "MenuMapButton"
	button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	button.clip_text = true
	button.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	row.add_child(button)
	return row


func _menu_map_id() -> int:
	var allowed: Array = GameConstants.maps_for_mode(GameConstants.MODE_FFA)
	var map_id := int(SettingsManager.get_setting("menu_map"))
	if allowed.has(map_id):
		return map_id
	return int(allowed[0]) if not allowed.is_empty() else 0


func _menu_map_name(map_id: int) -> String:
	if map_id < 0 or map_id >= GameConstants.MAPS.size():
		return GameManager.t("map")
	return GameManager.t(str(GameConstants.MAPS[map_id].get("key", "map")))


func _pick_menu_map() -> void:
	if _map_picker != null and is_instance_valid(_map_picker):
		return
	_map_picker = MapPickerScript.new()
	_map_picker.setup(GameConstants.maps_for_mode(GameConstants.MODE_FFA), _menu_map_id())
	_map_picker.picked.connect(func(map_id: int) -> void:
		SettingsManager.set_setting("menu_map", map_id)
		var button := find_child("MenuMapButton", true, false) as Button
		if button != null:
			button.text = _menu_map_name(map_id)
	)
	_map_picker.closed.connect(func() -> void: _map_picker = null)
	add_child(_map_picker)


func _build_accessibility_page(page: VBoxContainer, view_width: float) -> void:
	page.add_child(Cartoon.icon_label(GameManager.t("accessibility_note"), "info", 16, Color(1, 1, 1, 0.76), HORIZONTAL_ALIGNMENT_LEFT, true))
	var grid := _settings_grid(view_width)
	_grid_add(grid, _toggle_row("reduced_motion", bool(SettingsManager.get_setting("reduced_motion")), func(v: bool) -> void: SettingsManager.set_setting("reduced_motion", v)))
	_grid_add(grid, _toggle_row("high_contrast_ui", bool(SettingsManager.get_setting("high_contrast_ui")), func(v: bool) -> void: SettingsManager.set_setting("high_contrast_ui", v)))
	_grid_add(grid, _toggle_row("team_markers", bool(SettingsManager.get_setting("team_markers")), func(v: bool) -> void: SettingsManager.set_setting("team_markers", v)))
	_grid_add(grid, _toggle_row("adaptive_quality", bool(SettingsManager.get_setting("adaptive_quality")), func(v: bool) -> void: SettingsManager.set_setting("adaptive_quality", v)))
	page.add_child(grid)
	page.add_child(Cartoon.icon_label(GameManager.t("adaptive_quality_note"), "monitor", 15, Color(0.72, 0.88, 1.0, 0.82), HORIZONTAL_ALIGNMENT_LEFT, true))
	var lang_row := BoxContainer.new()
	# Stacking language choices at tablet widths prevents the two painted pills
	# plus their label from widening the entire page.
	lang_row.vertical = get_viewport().get_visible_rect().size.x < 900.0
	lang_row.add_theme_constant_override("separation", 8)
	var lang_label := Cartoon.icon_label(GameManager.t("language"), "globe", 22, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_LEFT)
	lang_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	lang_row.add_child(lang_label)
	var current_lang := str(SettingsManager.get_setting("language"))
	var lang_width := 0.0 if lang_row.vertical else 150.0
	var en_btn := Cartoon.button("English", func() -> void: _set_language("en"), Cartoon.STYLE_PRIMARY if current_lang == "en" else Cartoon.STYLE_NORMAL, Vector2(lang_width, 54), "check" if current_lang == "en" else "")
	var ar_btn := Cartoon.button("العربية", func() -> void: _set_language("ar"), Cartoon.STYLE_PRIMARY if current_lang == "ar" else Cartoon.STYLE_NORMAL, Vector2(lang_width, 54), "check" if current_lang == "ar" else "")
	en_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	ar_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	lang_row.add_child(en_btn)
	lang_row.add_child(ar_btn)
	page.add_child(lang_row)
	page.add_child(Cartoon.icon_label(GameManager.t("language_note"), "info", 16, Color(1, 1, 1, 0.7), HORIZONTAL_ALIGNMENT_LEFT))
	page.add_child(UIKit.spacer(Vector2(0, 20), false))



func _make_section(key: String) -> Control:
	var heading := Cartoon.icon_label(GameManager.t(key), str(SECTION_ICONS.get(key, "")), 22, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT)
	heading.custom_minimum_size = Vector2(0, 40)
	_section_headers.append(heading)
	return heading


func _jump_to_section(index: int) -> void:
	if index < 0 or index >= _pages.size():
		return
	_show_page(index)


## Shows exactly one category page and hides the rest; the tab strip follows
## the active category. The page scroll keeps ensure_control_visible as the
## single "reveal the top of this page" path.
func _show_page(index: int) -> void:
	if _pages.is_empty():
		return
	index = clampi(index, 0, _pages.size() - 1)
	for i in _pages.size():
		_pages[i].visible = i == index
	var page := _pages[index] as ScrollContainer
	_settings_scroll = page
	_set_active_section(index)
	if page != null and index < _section_headers.size() and is_instance_valid(_section_headers[index]):
		page.ensure_control_visible(_section_headers[index])
	# Rows cascade in on every category switch (one frame later so the newly
	# shown page has its real layout positions for the slide).
	call_deferred("_stagger_settings_page", index)


func _stagger_settings_page(index: int) -> void:
	if index < 0 or index >= _pages.size():
		return
	await get_tree().process_frame
	if index >= _pages.size() or _active_section != index:
		return
	var page := _pages[index] as ScrollContainer
	if page == null or page.get_child_count() == 0:
		return
	var content := page.get_child(0) as Control
	if content is MarginContainer and content.get_child_count() > 0:
		content = content.get_child(0) as Control
	if content != null:
		UIKit.stagger_in(content, 0.035, 0.26)


## Highlights the tab of the page that is currently shown.
func _set_active_section(index: int) -> void:
	if _nav_buttons.is_empty():
		return
	index = clampi(index, 0, _nav_buttons.size() - 1)
	if _active_section == index:
		return
	_active_section = index
	for i in _nav_buttons.size():
		var b := _nav_buttons[i]
		var active := i == index
		Cartoon._style_button(b, Cartoon.STYLE_PRIMARY if active else Cartoon.STYLE_GHOST, true)
		# Primary buttons use a display-size font; the nav is a compact strip.
		# The active tab swaps its category icon for a CHECK so the label has
		# enough room inside the hand-painted yellow pill. Arabic labels are
		# longer, so the whole strip uses a smaller face to stay inside the pill.
		var rtl := GameManager.is_rtl()
		if rtl:
			b.add_theme_font_size_override("font_size", 17 if active else 18)
		else:
			b.add_theme_font_size_override("font_size", 20 if active else 22)
		Cartoon.set_icon(b, "check" if active else str(b.get_meta("section_icon", "")))


func _preset_description_key(preset: int) -> String:
	match preset:
		SettingsManager.PRESET_LOW:
			return "preset_low_desc"
		SettingsManager.PRESET_MEDIUM:
			return "preset_medium_desc"
		SettingsManager.PRESET_HIGH:
			return "preset_high_desc"
		SettingsManager.PRESET_POTATO:
			return "potato_desc"
		_:
			return "preset_custom_desc"


## Keeps sliders, toggles, preset buttons and the description in sync even when
## a graphic option is changed outside this screen or by a preset.
func _on_setting_changed(key: String, _value: Variant) -> void:
	if key == "graphics_preset" or key in SettingsManager.GRAPHICS_KEYS:
		_sync_graphics_controls()


func _sync_graphics_controls() -> void:
	if _render_slider != null and is_instance_valid(_render_slider):
		_render_slider.set_value_no_signal(float(SettingsManager.get_setting("render_scale")))
	if _shadow_toggle != null and is_instance_valid(_shadow_toggle):
		_shadow_toggle.set_pressed_no_signal(bool(SettingsManager.get_setting("shadows")))
	if _effects_toggle != null and is_instance_valid(_effects_toggle):
		_effects_toggle.set_pressed_no_signal(bool(SettingsManager.get_setting("effects")))
	if _msaa_toggle != null and is_instance_valid(_msaa_toggle):
		_msaa_toggle.set_pressed_no_signal(bool(SettingsManager.get_setting("msaa")))
	_refresh_preset_buttons()


func _open_mic_test() -> void:
	if _mic_overlay != null and is_instance_valid(_mic_overlay):
		return
	_mic_overlay = preload("res://scripts/mic_test.gd").new()
	add_child(_mic_overlay)


## Reset to defaults: asks first, explains what changes, keeps the profile / stats / language.
func _ask_reset() -> void:
	if _confirm != null and is_instance_valid(_confirm):
		return
	_confirm = Control.new()
	_confirm.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	add_child(_confirm)
	UIKit.dim_background(_confirm, Color(0, 0, 0, 0.6))
	var panel := Cartoon.panel()
	var box := UIKit.vbox(14)
	box.add_child(Cartoon.title(GameManager.t("reset_all"), 34))
	box.add_child(Cartoon.icon_rect("warn", 56, Cartoon.YELLOW))
	box.add_child(Cartoon.wrapped_label(GameManager.t("reset_explain"), 20))
	var row := BoxContainer.new()
	row.vertical = get_viewport().get_visible_rect().size.x < 560.0
	row.add_theme_constant_override("separation", 10)
	row.alignment = BoxContainer.ALIGNMENT_CENTER
	var confirm_button := Cartoon.button(GameManager.t("reset_yes"), _do_reset, Cartoon.STYLE_DANGER, Vector2(0 if row.vertical else 240, 58), "check")
	var cancel_button := Cartoon.button(GameManager.t("cancel"), _cancel_reset, Cartoon.STYLE_NORMAL, Vector2(0 if row.vertical else 200, 58), "close")
	confirm_button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	cancel_button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	row.add_child(confirm_button)
	row.add_child(cancel_button)
	box.add_child(row)
	panel.add_child(box)
	_confirm.add_child(UIKit.centered(panel, Vector2(860, 520)))


func _cancel_reset() -> void:
	if _confirm != null and is_instance_valid(_confirm):
		_confirm.queue_free()
	_confirm = null


func _do_reset() -> void:
	SettingsManager.reset_to_defaults()
	GameManager.toast(GameManager.t("reset_done"))
	# Rebuild the screen so every slider / toggle shows the restored value immediately.
	for c in get_children():
		c.queue_free()
	_preset_buttons.clear()
	_section_headers.clear()
	_pages.clear()
	_nav_buttons.clear()
	_active_section = -1
	_preset_desc = null
	_render_slider = null
	_shadow_toggle = null
	_effects_toggle = null
	_msaa_toggle = null
	_confirm = null
	_mic_overlay = null
	_map_picker = null
	await get_tree().process_frame
	_build()


func _on_preset(index: int) -> void:
	SettingsManager.apply_preset(index)
	_sync_graphics_controls()


func _refresh_preset_buttons() -> void:
	var current := int(SettingsManager.get_setting("graphics_preset"))
	for i in _preset_buttons.size():
		var b: Button = _preset_buttons[i]
		var active := int(b.get_meta("preset", -1)) == current
		b.set_pressed_no_signal(active)
		# The active preset is unmistakable: filled primary pill + CHECK icon,
		# while the others stay on the regular light art.
		Cartoon._style_button(b, Cartoon.STYLE_PRIMARY if active else Cartoon.STYLE_NORMAL)
		b.add_theme_font_size_override("font_size", 21)
		Cartoon.set_icon(b, "check" if active else str(PRESET_ICONS[i]))
	if _preset_desc != null and is_instance_valid(_preset_desc):
		_preset_desc.text = GameManager.t(_preset_description_key(current))


func _set_language(lang: String) -> void:
	SettingsManager.set_setting("language", lang)
	GameManager.toast(GameManager.t("saved"))
	_close()


func _close() -> void:
	closed.emit()


# --- Local UI builders (formerly in UIKit) ---

func _slider_row(key: String, min_v: float, max_v: float, step: float, value: float, on_changed: Callable, suffix: String = "") -> BoxContainer:
	return UIKit.slider_row(GameManager.t(key), min_v, max_v, step, value, on_changed, suffix, str(SETTING_ICONS.get(key, "")))


func _toggle_row(key: String, pressed: bool, on_toggled: Callable) -> BoxContainer:
	return UIKit.toggle_row(GameManager.t(key), pressed, on_toggled, str(SETTING_ICONS.get(key, "")))
extends Control
## Map picker — a full-screen, Main-Menu-styled grid of map cards.
##
## The screen has no .tscn: it is assembled in code and overlaid by the Main
## Menu (scripts/main_menu.gd) and the LAN lobby (scripts/lobby_manager.gd).
## The public contract is unchanged:
##   var p := MapPickerScript.new()
##   p.setup(GameConstants.maps_for_mode(mode), current_map_id)
##   parent.add_child(p)
##   p.picked.connect(func(id: int) -> void: ...)
##
## Layout:
##   * comic header (Back + centred title) and a category heading
##   * responsive 16:9 card grid
##   * selected-map rail on wide screens, compact info bar below the grid
##   * SELECT (yellow) and RANDOM (pink) actions that never cover the grid

signal picked(map_id: int)
signal closed

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const UIKit := preload("res://scripts/ui_kit.gd")
const GameConstants := preload("res://scripts/game_constants.gd")

const THUMB_DIR := "res://assets/maps/map_%d.png"
const DESC_KEYS := ["map_cloud_desc", "map_ring_desc", "map_tiles_desc", "map_islands_desc", "map_donut_desc", "map_villa_desc", "map_flat_desc", "map_bounce_dome_desc", "map_neon_springs_desc", "map_candy_cloud_desc", "map_sky_bounce_desc", "map_pinball_bounce_desc", "map_twister_desc", "map_school_desc", "map_warehouse_desc", "map_museum_desc", "map_family_flat_desc", "map_plaza_desc", "map_mini_tiles_desc", "map_split_ring_desc", "map_ice_rink_desc", "map_conveyor_mill_desc", "map_wind_tunnel_desc", "map_race_rush_desc", "map_vanish_floor_desc", "map_swim_run_desc"]

# Same outer geometry as the other full-screen menus.
const OUTER_MARGIN := 10.0
const PANEL_MARGIN := 16.0

# Body geometry. The rail mirrors the Main Menu's card column; the grid gets
# everything else.
const RAIL_W := 300.0
const BODY_GAP := 16.0
const GRID_GAP := 12
const GRID_PAD := 4.0
const CAPTION_H := 42.0
const TILE_RADIUS := 12
const MIN_TILE_W := 150.0
const SCROLLBAR_RESERVE := 14.0

const WIDE_MIN_W := 1100.0
const TIGHT_MAX_H := 560.0

var _maps: Array = []
var _visible_maps: Array = []
var _selected := 0            # the map that is currently chosen
var _tex_cache: Dictionary = {}

var _panel: PanelContainer
var _box: VBoxContainer
var _header: HBoxContainer
var _back_btn: Button
var _title: Label
var _header_pad: Control
var _category_row: HBoxContainer
var _category_label: Label
var _count_label: Label
var _search_edit: LineEdit
var _size_filter: OptionButton

var _body: VBoxContainer
var _top_row: HBoxContainer
var _grid_scroll: ScrollContainer
var _grid: GridContainer
var _tiles: Dictionary = {}   # map_id -> Button

var _rail: PanelContainer
var _rail_info: Dictionary = {}
var _compact_info: PanelContainer
var _compact_info_data: Dictionary = {}

# Canonical SELECT button. The compact layout has its own copy; both drive
# _on_select_pressed. Kept as a field because the Arabic UI test presses it.
var _select_btn: Button

var _wide := false
var _tight := false

# Shared styleboxes. Built once so hover/selection changes never allocate.
var _sb_tile_normal: StyleBoxFlat
var _sb_tile_hover: StyleBoxFlat
var _sb_tile_pressed: StyleBoxFlat
var _sb_tile_focus: StyleBoxFlat
var _sb_frame_normal: StyleBoxFlat
var _sb_frame_selected: StyleBoxFlat
var _sb_frame_hover: StyleBoxFlat
var _sb_frame_focus: StyleBoxFlat


func setup(maps: Array, selected: int) -> void:
	_maps = []
	for value in maps:
		var map_id := int(value)
		if GameConstants.map_is_active(map_id) and not _maps.has(map_id):
			_maps.append(map_id)
	_visible_maps = _maps.duplicate()
	_selected = selected
	if not _maps.is_empty() and not _maps.has(selected):
		_selected = int(_maps[0])


func _ready() -> void:
	layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	UIKit.dim_background(self)
	if _maps.is_empty():
		_close()
		return

	# ---- root panel, with the same breathing room as the other menus --------
	_panel = Cartoon.panel(Cartoon.COLOR_PANEL, 24, int(PANEL_MARGIN))
	_box = UIKit.vbox(10)
	_panel.add_child(_box)

	_build_header()
	_build_category_row()
	_build_body()

	add_child(UIKit.fullscreen_panel(_panel))
	UIKit.add_fade_in(_panel)

	_build_tile_styles()
	_build_tiles()
	_refresh_highlight()
	_refresh_info()
	_on_viewport_resized()
	get_viewport().size_changed.connect(_on_viewport_resized)
	_scroll_to_selected.call_deferred()


# ---------------------------------------------------------------------------
# Header / category

func _build_header() -> void:
	_header = UIKit.hbox(12)
	# Stable LTR header so the return arrow keeps the top-right corner in both
	# languages; the title label manages its own RTL text direction.
	_header.layout_direction = Control.LAYOUT_DIRECTION_LTR
	# The Main Menu titles are set in caps; to_upper() keeps the existing
	# localised string (Arabic has no case) and adds no locale keys.
	_title = Cartoon.title(GameManager.t("choose_map").to_upper(), 36)
	_title.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER

	# Equal-width pad on the left so the title stays centred once the arrow
	# sits at the right end of the row.
	_header_pad = Control.new()
	_header_pad.custom_minimum_size = Vector2(64, 1)
	_header_pad.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_header.add_child(_header_pad)

	_header.add_child(UIKit.spacer())
	_header.add_child(_title)
	_header.add_child(UIKit.spacer())

	_back_btn = Cartoon.back_button(_close)
	_back_btn.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	_header.add_child(_back_btn)

	_box.add_child(_header)


func _build_category_row() -> void:
	_category_row = UIKit.hbox(10)
	var accent := ColorRect.new()
	accent.color = Cartoon.YELLOW
	accent.custom_minimum_size = Vector2(5, 26)
	accent.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	accent.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_category_row.add_child(accent)

	var kind := int(GameConstants.MAPS[int(_maps[0])]["kind"])
	var sub_key := "maps_trampoline" if kind == 2 else ("maps_house" if kind == 1 else "maps_arena")
	_category_label = Cartoon.label(GameManager.t(sub_key), 20, Color(1, 1, 1, 0.88), HORIZONTAL_ALIGNMENT_LEFT)
	_category_row.add_child(_category_label)
	_category_row.add_child(UIKit.spacer())
	_search_edit = LineEdit.new()
	_search_edit.placeholder_text = GameManager.t("map_search")
	_search_edit.clear_button_enabled = true
	_search_edit.custom_minimum_size = Vector2(210, 44)
	_search_edit.text_changed.connect(_on_filter_changed)
	_category_row.add_child(_search_edit)
	_size_filter = OptionButton.new()
	_size_filter.custom_minimum_size = Vector2(150, 44)
	_size_filter.add_item(GameManager.t("map_filter_all"), 0)
	_size_filter.add_item(GameManager.t("size_small"), 1)
	_size_filter.add_item(GameManager.t("size_medium"), 2)
	_size_filter.add_item(GameManager.t("size_large"), 3)
	_size_filter.item_selected.connect(func(_index: int) -> void: _apply_filters())
	_category_row.add_child(_size_filter)
	_count_label = Cartoon.label(str(_maps.size()), 18, Color(1, 1, 1, 0.62), HORIZONTAL_ALIGNMENT_RIGHT)
	_category_row.add_child(_count_label)

	_box.add_child(_category_row)


# ---------------------------------------------------------------------------
# Body: grid + wide rail, or grid + compact info bar

func _build_body() -> void:
	_body = UIKit.vbox(10)
	_body.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_box.add_child(_body)

	_top_row = UIKit.hbox(int(BODY_GAP))
	_top_row.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_body.add_child(_top_row)

	_grid_scroll = preload("res://scripts/touch_scroll_container.gd").new()
	_grid_scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	_grid_scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_AUTO
	_grid_scroll.scroll_deadzone = 10
	_grid_scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_grid_scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_top_row.add_child(_grid_scroll)

	# A small inset keeps the hover scale of edge cards inside the scroll clip.
	var grid_margin := MarginContainer.new()
	grid_margin.add_theme_constant_override("margin_left", int(GRID_PAD))
	grid_margin.add_theme_constant_override("margin_top", int(GRID_PAD))
	grid_margin.add_theme_constant_override("margin_right", int(GRID_PAD))
	grid_margin.add_theme_constant_override("margin_bottom", int(GRID_PAD))
	grid_margin.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_grid_scroll.add_child(grid_margin)

	_grid = GridContainer.new()
	# Centred, not stretched: keeps every column at its computed 16:9 width
	# and splits the scrollbar reserve evenly as side gutters.
	_grid.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	_grid.add_theme_constant_override("h_separation", GRID_GAP)
	_grid.add_theme_constant_override("v_separation", GRID_GAP)
	grid_margin.add_child(_grid)

	_build_rail()
	_build_compact_info()


func _build_rail() -> void:
	# A dark inset card keeps the selected-map info readable on the board and
	# mirrors the Main Menu's dark profile strip with its yellow rim.
	_rail = Cartoon.panel(Color("#2a154d"), 18, 14, Cartoon.YELLOW, 3, 10)
	_rail.custom_minimum_size = Vector2(RAIL_W, 0)
	_rail.size_flags_horizontal = Control.SIZE_SHRINK_END
	_rail.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_top_row.add_child(_rail)

	_rail_info = _build_rail_contents(_rail)


func _build_rail_contents(panel: PanelContainer) -> Dictionary:
	var col := UIKit.vbox(8)
	panel.add_child(col)

	var preview := _make_preview(Vector2(240, 135))
	preview.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	col.add_child(preview)

	var name_row := UIKit.hbox(8)
	var name_label := Cartoon.label("", 24, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT)
	name_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	name_label.clip_text = true
	name_label.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	name_row.add_child(name_label)
	var size_label := Cartoon.label("", 15, Color(1, 1, 1, 0.66), HORIZONTAL_ALIGNMENT_RIGHT)
	name_row.add_child(size_label)
	col.add_child(name_row)

	var desc := _make_desc_block(16, 3, 105)
	col.add_child(desc["wrap"])

	col.add_child(UIKit.spacer())

	var select_btn := Cartoon.button(GameManager.t("pick_map"), _on_select_pressed, Cartoon.STYLE_PRIMARY, Vector2(0, 82), "check")
	select_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	select_btn.add_theme_font_size_override("font_size", 26)
	col.add_child(select_btn)

	var rand_btn := Cartoon.button(GameManager.t("random_map").to_upper(), _on_random_pressed, Cartoon.STYLE_NORMAL, Vector2(0, 70), "dice")
	rand_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	col.add_child(rand_btn)

	if _select_btn == null:
		_select_btn = select_btn

	return {
		"panel": panel, "col": col, "preview": preview,
		"name": name_label, "size": size_label,
		"desc_wrap": desc["wrap"], "desc": desc["label"],
		"select": select_btn, "random": rand_btn
	}


func _build_compact_info() -> void:
	_compact_info = Cartoon.panel(Color(1, 1, 1, 0.08), 16, 12)
	_compact_info.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_body.add_child(_compact_info)

	var root := BoxContainer.new()
	root.vertical = true
	root.add_theme_constant_override("separation", 8)
	_compact_info.add_child(root)

	var media := UIKit.hbox(10)
	root.add_child(media)

	var preview := _make_preview(Vector2(120, 68))
	media.add_child(preview)

	var text_col := UIKit.vbox(2)
	text_col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	media.add_child(text_col)

	var name_row := UIKit.hbox(8)
	var name_label := Cartoon.label("", 22, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT)
	name_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	name_label.clip_text = true
	name_label.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	name_row.add_child(name_label)
	var size_label := Cartoon.label("", 15, Color(1, 1, 1, 0.66), HORIZONTAL_ALIGNMENT_RIGHT)
	name_row.add_child(size_label)
	text_col.add_child(name_row)

	var desc := _make_desc_block(16, 2, 70)
	text_col.add_child(desc["wrap"])

	var actions := UIKit.hbox(10)
	root.add_child(actions)

	var select_btn := Cartoon.button(GameManager.t("pick_map"), _on_select_pressed, Cartoon.STYLE_PRIMARY, Vector2(0, 64), "check")
	select_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	select_btn.add_theme_font_size_override("font_size", 24)
	actions.add_child(select_btn)

	var rand_btn := Cartoon.button(GameManager.t("random_map").to_upper(), _on_random_pressed, Cartoon.STYLE_NORMAL, Vector2(180, 56), "dice")
	rand_btn.add_theme_font_size_override("font_size", 20)
	actions.add_child(rand_btn)

	_compact_info_data = {
		"panel": _compact_info, "root": root, "media": media,
		"preview": preview, "name": name_label, "size": size_label,
		"desc_wrap": desc["wrap"], "desc": desc["label"],
		"select": select_btn, "random": rand_btn,
		# Two pre-built boxes: the tight one reclaims vertical space on very
		# short screens without rebuilding styleboxes while resizing.
		"style_normal": _compact_info.get_theme_stylebox("panel"),
		"style_tight": Cartoon.stylebox(Color(1, 1, 1, 0.08), 16, Color(0, 0, 0, 0), 0, 8)
	}


func _make_preview(min_size: Vector2) -> TextureRect:
	var t := TextureRect.new()
	t.texture = null
	t.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	t.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_COVERED
	t.custom_minimum_size = min_size
	t.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	t.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	t.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return t


## A fixed-height description block so long localised strings can never push
## the action buttons out of the rail.
func _make_desc_block(font_size: int, lines: int, height: float) -> Dictionary:
	var wrap := Control.new()
	wrap.custom_minimum_size = Vector2(0, height)
	wrap.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var label := Cartoon.wrapped_label("", font_size, Color(1, 1, 1, 0.92))
	label.max_lines_visible = lines
	label.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	label.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	wrap.add_child(label)
	return {"wrap": wrap, "label": label}


# ---------------------------------------------------------------------------
# Tiles

func _build_tile_styles() -> void:
	_sb_tile_normal = _tile_box(false, false)
	_sb_tile_hover = _tile_box(true, false)
	_sb_tile_pressed = _tile_box(true, true)
	_sb_tile_focus = Cartoon.stylebox(Color(0, 0, 0, 0), TILE_RADIUS, Cartoon.YELLOW, 4, 0)
	_sb_frame_normal = Cartoon.stylebox(Color(0, 0, 0, 0), TILE_RADIUS, Cartoon.PURPLE_DARK, 3, 0)
	_sb_frame_selected = Cartoon.stylebox(Color(0, 0, 0, 0), TILE_RADIUS, Cartoon.YELLOW, 6, 0)
	_sb_frame_hover = Cartoon.stylebox(Color(0, 0, 0, 0), TILE_RADIUS, Cartoon.COLOR_PRIMARY, 4, 0)
	_sb_frame_focus = Cartoon.stylebox(Color(0, 0, 0, 0), TILE_RADIUS, Cartoon.WHITE, 4, 0)


func _build_tiles() -> void:
	for c in _grid.get_children():
		c.queue_free()
	_tiles.clear()

	for map_id in _visible_maps:
		var id := int(map_id)
		var tile := _make_tile(id)
		_grid.add_child(tile)
		_tiles[id] = tile


func _on_filter_changed(_text: String) -> void:
	_apply_filters()


func _apply_filters() -> void:
	var query := _search_edit.text.strip_edges().to_lower() if _search_edit != null else ""
	var size_id := _size_filter.get_selected_id() if _size_filter != null else 0
	var wanted_size: String = "" if size_id == 0 else (["", "size_small", "size_medium", "size_large"][size_id])
	_visible_maps.clear()
	for map_id in _maps:
		var id := int(map_id)
		var info: Dictionary = GameConstants.MAPS[id]
		if wanted_size != "" and str(info["size_key"]) != wanted_size:
			continue
		var display := GameManager.t(str(info["key"])).to_lower()
		if query != "" and display.find(query) < 0:
			continue
		_visible_maps.append(id)
	if not _visible_maps.is_empty() and not _visible_maps.has(_selected):
		_selected = int(_visible_maps[0])
	_build_tiles()
	_count_label.text = "%d / %d" % [_visible_maps.size(), _maps.size()]
	if _visible_maps.is_empty():
		var empty := Cartoon.wrapped_label(GameManager.t("no_maps_found"), 20, Color(1, 1, 1, 0.72))
		empty.custom_minimum_size = Vector2(280, 80)
		_grid.add_child(empty)
	_refresh_highlight()
	_refresh_info()
	_apply_layout()


func _make_tile(id: int) -> Button:
	var info: Dictionary = GameConstants.MAPS[id]

	var b := Button.new()
	b.custom_minimum_size = Vector2(216, 164)
	b.focus_mode = Control.FOCUS_NONE if SettingsManager.is_mobile() else Control.FOCUS_ALL
	b.clip_contents = false
	b.mouse_default_cursor_shape = Control.CURSOR_POINTING_HAND
	b.tooltip_text = GameManager.t(str(info["key"]))
	b.accessibility_name = GameManager.t(str(info["key"]))
	b.add_theme_stylebox_override("normal", _sb_tile_normal)
	b.add_theme_stylebox_override("hover", _sb_tile_hover)
	b.add_theme_stylebox_override("pressed", _sb_tile_pressed)
	b.add_theme_stylebox_override("focus", _sb_tile_focus)
	b.pressed.connect(func() -> void: preload("res://scripts/ui_interaction.gd").shine(b))
	b.pressed.connect(_on_tile_pressed.bind(id))
	b.button_down.connect(_on_tile_down.bind(id))
	b.button_up.connect(_on_tile_up.bind(id))
	b.mouse_entered.connect(_on_tile_hover.bind(id, true))
	b.mouse_exited.connect(_on_tile_hover.bind(id, false))
	b.focus_entered.connect(_on_tile_focus.bind(id, true))
	b.focus_exited.connect(_on_tile_focus.bind(id, false))
	b.resized.connect(func() -> void: b.pivot_offset = b.size * 0.5)
	b.set_meta("map_id", id)
	b.set_meta("hover_tween", null)

	# Complete 16:9 picture, sized by the tile; the caption gets its own band
	# below it so the name is never painted over the artwork.
	var tex_rect := TextureRect.new()
	tex_rect.texture = _texture_for(id)
	tex_rect.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	tex_rect.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_COVERED
	tex_rect.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	tex_rect.offset_bottom = -CAPTION_H
	tex_rect.mouse_filter = Control.MOUSE_FILTER_IGNORE
	b.add_child(tex_rect)

	var strip := ColorRect.new()
	strip.color = Color(0.09, 0.04, 0.20, 0.88)
	strip.set_anchors_and_offsets_preset(Control.PRESET_BOTTOM_WIDE)
	strip.offset_top = -CAPTION_H
	strip.mouse_filter = Control.MOUSE_FILTER_IGNORE
	b.add_child(strip)

	var caption := Cartoon.label(GameManager.t(str(info["key"])), 20, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_CENTER)
	caption.set_anchors_and_offsets_preset(Control.PRESET_BOTTOM_WIDE)
	caption.offset_top = -CAPTION_H
	caption.clip_text = true
	caption.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	b.add_child(caption)

	var check := Label.new()
	check.name = "Check"
	check.text = "✓"
	check.theme = Cartoon.theme()
	check.add_theme_font_size_override("font_size", 30)
	check.add_theme_color_override("font_color", Cartoon.YELLOW)
	check.add_theme_color_override("font_outline_color", Cartoon.PURPLE_DARK)
	check.add_theme_constant_override("outline_size", 6)
	check.mouse_filter = Control.MOUSE_FILTER_IGNORE
	check.visible = false
	if GameManager.is_rtl():
		check.set_anchors_preset(Control.PRESET_TOP_RIGHT)
		check.offset_left = -42
		check.offset_top = 4
		check.offset_right = -8
		check.offset_bottom = 46
	else:
		check.position = Vector2(10, 4)
	b.add_child(check)

	# Drawn last: the frame is never hidden by the picture or caption strip.
	var frame := Panel.new()
	frame.name = "Frame"
	frame.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	frame.mouse_filter = Control.MOUSE_FILTER_IGNORE
	frame.add_theme_stylebox_override("panel", _sb_frame_normal)
	b.add_child(frame)
	b.set_meta("frame", frame)

	return b


func _tile_box(hover: bool, pressed: bool) -> StyleBoxFlat:
	var bg := Color(1, 1, 1, 0.16 if not hover else 0.26)
	if pressed:
		bg = Color(1, 1, 1, 0.10)
	return Cartoon.stylebox(bg, TILE_RADIUS, Color(0, 0, 0, 0), 0, 0)


func _on_tile_pressed(id: int) -> void:
	AudioManager.click()
	# Only SELECT (or RANDOM) confirms. A second tap on a card must stay a
	# selection change so the screen cannot close by accident.
	if id == _selected:
		return
	_selected = id
	_refresh_highlight()
	_refresh_info()


func _on_tile_down(id: int) -> void:
	var b: Button = _tiles.get(id)
	if b != null:
		_tween_tile_scale(b, Vector2(0.97, 0.97), 0.07)


func _on_tile_up(id: int) -> void:
	var b: Button = _tiles.get(id)
	if b != null:
		_tween_tile_scale(b, Vector2(1.02, 1.02) if b.is_hovered() else Vector2.ONE, 0.12)


func _on_tile_hover(id: int, on: bool) -> void:
	var b: Button = _tiles.get(id)
	if b == null:
		return
	var focused := b.has_focus()
	_apply_tile_frame(id, on or focused, focused)
	_tween_tile_scale(b, Vector2(1.02, 1.02) if on else Vector2.ONE, 0.12)


func _on_tile_focus(id: int, on: bool) -> void:
	var b: Button = _tiles.get(id)
	if b == null:
		return
	_apply_tile_frame(id, on or b.is_hovered(), on)


func _apply_tile_frame(id: int, active: bool, focus: bool) -> void:
	if id == _selected:
		return
	var b: Button = _tiles.get(id)
	if b == null:
		return
	var sb := _sb_frame_normal
	if focus:
		sb = _sb_frame_focus
	elif active:
		sb = _sb_frame_hover
	var frame: Panel = b.get_meta("frame")
	frame.add_theme_stylebox_override("panel", sb)


func _tween_tile_scale(b: Button, target: Vector2, duration: float) -> void:
	var previous = b.get_meta("hover_tween") if b.has_meta("hover_tween") else null
	if previous is Tween and previous.is_valid():
		previous.kill()
	var tw := b.create_tween()
	b.set_meta("hover_tween", tw)
	tw.tween_property(b, "scale", target, duration).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)


func _refresh_highlight() -> void:
	for id in _tiles:
		var b: Button = _tiles[id]
		var chosen := int(id) == _selected
		var frame: Panel = b.get_meta("frame")
		frame.add_theme_stylebox_override("panel", _sb_frame_selected if chosen else _sb_frame_normal)
		var check := b.get_node_or_null("Check")
		if check != null:
			check.visible = chosen


# ---------------------------------------------------------------------------
# Selected-map information

func _refresh_info() -> void:
	if _selected < 0 or _selected >= GameConstants.MAPS.size():
		return
	var info: Dictionary = GameConstants.MAPS[_selected]
	var display_name := GameManager.t(str(info["key"]))
	var display_size := "(%s)" % GameManager.t(str(info["size_key"]))
	var display_desc := GameManager.t(DESC_KEYS[_selected]) if _selected < DESC_KEYS.size() else ""
	var tex := _texture_for(_selected)

	for data in [_rail_info, _compact_info_data]:
		if data.is_empty():
			continue
		var name_label: Label = data["name"]
		var size_label: Label = data["size"]
		var desc_label: Label = data["desc"]
		var preview: TextureRect = data["preview"]
		name_label.text = display_name
		size_label.text = display_size
		desc_label.text = display_desc
		preview.texture = tex


## Pictures are 16:9; the card image box is also 16:9, so nothing is cropped.
func _texture_for(map_id: int) -> Texture2D:
	if _tex_cache.has(map_id):
		return _tex_cache[map_id]
	var result: Texture2D = null
	var path := THUMB_DIR % map_id
	if ResourceLoader.exists(path):
		var tex = load(path)
		if tex is Texture2D:
			result = tex
	_tex_cache[map_id] = result
	return result


# ---------------------------------------------------------------------------
# Responsive layout

func _on_viewport_resized() -> void:
	if _grid == null:
		return
	_apply_layout.call_deferred()


func _apply_layout() -> void:
	if not is_inside_tree() or _grid == null:
		return

	var v := get_viewport().get_visible_rect().size
	var portrait := v.y > v.x * 1.15
	_wide = v.x >= WIDE_MIN_W and not portrait
	_tight = v.y < TIGHT_MAX_H

	_apply_header_density(v.x)
	var cat_visible := true
	_category_row.visible = true
	_category_label.visible = v.x >= 760.0 and not _tight
	_search_edit.custom_minimum_size.x = 130.0 if v.x < 620.0 else 210.0
	_size_filter.custom_minimum_size.x = 112.0 if v.x < 620.0 else 150.0
	_apply_category_density()

	var inner_w := v.x - 2.0 * (OUTER_MARGIN + PANEL_MARGIN)
	var inner_h := v.y - 2.0 * (OUTER_MARGIN + PANEL_MARGIN)
	var header_h := _header.get_combined_minimum_size().y
	var cat_h := _category_row.get_combined_minimum_size().y if cat_visible else 0.0
	var gaps := 10.0 * (2.0 if cat_visible else 1.0)
	var body_h := maxf(0.0, inner_h - header_h - cat_h - gaps)

	# The rail is kept whenever the width has room and the body is tall enough
	# for at least the name and the two actions.
	var rail_ok := _wide and body_h >= 260.0
	_rail.visible = rail_ok
	_compact_info.visible = not rail_ok
	_apply_info_density(body_h)

	var cols := _columns_for(v, inner_w, rail_ok, portrait)
	var rail_w := RAIL_W + BODY_GAP if rail_ok else 0.0
	# Reserve the vertical scrollbar so a scrolling grid never overflows
	# horizontally and clips the right-hand column.
	var grid_w := inner_w - rail_w - SCROLLBAR_RESERVE - 2.0 * GRID_PAD
	var tile_w := floorf((grid_w - float(cols - 1) * GRID_GAP) / float(cols))
	while tile_w < MIN_TILE_W and cols > 1:
		cols -= 1
		tile_w = floorf((grid_w - float(cols - 1) * GRID_GAP) / float(cols))
	tile_w = maxf(tile_w, 1.0)

	_grid.columns = cols
	var tile_h := roundf(tile_w * 9.0 / 16.0) + CAPTION_H
	for tile in _tiles.values():
		var b: Button = tile
		b.custom_minimum_size = Vector2(tile_w, tile_h)

	_wire_focus()
	_grid.queue_sort()
	_top_row.queue_sort()
	_body.queue_sort()


func _columns_for(v: Vector2, inner_w: float, rail_ok: bool, portrait: bool) -> int:
	if rail_ok:
		return 4
	if portrait:
		return 2 if inner_w >= 520.0 else 1
	if v.x >= WIDE_MIN_W:
		return 4
	if v.x >= 760.0:
		return 3
	if v.x >= 520.0:
		return 2
	return 1


func _apply_header_density(view_width: float) -> void:
	var title_size := 36
	if _tight:
		title_size = 24
	elif not _wide:
		title_size = 28
	# Sub-460 px windows: shrink the title further so the arrow + title never
	# overflow. The arrow itself keeps a fixed 64 px touch target at all sizes.
	if view_width < 460.0:
		title_size = mini(title_size, 20)

	_back_btn.custom_minimum_size = Vector2(64, 64)
	_title.add_theme_font_size_override("font_size", title_size)
	_title.add_theme_constant_override("outline_size", maxi(4, int(title_size * 0.18)))
	_header_pad.custom_minimum_size = Vector2(64, 1)
	_header.add_theme_constant_override("separation", 12 if _wide else 8)


func _apply_category_density() -> void:
	var size := 20 if _wide else (18 if not _tight else 16)
	_category_label.add_theme_font_size_override("font_size", size)
	_count_label.add_theme_font_size_override("font_size", maxi(14, size - 2))


func _apply_info_density(body_h: float) -> void:
	# Rail: full -> dense (no description) -> ultra (name + actions only).
	if not _rail_info.is_empty():
		var rd := _rail_info
		var preview: TextureRect = rd["preview"]
		var desc_wrap: Control = rd["desc_wrap"]
		var desc: Label = rd["desc"]
		var rail_mode := 0
		if body_h < 360.0:
			rail_mode = 2
		elif body_h < 500.0:
			rail_mode = 1

		preview.visible = rail_mode < 2
		if rail_mode == 0:
			preview.custom_minimum_size = Vector2(240, 135)
			desc_wrap.visible = true
			desc.max_lines_visible = 3
			desc_wrap.custom_minimum_size = Vector2(0, 105)
		elif rail_mode == 1:
			preview.custom_minimum_size = Vector2(160, 90)
			desc_wrap.visible = false
		else:
			desc_wrap.visible = false

		var col: VBoxContainer = rd["col"]
		col.add_theme_constant_override("separation", 8 if rail_mode == 0 else 6)
		rd["select"].add_theme_font_size_override("font_size", 26 if rail_mode < 2 else 24)
		rd["size"].visible = true

	# Compact bar: full -> dense (no description) -> tight (name + actions).
	if not _compact_info_data.is_empty():
		var cd := _compact_info_data
		var preview: TextureRect = cd["preview"]
		var desc_wrap: Control = cd["desc_wrap"]
		var mode := 1
		if _tight:
			mode = 2
		elif body_h >= 400.0:
			mode = 0

		preview.visible = mode < 2
		preview.custom_minimum_size = Vector2(120, 68) if mode == 0 else Vector2(96, 54)
		desc_wrap.visible = mode == 0
		cd["size"].visible = mode < 2
		var name_label: Label = cd["name"]
		var select_btn: Button = cd["select"]
		var rand_btn: Button = cd["random"]
		name_label.add_theme_font_size_override("font_size", 18 if mode == 2 else 22)
		select_btn.add_theme_font_size_override("font_size", 20 if mode == 2 else 24)
		# Tight mode gives the grid back ~50 px of height on 400-500 px tall
		# windows while keeping both actions fully tappable.
		select_btn.custom_minimum_size.y = 46.0 if mode == 2 else 64.0
		rand_btn.custom_minimum_size = Vector2(132, 42) if mode == 2 else Vector2(180, 56)
		rand_btn.add_theme_font_size_override("font_size", 17 if mode == 2 else 20)
		_compact_info.add_theme_stylebox_override("panel", cd["style_tight"] if mode == 2 else cd["style_normal"])


func _wire_focus() -> void:
	if _tiles.is_empty():
		return
	var cols := maxi(1, _grid.columns)
	var rtl := GameManager.is_rtl()
	for i in _visible_maps.size():
		var id := int(_visible_maps[i])
		var b: Button = _tiles[id]
		var col := i % cols
		var row := i / cols
		if col > 0:
			var prev: Button = _tiles[int(_visible_maps[i - 1])]
			if rtl:
				b.focus_neighbor_right = prev.get_path()
			else:
				b.focus_neighbor_left = prev.get_path()
		if col < cols - 1 and i + 1 < _visible_maps.size():
			var next: Button = _tiles[int(_visible_maps[i + 1])]
			if rtl:
				b.focus_neighbor_left = next.get_path()
			else:
				b.focus_neighbor_right = next.get_path()
		if row > 0:
			b.focus_neighbor_top = _tiles[int(_visible_maps[i - cols])].get_path()
		if i + cols < _visible_maps.size():
			b.focus_neighbor_bottom = _tiles[int(_visible_maps[i + cols])].get_path()


func _scroll_to_selected() -> void:
	await get_tree().process_frame
	if not is_inside_tree():
		return
	var b: Button = _tiles.get(_selected)
	if b == null or _grid_scroll == null:
		return
	# When a card is taller than the viewport, show its picture from the top
	# instead of letting ensure_control_visible align its bottom edge.
	if b.size.y > _grid_scroll.size.y - 2.0 * GRID_PAD:
		_grid_scroll.scroll_vertical = maxi(0, int(b.position.y) - int(GRID_PAD))
	else:
		_grid_scroll.ensure_control_visible(b)


# ---------------------------------------------------------------------------
# Actions / lifecycle

func _on_select_pressed() -> void:
	_pick(_selected)


## The dice button still confirms in one tap; the project test suite asserts
## that _pick() is called from this handler.
func _on_random_pressed() -> void:
	if _visible_maps.size() <= 1:
		return
	var i := randi() % _visible_maps.size()
	_selected = int(_visible_maps[i])
	_refresh_highlight()
	_refresh_info()
	_pick(_selected)


func _pick(map_id: int) -> void:
	if has_meta(&"ui_dismissing"):
		return
	_selected = map_id
	picked.emit(map_id)
	_close()


func _close() -> void:
	if has_meta(&"ui_dismissing"):
		return
	UIKit.dismiss_overlay(self)
	closed.emit()


func _unhandled_input(event: InputEvent) -> void:
	if event.is_action_pressed("ui_cancel"):
		accept_event()
		_close()

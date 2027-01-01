extends Control
## Every-launch loading screen. The menu artwork stays fully visible and a
## solid progress bar runs along the bottom edge of the screen. Every game
## resource (scenes, maps, textures, icons) is requested and finished while
## the bar fills, so the first match never pays the loading cost afterwards.

const UIKit := preload("res://scripts/ui_kit.gd")
const Cartoon := preload("res://scripts/cartoon_ui.gd")
const Tokens := preload("res://scripts/ui_tokens.gd")
const GameConstants := preload("res://scripts/game_constants.gd")

const MENU_SCENE := "res://scenes/main_menu.tscn"
const MIN_SECONDS := 1.05
## Safety net only: the bar waits for every resource, but a broken file must
## never trap the player on the loading screen.
const MAX_SECONDS := 30.0
## How many files are requested at the same time. Godot loads them on worker
## threads, so a small window keeps the memory spike low on weak phones.
const BATCH_SIZE := 6

const SCENE_ROOT := "res://scenes"
const ASSET_ROOTS := [
	"res://assets/maps",
	"res://assets/textures/realistic",
	"res://assets/sky",
	"res://assets/ui/menu",
	"res://assets/ui/gameplay",
	"res://assets/icons",
]
## Roots whose loaded resources are RETAINED in GameManager's cache (strong
## references) so the first scene changes reuse them instead of re-loading.
## Map thumbnails (assets/maps, ~5.5 MB decoded ~13 MB) and the realistic
## surface textures stay out on purpose: the picker/scenery load them on
## demand through the normal ResourceLoader cache, and retaining everything
## would roughly double the launch footprint on weak phones.
## Core retained set: all scenes + shaders + menu/gameplay UI art + icons
## (~120 files, ~2.9 MB on disk, well under GameManager's 160-entry cap).

var _bar_fill: ColorRect
var _bar_track: Control
var _percent: Label
var _status: Label
var _hint: Label
var _page: MarginContainer
var _paths: Array[String] = []
var _done: Array[bool] = []
var _pending: Array[String] = []
var _handed_over := false


func _ready() -> void:
	layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	_build()
	_paths = _collect_paths()
	_done.resize(_paths.size())
	_done.fill(false)
	call_deferred("_run")


func _build() -> void:
	var background := TextureRect.new()
	background.name = "LoadingBackdrop"
	background.texture = preload("res://assets/ui/menu/menu_bg_alt.jpeg")
	background.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	background.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_COVERED
	background.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	background.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(background)

	# A light veil keeps the bottom bar readable without hiding the artwork.
	var dim := ColorRect.new()
	dim.color = Color(0.05, 0.02, 0.12, 0.34)
	dim.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	dim.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(dim)

	_page = MarginContainer.new()
	_page.name = "LoadingPage"
	_page.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_page.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(_page)

	# The bar lives at the very bottom of the screen: a solid yellow bar that
	# fills from the reading origin, a title above it and the percentage on the
	# opposite end.
	var bar_root := VBoxContainer.new()
	bar_root.name = "LoadingBarRoot"
	bar_root.alignment = BoxContainer.ALIGNMENT_END
	bar_root.size_flags_vertical = Control.SIZE_EXPAND_FILL
	bar_root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_page.add_child(bar_root)

	var strip_panel := PanelContainer.new()
	strip_panel.name = "LoadingStripPanel"
	strip_panel.mouse_filter = Control.MOUSE_FILTER_IGNORE
	strip_panel.add_theme_stylebox_override("panel", Cartoon.stylebox(Color(0.04, 0.02, 0.10, 0.62), 16, Color(1, 1, 1, 0.16), 2, 12))
	bar_root.add_child(strip_panel)

	var strip := UIKit.vbox(Tokens.SPACE_S)
	strip.name = "LoadingStrip"
	strip.mouse_filter = Control.MOUSE_FILTER_IGNORE
	strip_panel.add_child(strip)

	var row := UIKit.hbox(Tokens.SPACE_M)
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var logo := TextureRect.new()
	logo.name = "LoadingLogo"
	logo.texture = preload("res://assets/ui/menu/menu_icon.png")
	logo.custom_minimum_size = Vector2(44, 44)
	logo.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	logo.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	logo.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	logo.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.add_child(logo)

	_status = Cartoon.label(GameManager.t("loading_title"), Tokens.FS_BODY_LARGE, Tokens.WHITE_WARM, HORIZONTAL_ALIGNMENT_LEFT)
	_status.name = "LoadingStatus"
	_status.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	row.add_child(_status)

	_percent = Cartoon.label("0%", Tokens.FS_BODY_LARGE, Tokens.YELLOW, HORIZONTAL_ALIGNMENT_RIGHT)
	_percent.name = "LoadingPercent"
	_percent.layout_direction = Control.LAYOUT_DIRECTION_LTR
	_percent.text_direction = Control.TEXT_DIRECTION_LTR
	row.add_child(_percent)
	strip.add_child(row)

	# The solid bar: a dark track with a bright fill that grows from the left
	# (right in Arabic, matching the reading direction).
	_bar_track = Control.new()
	_bar_track.name = "LoadingTrack"
	_bar_track.custom_minimum_size = Vector2(0, 18)
	_bar_track.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_bar_track.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var track_bg := ColorRect.new()
	track_bg.color = Color(0.05, 0.02, 0.12, 0.72)
	track_bg.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	track_bg.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_bar_track.add_child(track_bg)

	_bar_fill = ColorRect.new()
	_bar_fill.name = "LoadingBarFill"
	_bar_fill.color = Tokens.YELLOW
	_bar_fill.position = Vector2.ZERO
	_bar_fill.size = Vector2.ZERO
	_bar_fill.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_bar_track.add_child(_bar_fill)
	strip.add_child(_bar_track)

	_hint = Cartoon.wrapped_label(GameManager.t("loading_hint"), Tokens.FS_CAPTION, Color(1, 1, 1, 0.75))
	_hint.name = "LoadingHint"
	_hint.horizontal_alignment = HORIZONTAL_ALIGNMENT_LEFT
	strip.add_child(_hint)

	get_viewport().size_changed.connect(_apply_layout)
	_apply_layout()


func _apply_layout() -> void:
	var view := get_viewport().get_visible_rect().size
	var margin := Tokens.PAGE_MARGIN_COMPACT if view.x < 700.0 or view.y < 560.0 else Tokens.PAGE_MARGIN_WIDE
	_page.add_theme_constant_override("margin_left", margin)
	_page.add_theme_constant_override("margin_top", margin)
	_page.add_theme_constant_override("margin_right", margin)
	_page.add_theme_constant_override("margin_bottom", margin)
	var compact := view.x < 700.0 or view.y < 560.0
	_hint.add_theme_font_size_override("font_size", Tokens.FS_CAPTION if compact else Tokens.FS_CAPTION + 1)
	if _bar_track != null:
		_bar_track.custom_minimum_size.y = 16.0 if compact else 22.0
	# The track can be resized by the layout after the bar was drawn once.
	_set_progress(_percent.text.to_int() / 100.0 if _percent != null and is_instance_valid(_percent) else 0.0)


## Every scene under res://scenes plus the art the arenas use. The list is
## built once at launch, then each file is loaded while the bar fills.
func _collect_paths() -> Array[String]:
	var paths: Array[String] = []
	for path in _scan(SCENE_ROOT, ".tscn"):
		paths.append(path)
	for root in ASSET_ROOTS:
		for path in _scan(root, ".png"):
			paths.append(path)
		for path in _scan(root, ".webp"):
			paths.append(path)
		for path in _scan(root, ".svg"):
			paths.append(path)
	for path in _scan("res://assets/shaders", ".gdshader"):
		if not paths.has(path):
			paths.append(path)
	# Map thumbnails are shown by the map picker and the menu background picker.
	for i in GameConstants.MAPS.size():
		var thumb := "res://assets/maps/map_%d.png" % i
		if ResourceLoader.exists(thumb) and not paths.has(thumb):
			paths.append(thumb)
	paths.sort()
	return paths


func _scan(folder: String, suffix: String) -> Array[String]:
	var found: Array[String] = []
	var dir := DirAccess.open(folder)
	if dir == null:
		return found
	dir.list_dir_begin()
	var name := dir.get_next()
	while name != "":
		if dir.current_is_dir():
			if not name.begins_with("."):
				for child in _scan(folder.path_join(name), suffix):
					found.append(child)
		elif name.ends_with(suffix):
			found.append(folder.path_join(name))
		name = dir.get_next()
	dir.list_dir_end()
	return found


## True for the bounded core set kept in GameManager's strong-reference
## cache (scenes, shaders, UI art, icons) - never map thumbnails.
func _should_retain_resource(path: String) -> bool:
	return path.begins_with("res://scenes/") or path.begins_with("res://assets/shaders/") or path.begins_with("res://assets/ui/menu/") or path.begins_with("res://assets/ui/gameplay/") or path.begins_with("res://assets/icons/")


func _run() -> void:
	var start := Time.get_ticks_msec() / 1000.0
	var next_index := 0
	while not _handed_over:
		# Keep a small window of threaded requests in flight.
		while next_index < _paths.size() and _pending.size() < BATCH_SIZE:
			var path := _paths[next_index]
			next_index += 1
			var err := ResourceLoader.load_threaded_request(path)
			if err != OK:
				_done[next_index - 1] = true
				push_warning("LoadingScreen: could not request %s (error %d)" % [path, err])
			else:
				_pending.append(path)

		var still_pending: Array[String] = []
		for path in _pending:
			var index := _paths.find(path)
			var status := ResourceLoader.load_threaded_get_status(path)
			match status:
				ResourceLoader.THREAD_LOAD_LOADED:
					var resource := ResourceLoader.load_threaded_get(path)
					if resource != null and _should_retain_resource(path):
						GameManager.cache_resource(path, resource)
					if index >= 0:
						_done[index] = resource != null
						if resource == null:
							push_warning("LoadingScreen: empty resource %s" % path)
				ResourceLoader.THREAD_LOAD_FAILED, ResourceLoader.THREAD_LOAD_INVALID_RESOURCE:
					if index >= 0:
						_done[index] = true
					push_warning("LoadingScreen: failed to load %s" % path)
				_:
					still_pending.append(path)
		_pending = still_pending

		var done_count := 0
		for d in _done:
			if d:
				done_count += 1
		var elapsed := Time.get_ticks_msec() / 1000.0 - start
		var total := maxi(_paths.size(), 1)
		var fraction := float(done_count) / float(total)
		var minimum := clampf(elapsed / MIN_SECONDS, 0.0, 1.0)
		# The bar never reaches 100% before every file is really in memory.
		var shown := 1.0 if done_count >= _paths.size() else minf(maxf(fraction, minimum), 0.99)
		_set_progress(shown)
		if done_count >= _paths.size():
			break
		if elapsed >= MAX_SECONDS:
			push_warning("LoadingScreen: preload timed out after %.1fs" % elapsed)
			break
		await get_tree().process_frame
	# Hold the full bar for a beat so the hand-off reads as deliberate, not a flash.
	_set_progress(1.0)
	await get_tree().create_timer(0.18).timeout
	_hand_over()


func _set_progress(value: float) -> void:
	var clamped := clampf(value, 0.0, 1.0)
	if _bar_fill != null and is_instance_valid(_bar_fill) and _bar_track != null and is_instance_valid(_bar_track):
		# The bar grows from the reading origin: left in English, right in Arabic.
		var track_w := _bar_track.size.x
		var track_h := _bar_track.size.y
		var fill_w := track_w * clamped
		_bar_fill.size = Vector2(fill_w, track_h)
		_bar_fill.position = Vector2(track_w - fill_w, 0.0) if GameManager.is_rtl() else Vector2.ZERO
	if _percent != null and is_instance_valid(_percent):
		_percent.text = "%d%%" % int(round(clamped * 100.0))


func _hand_over() -> void:
	if _handed_over:
		return
	_handed_over = true
	# The pixel-capture harness mounts this scene inside a SubViewport; changing
	# the real current scene would replace the harness, so it asks us to stop.
	if OS.get_environment("LOF_LOADING_HOLD") == "1":
		return
	# The launch survived preloading: a later crash no longer re-opens the picker.
	SettingsManager.set_setting("boot_complete", true, true)
	GameManager.go_to_scene(MENU_SCENE)

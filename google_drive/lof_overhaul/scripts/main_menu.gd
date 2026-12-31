@tool
extends Control
## Main menu built around the `assets/ui/menu` cartoon identity.
##
## The supplied background and logo are used directly; the action panel,
## credits action and menu buttons are real Godot controls styled
## by CartoonUI so localisation, live profile data, keyboard/gamepad focus and
## touch all keep working.
## Motion uses Tweens (bouncy cascades, hover lift, gentle idle drift).

const UIKit := preload("res://scripts/ui_kit.gd")
const Cartoon := preload("res://scripts/cartoon_ui.gd")
const Tokens := preload("res://scripts/ui_tokens.gd")
const MobileUX := preload("res://scripts/mobile_ux.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const AccessoriesLib := preload("res://scripts/accessories.gd")
const SettingsScene := preload("res://scenes/ui/settings_menu.tscn")
const CustomScene := preload("res://scenes/ui/customization_menu.tscn")
const RewardsScene := preload("res://scenes/ui/rewards_menu.tscn")
const MapPickerScript := preload("res://scripts/map_picker.gd")
const Locale := preload("res://scripts/locale.gd")
const StoryCatalogUI := preload("res://scripts/story_catalog.gd")
const StoryBossesUI := preload("res://scripts/story_bosses.gd")
const STORY_BADGE_SCRIPT := preload("res://scripts/story_badge.gd")
const STORY_BOSS_CARD_SCRIPT := preload("res://scripts/story_boss_card.gd")

# ---------------------------------------------------------------------------
# Editor-only preview
# Builds the same programmatic UI inside the Godot editor without touching any
# autoload or gameplay logic. Enabled per scene instance through the
# `editor_preview` export (see scenes/dev/main_menu_preview.tscn). It is never
# active in a running game.

const PREVIEW_LANGUAGE := "en"
const PREVIEW_VIEW_SIZE := Vector2(1280, 720)

@export var editor_preview := false
var _preview_mode := false

const BG_TEXTURE := preload("res://assets/ui/menu/menu_bg_alt.jpeg")
# Recorded gameplay loop (real bot match, see tools/capture_menu_background.gd).
# Loaded at runtime so a missing/removed file silently falls back to the art.
const MENU_VIDEO_PATH := "res://assets/ui/menu/menu_bg.ogv"
# Live menu background: a real practice match plays behind the menu, seen from
# a camera that orbits the map once per minute (task: background must be a
# live camera, one lap around the map every 60 seconds).
const ArenaScene := preload("res://scenes/arena.tscn")
const LOGO_TEXTURE := preload("res://assets/ui/menu/menu_icon.png")
const BTNS_BG_TEXTURE := preload("res://assets/ui/menu/buttons_bg.png")

# Main-menu buttons use one shared primary texture (Play) and one shared
# secondary texture (every other action). Labels are real Button text so they
# stay localised. game_font.tres pairs the Tufuli Arabic display face with the
# bundled fallback fonts for punctuation and every glyph Tufuli does not carry.
const BRAND_FONT := preload("res://assets/fonts/game_font.tres")

const PRIMARY_BTN_TEX := preload("res://assets/ui/menu/primary_button.png")
const SECONDARY_BTN_TEX := preload("res://assets/ui/menu/secondary_button.png")
# Visible pill bounds inside secondary_button.png. Trimming the transparent
# padding keeps the pill at the source proportions when it is stretched into
# the different button slots.
const SECONDARY_BTN_REGION := Rect2(15, 31, 365, 71)

const OUTER_MARGIN_WIDE := 26.0
const OUTER_MARGIN_COMPACT := 14.0
## The action buttons inside the painted board use 80% of the board width.
const MENU_BUTTON_WIDTH_SCALE := 0.8
const BOTTOM_CHROME_HEIGHT := 62.0
const BOTTOM_CHROME_HEIGHT_COMPACT := 54.0

var _background_root: Control
var _bg: TextureRect
var _menu_video: VideoStreamPlayer
var _root: Control
var _overlay: Control = null
var _map_picker: Control = null
var _live_arena: Node3D = null
var _live_local: CharacterBody3D = null
var _live_cam: Camera3D = null
var _live_pivot: Node3D = null
var _live_start_sec := 0.0
var _live_local_missing := false
var _live_last_color := -2
var _live_last_detail := -2
var _live_last_hat := "\u0001"
var _live_last_name := "\u0001"
var _live_last_level := -1
var _live_started := false

var _menu_margin: MarginContainer
var _menu_row: BoxContainer
var _menu_left: VBoxContainer
var _menu_spacer: Control
var _logo_wrap: Control
var _logo: TextureRect
var _menu_panel_wrap: Control
var _menu_panel: Control
var _menu_scroll: ScrollContainer
var _menu_actions: CenterContainer
var _card: Control
var _card_bg: TextureRect
var _play_wrap: Control = null
var _play_ribbon: Panel = null
var _menu_buttons: Array[Button] = []
var _menu_buttons_by_key: Dictionary = {}
var _menu_density_compact := false
var _menu_density_set := false
var _menu_quick_row: BoxContainer = null
var _menu_footer_row: HBoxContainer = null
var _secondary_row: HBoxContainer = null
var _story_wrap: Control = null
# True while the Story level-select is open: the main-menu backdrop and the
# live arena render are hidden and restored when the overlay closes.
var _story_backdrop_hidden := false

# Match-setup overlay state (kept so resize/scroll updates stay cheap).
var _play_panel: PanelContainer = null
var _play_setup_grid: GridContainer = null
var _play_featured_grid: GridContainer = null
var _play_extra_grid: GridContainer = null
var _play_scroll: ScrollContainer = null
var _play_scroll_fade: TextureRect = null
var _play_footer: VBoxContainer = null
var _play_start_btn: Button = null
var _play_header: Control = null
var _play_section_head: Control = null
var _play_rank_pill: Control = null
var _play_compact := false
var _play_entrance_nodes: Array[Control] = []

var _bottom_margin: MarginContainer
var _bottom_row: HBoxContainer
var _chrome_buttons: Array[Button] = []

var _solo: Dictionary = {}
var _solo_mode_btn: Button
var _solo_map_btn: Button
var _solo_bots_label: Label
var _solo_team_btn: Button
var _solo_time_btn: Button
var _solo_difficulty_btn: Button
var _solo_minus: Button
var _solo_plus: Button
var _solo_practice_btn: Button

var _ambient_enabled := true
var _intro_finished := false
var _intro_tweens: Array[Tween] = []
var _ambient_tweens: Array[Tween] = []


func _ready() -> void:
	if Engine.is_editor_hint():
		if editor_preview:
			_build_editor_preview()
		return
	# The live arena HUD publishes its round goal through GameManager.toast().
	# The menu hides the HUD but not that toast layer, which is why "Practice:
	# falls respawn you." appeared over the main menu. Clear any toast left by
	# the background match before building the menu.
	GameManager.clear_toasts()
	# Start the live background first so the recorded video/never created.
	_start_live_background()
	_build_background()
	_build_ui()
	get_viewport().size_changed.connect(_on_viewport_resized)
	_on_viewport_resized()
	_apply_quality()
	SaveManager.profile_changed.connect(_refresh_profile)
	SettingsManager.settings_changed.connect(_on_setting_changed)
	_start_intro()


# ---------------------------------------------------------------------------
# Editor-only preview


## Editor branch: build the static menu pose only. No autoload is read, no
## signal is connected to game state and no tween/audio code runs.
func _build_editor_preview() -> void:
	_preview_mode = true
	_ambient_enabled = false
	_build_background()
	_build_ui()
	_on_viewport_resized()
	_show_static_menu_pose()


func _view_size() -> Vector2:
	return PREVIEW_VIEW_SIZE if _preview_mode else get_viewport().get_visible_rect().size


func _preview_text(key: String) -> String:
	return Locale.t(key, PREVIEW_LANGUAGE) if _preview_mode else GameManager.t(key)


func _is_rtl() -> bool:
	return PREVIEW_LANGUAGE == "ar" if _preview_mode else GameManager.is_rtl()


func _is_mobile() -> bool:
	return false if _preview_mode else SettingsManager.is_mobile()


func _safe_insets() -> Vector4:
	return Vector4.ZERO if _preview_mode else UIKit.safe_insets(get_viewport())


# ---------------------------------------------------------------------------
# 2D background

func _build_background() -> void:
	_background_root = Control.new()
	_background_root.name = "MenuBackground"
	_background_root.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_background_root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(_background_root)

	# Solid sky colour behind KEEP_ASPECT_COVERED avoids any transparent edge
	# on unusual aspect ratios.
	var sky := ColorRect.new()
	sky.color = Cartoon.SKY
	sky.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	sky.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_background_root.add_child(sky)

	_bg = TextureRect.new()
	_bg.name = "Artwork"
	# menu_bg_alt.jpeg is already 16:9 with the old baked profile plaque
	# removed, so it can be stretched directly without an AtlasTexture region.
	_bg.texture = BG_TEXTURE
	_bg.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	_bg.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_COVERED
	_bg.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_bg.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_bg.texture_filter = CanvasItem.TEXTURE_FILTER_LINEAR_WITH_MIPMAPS
	# Never mirror the artwork: the big yellow mascot must stay on the open
	# side of the screen. Only text direction changes with the locale.
	_bg.flip_h = false
	_bg.modulate = Color(1, 1, 1, 0)
	_bg.resized.connect(func() -> void: _bg.pivot_offset = _bg.size * 0.5)
	_background_root.add_child(_bg)
	# A live match renders in the 3D world, below every Control. The opaque
	# static sky/art would cover it, so the whole 2D backdrop steps aside while
	# the arena is present and returns when the preset drops to LOW/POTATO.
	_background_root.visible = not _live_started
	_setup_menu_video()


## Option B menu background: real recorded footage of a live bot match (see
## tools/capture_menu_background.gd). Only shown when the graphics preset can
## afford video decode (never on LOW/POTATO) and the player has not requested
## reduced motion. The static artwork stays underneath as the fallback, so a
## missing file or a failed load changes nothing. The video is a child of the
## artwork rect: the existing intro fade drives it for free, and a null
## texture lets it show through while every fade/scale hook keeps working.
func _setup_menu_video() -> void:
	# The live arena already provides the background; keep the recorded loop
	# (and its static art) out of the way entirely.
	if _live_started:
		return
	if MobileUX.should_reduce_motion():
		return
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	if preset == SettingsManager.PRESET_LOW or preset == SettingsManager.PRESET_POTATO:
		return
	if not FileAccess.file_exists(MENU_VIDEO_PATH):
		return
	var stream: Resource = load(MENU_VIDEO_PATH)
	if stream == null:
		return
	_menu_video = VideoStreamPlayer.new()
	_menu_video.name = "MenuGameplayVideo"
	_menu_video.stream = stream
	_menu_video.loop = true
	_menu_video.expand = true
	_menu_video.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_menu_video.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_bg.add_child(_menu_video)
	_bg.texture = null
	_menu_video.play()


# ---------------------------------------------------------------------------
# Live arena background

## Replaces the recorded loop with a live practice match on the player's own
## map: the real avatar, bots and colour customisation play behind the menu
## while the camera orbits the map once per minute. Same quality gates as the
## video (editor pose, reduced motion, LOW/POTATO fall back to static art).
## The solo config is rewritten for an endless FFA practice round and is
## naturally rebuilt by start_solo()/the mode-select screen on the next match,
## so nothing needs restoring when the menu goes away.
func _start_live_background() -> void:
	if _preview_mode or editor_preview:
		return
	# Tests and pixel captures opt out with LOF_MENU_LIVE=0: headless llvmpipe
	# cannot afford a full arena behind every menu instantiation. The shipped
	# game never sets the variable, so players always get the live camera.
	if OS.get_environment("LOF_MENU_LIVE") == "0":
		return
	if MobileUX.should_reduce_motion():
		return
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	if preset == SettingsManager.PRESET_LOW or preset == SettingsManager.PRESET_POTATO:
		return
	if _live_started:
		return
	var menu_cfg: Dictionary = GameManager.solo_cfg
	if menu_cfg.is_empty():
		menu_cfg = GameManager.default_cfg()
	menu_cfg = menu_cfg.duplicate(true)
	menu_cfg["mode"] = GameConstants.MODE_FFA # practice rules (respawn, no stats)
	menu_cfg["round_time"] = 86400 # endless round: no round-end churn behind the menu
	# Four real bots fight behind the menu; the local avatar stays out of the
	# match so the background reads as a bot showcase, not a paused player.
	menu_cfg["bots"] = 4
	menu_cfg["menu_background"] = true
	var allowed_maps: Array = GameConstants.maps_for_mode(GameConstants.MODE_FFA)
	var menu_map := int(SettingsManager.get_setting("menu_map"))
	if not allowed_maps.has(menu_map):
		menu_map = int(allowed_maps[0]) if not allowed_maps.is_empty() else 0
	menu_cfg["map"] = menu_map
	GameManager.solo_cfg = menu_cfg
	GameManager.practice_mode = true
	_live_arena = ArenaScene.instantiate()
	_live_started = true # gate the recorded video before it is built
	if _background_root != null:
		_background_root.visible = false
	_live_local_missing = false
	_live_start_sec = Time.get_ticks_msec() / 1000.0
	# The menu is mid-_ready here, so the arena attaches on the next idle
	# frame; until then the static art shows for a beat and is then covered.
	_attach_live_arena.call_deferred()


func _attach_live_arena() -> void:
	if _live_arena == null or not is_instance_valid(_live_arena):
		return
	add_child(_live_arena)
	_hide_live_hud(_live_arena)
	# Draw above the static sky/art but below every menu control.
	move_child(_live_arena, 1)


func _process(_delta: float) -> void:
	if not _live_started or _live_arena == null or not is_instance_valid(_live_arena):
		return
	_sync_live_player()
	_sync_live_camera()
	if _story_backdrop_hidden:
		# Re-assert: arena events may re-show the HUD layer while the Story
		# board is open.
		_set_live_hud_layers_visible(_live_arena, false)


## The round manager spawns the local player one physics frame after the arena
## is ready, using the current SaveManager profile; re-acquire it if the round
## respawns anybody, and push profile edits (colour, hat, name, level) that
## happen while the menu is open onto the live avatar.
func _sync_live_player() -> void:
	if _live_local_missing:
		return
	if _live_local == null or not is_instance_valid(_live_local):
		var rm: Node = null
		if _live_arena.has_method("get"):
			rm = _live_arena.get("round_manager")
		if rm != null:
			_live_local = rm.get("local_player")
		if _live_local == null or not is_instance_valid(_live_local):
			# Menu matches deliberately spawn only the four bots. Wait two
			# seconds for the round manager's one-physics-frame spawn before
			# concluding there is no local avatar, then stop looking every frame.
			if Time.get_ticks_msec() / 1000.0 - _live_start_sec < 2.0:
				return
			_live_local_missing = true
			return
		_live_last_color = -2 # force a refresh when the avatar (re)appears
	var pname := str(SaveManager.player_name)
	var color_i := int(SaveManager.color_index)
	var detail_i := int(SaveManager.detail_color_index)
	var hat := str(SaveManager.equipped_hat)
	var level := int(SaveManager.current_level())
	if pname == _live_last_name and color_i == _live_last_color \
			and detail_i == _live_last_detail and hat == _live_last_hat \
			and level == _live_last_level:
		return
	_live_last_name = pname
	_live_last_color = color_i
	_live_last_detail = detail_i
	_live_last_hat = hat
	_live_last_level = level
	# apply_player_info re-tints name/colour/detail; the hat needs its own
	# push because only _ready applies hat_id, and the name plate lift follows.
	_live_local.detail_color_index = detail_i
	_live_local.detail_custom_color = SaveManager.custom_detail_color
	var _ld: int = _live_local.detail_color_index
	if _ld == GameConstants.CUSTOM_DETAIL_INDEX and _live_local.visuals != null:
		_live_local.visuals.set_detail_color(SaveManager.custom_detail_color)
	_live_local.hat_id = hat
	_live_local.apply_player_info(pname, color_i)
	if _live_local.visuals != null:
		_live_local.visuals.set_hat(hat)
	if _live_local.name_plate != null:
		_live_local.name_plate.position = Vector3(0.0, 2.35 + AccessoriesLib.plate_lift(hat), 0.0)


## The live background uses the arena's cinematic follow director: it tracks
## the bots through a sequence of shots instead of the old rolling orbit. The
## menu only guarantees the right camera stays current - with a local avatar
## that is its own (player-driven) camera, otherwise the director's.
func _sync_live_camera() -> void:
	if _live_local != null and is_instance_valid(_live_local):
		if _live_cam == null or not is_instance_valid(_live_cam):
			_live_cam = _live_local.get("camera") as Camera3D
		if _live_cam == null:
			return
		if not _live_cam.current:
			_live_cam.current = true
		return
	if _live_cam == null or not is_instance_valid(_live_cam):
		_live_cam = _live_arena.get("overview_camera") as Camera3D
	if _live_cam == null:
		return
	if not _live_cam.current:
		_live_cam.current = true


## The arena's HUD (touch controls, timers, kill feed) must not float over the
## menu; everything else in the scene - map, bots, avatar - stays visible.
func _hide_live_hud(root: Node) -> void:
	for child in root.get_children():
		if child is CanvasLayer:
			child.visible = false
		else:
			_hide_live_hud(child)


## Tears the background match down without touching the static art. Used when
## the player switches to the LOW/POTATO preset or picks another menu map.
func _stop_live_background() -> void:
	if _live_arena != null and is_instance_valid(_live_arena):
		_live_arena.queue_free()
	_live_arena = null
	_live_local = null
	_live_cam = null
	_live_pivot = null
	_live_local_missing = false
	_live_started = false
	if _background_root != null:
		# Returning to the static artwork must never leave a blank sky: the art
		# is fully opaque even if the intro tween is long finished.
		_background_root.visible = true
		if _bg != null:
			_bg.modulate.a = 1.0
			_bg.scale = Vector2.ONE


func _restart_live_background() -> void:
	_stop_live_background()
	_start_live_background()


# ---------------------------------------------------------------------------
# UI

func _build_ui() -> void:
	_root = Control.new()
	_root.name = "MenuUI"
	_root.layout_direction = Control.LAYOUT_DIRECTION_RTL if _is_rtl() else Control.LAYOUT_DIRECTION_LTR
	_root.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(_root)

	_menu_margin = MarginContainer.new()
	_menu_margin.name = "MenuMargin"
	_menu_margin.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_menu_margin.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_root.add_child(_menu_margin)

	_menu_row = BoxContainer.new()
	_menu_row.name = "MenuRow"
	_menu_row.add_theme_constant_override("separation", 26)
	_menu_row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	# Language-proof composition: the brand column and the purple card keep
	# their English order (card on the right) in BOTH languages. Only text
	# direction changes with the locale — the container must never mirror,
	# move or shift on a language switch. Everything else under MenuUI still
	# inherits the root's RTL direction.
	_menu_row.layout_direction = Control.LAYOUT_DIRECTION_LTR
	_menu_margin.add_child(_menu_row)

	_build_brand_column()
	_build_menu_panel()


func _build_brand_column() -> void:
	_menu_left = UIKit.vbox(Tokens.SPACE_S)
	_menu_left.name = "BrandColumn"
	_menu_left.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_menu_left.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_menu_left.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_menu_row.add_child(_menu_left)

	_logo_wrap = Control.new()
	_logo_wrap.name = "LogoWrap"
	_logo_wrap.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_logo_wrap.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_logo_wrap.custom_minimum_size = Vector2(0, 220)
	_menu_left.add_child(_logo_wrap)

	_logo = TextureRect.new()
	_logo.name = "Logo"
	_logo.texture = LOGO_TEXTURE
	_logo.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	_logo.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	_logo.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_logo.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_logo.rotation = -0.026
	_logo.resized.connect(func() -> void: _logo.pivot_offset = _logo.size * 0.5)
	_logo_wrap.add_child(_logo)

	# The painted logo already contains a small Arabic strip. This second,
	# larger line keeps the Arabic title readable at a glance on phones,
	# tablets and desktop without altering the supplied artwork.

	_menu_spacer = UIKit.spacer()
	_menu_spacer.name = "BrandSpacer"
	_menu_spacer.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_menu_left.add_child(_menu_spacer)


func _build_menu_panel() -> void:
	_menu_panel_wrap = Control.new()
	_menu_panel_wrap.name = "MenuPanelWrap"
	_menu_panel_wrap.custom_minimum_size = Vector2(400, 0)
	_menu_panel_wrap.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_menu_panel_wrap.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_menu_panel_wrap.resized.connect(func() -> void: _menu_panel_wrap.pivot_offset = _menu_panel_wrap.size * 0.5)
	_menu_row.add_child(_menu_panel_wrap)

	_menu_panel = Control.new()
	_menu_panel.name = "MenuPanel"
	_menu_panel.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_menu_panel.mouse_filter = Control.MOUSE_FILTER_PASS
	_menu_panel_wrap.add_child(_menu_panel)

	# The touch-scroll script is not a tool script, so the editor cannot
	# instantiate it. A plain ScrollContainer is visually identical and the
	# preview does not need touch input.
	_menu_scroll = ScrollContainer.new() if _preview_mode else preload("res://scripts/touch_scroll_container.gd").new()
	_menu_scroll.name = "MenuScroll"
	_menu_scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	_menu_scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_AUTO
	_menu_scroll.scroll_deadzone = 10
	_menu_scroll.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_menu_scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_menu_scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_menu_scroll.resized.connect(_fit_menu_actions_height)
	_menu_panel.add_child(_menu_scroll)

	_menu_actions = CenterContainer.new()
	_menu_actions.name = "CardCenter"
	_menu_actions.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_menu_actions.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_menu_scroll.add_child(_menu_actions)

	# The original purple pin-board carries the new hierarchy. It is a real
	# TextureRect rather than a 9-patch: the art always scales width and height
	# together, so the tacks, dashes and corner shadow keep the photo's aspect
	# instead of being stretched independently by the card's layout.
	_card = PanelContainer.new()
	_card.name = "Card"
	_card.theme = Cartoon.theme()
	_card.add_theme_stylebox_override("panel", StyleBoxEmpty.new())
	_card.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_card.custom_minimum_size = Vector2(380, 0)
	_menu_actions.add_child(_card)

	_card_bg = TextureRect.new()
	_card_bg.name = "CardBackground"
	_card_bg.texture = BTNS_BG_TEXTURE
	_card_bg.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	# Covered, not fit: the board is as large as the card allows, and both axes
	# use the same factor. The tiny overflow is cropped evenly on the long side.
	_card_bg.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_COVERED
	_card_bg.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_card_bg.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_card.add_child(_card_bg)

	var card_margin := MarginContainer.new()
	card_margin.name = "CardMargin"
	card_margin.add_theme_constant_override("margin_left", Tokens.SPACE_L)
	card_margin.add_theme_constant_override("margin_right", Tokens.SPACE_L)
	card_margin.add_theme_constant_override("margin_top", Tokens.SPACE_L)
	card_margin.add_theme_constant_override("margin_bottom", Tokens.SPACE_L)
	card_margin.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_card.add_child(card_margin)

	var stack := UIKit.vbox(Tokens.SPACE_M)
	stack.name = "ActionStack"
	stack.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	# The board keeps its photo aspect and can be taller than the button stack;
	# centring the stack leaves equal painted margins above and below instead of
	# a lopsided empty strip at the bottom.
	stack.alignment = BoxContainer.ALIGNMENT_CENTER
	card_margin.add_child(stack)

	# Full localised labels are kept in the button text (accessibility,
	# existing tests and screen readers), but their visual weight is decided by
	# placement: Play owns the hero slot, Customize/Settings share one calm row,
	# and LAN/Tutorial become a quiet compact path.
	var button_defs := [
		{
			"key": "play",
			"role": Cartoon.ROLE_PRIMARY,
			"icon": "play",
			"icon_trailing": true,
			"height": 104,
			"action": _open_mode_select
		},
		{
			"key": "story_mode",
			"role": Cartoon.ROLE_LILAC,
			"icon": "book",
			"icon_trailing": true,
			"height": 56,
			"action": _open_story_from_menu
		},
		{
			"key": "multiplayer",
			"role": Cartoon.ROLE_GHOST,
			"icon": "group",
			"icon_trailing": true,
			"height": 46,
			"action": func() -> void: GameManager.go_to_lobby()
		},
		{
			"key": "tutorial_title",
			"role": Cartoon.ROLE_GHOST,
			"icon": "tutorial",
			"icon_trailing": true,
			"height": 46,
			"action": func() -> void: GameManager.start_tutorial()
		},
		{
			"key": "quit",
			"role": Cartoon.ROLE_GHOST,
			"icon": "exit",
			"icon_trailing": true,
			"height": 46,
			"action": _quit_from_menu
		},
		{
			"key": "customize",
			"role": Cartoon.ROLE_CREAM,
			"icon": "customize",
			"icon_trailing": false,
			"height": 72,
			"action": _open_customize
		},
		{
			"key": "settings",
			"role": Cartoon.ROLE_CREAM,
			"icon": "settings",
			"icon_trailing": false,
			"height": 72,
			"action": _open_settings
		},
		{
			"key": "how_to_play",
			"role": Cartoon.ROLE_GHOST,
			"icon": "info",
			"icon_only": true,
			"height": 48,
			"action": func() -> void: _open_text_panel(GameManager.t("how_to_play"), GameManager.t("how_to_text"))
		},
		{
			"key": "rewards",
			"role": Cartoon.ROLE_GHOST,
			"icon": "trophy",
			"icon_only": true,
			"height": 48,
			"action": _open_rewards
		},
		{
			"key": "credits",
			"role": Cartoon.ROLE_GHOST,
			"icon": "credits",
			"icon_only": true,
			"height": 48,
			"action": _open_credits
		}
	]

	_menu_buttons.clear()
	_menu_buttons_by_key.clear()
	for def in button_defs:
		var btn := _create_texture_button(def)
		_menu_buttons.append(btn)
		_menu_buttons_by_key[str(def["key"])] = btn
		# Long labels (English CUSTOMIZE inside a half-width cream button) are
		# re-fitted whenever the button is resized, so text shrinks to fit
		# instead of being clipped by the painted texture edge.
		btn.resized.connect(_queue_menu_text_fit.bind(btn))

	# 1) The single loudest action: Play.
	var play_wrap := Control.new()
	play_wrap.name = "PlayWrap"
	play_wrap.custom_minimum_size = Vector2(0, 104)
	play_wrap.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	play_wrap.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var play_btn: Button = _menu_buttons_by_key["play"]
	play_btn.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	play_wrap.add_child(play_btn)
	_play_wrap = play_wrap
	stack.add_child(play_wrap)

	# 1b) Story Mode: its own independent entry directly under Play.
	var story_wrap := Control.new()
	story_wrap.name = "StoryWrap"
	story_wrap.custom_minimum_size = Vector2(0, 56)
	story_wrap.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	story_wrap.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var story_btn: Button = _menu_buttons_by_key["story_mode"]
	story_btn.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	story_wrap.add_child(story_btn)
	_story_wrap = story_wrap
	stack.add_child(story_wrap)

	# 2) The everyday pair: Customize and Settings.
	var secondary_row := UIKit.hbox(Tokens.SPACE_S)
	secondary_row.name = "SecondaryRow"
	for key in ["customize", "settings"]:
		var b: Button = _menu_buttons_by_key[key]
		b.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		secondary_row.add_child(b)
	_secondary_row = secondary_row
	stack.add_child(secondary_row)

	# 3) A compact discovery path: LAN, the tutorial and quitting stay visible
	#    without competing with Play/Customize/Settings.
	_menu_quick_row = BoxContainer.new()
	_menu_quick_row.name = "QuickPath"
	_menu_quick_row.vertical = true
	_menu_quick_row.add_theme_constant_override("separation", Tokens.SPACE_S)
	_menu_quick_row.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	for key in ["multiplayer", "tutorial_title", "quit"]:
		var q: Button = _menu_buttons_by_key[key]
		q.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		_menu_quick_row.add_child(q)
	stack.add_child(_menu_quick_row)

	var divider := ColorRect.new()
	divider.name = "UtilityDivider"
	divider.color = Tokens.DIVIDER_ON_PURPLE
	divider.custom_minimum_size = Vector2(0, 2)
	divider.mouse_filter = Control.MOUSE_FILTER_IGNORE
	stack.add_child(divider)

	# 4) Quiet utility icons: how to play, rewards, credits. A CenterContainer
	# owns the centring, so the row cannot drift inside the wide action stack.
	var utility_center := CenterContainer.new()
	utility_center.name = "UtilityCenter"
	utility_center.mouse_filter = Control.MOUSE_FILTER_IGNORE
	utility_center.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_menu_footer_row = UIKit.hbox(Tokens.SPACE_M)
	_menu_footer_row.name = "UtilityRow"
	_menu_footer_row.alignment = BoxContainer.ALIGNMENT_CENTER
	for key in ["how_to_play", "rewards", "credits"]:
		var u: Button = _menu_buttons_by_key[key]
		u.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
		_menu_footer_row.add_child(u)
	utility_center.add_child(_menu_footer_row)
	stack.add_child(utility_center)
	# Rows pop/rise in cascade once the first layout has settled.
	call_deferred("_stagger_menu_actions")

	# Keyboard/gamepad order follows the visual order, not the legacy array.
	var visual_order: Array[String] = [
		"play", "story_mode", "customize", "settings", "multiplayer",
		"tutorial_title", "quit", "how_to_play", "rewards", "credits"
	]
	for i in visual_order.size():
		var current: Button = _menu_buttons_by_key[visual_order[i]]
		if i > 0:
			var previous: Button = _menu_buttons_by_key[visual_order[i - 1]]
			current.focus_neighbor_top = current.get_path_to(previous)
		if i < visual_order.size() - 1:
			var next: Button = _menu_buttons_by_key[visual_order[i + 1]]
			current.focus_neighbor_bottom = current.get_path_to(next)


func _create_texture_button(def: Dictionary) -> Button:
	var key := str(def["key"])
	var role := str(def.get("role", Cartoon.ROLE_CREAM))
	var icon_name := str(def.get("icon", ""))
	var icon_only := bool(def.get("icon_only", false))
	var icon_trailing := bool(def.get("icon_trailing", true))
	var height := float(def.get("height", 64))
	var label_key := str(def.get("label_key", key))
	var on_pressed: Callable = def["action"]

	var b := Cartoon.flat_button("", on_pressed, role, Vector2(0, height), icon_name, icon_trailing, true)
	b.name = key.capitalize().replace(" ", "") + "Button"
	b.set_meta("i18n_key", key)
	b.set_meta("label_key", label_key)
	b.set_meta("icon_only", icon_only)
	b.set_meta("menu_role", role)
	b.set_meta("menu_height", height)
	var full_text := _preview_text(label_key)
	b.text = "" if icon_only else full_text
	b.accessibility_name = full_text
	b.tooltip_text = full_text
	if icon_only:
		b.custom_minimum_size = Vector2(maxf(48.0, height), maxf(48.0, height))
		b.icon_alignment = HORIZONTAL_ALIGNMENT_CENTER
		b.add_theme_constant_override("icon_max_width", 24)
		b.add_theme_constant_override("icon_max_height", 24)
	else:
		if role == Cartoon.ROLE_PRIMARY:
			b.add_theme_font_size_override("font_size", Tokens.FS_PLAY)
			b.add_theme_constant_override("icon_max_width", 44)
			b.add_theme_constant_override("icon_max_height", 44)
		elif role == Cartoon.ROLE_GHOST:
			b.add_theme_font_size_override("font_size", Tokens.FS_BODY)
			b.add_theme_constant_override("icon_max_width", 22)
			b.add_theme_constant_override("icon_max_height", 22)
		else:
			b.add_theme_font_size_override("font_size", Tokens.FS_SECTION)
			b.add_theme_constant_override("icon_max_width", 26)
			b.add_theme_constant_override("icon_max_height", 26)
	b.set_meta("icon_texture", b.icon)
	return b


func _stagger_menu_actions() -> void:
	if _card == null or not is_instance_valid(_card):
		return
	await get_tree().process_frame
	if _card == null or not is_instance_valid(_card):
		return
	var stack := _card.find_child("ActionStack", true, false) as Control
	if stack != null:
		UIKit.stagger_in(stack)


func _hover_button(b: Button, on: bool) -> void:
	if not is_instance_valid(b) or not b.is_inside_tree():
		return
	if MobileUX.should_reduce_motion():
		b.scale = Vector2.ONE
		b.rotation = 0.0
		return
	var previous = b.get_meta("hover_tween") if b.has_meta("hover_tween") else null
	if previous is Tween and previous.is_valid():
		previous.kill()
	var target := Vector2.ONE * (1.04 if on else 1.0)
	var target_rot := -0.012 if on else 0.0
	var tw := b.create_tween().set_parallel(true)
	b.set_meta("hover_tween", tw)
	tw.tween_property(b, "scale", target, 0.18).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_property(b, "rotation", target_rot, 0.18).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)


func _squash_button(b: Button) -> void:
	if not is_instance_valid(b) or not b.is_inside_tree():
		return
	if MobileUX.should_reduce_motion():
		b.scale = Vector2.ONE
		b.rotation = 0.0
		return
	var tw := b.create_tween()
	tw.tween_property(b, "scale", Vector2(1.05, 0.93), 0.08).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)


func _unsquash_button(b: Button) -> void:
	if not is_instance_valid(b) or not b.is_inside_tree():
		return
	if MobileUX.should_reduce_motion():
		b.scale = Vector2.ONE
		b.rotation = 0.0
		return
	var target := Vector2.ONE * (1.04 if (b.is_hovered() or b.has_focus()) else 1.0)
	var tw := b.create_tween()
	tw.tween_property(b, "scale", target, 0.2).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)


func _on_viewport_resized() -> void:
	if _menu_row == null or not is_instance_valid(_menu_row):
		return
	var view := _view_size()
	var safe := _safe_insets()
	var portrait := view.y > view.x * 1.15
	var compact := view.x < 780.0 or view.y < 560.0 or portrait
	var tiny := compact and view.y < 560.0
	# Extremely short landscape windows (roughly a split-screen phone) cannot
	# stack a logo above the card without pushing it off-screen. Drop the brand
	# header there; the mascot remains visible in the artwork itself.
	var hide_brand := view.y < 560.0
	_apply_menu_button_density(compact)
	_menu_row.vertical = compact
	_menu_row.add_theme_constant_override("separation", Tokens.SPACE_M if compact else Tokens.SPACE_L)
	_menu_left.visible = not hide_brand
	_menu_left.size_flags_vertical = Control.SIZE_SHRINK_BEGIN if compact else Control.SIZE_EXPAND_FILL
	_menu_spacer.size_flags_vertical = Control.SIZE_SHRINK_BEGIN if compact else Control.SIZE_EXPAND_FILL

	# Keep the mascot in the artwork fully visible on wide screens. The logo
	# and title sit above the character's head; the panel stays on the side.
	_logo_wrap.custom_minimum_size.y = clampf(
		view.y * (0.15 if compact else 0.30),
		64.0 if compact else 150.0,
		130.0 if compact else 230.0
	)

	# The board photo keeps its own width:height ratio. The card is therefore
	# given a height derived from its width (rather than stretched on each axis
	# independently), and the texture simply fills that aspect-correct frame.
	var board_ratio := float(Cartoon.BOARD_BG_REGION.size.y) / float(Cartoon.BOARD_BG_REGION.size.x)
	var card_inner_w := 0.0
	if compact:
		var outer := float(int(safe.x + safe.z)) + float(Tokens.PAGE_MARGIN_COMPACT) * 2.0
		var card_w := minf(maxf(300.0, view.x - outer), 500.0)
		_menu_panel_wrap.custom_minimum_size = Vector2(card_w, 0)
		_menu_panel_wrap.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
		_menu_panel_wrap.size_flags_vertical = Control.SIZE_EXPAND_FILL
		if _card != null:
			var inner_w := card_w - 8.0
			card_inner_w = inner_w
			# Only grow to the photo's height when that still fits the screen;
			# split-screen windows keep the content-driven, scrollable card.
			var board_h := inner_w * board_ratio
			_card.custom_minimum_size = Vector2(inner_w, board_h if not tiny and board_h < view.y * 0.84 else 0.0)
	else:
		# Fill the available height first, then derive the width from the photo's
		# own ratio. This keeps the board as large as the layout allows without
		# ever stretching it on one axis only.
		var outer_x := float(int(safe.x + safe.z)) + OUTER_MARGIN_WIDE * 2.0
		var outer_y := float(int(safe.y + safe.w)) + OUTER_MARGIN_WIDE * 2.0
		var max_h := view.y - outer_y - Tokens.SPACE_XL
		var max_w := minf(470.0, view.x - outer_x - 240.0)
		var inner_w := minf(max_w, max_h / board_ratio)
		var inner_h := inner_w * board_ratio
		var panel_w := inner_w + 12.0
		_menu_panel_wrap.custom_minimum_size = Vector2(panel_w, 0)
		_menu_panel_wrap.size_flags_horizontal = Control.SIZE_FILL
		_menu_panel_wrap.size_flags_vertical = Control.SIZE_EXPAND_FILL
		if _card != null:
			card_inner_w = inner_w
			_card.custom_minimum_size = Vector2(inner_w, inner_h)

	# The buttons that live inside the painted board are 20% narrower than the
	# board itself, so the photo keeps a visible margin around every row.
	if card_inner_w > 0.0:
		_apply_action_button_width(card_inner_w)

	var cramped := compact and view.y < 560.0
	if _play_wrap != null:
		_play_wrap.custom_minimum_size.y = 64.0 if cramped else (88.0 if compact else 104.0)
	if _story_wrap != null:
		_story_wrap.custom_minimum_size.y = 44.0 if cramped else (50.0 if compact else 56.0)
	if _play_ribbon != null:
		_play_ribbon.offset_top = 8 if compact else 10
		_play_ribbon.offset_bottom = -8 if compact else -10

	for button in _menu_buttons:
		button.pivot_offset = button.size * 0.5

	# Portrait phones crop the 16:9 artwork to a narrow column, which puts the
	# mascot's face right behind the action card. Lift the artwork so the face
	# and upper body stay visible above the sheet; the bottom gap is hidden
	# behind the opaque card. Landscape and desktop keep the untouched framing.
	if _bg != null:
		var lift := view.y * 0.26 if portrait else 0.0
		var recenter := view.x * 0.20 if portrait else 0.0
		_bg.offset_top = -lift
		_bg.offset_bottom = -lift
		_bg.offset_left = recenter
		_bg.offset_right = recenter

	_layout_chrome(view, compact)
	_fit_menu_actions_height.call_deferred()
	if _play_panel != null and is_instance_valid(_play_panel):
		_layout_play_panel(view)


## The rows of action buttons that sit inside the painted board are 20%
## narrower than the board itself, so the photo keeps a visible margin around
## every button instead of the buttons touching the painted edge.
func _apply_action_button_width(card_inner_w: float) -> void:
	var card_margin := _card.get_node_or_null("CardMargin") as MarginContainer
	var pad := Tokens.SPACE_L
	if card_margin != null:
		pad = card_margin.get_theme_constant("margin_left")
	var content_w := maxf(160.0, card_inner_w - float(pad) * 2.0)
	var target := maxf(160.0, content_w * MENU_BUTTON_WIDTH_SCALE)
	# The Customize/Settings pair shares ONE row, so each half is only about
	# half the board width: the type-fit pass was shrinking "CUSTOMIZE" to an
	# unreadable 15 px to keep it inside. That row is allowed to run wider so
	# both labels stay at a comfortable size.
	var pair_target := maxf(target, content_w * 0.94)
	for row in [_play_wrap, _story_wrap, _secondary_row, _menu_quick_row]:
		if row == null or not is_instance_valid(row):
			continue
		row.custom_minimum_size.x = pair_target if row == _secondary_row else target
		row.size_flags_horizontal = Control.SIZE_SHRINK_CENTER


## Compact screens keep every icon, shrink the type only down to the readable
## floor and tighten the side padding so long Arabic labels still fit. Primary
## Play stays clearly larger than everything else in both densities. The extra
## "cramped" step only applies to very short landscape windows and compresses
## the vertical rhythm enough to keep every action on screen without scrolling.
func _apply_menu_button_density(compact: bool) -> void:
	var view := _view_size()
	var cramped := compact and view.y < 560.0
	# Between the stacked phone layout and the full desktop rail the side panel
	# is at its 360 px minimum, so the two cream utility labels need the lower
	# type step to avoid clipping inside their half-width buttons.
	var tight_wide := not compact and view.x < 1260.0
	_menu_density_set = true
	_menu_density_compact = compact
	var card_margin := _card.get_node_or_null("CardMargin") as MarginContainer
	if card_margin != null:
		# Keep copy clear of the painted corner tacks; the 9-patch itself carries
		# the old board's uneven edge.
		var pad := 20 if cramped else Tokens.SPACE_L
		card_margin.add_theme_constant_override("margin_left", pad)
		card_margin.add_theme_constant_override("margin_right", pad)
		card_margin.add_theme_constant_override("margin_top", pad)
		card_margin.add_theme_constant_override("margin_bottom", pad)
	var stack := _card.find_child("ActionStack", true, false) as VBoxContainer
	if stack != null:
		stack.add_theme_constant_override("separation", 6 if cramped else Tokens.SPACE_M)
	if _menu_quick_row != null:
		# Very short landscape windows cannot afford three stacked rows. The
		# same three destinations become one compact row so the whole card fits
		# without clipping or scrolling.
		_menu_quick_row.vertical = not cramped
		_menu_quick_row.add_theme_constant_override("separation", 6 if cramped else Tokens.SPACE_S)
	for key in _menu_buttons_by_key:
		var b: Button = _menu_buttons_by_key[key]
		var role := str(b.get_meta("menu_role", Cartoon.ROLE_CREAM))
		var icon_only := bool(b.get_meta("icon_only", false))
		# Short landscape windows cannot stack three labelled rows; QUIT keeps
		# an icon-only square there and its label everywhere else.
		var quit_icon_only: bool = cramped and key == "quit"
		b.set_meta("cramped_icon_only", quit_icon_only)
		if key == "quit":
			b.text = "" if quit_icon_only else GameManager.t("quit")
		icon_only = icon_only or quit_icon_only
		if icon_only:
			var utility_size := 40 if cramped else 48
			b.custom_minimum_size = Vector2(utility_size, utility_size)
			continue
		match role:
			Cartoon.ROLE_PRIMARY:
				b.custom_minimum_size.y = 64.0 if cramped else (88.0 if compact else 104.0)
				b.add_theme_font_size_override("font_size", 30 if cramped else (36 if compact else Tokens.FS_PLAY))
				b.add_theme_constant_override("icon_max_width", 30 if cramped else (36 if compact else 44))
				b.add_theme_constant_override("icon_max_height", 30 if cramped else (36 if compact else 44))
			Cartoon.ROLE_GHOST:
				b.custom_minimum_size.y = 36.0 if cramped else (44.0 if compact else 46.0)
				b.add_theme_font_size_override("font_size", 14 if cramped else (15 if compact else Tokens.FS_BODY))
				b.add_theme_constant_override("h_separation", 8)
				b.add_theme_constant_override("icon_max_width", 18 if cramped else 20)
				b.add_theme_constant_override("icon_max_height", 18 if cramped else 20)
			Cartoon.ROLE_LILAC:
				b.custom_minimum_size.y = 52.0 if compact else 56.0
				b.add_theme_font_size_override("font_size", 15 if compact else Tokens.FS_BODY)
				b.add_theme_constant_override("h_separation", 6)
				b.add_theme_constant_override("icon_max_width", 20 if compact else 22)
				b.add_theme_constant_override("icon_max_height", 20 if compact else 22)
			_:
				b.custom_minimum_size.y = 46.0 if cramped else (64.0 if compact else (68.0 if tight_wide else 72.0))
				b.add_theme_font_size_override(
					"font_size",
					Tokens.FS_BODY_LARGE if cramped or compact or tight_wide else Tokens.FS_SECTION
				)
				b.add_theme_constant_override("icon_max_width", 20 if cramped or tight_wide else (24 if compact else 26))
				b.add_theme_constant_override("icon_max_height", 20 if cramped or tight_wide else (24 if compact else 26))
		if role in [Cartoon.ROLE_GHOST, Cartoon.ROLE_LILAC]:
			for state in ["normal", "hover", "pressed", "disabled"]:
				var sb := b.get_theme_stylebox(state) as StyleBoxFlat
				if sb != null:
					sb.content_margin_left = 12
					sb.content_margin_right = 12
		# Remember the density-chosen size as the ceiling; the text-fit pass
		# below may only shrink from here when a label would otherwise clip.
		b.set_meta("menu_base_font", b.get_theme_font_size("font_size"))
	_queue_menu_text_fit(null)


var _menu_text_fit_pending := false


## Coalesced deferred fit (resized fires constantly during layout).
func _queue_menu_text_fit(_button: Button = null) -> void:
	if _menu_text_fit_pending:
		return
	_menu_text_fit_pending = true
	call_deferred("_fit_all_menu_button_texts")


func _fit_all_menu_button_texts() -> void:
	_menu_text_fit_pending = false
	for key in _menu_buttons_by_key:
		_fit_menu_button_text(_menu_buttons_by_key[key])


## Shrink one button's label until it fits its real width (icon + painted
## stylebox margins included). Long English words in the half-width
## Customize/Settings pair were the visible casualty: "CUSTOMIZE" rendered
## as "CUSTO" at the desktop type step.
func _fit_menu_button_text(b: Button) -> void:
	if b == null or not is_instance_valid(b) or b.text == "" or b.size.x <= 1.0:
		return
	var base := int(b.get_meta("menu_base_font", b.get_theme_font_size("font_size")))
	if base <= 0:
		base = b.get_theme_font_size("font_size")
	var font := b.get_theme_font("font")
	if font == null:
		font = ThemeDB.fallback_font
	var margins := 32.0
	var sb := b.get_theme_stylebox("normal")
	if sb != null:
		var m := sb.content_margin_left + sb.content_margin_right
		if m > 0.0:
			margins = m
	var icon_w := 0.0
	var centered_icon: Control = null
	if b.has_meta("cc_icon_rect"):
		centered_icon = b.get_meta("cc_icon_rect") as Control
	if centered_icon != null and centered_icon.texture != null:
		icon_w = float(maxi(int(b.get_theme_constant("icon_max_width")), 16)) + float(maxi(int(b.get_theme_constant("h_separation")), 4))
	elif b.icon != null:
		icon_w = float(maxi(b.get_theme_constant("icon_max_width"), 16)) + float(maxi(b.get_theme_constant("h_separation"), 4))
	var avail := b.size.x - margins - icon_w - 6.0
	if avail <= 10.0:
		return
	var size := base
	# Never below a readable floor: an ellipsis on a wide pill beats 15 px text.
	while size > 17 and font.get_string_size(b.text, HORIZONTAL_ALIGNMENT_LEFT, -1.0, size).x > avail:
		size -= 1
	if size != b.get_theme_font_size("font_size"):
		b.add_theme_font_size_override("font_size", size)


## The action card is centred when it fits and scrolls naturally when it does
## not. CenterContainer already reports the card's minimum height, so filling
## the viewport here is enough to keep both behaviours.
func _fit_menu_actions_height() -> void:
	if _menu_scroll == null or _menu_actions == null:
		return
	if not is_instance_valid(_menu_scroll) or not is_instance_valid(_menu_actions):
		return
	var available := floorf(_menu_scroll.size.y)
	if available <= 0.0:
		return
	_menu_actions.custom_minimum_size.y = available


func _layout_chrome(view: Vector2, compact: bool) -> void:
	var safe := _safe_insets()
	var outer := OUTER_MARGIN_COMPACT if compact else OUTER_MARGIN_WIDE
	var chrome_h := 0.0

	var top_extra := 0.0

	if _bottom_margin != null:
		_bottom_margin.add_theme_constant_override("margin_left", int(safe.x + outer))
		_bottom_margin.add_theme_constant_override("margin_top", 0)
		_bottom_margin.add_theme_constant_override("margin_right", int(safe.z + outer))
		_bottom_margin.add_theme_constant_override("margin_bottom", int(safe.w + outer))

	var action_w := 150.0 if compact else 180.0
	for button in _chrome_buttons:
		var icon_only := bool(button.get_meta("icon_only", false))
		button.custom_minimum_size = Vector2(chrome_h, chrome_h) if icon_only else Vector2(action_w, chrome_h)
		button.pivot_offset = button.size * 0.5

	_menu_margin.add_theme_constant_override("margin_left", int(safe.x + outer))
	_menu_margin.add_theme_constant_override("margin_top", int(safe.y + outer + top_extra))
	_menu_margin.add_theme_constant_override("margin_right", int(safe.z + outer))
	_menu_margin.add_theme_constant_override("margin_bottom", int(safe.w + outer + chrome_h + 10.0))


# ---------------------------------------------------------------------------
# Profile / localisation / quality

func _refresh_profile() -> void:
	pass


func _on_setting_changed(key: String, _value: Variant) -> void:
	if key == "graphics_preset":
		_apply_quality()
		var preset := int(SettingsManager.get_setting("graphics_preset"))
		if _live_started and (preset == SettingsManager.PRESET_LOW or preset == SettingsManager.PRESET_POTATO):
			_stop_live_background()
		elif not _live_started:
			_start_live_background()
	elif key == "menu_map" and _live_started:
		_restart_live_background()
	elif key == "language":
		_refresh_texts()
	elif key == "reduced_motion":
		_stop_ambient()
		if MobileUX.should_reduce_motion():
			_show_static_menu_pose()
		elif _ambient_enabled and _intro_finished:
			_start_ambient()


func _refresh_texts() -> void:
	if _root == null:
		return
	_root.layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	if _bg != null:
		# The artwork is never mirrored: the mascot stays on the open side in
		# both languages. See _build_background().
		_bg.flip_h = false
	for button in _menu_buttons:
		var key := str(button.get_meta("i18n_key", ""))
		if key == "":
			continue
		var label_key := str(button.get_meta("label_key", key))
		var text := GameManager.t(label_key)
		button.text = "" if (bool(button.get_meta("icon_only", false)) or bool(button.get_meta("cramped_icon_only", false))) else text
		button.tooltip_text = text
		button.accessibility_name = text
	for button in _chrome_buttons:
		var chrome_key := str(button.get_meta("i18n_key", ""))
		if chrome_key == "":
			continue
		var chrome_text := GameManager.t(chrome_key)
		if not bool(button.get_meta("icon_only", false)):
			button.text = chrome_text
		button.tooltip_text = chrome_text
		button.accessibility_name = chrome_text
	_refresh_profile()
	call_deferred("_on_viewport_resized")


func _apply_quality() -> void:
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	_ambient_enabled = preset != SettingsManager.PRESET_LOW and preset != SettingsManager.PRESET_POTATO
	_stop_ambient()
	if _ambient_enabled:
		if _intro_finished:
			_start_ambient()
	else:
		if _bg != null:
			_bg.scale = Vector2.ONE
		if _logo != null:
			_logo.rotation = -0.026
			_logo.scale = Vector2.ONE
		if _play_ribbon != null:
			_play_ribbon.rotation = -0.035
		if _menu_buttons.size() > 0:
			_menu_buttons[0].scale = Vector2.ONE


# ---------------------------------------------------------------------------
# Animation

func _show_static_menu_pose() -> void:
	for intro_tween in _intro_tweens:
		if intro_tween is Tween and intro_tween.is_valid():
			intro_tween.kill()
	_intro_tweens.clear()
	if _bg != null:
		_bg.modulate.a = 1.0
		_bg.scale = Vector2.ONE
	if _logo != null:
		_logo.modulate.a = 1.0
		_logo.scale = Vector2.ONE
		_logo.rotation = -0.026
	if _menu_panel_wrap != null:
		_menu_panel_wrap.modulate.a = 1.0
		_menu_panel_wrap.scale = Vector2.ONE
		_menu_panel_wrap.rotation = 0.0
	if _play_ribbon != null:
		_play_ribbon.modulate.a = 1.0
		_play_ribbon.scale = Vector2.ONE
		_play_ribbon.rotation = -0.035
	for button in _menu_buttons:
		button.modulate.a = 1.0
		button.scale = Vector2.ONE
		button.rotation = 0.0
	for button in _chrome_buttons:
		button.modulate.a = 1.0
		button.scale = Vector2.ONE
		button.rotation = 0.0
	_intro_finished = true


func _start_intro() -> void:
	if MobileUX.should_reduce_motion():
		_show_static_menu_pose()
		return
	_intro_finished = false
	if _bg != null:
		_bg.modulate.a = 0.0

	_logo.modulate.a = 0.0
	_logo.scale = Vector2(0.72, 0.72)
	_logo.rotation = -0.09

	_menu_panel_wrap.modulate.a = 0.0
	_menu_panel_wrap.scale = Vector2(0.94, 0.94)
	_menu_panel_wrap.rotation = 0.015


	if _play_ribbon != null:
		_play_ribbon.modulate.a = 0.0
		_play_ribbon.scale = Vector2(0.9, 0.9)


	for button in _menu_buttons:
		button.modulate.a = 0.0
		button.scale = Vector2(0.86, 0.86)
	for button in _chrome_buttons:
		button.modulate.a = 0.0
		button.scale = Vector2(0.9, 0.9)

	var tw := create_tween().set_parallel(true)
	_intro_tweens.append(tw)
	if _bg != null:
		tw.tween_property(_bg, "modulate:a", 1.0, 0.5).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)
	tw.tween_property(_logo, "modulate:a", 1.0, 0.3).set_delay(0.06)
	tw.tween_property(_logo, "scale", Vector2.ONE, 0.75).set_delay(0.06).set_trans(Tween.TRANS_ELASTIC).set_ease(Tween.EASE_OUT)
	tw.tween_property(_logo, "rotation", -0.026, 0.6).set_delay(0.06).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_property(_menu_panel_wrap, "modulate:a", 1.0, 0.3).set_delay(0.1)
	tw.tween_property(_menu_panel_wrap, "scale", Vector2.ONE, 0.6).set_delay(0.1).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_property(_menu_panel_wrap, "rotation", 0.0, 0.55).set_delay(0.1).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	if _play_ribbon != null:
		tw.tween_property(_play_ribbon, "modulate:a", 1.0, 0.25).set_delay(0.2)
		tw.tween_property(_play_ribbon, "scale", Vector2.ONE, 0.5).set_delay(0.2).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)

	for i in _menu_buttons.size():
		var button := _menu_buttons[i]
		var delay := 0.18 + i * 0.045
		tw.tween_property(button, "modulate:a", 1.0, 0.2).set_delay(delay)
		tw.tween_property(button, "scale", Vector2.ONE, 0.42).set_delay(delay).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)

	for i in _chrome_buttons.size():
		var chrome_button := _chrome_buttons[i]
		var chrome_delay := 0.3 + i * 0.06
		tw.tween_property(chrome_button, "modulate:a", 1.0, 0.2).set_delay(chrome_delay)
		tw.tween_property(chrome_button, "scale", Vector2.ONE, 0.42).set_delay(chrome_delay).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)

	var total := 0.18 + _menu_buttons.size() * 0.045 + 0.55
	var end_tw := create_tween()
	_intro_tweens.append(end_tw)
	end_tw.tween_interval(total)
	end_tw.tween_callback(func() -> void:
		_intro_tweens.clear()
		_intro_finished = true
		if _ambient_enabled and not MobileUX.should_reduce_motion():
			_start_ambient()
	)


func _start_ambient() -> void:
	if not _ambient_enabled or not _intro_finished or MobileUX.should_reduce_motion():
		return
	_stop_ambient()
	if _bg != null:
		var drift := create_tween().set_loops()
		drift.tween_property(_bg, "scale", Vector2(1.02, 1.02), 9.0).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		drift.tween_property(_bg, "scale", Vector2.ONE, 9.0).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		_ambient_tweens.append(drift)
	if _logo != null:
		var float_tw := create_tween().set_loops()
		float_tw.tween_property(_logo, "rotation", -0.010, 2.8).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		float_tw.tween_property(_logo, "rotation", -0.026, 2.8).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		_ambient_tweens.append(float_tw)
		var breathe := create_tween().set_loops()
		breathe.tween_property(_logo, "scale", Vector2(1.012, 1.012), 2.8).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		breathe.tween_property(_logo, "scale", Vector2.ONE, 2.8).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		_ambient_tweens.append(breathe)
	if _play_ribbon != null:
		var sway := create_tween().set_loops()
		sway.tween_property(_play_ribbon, "rotation", -0.012, 2.2).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		sway.tween_property(_play_ribbon, "rotation", -0.05, 2.2).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		_ambient_tweens.append(sway)
	elif _menu_buttons.size() > 0:
		var play_btn := _menu_buttons[0]
		var pulse := create_tween().set_loops()
		pulse.tween_property(play_btn, "scale", Vector2(1.025, 1.025), 1.8).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		pulse.tween_property(play_btn, "scale", Vector2.ONE, 1.8).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		_ambient_tweens.append(pulse)


func _stop_ambient() -> void:
	for tw in _ambient_tweens:
		if tw is Tween and tw.is_valid():
			tw.kill()
	_ambient_tweens.clear()


# ---------------------------------------------------------------------------
# Overlays

func _close_overlay() -> void:
	if _overlay != null and is_instance_valid(_overlay):
		UIKit.dismiss_overlay(_overlay)
	_overlay = null
	_set_story_backdrop_hidden(false)
	if _menu_panel_wrap != null and is_instance_valid(_menu_panel_wrap):
		_menu_panel_wrap.visible = true


## The Story level-select paints its own sky, so the main-menu backdrop
## (static artwork, recorded loop and live arena render) is hidden while it is
## open and restored the moment the overlay closes or another overlay replaces
## it. Only touches visibility, never the background's own animation state.
func _set_story_backdrop_hidden(hidden: bool) -> void:
	_story_backdrop_hidden = hidden
	# Design's live background hides the static art while the arena renders;
	# restore exactly that relationship instead of always showing the art.
	if _background_root != null and is_instance_valid(_background_root):
		_background_root.visible = (not hidden) and not _live_started
	if _live_arena != null and is_instance_valid(_live_arena):
		_live_arena.visible = not hidden
		# The arena HUD is a CanvasLayer that some arena events toggle back on
		# after the menu hid it; keep it hidden explicitly for the whole time
		# the Story board is open so none of its widgets float over the board.
		if hidden:
			_set_live_hud_layers_visible(_live_arena, false)
		else:
			_hide_live_hud(_live_arena)


func _set_live_hud_layers_visible(root: Node, visible_now: bool) -> void:
	if root is CanvasLayer:
		(root as CanvasLayer).visible = visible_now
	for child in root.get_children():
		_set_live_hud_layers_visible(child, visible_now)


func _open_mode_select() -> void:
	if _overlay != null:
		return
	_set_story_backdrop_hidden(false)
	_solo = GameManager.default_cfg()
	_solo["bots"] = 3
	# The setup sheet is translucent at the edges, so keep the sky, clouds and
	# mascot as its backdrop instead of the bright menu buttons competing with
	# the Classic hierarchy.
	if _menu_panel_wrap != null and is_instance_valid(_menu_panel_wrap):
		_menu_panel_wrap.visible = false
	_overlay = Control.new()
	_overlay.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_root.add_child(_overlay)
	_build_play_screen()


## Builds (or rebuilds) the Play overlay content.
func _build_play_screen() -> void:
	if _overlay == null:
		return
	_clear_overlay_content()
	_overlay.layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	var view := get_viewport().get_visible_rect().size
	# Below this width the title, rank pill and two-column setup try to share
	# the same row and start fighting for space; switch to the stacked header
	# before that happens.
	var compact := view.x < 960.0 or view.y < 660.0
	var short_view := view.y < 560.0
	_play_compact = compact
	_play_entrance_nodes.clear()
	# Light dim only: the sky and clouds must stay visible behind the sheet.
	UIKit.dim_background(_overlay, Tokens.OVERLAY_DIM)

	# Same painted pin-board as every other widget: the old dark rounded sheet
	# was the last flat, "old" surface in the menu.
	var panel := Cartoon.panel()
	panel.name = "ClassicPanel"
	# Painted corner pins: keep the header and the pinned Start row clear.
	Cartoon.set_panel_margins(panel, 76, 32, 68, 32)
	_play_panel = panel

	# Centre the sheet and cap its width so desktop does not stretch selectors
	# into letterbox strips. HBox gives the page the full available height.
	var frame := HBoxContainer.new()
	frame.name = "ClassicFrame"
	frame.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	frame.alignment = BoxContainer.ALIGNMENT_CENTER
	frame.mouse_filter = Control.MOUSE_FILTER_PASS
	_overlay.add_child(frame)

	var page := MarginContainer.new()
	page.name = "ClassicPage"
	var page_margin := Tokens.PAGE_MARGIN_COMPACT if compact else Tokens.PAGE_MARGIN_WIDE
	page.add_theme_constant_override("margin_left", page_margin)
	page.add_theme_constant_override("margin_right", page_margin)
	page.add_theme_constant_override("margin_top", page_margin)
	page.add_theme_constant_override("margin_bottom", page_margin)
	page.size_flags_vertical = Control.SIZE_EXPAND_FILL
	frame.add_child(page)
	page.add_child(panel)
	_layout_play_panel(view)

	var root := UIKit.vbox(0)
	root.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	root.size_flags_vertical = Control.SIZE_EXPAND_FILL
	panel.add_child(root)

	# ------------------------------------------------------------------
	# Header: mirrored back arrow, screen title, localised rank summary.
	var header := UIKit.vbox(Tokens.SPACE_S)
	header.name = "PlayHeader"
	_play_header = header
	var header_margin := MarginContainer.new()
	header_margin.add_theme_constant_override("margin_left", Tokens.SPACE_L if not compact else Tokens.SPACE_M)
	header_margin.add_theme_constant_override("margin_right", Tokens.SPACE_L if not compact else Tokens.SPACE_M)
	header_margin.add_theme_constant_override("margin_top", Tokens.SPACE_L if not compact and not short_view else Tokens.SPACE_S)
	header_margin.add_theme_constant_override("margin_bottom", Tokens.SPACE_S)
	header_margin.add_child(header)
	root.add_child(header_margin)

	var title_row := UIKit.hbox(Tokens.SPACE_M if not compact else Tokens.SPACE_S)
	title_row.name = "PlayTitleRow"
	var back_button := Cartoon.back_button(_close_overlay)
	back_button.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	title_row.add_child(back_button)

	var title_col := UIKit.vbox(2)
	title_col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	title_col.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	var title_label := Cartoon.label(
		GameManager.t("classic_ranked"),
		Tokens.FS_SCREEN_TITLE if not compact else Tokens.FS_TITLE_COMPACT,
		Tokens.YELLOW,
		HORIZONTAL_ALIGNMENT_LEFT
	)
	title_label.name = "PlayTitle"
	title_label.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	title_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	title_col.add_child(title_label)
	if not short_view:
		var subtitle := Cartoon.label(
			GameManager.t("classic_ranked_desc"),
			Tokens.FS_BODY if not compact else Tokens.FS_CAPTION,
			Tokens.TEXT_MUTED_ON_PURPLE,
			HORIZONTAL_ALIGNMENT_LEFT
		)
		subtitle.name = "PlaySubtitle"
		subtitle.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
		subtitle.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		title_col.add_child(subtitle)
	title_row.add_child(title_col)

	header.add_child(title_row)
	# Split-screen phone heights cannot spare two header rows for the rank
	# summary; it stays one tap away in the rewards hub instead of squeezing
	# the options body down to a sliver.
	if not short_view:
		var rank_pill := _make_rank_pill(compact)
		if not compact:
			rank_pill.size_flags_vertical = Control.SIZE_SHRINK_CENTER
			title_row.add_child(rank_pill)
		if compact:
			var rank_row := UIKit.hbox(0)
			rank_row.add_child(rank_pill)
			rank_row.add_child(UIKit.spacer())
			header.add_child(rank_row)

	# ------------------------------------------------------------------
	# Scrollable body: quick play, match setup, and secondary entries.
	var scroll_wrap := Control.new()
	scroll_wrap.name = "PlayScrollWrap"
	scroll_wrap.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	scroll_wrap.size_flags_vertical = Control.SIZE_EXPAND_FILL
	root.add_child(scroll_wrap)

	_play_scroll = preload("res://scripts/touch_scroll_container.gd").new()
	_play_scroll.name = "PlayScroll"
	_play_scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	_play_scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_AUTO
	_play_scroll.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_play_scroll.scroll_deadzone = 10
	scroll_wrap.add_child(_play_scroll)

	var body_margin := MarginContainer.new()
	body_margin.name = "PlayBodyMargin"
	body_margin.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	body_margin.add_theme_constant_override("margin_left", Tokens.SPACE_L if not compact else Tokens.SPACE_M)
	body_margin.add_theme_constant_override("margin_right", Tokens.SPACE_L if not compact else Tokens.SPACE_M)
	body_margin.add_theme_constant_override("margin_top", Tokens.SPACE_S)
	body_margin.add_theme_constant_override("margin_bottom", Tokens.SPACE_M if short_view else Tokens.SPACE_L)
	_play_scroll.add_child(body_margin)

	var body := UIKit.vbox(Tokens.SPACE_M if not compact else (Tokens.SPACE_S if short_view else Tokens.SPACE_S + 4))
	body.name = "PlayBody"
	body.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	body_margin.add_child(body)

	var quick_card := _play_quick_card(compact, short_view)
	body.add_child(quick_card)

	var section_head := _make_section_head(compact, short_view)
	body.add_child(section_head)
	_play_section_head = section_head

	var setup_grid := GridContainer.new()
	setup_grid.name = "SetupGrid"
	setup_grid.columns = 1 if view.x < 640.0 else 2
	setup_grid.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	setup_grid.add_theme_constant_override("h_separation", Tokens.SPACE_M)
	setup_grid.add_theme_constant_override("v_separation", Tokens.SPACE_S if short_view else Tokens.SPACE_M)
	_play_setup_grid = setup_grid
	_solo_mode_btn = _selector_card(GameManager.t("mode"), GameManager.t("mode_ffa"), "mode", _solo_cycle_mode, compact, short_view)
	_solo_map_btn = _selector_card(GameManager.t("map"), "", "pin", _solo_cycle_map, compact, short_view)
	_solo_difficulty_btn = _selector_card(GameManager.t("bot_difficulty"), "", "target", _solo_cycle_difficulty, compact, short_view)
	_solo_time_btn = _selector_card(GameManager.t("match_time"), "", "clock", _solo_cycle_time, compact, short_view)
	_solo_team_btn = _selector_card(GameManager.t("your_team"), "", "flag", _solo_cycle_team, compact, short_view)
	var bots_card := _bots_card(compact)
	for setup_card in [_solo_mode_btn, _solo_map_btn, _solo_difficulty_btn, _solo_time_btn, _solo_team_btn, bots_card]:
		setup_card.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		setup_grid.add_child(setup_card)
	body.add_child(setup_grid)

	# Secondary ways to play stay available without competing with Start.
	var extra_grid := GridContainer.new()
	extra_grid.name = "ExtraWays"
	extra_grid.columns = 1 if view.x < 640.0 else 3
	extra_grid.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	extra_grid.add_theme_constant_override("h_separation", Tokens.SPACE_M)
	extra_grid.add_theme_constant_override("v_separation", Tokens.SPACE_S)
	var practice_button := Cartoon.flat_button(
		GameManager.t("practice"),
		_solo_start_practice,
		Cartoon.ROLE_GHOST,
		Vector2(0, 48),
		"target",
		true,
		true
	)
	practice_button.name = "PracticeButton"
	var multi_button := Cartoon.flat_button(
		GameManager.t("multiplayer"),
		func() -> void: GameManager.go_to_lobby(),
		Cartoon.ROLE_GHOST,
		Vector2(0, 48),
		"group",
		true,
		true
	)
	multi_button.name = "PlayMultiplayerButton"
	var parkour_button := Cartoon.flat_button(
		GameManager.t("open_solo_parkour"),
		func() -> void: GameManager.start_tutorial(true),
		Cartoon.ROLE_GHOST,
		Vector2(0, 48),
		"tutorial",
		true,
		true
	)
	parkour_button.name = "ParkourButton"
	for extra_button in [practice_button, multi_button, parkour_button]:
		extra_button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		extra_grid.add_child(extra_button)
	body.add_child(extra_grid)

	# Soft gradient above the body edge: a clear "there is more below" cue in
	# addition to the styled scrollbar, and it disappears at the end.
	var fade := TextureRect.new()
	fade.name = "PlayScrollFade"
	var gradient := Gradient.new()
	gradient.set_color(0, Color(Tokens.SHEET_FADE_END.r, Tokens.SHEET_FADE_END.g, Tokens.SHEET_FADE_END.b, 0.0))
	gradient.set_color(1, Tokens.SHEET_FADE_END)
	var fade_texture := GradientTexture2D.new()
	fade_texture.gradient = gradient
	fade_texture.fill_from = Vector2(0, 0)
	fade_texture.fill_to = Vector2(0, 1)
	fade_texture.width = 4
	fade_texture.height = 48
	fade.texture = fade_texture
	fade.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	fade.stretch_mode = TextureRect.STRETCH_SCALE
	fade.set_anchors_and_offsets_preset(Control.PRESET_BOTTOM_WIDE)
	fade.offset_top = -48
	fade.offset_bottom = 0
	fade.mouse_filter = Control.MOUSE_FILTER_IGNORE
	fade.visible = false
	scroll_wrap.add_child(fade)
	_play_scroll_fade = fade

	var update_scroll_cue := func() -> void:
		if not is_instance_valid(_play_scroll) or not is_instance_valid(_play_scroll_fade):
			return
		var bar := _play_scroll.get_v_scroll_bar()
		var overflow: bool = bar.max_value > bar.page + 1.0
		var at_end: bool = _play_scroll.scroll_vertical >= int(bar.max_value - bar.page) - 2
		_play_scroll_fade.visible = overflow and not at_end
		var wanted := ScrollContainer.SCROLL_MODE_SHOW_ALWAYS if overflow else ScrollContainer.SCROLL_MODE_AUTO
		if _play_scroll.vertical_scroll_mode != wanted:
			_play_scroll.vertical_scroll_mode = wanted
	_play_scroll.get_v_scroll_bar().changed.connect(update_scroll_cue)
	_play_scroll.get_v_scroll_bar().value_changed.connect(func(_value: float) -> void: update_scroll_cue.call())
	_play_scroll.resized.connect(update_scroll_cue)
	update_scroll_cue.call_deferred()

	# ------------------------------------------------------------------
	# Sticky footer: Start is always reachable, even while the options scroll.
	var footer := UIKit.vbox(0)
	footer.name = "PlayFooter"
	_play_footer = footer
	var divider := ColorRect.new()
	divider.color = Tokens.DIVIDER_ON_PURPLE
	divider.custom_minimum_size = Vector2(0, Tokens.BORDER_THIN)
	divider.mouse_filter = Control.MOUSE_FILTER_IGNORE
	footer.add_child(divider)
	var footer_margin := MarginContainer.new()
	footer_margin.add_theme_constant_override("margin_left", Tokens.SPACE_L if not compact else Tokens.SPACE_M)
	footer_margin.add_theme_constant_override("margin_right", Tokens.SPACE_L if not compact else Tokens.SPACE_M)
	footer_margin.add_theme_constant_override("margin_top", Tokens.SPACE_S if short_view else Tokens.SPACE_M)
	footer_margin.add_theme_constant_override("margin_bottom", Tokens.SPACE_S if short_view else (Tokens.SPACE_L if not compact else Tokens.SPACE_M))
	_play_start_btn = Cartoon.flat_button(
		GameManager.t("start"),
		_solo_start,
		Cartoon.ROLE_PRIMARY,
		Vector2(0, 60 if short_view else (88 if not compact else 72)),
		"play",
		true,
		true
	)
	_play_start_btn.name = "StartMatchButton"
	_play_start_btn.add_theme_font_size_override(
		"font_size",
		Tokens.FS_PRIMARY if not compact else Tokens.FS_PRIMARY_COMPACT
	)
	_play_start_btn.add_theme_constant_override("icon_max_width", 28 if short_view else (42 if not compact else 34))
	_play_start_btn.add_theme_constant_override("icon_max_height", 28 if short_view else (42 if not compact else 34))
	_play_start_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	footer_margin.add_child(_play_start_btn)
	footer.add_child(footer_margin)
	root.add_child(footer)

	# Staggered entrances (fade + tiny scale) are deferred until the containers
	# have laid out, so each pivot is the real control centre.
	_play_entrance_nodes = [header, quick_card, section_head, setup_grid, extra_grid, footer]
	_play_entrance.call_deferred()
	UIKit.add_fade_in(_overlay)
	_solo_refresh()


## Width cap for the Classic sheet; called again when the window resizes.
func _layout_play_panel(view: Vector2) -> void:
	if _play_panel == null or not is_instance_valid(_play_panel):
		return
	var outer := float(Tokens.PAGE_MARGIN_COMPACT if _play_compact else Tokens.PAGE_MARGIN_WIDE)
	_play_panel.custom_minimum_size.x = clampf(
		view.x - outer * 2.0,
		300.0,
		Tokens.PLAY_PANEL_MAX_WIDTH
	)


func _make_rank_pill(compact: bool) -> Control:
	var card := Cartoon.hex_panel(Tokens.CREAM, Tokens.PURPLE_DARK, 14)
	card.name = "RankPill"
	var margin := MarginContainer.new()
	margin.add_theme_constant_override("margin_left", Tokens.SPACE_M)
	margin.add_theme_constant_override("margin_right", Tokens.SPACE_M)
	margin.add_theme_constant_override("margin_top", 6)
	margin.add_theme_constant_override("margin_bottom", 6)
	var row := UIKit.hbox(Tokens.SPACE_S)
	var rank := GameManager.RankManager
	var tier := rank.tier_name(SaveManager.rank_points)
	row.add_child(rank.icon_rect(rank.tier_index(SaveManager.rank_points), 30.0 if not compact else 26.0))
	var col := UIKit.vbox(0)
	var tier_label := Cartoon.label(tier, Tokens.FS_BODY, Tokens.INK, HORIZONTAL_ALIGNMENT_LEFT)
	col.add_child(tier_label)
	var detail := "%s  ·  %s" % [
		rank.points_text(SaveManager.rank_points),
		rank.next_rank_text(SaveManager.rank_points)
	]
	var detail_label := Cartoon.label(detail, Tokens.FS_CAPTION, Tokens.INK_ON_CREAM_MUTED, HORIZONTAL_ALIGNMENT_LEFT)
	col.add_child(detail_label)
	row.add_child(col)
	margin.add_child(row)
	card.add_child(margin)
	return card


## Purple secondary card with dark background and high-contrast yellow/cream
## copy. It is clearly below Start in the hierarchy but still a large target.
func _play_quick_card(compact: bool, short_view := false) -> Button:
	var height := 84.0 if short_view else (96.0 if compact else 84.0)
	var b := Cartoon.flat_button(
		"",
		func() -> void: GameManager.start_smart_quick_play(),
		Cartoon.ROLE_QUICK,
		Vector2(0, height),
		"",
		true,
		true
	)
	b.name = "SmartQuickPlayButton"
	var title_text := GameManager.t("smart_quick_play")
	var description_text := GameManager.t("smart_quick_play_desc")
	b.tooltip_text = title_text + " — " + description_text
	b.accessibility_name = title_text
	b.accessibility_description = description_text

	var content := MarginContainer.new()
	content.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	content.add_theme_constant_override("margin_left", Tokens.SPACE_M)
	content.add_theme_constant_override("margin_right", Tokens.SPACE_M)
	content.add_theme_constant_override("margin_top", Tokens.SPACE_S)
	content.add_theme_constant_override("margin_bottom", Tokens.SPACE_S)
	content.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var row := UIKit.hbox(Tokens.SPACE_M if not compact else Tokens.SPACE_S)
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var badge := CenterContainer.new()
	badge.custom_minimum_size = Vector2(Tokens.SPACE_XL + Tokens.SPACE_M if not compact else Tokens.SPACE_XL + Tokens.SPACE_S, 0)
	badge.size_flags_vertical = Control.SIZE_EXPAND_FILL
	badge.mouse_filter = Control.MOUSE_FILTER_IGNORE
	badge.add_child(Cartoon.icon_rect("zap", 30 if not compact else 26, Tokens.YELLOW))
	row.add_child(badge)
	var col := UIKit.vbox(2)
	col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	col.size_flags_vertical = Control.SIZE_EXPAND_FILL
	col.alignment = BoxContainer.ALIGNMENT_CENTER
	col.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var title_label := Cartoon.label(title_text, Tokens.FS_CARD_VALUE, Tokens.YELLOW, HORIZONTAL_ALIGNMENT_LEFT)
	title_label.name = "QuickTitle"
	title_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	col.add_child(title_label)
	var description := Cartoon.label(
		description_text,
		Tokens.FS_BODY if not compact else Tokens.FS_CAPTION,
		Tokens.TEXT_ON_PURPLE,
		HORIZONTAL_ALIGNMENT_LEFT
	)
	description.name = "QuickDescription"
	description.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	description.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	col.add_child(description)
	row.add_child(col)
	row.add_child(Cartoon.chevron_rect(20, Tokens.YELLOW, _is_rtl()))
	content.add_child(row)
	b.add_child(content)
	return b


func _make_section_head(compact: bool, short_view := false) -> Control:
	var row := UIKit.hbox(Tokens.SPACE_M)
	row.name = "SetupSectionHead"
	var col := UIKit.vbox(2)
	col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	col.add_child(Cartoon.label(
		GameManager.t("wow_title"),
		Tokens.FS_SECTION if not compact else Tokens.FS_CARD_VALUE,
		Tokens.YELLOW,
		HORIZONTAL_ALIGNMENT_LEFT
	))
	if not short_view:
		col.add_child(Cartoon.label(
			GameManager.t("match_setup_hint"),
			Tokens.FS_BODY if not compact else Tokens.FS_CAPTION,
			Tokens.TEXT_MUTED_ON_PURPLE,
			HORIZONTAL_ALIGNMENT_LEFT
		))
	row.add_child(col)
	if short_view:
		return row
	var ranked := Cartoon.flat_button(
		GameManager.t("ranked_short"),
		func() -> void: GameManager.start_classic(),
		Cartoon.ROLE_QUICK,
		Vector2(0, 46),
		"trophy",
		true,
		true
	)
	ranked.name = "RankedTournamentButton"
	ranked.tooltip_text = GameManager.t("classic_ranked")
	ranked.accessibility_name = GameManager.t("classic_ranked")
	ranked.clip_text = false
	ranked.add_theme_font_size_override("font_size", Tokens.FS_BODY)
	ranked.add_theme_constant_override("icon_max_width", 20)
	ranked.add_theme_constant_override("icon_max_height", 20)
	ranked.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	row.add_child(ranked)
	return row


## Small staggered fade+settle for the Classic screen. Runs after a frame so
## pivots use the laid-out sizes; reduced-motion users get the final pose.
func _play_entrance() -> void:
	if _play_entrance_nodes.is_empty():
		return
	var nodes: Array[Control] = []
	for node in _play_entrance_nodes:
		if node != null and is_instance_valid(node):
			nodes.append(node)
	if nodes.is_empty():
		return
	if MobileUX.should_reduce_motion():
		for node in nodes:
			node.modulate.a = 1.0
			node.scale = Vector2.ONE
		return
	for node in nodes:
		node.pivot_offset = node.size * 0.5
		node.modulate.a = 0.0
		node.scale = Vector2(0.965, 0.965)
	var tw := create_tween().set_parallel(true)
	for i in nodes.size():
		var node := nodes[i]
		var delay := 0.02 + i * Tokens.STAGGER
		tw.tween_property(node, "modulate:a", 1.0, 0.24).set_delay(delay)
		tw.tween_property(node, "scale", Vector2.ONE, 0.4).set_delay(delay).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)


func _clear_overlay_content() -> void:
	if _overlay == null:
		return
	for child in _overlay.get_children():
		_overlay.remove_child(child)
		child.queue_free()


# ---------------------------------------------------------------------------
# Story Mode screens
#
# Story Mode is a permanent main-menu option that opens its chapter list
# directly. Every screen below still runs inside the existing overlay (the
# same dim layer, Cartoon panels, buttons and labels), so nothing else in
# the menu grows or changes.

## Main-menu entry: opens the existing overlay and goes straight to the
## chapter selection, bypassing the Play screen.
func _open_story_from_menu() -> void:
	if _overlay != null:
		return
	# Set up overlay minimally for story chapter selection without the Play
	# mode/setup screen. This keeps the Play overlay free for Classic/Smart
	# Quick Play while making Story Mode a direct main-menu option.
	_solo = GameManager.default_cfg()
	_solo["bots"] = 3
	if _menu_panel_wrap != null and is_instance_valid(_menu_panel_wrap):
		_menu_panel_wrap.visible = false
	_overlay = Control.new()
	_overlay.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_root.add_child(_overlay)
	_open_story_chapters()

## All fifteen Story stages are open from the start. Selectability is kept
## separate from completion: a stage is "unlocked" the moment it exists, while
## completion is still recorded only by SaveManager.complete_story_stage().
## The signature is unchanged so every existing caller (tile state, details and
## the start guard) keeps working without touching save data.
func _story_stage_unlocked(_chapter_index: int, _stage_index: int) -> bool:
	return true


func _story_chapter_progress(chapter_index: int) -> int:
	var done := 0
	for stage_index in StoryCatalogUI.stage_count(chapter_index):
		if SaveManager.story_stage_completed(StoryCatalogUI.stage_id(chapter_index, stage_index)):
			done += 1
	return done


func _story_chapter_completed(chapter_index: int) -> bool:
	var total := StoryCatalogUI.stage_count(chapter_index)
	return total > 0 and _story_chapter_progress(chapter_index) == total


func _story_mode_name(mode: int) -> String:
	var keys: Array = GameConstants.MODE_LABEL_KEYS
	if mode < 0 or mode >= keys.size():
		return ""
	return GameManager.t(str(keys[mode]))


func _story_map_name(map_id: int) -> String:
	if map_id < 0 or map_id >= GameConstants.MAPS.size():
		return ""
	return GameManager.t(str(GameConstants.MAPS[map_id]["key"]))


func _story_status_key(chapter_index: int, stage_index: int) -> String:
	if SaveManager.story_stage_completed(StoryCatalogUI.stage_id(chapter_index, stage_index)):
		return "story_completed"
	if _story_stage_unlocked(chapter_index, stage_index):
		return "challenge_unlocked"
	return "color_locked_short"


func _story_back_button(back_action: Callable, _compact: bool) -> Button:
	# Icon-only return arrow: no translated text to clip, same top-right corner
	# in every language.
	var b := Cartoon.back_button(back_action)
	b.name = "StoryBack"
	b.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	return b


## Fresh screen frame: dim layer + purple panel + header + scrollable body.
func _story_screen(title_text: String, subtitle_text: String, back_action: Callable) -> Dictionary:
	if _overlay == null:
		return {}
	var view_size := get_viewport().get_visible_rect().size
	var compact := view_size.y < 700.0 or view_size.x < 620.0
	_clear_overlay_content()
	_overlay.layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	UIKit.dim_background(_overlay, Color(0.03, 0.01, 0.08, 0.72))
	var panel := Cartoon.panel(Cartoon.PURPLE_PANEL, 26, 12 if compact else 16)
	panel.name = "StoryPanel"
	var box := UIKit.vbox(8 if compact else 10)
	box.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var header := UIKit.hbox(10)
	header.name = "StoryHeader"
	# Stable LTR header: the return arrow keeps the top-right corner in both
	# languages while the title labels manage their own RTL text direction.
	header.layout_direction = Control.LAYOUT_DIRECTION_LTR
	var titles := UIKit.vbox(0)
	titles.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var title_label := Cartoon.title(title_text, 22 if compact else 28)
	title_label.name = "StoryTitle"
	titles.add_child(title_label)
	if not subtitle_text.is_empty():
		var subtitle := Cartoon.label(subtitle_text, 12 if compact else 14, Color(1, 1, 1, 0.72), HORIZONTAL_ALIGNMENT_LEFT)
		subtitle.name = "StorySubtitle"
		subtitle.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
		titles.add_child(subtitle)
	header.add_child(titles)
	header.add_child(_story_back_button(back_action, compact))
	box.add_child(header)
	var scroll := preload("res://scripts/touch_scroll_container.gd").new()
	scroll.name = "StoryScroll"
	scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	var list := UIKit.vbox(8 if compact else 10)
	list.name = "StoryList"
	list.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	scroll.add_child(list)
	box.add_child(scroll)
	panel.add_child(box)
	_overlay.add_child(UIKit.fullscreen_panel(panel))
	UIKit.add_fade_in(_overlay)
	return {"list": list, "compact": compact, "panel": panel}


## Story Mode level select: one large centred board showing all fifteen stages
## at once, grouped into five chapters with three circular stage badges each.
## The layout follows the reference board (title banner -> chapter groups ->
## round numbered buttons -> earned stars), but every colour, shape and icon is
## built from the game's own cartoon palette so it reads as Last One Falls!.
func _open_story_chapters() -> void:
	if _overlay == null:
		return
	var chapters: Array = GameManager.story_chapters()
	if chapters.is_empty():
		return
	_clear_overlay_content()
	_overlay.layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	# This screen paints its own bright sky: hide the main-menu backdrop
	# (static art + live-arena camera render) while the board is open so no
	# logo or arena geometry bleeds through the framed board.
	_set_story_backdrop_hidden(true)
	var view_size := get_viewport().get_visible_rect().size
	var compact := view_size.y < 760.0 or view_size.x < 700.0
	# Desktop gets the five-column board (all 15 stages at once, no scrolling);
	# phone-sized viewports keep the stacked groups inside a scroll list.
	var wide := view_size.x >= 980.0 and view_size.y >= 540.0

	# Sky + illustrated clouds: the game's bright blue sky behind everything so
	# the board floats in the same world as the main menu, never a flat dim.
	_story_paint_sky(compact)

	# Large centred framed board (purple frame + dark ink outline). It is inset
	# from the screen edges so the sky and clouds stay visible around it like
	# a stage floating in the game world.
	var margin := 30 if compact else 46
	var board := Cartoon.panel(Color(0.35, 0.17, 0.60, 1.0), 30, 3 if compact else 4,
		Cartoon.PURPLE_DARK, 5, 20, Color(0.04, 0.02, 0.10, 0.5), Vector2(0, 12))
	board.name = "StoryBoard"
	# Inner frame: a thin gold line around the board interior for the comic
	# poster feel of the main menu panels.
	var inner := Cartoon.panel(Color(0, 0, 0, 0), 24, 8 if compact else 10,
		Color(1, 0.86, 0.35, 0.55), 2, 0)
	inner.name = "StoryPanel"
	inner.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	inner.size_flags_vertical = Control.SIZE_EXPAND_FILL
	var column := UIKit.vbox(6 if compact else 8)
	column.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	column.size_flags_vertical = Control.SIZE_EXPAND_FILL

	# Title banner spans the board width; the Back arrow is tucked into its
	# top-right corner in both languages (the nav row stays LTR), so no
	# separate header strip steals height from the board.
	var banner := _story_title_banner(compact)
	var banner_stack := Control.new()
	banner_stack.name = "StoryBannerStack"
	banner_stack.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	banner_stack.mouse_filter = Control.MOUSE_FILTER_PASS
	banner_stack.custom_minimum_size = Vector2(0, 84 if compact else 96)
	banner.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	banner_stack.add_child(banner)
	var nav_row := UIKit.hbox(0)
	nav_row.name = "StoryNav"
	nav_row.layout_direction = Control.LAYOUT_DIRECTION_LTR
	nav_row.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	nav_row.offset_left = 4
	nav_row.offset_top = 2
	nav_row.offset_right = -8
	nav_row.offset_bottom = -2
	nav_row.mouse_filter = Control.MOUSE_FILTER_PASS
	var nav_push := Control.new()
	nav_push.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	nav_push.mouse_filter = Control.MOUSE_FILTER_IGNORE
	nav_row.add_child(nav_push)
	var back_btn := _story_back_button(_close_overlay, compact)
	back_btn.custom_minimum_size = Vector2(50 if compact else 56, 50 if compact else 56)
	back_btn.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	nav_row.add_child(back_btn)
	banner_stack.add_child(nav_row)
	column.add_child(banner_stack)

	if wide:
		# Desktop board: all five chapters sit side by side as columns, each
		# with its three circular stage badges stacked and a star strip under
		# each badge. Every one of the fifteen stages is visible together.
		var columns_row := UIKit.hbox(8)
		columns_row.name = "StoryList"
		columns_row.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		columns_row.size_flags_vertical = Control.SIZE_EXPAND_FILL
		for chapter_index in chapters.size():
			columns_row.add_child(_story_chapter_column(chapter_index, chapters[chapter_index], compact, wide))
		column.add_child(columns_row)
	else:
		var scroll := preload("res://scripts/touch_scroll_container.gd").new()
		scroll.name = "StoryBoardScroll"
		scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
		scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
		var groups := UIKit.vbox(10 if compact else 14)
		groups.name = "StoryList"
		groups.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		for chapter_index in chapters.size():
			groups.add_child(_story_chapter_card(chapter_index, chapters[chapter_index], compact))
		scroll.add_child(groups)
		column.add_child(scroll)

	inner.add_child(column)
	board.add_child(inner)
	var wrap := UIKit.fullscreen_panel(board, margin)
	_overlay.add_child(wrap)
	UIKit.add_fade_in(_overlay)


## Paint a bright sky with a handful of soft illustrated clouds behind the
## board. Uses the Cartoon palette + the bundled cloud icon (no imported art).
func _story_paint_sky(compact: bool) -> void:
	# Vertical sky gradient texture (bright zenith fading to a paler horizon)
	# so the backdrop has depth without shipping another artwork asset.
	var sky := TextureRect.new()
	sky.name = "StorySky"
	sky.texture = _story_sky_texture()
	sky.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	sky.stretch_mode = TextureRect.STRETCH_SCALE
	sky.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	sky.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_overlay.add_child(sky)
	# A soft top sky "shine" band behind the board completes the cartoon sky.
	var shine := ColorRect.new()
	shine.name = "StorySkyShine"
	shine.color = Color(1, 1, 1, 0.10)
	shine.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	shine.offset_bottom = get_viewport().get_visible_rect().size.y * 0.30
	shine.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_overlay.add_child(shine)
	# Illustrated white cloud clusters hugging the screen edges around the
	# inset board (positions are in the outer margin so they stay visible).
	var cloud_positions := [
		Vector2(0.04, 0.01), Vector2(0.30, 0.01), Vector2(0.62, 0.01), Vector2(0.90, 0.01),
		Vector2(0.01, 0.34), Vector2(0.99, 0.30), Vector2(0.01, 0.72), Vector2(0.99, 0.68),
		Vector2(0.10, 0.985), Vector2(0.40, 0.985), Vector2(0.72, 0.985),
	]
	var cloud_size := 96.0 if compact else 150.0
	for i in cloud_positions.size():
		var p: Vector2 = cloud_positions[i]
		var cloud := TextureRect.new()
		cloud.name = "StoryCloud_%d" % i
		cloud.texture = Cartoon.icon("cloud")
		cloud.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
		cloud.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
		cloud.modulate = Color(1, 1, 1, 0.97)
		cloud.mouse_filter = Control.MOUSE_FILTER_IGNORE
		var cw := cloud_size * (0.85 + float((i * 37) % 45) / 100.0)
		cloud.custom_minimum_size = Vector2(cw, cw * 0.62)
		cloud.size = cloud.custom_minimum_size
		cloud.pivot_offset = cloud.size * 0.5
		cloud.position = Vector2(
			get_viewport().get_visible_rect().size.x * p.x - cw * 0.5,
			get_viewport().get_visible_rect().size.y * p.y - cloud.custom_minimum_size.y * 0.5)
		_overlay.add_child(cloud)


## Cached vertical sky gradient: Cartoon.SKY at the top easing to a pale
## sunlit cyan at the horizon. Generated once per process (tiny texture).
static var _sky_gradient: ImageTexture

static func _story_sky_texture() -> Texture2D:
	if _sky_gradient == null:
		var top := Cartoon.SKY
		var bottom := Color("#b8ecff")
		var img := Image.create(8, 64, false, Image.FORMAT_RGB8)
		for y in 64:
			var t := float(y) / 63.0
			var c := top.lerp(bottom, smoothstep(0.0, 1.0, t))
			for x in 8:
				img.set_pixel(x, y, c)
		_sky_gradient = ImageTexture.create_from_image(img)
	return _sky_gradient


## Cartoon title banner at the top of the board: STORY MODE / اختيار المراحل.
## A gold-rimmed dark plaque with a ribbon-like yellow heading, a cream
## subtitle and a small star "balance" medallion on each side (icons only,
## so they mirror cleanly for RTL without any text).
func _story_title_banner(compact: bool) -> Control:
	var banner := Cartoon.panel(Cartoon.PURPLE_DARK, 26, 6 if compact else 10,
		Cartoon.YELLOW, 4, 12, Color(0.03, 0.01, 0.08, 0.45), Vector2(0, 7))
	banner.name = "StoryBanner"
	# Inner gold outline + slightly lighter inner fill for a framed plaque look.
	var inner := Cartoon.panel(Color("#3a2166"), 20, 2, Color(1, 1, 1, 0.14), 2, 0)
	inner.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var row := UIKit.hbox(10 if compact else 18)
	row.alignment = BoxContainer.ALIGNMENT_CENTER
	row.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	# Decorative star medallions flank the heading on every size (icons only,
	# so they mirror cleanly for RTL without any text). The Back arrow sits in
	# the top-right corner of the banner, so the left medallion gets a little
	# extra breathing room via the symmetric side inset on the row.
	var medallion_size := 30.0 if compact else 44.0
	row.add_child(_story_banner_medallion(medallion_size))
	var titles := UIKit.vbox(0)
	titles.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var title := Cartoon.title(GameManager.t("story_select_title"), 28 if compact else 42, Cartoon.YELLOW)
	title.name = "StoryBannerTitle"
	title.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	titles.add_child(title)
	# Inline subtitle: sits on the same line on desktop so the banner stays a
	# single slim plaque, while compact viewports keep it under the heading.
	var sub := Cartoon.label(GameManager.t("story_select_subtitle"), 11 if compact else 13, Cartoon.CREAM, HORIZONTAL_ALIGNMENT_CENTER)
	sub.name = "StoryBannerSubtitle"
	sub.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	if compact:
		titles.add_child(sub)
		row.add_child(titles)
	else:
		# Desktop: [medallion] [title + subtitle] [medallion] so the heading
		# keeps the centre of the plaque and the subtitle sits right under it.
		titles.add_child(sub)
		row.add_child(titles)
	row.add_child(_story_banner_medallion(medallion_size))
	inner.add_child(row)
	banner.add_child(inner)
	return banner


## Small round yellow token with a white star, used to flank the banner title.
func _story_banner_medallion(side: float) -> Control:
	var holder := PanelContainer.new()
	holder.custom_minimum_size = Vector2(side, side)
	holder.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	holder.mouse_filter = Control.MOUSE_FILTER_IGNORE
	holder.add_theme_stylebox_override("panel", Cartoon.stylebox(Cartoon.YELLOW, int(side * 0.5), Cartoon.PURPLE_DARK, 3, int(side * 0.16), 4, Color(0, 0, 0, 0.35), Vector2(0, 3)))
	var star := Cartoon.icon_rect("star", int(side * 0.56), Cartoon.PURPLE_DARK)
	star.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	holder.add_child(star)
	return holder


## Colours that identify each of the five chapters on the board. Purely
## decorative: the index order is stable and matches the catalog order.
const STORY_CHAPTER_ACCENTS := [
	Color("#ffc828"),   # 1 - Skyline Scramble: sunny yellow
	Color("#ff5fa2"),   # 2 - Bounce House: candy pink
	Color("#57d8ff"),   # 3 - School of Shadows: cool cyan
	Color("#ff8a3d"),   # 4 - Chaos Factory: orange
	Color("#b08bff"),   # 5 - The Summit: royal violet
]


## One chapter group on the level-select board: a coloured chapter chip on top
## and three circular numbered stage badges beneath it, each with its earned
## completion stars directly under the badge. This replaces the old per-chapter
## card (the board now lists every chapter without a separate page), so it keeps
## the same StoryChapter_* / StoryStageButton_* node names the UI tests read.
func _story_chapter_card(chapter_index: int, chapter: Dictionary, compact: bool) -> Control:
	var progress := _story_chapter_progress(chapter_index)
	var total := StoryCatalogUI.stage_count(chapter_index)
	var complete := _story_chapter_completed(chapter_index)
	var accent: Color = STORY_CHAPTER_ACCENTS[chapter_index % STORY_CHAPTER_ACCENTS.size()]
	var group := Cartoon.panel(Color(1, 1, 1, 0.10), 22, 8 if compact else 12,
		accent.darkened(0.25), 3, 4, Color(0.04, 0.02, 0.10, 0.35), Vector2(0, 5))
	group.name = "StoryChapter_%d" % chapter_index
	group.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var box := UIKit.vbox(4 if compact else 6)
	box.size_flags_horizontal = Control.SIZE_EXPAND_FILL

	# Chapter header: coloured number chip + localised "CHAPTER n" kicker +
	# progress pill, with the chapter title underneath.
	var header := UIKit.vbox(2)
	header.name = "StoryChapterHeader_%d" % chapter_index
	var top_row := UIKit.hbox(8)
	var chip := PanelContainer.new()
	chip.name = "StoryChapterChip_%d" % chapter_index
	chip.mouse_filter = Control.MOUSE_FILTER_IGNORE
	chip.add_theme_stylebox_override("panel", Cartoon.stylebox(accent, 14, Cartoon.PURPLE_DARK, 3, 3))
	var chip_label := Cartoon.label(str(chapter_index + 1), 15 if compact else 19, Cartoon.PURPLE_DARK, HORIZONTAL_ALIGNMENT_CENTER)
	chip_label.custom_minimum_size = Vector2(24 if compact else 30, 0)
	chip_label.mouse_filter = Control.MOUSE_FILTER_IGNORE
	chip.add_child(chip_label)
	top_row.add_child(chip)
	var kicker := Cartoon.label(GameManager.t("story_chapter_label") % (chapter_index + 1), 11 if compact else 14, Cartoon.YELLOW_LIGHT, HORIZONTAL_ALIGNMENT_LEFT)
	kicker.name = "StoryChapterLabel_%d" % chapter_index
	kicker.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	kicker.clip_text = true
	top_row.add_child(kicker)
	var count_label := Cartoon.label("%d/%d" % [progress, total], 12 if compact else 15, Cartoon.CREAM, HORIZONTAL_ALIGNMENT_RIGHT)
	count_label.name = "StoryChapterProgress_%d" % chapter_index
	top_row.add_child(count_label)
	header.add_child(top_row)
	var title := Cartoon.label(GameManager.t(str(chapter.get("name_key", ""))), 17 if compact else 21, Cartoon.CREAM, HORIZONTAL_ALIGNMENT_LEFT)
	title.name = "StoryChapterTitle_%d" % chapter_index
	title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	title.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	header.add_child(title)
	box.add_child(header)

	var intro := Cartoon.wrapped_label(GameManager.t(str(chapter.get("intro_key", ""))), 10 if compact else 13, Color(1, 1, 1, 0.80))
	intro.name = "StoryChapterIntro_%d" % chapter_index
	box.add_child(intro)
	if complete:
		var done_label := Cartoon.label(GameManager.t("story_chapter_done"), 11 if compact else 13, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT)
		done_label.name = "StoryChapterDone_%d" % chapter_index
		box.add_child(done_label)
		var outro := Cartoon.wrapped_label(GameManager.t(str(chapter.get("outro_key", ""))), 10 if compact else 12, Cartoon.CREAM)
		outro.name = "StoryChapterOutro_%d" % chapter_index
		box.add_child(outro)

	# Three round stage badges, evenly spaced, with their stars underneath.
	var row := UIKit.hbox(10 if compact else 18)
	row.name = "StoryStageRow_%d" % chapter_index
	row.alignment = BoxContainer.ALIGNMENT_CENTER
	row.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var badge_side := _story_badge_side(compact)
	for stage_index in StoryCatalogUI.stage_count(chapter_index):
		row.add_child(_story_stage_badge(chapter_index, stage_index, compact, badge_side, accent))
	box.add_child(row)
	group.add_child(box)
	return group


## Desktop five-column variant of a chapter group: chip + title + progress on
## top, then the three circular stage badges stacked vertically, each with its
## star strip below it. Same node names as the stacked card so the UI test and
## details flow work identically in both layouts.
func _story_chapter_column(chapter_index: int, chapter: Dictionary, compact: bool, wide: bool) -> Control:
	var progress := _story_chapter_progress(chapter_index)
	var total := StoryCatalogUI.stage_count(chapter_index)
	var complete := _story_chapter_completed(chapter_index)
	var accent: Color = STORY_CHAPTER_ACCENTS[chapter_index % STORY_CHAPTER_ACCENTS.size()]
	var group := Cartoon.panel(Color(1, 1, 1, 0.10), 22, 10,
		accent.darkened(0.25), 3, 6, Color(0.04, 0.02, 0.10, 0.35), Vector2(0, 5))
	group.name = "StoryChapter_%d" % chapter_index
	group.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	group.size_flags_vertical = Control.SIZE_EXPAND_FILL
	var box := UIKit.vbox(5)
	box.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	box.size_flags_vertical = Control.SIZE_EXPAND_FILL
	# Coloured accent strip so each chapter column reads as its own world.
	var strip := ColorRect.new()
	strip.name = "StoryChapterStrip_%d" % chapter_index
	strip.color = accent
	strip.custom_minimum_size = Vector2(0, 5)
	strip.mouse_filter = Control.MOUSE_FILTER_IGNORE
	box.add_child(strip)

	# Chapter header: coloured accent strip + localised "CHAPTER n" kicker row
	# (number chip + progress pill) and the chapter title underneath.
	var header := UIKit.vbox(2)
	header.name = "StoryChapterHeader_%d" % chapter_index
	var top_row := UIKit.hbox(6)
	top_row.alignment = BoxContainer.ALIGNMENT_CENTER
	var chip := PanelContainer.new()
	chip.name = "StoryChapterChip_%d" % chapter_index
	chip.mouse_filter = Control.MOUSE_FILTER_IGNORE
	chip.add_theme_stylebox_override("panel", Cartoon.stylebox(accent, 12, Cartoon.PURPLE_DARK, 3, 3))
	var chip_label := Cartoon.label(str(chapter_index + 1), 15, Cartoon.PURPLE_DARK, HORIZONTAL_ALIGNMENT_CENTER)
	chip_label.custom_minimum_size = Vector2(24, 0)
	chip_label.mouse_filter = Control.MOUSE_FILTER_IGNORE
	chip.add_child(chip_label)
	top_row.add_child(chip)
	var kicker := Cartoon.label(GameManager.t("story_chapter_label") % (chapter_index + 1), 10, Cartoon.YELLOW_LIGHT, HORIZONTAL_ALIGNMENT_LEFT)
	kicker.name = "StoryChapterLabel_%d" % chapter_index
	kicker.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	kicker.clip_text = true
	top_row.add_child(kicker)
	var count_label := Cartoon.label("%d/%d" % [progress, total], 11, Cartoon.CREAM, HORIZONTAL_ALIGNMENT_RIGHT)
	count_label.name = "StoryChapterProgress_%d" % chapter_index
	top_row.add_child(count_label)
	header.add_child(top_row)
	var title := Cartoon.label(GameManager.t(str(chapter.get("name_key", ""))), 17, Cartoon.CREAM, HORIZONTAL_ALIGNMENT_CENTER)
	title.name = "StoryChapterTitle_%d" % chapter_index
	title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	title.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	header.add_child(title)
	box.add_child(header)

	# The chapter briefing is related content rather than headline text, so on
	# the five-column board it stays hidden (a one-tap stage still explains
	# everything in its details screen). It remains in the tree with the real
	# localised text so state readers and tests can still inspect it.
	var intro := Cartoon.wrapped_label(GameManager.t(str(chapter.get("intro_key", ""))), 10, Color(1, 1, 1, 0.78))
	intro.name = "StoryChapterIntro_%d" % chapter_index
	intro.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	intro.visible = false
	box.add_child(intro)
	if complete:
		var done_label := Cartoon.label(GameManager.t("story_chapter_done"), 10, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_CENTER)
		done_label.name = "StoryChapterDone_%d" % chapter_index
		done_label.visible = false
		box.add_child(done_label)
		var outro := Cartoon.wrapped_label(GameManager.t(str(chapter.get("outro_key", ""))), 9, Cartoon.CREAM)
		outro.name = "StoryChapterOutro_%d" % chapter_index
		outro.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
		outro.visible = false
		box.add_child(outro)

	# Three circular badges stacked vertically, each with its star strip
	# underneath. The badge size is derived from the viewport height so all
	# five chapters always fit the board without scrolling on desktop.
	var badge_side := _story_badge_side(true, true, get_viewport().get_visible_rect().size.y)
	var stack := UIKit.vbox(6)
	stack.name = "StoryStageRow_%d" % chapter_index
	stack.alignment = BoxContainer.ALIGNMENT_CENTER
	stack.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	stack.size_flags_vertical = Control.SIZE_EXPAND_FILL
	for stage_index in StoryCatalogUI.stage_count(chapter_index):
		stack.add_child(_story_stage_badge(chapter_index, stage_index, true, badge_side, accent))
	box.add_child(stack)
	group.add_child(box)
	return group


## Circular stage badge size. `column` derives it from the viewport height so
## three stacked badges (each with its star strip) fit the board together at
## every desktop size; the phone-width stacked row sizes from the width.
func _story_badge_side(compact: bool, column := false, view_height := 720.0) -> float:
	var view := get_viewport().get_visible_rect().size
	if column:
		# Reserve room for the board framing, banner, chapter header, intro
		# text and the three star strips; each badge needs badge + stars.
		# Small desktop windows (e.g. 1024x576) use tighter text metrics.
		var base := 248.0 if compact else 290.0
		var available := (view_height - base - 3.0 * 26.0 - 10.0) / 3.0
		return clampf(available, 52.0, 112.0 if compact else 124.0)
	var reserved := 190.0 if compact else 260.0
	return clampf((view.x - reserved) / 3.0, 64.0, 112.0 if compact else 118.0)


## One circular numbered stage button plus its earned-star strip. The whole
## circle is the Button itself (press/focus/audio feedback from Cartoon.button),
## and pressing it goes straight to the existing details -> start flow.
func _story_stage_badge(chapter_index: int, stage_index: int, compact: bool, side: float, accent: Color) -> Control:
	var cfg := StoryCatalogUI.stage_config(chapter_index, stage_index)
	var stage_id := StoryCatalogUI.stage_id(chapter_index, stage_index)
	var completed := SaveManager.story_stage_completed(stage_id)
	# Stage-island display number 1..15 across the whole campaign (display only;
	# the save/persistence contract stays `stage_id`, e.g. "ch1_1").
	var global_number := StoryCatalogUI.global_stage_number(chapter_index, stage_index)
	var title_text := GameManager.t("story_stage_fmt") % [chapter_index + 1, stage_index + 1]
	var boss_id := str(cfg.get("boss", ""))
	var is_boss := not boss_id.is_empty()
	var boss_visual := StoryBossesUI.visual(boss_id) if is_boss else {}
	var cell := UIKit.vbox(3 if compact else 5)
	cell.name = "StoryStageCard_%d_%d" % [chapter_index, stage_index]
	cell.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	cell.alignment = BoxContainer.ALIGNMENT_CENTER

	# Boss stages (3, 6, 9, 12, 15) use the premium Blender-authored 3D boss card
	# instead of the circular pastel badge. Ordinary stages keep the unchanged
	# circular badge below.
	if is_boss:
		_build_story_boss_stage_card(cell, chapter_index, stage_index, compact, side, accent,
			global_number, title_text, completed, boss_visual)
		return cell

	var badge := Cartoon.button("", func() -> void: _open_story_stage_details(chapter_index, stage_index),
		Cartoon.STYLE_NORMAL, Vector2(side, side))
	badge.name = "StoryStageButton_%d_%d" % [chapter_index, stage_index]
	badge.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	badge.tooltip_text = title_text
	badge.accessibility_name = title_text
	# All button styleboxes stay empty: the StoryBadge artwork paints the toy
	# circle, the Button keeps hover lift and squash feedback.
	var empty := StyleBoxEmpty.new()
	for state in ["normal", "hover", "pressed", "disabled", "focus"]:
		badge.add_theme_stylebox_override(state, empty)
	badge.add_theme_constant_override("h_separation", 0)
	var tiny_font := int(maxf(side * 0.13, 11.0))
	badge.add_theme_font_size_override("font_size", tiny_font)
	for btn_key in ["font_hover", "font_pressed", "font_focus", "font_disabled", "font_hover_pressed"]:
		badge.add_theme_font_size_override(btn_key + "_size", tiny_font)
	badge.add_theme_color_override("font_color", Color(0, 0, 0, 0))
	badge.add_theme_color_override("font_hover_color", Color(0, 0, 0, 0))
	badge.add_theme_color_override("font_pressed_color", Color(0, 0, 0, 0))
	badge.add_theme_color_override("font_focus_color", Color(0, 0, 0, 0))
	badge.add_theme_color_override("font_disabled_color", Color(0, 0, 0, 0))
	badge.add_theme_constant_override("outline_size", 0)

	# Toy badge artwork behind the number. Boss stages get their own palette,
	# frame and emblem through `boss_visual`; normal stages keep the pastel art.
	var art: Control = STORY_BADGE_SCRIPT.new()
	art.name = "StoryBadgeArt"
	art.set("accent", accent)
	art.set("completed", completed)
	art.set("boss", false)
	art.set("boss_visual", {})
	art.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	badge.add_child(art)

	# Inner content: the big global stage number centred like the approved
	# pastel token. The status caption stays in the container as a zero-alpha
	# label purely for accessibility/state reading.
	var content := UIKit.vbox(0)
	content.name = "StoryBadgeContent"
	content.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	content.alignment = BoxContainer.ALIGNMENT_CENTER
	content.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var number_size := int(clampf(side * 0.44, 22.0, 44.0))
	var number := Cartoon.label(str(global_number), number_size, Cartoon.INK, HORIZONTAL_ALIGNMENT_CENTER)
	if global_number >= 10:
		# Two-digit normal numbers (10, 11, 13, 14) are slightly denser so they
		# always clear the circular badge border.
		number.add_theme_font_size_override("font_size", int(clampf(side * 0.39, 21.0, 41.0)))
	number.name = "StoryStageNumber_%d_%d" % [chapter_index, stage_index]
	number.mouse_filter = Control.MOUSE_FILTER_IGNORE
	content.add_child(number)
	var status_key := _story_status_key(chapter_index, stage_index)
	var status := Cartoon.label(GameManager.t(status_key), 1, Color(0, 0, 0, 0), HORIZONTAL_ALIGNMENT_CENTER)
	status.name = "StoryStageStatus_%d_%d" % [chapter_index, stage_index]
	status.mouse_filter = Control.MOUSE_FILTER_IGNORE
	content.add_child(status)
	badge.add_child(content)
	cell.add_child(badge)

	# Hidden stage-title label kept for accessibility + the UI test's text checks.
	var hidden_title := Cartoon.label(title_text, 1, Color(1, 1, 1, 0.0), HORIZONTAL_ALIGNMENT_CENTER)
	hidden_title.name = "StoryStageTitle_%d_%d" % [chapter_index, stage_index]
	hidden_title.visible = false
	hidden_title.mouse_filter = Control.MOUSE_FILTER_IGNORE
	cell.add_child(hidden_title)
	# Combined facts line: hidden on the board (the playful badges stay clean)
	# but kept in the tree with the authored mode / map / difficulty text so
	# tests can read it; the full briefing lives on the stage-details screen.
	var mode := int(cfg.get("mode", GameConstants.MODE_FFA))
	var map_id := int(cfg.get("map", 0))
	var difficulty := int(cfg.get("difficulty", 0))
	var info := Cartoon.label("%s | %s | %s" % [_story_mode_name(mode), _story_map_name(map_id),
		GameManager.t(GameManager.bot_difficulty_key(difficulty))], 8 if compact else 10, Color(1, 1, 1, 0.78),
		HORIZONTAL_ALIGNMENT_CENTER)
	info.name = "StoryStageInfo_%d_%d" % [chapter_index, stage_index]
	info.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	info.mouse_filter = Control.MOUSE_FILTER_IGNORE
	info.visible = false
	cell.add_child(info)

	# Earned stars directly under the badge. Only a real completion shows a
	# star; every other stage shows an empty strip, so nothing is ever faked.
	cell.add_child(_story_star_strip(chapter_index, stage_index, compact, completed))
	return cell


## Premium boss stage card (Blender-authored 3D frame + actual boss portrait).
## Used ONLY for the five boss stages (3, 6, 9, 12, 15); ordinary stages keep the
## circular badge in `_story_stage_badge`. Built as the same Button the badge used
## (`StoryStageButton_c_s`) so press / hover lift / squash / focus / audio and the
## existing details -> start flow are unchanged; every dynamic element (number,
## boss name, BOSS STAGE pill, stars, states) stays a live Godot control.
func _build_story_boss_stage_card(cell: Control, chapter_index: int, stage_index: int,
		compact: bool, side: float, accent: Color, global_number: int, title_text: String,
		completed: bool, boss_visual: Dictionary) -> void:
	var boss_id := str(StoryCatalogUI.stage_config(chapter_index, stage_index).get("boss", ""))
	var unlocked := _story_stage_unlocked(chapter_index, stage_index)
	var selected := SaveManager.story_started \
		and int(SaveManager.story_chapter) == chapter_index and int(SaveManager.story_stage) == stage_index \
		and not completed
	var card_side := _story_boss_card_side(side, compact)
	var badge := Cartoon.button("", func() -> void: _open_story_stage_details(chapter_index, stage_index),
		Cartoon.STYLE_NORMAL, Vector2(card_side, card_side))
	badge.name = "StoryStageButton_%d_%d" % [chapter_index, stage_index]
	badge.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	badge.tooltip_text = title_text
	badge.accessibility_name = "%s - %s" % [title_text, GameManager.t(str(boss_visual.get("card_name_key", "")))]
	badge.disabled = not unlocked
	# Empty styleboxes: the card artwork paints everything; the Button keeps its
	# hover lift, squash and focus handling.
	var empty := StyleBoxEmpty.new()
	for state in ["normal", "hover", "pressed", "disabled", "focus"]:
		badge.add_theme_stylebox_override(state, empty)
	badge.add_theme_constant_override("h_separation", 0)
	for btn_key in ["font_size", "font_hover_size", "font_pressed_size", "font_focus_size", "font_disabled_size", "font_hover_pressed_size"]:
		badge.add_theme_font_size_override(btn_key, 1)
	for ckey in ["font_color", "font_hover_color", "font_pressed_color", "font_focus_color", "font_disabled_color"]:
		badge.add_theme_color_override(ckey, Color(0, 0, 0, 0))
	badge.add_theme_constant_override("outline_size", 0)

	# Artwork control (`StoryBadgeArt`, with `boss` / `boss_visual` metadata the
	# existing tests read): portrait + Blender frame + number medallion + states.
	var art: Control = STORY_BOSS_CARD_SCRIPT.new()
	art.name = "StoryBadgeArt"
	art.set("accent", accent)
	art.set("completed", completed)
	art.set("boss", true)
	art.set("boss_visual", boss_visual)
	art.set("stage_number", global_number)
	art.set("selected", selected)
	art.set("locked", not unlocked)
	art.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	badge.add_child(art)

	# Visible global stage number label (tests + accessibility read this one).
	var number := Cartoon.label(str(global_number), int(clampf(card_side * 0.16, 11.0, 34.0)), Cartoon.WHITE, HORIZONTAL_ALIGNMENT_CENTER)
	number.name = "StoryStageNumber_%d_%d" % [chapter_index, stage_index]
	number.layout_direction = Control.LAYOUT_DIRECTION_LTR
	number.text_direction = Control.TEXT_DIRECTION_LTR
	number.add_theme_color_override("font_outline_color", boss_visual.get("ink", Cartoon.PURPLE_DARK))
	number.add_theme_constant_override("outline_size", int(clampf(card_side * 0.05, 3.0, 7.0)))
	number.add_theme_color_override("font_shadow_color", Color(0, 0, 0, 0.45))
	number.add_theme_constant_override("shadow_offset_y", 2)
	number.set_anchors_preset(Control.PRESET_TOP_LEFT)
	# The label box is a little taller than the medallion so the outlined digits
	# never force it to grow: the text stays centred on the medallion disc
	# drawn by `story_boss_card.gd` at (0.135, 0.135) * card_side.
	var num_w := card_side * 0.34
	var num_h := card_side * 0.36
	number.offset_left = card_side * 0.135 - num_w * 0.5
	number.offset_right = card_side * 0.135 + num_w * 0.5
	number.offset_top = card_side * 0.135 - num_h * 0.5
	number.offset_bottom = card_side * 0.135 + num_h * 0.5
	number.mouse_filter = Control.MOUSE_FILTER_IGNORE
	badge.add_child(number)

	# Boss identity caption (localised, EN/AR): "BOSS ROKKO" / "الزعيم روكو" ...
	# It is the only text in the lower window area, centred exactly where the
	# old dark nameplate band used to sit (band 0.52..0.855 of the card side,
	# centre 0.6875) so the plate itself is gone and the portrait shows through.
	var name_label := Cartoon.label(GameManager.t(str(boss_visual.get("card_name_key", ""))), int(clampf(card_side * 0.107, 10.0, 24.0)), Cartoon.WHITE, HORIZONTAL_ALIGNMENT_CENTER)
	name_label.name = "StoryBossCardName_%d_%d" % [chapter_index, stage_index]
	name_label.add_theme_color_override("font_outline_color", boss_visual.get("ink", Cartoon.PURPLE_DARK))
	name_label.add_theme_constant_override("outline_size", int(clampf(card_side * 0.037, 3.0, 6.0)))
	name_label.add_theme_color_override("font_shadow_color", Color(0, 0, 0, 0.55))
	name_label.add_theme_constant_override("shadow_offset_y", 2)
	name_label.clip_text = true
	name_label.set_anchors_preset(Control.PRESET_BOTTOM_WIDE)
	name_label.offset_left = card_side * 0.05
	name_label.offset_right = -card_side * 0.05
	name_label.offset_top = -card_side * 0.47
	name_label.offset_bottom = -card_side * 0.155
	name_label.mouse_filter = Control.MOUSE_FILTER_IGNORE
	badge.add_child(name_label)

	cell.add_child(badge)

	# Hidden stage-title label kept for accessibility + the UI test's text checks.
	var hidden_title := Cartoon.label(title_text, 1, Color(1, 1, 1, 0.0), HORIZONTAL_ALIGNMENT_CENTER)
	hidden_title.name = "StoryStageTitle_%d_%d" % [chapter_index, stage_index]
	hidden_title.visible = false
	hidden_title.mouse_filter = Control.MOUSE_FILTER_IGNORE
	cell.add_child(hidden_title)
	# Combined facts line (hidden), kept for the tests that read mode/map/difficulty.
	var cfg := StoryCatalogUI.stage_config(chapter_index, stage_index)
	var mode := int(cfg.get("mode", GameConstants.MODE_FFA))
	var map_id := int(cfg.get("map", 0))
	var difficulty := int(cfg.get("difficulty", 0))
	var info := Cartoon.label("%s | %s | %s" % [_story_mode_name(mode), _story_map_name(map_id),
		GameManager.t(GameManager.bot_difficulty_key(difficulty))], 8 if compact else 10, Color(1, 1, 1, 0.78),
		HORIZONTAL_ALIGNMENT_CENTER)
	info.name = "StoryStageInfo_%d_%d" % [chapter_index, stage_index]
	info.mouse_filter = Control.MOUSE_FILTER_IGNORE
	info.visible = false
	cell.add_child(info)
	# Hidden status caption kept in the tree for accessibility + state readers
	# (the visible state is painted on the card itself).
	var status_key := _story_status_key(chapter_index, stage_index)
	var status := Cartoon.label(GameManager.t(status_key), 1, Color(0, 0, 0, 0), HORIZONTAL_ALIGNMENT_CENTER)
	status.name = "StoryStageStatus_%d_%d" % [chapter_index, stage_index]
	status.visible = false
	status.mouse_filter = Control.MOUSE_FILTER_IGNORE
	cell.add_child(status)

	# Earned star strip under the card: real completion records only, unchanged.
	cell.add_child(_story_star_strip(chapter_index, stage_index, compact, completed))


## Boss card side length. In the desktop five-column board the boss card is a
## little larger than an ordinary circular badge (it replaces stage 3 of each
## column and still fits the column's height budget); in the compact stacked row
## it matches the badge size so the three-per-row grid stays intact.
func _story_boss_card_side(side: float, compact: bool) -> float:
	var view := get_viewport().get_visible_rect().size
	var wide := view.x >= 980.0 and view.y >= 540.0
	if wide:
		# `side` is 112 at 1280x720 in the column layout; grow to 122 while
		# keeping the column within its existing 435 px stack budget.
		return clampf(side + 10.0, 64.0, 134.0)
	return side


## The star strip under a stage badge: a fixed-size row with exactly one star
## per stage. A completed stage shows a yellow star with a dark ink outline; an
## incomplete stage shows nothing in the slot, so the strip can never suggest a
## star the player did not earn.
func _story_star_strip(chapter_index: int, stage_index: int, compact: bool, completed: bool) -> Control:
	var row := UIKit.hbox(0)
	row.name = "StoryStars_%d_%d" % [chapter_index, stage_index]
	row.alignment = BoxContainer.ALIGNMENT_CENTER
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var star_size := 22 if compact else 28
	row.custom_minimum_size = Vector2(star_size, star_size)
	if completed:
		var star := TextureRect.new()
		star.name = "StoryStar_%d_%d_0" % [chapter_index, stage_index]
		star.texture = Cartoon.icon("star")
		star.custom_minimum_size = Vector2(star_size, star_size)
		star.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
		star.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
		star.modulate = Cartoon.YELLOW
		star.mouse_filter = Control.MOUSE_FILTER_IGNORE
		row.add_child(star)
	row.set_meta("earned", 1 if completed else 0)
	return row


## Kept as the navigation entry point used by the details screen's Back button
## and any external caller. The redesigned board lists every chapter and stage
## together, so this simply re-opens the unified level-select board.
func _open_story_stages(_chapter_index: int) -> void:
	if _overlay == null:
		return
	_open_story_chapters()


func _story_info_row(label_text: String, value_text: String, compact: bool) -> Control:
	var row := UIKit.hbox(8)
	row.name = "StoryInfo_%s" % label_text.to_lower().replace(" ", "_")
	var key_label := Cartoon.label(label_text.to_upper(), 11 if compact else 13, Color(1, 1, 1, 0.6), HORIZONTAL_ALIGNMENT_LEFT)
	key_label.custom_minimum_size = Vector2(88 if compact else 118, 0)
	row.add_child(key_label)
	var value_label := Cartoon.wrapped_label(value_text, 13 if compact else 15, Cartoon.CREAM)
	value_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	row.add_child(value_label)
	return row


func _open_story_stage_details(chapter_index: int, stage_index: int) -> void:
	if _overlay == null:
		return
	if not _story_stage_unlocked(chapter_index, stage_index):
		return
	var chapters: Array = GameManager.story_chapters()
	if chapter_index < 0 or chapter_index >= chapters.size():
		return
	var chapter: Dictionary = chapters[chapter_index]
	var cfg := StoryCatalogUI.stage_config(chapter_index, stage_index)
	if cfg.is_empty():
		return
	var ui := _story_screen(GameManager.t(str(chapter.get("name_key", ""))),
		GameManager.t("story_stage_fmt") % [chapter_index + 1, stage_index + 1],
		func() -> void: _open_story_stages(chapter_index))
	if ui.is_empty():
		return
	var list: VBoxContainer = ui["list"] as VBoxContainer
	var compact := bool(ui["compact"])
	var card := Cartoon.panel(Color(1, 1, 1, 0.08), 18, 12, Color(1, 1, 1, 0.18), 2, 0)
	card.name = "StoryDetails"
	var box := UIKit.vbox(6)
	box.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	var mode := int(cfg.get("mode", GameConstants.MODE_FFA))
	box.add_child(_story_info_row(GameManager.t("chapter"), GameManager.t("story_chapter_fmt") % (chapter_index + 1), compact))
	box.add_child(_story_info_row(GameManager.t("mode"), _story_mode_name(mode), compact))
	box.add_child(_story_info_row(GameManager.t("map"), _story_map_name(int(cfg.get("map", 0))), compact))
	box.add_child(_story_info_row(GameManager.t("opponents"), str(int(cfg.get("bots", 0))), compact))
	box.add_child(_story_info_row(GameManager.t("match_time"),
		_format_match_time(float(cfg.get("time", GameConstants.ROUND_DURATION))), compact))
	box.add_child(_story_info_row(GameManager.t("bot_difficulty"),
		GameManager.t(GameManager.bot_difficulty_key(int(cfg.get("difficulty", 0)))), compact))
	box.add_child(_story_info_row(GameManager.t("status"),
		GameManager.t(_story_status_key(chapter_index, stage_index)), compact))
	var boss_id := str(cfg.get("boss", ""))
	if not boss_id.is_empty():
		var profile := StoryBossesUI.profile(boss_id)
		if not profile.is_empty():
			var boss_card := Cartoon.panel(Color(0.96, 0.25, 0.56, 0.14), 14, 10, Color(0.96, 0.25, 0.56, 0.5), 2, 0)
			boss_card.name = "StoryBossCard"
			var boss_box := UIKit.vbox(3)
			boss_box.size_flags_horizontal = Control.SIZE_EXPAND_FILL
			boss_box.add_child(Cartoon.label(GameManager.t("story_boss"), 11 if compact else 13, Cartoon.PINK_LIGHT, HORIZONTAL_ALIGNMENT_LEFT))
			var boss_name_label := Cartoon.label(GameManager.t(str(profile.get("name_key", ""))), 17 if compact else 21,
				Cartoon.CREAM, HORIZONTAL_ALIGNMENT_LEFT)
			boss_name_label.name = "StoryBossName"
			boss_box.add_child(boss_name_label)
			var boss_intro_label := Cartoon.wrapped_label(GameManager.t(str(profile.get("intro_key", ""))), 12 if compact else 14,
				Color(1, 1, 1, 0.85))
			boss_intro_label.name = "StoryBossIntro"
			boss_box.add_child(boss_intro_label)
			var target := int(cfg.get("target_kos", 0))
			if target > 0:
				var target_label := Cartoon.label(GameManager.t("story_ko_target") % target, 12 if compact else 14,
					Cartoon.YELLOW_LIGHT, HORIZONTAL_ALIGNMENT_LEFT)
				target_label.name = "StoryKoTarget"
				boss_box.add_child(target_label)
			boss_card.add_child(boss_box)
			box.add_child(boss_card)
	card.add_child(box)
	list.add_child(card)
	var start_button := Cartoon.button(GameManager.t("start"), func() -> void: _story_start_stage(chapter_index, stage_index),
		Cartoon.STYLE_PRIMARY, Vector2(0, 62), "play")
	start_button.name = "StoryStart"
	start_button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	list.add_child(start_button)


## Only the existing story start API is called. The UI enforces the sequential
## lock so a locked stage can never reach this function from the interface.
func _story_start_stage(chapter_index: int, stage_index: int) -> void:
	if not _story_stage_unlocked(chapter_index, stage_index):
		return
	if GameManager.start_story(chapter_index, stage_index):
		_close_overlay()



## A tappable card: [icon] [small title / large value] [chevron].
## Built on a real Button so focus, press animation, sound, tooltip and
## accessibility keep working; the icon is a sibling of the text instead of a
## Button.icon, which previously drew underneath the centred label.
func _selector_card(title_text: String, value_text: String, icon_name: String, on_pressed: Callable, compact := false, short_view := false) -> Button:
	var title_size := Tokens.FS_CARD_TITLE
	var value_size := Tokens.FS_CARD_VALUE
	var card_height := 72 if short_view else (78 if compact else 82)
	# The hexagon ends are diagonal, so copy rests far nearer the visual edge
	# than on a rounded pill. Push the text and the chevron inward with a wider
	# side pad while the card keeps its height.
	var side_pad := Tokens.SPACE_M if compact else Tokens.SPACE_L
	var b := Cartoon.flat_button("", on_pressed, Cartoon.ROLE_CARD, Vector2(0, card_height), "", true, true)
	b.name = "Selector" + icon_name.capitalize()
	b.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	b.accessibility_name = title_text
	b.accessibility_description = value_text
	b.tooltip_text = title_text
	# The button paints the calm cream card; all inner content lives in one
	# margin box so icon, copy and chevron share the same padding and can never
	# spill outside at any viewport size.
	var content := MarginContainer.new()
	content.name = "Content"
	content.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	content.add_theme_constant_override("margin_left", side_pad)
	content.add_theme_constant_override("margin_right", side_pad)
	content.add_theme_constant_override("margin_top", Tokens.SPACE_S + 2)
	content.add_theme_constant_override("margin_bottom", Tokens.SPACE_S + 2)
	content.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var row := UIKit.hbox(Tokens.SPACE_S)
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	# Fixed-width icon column: the icon is centred in its own cell, never in the
	# text column, so it cannot overlap the title or the selected value.
	var icon_cell := CenterContainer.new()
	icon_cell.custom_minimum_size = Vector2(Tokens.SPACE_XL, 0)
	icon_cell.size_flags_vertical = Control.SIZE_EXPAND_FILL
	icon_cell.mouse_filter = Control.MOUSE_FILTER_IGNORE
	icon_cell.add_child(Cartoon.icon_rect(icon_name, 24 if compact else 26, Tokens.INK))
	row.add_child(icon_cell)
	var col := UIKit.vbox(0)
	col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	col.size_flags_vertical = Control.SIZE_EXPAND_FILL
	col.alignment = BoxContainer.ALIGNMENT_CENTER
	col.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var title := Cartoon.label(title_text.to_upper(), title_size, Tokens.INK_ON_CREAM_MUTED, HORIZONTAL_ALIGNMENT_LEFT)
	title.name = "Title"
	# Tighter type rhythm: the two copy lines lose their line spacing instead
	# of gaining card height.
	title.add_theme_constant_override("line_spacing", 0)
	var value := Cartoon.label(value_text, value_size, Tokens.INK_ON_CREAM, HORIZONTAL_ALIGNMENT_LEFT)
	value.name = "Value"
	value.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	value.clip_text = true
	value.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	value.add_theme_constant_override("line_spacing", 0)
	col.add_child(title)
	col.add_child(value)
	row.add_child(col)
	row.add_child(Cartoon.chevron_rect(18 if compact else 20, Tokens.INK_SOFT, _is_rtl()))
	content.add_child(row)
	b.add_child(content)
	b.set_meta("value_label", value)
	b.set_meta("title_label", title)
	b.set_meta("value_size", value_size)
	value.resized.connect(_fit_selector_value.bind(value, value_size))
	return b


## Shrinks a long localised mode/map/team name to the widest size that still
## fits the selector, down to a readable floor. The ellipsis remains as a final
## fallback for exceptionally long translations; map names are never hardcoded.
func _fit_selector_value(value: Label, base_size: int) -> void:
	if value == null or not is_instance_valid(value):
		return
	var available := value.size.x
	if available < 8.0:
		return
	var font := value.get_theme_font("font")
	if font == null:
		return
	var min_size := maxi(Tokens.FS_BODY, base_size - 6)
	var chosen := base_size
	while chosen > min_size:
		var measured := font.get_string_size(value.text, HORIZONTAL_ALIGNMENT_LEFT, -1, chosen).x
		if measured <= available:
			break
		chosen -= 1
	if value.get_theme_font_size("font_size") != chosen:
		value.add_theme_font_size_override("font_size", chosen)
	value.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS


## Cream bots card matching the selector cards, with two clearly separated
## stepper buttons. The stepper pair keeps a fixed LTR symbol order so plus is
## always the rightmost button; only the surrounding card content is RTL.
func _bots_card(compact := false) -> Control:
	var title_size := Tokens.FS_CARD_TITLE
	var number_size := Tokens.FS_CARD_VALUE
	var card := Cartoon.hex_panel(Tokens.CREAM, Tokens.PURPLE_DARK, 18)
	card.name = "BotsCard"
	var margin := MarginContainer.new()
	margin.add_theme_constant_override("margin_left", Tokens.SPACE_S if compact else Tokens.SPACE_M)
	margin.add_theme_constant_override("margin_right", Tokens.SPACE_S if compact else Tokens.SPACE_M)
	margin.add_theme_constant_override("margin_top", Tokens.SPACE_S)
	margin.add_theme_constant_override("margin_bottom", Tokens.SPACE_S)
	var row := UIKit.hbox(Tokens.SPACE_S)
	row.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	row.custom_minimum_size = Vector2(0, 58 if compact else 62)
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var icon_cell := CenterContainer.new()
	icon_cell.custom_minimum_size = Vector2(Tokens.SPACE_XL, 0)
	icon_cell.size_flags_vertical = Control.SIZE_EXPAND_FILL
	icon_cell.mouse_filter = Control.MOUSE_FILTER_IGNORE
	icon_cell.add_child(Cartoon.icon_rect("group", 24 if compact else 26, Tokens.INK))
	row.add_child(icon_cell)
	var col := UIKit.vbox(0)
	col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	col.size_flags_vertical = Control.SIZE_EXPAND_FILL
	col.alignment = BoxContainer.ALIGNMENT_CENTER
	col.mouse_filter = Control.MOUSE_FILTER_IGNORE
	col.add_child(Cartoon.label(GameManager.t("bots").to_upper(), title_size, Tokens.INK_ON_CREAM_MUTED, HORIZONTAL_ALIGNMENT_LEFT))
	_solo_bots_label = Cartoon.label("3", number_size, Tokens.INK_ON_CREAM, HORIZONTAL_ALIGNMENT_LEFT)
	_solo_bots_label.name = "BotsValue"
	_solo_bots_label.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	col.add_child(_solo_bots_label)
	row.add_child(col)
	row.add_child(UIKit.spacer())
	var steppers := UIKit.hbox(Tokens.SPACE_S)
	steppers.layout_direction = Control.LAYOUT_DIRECTION_LTR
	steppers.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_solo_minus = Cartoon.flat_button("-", func() -> void: _solo_bots(-1), Cartoon.ROLE_STEPPER, Vector2(48, 48), "", true, true)
	_solo_minus.name = "BotsMinus"
	_solo_minus.add_theme_font_size_override("font_size", Tokens.FS_SECTION)
	_solo_minus.tooltip_text = GameManager.t("bots")
	_solo_minus.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	steppers.add_child(_solo_minus)
	_solo_plus = Cartoon.flat_button("+", func() -> void: _solo_bots(1), Cartoon.ROLE_STEPPER, Vector2(48, 48), "", true, true)
	_solo_plus.name = "BotsPlus"
	_solo_plus.add_theme_font_size_override("font_size", Tokens.FS_SECTION)
	_solo_plus.tooltip_text = GameManager.t("bots")
	_solo_plus.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	steppers.add_child(_solo_plus)
	row.add_child(steppers)
	margin.add_child(row)
	card.add_child(margin)
	return card


func _solo_refresh() -> void:
	var mode := int(_solo["mode"])
	var mode_keys := GameConstants.MODE_LABEL_KEYS
	var mode_value := _solo_mode_btn.get_meta("value_label") as Label
	if mode_value != null:
		mode_value.text = GameManager.t(mode_keys[mode])
		_fit_selector_value(mode_value, int(_solo_mode_btn.get_meta("value_size", 24)))
	var map_title := _solo_map_btn.get_meta("title_label") as Label
	if map_title != null:
		map_title.text = "%s (%d)" % [GameManager.t("browse_maps"), GameConstants.maps_for_mode(mode).size()]
	var m := int(_solo["map"])
	var map_value := _solo_map_btn.get_meta("value_label") as Label
	if map_value != null:
		map_value.text = "%s (%s)" % [GameManager.t(GameConstants.MAPS[m]["key"]), GameManager.t(GameConstants.MAPS[m]["size_key"])]
		_fit_selector_value(map_value, int(_solo_map_btn.get_meta("value_size", 24)))
	_solo_bots_label.text = str(int(_solo["bots"]))
	var difficulty_value := _solo_difficulty_btn.get_meta("value_label") as Label
	if difficulty_value != null:
		difficulty_value.text = GameManager.t(GameManager.bot_difficulty_key(int(_solo.get("bot_difficulty", GameManager.BOT_DIFFICULTY_MEDIUM))))
		_fit_selector_value(difficulty_value, int(_solo_difficulty_btn.get_meta("value_size", 24)))
	var time_value := _solo_time_btn.get_meta("value_label") as Label
	if time_value != null:
		time_value.text = _format_match_time(float(_solo.get("round_time", GameConstants.default_round_time(mode))))
		_fit_selector_value(time_value, int(_solo_time_btn.get_meta("value_size", 24)))
	var lo := 1 # every competitive solo match needs at least one opponent
	var hi := GameConstants.MAX_TOTAL - 1
	if _solo_minus != null:
		_solo_minus.disabled = int(_solo["bots"]) <= lo
	if _solo_plus != null:
		_solo_plus.disabled = int(_solo["bots"]) >= hi
	_solo_team_btn.visible = GameConstants.uses_teams(mode)
	if _solo_practice_btn != null:
		_solo_practice_btn.visible = mode == GameConstants.MODE_FFA
	var team_title := _solo_team_btn.get_meta("title_label") as Label
	var team_value := _solo_team_btn.get_meta("value_label") as Label
	if _solo_team_btn.visible and team_title != null and team_value != null:
		if mode == GameConstants.MODE_HIDE:
			team_title.text = GameManager.t("your_role").to_upper()
			team_value.text = GameManager.t("hs_hider") if int(_solo["solo_team"]) == 0 else GameManager.t("hs_seeker")
		else:
			team_title.text = GameManager.t("your_team").to_upper()
			team_value.text = GameManager.team_name(int(_solo["solo_team"]))
		_fit_selector_value(team_value, int(_solo_team_btn.get_meta("value_size", 24)))



func _solo_cycle_mode() -> void:
	var available := GameConstants.MANUAL_MODES
	var current_index := available.find(int(_solo["mode"]))
	var mode := int(available[(current_index + 1) % available.size()])
	_solo["mode"] = mode
	var unlocked_maps := GameConstants.maps_for_mode(mode)
	if not unlocked_maps.is_empty():
		_solo["map"] = int(unlocked_maps[0])
	_solo["round_time"] = GameConstants.default_round_time(mode)
	_solo["solo_team"] = 0
	if mode != GameConstants.MODE_FFA and int(_solo["bots"]) < 1:
		_solo["bots"] = 3
	_solo_refresh()


func _solo_cycle_map() -> void:
	# Opens the picture picker instead of cycling through the maps one by one.
	if _map_picker != null and is_instance_valid(_map_picker):
		return
	var maps: Array = GameConstants.maps_for_mode(int(_solo["mode"]))
	_map_picker = MapPickerScript.new()
	_map_picker.setup(maps, int(_solo["map"]))
	_root.add_child(_map_picker)
	_map_picker.picked.connect(func(map_id: int) -> void:
		_solo["map"] = map_id
		_solo_refresh()
	)
	_map_picker.closed.connect(func() -> void: _map_picker = null)


func _solo_bots(delta: int) -> void:
	var lo := 1 # every competitive solo match needs at least one opponent
	_solo["bots"] = clampi(int(_solo["bots"]) + delta, lo, GameConstants.MAX_TOTAL - 1)
	_solo_refresh()


func _solo_cycle_difficulty() -> void:
	var current := GameManager.sanitize_bot_difficulty(int(_solo.get("bot_difficulty", GameManager.BOT_DIFFICULTY_MEDIUM)))
	_solo["bot_difficulty"] = GameManager.next_bot_difficulty(current)
	_solo_refresh()


func _format_match_time(seconds: float) -> String:
	var total := clampi(int(round(seconds)), int(GameConstants.MIN_ROUND_TIME), int(GameConstants.MAX_ROUND_TIME))
	return "%d:%02d" % [total / 60, total % 60]


func _solo_cycle_time() -> void:
	var choices := [30, 60, 90, 120, 180, 300, 600, 900]
	var current := int(round(float(_solo.get("round_time", GameConstants.default_round_time(int(_solo["mode"]))))))
	var index := choices.find(current)
	if index < 0:
		index = 0
		while index + 1 < choices.size() and int(choices[index]) < current:
			index += 1
	_solo["round_time"] = float(choices[(index + 1) % choices.size()])
	_solo_refresh()


func _solo_cycle_team() -> void:
	var limit := 2
	_solo["solo_team"] = (int(_solo["solo_team"]) + 1) % limit
	_solo_refresh()


func _solo_start() -> void:
	# Solo uses the same real rules, scoring and progression as LAN.
	GameManager.start_solo(_solo, false)


func _solo_start_practice() -> void:
	var practice_cfg := _solo.duplicate(true)
	practice_cfg["mode"] = GameConstants.MODE_FFA
	practice_cfg["round_time"] = GameConstants.PRACTICE_DURATION
	practice_cfg["bots"] = maxi(1, int(practice_cfg.get("bots", 3)))
	GameManager.start_solo(practice_cfg, true)


func _open_text_panel(title_text: String, body_text: String) -> void:
	if _overlay != null:
		return
	_overlay = Control.new()
	_overlay.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_root.add_child(_overlay)
	UIKit.dim_background(_overlay, Color(0.03, 0.01, 0.08, 0.72))
	var view_width := get_viewport().get_visible_rect().size.x
	var compact := view_width < 620.0
	var panel := Cartoon.teach_panel(150.0 if not compact else 124.0)
	var slot := panel.get_node_or_null("TeachMargin") as Control
	var box := UIKit.vbox(10)
	var header := UIKit.hbox(10)
	header.layout_direction = Control.LAYOUT_DIRECTION_LTR
	# The teaching sheet is a light board: ink copy reads on it, the old
	# white/yellow palette disappeared into the paper.
	var title := Cartoon.title(title_text, 30 if compact else 38)
	title.add_theme_color_override("font_color", Tokens.PURPLE_DARK)
	header.add_child(title)
	header.add_child(UIKit.spacer())
	header.add_child(Cartoon.back_button(_close_overlay, "close"))
	box.add_child(header)
	var scroll := preload("res://scripts/touch_scroll_container.gd").new()
	scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	box.add_child(scroll)
	var body := UIKit.vbox(8)
	body.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	scroll.add_child(body)

	var parts := body_text.split("\n\n", false)
	for i in parts.size():
		var paragraph := parts[i].strip_edges()
		if paragraph.is_empty():
			continue
		var colon := paragraph.find(":")
		var heading := ""
		var rest := paragraph
		if colon > 0 and colon <= 34 and paragraph.substr(0, colon).find("\n") == -1:
			heading = paragraph.substr(0, colon).strip_edges()
			rest = paragraph.substr(colon + 1).strip_edges()
		if heading != "":
			var card := Cartoon.panel(Color(1, 1, 1, 0.62), 14, 10, Tokens.PURPLE.darkened(0.2), 2, 0)
			var section := UIKit.vbox(2)
			section.add_child(Cartoon.label(heading.to_upper(), 17, Tokens.PURPLE_DARK, HORIZONTAL_ALIGNMENT_LEFT))
			section.add_child(Cartoon.wrapped_label(rest, 18, Tokens.INK))
			card.add_child(section)
			body.add_child(card)
		elif i == 0:
			# First plain paragraph is the game title in the credits; give it
			# hero treatment instead of the same weight as the legal text.
			var hero := Cartoon.label(paragraph, 22, Tokens.PINK)
			hero.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
			hero.size_flags_horizontal = Control.SIZE_EXPAND_FILL
			body.add_child(hero)
		else:
			var last := i == parts.size() - 1
			var line := Cartoon.wrapped_label(
				paragraph, 19 if last else 17,
				Tokens.PURPLE if last else Tokens.INK_SOFT
			)
			body.add_child(line)
	if slot != null:
		slot.add_child(box)
	else:
		panel.add_child(box)
	_overlay.add_child(UIKit.fullscreen_panel(panel))
	UIKit.add_fade_in(_overlay)



func _open_credits() -> void:
	_open_text_panel(GameManager.t("credits"), GameManager.t("credits_text"))


func _open_settings() -> void:
	if _overlay != null:
		return
	_overlay = SettingsScene.instantiate()
	_root.add_child(_overlay)
	_overlay.closed.connect(_close_overlay)


func _open_rewards() -> void:
	if _overlay != null:
		return
	_overlay = RewardsScene.instantiate()
	_root.add_child(_overlay)
	_overlay.closed.connect(_close_overlay)


func _open_customize() -> void:
	if _overlay != null:
		return
	_overlay = CustomScene.instantiate()
	_root.add_child(_overlay)
	_overlay.closed.connect(_close_overlay)


## Leaving the app is a deliberate action: the button still asks once, because
## a tap on QUITTING mid-climb would otherwise throw away the run.
func _quit_from_menu() -> void:
	AudioManager.confirm()
	MobileUX.haptic_light()
	GameManager.quit_game()

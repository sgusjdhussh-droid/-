extends Control
## First-launch quality picker. A compact centred card with only the title and
## the four presets. Choosing a preset applies it and continues straight to the
## loading screen; the full explanation lives under Settings > Graphics.
##
## The picker reappears only when the previous launch crashed before the main
## menu was reached; see scripts/boot.gd.

const UIKit := preload("res://scripts/ui_kit.gd")
const Cartoon := preload("res://scripts/cartoon_ui.gd")
const Tokens := preload("res://scripts/ui_tokens.gd")

const LOADING_SCENE := "res://scenes/ui/loading_screen.tscn"
const OPTION_IDS: Array[int] = [
	4, # SettingsManager.PRESET_POTATO
	0, # SettingsManager.PRESET_LOW
	1, # SettingsManager.PRESET_MEDIUM
	2, # SettingsManager.PRESET_HIGH
]
const OPTION_NAME_KEYS: Array[String] = ["potato", "low", "medium", "high"]

var _card: PanelContainer
var _title: Label
var _grid: GridContainer
var _option_buttons: Array[Button] = []
var _selected := SettingsManager.PRESET_MEDIUM
var _chosen_once := false


func _ready() -> void:
	layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	_build()
	_pick_initial()
	get_viewport().size_changed.connect(_apply_layout)
	_apply_layout()
	# Wait for the centered card's first real layout before animating it; the
	# slide must start from its final position, not from the container's (0,0).
	_card.modulate.a = 0.0
	_play_entrance.call_deferred()


func _play_entrance() -> void:
	await get_tree().process_frame
	if _card != null and is_instance_valid(_card):
		UIKit.add_fade_in(_card)


func _build() -> void:
	var background := ColorRect.new()
	background.name = "SolidBackground"
	background.color = Tokens.PURPLE_DARK
	background.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	background.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(background)

	_card = Cartoon.panel(
		Tokens.PURPLE_PANEL,
		Tokens.RADIUS_PANEL,
		Tokens.SPACE_L,
		Tokens.YELLOW,
		Tokens.BORDER_MEDIUM,
		Tokens.SHADOW_PANEL,
		Tokens.SHADOW_COLOR,
		Vector2(0, 7)
	)
	_card.name = "QualityCard"
	var center := UIKit.centered(_card, Vector2(480, 0))
	center.name = "QualityCenter"
	add_child(center)

	var column := UIKit.vbox(Tokens.SPACE_M)
	_card.add_child(column)

	_title = Cartoon.title(GameManager.t("quality_title"), Tokens.FS_SCREEN_TITLE)
	_title.name = "QualityTitle"
	_title.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	_title.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	_title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	column.add_child(_title)

	_grid = GridContainer.new()
	_grid.name = "QualityOptions"
	_grid.columns = 2
	_grid.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_grid.add_theme_constant_override("h_separation", Tokens.SPACE_S + 2)
	_grid.add_theme_constant_override("v_separation", Tokens.SPACE_S + 2)
	column.add_child(_grid)

	for i in OPTION_IDS.size():
		var preset: int = OPTION_IDS[i]
		var button := Cartoon.flat_button(
			GameManager.t(OPTION_NAME_KEYS[i]),
			func() -> void: _choose(preset),
			Cartoon.ROLE_CREAM,
			Vector2(0, 58)
		)
		button.name = "Quality_%d" % preset
		button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		button.size_flags_vertical = Control.SIZE_EXPAND_FILL
		button.focus_mode = Control.FOCUS_ALL
		_grid.add_child(button)
		_option_buttons.append(button)


func _pick_initial() -> void:
	var current := int(SettingsManager.get_setting("graphics_preset"))
	_selected = current if OPTION_IDS.has(current) else SettingsManager.PRESET_MEDIUM
	if not bool(SettingsManager.get_setting("quality_chosen")) and SettingsManager.is_mobile():
		_selected = SettingsManager.PRESET_LOW
	# Desktop/gamepad: focus the saved preset so Enter applies it immediately.
	if not SettingsManager.is_mobile():
		var index := OPTION_IDS.find(_selected)
		if index >= 0 and index < _option_buttons.size():
			_option_buttons[index].call_deferred("grab_focus")


func _choose(preset: int) -> void:
	if _chosen_once:
		return
	_chosen_once = true
	_selected = preset
	for button in _option_buttons:
		button.disabled = true
	# apply_preset saves the four graphics values; the onboarding flag is the
	# second write so a crash between them can only repeat the picker.
	SettingsManager.apply_preset(_selected)
	SettingsManager.set_setting("quality_chosen", true, true)
	GameManager.go_to_scene(LOADING_SCENE)


func _apply_layout() -> void:
	if _card == null or _title == null:
		return
	var view := get_viewport().get_visible_rect().size
	var compact := view.x < 560.0 or view.y < 480.0
	# Keep the title on one line while it can still read comfortably; the card
	# is capped at 480 px and UIKit.centered applies the phone-safe width.
	var card_width := minf(480.0, view.x - 28.0)
	var available := maxf(120.0, card_width - 48.0)
	var title_size := Tokens.FS_SCREEN_TITLE - 2
	var title_font: Font = _title.get_theme_font("font")
	if title_font == null:
		title_font = ThemeDB.fallback_font
	while title_size > 18 and title_font.get_string_size(_title.text, HORIZONTAL_ALIGNMENT_LEFT, -1, title_size).x > available:
		title_size -= 1
	_title.add_theme_font_size_override("font_size", title_size)
	for button in _option_buttons:
		button.custom_minimum_size.y = 52.0 if compact else 58.0

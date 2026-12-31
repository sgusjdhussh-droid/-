extends CanvasLayer

const COUNTER_FONT := preload("res://assets/fonts/game_font.tres")
## In-match HUD: timer, alive / out counters, status messages, elimination feed,
## compact ranking list, pause menu and the results screen hook.
## Layout keeps the bottom corners free for the joystick and action buttons.

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const UIKit := preload("res://scripts/ui_kit.gd")
const MobileUX := preload("res://scripts/mobile_ux.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const PropsLib := preload("res://scripts/props.gd")
const ResultsScene := preload("res://scenes/ui/results_screen.tscn")
const SettingsScene := preload("res://scenes/ui/settings_menu.tscn")
const HUD_VIVID_SHADER := preload("res://assets/shaders/hud_vivid.gdshader")
const ICON_MIC := preload("res://assets/icons/mic.svg")
const ICON_MIC_OFF := preload("res://assets/icons/mic_off.svg")
const ICON_GROUP := preload("res://assets/icons/group.svg")
const ICON_SPEAKER := preload("res://assets/icons/speaker.svg")
const ICON_SPEAKER_OFF := preload("res://assets/icons/speaker_off.svg")

var round_manager: Node = null
var touch_controls: Control = null

var _timer_label: Label
var _go_icon: TextureRect
var _go_tween: Tween
var _player_card_texture: Texture2D
var _vivid_material: ShaderMaterial
var _alive_label: Label
var _out_label: Label
var _counter_holder: Control
var _counter_bg: Panel
var _center_label: Label
var _sub_label: Label
var _feed: VBoxContainer
var _ranking: VBoxContainer
var _pause_menu: Control
var _results: Control = null
var _settings_overlay: Control = null
var _center_tween: Tween = null
var _paused := false
var _ended := false
var _mic_button: Button
var _chan_button: Button
var _friends_audio_button: Button
var _game_audio_button: TextureButton  # Animated texture button for music
var _audio_menu: Control
var _game_audio_muted := false
var _pause_button: TextureButton  # Animated texture button for pause
var _blind: ColorRect
var _hs_label: Label
var _hs_panel: PanelContainer
var _disguise_button: Button
var _disguise_overlay: Control = null
var _announce_queue: Array = []
var _announce_active := false
var _announce_until := 0
var _refresh_t := 0.0
var _anim_timer := 0.0
var _timer_secs: int = -1       # _on_timer: skip identical text/color writes
var _timer_flash: int = -1
var _hs_sig := ""               # hide/seek countdown label: last applied key|seconds
var _voice_sig := ""            # voice row: last applied signature (icons, tooltips, modulates)
var _audio_sig := ""            # friends/game audio buttons: last applied signature
var _rank_sig := ""             # ranking cards: rebuild only when player/score state changes
var _anim_frame := 0
const ANIM_FRAME_TIME := 0.5
var _pause_texes: Array[Texture2D] = []
var _music_texes: Array[Texture2D] = []


func _ready() -> void:
	process_mode = Node.PROCESS_MODE_ALWAYS
	layer = 10
	touch_controls = $Mobile_Controls
	_build()


func bind(rm: Node) -> void:
	round_manager = rm
	rm.state_changed.connect(_on_state_changed)
	rm.timer_updated.connect(_on_timer)
	rm.player_eliminated.connect(_on_eliminated)
	rm.round_ended.connect(_on_round_ended)
	rm.announce.connect(show_center_text)
	rm.local_player_eliminated.connect(_on_local_eliminated)
	rm.players_changed.connect(_refresh_ranking)
	rm.knockout_scored.connect(_on_knockout)


func _unhandled_input(event: InputEvent) -> void:
	if event.is_action_pressed("pause") and not _ended:
		_toggle_pause(not _paused)
		get_viewport().set_input_as_handled()


# ---------------------------------------------------------------------------
# Building

func _build() -> void:
	_player_card_texture = load("res://assets/ui/gameplay/player_card_bg.png")
	_vivid_material = ShaderMaterial.new()
	_vivid_material.shader = HUD_VIVID_SHADER
	var root := Control.new()
	root.name = "Root"
	root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	root.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	add_child(root)
	move_child(root, 0) # keep TouchControls on top for input ordering

	var margin := UIKit.safe_margin_container(get_viewport(), 12)
	root.add_child(margin)

	var column := UIKit.vbox(6)
	column.mouse_filter = Control.MOUSE_FILTER_IGNORE
	margin.add_child(column)

	# --- Top bar
	var top := UIKit.hbox(10)
	top.mouse_filter = Control.MOUSE_FILTER_IGNORE
	column.add_child(top)

	# Keep the counter text at its original size, while shrinking only its
	# purple backing to 30% and making the backing corners square.
	_counter_holder = Control.new()
	_counter_holder.custom_minimum_size = Vector2(230, 56)
	_counter_holder.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_counter_bg = Panel.new()
	_counter_bg.set_anchors_and_offsets_preset(Control.PRESET_CENTER)
	_counter_bg.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_counter_bg.add_theme_stylebox_override("panel", Cartoon.stylebox(Color("#6728a8"), 0, Cartoon.PURPLE_DARK, 3, 0, 4, Color(0.03, 0.01, 0.08, 0.5), Vector2(0, 3)))
	var left_box := UIKit.hbox(14)
	left_box.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	left_box.alignment = BoxContainer.ALIGNMENT_CENTER
	_alive_label = Cartoon.label("", 25, Color("#83f64b"))
	_out_label = Cartoon.label("", 25, Color("#ff75b3"))
	_alive_label.add_theme_font_override("font", COUNTER_FONT)
	_out_label.add_theme_font_override("font", COUNTER_FONT)
	_alive_label.add_theme_color_override("font_outline_color", Cartoon.PURPLE_DARK)
	_out_label.add_theme_color_override("font_outline_color", Cartoon.PURPLE_DARK)
	_alive_label.add_theme_constant_override("outline_size", 5)
	_out_label.add_theme_constant_override("outline_size", 5)
	left_box.add_child(_alive_label)
	left_box.add_child(_out_label)
	_counter_holder.add_child(_counter_bg)
	_counter_holder.add_child(left_box)
	top.add_child(_counter_holder)

	top.add_child(UIKit.spacer())
	var timer_panel := TextureRect.new()
	timer_panel.texture = load("res://assets/ui/gameplay/timer_bg.png")
	timer_panel.material = _vivid_material
	timer_panel.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	timer_panel.stretch_mode = TextureRect.STRETCH_SCALE
	timer_panel.custom_minimum_size = Vector2(230, 82)
	timer_panel.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var timer_box := CenterContainer.new()
	timer_box.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	timer_box.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_timer_label = Cartoon.title("1:30", 48, Cartoon.WHITE)
	_timer_label.add_theme_font_override("font", COUNTER_FONT)
	_timer_label.add_theme_color_override("font_outline_color", Cartoon.PURPLE_DARK)
	_timer_label.add_theme_constant_override("outline_size", 7)
	timer_box.add_child(_timer_label)
	timer_panel.add_child(timer_box)
	top.add_child(timer_panel)
	top.add_child(UIKit.spacer())

	# Load animated textures
	_pause_texes.append(load("res://assets/ui/gameplay/pause_1.png"))
	_pause_texes.append(load("res://assets/ui/gameplay/pause_2.png"))
	_music_texes.append(load("res://assets/ui/gameplay/music_1.png"))
	_music_texes.append(load("res://assets/ui/gameplay/music_2.png"))

	_mic_button = _icon_button("mic", GameManager.t("mic_test"), _on_mic_pressed, Cartoon.STYLE_NORMAL, Vector2(58, 58))
	_mic_button.button_down.connect(func() -> void: VoiceChat.ptt_down = true)
	_mic_button.button_up.connect(func() -> void: VoiceChat.ptt_down = false)
	top.add_child(_mic_button)
	_chan_button = _icon_button("group", GameManager.t("chan_all"), _on_chan_pressed, Cartoon.STYLE_NORMAL, Vector2(58, 58))
	top.add_child(_chan_button)
	_friends_audio_button = _icon_button("speaker", GameManager.t("voice_output_on"), _on_friends_audio_pressed, Cartoon.STYLE_NORMAL, Vector2(58, 58))
	top.add_child(_friends_audio_button)

	# Game audio / music button with animated texture
	_game_audio_button = _animated_texture_button(_music_texes, GameManager.t("game_audio_on"), _on_game_audio_pressed, Vector2(72, 72))
	_game_audio_button.material = _vivid_material
	top.add_child(_game_audio_button)

	# Pause button with animated texture
	_pause_button = _animated_texture_button(_pause_texes, GameManager.t("pause_btn"), func() -> void: _toggle_pause(true), Vector2(88, 88))
	_pause_button.material = _vivid_material
	top.add_child(_pause_button)

	# --- Ranking (top-left, under the counters) + feed
	var under := UIKit.hbox(10)
	under.mouse_filter = Control.MOUSE_FILTER_IGNORE
	column.add_child(under)
	_ranking = UIKit.vbox(2)
	_ranking.mouse_filter = Control.MOUSE_FILTER_IGNORE
	under.add_child(_ranking)
	under.add_child(UIKit.spacer())
	_feed = UIKit.vbox(2)
	_feed.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_feed.alignment = BoxContainer.ALIGNMENT_BEGIN
	under.add_child(_feed)

	# --- Centre messages
	var center := CenterContainer.new()
	center.mouse_filter = Control.MOUSE_FILTER_IGNORE
	center.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	root.add_child(center)
	var cbox := UIKit.vbox(4)
	cbox.mouse_filter = Control.MOUSE_FILTER_IGNORE
	cbox.alignment = BoxContainer.ALIGNMENT_CENTER
	center.add_child(cbox)
	_center_label = Cartoon.title("", 72)
	_center_label.pivot_offset = Vector2.ZERO
	_center_label.modulate.a = 0.0
	cbox.add_child(_center_label)
	_sub_label = Cartoon.label("", 24, Color(1, 1, 1, 0.9))
	_sub_label.add_theme_color_override("font_outline_color", Color(0, 0, 0, 0.6))
	_sub_label.add_theme_constant_override("outline_size", 6)
	_sub_label.visible = false
	cbox.add_child(_sub_label)

	_hs_panel = Cartoon.panel(Color(0.10, 0.04, 0.24, 0.94), 18, 8, Cartoon.YELLOW, 2)
	_hs_panel.name = "HideCountdown"
	_hs_panel.visible = false
	_hs_panel.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_hs_label = Cartoon.label("", 24, Color(1.0, 0.95, 0.5))
	_hs_label.add_theme_font_override("font", COUNTER_FONT)
	_hs_label.add_theme_color_override("font_outline_color", Cartoon.PURPLE_DARK)
	_hs_label.add_theme_constant_override("outline_size", 4)
	_hs_panel.add_child(_hs_label)
	# The hiding countdown belongs under the round timer, not in the centre
	# announcement stack where it used to overlap HIDE!/SEEKERS GO! messages.
	var hs_holder := CenterContainer.new()
	hs_holder.name = "HideCountdownHolder"
	hs_holder.set_anchors_preset(Control.PRESET_TOP_WIDE)
	hs_holder.offset_top = 92
	hs_holder.offset_bottom = 146
	hs_holder.mouse_filter = Control.MOUSE_FILTER_IGNORE
	hs_holder.add_child(_hs_panel)
	root.add_child(hs_holder)

	# Hiders get an explicit, touch-friendly disguise chooser.  The host remains
	# authoritative; this control only submits a requested prop id.
	_disguise_button = Cartoon.button(GameManager.t("disguise_ready"), _open_disguise_chooser,
		Cartoon.STYLE_NORMAL, Vector2(260, 54), "refresh")
	_disguise_button.visible = false
	var disguise_holder := CenterContainer.new()
	disguise_holder.name = "DisguiseChooserHolder"
	disguise_holder.set_anchors_preset(Control.PRESET_TOP_WIDE)
	disguise_holder.offset_top = 150
	disguise_holder.offset_bottom = 212
	disguise_holder.add_child(_disguise_button)
	root.add_child(disguise_holder)
	_go_icon = TextureRect.new()
	_go_icon.texture = load("res://assets/ui/gameplay/go.png")
	_go_icon.material = _vivid_material
	_go_icon.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	_go_icon.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	_go_icon.custom_minimum_size = Vector2(250, 155)
	_go_icon.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_go_icon.visible = false
	var go_center := CenterContainer.new()
	go_center.name = "GoCenter"
	go_center.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	go_center.mouse_filter = Control.MOUSE_FILTER_IGNORE
	go_center.add_child(_go_icon)
	root.add_child(go_center)
	root.move_child(go_center, root.get_child_count() - 1)
	_blind = ColorRect.new()
	_blind.color = Color(0.02, 0.02, 0.05, 0.96)
	_blind.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_blind.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_blind.visible = false
	root.add_child(_blind)
	root.move_child(_blind, 0)

	# --- Pause menu
	_pause_menu = Control.new()
	_pause_menu.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_pause_menu.visible = false
	root.add_child(_pause_menu)
	UIKit.dim_background(_pause_menu)
	var panel := Cartoon.panel()
	# Bottom pins sit ~37 px above the board edge; lift the Leave button clear.
	Cartoon.set_panel_margins(panel, 28, 26, 64, 26)
	var pbox := UIKit.vbox(14)
	pbox.alignment = BoxContainer.ALIGNMENT_CENTER
	pbox.add_child(Cartoon.title(GameManager.t("paused"), 42))
	pbox.add_child(Cartoon.button(GameManager.t("resume"), func() -> void: _toggle_pause(false), Cartoon.STYLE_PRIMARY, Vector2(280, 62), "play"))
	pbox.add_child(Cartoon.button(GameManager.t("settings"), _open_settings, Cartoon.STYLE_NORMAL, Vector2(280, 62), "settings"))
	pbox.add_child(Cartoon.button(GameManager.t("leave_match"), _leave_match, Cartoon.STYLE_DANGER, Vector2(280, 62), "exit"))
	panel.add_child(pbox)
	panel.custom_minimum_size = Vector2(360, 300)
	_pause_menu.add_child(UIKit.centered(panel, Vector2(400, 360)))

	# Keep the match HUD uncluttered: voice channel, friend voice and game audio
	# live in one compact quick panel, while the microphone remains one-tap reachable.
	_audio_menu = Control.new()
	_audio_menu.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_audio_menu.visible = false
	root.add_child(_audio_menu)
	UIKit.dim_background(_audio_menu, Color(0.01, 0.03, 0.1, 0.72))
	var audio_panel := Cartoon.panel()
	Cartoon.set_panel_margins(audio_panel, 28, 26, 64, 26)
	var audio_box := UIKit.vbox(12)
	# Header: title left, close arrow pinned top-right in both languages.
	var audio_head := UIKit.hbox(8)
	audio_head.layout_direction = Control.LAYOUT_DIRECTION_LTR
	var audio_title := Cartoon.title(GameManager.t("audio"), 32)
	audio_title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	audio_head.add_child(audio_title)
	audio_head.add_child(Cartoon.back_button(_toggle_audio_menu, "close"))
	audio_box.add_child(audio_head)
	for audio_control in [_chan_button, _friends_audio_button]:
		top.remove_child(audio_control)
		audio_control.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		audio_box.add_child(audio_control)
	audio_panel.add_child(audio_box)
	audio_panel.custom_minimum_size = Vector2(360, 260)
	_audio_menu.add_child(UIKit.centered(audio_panel, Vector2(400, 340)))


# ---------------------------------------------------------------------------
# Signals from the round manager

func _toggle_audio_menu() -> void:
	if _audio_menu == null:
		return
	var show := not _audio_menu.visible or _audio_menu.mouse_behavior_recursive == Control.MOUSE_BEHAVIOR_DISABLED
	UIKit.show_animated(_audio_menu, show)


func _on_mic_pressed() -> void:
	if bool(SettingsManager.get_setting("voice_open_mic")):
		VoiceChat.toggle_mute()


func _on_chan_pressed() -> void:
	VoiceChat.toggle_team_only()


func _on_friends_audio_pressed() -> void:
	VoiceChat.toggle_voice_output()
	_update_audio_buttons()


func _on_game_audio_pressed() -> void:
	_game_audio_muted = not _game_audio_muted
	for bus_name in ["Music", "SFX"]:
		var idx := AudioServer.get_bus_index(bus_name)
		if idx >= 0:
			AudioServer.set_bus_mute(idx, _game_audio_muted)
	_update_audio_buttons()


func _update_audio_buttons() -> void:
	# Assignments only when something observable changes (mute state, animation
	# frame or language); skips identical texture/icon loads and property writes.
	var lang := str(SettingsManager.get_setting("language"))
	var sig := "%d|%d|%d|%s" % [int(VoiceChat.master_mute), int(_game_audio_muted), _anim_frame, lang]
	if sig == _audio_sig:
		return
	_audio_sig = sig
	if _friends_audio_button != null:
		_friends_audio_button.icon = ICON_SPEAKER_OFF if VoiceChat.master_mute else ICON_SPEAKER
		_friends_audio_button.tooltip_text = GameManager.t("voice_output_off") if VoiceChat.master_mute else GameManager.t("voice_output_on")
		_friends_audio_button.modulate = Color(1.0, 0.55, 0.55) if VoiceChat.master_mute else Color.WHITE
	if _game_audio_button != null:
		# For the animated music button, we update the pressed/hover textures
		_game_audio_button.texture_pressed = _music_texes[_anim_frame]  # same as normal for simplicity
		_game_audio_button.tooltip_text = GameManager.t("game_audio_off") if _game_audio_muted else GameManager.t("game_audio_on")
		_game_audio_button.modulate = Color(1.0, 0.55, 0.55) if _game_audio_muted else Color.WHITE


# Assigns voice-row icons/tooltips/modulates only when an input actually changed.
func _update_voice_buttons() -> void:
	var open_mic := bool(SettingsManager.get_setting("voice_open_mic"))
	var uid := multiplayer.get_unique_id()
	var speaking := VoiceChat.is_speaking(uid)
	var mic_state := 0  # 0 ready, 1 probing permission, 2 denied, 3 muted (open mic), 4 speaking
	if not VoiceChat.mic_ready:
		mic_state = 2 if VoiceChat.permission_denied else 1
	elif VoiceChat.muted and open_mic:
		mic_state = 3
	elif speaking:
		mic_state = 4
	var lang := str(SettingsManager.get_setting("language"))
	var sig := "%d|%d|%d|%s" % [mic_state, int(VoiceChat.team_only), int(speaking), lang]
	if sig == _voice_sig:
		return
	_voice_sig = sig
	match mic_state:
		1:
			_mic_button.icon = ICON_MIC
			_mic_button.tooltip_text = "..."
		2:
			_mic_button.icon = ICON_MIC
			_mic_button.tooltip_text = "X"
		3:
			_mic_button.icon = ICON_MIC_OFF
			_mic_button.tooltip_text = GameManager.t("mic_off_short")
		4:
			_mic_button.icon = ICON_MIC
			_mic_button.tooltip_text = GameManager.t("mic_talk_short")
		_:
			_mic_button.icon = ICON_MIC
			_mic_button.tooltip_text = GameManager.t("mic_short")
	# Modulate follows the same rule as before (independent of the ready states).
	_mic_button.modulate = Color(1, 0.55, 0.55) if (VoiceChat.muted and open_mic) else (Color(0.6, 1, 0.6) if speaking else Color.WHITE)
	_chan_button.icon = ICON_GROUP
	_chan_button.tooltip_text = GameManager.t("chan_team") if VoiceChat.team_only else GameManager.t("chan_all")


func _process(delta: float) -> void:
	if round_manager == null:
		return

	# Animation timer for pause/music buttons (0.5 sec cycle)
	_anim_timer += delta
	if _anim_timer >= ANIM_FRAME_TIME:
		_anim_timer = 0.0
		_anim_frame = 1 - _anim_frame
		if _pause_button != null and _pause_texes.size() >= 2:
			_pause_button.texture_normal = _pause_texes[_anim_frame]
		if _game_audio_button != null and _music_texes.size() >= 2:
			_game_audio_button.texture_normal = _music_texes[_anim_frame]

	# Voice buttons only matter online.
	var online := NetworkManager.online
	_mic_button.visible = online
	_chan_button.visible = online and round_manager.is_team_mode()
	_friends_audio_button.visible = online
	_game_audio_button.visible = true
	if online:
		_update_voice_buttons()
	else:
		_voice_sig = ""
	_update_audio_buttons()
	# Hide and seek: blindfold + countdown while the hiders are hiding
	var hide_left: float = round_manager.hide_time_left()
	var local: Node = round_manager.local_player
	var blind: bool = hide_left > 0.0 and local != null and int(local.role) == GameConstants.HS_ROLE_SEEKER
	_blind.visible = blind
	if hide_left > 0.0 and local != null:
		_hs_panel.visible = true
		var key := "hs_hiding_left" if int(local.role) == GameConstants.HS_ROLE_HIDER else "hs_blind_left"
		var hs_secs := int(ceil(hide_left))
		var hs_sig := "%s|%d|%s" % [key, hs_secs, str(SettingsManager.get_setting("language"))]
		if hs_sig != _hs_sig:
			_hs_sig = hs_sig
			_hs_label.text = GameManager.t(key) % hs_secs
	else:
		_hs_panel.visible = false
		if _hs_sig != "":
			_hs_sig = ""
	_update_disguise_button(local)
	_refresh_t += delta
	if _refresh_t > 0.5:
		_refresh_t = 0.0
		_refresh_ranking()


func _update_disguise_button(local: Node) -> void:
	if _disguise_button == null:
		return
	var active: bool = not _ended and local != null and is_instance_valid(local) and local.is_alive \
		and int(round_manager.mode) == GameConstants.MODE_HIDE \
		and int(round_manager.state) == 2 and int(local.role) == GameConstants.HS_ROLE_HIDER
	_disguise_button.visible = active
	if not active:
		if _disguise_overlay != null and is_instance_valid(_disguise_overlay):
			_close_disguise_chooser()
		return
	var left := float(round_manager.disguise_cooldown_left(int(local.peer_id)))
	_disguise_button.disabled = left > 0.001
	_disguise_button.text = (GameManager.t("disguise_wait") % int(ceil(left))) if left > 0.001 else GameManager.t("disguise_ready")


func _open_disguise_chooser() -> void:
	if _disguise_overlay != null and is_instance_valid(_disguise_overlay):
		return
	if round_manager == null or round_manager.local_player == null:
		return
	var local: Node = round_manager.local_player
	if int(local.role) != GameConstants.HS_ROLE_HIDER or round_manager.disguise_cooldown_left(int(local.peer_id)) > 0.001:
		return
	_disguise_overlay = Control.new()
	_disguise_overlay.name = "DisguiseChooser"
	_disguise_overlay.process_mode = Node.PROCESS_MODE_ALWAYS
	_disguise_overlay.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	add_child(_disguise_overlay)
	UIKit.dim_background(_disguise_overlay, Color(0.02, 0.03, 0.05, 0.82))
	var panel := Cartoon.panel(Cartoon.PURPLE_PANEL, 22, 14)
	var box := UIKit.vbox(10)
	box.add_child(Cartoon.title(GameManager.t("choose_disguise"), 32))
	var scroll := preload("res://scripts/touch_scroll_container.gd").new()
	scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	var grid := GridContainer.new()
	grid.columns = 4 if get_viewport().get_visible_rect().size.x >= 900.0 else 3
	grid.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	grid.add_theme_constant_override("h_separation", 8)
	grid.add_theme_constant_override("v_separation", 8)
	for prop_id in PropsLib.PROP_COUNT:
		var label := GameManager.t(PropsLib.NAME_KEYS[prop_id])
		var button := Cartoon.button(label, _choose_disguise.bind(prop_id), Cartoon.STYLE_NORMAL, Vector2(180, 58))
		button.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		button.add_theme_font_size_override("font_size", 17)
		grid.add_child(button)
	scroll.add_child(grid)
	box.add_child(scroll)
	box.add_child(Cartoon.button(GameManager.t("cancel"), _close_disguise_chooser, Cartoon.STYLE_NORMAL, Vector2(0, 54), "back"))
	panel.add_child(box)
	_disguise_overlay.add_child(UIKit.fullscreen_panel(panel))


func _choose_disguise(prop_id: int) -> void:
	if round_manager != null and round_manager.local_player != null:
		round_manager.request_disguise(round_manager.local_player, prop_id)
	_close_disguise_chooser()


func _close_disguise_chooser() -> void:
	if _disguise_overlay != null and is_instance_valid(_disguise_overlay):
		_disguise_overlay.queue_free()
	_disguise_overlay = null


func _on_state_changed(state: int) -> void:
	_refresh_ranking()
	match state:
		0:
			_sub_label.text = GameManager.t("waiting_players")
			_sub_label.visible = NetworkManager.online
		1:
			_sub_label.visible = false
		2:
			_sub_label.visible = false
			_show_round_goal()
			# Hide-and-seek opens with a role announcement; the GO artwork
			# belongs to the seek phase and only appears once the blindfold ends.
			if round_manager == null or int(round_manager.mode) != GameConstants.MODE_HIDE:
				_play_go_icon()
		_:
			pass


func _show_round_goal() -> void:
	if round_manager == null:
		return
	# The live background match behind the main menu is a silent showcase:
	# its round goal must never pop up as a toast over the menu.
	if bool(GameManager.solo_cfg.get("menu_background", false)):
		return
	var key := "goal_ffa"
	if GameManager.practice_mode:
		key = "goal_practice"
	elif int(round_manager.mode) == GameConstants.MODE_TEAMS:
		key = "goal_teams"
	elif int(round_manager.mode) == GameConstants.MODE_HIDE:
		if round_manager.local_player != null and int(round_manager.local_player.role) == GameConstants.HS_ROLE_SEEKER:
			key = "goal_seeker"
		else:
			key = "goal_hider"
	elif int(round_manager.mode) == GameConstants.MODE_KNOCKOUT:
		GameManager.toast(GameManager.t("goal_ko_target") % round_manager.knockout_target_score(), 3.5)
		return
	elif int(round_manager.mode) == GameConstants.MODE_TRAMPOLINE:
		key = "goal_trampoline"
	elif int(round_manager.mode) == GameConstants.MODE_RACE:
		key = "goal_race"
	GameManager.toast(GameManager.t(key), 3.5)


func _on_timer(remaining: float) -> void:
	var secs := int(ceil(remaining))
	var flash := -1
	if remaining <= 10.0:
		flash = int(remaining * 2.0) % 2
	if secs == _timer_secs and flash == _timer_flash:
		return  # identical label and color; skip the redraw and theme override
	_timer_secs = secs
	_timer_flash = flash
	_timer_label.text = "%d:%02d" % [int(secs / 60.0), secs % 60]
	if remaining <= 10.0:
		var urgent_color := Color(1.0, 0.42, 0.32)
		_timer_label.add_theme_color_override("font_color", urgent_color if MobileUX.should_reduce_motion() or flash == 0 else Color.WHITE)
	else:
		_timer_label.add_theme_color_override("font_color", Color.WHITE)


func _play_go_icon() -> void:
	if _go_icon == null or not is_instance_valid(_go_icon):
		return
	if _go_tween != null and _go_tween.is_valid():
		_go_tween.kill()
	_go_icon.visible = true
	_go_icon.modulate.a = 1.0
	_go_icon.pivot_offset = _go_icon.size * 0.5
	if MobileUX.should_reduce_motion():
		_go_icon.scale = Vector2.ONE
		var static_timer := get_tree().create_timer(0.8)
		static_timer.timeout.connect(func() -> void:
			if is_instance_valid(_go_icon):
				_go_icon.visible = false
		)
		return
	_go_icon.scale = Vector2.ZERO
	_go_tween = create_tween()
	_go_tween.tween_property(_go_icon, "scale", Vector2.ONE * 1.1, 0.28).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	_go_tween.tween_property(_go_icon, "scale", Vector2.ONE, 0.12).set_trans(Tween.TRANS_BOUNCE).set_ease(Tween.EASE_OUT)
	_go_tween.tween_interval(0.45)
	_go_tween.tween_property(_go_icon, "modulate:a", 0.0, 0.2)
	_go_tween.tween_callback(func() -> void: _go_icon.visible = false)


func _on_eliminated(_peer_id: int, player_name: String, _alive_count: int) -> void:
	_add_feed_line(GameManager.t("fell") % player_name)
	_refresh_ranking()


func _on_local_eliminated() -> void:
	show_center_text(GameManager.t("eliminated"), 1.6)
	_sub_label.text = GameManager.t("spectating")
	_sub_label.visible = true
	if touch_controls != null:
		touch_controls.set_enabled(false)


func _on_round_ended(results: Array, headline: String) -> void:
	_ended = true
	_sub_label.visible = false
	_hs_panel.visible = false
	GameManager.clear_toasts()
	_announce_queue.clear()
	_announce_active = false
	if _center_tween != null and _center_tween.is_valid():
		_center_tween.kill()
	_center_label.modulate.a = 0.0
	if touch_controls != null:
		touch_controls.set_enabled(false)
	_pause_button.visible = false
	if _paused:
		_toggle_pause(false)
	await get_tree().create_timer(1.2).timeout
	if not is_inside_tree():
		return
	_results = ResultsScene.instantiate()
	add_child(_results)
	_results.show_results(results, headline, GameManager.practice_mode)


# ---------------------------------------------------------------------------
# Presentation helpers

func show_center_text(text: String, duration := 1.0) -> void:
	if text == GameManager.t("go"):
		if _go_icon == null or not _go_icon.visible:
			_play_go_icon()
		return
	# A long role/elimination message gets to finish before a shorter one takes
	# over; a more important (longer) call interrupts immediately. Keep only
	# the newest queued message so announcements never pile up.
	var now := Time.get_ticks_msec()
	var remaining_ms := maxi(_announce_until - now, 0)
	if _announce_active and remaining_ms > 120 and int(duration * 1000.0) <= remaining_ms:
		_announce_queue.clear()
		_announce_queue.append({"text": text, "duration": duration})
		return
	_play_center_text(text, duration)


func _play_center_text(text: String, duration: float) -> void:
	_announce_active = true
	_announce_until = Time.get_ticks_msec() + int(maxf(duration, 0.2) * 1000.0)
	_center_label.text = text
	var vw := get_viewport().get_visible_rect().size.x
	_center_label.custom_minimum_size = Vector2(minf(vw * 0.72, 980.0), 0)
	_center_label.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	# Short punchy calls stay huge; sentences like the hide-and-seek role
	# explanation wrap at a readable size instead of covering the ranking.
	var font_size := 68
	if text.length() > 24:
		font_size = 34
	elif text.length() > 12:
		font_size = 46
	_center_label.add_theme_font_size_override("font_size", font_size)
	_center_label.pivot_offset = _center_label.size * 0.5
	if _center_tween != null and _center_tween.is_valid():
		_center_tween.kill()
	_center_label.modulate.a = 1.0
	_center_tween = create_tween()
	if MobileUX.should_reduce_motion():
		_center_label.scale = Vector2.ONE
		_center_tween.tween_interval(maxf(duration, 0.2))
		_center_tween.tween_callback(func() -> void:
			_center_label.modulate.a = 0.0
			_finish_center_text()
		)
		return
	_center_label.scale = Vector2(1.3, 1.3)
	_center_tween.tween_property(_center_label, "scale", Vector2.ONE, 0.25).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	_center_tween.tween_interval(maxf(duration - 0.25, 0.1))
	_center_tween.tween_property(_center_label, "modulate:a", 0.0, 0.3)
	_center_tween.tween_callback(_finish_center_text)


func _finish_center_text() -> void:
	_announce_active = false
	_announce_until = 0
	if _announce_queue.is_empty():
		return
	var next: Dictionary = _announce_queue.pop_front()
	_play_center_text(str(next.get("text", "")), float(next.get("duration", 1.0)))


func _add_feed_line(text: String) -> void:
	var l := Cartoon.label(text, 20, Color(1, 1, 1, 0.95), HORIZONTAL_ALIGNMENT_RIGHT)
	l.add_theme_color_override("font_outline_color", Color(0, 0, 0, 0.6))
	l.add_theme_constant_override("outline_size", 5)
	_feed.add_child(l)
	while _feed.get_child_count() > 4:
		var first := _feed.get_child(0)
		_feed.remove_child(first)
		first.queue_free()
	var tw := l.create_tween()
	tw.tween_interval(4.0)
	tw.tween_property(l, "modulate:a", 0.0, 0.6)
	tw.tween_callback(l.queue_free)


func _on_knockout(killer_id: int, _victim_id: int, killer_name: String, victim_name: String) -> void:
	if killer_id != 0:
		_add_feed_line(GameManager.t("ko_feed") % [killer_name, victim_name])
	else:
		_add_feed_line(GameManager.t("fell") % victim_name)
	_refresh_ranking()


func _add_rank_card(text: String, accent: Color, font_size := 18, marked := true, speaking := false) -> void:
	var card := TextureRect.new()
	card.texture = _player_card_texture
	card.material = _vivid_material
	card.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	card.stretch_mode = TextureRect.STRETCH_SCALE
	card.custom_minimum_size = Vector2(164, 50)
	card.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var row := UIKit.hbox(5)
	row.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	row.offset_left = 15
	row.offset_right = -9
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.alignment = BoxContainer.ALIGNMENT_CENTER
	if marked:
		var marker := Cartoon.dot_rect(22, accent)
		marker.custom_minimum_size = Vector2(22, 24)
		row.add_child(marker)
	var name_label := Cartoon.label(text, font_size, Cartoon.INK, HORIZONTAL_ALIGNMENT_LEFT)
	name_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	name_label.clip_text = true
	name_label.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	name_label.add_theme_color_override("font_outline_color", Color("#fff7e9"))
	name_label.add_theme_constant_override("outline_size", 1)
	row.add_child(name_label)
	if speaking:
		# Voice indicator is a real SVG icon, never a font glyph (♪ is missing
		# from every bundled font and would render as a tofu box).
		var speaking_icon := Cartoon.icon_rect("mic", 18, accent)
		speaking_icon.name = "SpeakingIcon"
		row.add_child(speaking_icon)
	card.add_child(row)
	_ranking.add_child(card)


func _fit_counter_background() -> void:
	if _counter_holder == null or _counter_bg == null or _alive_label == null or _out_label == null:
		return
	var alive_size := _alive_label.get_combined_minimum_size()
	var out_size := _out_label.get_combined_minimum_size()
	var text_size := Vector2(alive_size.x + out_size.x + 14.0, maxf(alive_size.y, out_size.y))
	var fitted_size := text_size * 1.01
	_counter_holder.custom_minimum_size = fitted_size
	_counter_bg.offset_left = -fitted_size.x * 0.5
	_counter_bg.offset_right = fitted_size.x * 0.5
	_counter_bg.offset_top = -fitted_size.y * 0.5
	_counter_bg.offset_bottom = fitted_size.y * 0.5


## Cheap content signature of the ranking board. When nothing visible changed the
## whole card rebuild (queue_free + recreate) is skipped.
func _ranking_signature() -> String:
	if round_manager == null:
		return ""
	var parts := PackedStringArray()
	if round_manager.is_respawn_score_mode():
		var local_id := -1
		if round_manager.local_player != null and is_instance_valid(round_manager.local_player):
			local_id = int(round_manager.local_player.peer_id)
		parts.append("ko|%d|%d" % [int(round_manager.mode), local_id])
		for e in round_manager.ko_standings():
			var id := int(e["id"])
			parts.append("%d/%d/%d/%d/%d" % [int(e["rank"]), id, int(e["kos"]), int(e["falls"]), int(bool(round_manager.alive.get(id, false)))])
		return ",".join(parts)
	if round_manager.mode == GameConstants.MODE_TRAMPOLINE:
		parts.append("tramp|%d|%d" % [int(round_manager.mode), int(round_manager.trampoline_finished.size())])
		var tramp_ids: Array = round_manager.players.keys()
		tramp_ids.sort()
		var tramp_ranks := {}
		for entry in round_manager.trampoline_standings():
			tramp_ranks[int(entry["id"])] = int(entry["rank"])
		for id in tramp_ids:
			var p: Node = round_manager.players[id]
			if p == null or not is_instance_valid(p):
				continue
			# Rank/checkpoint changes are meaningful; raw distance is not. Avoid
			# rebuilding every mobile HUD card just because a player moved 2 m.
			parts.append("%d/%d/%d/%d" % [int(id), int(round_manager.trampoline_cp.get(id, -1)),
				1 if round_manager.trampoline_finished.has(id) else 0, int(tramp_ranks.get(id, 0))])
		return ",".join(parts)
	var scope := int(round_manager.hider_team()) if round_manager.mode == GameConstants.MODE_HIDE else -1
	parts.append("nko|%d|%d|%d" % [int(round_manager.mode), int(round_manager.is_team_mode()), scope])
	var ids: Array = round_manager.players.keys()
	ids.sort()
	if round_manager.is_team_mode():
		ids.sort_custom(func(x, y) -> bool: return int(round_manager.team_of.get(x, 0)) < int(round_manager.team_of.get(y, 0)))
	for id in ids:
		var p: Node = round_manager.players[id]
		if p == null or not is_instance_valid(p):
			parts.append("x")
			continue
		var tm := int(round_manager.team_of.get(id, 0))
		var speaking_mark := "*" if VoiceChat.is_speaking(int(id)) else ""
		parts.append("%d|%d|%d|%d|%s%s" % [int(id), int(bool(round_manager.alive.get(id, false))), tm, int(p.color_index), str(p.player_name), speaking_mark])
	return ",".join(parts)


## Knockout scoreboard: live ranking by validated knockouts (top 5 plus the local player), mobile sized.
func _refresh_ko_board() -> void:
	var standings: Array = round_manager.ko_standings()
	var local_id := -1
	if round_manager.local_player != null and is_instance_valid(round_manager.local_player):
		local_id = int(round_manager.local_player.peer_id)
	var shown := 0
	for e in standings:
		var id := int(e["id"])
		var p: Node = round_manager.players.get(id)
		if p == null or not is_instance_valid(p):
			continue
		var is_me := id == local_id
		if shown >= 5 and not is_me:
			continue
		shown += 1
		var is_alive: bool = bool(round_manager.alive.get(id, false))
		var color: Color = GameConstants.get_color(p.color_index)
		var text := "%d. %s  %dK / %dF" % [int(e["rank"]), str(p.player_name), int(e["kos"]), int(e["falls"])]
		if is_me:
			text += "  (" + GameManager.t("ko_you_marker") + ")"
		_add_rank_card(text, color if is_alive else Color("#8d8293"), 18 if not is_me else 20, true)
		if is_me:
			_alive_label.text = "%s %d" % [GameManager.t("ko_short"), int(e["kos"])]
			_out_label.text = "%s %d" % [GameManager.t("falls"), int(e["falls"])]
			_out_label.text = "%s #%d" % [GameManager.t("ko_rank_short"), int(e["rank"])]
	_fit_counter_background()


func _refresh_trampoline_board() -> void:
	var standings: Array = round_manager.trampoline_standings()
	var local_id := -1
	if round_manager.local_player != null and is_instance_valid(round_manager.local_player):
		local_id = int(round_manager.local_player.peer_id)
	var shown := 0
	for e in standings:
		var id := int(e["id"])
		var p: Node = round_manager.players.get(id)
		if p == null or not is_instance_valid(p):
			continue
		var is_me := id == local_id
		if shown >= 5 and not is_me:
			continue
		shown += 1
		var color: Color = GameConstants.get_color(p.color_index)
		var text := "%d. %s  %s" % [int(e["rank"]), str(p.player_name), str(e.get("tag", ""))]
		if is_me:
			text += "  (" + GameManager.t("ko_you_marker") + ")"
		_add_rank_card(text, color, 18 if not is_me else 20, true)
		if is_me:
			_alive_label.text = str(e.get("tag", ""))
			# Trampoline recovery is not a fall/KO penalty; keep the counter
			# focused on checkpoint progress and the eventual summit time.
			_out_label.text = ""
	_fit_counter_background()


func _refresh_ranking() -> void:
	if round_manager == null:
		return
	var sig := _ranking_signature()
	if sig == _rank_sig:
		return  # nothing visible changed; keep the existing cards
	_rank_sig = sig
	for c in _ranking.get_children():
		_ranking.remove_child(c)
		c.queue_free()
	if round_manager.mode == GameConstants.MODE_TRAMPOLINE:
		_refresh_trampoline_board()
		return
	if round_manager.is_respawn_score_mode():
		_refresh_ko_board()
		return
	var alive_n := 0
	var total := 0
	var ids: Array = round_manager.players.keys()
	ids.sort()
	if round_manager.is_team_mode():
		ids.sort_custom(func(x, y) -> bool: return int(round_manager.team_of.get(x, 0)) < int(round_manager.team_of.get(y, 0)))
	var last_team := -1
	for id in ids:
		var p: Node = round_manager.players[id]
		if p == null or not is_instance_valid(p):
			continue
		total += 1
		var is_alive: bool = bool(round_manager.alive.get(id, false))
		if is_alive:
			alive_n += 1
		var color: Color = GameConstants.get_color(p.color_index)
		var tm := int(round_manager.team_of.get(id, 0))
		if round_manager.is_team_mode():
			color = GameConstants.team_color(tm)
			if tm != last_team:
				last_team = tm
				var head_text := GameManager.team_name(tm)
				if round_manager.mode == GameConstants.MODE_HIDE:
					head_text = GameManager.t("hs_hiders") if tm == round_manager.hider_team() else GameManager.t("hs_seekers")
				_add_rank_card(head_text, color, 18, false)
		var speaking := VoiceChat.is_speaking(int(id))
		var marker := ""
		if round_manager.is_team_mode() and bool(SettingsManager.get_setting("team_markers")):
			marker = "[%s] " % (GameManager.t("team_marker") % (tm + 1))
		_add_rank_card(marker + str(p.player_name), color if is_alive else Color("#8d8293"), 18, is_alive, speaking)
	_alive_label.text = "%d %s" % [alive_n, GameManager.t("alive")]
	_out_label.text = "%d %s" % [total - alive_n, GameManager.t("out")]
	_fit_counter_background()


# ---------------------------------------------------------------------------
# Pause

func _toggle_pause(show: bool) -> void:
	if _ended and show:
		return
	_paused = show
	UIKit.show_animated(_pause_menu, show)
	if show and _audio_menu != null:
		_audio_menu.visible = false
	if touch_controls != null:
		touch_controls.set_enabled(not show and not (round_manager != null and round_manager.local_player != null and not round_manager.local_player.is_alive))
	if round_manager != null and round_manager.local_player != null:
		round_manager.local_player.set_input_enabled(not show)
	# Only a solo practice game can really freeze the simulation.
	if GameManager.practice_mode:
		get_tree().paused = show
	if _settings_overlay != null and is_instance_valid(_settings_overlay):
		UIKit.dismiss_overlay(_settings_overlay)
		_settings_overlay = null


func _leave_match() -> void:
	get_tree().paused = false
	GameManager.leave_match()


func _open_settings() -> void:
	if _settings_overlay != null and is_instance_valid(_settings_overlay):
		return
	_settings_overlay = SettingsScene.instantiate()
	add_child(_settings_overlay)
	_settings_overlay.closed.connect(func() -> void:
		if _settings_overlay != null and is_instance_valid(_settings_overlay):
			UIKit.dismiss_overlay(_settings_overlay)
		_settings_overlay = null
	)


# --- Local UI builder ---

func _icon_button(icon_name: String, tooltip: String, on_pressed: Callable, style: int, min_size: Vector2) -> Button:
	var b := Cartoon.button("", on_pressed, style, min_size)
	b.icon = load("res://assets/icons/%s.svg" % icon_name)
	b.expand_icon = true
	b.icon_alignment = HORIZONTAL_ALIGNMENT_CENTER
	b.tooltip_text = tooltip
	b.accessibility_name = tooltip
	return b


func _animated_texture_button(textures: Array[Texture2D], tooltip: String, on_pressed: Callable, min_size: Vector2) -> TextureButton:
	var b := TextureButton.new()
	# TextureButton normally reports its source image dimensions as its minimum
	# size. The supplied pause/music art is 485x512 / 256x256, which made the
	# top HBox 512px tall and stretched every sibling panel. Ignore that native
	# size so the explicit HUD target below controls its layout size.
	b.ignore_texture_size = true
	b.custom_minimum_size = min_size
	b.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	b.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	b.texture_normal = textures[0] if textures.size() > 0 else null
	b.texture_hover = textures[1] if textures.size() > 1 else textures[0]
	b.texture_pressed = textures[0] if textures.size() > 0 else null
	b.stretch_mode = TextureButton.STRETCH_KEEP_ASPECT_CENTERED
	b.focus_mode = Control.FOCUS_NONE
	b.mouse_default_cursor_shape = Control.CURSOR_POINTING_HAND
	b.tooltip_text = tooltip
	b.accessibility_name = tooltip
	b.pressed.connect(func() -> void: AudioManager.click())
	b.pressed.connect(on_pressed)
	# Remove default focus style
	b.add_theme_stylebox_override("focus", StyleBoxEmpty.new())
	return b

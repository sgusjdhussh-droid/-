extends Control
## Multiplayer lobby: host / join panel, then the player list with ready states.
## Only the host can start, and only when >= 2 players are connected and all
## clients are ready. All list updates come from NetworkManager (host snapshot).

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const UIKit := preload("res://scripts/ui_kit.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const CustomScene := preload("res://scenes/ui/customization_menu.tscn")
const NetUtils := preload("res://scripts/net_utils.gd")
const LanDiscovery := preload("res://scripts/lan_discovery.gd")
const MapPickerScript := preload("res://scripts/map_picker.gd")

var _connect_panel: Control
var _lobby_panel: Control
var _ip_edit: LineEdit
var _port_edit: LineEdit
var _status_label: Label
var _error_label: Label
var _ip_list_label: Label
var _player_list: VBoxContainer
var _ready_button: Button
var _start_button: Button
var _start_reason: Label
var _host_info_label: Label
var _count_label: Label
var _hint_label: Label
var _is_ready := false
var _overlay: Control = null
var _mode_btn: Button
var _map_btn: Button
var _vote_label: Label
var _map_overlay: Control = null
var _bots_label: Label
var _bots_minus: Button
var _bots_plus: Button
var _difficulty_btn: Button
var _time_label: Label
var _time_minus: Button
var _time_plus: Button
var _voice_btn: Button
var _extra_btn: Button
var _balance_btn: Button
var _mic_btn: Button
var _settings_box: VBoxContainer
var _room_edit: LineEdit
var _max_label: Label
var _max_value: int = GameConstants.MAX_PLAYERS
var _rooms_box: VBoxContainer
var _rooms_status: Label
var _manual_box: Control
var _manual_toggle: Button
var _connect_scroll: ScrollContainer
var _kb_spacer: Control
var _last_kb_height := 0.0
var _status_tick := 0.0
var _host_col: VBoxContainer
var _connect_columns: BoxContainer
var _connect_separator: ColorRect
var _responsive_boxes: Array[BoxContainer] = []
var _title_label: Label
var _header_back: Button
var _header_customize: Button
var _header_spacers: Array[Control] = []


func _ready() -> void:
	layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_build()
	get_viewport().size_changed.connect(_on_viewport_resized)
	_on_viewport_resized()
	# First-frame layout can run before the window/scroll sizes settle, which
	# left the connect panel half-clipped until a manual resize. Re-run the
	# responsive pass (and reset scroll) once layout is real.
	call_deferred("_on_viewport_resized")
	NetworkManager.player_list_changed.connect(_refresh_players)
	NetworkManager.connection_succeeded.connect(_on_connected)
	NetworkManager.connection_failed.connect(_on_failed)
	NetworkManager.status_changed.connect(_on_status)
	NetworkManager.cfg_changed.connect(_refresh_players)
	NetworkManager.discovery.rooms_changed.connect(_rebuild_rooms)
	if NetworkManager.online:
		_show_lobby()
	else:
		_show_connect()


func _exit_tree() -> void:
	_stop_browsing()
	if NetworkManager.discovery != null and NetworkManager.discovery.rooms_changed.is_connected(_rebuild_rooms):
		NetworkManager.discovery.rooms_changed.disconnect(_rebuild_rooms)
	if NetworkManager.player_list_changed.is_connected(_refresh_players):
		NetworkManager.player_list_changed.disconnect(_refresh_players)
	if NetworkManager.connection_succeeded.is_connected(_on_connected):
		NetworkManager.connection_succeeded.disconnect(_on_connected)
	if NetworkManager.connection_failed.is_connected(_on_failed):
		NetworkManager.connection_failed.disconnect(_on_failed)
	if NetworkManager.status_changed.is_connected(_on_status):
		NetworkManager.status_changed.disconnect(_on_status)
	if NetworkManager.cfg_changed.is_connected(_refresh_players):
		NetworkManager.cfg_changed.disconnect(_refresh_players)


# ---------------------------------------------------------------------------
# Building

func _build() -> void:
	UIKit.dim_background(self)
	var margin := UIKit.safe_margin_container(get_viewport(), 14)
	add_child(margin)
	var column := UIKit.vbox(8)
	margin.add_child(column)

	var header := BoxContainer.new()
	header.add_theme_constant_override("separation", 10)
	# Stable LTR header so the return arrow stays in the top-right corner in
	# both languages; labels inside keep their own text direction.
	header.layout_direction = Control.LAYOUT_DIRECTION_LTR
	_responsive_boxes.append(header)
	var spacer_l := UIKit.spacer()
	header.add_child(spacer_l)
	_header_spacers.append(spacer_l)
	_title_label = Cartoon.title(GameManager.t("multiplayer"), 46)
	header.add_child(_title_label)
	var spacer_r := UIKit.spacer()
	header.add_child(spacer_r)
	_header_spacers.append(spacer_r)
	_header_customize = Cartoon.button(GameManager.t("customize"), _open_customize, Cartoon.STYLE_NORMAL, Vector2(250, 68), "customize")
	header.add_child(_header_customize)
	_header_back = Cartoon.back_button(_on_back)
	header.add_child(_header_back)
	column.add_child(header)

	_status_label = Cartoon.label(GameManager.t("not_connected"), 20, Color(1, 1, 1, 0.85))
	var status_row := UIKit.hbox(8)
	status_row.alignment = BoxContainer.ALIGNMENT_CENTER
	status_row.add_child(Cartoon.icon_rect("wifi", 26, Color(1, 1, 1, 0.85)))
	status_row.add_child(_status_label)
	column.add_child(status_row)

	# ---- Connect panel: CREATE ROOM (left) | automatic room list + manual IP fallback (right)
	_connect_panel = Cartoon.panel()
	# The board art has painted pins in its corners; inset the connect forms
	# below/inside them so a heading never collides with a pin.
	Cartoon.set_panel_margins(_connect_panel, 84, 42, 56, 42)
	_connect_panel.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_connect_scroll = preload("res://scripts/touch_scroll_container.gd").new()
	_connect_scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	_connect_scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_connect_panel.add_child(_connect_scroll)
	var cwrap := UIKit.vbox(4)
	cwrap.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_connect_scroll.add_child(cwrap)
	UIKit.pad_scroll(_connect_scroll, 16)
	_connect_columns = BoxContainer.new()
	_connect_columns.add_theme_constant_override("separation", 18)
	cwrap.add_child(_connect_columns)
	_kb_spacer = Control.new()      # grows with the on-screen keyboard so inputs can be scrolled above it
	cwrap.add_child(_kb_spacer)

	_host_col = UIKit.vbox(6)
	var host_col := _host_col
	host_col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	host_col.size_flags_stretch_ratio = 0.8
	host_col.add_child(Cartoon.icon_label(GameManager.t("create_room"), "crown", 22, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT))
	host_col.add_child(Cartoon.icon_label(GameManager.t("room_name"), "edit", 18, Color(1, 1, 1, 0.85), HORIZONTAL_ALIGNMENT_LEFT))
	_room_edit = LineEdit.new()
	_room_edit.theme = Cartoon.theme()
	_room_edit.placeholder_text = NetworkManager.default_room_name()
	_room_edit.max_length = 24
	_room_edit.custom_minimum_size = Vector2(0, 58)
	_room_edit.focus_entered.connect(_on_field_focused.bind(_room_edit))
	host_col.add_child(_room_edit)
	var max_row := UIKit.hbox(8)
	max_row.add_child(Cartoon.icon_label(GameManager.t("max_players"), "group", 18, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_LEFT))
	max_row.add_child(UIKit.spacer())
	max_row.add_child(Cartoon.button("-", func() -> void: _set_max(_max_value - 1), Cartoon.STYLE_NORMAL, Vector2(56, 54)))
	_max_label = Cartoon.label(str(_max_value), 24, Color(1.0, 0.85, 0.12))
	_max_label.custom_minimum_size = Vector2(56, 0)
	max_row.add_child(_max_label)
	max_row.add_child(Cartoon.button("+", func() -> void: _set_max(_max_value + 1), Cartoon.STYLE_NORMAL, Vector2(56, 54)))
	host_col.add_child(max_row)
	host_col.add_child(Cartoon.button(GameManager.t("create_room"), _on_host_pressed, Cartoon.STYLE_PRIMARY, Vector2(0, 62), "plus"))
	# Shareable IP and port share one compact line. Splitting them cost a whole
	# row that pushed the port field under the painted bottom pins.
	var ip_port_row := UIKit.hbox(8)
	_ip_list_label = Cartoon.wrapped_label("", 17, Color(1.0, 0.85, 0.12))
	_ip_list_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	ip_port_row.add_child(_ip_list_label)
	ip_port_row.add_child(Cartoon.icon_label(GameManager.t("port"), "info", 16, Color(1, 1, 1, 0.85), HORIZONTAL_ALIGNMENT_LEFT))
	_port_edit = LineEdit.new()
	_port_edit.layout_direction = Control.LAYOUT_DIRECTION_LTR
	_port_edit.text_direction = Control.TEXT_DIRECTION_LTR
	_port_edit.theme = Cartoon.theme()
	_port_edit.text = str(GameConstants.DEFAULT_PORT)
	_port_edit.placeholder_text = GameManager.t("port")
	_port_edit.tooltip_text = GameManager.t("port")
	_port_edit.max_length = 5
	_port_edit.custom_minimum_size = Vector2(96, 52)
	_port_edit.virtual_keyboard_type = LineEdit.KEYBOARD_TYPE_NUMBER
	_port_edit.text_changed.connect(_on_digits_changed.bind(_port_edit))
	_port_edit.focus_entered.connect(_on_field_focused.bind(_port_edit))
	ip_port_row.add_child(_port_edit)
	host_col.add_child(ip_port_row)
	_refresh_ip_line()
	_connect_columns.add_child(host_col)

	_connect_separator = ColorRect.new()
	_connect_separator.color = Color(1, 1, 1, 0.2)
	_connect_separator.custom_minimum_size = Vector2(2, 0)
	_connect_columns.add_child(_connect_separator)

	var join_col := UIKit.vbox(8)
	join_col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	join_col.add_child(Cartoon.icon_label(GameManager.t("rooms_nearby"), "search", 22, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT))
	_rooms_status = Cartoon.wrapped_label(GameManager.t("searching"), 18, Color(1, 1, 1, 0.8))
	join_col.add_child(_rooms_status)
	_rooms_box = UIKit.vbox(8)
	_rooms_box.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	join_col.add_child(_rooms_box)
	var jrow := UIKit.hbox(8)
	jrow.add_child(Cartoon.button(GameManager.t("refresh"), _on_refresh_pressed, Cartoon.STYLE_NORMAL, Vector2(0, 60), "refresh"))
	jrow.get_child(0).size_flags_horizontal = Control.SIZE_EXPAND_FILL
	join_col.add_child(jrow)
	# Manual IPv4 join = optional fallback, collapsed by default. Auto-discovery
	# covers normal play; the IP form only appears when the player asks for it.
	_manual_toggle = Cartoon.button(GameManager.t("manual_ip"), _on_manual_toggle, Cartoon.STYLE_GHOST, Vector2(0, 54), "pin")
	_manual_toggle.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	join_col.add_child(_manual_toggle)
	var mbox := UIKit.vbox(6)
	_manual_box = mbox
	mbox.visible = false
	mbox.add_child(Cartoon.icon_label(GameManager.t("manual_ip") + " - " + GameManager.t("ip_address"), "pin", 18, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_LEFT))
	_ip_edit = LineEdit.new()
	_ip_edit.layout_direction = Control.LAYOUT_DIRECTION_LTR
	_ip_edit.text_direction = Control.TEXT_DIRECTION_LTR
	_ip_edit.theme = Cartoon.theme()
	_ip_edit.placeholder_text = "192.168.43.1"
	_ip_edit.max_length = 15
	_ip_edit.custom_minimum_size = Vector2(0, 64)
	_ip_edit.virtual_keyboard_type = LineEdit.KEYBOARD_TYPE_NUMBER_DECIMAL
	_ip_edit.text = _load_last_ip()
	_ip_edit.text_changed.connect(_on_digits_changed.bind(_ip_edit))   # Arabic/Persian digits -> ASCII while typing
	_ip_edit.focus_entered.connect(_on_field_focused.bind(_ip_edit))
	mbox.add_child(_ip_edit)
	mbox.add_child(Cartoon.button(GameManager.t("join_game"), _on_join_pressed, Cartoon.STYLE_PRIMARY, Vector2(0, 62), "play"))
	join_col.add_child(mbox)
	_error_label = Cartoon.wrapped_label("", 18, Color(1, 0.7, 0.7))
	join_col.add_child(_error_label)
	_connect_columns.add_child(join_col)
	column.add_child(_connect_panel)

	_hint_label = Cartoon.wrapped_label(GameManager.t("lobby_hint"), 16, Color(1, 1, 1, 0.75))
	_hint_label.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	column.add_child(_hint_label)

	# ---- Lobby panel
	_lobby_panel = Cartoon.panel()
	# Same inset rule as the connect panel: the painted corner pins stay clear
	# of the lobby header and the player list.
	Cartoon.set_panel_margins(_lobby_panel, 80, 40, 60, 40)
	_lobby_panel.size_flags_vertical = Control.SIZE_EXPAND_FILL
	var lbox := UIKit.vbox(10)
	_lobby_panel.add_child(lbox)
	var lhead := UIKit.hbox(10)
	lhead.add_child(Cartoon.icon_rect("group", 30, Cartoon.YELLOW))
	_count_label = Cartoon.label(GameManager.t("players"), 20, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT)
	lhead.add_child(_count_label)
	lhead.add_child(UIKit.spacer())
	_host_info_label = Cartoon.label("", 20, Color(1.0, 0.85, 0.12))
	lhead.add_child(_host_info_label)
	lbox.add_child(lhead)
	_settings_box = UIKit.vbox(6)
	var row1 := BoxContainer.new()
	row1.add_theme_constant_override("separation", 8)
	_responsive_boxes.append(row1)
	_mode_btn = Cartoon.button("", _on_mode_pressed, Cartoon.STYLE_NORMAL, Vector2(0, 64), "mode")
	_mode_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_mode_btn.add_theme_font_size_override("font_size", 20)
	row1.add_child(_mode_btn)
	_map_btn = Cartoon.button("", _on_map_pressed, Cartoon.STYLE_NORMAL, Vector2(0, 64), "pin")
	_map_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_map_btn.add_theme_font_size_override("font_size", 20)
	row1.add_child(_map_btn)
	_vote_label = Cartoon.label("", 16, Color(1, 0.95, 0.5), HORIZONTAL_ALIGNMENT_LEFT)
	_bots_minus = Cartoon.button("-", func() -> void: NetworkManager.set_cfg_value("bots", int(NetworkManager.cfg.get("bots", 0)) - 1), Cartoon.STYLE_NORMAL, Vector2(56, 54))
	_bots_label = Cartoon.label("", 20, Cartoon.WHITE)
	_bots_label.custom_minimum_size = Vector2(140, 0)
	_bots_plus = Cartoon.button("+", func() -> void: NetworkManager.set_cfg_value("bots", int(NetworkManager.cfg.get("bots", 0)) + 1), Cartoon.STYLE_NORMAL, Vector2(56, 54))
	row1.add_child(_bots_minus)
	row1.add_child(_bots_label)
	row1.add_child(_bots_plus)
	_settings_box.add_child(row1)
	_settings_box.add_child(_vote_label)
	_difficulty_btn = Cartoon.button("", _cycle_bot_difficulty, Cartoon.STYLE_NORMAL, Vector2(0, 56), "target")
	_difficulty_btn.name = "BotDifficulty"
	_difficulty_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_difficulty_btn.add_theme_font_size_override("font_size", 18)
	_settings_box.add_child(_difficulty_btn)
	# Match duration is a first-class room setting for every mode.  Keeping it
	# on its own row avoids squeezing map names on phones.
	var time_row := UIKit.hbox(8)
	time_row.alignment = BoxContainer.ALIGNMENT_CENTER
	_time_minus = Cartoon.button("−", func() -> void: _change_round_time(-30), Cartoon.STYLE_NORMAL, Vector2(58, 52), "")
	_time_label = Cartoon.label("", 19, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_CENTER)
	_time_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_time_plus = Cartoon.button("+", func() -> void: _change_round_time(30), Cartoon.STYLE_NORMAL, Vector2(58, 52), "")
	time_row.add_child(_time_minus)
	time_row.add_child(_time_label)
	time_row.add_child(_time_plus)
	_settings_box.add_child(time_row)
	var row2 := BoxContainer.new()
	row2.add_theme_constant_override("separation", 8)
	_responsive_boxes.append(row2)
	_voice_btn = Cartoon.button("", _on_voice_policy_pressed, Cartoon.STYLE_NORMAL, Vector2(0, 60), "speaker")
	_voice_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_voice_btn.add_theme_font_size_override("font_size", 18)
	row2.add_child(_voice_btn)
	_extra_btn = Cartoon.button("", _on_extra_pressed, Cartoon.STYLE_NORMAL, Vector2(0, 60), "refresh")
	_extra_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_extra_btn.add_theme_font_size_override("font_size", 18)
	row2.add_child(_extra_btn)
	_balance_btn = Cartoon.button(GameManager.t("auto_teams"), func() -> void: NetworkManager.auto_balance_teams(), Cartoon.STYLE_NORMAL, Vector2(0, 60), "dice")
	_balance_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_balance_btn.add_theme_font_size_override("font_size", 18)
	row2.add_child(_balance_btn)
	_mic_btn = Cartoon.button(GameManager.t("mic_test"), _open_mic_test, Cartoon.STYLE_NORMAL, Vector2(0, 60), "mic")
	_mic_btn.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_mic_btn.add_theme_font_size_override("font_size", 18)
	row2.add_child(_mic_btn)
	_settings_box.add_child(row2)
	lbox.add_child(_settings_box)
	var scroll := preload("res://scripts/touch_scroll_container.gd").new()
	scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	lbox.add_child(scroll)
	_player_list = UIKit.vbox(6)
	_player_list.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	scroll.add_child(_player_list)
	var actions := BoxContainer.new()
	actions.add_theme_constant_override("separation", 10)
	actions.alignment = BoxContainer.ALIGNMENT_CENTER
	_responsive_boxes.append(actions)
	_ready_button = Cartoon.button(GameManager.t("ready"), _on_ready_pressed, Cartoon.STYLE_PRIMARY, Vector2(230, 62), "check")
	actions.add_child(_ready_button)
	_start_button = Cartoon.button(GameManager.t("start_match"), _on_start_pressed, Cartoon.STYLE_PRIMARY, Vector2(260, 62), "play")
	actions.add_child(_start_button)
	actions.add_child(Cartoon.button(GameManager.t("leave"), _on_leave_pressed, Cartoon.STYLE_DANGER, Vector2(170, 62), "exit"))
	lbox.add_child(actions)
	# A disabled START button cannot explain itself, so the reason is always
	# visible underneath it for the host.
	_start_reason = Cartoon.wrapped_label("", 16, Color(1, 0.8, 0.45))
	_start_reason.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	_start_reason.visible = false
	lbox.add_child(_start_reason)
	column.add_child(_lobby_panel)


func _relayout_after_show() -> void:
	if not is_inside_tree():
		return
	_on_viewport_resized()
	if _connect_scroll != null and _connect_panel.visible:
		_connect_scroll.scroll_vertical = 0
		_connect_scroll.scroll_horizontal = 0
	if _connect_panel != null:
		_connect_panel.queue_sort()
	if _lobby_panel != null:
		_lobby_panel.queue_sort()


func _on_viewport_resized() -> void:
	if _connect_columns == null:
		return
	var size := get_viewport().get_visible_rect().size
	var compact := size.x < 900.0
	# Only very narrow screens stack headers / button rows; at 800x600 those
	# rows still fit side by side and stacking them wastes the little height.
	var tight := size.x < 700.0 or size.y < 480.0
	_connect_columns.vertical = compact
	if _connect_separator != null:
		_connect_separator.custom_minimum_size = Vector2(0, 2) if compact else Vector2(2, 0)
	for box in _responsive_boxes:
		if is_instance_valid(box):
			box.vertical = tight
	for spacer in _header_spacers:
		if is_instance_valid(spacer):
			spacer.visible = not tight
	if _title_label != null:
		_title_label.add_theme_font_size_override("font_size", 24 if tight else (30 if size.x < 900.0 else 46))
	if _header_back != null:
		# Fixed icon target: the return arrow never stretches with the layout.
		_header_back.custom_minimum_size = Vector2(64, 64)
	if _header_customize != null:
		_header_customize.custom_minimum_size = Vector2(0, 52) if tight else (Vector2(190, 54) if size.x < 900.0 else Vector2(250, 68))
	if _host_col != null:
		_host_col.add_theme_constant_override("separation", 6 if tight else 8)
		for c in _host_col.get_children():
			if c is Label:
				(c as Label).add_theme_font_size_override("font_size", 15 if tight else (17 if size.x < 1200.0 else 18))
			elif c is Button:
				(c as Button).add_theme_font_size_override("font_size", 15 if tight else 17)
			elif c is LineEdit:
				(c as LineEdit).custom_minimum_size.y = 52.0 if tight else 58.0
			elif c is HBoxContainer:
				(c as HBoxContainer).add_theme_constant_override("separation", 6 if tight else 8)
	if _room_edit != null:
		_room_edit.custom_minimum_size.y = 52.0 if tight else 58.0
	if _ip_list_label != null:
		_ip_list_label.add_theme_font_size_override("font_size", 15 if tight else (17 if size.x < 1200.0 else 19))
	if _port_edit != null:
		_port_edit.custom_minimum_size.y = 46.0 if tight else 56.0
	for button in [_ready_button, _start_button]:
		if button != null:
			button.custom_minimum_size.x = 0.0 if compact else (220.0 if button == _ready_button else 260.0)
	var small := size.x < 1200.0
	if _mode_btn != null:
		_mode_btn.add_theme_font_size_override("font_size", 17 if small else 20)
	if _map_btn != null:
		_map_btn.add_theme_font_size_override("font_size", 17 if small else 20)
	if _bots_label != null:
		_bots_label.add_theme_font_size_override("font_size", 17 if small else 20)
	if _time_label != null:
		_time_label.add_theme_font_size_override("font_size", 16 if small else 19)
	if _difficulty_btn != null:
		_difficulty_btn.add_theme_font_size_override("font_size", 16 if small else 18)
	if _host_info_label != null:
		_host_info_label.add_theme_font_size_override("font_size", 16 if small else 20)
	for b in [_voice_btn, _extra_btn, _balance_btn, _mic_btn]:
		if b != null:
			b.add_theme_font_size_override("font_size", 15 if small else 18)
	if _start_reason != null:
		_start_reason.add_theme_font_size_override("font_size", 15 if small else 16)


func _format_local_ips() -> String:
	var ips := NetworkManager.get_local_ips()
	if ips.is_empty():
		return GameManager.t("no_ip")
	var shown: Array = []
	for i in mini(ips.size(), 3):
		shown.append(str(ips[i]))
	return "  |  ".join(shown)


func _refresh_ip_line() -> void:
	if _ip_list_label == null:
		return
	_ip_list_label.text = "%s: %s" % [GameManager.t("ip_address"), _format_local_ips()]


# ---------------------------------------------------------------------------
# Panel switching

func _show_connect() -> void:
	_connect_panel.visible = true
	call_deferred("_relayout_after_show")
	UIKit.add_fade_in(_connect_panel)
	_hint_label.visible = true
	_lobby_panel.visible = false
	_refresh_ip_line()
	_start_browsing()
	_rebuild_rooms()


func _show_lobby() -> void:
	call_deferred("_relayout_after_show")
	_connect_panel.visible = false
	_hint_label.visible = false
	_lobby_panel.visible = true
	UIKit.add_fade_in(_lobby_panel)
	_stop_browsing()
	_is_ready = false
	_refresh_players()


# ---------------------------------------------------------------------------
# Actions

func _on_host_pressed() -> void:
	_error_label.text = ""
	var port := _parse_port()
	if port < 0:
		return
	_stop_browsing()
	var err := NetworkManager.host_game(port, _room_edit.text, _max_value)
	if err != "":
		_error_label.text = err
		_start_browsing()
		return
	if NetworkManager.discovery.mode != LanDiscovery.Mode.ADVERTISE:
		GameManager.toast(GameManager.t("discovery_off"))     # server runs, only auto-discovery is unavailable
	_show_lobby()


## Manual IPv4 fallback.
func _on_join_pressed() -> void:
	_error_label.text = ""
	if NetworkManager.is_busy():
		return
	var port := _parse_port()
	if port < 0:
		return
	var ip := NetUtils.parse_ipv4(_ip_edit.text)
	if ip == "":
		_error_label.text = GameManager.t("invalid_ip")
		return
	_ip_edit.text = ip
	var err := NetworkManager.join_game(ip, port)
	if err != "":
		_error_label.text = err
		return
	_save_last_ip(ip)
	_status_label.text = GameManager.t("connecting")
	_rebuild_rooms()


## One-tap join of a discovered room (no IP typing).
func _on_room_join(room: Dictionary) -> void:
	_error_label.text = ""
	if NetworkManager.is_busy():
		return
	_status_label.text = GameManager.t("connecting")
	NetworkManager.join_room(room)
	_rebuild_rooms()      # greys out the JOIN buttons while connecting


func _on_refresh_pressed() -> void:
	_error_label.text = ""
	NetworkManager.discovery.refresh()
	_rebuild_rooms()


func _on_manual_toggle() -> void:
	if _manual_box == null:
		return
	_manual_box.visible = not _manual_box.visible
	_manual_toggle.text = GameManager.t("manual_ip_hide") if _manual_box.visible else GameManager.t("manual_ip")
	Cartoon.set_icon(_manual_toggle, "close" if _manual_box.visible else "pin")
	if _manual_box.visible:
		_connect_scroll.ensure_control_visible.call_deferred(_manual_box)
	else:
		_error_label.text = ""


func _set_max(v: int) -> void:
	_max_value = clampi(v, GameConstants.MIN_PLAYERS, GameConstants.MAX_PLAYERS)
	_max_label.text = str(_max_value)


## Keeps typed numbers ASCII: Arabic-Indic / Persian digits and Arabic separators are converted on the fly.
func _on_digits_changed(new_text: String, edit: LineEdit) -> void:
	var fixed := NetUtils.normalize_text(new_text)
	if fixed != new_text:
		var col := edit.caret_column
		edit.text = fixed
		edit.caret_column = mini(col, fixed.length())
	if edit == _ip_edit and NetUtils.parse_ipv4(fixed) != "":
		_save_last_ip(NetUtils.parse_ipv4(fixed))      # a valid manual IP is remembered automatically


func _parse_port() -> int:
	var port := NetUtils.parse_port(_port_edit.text)
	if port < 0:
		_error_label.text = GameManager.t("invalid_port")
	return port


func _start_browsing() -> void:
	NetworkManager.discovery.start_browsing()


func _stop_browsing() -> void:
	if NetworkManager.discovery != null and NetworkManager.discovery.mode == LanDiscovery.Mode.BROWSE:
		NetworkManager.discovery.stop()


func _rebuild_rooms() -> void:
	if _rooms_box == null or not is_inside_tree():
		return
	for c in _rooms_box.get_children():
		_rooms_box.remove_child(c)
		c.queue_free()
	var busy := NetworkManager.is_busy()
	var autofilled := false
	for r in NetworkManager.discovery.get_room_list():
		# The manual IP box is filled automatically with the first open room found (no typing needed).
		if not autofilled and not _ip_edit.has_focus() and int(r["players"]) < int(r["max"]) and not bool(r["in_progress"]):
			_ip_edit.text = str(r["ip"])
			autofilled = true
		var full := int(r["players"]) >= int(r["max"])
		var running := bool(r["in_progress"])
		var row := Cartoon.panel(Color(1, 1, 1, 0.10), 14, 8)
		var h := UIKit.hbox(10)
		var info := UIKit.vbox(2)
		info.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		var title := Cartoon.label("%s: %s" % [GameManager.t("room_label"), str(r["room"])], 22, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_LEFT)
		title.clip_text = true
		info.add_child(title)
		var state_text: String = GameManager.t("room_in_progress") if running else (GameManager.t("room_full") if full else GameManager.t("room_open"))
		var state_color := Color(1.0, 0.6, 0.5) if (running or full) else Color(0.55, 1.0, 0.5)
		info.add_child(Cartoon.label(GameManager.t("host_nick") % str(r["host"]), 16, Color(1, 1, 1, 0.8), HORIZONTAL_ALIGNMENT_LEFT))
		var line := UIKit.hbox(10)
		line.add_child(Cartoon.label(GameManager.t("players_count") % [int(r["players"]), int(r["max"])], 18, Color(1.0, 0.85, 0.12), HORIZONTAL_ALIGNMENT_LEFT))
		line.add_child(Cartoon.label(state_text, 16, state_color, HORIZONTAL_ALIGNMENT_LEFT))
		info.add_child(line)
		h.add_child(info)
		var jb := Cartoon.button(GameManager.t("join_btn"), _on_room_join.bind(r.duplicate()), Cartoon.STYLE_PRIMARY, Vector2(140, 62), "play")
		jb.disabled = full or running or busy
		h.add_child(jb)
		row.add_child(h)
		_rooms_box.add_child(row)
	_update_rooms_status()


func _update_rooms_status() -> void:
	if _rooms_status == null:
		return
	if NetworkManager.is_busy():
		_rooms_status.text = GameManager.t("connecting")
	elif NetworkManager.discovery.last_error == "no_network":
		_rooms_status.text = GameManager.t("no_network")
	elif NetworkManager.discovery.rooms.is_empty():
		_rooms_status.text = GameManager.t("searching") + "\n" + GameManager.t("no_rooms_hint")
	else:
		_rooms_status.text = ""


func _on_field_focused(edit: LineEdit) -> void:
	await get_tree().create_timer(0.35).timeout      # let the keyboard animate in first
	if is_instance_valid(edit) and edit.is_inside_tree():
		_connect_scroll.ensure_control_visible(edit)


func _process(delta: float) -> void:
	if _connect_panel == null or not _connect_panel.visible:
		return
	_status_tick += delta
	if _status_tick >= 0.5:
		_status_tick = 0.0
		_update_rooms_status()
	# Reserve space for the Android on-screen keyboard so it never hides the input fields.
	# Only query the keyboard where the display server supports it (desktop/headless print an error every call).
	var kb := 0.0
	if DisplayServer.has_feature(DisplayServer.FEATURE_VIRTUAL_KEYBOARD):
		kb = float(DisplayServer.virtual_keyboard_get_height())
	var win_h := float(DisplayServer.window_get_size().y)
	var h := kb * get_viewport_rect().size.y / win_h if (kb > 0.0 and win_h > 0.0) else 0.0
	if absf(h - _last_kb_height) > 1.0:
		_last_kb_height = h
		_kb_spacer.custom_minimum_size = Vector2(0, h)
		var f := get_viewport().gui_get_focus_owner()
		if h > 0.0 and f is Control and _connect_panel.is_ancestor_of(f):
			_connect_scroll.ensure_control_visible.call_deferred(f)


func _on_ready_pressed() -> void:
	_is_ready = not _is_ready
	NetworkManager.set_ready(_is_ready)
	_refresh_players()


## Localized explanation for a blocked START, or "" when the match can start.
func _start_problem_text() -> String:
	var problem := NetworkManager.start_problem()
	if problem == "":
		return ""
	var msg: String = GameManager.t(problem)
	if problem == "need_players":
		msg = msg % GameConstants.MIN_PLAYERS
	return msg


func _on_start_pressed() -> void:
	if not NetworkManager.is_host:
		GameManager.toast(GameManager.t("host_required"))
		return
	var msg := _start_problem_text()
	if msg != "":
		GameManager.toast(msg)
		return
	NetworkManager.start_match()


func _toggle_peer_mute(id: int) -> void:
	VoiceChat.toggle_peer_mute(id)
	_refresh_players()


func _on_mode_pressed() -> void:
	# Cycle the locally unlocked direct modes, then CLASSIC, then back to the
	# first unlocked mode. Migrated profiles retain the original full cycle.
	var available := GameConstants.MANUAL_MODES
	var in_classic := bool(NetworkManager.cfg.get("classic", false))
	if in_classic:
		NetworkManager.set_cfg_value("classic", false)
		_select_unlocked_lobby_mode(int(available[0]))
		return
	var current_index := available.find(int(NetworkManager.cfg.get("mode", 0)))
	if current_index < 0:
		_select_unlocked_lobby_mode(int(available[0]))
		return
	if current_index + 1 >= available.size():
		NetworkManager.set_cfg_value("classic", true)
		return
	_select_unlocked_lobby_mode(int(available[current_index + 1]))


func _select_unlocked_lobby_mode(mode: int) -> void:
	NetworkManager.set_cfg_value("mode", mode)
	var valid_maps := GameConstants.maps_for_mode(mode)
	if not valid_maps.is_empty() and not valid_maps.has(int(NetworkManager.cfg.get("map", 0))):
		NetworkManager.set_cfg_value("map", int(valid_maps[0]))


func _on_map_pressed() -> void:
	# Opens the picture picker. Everybody (host included) casts one vote; the most voted map is played.
	if _map_overlay != null and is_instance_valid(_map_overlay):
		return
	var maps: Array = GameConstants.maps_for_mode(int(NetworkManager.cfg.get("mode", 0)))
	_map_overlay = MapPickerScript.new()
	_map_overlay.setup(maps, int(NetworkManager.cfg.get("map", 0)))
	add_child(_map_overlay)
	_map_overlay.picked.connect(func(map_id: int) -> void: NetworkManager.cast_map_vote(map_id))
	_map_overlay.closed.connect(func() -> void: _map_overlay = null)


func _format_match_time(seconds: float) -> String:
	var total := clampi(int(round(seconds)), int(GameConstants.MIN_ROUND_TIME), int(GameConstants.MAX_ROUND_TIME))
	return "%d:%02d" % [total / 60, total % 60]


func _cycle_bot_difficulty() -> void:
	var current := GameManager.sanitize_bot_difficulty(int(NetworkManager.cfg.get("bot_difficulty", GameManager.BOT_DIFFICULTY_MEDIUM)))
	NetworkManager.set_cfg_value("bot_difficulty", GameManager.next_bot_difficulty(current))


func _change_round_time(delta: int) -> void:
	var current := int(round(float(NetworkManager.cfg.get("round_time", GameConstants.default_round_time(int(NetworkManager.cfg.get("mode", 0)))))))
	NetworkManager.set_cfg_value("round_time", current + delta)


func _on_voice_policy_pressed() -> void:
	NetworkManager.set_cfg_value("voice_policy", (int(NetworkManager.cfg.get("voice_policy", 0)) + 1) % 3)


func _on_extra_pressed() -> void:
	var mode := int(NetworkManager.cfg.get("mode", 0))
	if mode == GameConstants.MODE_HIDE:
		NetworkManager.set_cfg_value("hider_team", 1 - int(NetworkManager.cfg.get("hider_team", 0)))
	elif mode == GameConstants.MODE_TEAMS:
		var n := int(NetworkManager.cfg.get("team_count", 2)) + 1
		NetworkManager.set_cfg_value("team_count", 2 if n > 4 else n)


func _open_mic_test() -> void:
	if _overlay != null and is_instance_valid(_overlay):
		return
	_overlay = preload("res://scripts/mic_test.gd").new()
	add_child(_overlay)
	_overlay.closed.connect(func() -> void: _overlay = null)


func _on_leave_pressed() -> void:
	NetworkManager.leave()
	_show_connect()


func _on_back() -> void:
	NetworkManager.leave()
	GameManager.go_to_main_menu()


func _open_customize() -> void:
	if _overlay != null and is_instance_valid(_overlay):
		return
	_overlay = CustomScene.instantiate()
	add_child(_overlay)
	_overlay.closed.connect(func() -> void:
		if _overlay != null and is_instance_valid(_overlay):
			_overlay.queue_free()
		_overlay = null
	)


# ---------------------------------------------------------------------------
# Network feedback

func _on_connected() -> void:
	if NetUtils.parse_ipv4(NetworkManager.host_address) != "":
		_save_last_ip(NetworkManager.host_address)     # also remember hosts joined through the room list
		_ip_edit.text = NetworkManager.host_address
	_show_lobby()


func _on_failed(reason: String) -> void:
	_show_connect()
	_rebuild_rooms()
	_error_label.text = reason
	_status_label.text = GameManager.t("not_connected")


func _on_status(text: String) -> void:
	_status_label.text = text


func _refresh_players() -> void:
	if not is_inside_tree():
		return
	if not NetworkManager.online:
		if _lobby_panel.visible:
			_show_connect()
		return
	for c in _player_list.get_children():
		_player_list.remove_child(c)
		c.queue_free()
	var my_id := multiplayer.get_unique_id()
	var ids := NetworkManager.get_sorted_ids()
	var compact := get_viewport().get_visible_rect().size.x < 900.0
	var cfg_mode := int(NetworkManager.cfg.get("mode", 0))
	for id in ids:
		var info: Dictionary = NetworkManager.players[id]
		var row := Cartoon.panel(Color(1, 1, 1, 0.08), 14, 8)
		var swatch := ColorRect.new()
		swatch.color = GameConstants.get_color(int(info.get("color", 0)))
		swatch.custom_minimum_size = Vector2(34, 34)
		swatch.size_flags_vertical = Control.SIZE_SHRINK_CENTER
		var label_text := str(info.get("name", "Player"))
		if int(id) == 1:
			label_text += "  [%s]" % GameManager.t("host")
		if int(id) == my_id:
			label_text += "  (%s)" % GameManager.t("you")
		var name_label := Cartoon.label(label_text, 20 if compact else 22, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_LEFT)
		name_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		name_label.clip_text = true
		var score_label := Cartoon.label("%s: %d" % [GameManager.t("score"), int(info.get("score", 0))], 17 if compact else 18, Color(1, 1, 1, 0.7), HORIZONTAL_ALIGNMENT_LEFT)
		var team_button: Button = null
		if GameConstants.uses_teams(cfg_mode):
			var tm := int(info.get("team", 0))
			var tname := GameManager.team_name(tm)
			if cfg_mode == GameConstants.MODE_HIDE:
				tname = GameManager.t("hs_hiders") if tm == int(NetworkManager.cfg.get("hider_team", 0)) else GameManager.t("hs_seekers")
			team_button = Cartoon.button(tname, func() -> void: NetworkManager.set_team(int(id), int(NetworkManager.players[id].get("team", 0)) + 1), Cartoon.STYLE_NORMAL, Vector2(180 if compact else 190, 52), "flag")
			team_button.add_theme_font_size_override("font_size", 16 if compact else 18)
			team_button.add_theme_color_override("font_color", GameConstants.team_color(tm).lightened(0.3))
			team_button.disabled = not NetworkManager.is_host     # only the host assigns teams
		var mute_button: Button = null
		if int(id) != my_id:
			mute_button = Cartoon.button(GameManager.t("unmute_btn") if VoiceChat.is_peer_muted(int(id)) else GameManager.t("mute_btn"), _toggle_peer_mute.bind(int(id)), Cartoon.STYLE_NORMAL, Vector2(130 if compact else 150, 52), "speaker_off" if VoiceChat.is_peer_muted(int(id)) else "speaker")
			mute_button.add_theme_font_size_override("font_size", 15 if compact else 16)
		var ready_text := GameManager.t("ready") if bool(info.get("ready", false)) else GameManager.t("not_ready")
		var ready_color := Color(0.45, 0.95, 0.4) if bool(info.get("ready", false)) else Color(1, 1, 1, 0.5)
		if int(id) == 1:
			ready_text = GameManager.t("host")
			ready_color = Color(1.0, 0.85, 0.12)
		var ready_icon := "crown" if int(id) == 1 else ("check" if bool(info.get("ready", false)) else "clock")
		var ready_widget := Cartoon.icon_label(ready_text, ready_icon, 18 if compact else 20, ready_color, HORIZONTAL_ALIGNMENT_RIGHT)
		if compact:
			# Two-line card: identity + ready on top, stats and actions below.
			# Keeps every control readable on an 800x600 window without clipping.
			var stack := UIKit.vbox(2)
			var top := UIKit.hbox(10)
			top.add_child(swatch)
			top.add_child(name_label)
			top.add_child(ready_widget)
			stack.add_child(top)
			var bottom := UIKit.hbox(8)
			bottom.add_child(score_label)
			bottom.add_child(UIKit.spacer())
			if team_button != null:
				bottom.add_child(team_button)
			if mute_button != null:
				bottom.add_child(mute_button)
			stack.add_child(bottom)
			row.add_child(stack)
		else:
			var h := UIKit.hbox(12)
			h.add_child(swatch)
			h.add_child(name_label)
			h.add_child(score_label)
			if team_button != null:
				h.add_child(team_button)
			if mute_button != null:
				h.add_child(mute_button)
			h.add_child(ready_widget)
			row.add_child(h)
		_player_list.add_child(row)
	_count_label.text = "%s: %d / %d" % [GameManager.t("players"), ids.size(), int(NetworkManager.cfg.get("max_players", GameConstants.MAX_PLAYERS))]
	_refresh_settings()
	if NetworkManager.is_host:
		_host_info_label.text = "%s: %s  |  %s : %d" % [GameManager.t("room_label"), NetworkManager.room_name, _format_local_ips(), NetworkManager.port]
		_ready_button.visible = false
		_start_button.visible = true
		_start_button.disabled = not NetworkManager.can_start()
		_start_reason.text = _start_problem_text()
		_start_reason.visible = _start_reason.text != ""
	else:
		_host_info_label.text = "%s %s:%d" % [GameManager.t("host"), NetworkManager.host_address, NetworkManager.port]
		_ready_button.visible = true
		_start_button.visible = false
		_start_reason.visible = false
		_ready_button.text = ("✓ " + GameManager.t("ready")) if _is_ready else (GameManager.t("ready") + "?")
		_ready_button.modulate = Color(0.75, 1.0, 0.75) if _is_ready else Color.WHITE


func _refresh_votes(cfg: Dictionary) -> void:
	var tally: Dictionary = cfg.get("vote_tally", {})
	if tally.is_empty():
		_vote_label.text = ""
		return
	var parts: Array[String] = []
	var ids := tally.keys()
	ids.sort_custom(func(a, b) -> bool: return int(tally[a]) > int(tally[b]))
	for m in ids:
		var mid := int(m)
		if mid >= 0 and mid < GameConstants.MAPS.size():
			parts.append("%s x%d" % [GameManager.t(GameConstants.MAPS[mid]["key"]), int(tally[m])])
	_vote_label.text = "%s: %s" % [GameManager.t("map_votes"), " | ".join(parts)]


func _refresh_settings() -> void:
	var cfg: Dictionary = NetworkManager.cfg
	if cfg.is_empty():
		return
	var host := NetworkManager.is_host
	var mode := int(cfg.get("mode", 0))
	var mode_keys := GameConstants.MODE_LABEL_KEYS
	var classic_on := bool(cfg.get("classic", false))
	var mode_key := str(mode_keys[clampi(mode, 0, mode_keys.size() - 1)])
	_mode_btn.text = "%s: %s" % [GameManager.t("mode"), GameManager.t("classic_ranked") if classic_on else GameManager.t(mode_key)]
	var map_id := clampi(int(cfg.get("map", 0)), 0, GameConstants.MAPS.size() - 1)
	_map_btn.text = "%s: %s (%s)" % [GameManager.t("map"), GameManager.t(GameConstants.MAPS[map_id]["key"]), GameManager.t(GameConstants.MAPS[map_id]["size_key"])]
	_bots_label.text = "%s %d" % [GameManager.t("bots"), int(cfg.get("bots", 0))]
	var bot_difficulty := GameManager.sanitize_bot_difficulty(int(cfg.get("bot_difficulty", GameManager.BOT_DIFFICULTY_MEDIUM)))
	_difficulty_btn.text = "%s: %s" % [GameManager.t("bot_difficulty"), GameManager.t(GameManager.bot_difficulty_key(bot_difficulty))]
	var round_time := float(cfg.get("round_time", GameConstants.default_round_time(mode)))
	_time_label.text = "%s: %s" % [GameManager.t("match_time"), _format_match_time(round_time)]
	_time_minus.disabled = not host or round_time <= GameConstants.MIN_ROUND_TIME
	_time_plus.disabled = not host or round_time >= GameConstants.MAX_ROUND_TIME
	var vp_keys := ["voice_choice", "voice_team", "voice_all"]
	_voice_btn.text = "%s: %s" % [GameManager.t("voice"), GameManager.t(vp_keys[int(cfg.get("voice_policy", 0))])]
	if mode == GameConstants.MODE_HIDE:
		_extra_btn.text = GameManager.t("swap_roles")
		_extra_btn.visible = true
	elif mode == GameConstants.MODE_TEAMS:
		_extra_btn.text = "%s: %d" % [GameManager.t("team_count"), int(cfg.get("team_count", 2))]
		_extra_btn.visible = true
	else:
		_extra_btn.visible = false
	_balance_btn.visible = GameConstants.uses_teams(mode)
	for b in [_mode_btn, _bots_minus, _bots_plus, _difficulty_btn, _voice_btn, _extra_btn, _balance_btn]:
		b.disabled = not host      # only the host can change room-wide settings (the host also re-validates)
	_map_btn.disabled = false      # the map is chosen by vote, so every player may open the picker
	if classic_on:
		# The tournament picks maps, bots and times itself.
		_map_btn.disabled = true
		_map_btn.text = GameManager.t("classic_lobby_hint")
		for b in [_bots_minus, _bots_plus, _time_minus, _time_plus, _difficulty_btn, _extra_btn, _balance_btn]:
			b.disabled = true
	_refresh_votes(cfg)


# ---------------------------------------------------------------------------
# Remember the last IP used

func _load_last_ip() -> String:
	var cfg := ConfigFile.new()
	if cfg.load("user://lobby.cfg") == OK:
		return str(cfg.get_value("lobby", "last_ip", ""))
	return ""


func _save_last_ip(ip: String) -> void:
	var cfg := ConfigFile.new()
	cfg.set_value("lobby", "last_ip", ip)
	cfg.save("user://lobby.cfg")
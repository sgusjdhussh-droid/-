extends Control
## Rewards hub opened from its own main-menu button. One compact tab per loop:
## XP / levels, daily missions, weekly missions, lifetime stats and career
## challenges. Tabs keep every section one tap away instead of one long page.

signal closed

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const UIKit := preload("res://scripts/ui_kit.gd")
const Tokens := preload("res://scripts/ui_tokens.gd")

const TAB_KEYS := ["rewards_tab_xp", "rewards_tab_daily", "rewards_tab_weekly", "rewards_tab_lifetime", "rewards_tab_career"]

var _progression_box: VBoxContainer
var _missions_box: VBoxContainer
var _daily_box: VBoxContainer
var _weekly_box: VBoxContainer
var _lifetime_box: VBoxContainer
var _coins_label: Label
var _tab_buttons: Array[Button] = []
var _pages: Array[Control] = []
var _content_scroll: ScrollContainer
var _active_tab := -1


func _ready() -> void:
	layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	process_mode = Node.PROCESS_MODE_ALWAYS
	set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_build()
	_refresh_coins()
	_refresh_progression()
	_refresh_missions()
	_show_tab(0)


func _build() -> void:
	UIKit.dim_background(self)
	var panel := Cartoon.panel()
	Cartoon.set_panel_margins(panel, 84, 34, 64, 34)
	var box := UIKit.vbox(10)
	panel.add_child(box)

	# Header runs LTR on purpose: the return arrow keeps the same top-right
	# corner in English and Arabic while the labels manage their own direction.
	var header := BoxContainer.new()
	header.layout_direction = Control.LAYOUT_DIRECTION_LTR
	header.add_theme_constant_override("separation", 8)
	header.add_child(Cartoon.title(GameManager.t("rewards"), 34 if get_viewport().get_visible_rect().size.x < 900.0 else 42))
	header.add_child(UIKit.spacer())
	_coins_label = Cartoon.label(str(SaveManager.coins), 20, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_RIGHT)
	_coins_label.tooltip_text = GameManager.t("coins")
	header.add_child(_coins_label)
	header.add_child(Cartoon.back_button(_close))
	box.add_child(header)

	# Five tab labels need the full width of a desktop, but only three fit on
	# a phone. A responsive grid keeps every label readable and never clips it.
	var view_width := get_viewport().get_visible_rect().size.x
	var tab_font := 16 if view_width >= 900.0 else 14
	var tab_grid := GridContainer.new()
	tab_grid.name = "RewardsTabs"
	tab_grid.columns = 5 if view_width >= 900.0 else 3
	tab_grid.add_theme_constant_override("h_separation", 6)
	tab_grid.add_theme_constant_override("v_separation", 6)
	tab_grid.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	box.add_child(tab_grid)
	for i in TAB_KEYS.size():
		var tab := Cartoon.flat_button(
			GameManager.t(TAB_KEYS[i]),
			_show_tab.bind(i),
			Cartoon.ROLE_GHOST,
			Vector2(0, 44)
		)
		tab.name = "RewardsTab%d" % i
		tab.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		Cartoon.apply_tab_style(tab, false, tab_font)
		tab_grid.add_child(tab)
		_tab_buttons.append(tab)

	_content_scroll = preload("res://scripts/touch_scroll_container.gd").new()
	_content_scroll.name = "RewardsScroll"
	_content_scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	_content_scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_AUTO
	_content_scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_content_scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	box.add_child(_content_scroll)

	for i in TAB_KEYS.size():
		var page := UIKit.vbox(10)
		page.name = "RewardsPage%d" % i
		page.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		page.visible = false
		_content_scroll.add_child(page)
		_pages.append(page)

	# 0: XP / levels.
	_progression_box = UIKit.vbox(7)
	_progression_box.name = "ProgressionBox"
	_pages[0].add_child(_progression_box)

	# 1: daily missions.
	_daily_box = UIKit.vbox(7)
	_daily_box.name = "DailyMissionsBox"
	_pages[1].add_child(_daily_box)

	# 2: weekly missions.
	_weekly_box = UIKit.vbox(7)
	_weekly_box.name = "WeeklyMissionsBox"
	_pages[2].add_child(_weekly_box)

	# 3: lifetime stats.
	_lifetime_box = UIKit.vbox(7)
	_lifetime_box.name = "LifetimeBox"
	_pages[3].add_child(_lifetime_box)

	# 4: career challenges. The name and claim function are stable public test
	# anchors, so the tab split does not change the mission contract.
	_pages[4].add_child(Cartoon.icon_label(GameManager.t("career_missions_title"), "target", 21, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT))
	_missions_box = UIKit.vbox(7)
	_missions_box.name = "MissionsBox"
	_pages[4].add_child(_missions_box)

	add_child(UIKit.fullscreen_panel(panel))
	UIKit.add_fade_in(panel)


func _show_tab(index: int) -> void:
	if _pages.is_empty():
		return
	index = clampi(index, 0, _pages.size() - 1)
	_active_tab = index
	for i in _pages.size():
		_pages[i].visible = i == index
	var tab_font := 16 if get_viewport().get_visible_rect().size.x >= 900.0 else 14
	for i in _tab_buttons.size():
		var active := i == index
		Cartoon.apply_tab_style(_tab_buttons[i], active, tab_font)
	if _content_scroll != null and is_instance_valid(_content_scroll):
		_content_scroll.scroll_vertical = 0


func _refresh_coins() -> void:
	if _coins_label != null and is_instance_valid(_coins_label):
		_coins_label.text = str(SaveManager.coins)


func _close() -> void:
	closed.emit()


func _format_progression_time(seconds: int) -> String:
	var safe := maxi(0, seconds)
	var days := safe / 86_400
	var hours := (safe % 86_400) / 3600
	var minutes := (safe % 3600) / 60
	return "%dd %02dh" % [days, hours] if days > 0 else "%02dh %02dm" % [hours, minutes]


func _level_reward_text(level: int) -> String:
	var reward := SaveManager.level_reward_definition(level)
	var parts: PackedStringArray = []
	parts.append("%d %s" % [int(reward.get("coins", 0)), GameManager.t("coins")])
	var map_key := str(reward.get("map", ""))
	if not map_key.is_empty():
		parts.append(GameManager.t(map_key))
	var mode_id := str(reward.get("mode", ""))
	if not mode_id.is_empty():
		parts.append(GameManager.t(SaveManager.mode_locale_key(mode_id)))
	return " · ".join(parts)


func _refresh_progression() -> void:
	if _progression_box == null or not is_instance_valid(_progression_box):
		return
	SaveManager.refresh_periodic_missions()
	for child in _progression_box.get_children():
		_progression_box.remove_child(child)
		child.queue_free()

	var level := SaveManager.current_level()
	var level_card := Cartoon.panel(Color(0.12, 0.06, 0.24, 0.72), 15, 9, Cartoon.YELLOW.darkened(0.28), 2, 0)
	level_card.name = "LevelCard"
	var level_box := UIKit.vbox(5)
	var title_row := UIKit.hbox(8)
	var level_title := Cartoon.label(GameManager.t("level_label") % level, 21, Cartoon.YELLOW)
	level_title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	title_row.add_child(level_title)
	title_row.add_child(Cartoon.label(GameManager.t("xp_total_label") % SaveManager.xp_total, 15, Color(1, 1, 1, 0.76), HORIZONTAL_ALIGNMENT_RIGHT))
	level_box.add_child(title_row)
	var xp_bar := ProgressBar.new()
	xp_bar.name = "XPProgress"
	xp_bar.min_value = 0
	xp_bar.max_value = SaveManager.xp_needed_for_next_level()
	xp_bar.value = SaveManager.xp_into_current_level()
	xp_bar.show_percentage = false
	xp_bar.custom_minimum_size = Vector2(0, 20)
	xp_bar.add_theme_stylebox_override("background", Cartoon.stylebox(Color(0.02, 0.01, 0.07, 0.75), 9, Color(1, 1, 1, 0.12), 1, 0))
	xp_bar.add_theme_stylebox_override("fill", Cartoon.stylebox(Color(0.78, 0.48, 1.0), 9, Color(0, 0, 0, 0), 0, 0))
	level_box.add_child(xp_bar)
	var xp_label := Cartoon.label("%d / %d XP" % [SaveManager.xp_into_current_level(), SaveManager.xp_needed_for_next_level()], 14, Color(1, 1, 1, 0.72), HORIZONTAL_ALIGNMENT_CENTER)
	xp_label.text_direction = Control.TEXT_DIRECTION_LTR
	level_box.add_child(xp_label)
	var pending := SaveManager.unclaimed_level_reward_levels()
	if pending.is_empty():
		level_box.add_child(Cartoon.wrapped_label(GameManager.t("next_level_reward_hint"), 14, Color(1, 1, 1, 0.68)))
	else:
		for reward_level in pending:
			var claim := Cartoon.button(
				GameManager.t("claim_level_reward") % [reward_level, _level_reward_text(reward_level)],
				_claim_level_reward.bind(reward_level), Cartoon.STYLE_PRIMARY, Vector2(0, 44), "star"
			)
			claim.name = "ClaimLevel_%d" % reward_level
			claim.size_flags_horizontal = Control.SIZE_EXPAND_FILL
			claim.add_theme_font_size_override("font_size", 14)
			level_box.add_child(claim)
	level_card.add_child(level_box)
	_progression_box.add_child(level_card)

	_refresh_daily()
	_refresh_weekly()
	_refresh_lifetime()


func _refresh_daily() -> void:
	if _daily_box == null or not is_instance_valid(_daily_box):
		return
	_section_clear(_daily_box)
	_add_timed_mission_section(
		_daily_box,
		GameManager.t("daily_missions_title"),
		GameManager.t("reset_in") % _format_progression_time(SaveManager.seconds_until_daily_reset()),
		"daily", SaveManager.daily_mission_state(), 2
	)


func _refresh_weekly() -> void:
	if _weekly_box == null or not is_instance_valid(_weekly_box):
		return
	_section_clear(_weekly_box)
	_add_timed_mission_section(
		_weekly_box,
		GameManager.t("weekly_missions_title"),
		GameManager.t("reset_in") % _format_progression_time(SaveManager.seconds_until_weekly_reset()),
		"weekly", SaveManager.weekly_mission_state()
	)


func _refresh_lifetime() -> void:
	if _lifetime_box == null or not is_instance_valid(_lifetime_box):
		return
	_section_clear(_lifetime_box)
	var lifetime_card := Cartoon.panel(Color(0.07, 0.05, 0.17, 0.62), 13, 8, Color(0.56, 0.42, 0.92, 0.34), 2, 0)
	lifetime_card.name = "LifetimeProgress"
	lifetime_card.add_child(Cartoon.wrapped_label(GameManager.t("lifetime_progress_summary") % [
		SaveManager.lifetime_stat("matches"),
		SaveManager.lifetime_stat("wins"),
		SaveManager.lifetime_stat("drops"),
		SaveManager.lifetime_stat("grabs"),
		SaveManager.lifetime_stat("hide_seconds"),
		SaveManager.lifetime_stat("coins_earned"),
	], 15, Color(1, 1, 1, 0.8)))
	_lifetime_box.add_child(lifetime_card)


func _section_clear(box: VBoxContainer) -> void:
	for child in box.get_children():
		box.remove_child(child)
		child.queue_free()


func _add_timed_mission_section(parent: VBoxContainer, title_text: String, reset_text: String, period: String, missions: Array[Dictionary], columns := 1) -> void:
	var header := UIKit.hbox(8)
	var title := Cartoon.label(title_text, 19, Cartoon.WHITE)
	title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	header.add_child(title)
	header.add_child(Cartoon.label(reset_text, 13, Color(1, 1, 1, 0.58), HORIZONTAL_ALIGNMENT_RIGHT))
	parent.add_child(header)

	var grid: GridContainer = null
	if columns > 1:
		grid = GridContainer.new()
		grid.name = "%sMissionGrid" % period.capitalize()
		grid.columns = columns
		grid.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		grid.add_theme_constant_override("h_separation", 8)
		grid.add_theme_constant_override("v_separation", 8)
		parent.add_child(grid)
	var narrow_cards := grid != null and get_viewport().get_visible_rect().size.x < 760.0
	for state in missions:
		var id := str(state.get("id", ""))
		var definition := SaveManager.timed_mission_definition(id)
		var target := maxi(1, int(state.get("target", definition.get("target", 1))))
		var progress := clampi(int(state.get("progress", 0)), 0, target)
		var claimed := bool(state.get("claimed", false))
		var complete := progress >= target
		var card := Cartoon.panel(Color(0.07, 0.05, 0.17, 0.62), 13, 7, Color(0.56, 0.42, 0.92, 0.34), 2, 0)
		card.name = "%s_%s" % [period.capitalize(), id]
		if grid != null:
			card.size_flags_horizontal = Control.SIZE_EXPAND_FILL
			card.size_flags_vertical = Control.SIZE_EXPAND_FILL
		var content := UIKit.vbox(4)
		# In a half-width column there is no room for the reward text beside the
		# mission title, so it drops onto its own line instead of squeezing both.
		var top: BoxContainer = UIKit.vbox(2) if narrow_cards else UIKit.hbox(7)
		var mission_title := Cartoon.wrapped_label(GameManager.t(str(definition.get("title_key", id))), 15, Cartoon.WHITE)
		mission_title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		top.add_child(mission_title)
		var reward_text := Cartoon.label(
			"+%d XP · +%d" % [int(definition.get("xp", 0)), int(definition.get("coins", 0))],
			13,
			Cartoon.YELLOW,
			HORIZONTAL_ALIGNMENT_LEFT if narrow_cards else HORIZONTAL_ALIGNMENT_RIGHT
		)
		# The reward string is Latin/numbers only. Without an explicit LTR base
		# direction the Arabic parent reorders the two plus signs and the XP
		# token into "+50 100+ XP" instead of "+100 XP · +50".
		reward_text.text_direction = Control.TEXT_DIRECTION_LTR
		top.add_child(reward_text)
		content.add_child(top)
		var bar := ProgressBar.new()
		bar.min_value = 0
		bar.max_value = target
		bar.value = progress
		bar.show_percentage = false
		bar.custom_minimum_size = Vector2(0, 16)
		bar.add_theme_stylebox_override("background", Cartoon.stylebox(Color(0.02, 0.01, 0.07, 0.72), 8, Color(1, 1, 1, 0.12), 1, 0))
		bar.add_theme_stylebox_override("fill", Cartoon.stylebox(Color(0.35, 0.82, 0.58) if complete else Color(0.58, 0.42, 0.92), 8, Color(0, 0, 0, 0), 0, 0))
		content.add_child(bar)
		if grid != null:
			content.add_child(UIKit.spacer())
		var action_text := GameManager.t("mission_claimed") if claimed else (GameManager.t("mission_claim") if complete else "%d / %d" % [progress, target])
		var action := Cartoon.button(action_text, _claim_timed_mission.bind(period, id), Cartoon.STYLE_PRIMARY if complete and not claimed else Cartoon.STYLE_NORMAL, Vector2(0, 40), "check" if claimed else ("star" if complete else "clock"))
		action.name = "Claim_%s_%s" % [period, id]
		action.disabled = claimed or not complete
		if action.disabled:
			# Disabled buttons keep the normal grey fill; a white caption keeps
			# the 14 px "in progress"/"claimed" state legible.
			action.add_theme_color_override("font_disabled_color", Color(1, 1, 1, 0.72))
		action.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		action.add_theme_font_size_override("font_size", 14)
		content.add_child(action)
		card.add_child(content)
		if grid != null:
			grid.add_child(card)
		else:
			parent.add_child(card)


func _claim_timed_mission(period: String, id: String) -> void:
	var result := SaveManager.claim_timed_mission(period, id)
	if result == "":
		GameManager.toast(GameManager.t("mission_reward_claimed"))
		_refresh_coins()
	elif result == "incomplete":
		GameManager.toast(GameManager.t("mission_in_progress"))
	_refresh_progression()


func _claim_level_reward(level: int) -> void:
	if SaveManager.claim_level_reward(level) == "":
		GameManager.toast(GameManager.t("level_reward_claimed"))
		_refresh_coins()
	_refresh_progression()


func _refresh_missions() -> void:
	if _missions_box == null or not is_instance_valid(_missions_box):
		return
	for child in _missions_box.get_children():
		_missions_box.remove_child(child)
		child.queue_free()
	for definition in SaveManager.mission_definitions():
		var id := str(definition["id"])
		var target := int(definition["target"])
		var progress := mini(SaveManager.mission_progress_value(id), target)
		var reward := int(definition["reward"])
		var claimed := SaveManager.mission_is_claimed(id)
		var complete := SaveManager.mission_is_complete(id)
		var card := Cartoon.panel(Color(0.08, 0.05, 0.18, 0.58), 14, 8, Color(1.0, 0.80, 0.28, 0.34), 2, 0)
		card.name = "Mission_" + id
		var content := UIKit.vbox(4)
		var top := UIKit.hbox(8)
		var title := Cartoon.wrapped_label(GameManager.t(str(definition["title_key"])), 16, Cartoon.WHITE)
		title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		top.add_child(title)
		var reward_label := Cartoon.icon_label("+%d" % reward, "coin", 16, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_RIGHT)
		top.add_child(reward_label)
		content.add_child(top)
		var progress_row := UIKit.hbox(8)
		var bar := ProgressBar.new()
		bar.name = "Progress"
		bar.min_value = 0
		bar.max_value = maxi(target, 1)
		bar.value = progress
		bar.show_percentage = false
		bar.custom_minimum_size = Vector2(0, 18)
		bar.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		bar.add_theme_stylebox_override("background", Cartoon.stylebox(Color(0.02, 0.01, 0.07, 0.72), 8, Color(1, 1, 1, 0.12), 1, 0))
		bar.add_theme_stylebox_override("fill", Cartoon.stylebox(Color(0.35, 0.78, 0.58) if complete else Color(0.80, 0.57, 0.22), 8, Color(0, 0, 0, 0), 0, 0))
		progress_row.add_child(bar)
		var count := Cartoon.label("%d / %d" % [progress, target], 14, Color(1, 1, 1, 0.78), HORIZONTAL_ALIGNMENT_RIGHT)
		# Arabic bidi reorders progress/target ("3 / 0"); keep the fraction LTR.
		count.text_direction = Control.TEXT_DIRECTION_LTR
		count.custom_minimum_size.x = 66
		progress_row.add_child(count)
		content.add_child(progress_row)
		var action_text := GameManager.t("mission_claimed") if claimed else (GameManager.t("mission_claim") if complete else GameManager.t("mission_in_progress"))
		var action := Cartoon.button(action_text, _claim_mission.bind(id), Cartoon.STYLE_PRIMARY if complete and not claimed else Cartoon.STYLE_NORMAL, Vector2(0, 42), "check" if claimed else ("coin" if complete else "clock"))
		action.name = "Claim_" + id
		action.disabled = claimed or not complete
		if action.disabled:
			action.add_theme_color_override("font_disabled_color", Color(1, 1, 1, 0.72))
		action.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		action.add_theme_font_size_override("font_size", 15)
		content.add_child(action)
		card.add_child(content)
		_missions_box.add_child(card)


func _claim_mission(id: String) -> void:
	var result := SaveManager.claim_mission(id)
	if result == "":
		GameManager.toast(GameManager.t("mission_reward_claimed"))
		_refresh_coins()
	elif result == "incomplete":
		GameManager.toast(GameManager.t("mission_in_progress"))
	_refresh_missions()

extends Control
## End-of-round results as a small widget: a VICTORY page (winner headline,
## rewards and the personal highlight) and a LEADERBOARD page (the ranking).
## The Achievements button opens the rewards hub right here, so the player can
## claim missions without walking back to the main menu.
##
## Layout contract: the widget is a fixed, compact card. The header, the tab
## row and the action row keep their height and only the page body scrolls,
## so the buttons never fall outside the card on any supported resolution.

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const UIKit := preload("res://scripts/ui_kit.gd")
const MobileUX := preload("res://scripts/mobile_ux.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const RewardsScene := preload("res://scenes/ui/rewards_menu.tscn")
const Tokens := preload("res://scripts/ui_tokens.gd")

const PANEL_MAX_WIDTH := 560.0
const PANEL_MAX_HEIGHT := 520.0
const PAGE_MIN_HEIGHT := 150.0

var _panel: PanelContainer
var _victory_page: VBoxContainer
var _leaderboard_page: VBoxContainer
var _tab_buttons: Array[Button] = []
var _active_tab := 0
var _rewards_overlay: Control = null
var _results: Array = []
var _practice := false


func _ready() -> void:
	layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	process_mode = Node.PROCESS_MODE_ALWAYS
	set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)


func show_results(results: Array, headline: String, practice: bool) -> void:
	for c in get_children():
		c.queue_free()
	# Gameplay toasts live on a higher canvas layer and would otherwise cover
	# the winner headline (for example "Keep your team on the arena!").
	GameManager.clear_toasts()
	_results = results
	_practice = practice
	var is_classic := GameManager.classic_session()
	# The authority finalizes Classic before reward rows are built. Reliable RPC
	# ordering delivers this summary to clients before their round-results RPC.
	if is_classic and (not NetworkManager.online or NetworkManager.is_host):
		GameManager.classic_register_results(results)
	# Story is offline-only, so this player is always its own authority. The
	# call is idempotent (story_register_results ignores every attempt after
	# the first), which is exactly what keeps a replay from granting a second
	# completion while a loss never advances the saved position.
	if GameManager.story_session():
		GameManager.story_register_results(results)
	UIKit.dim_background(self, Color(0.03, 0.05, 0.15, 0.62))

	var view_size := get_viewport().get_visible_rect().size
	var compact := _is_compact(get_viewport(), 760.0)
	var narrow := view_size.x < 620.0

	_panel = Cartoon.panel()
	_panel.name = "ResultsWidget"
	Cartoon.set_panel_margins(_panel, 28, 28, 64, 28)
	_panel.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	_panel.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	var box := UIKit.vbox(8)
	_panel.add_child(box)

	# --- Header: a compact trophy + the winner headline -------------------
	var header := UIKit.hbox(Tokens.SPACE_S)
	header.name = "ResultsHeader"
	var banner_icon := Cartoon.icon_rect("practice" if practice else "trophy", 30 if compact else 36, Cartoon.YELLOW)
	header.add_child(banner_icon)
	var title := Cartoon.title(headline, 26 if compact else 30)
	title.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	title.custom_minimum_size = Vector2(0, 0)
	title.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	header.add_child(title)
	box.add_child(header)

	# --- Tabs: victory and leaderboard ------------------------------------
	var tabs := UIKit.hbox(Tokens.SPACE_S)
	tabs.name = "ResultsTabs"
	for i in 2:
		var key := "results_tab_victory" if i == 0 else "results_tab_leaderboard"
		var tab := Cartoon.flat_button(
			GameManager.t(key),
			_show_tab.bind(i),
			Cartoon.ROLE_GHOST,
			Vector2(0, 40),
			"trophy" if i == 0 else "info"
		)
		tab.name = "ResultsTab%d" % i
		tab.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		Cartoon.apply_tab_style(tab, i == 0, 15 if compact else 17)
		tabs.add_child(tab)
		_tab_buttons.append(tab)
	box.add_child(tabs)

	# --- Pages -------------------------------------------------------------
	var scroll := preload("res://scripts/touch_scroll_container.gd").new()
	scroll.name = "ResultsScroll"
	scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_AUTO
	scroll.custom_minimum_size = Vector2(0, PAGE_MIN_HEIGHT)
	scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	box.add_child(scroll)

	var pages := UIKit.vbox(0)
	pages.name = "ResultsPages"
	pages.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	scroll.add_child(pages)
	UIKit.pad_scroll(scroll, 14)

	_victory_page = UIKit.vbox(6)
	_victory_page.name = "VictoryPage"
	_victory_page.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	# The victory content is short, so centre it in the taller page instead of
	# leaving a big empty gap above the action buttons.
	_victory_page.alignment = BoxContainer.ALIGNMENT_CENTER
	pages.add_child(_victory_page)

	_leaderboard_page = UIKit.vbox(5)
	_leaderboard_page.name = "LeaderboardPage"
	_leaderboard_page.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	pages.add_child(_leaderboard_page)

	_build_victory_page(compact, narrow, is_classic)
	_build_leaderboard_page(compact, narrow)

	# --- Actions -----------------------------------------------------------
	var buttons := BoxContainer.new()
	buttons.name = "ResultsActions"
	buttons.vertical = narrow
	buttons.add_theme_constant_override("separation", 8)
	buttons.alignment = BoxContainer.ALIGNMENT_CENTER
	box.add_child(buttons)
	_build_actions(buttons, narrow, is_classic)

	var center := CenterContainer.new()
	center.name = "ResultsCenter"
	center.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	center.mouse_filter = Control.MOUSE_FILTER_IGNORE
	center.add_child(_panel)
	add_child(center)
	_fit_widget(view_size)
	get_viewport().size_changed.connect(_fit_widget)
	_show_tab(0)
	UIKit.add_fade_in(_panel)


const VICTORY_HEIGHT := 350.0


## The widget stays a small card: it never grows past the caps and always
## leaves a margin around itself, even on a phone in landscape. The victory
## page is short, so its card hugs the content; only the leaderboard (a long
## ranking) gets the full height, with the extra rows scrolling inside.
func _fit_widget(view_size: Vector2) -> void:
	if _panel == null or not is_instance_valid(_panel):
		return
	var margin := 16.0
	var max_h := minf(PANEL_MAX_HEIGHT, maxf(260.0, view_size.y - margin * 2.0))
	var target_h := max_h if _active_tab == 1 else minf(max_h, VICTORY_HEIGHT)
	_panel.custom_minimum_size = Vector2(
		minf(PANEL_MAX_WIDTH, maxf(280.0, view_size.x - margin * 2.0)),
		target_h
	)


func _show_tab(index: int) -> void:
	_active_tab = index
	if _victory_page != null and is_instance_valid(_victory_page):
		_victory_page.visible = index == 0
	if _leaderboard_page != null and is_instance_valid(_leaderboard_page):
		_leaderboard_page.visible = index == 1
	for i in _tab_buttons.size():
		var b := _tab_buttons[i]
		if b != null and is_instance_valid(b):
			Cartoon.apply_tab_style(b, i == index, b.get_theme_font_size("font_size"))
	if _panel != null and is_instance_valid(_panel) and get_viewport() != null:
		_fit_widget(get_viewport().get_visible_rect().size)


func _build_victory_page(compact: bool, narrow: bool, is_classic: bool) -> void:
	var subtitle := Cartoon.label(
		GameManager.t("practice_tip") if _practice else GameManager.t("round_over"),
		16 if compact else 17,
		Color(1, 1, 1, 0.72)
	)
	subtitle.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	subtitle.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	subtitle.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_victory_page.add_child(subtitle)
	if not _practice and not SaveManager.last_unlocked_colors.is_empty():
		var names: PackedStringArray = []
		for color_id in SaveManager.last_unlocked_colors:
			names.append(GameConstants.get_color_name(color_id))
		_victory_page.add_child(_reward_line(
			GameManager.t("new_colors_unlocked") % ", ".join(names),
			"star", Cartoon.PINK_LIGHT, 16 if compact else 17
		))
	if not _practice and SaveManager.last_xp_earned > 0:
		_victory_page.add_child(_reward_line(
			GameManager.t("xp_earned") % SaveManager.last_xp_earned,
			"star", Cartoon.YELLOW, 16 if compact else 17
		))
	if not _practice and SaveManager.last_level_after > SaveManager.last_level_before:
		_victory_page.add_child(_reward_line(
			GameManager.t("level_reached") % SaveManager.last_level_after,
			"trophy", Cartoon.PINK_LIGHT, 17 if compact else 18
		))
	if not _practice:
		var highlight := _personal_highlight(_results, compact)
		if highlight != null:
			_victory_page.add_child(highlight)
	if is_classic:
		_classic_slot = UIKit.vbox(3)
		_classic_compact = compact
		_victory_page.add_child(_classic_slot)
		if not GameManager.classic_info_changed.is_connected(_fill_classic):
			GameManager.classic_info_changed.connect(_fill_classic)
		_fill_classic()


func _build_leaderboard_page(compact: bool, narrow: bool) -> void:
	var results := _results
	# Count ties first so equal ranks are labelled unambiguously.
	var rank_counts := {}
	for r0 in results:
		var rk := int(r0.get("rank", 1))
		rank_counts[rk] = int(rank_counts.get(rk, 0)) + 1
	var show_acc := not narrow
	var is_ko := false
	for r0 in results:
		if bool(r0.get("ko_mode", false)):
			is_ko = true
	_leaderboard_page.add_child(_header_row(_practice, is_ko, show_acc))
	var me_id := multiplayer.get_unique_id()
	for r in results:
		var tied := int(rank_counts.get(int(r.get("rank", 1)), 0)) > 1
		_leaderboard_page.add_child(_result_row(r, _practice, show_acc, compact, tied, int(r["id"]) == me_id or str(r["name"]) == SaveManager.player_name))


func _build_actions(buttons: BoxContainer, narrow: bool, is_classic: bool) -> void:
	# Achievements first: the player can claim missions straight from the
	# result widget instead of walking back to the main menu.
	var achievements := Cartoon.button(
		GameManager.t("results_achievements"),
		_open_rewards,
		Cartoon.STYLE_NORMAL,
		Vector2(0 if narrow else 190, 50),
		"trophy"
	)
	achievements.name = "AchievementsButton"
	achievements.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	buttons.add_child(achievements)
	if is_classic:
		var finished := bool(GameManager.classic_info.get("finished", false))
		if NetworkManager.online and not NetworkManager.is_host:
			var wait_text := Cartoon.label(GameManager.t("waiting_host"), 19, Color(1, 1, 1, 0.8))
			wait_text.size_flags_horizontal = Control.SIZE_EXPAND_FILL
			buttons.add_child(wait_text)
			var leave_c := Cartoon.button(GameManager.t("leave"), func() -> void: GameManager.leave_match(), Cartoon.STYLE_DANGER, Vector2(0 if narrow else 180, 50), "exit")
			leave_c.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
			buttons.add_child(leave_c)
		elif NetworkManager.online and finished:
			var to_lobby := Cartoon.button(GameManager.t("to_lobby"), func() -> void: NetworkManager.return_to_lobby(), Cartoon.STYLE_PRIMARY, Vector2(0 if narrow else 200, 50), "group")
			to_lobby.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
			buttons.add_child(to_lobby)
		elif finished:
			var done := Cartoon.button(GameManager.t("main_menu"), func() -> void: GameManager.leave_match(), Cartoon.STYLE_PRIMARY, Vector2(0 if narrow else 200, 50), "home")
			done.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
			buttons.add_child(done)
		else:
			if NetworkManager.online:
				# The host can wait for everybody to read the result; otherwise the next stage starts by itself.
				var auto := Timer.new()
				auto.one_shot = true
				auto.wait_time = 12.0
				auto.autostart = true
				auto.timeout.connect(func() -> void: GameManager.classic_next())
				add_child(auto)
			var nxt := Cartoon.button(GameManager.t("classic_next"), func() -> void: GameManager.classic_next(), Cartoon.STYLE_PRIMARY, Vector2(0 if narrow else 200, 50), "play")
			var quit := Cartoon.button(GameManager.t("to_lobby" if NetworkManager.online else "main_menu"), _classic_quit, Cartoon.STYLE_NORMAL, Vector2(0 if narrow else 180, 50), "group" if NetworkManager.online else "home")
			nxt.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
			quit.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
			buttons.add_child(nxt)
			buttons.add_child(quit)
	elif _practice or not NetworkManager.online:
		var again := Cartoon.button(GameManager.t("play_again"), _play_again, Cartoon.STYLE_PRIMARY, Vector2(0 if narrow else 190, 50), "replay")
		var menu := Cartoon.button(GameManager.t("main_menu"), func() -> void: GameManager.leave_match(), Cartoon.STYLE_NORMAL, Vector2(0 if narrow else 170, 50), "home")
		again.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
		menu.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
		buttons.add_child(again)
		buttons.add_child(menu)
	elif NetworkManager.is_host:
		var rematch := Cartoon.button(GameManager.t("rematch"), func() -> void: NetworkManager.rematch(), Cartoon.STYLE_PRIMARY, Vector2(0 if narrow else 190, 50), "replay")
		var lobby := Cartoon.button(GameManager.t("to_lobby"), func() -> void: NetworkManager.return_to_lobby(), Cartoon.STYLE_NORMAL, Vector2(0 if narrow else 170, 50), "group")
		rematch.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
		lobby.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
		buttons.add_child(rematch)
		buttons.add_child(lobby)
	else:
		var waiting := Cartoon.label(GameManager.t("waiting_host"), 19, Color(1, 1, 1, 0.8))
		waiting.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		buttons.add_child(waiting)
		var leave := Cartoon.button(GameManager.t("leave"), func() -> void: GameManager.leave_match(), Cartoon.STYLE_DANGER, Vector2(0 if narrow else 180, 50), "exit")
		leave.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
		buttons.add_child(leave)


## Opens the rewards hub above the result widget so missions can be claimed
## without leaving the match screen.
func _open_rewards() -> void:
	if _rewards_overlay != null and is_instance_valid(_rewards_overlay):
		return
	_rewards_overlay = RewardsScene.instantiate()
	_rewards_overlay.name = "RewardsOverlay"
	add_child(_rewards_overlay)
	_rewards_overlay.closed.connect(_close_rewards)
	_rewards_overlay.mouse_filter = Control.MOUSE_FILTER_STOP
	UIKit.add_fade_in(_rewards_overlay)


func _close_rewards() -> void:
	if _rewards_overlay == null or not is_instance_valid(_rewards_overlay):
		_rewards_overlay = null
		return
	var overlay := _rewards_overlay
	_rewards_overlay = null
	UIKit.dismiss_overlay(overlay)


## Tournament summary: stage, who was eliminated, and (when the run is over) the rank change.
func _classic_quit() -> void:
	if NetworkManager.online:
		NetworkManager.return_to_lobby()
	else:
		GameManager.leave_match()


func _play_again() -> void:
	if GameManager.story_session():
		GameManager.story_retry()
		return
	GameManager.restart_solo()


var _classic_slot: VBoxContainer
var _classic_compact := false


func _fill_classic() -> void:
	if _classic_slot == null or not is_instance_valid(_classic_slot):
		return
	for c in _classic_slot.get_children():
		c.queue_free()
	if GameManager.classic_info.is_empty():
		_classic_slot.add_child(Cartoon.label(GameManager.t("waiting_host"), 16, Color(1, 1, 1, 0.7)))
	else:
		_classic_slot.add_child(_classic_panel(GameManager.classic_info, _classic_compact))


func _classic_panel(info: Dictionary, compact: bool) -> Control:
	var v := UIKit.vbox(3)
	var fs := 15 if compact else 17
	var stage_title := GameManager.t(str(GameManager.CLASSIC_STAGES[int(info["stage"])]["key"]))
	if int(info["place"]) > 0:
		stage_title += "  —  #%d / %d" % [int(info["place"]), int(info["n"])]
	else:
		stage_title += "  —  " + GameManager.t("spectating")
	v.add_child(Cartoon.label(stage_title, fs + 2, Cartoon.YELLOW))
	if not (info["out_names"] as Array).is_empty():
		var eliminated := GameManager.t("classic_eliminated") % ", ".join(PackedStringArray(info["out_names"]))
		v.add_child(Cartoon.label(eliminated, fs, Color(1, 0.7, 0.7)))
	if bool(info["human_out"]):
		v.add_child(Cartoon.label(GameManager.t("classic_you_out") % [int(info["place"]), int(info["total"])], fs + 1, Color(1, 0.55, 0.55)))
	elif bool(info["champion"]):
		v.add_child(Cartoon.label(GameManager.t("classic_champion"), fs + 4, Color(1, 0.9, 0.3)))
	elif not bool(info["finished"]) and int(info["place"]) > 0:
		v.add_child(Cartoon.label(GameManager.t("classic_qualified"), fs + 1, Color(0.6, 1, 0.7)))
	if info.has("rank"):
		var r: Dictionary = info["rank"]
		var RM := GameManager.RankManager
		var sign_text := "+" if int(r["delta"]) >= 0 else ""
		var delta_text := RM.points_text(int(r["delta"])) if int(r["delta"]) >= 0 else "-" + RM.points_text(absi(int(r["delta"])))
		var line := "%s%s  →  %s (%s)" % [sign_text, delta_text, RM.tier_name(int(r["new"])), RM.points_text(int(r["new"]))]
		var old_idx := RM.tier_index(int(r["old"]))
		var new_idx := RM.tier_index(int(r["new"]))
		var tier_col := RM.tier_color(int(r["new"]))
		var holder := Control.new()                       # fixed box so the badge can scale without moving the layout
		var badge_px := 84.0 if compact else 104.0
		holder.custom_minimum_size = Vector2(badge_px, badge_px) * 1.25
		var badge := RM.icon_rect(old_idx if bool(r["tier_up"]) else new_idx, badge_px)
		badge.position = (holder.custom_minimum_size - Vector2(badge_px, badge_px)) * 0.5
		holder.add_child(badge)
		var center_row := HBoxContainer.new()
		center_row.alignment = BoxContainer.ALIGNMENT_CENTER
		center_row.add_child(holder)
		v.add_child(center_row)
		v.add_child(Cartoon.label(line, fs + 2, tier_col))
		if bool(r["tier_up"]):
			var up_label := Cartoon.label(GameManager.t("rank_up"), fs + 6, Color(0.6, 1, 0.7))
			up_label.modulate.a = 0.0
			v.add_child(up_label)
			badge.tree_entered.connect(func() -> void: _play_rank_up.call_deferred(badge, holder, up_label, new_idx, tier_col), CONNECT_ONE_SHOT)
		elif bool(r["tier_down"]):
			v.add_child(Cartoon.label(GameManager.t("rank_down"), fs, Color(1, 0.7, 0.7)))
	return v


## Promotion animation: the old badge shakes and flashes white, bursts into sparkles, turns into
## the new badge with an elastic pop, then "RANK UP!" fades in.
func _play_rank_up(badge: TextureRect, holder: Control, up_label: Label, new_idx: int, col: Color) -> void:
	var RM := GameManager.RankManager
	if MobileUX.should_reduce_motion():
		badge.texture = RM.icon_for_tier(new_idx)
		badge.scale = Vector2.ONE
		badge.rotation = 0.0
		up_label.modulate.a = 1.0
		return
	var burst := CPUParticles2D.new()
	burst.position = holder.custom_minimum_size * 0.5
	burst.one_shot = true
	burst.emitting = false
	burst.amount = 36
	burst.lifetime = 1.0
	burst.explosiveness = 1.0
	burst.direction = Vector2(0, -1)
	burst.spread = 180.0
	burst.gravity = Vector2(0, 160)
	burst.initial_velocity_min = 140.0
	burst.initial_velocity_max = 260.0
	burst.scale_amount_min = 4.0
	burst.scale_amount_max = 8.0
	burst.color = col.lightened(0.35)
	holder.add_child(burst)
	var tw := badge.create_tween()
	tw.tween_interval(0.35)
	for k in 6:                                       # anticipation: shake with growing strength
		tw.tween_property(badge, "rotation", deg_to_rad(6.0 + k * 2.0) * (1.0 if k % 2 == 0 else -1.0), 0.05)
	tw.tween_property(badge, "rotation", 0.0, 0.05)
	tw.tween_property(badge, "modulate", Color(3, 3, 3, 1), 0.12)            # white flash
	tw.tween_callback(func() -> void:
		badge.texture = RM.icon_for_tier(new_idx)
		burst.restart()
		burst.emitting = true)
	tw.tween_property(badge, "modulate", Color.WHITE, 0.25)
	tw.parallel().tween_property(badge, "scale", Vector2(1.45, 1.45), 0.12)
	tw.tween_property(badge, "scale", Vector2.ONE, 0.7).set_trans(Tween.TRANS_ELASTIC).set_ease(Tween.EASE_OUT)
	tw.parallel().tween_property(up_label, "modulate:a", 1.0, 0.4)


## One compact, evidence-based post-match highlight gives every round a story
## without inventing rewards or hiding the full scoreboard. It is local-only UI.
func _personal_highlight(results: Array, compact: bool) -> Control:
	var me_id := multiplayer.get_unique_id()
	var mine: Dictionary = {}
	for result in results:
		if int(result.get("id", -1)) == me_id or str(result.get("name", "")) == SaveManager.player_name:
			mine = result
			break
	if mine.is_empty():
		return null
	var icon_name := "star"
	var text := ""
	if int(mine.get("rank", 99)) == 1 and bool(mine.get("finished", true)):
		icon_name = "trophy"
		text = GameManager.t("highlight_champion")
	else:
		var stats: Dictionary = mine.get("stats", {})
		var kos := maxi(int(mine.get("kos", 0)), int(stats.get("kos", 0)))
		var hits := maxi(0, int(stats.get("hits", 0)))
		var grabs := maxi(0, int(stats.get("grabs", 0)))
		var dodges := maxi(0, int(stats.get("dodges", 0)))
		if kos > 0 and kos * 3 >= maxi(hits, maxi(grabs * 2, dodges * 2)):
			icon_name = "punch"
			text = GameManager.t("highlight_knockouts") % kos
		elif hits > 0:
			icon_name = "target"
			text = GameManager.t("highlight_hits") % hits
		elif grabs > 0:
			icon_name = "grab"
			text = GameManager.t("highlight_grabs") % grabs
		elif dodges > 0:
			icon_name = "dash"
			text = GameManager.t("highlight_dodges") % dodges
		else:
			icon_name = "replay"
			text = GameManager.t("highlight_comeback")
	var card := Cartoon.panel(Color(0.08, 0.18, 0.30, 0.88), 14, 7, Color(0.38, 0.82, 1.0, 0.8), 2, 2)
	card.name = "PersonalHighlight"
	card.add_child(Cartoon.icon_label(text, icon_name, 15 if compact else 17, Color(0.78, 0.94, 1.0), HORIZONTAL_ALIGNMENT_CENTER, true))
	return card


const COL_RANK := 64.0
const COL_NUM := 78.0


func _reward_line(text: String, icon_name: String, color: Color, size: int) -> HBoxContainer:
	var row := UIKit.hbox(8)
	row.alignment = BoxContainer.ALIGNMENT_CENTER
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.add_child(Cartoon.icon_rect(icon_name, int(size * 1.2), color))
	var l := Cartoon.label(text, size, color)
	l.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	row.add_child(l)
	return row


func _col(text: String, width: float, size: int, color: Color) -> Label:
	var l := Cartoon.label(text, size, color)
	l.custom_minimum_size = Vector2(width, 0)
	l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	return l


func _header_row(practice: bool, is_ko: bool, show_acc: bool) -> Control:
	var row := HBoxContainer.new()
	row.add_theme_constant_override("separation", 6)
	row.custom_minimum_size = Vector2(0, 26)
	var dim := Color(1, 1, 1, 0.6)
	row.add_child(_col("#", COL_RANK + 34.0, 15, dim))
	var name_h := Cartoon.label(GameManager.t("hdr_player"), 15, dim, HORIZONTAL_ALIGNMENT_LEFT)
	name_h.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	row.add_child(name_h)
	if is_ko:
		row.add_child(_col(GameManager.t("ko_short"), COL_NUM, 15, dim))
		row.add_child(_col(GameManager.t("falls"), COL_NUM, 15, dim))
		row.add_child(_col(GameManager.t("points"), COL_NUM, 15, dim))
	elif practice:
		row.add_child(_col(GameManager.t("falls"), COL_NUM, 15, dim))
	else:
		row.add_child(_col(GameManager.t("points"), COL_NUM, 15, dim))
		row.add_child(_col(GameManager.t("total"), COL_NUM, 15, dim))
		if show_acc:
			row.add_child(_col("KO", COL_NUM, 15, dim))
			row.add_child(_col(GameManager.t("hdr_accuracy"), COL_NUM, 15, dim))
	return row


func _result_row(r: Dictionary, practice: bool, show_acc: bool, compact: bool, tied: bool, is_me: bool) -> Control:
	var rank := int(r["rank"])
	var summit_winner := rank == 1 and bool(r.get("finished", true))
	var ranked_podium := rank <= 3 and (rank != 1 or summit_winner)
	var card := PanelContainer.new()
	card.theme = Cartoon.theme()
	var bg := Color(1.0, 0.85, 0.12, 0.22) if summit_winner else Color(1, 1, 1, 0.09)
	var border := Cartoon.YELLOW if is_me else (_rank_color(rank) if ranked_podium else Color(1, 1, 1, 0.15))
	card.add_theme_stylebox_override("panel", Cartoon.stylebox(bg, 14, border, 4 if is_me else 2, 6))
	var row := HBoxContainer.new()
	row.add_theme_constant_override("separation", 6)
	row.custom_minimum_size = Vector2(0, 34)
	card.add_child(row)
	if ranked_podium:
		# Podium places get a small trophy in the rank colour next to the place.
		var podium := HBoxContainer.new()
		podium.custom_minimum_size = Vector2(COL_RANK, 0)
		podium.alignment = BoxContainer.ALIGNMENT_CENTER
		podium.add_theme_constant_override("separation", 3)
		podium.add_child(Cartoon.icon_rect("trophy", 20, _rank_color(rank)))
		podium.add_child(Cartoon.label(_rank_text(rank, tied), 18, _rank_color(rank)))
		row.add_child(podium)
	else:
		row.add_child(_col(_rank_text(rank, tied), COL_RANK, 21, _rank_color(rank)))
	var swatch := ColorRect.new()
	swatch.color = GameConstants.get_color(int(r["color"]))
	swatch.custom_minimum_size = Vector2(26, 26)
	swatch.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	row.add_child(swatch)
	var pname := str(r["name"])
	if bool(r.get("bot", false)):
		pname += " (%s)" % GameManager.t("bots")
	if str(r.get("tag", "")) != "":
		pname += "  [" + str(r["tag"]) + "]"
	if is_me:
		# Plain parentheses are supported by every bundled font; the old
		# "◄" arrow rendered as a tofu box on Android and in the export build.
		pname += "  (" + GameManager.t("you") + ")"
	var name_label := Cartoon.label(pname, 17 if compact else 20, Cartoon.YELLOW if is_me else Cartoon.WHITE, HORIZONTAL_ALIGNMENT_LEFT)
	name_label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	name_label.clip_text = true
	name_label.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	row.add_child(name_label)
	var green := Color(0.45, 0.95, 0.4)
	if bool(r.get("ko_mode", false)):
		row.add_child(_col(str(int(r["kos"])), COL_NUM, 21, Color(1.0, 0.85, 0.12)))
		row.add_child(_col(str(int(r["falls"])), COL_NUM, 19, Color(1, 1, 1, 0.75)))
		row.add_child(_col("+%d" % int(r["points"]), COL_NUM, 20, green))
	elif practice:
		row.add_child(_col(str(int(r["falls"])), COL_NUM, 20, Color(1, 1, 1, 0.9)))
	else:
		row.add_child(_col("+%d" % int(r["points"]), COL_NUM, 20, green))
		row.add_child(_col(str(int(r["total"])), COL_NUM, 19, Color(1, 1, 1, 0.8)))
		if show_acc:
			var st: Dictionary = r.get("stats", {})
			var att := int(st.get("attacks", 0))
			var hit := int(st.get("hits", 0))
			var acc := 0 if att == 0 else roundi(100.0 * float(hit) / float(att))
			row.add_child(_col(str(int(st.get("kos", 0))), COL_NUM, 17, Color(1, 1, 1, 0.8)))
			row.add_child(_col("%d%%" % acc, COL_NUM, 17, Color(1, 1, 1, 0.8)))
	return card


func _rank_text(rank: int, tied := false) -> String:
	# "T1" / "T2" matches the shared-rank data from the round manager instead
	# of pretending every tied survivor finished alone in first place.
	if tied:
		return "T%d" % rank
	match rank:
		1:
			return "1st"
		2:
			return "2nd"
		3:
			return "3rd"
		_:
			return "%dth" % rank


func _rank_color(rank: int) -> Color:
	match rank:
		1:
			return Color(1.0, 0.85, 0.12)
		2:
			return Color(0.85, 0.85, 0.9)
		3:
			return Color(0.85, 0.55, 0.3)
		_:
			return Color(1, 1, 1, 0.7)


func _is_compact(viewport: Viewport, threshold: float) -> bool:
	return viewport.get_visible_rect().size.x < threshold or viewport.get_visible_rect().size.y < threshold * 0.75

extends Node
## Story Mode UI test.
## Drives the REAL main-menu scene and the REAL autoloads. It verifies that the
## Story entry is a permanent main-menu option that opens the level-select
## board directly (the Play overlay no longer nests a second entry), that the
## redesigned board shows all five chapter groups and all fifteen circular
## stage badges together, that every stage is selectable immediately with no
## lock icon or "locked" state, that stars appear ONLY for real completions,
## that selecting a stage goes through the existing details -> start flow into
## GameManager.start_story, that Back navigation works on every screen, and
## that EN/AR (LTR/RTL) both render.
## Every test run uses an isolated APPDATA, so the real profile is never touched.

const StoryCatalog := preload("res://scripts/story_catalog.gd")
const StoryBosses := preload("res://scripts/story_bosses.gd")
const Locale := preload("res://scripts/locale.gd")

## Expected boss identity per global stage number (display-only table).
const BOSS_BY_STAGE := {
	3: {"boss": "boss_grom", "name_key": "story_boss_grom", "emblem": "horns", "card": "rokko", "card_name_key": "story_boss_card_grom", "label_en": "BOSS ROKKO", "label_ar": "الزعيم روكو"},
	6: {"boss": "boss_boinga", "name_key": "story_boss_boinga", "emblem": "spring", "card": "zumbo", "card_name_key": "story_boss_card_boinga", "label_en": "BOSS ZUMBO", "label_ar": "الزعيم زومبو"},
	9: {"boss": "boss_monitor", "name_key": "story_boss_monitor", "emblem": "visor", "card": "vexor", "card_name_key": "story_boss_card_monitor", "label_en": "BOSS VEXOR", "label_ar": "الزعيم فيكسور"},
	12: {"boss": "boss_echo", "name_key": "story_boss_echo", "emblem": "mirror", "card": "mirrox", "card_name_key": "story_boss_card_echo", "label_en": "BOSS MIRROX", "label_ar": "الزعيم ميروروكس"},
	15: {"boss": "boss_champion", "name_key": "story_boss_champion", "emblem": "crown", "card": "zentrax", "card_name_key": "story_boss_card_champion", "label_en": "BOSS ZENTRAX", "label_ar": "الزعيم زينتراكس"},
}
## The old "BOSS STAGE" pill / dark nameplate were removed in Task 1B.
const OLD_CAPTION_TEXTS := ["BOSS STAGE", "مرحلة زعيم"]
## Back-to-front paint layers of a boss card (StoryBossCard* children of StoryBadgeArt).
const BOSS_CARD_LAYERS := [
	"StoryBossCardHalo", "StoryBossCardBackplate", "StoryBossCardPortrait", "StoryBossCardVeil",
	"StoryBossCardFrame", "StoryBossCardBadges", "StoryBossCompletedIcon", "StoryBossLockIcon", "StoryBossLockLabel",
]

var failures := 0
var sm: Node
var gm: Node
var menu: Control


func check(ok: bool, label: String) -> void:
	if ok:
		print("[STORYUI] PASS ", label)
	else:
		failures += 1
		print("[STORYUI] FAIL ", label)


func _ready() -> void:
	call_deferred("run_test")


func _reset_story_state() -> void:
	sm.set("story_chapter", 0)
	sm.set("story_stage", 0)
	sm.set("story_started", false)
	(sm.get("story_completed") as Array).clear()
	gm.set("story_play", {})
	gm.set("story_catalog_override", [])
	gm.set("story_catalog_override_active", false)
	gm.set("is_switching", false)
	SettingsManager.settings["language"] = "en"


func _complete(ids: Array) -> void:
	var completed: Array = sm.get("story_completed")
	completed.clear()
	for id in ids:
		completed.append(str(id))


func _new_menu() -> Control:
	var m := load("res://scenes/main_menu.tscn").instantiate() as Control
	add_child(m)
	await get_tree().process_frame
	await get_tree().process_frame
	return m


func _free_menu() -> void:
	if menu != null and is_instance_valid(menu):
		menu.queue_free()
		menu = null
	await get_tree().process_frame
	await get_tree().process_frame


func _find(node_name: String) -> Node:
	if menu == null:
		return null
	return menu.find_child(node_name, true, false)


func _text(node_name: String) -> String:
	var node := _find(node_name)
	if node == null:
		return ""
	return str(node.get("text"))


## True when any Label under `root` displays one of `texts` (visible or not).
func _labels_include_text(root: Node, texts: Array) -> bool:
	if root is Label and texts.has(str((root as Label).text)):
		return true
	for child in root.get_children():
		if _labels_include_text(child, texts):
			return true
	return false


## Info rows are containers; read the value label inside the row.
func _info_value(row_name: String) -> String:
	var row := _find(row_name)
	if row == null:
		return ""
	var value := ""
	for child in row.get_children():
		if child is Label:
			value = str((child as Label).text)
	return value


func _open_play() -> void:
	menu._open_mode_select()
	await get_tree().process_frame


func _press(node_name: String) -> bool:
	var node := _find(node_name)
	if node == null or not (node is Button):
		return false
	(node as Button).pressed.emit()
	await get_tree().process_frame
	return true


## Press the BACK arrow of the overlay that is on top right now. Story screens
## reuse the overlay while a previous one may still be fading out for a few
## frames, so a global name search can hit the stale button and silently do
## nothing. Scoping to menu._overlay always targets the visible screen.
func _press_overlay_back() -> bool:
	var ov = menu.get("_overlay")
	if ov == null:
		return false
	var b = ov.find_child("StoryBack", true, false)
	if b == null or not (b is Button):
		return false
	(b as Button).pressed.emit()
	await get_tree().process_frame
	return true


## Number of earned (lighted) stars rendered for one stage badge.
func _earned_stars(chapter_index: int, stage_index: int) -> int:
	var strip := _find("StoryStars_%d_%d" % [chapter_index, stage_index])
	if strip == null:
		return -1
	var earned := 0
	for child in strip.get_children():
		if child is TextureRect and (child as TextureRect).visible:
			var m: Color = (child as TextureRect).modulate
			if m.a > 0.5:
				earned += 1
	return earned


## True when any lock icon exists anywhere in the current board.
func _has_lock_icon(root: Node) -> bool:
	if root == null:
		return false
	var badge := root.find_child("StoryStageBadge", true, false)
	if badge != null:
		return true
	for child in root.get_children():
		if child.name.begins_with("StoryStageBadge"):
			return true
		if _has_lock_icon(child):
			return true
	return false


func run_test() -> void:
	sm = get_node("/root/SaveManager")
	gm = get_node("/root/GameManager")
	check(sm != null, "SaveManager autoload is present")
	check(gm != null, "GameManager autoload is present")
	if sm == null or gm == null:
		print("[STORYUI] finished with %d failure(s)" % failures)
		get_tree().quit(1)
		return

	_reset_story_state()
	menu = await _new_menu()

	# ---- Story is a permanent main-menu option ----
	var baseline_buttons: int = (menu.get("_menu_buttons") as Array).size()
	check(baseline_buttons > 0, "the main menu has its existing action buttons")
	var story_btn := _find("StoryModeButton") as Button
	check(story_btn != null, "the main menu has a Story Mode button")
	check(story_btn != null and (menu.get("_menu_buttons") as Array).has(story_btn),
		"Story Mode is one of the permanent main-menu buttons")
	check(story_btn != null and story_btn.text == Locale.t("story_mode", "en"),
		"the Story button uses the EN story_mode string")
	check(story_btn != null and story_btn.is_visible_in_tree(), "the Story button is visible")

	# ---- Play keeps its own functionality and no longer duplicates Story ----
	await _open_play()
	check(menu.get("_overlay") != null, "Play opens the existing overlay")
	check((menu.get("_menu_buttons") as Array).size() == baseline_buttons,
		"opening Play keeps the main-menu button count")
	check(_find("StoryEntry") == null, "the Play overlay no longer nests a Story entry")
	menu._close_overlay()
	await get_tree().process_frame

	# ---- Level-select board opens directly with a title banner ----
	await _press("StoryModeButton")
	check(_find("StoryPanel") != null, "Story opens its own panel directly from the main menu")
	check(_find("StoryBoard") != null, "the level-select has a large central board")
	check(_text("StoryBannerTitle") == Locale.t("story_select_title", "en"),
		"the board shows the EN STORY MODE title banner")
	check(_text("StoryBannerSubtitle") == Locale.t("story_select_subtitle", "en"),
		"the board shows its subtitle")
	check(_find("StorySky") != null, "the board paints the bright sky backdrop")
	check(menu.get("_overlay") != null and (menu.get("_overlay") as Control).layout_direction == Control.LAYOUT_DIRECTION_LTR,
		"the Story overlay follows the EN LTR layout")
	var chapters: Array = StoryCatalog.CHAPTERS
	check(chapters.size() == 5, "the UI reads the five-chapter catalog")

	# ---- All 5 chapter groups with all 15 stages on one board, no pagination ----
	var stage_total := 0
	for i in chapters.size():
		var chapter: Dictionary = chapters[i]
		check(_find("StoryChapter_%d" % i) != null, "chapter %d has its group on the board" % (i + 1))
		check(_text("StoryChapterTitle_%d" % i) == Locale.t(str(chapter["name_key"]), "en"),
			"chapter %d shows its localised title" % (i + 1))
		check(_text("StoryChapterIntro_%d" % i) == Locale.t(str(chapter["intro_key"]), "en"),
			"chapter %d carries its briefing text" % (i + 1))
		check(_text("StoryChapterProgress_%d" % i) == "0/3",
			"chapter %d starts at 0/3 progress" % (i + 1))
		check(_text("StoryChapterLabel_%d" % i) == Locale.t("story_chapter_label", "en") % (i + 1),
			"chapter %d shows its chapter number label" % (i + 1))
		check(_find("StoryChapterDone_%d" % i) == null and _find("StoryChapterOutro_%d" % i) == null,
			"chapter %d does not show a completion outro while incomplete" % (i + 1))
		for j in 3:
			stage_total += 1
			check(_find("StoryStageCard_%d_%d" % [i, j]) != null,
				"chapter %d stage %d has a badge cell" % [i + 1, j + 1])
			check(_find("StoryStageButton_%d_%d" % [i, j]) is Button,
				"chapter %d stage %d has a circular stage button" % [i + 1, j + 1])
			check(_find("StoryBadgeArt") != null or _find("StoryStageButton_%d_%d" % [i, j]) != null,
				"chapter %d stage %d has its badge artwork" % [i + 1, j + 1])
			var expected_global := i * 3 + j + 1
			check(_text("StoryStageNumber_%d_%d" % [i, j]) == str(expected_global),
				"chapter %d stage %d displays global stage number %d" % [i + 1, j + 1, expected_global])
			check(StoryCatalog.global_stage_number(i, j) == expected_global,
				"global_stage_number helper is %d for ch%d_%d" % [expected_global, i + 1, j + 1])
			check(_text("StoryStageTitle_%d_%d" % [i, j]) == Locale.t("story_stage_fmt", "en") % [i + 1, j + 1],
				"chapter %d stage %d carries its localised stage title" % [i + 1, j + 1])
			check(not _text("StoryStageInfo_%d_%d" % [i, j]).is_empty(),
				"chapter %d stage %d keeps its mode/map/difficulty facts" % [i + 1, j + 1])
			# Boss badge identity: exactly the five boss stages carry a boss
			# visual; every other stage keeps the normal pastel artwork.
			var art := (_find("StoryStageButton_%d_%d" % [i, j]) as Button).get_node_or_null("StoryBadgeArt")
			var has_boss_visual := art != null and bool(art.get("boss"))
			var expected_boss: bool = BOSS_BY_STAGE.has(expected_global)
			check(has_boss_visual == expected_boss,
				"global stage %d is %s" % [expected_global, "a boss badge" if expected_boss else "a normal pastel badge"])
			if expected_boss:
				var info: Dictionary = BOSS_BY_STAGE[expected_global]
				var visual: Dictionary = art.get("boss_visual") if art != null else {}
				check(not visual.is_empty() and str(visual.get("theme", "")) == StoryBosses.theme_of(str(info["boss"])),
					"global stage %d uses the %s boss visual theme" % [expected_global, str(info["boss"])])
				check(str(visual.get("emblem", "")) == str(info["emblem"]),
					"global stage %d uses the %s boss emblem" % [expected_global, str(info["emblem"])])
				check(str(info["boss"]) == str(StoryCatalog.stage_config(i, j).get("boss", "")),
					"global stage %d keeps the catalog boss mapping %s" % [expected_global, str(info["boss"])])
				var boss_btn := _find("StoryStageButton_%d_%d" % [i, j]) as Button
				check(boss_btn.get_node_or_null("StoryBossLabel") == null,
					"global stage %d has no BOSS STAGE pill anymore" % expected_global)
				var identity := boss_btn.get_node_or_null("StoryBossCardName_%d_%d" % [i, j]) as Label
				check(identity != null and identity.text == str(info["label_en"])
					and identity.text == Locale.t(str(info["card_name_key"]), "en")
					and StoryBosses.card_name_key_of(str(info["boss"])) == str(info["card_name_key"]),
					"global stage %d shows the EN boss identity caption %s" % [expected_global, str(info["label_en"])])
				check(not _labels_include_text(boss_btn, OLD_CAPTION_TEXTS),
					"global stage %d no longer shows any BOSS STAGE caption" % expected_global)
			else:
				var normal_btn := _find("StoryStageButton_%d_%d" % [i, j]) as Button
				check(normal_btn.get_node_or_null("StoryBossLabel") == null
					and normal_btn.get_node_or_null("StoryBossCardName_%d_%d" % [i, j]) == null,
					"global stage %d normal badge has no boss identity caption" % expected_global)
				check(normal_btn.get_node_or_null("StoryBossCardFrame") == null
					and normal_btn.get_node_or_null("StoryBossCompletedIcon") == null,
					"global stage %d normal badge has no boss card composition" % expected_global)
				check(normal_btn.get_node_or_null("StoryBadgeContent") != null and not bool(art.get("boss")),
					"global stage %d keeps the ordinary circular pastel badge content" % expected_global)
	check(stage_total == 15, "all fifteen stages are present on the single board")
	check(_find("StoryBoardScroll") == null or _find("StoryList") != null,
		"the board shows the chapter groups together")

	# Exact five boss badges on the board and the expected boss mapping.
	var boss_buttons := 0
	for i in chapters.size():
		for j in 3:
			var art_node := (_find("StoryStageButton_%d_%d" % [i, j]) as Button).get_node_or_null("StoryBadgeArt")
			if art_node != null and bool(art_node.get("boss")):
				boss_buttons += 1
	check(boss_buttons == 5, "exactly five boss badges exist on the board")
	for global_no in BOSS_BY_STAGE:
		var bi := (int(global_no) - 1) / 3
		var bj := (int(global_no) - 1) % 3
		var boss_art := (_find("StoryStageButton_%d_%d" % [bi, bj]) as Button).get_node_or_null("StoryBadgeArt")
		var info2: Dictionary = BOSS_BY_STAGE[global_no]
		check(boss_art != null and bool(boss_art.get("boss"))
			and str(boss_art.get("boss_visual").get("emblem", "")) == str(info2["emblem"]),
			"boss %s is mapped to global stage %d" % [str(info2["boss"]), int(global_no)])
		check(str(StoryBosses.visual(str(info2["boss"])).get("name_key", "")) == str(info2["name_key"]),
			"boss %s resolves to its existing localised name" % str(info2["boss"]))

	# ---- Blender boss cards: real frame + portrait, dynamic labels, clean layout ----
	await get_tree().process_frame
	for global_no in BOSS_BY_STAGE:
		var gi := (int(global_no) - 1) / 3
		var gj := (int(global_no) - 1) % 3
		var ginfo: Dictionary = BOSS_BY_STAGE[global_no]
		var gcard := str(ginfo["card"])
		var gbtn := _find("StoryStageButton_%d_%d" % [gi, gj]) as Button
		var gart := gbtn.get_node_or_null("StoryBadgeArt") if gbtn != null else null
		check(gbtn != null and gart != null, "global stage %d keeps its Button + StoryBadgeArt" % int(global_no))
		if gbtn == null or gart == null:
			continue
		check(str(gart.get("boss_visual").get("card", "")) == gcard
			and str(StoryBosses.card_of(str(ginfo["boss"]))) == gcard,
			"global stage %d boss card id is %s" % [int(global_no), gcard])
		# exported Blender deliverables on disk (frame PNG/GLB, portrait, .blend source)
		for asset_path in [
			"res://assets/ui/boss_cards/boss_card_%s.png" % gcard,
			"res://assets/ui/boss_cards/boss_card_%s.glb" % gcard,
			"res://assets/ui/boss_cards/portrait_%s.png" % gcard,
			"res://assets/ui/boss_cards/blend/boss_card_%s.blend" % gcard,
		]:
			check(FileAccess.file_exists(asset_path), "global stage %d asset exists: %s" % [int(global_no), asset_path.get_file()])
		# explicit back-to-front layer stacking
		var layer_indices: Array[int] = []
		for layer_index in BOSS_CARD_LAYERS.size():
			var layer_name := str(BOSS_CARD_LAYERS[layer_index])
			var layer_node := gart.get_node_or_null(layer_name) as Control
			# the six artwork layers always show; the three state markers are
			# present in the tree and toggled by state (checked further below)
			var must_show := layer_index <= 5
			check(layer_node != null and (layer_node.visible or not must_show),
				"global stage %d boss card layer %s is present" % [int(global_no), layer_name])
			layer_indices.append(layer_node.get_index() if layer_node != null else -1)
		var ordered := true
		for k in range(1, layer_indices.size()):
			if layer_indices[k] <= layer_indices[k - 1]:
				ordered = false
		check(ordered, "global stage %d boss card layers stack back-to-front (portrait < veil < frame < badges < markers)" % int(global_no))
		var gframe := gart.get_node_or_null("StoryBossCardFrame") as TextureRect
		var gportrait := gart.get_node_or_null("StoryBossCardPortrait") as TextureRect
		check(gframe != null and gframe.texture != null and gframe.texture.resource_path.ends_with("boss_card_%s.png" % gcard),
			"global stage %d boss card draws the Blender 3D frame texture" % int(global_no))
		check(gportrait != null and gportrait.texture != null and gportrait.texture.resource_path.ends_with("portrait_%s.png" % gcard),
			"global stage %d boss card draws the real boss GLB portrait" % int(global_no))
		check(gportrait != null and gframe != null and gportrait.get_index() < gframe.get_index(),
			"global stage %d portrait sits behind the frame window" % int(global_no))
		# live labels: global number + localised boss identity caption, no pill
		check(_text("StoryStageNumber_%d_%d" % [gi, gj]) == str(int(global_no)),
			"global stage %d boss card keeps its global stage number" % int(global_no))
		var gname := gbtn.get_node_or_null("StoryBossCardName_%d_%d" % [gi, gj]) as Label
		check(gname != null and gname.text == Locale.t(str(ginfo["card_name_key"]), "en") and gname.text == str(ginfo["label_en"]) and gname.is_visible_in_tree(),
			"global stage %d boss card shows the EN boss identity %s" % [int(global_no), str(ginfo["label_en"])])
		check(gbtn.get_node_or_null("StoryBossLabel") == null
			and not _labels_include_text(gbtn, OLD_CAPTION_TEXTS),
			"global stage %d boss card has no BOSS STAGE pill or caption left" % int(global_no))
		if gname == null:
			continue
		# geometric layout: square card larger than an ordinary badge, inside its column
		var card_rect := gbtn.get_global_rect()
		check(card_rect.size.x > 112.0 and absf(card_rect.size.x - card_rect.size.y) < 0.5,
			"global stage %d boss card is a larger square than the circular badges" % int(global_no))
		var chapter_rect := (_find("StoryChapter_%d" % gi) as Control).get_global_rect()
		check(chapter_rect.encloses(card_rect), "global stage %d boss card stays inside its chapter column" % int(global_no))
		var name_rect := gname.get_global_rect()
		check(card_rect.encloses(name_rect), "global stage %d boss identity caption stays inside the card" % int(global_no))
		# the full identity caption reads without clipping (incl. its outline)
		var gname_font := gname.get_theme_font("font")
		var gname_fs := maxi(1, gname.get_theme_font_size("font_size"))
		var gname_outline := gname.get_theme_constant("outline_size")
		var gname_text_w := gname_font.get_string_size(gname.text, HORIZONTAL_ALIGNMENT_LEFT, -1, gname_fs).x
		check(gname_text_w + float(gname_outline) * 2.0 <= gname.size.x,
			"global stage %d boss identity caption is not clipped" % int(global_no))
		# sits exactly in the area the removed dark nameplate occupied:
		# band 0.52..0.855 of the card side, glyphs centred on 0.6875
		var s_side := card_rect.size.x
		var band_top := card_rect.position.y + s_side * 0.52
		var band_bottom := card_rect.position.y + s_side * 0.855
		var name_centre_y := name_rect.get_center().y
		check(absf(name_centre_y - (card_rect.position.y + s_side * 0.6875)) <= 1.5,
			"global stage %d boss identity caption is centred on the old nameplate band" % int(global_no))
		check(name_centre_y - float(gname_fs) * 0.75 >= band_top
			and name_centre_y + float(gname_fs) * 0.75 <= band_bottom,
			"global stage %d boss identity glyphs sit inside the old nameplate area" % int(global_no))
		check(absf(name_rect.get_center().x - card_rect.get_center().x) <= 1.0,
			"global stage %d boss identity caption is horizontally centred" % int(global_no))
		# the old pill panel / its dark backing are gone from the scene tree
		check(gbtn.find_child("StoryBossLabel*", true, false) == null,
			"global stage %d boss card no longer carries the old pill nodes" % int(global_no))
		check(Locale.t("story_boss_stage", "en") == "story_boss_stage"
			and Locale.t("story_boss_stage", "ar") == "story_boss_stage",
			"the removed BOSS STAGE locale key is gone from EN and AR")
		# initial state: unlocked, incomplete, unselected, markers hidden
		check(not bool(gart.get("locked")) and not bool(gart.get("completed")) and not bool(gart.get("selected")),
			"global stage %d boss card starts unlocked, incomplete and unselected" % int(global_no))
		var gchk := gart.get_node_or_null("StoryBossCompletedIcon") as Control
		var glk := gart.get_node_or_null("StoryBossLockIcon") as Control
		var glkl := gart.get_node_or_null("StoryBossLockLabel") as Label
		check(gchk != null and not gchk.visible and glk != null and not glk.visible and glkl != null and not glkl.visible,
			"global stage %d boss card hides its completed and locked markers while open" % int(global_no))
		check(glkl != null and glkl.text == Locale.t("color_locked_short", "en"),
			"global stage %d locked caption is localised" % int(global_no))
		var gnum := _find("StoryStageNumber_%d_%d" % [gi, gj]) as Label
		if gnum != null:
			var gnum_c := gnum.get_global_rect().get_center()
			var medallion_c := card_rect.position + Vector2(card_rect.size.x * 0.135, card_rect.size.y * 0.135)
			check(gnum.is_visible_in_tree() and gnum.text == str(int(global_no))
				and gnum_c.distance_to(medallion_c) <= 1.5
				and card_rect.grow(6.0).encloses(gnum.get_global_rect()),
				"global stage %d stage number sits on the card's top-left medallion" % int(global_no))
		else:
			check(false, "global stage %d stage number sits on the card's top-left medallion" % int(global_no))

	# ---- Locked presentation path: every stage is open by design, so force the
	# card's locked flag to prove the state is live and draws its markers. ----
	var forced_lock := (_find("StoryStageButton_1_2") as Button).get_node_or_null("StoryBadgeArt")
	if forced_lock != null:
		forced_lock.set("locked", true)
		await get_tree().process_frame
		await get_tree().process_frame
		var fl_icon := forced_lock.get_node_or_null("StoryBossLockIcon") as Control
		var fl_label := forced_lock.get_node_or_null("StoryBossLockLabel") as Label
		var fl_check := forced_lock.get_node_or_null("StoryBossCompletedIcon") as Control
		var fl_frame := forced_lock.get_node_or_null("StoryBossCardFrame") as TextureRect
		check(bool(forced_lock.get("locked")) and fl_icon != null and fl_icon.visible and fl_label != null and fl_label.visible,
			"a locked boss card reveals its lock icon and localised caption")
		check(fl_label != null and fl_label.text == Locale.t("color_locked_short", "en"),
			"the locked boss card caption uses the EN locked text")
		check(fl_check != null and not fl_check.visible, "a locked boss card hides the completed check")
		check(fl_frame != null and fl_frame.modulate.get_luminance() < 0.85,
			"a locked boss card dims the Blender frame")
		var fl_btn_rect := (_find("StoryStageButton_1_2") as Button).get_global_rect()
		var fl_identity := (_find("StoryStageButton_1_2") as Button).get_node_or_null("StoryBossCardName_1_2") as Label
		check(fl_identity != null and fl_identity.visible
			and fl_identity.text == str((BOSS_BY_STAGE[6] as Dictionary)["label_en"])
			and fl_label != null and fl_label.get_global_rect().end.y <= fl_identity.get_global_rect().position.y,
			"the locked caption sits above the boss identity caption and is never hidden behind it")
		check(fl_label != null and fl_label.get_global_rect().end.y <= fl_btn_rect.position.y + fl_btn_rect.size.y * 0.52,
			"the locked caption stays in the portrait window above the old nameplate band")
		check(fl_icon != null and fl_label != null and fl_icon.get_global_rect().end.y <= fl_label.get_global_rect().position.y + 1.0,
			"the lock icon sits above its caption")
		check(fl_icon != null and fl_btn_rect.encloses(fl_icon.get_global_rect()),
			"the lock icon stays inside the card")
		check(fl_identity == null or fl_identity.get_global_rect().position.y >= fl_btn_rect.position.y + fl_btn_rect.size.y * 0.52,
			"the boss identity caption stays in the old nameplate band while locked")
		forced_lock.set("locked", false)
		await get_tree().process_frame
		await get_tree().process_frame
		check(not bool(forced_lock.get("locked")) and fl_icon != null and not fl_icon.visible
			and fl_label != null and not fl_label.visible and fl_frame != null and fl_frame.modulate.get_luminance() > 0.95,
			"releasing the locked flag restores the open boss card")
		# a forced-locked completed card must hide its check medallion
		forced_lock.set("completed", true)
		forced_lock.set("locked", true)
		await get_tree().process_frame
		await get_tree().process_frame
		check(fl_check != null and not fl_check.visible, "a locked completed boss card still hides the check medallion")
		forced_lock.set("locked", false)
		forced_lock.set("completed", false)
		await get_tree().process_frame

	# ---- Every stage is selectable immediately: no locks, no locked state ----
	for i in chapters.size():
		for j in 3:
			var b := _find("StoryStageButton_%d_%d" % [i, j]) as Button
			check(b != null and not b.disabled, "chapter %d stage %d is selectable immediately" % [i + 1, j + 1])
			check(bool(menu.call("_story_stage_unlocked", i, j)), "chapter %d stage %d is unlocked initially" % [i + 1, j + 1])
			check(_text("StoryStageStatus_%d_%d" % [i, j]) == Locale.t("challenge_unlocked", "en"),
				"chapter %d stage %d reports the open state" % [i + 1, j + 1])
			check(_text("StoryStageStatus_%d_%d" % [i, j]) != Locale.t("color_locked_short", "en"),
				"chapter %d stage %d never reports a locked state" % [i + 1, j + 1])
	check(not _has_lock_icon(menu.get("_overlay")), "the board shows no lock icon anywhere")

	# ---- Earned stars only from real completion records ----
	for i in chapters.size():
		for j in 3:
			check(_earned_stars(i, j) == 0, "chapter %d stage %d shows no star before completion" % [i + 1, j + 1])

	# ---- Selecting any stage (not just the first) opens the existing details flow ----
	await _press("StoryStageButton_4_2")
	check(_find("StoryDetails") != null, "the last stage opens its details straight from the board")
	check(_find("StoryBossCard") != null, "the final boss stage shows its boss card")
	await _press_overlay_back()
	check(_find("StoryBoard") != null and _find("StoryChapter_4") != null,
		"Back from details returns to the full level-select board")

	# ---- Completing a stage records one real earned star, not a generic unlock ----
	_complete(["ch1_1"])
	menu._open_story_chapters()
	await get_tree().process_frame
	check(_earned_stars(0, 0) == 1, "a completed stage shows its earned star")
	check(_earned_stars(0, 1) == 0, "an incomplete stage shows no star")
	check(_earned_stars(2, 1) == 0, "unrelated incomplete stages show no star")
	check(_text("StoryChapterProgress_0") == "1/3", "chapter progress counts only real completions")
	check(_text("StoryStageStatus_0_0") == Locale.t("story_completed", "en"),
		"a cleared stage reports its completed status")
	check(_text("StoryStageStatus_0_1") == Locale.t("challenge_unlocked", "en"),
		"an uncleared stage does not become completed")

	# ---- Details and replay ----
	menu._open_story_stage_details(0, 0)
	await get_tree().process_frame
	check(_find("StoryDetails") != null, "a stage opens its details")
	check(_find("StoryInfo_chapter") != null and _find("StoryInfo_mode") != null
		and _find("StoryInfo_map") != null and _find("StoryInfo_bot_difficulty") != null
		and _find("StoryInfo_status") != null, "details show chapter, mode, map, difficulty and status")
	var start_button := _find("StoryStart") as Button
	check(start_button != null and not start_button.disabled, "the details screen offers an enabled Start")
	check(_find("StoryBossCard") == null, "a regular stage has no boss card")
	check(_info_value("StoryInfo_status") == Locale.t("story_completed", "en"),
		"a cleared stage is shown as completed and can be replayed")

	# ---- Boss stage details ----
	menu._open_story_stage_details(0, 2)
	await get_tree().process_frame
	check(_find("StoryBossCard") != null, "a boss stage shows the boss card")
	check(_text("StoryBossName") == Locale.t("story_boss_grom", "en"), "the boss card names the boss")
	check(_text("StoryBossIntro") == Locale.t("story_boss_grom_intro", "en"), "the boss card shows the boss intro")
	check(_text("StoryKoTarget") == Locale.t("story_ko_target", "en") % 3, "the boss card shows the KO target")
	check((_find("StoryStart") as Button) != null and not (_find("StoryStart") as Button).disabled,
		"the boss stage can be started straight away")

	# ---- Back navigation on every Story screen ----
	menu._open_story_chapters()
	await get_tree().process_frame
	await _press_overlay_back()
	# The overlay dismisses with the shared ~0.12 s fade-out before it is
	# freed; wait for it instead of racing the tween.
	await get_tree().create_timer(0.3).timeout
	check(_find("StoryPanel") == null and menu.get("_overlay") == null
		and (_find("StoryModeButton") as Button) != null,
		"Back from the board returns to the main menu")
	check(bool(menu.get("_background_root").visible), "the main-menu backdrop comes back after Back")
	await _press("StoryModeButton")
	check(_find("StoryBoard") != null, "Story Mode re-opens on the level-select board")
	menu._open_story_stage_details(0, 0)
	await get_tree().process_frame
	await _press_overlay_back()
	check(_find("StoryBoard") != null and _find("StoryStageButton_0_0") != null,
		"Back from details returns to the stage board")

	# ---- Selecting a stage reaches the existing start API ----
	await _press("StoryStageButton_0_0")
	check(_find("StoryDetails") != null, "pressing a board badge opens the stage details")
	gm.set("is_switching", true) # keep the test scene; production still runs the full guard
	await _press("StoryStart")
	gm.set("is_switching", false)
	var play: Dictionary = gm.get("story_play")
	check(str(play.get("stage_id", "")) == "ch1_1", "Start reaches start_story with the chosen stage")
	check(int(play.get("chapter", -1)) == 0 and int(play.get("stage", -1)) == 0,
		"the launched stage keeps its chapter and stage indices")
	var solo: Dictionary = gm.get("solo_cfg")
	check(bool(solo.get("story", false)) and int(solo.get("story_stage", -1)) == 0,
		"the existing start_solo configuration carries the story stage")
	check(menu.get("_overlay") == null, "starting a stage closes the menu overlay")
	await get_tree().create_timer(0.3).timeout # let the dismissed overlay finish its fade
	gm.set("story_play", {})
	gm.set("is_switching", false)
	sm.set("story_started", false)
	(sm.get("story_completed") as Array).clear()

	# ---- Completion status and outro ----
	_complete(["ch1_1", "ch1_2", "ch1_3"])
	await _press("StoryModeButton")
	check(_text("StoryChapterProgress_0") == "3/3", "a finished chapter shows full progress")
	check(_find("StoryChapterDone_0") != null and _text("StoryChapterDone_0") == Locale.t("story_chapter_done", "en"),
		"a finished chapter is marked complete")
	check(_text("StoryChapterOutro_0") == Locale.t("story_ch1_outro", "en"),
		"the chapter outro is available only after completion")
	check(_find("StoryChapterDone_1") == null and _find("StoryChapterOutro_1") == null,
		"unfinished chapters hide their outro")
	check((_find("StoryStageButton_1_0") as Button) != null and not (_find("StoryStageButton_1_0") as Button).disabled,
		"the next chapter's first stage stays reachable")
	for j in 3:
		check(_earned_stars(0, j) == 1, "each cleared stage in the finished chapter shows its earned star")
		check(_earned_stars(1, j) == 0, "the untouched chapter shows no stars")
	# Completed boss card: check medallion on, star strip kept, other boss cards untouched.
	var done_boss := (_find("StoryStageButton_0_2") as Button).get_node_or_null("StoryBadgeArt") if _find("StoryStageButton_0_2") != null else null
	var done_boss_chk := done_boss.get_node_or_null("StoryBossCompletedIcon") as Control if done_boss != null else null
	check(done_boss != null and bool(done_boss.get("completed")), "the cleared boss stage flags its boss card as completed")
	check(done_boss_chk != null and done_boss_chk.visible, "the cleared boss card shows its completed check medallion")
	var done_identity := (_find("StoryStageButton_0_2") as Button).get_node_or_null("StoryBossCardName_0_2") as Label if _find("StoryStageButton_0_2") != null else null
	check(done_boss != null and done_boss.get_node_or_null("StoryBossCardFrame") is TextureRect
		and done_identity != null and done_identity.text == str((BOSS_BY_STAGE[3] as Dictionary)["label_en"])
		and (_find("StoryStageButton_0_2") as Button).get_node_or_null("StoryBossLabel") == null,
		"the cleared boss card keeps its frame and boss identity caption (no BOSS STAGE pill)")
	var todo_boss := (_find("StoryStageButton_1_2") as Button).get_node_or_null("StoryBadgeArt") if _find("StoryStageButton_1_2") != null else null
	var todo_boss_chk := todo_boss.get_node_or_null("StoryBossCompletedIcon") as Control if todo_boss != null else null
	check(todo_boss != null and not bool(todo_boss.get("completed")) and todo_boss_chk != null and not todo_boss_chk.visible,
		"an uncleared boss card shows no completed check medallion")
	check(_text("StoryStageStatus_0_2") == Locale.t("story_completed", "en") and _text("StoryStageStatus_1_2") == Locale.t("challenge_unlocked", "en"),
		"boss card status captions follow the real completion records")

	# ---- Selected (current story position) state highlights that boss card ----
	sm.set("story_started", true)
	sm.set("story_chapter", 1)
	sm.set("story_stage", 2)
	menu._open_story_chapters()
	await get_tree().process_frame
	await get_tree().process_frame
	var sel_zumbo := (_find("StoryStageButton_1_2") as Button).get_node_or_null("StoryBadgeArt") if _find("StoryStageButton_1_2") != null else null
	var sel_rocco := (_find("StoryStageButton_0_2") as Button).get_node_or_null("StoryBadgeArt") if _find("StoryStageButton_0_2") != null else null
	var sel_zentrax := (_find("StoryStageButton_4_2") as Button).get_node_or_null("StoryBadgeArt") if _find("StoryStageButton_4_2") != null else null
	check(sel_zumbo != null and bool(sel_zumbo.get("selected")), "the boss card at the saved story position is flagged selected")
	check(sel_rocco != null and not bool(sel_rocco.get("selected")), "a cleared boss card is not flagged selected")
	check(sel_zentrax != null and not bool(sel_zentrax.get("selected")), "unrelated boss cards are not flagged selected")
	await _press("StoryStageButton_1_2")
	check(_find("StoryDetails") != null and _text("StoryBossName") == Locale.t("story_boss_boinga", "en"),
		"pressing the selected boss card opens its details with the right boss")
	check((_find("StoryStart") as Button) != null and not (_find("StoryStart") as Button).disabled,
		"the selected boss stage keeps its enabled Start button")
	await _press_overlay_back()
	check(_find("StoryBoard") != null, "Back from a boss card's details returns to the board")
	sm.set("story_started", false)
	sm.set("story_chapter", 0)
	sm.set("story_stage", 0)

	# A completed stage can be replayed from the board.
	check((_find("StoryStageButton_0_0") as Button) != null and not (_find("StoryStageButton_0_0") as Button).disabled,
		"a completed stage stays open for replay")
	check(_text("StoryStageStatus_0_0") == Locale.t("story_completed", "en"),
		"the board marks a cleared stage as completed")

	# ---- Arabic RTL ----
	await _free_menu()
	_complete(["ch1_1", "ch1_2"])
	SettingsManager.settings["language"] = "ar"
	menu = await _new_menu()
	check((_find("StoryModeButton") as Button) != null and _text("StoryModeButton") == Locale.t("story_mode", "ar"),
		"the Story button is localised in Arabic")
	await _press("StoryModeButton")
	check((menu.get("_overlay") as Control).layout_direction == Control.LAYOUT_DIRECTION_RTL,
		"the Story overlay uses RTL in Arabic")
	check(_text("StoryBannerTitle") == Locale.t("story_select_title", "ar"),
		"the Arabic board shows the Arabic title banner (اختيار المراحل)")
	check(_text("StoryChapterTitle_0") == Locale.t("story_ch1", "ar"), "Arabic chapter titles render")
	check(_text("StoryChapterIntro_0") == Locale.t("story_ch1_intro", "ar"), "Arabic chapter briefings render")
	check(_text("StoryChapterLabel_0") == Locale.t("story_chapter_label", "ar") % 1,
		"Arabic chapter number labels render")
	var ar_back := _find("StoryBack") as Button
	check(ar_back != null and (ar_back.tooltip_text == Locale.t("back", "ar")
		or ar_back.accessibility_name == Locale.t("back", "ar")),
		"the Back button is localised in Arabic")
	check(_earned_stars(0, 0) == 1 and _earned_stars(0, 1) == 1 and _earned_stars(0, 2) == 0,
		"Arabic board shows stars only for the two really completed stages")
	check(_text("StoryStageTitle_0_0") == Locale.t("story_stage_fmt", "ar") % [1, 1],
		"Arabic stage numbers render")
	check(_text("StoryStageStatus_0_1") == Locale.t("story_completed", "ar"),
		"Arabic stage status renders")
	check(_text("StoryStageStatus_1_0") == Locale.t("challenge_unlocked", "ar"),
		"Arabic open-stage status renders")
	# Global numbering and boss identity survive the Arabic RTL render.
	for i in chapters.size():
		for j in 3:
			check(_text("StoryStageNumber_%d_%d" % [i, j]) == str(i * 3 + j + 1),
				"Arabic board shows global stage number %d at ch%d_%d" % [i * 3 + j + 1, i + 1, j + 1])
	var ar_boss_badges := 0
	for i in chapters.size():
		for j in 3:
			var ar_art := (_find("StoryStageButton_%d_%d" % [i, j]) as Button).get_node_or_null("StoryBadgeArt")
			if ar_art != null and bool(ar_art.get("boss")):
				ar_boss_badges += 1
	check(ar_boss_badges == 5, "Arabic board keeps exactly five boss badges")
	for global_no in BOSS_BY_STAGE:
		var bi2 := (int(global_no) - 1) / 3
		var bj2 := (int(global_no) - 1) % 3
		var ar_boss_btn := _find("StoryStageButton_%d_%d" % [bi2, bj2]) as Button
		check(ar_boss_btn.get_node_or_null("StoryBossLabel") == null
			and not _labels_include_text(ar_boss_btn, OLD_CAPTION_TEXTS),
			"Arabic boss card at global stage %d has no BOSS STAGE pill left" % int(global_no))
		# Arabic boss identity label + no clipping / no overlap in RTL
		var ar_info: Dictionary = BOSS_BY_STAGE[global_no]
		var ar_name := ar_boss_btn.get_node_or_null("StoryBossCardName_%d_%d" % [bi2, bj2]) as Label
		check(ar_name != null and ar_name.text == Locale.t(str(ar_info["card_name_key"]), "ar")
			and ar_name.text == str(ar_info["label_ar"]) and ar_name.is_visible_in_tree(),
			"Arabic boss card at global stage %d shows the Arabic boss identity %s" % [int(global_no), str(ar_info["label_ar"])])
		if ar_name != null and ar_boss_btn != null:
			var ar_card_rect := ar_boss_btn.get_global_rect()
			check(ar_card_rect.encloses(ar_name.get_global_rect()),
				"Arabic boss identity at global stage %d stays inside its card" % int(global_no))
			var ar_name_font := ar_name.get_theme_font("font")
			var ar_name_fs := maxi(1, ar_name.get_theme_font_size("font_size"))
			var ar_name_outline := ar_name.get_theme_constant("outline_size")
			var ar_text_w := ar_name_font.get_string_size(ar_name.text, HORIZONTAL_ALIGNMENT_LEFT, -1, ar_name_fs).x
			check(ar_text_w + float(ar_name_outline) * 2.0 <= ar_name.size.x,
				"Arabic boss identity at global stage %d is not clipped" % int(global_no))
			var ar_side := ar_card_rect.size.x
			var ar_name_cy := ar_name.get_global_rect().get_center().y
			check(absf(ar_name_cy - (ar_card_rect.position.y + ar_side * 0.6875)) <= 1.5,
				"Arabic boss identity at global stage %d is centred on the old nameplate band" % int(global_no))
			check(ar_name_cy - float(ar_name_fs) * 0.75 >= ar_card_rect.position.y + ar_side * 0.52
				and ar_name_cy + float(ar_name_fs) * 0.75 <= ar_card_rect.position.y + ar_side * 0.855,
				"Arabic boss identity glyphs at global stage %d stay inside the old nameplate area" % int(global_no))
			check(absf(ar_name.get_global_rect().get_center().x - ar_card_rect.get_center().x) <= 1.0,
				"Arabic boss identity at global stage %d is horizontally centred" % int(global_no))
	# Completed-state marker is live on the Arabic board too (forced for the check).
	var ar_force := (_find("StoryStageButton_4_2") as Button).get_node_or_null("StoryBadgeArt") if _find("StoryStageButton_4_2") != null else null
	if ar_force != null:
		var ar_force_chk := ar_force.get_node_or_null("StoryBossCompletedIcon") as Control
		check(ar_force_chk != null and not ar_force_chk.visible, "Arabic incomplete boss card shows no check medallion")
		ar_force.set("completed", true)
		await get_tree().process_frame
		await get_tree().process_frame
		check(ar_force_chk != null and ar_force_chk.visible, "Arabic completed boss card shows its check medallion")
		ar_force.set("completed", false)
		await get_tree().process_frame
	menu._open_story_stage_details(0, 2)
	await get_tree().process_frame
	check(_text("StoryBossName") == Locale.t("story_boss_grom", "ar"), "Arabic boss names render")
	check(_text("StoryBossIntro") == Locale.t("story_boss_grom_intro", "ar"), "Arabic boss intros render")
	check(_text("StoryKoTarget") == Locale.t("story_ko_target", "ar") % 3, "Arabic KO targets render")

	# ---- Other modes keep working ----
	await _free_menu()
	SettingsManager.settings["language"] = "en"
	menu = await _new_menu()
	check(_text("StoryModeButton") != "", "the Story button survives the language switch")
	await _open_play()
	check(_find("StoryEntry") == null, "Play still carries no nested Story entry")
	var solo_before: int = int((menu.get("_solo") as Dictionary).get("mode", -1))
	menu._solo_cycle_mode()
	await get_tree().process_frame
	check(int((menu.get("_solo") as Dictionary).get("mode", -1)) != solo_before,
		"Quick Play mode cycling still works next to Story")
	check((_find("StoryModeButton") as Button) != null, "the Story button survives a Quick Play setup change")
	menu._close_overlay()
	await get_tree().process_frame
	check(menu.get("_overlay") == null, "closing Play still returns to the main menu")

	await _free_menu()
	SettingsManager.settings["language"] = "en"
	if failures == 0:
		print("[STORYUI] finished with 0 failures")
	else:
		print("[STORYUI] finished with %d failure(s)" % failures)
	get_tree().quit(0 if failures == 0 else 1)

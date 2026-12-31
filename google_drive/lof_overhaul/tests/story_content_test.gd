extends Node
## Story Mode Phase 3 content test (Part 1).
## Validates the authored data layer only: five chapters, three stages each,
## one boss per chapter, escalating KO targets, and complete EN/AR text keys.
## It never starts a match and never touches the real player profile.

const StoryCatalog := preload("res://scripts/story_catalog.gd")
const StoryBosses := preload("res://scripts/story_bosses.gd")
const Locale := preload("res://scripts/locale.gd")
const GameConstants := preload("res://scripts/game_constants.gd")

var failures := 0
var gm: Node


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	if ok:
		print("[STORY3] PASS ", label)
	else:
		failures += 1
		print("[STORY3] FAIL ", label)


func _locale_has(key: String) -> bool:
	var en: Dictionary = Locale.STRINGS["en"]
	var ar: Dictionary = Locale.STRINGS["ar"]
	if not en.has(key) or not ar.has(key):
		return false
	if str(en[key]).is_empty() or str(ar[key]).is_empty():
		return false
	if str(en[key]) == key or str(ar[key]) == key:
		return false
	return str(en[key]) != str(ar[key])


func run_test() -> void:
	gm = get_node_or_null("/root/GameManager")
	check(gm != null, "GameManager autoload is present in the SceneTree")

	var chapters: Array = StoryCatalog.CHAPTERS

	# ---- Shape: 5 chapters x 3 stages = 15 stages ----
	check(StoryCatalog.chapter_count() == 5, "the shipped catalog has five chapters")
	check(chapters.size() == 5, "CHAPTERS exposes five entries")
	var total := 0
	var ids: Array[String] = []
	for i in chapters.size():
		check(StoryCatalog.stage_count(i) == 3, "chapter %d has three stages" % (i + 1))
		total += StoryCatalog.stage_count(i)
	check(total == 15, "the catalog has fifteen stages in total")
	check(StoryCatalog.validate().is_empty(), "the shipped catalog validates with no errors")

	# ---- Stable ids ----
	for i in chapters.size():
		var chapter: Dictionary = chapters[i]
		check(str(chapter.get("id", "")) == "ch%d" % (i + 1), "chapter %d id is stable" % (i + 1))
		for s in 3:
			var id := StoryCatalog.stage_id(i, s)
			check(StoryCatalog.stage_count(i) == 3 and not StoryCatalog.find_stage(id).is_empty(), "stage %s resolves" % id)
			check(not ids.has(id), "stage id %s is unique" % id)
			ids.append(id)
	check(ids.size() == 15, "all fifteen stage ids were collected")

	# ---- Difficulty never uses Baby and escalates by chapter ----
	var seen_modes: Array[int] = []
	var max_diff := -1
	for i in chapters.size():
		for s in 3:
			var cfg := StoryCatalog.stage_config(i, s)
			check(int(cfg.get("difficulty", -1)) >= 0 and int(cfg.get("difficulty", -1)) <= 2,
				"%s stays on the original difficulty tiers" % StoryCatalog.stage_id(i, s))
			max_diff = maxi(max_diff, int(cfg.get("difficulty", 0)))
			var mode := int(cfg.get("mode", -1))
			if not seen_modes.has(mode):
				seen_modes.append(mode)
	check(seen_modes.size() >= 4, "the campaign uses at least four existing game modes")
	check(max_diff == 2, "the campaign reaches Hard without inventing a tier")

	# ---- One boss per chapter, always the third stage ----
	var boss_ids: Array[String] = []
	var last_target := 0
	for i in chapters.size():
		var chapter_bosses: Array[String] = []
		for s in 3:
			var cfg := StoryCatalog.stage_config(i, s)
			var boss_id := str(cfg.get("boss", ""))
			if boss_id.is_empty():
				check(int(cfg.get("target_kos", -1)) == 0, "ch%d_%d keeps a zero KO target without a boss" % [i + 1, s + 1])
			else:
				chapter_bosses.append(boss_id)
				boss_ids.append(boss_id)
				check(s == 2, "the boss fight is the third stage of chapter %d" % (i + 1))
				check(int(cfg.get("mode", -1)) == GameConstants.MODE_KNOCKOUT, "the boss fight runs on the existing Knockout mode")
				check(int(cfg.get("bots", 0)) == 1, "the boss fight fields the boss alone")
				var target := int(cfg.get("target_kos", 0))
				check(target > 0, "the boss fight has a KO target")
				check(target > last_target, "the KO target increases from %d to %d" % [last_target, target])
				last_target = target
				check(int(cfg.get("difficulty", -1)) == int(StoryBosses.profile(boss_id).get("difficulty", -2)),
					"%s stage difficulty matches its boss profile" % boss_id)
		check(chapter_bosses.size() == 1, "chapter %d has exactly one boss" % (i + 1))
	check(boss_ids.size() == 5, "the campaign has five boss fights")

	# ---- Boss profiles: five, distinct, escalating, existing AI tiers ----
	check(StoryBosses.count() == 5, "the boss table has five profiles")
	check(StoryBosses.validate().is_empty(), "the boss table validates with no errors")
	var styles: Array[String] = []
	var powers: Array[int] = []
	for i in boss_ids.size():
		var bid := boss_ids[i]
		check(StoryBosses.has(bid), "%s has a boss profile" % bid)
		var profile := StoryBosses.profile(bid)
		check(not profile.is_empty(), "%s profile is readable" % bid)
		check(not styles.has(StoryBosses.style_of(bid)), "%s has a unique behaviour style" % bid)
		styles.append(StoryBosses.style_of(bid))
		check(int(profile.get("difficulty", -1)) >= 0 and int(profile.get("difficulty", -1)) <= 2,
			"%s uses an original difficulty tier" % bid)
		powers.append(StoryBosses.power_of(bid))
	check(powers == [1, 2, 3, 4, 5], "boss power rises in design order")
	check(styles.size() == 5, "all five behaviour styles are distinct")

	# ---- Localised chapter and boss text (EN + AR) ----
	for i in chapters.size():
		var chapter: Dictionary = chapters[i]
		for meta_key in ["name_key", "intro_key", "outro_key"]:
			var key := str(chapter.get(meta_key, ""))
			check(not key.is_empty(), "chapter %d defines its %s" % [i + 1, meta_key])
			check(_locale_has(key), "chapter key %s exists in EN and AR" % key)
	for profile in StoryBosses.all():
		for meta_key in ["name_key", "intro_key"]:
			var key := str(profile.get(meta_key, ""))
			check(not key.is_empty(), "%s defines its %s" % [profile.get("id", "?"), meta_key])
			check(_locale_has(key), "boss key %s exists in EN and AR" % key)

	# ---- Approved review corrections stay exactly as signed off ----
	check(Locale.t("story_ch1", "ar") == "معركة السطوح", "chapter 1 Arabic title matches the approved text")
	check(Locale.t("story_boss_grom_intro", "ar") == "روكو بيهجم الأول ويفكر بعدين. خليك بتتحرك وخليه يضيّع هجمته.",
		"ROKKO Arabic intro matches the approved text")
	check(Locale.t("story_boss_boinga_intro", "ar") == "زومبو مش بيثبت على الأرض كتير. هاجمه بين النطّات.",
		"ZUMBO Arabic intro matches the approved text")
	check(Locale.t("story_boss_monitor_intro", "ar") == "فيكسور بيراقبك ويستنى، ويهجم أول ما تديله ضهرك.",
		"VEXOR Arabic intro matches the approved text")

	# ---- Progression helpers walk the authored content end to end ----
	var first := StoryCatalog.first_incomplete([])
	check(str(first.get("id", "")) == "ch1_1", "a fresh player starts at ch1_1")
	var walk_id := "ch1_1"
	var walk_count := 1
	while true:
		var nxt := StoryCatalog.next_stage(walk_id)
		if nxt.is_empty():
			break
		walk_id = str(nxt.get("id", ""))
		walk_count += 1
	check(walk_id == "ch5_3", "the successor chain ends at ch5_3")
	check(walk_count == 15, "the successor chain visits all fifteen stages")
	check(StoryCatalog.next_stage("ch5_3").is_empty(), "there is no stage after ch5_3")
	check(StoryCatalog.first_incomplete(ids).is_empty(), "a fully cleared campaign has no incomplete stage")

	# ---- Authoring guards catch broken data ----
	var broken: Array = chapters.duplicate(true)
	(broken[0]["stages"][2] as Dictionary)["boss"] = "boss_missing"
	check(StoryCatalog.validate(broken).size() > 0, "validation rejects an unknown boss reference")
	var broken_map: Array = chapters.duplicate(true)
	(broken_map[0]["stages"][0] as Dictionary)["map"] = 7   # trampoline map in FFA
	check(StoryCatalog.validate(broken_map).size() > 0, "validation rejects a map that does not fit the mode")
	var broken_meta: Array = chapters.duplicate(true)
	(broken_meta[0] as Dictionary)["outro_key"] = ""
	check(StoryCatalog.validate(broken_meta).size() > 0, "validation rejects a chapter without story text")

	# ---- The runtime uses the shipped table, not the test override ----
	if gm != null:
		gm.set("story_catalog_override", [])
		gm.set("story_catalog_override_active", false)
		var live: Array = gm.call("_story_chapters")
		check(live.size() == 5, "GameManager reads the shipped five-chapter table")
		check(str((StoryCatalog.first_incomplete([], live) as Dictionary).get("id", "")) == "ch1_1",
			"the runtime table starts at ch1_1")

	print("[STORY3] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)

extends Node
## Story Mode Phase 2 regression test.
## Uses the REAL autoload singletons from the SceneTree (never a preload clone)
## and calls their instance methods through call()/get()/set(), so the test
## never shadows an autoload with a Script resource.
## Covers: catalog, save/load, position tracking, completion idempotency,
## no progress on loss, old-save compatibility, and Baby/Quick Play isolation.

const StoryCatalog := preload("res://scripts/story_catalog.gd")
const Locale := preload("res://scripts/locale.gd")
const MatchDirector := preload("res://scripts/match_director.gd")

var failures := 0
var sm: Node
var gm: Node


func check(ok: bool, label: String) -> void:
	if ok:
		print("[STORY2] PASS ", label)
	else:
		failures += 1
		print("[STORY2] FAIL ", label)


func _ready() -> void:
	call_deferred("run_test")


## A small, valid fixture used only to exercise the catalog/progression logic.
## It is passed through GameManager.story_catalog_override, never written to disk.
func _fixture() -> Array:
	return [
		{"id": "ch1", "name_key": "story_ch1", "intro_key": "story_ch1_intro", "outro_key": "story_ch1_outro", "stages": [
			{"id": "ch1_1", "mode": 3, "map": 1, "bots": 2, "time": 60.0, "difficulty": 0, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch1_2", "mode": 0, "map": 0, "bots": 2, "time": 60.0, "difficulty": 0, "boss": "", "target_kos": 0, "event": ""},
		]},
		{"id": "ch2", "name_key": "story_ch2", "intro_key": "story_ch2_intro", "outro_key": "story_ch2_outro", "stages": [
			{"id": "ch2_1", "mode": 0, "map": 1, "bots": 2, "time": 60.0, "difficulty": 0, "boss": "", "target_kos": 0, "event": ""},
		]},
	]


func _reset_story_state() -> void:
	sm.set("story_chapter", 0)
	sm.set("story_stage", 0)
	sm.set("story_started", false)
	var completed: Array = sm.get("story_completed")
	completed.clear()
	gm.set("story_play", {})
	gm.set("story_catalog_override", [])
	gm.set("story_catalog_override_active", false)
	gm.set("is_switching", false)


func _results(rank: int) -> Array:
	return [{"id": 1, "name": "Player", "rank": rank, "stats": {"kos": 0, "grabs": 0, "hide_seconds": 0}}]


## Calls story_next() without letting a successful transition change the test
## scene. The production return value and state transition still run normally.
func _story_next_guarded() -> bool:
	gm.set("is_switching", true)
	var ok := bool(gm.call("story_next"))
	gm.set("is_switching", false)
	return ok


func run_test() -> void:
	sm = get_node("/root/SaveManager")
	gm = get_node("/root/GameManager")
	check(sm != null, "SaveManager autoload is present in the SceneTree")
	check(gm != null, "GameManager autoload is present in the SceneTree")
	if sm == null or gm == null:
		print("[STORY2] finished with %d failure(s)" % failures)
		get_tree().quit(1)
		return
	_reset_story_state()

	var fixture := _fixture()

	# ---- Catalog structural sanity (pure data/logic) ----
	check(StoryCatalog.validate(fixture).size() == 0, "fixture catalog validates with no errors")
	check(StoryCatalog.chapter_count(fixture) == 2, "chapter_count reads the fixture")
	check(StoryCatalog.stage_count(0, fixture) == 2, "stage_count reads the first chapter")
	check(StoryCatalog.stage_id(0, 0) == "ch1_1", "stage_id uses the stable chN_M format")
	var parsed := StoryCatalog.parse_stage_id("ch1_1")
	check(int(parsed.get("chapter", -1)) == 0 and int(parsed.get("stage", -1)) == 0, "parse_stage_id round-trips")
	check(StoryCatalog.parse_stage_id("nonsense").is_empty(), "parse_stage_id rejects bad ids")
	check(str(StoryCatalog.find_stage("ch1_2", fixture).get("id", "")) == "ch1_2", "find_stage resolves a stage")
	check(str(StoryCatalog.next_stage("ch1_1", fixture).get("id", "")) == "ch1_2", "next_stage walks within a chapter")
	check(str(StoryCatalog.next_stage("ch1_2", fixture).get("id", "")) == "ch2_1", "next_stage crosses to the next chapter")
	check(StoryCatalog.next_stage("ch2_1", fixture).is_empty(), "next_stage is empty after the last stage")
	check(str(StoryCatalog.first_incomplete([], fixture).get("id", "")) == "ch1_1", "first_incomplete starts at ch1_1")
	check(str(StoryCatalog.first_incomplete(["ch1_1"], fixture).get("id", "")) == "ch1_2", "first_incomplete skips completed stages")
	check(StoryCatalog.first_incomplete(["ch1_1", "ch1_2", "ch2_1"], fixture).is_empty(), "first_incomplete is empty when all stages are done")

	# ---- SaveManager: defaults, idempotency, position, persistence ----
	check(int(sm.get("story_chapter")) == 0, "story_chapter defaults to 0")
	check(int(sm.get("story_stage")) == 0, "story_stage defaults to 0")
	check(bool(sm.get("story_started")) == false, "story_started defaults to false")
	check((sm.get("story_completed") as Array).is_empty(), "story_completed defaults to empty")

	check(bool(sm.call("complete_story_stage", "")) == false, "complete_story_stage rejects an empty id")
	check((sm.get("story_completed") as Array).is_empty(), "rejected id adds nothing")
	check(bool(sm.call("complete_story_stage", "ch1_1")) == true, "first completion of ch1_1 succeeds")
	check((sm.get("story_completed") as Array).size() == 1, "completion recorded once")
	check(bool(sm.call("complete_story_stage", "ch1_1")) == false, "second completion of ch1_1 is rejected (idempotent)")
	check((sm.get("story_completed") as Array).size() == 1, "no duplicate completion recorded")
	check(bool(sm.call("story_stage_completed", "ch1_1")) == true, "story_stage_completed reports ch1_1 as done")
	check(bool(sm.call("story_stage_completed", "ch1_2")) == false, "story_stage_completed reports ch1_2 as not done")

	sm.call("set_story_position", 0, 1, true)
	check(int(sm.get("story_chapter")) == 0 and int(sm.get("story_stage")) == 1, "set_story_position stores chapter/stage")
	check(bool(sm.get("story_started")) == true, "set_story_position marks the run started")

	# Save, reload from disk, and confirm the [story] section survives a restart.
	sm.call("save_profile")
	sm.call("load_profile")
	check(int(sm.get("story_chapter")) == 0 and int(sm.get("story_stage")) == 1, "story position survives save/reload")
	check(bool(sm.get("story_started")) == true, "story_started survives save/reload")
	check(bool(sm.call("story_stage_completed", "ch1_1")) == true, "completed stage survives save/reload")

	# ---- GameManager: offline-only session and safe no-op paths ----
	_reset_story_state()
	gm.set("story_catalog_override_active", true)   # request the explicit empty catalog
	check(bool(gm.call("story_session")) == false, "story_session is false with no active stage")
	check(bool(gm.call("start_story")) == false, "start_story is false with an empty catalog")
	check(bool(gm.call("story_next")) == false, "story_next is false outside a session")
	check(bool(gm.call("story_retry")) == false, "story_retry is false outside a session")
	var empty_result = gm.call("story_register_results", [])
	check(empty_result is Dictionary and (empty_result as Dictionary).is_empty(), "story_register_results returns {} outside a session")

	gm.set("story_play", {"chapter": 9, "stage": 9, "stage_id": "ch9_9", "registered": false})
	check(bool(gm.call("story_session")) == true, "story_session is true while a story stage is active (offline)")
	check(bool(gm.call("story_retry")) == false, "story_retry is false for an invalid stage id")
	gm.set("story_play", {"chapter": 1, "stage": 0, "stage_id": "ch2_1", "registered": true})
	gm.set("story_catalog_override", fixture)
	check(bool(gm.call("story_next")) == false, "story_next is false after the final stage (no scene change)")

	# ---- GameManager: loss never advances progress ----
	_reset_story_state()
	gm.set("story_catalog_override", fixture)
	gm.set("story_play", {"chapter": 0, "stage": 0, "stage_id": "ch1_1", "registered": false})
	var r_loss = gm.call("story_register_results", _results(2))
	check(bool(r_loss.get("win", true)) == false, "loss: win is false")
	check(bool(r_loss.get("completed", true)) == false, "loss: completed is false")
	check(bool(r_loss.get("advanced", true)) == false, "loss: advanced is false")
	check((sm.get("story_completed") as Array).is_empty(), "loss records no completion")
	check(_story_next_guarded() == false, "loss: story_next is rejected")
	check(str((gm.get("story_play") as Dictionary).get("stage_id", "")) == "ch1_1", "loss: story_next leaves the stage unchanged")
	check(int(sm.get("story_stage")) == 0, "loss: story_next leaves the saved position unchanged")

	# ---- GameManager: win advances exactly once ----
	gm.set("story_play", {"chapter": 0, "stage": 0, "stage_id": "ch1_1", "registered": false})
	var r_win = gm.call("story_register_results", _results(1))
	check(bool(r_win.get("win", false)) == true, "win: win is true")
	check(bool(r_win.get("completed", false)) == true, "win: completed is true")
	check(bool(r_win.get("advanced", false)) == true, "win: advanced is true")
	check(str(r_win.get("next_stage_id", "")) == "ch1_2", "win: next stage is ch1_2")
	check((sm.get("story_completed") as Array).size() == 1, "win records exactly one completion")
	check(int(sm.get("story_stage")) == 1, "win advances the saved position to the next stage")

	# ---- Duplicate registration of the same attempt is rejected ----
	var r_dup = gm.call("story_register_results", _results(1))
	check(bool(r_dup.get("duplicate", false)) == true, "second registration is flagged duplicate")
	check(bool(r_dup.get("completed", true)) == false, "duplicate registration does not complete again")
	check(bool(r_dup.get("advanced", true)) == false, "duplicate registration does not advance again")
	check((sm.get("story_completed") as Array).size() == 1, "duplicate registration leaves completion count unchanged")

	# ---- A natural win unlocks story_next; the transition grants nothing ----
	check(_story_next_guarded() == true, "win: story_next is allowed after completing the stage")
	check(str((gm.get("story_play") as Dictionary).get("stage_id", "")) == "ch1_2", "win: story_next launches ch1_2")
	check(int(sm.get("story_stage")) == 1, "win: story_next keeps the saved position at ch1_2")
	check((sm.get("story_completed") as Array).size() == 1, "win: story_next grants no extra completion")

	# ---- A loss plus a duplicate result cannot open the next stage ----
	gm.set("story_play", {"chapter": 0, "stage": 1, "stage_id": "ch1_2", "registered": false})
	var r_loss_next = gm.call("story_register_results", _results(2))
	check(bool(r_loss_next.get("win", true)) == false, "next-stage loss: win is false")
	var r_dup_next = gm.call("story_register_results", _results(1))
	check(bool(r_dup_next.get("duplicate", false)) == true, "next-stage duplicate: second result is flagged duplicate")
	check(bool(r_dup_next.get("completed", true)) == false, "next-stage duplicate: no completion is recorded")
	check(bool(r_dup_next.get("advanced", true)) == false, "next-stage duplicate: no advancement is recorded")
	check(_story_next_guarded() == false, "next-stage duplicate: story_next is rejected")
	check(str((gm.get("story_play") as Dictionary).get("stage_id", "")) == "ch1_2", "next-stage duplicate: the stage stays ch1_2")
	check(int(sm.get("story_stage")) == 1, "next-stage duplicate: the saved position does not move")
	check((sm.get("story_completed") as Array).size() == 1, "next-stage duplicate: completion count is unchanged")

	# ---- Replaying an already-completed stage cannot advance again ----
	gm.set("story_play", {"chapter": 0, "stage": 0, "stage_id": "ch1_1", "registered": false})
	var r_replay = gm.call("story_register_results", _results(1))
	check(bool(r_replay.get("completed", true)) == false, "replay of a completed stage does not complete again")
	check(bool(r_replay.get("advanced", true)) == false, "replay of a completed stage does not advance")
	check((sm.get("story_completed") as Array).size() == 1, "replay keeps one completion")
	check(int(sm.get("story_stage")) == 1, "replay does not rewind the saved position")
	check(bool(sm.call("story_stage_completed", "ch1_1")) == true, "replay keeps ch1_1 marked complete")

	# ---- Losing a completed-stage replay still cannot open the next stage ----
	gm.set("story_play", {"chapter": 0, "stage": 0, "stage_id": "ch1_1", "registered": false, "won": false})
	var r_replay_loss = gm.call("story_register_results", _results(2))
	check(bool(r_replay_loss.get("win", true)) == false, "replay loss: win is false")
	check(bool(r_replay_loss.get("completed", true)) == false, "replay loss: no completion is recorded")
	check(bool(r_replay_loss.get("advanced", true)) == false, "replay loss: no advancement is recorded")
	check((sm.get("story_completed") as Array).size() == 1, "replay loss: completion count is unchanged")
	check(_story_next_guarded() == false, "replay loss: story_next is rejected")
	check(int(sm.get("story_stage")) == 1, "replay loss: the saved position is unchanged")

	# ---- A completed stage can be relaunched, still without a new reward ----
	gm.set("is_switching", true)
	var retry_ok := bool(gm.call("story_retry"))
	gm.set("is_switching", false)
	check(retry_ok == true, "replay: story_retry can relaunch a completed stage")
	check((sm.get("story_completed") as Array).size() == 1, "replay: story_retry grants no extra completion")
	check(str((gm.get("story_play") as Dictionary).get("stage_id", "")) == "ch1_1", "replay: story_retry keeps the stage id")

	# ---- Final stage reports final=true and no next stage ----
	gm.set("story_play", {"chapter": 1, "stage": 0, "stage_id": "ch2_1", "registered": false})
	var r_final = gm.call("story_register_results", _results(1))
	check(bool(r_final.get("completed", false)) == true, "final stage completes")
	check(bool(r_final.get("final", false)) == true, "final stage flags final=true")
	check(str(r_final.get("next_stage_id", "x")) == "", "final stage has no next stage id")
	check((sm.get("story_completed") as Array).size() == 2, "final stage completion is recorded once")
	check(_story_next_guarded() == false, "final stage: story_next is false because no stage follows")
	check(str((gm.get("story_play") as Dictionary).get("stage_id", "")) == "ch2_1", "final stage: story_next leaves the stage unchanged")

	# ---- Old save without a [story] section loads with safe defaults ----
	var legacy := ConfigFile.new()
	legacy.set_value("profile", "profile_version", 2)
	legacy.set_value("profile", "name", "Legacy")
	legacy.set_value("profile", "color", 0)
	legacy.set_value("stats", "matches", 1)
	check(legacy.save("user://profile.cfg") == OK, "legacy profile without [story] written")
	sm.call("load_profile")
	check(int(sm.get("story_chapter")) == 0, "old save: story_chapter defaults to 0")
	check(int(sm.get("story_stage")) == 0, "old save: story_stage defaults to 0")
	check(bool(sm.get("story_started")) == false, "old save: story_started defaults to false")
	check((sm.get("story_completed") as Array).is_empty(), "old save: story_completed defaults to empty")

	# ---- Locale tables stay complete and Baby stays translated ----
	check(Locale.t("bot_baby", "en") == "Baby", "locale Baby EN key")
	check(Locale.t("bot_baby", "ar") == "بيبي (Baby)", "locale Baby AR key")
	var en_keys: Array = Locale.STRINGS["en"].keys()
	var ar_keys: Array = Locale.STRINGS["ar"].keys()
	en_keys.sort()
	ar_keys.sort()
	check(en_keys == ar_keys, "every EN string has an AR counterpart")

	# ---- Baby / Quick Play are untouched ----
	check(GameManager.BOT_DIFFICULTY_BABY == 3, "Baby keeps its additive id")
	check(GameManager.sanitize_bot_difficulty(30) == GameManager.BOT_DIFFICULTY_HARD, "difficulty clamp still returns Hard")
	check(GameManager.next_bot_difficulty(GameManager.BOT_DIFFICULTY_BABY) == GameManager.BOT_DIFFICULTY_EASY, "Baby still cycles to Easy")
	check(MatchDirector.adaptive_difficulty(6, 2, 300, 5) == 1, "Quick Play director still returns Medium for normal progression")
	check(MatchDirector.adaptive_difficulty(20, 11, 1200, 15) == 2, "Quick Play director still returns Hard for proven players")

	# Leave global state clean for any later scene in this process.
	_reset_story_state()
	print("[STORY2] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)

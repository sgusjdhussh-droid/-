extends Node
## Story Mode stage-start integration test (Phase 3 Part 2, Task 5B).
## Uses the REAL autoload singletons from the SceneTree (never a preload clone)
## and calls their instance methods through call()/get()/set(), so the test
## never shadows an autoload with a Script resource.
## Covers: Start -> start_story -> authored match configuration (mode, map,
## bots, duration, difficulty, boss, KO target), the results ->
## story_register_results progression wiring (win advances once, loss never,
## replay never duplicates), retry through the production Play Again path, and
## the untouched non-story/Quick Play results flow.

const StoryCatalog := preload("res://scripts/story_catalog.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const ResultsScene := preload("res://scenes/ui/results_screen.tscn")

var failures := 0
var sm: Node
var gm: Node
var settings: Node


func check(ok: bool, label: String) -> void:
	if ok:
		print("[STORY5B] PASS ", label)
	else:
		failures += 1
		print("[STORY5B] FAIL ", label)


func _ready() -> void:
	call_deferred("run_test")


func _reset_story_state() -> void:
	sm.set("story_chapter", 0)
	sm.set("story_stage", 0)
	sm.set("story_started", false)
	(sm.get("story_completed") as Array).clear()
	gm.set("story_play", {})
	gm.set("is_switching", false)


## Starts a stage without letting the real scene change leave the test scene.
## The production start path and every state transition still run normally.
func _start_guarded(chapter: int, stage: int) -> bool:
	gm.set("is_switching", true)
	var ok := bool(gm.call("start_story", chapter, stage))
	gm.set("is_switching", false)
	return ok


## The production Play Again path: results screen helper -> story_retry.
func _retry_via_button() -> void:
	var rs: Control = ResultsScene.instantiate()
	add_child(rs)
	gm.set("is_switching", true)
	rs.call("_play_again")
	gm.set("is_switching", false)
	rs.queue_free()
	await get_tree().process_frame


## The production results flow: round end -> show_results -> registration.
func _deliver(local_rank: int) -> void:
	var rs: Control = ResultsScene.instantiate()
	add_child(rs)
	rs.call("show_results", _rows(local_rank), "ROUND OVER", false)
	await get_tree().process_frame
	rs.queue_free()
	await get_tree().process_frame


func _rows(local_rank: int) -> Array:
	return [
		{"id": 1, "name": "Player", "color": 0, "rank": local_rank, "points": 3,
			"falls": 1, "kos": 2, "ko_mode": true, "total": 3, "bot": false, "stats": {}},
		{"id": 100, "name": "Bot", "color": 2, "rank": 2 if local_rank == 1 else 1,
			"points": 2, "falls": 2, "kos": 1, "ko_mode": true, "total": 0, "bot": true,
			"stats": {}},
	]


func run_test() -> void:
	sm = get_node("/root/SaveManager")
	gm = get_node("/root/GameManager")
	settings = get_node("/root/SettingsManager")
	check(sm != null and gm != null and settings != null, "autoloads are present in the SceneTree")
	if sm == null or gm == null or settings == null:
		print("[STORY5B] finished with %d failure(s)" % failures)
		get_tree().quit(1)
		return
	_reset_story_state()

	var catalog: Array = StoryCatalog.CHAPTERS
	var cfg: Dictionary = StoryCatalog.stage_config(0, 0, catalog)
	check(not cfg.is_empty(), "stage 1-1 exists in the catalog")

	# ---- 1. An unlocked regular stage launches with its authored setup ----
	check(_start_guarded(0, 0), "Start launches an unlocked regular stage")
	var play: Dictionary = gm.get("story_play")
	check(str(play.get("stage_id", "")) == "ch1_1", "the session keeps the chosen stage id")
	check(int(play.get("chapter", -1)) == 0 and int(play.get("stage", -1)) == 0,
		"the session keeps chapter and stage indices")
	var solo: Dictionary = gm.get("solo_cfg")
	check(int(solo.get("mode", -1)) == int(cfg["mode"]), "mode matches the stage config")
	check(int(solo.get("map", -1)) == int(cfg["map"]), "map matches the stage config")
	check(int(solo.get("bots", -1)) == int(cfg["bots"]), "bot count matches the stage config")
	check(absf(float(solo.get("round_time", 0.0)) - float(cfg["time"])) < 0.01,
		"round duration matches the stage config")
	check(int(solo.get("bot_difficulty", -1)) == int(cfg["difficulty"]),
		"bot difficulty matches the stage config")
	check(bool(solo.get("story", false)) and int(solo.get("story_stage", -1)) == 0,
		"the match config carries the story stage")
	check(str(solo.get("boss", "")) == "", "a regular stage carries no boss id")

	# ---- 2. A boss stage keeps its boss configuration and KO target ----
	check(bool(sm.call("complete_story_stage", "ch1_1")), "ch1_1 can be completed")
	check(bool(sm.call("complete_story_stage", "ch1_2")), "ch1_2 can be completed")
	var boss_cfg: Dictionary = StoryCatalog.stage_config(0, 2, catalog)
	check(not boss_cfg.is_empty() and str(boss_cfg.get("boss", "")) != "",
		"stage 1-3 is a boss stage in the catalog")
	check(_start_guarded(0, 2), "Start launches the unlocked boss stage")
	var boss_solo: Dictionary = gm.get("solo_cfg")
	check(str(boss_solo.get("boss", "")) == str(boss_cfg["boss"]), "the boss id reaches the match config")
	check(int(boss_solo.get("target_kos", -1)) == int(boss_cfg["target_kos"])
		and int(boss_cfg["target_kos"]) > 0, "the KO target reaches the match config")
	check(int(boss_solo.get("mode", -1)) == GameConstants.MODE_KNOCKOUT,
		"boss stages run in Knockout mode")
	check(int(boss_solo.get("bot_difficulty", -1)) == int(boss_cfg["difficulty"]),
		"boss difficulty matches the stage config")
	check(absf(float(boss_solo.get("round_time", 0.0)) - float(boss_cfg["time"])) < 0.01,
		"boss round duration matches the stage config")
	check(str((gm.get("story_play") as Dictionary).get("stage_id", "")) == "ch1_3",
		"the boss session keeps its stage id")

	# ---- 3. A win through the real results flow advances exactly once ----
	_reset_story_state()
	check(_start_guarded(0, 0), "the regular stage starts for the win flow")
	var xp0 := int(sm.get("last_xp_earned"))
	var coins0 := int(sm.get("last_coins_earned"))
	var lvl0 := int(sm.get("last_level_after"))
	await _deliver(1) # local player ranked 1 -> win
	check((sm.get("story_completed") as Array).has("ch1_1"), "a win marks the stage completed")
	check(bool((gm.get("story_play") as Dictionary).get("won", false)), "the win is recorded on the session")
	check(int(sm.get("story_stage")) == 1, "the saved position advances to the next stage")
	check(int(sm.get("last_xp_earned")) == xp0 and int(sm.get("last_coins_earned")) == coins0
		and int(sm.get("last_level_after")) == lvl0,
		"registration grants no XP or coins of its own")
	await _deliver(1) # the same attempt delivered again
	check((sm.get("story_completed") as Array).count("ch1_1") == 1,
		"a repeated result grants no second completion")
	check(int(sm.get("story_stage")) == 1, "a repeated result never advances twice")

	# ---- 4. A loss never advances ----
	_reset_story_state()
	check(_start_guarded(0, 0), "the regular stage starts for the loss flow")
	await _deliver(2) # local player ranked 2 -> loss
	check(not (sm.get("story_completed") as Array).has("ch1_1"), "a loss grants no completion")
	check(int(sm.get("story_stage")) == 0, "a loss leaves the saved position unchanged")
	check(not bool((gm.get("story_play") as Dictionary).get("won", false)),
		"the loss is not recorded as a win")

	# ---- 5. Retry through the production Play Again path keeps the setup ----
	var rotate := bool(settings.get_setting("rotate_maps"))
	settings.set_setting("rotate_maps", true) # auto rotation is on by default
	check(bool((gm.get("story_play") as Dictionary).get("registered", false)),
		"the lost attempt was registered")
	await _retry_via_button()
	var retry_play: Dictionary = gm.get("story_play")
	check(str(retry_play.get("stage_id", "")) == "ch1_1", "Play Again relaunches the same stage")
	check(not bool(retry_play.get("registered", false)), "Play Again opens a fresh registration attempt")
	var retry_solo: Dictionary = gm.get("solo_cfg")
	check(int(retry_solo.get("map", -1)) == int(cfg["map"]), "retry keeps the stage's map despite auto rotation")
	check(absf(float(retry_solo.get("round_time", 0.0)) - float(cfg["time"])) < 0.01,
		"retry keeps the stage's round duration")
	check(int(retry_solo.get("bot_difficulty", -1)) == int(cfg["difficulty"]),
		"retry keeps the stage's bot difficulty")
	await _deliver(1) # win on the retried attempt
	check((sm.get("story_completed") as Array).has("ch1_1"),
		"a win after a retry advances the stage")
	check((sm.get("story_completed") as Array).count("ch1_1") == 1,
		"the retry win grants no duplicate completion")
	settings.set_setting("rotate_maps", rotate)

	# ---- 6. Non-story / Quick Play results stay untouched ----
	gm.set("is_switching", true)
	gm.call("leave_match")
	gm.set("is_switching", false)
	check(not bool(gm.call("story_session")), "leaving the match clears the story session")
	var snapshot: Array = (sm.get("story_completed") as Array).duplicate()
	var pos_before := int(sm.get("story_stage"))
	await _deliver(1) # a win delivered with no story session
	check((sm.get("story_completed") as Array) == snapshot,
		"results without a story session change no story progress")
	check(int(sm.get("story_stage")) == pos_before,
		"results without a story session change no saved position")
	var rs: Control = ResultsScene.instantiate()
	add_child(rs)
	gm.set("is_switching", true)
	rs.call("_play_again")
	gm.set("is_switching", false)
	rs.queue_free()
	await get_tree().process_frame
	check(not bool(gm.call("story_session")), "Play Again without a story session never starts a story")
	check(not (gm.get("solo_cfg") as Dictionary).is_empty(),
		"Play Again without a story session still restarts the solo match")

	# ---- 7. The launch flow is identical in Arabic and English ----
	var lang := str(settings.get_setting("language"))
	settings.set_setting("language", "ar")
	_reset_story_state()
	check(_start_guarded(0, 0), "the stage starts under the Arabic locale")
	var ar_solo: Dictionary = gm.get("solo_cfg")
	check(int(ar_solo.get("map", -1)) == int(cfg["map"])
		and absf(float(ar_solo.get("round_time", 0.0)) - float(cfg["time"])) < 0.01
		and int(ar_solo.get("bot_difficulty", -1)) == int(cfg["difficulty"]),
		"the Arabic launch keeps the authored stage setup")
	settings.set_setting("language", lang)
	_reset_story_state()

	print("[STORY5B] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)

extends Node
## Autoload: GameManager
## Global flow: input action registration, scene transitions with a fade,
## toast messages, translation helper and small platform helpers.

const Locale := preload("res://scripts/locale.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const MatchDirector := preload("res://scripts/match_director.gd")
const StoryCatalog := preload("res://scripts/story_catalog.gd")

const BOT_DIFFICULTY_EASY := 0
const BOT_DIFFICULTY_MEDIUM := 1
const BOT_DIFFICULTY_HARD := 2
## Additive id: the original three values keep their meaning everywhere (saves,
## LAN configs and the three AI profile tables). Baby is a handicap layer on top
## of Easy, so no existing table index has to move.
const BOT_DIFFICULTY_BABY := 3
const BOT_DIFFICULTY_COUNT := 4
const BOT_DIFFICULTY_ORDER := [BOT_DIFFICULTY_BABY, BOT_DIFFICULTY_EASY, BOT_DIFFICULTY_MEDIUM, BOT_DIFFICULTY_HARD]

const SCENE_MAIN_MENU := "res://scenes/main_menu.tscn"
const SCENE_LOBBY := "res://scenes/lobby.tscn"
const SCENE_ARENA := "res://scenes/arena.tscn"
const SCENE_TUTORIAL := "res://scenes/tutorial.tscn"

const RankManager := preload("res://scripts/rank_manager.gd")

## Classic tournament: a chain of active stages where the worst players are
## eliminated. Historical map IDs remain stable, but retired falling-floor maps
## are never inserted into a new tournament.
##   1. Cloud Arena (8 -> 6)       2. Obstacle race (6 -> 4)
##   3. Swim run (4 -> 2)          4. Mini Ring final (2 -> champion)
const CLASSIC_START_PLAYERS := 8
const CLASSIC_STAGES := [
	{"key": "classic_stage_floor", "mode": 0, "time": 75.0, "keep": 6, "maps": [0]},
	{"key": "classic_stage_race", "mode": 5, "time": 100.0, "keep": 4, "maps": [23]},
	{"key": "classic_stage_swim", "mode": 5, "time": 90.0, "keep": 2, "maps": [25]},
	{"key": "classic_stage_final", "mode": 0, "time": 90.0, "keep": 1, "maps": [1]},
]
var classic: Dictionary = {}    # host / solo side tournament state; empty = no tournament running
var classic_info: Dictionary = {}       # last stage summary, identical on every peer (see classic_receive)
var classic_rank_done := false          # rank/progression are applied once per tournament and player
var classic_progression_totals: Dictionary = {}
var classic_progression_stages: Array[int] = []
signal classic_info_changed

var practice_mode := false      # solo free-for-all with respawns
var solo_cfg: Dictionary = {}   # offline match configuration (see default_cfg)

# Story Mode: offline-only sessions layered on top of a normal solo match.
# `story_play` is transient (one stage attempt); the durable position lives in
# SaveManager's [story] section. `story_catalog_override` is the injection seam
# used by tests; empty means "use the shipped catalog". The explicit active flag
# lets a test request a genuinely empty catalog after shipped content exists.
var story_play: Dictionary = {}
var story_catalog_override: Array = []
var story_catalog_override_active := false

var pending_message := ""
var ui_theme: Theme = null
var is_switching := false

## Strong references to the core resources the loading screen preloaded
## (scenes, shaders, main-menu/HUD art and icons). load_threaded_get results
## used to live in a local variable and be dropped; keeping the PackedScenes
## here means scene changes reuse them instead of hitting the loader again,
## and the resources cannot be evicted between the menu and the first match.
## Map thumbnails and the realistic surface textures are deliberately NOT
## retained here (see loading_screen's retention policy) to bound memory.
## The core set is ~120 small entries; the soft cap stops unbounded growth.
const RESOURCE_CACHE_SOFT_CAP := 160
var _resource_cache: Dictionary = {}   # path -> Resource


func cache_resource(path: String, res: Resource) -> void:
	if res == null or path == "" or _resource_cache.has(path):
		return
	if _resource_cache.size() >= RESOURCE_CACHE_SOFT_CAP:
		return
	_resource_cache[path] = res


func cached_resource(path: String) -> Resource:
	return _resource_cache.get(path) as Resource


func cached_resource_count() -> int:
	return _resource_cache.size()

var _overlay_layer: CanvasLayer
var _fade: ColorRect
var _toast_box: VBoxContainer


func _ready() -> void:
	process_mode = Node.PROCESS_MODE_ALWAYS
	randomize()
	_register_input_actions()
	call_deferred("_setup_overlay")
	NetworkManager.host_disconnected.connect(_on_host_disconnected)
	NetworkManager.kicked.connect(_on_kicked)
	NetworkManager.player_joined.connect(func(_id: int, pname: String) -> void: toast(t("joined") % pname))
	NetworkManager.player_left.connect(func(_id: int, pname: String) -> void: toast(t("left") % pname))


# ---------------------------------------------------------------------------
# Translation

func t(key: String) -> String:
	return Locale.t(key, str(SettingsManager.get_setting("language")))


func is_rtl() -> bool:
	return str(SettingsManager.get_setting("language")) == "ar"


# ---------------------------------------------------------------------------
# Scene flow

func go_to_main_menu() -> void:
	classic.clear()
	story_play.clear()
	go_to_scene(SCENE_MAIN_MENU)


func go_to_lobby() -> void:
	practice_mode = false
	go_to_scene(SCENE_LOBBY)


func go_to_arena() -> void:
	go_to_scene(SCENE_ARENA)


var tutorial_open_parkour := false


func start_tutorial(open_parkour := false) -> void:
	tutorial_open_parkour = open_parkour
	practice_mode = false
	NetworkManager.leave()
	go_to_scene(SCENE_TUTORIAL)


func classic_active() -> bool:
	return not classic.is_empty()


## True on EVERY peer while a tournament stage is being played (host, clients and spectators).
func classic_session() -> bool:
	if NetworkManager.online:
		return bool(NetworkManager.cfg.get("classic", false))
	return not classic.is_empty()


func _my_id() -> int:
	return multiplayer.get_unique_id() if NetworkManager.online else 1


## Starts one authoritative progression accumulator for the whole tournament.
func begin_classic_progression() -> void:
	classic_rank_done = false
	classic_progression_totals = {"drops": 0, "grabs": 0, "hide_seconds": 0}
	classic_progression_stages.clear()


func start_classic_online() -> void:
	if not NetworkManager.online or not NetworkManager.is_host:
		return
	var humans: Array = NetworkManager.players.keys()
	var total := clampi(maxi(CLASSIC_START_PLAYERS, humans.size()), humans.size(), GameConstants.MAX_TOTAL)
	classic = {"stage": 0, "total": total, "count": total, "online": true, "out": [], "bots": total - humans.size()}
	begin_classic_progression()
	_classic_launch()


func start_classic() -> void:
	classic = {"stage": 0, "count": CLASSIC_START_PLAYERS, "total": CLASSIC_START_PLAYERS, "bots": CLASSIC_START_PLAYERS - 1}
	begin_classic_progression()
	_classic_launch()


func classic_next() -> void:
	if classic_active() and (not NetworkManager.online or NetworkManager.is_host):
		_classic_launch()


func classic_stage_title() -> String:
	var stage := int(get_match_config().get("classic_stage", classic.get("stage", 0)))
	stage = clampi(stage, 0, CLASSIC_STAGES.size() - 1)
	return t("classic_stage_fmt") % [stage + 1, CLASSIC_STAGES.size(), t(str(CLASSIC_STAGES[stage]["key"]))]


func _classic_launch() -> void:
	var st: Dictionary = CLASSIC_STAGES[int(classic["stage"])]
	var maps: Array = st["maps"]
	var c := default_cfg()
	c["mode"] = int(st["mode"])
	c["map"] = int(maps[randi() % maps.size()])
	c["classic"] = true
	c["classic_stage"] = int(classic["stage"])
	classic_info = {}
	if NetworkManager.online:
		c["bots"] = int(classic["bots"])
		c["classic_out"] = (classic["out"] as Array).duplicate()
		c["round_time"] = float(st["time"])
		c["bot_difficulty"] = BOT_DIFFICULTY_MEDIUM
		c["qualifiers"] = int(st["keep"])
		NetworkManager.launch_classic_stage(c)
		return
	c["bots"] = int(classic["count"]) - 1
	c["round_time"] = float(st["time"])
	c["bot_difficulty"] = BOT_DIFFICULTY_MEDIUM
	c["qualifiers"] = int(st["keep"])
	var saved := classic.duplicate(true)
	start_solo(c, false)
	classic = saved            # start_solo never touches it, restored for safety


## Called once by the AUTHORITATIVE side (solo player or online host) when a stage ends.
## `results` is sorted best first. Builds the stage summary, advances the tournament state and
## hands the summary to classic_receive (online it is also sent to every client).
func classic_register_results(results: Array) -> void:
	var stage := int(classic["stage"])
	var st: Dictionary = CLASSIC_STAGES[stage]
	var last := stage >= CLASSIC_STAGES.size() - 1
	var n := results.size()
	var keep := n if last else int(st["keep"])
	var order: Array = []
	var placements: Dictionary = {}
	var out_names: Array = []
	var humans_left := 0
	var bots_left := 0
	for i in n:
		var rid := int(results[i].get("id", 0))
		order.append({
			"id": rid,
			"name": str(results[i].get("name", "?")),
			"stats": (results[i].get("stats", {}) as Dictionary).duplicate(true),
		})
		var survived := i < keep
		if not survived:
			out_names.append(str(results[i].get("name", "?")))
			if rid < 100:
				placements[rid] = i + 1
				if classic.has("out"):
					(classic["out"] as Array).append(rid)
		elif rid < 100:
			humans_left += 1
		else:
			bots_left += 1
	var finished := last or humans_left == 0
	if finished:
		for i in n:                      # everybody still playing gets a final placement
			var fid := int(results[i].get("id", 0))
			if fid < 100 and not placements.has(fid):
				placements[fid] = i + 1
	var info := {"stage": stage, "n": n, "keep": keep, "last": last, "order": order, "placements": placements,
		"out_names": out_names, "finished": finished, "champion_id": int(results[0].get("id", 0)) if n > 0 else 0,
		"total": int(classic["total"])}
	if finished:
		classic.clear()
	else:
		classic["stage"] = stage + 1
		classic["count"] = keep
		classic["bots"] = bots_left
	if NetworkManager.online and NetworkManager.is_host:
		NetworkManager._rpc_classic_info.rpc(info)
	classic_receive(info)


## Stores a stage summary and applies this player's rank/progression once per tournament.
func classic_receive(info: Dictionary) -> void:
	var me := _my_id()
	var out := info.duplicate(true)
	var my_place := 0
	var my_stage_stats: Dictionary = {}
	for i in (info["order"] as Array).size():
		var entry: Dictionary = info["order"][i]
		if int(entry.get("id", 0)) == me:
			my_place = i + 1
			my_stage_stats = (entry.get("stats", {}) as Dictionary).duplicate(true)
	out["place"] = my_place
	out["human_out"] = my_place > int(info["keep"]) and not bool(info["last"])
	out["champion"] = bool(info["last"]) and int(info["champion_id"]) == me
	var stage := int(info.get("stage", 0))
	if my_place > 0 and not classic_progression_stages.has(stage):
		classic_progression_stages.append(stage)
		classic_progression_totals["drops"] = maxi(0, int(classic_progression_totals.get("drops", 0))) + maxi(0, int(my_stage_stats.get("kos", 0)))
		classic_progression_totals["grabs"] = maxi(0, int(classic_progression_totals.get("grabs", 0))) + maxi(0, int(my_stage_stats.get("grabs", 0)))
		classic_progression_totals["hide_seconds"] = maxi(0, int(classic_progression_totals.get("hide_seconds", 0))) + maxi(0, int(my_stage_stats.get("hide_seconds", 0)))
	var placements: Dictionary = info.get("placements", {})
	if placements.has(me) and not classic_rank_done:
		classic_rank_done = true
		var final_place := int(placements[me])
		out["rank"] = RankManager.apply_result(final_place, int(info["total"]))
		SaveManager.record_match(
			final_place == 1,
			int(classic_progression_totals.get("drops", 0)),
			int(classic_progression_totals.get("grabs", 0)),
			int(classic_progression_totals.get("hide_seconds", 0))
		)
	classic_info = out
	classic_info_changed.emit()


## One-tap offline match. Selection is progression-safe and reproducible from
## the seed stored in the resulting configuration; manual setup remains intact.
func start_smart_quick_play(seed := 0) -> void:
	var director_seed := int(seed)
	if director_seed <= 0:
		director_seed = maxi(1, int(Time.get_ticks_usec() & 0x7fffffff))
	var all_maps: Array = GameConstants.active_map_ids()
	var cfg := MatchDirector.build_quick_match(
		director_seed,
		SaveManager.unlocked_mode_indices(),
		SaveManager.unlocked_map_ids(all_maps),
		SaveManager.lifetime_stat("matches"),
		SaveManager.lifetime_stat("wins"),
		SaveManager.rank_points,
		SaveManager.current_level()
	)
	if cfg.is_empty():
		toast(t("smart_quick_play_unavailable"))
		return
	start_solo(cfg, false)


func start_practice() -> void:
	var c := default_cfg()
	c["bots"] = 3
	start_solo(c, true)


## Offline match against bots. `practice` = free-for-all with respawns (original practice mode).
func start_solo(cfg: Dictionary, practice := false) -> void:
	NetworkManager.leave()
	solo_cfg = cfg.duplicate(true)
	var mode := clampi(int(solo_cfg.get("mode", GameConstants.MODE_FFA)), 0, GameConstants.MODE_RACE)
	solo_cfg["mode"] = mode
	# Competitive solo mirrors LAN's minimum population. Practice has its own
	# explicit entry and may keep custom fixtures, but normal matches always get
	# at least one opponent and can therefore award a real win.
	var minimum_bots := 0 if practice else 1
	solo_cfg["bots"] = clampi(int(solo_cfg.get("bots", 0)), minimum_bots, GameConstants.MAX_TOTAL - 1)
	var allowed_maps: Array = GameConstants.maps_for_mode(mode)
	if not allowed_maps.is_empty() and not allowed_maps.has(int(solo_cfg.get("map", -1))):
		solo_cfg["map"] = int(allowed_maps[0])
	# Difficulty is part of the authoritative match configuration, never a
	# per-bot UI-only hint. Clamp imported/legacy dictionaries before spawning.
	solo_cfg["bot_difficulty"] = sanitize_bot_difficulty(int(solo_cfg.get("bot_difficulty", BOT_DIFFICULTY_MEDIUM)))
	solo_cfg["bot_teams"] = make_bot_teams(solo_cfg)
	practice_mode = practice and int(solo_cfg.get("mode", 0)) == GameConstants.MODE_FFA
	go_to_scene(SCENE_ARENA)


func restart_solo() -> void:
	if bool(SettingsManager.get_setting("rotate_maps")) and not practice_mode:
		solo_cfg["map"] = next_map_id(int(solo_cfg.get("mode", 0)), int(solo_cfg.get("map", 0)))
	start_solo(solo_cfg, practice_mode)


## The next map of the same mode (wraps around). Used by the automatic map rotation.
func next_map_id(mode: int, current: int) -> int:
	var list: Array = SaveManager.unlocked_map_ids(GameConstants.maps_for_mode(mode))
	if list.is_empty():
		return current
	var i := list.find(current)
	return int(list[(i + 1) % list.size()])


# ---------------------------------------------------------------------------
# Story Mode (offline only)

## True only while a story stage is running locally. Online sessions always
## return false, so LAN/Quick Play/Classic can never inherit story behaviour.
func story_session() -> bool:
	if NetworkManager.online:
		return false
	return not story_play.is_empty()


func story_active() -> bool:
	return story_session()


func _story_chapters() -> Array:
	if story_catalog_override_active or not story_catalog_override.is_empty():
		return story_catalog_override
	return StoryCatalog.CHAPTERS


## Read-only catalog access for the Story UI. The override remains a test seam,
## so the menu and the start API always agree on the same table.
func story_chapters() -> Array:
	return _story_chapters()


## The stage the player should continue from: the stored position while it is
## still unfinished, otherwise the first unfinished stage in catalog order.
func story_resume_position() -> Dictionary:
	var chapters := _story_chapters()
	if chapters.is_empty():
		return {}
	var saved := StoryCatalog.sanitize_position(SaveManager.story_chapter, SaveManager.story_stage, chapters)
	if SaveManager.story_started and not saved.is_empty() and not SaveManager.story_stage_completed(str(saved["id"])):
		return saved
	return StoryCatalog.first_incomplete(SaveManager.story_completed, chapters)


func story_stage_completed(id := "") -> bool:
	var target := id if not id.is_empty() else str(story_play.get("stage_id", ""))
	return SaveManager.story_stage_completed(target)


## Starts a story stage. Negative indices mean "resume". Returns false when the
## catalog is empty, the position is invalid or the session is online.
func start_story(chapter := -1, stage := -1) -> bool:
	if NetworkManager.online:
		return false
	var chapters := _story_chapters()
	if chapters.is_empty():
		return false
	var pos: Dictionary
	if chapter < 0 or stage < 0:
		pos = story_resume_position()
	else:
		pos = StoryCatalog.find_stage(StoryCatalog.stage_id(chapter, stage), chapters)
	if pos.is_empty():
		return false
	return _story_launch(pos)


## Restarts the stage currently being played (after a loss, or to replay).
func story_retry() -> bool:
	if not story_session():
		return false
	var pos := StoryCatalog.find_stage(str(story_play.get("stage_id", "")), _story_chapters())
	if pos.is_empty():
		return false
	return _story_launch(pos)


## Advances to the catalog successor of the current stage. The current stage
## must already be recorded as completed, so a loss or an unregistered/duplicate
## result can never open the next stage.
func story_next() -> bool:
	if not story_session():
		return false
	var sid := str(story_play.get("stage_id", ""))
	if not SaveManager.story_stage_completed(sid):
		return false
	# Completion is durable, but the current attempt must also be a win. This
	# keeps a loss during a completed-stage replay from skipping ahead.
	if not bool(story_play.get("won", false)):
		return false
	var nxt := StoryCatalog.next_stage(sid, _story_chapters())
	if nxt.is_empty():
		return false
	return _story_launch(nxt)


func _story_launch(pos: Dictionary) -> bool:
	var chapters := _story_chapters()
	var cfg := StoryCatalog.stage_config(int(pos["chapter"]), int(pos["stage"]), chapters)
	if cfg.is_empty():
		return false
	# The catalog names the authored match ("time"/"difficulty") because that is
	# what the Story UI renders, while the round engine reads the standard solo
	# keys. Translate them here so the stage's real duration and difficulty
	# reach the arena without changing the catalog contract.
	cfg["round_time"] = clampf(float(cfg.get("time", GameConstants.ROUND_DURATION)),
		GameConstants.MIN_ROUND_TIME, GameConstants.MAX_ROUND_TIME)
	cfg["bot_difficulty"] = sanitize_bot_difficulty(int(cfg.get("difficulty", BOT_DIFFICULTY_MEDIUM)))
	# These keys travel through start_solo untouched (it deep-duplicates cfg),
	# so the arena/results can recognise the stage without new global flags.
	cfg["story"] = true
	cfg["story_chapter"] = int(pos["chapter"])
	cfg["story_stage"] = int(pos["stage"])
	cfg["story_stage_id"] = str(pos["id"])
	story_play = {
		"chapter": int(pos["chapter"]),
		"stage": int(pos["stage"]),
		"stage_id": str(pos["id"]),
		"registered": false,
		"won": false,
	}
	SaveManager.set_story_position(int(pos["chapter"]), int(pos["stage"]), true)
	start_solo(cfg, false)
	return true


## Called once by the authoritative results flow. `results` is sorted best first.
## A loss never advances progress; a second call in the same attempt and a
## replay of an already-completed stage are both no-ops.
func story_register_results(results: Array) -> Dictionary:
	if not story_session():
		return {}
	var sid := str(story_play.get("stage_id", ""))
	var chapter := int(story_play.get("chapter", 0))
	var stage := int(story_play.get("stage", 0))
	if bool(story_play.get("registered", false)):
		return {"stage_id": sid, "chapter": chapter, "stage": stage, "duplicate": true,
			"win": false, "completed": false, "advanced": false, "final": false, "next_stage_id": ""}
	story_play["registered"] = true
	var me := _my_id()
	var won := false
	for r in results:
		if int(r.get("id", -1)) == me:
			won = int(r.get("rank", 0)) == 1
			break
	var newly_completed := false
	var advanced := false
	var next_id := ""
	if won:
		newly_completed = SaveManager.complete_story_stage(sid)
		if newly_completed:
			var nxt := StoryCatalog.next_stage(sid, _story_chapters())
			if nxt.is_empty():
				SaveManager.set_story_position(chapter, stage, true)
			else:
				next_id = str(nxt["id"])
				SaveManager.set_story_position(int(nxt["chapter"]), int(nxt["stage"]), true)
			advanced = true
	story_play["won"] = won
	return {"stage_id": sid, "chapter": chapter, "stage": stage, "duplicate": false,
		"win": won, "completed": newly_completed, "advanced": advanced,
		"final": advanced and next_id.is_empty(), "next_stage_id": next_id}


func default_cfg() -> Dictionary:
	return {"mode": GameConstants.MODE_FFA, "map": 0, "bots": 0, "round_time": GameConstants.ROUND_DURATION,
		"hider_team": 0, "bot_teams": [], "solo_team": 0, "bot_difficulty": BOT_DIFFICULTY_MEDIUM}


func sanitize_bot_difficulty(value: int) -> int:
	# Baby is accepted explicitly; every other out-of-range value keeps the
	# original clamp (30 -> Hard, -30 -> Easy) so legacy callers never change.
	if value == BOT_DIFFICULTY_BABY:
		return BOT_DIFFICULTY_BABY
	return clampi(value, BOT_DIFFICULTY_EASY, BOT_DIFFICULTY_HARD)


func bot_difficulty_key(value: int) -> String:
	return ["bot_easy", "bot_medium", "bot_hard", "bot_baby"][sanitize_bot_difficulty(value)]


## UI cycle order (Baby -> Easy -> Medium -> Hard) while the numeric ids stay stable.
func next_bot_difficulty(value: int) -> int:
	var index := BOT_DIFFICULTY_ORDER.find(sanitize_bot_difficulty(value))
	if index < 0:
		index = 0
	return int(BOT_DIFFICULTY_ORDER[(index + 1) % BOT_DIFFICULTY_ORDER.size()])


## The configuration the arena should use: the lobby's one online, the solo setup offline.
func get_match_config() -> Dictionary:
	if NetworkManager.online:
		return NetworkManager.cfg
	if solo_cfg.is_empty():
		solo_cfg = default_cfg()
	return solo_cfg


## Bots fill the smaller team (humans' teams are known from `humans`). Used by solo setup and by the lobby host.
func make_bot_teams(cfg: Dictionary, humans: Array = []) -> Array:
	var mode := int(cfg.get("mode", 0))
	var n := int(cfg.get("bots", 0))
	var out: Array = []
	if not GameConstants.uses_teams(mode):
		for i in n:
			out.append(0)
		return out
	var team_count := 2 if mode == GameConstants.MODE_HIDE else clampi(int(cfg.get("team_count", 2)), 2, 4)
	if humans.is_empty():
		var st := clampi(int(cfg.get("solo_team", 0)), 0, team_count - 1)
		humans = [st]
	if mode == GameConstants.MODE_HIDE:
		# H&S is intentionally asymmetric: about one seeker per four players.
		# Bots fill the missing role from the authoritative human team snapshot.
		var hider_team := clampi(int(cfg.get("hider_team", 0)), 0, 1)
		var seeker_team := 1 - hider_team
		var target_seekers := GameConstants.hide_seeker_count(humans.size() + n)
		var seekers := 0
		for tm in humans:
			if clampi(int(tm), 0, 1) == seeker_team:
				seekers += 1
		for i in n:
			var remaining := n - i
			var need_seekers := maxi(0, target_seekers - seekers)
			var team := seeker_team if need_seekers > 0 and need_seekers >= remaining else hider_team
			out.append(team)
			if team == seeker_team:
				seekers += 1
		return out
	var sizes: Array = []
	for i in team_count:
		sizes.append(0)
	for tm in humans:
		var ti := clampi(int(tm), 0, team_count - 1)
		sizes[ti] = int(sizes[ti]) + 1
	for i in n:
		var best := 0
		for k in team_count:
			if int(sizes[k]) < int(sizes[best]):
				best = k
		out.append(best)
		sizes[best] = int(sizes[best]) + 1
	return out

func team_name(team: int) -> String:
	return t(GameConstants.TEAM_KEYS[posmod(team, GameConstants.TEAM_KEYS.size())])


## Leaves any match / lobby, closes the network session and returns to the menu.
func leave_match() -> void:
	classic.clear()
	story_play.clear()
	practice_mode = false
	get_tree().paused = false
	NetworkManager.leave()
	go_to_scene(SCENE_MAIN_MENU)


func go_to_scene(path: String) -> void:
	if is_switching:
		return
	is_switching = true
	get_tree().paused = false
	await _fade_to(1.0, 0.22)
	var cached_scene := _resource_cache.get(path) as PackedScene
	var err: int = OK
	if cached_scene != null:
		err = get_tree().change_scene_to_packed(cached_scene)
	else:
		err = get_tree().change_scene_to_file(path)
	if err != OK:
		push_error("GameManager: could not change scene to %s (error %d)" % [path, err])
	await get_tree().process_frame
	await get_tree().process_frame
	await _fade_to(0.0, 0.3)
	is_switching = false


func quit_game() -> void:
	NetworkManager.leave()
	SettingsManager.save_settings()
	get_tree().quit()


# ---------------------------------------------------------------------------
# Feedback helpers

func vibrate(ms := 40) -> void:
	if bool(SettingsManager.get_setting("vibration")) and SettingsManager.is_mobile():
		Input.vibrate_handheld(ms)


## Removes every visible toast. Used when a full-screen overlay (results) takes
## over so stale gameplay tips cannot cover the headline.
func clear_toasts() -> void:
	if _toast_box == null:
		return
	for child in _toast_box.get_children():
		_toast_box.remove_child(child)
		child.queue_free()


## Small non-blocking message at the top of the screen.
enum Notice { INFO, SUCCESS, CHECKPOINT }

func toast(text: String, duration := 2.6, kind := Notice.INFO) -> void:
	if _toast_box == null:
		return
	var colors := [Color("#8ddff7"), Color("#94ecc1"), Color("#ffdb78")]
	var icons := ["info", "check", "flag"]
	var i := clampi(kind, 0, colors.size() - 1)
	var accent: Color = colors[i]
	var pill := PanelContainer.new()
	var panel := StyleBoxFlat.new()
	panel.bg_color = Color("#291947")
	panel.border_color = accent
	panel.set_corner_radius_all(17)
	panel.set_border_width_all(2)
	panel.set_content_margin_all(12)
	panel.shadow_color = Color("#190d36a0")
	panel.shadow_size = 6
	pill.add_theme_stylebox_override("panel", panel)
	pill.mouse_filter = Control.MOUSE_FILTER_IGNORE
	pill.size_flags_horizontal = Control.SIZE_SHRINK_CENTER
	var width := clampf(get_viewport().get_visible_rect().size.x - 44.0, 0.0, 480.0)
	pill.custom_minimum_size = Vector2(width, 54)
	var row := HBoxContainer.new()
	row.layout_direction = Control.LAYOUT_DIRECTION_RTL if is_rtl() else Control.LAYOUT_DIRECTION_LTR
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.add_theme_constant_override("separation", 12)
	pill.add_child(row)
	var icon := TextureRect.new()
	icon.texture = load("res://assets/icons/%s.svg" % icons[i])
	icon.custom_minimum_size = Vector2(25, 25)
	icon.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	icon.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	icon.modulate = accent
	icon.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.add_child(icon)
	var label := Label.new()
	label.text = text
	label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	label.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	label.add_theme_font_size_override("font_size", 22)
	label.add_theme_color_override("font_color", Color("#fff8ef"))
	label.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.add_child(label)
	var reduced := bool(SettingsManager.get_setting("reduced_motion"))
	pill.modulate.a = 1.0 if reduced else 0.0
	_toast_box.add_child(pill)
	while _toast_box.get_child_count() > 3:
		var oldest := _toast_box.get_child(0)
		_toast_box.remove_child(oldest)
		oldest.queue_free()
	var tw := pill.create_tween()
	if not reduced:
		tw.tween_property(pill, "modulate:a", 1.0, 0.16)
	tw.tween_interval(duration)
	if not reduced:
		tw.tween_property(pill, "modulate:a", 0.0, 0.23)
	tw.tween_callback(pill.queue_free)


# ---------------------------------------------------------------------------
# Internals

func _setup_overlay() -> void:
	_overlay_layer = CanvasLayer.new()
	_overlay_layer.layer = 100
	_overlay_layer.process_mode = Node.PROCESS_MODE_ALWAYS
	get_tree().root.add_child(_overlay_layer)

	_fade = ColorRect.new()
	_fade.color = Color(0.05, 0.08, 0.2, 1.0)
	_fade.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_fade.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_fade.modulate.a = 0.0
	_overlay_layer.add_child(_fade)

	var holder := MarginContainer.new()
	holder.mouse_filter = Control.MOUSE_FILTER_IGNORE
	holder.set_anchors_and_offsets_preset(Control.PRESET_TOP_WIDE)
	holder.add_theme_constant_override("margin_top", 70)
	holder.add_theme_constant_override("margin_left", 40)
	holder.add_theme_constant_override("margin_right", 40)
	_overlay_layer.add_child(holder)
	_toast_box = VBoxContainer.new()
	_toast_box.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_toast_box.alignment = BoxContainer.ALIGNMENT_BEGIN
	_toast_box.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_toast_box.add_theme_constant_override("separation", 4)
	holder.add_child(_toast_box)

	if pending_message != "":
		var msg := pending_message
		pending_message = ""
		toast(msg, 4.0)


func _fade_to(alpha: float, duration: float) -> void:
	if _fade == null:
		return
	if bool(SettingsManager.get_setting("reduced_motion")):
		_fade.modulate.a = 0.0
		return
	var tw := _fade.create_tween()
	tw.tween_property(_fade, "modulate:a", alpha, duration)
	await tw.finished


func _on_host_disconnected() -> void:
	practice_mode = false
	get_tree().paused = false
	pending_message = t("host_left")
	go_to_scene(SCENE_MAIN_MENU)


func _on_kicked(reason: String) -> void:
	practice_mode = false
	get_tree().paused = false
	pending_message = reason
	go_to_scene(SCENE_MAIN_MENU)


func _register_input_actions() -> void:
	_add_key_action("move_left", [KEY_A])
	_add_key_action("move_right", [KEY_D])
	_add_key_action("move_forward", [KEY_W])
	_add_key_action("move_back", [KEY_S])
	_add_key_action("jump", [KEY_SPACE])
	_add_key_action("push", [KEY_E, KEY_F])
	_add_key_action("dash", [KEY_SHIFT, KEY_R])
	_add_key_action("arm_mode", [KEY_TAB, KEY_G])
	_add_key_action("cam_left", [KEY_LEFT, KEY_Q])
	_add_key_action("cam_right", [KEY_RIGHT])
	_add_key_action("cam_up", [KEY_UP])
	_add_key_action("cam_down", [KEY_DOWN])
	_add_key_action("pause", [KEY_ESCAPE, KEY_P])

	# Standard Godot/SDL gamepad mapping (all controllers, device = -1):
	# A jump, X/RB attack, B dash, Y mode, left stick/D-pad move,
	# right stick camera and Start pause.
	_add_joy_button_action("jump", [0])                 # A / Cross
	_add_joy_button_action("push", [2, 10])            # X / Square, RB / R1
	_add_joy_button_action("dash", [1])                # B / Circle
	_add_joy_button_action("arm_mode", [3])            # Y / Triangle
	_add_joy_button_action("pause", [6])               # Start / Options
	_add_joy_button_action("move_forward", [11])       # D-pad up
	_add_joy_button_action("move_back", [12])          # D-pad down
	_add_joy_button_action("move_left", [13])          # D-pad left
	_add_joy_button_action("move_right", [14])         # D-pad right
	_add_joy_axis_action("move_left", 0, -1.0)         # left stick X
	_add_joy_axis_action("move_right", 0, 1.0)
	_add_joy_axis_action("move_forward", 1, -1.0)      # left stick Y
	_add_joy_axis_action("move_back", 1, 1.0)
	_add_joy_axis_action("cam_left", 2, -1.0)          # right stick X
	_add_joy_axis_action("cam_right", 2, 1.0)
	_add_joy_axis_action("cam_up", 3, -1.0)            # right stick Y
	_add_joy_axis_action("cam_down", 3, 1.0)


func _add_key_action(action: String, keys: Array) -> void:
	if not InputMap.has_action(action):
		InputMap.add_action(action)
	for k in keys:
		var ev := InputEventKey.new()
		ev.physical_keycode = k
		InputMap.action_add_event(action, ev)


func _add_joy_button_action(action: String, buttons: Array) -> void:
	if not InputMap.has_action(action):
		InputMap.add_action(action, 0.2)
	for button in buttons:
		var ev := InputEventJoypadButton.new()
		ev.device = -1
		ev.button_index = int(button)
		InputMap.action_add_event(action, ev)


func _add_joy_axis_action(action: String, axis: int, value: float) -> void:
	if not InputMap.has_action(action):
		InputMap.add_action(action, 0.2)
	var ev := InputEventJoypadMotion.new()
	ev.device = -1
	ev.axis = axis
	ev.axis_value = value
	InputMap.action_add_event(action, ev)

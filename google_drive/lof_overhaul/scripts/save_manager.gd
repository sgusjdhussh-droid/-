extends Node
## Autoload: SaveManager
## Simple, reliable local persistence of the player's profile (name, colour, stats).

signal profile_changed
signal level_changed(old_level: int, new_level: int)

const PROFILE_PATH := "user://profile.cfg"
const PROFILE_BACKUP_PATH := "user://profile.cfg.bak"
const PROFILE_VERSION := 2
const MAX_NAME_LENGTH := 14
const DEFAULT_NAME := "Player"
const DEFAULT_COLOR := 0
const DEFAULT_DETAIL := -1             # -1 = classic metal screws/gaps
const GameConstants := preload("res://scripts/game_constants.gd")
const BASE_COLOR_COUNT := 8
const MATCH_COLOR := 8
const WIN_COLOR := 9
const MATCH_COLOR_TARGET := 3
const AccessoriesLib := preload("res://scripts/accessories.gd")
const NAME_CHANGE_COST := 100          # coins for every name change after the first (free) one
const CUSTOM_COLOR_COST := 1000        # one-time unlock for the free colour picker (detail/gaps colour)
const DEFAULT_CUSTOM_DETAIL := Color(0.95, 0.30, 0.85)
const COINS_PER_MATCH := 10
const COINS_PER_WIN := 20
const COINS_PER_KO := 2
const REWARDED_KO_CAP := 6       # stats/missions keep the full value; repeatable currency is farm-safe
const MAX_COINS := 9999999
const MAX_XP := 2_000_000_000
const DAILY_MISSION_COUNT := 3
const WEEKLY_MISSION_COUNT := 3
const SECONDS_PER_DAY := 86_400
const STARTER_MAPS: Array[String] = ["map_cloud", "map_villa", "map_bounce_dome"]
const STARTER_MODES: Array[String] = ["ffa"]
const MODE_IDS: Array[String] = ["ffa", "teams", "hide", "knockout", "trampoline"]
const MODE_LOCALE_KEYS: Array[String] = ["mode_ffa", "mode_teams", "mode_hide", "mode_ko", "mode_trampoline"]
const MATCH_XP := 100
const WIN_XP := 75
const DROP_XP := 15
const GRAB_XP := 10
const REWARDED_DROP_XP_CAP := 8
const REWARDED_GRAB_XP_CAP := 6
const HIDE_SECONDS_PER_XP := 15

# Fixed pools; three entries rotate each UTC period. Rewards stay outside the
# saved mission dictionaries so v2 saves keep the exact requested schema.
const DAILY_MISSION_POOL := [
	{"id": "daily_play_3", "title_key": "daily_play_3", "metric": "matches", "target": 2, "coins": 40, "xp": 120},
	{"id": "daily_win_1", "title_key": "daily_win_1", "metric": "wins", "target": 1, "coins": 50, "xp": 100},
	{"id": "daily_drop_5", "title_key": "daily_drop_5", "metric": "drops", "target": 3, "coins": 40, "xp": 100},
	{"id": "daily_grab_4", "title_key": "daily_grab_4", "metric": "grabs", "target": 2, "coins": 35, "xp": 80},
	{"id": "daily_hide_60", "title_key": "daily_hide_60", "metric": "hide_seconds", "target": 40, "coins": 45, "xp": 100},
	{"id": "daily_coins_100", "title_key": "daily_coins_100", "metric": "coins_earned", "target": 75, "coins": 30, "xp": 75},
]
const WEEKLY_MISSION_POOL := [
	{"id": "weekly_play_20", "title_key": "weekly_play_20", "metric": "matches", "target": 12, "coins": 250, "xp": 700},
	{"id": "weekly_win_5", "title_key": "weekly_win_5", "metric": "wins", "target": 3, "coins": 300, "xp": 650},
	{"id": "weekly_drop_25", "title_key": "weekly_drop_25", "metric": "drops", "target": 15, "coins": 250, "xp": 600},
	{"id": "weekly_grab_20", "title_key": "weekly_grab_20", "metric": "grabs", "target": 12, "coins": 220, "xp": 550},
	{"id": "weekly_hide_600", "title_key": "weekly_hide_600", "metric": "hide_seconds", "target": 360, "coins": 280, "xp": 650},
	{"id": "weekly_coins_1000", "title_key": "weekly_coins_1000", "metric": "coins_earned", "target": 650, "coins": 200, "xp": 500},
]

# One content reward per level through 25. Old profiles migrate with all current
# content unlocked, while new profiles can earn this path without losing a
# playable starter map for any newly unlocked mode.
const LEVEL_CONTENT := {
	2: {"mode": "teams"},
	3: {"map": "map_ring"},
	4: {"mode": "knockout"},
	5: {"map": "map_islands"},
	6: {"mode": "hide", "map": "map_flat"},
	7: {"map": "map_donut"},
	8: {"mode": "trampoline", "map": "map_neon_springs"},
	9: {"map": "map_candy_cloud"},
	10: {"map": "map_sky_bounce"},
	11: {"map": "map_pinball_bounce"},
	12: {"map": "map_twister"},
	13: {"map": "map_school"},
	14: {"map": "map_warehouse"},
	15: {"map": "map_museum"},
	16: {"map": "map_family_flat"},
	17: {"map": "map_plaza"},
	19: {"map": "map_split_ring"},
	20: {"map": "map_ice_rink"},
	21: {"map": "map_conveyor_mill"},
	22: {"map": "map_wind_tunnel"},
	23: {"map": "map_race_rush"},
	25: {"map": "map_swim_run"},
}

# Persistent, claimable objectives. Progress is stored explicitly so missions
# remain stable across updates; match/win baselines also migrate old profiles.
const MISSION_DEFS := [
	{"id": "play_3", "title_key": "mission_play_3", "metric": "matches", "target": 3, "reward": 60},
	{"id": "win_1", "title_key": "mission_win_1", "metric": "wins", "target": 1, "reward": 100},
	{"id": "ko_5", "title_key": "mission_ko_5", "metric": "kos", "target": 5, "reward": 80},
	{"id": "play_10", "title_key": "mission_play_10", "metric": "matches", "target": 10, "reward": 150},
	{"id": "win_5", "title_key": "mission_win_5", "metric": "wins", "target": 5, "reward": 250},
]

var player_name := DEFAULT_NAME
var color_index := DEFAULT_COLOR
var detail_color_index := DEFAULT_DETAIL
var custom_color_unlocked := false
var custom_detail_color := DEFAULT_CUSTOM_DETAIL
var matches_played := 0
var rounds_won := 0
var last_unlocked_colors: Array[int] = []
var coins := 0
var owned_hats: Array[String] = []
var equipped_hat := ""
var name_changes := 0                  # how many times the player has chosen a name (the first one is free)
var last_coins_earned := 0
var total_kos := 0
var mission_progress: Dictionary = {}
var claimed_missions: Array[String] = []
var rank_points := 0                   # V8 ranked ladder (see rank_manager.gd)
var classic_played := 0
var classic_wins := 0

# Story Mode progress. Stored additively in a [story] section; the profile
# version is intentionally unchanged, so old saves load with defaults and any
# unknown keys survive every write.
var story_chapter := 0
var story_stage := 0
var story_started := false
var story_completed: Array[String] = []

# v2 progression. Local storage is intentionally accepted for now.
var profile_version := PROFILE_VERSION
var daily_last_reset := 0
var weekly_last_reset := 0
var daily_missions: Array[Dictionary] = []
var weekly_missions: Array[Dictionary] = []
# TODO(online): mirror xp_total to Nakama/Edgegap and make the server the source of truth for rank.
var xp_total := 0
var claimed_level_rewards: Array[int] = []
var unlocked_maps: Array[String] = []
var unlocked_modes: Array[String] = []
# TODO(online): mirror lifetime_stats to Nakama/Edgegap and make the server the source of truth for rank.
var lifetime_stats: Dictionary = {}

# Result-screen-only deltas; they are derived again every completed match and
# are deliberately not part of the persistent schema.
var last_xp_earned := 0
var last_level_before := 1
var last_level_after := 1
var last_unlocked_maps: Array[String] = []
var last_unlocked_modes: Array[String] = []


func _ready() -> void:
	load_profile()


## UTC wall clock for local progression.
## TODO(online): replace this with trusted server time when Nakama/Edgegap is authoritative.
func _utc_now() -> int:
	return int(Time.get_unix_time_from_system())


func _fresh_lifetime_stats() -> Dictionary:
	return {"matches": 0, "wins": 0, "drops": 0, "hide_seconds": 0, "grabs": 0, "coins_earned": 0}


func _set_fresh_defaults() -> void:
	player_name = "%s%02d" % [DEFAULT_NAME, randi() % 100]
	color_index = randi() % BASE_COLOR_COUNT
	detail_color_index = DEFAULT_DETAIL
	custom_color_unlocked = false
	custom_detail_color = DEFAULT_CUSTOM_DETAIL
	matches_played = 0
	rounds_won = 0
	last_unlocked_colors.clear()
	coins = 0
	owned_hats.clear()
	equipped_hat = ""
	name_changes = 0
	last_coins_earned = 0
	total_kos = 0
	mission_progress.clear()
	claimed_missions.clear()
	rank_points = 0
	classic_played = 0
	classic_wins = 0
	story_chapter = 0
	story_stage = 0
	story_started = false
	story_completed.clear()
	profile_version = PROFILE_VERSION
	var now := _utc_now()
	daily_last_reset = now
	weekly_last_reset = now
	daily_missions = _make_rotating_missions(DAILY_MISSION_POOL, DAILY_MISSION_COUNT, _daily_period(now))
	weekly_missions = _make_rotating_missions(WEEKLY_MISSION_POOL, WEEKLY_MISSION_COUNT, _weekly_period(now))
	xp_total = 0
	claimed_level_rewards.clear()
	unlocked_maps.assign(STARTER_MAPS)
	unlocked_modes.assign(STARTER_MODES)
	lifetime_stats = _fresh_lifetime_stats()
	_reset_last_progression_delta()
	_ensure_mission_state()


func _reset_last_progression_delta() -> void:
	last_xp_earned = 0
	last_level_before = current_level()
	last_level_after = last_level_before
	last_unlocked_maps.clear()
	last_unlocked_modes.clear()


## Clears result-only values before a new round; no persistent data changes.
func begin_match_progression() -> void:
	_reset_last_progression_delta()
	last_unlocked_colors.clear()
	last_coins_earned = 0


## Copies raw bytes before any v1 migration or corrupt-file recovery.
func _backup_existing_profile() -> bool:
	if not FileAccess.file_exists(PROFILE_PATH):
		return true
	var source := FileAccess.open(PROFILE_PATH, FileAccess.READ)
	if source == null:
		push_error("SaveManager: cannot open old profile for backup")
		return false
	var bytes := source.get_buffer(source.get_length())
	var backup := FileAccess.open(PROFILE_BACKUP_PATH, FileAccess.WRITE)
	if backup == null:
		push_error("SaveManager: cannot create profile.cfg.bak")
		return false
	backup.store_buffer(bytes)
	return backup.get_error() == OK


func _all_map_keys() -> Array[String]:
	var keys: Array[String] = []
	for map_id in GameConstants.active_map_ids():
		var map_info: Dictionary = GameConstants.MAPS[int(map_id)]
		var key := str(map_info.get("key", ""))
		if not key.is_empty() and not keys.has(key):
			keys.append(key)
	return keys


## Adds v2 keys to a backed-up ConfigFile without deleting or renaming v1 keys.
func _migrate_v1_to_v2(cfg: ConfigFile) -> bool:
	var now := _utc_now()
	var migrated_stats := _fresh_lifetime_stats()
	migrated_stats["matches"] = maxi(0, int(cfg.get_value("stats", "matches", 0)))
	migrated_stats["wins"] = maxi(0, int(cfg.get_value("stats", "wins", 0)))
	# The old game called successful opponent drops KOs.
	migrated_stats["drops"] = maxi(0, int(cfg.get_value("stats", "kos", 0)))
	cfg.set_value("profile", "profile_version", PROFILE_VERSION)
	cfg.set_value("progression", "daily_last_reset", now)
	cfg.set_value("progression", "weekly_last_reset", now)
	cfg.set_value("progression", "daily_missions", _make_rotating_missions(DAILY_MISSION_POOL, DAILY_MISSION_COUNT, _daily_period(now)))
	cfg.set_value("progression", "weekly_missions", _make_rotating_missions(WEEKLY_MISSION_POOL, WEEKLY_MISSION_COUNT, _weekly_period(now)))
	cfg.set_value("progression", "xp_total", 0)
	cfg.set_value("progression", "claimed_level_rewards", [])
	# Existing players retain every map/mode they could use before v2.
	cfg.set_value("progression", "unlocked_maps", _all_map_keys())
	cfg.set_value("progression", "unlocked_modes", MODE_IDS.duplicate())
	cfg.set_value("progression", "lifetime_stats", migrated_stats)
	cfg.set_value("story", "chapter", story_chapter)
	cfg.set_value("story", "stage", story_stage)
	cfg.set_value("story", "started", story_started)
	cfg.set_value("story", "completed", story_completed.duplicate())
	var err := cfg.save(PROFILE_PATH)
	if err != OK:
		push_error("SaveManager: v1 -> v2 migration save failed (error %d)" % err)
		return false
	return true


func _recover_with_fresh_profile() -> void:
	# A backup was attempted before this path. Remove the unreadable/failed file
	# so save_profile() cannot merge corrupt data back into the fresh profile.
	if FileAccess.file_exists(PROFILE_PATH):
		DirAccess.remove_absolute(ProjectSettings.globalize_path(PROFILE_PATH))
	_set_fresh_defaults()
	save_profile()


func load_profile() -> void:
	var cfg := ConfigFile.new()
	var load_err := cfg.load(PROFILE_PATH)
	if load_err != OK:
		if FileAccess.file_exists(PROFILE_PATH):
			if not _backup_existing_profile():
				push_error("SaveManager: corrupt profile could not be backed up; original left untouched")
				_set_fresh_defaults()
				return
			_recover_with_fresh_profile()
		else:
			_set_fresh_defaults()
			save_profile()
		return

	var stored_version := int(cfg.get_value("profile", "profile_version", 1))
	if stored_version < PROFILE_VERSION:
		# Never remove or replace a v1 profile unless its raw backup succeeded.
		if not _backup_existing_profile():
			push_error("SaveManager: migration cancelled because the v1 backup failed; original left untouched")
			_set_fresh_defaults()
			return
		if not _migrate_v1_to_v2(cfg):
			_recover_with_fresh_profile()
			return
	profile_version = maxi(PROFILE_VERSION, int(cfg.get_value("profile", "profile_version", PROFILE_VERSION)))

	# v1 fields: keys and storage representation are intentionally unchanged.
	player_name = sanitize_name(str(cfg.get_value("profile", "name", DEFAULT_NAME)))
	matches_played = maxi(0, int(cfg.get_value("stats", "matches", 0)))
	rounds_won = maxi(0, int(cfg.get_value("stats", "wins", 0)))
	var saved_color := int(cfg.get_value("profile", "color", DEFAULT_COLOR))
	color_index = saved_color if is_color_unlocked(saved_color) else DEFAULT_COLOR
	custom_color_unlocked = bool(cfg.get_value("wallet", "custom_color_unlocked", false))
	custom_detail_color = Color.html(str(cfg.get_value("wallet", "custom_detail", DEFAULT_CUSTOM_DETAIL.to_html())))
	custom_detail_color.a = 1.0
	var saved_detail := int(cfg.get_value("profile", "detail", DEFAULT_DETAIL))
	if saved_detail == GameConstants.CUSTOM_DETAIL_INDEX and not custom_color_unlocked:
		saved_detail = DEFAULT_DETAIL
	detail_color_index = saved_detail if GameConstants.is_detail_color_valid(saved_detail) else DEFAULT_DETAIL
	last_unlocked_colors.clear()
	coins = clampi(int(cfg.get_value("wallet", "coins", 0)), 0, MAX_COINS)
	name_changes = maxi(0, int(cfg.get_value("wallet", "name_changes", 0)))
	owned_hats.clear()
	for h in str(cfg.get_value("wallet", "hats", "")).split(",", false):
		if AccessoriesLib.ids().has(h) and not owned_hats.has(h):
			owned_hats.append(h)
	var equipped := str(cfg.get_value("wallet", "equipped", ""))
	# The equipped list is a comma-separated CSV of up to two accessory ids;
	# older single-id profiles migrate unchanged.
	var kept_hats: Array = []
	for part in equipped.split(","):
		var hid := part.strip_edges()
		if hid != "" and owned_hats.has(hid) and not kept_hats.has(hid) and kept_hats.size() < 2:
			kept_hats.append(hid)
	equipped_hat = ",".join(kept_hats)
	total_kos = maxi(0, int(cfg.get_value("stats", "kos", 0)))
	rank_points = maxi(0, int(cfg.get_value("rank", "points", 0)))
	classic_played = maxi(0, int(cfg.get_value("rank", "played", 0)))
	classic_wins = maxi(0, int(cfg.get_value("rank", "wins", 0)))
	mission_progress.clear()
	claimed_missions.clear()
	var claimed_text := str(cfg.get_value("missions", "claimed", ""))
	for mission_id in claimed_text.split(",", false):
		if _mission_definition(mission_id) != null and not claimed_missions.has(mission_id):
			claimed_missions.append(mission_id)
	for definition in MISSION_DEFS:
		var id := str(definition["id"])
		var stored := maxi(0, int(cfg.get_value("missions", "progress_" + id, 0)))
		mission_progress[id] = maxi(stored, _metric_value(str(definition["metric"])))
	_ensure_mission_state()

	# v2 fields.
	daily_last_reset = maxi(0, int(cfg.get_value("progression", "daily_last_reset", _utc_now())))
	weekly_last_reset = maxi(0, int(cfg.get_value("progression", "weekly_last_reset", _utc_now())))
	daily_missions = _sanitize_timed_missions(cfg.get_value("progression", "daily_missions", []), DAILY_MISSION_POOL, DAILY_MISSION_COUNT, _daily_period(daily_last_reset))
	weekly_missions = _sanitize_timed_missions(cfg.get_value("progression", "weekly_missions", []), WEEKLY_MISSION_POOL, WEEKLY_MISSION_COUNT, _weekly_period(weekly_last_reset))
	xp_total = clampi(int(cfg.get_value("progression", "xp_total", 0)), 0, MAX_XP)
	claimed_level_rewards = _load_int_array(cfg.get_value("progression", "claimed_level_rewards", []))
	unlocked_maps = _load_string_array(cfg.get_value("progression", "unlocked_maps", STARTER_MAPS))
	unlocked_modes = _load_string_array(cfg.get_value("progression", "unlocked_modes", STARTER_MODES))
	for starter in STARTER_MAPS:
		if not unlocked_maps.has(starter):
			unlocked_maps.append(starter)
	for starter in STARTER_MODES:
		if not unlocked_modes.has(starter):
			unlocked_modes.append(starter)
	lifetime_stats = _sanitize_lifetime_stats(cfg.get_value("progression", "lifetime_stats", {}))
	# Story Mode is additive: an absent section simply means "not started yet".
	story_chapter = maxi(0, int(cfg.get_value("story", "chapter", 0)))
	story_stage = maxi(0, int(cfg.get_value("story", "stage", 0)))
	story_started = bool(cfg.get_value("story", "started", false))
	story_completed = _load_string_array(cfg.get_value("story", "completed", []))
	_reset_last_progression_delta()
	var reset_changed := _refresh_periodic_state(_utc_now())
	if reset_changed:
		save_profile()


func save_profile() -> void:
	# Load first so unknown/future keys survive every write. ConfigFile remains
	# the project's storage mechanism; v2 is additive only.
	var cfg := ConfigFile.new()
	if cfg.load(PROFILE_PATH) != OK:
		cfg = ConfigFile.new()
	_refresh_periodic_state(_utc_now())
	cfg.set_value("profile", "name", player_name)
	cfg.set_value("profile", "color", color_index)
	cfg.set_value("profile", "detail", detail_color_index)
	cfg.set_value("profile", "profile_version", profile_version)
	cfg.set_value("stats", "matches", matches_played)
	cfg.set_value("stats", "wins", rounds_won)
	cfg.set_value("stats", "kos", total_kos)
	cfg.set_value("rank", "points", rank_points)
	cfg.set_value("rank", "played", classic_played)
	cfg.set_value("rank", "wins", classic_wins)
	cfg.set_value("wallet", "coins", coins)
	cfg.set_value("wallet", "name_changes", name_changes)
	cfg.set_value("wallet", "hats", ",".join(owned_hats))
	cfg.set_value("wallet", "equipped", equipped_hat)
	cfg.set_value("wallet", "custom_color_unlocked", custom_color_unlocked)
	cfg.set_value("wallet", "custom_detail", custom_detail_color.to_html())
	_ensure_mission_state()
	cfg.set_value("missions", "claimed", ",".join(claimed_missions))
	for definition in MISSION_DEFS:
		var mission_id := str(definition["id"])
		cfg.set_value("missions", "progress_" + mission_id, mission_progress_value(mission_id))
	cfg.set_value("progression", "daily_last_reset", daily_last_reset)
	cfg.set_value("progression", "weekly_last_reset", weekly_last_reset)
	cfg.set_value("progression", "daily_missions", daily_missions.duplicate(true))
	cfg.set_value("progression", "weekly_missions", weekly_missions.duplicate(true))
	cfg.set_value("progression", "xp_total", xp_total)
	cfg.set_value("progression", "claimed_level_rewards", claimed_level_rewards.duplicate())
	cfg.set_value("progression", "unlocked_maps", unlocked_maps.duplicate())
	cfg.set_value("progression", "unlocked_modes", unlocked_modes.duplicate())
	cfg.set_value("progression", "lifetime_stats", lifetime_stats.duplicate(true))
	cfg.set_value("story", "chapter", story_chapter)
	cfg.set_value("story", "stage", story_stage)
	cfg.set_value("story", "started", story_started)
	cfg.set_value("story", "completed", story_completed.duplicate())
	var err := cfg.save(PROFILE_PATH)
	if err != OK:
		push_warning("SaveManager: could not save profile (error %d)" % err)
	profile_changed.emit()


## Saves the colours. The name is only changed through change_name(), because a name change costs coins.
func set_profile(new_name: String, new_color: int, new_detail: int = DEFAULT_DETAIL) -> String:
	color_index = new_color if is_color_unlocked(new_color) else color_index
	detail_color_index = new_detail if (GameConstants.is_detail_color_valid(new_detail) and (new_detail != GameConstants.CUSTOM_DETAIL_INDEX or custom_color_unlocked)) else detail_color_index
	var err := ""
	if sanitize_name(new_name) != player_name:
		err = change_name(new_name)
	save_profile()
	return err


## What the next name change costs (0 for the first one).
func name_change_cost() -> int:
	return 0 if name_changes == 0 else NAME_CHANGE_COST


## Returns "" on success, "need_coins" when the player cannot pay, "same_name" when nothing changes.
func change_name(new_name: String) -> String:
	var clean := sanitize_name(new_name)
	if clean == player_name:
		return "same_name"
	var cost := name_change_cost()
	if coins < cost:
		return "need_coins"
	coins -= cost
	name_changes += 1
	player_name = clean
	save_profile()
	return ""


## Colour and hat go back to the defaults. The name is NOT reset (that would be a free name change).
func reset_defaults() -> void:
	color_index = DEFAULT_COLOR
	detail_color_index = DEFAULT_DETAIL
	equipped_hat = ""
	save_profile()


func add_coins(amount: int) -> void:
	var before := coins
	coins = clampi(coins + maxi(0, amount), 0, MAX_COINS)
	var added := coins - before
	if added <= 0:
		return
	_increment_lifetime_stat("coins_earned", added)
	_increment_timed_progress("coins_earned", added)


func _daily_period(timestamp: int) -> int:
	return maxi(0, timestamp) / SECONDS_PER_DAY


func _weekly_period(timestamp: int) -> int:
	# Unix epoch was Thursday; +3 makes Monday the first day of each UTC week.
	return (_daily_period(timestamp) + 3) / 7


func _timed_definition(id: String) -> Dictionary:
	for definition in DAILY_MISSION_POOL:
		if str(definition.get("id", "")) == id:
			return definition
	for definition in WEEKLY_MISSION_POOL:
		if str(definition.get("id", "")) == id:
			return definition
	return {}


func _make_rotating_missions(pool: Array, count: int, seed: int) -> Array[Dictionary]:
	var output: Array[Dictionary] = []
	if pool.is_empty():
		return output
	for i in mini(count, pool.size()):
		var definition: Dictionary = pool[posmod(seed + i * 2, pool.size())]
		output.append({
			"id": str(definition["id"]),
			"progress": 0,
			"target": int(definition["target"]),
			"claimed": false,
		})
	return output


func _sanitize_timed_missions(value: Variant, pool: Array, count: int, seed: int) -> Array[Dictionary]:
	var output: Array[Dictionary] = []
	if value is Array:
		for raw in value:
			if not raw is Dictionary:
				continue
			var id := str((raw as Dictionary).get("id", ""))
			var definition := _timed_definition(id)
			if definition.is_empty() or output.any(func(item: Dictionary) -> bool: return str(item["id"]) == id):
				continue
			var target := maxi(1, int(definition["target"]))
			output.append({
				"id": id,
				"progress": clampi(int((raw as Dictionary).get("progress", 0)), 0, target),
				"target": target,
				"claimed": bool((raw as Dictionary).get("claimed", false)),
			})
			if output.size() >= count:
				break
	var generated := _make_rotating_missions(pool, count, seed)
	for item in generated:
		if output.size() >= count:
			break
		var id := str(item["id"])
		if not output.any(func(existing: Dictionary) -> bool: return str(existing["id"]) == id):
			output.append(item)
	return output


func _load_int_array(value: Variant) -> Array[int]:
	var output: Array[int] = []
	if value is Array:
		for raw in value:
			var number := int(raw)
			if number > 0 and not output.has(number):
				output.append(number)
	output.sort()
	return output


func _load_string_array(value: Variant) -> Array[String]:
	var output: Array[String] = []
	if value is Array:
		for raw in value:
			var text := str(raw)
			if not text.is_empty() and not output.has(text):
				output.append(text)
	return output


func _sanitize_lifetime_stats(value: Variant) -> Dictionary:
	var output := _fresh_lifetime_stats()
	if value is Dictionary:
		for key in output.keys():
			output[key] = maxi(0, int((value as Dictionary).get(key, 0)))
	return output


func _refresh_periodic_state(now_utc: int) -> bool:
	var changed := false
	if daily_last_reset <= 0 or (now_utc >= daily_last_reset and _daily_period(now_utc) > _daily_period(daily_last_reset)):
		daily_last_reset = now_utc
		daily_missions = _make_rotating_missions(DAILY_MISSION_POOL, DAILY_MISSION_COUNT, _daily_period(now_utc))
		changed = true
	elif daily_missions.is_empty():
		daily_missions = _make_rotating_missions(DAILY_MISSION_POOL, DAILY_MISSION_COUNT, _daily_period(daily_last_reset))
		changed = true
	if weekly_last_reset <= 0 or (now_utc >= weekly_last_reset and _weekly_period(now_utc) > _weekly_period(weekly_last_reset)):
		weekly_last_reset = now_utc
		weekly_missions = _make_rotating_missions(WEEKLY_MISSION_POOL, WEEKLY_MISSION_COUNT, _weekly_period(now_utc))
		changed = true
	elif weekly_missions.is_empty():
		weekly_missions = _make_rotating_missions(WEEKLY_MISSION_POOL, WEEKLY_MISSION_COUNT, _weekly_period(weekly_last_reset))
		changed = true
	return changed


## Refreshes UTC mission periods and persists only when a boundary was crossed.
func refresh_periodic_missions() -> void:
	if _refresh_periodic_state(_utc_now()):
		save_profile()


func seconds_until_daily_reset(now_utc: int = -1) -> int:
	var now := _utc_now() if now_utc < 0 else now_utc
	return maxi(0, (_daily_period(now) + 1) * SECONDS_PER_DAY - now)


func seconds_until_weekly_reset(now_utc: int = -1) -> int:
	var now := _utc_now() if now_utc < 0 else now_utc
	var next_monday_day := (_weekly_period(now) + 1) * 7 - 3
	return maxi(0, next_monday_day * SECONDS_PER_DAY - now)


func daily_mission_state() -> Array[Dictionary]:
	return daily_missions.duplicate(true)


func weekly_mission_state() -> Array[Dictionary]:
	return weekly_missions.duplicate(true)


func timed_mission_definition(id: String) -> Dictionary:
	return _timed_definition(id).duplicate(true)


func _increment_timed_progress(metric: String, amount: int) -> void:
	if amount <= 0:
		return
	for missions in [daily_missions, weekly_missions]:
		for i in missions.size():
			var state: Dictionary = missions[i]
			var definition := _timed_definition(str(state.get("id", "")))
			if str(definition.get("metric", "")) != metric:
				continue
			var target := maxi(1, int(state.get("target", definition.get("target", 1))))
			state["progress"] = clampi(int(state.get("progress", 0)) + amount, 0, target)
			missions[i] = state


func _increment_lifetime_stat(key: String, amount: int) -> void:
	if amount <= 0 or not lifetime_stats.has(key):
		return
	lifetime_stats[key] = maxi(0, int(lifetime_stats.get(key, 0)) + amount)


func lifetime_stat(key: String) -> int:
	return maxi(0, int(lifetime_stats.get(key, 0)))


## Returns "" on success, or "invalid", "incomplete", "claimed".
func claim_timed_mission(period: String, id: String) -> String:
	_refresh_periodic_state(_utc_now())
	var missions: Array[Dictionary] = daily_missions if period == "daily" else weekly_missions if period == "weekly" else []
	if missions.is_empty():
		return "invalid"
	for i in missions.size():
		var state: Dictionary = missions[i]
		if str(state.get("id", "")) != id:
			continue
		if bool(state.get("claimed", false)):
			return "claimed"
		if int(state.get("progress", 0)) < int(state.get("target", 1)):
			return "incomplete"
		var definition := _timed_definition(id)
		if definition.is_empty():
			return "invalid"
		state["claimed"] = true
		missions[i] = state
		if period == "daily":
			daily_missions = missions
		else:
			weekly_missions = missions
		add_xp(int(definition.get("xp", 0)))
		add_coins(int(definition.get("coins", 0)))
		save_profile()
		return ""
	return "invalid"


## Triangular XP curve: level 2 starts at 100 XP, level 3 at 300 XP.
func xp_required_for_level(level: int) -> int:
	var safe_level := maxi(1, level)
	return clampi(100 * (safe_level - 1) * safe_level / 2, 0, MAX_XP)


func level_for_xp(value: int) -> int:
	var safe_xp := clampi(value, 0, MAX_XP)
	return maxi(1, int(floor((1.0 + sqrt(1.0 + 8.0 * float(safe_xp) / 100.0)) * 0.5)))


func current_level() -> int:
	return level_for_xp(xp_total)


func xp_into_current_level() -> int:
	return xp_total - xp_required_for_level(current_level())


func xp_needed_for_next_level() -> int:
	var level := current_level()
	return maxi(1, xp_required_for_level(level + 1) - xp_required_for_level(level))


func add_xp(amount: int) -> void:
	if amount <= 0:
		return
	var old_level := current_level()
	xp_total = clampi(xp_total + amount, 0, MAX_XP)
	var new_level := current_level()
	if new_level != old_level:
		level_changed.emit(old_level, new_level)


func level_reward_definition(level: int) -> Dictionary:
	if level < 2 or level > 25:
		return {}
	var reward := {"level": level, "coins": 50 + level * 10}
	if LEVEL_CONTENT.has(level):
		var content: Dictionary = LEVEL_CONTENT[level]
		for key in content:
			reward[key] = content[key]
	return reward


func unclaimed_level_reward_levels() -> Array[int]:
	var output: Array[int] = []
	for level in range(2, mini(current_level(), 25) + 1):
		if not claimed_level_rewards.has(level):
			output.append(level)
	return output


## Returns "" on success, or "invalid", "locked", "claimed".
func claim_level_reward(level: int) -> String:
	var reward := level_reward_definition(level)
	if reward.is_empty():
		return "invalid"
	if level > current_level():
		return "locked"
	if claimed_level_rewards.has(level):
		return "claimed"
	claimed_level_rewards.append(level)
	claimed_level_rewards.sort()
	last_unlocked_maps.clear()
	last_unlocked_modes.clear()
	var map_key := str(reward.get("map", ""))
	if not map_key.is_empty() and not unlocked_maps.has(map_key):
		unlocked_maps.append(map_key)
		last_unlocked_maps.append(map_key)
	var mode_id := str(reward.get("mode", ""))
	if not mode_id.is_empty() and not unlocked_modes.has(mode_id):
		unlocked_modes.append(mode_id)
		last_unlocked_modes.append(mode_id)
	add_coins(int(reward.get("coins", 0)))
	save_profile()
	return ""


func mode_id(mode: int) -> String:
	return MODE_IDS[mode] if mode >= 0 and mode < MODE_IDS.size() else ""


func mode_locale_key(mode_id_value: String) -> String:
	var index := MODE_IDS.find(mode_id_value)
	return MODE_LOCALE_KEYS[index] if index >= 0 else mode_id_value


func is_mode_unlocked(mode: int) -> bool:
	var id := mode_id(mode)
	return not id.is_empty() and unlocked_modes.has(id)


func unlocked_mode_indices() -> Array[int]:
	var output: Array[int] = []
	for mode in GameConstants.MODE_COUNT:
		if is_mode_unlocked(mode):
			output.append(mode)
	if output.is_empty():
		output.append(GameConstants.MODE_FFA)
	return output


func is_map_unlocked(map_id: int) -> bool:
	if not GameConstants.map_is_active(map_id):
		return false
	return unlocked_maps.has(str(GameConstants.MAPS[map_id].get("key", "")))


func unlocked_map_ids(candidates: Array) -> Array:
	var output: Array = []
	for raw in candidates:
		var map_id := int(raw)
		if is_map_unlocked(map_id):
			output.append(map_id)
	return output


func mission_definitions() -> Array:
	return MISSION_DEFS.duplicate(true)


func mission_progress_value(id: String) -> int:
	return maxi(0, int(mission_progress.get(id, 0)))


func mission_is_claimed(id: String) -> bool:
	return claimed_missions.has(id)


func mission_is_complete(id: String) -> bool:
	var definition = _mission_definition(id)
	return definition != null and mission_progress_value(id) >= int(definition["target"])


## Returns "" on success, or "invalid", "incomplete", "claimed".
func claim_mission(id: String) -> String:
	var definition = _mission_definition(id)
	if definition == null:
		return "invalid"
	if mission_is_claimed(id):
		return "claimed"
	if not mission_is_complete(id):
		return "incomplete"
	claimed_missions.append(id)
	add_coins(int(definition["reward"]))
	save_profile()
	return ""


func _mission_definition(id: String):
	for definition in MISSION_DEFS:
		if str(definition["id"]) == id:
			return definition
	return null


func _metric_value(metric: String) -> int:
	match metric:
		"matches":
			return matches_played
		"wins":
			return rounds_won
		"kos":
			return total_kos
	return 0


func _ensure_mission_state() -> void:
	for definition in MISSION_DEFS:
		var id := str(definition["id"])
		var baseline := _metric_value(str(definition["metric"]))
		mission_progress[id] = maxi(mission_progress_value(id), baseline)
	for i in range(claimed_missions.size() - 1, -1, -1):
		if _mission_definition(claimed_missions[i]) == null:
			claimed_missions.remove_at(i)


## Returns "" on success, "owned", "invalid" or "need_coins".
func buy_hat(id: String) -> String:
	if id.is_empty() or not AccessoriesLib.ids().has(id):
		return "invalid"
	if owned_hats.has(id):
		return "owned"
	var price := AccessoriesLib.price_of(id)
	if coins < price:
		return "need_coins"
	coins -= price
	owned_hats.append(id)
	save_profile()
	return ""


## One-time 1000-coin unlock for the free colour picker. Returns "" on success,
## "owned" if already unlocked, or "need_coins".
func buy_custom_color() -> String:
	if custom_color_unlocked:
		return "owned"
	if coins < CUSTOM_COLOR_COST:
		return "need_coins"
	coins -= CUSTOM_COLOR_COST
	custom_color_unlocked = true
	save_profile()
	return ""


## Picks a free-form gaps colour. Only works after the picker unlock; selecting
## it also makes it the active detail colour (sentinel index).
func set_custom_detail_color(c: Color) -> bool:
	if not custom_color_unlocked:
		return false
	custom_detail_color = Color(c.r, c.g, c.b, 1.0)
	detail_color_index = GameConstants.CUSTOM_DETAIL_INDEX
	save_profile()
	return true


func equip_hat(id: String) -> bool:
	if id.is_empty() or owned_hats.has(id):
		equipped_hat = id
		save_profile()
		return true
	return false


## The equipped accessories as individual ids (at most two, no duplicates).
func equipped_ids() -> Array:
	var out: Array = []
	for part in equipped_hat.split(","):
		var id := part.strip_edges()
		if id != "" and not out.has(id):
			out.append(id)
	return out


## Adds or removes one accessory while allowing TWO to be worn at once.
## Returns "equipped", "removed" or "full" (both slots already taken).
func toggle_hat(id: String) -> String:
	var ids := equipped_ids()
	if ids.has(id):
		ids.erase(id)
		equipped_hat = ",".join(ids)
		save_profile()
		return "removed"
	if ids.size() >= 2:
		return "full"
	ids.append(id)
	equipped_hat = ",".join(ids)
	save_profile()
	return "equipped"


## Unlocks are derived from existing persistent statistics, including older profiles.
## Practice and tutorial do not call record_match.
func is_color_unlocked(index: int) -> bool:
	if index < 0 or index >= GameConstants.color_count():
		return false
	if index < BASE_COLOR_COUNT:
		return true
	if index == MATCH_COLOR:
		return matches_played >= MATCH_COLOR_TARGET
	if index == WIN_COLOR:
		return rounds_won >= 1
	return false


## Records one completed non-practice match and updates v1 + v2 progression atomically.
func record_match(won: bool, kos := 0, grabs := 0, hide_seconds := 0) -> void:
	_refresh_periodic_state(_utc_now())
	var safe_drops := maxi(0, int(kos))
	var safe_grabs := maxi(0, int(grabs))
	var safe_hide_seconds := maxi(0, int(hide_seconds))
	var had_match_color := is_color_unlocked(MATCH_COLOR)
	var had_win_color := is_color_unlocked(WIN_COLOR)
	matches_played += 1
	if won:
		rounds_won += 1
	total_kos += safe_drops
	_ensure_mission_state()

	_increment_lifetime_stat("matches", 1)
	_increment_timed_progress("matches", 1)
	if won:
		_increment_lifetime_stat("wins", 1)
		_increment_timed_progress("wins", 1)
	_increment_lifetime_stat("drops", safe_drops)
	_increment_timed_progress("drops", safe_drops)
	_increment_lifetime_stat("grabs", safe_grabs)
	_increment_timed_progress("grabs", safe_grabs)
	_increment_lifetime_stat("hide_seconds", safe_hide_seconds)
	_increment_timed_progress("hide_seconds", safe_hide_seconds)

	# Full authoritative actions always advance statistics and missions. Repeatable
	# match currency/XP has generous caps so long custom KO rooms cannot dominate
	# progression compared with elimination, team or Hide-and-Seek play.
	last_coins_earned = COINS_PER_MATCH + (COINS_PER_WIN if won else 0) + COINS_PER_KO * mini(safe_drops, REWARDED_KO_CAP)
	add_coins(last_coins_earned)
	last_level_before = current_level()
	last_xp_earned = MATCH_XP + (WIN_XP if won else 0) + DROP_XP * mini(safe_drops, REWARDED_DROP_XP_CAP) + GRAB_XP * mini(safe_grabs, REWARDED_GRAB_XP_CAP)
	last_xp_earned += mini(40, safe_hide_seconds / HIDE_SECONDS_PER_XP)
	add_xp(last_xp_earned)
	last_level_after = current_level()

	last_unlocked_colors.clear()
	last_unlocked_maps.clear()
	last_unlocked_modes.clear()
	if not had_match_color and is_color_unlocked(MATCH_COLOR):
		last_unlocked_colors.append(MATCH_COLOR)
	if not had_win_color and is_color_unlocked(WIN_COLOR):
		last_unlocked_colors.append(WIN_COLOR)
	save_profile()


## True when this story stage has already been completed. Stage ids are the
## persistence contract, so old builds never need to know about new content.
func story_stage_completed(id: String) -> bool:
	return not id.is_empty() and story_completed.has(id)


## Marks a story stage complete and saves. Idempotent: replaying a finished
## stage (or re-delivering a stale result) returns false and changes nothing,
## so progress and any future completion reward can never be granted twice.
func complete_story_stage(id: String) -> bool:
	if id.is_empty() or story_completed.has(id):
		return false
	story_completed.append(id)
	save_profile()
	return true


## Stores the stage the player should resume from. Called only on a win.
func set_story_position(chapter: int, stage: int, started := true) -> void:
	story_chapter = maxi(0, int(chapter))
	story_stage = maxi(0, int(stage))
	story_started = bool(started)
	save_profile()


## Never crash on empty / huge / multi-line names.
func sanitize_name(raw: String) -> String:
	var n := raw.strip_edges()
	n = n.replace("\n", " ").replace("\t", " ").replace("\r", "")
	if n.length() > MAX_NAME_LENGTH:
		n = n.substr(0, MAX_NAME_LENGTH)
	if n.is_empty():
		n = DEFAULT_NAME
	return n

extends Node
## Focused persistence, reset, XP, reward, unlock and lifetime-stat checks.

const Constants := preload("res://scripts/game_constants.gd")

var failures := 0


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	if ok:
		print("[PROGRESSION-V2] PASS ", label)
	else:
		failures += 1
		print("[PROGRESSION-V2] FAIL ", label)


func _read_bytes(path: String) -> PackedByteArray:
	var file := FileAccess.open(path, FileAccess.READ)
	return PackedByteArray() if file == null else file.get_buffer(file.get_length())


func _required_mission_shape(missions: Array[Dictionary]) -> bool:
	if missions.size() != 3:
		return false
	for mission in missions:
		if not mission.has_all(["id", "progress", "target", "claimed"]):
			return false
	return true


func run_test() -> void:
	# A profile without profile_version is v1. Preserve arbitrary legacy/future
	# keys and copy the exact raw file before adding v2 fields.
	var legacy := ConfigFile.new()
	legacy.set_value("profile", "name", "V1 Keeper")
	legacy.set_value("profile", "color", 3)
	legacy.set_value("stats", "matches", 12)
	legacy.set_value("stats", "wins", 4)
	legacy.set_value("stats", "kos", 9)
	legacy.set_value("wallet", "coins", 321)
	legacy.set_value("legacy_mod", "do_not_delete", "kept")
	check(legacy.save(SaveManager.PROFILE_PATH) == OK, "v1 fixture saved")
	if FileAccess.file_exists(SaveManager.PROFILE_BACKUP_PATH):
		DirAccess.remove_absolute(ProjectSettings.globalize_path(SaveManager.PROFILE_BACKUP_PATH))
	var legacy_bytes := _read_bytes(SaveManager.PROFILE_PATH)
	SaveManager.load_profile()
	check(_read_bytes(SaveManager.PROFILE_BACKUP_PATH) == legacy_bytes, "migration backup is an exact raw copy")
	check(SaveManager.profile_version == 2 and SaveManager.player_name == "V1 Keeper", "v1 migrates to profile version 2")
	check(SaveManager.matches_played == 12 and SaveManager.rounds_won == 4 and SaveManager.coins == 321, "migration preserves v1 profile, stats and wallet")
	check(SaveManager.lifetime_stat("matches") == 12 and SaveManager.lifetime_stat("wins") == 4 and SaveManager.lifetime_stat("drops") == 9, "migration seeds lifetime statistics")
	check(SaveManager.unlocked_maps.size() == Constants.active_map_count() and SaveManager.unlocked_modes.size() == Constants.MODE_COUNT, "migrated players retain all active map and mode access")
	check(_required_mission_shape(SaveManager.daily_mission_state()) and _required_mission_shape(SaveManager.weekly_mission_state()), "migrated timed missions use the required schema")
	SaveManager.save_profile()
	var migrated := ConfigFile.new()
	check(migrated.load(SaveManager.PROFILE_PATH) == OK and str(migrated.get_value("legacy_mod", "do_not_delete", "")) == "kept", "unknown legacy keys survive later saves")

	# Fresh v2 profiles get only the documented starter content.
	SaveManager._set_fresh_defaults()
	check(SaveManager.unlocked_modes == ["ffa"], "fresh profile starts with FFA only")
	check(SaveManager.unlocked_maps == SaveManager.STARTER_MAPS, "fresh profile starts with three safe maps")
	var fresh_modes := SaveManager.unlocked_mode_indices()
	var fresh_ffa_maps := SaveManager.unlocked_map_ids(Constants.maps_for_mode(Constants.MODE_FFA))
	check(fresh_modes.size() == 1 and fresh_modes[0] == Constants.MODE_FFA, "mode selectors expose only fresh-profile FFA")
	check(fresh_ffa_maps.size() == 1 and fresh_ffa_maps[0] == 0, "map selectors expose only the unlocked FFA starter")
	check(SaveManager.lifetime_stats == SaveManager._fresh_lifetime_stats(), "fresh lifetime statistics contain all zeroed counters")

	# UTC period arithmetic: no reset inside a period, exactly one clean reset
	# after daily and Monday-based weekly boundaries.
	var now := 20 * SaveManager.SECONDS_PER_DAY + 12_345
	SaveManager.daily_last_reset = now - 60
	SaveManager.weekly_last_reset = now - 60
	SaveManager.daily_missions = [{"id": "daily_play_3", "progress": 2, "target": 3, "claimed": false}]
	SaveManager.weekly_missions = [{"id": "weekly_play_20", "progress": 7, "target": 20, "claimed": false}]
	check(not SaveManager._refresh_periodic_state(now), "missions do not reset inside the same UTC periods")
	SaveManager.daily_last_reset = now - SaveManager.SECONDS_PER_DAY
	SaveManager.weekly_last_reset = now - 7 * SaveManager.SECONDS_PER_DAY
	check(SaveManager._refresh_periodic_state(now), "daily and weekly boundary crossing triggers refresh")
	check(_required_mission_shape(SaveManager.daily_missions) and _required_mission_shape(SaveManager.weekly_missions), "boundary refresh creates three clean missions per period")
	check(int(SaveManager.daily_missions[0]["progress"]) == 0 and not bool(SaveManager.daily_missions[0]["claimed"]), "daily reset clears progress and claim state")
	check(SaveManager.seconds_until_daily_reset(now) > 0 and SaveManager.seconds_until_daily_reset(now) <= SaveManager.SECONDS_PER_DAY, "daily UTC countdown stays bounded")
	check(SaveManager.seconds_until_weekly_reset(now) > 0 and SaveManager.seconds_until_weekly_reset(now) <= 7 * SaveManager.SECONDS_PER_DAY, "weekly UTC countdown stays bounded")

	# XP curve and claimable level rewards are deterministic and idempotent.
	SaveManager.xp_total = 0
	SaveManager.claimed_level_rewards.clear()
	SaveManager.unlocked_maps.assign(SaveManager.STARTER_MAPS)
	SaveManager.unlocked_modes.assign(SaveManager.STARTER_MODES)
	SaveManager.add_xp(299)
	check(SaveManager.current_level() == 2 and SaveManager.xp_into_current_level() == 199, "299 XP is level 2 with 199 XP in-level")
	SaveManager.add_xp(1)
	check(SaveManager.current_level() == 3 and SaveManager.xp_required_for_level(3) == 300, "300 XP reaches level 3")
	var coins_before_level := SaveManager.coins
	check(SaveManager.claim_level_reward(2) == "" and SaveManager.unlocked_modes.has("teams"), "level 2 reward unlocks Teams")
	check(SaveManager.claim_level_reward(2) == "claimed" and SaveManager.coins > coins_before_level, "level reward cannot pay twice")
	check(SaveManager.claim_level_reward(3) == "" and SaveManager.unlocked_maps.has("map_ring"), "level 3 reward unlocks its map")
	check(SaveManager.claim_level_reward(4) == "locked", "future level reward stays locked")

	# Completed timed missions pay XP/coins once.
	var real_now := int(Time.get_unix_time_from_system())
	SaveManager.daily_last_reset = real_now
	SaveManager.daily_missions = [{"id": "daily_play_3", "progress": 3, "target": 3, "claimed": false}]
	var xp_before_claim := SaveManager.xp_total
	var coins_before_claim := SaveManager.coins
	check(SaveManager.claim_timed_mission("daily", "daily_play_3") == "", "completed daily mission is claimable")
	check(SaveManager.xp_total == xp_before_claim + 120 and SaveManager.coins == coins_before_claim + 40, "timed claim grants configured XP and coins")
	check(SaveManager.claim_timed_mission("daily", "daily_play_3") == "claimed", "timed mission claim is idempotent")

	# One match atomically updates v1 stats, v2 lifetime stats, missions and XP.
	SaveManager.matches_played = 0
	SaveManager.rounds_won = 0
	SaveManager.total_kos = 0
	SaveManager.coins = 0
	SaveManager.xp_total = 0
	SaveManager.lifetime_stats = SaveManager._fresh_lifetime_stats()
	SaveManager.daily_last_reset = real_now
	SaveManager.weekly_last_reset = real_now
	SaveManager.daily_missions = [
		{"id": "daily_drop_5", "progress": 0, "target": 5, "claimed": false},
		{"id": "daily_grab_4", "progress": 0, "target": 4, "claimed": false},
		{"id": "daily_hide_60", "progress": 0, "target": 60, "claimed": false},
	]
	SaveManager.weekly_missions = [
		{"id": "weekly_play_20", "progress": 0, "target": 20, "claimed": false},
		{"id": "weekly_win_5", "progress": 0, "target": 5, "claimed": false},
		{"id": "weekly_coins_1000", "progress": 0, "target": 1000, "claimed": false},
	]
	SaveManager.record_match(true, 3, 2, 30)
	check(SaveManager.matches_played == 1 and SaveManager.rounds_won == 1 and SaveManager.total_kos == 3, "record_match preserves and updates v1 counters")
	check(SaveManager.lifetime_stat("matches") == 1 and SaveManager.lifetime_stat("wins") == 1, "record_match updates lifetime matches and wins")
	check(SaveManager.lifetime_stat("drops") == 3 and SaveManager.lifetime_stat("grabs") == 2 and SaveManager.lifetime_stat("hide_seconds") == 30, "record_match updates action lifetime stats")
	check(SaveManager.lifetime_stat("coins_earned") == 36 and SaveManager.coins == 36, "earned match coins update wallet and lifetime total")
	check(SaveManager.last_xp_earned == 242 and SaveManager.xp_total == 242, "match, win and action XP are accumulated")
	check(int(SaveManager.daily_missions[0]["progress"]) == 3 and int(SaveManager.daily_missions[1]["progress"]) == 2 and int(SaveManager.daily_missions[2]["progress"]) == 30, "daily action progress updates")
	check(int(SaveManager.weekly_missions[0]["progress"]) == 1 and int(SaveManager.weekly_missions[1]["progress"]) == 1 and int(SaveManager.weekly_missions[2]["progress"]) == 36, "weekly match, win and coin progress updates")

	# Classic aggregates authoritative stage snapshots but records one completed
	# tournament only when this player's final placement becomes known.
	SaveManager.matches_played = 0
	SaveManager.rounds_won = 0
	SaveManager.total_kos = 0
	SaveManager.xp_total = 0
	SaveManager.lifetime_stats = SaveManager._fresh_lifetime_stats()
	GameManager.begin_classic_progression()
	var classic_stage_0 := {
		"stage": 0, "keep": 2, "last": false, "champion_id": 100, "total": 4,
		"order": [{"id": 1, "name": "Me", "stats": {"kos": 2, "grabs": 1}}],
		"placements": {},
	}
	GameManager.classic_receive(classic_stage_0)
	check(SaveManager.matches_played == 0, "intermediate Classic stage does not record a separate match")
	var classic_stage_1 := {
		"stage": 1, "keep": 1, "last": true, "champion_id": 100, "total": 4,
		"order": [{"id": 100, "name": "Bot", "stats": {}}, {"id": 1, "name": "Me", "stats": {"kos": 3, "grabs": 2}}],
		"placements": {1: 2},
	}
	GameManager.classic_receive(classic_stage_1)
	check(SaveManager.matches_played == 1 and SaveManager.rounds_won == 0, "Classic final placement records progression exactly once")
	check(SaveManager.lifetime_stat("drops") == 5 and SaveManager.lifetime_stat("grabs") == 3, "Classic progression aggregates authoritative stage action stats")
	var classic_xp := SaveManager.xp_total
	GameManager.classic_receive(classic_stage_1)
	check(SaveManager.matches_played == 1 and SaveManager.xp_total == classic_xp, "duplicate Classic summary cannot record or pay twice")

	# An unreadable profile is backed up first, then replaced by a valid fresh v2
	# profile so the original bytes are never lost.
	var corrupt_bytes := "[profile]\nname={unclosed_variant".to_utf8_buffer()
	var corrupt := FileAccess.open(SaveManager.PROFILE_PATH, FileAccess.WRITE)
	corrupt.store_buffer(corrupt_bytes)
	corrupt = null
	SaveManager.load_profile()
	check(_read_bytes(SaveManager.PROFILE_BACKUP_PATH) == corrupt_bytes, "corrupt profile recovery preserves raw bytes in profile.cfg.bak")
	var recovered := ConfigFile.new()
	check(recovered.load(SaveManager.PROFILE_PATH) == OK and int(recovered.get_value("profile", "profile_version", 0)) == 2, "corrupt profile is replaced by a valid fresh v2 profile")
	check(SaveManager.unlocked_modes.size() == 1 and SaveManager.unlocked_modes[0] == "ffa" and SaveManager.lifetime_stat("matches") == 0, "recovered profile uses safe fresh defaults")

	print("[PROGRESSION-V2] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)

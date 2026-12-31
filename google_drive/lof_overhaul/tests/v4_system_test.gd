extends Node

const PlayerScene := preload("res://scenes/player_character.tscn")

var failures := 0


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	if ok:
		print("[V4] PASS ", label)
	else:
		failures += 1
		print("[V4] FAIL ", label)


func run_test() -> void:
	# Run with an isolated XDG_DATA_HOME: mission claims deliberately persist.
	var legacy := ConfigFile.new()
	legacy.set_value("profile", "name", "Mission Tester")
	legacy.set_value("profile", "color", 0)
	legacy.set_value("stats", "matches", 2)
	legacy.set_value("stats", "wins", 0)
	legacy.set_value("wallet", "coins", 0)
	check(legacy.save(SaveManager.PROFILE_PATH) == OK, "legacy mission profile created")
	SaveManager.load_profile()
	check(SaveManager.mission_progress_value("play_3") == 2, "legacy match stats migrate into mission progress")
	check(not SaveManager.mission_is_complete("play_3"), "mission remains incomplete before target")

	SaveManager.record_match(false, 5)
	check(SaveManager.total_kos == 5, "knockouts persist as a mission metric")
	check(SaveManager.mission_is_complete("play_3") and SaveManager.mission_is_complete("ko_5"), "match updates multiple mission objectives")
	var before_claim := SaveManager.coins
	check(SaveManager.claim_mission("play_3") == "", "completed mission can be claimed")
	check(SaveManager.coins == before_claim + 60, "claim grants the configured reward exactly once")
	check(SaveManager.claim_mission("play_3") == "claimed", "claimed mission cannot pay twice")
	check(SaveManager.claim_mission("win_1") == "incomplete", "incomplete mission cannot be claimed")
	check(SaveManager.claim_mission("ko_5") == "", "second completed objective is claimable")
	var saved_coins := SaveManager.coins
	SaveManager.load_profile()
	check(SaveManager.mission_is_claimed("play_3") and SaveManager.mission_is_claimed("ko_5"), "claim state survives a profile reload")
	check(SaveManager.mission_progress_value("ko_5") == 5 and SaveManager.coins == saved_coins, "mission progress and wallet survive reload")

	var cfg := GameManager.default_cfg()
	check(int(cfg["bot_difficulty"]) == GameManager.BOT_DIFFICULTY_MEDIUM, "new matches default to Medium bots")
	check(GameManager.sanitize_bot_difficulty(-30) == GameManager.BOT_DIFFICULTY_EASY, "difficulty clamps low values")
	check(GameManager.sanitize_bot_difficulty(30) == GameManager.BOT_DIFFICULTY_HARD, "difficulty clamps high values")
	var player = PlayerScene.instantiate()
	player.setup(100, "Hard Bot", 1, true, -1, GameManager.BOT_DIFFICULTY_HARD)
	check(player.bot_difficulty == GameManager.BOT_DIFFICULTY_HARD, "spawn setup carries the selected difficulty into a bot")
	player.free()

	var menu = load("res://scenes/ui/customization_menu.tscn").instantiate()
	add_child(menu)
	await get_tree().process_frame
	check(menu.has_node("CustomizationWallet") or menu.find_child("CustomizationWallet", true, false) != null, "customisation owns the polished wallet badge")
	menu.queue_free()
	await get_tree().process_frame

	# Career missions moved out of customisation into the rewards hub when the
	# menu was split into tabs; the claim contract is unchanged.
	var rewards = load("res://scenes/ui/rewards_menu.tscn").instantiate()
	add_child(rewards)
	await get_tree().process_frame
	check(rewards._missions_box != null and rewards._missions_box.get_child_count() == SaveManager.MISSION_DEFS.size(), "rewards hub renders every persistent mission")
	var claimed_button := rewards._missions_box.find_child("Claim_play_3", true, false) as Button
	check(claimed_button != null and claimed_button.disabled, "claimed mission renders as non-claimable")
	rewards.queue_free()
	await get_tree().process_frame

	print("[V4] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)

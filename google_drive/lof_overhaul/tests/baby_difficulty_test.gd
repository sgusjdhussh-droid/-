extends Node
## Baby difficulty regression test.
## Baby is an additive id (3) layered over Easy, so the original three ids,
## their AI tables, save data and LAN configs must keep working unchanged.

const PlayerScene := preload("res://scenes/player_character.tscn")
const Locale := preload("res://scripts/locale.gd")

var failures := 0


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	if ok:
		print("[BABY] PASS ", label)
	else:
		failures += 1
		print("[BABY] FAIL ", label)


func run_test() -> void:
	check(GameManager.BOT_DIFFICULTY_BABY == 3, "Baby is an additive id and never renumbers the original profiles")
	check(GameManager.BOT_DIFFICULTY_COUNT == 4, "difficulty count includes Baby")
	check(GameManager.sanitize_bot_difficulty(GameManager.BOT_DIFFICULTY_BABY) == GameManager.BOT_DIFFICULTY_BABY, "Baby survives sanitising")
	check(GameManager.sanitize_bot_difficulty(-30) == GameManager.BOT_DIFFICULTY_EASY, "low values still clamp to Easy")
	check(GameManager.sanitize_bot_difficulty(30) == GameManager.BOT_DIFFICULTY_HARD, "high values still clamp to Hard")

	check(GameManager.bot_difficulty_key(GameManager.BOT_DIFFICULTY_BABY) == "bot_baby", "Baby has its own locale key")
	check(GameManager.next_bot_difficulty(GameManager.BOT_DIFFICULTY_BABY) == GameManager.BOT_DIFFICULTY_EASY, "cycle Baby -> Easy")
	check(GameManager.next_bot_difficulty(GameManager.BOT_DIFFICULTY_EASY) == GameManager.BOT_DIFFICULTY_MEDIUM, "cycle Easy -> Medium")
	check(GameManager.next_bot_difficulty(GameManager.BOT_DIFFICULTY_MEDIUM) == GameManager.BOT_DIFFICULTY_HARD, "cycle Medium -> Hard")
	check(GameManager.next_bot_difficulty(GameManager.BOT_DIFFICULTY_HARD) == GameManager.BOT_DIFFICULTY_BABY, "cycle Hard -> Baby")

	check(Locale.t("bot_baby", "en") == "Baby", "English Baby label")
	check(Locale.t("bot_baby", "ar") == "بيبي (Baby)", "Arabic Baby label")

	var baby := PlayerScene.instantiate()
	baby.setup(100, "Baby Bot", 1, true, -1, GameManager.BOT_DIFFICULTY_BABY)
	check(baby.difficulty_id == GameManager.BOT_DIFFICULTY_BABY, "bot keeps the selected Baby id for UI/network")
	check(baby.bot_difficulty == GameManager.BOT_DIFFICULTY_EASY, "Baby runs the Easy AI profile internally")
	check(baby._baby, "Baby handicap layer is enabled")
	baby.free()

	var easy := PlayerScene.instantiate()
	easy.setup(100, "Easy Bot", 1, true, -1, GameManager.BOT_DIFFICULTY_EASY)
	check(easy.difficulty_id == GameManager.BOT_DIFFICULTY_EASY and easy.bot_difficulty == GameManager.BOT_DIFFICULTY_EASY, "Easy keeps its original id")
	check(not easy._baby, "Easy never gets the Baby handicap")
	easy.free()

	var hard := PlayerScene.instantiate()
	hard.setup(100, "Hard Bot", 1, true, -1, GameManager.BOT_DIFFICULTY_HARD)
	check(hard.bot_difficulty == GameManager.BOT_DIFFICULTY_HARD and not hard._baby, "Hard keeps its original id and no handicap")
	hard.free()

	check(int(GameManager.default_cfg().get("bot_difficulty", -1)) == GameManager.BOT_DIFFICULTY_MEDIUM, "new matches still default to Medium")

	print("[BABY] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)

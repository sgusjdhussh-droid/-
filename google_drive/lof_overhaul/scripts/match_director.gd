extends RefCounted
## Deterministic, progression-safe one-tap match selection for Creative Edition.
## This class is intentionally pure: it does not mutate saves, rewards or scenes.

const GameConstants := preload("res://scripts/game_constants.gd")

const BOT_EASY := 0
const BOT_MEDIUM := 1
const BOT_HARD := 2


## Conservative experience estimate. New or persistently struggling players get
## learnable bots; hard bots require a meaningful sample plus demonstrated wins.
static func adaptive_difficulty(matches: int, wins: int, rank_points: int, level: int) -> int:
	var played := maxi(matches, 0)
	var won := clampi(wins, 0, played)
	if played <= 2:
		return BOT_EASY
	var win_rate := float(won) / float(maxi(played, 1))
	if played >= 8 and won <= 1 and win_rate < 0.18:
		return BOT_EASY
	if played >= 12 and (win_rate >= 0.42 or rank_points >= 900 or level >= 12):
		return BOT_HARD
	return BOT_MEDIUM


## Returns an empty dictionary when unlocks contain no compatible mode/map pair.
## Otherwise the result is ready for GameManager.start_solo().
static func build_quick_match(
	seed: int,
	unlocked_modes: Array,
	unlocked_maps: Array,
	matches: int,
	wins: int,
	rank_points: int,
	level: int
) -> Dictionary:
	var valid_modes: Array[int] = []
	for raw_mode in unlocked_modes:
		var mode := int(raw_mode)
		if mode >= 0 and mode < GameConstants.MODE_COUNT and not valid_modes.has(mode):
			valid_modes.append(mode)

	var valid_maps: Array[int] = []
	for raw_map in unlocked_maps:
		var map_id := int(raw_map)
		if GameConstants.map_is_active(map_id) and not valid_maps.has(map_id):
			valid_maps.append(map_id)

	var candidates: Array[Dictionary] = []
	for mode in valid_modes:
		for map_id in GameConstants.maps_for_mode(mode):
			if valid_maps.has(map_id):
				candidates.append({"mode": mode, "map": map_id})
	if candidates.is_empty():
		return {}

	var rng := RandomNumberGenerator.new()
	rng.seed = maxi(seed, 1)
	var chosen: Dictionary
	# The first matches teach the universal FFA rules whenever that unlocked pair
	# exists. No locked content is substituted if it does not.
	var teaching: Array[Dictionary] = []
	if matches <= 1:
		for candidate in candidates:
			if int(candidate["mode"]) == GameConstants.MODE_FFA:
				teaching.append(candidate)
	chosen = (teaching if not teaching.is_empty() else candidates)[rng.randi_range(0, (teaching if not teaching.is_empty() else candidates).size() - 1)]

	var mode := int(chosen["mode"])
	var map_id := int(chosen["map"])
	var population_range := GameConstants.recommended_players_for_map(map_id)
	var total_players: int
	if matches <= 1:
		total_players = clampi(4, population_range.x, population_range.y)
	else:
		var comfortable_max := mini(population_range.y, 8)
		total_players = rng.randi_range(population_range.x, maxi(population_range.x, comfortable_max))

	return {
		"mode": mode,
		"map": map_id,
		"bots": clampi(total_players - 1, 1, GameConstants.MAX_TOTAL - 1),
		"round_time": GameConstants.default_round_time(mode),
		"hider_team": rng.randi_range(0, 1),
		"bot_teams": [],
		"solo_team": 0,
		"bot_difficulty": adaptive_difficulty(matches, wins, rank_points, level),
		"director_generated": true,
		"director_seed": maxi(seed, 1),
	}

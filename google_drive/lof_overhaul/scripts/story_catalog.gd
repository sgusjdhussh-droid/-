extends RefCounted
## Story Mode catalog.
##
## PHASE 3 NOTE: this file is the data authority for Story Mode. The chapter
## table now contains the five authored chapters (three stages each). Boss
## stages reference `story_bosses.gd`; the actual boss tuning is applied by the
## arena in a later implementation part. Every helper accepts an optional
## `list` override; tests can validate a table without mutating the constant.
##
## Chapter schema:
## {
##   "id": "ch1",                       # stable chapter key
##   "name_key": "story_ch1",           # locale key for the chapter title
##   "intro_key": "story_ch1_intro",    # locale key for the short briefing
##   "stages": [
##     {
##       "id": "ch1_1",                 # stable stage id (also the save key)
##       "mode": GameConstants.MODE_FFA,
##       "map": 0,
##       "bots": 3,
##       "time": 90.0,
##       "difficulty": GameManager.BOT_DIFFICULTY_EASY,
##       "boss": "",                    # boss profile id, "" = regular bots
##       "target_kos": 0,               # 0 = play the timer, >0 = early end target
##       "event": ""                    # optional arena-event bias
##     }
##   ]
## }
const CHAPTERS: Array = [
	{
		"id": "ch1",
		"name_key": "story_ch1",
		"intro_key": "story_ch1_intro",
		"outro_key": "story_ch1_outro",
		"stages": [
			{"id": "ch1_1", "mode": 0, "map": 0, "bots": 2, "time": 60.0, "difficulty": 0, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch1_2", "mode": 0, "map": 4, "bots": 2, "time": 60.0, "difficulty": 0, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch1_3", "mode": 3, "map": 1, "bots": 1, "time": 90.0, "difficulty": 1, "boss": "boss_grom", "target_kos": 3, "event": ""},
		],
	},
	{
		"id": "ch2",
		"name_key": "story_ch2",
		"intro_key": "story_ch2_intro",
		"outro_key": "story_ch2_outro",
		"stages": [
			{"id": "ch2_1", "mode": 4, "map": 7, "bots": 2, "time": 75.0, "difficulty": 0, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch2_2", "mode": 3, "map": 12, "bots": 3, "time": 90.0, "difficulty": 1, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch2_3", "mode": 3, "map": 19, "bots": 1, "time": 90.0, "difficulty": 1, "boss": "boss_boinga", "target_kos": 4, "event": ""},
		],
	},
	{
		"id": "ch3",
		"name_key": "story_ch3",
		"intro_key": "story_ch3_intro",
		"outro_key": "story_ch3_outro",
		"stages": [
			{"id": "ch3_1", "mode": 2, "map": 13, "bots": 3, "time": 90.0, "difficulty": 1, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch3_2", "mode": 1, "map": 3, "bots": 3, "time": 90.0, "difficulty": 1, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch3_3", "mode": 3, "map": 20, "bots": 1, "time": 105.0, "difficulty": 2, "boss": "boss_monitor", "target_kos": 5, "event": ""},
		],
	},
	{
		"id": "ch4",
		"name_key": "story_ch4",
		"intro_key": "story_ch4_intro",
		"outro_key": "story_ch4_outro",
		"stages": [
			{"id": "ch4_1", "mode": 3, "map": 24, "bots": 3, "time": 90.0, "difficulty": 1, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch4_2", "mode": 5, "map": 23, "bots": 3, "time": 100.0, "difficulty": 1, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch4_3", "mode": 3, "map": 21, "bots": 1, "time": 105.0, "difficulty": 2, "boss": "boss_echo", "target_kos": 6, "event": ""},
		],
	},
	{
		"id": "ch5",
		"name_key": "story_ch5",
		"intro_key": "story_ch5_intro",
		"outro_key": "story_ch5_outro",
		"stages": [
			{"id": "ch5_1", "mode": 0, "map": 17, "bots": 3, "time": 90.0, "difficulty": 2, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch5_2", "mode": 1, "map": 22, "bots": 3, "time": 100.0, "difficulty": 2, "boss": "", "target_kos": 0, "event": ""},
			{"id": "ch5_3", "mode": 3, "map": 2, "bots": 1, "time": 120.0, "difficulty": 2, "boss": "boss_champion", "target_kos": 7, "event": ""},
		],
	},
]
const STAGE_PREFIX := "ch"
const GameConstants := preload("res://scripts/game_constants.gd")
const StoryBosses := preload("res://scripts/story_bosses.gd")

const VALID_KEYS := ["id", "mode", "map", "bots", "time", "difficulty", "boss", "target_kos", "event"]


## The authored table, or `list` when a caller supplied one (tests/validation).
static func chapters(list: Array = []) -> Array:
	return list if not list.is_empty() else CHAPTERS


static func chapter_count(list: Array = []) -> int:
	return chapters(list).size()


static func stage_count(chapter_index: int, list: Array = []) -> int:
	var source := chapters(list)
	if chapter_index < 0 or chapter_index >= source.size():
		return 0
	var stage_list: Array = (source[chapter_index] as Dictionary).get("stages", [])
	return stage_list.size()


## Stable, human-readable id shared by saves, results and the UI.
static func stage_id(chapter_index: int, stage_index: int) -> String:
	return "%s%d_%d" % [STAGE_PREFIX, chapter_index + 1, stage_index + 1]


## Global display number 1..15 across the whole campaign: chapters are numbered
## sequentially (chapter 1 = 1-3, chapter 2 = 4-6, ... chapter 5 = 13-15). This
## is a display value only; the save/persistence contract is still `stage_id`.
static func global_stage_number(chapter_index: int, stage_index: int) -> int:
	var chapter_count := 0
	for i in chapter_index:
		chapter_count += stage_count(i)
	return chapter_count + stage_index + 1


## Ids are the persistence contract, so parsing is strict and self-contained.
static func parse_stage_id(id: String) -> Dictionary:
	if not id.begins_with(STAGE_PREFIX):
		return {}
	var parts := id.substr(STAGE_PREFIX.length()).split("_")
	if parts.size() != 2 or not parts[0].is_valid_int() or not parts[1].is_valid_int():
		return {}
	var chapter := int(parts[0]) - 1
	var stage := int(parts[1]) - 1
	if chapter < 0 or stage < 0:
		return {}
	return {"chapter": chapter, "stage": stage, "id": stage_id(chapter, stage)}


## Normalised copy of one stage definition, or {} when the position is invalid.
static func stage_config(chapter_index: int, stage_index: int, list: Array = []) -> Dictionary:
	var source := chapters(list)
	if chapter_index < 0 or chapter_index >= source.size():
		return {}
	var stage_list: Array = (source[chapter_index] as Dictionary).get("stages", [])
	if stage_index < 0 or stage_index >= stage_list.size():
		return {}
	var out: Dictionary = (stage_list[stage_index] as Dictionary).duplicate(true)
	out.erase("id")
	out["mode"] = clampi(int(out.get("mode", GameConstants.MODE_FFA)), 0, GameConstants.MODE_RACE)
	out["map"] = int(out.get("map", 0))
	out["bots"] = clampi(int(out.get("bots", 1)), 1, GameConstants.MAX_TOTAL - 1)
	out["time"] = clampf(float(out.get("time", GameConstants.default_round_time(int(out["mode"])))), GameConstants.MIN_ROUND_TIME, GameConstants.MAX_ROUND_TIME)
	out["difficulty"] = clampi(int(out.get("difficulty", 0)), 0, 3)
	out["boss"] = str(out.get("boss", ""))
	out["target_kos"] = maxi(0, int(out.get("target_kos", 0)))
	out["event"] = str(out.get("event", ""))
	return out


## Position dictionary for an id, or {} when the id is not part of the table.
static func find_stage(id: String, list: Array = []) -> Dictionary:
	var pos := parse_stage_id(id)
	if pos.is_empty():
		return {}
	if stage_id(pos["chapter"], pos["stage"]) != id:
		return {}
	if stage_config(pos["chapter"], pos["stage"], list).is_empty():
		return {}
	pos["config"] = stage_config(pos["chapter"], pos["stage"], list)
	return pos


## Linear successor: next stage in the chapter, else the first stage of the next
## chapter, else {} at the end of the content.
static func next_stage(id: String, list: Array = []) -> Dictionary:
	var pos := parse_stage_id(id)
	if pos.is_empty():
		return {}
	var chapter := int(pos["chapter"])
	var stage := int(pos["stage"])
	if stage + 1 < stage_count(chapter, list):
		return find_stage(stage_id(chapter, stage + 1), list)
	if chapter + 1 < chapter_count(list):
		return find_stage(stage_id(chapter + 1, 0), list)
	return {}


## The first stage id missing from `completed`, or {} when everything is done.
static func first_incomplete(completed: Array, list: Array = []) -> Dictionary:
	var source := chapters(list)
	for chapter_index in source.size():
		var stage_list: Array = (source[chapter_index] as Dictionary).get("stages", [])
		for stage_index in stage_list.size():
			var id := stage_id(chapter_index, stage_index)
			if not completed.has(id):
				return find_stage(id, list)
	return {}


## Clamps a stored position into the current table. Falls back to the first
## stage when the saved data is out of range (content grew/shrank between builds).
static func sanitize_position(chapter_index: int, stage_index: int, list: Array = []) -> Dictionary:
	var source := chapters(list)
	if source.is_empty():
		return {}
	var chapter := clampi(chapter_index, 0, source.size() - 1)
	var stage := clampi(stage_index, 0, maxi(0, stage_count(chapter, list) - 1))
	return find_stage(stage_id(chapter, stage), list)


## Structural validation used by tests and by content authoring. Returns a list
## of human-readable problems; an empty list means the table is playable.
static func validate(list: Array = []) -> Array[String]:
	var errors: Array[String] = []
	var source := chapters(list)
	if source.is_empty():
		return errors
	var seen: Array[String] = []
	var seen_chapters: Array[String] = []
	for chapter_index in source.size():
		var chapter: Dictionary = source[chapter_index]
		var chapter_id := str(chapter.get("id", ""))
		if chapter_id.is_empty():
			errors.append("chapter %d has no id" % chapter_index)
		elif seen_chapters.has(chapter_id):
			errors.append("chapter id %s is duplicated" % chapter_id)
		seen_chapters.append(chapter_id)
		for meta_key in ["name_key", "intro_key", "outro_key"]:
			if str(chapter.get(meta_key, "")).is_empty():
				errors.append("%s has no %s" % [chapter_id, meta_key])
		if not chapter.has("stages") or not (chapter["stages"] is Array):
			errors.append("chapter %d has no stages array" % chapter_index)
			continue
		for stage_index in (chapter["stages"] as Array).size():
			var raw: Dictionary = (chapter["stages"] as Array)[stage_index]
			var id := stage_id(chapter_index, stage_index)
			if str(raw.get("id", "")) != id:
				errors.append("%s has a mismatched id" % id)
			if seen.has(id):
				errors.append("%s is duplicated" % id)
			seen.append(id)
			var cfg := stage_config(chapter_index, stage_index, source)
			var mode := int(cfg["mode"])
			var map_id := int(cfg["map"])
			var allowed: Array = GameConstants.maps_for_mode(mode)
			if not allowed.has(map_id):
				errors.append("%s map %d is not valid for mode %d" % [id, map_id, mode])
			if int(cfg["bots"]) < 1:
				errors.append("%s needs at least one opponent" % id)
			if int(cfg["difficulty"]) < 0 or int(cfg["difficulty"]) > 3:
				errors.append("%s has an out-of-range difficulty" % id)
			var boss_id := str(cfg["boss"])
			var target_kos := int(cfg["target_kos"])
			if boss_id.is_empty():
				if target_kos != 0:
					errors.append("%s has a KO target but no boss" % id)
			else:
				if not StoryBosses.has(boss_id):
					errors.append("%s references unknown boss %s" % [id, boss_id])
				if mode != GameConstants.MODE_KNOCKOUT:
					errors.append("%s must use Knockout mode for its boss" % id)
				if target_kos <= 0 or target_kos > 12:
					errors.append("%s needs a boss KO target between 1 and 12" % id)
	return errors

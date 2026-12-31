extends RefCounted
## Phase 2B: visual identity for the five Story Mode bosses.
##
## Presentation only.  This file is intentionally separate from
## `story_bosses.gd` (story tuning) and from save/network data: it maps the
## stable boss ids used by the story catalog to a body/accent/detail palette
## plus a procedural kit id.  A boss is still an ordinary bot for AI, physics,
## progression and rewards; only the look is replaced.
##
## `body`, `accent` and `detail` feed the Phase 2A shader through
## ContenderVisuals.build()/set_accent_color()/set_detail_color().
## `kit` is resolved by `boss_kits.gd` into bone-attached procedural geometry.
## `plate_lift` keeps the floating name plate clear of tall head pieces.

const PROFILES: Dictionary = {
	"boss_grom": {
		"body": Color(0.82, 0.14, 0.08),      # warm red, charged up
		"accent": Color(1.0, 0.42, 0.10),     # hot orange gloves/boots/jaw
		"detail": Color(0.15, 0.14, 0.16),    # charcoal screws and seams
		"kit": "grom_charger",
		"plate_lift": 0.0,
	},
	"boss_boinga": {
		"body": Color(0.58, 0.95, 0.22),      # springy lime
		"accent": Color(1.0, 0.84, 0.15),     # playful yellow
		"detail": Color(0.12, 0.22, 0.15),    # deep green hardware
		"kit": "boinga_spring",
		"plate_lift": 0.05,
	},
	"boss_monitor": {
		"body": Color(0.32, 0.18, 0.66),      # deep violet
		"accent": Color(0.10, 0.88, 1.0),     # cold cyan
		"detail": Color(0.09, 0.12, 0.20),    # navy hardware
		"kit": "monitor_visor",
		"plate_lift": 0.05,
	},
	"boss_echo": {
		"body": Color(0.95, 0.30, 0.72),      # mirrored pink half
		"accent": Color(0.12, 0.90, 0.98),    # cyan half
		"detail": Color(0.12, 0.10, 0.16),    # dark trickster hardware
		"kit": "echo_split",
		"plate_lift": 0.0,
	},
	"boss_champion": {
		"body": Color(1.0, 0.82, 0.30),       # champion gold
		"accent": Color(0.45, 0.16, 0.78),    # royal purple
		"detail": Color(0.88, 0.86, 0.80),    # elegant cream hardware
		"kit": "champion_royal",
		"plate_lift": 0.15,
	},
}

const BOSS_IDS := [
	"boss_grom",
	"boss_boinga",
	"boss_monitor",
	"boss_echo",
	"boss_champion",
]


static func ids() -> Array:
	return BOSS_IDS.duplicate()


static func count() -> int:
	return BOSS_IDS.size()


static func has(id: String) -> bool:
	return PROFILES.has(id)


## A copy so callers cannot mutate the shipped palette at runtime.
static func profile(id: String) -> Dictionary:
	if not PROFILES.has(id):
		return {}
	return (PROFILES[id] as Dictionary).duplicate(true)


## Resolves a Story boss visual in one place.
##
## All four gates must pass:
##  - the node is a bot (never a human player),
##  - the match carries the Story flag,
##  - the match config names this exact boss id,
##  - the encounter uses a single boss bot.
##
## Quick Play and multiplayer bots never set the Story flag and therefore
## always receive the normal contender appearance.  Unknown or empty boss ids
## fall through to the standard look.
static func resolve_story_boss(boss_id: String, is_bot: bool, cfg: Dictionary) -> Dictionary:
	if not is_bot or boss_id.is_empty():
		return {}
	if not bool(cfg.get("story", false)):
		return {}
	if str(cfg.get("boss", "")) != boss_id:
		return {}
	if int(cfg.get("bots", 0)) != 1:
		return {}
	return profile(boss_id)


## Extra name-plate height for a resolved profile (0.0 for the standard look).
static func plate_lift(profile_data: Dictionary) -> float:
	return maxf(0.0, float(profile_data.get("plate_lift", 0.0)))


## Structural guard used by the focused test.  Returns human-readable problems.
static func validate() -> Array[String]:
	var errors: Array[String] = []
	for id in BOSS_IDS:
		if not PROFILES.has(id):
			errors.append("%s has no visual profile" % id)
			continue
		var entry: Dictionary = PROFILES[id]
		for key in ["body", "accent", "detail", "kit"]:
			if not entry.has(key) or str(entry[key]).is_empty():
				errors.append("%s is missing %s" % [id, key])
		if float(entry.get("plate_lift", 0.0)) < 0.0:
			errors.append("%s has a negative plate lift" % id)
	if PROFILES.size() != BOSS_IDS.size():
		errors.append("visual profile table has stray or missing ids")
	return errors

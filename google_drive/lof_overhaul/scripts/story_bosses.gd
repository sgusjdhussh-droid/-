extends RefCounted
## Story Mode boss profiles.
##
## PART 3A NOTE: this file is the data contract for the five chapter bosses.
## It intentionally contains no health system and no new combat rules. A boss
## is an ordinary bot that reuses the existing AI/combat stack plus a tuning
## style applied by the arena in the next implementation part. `difficulty` is
## one of the original bot ids (0 = Easy, 1 = Medium, 2 = Hard); `power` is the
## design-order strength used to keep the five fights escalating.
##
## Schema:
## {
##   "id": "boss_grom",              # stable id referenced by a stage
##   "name_key": "story_boss_grom",  # locale key for the displayed name
##   "intro_key": "story_boss_grom_intro",
##   "style": "charger",             # charger / bouncer / hunter / trickster / champion
##   "difficulty": 1,                # base existing AI profile
##   "power": 1                      # design-order escalation, 1..5
## }
const PROFILES: Array = [
	{
		"id": "boss_grom",
		"name_key": "story_boss_grom",
		"intro_key": "story_boss_grom_intro",
		"style": "charger",
		"difficulty": 1,
		"power": 1,
	},
	{
		"id": "boss_boinga",
		"name_key": "story_boss_boinga",
		"intro_key": "story_boss_boinga_intro",
		"style": "bouncer",
		"difficulty": 1,
		"power": 2,
	},
	{
		"id": "boss_monitor",
		"name_key": "story_boss_monitor",
		"intro_key": "story_boss_monitor_intro",
		"style": "hunter",
		"difficulty": 2,
		"power": 3,
	},
	{
		"id": "boss_echo",
		"name_key": "story_boss_echo",
		"intro_key": "story_boss_echo_intro",
		"style": "trickster",
		"difficulty": 2,
		"power": 4,
	},
	{
		"id": "boss_champion",
		"name_key": "story_boss_champion",
		"intro_key": "story_boss_champion_intro",
		"style": "champion",
		"difficulty": 2,
		"power": 5,
	},
]

const STYLES := ["charger", "bouncer", "hunter", "trickster", "champion"]

## Boss encounter badge visuals, one entry per boss id. Purely presentational:
## colours, emblem style and particle accents the Story Mode level board uses
## to give each boss stage its own identity. Kept here (next to the gameplay
## profiles) so the board never hardcodes stage numbers or boss names: the
## mapping is stage id -> catalog stage config -> `boss` id -> this table.
##
## `emblem` picks the procedural silhouette drawn by scripts/story_badge.gd:
##   horns  = ROKKO, the heavy armored charger
##   spring = ZUMBO, the bouncy boss
##   visor  = VEXOR, the precise hunter
##   mirror = MIRROX, the trickster
##   crown  = ZENTRAX, the final royal champion
## `frame` selects the silhouette of the outer armor ring: round (ROKKO, ZUMBO),
## angular (VEXOR), asymmetric (MIRROX), royal multi-layer shield (ZENTRAX).
## `rank` is an escalating display order (1..5) used only for decorative
## intensity; it never affects gameplay or progression.
const VISUALS: Dictionary = {
	"boss_grom": {
		"name_key": "story_boss_grom",
		"card_name_key": "story_boss_card_grom",
		"theme": "crimson_charger",
		"card": "rokko",
		"emblem": "horns",
		"frame": "round",
		"rank": 1,
		"primary": Color("#c91f3a"),    # deep crimson
		"secondary": Color("#ff8a2b"),  # burnt orange
		"dark": Color("#2d2a30"),       # charcoal
		"metal": Color("#6f7480"),      # gunmetal
		"glow": Color("#ff7a1f"),       # fiery orange glow
		"highlight": Color("#ffd37a"),
		"ink": Color("#1b1216"),
	},
	"boss_boinga": {
		"name_key": "story_boss_boinga",
		"card_name_key": "story_boss_card_boinga",
		"theme": "teal_bouncer",
		"card": "zumbo",
		"emblem": "spring",
		"frame": "round",
		"rank": 2,
		"primary": Color("#0d8f86"),    # deep teal
		"secondary": Color("#b7f03a"),  # electric lime
		"dark": Color("#0b2b2e"),       # deep teal shadow
		"metal": Color("#d9e2e6"),      # bright steel
		"glow": Color("#d8ff4d"),       # compressed-energy lime glow
		"highlight": Color("#ffd83a"),  # strong yellow accents
		"ink": Color("#062422"),
	},
	"boss_monitor": {
		"name_key": "story_boss_monitor",
		"card_name_key": "story_boss_card_monitor",
		"theme": "violet_hunter",
		"card": "vexor",
		"emblem": "visor",
		"frame": "angular",
		"rank": 3,
		"primary": Color("#5b2bd6"),    # deep violet
		"secondary": Color("#1b2458"),  # midnight navy
		"dark": Color("#0c1030"),       # navy shadow
		"metal": Color("#8f9bc4"),      # cool steel
		"glow": Color("#3de8ff"),       # electric cyan
		"highlight": Color("#b9f7ff"),
		"ink": Color("#0a0d24"),
	},
	"boss_echo": {
		"name_key": "story_boss_echo",
		"card_name_key": "story_boss_card_echo",
		"theme": "split_trickster",
		"card": "mirrox",
		"emblem": "mirror",
		"frame": "split",
		"rank": 4,
		"primary": Color("#6f2bc4"),    # deep purple
		"secondary": Color("#ff3fa4"),  # magenta
		"dark": Color("#1e1038"),       # purple shadow
		"metal": Color("#b9a6e8"),      # pale violet steel
		"glow": Color("#5cf2ff"),       # cyan accent
		"highlight": Color("#ffd0ee"),
		"ink": Color("#170b2a"),
	},
	"boss_champion": {
		"name_key": "story_boss_champion",
		"card_name_key": "story_boss_card_champion",
		"theme": "royal_champion",
		"card": "zentrax",
		"emblem": "crown",
		"frame": "royal",
		"rank": 5,
		"primary": Color("#6a2bd0"),    # rich royal purple
		"secondary": Color("#ffcb3d"),  # metallic gold
		"dark": Color("#231b38"),       # dark charcoal
		"metal": Color("#d6a53a"),      # gold metal rim
		"glow": Color("#ffe066"),       # golden rim illumination
		"highlight": Color("#fff6e0"),  # ivory highlights
		"ink": Color("#140b26"),
	},
}


static func all() -> Array:
	return PROFILES.duplicate(true)


## Presentational boss badge metadata for an id, or {} for unknown/empty ids.
## Always a copy so callers cannot mutate the shipped table at runtime.
static func visual(id: String) -> Dictionary:
	if VISUALS.has(id):
		return (VISUALS[id] as Dictionary).duplicate(true)
	return {}


## Theme key for an id ("crimson_charger", ...), or "" when not a boss.
static func theme_of(id: String) -> String:
	return str(visual(id).get("theme", ""))


## Emblem key for an id ("horns", "spring", "visor", "mirror", "crown").
static func emblem_of(id: String) -> String:
	return str(visual(id).get("emblem", ""))


## Boss stage card asset id for an id ("rokko", "zumbo", "vexor", "mirrox",
## "zentrax"): selects assets/ui/boss_cards/boss_card_<card>.png and
## portrait_<card>.png. Empty for unknown ids.
static func card_of(id: String) -> String:
	return str(visual(id).get("card", ""))


## Locale key for the boss identity caption printed on the stage card
## ("BOSS ROKKO" / "الزعيم روكو", ...). Empty for unknown ids.
static func card_name_key_of(id: String) -> String:
	return str(visual(id).get("card_name_key", ""))


static func count() -> int:
	return PROFILES.size()


## A copy so callers cannot mutate the shipped table at runtime.
static func profile(id: String) -> Dictionary:
	for entry in PROFILES:
		if str(entry.get("id", "")) == id:
			return (entry as Dictionary).duplicate(true)
	return {}


static func has(id: String) -> bool:
	return not profile(id).is_empty()


static func style_of(id: String) -> String:
	return str(profile(id).get("style", ""))


static func power_of(id: String) -> int:
	return int(profile(id).get("power", 0))


## Structural validation used by the content test and by later authoring.
## Returns human-readable problems; an empty list means the table is usable.
static func validate() -> Array[String]:
	var errors: Array[String] = []
	var seen_ids: Array[String] = []
	var seen_styles: Array[String] = []
	var last_power := 0
	for entry in PROFILES:
		var id := str(entry.get("id", ""))
		if id.is_empty():
			errors.append("boss with an empty id")
			continue
		if seen_ids.has(id):
			errors.append("%s is duplicated" % id)
		seen_ids.append(id)
		if str(entry.get("name_key", "")).is_empty():
			errors.append("%s has no name key" % id)
		if str(entry.get("intro_key", "")).is_empty():
			errors.append("%s has no intro key" % id)
		var style := str(entry.get("style", ""))
		if not STYLES.has(style):
			errors.append("%s has an unknown style %s" % [id, style])
		if seen_styles.has(style):
			errors.append("%s reuses the style %s" % [id, style])
		seen_styles.append(style)
		var difficulty := int(entry.get("difficulty", -1))
		if difficulty < 0 or difficulty > 2:
			errors.append("%s has an invalid base difficulty %d" % [id, difficulty])
		var power := int(entry.get("power", 0))
		if power <= last_power:
			errors.append("%s does not increase the boss power order" % id)
		last_power = power
	return errors

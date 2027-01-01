extends RefCounted
## Shared constants for LAST ONE FALLS!
## Loaded with: const GameConstants := preload("res://scripts/game_constants.gd")

const DEFAULT_PORT := 24565
const MAX_PLAYERS := 8
const MIN_PLAYERS := 2
const BALANCE_VERSION := "9.4"
const ROUND_DURATION := 90.0
const TEAM_DURATION := 100.0
const PRACTICE_DURATION := 60.0
const FALL_Y := -11.0   # the water surface sits exactly here, touching it = instant death

## Game modes
const MODE_FFA := 0        # every player for themselves, last one standing
const MODE_TEAMS := 1      # team survival, last team standing
const MODE_HIDE := 2       # hide and seek in a house
const MODE_KNOCKOUT := 3   # respawning free-for-all: most validated knockouts when the timer ends
const MODE_TRAMPOLINE := 4 # bounce parkour: safe recovery, first to the summit wins
const MODE_RACE := 5       # obstacle race to a finish line
const MODE_COUNT := 5      # legacy progression mode count; manual picks use MANUAL_MODES
const RACE_DURATION := 100.0

## Every rotating hazard uses the same deterministic 20 s locked / 20 s moving
## cycle. The angle is derived from round elapsed time, never accumulated per
## client, so host and remote peers cannot drift apart.
const HAZARD_LOCK_DURATION := 20.0
const HAZARD_MOVE_DURATION := 20.0
const HAZARD_CYCLE_DURATION := HAZARD_LOCK_DURATION + HAZARD_MOVE_DURATION

## A short recovery window prevents a player who touched the void from being
## reported repeatedly while the authoritative respawn is in flight.
const FALL_RESPAWN_GUARD := 0.75
const TRAMPOLINE_RESPAWN_DELAY := 0.65
const MAX_TOTAL := 12      # humans + bots in one match

## Teams (index -> colour preset index). In H&S team 0 hides and team 1 seeks.
const TEAM_COLOR_INDEX := [7, 4, 6, 0]     # Ocean Blue, Cherry Red, Lime Green, Sunny Yellow
const TEAM_KEYS := ["team_blue", "team_red", "team_green", "team_yellow"]
const HS_ROLE_NONE := 0
const HS_ROLE_HIDER := 1
const HS_ROLE_SEEKER := 2

## Hide and seek tuning
const HS_HIDE_TIME := 15.0         # a short setup phase keeps rounds moving while hiders still get a real head start
const HS_SEEK_TIME := 180.0        # default seek phase; the setup phase is added separately by RoundManager
const HS_CATCH_RANGE := 2.25
const HS_CATCH_COOLDOWN := 1.45
const HS_HUG_TIME := 2.3           # readable catch confirmation without removing both players for too long
const HS_DISGUISE_COOLDOWN := 22.0 # enables one or two tactical relocations in a standard round
const MIN_ROUND_TIME := 30.0
const MAX_ROUND_TIME := 900.0

## Knockout mode tuning (all host-side)
const KO_DURATION := 105.0         # standard Knockout remains energetic without overstaying its score race
const TRAMPOLINE_DURATION := 105.0 # outer time limit; the summit winner ends the race early
const KO_TARGET_SCORE := 10        # compatibility ceiling; live targets scale by population and duration
const KO_RESPAWN_DELAY := 1.8      # quick return, with enough time for the KO feed to read
const KO_SPAWN_PROTECT := 1.7      # host ignores hits on a freshly respawned player
const KO_FALL_GRACE := 1.0         # host ignores fall reports this long after a respawn (stale packets)
const KO_CREDIT_WINDOW := 4.5      # a hit / grab counts as the cause of a fall for this long

## Maps. kind 0 = floating arena, kind 1 = house (HIDE), kind 2 = trampoline arena.
const MAPS := [
	{"key": "map_cloud", "kind": 0, "size_key": "size_large"},
	{"key": "map_ring", "kind": 0, "size_key": "size_small"},
	{"key": "map_tiles", "kind": 0, "size_key": "size_large"},
	{"key": "map_islands", "kind": 0, "size_key": "size_medium"},
	{"key": "map_donut", "kind": 0, "size_key": "size_small"},
	{"key": "map_villa", "kind": 1, "size_key": "size_large"},
	{"key": "map_flat", "kind": 1, "size_key": "size_small"},
	{"key": "map_bounce_dome", "kind": 2, "size_key": "size_large"},
	{"key": "map_neon_springs", "kind": 2, "size_key": "size_large"},
	{"key": "map_candy_cloud", "kind": 2, "size_key": "size_large"},
	{"key": "map_sky_bounce", "kind": 2, "size_key": "size_large"},
	{"key": "map_pinball_bounce", "kind": 2, "size_key": "size_large"},
	{"key": "map_twister", "kind": 0, "size_key": "size_large"},
	{"key": "map_school", "kind": 1, "size_key": "size_large"},
	{"key": "map_warehouse", "kind": 1, "size_key": "size_large"},
	{"key": "map_museum", "kind": 1, "size_key": "size_large"},
	{"key": "map_family_flat", "kind": 1, "size_key": "size_large"},
	{"key": "map_plaza", "kind": 0, "size_key": "size_small"},
	{"key": "map_mini_tiles", "kind": 0, "size_key": "size_small"},
	{"key": "map_split_ring", "kind": 0, "size_key": "size_small"},
	{"key": "map_ice_rink", "kind": 0, "size_key": "size_small"},
	{"key": "map_conveyor_mill", "kind": 0, "size_key": "size_medium"},
	{"key": "map_wind_tunnel", "kind": 0, "size_key": "size_large"},
	{"key": "map_race_rush", "kind": 3, "size_key": "size_large"},
	{"key": "map_vanish_floor", "kind": 0, "size_key": "size_medium"},
	{"key": "map_swim_run", "kind": 3, "size_key": "size_large"},
]

## Historical IDs are stable. These three near-duplicate tiles/vanish layouts
## stay in save/network data but are not offered as separate matches; the
## distinct maps remain available and each active map gets a purpose.
const RETIRED_MAP_IDS: Array[int] = [2, 18, 24]
const MANUAL_MODES: Array[int] = [MODE_FFA, MODE_TEAMS, MODE_HIDE, MODE_KNOCKOUT, MODE_TRAMPOLINE, MODE_RACE]
const MODE_LABEL_KEYS: Array[String] = ["mode_ffa", "mode_teams", "mode_hide", "mode_ko", "mode_trampoline", "classic_stage_race"]

## Initial placement safety. Player roots sit just above resolved support, keep
## enough room for two capsules, and stay clear of moving/impact hazards.
const SPAWN_SUPPORT_CLEARANCE := 0.08
const SPAWN_MIN_SEPARATION := 1.35
const SPAWN_HAZARD_CLEARANCE := 1.75

## Rubber arm / dash tuning. The punch / grab strength depends on how long the button was held
## (charge 0 = quick tap = weak and short, charge 1 = held = long arm and strong).
## The host recomputes range, force and cooldown from the charge, clients cannot choose them.
const PUNCH_RANGE_MIN := 1.9
const PUNCH_RANGE := 4.45          # full charge threatens space without reaching across small arenas
const GRAB_RANGE_MIN := 2.35
const GRAB_RANGE := 4.9
const PUNCH_FORCE_MIN := 7.5
const PUNCH_FORCE := 23.0
const PUNCH_LIFT_MIN := 2.2
const PUNCH_LIFT := 5.6
const PUNCH_COOLDOWN_MIN := 0.32
const PUNCH_COOLDOWN := 0.76
const GRAB_COOLDOWN_MIN := 0.72
const GRAB_COOLDOWN := 1.02
const SERVER_CD_FACTOR := 0.82     # narrow latency tolerance; the host still enforces every attempt
const CHARGE_TIME := 0.9           # a full-power hit is a visible commitment
const ARM_LENIENCE := 0.42         # host-only allowance for replication delay
const ARM_TARGET_RADIUS := 0.4     # match the player capsule's horizontal radius
const ARM_VERTICAL_REACH := 1.65   # avoid hits through players at very different heights
const GRAB_PULL_SPEED := 13.5      # beats normal running but still permits jump/dash counterplay
const GRAB_PULL_CONTROL := 0.22    # the victim retains limited steering while hooked
const GRAB_PULL_MAX_TIME := 1.15   # failed hooks release quickly instead of becoming long disables
const GRAB_HOLD_DISTANCE := 1.75   # pulled in closer than this -> victim is lifted
const GRAB_HANG_TIME := 2.35       # enough time to aim a throw; short enough to keep the victim engaged

## Grab / throw animation timing (seconds). All are 2x faster than the original
## 0.55 s reach, 0.75 s lift, 0.34 s wind-up + 0.28 s release and 0.55 s follow-through.
## Shared by ContenderAnimator (visuals) and RoundManager (host release timing).
const GRAB_REACH_TIME := 0.275
const GRAB_LIFT_TIME := 0.375
const THROW_PREP_TIME := 0.17
const THROW_TOTAL_TIME := 0.31
const THROW_FOLLOW_TIME := 0.275
const GRAB_CARRY_SPEED := 0.72     # carrying costs mobility but does not stop play
const GRAB_CARRY_FOLLOW_SPEED := 18.0 # max victim-root follow speed; prevents a one-frame lift teleport
const GRAB_DROP_PUSH := 3.2
const GRAB_ESCAPE_PRESSES := 4
const GRAB_ESCAPE_WINDOW := 1.8
const GRAB_ESCAPE_MIN_INTERVAL := 0.09 # rejects macro/RPC spam while ordinary taps remain responsive
const DASH_SPEED := 16.5
const DASH_TIME := 0.18
const DASH_COOLDOWN := 2.35

## Host-authoritative shoulder/body contact. This is deliberately a light,
## mostly-horizontal reaction: readable enough to feel physical, but far below a
## punch and never a replacement for competitive arm combat.
const BODY_BUMP_RANGE := 1.45
const BODY_BUMP_HEIGHT := 1.35
const BODY_BUMP_MIN_SPEED := 3.0
const BODY_BUMP_MIN_APPROACH := 1.25
const BODY_BUMP_MIN_FORWARD_DOT := 0.58
const BODY_BUMP_FORCE := 8.2
const BODY_BUMP_LIFT := 0.42
const BODY_BUMP_COOLDOWN := 0.55
const BODY_BUMP_STUN := 0.20
const SHOULDER_CONTACT_DURATION := 0.24
const ARM_MODE_PUNCH := 0
const ARM_MODE_GRAB := 1

## Physics layers
const LAYER_WORLD := 1
const LAYER_PLAYERS := 2

## Original colour presets (name + colour). Index is what gets replicated over the network.
const COLOR_PRESETS := [
	{"name_key": "color_sunny", "color": Color(1.0, 0.85, 0.12)},
	{"name_key": "color_bubblegum", "color": Color(1.0, 0.42, 0.72)},
	{"name_key": "color_cyan", "color": Color(0.2, 0.85, 0.95)},
	{"name_key": "color_grape", "color": Color(0.62, 0.36, 0.95)},
	{"name_key": "color_cherry", "color": Color(0.95, 0.27, 0.27)},
	{"name_key": "color_tangerine", "color": Color(1.0, 0.56, 0.16)},
	{"name_key": "color_lime", "color": Color(0.45, 0.9, 0.3)},
	{"name_key": "color_ocean", "color": Color(0.27, 0.47, 1.0)},
	{"name_key": "color_mint", "color": Color(0.1, 0.87, 0.65)},
	{"name_key": "color_gold", "color": Color(0.95, 0.68, 0.13)},
]

## Restrained architectural accents used by Classic arenas.  The values stay
## separated in hue/value for gameplay readability without the toy-like neon
## rainbow that the original procedural floors used.
const ARENA_PALETTE := [
	Color(0.78, 0.58, 0.22), # ochre
	Color(0.67, 0.31, 0.34), # brick
	Color(0.22, 0.58, 0.64), # teal
	Color(0.42, 0.36, 0.62), # slate violet
	Color(0.70, 0.43, 0.24), # copper
	Color(0.35, 0.60, 0.42), # moss
]


## Detail colour (screws, gaps and seams of the metal body). Index -1 keeps the
## classic metal look; the customisation picker offers it plus every colour preset.
const DEFAULT_DETAIL_COLOR := Color(0.72, 0.75, 0.8)

## Story-boss accent colour baked into the contender paint atlas: gloves, boots
## and the jaw plate. It is deliberately separate from DEFAULT_DETAIL_COLOR so
## ordinary players keep the Design gaps colour while Story bosses get their
## own accent. Exposed by the material pipeline; not a saved player choice.
const DEFAULT_ACCENT_COLOR := Color(0.35, 0.08, 0.42)

static func detail_color_count() -> int:
	return color_count() + 1


const CUSTOM_DETAIL_INDEX := 999

static func get_detail_color(index: int) -> Color:
	if index == CUSTOM_DETAIL_INDEX:
		return Color(0.95, 0.30, 0.85)   # placeholder; real value travels with the player
	return DEFAULT_DETAIL_COLOR if index < 0 else get_color(index)


static func get_detail_color_for(index: int, custom_color: Color) -> Color:
	return custom_color if index == CUSTOM_DETAIL_INDEX else get_detail_color(index)


static func is_detail_color_valid(index: int) -> bool:
	return index == -1 or index == CUSTOM_DETAIL_INDEX or (index >= 0 and index < color_count())


static func get_color(index: int) -> Color:
	var i := posmod(index, COLOR_PRESETS.size())
	return COLOR_PRESETS[i]["color"]


static func get_color_name(index: int) -> String:
	var i := posmod(index, COLOR_PRESETS.size())
	if COLOR_PRESETS[i].has("name_key"):
		var gm := Engine.get_main_loop()
		if gm:
			var tree := gm as SceneTree
			if tree and tree.root and tree.root.has_node("GameManager"):
				var g := tree.root.get_node("GameManager")
				if g.has_method("t"):
					return str(g.call("t", str(COLOR_PRESETS[i]["name_key"])))
		return str(COLOR_PRESETS[i]["name_key"])
	return COLOR_PRESETS[i]["name"]


static func color_count() -> int:
	return COLOR_PRESETS.size()


static func arm_range(mode: int, charge: float) -> float:
	var c := clampf(charge, 0.0, 1.0)
	if mode == ARM_MODE_GRAB:
		return lerpf(GRAB_RANGE_MIN, GRAB_RANGE, c)
	return lerpf(PUNCH_RANGE_MIN, PUNCH_RANGE, c)


## Combat distance uses the player physics roots on the ground plane, never the
## animated Visuals/limb transforms. The Z component is part of the ground plane.
static func combat_ground_distance(a: Node3D, b: Node3D) -> float:
	var delta := b.global_position - a.global_position
	return Vector2(delta.x, delta.z).length()


static func punch_force(charge: float) -> float:
	return lerpf(PUNCH_FORCE_MIN, PUNCH_FORCE, clampf(charge, 0.0, 1.0))


static func punch_lift(charge: float) -> float:
	return lerpf(PUNCH_LIFT_MIN, PUNCH_LIFT, clampf(charge, 0.0, 1.0))


static func arm_cooldown(mode: int, charge: float) -> float:
	var c := clampf(charge, 0.0, 1.0)
	if mode == ARM_MODE_GRAB:
		return lerpf(GRAB_COOLDOWN_MIN, GRAB_COOLDOWN, c)
	return lerpf(PUNCH_COOLDOWN_MIN, PUNCH_COOLDOWN, c)


static func arm_server_cooldown(mode: int, charge: float) -> float:
	return arm_cooldown(mode, charge) * SERVER_CD_FACTOR


static func team_color_index(team: int) -> int:
	return int(TEAM_COLOR_INDEX[posmod(team, TEAM_COLOR_INDEX.size())])


static func team_color(team: int) -> Color:
	return get_color(team_color_index(team))


static func map_is_active(map_id: int) -> bool:
	return map_id >= 0 and map_id < MAPS.size() and not RETIRED_MAP_IDS.has(map_id)


static func active_map_ids() -> Array:
	var out: Array = []
	for i in MAPS.size():
		if map_is_active(i):
			out.append(i)
	return out


static func active_map_count() -> int:
	return MAPS.size() - RETIRED_MAP_IDS.size()


## Map ids that can be used with a game mode. Retired near-duplicates are
## filtered centrally so solo, LAN, rotation and the map picker stay consistent.
static func maps_for_mode(mode: int) -> Array:
	var want := 3 if mode == MODE_RACE else (2 if mode == MODE_TRAMPOLINE else (1 if mode == MODE_HIDE else 0))
	var out: Array = []
	for i in MAPS.size():
		if map_is_active(i) and int(MAPS[i]["kind"]) == want:
			out.append(i)
	return out


## Default match length for a mode.
static func default_round_time(mode: int) -> float:
	if mode == MODE_TEAMS:
		return TEAM_DURATION
	if mode == MODE_HIDE:
		return HS_SEEK_TIME
	if mode == MODE_KNOCKOUT:
		return KO_DURATION
	if mode == MODE_TRAMPOLINE:
		return TRAMPOLINE_DURATION
	if mode == MODE_RACE:
		return RACE_DURATION
	return ROUND_DURATION




## Central V9.4 population bands. These pure helpers are shared by solo and LAN,
## so adding peers changes pacing rather than combat rules or authority.
static func player_band(total_players: int) -> int:
	var n := clampi(total_players, MIN_PLAYERS, MAX_TOTAL)
	return 0 if n <= 4 else (1 if n <= 8 else 2)


## Hide and Seek aims for roughly one seeker per four participants, while always
## leaving at least one player on each role.
static func hide_seeker_count(total_players: int) -> int:
	var n := clampi(total_players, MIN_PLAYERS, MAX_TOTAL)
	return clampi(int(ceil(float(n) / 4.0)), 1, n - 1)


## Knockout has a reachable mercy target at every supported population. Long
## custom rounds can ask for a little more, short rounds never require ten KOs.
static func knockout_target(total_players: int, duration: float) -> int:
	var base: int = int([7, 9, KO_TARGET_SCORE][player_band(total_players)])
	if duration <= 75.0:
		base -= 1
	elif duration >= 180.0:
		base += 2
	return clampi(base, 5, 12)


## Downtime between global arena events. Larger lobbies get slightly more
## spectacle; small/endgame fights get room for deliberate combat.
static func arena_event_interval(total_players: int, progress: float, survivor_ratio := 1.0) -> float:
	var starts := [25.0, 22.0, 19.0]
	var ends := [20.0, 17.0, 14.0]
	var band := player_band(total_players)
	var value: float = lerpf(float(starts[band]), float(ends[band]), clampf(progress, 0.0, 1.0))
	if survivor_ratio <= 0.34:
		value += 4.0
	return clampf(value, 14.0, 29.0)


static func arena_event_duration(total_players: int) -> float:
	return [6.5, 7.0, 7.5][player_band(total_players)]


static func tile_tremor_count(total_players: int, available_tiles: int) -> int:
	return mini(available_tiles, [2, 3, 4][player_band(total_players)])


## Power-up density scales with population, never with bot difficulty. The host
## remains the only side that spawns and awards items.
static func powerup_max_active(total_players: int) -> int:
	return [1, 2, 3][player_band(total_players)]


static func powerup_spawn_window(total_players: int) -> Vector2:
	return [Vector2(12.0, 16.0), Vector2(9.5, 13.0), Vector2(7.5, 11.0)][player_band(total_players)]


## Recommended map population is advisory (custom games stay unrestricted), but
## automated balance checks and future pickers can use one canonical definition.
static func recommended_players_for_map(map_id: int) -> Vector2i:
	if map_id < 0 or map_id >= MAPS.size():
		return Vector2i(MIN_PLAYERS, MAX_TOTAL)
	var kind := int(MAPS[map_id]["kind"])
	if kind == 1 or kind == 2 or kind == 3:
		return Vector2i(2, MAX_TOTAL)
	match str(MAPS[map_id]["size_key"]):
		"size_small":
			return Vector2i(2, 6)
		"size_medium":
			return Vector2i(3, 9)
	return Vector2i(4, MAX_TOTAL)


## True for the modes that split players into teams (Team Brawl, Hide and Seek).
static func uses_teams(mode: int) -> bool:
	return mode == MODE_TEAMS or mode == MODE_HIDE


## Knockout ranking order: more knockouts, then fewer falls, then the player who reached
## their final knockout count first (host time in ms, -1 = never scored), then id (display order only).
static func ko_last_key(e: Dictionary) -> int:
	var t := int(e.get("last_ms", -1))
	return 2147483647 if t < 0 else t


static func ko_before(a: Dictionary, b: Dictionary) -> bool:
	if int(a["kos"]) != int(b["kos"]):
		return int(a["kos"]) > int(b["kos"])
	if int(a["falls"]) != int(b["falls"]):
		return int(a["falls"]) < int(b["falls"])
	if ko_last_key(a) != ko_last_key(b):
		return ko_last_key(a) < ko_last_key(b)
	return int(a["id"]) < int(b["id"])


## Two entries share a place only when every tie-break is identical.
static func ko_same_place(a: Dictionary, b: Dictionary) -> bool:
	return int(a["kos"]) == int(b["kos"]) and int(a["falls"]) == int(b["falls"]) and ko_last_key(a) == ko_last_key(b)


## entries: [{id, kos, falls, last_ms}] -> same entries sorted best first, each with a "rank" (1 = best, ties share).
static func ko_rank_entries(entries: Array) -> Array:
	var sorted_entries: Array = entries.duplicate()
	sorted_entries.sort_custom(func(a: Dictionary, b: Dictionary) -> bool: return ko_before(a, b))
	var out: Array = []
	for i in sorted_entries.size():
		var e: Dictionary = sorted_entries[i].duplicate()
		if i == 0:
			e["rank"] = 1
		elif ko_same_place(sorted_entries[i - 1], sorted_entries[i]):
			e["rank"] = int(out[i - 1]["rank"])
		else:
			e["rank"] = i + 1
		out.append(e)
	return out


## Match points for the lobby total: 3 / 2 / 1 for the first three places. Nobody scores for 0 knockouts.
static func ko_points(rank: int, kos: int) -> int:
	if kos <= 0:
		return 0
	return maxi(0, 4 - rank)

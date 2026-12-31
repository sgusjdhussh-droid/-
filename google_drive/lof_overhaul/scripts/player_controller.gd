extends CharacterBody3D
## Third-person player controller.
##  - The OWNER peer simulates its own character (responsive on mobile) and
##    broadcasts position / facing / animation 20 times per second.
##  - Other peers interpolate a smooth puppet.
##  - Pushes and eliminations are validated by the host inside round_manager.gd.
##  - Practice bots are simulated by the host with a tiny wander / chase AI.

const GameConstants := preload("res://scripts/game_constants.gd")
const MapBuilder := preload("res://scripts/map_builder.gd")
const PropsLib := preload("res://scripts/props.gd")
const Scenery := preload("res://scripts/scenery.gd")
const AccessoriesLib := preload("res://scripts/accessories.gd")
const BossIdentity := preload("res://scripts/character/boss_identity.gd")

const SHIELD_SHADER := preload("res://assets/shaders/shield_bubble.gdshader")
const MAGNET_SHADER := preload("res://assets/shaders/magnet_field.gdshader")

signal jump_performed
signal attack_performed
signal practice_punch_targeted(target: Node, direction: Vector3, charge: float)

@export var run_speed := 7.2
@export var acceleration := 46.0
@export var deceleration := 54.0
@export var air_control := 0.75
@export var jump_velocity := 9.4
@export var gravity := 26.0
@export var max_fall_speed := 42.0
@export var dash_speed := GameConstants.DASH_SPEED
@export var dash_time := GameConstants.DASH_TIME
@export var dash_cooldown := GameConstants.DASH_COOLDOWN
@export var coyote_time := 0.16
@export var jump_buffer_time := 0.2

const SYNC_INTERVAL := 0.05

# V8 movement assist: the player no longer has to press Jump for every curb,
# stair or piece of low furniture.
const STEP_HEIGHT := 0.55              # walk straight up anything this low (stairs, curbs, rugs)
const LEDGE_ASSIST_HEIGHT := 0.5       # an airborne player whose feet are this close to a ledge is lifted onto it
const AUTO_JUMP_MAX_HEIGHT := 1.4      # auto-jump obstacles up to this tall (sofa, table, crate, bed)
const AUTO_JUMP_COOLDOWN := 0.45
const FALL_GRAVITY_MULT := 1.25        # snappier descent: less floaty, lands sooner

# Trauma-based screen shake: amplitude grows with trauma squared, so weak hits
# stay subtle while heavy ones land hard.
const TRAUMA_DECAY := 1.6              # trauma units lost per second
const TRAUMA_MAX_OFFSET := 0.35        # metres of camera offset at full trauma
const TRAUMA_MAX_ROLL := 1.5           # degrees of camera roll at full trauma
const TRAUMA_LAND_SPEED := 12.0        # fall speed that counts as a hard landing
const TRAUMA_KO_RANGE := 14.0          # nearby KO adds a small kick
const SHAKE_NOISE_SPEED := 14.0        # noise units per second for h/v shake
const SHAKE_ROLL_SPEED := 10.0         # noise units per second for roll
const FOV_KICK_DEGREES := 8.0          # 70 -> 78 on dash
const FOV_KICK_IN := 0.08
const FOV_KICK_OUT := 0.3

var peer_id := 1
var player_name := "Player"
var color_index := 0
var detail_color_index := -1
var detail_custom_color := Color(0.95, 0.30, 0.85)
## Boss identifier: set from round_manager.gd when this bot is a Story Mode boss.
## Any chapter boss id (boss_grom/boss_boinga/boss_monitor/boss_echo/boss_champion)
## is stored here; it drives both the boss look and the boss-specific AI.
var boss_id := ""
## Resolved visual identity for a Story boss ({} = standard contender look).
var boss_visual: Dictionary = {}
# MIRROX Trickster rhythm state (only used when boss_id == "boss_echo").
var _mirror_phase := 0             # 0 = mimic (on the beat), 1 = misdirect (bait)
var _mirror_phase_t := 1.35        # seconds left in the current phase
var _mirror_last_mode := -1        # arm mode of the player's last committed attack
var _mirror_prev_push := 0.0       # previous frame's target push timer (attack onset)
var hat_id := ""
const SHIELD_PU := 2                    # power-up type index of the BUBBLE SHIELD (see powerups.gd)
const MAGNET_PU := 4                    # power-up type index of the MAGNET (see powerups.gd)
const MAGNET_RANGE := 5.5               # rivals inside this distance are drawn toward the carrier
const MAGNET_PULL := 2.4                # meaningful displacement without stealing control
# Easy / Medium / Hard profiles. Difficulty changes human-like information,
# reaction, accuracy and decisions; it never changes legal combat ranges.
const BOT_TARGET_SCAN_INTERVALS := [0.65, 0.30, 0.16]
const BOT_HAZARD_INTERVALS := [0.48, 0.22, 0.12]
const BOT_RETARGET_INTERVALS := [2.6, 1.65, 0.75]
const BOT_MOVE_SCALES := [0.68, 0.86, 0.98]
const BOT_HS_MOVE_SCALES := [0.64, 0.84, 0.96]
const BOT_HS_SCAN_INTERVALS := [1.10, 0.62, 0.32]
const BOT_VISUAL_RANGES := [9.0, 12.0, 15.0]
const BOT_HEARING_RANGES := [3.0, 4.0, 5.0]
const BOT_ATTACK_REACTIONS := [0.78, 0.42, 0.24]
const BOT_ATTACK_ACCURACY := [0.52, 0.76, 0.92]
# Baby is not a fourth AI table: it runs the Easy profile and applies these
# multipliers on top, so Easy/Medium/Hard stay byte-for-byte unchanged.
const BABY_MOVE_SCALE := 0.80
const BABY_CHASE_SCALE := 0.60
const BABY_EDGE_SCALE := 0.70
const BABY_HAZARD_RADIUS_SCALE := 0.80
const BABY_SCAN_INTERVAL_SCALE := 1.30
const BABY_HAZARD_INTERVAL_SCALE := 1.40
const BABY_JUMP_INTERVAL_SCALE := 1.25
const BABY_CHARGE_MIN := 0.10
const BABY_GRAB_SCALE := 0.50
const BABY_REACTION_SCALE := 1.30
const BABY_DASH_SCALE := 0.40
const BABY_ACCURACY_SCALE := 0.60
const BABY_AIM_ERROR_SCALE := 1.35
const BABY_KNOCKBACK_TAKEN := 1.12
var _pu_field: MeshInstance3D           # flat ring that shows the magnet range
var _aim_root: Node3D                   # punch aim line (local player only)
var _aim_bar: MeshInstance3D
var _aim_dot: MeshInstance3D
var _aim_mat: StandardMaterial3D
var is_bot := false
var bot_difficulty := GameManager.BOT_DIFFICULTY_MEDIUM
## Selected value as sent by the UI / match config (may be Baby).
var difficulty_id := GameManager.BOT_DIFFICULTY_MEDIUM
var _baby := false                # Baby handicap layer over the Easy profile
var is_local := false
var is_alive := true
var falls := 0
var last_position := Vector3.ZERO

var cam_yaw := 0.0
var cam_pitch := -0.38
## Cinematic follow lead: the pivot target leans into the player's velocity
## (damped), so the frame anticipates movement instead of trailing rigidly.
var _cam_lead := Vector3.ZERO
var facing_yaw := 0.0
var move_input := Vector2.ZERO
var bot_world_dir := Vector3.ZERO
var jump_requested := false
var push_requested := false
var dash_requested := false
var arm_mode := 0                 # 0 = rubber punch, 1 = grab & pull
var grabbed_by := 0               # peer id currently holding me (pull physics runs on my authority)
var grabbing_id := 0              # peer id I am holding (known on every peer, drives arm length)
var grab_phase := 0               # 0 = being pulled in, 1 = hanging in the holder's hands
var team := 0
var role := 0                     # hide and seek: 0 none, 1 hider, 2 seeker
var hug_timer := 0.0

# --- Floor zone cache (map initialization) ---
var _floor_zone_refs: Array[Node3D] = []        # cached floor zone node refs (rebuilt when map changes)
var _zone_rebuild_stale: bool = true            # force rebuild of floor zone cache if map changed
var _zone_last_scene: Node3D = null             # track current arena scene to detect map change
var _zone_scratch: Dictionary = {}              # reusable scratch dict for influence_at calls (no per-zone alloc)

# --- Magnet carrier cache (efficient collection of relevant magnet carriers) ---
var _magnet_carriers: Array[Node3D] = []       # peer nodes carrying MAGNET_PU
var _magnet_candidates_stale: bool = true      # rebuild magnet carrier list when ownership/powerup state changes
var _zone_ice: bool = false                      # last queried floor zone ice state (no dict allocation)
# "Slippery Floor" arena event is three times stronger than the original
# 0.55 / 0.35 modulation: acceleration drops to one third and the release glide
# to one third, so the floor reads as ice rather than a light handicap.
const SLIPPERY_EVENT_GRIP := 0.183
const SLIPPERY_EVENT_SLIDE := 0.117
var _zone_belt: Vector3 = Vector3.ZERO           # last queried floor zone belt contribution
var _zone_wind: Vector3 = Vector3.ZERO           # last queried floor zone wind contribution
var hug_partner := 0
var hug_victim := false
var camera_delta := Vector2.ZERO
var input_enabled := true

var _move_vel := Vector3.ZERO
var _knockback := Vector3.ZERO
var _stun := 0.0
var _pu_type := -1                   # active power-up (-1 none): 0 speed, 1 boots, 2 shield, 3 fist, 4 magnet
var _pu_time := 0.0
var _pu_aura: MeshInstance3D
var _marker_arrow: MeshInstance3D     # "this is YOU" arrow, local player only
var _marker_t := 0.0
var _push_timer := 0.0
var _arm_total_cd := 1.0
var _dash_timer := 0.0
var _dash_cd := 0.0
var _dash_dir := Vector3.ZERO
var _aim_lock := 0.0
var _coyote := 0.0
var _jump_buffer := 0.0
var _was_on_floor := true
var _footstep_timer := 0.12
var _footstep_variant := false
var _fall_reported := false
var _last_safe_position := Vector3.ZERO
var _has_last_safe_position := false
var _sync_accum := 0.0
var _trauma := 0.0
var _trauma_time := 0.0
var _shake_noise: FastNoiseLite = null
var _fov_tween: Tween = null
var _base_fov := 70.0
var _celebrating := false
var _push_charge := 0.0           # charge (0..1) of the attack that is about to fire
var _key_charge_t := 0.0
var _jump_held := false
var in_water := 0                   # >0 while inside a WaterZone (swimming)
var _race_gap_timer := 0.0
var _vanish_target := Vector3.ZERO
var _vanish_retarget := 0.0
var _auto_jump_cd := 0.0
var _body_bump_report_cd := 0.0
var _body_contact_velocity := Vector3.ZERO
# A short-lived wall contact is used only by the optional, gentle magnet assist.
# It never takes ownership of the stick: tangential input remains player-driven.
var _wall_normal := Vector3.ZERO
var _wall_contact_time := 0.0
var _wall_jump_lock := 0.0

var _bot_path: Array = []
var _bot_path_i := 0
var _bot_idle := false
var _bot_stuck_t := 0.0
var _bot_last_pos := Vector3.ZERO
var _bot_scan_t := 0.0
var _bot_hs_replan_t := 0.0
var _bot_attack_reaction := 0.0
var _bot_attack_pending := false
var _bot_attack_target_id := 0
var _bot_attack_mode := GameConstants.ARM_MODE_PUNCH
var _bot_attack_charge := 0.0
var _bot_hs_memory_position := Vector3.ZERO
var _bot_hs_memory_time := 0.0

var _net_pos := Vector3.ZERO
var _net_yaw := 0.0
var _net_vel := Vector3.ZERO
var _net_received := false
var _net_last_ms := 0

var _bot_timer := 0.0
var _bot_target := Vector3.ZERO
var _bot_jump_timer := 2.0
var _bot_ai_accum := -1.0            # accumulator for time-sliced bot thinking on crowded/low-end matches
var _nameplate_cull_t := 0.0         # throttles the distance test for the world-space tag
var _nameplate_culled := false
var _nameplate_enabled := true

# --- Bot AI staggered scheduling & arena-scoped caches (perf: no SceneTree scans per tick) ---
var _ai_next_target_scan := 0.0        # seconds until the next nearest-enemy refresh (staggered per bot)
var _ai_next_hazard_check := 0.0       # seconds until the next hazard proximity evaluation (staggered per bot)
var _ai_target: Node = null            # cached nearest-enemy reference (reacquired immediately if it becomes invalid)
var _ai_arena: Node = null             # arena the caches below were built for
var _ai_map_info: Dictionary = {}      # cached arena map_info (read-only)
var _ai_hazards: Array[Node3D] = []    # cached hazard marker refs (rebuilt only when the arena changes)
var _ai_cache_built := false           # arena-scoped caches are built (even if empty / no arena yet)

# Aggregate debug statistics (shared across all bots; snapshot via bot_ai_stats()).
static var _ai_stats_window_start := 0     # Time.get_ticks_usec() at the current window's start
static var _ai_stats_decisions := 0        # staggered decision-block executions in the window
static var _ai_stats_target_searches := 0  # _nearest_enemy executions in the window
static var _ai_stats_hazard_checks := 0    # hazard proximity evaluations in the window

var team_ring_enabled := false
var round_manager: Node = null
var touch_controls: Node = null
var land_particles: CPUParticles3D = null
var dash_trail: CPUParticles3D = null
var _pu_cyl: MeshInstance3D = null

@onready var visuals: Node3D = $Character_Visuals
@onready var collision_shape: CollisionShape3D = $CollisionShape3D
@onready var camera_pivot: Node3D = $Camera_Pivot
@onready var spring_arm: SpringArm3D = $Camera_Pivot/Camera_Boom
@onready var camera: Camera3D = $Camera_Pivot/Camera_Boom/Main_Camera
@onready var audio_listener: AudioListener3D = $Camera_Pivot/Camera_Boom/Main_Camera/AudioListener3D
@onready var name_label: Label3D = $NameLabel
var name_plate: Sprite3D
static var _plate_tex_cache: Texture2D = null
static var _plate_font_cache: Font = null


## Optional text accompanies colour/team rings so team identity never depends
## on hue perception alone. This is hidden for ordinary FFA nameplates.
func _display_name() -> String:
	if team_ring_enabled and bool(SettingsManager.get_setting("team_markers")):
		return "%s  [%s]" % [player_name, GameManager.t("team_marker") % (team + 1)]
	return player_name


## Must be called BEFORE the node is added to the tree.
func setup(id: int, pname: String, color_idx: int, bot: bool, detail_idx := -1, difficulty := GameManager.BOT_DIFFICULTY_MEDIUM, p_detail_custom := Color(0.95, 0.30, 0.85), boss_identifier := "") -> void:
	peer_id = id
	player_name = pname
	color_index = color_idx
	detail_color_index = detail_idx
	detail_custom_color = Color(p_detail_custom.r, p_detail_custom.g, p_detail_custom.b, 1.0)
	is_bot = bot
	difficulty_id = GameManager.sanitize_bot_difficulty(int(difficulty))
	_baby = bot and difficulty_id == GameManager.BOT_DIFFICULTY_BABY
	# Baby reuses the Easy brain and adds the handicap multipliers below.
	bot_difficulty = GameManager.BOT_DIFFICULTY_EASY if _baby else difficulty_id
	name = "P%d" % id
	# Bots are simulated by the host, so they belong to peer 1 (their id is only a label).
	set_multiplayer_authority(1 if bot else id)
	# Store the boss identifier for the boss look and boss-specific AI.
	boss_id = boss_identifier


func detail_color_value() -> Color:
	return GameConstants.get_detail_color_for(detail_color_index, detail_custom_color)


## Live lobby update: a name or colour changed while this body already exists.
## Keeps the visible nametag and the character colour in sync without a respawn.
func apply_player_info(pname: String, color_idx: int) -> void:
	player_name = pname
	color_index = color_idx
	if not is_node_ready():
		return
	# Story bosses keep their authored identity; live lobby colour updates only
	# apply to ordinary player characters.
	if not boss_visual.is_empty():
		name_label.text = _display_name()
		return
	var color := GameConstants.get_color(color_index)
	visuals.set_color(color)
	visuals.set_detail_color(detail_color_value())
	if team_ring_enabled:
		visuals.set_team_ring(GameConstants.team_color(team))
	name_label.text = _display_name()
	name_label.modulate = color


func _ready() -> void:
	add_to_group("players")
	is_local = (not is_bot) and is_multiplayer_authority()
	# Resolve a Story-boss look only when the bot id, the Story flag, the match
	# boss id and the single-boss encounter all agree. Everything else keeps the
	# standard contender appearance (including Design custom detail colour).
	boss_visual = BossIdentity.resolve_story_boss(boss_id, is_bot, GameManager.get_match_config())
	var body_color := GameConstants.get_color(color_index)
	var detail_color := detail_color_value()
	var accent_color := GameConstants.DEFAULT_ACCENT_COLOR
	var worn_hat := hat_id
	if not boss_visual.is_empty():
		body_color = boss_visual.get("body", body_color)
		detail_color = boss_visual.get("detail", detail_color)
		accent_color = boss_visual.get("accent", accent_color)
		# Replace the random generic bot hat with the boss kit; player hats and
		# their equip rules are untouched.
		worn_hat = ""
	visuals.build(body_color, detail_color, accent_color)
	visuals.set_local_character(is_local)
	visuals.set_quality(_visual_quality())
	if not boss_visual.is_empty():
		visuals.set_boss_kit(str(boss_visual.get("kit", "")))
	visuals.set_hat(worn_hat)
	name_plate = Sprite3D.new()
	name_plate.name = "NamePlate"
	if _plate_tex_cache == null:
		_plate_tex_cache = load("res://assets/ui/gameplay/player_card_bg.png")
	name_plate.texture = _plate_tex_cache
	# World-sized plate: the nametag scales naturally with the distance to the
	# camera (near = bigger, far = smaller) instead of being pinned to one
	# screen size. 119 px texture * 0.0101 ≈ 1.2 m wide in world units.
	name_plate.pixel_size = 0.0101
	name_plate.fixed_size = false
	name_plate.billboard = 1
	name_plate.no_depth_test = true
	name_plate.render_priority = 0
	name_plate.texture_filter = BaseMaterial3D.TEXTURE_FILTER_LINEAR_WITH_MIPMAPS_ANISOTROPIC
	var plate_lift := maxf(AccessoriesLib.plate_lift(worn_hat), BossIdentity.plate_lift(boss_visual))
	name_plate.position = Vector3(0.0, 2.35 + plate_lift, 0.0)
	add_child(name_plate)
	remove_child(name_label)
	name_plate.add_child(name_label)
	name_label.position = Vector3(0.0, 0.0, 0.015)
	name_label.text = _display_name()
	if _plate_font_cache == null:
		_plate_font_cache = load("res://assets/fonts/game_font.tres")
	name_label.font = _plate_font_cache
	# Task: each nametag carries that player's own selected colour (team modes
	# already fold the team colour into color_index before setup), so identity
	# never falls back to a random or fixed black label.
	name_label.modulate = body_color
	# Long names and optional colour-independent team markers shrink instead of
	# running past the ribbon (MAX_NAME_LENGTH 14 plus a compact [T#] suffix).
	name_label.font_size = clampi(108 - _display_name().length() * 4, 56, 96)
	# World-sized text tracks the ribbon behind it proportionally: the tag
	# keeps one consistent size at any given distance while alive, dead and
	# respawning, and grows/shrinks with the camera as the player moves.
	name_label.fixed_size = false
	name_label.pixel_size = 0.0022
	# A dark outline keeps every player colour readable on the cream ribbon.
	name_label.outline_size = maxi(6, int(name_label.font_size * 0.14))
	name_label.outline_modulate = Color(0.14, 0.08, 0.22)
	# The label used to depth-test against the billboarded card and disappear
	# from certain camera angles, leaving blank white plates above distant
	# players. Draw it after the card, without depth testing.
	name_label.no_depth_test = true
	name_label.render_priority = 2
	name_label.outline_render_priority = 1
	name_label.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	name_label.texture_filter = BaseMaterial3D.TEXTURE_FILTER_LINEAR_WITH_MIPMAPS_ANISOTROPIC
	if team_ring_enabled:
		visuals.set_team_ring(GameConstants.team_color(team))
	# Stagger AI scans so all bots never evaluate on the same frame.
	_ai_next_target_scan = randf_range(0.0, float(BOT_TARGET_SCAN_INTERVALS[bot_difficulty]))
	_ai_next_hazard_check = randf_range(0.0, float(BOT_HAZARD_INTERVALS[bot_difficulty]))
	_nameplate_cull_t = randf_range(0.0, 0.3)
	if is_local:
		_build_local_marker()
	if role == GameConstants.HS_ROLE_HIDER:
		_set_name_tag_visible(false)
	spring_arm.add_excluded_object(get_rid())
	spring_arm.collision_mask = GameConstants.LAYER_WORLD
	camera.current = false
	audio_listener.current = is_local
	floor_snap_length = 0.55           # stay glued to stairs / ramps when walking DOWN (no more tiny falls)
	floor_max_angle = deg_to_rad(52.0)
	floor_constant_speed = true        # same run speed on slopes and ramps
	_net_pos = global_position
	last_position = global_position
	if is_local:
		camera.current = true
		camera_pivot.top_level = true
		_base_fov = camera.fov
		_shake_noise = FastNoiseLite.new()
		_shake_noise.noise_type = FastNoiseLite.TYPE_SIMPLEX_SMOOTH
		_shake_noise.frequency = 1.0
		_shake_noise.fractal_type = FastNoiseLite.FRACTAL_NONE
		touch_controls = get_tree().get_first_node_in_group("touch_controls")
		if touch_controls != null:
			touch_controls.set_role_ui(role)
		_apply_camera_settings()
		if round_manager != null:
			round_manager.knockout_scored.connect(_on_knockout_scored)
	else:
		camera_pivot.visible = false
		# Perf: an invisible bot/remote camera must not pay SpringArm3D's
		# per-physics-tick raycast (31 bots = 31 wasted casts per tick). The
		# pivot transform is still set directly by face_direction() when needed.
		spring_arm.set_physics_process(false)
		camera_pivot.set_physics_process(false)
	# Remote bots also react to live graphics changes (outline budget, shadows),
	# so every body listens. The local-only camera work is guarded inside.
	SettingsManager.settings_changed.connect(_on_setting_changed)
	if _bot_visual_budget():
		visuals.set_shadow_casting(false)
	# Landing particles are created on demand when effects are enabled.


func face_direction(dir: Vector3) -> void:
	var d := Vector3(dir.x, 0.0, dir.z)
	if d.length() < 0.001:
		return
	d = d.normalized()
	facing_yaw = atan2(-d.x, -d.z)
	cam_yaw = facing_yaw
	visuals.rotation.y = facing_yaw
	camera_pivot.rotation.y = cam_yaw
	spring_arm.rotation.x = cam_pitch
	camera_pivot.global_position = global_position + Vector3(0, 1.4, 0)


# ---------------------------------------------------------------------------
# Main loops

func _can_act() -> bool:
	if _celebrating or hug_timer > 0.0:
		return false
	if round_manager != null:
		if int(round_manager.state) != 2: # 2 = PLAYING
			return false
		if round_manager.is_locked(self):
			return false
	return true


func _physics_process(delta: float) -> void:
	# Rebuild magnet carrier list if ownership/powerup state changes
	if _magnet_candidates_stale:
		_magnet_carriers = []
		if round_manager != null:
			for p in round_manager.players.values():
				if p.is_alive and int(p.get("_pu_type")) == MAGNET_PU and is_enemy(p):
					_magnet_carriers.append(p)
		_magnet_candidates_stale = false
	if not is_alive:
		return
	hug_timer = maxf(0.0, hug_timer - delta)
	if is_multiplayer_authority():
		if not _can_act():
			move_input = Vector2.ZERO
			bot_world_dir = Vector3.ZERO
			jump_requested = false
			push_requested = false
			dash_requested = false
			if is_local and touch_controls != null and is_instance_valid(touch_controls):
				touch_controls.consume_jump()
				touch_controls.consume_push()
				touch_controls.consume_charge()
				touch_controls.consume_dash()
				touch_controls.consume_mode()
				camera_delta += touch_controls.consume_camera_delta()
		elif is_bot:
			var ai_interval := _bot_ai_step_interval()
			if ai_interval <= 0.0:
				_dispatch_bot_think(delta)
			else:
				_bot_ai_accum += delta
				if _bot_ai_accum >= ai_interval:
					var step := _bot_ai_accum
					_bot_ai_accum = 0.0
					_dispatch_bot_think(step)
		elif is_local and input_enabled:
			_gather_input()
		_simulate(delta)
		_check_fall()
		_send_sync(delta)
	else:
		_interpolate_remote(delta)
	last_position = global_position


func _process(delta: float) -> void:
	_track_grab_visual()
	_tick_powerup(delta)
	_tick_marker(delta)
	_tick_aim()
	_tick_nameplate_cull(delta)
	if not is_local:
		return
	_update_camera(delta)
	if touch_controls != null and is_instance_valid(touch_controls):
		touch_controls.set_status(_dash_cd / maxf(dash_cooldown, 0.01), _push_timer / maxf(_arm_total_cd, 0.01), arm_mode, grabbing_id == 0 and grabbed_by == 0)


# ---------------------------------------------------------------------------
# Input

## Touch stick coordinates already match the movement Vector2 convention:
## left/up are negative and right/down are positive. Kept as a small public
## conversion point so the non-inverted contract has direct regression coverage.
static func touch_vector_to_move_input(stick: Vector2) -> Vector2:
	return stick


## Keep the useful part of a diagonal wall input instead of turning the stick
## off. Pure forward input stays forward; diagonal input gains a tangential
## component while the small magnet pull maintains contact.
static func wall_magnet_wish(wish: Vector3, normal: Vector3, strength: float) -> Vector3:
	if normal.length_squared() < 0.001 or strength <= 0.0 or wish.length_squared() < 0.001:
		return wish
	var n := normal.normalized()
	if wish.dot(-n) <= 0.05:
		return wish
	var tangent := wish - n * wish.dot(n)
	if tangent.length_squared() < 0.0001:
		return wish
	var blend := clampf(strength, 0.0, 1.0) * 0.55
	return wish.lerp(tangent.normalized() * wish.length(), blend)


func _wall_magnet_strength() -> float:
	if not bool(SettingsManager.get_setting("wall_magnet_enabled")):
		return 0.0
	return clampf(float(SettingsManager.get_setting("wall_magnet_strength")), 0.0, 1.0)


func _gather_input() -> void:
	var touch_jump_held := false
	var input := Vector2.ZERO
	input.x = Input.get_action_strength("move_right") - Input.get_action_strength("move_left")
	input.y = Input.get_action_strength("move_back") - Input.get_action_strength("move_forward")
	if touch_controls != null and is_instance_valid(touch_controls):
		# Screen-touch and Godot's movement Vector2 use the same axis convention:
		# up/forward is negative Y and down/back is positive Y. Preserve it here;
		# negating the touch Y made the original joystick run backwards.
		input += touch_vector_to_move_input(touch_controls.get_move_vector())
		if touch_controls.consume_jump():
			jump_requested = true
		touch_jump_held = touch_controls.is_jump_down()
		var touch_punch: bool = touch_controls.consume_punch()
		var touch_grab: bool = touch_controls.consume_grab()
		if touch_punch:
			# Each circular button carries only its own release and charge. If two
			# fingers release together, Punch is handled now and Grab is discarded
			# for this cooldown rather than altering Punch's request.
			arm_mode = GameConstants.ARM_MODE_PUNCH
			push_requested = true
			_push_charge = touch_controls.consume_punch_charge()
			if touch_grab:
				touch_controls.consume_grab_charge()
		elif touch_grab:
			arm_mode = GameConstants.ARM_MODE_GRAB
			push_requested = true
			_push_charge = touch_controls.consume_grab_charge()
		if touch_controls.consume_dash():
			dash_requested = true
		if touch_controls.consume_mode():
			toggle_arm_mode()
		camera_delta += touch_controls.consume_camera_delta()
	if input.length() > 1.0:
		input = input.normalized()
	move_input = input
	if Input.is_action_just_pressed("jump"):
		jump_requested = true
	_jump_held = touch_jump_held or Input.is_action_pressed("jump")
	var instant := round_manager != null and int(round_manager.mode) == GameConstants.MODE_HIDE
	if Input.is_action_just_pressed("push"):
		_key_charge_t = 0.0
		if instant:
			push_requested = true
	if Input.is_action_pressed("push") and not instant:
		_key_charge_t += get_physics_process_delta_time()
	if Input.is_action_just_released("push") and not instant:
		push_requested = true
		_push_charge = clampf(_key_charge_t / GameConstants.CHARGE_TIME, 0.0, 1.0)
		_key_charge_t = 0.0
	# No visual charge feedback (animation removed).
	if Input.is_action_just_pressed("dash"):
		dash_requested = true
	if Input.is_action_just_pressed("arm_mode"):
		toggle_arm_mode()
	var key_cam_x := Input.get_action_strength("cam_right") - Input.get_action_strength("cam_left")
	var key_cam_y := Input.get_action_strength("cam_down") - Input.get_action_strength("cam_up")
	camera_delta += Vector2(key_cam_x, key_cam_y) * 9.0


func _update_camera(delta: float) -> void:
	var sens := float(SettingsManager.get_setting("camera_sensitivity")) * 0.0045
	var inv := -1.0 if bool(SettingsManager.get_setting("invert_camera_y")) else 1.0
	cam_yaw -= camera_delta.x * sens
	cam_pitch -= camera_delta.y * sens * inv
	cam_pitch = clampf(cam_pitch, -0.8 if _indoor_camera() else -1.15, 0.3 if _indoor_camera() else 0.45)
	camera_delta = Vector2.ZERO
	# Smooth follow with a cinematic velocity lead (pivot is top-level so it
	# can lag behind the body a little). The lead leans the frame into the
	# movement and follows jumps/falls slightly, damped at a slower rate than
	# the follow itself; reduced motion removes it entirely. User-controlled
	# yaw/pitch stay instant - only the pivot position anticipates.
	var target := global_position + Vector3(0, 1.5, 0)
	# Keep both bodies in frame during the lift/carry instead of looking only at
	# the holder's feet. This is a camera target adjustment, not a physics move.
	if grabbing_id != 0 and grab_phase == 1:
		target.y += 0.65
	elif grabbed_by != 0 and grab_phase == 1:
		target.y += 0.45
	if bool(SettingsManager.get_setting("reduced_motion")):
		_cam_lead = Vector3.ZERO
	else:
		var flat_vel := Vector3(velocity.x, 0.0, velocity.z)
		var desired_lead := flat_vel * 0.22
		desired_lead.y = clampf(-velocity.y * 0.05, -0.35, 0.55)
		if Vector2(desired_lead.x, desired_lead.z).length() > 1.6:
			var flat := Vector2(desired_lead.x, desired_lead.z).normalized() * 1.6
			desired_lead.x = flat.x
			desired_lead.z = flat.y
		_cam_lead = _cam_lead.lerp(desired_lead, 1.0 - exp(-6.0 * delta))
	target += _cam_lead
	camera_pivot.global_position = camera_pivot.global_position.lerp(target, 1.0 - exp(-14.0 * delta))
	camera_pivot.rotation.y = cam_yaw
	spring_arm.rotation.x = cam_pitch
	_update_shake(delta)


## Trauma-driven camera shake. Trauma decays linearly and the offset amplitude
## is trauma squared, so weak hits stay subtle. The FastNoiseLite instance is
## created once in _ready and sampled over time: no random calls, no per-frame
## allocations. Disabled entirely by the "screen_shake" setting.
func _update_shake(delta: float) -> void:
	if _shake_noise == null or _trauma <= 0.0 or not bool(SettingsManager.get_setting("screen_shake")) or bool(SettingsManager.get_setting("reduced_motion")):
		_trauma = 0.0
		camera.h_offset = 0.0
		camera.v_offset = 0.0
		camera.rotation.z = 0.0
		return
	_trauma = maxf(0.0, _trauma - TRAUMA_DECAY * delta)
	_trauma_time += delta
	var amp := _trauma * _trauma
	camera.h_offset = _shake_noise.get_noise_2d(_trauma_time * SHAKE_NOISE_SPEED, 0.0) * amp * TRAUMA_MAX_OFFSET
	camera.v_offset = _shake_noise.get_noise_2d(0.0, _trauma_time * SHAKE_NOISE_SPEED) * amp * TRAUMA_MAX_OFFSET
	camera.rotation.z = deg_to_rad(_shake_noise.get_noise_2d(_trauma_time * SHAKE_ROLL_SPEED, 137.0) * amp * TRAUMA_MAX_ROLL)


## Adds camera trauma (0..1). Amplitude is trauma squared; ignored when the
## screen shake setting is off or when this is not the local player's camera.
func add_trauma(amount: float) -> void:
	if not is_local or amount <= 0.0:
		return
	if not bool(SettingsManager.get_setting("screen_shake")) or bool(SettingsManager.get_setting("reduced_motion")):
		return
	_trauma = clampf(_trauma + amount, 0.0, 1.0)


## Dash FOV kick: 70 -> 78 over 0.08 s, back over 0.3 s. One tween object is
## kept and the previous run is killed before a new kick starts.
func _fov_kick() -> void:
	if not bool(SettingsManager.get_setting("screen_shake")) or bool(SettingsManager.get_setting("reduced_motion")):
		return
	if _fov_tween != null and _fov_tween.is_valid():
		_fov_tween.kill()
	_fov_tween = create_tween()
	_fov_tween.tween_property(camera, "fov", _base_fov + FOV_KICK_DEGREES, FOV_KICK_IN)
	_fov_tween.tween_property(camera, "fov", _base_fov, FOV_KICK_OUT)


## True in hide-and-seek (sealed apartments): shorter, flatter camera.
func _indoor_camera() -> bool:
	return int(GameManager.get_match_config().get("mode", 0)) == GameConstants.MODE_HIDE


func _apply_camera_settings() -> void:
	var dist := clampf(float(SettingsManager.get_setting("camera_distance")), 3.0, 12.0)
	if _indoor_camera():
		dist = minf(dist, 4.6)      # inside a sealed apartment the camera stays close: no ceiling / wall clipping
	spring_arm.spring_length = dist


func _visual_quality() -> int:
	var quality := 1
	match int(SettingsManager.get_setting("graphics_preset")):
		SettingsManager.PRESET_LOW:
			quality = 0
		SettingsManager.PRESET_POTATO:
			quality = 0    # same character detail teardown as LOW
		SettingsManager.PRESET_HIGH:
			quality = 2
		_:
			quality = 1
	# Crowded bot matches below HIGH skip the outline pass on AI bodies only.
	if quality < 2 and _bot_visual_budget():
		quality = 0
	return quality


func _on_setting_changed(key: String, value: Variant) -> void:
	if key == "camera_distance":
		_apply_camera_settings()
	elif key == "graphics_preset":
		# The visual component re-applies the preset on its own. Only bots can
		# differ from the preset (the crowded-match budget), so only they need a
		# second pass here.
		if is_bot:
			visuals.set_quality(_visual_quality())
			visuals.set_shadow_casting(not _bot_visual_budget())
	elif key == "team_markers":
		if is_instance_valid(name_label):
			name_label.text = _display_name()
	elif (key == "screen_shake" and not bool(value)) or (key == "reduced_motion" and bool(value)):
		_trauma = 0.0
		camera.h_offset = 0.0
		camera.v_offset = 0.0
		camera.rotation.z = 0.0
		if _fov_tween != null and _fov_tween.is_valid():
			_fov_tween.kill()
		camera.fov = _base_fov


# ---------------------------------------------------------------------------
# Simulation (authority only)

func _simulate(delta: float) -> void:
	var on_floor := is_on_floor()
	_push_timer = maxf(0.0, _push_timer - delta)
	_body_bump_report_cd = maxf(0.0, _body_bump_report_cd - delta)
	var arena_event := int(round_manager.current_event) if round_manager != null else 0
	var dash_cooldown_rate := 1.45 if arena_event == 4 else 1.0
	_dash_cd = maxf(0.0, _dash_cd - delta * dash_cooldown_rate)
	_aim_lock = maxf(0.0, _aim_lock - delta)
	_auto_jump_cd = maxf(0.0, _auto_jump_cd - delta)
	_wall_contact_time = maxf(0.0, _wall_contact_time - delta)
	_wall_jump_lock = maxf(0.0, _wall_jump_lock - delta)
	_stun = maxf(0.0, _stun - delta)
	if grabbed_by != 0 and grab_phase == 1:
		_simulate_carried(delta)
		return
	if hug_timer > 0.0:
		_simulate_hug(delta)
		return
	if on_floor:
		_coyote = coyote_time
	else:
		_coyote = maxf(0.0, _coyote - delta)
	if jump_requested:
		_jump_buffer = jump_buffer_time
		jump_requested = false
	else:
		_jump_buffer = maxf(0.0, _jump_buffer - delta)

	# Desired movement direction
	var wish := Vector3.ZERO
	if is_bot:
		wish = bot_world_dir
	elif not _celebrating:
		var forward := -camera_pivot.global_transform.basis.z
		forward.y = 0.0
		forward = forward.normalized()
		var right := camera_pivot.global_transform.basis.x
		right.y = 0.0
		right = right.normalized()
		wish = right * move_input.x + forward * (-move_input.y)
	if round_manager != null and int(round_manager.state) != 2:
		wish = Vector3.ZERO
		dash_requested = false
		push_requested = false
	if not on_floor and _wall_contact_time > 0.0 and _wall_jump_lock <= 0.0 \
			and _stun <= 0.0 and grabbed_by == 0 and grabbing_id == 0:
		wish = wall_magnet_wish(wish, _wall_normal, _wall_magnet_strength())
	var mag := minf(wish.length(), 1.0)
	var speed_scale := 1.15 if arena_event == 2 else 1.0
	if _pu_type == 0 and _pu_time > 0.0:
		speed_scale *= 1.20
	var acceleration_scale := SLIPPERY_EVENT_GRIP if arena_event == 3 else 1.0
	var deceleration_scale := SLIPPERY_EVENT_SLIDE if arena_event == 3 else 1.0
	# Floor zones: values are accumulated into member vars by _query_zones (no dict allocation).
	_query_zones(on_floor)
	if _zone_ice:
		acceleration_scale *= 0.16          # ice: slow to start and very slow to stop
		deceleration_scale *= 0.05
	var control := 1.0 if _stun <= 0.0 else 0.25
	var target := Vector3.ZERO
	if mag > 0.01:
		var carry := GameConstants.GRAB_CARRY_SPEED if (grabbing_id != 0 and grab_phase == 1) else 1.0
		target = wish.normalized() * run_speed * speed_scale * mag * control * carry * (0.72 if in_water > 0 else 1.0)
	var rate := (acceleration * acceleration_scale) if mag > 0.01 else (deceleration * deceleration_scale)
	if not on_floor:
		rate *= air_control
	_move_vel = _move_vel.move_toward(target, rate * delta)

	# Dash: short, powerful directional burst that overrides normal run speed.
	if dash_requested:
		dash_requested = false
		_try_dash(wish)
	if _dash_timer > 0.0:
		_dash_timer -= delta
		if _dash_timer <= 0.0 and dash_trail != null and is_instance_valid(dash_trail):
			dash_trail.emitting = false
		_move_vel = _dash_dir * dash_speed

	# While carrying, movement turns the body toward travel. Standing still keeps the
	# last body facing: the hand and the throw follow the BODY, never the camera stick.
	if grabbing_id != 0 and is_local:
		if mag > 0.05:
			facing_yaw = atan2(-wish.x, -wish.z)
	elif mag > 0.05 and _aim_lock <= 0.0 and grabbing_id == 0 and _dash_timer <= 0.0:
		facing_yaw = atan2(-wish.x, -wish.z)
	if grabbing_id != 0 and is_local:
		visuals.rotation.y = facing_yaw
	else:
		visuals.rotation.y = lerp_angle(visuals.rotation.y, facing_yaw, 1.0 - exp(-14.0 * delta))

	# Gravity
	var gravity_scale := 0.72 if arena_event == 1 else 1.0
	var wall_stick := not on_floor and _wall_contact_time > 0.0 and _wall_jump_lock <= 0.0 \
		and _wall_magnet_strength() > 0.0 and _stun <= 0.0 and grabbed_by == 0 and grabbing_id == 0
	if wall_stick:
		# A small reduction in fall speed is enough to feel attached; it is not a
		# hover or an automatic climb, and the player can always jump away.
		gravity_scale *= 0.82
	var jump_scale := 1.10 if arena_event == 1 else 1.0
	if _pu_type == 1 and _pu_time > 0.0:
		jump_scale *= 1.28
	if in_water > 0:
		# Swimming: buoyant. Holding Jump swims up, otherwise the character sinks slowly.
		var swim_up := _jump_held or _jump_buffer > 0.0
		# Floats chest-deep by itself (no button needed); Jump swims up to climb out.
		var float_y := _water_surface_y() - 1.1
		var vy_target := 4.5 if swim_up else clampf((float_y - global_position.y) * 2.5, -2.5, 2.2)
		velocity.y = move_toward(velocity.y, vy_target, 26.0 * delta)
		if swim_up:
			_jump_buffer = 0.0              # swimming up must not also fire a ground jump
	elif not on_floor:
		var fall_mult := FALL_GRAVITY_MULT if velocity.y < 0.0 else 1.0
		# Dash never weakens gravity: airborne bursts keep normal jump/fall weight.
		velocity.y = maxf(velocity.y - gravity * gravity_scale * fall_mult * delta, -max_fall_speed)


	# Jump (buffered + coyote time, never repeats mid-air). A wall jump is an
	# explicit detach with a small outward push, not an automatic climb.
	var wall_jump := _jump_buffer > 0.0 and not on_floor and _wall_contact_time > 0.0 \
		and _wall_jump_lock <= 0.0 and _wall_normal.length_squared() > 0.25 \
		and _wall_magnet_strength() > 0.0 and _stun <= 0.0 and grabbed_by == 0 and grabbing_id == 0
	if _jump_buffer > 0.0 and (wall_jump or on_floor or _coyote > 0.0) and not _celebrating:
		velocity.y = jump_velocity * jump_scale * (0.90 if wall_jump else 1.0)
		if wall_jump:
			_knockback += _wall_normal * 4.2
			_wall_contact_time = 0.0
			_wall_jump_lock = 0.30
		_jump_buffer = 0.0
		_coyote = 0.0
		on_floor = false
		if is_local:
			jump_performed.emit()
		AudioManager.play_character("jump", 0.06, 0.0 if is_local else -10.0)
		if grabbed_by != 0:
			_report_escape()   # jumping out of a grab is legitimate counterplay

	# Being pulled in (phase 0): applied here, on the held player's own authority, so it never fights the owner's input.
	# The hook also cuts the victim's running control, otherwise a sprinting target can
	# outrun the pull and the grab times out before it ever reaches the hand.
	var pull_control := 1.0
	if grabbed_by != 0 and grab_phase == 0:
		var holder: Node = null
		if round_manager != null:
			holder = round_manager.players.get(grabbed_by)
		if holder != null and is_instance_valid(holder) and holder.is_alive:
			var to_holder: Vector3 = holder.global_position - global_position
			to_holder.y = 0.0
			if to_holder.length() > GameConstants.GRAB_HOLD_DISTANCE * 0.8:
				_knockback = _knockback.lerp(to_holder.normalized() * GameConstants.GRAB_PULL_SPEED, 1.0 - exp(-10.0 * delta))
				pull_control = GameConstants.GRAB_PULL_CONTROL
		else:
			grabbed_by = 0

	# Knockback decays faster on the ground
	var decay := 7.0 if on_floor else 2.2
	if _zone_ice:
		decay = 1.4                              # knockback keeps sliding on ice
	_knockback = _knockback.lerp(Vector3.ZERO, 1.0 - exp(-decay * delta))
	if _knockback.length() < 0.05:
		_knockback = Vector3.ZERO

	var zone_push: Vector3 = _zone_belt + _zone_wind
	var water_flow := _water_flow() if in_water > 0 else Vector3.ZERO
	var wall_pull := Vector3.ZERO
	if wall_stick:
		# Deliberately below normal run speed: the wall helps, but never steals
		# steering or pulls the player through a ledge.
		wall_pull = -_wall_normal * _wall_magnet_strength() * 0.65
	velocity.x = _move_vel.x * pull_control + _knockback.x + zone_push.x + water_flow.x + wall_pull.x
	velocity.z = _move_vel.z * pull_control + _knockback.z + zone_push.z + water_flow.z + wall_pull.z
	_step_assist(delta, on_floor)
	var landing_speed := maxf(-velocity.y, 0.0)
	_body_contact_velocity = velocity
	move_and_slide()
	_report_body_contacts()
	_body_contact_velocity = Vector3.ZERO
	_capture_wall_contact(wish)
	if is_on_floor() and global_position.y > GameConstants.FALL_Y + 1.0:
		_last_safe_position = global_position
		_has_last_safe_position = true

	var now_floor := is_on_floor()
	if now_floor and not _was_on_floor:
		_on_landed(landing_speed)
		_apply_trampoline_bounce(landing_speed)
	_update_footsteps(delta, now_floor)
	_was_on_floor = now_floor

	if push_requested:
		push_requested = false
		_try_attack()

	_update_authority_anim(now_floor)


## Height (m) of the ledge in front of the character, or -1.0 when there is none.
## `probe` is the horizontal step we want to take, `max_lift` how high we may climb.
func _ledge_rise(probe: Vector3, max_lift: float) -> float:
	var xf := global_transform
	if test_move(xf, Vector3.UP * max_lift):
		return -1.0                         # a ceiling is in the way
	var up_xf := xf.translated(Vector3.UP * max_lift)
	if test_move(up_xf, probe):
		return -1.0                         # still blocked at that height: it is a wall, not a step
	var hit := KinematicCollision3D.new()
	if not test_move(up_xf.translated(probe), Vector3.DOWN * (max_lift + 0.05), hit):
		return -1.0                         # nothing to stand on (a gap)
	if hit.get_normal().y < 0.7:
		return -1.0
	return maxf(max_lift - hit.get_travel().length(), 0.0)


var _water_zones: Array = []


func enter_water(zone: Node = null) -> void:
	if zone != null and not _water_zones.has(zone):
		_water_zones.append(zone)
	in_water = _water_zones.size()


func exit_water(zone: Node = null) -> void:
	_water_zones.erase(zone)
	in_water = _water_zones.size()


func _water_surface_y() -> float:
	var y := -1000.0
	for z in _water_zones:
		if is_instance_valid(z):
			y = maxf(y, float(z.get("surface_y")))
	return y


func _water_flow() -> Vector3:
	var f := Vector3.ZERO
	for z in _water_zones:
		if is_instance_valid(z):
			f += z.get("flow") as Vector3
	return f


## Report an actual CharacterBody collision, but never decide its result here.
## The host re-checks mode, teams, state, range, speed, approach and cooldown.
func _report_body_contacts() -> void:
	if _body_bump_report_cd > 0.0 or round_manager == null or not is_alive:
		return
	if not round_manager.has_method("is_combat_allowed") or not round_manager.is_combat_allowed():
		return
	if Vector2(_body_contact_velocity.x, _body_contact_velocity.z).length() < GameConstants.BODY_BUMP_MIN_SPEED:
		return
	for i in get_slide_collision_count():
		var hit := get_slide_collision(i)
		var collider := hit.get_collider()
		if collider == null or collider == self:
			continue
		# O(1) collider -> peer lookup instead of scanning every player per hit.
		var target_id: int = round_manager.peer_id_for_node(collider)
		if target_id < 0:
			continue
		var target: Node = round_manager.players.get(target_id)
		if target == collider and round_manager.are_enemies(peer_id, target_id):
			_body_bump_report_cd = GameConstants.BODY_BUMP_COOLDOWN * 0.5
			round_manager.request_body_bump(self, target)
			return


## Light body-contact physics. The synchronized brace/recoil is a dedicated
## shoulder pose, never the punch hit/tumble path.
func apply_body_bump(impulse: Vector3) -> void:
	if not is_alive:
		return
	var horizontal := Vector3(impulse.x, 0.0, impulse.z)
	_knockback += horizontal
	var h := Vector2(_knockback.x, _knockback.z)
	var cap := GameConstants.BODY_BUMP_FORCE * 1.25
	if h.length() > cap:
		h = h.normalized() * cap
		_knockback = Vector3(h.x, 0.0, h.y)
	velocity.y = maxf(velocity.y, 0.0) + clampf(impulse.y, 0.0, GameConstants.BODY_BUMP_LIFT)
	_stun = maxf(_stun, GameConstants.BODY_BUMP_STUN)
	if is_local:
		add_trauma(0.08)
		GameManager.vibrate(12)


func apply_shoulder_contact(impulse: Vector3, bracing: bool) -> void:
	if not is_alive or visuals == null:
		return
	visuals.play_shoulder_contact(impulse, bracing)


## Vanishing-floor bots: stay on tiles that are still solid. Every few tenths of a second the bot stay on tiles that are still solid. Every few tenths of a second the bot
## picks the nearest intact tile (not the one under its feet), runs there and jumps over gaps.
## Harder bots re-plan faster and run at full speed, so the final is genuinely tense.
func _bot_think_vanish(delta: float) -> void:
	_vanish_retarget -= delta
	_race_gap_timer -= delta
	var scale_by := float([0.75, 0.9, 1.0][bot_difficulty])
	if _baby:
		scale_by *= BABY_MOVE_SCALE
	if _vanish_retarget <= 0.0:
		_vanish_retarget = [0.7, 0.45, 0.28][bot_difficulty]
		if _baby:
			_vanish_retarget *= BABY_JUMP_INTERVAL_SCALE
		var best := INF
		var found := false
		for tile in get_tree().get_nodes_in_group("arena_crumble_tiles"):
			if not (tile.has_method("can_be_event_triggered") and tile.can_be_event_triggered()):
				continue
			var d: float = tile.global_position.distance_to(global_position)
			if d < 2.0:
				continue                              # the tile we are standing on is about to go
			# Prefer tiles close to us but away from the map edge, with a little randomness.
			var edge_pen := maxf(0.0, Vector2(tile.global_position.x, tile.global_position.z).length() - 8.0) * 0.8
			var score := d + edge_pen + randf() * 1.5
			if score < best:
				best = score
				_vanish_target = tile.global_position
				found = true
		if not found:
			_vanish_target = Vector3.ZERO
	var to := _vanish_target - global_position
	to.y = 0.0
	bot_world_dir = Vector3.ZERO if to.length() < 0.5 else to.normalized() * scale_by
	if is_on_floor() and _race_gap_timer <= 0.0 and bot_world_dir != Vector3.ZERO:
		_race_gap_timer = 0.1
		var ahead := global_position + bot_world_dir.normalized() * 1.5
		var q := PhysicsRayQueryParameters3D.create(ahead + Vector3.UP * 1.0, ahead + Vector3.DOWN * 2.0)
		q.collision_mask = 1
		if get_world_3d().direct_space_state.intersect_ray(q).is_empty():
			jump_requested = true                     # a hole between us and the target: jump it


## Trampoline keeps its combat rules, but race bots prioritize the route. They
## occasionally take a legal punch opportunity instead of abandoning the race or
## becoming passive targets.
func _bot_race_combat(delta: float) -> void:
	if round_manager == null or int(round_manager.mode) != GameConstants.MODE_TRAMPOLINE:
		return
	if _bot_attack_pending:
		_bot_attack_reaction = maxf(0.0, _bot_attack_reaction - delta)
		if _bot_attack_reaction <= 0.0:
			_bot_finish_attack()
		return
	if _push_timer > 0.0:
		return
	var target := _nearest_enemy()
	if target == null:
		return
	var distance := GameConstants.combat_ground_distance(self, target)
	var charge := randf_range(0.35, 0.75)
	if distance >= GameConstants.arm_range(GameConstants.ARM_MODE_PUNCH, charge) * 0.94:
		return
	var chance := float([0.02, 0.05, 0.10][bot_difficulty])
	if _baby:
		chance *= 0.5
	if randf() >= chance:
		return
	_bot_attack_pending = true
	_bot_attack_target_id = int(target.peer_id)
	_bot_attack_mode = GameConstants.ARM_MODE_PUNCH
	_bot_attack_charge = charge
	_bot_attack_reaction = float(BOT_ATTACK_REACTIONS[bot_difficulty]) * randf_range(0.86, 1.16)


## Race bots: run to the next waypoint, swim up while in water, jump gaps and obstacles.
func _bot_think_race(delta: float) -> void:
	_bot_race_combat(delta)
	_race_gap_timer -= delta
	var goal: Vector3 = round_manager.trampoline_goal_for(self) if int(round_manager.mode) == GameConstants.MODE_TRAMPOLINE else round_manager.race_goal_for(self)
	var to := goal - global_position
	to.y = 0.0
	var scale_by := float([0.8, 0.92, 1.0][bot_difficulty])
	if _baby:
		scale_by *= BABY_MOVE_SCALE
	bot_world_dir = Vector3.ZERO if to.length() < 0.4 else to.normalized() * scale_by
	_jump_held = false                            # swimmers float by themselves; ledges are climbed by _step_assist
	# Parkour waypoints carry height. A horizontal-only bot would walk into the
	# first climb block forever, so request a jump when the next pad is above us.
	if int(round_manager.mode) == GameConstants.MODE_TRAMPOLINE and is_on_floor() \
			and goal.y > global_position.y + 0.45 and _race_gap_timer <= 0.0:
		jump_requested = true
		_race_gap_timer = 0.18
	if is_on_floor() and _race_gap_timer <= 0.0 and bot_world_dir != Vector3.ZERO:
		_race_gap_timer = 0.12
		var space := get_world_3d().direct_space_state
		var ahead := global_position + bot_world_dir.normalized() * 1.7
		var q := PhysicsRayQueryParameters3D.create(ahead + Vector3.UP * 1.0, ahead + Vector3.DOWN * 2.5)
		q.collision_mask = 1
		if space.intersect_ray(q).is_empty():
			jump_requested = true                 # nothing to stand on ahead: jump the gap
		elif randf() < 0.02:
			jump_requested = true                 # hop now and then to dodge sweepers


func _auto_jump_enabled() -> bool:
	return bool(SettingsManager.get_setting("auto_jump"))


## Stairs, curbs and ledges. Runs right before move_and_slide() on the simulating peer.
##  - on the floor and blocked by something <= STEP_HEIGHT: walk up it, no jump needed
##  - on the floor and blocked by something that is clearly jumpable (sofa, table, crate):
##    jump automatically (setting "auto_jump")
##  - in the air with the feet just under a ledge: pull the character up onto it
## Never runs while stunned or flying from a punch, so knockbacks still push players off edges.
func _step_assist(delta: float, on_floor: bool) -> void:
	if _stun > 0.0 or _knockback.length() > 5.0 or grabbed_by != 0 or _celebrating:
		return
	var h := Vector3(velocity.x, 0.0, velocity.z)
	if h.length() < 1.0:
		return
	var probe := h.normalized() * maxf(h.length() * delta * 1.5, 0.22)
	if not test_move(global_transform, probe):
		return
	if in_water > 0:
		# Climb out of the water onto docks / islands up to 1.3 m above the swimmer.
		var wr := _ledge_rise(probe, 1.3)
		if wr > 0.01:
			global_position.y += wr + 0.015
			velocity.y = maxf(velocity.y, 0.0)
		return
	if on_floor:
		var rise := _ledge_rise(probe, STEP_HEIGHT)
		if rise > 0.01:
			global_position.y += rise + 0.015
			velocity.y = maxf(velocity.y, 0.0)
			return
		if is_local and not is_bot and _auto_jump_cd <= 0.0 and move_input.length() > 0.5 and _auto_jump_enabled() and not _celebrating:
			var jr := _ledge_rise(probe, AUTO_JUMP_MAX_HEIGHT)
			if jr > STEP_HEIGHT * 0.9:
				_jump_buffer = jump_buffer_time
				_auto_jump_cd = AUTO_JUMP_COOLDOWN
	elif velocity.y < 3.0 and velocity.y > -9.0:
		var up := _ledge_rise(probe, LEDGE_ASSIST_HEIGHT)
		if up > 0.01:
			global_position.y += up + 0.015
			velocity.y = maxf(velocity.y, 0.0)


## Hanging in somebody's hands: follow the holder (kinematic, no collisions) until the host releases us.
func _simulate_carried(delta: float) -> void:
	_push_timer = maxf(0.0, _push_timer - delta)
	jump_requested = false
	dash_requested = false
	# Mash punch to struggle free; the host counts taps within a short time window.
	if push_requested:
		push_requested = false
		_push_charge = 0.0
		if is_local:
			_report_escape(false)
	var holder: Node = null
	if round_manager != null:
		holder = round_manager.players.get(grabbed_by)
	if holder == null or not is_instance_valid(holder) or not holder.is_alive:
		grabbed_by = 0
		grab_phase = 0
		collision_shape.set_deferred("disabled", false)
		return
	var yaw: float = holder.visuals.rotation.y
	# CARRY FIX: place the carried player's centre at the overhead hold position.
	# get_grab_overhead_position() returns a point ~2.5 m above the holder's feet,
	# above their head and slightly forward.  This is where the actual hand aims
	# when carry_controlled is true, so the visible hand and the body match.
	var overhead: Vector3
	if holder.visuals.has_method("get_grab_overhead_position"):
		overhead = holder.visuals.get_grab_overhead_position()
	else:
		# Fallback: reconstruct CARRY_OVERHEAD_OFFSET manually.
		var fwd_fb := Vector3(-sin(yaw), 0.0, -cos(yaw))
		var right_fb := Vector3(cos(yaw), 0.0, -sin(yaw))
		overhead = holder.global_position + fwd_fb * 0.12 + Vector3.UP * 2.55 + right_fb * 0.04
	# The animator's carry anchor already follows the lift curve, but scene-tree
	# ordering can expose the new phase one frame before that curve is sampled.
	# Bound root motion so the victim never visibly/physically teleports upward.
	var carry_distance := global_position.distance_to(overhead)
	if carry_distance > 6.0:
		# Recovery for a genuinely desynchronised/respawned holder.
		global_position = overhead
	else:
		global_position = global_position.move_toward(overhead, GameConstants.GRAB_CARRY_FOLLOW_SPEED * delta)
	velocity = Vector3.ZERO
	_move_vel = Vector3.ZERO
	_knockback = Vector3.ZERO
	facing_yaw = yaw
	visuals.rotation.y = facing_yaw
	visuals.set_move_speed(0.0)


## Hug: the seeker stands still, the caught hider is anchored in front of the seeker.
func _simulate_hug(delta: float) -> void:
	var partner: Node = null
	if round_manager != null:
		partner = round_manager.players.get(hug_partner)
	if hug_victim and partner != null and is_instance_valid(partner):
		var yaw: float = partner.visuals.rotation.y
		var fwd := Vector3(-sin(yaw), 0.0, -cos(yaw))
		global_position = partner.global_position + fwd * 0.95
		velocity = Vector3.ZERO
		facing_yaw = yaw + PI
		visuals.rotation.y = facing_yaw
		return
	_move_vel = Vector3.ZERO
	velocity.x = 0.0
	velocity.z = 0.0
	if not is_on_floor():
		velocity.y = maxf(velocity.y - gravity * delta, -max_fall_speed)
	move_and_slide()


func _update_authority_anim(on_floor: bool) -> void:
	# Animation removed: movement-core only.
	visuals.set_move_speed(Vector2(velocity.x, velocity.z).length())



func _update_footsteps(delta: float, grounded: bool) -> void:
	# Only locally simulated characters (and host-simulated bots) emit steps on this device.
	if not grounded or (not is_local and not is_bot) or _celebrating:
		_footstep_timer = minf(_footstep_timer, 0.10)
		return
	var horizontal_speed := Vector2(velocity.x, velocity.z).length()
	if horizontal_speed < 1.35:
		_footstep_timer = minf(_footstep_timer, 0.10)
		return
	_footstep_timer -= delta
	if _footstep_timer <= 0.0:
		var step_name := "footstep_a" if not _footstep_variant else "footstep_b"
		_footstep_variant = not _footstep_variant
		AudioManager.play_character(step_name, 0.025, -5.0)
		_footstep_timer = clampf(0.43 - horizontal_speed * 0.012, 0.28, 0.42)


func _apply_trampoline_bounce(landing_speed: float) -> void:
	if round_manager == null or int(round_manager.mode) != GameConstants.MODE_TRAMPOLINE:
		return
	if not is_multiplayer_authority() or get_slide_collision_count() <= 0:
		return
	for i in get_slide_collision_count():
		var collision := get_slide_collision(i)
		if collision.get_normal().y < 0.55:
			continue
		var collider := collision.get_collider()
		if collider is Node and collider.is_in_group("trampoline_surfaces"):
			var base_strength := float(collider.get_meta("bounce_strength", 15.0))
			var impact_bonus := clampf(landing_speed * 0.12, 0.0, 2.0)
			velocity.y = clampf(maxf(base_strength, landing_speed * 1.15) + impact_bonus, 13.0, 19.0)
			_coyote = 0.0
			_jump_buffer = 0.0
			if is_local:
				AudioManager.play_character("jump", 0.1, -2.0)
			return

func _on_landed(landing_speed := 0.0) -> void:
	# Animation removed: movement-core only.
	AudioManager.play_character("land", 0.08, -4.0 if is_local else -14.0)
	if is_local and landing_speed >= TRAUMA_LAND_SPEED:
		add_trauma(0.15)
	if bool(SettingsManager.get_setting("effects")):
		if land_particles == null:
			_setup_particles()
		land_particles.restart()
		if dash_trail != null:
			dash_trail.direction = (-_dash_dir * 0.7 + Vector3(0, 0.55, 0)).normalized()
			dash_trail.emitting = true


## Record only a vertical wall that the player is deliberately moving into.
## Floor/ceiling contacts, knockback and water never become a magnet state.
func _capture_wall_contact(wish: Vector3) -> void:
	if _wall_jump_lock > 0.0 or is_on_floor() or in_water > 0 or _stun > 0.0 \
			or grabbed_by != 0 or grabbing_id != 0 \
			or _knockback.length() > 5.0 or _wall_magnet_strength() <= 0.0:
		_wall_contact_time = 0.0
		_wall_normal = Vector3.ZERO
		return
	for i in get_slide_collision_count():
		var collision := get_slide_collision(i)
		var normal := collision.get_normal()
		if absf(normal.y) > 0.35:
			continue
		normal.y = 0.0
		if normal.length_squared() < 0.001:
			continue
		normal = normal.normalized()
		if wish.length_squared() < 0.01 or wish.dot(-normal) < 0.08:
			continue
		_wall_normal = normal
		_wall_contact_time = 0.12
		return
	_wall_contact_time = 0.0
	_wall_normal = Vector3.ZERO


func _check_fall() -> void:
	if global_position.y < GameConstants.FALL_Y and not _fall_reported:
		_fall_reported = true
		if round_manager != null:
			round_manager.report_fall(self)
		elif is_multiplayer_authority():
			# A preview/standalone body must never fall forever when no round
			# manager exists to process the report. Normal matches use the host.
			var recovery := _last_safe_position if _has_last_safe_position else Vector3(0, 1, 0)
			respawn(recovery)


# ---------------------------------------------------------------------------
# Dash

func _try_dash(wish: Vector3) -> void:
	if _dash_cd > 0.0 or _celebrating or _stun > 0.3 or _dash_timer > 0.0:
		if is_local and touch_controls != null and is_instance_valid(touch_controls):
			touch_controls.flash_denied("dash")
		return
	var d := Vector3(wish.x, 0.0, wish.z)
	if d.length() < 0.15:
		d = Vector3(-sin(facing_yaw), 0.0, -cos(facing_yaw))
	_dash_dir = d.normalized()
	facing_yaw = atan2(-_dash_dir.x, -_dash_dir.z)
	visuals.rotation.y = facing_yaw
	_dash_timer = dash_time
	_dash_cd = dash_cooldown
	# Animation removed: movement-core only.
	AudioManager.play_character("push", 0.1, 2.0 if is_local else -8.0)
	if bool(SettingsManager.get_setting("effects")):
		if land_particles == null:
			_setup_particles()
		land_particles.restart()
		_spawn_ability_cylinder(global_position + Vector3(0, 0.12, 0), Color(0.45, 0.9, 1.0), 1.7, 2.2, 0.45)
		_spawn_burst(global_position + Vector3(0, 0.8, 0), Color(0.5, 0.9, 1.0, 0.95), 6 if _visual_quality() == 0 else 16, 6.0, _dash_dir)
	if is_local:
		GameManager.vibrate(30)
		_fov_kick()
	if grabbed_by != 0:
		_report_escape()


func _report_escape(instant := true) -> void:
	if grabbed_by == 0 or round_manager == null:
		return
	round_manager.request_escape(self, instant)


# ---------------------------------------------------------------------------
# Physical hand reach: the host validates attacks while the pose rig moves the
# selected original hand through its connected arm bones.

func toggle_arm_mode() -> void:
	if grabbing_id != 0 or grabbed_by != 0:
		arm_mode = GameConstants.ARM_MODE_PUNCH
		return
	arm_mode = 1 - arm_mode
	AudioManager.play_ui("click", 0.0)


func get_arm_range() -> float:
	return GameConstants.arm_range(arm_mode, 1.0)


func _try_attack() -> void:
	if grabbed_by != 0:
		_push_charge = 0.0
		if is_local:
			_report_escape(false)
		return
	if grabbing_id != 0 and grab_phase == 0:
		_push_charge = 0.0
		if is_local and touch_controls != null and is_instance_valid(touch_controls):
			touch_controls.flash_denied("attack")
		return
	if round_manager != null and int(round_manager.mode) == GameConstants.MODE_HIDE:
		_try_catch() # Hide keeps its non-damaging catch/hug interaction.
		return
	if round_manager != null and round_manager.has_method("is_combat_allowed") and not round_manager.is_combat_allowed():
		_push_charge = 0.0
		if is_local and touch_controls != null and is_instance_valid(touch_controls):
			touch_controls.flash_denied("attack")
		return
	var charge := clampf(_push_charge, 0.0, 1.0)
	_push_charge = 0.0
	if _push_timer > 0.0 or _celebrating or _stun > 0.3 or hug_timer > 0.0:
		if is_local and touch_controls != null and is_instance_valid(touch_controls):
			touch_controls.flash_denied("attack")
		return
	var carrying := grabbing_id != 0 and grab_phase == 1
	var attack_mode := GameConstants.ARM_MODE_PUNCH if carrying else arm_mode
	var grab := attack_mode == GameConstants.ARM_MODE_GRAB
	var rng := GameConstants.arm_range(attack_mode, charge)
	_arm_total_cd = GameConstants.arm_cooldown(attack_mode, charge)
	_push_timer = _arm_total_cd          # a miss still costs the full cooldown
	if is_local:
		attack_performed.emit()
	# The arm follows the character's BODY facing (yaw only), never the camera /
	# joystick.  The body turns from movement or toward a valid aim-assist target,
	# and the hand target keeps the holder's chest height so the arm never pitches.
	var aim_yaw := facing_yaw
	var dir_flat := Vector3(-sin(aim_yaw), 0.0, -cos(aim_yaw))
	var length := rng
	var tid := 0
	var target: Node = round_manager.players.get(grabbing_id) if carrying and round_manager != null else _find_arm_target(rng, aim_yaw)
	var hand_target := global_position + dir_flat * length + Vector3.UP * 1.15
	if target != null:
		tid = target.peer_id
		if not carrying:
			var flat: Vector3 = target.global_position - global_position
			flat.y = 0.0
			if flat.length() > 0.01:
				dir_flat = flat.normalized()
				facing_yaw = atan2(-dir_flat.x, -dir_flat.z)   # turn the body onto the target, yaw only
			# Use physics-root distance: animated running limbs and squash/lean poses
			# never change attack eligibility or the rubber-arm reach.
			length = clampf(GameConstants.combat_ground_distance(self, target) - GameConstants.ARM_TARGET_RADIUS, 0.8, rng)
			hand_target = global_position + dir_flat * length + Vector3.UP * 1.15
		else:
			hand_target = target.global_position + Vector3.UP * 1.0
	visuals.rotation.y = facing_yaw        # the hand and the body point the same way
	_aim_lock = 0.35
	if carrying:
		visuals.play_throw()
	elif grab:
		visuals.play_grab(hand_target, true)
	else:
		visuals.play_punch(hand_target, true, charge)
	AudioManager.play_character("push", 0.08, 0.0 if is_local else -10.0)
	if bool(SettingsManager.get_setting("effects")) and (is_local or _visual_quality() > 0):
		var atk_color := Color(1.0, 0.45, 0.75) if (grab or carrying) else Color(1.0, 0.85, 0.3)
		_spawn_ability_cylinder(Vector3(hand_target.x, global_position.y + 0.12, hand_target.z), atk_color, 1.35 if (grab or carrying) else 1.1, 1.9, 0.42)
		_spawn_burst(hand_target, Color(atk_color.r, atk_color.g, atk_color.b, 0.95), 5 if _visual_quality() == 0 else 12, 5.0, dir_flat)
	if is_local:
		GameManager.vibrate(int(20.0 + 40.0 * charge))
	if NetworkManager.online and is_multiplayer_authority():
		_arm_fx.rpc(1 if grab else 0, length, facing_yaw, hand_target, carrying)
	if round_manager != null:
		round_manager.request_arm(self, attack_mode, tid, dir_flat, charge)
	elif is_local and not carrying and not grab and is_instance_valid(target):
		practice_punch_targeted.emit(target, dir_flat, charge)


## Hide and seek: the seeker tries to catch a hider in front of him (no charge, instant).
func _try_catch() -> void:
	if role != GameConstants.HS_ROLE_SEEKER or _push_timer > 0.0 or hug_timer > 0.0 or _celebrating:
		if is_local and touch_controls != null and is_instance_valid(touch_controls):
			touch_controls.flash_denied("attack")
		return
	_arm_total_cd = GameConstants.HS_CATCH_COOLDOWN
	_push_timer = _arm_total_cd
	var facing := Vector3(-sin(facing_yaw), 0.0, -cos(facing_yaw))
	var best: Node = null
	var best_score := INF
	for p in get_tree().get_nodes_in_group("players"):
		if p == self or not p.is_alive or p.role != GameConstants.HS_ROLE_HIDER:
			continue
		var to: Vector3 = p.global_position - global_position
		to.y = 0.0
		var d := GameConstants.combat_ground_distance(self, p)
		if d > GameConstants.HS_CATCH_RANGE or d < 0.001:
			continue
		# Distance-first prune: a target that cannot beat the current best does
		# not need a facing check or LOS raycasts (selection order unchanged).
		if d >= best_score:
			continue
		if facing.dot(to / d) < 0.05 or not _has_line_of_sight(p):
			continue
		best_score = d
		best = p
	var tid := 0
	if best != null:
		var flat: Vector3 = best.global_position - global_position
		flat.y = 0.0
		facing_yaw = atan2(-flat.x, -flat.z)
		tid = best.peer_id
	visuals.rotation.y = facing_yaw
	_aim_lock = 0.3
	# Animation removed: movement-core only.
	AudioManager.play_character("push", 0.08, -4.0 if is_local else -12.0)
	if tid != 0 and round_manager != null:
		round_manager.request_catch(self, tid)


## Cosmetic only: lets other peers play the same stretch animation. The effect itself is decided by the host.
@rpc("authority", "call_remote", "reliable")
func _arm_fx(mode: int, length: float, yaw: float, hand_target: Vector3, throwing := false) -> void:
	if not is_inside_tree() or visuals == null:
		return
	_net_yaw = yaw
	visuals.rotation.y = yaw
	if bool(SettingsManager.get_setting("effects")) and _visual_quality() > 0:
		var fx_color := Color(1.0, 0.45, 0.75) if (mode == GameConstants.ARM_MODE_GRAB or throwing) else Color(1.0, 0.85, 0.3)
		_spawn_ability_cylinder(Vector3(hand_target.x, global_position.y + 0.12, hand_target.z), fx_color, 1.25, 1.9, 0.42)
		_spawn_burst(hand_target, Color(fx_color.r, fx_color.g, fx_color.b, 0.95), 10, 5.0, Vector3(-sin(yaw), 0, -cos(yaw)))
	if throwing:
		visuals.play_throw()
		return
	if mode == GameConstants.ARM_MODE_GRAB:
		visuals.play_grab(hand_target, true)
	else:
		visuals.play_punch(hand_target, true, 0.5)


func _find_arm_target(rng: float, aim_yaw := NAN) -> Node:
	var best: Node = null
	var best_score := INF
	var yaw := facing_yaw if is_nan(aim_yaw) else aim_yaw
	var facing := Vector3(-sin(yaw), 0.0, -cos(yaw))
	var reach := rng + GameConstants.ARM_LENIENCE   # same lenience the host applies
	for p in (round_manager.players.values() if round_manager != null else get_tree().get_nodes_in_group("players")):
		if p == self or not p.is_alive or not is_enemy(p):
			continue
		var to: Vector3 = p.global_position - global_position
		if absf(to.y) > GameConstants.ARM_VERTICAL_REACH:
			continue
		to.y = 0.0
		var d := to.length()
		var surface_distance := maxf(d - GameConstants.ARM_TARGET_RADIUS, 0.0)
		if surface_distance > reach or d < 0.001:
			continue
		var dot := facing.dot(to / d)
		if dot < 0.2:                       # wider cone: far targets at the screen edge are valid
			continue
		# Score before the LOS raycasts; a worse score cannot win, so its
		# visibility never changes the selected target (strict-order tie).
		var score := surface_distance * (2.0 - dot) # prefer close, centered body contacts
		if score >= best_score:
			continue
		if not _has_line_of_sight(p):
			continue
		best_score = score
		best = p
	return best


func is_enemy(other: Node) -> bool:
	if round_manager != null:
		return round_manager.are_enemies(peer_id, other.peer_id)
	return true


func _has_line_of_sight(other: Node3D) -> bool:
	var space := get_world_3d().direct_space_state
	if space == null:
		return true
	for height in [0.2, 0.8, 1.4]:
		var offset := Vector3(0, height, 0)
		var q := PhysicsRayQueryParameters3D.create(global_position + offset, other.global_position + offset, GameConstants.LAYER_WORLD)
		if space.intersect_ray(q).is_empty():
			return true
	return false


## Animation removed: movement-core only.
func _track_grab_visual() -> void:
	if grabbing_id == 0 or grab_phase != 0 or round_manager == null:
		return
	var t: Node = round_manager.players.get(grabbing_id)
	if t == null or not is_instance_valid(t):
		return


## Host -> everyone (via round_manager): I started / stopped holding `holding`, or I am (no longer) held by `held_by`.
## phase 0 = the arm is pulling, phase 1 = the victim hangs in the holder's hands (2 s), then it is dropped.
func set_grab_links(holding: int, held_by: int, phase := 0) -> void:
	var was_holding := grabbing_id
	var old_holder := grabbed_by
	var was_hanging := grabbed_by != 0 and grab_phase == 1
	grabbing_id = holding
	grabbed_by = held_by
	grab_phase = phase
	visuals.on_grab_links(holding, held_by, phase)
	if round_manager != null:
		var held_target: Node = round_manager.players.get(holding) if holding != 0 else null
		var old_target: Node = round_manager.players.get(was_holding) if was_holding != 0 else null
		if held_target != null and held_target.visuals != null:
			if phase == 1:
				pass
		if old_target != null and old_target.visuals != null and old_target != held_target:
			if old_target.visuals.has_method("clear_grab_tether"):
				pass
	if holding != 0 or held_by != 0:
		# A successful grab switches the attack button to punch/throw (or escape).
		arm_mode = GameConstants.ARM_MODE_PUNCH
	if holding != 0:
		if phase == 1:
			_push_timer = 0.0
		# Animation removed: movement-core only.
	elif was_holding != 0:
		# Animation removed: movement-core only.
		pass
	var hanging_now := held_by != 0 and phase == 1
	# Animation removed: movement-core only.
	if hanging_now:
		collision_shape.set_deferred("disabled", true)
	elif was_hanging:
		if is_alive:
			collision_shape.set_deferred("disabled", false)
		if is_multiplayer_authority() and round_manager != null:
			# Dropped: a small push away from the holder so we do not land inside him.
			var h: Node = round_manager.players.get(old_holder)
			if h != null and is_instance_valid(h):
				var away: Vector3 = global_position - h.global_position
				away.y = 0.0
				if away.length() < 0.05:
					away = Vector3(-sin(facing_yaw), 0, -cos(facing_yaw)) * -1.0
				_knockback = away.normalized() * GameConstants.GRAB_DROP_PUSH
			velocity.y = 1.0


## Hide and seek: the seeker starts hugging a hider.
func begin_hug_seeker(hider_id: int, duration: float) -> void:
	hug_timer = duration
	hug_partner = hider_id
	hug_victim = false
	_move_vel = Vector3.ZERO
	# Animation removed: movement-core only.


## Hide and seek: the caught hider reveals itself, gets hugged and melts into water.
func begin_hug_victim(seeker_id: int, duration: float) -> void:
	hug_timer = duration
	hug_partner = seeker_id
	hug_victim = true
	_move_vel = Vector3.ZERO
	_knockback = Vector3.ZERO
	_set_name_tag_visible(false)
	# Animation removed: movement-core only.


func set_disguise(prop_id: int) -> void:
	visuals.set_disguise(prop_id)
	# A prop disguise hides its own tag; dropping the disguise brings the tag
	# back unless the body is out of play or a hide-and-seek hider.
	_set_name_tag_visible(prop_id <= 0 and is_alive and role != GameConstants.HS_ROLE_HIDER)


func _set_name_tag_visible(value: bool) -> void:
	_nameplate_enabled = value
	var shown := value and not _nameplate_culled
	if is_instance_valid(name_label):
		name_label.visible = shown
	if is_instance_valid(name_plate):
		name_plate.visible = shown


## Called by the round manager before the node enters the tree.
func set_team_info(team_id: int, ring: bool, hs_role: int) -> void:
	team = team_id
	team_ring_enabled = ring
	role = hs_role


## Hide and seek: caught hider stays on the floor as a puddle, out of the game.
func become_puddle() -> void:
	is_alive = false
	grabbed_by = 0
	grabbing_id = 0
	collision_shape.set_deferred("disabled", true)
	_set_name_tag_visible(false)
	_move_vel = Vector3.ZERO
	_knockback = Vector3.ZERO
	velocity = Vector3.ZERO


## Called on the authority of this player (host validated the push / hammer hit).
func apply_knockback(impulse: Vector3, max_horizontal := 22.0, max_upward := 8.0) -> void:
	if not is_alive:
		return
	if _pu_type == SHIELD_PU and _pu_time > 0.0 and impulse.length() > 3.0:
		# Bubble shield: absorbs exactly one hit.
		clear_powerup()
		if round_manager != null and round_manager.get("powerups") != null:
			round_manager.powerups.shield_used(peer_id)
		if bool(SettingsManager.get_setting("effects")):
			_spawn_burst(global_position + Vector3(0, 1.0, 0), Color(0.4, 0.9, 1.0, 0.95), 24, 7.0)
			_spawn_ability_cylinder(global_position + Vector3(0, 0.12, 0), Color(0.35, 0.85, 1.0), 2.1, 2.6, 0.55)
		return
	if _baby:
		# Baby bots are lighter on their feet: an ordinary push sends them further.
		impulse *= BABY_KNOCKBACK_TAKEN
	_knockback += Vector3(impulse.x, 0.0, impulse.z)
	var h := Vector2(_knockback.x, _knockback.z)
	if h.length() > max_horizontal:
		h = h.normalized() * max_horizontal
		_knockback = Vector3(h.x, 0.0, h.y)
	velocity.y = maxf(velocity.y, 0.0) + clampf(impulse.y, 0.0, max_upward)
	_stun = 0.4
	var impact := Vector3(impulse.x, 0.0, impulse.z).length() / 22.0 + maxf(impulse.y, 0.0) / 30.0
	visuals.play_hit(impulse, clampf(impact, 0.3, 1.5))
	var spin_axis := Vector3.UP.cross(Vector3(impulse.x, 0.0, impulse.z)).normalized()
	if spin_axis.length_squared() > 0.0001:
		# Animation removed: movement-core only.
		pass
	if is_local:
		add_trauma(lerpf(0.35, 0.6, clampf(impact, 0.0, 1.0)))
		GameManager.vibrate(50)
		if bool(SettingsManager.get_setting("hitstop")) and not bool(SettingsManager.get_setting("reduced_motion")) and Vector2(impulse.x, impulse.z).length() >= 12.0:
			_hit_stop(0.07)
	if bool(SettingsManager.get_setting("effects")) and impulse.length() > 3.0:
		_spawn_burst(global_position + Vector3(0, 1.0, 0), Color(1.0, 0.9, 0.35, 0.95), 5 if _visual_quality() == 0 else 12, 4.5)


## Conveyor belts, ice patches and fans under / around this player (see obstacles/floor_zone.gd).
## Called every physics tick; updates persistent member variables instead of allocating a new dictionary.
func _query_zones(on_floor: bool) -> void:
	# Reset zone accumulators for this frame.
	_zone_ice = false
	_zone_belt = Vector3.ZERO
	_zone_wind = Vector3.ZERO
	if grabbed_by != 0 or _dash_timer > 0.0:
		return
	# Resolve floor zone references once per map change; iterate cached list instead of scanning the SceneTree.
	_resolve_floor_zones(on_floor)
	# Add magnet pull to wind component (magnet runs on carrier's peer only).
	_zone_wind += _magnet_pull()


## Builds/refreshes cached floor zone references when the map changes, then queries each zone.
func _resolve_floor_zones(on_floor: bool) -> void:
	var arena: Node3D = round_manager.arena if round_manager != null else null
	if arena != null and not is_instance_valid(arena):
		arena = null
	if _zone_last_scene != null and not is_instance_valid(_zone_last_scene):
		# Previous arena was freed (map change): drop the stale node reference.
		_zone_last_scene = null
		_zone_rebuild_stale = true
	if _zone_rebuild_stale or arena != _zone_last_scene:
		_zone_last_scene = arena
		_floor_zone_refs.clear()
		if arena != null:
			# Find floor zones anywhere under this arena (they are parented to tier nodes, not the root).
			_collect_zone_refs(arena)
		else:
			# Fallback: global group scan (first frame or no round_manager yet).
			for z in get_tree().get_nodes_in_group("floor_zones"):
				if is_instance_valid(z):
					_floor_zone_refs.append(z)
		_zone_rebuild_stale = false
	# Iterate cached references and accumulate zone influence.
	for z in _floor_zone_refs:
		if not is_instance_valid(z):
			continue
		z.influence_at(global_position, on_floor, _zone_scratch)
		if bool(_zone_scratch["ice"]):
			_zone_ice = true
		_zone_belt += _zone_scratch["belt"] as Vector3
		_zone_wind += _zone_scratch["wind"] as Vector3


## Recursively collects floor zone nodes under `node` (zones are nested inside arena tier nodes).
func _collect_zone_refs(node: Node) -> void:
	for child in node.get_children():
		if child is Node3D and child.has_method("influence_at"):
			_floor_zone_refs.append(child)
		_collect_zone_refs(child)


## Rivals holding the MAGNET power-up draw this player toward them (runs on the owner's peer, so no extra network traffic).
func _magnet_pull() -> Vector3:
	var pull := Vector3.ZERO
	# Use cached magnet carrier list instead of scanning all players every tick.
	# is_instance_valid / is_alive / _pu_time guards cover lifecycle changes
	# between cache rebuilds (e.g. a carrier being eliminated mid-round).
	for p in _magnet_carriers:
		if not is_instance_valid(p) or not p.is_alive:
			continue
		if int(p.get("_pu_type")) != MAGNET_PU or float(p.get("_pu_time")) <= 0.0:
			continue
		var to: Vector3 = p.global_position - global_position
		to.y = 0.0
		var d2 := to.length_squared()
		if d2 > MAGNET_RANGE * MAGNET_RANGE or d2 < 1.4 * 1.4:
			continue
		var d := sqrt(d2)
		pull += to / d * MAGNET_PULL * (1.0 - d / MAGNET_RANGE)
	return pull


## Punch aim line: while the attack button is charging, a line on the floor shows where the punch goes and how far it
## reaches (it grows with the charge). It turns red and snaps onto an enemy that would be hit.
func _tick_aim() -> void:
	if not is_local:
		return
	var f := 0.0
	var want := bool(SettingsManager.get_setting("aim_line")) and is_alive and grabbed_by == 0 and not _celebrating
	if want and round_manager != null and round_manager.has_method("is_combat_allowed") and not round_manager.is_combat_allowed():
		want = false
	if want:
		f = clampf(_key_charge_t / GameConstants.CHARGE_TIME, 0.0, 1.0)
		if touch_controls != null and is_instance_valid(touch_controls):
			f = maxf(f, float(touch_controls.get_charge_fraction()))
		want = f > 0.04
	if not want:
		if _aim_root != null:
			_aim_root.visible = false
		return
	if _aim_root == null:
		_build_aim()
	var rng := GameConstants.arm_range(arm_mode, f)
	var yaw := facing_yaw
	var length := rng
	var locked := false
	var target := _find_arm_target(rng, yaw)
	if target != null:
		var flat: Vector3 = target.global_position - global_position
		flat.y = 0.0
		if flat.length() > 0.01:
			yaw = atan2(-flat.x, -flat.z)
			length = clampf(GameConstants.combat_ground_distance(self, target), 0.8, rng)
			locked = true
	var col := Color(1.0, 0.25, 0.2) if locked else Color(1.0, 1.0, 1.0).lerp(Color(1.0, 0.7, 0.1), f)
	_aim_mat.albedo_color = Color(col.r, col.g, col.b, 0.75 if locked else 0.55)
	var bar := maxf(length - 0.45, 0.1)
	_aim_bar.scale = Vector3(1.0, 1.0, bar)
	_aim_bar.position = Vector3(0.0, 0.0, -(0.45 + bar * 0.5))
	_aim_dot.position = Vector3(0.0, 0.0, -length)
	_aim_root.visible = true
	_aim_root.global_position = Vector3(global_position.x, global_position.y + 0.07, global_position.z)
	_aim_root.global_rotation = Vector3(0.0, yaw, 0.0)


func _build_aim() -> void:
	_aim_root = Node3D.new()
	_aim_root.name = "AimLine"
	_aim_root.top_level = true            # keeps its own rotation: the body's facing and the visuals' animation do not tilt it
	add_child(_aim_root)
	_aim_mat = Scenery.dup_material(Scenery.mat(Color(1, 1, 1), 0.5, true, 0.55)) as StandardMaterial3D
	_aim_bar = MeshInstance3D.new()
	_aim_bar.mesh = Scenery.box(Vector3(0.16, 0.02, 1.0))
	_aim_bar.material_override = _aim_mat
	_aim_bar.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	_aim_root.add_child(_aim_bar)
	_aim_dot = MeshInstance3D.new()
	_aim_dot.mesh = Scenery.cylinder(0.3, 0.3, 0.02, 16)
	_aim_dot.material_override = _aim_mat
	_aim_dot.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	_aim_root.add_child(_aim_dot)


## Hit-stop: offline the local game freezes for a moment on a strong hit
## (real-time timer, so it always ends). Online the simulation must keep
## running — movement is client-authoritative and replicated every 0.05 s — so
## the freeze is purely visual: the victim's and the local player's animators
## pause and the camera gets a stronger kick instead.
func _hit_stop(real_seconds: float) -> void:
	if bool(SettingsManager.get_setting("reduced_motion")):
		return
	if not NetworkManager.online:
		if Engine.time_scale < 0.99:
			return
		Engine.time_scale = 0.06
		get_tree().create_timer(real_seconds, true, false, true).timeout.connect(func() -> void: Engine.time_scale = 1.0)
		return
	_freeze_impact_visuals(real_seconds)
	if _trauma < 0.65:
		add_trauma(0.65 - _trauma)


## Local-only, purely visual online hit-stop: pause the victim's and the local
## player's ContenderAnimator for a short real-time window.
func _freeze_impact_visuals(real_seconds: float) -> void:
	_freeze_animator(visuals, real_seconds)
	if round_manager != null:
		var lp: Node = round_manager.get("local_player") as Node
		if lp != null and lp != self:
			_freeze_animator(lp.get("visuals") as Node, real_seconds)


func _freeze_animator(v: Node, real_seconds: float) -> void:
	if v != null and is_instance_valid(v) and v.has_method("freeze_animation"):
		v.freeze_animation(real_seconds)


## A knockout near the local player adds a small camera kick. The victim's own
## client already got the hit trauma from apply_knockback().
func _on_knockout_scored(_killer_id: int, victim_id: int, _killer_name: String, _victim_name: String) -> void:
	if victim_id == peer_id or round_manager == null:
		return
	var victim: Node3D = round_manager.players.get(victim_id) as Node3D
	if victim == null or not is_instance_valid(victim):
		return
	if global_position.distance_squared_to(victim.global_position) <= TRAUMA_KO_RANGE * TRAUMA_KO_RANGE:
		add_trauma(0.25)


## Returns true when shader-powered visual effects should be used (effects
## setting on and graphics preset not LOW). Falls back to cheap materials on
## weak devices so the burst never allocates a shader when it cannot show it.
func _effects_allowed() -> bool:
	if SettingsManager == null:
		return false
	if not bool(SettingsManager.get_setting("effects")):
		return false
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	return preset != SettingsManager.PRESET_LOW and preset != SettingsManager.PRESET_POTATO


## ---------------------------------------------------------------------------
## One-shot bursts and ability shockwaves are owned and pooled by the arena
## (scripts/arena_effects.gd). Their lifetime is tied to the match instead of
## the caster, so a burst still releases safely when a player is eliminated,
## freed, or replaced mid-round, and simultaneous arenas never share pools.
func _arena_effects() -> Node:
	if round_manager == null:
		return null
	var arena: Node = round_manager.get("arena")
	if arena == null or not is_instance_valid(arena):
		return null
	return arena.get_node_or_null(NodePath("Effects"))


func _spawn_burst(pos: Vector3, color: Color, amount: int, speed: float, dir := Vector3.UP) -> void:
	var fx := _arena_effects()
	if fx == null:
		return
	fx.call("spawn_burst", pos, color, amount, speed, dir)


func _spawn_ability_cylinder(pos: Vector3, color: Color, radius := 1.8, height := 2.4, duration := 0.55) -> void:
	var fx := _arena_effects()
	if fx == null:
		return
	fx.call("spawn_ability_cylinder", pos, color, radius, height, duration)



# ---------------------------------------------------------------------------
# Elimination / respawn / celebration

func eliminate() -> void:
	is_alive = false
	grabbed_by = 0
	grabbing_id = 0
	grab_phase = 0
	hug_timer = 0.0
	# Animation removed: movement-core only.
	visible = false
	collision_shape.set_deferred("disabled", true)
	_move_vel = Vector3.ZERO
	_knockback = Vector3.ZERO
	velocity = Vector3.ZERO


func respawn(pos: Vector3) -> void:
	global_position = pos
	velocity = Vector3.ZERO
	_move_vel = Vector3.ZERO
	_knockback = Vector3.ZERO
	_stun = 0.0
	_dash_timer = 0.0
	_dash_cd = 0.0
	_body_bump_report_cd = 0.0
	_push_timer = 0.0
	_jump_buffer = 0.0
	_coyote = 0.0
	_jump_held = false
	_was_on_floor = true
	_wall_contact_time = 0.0
	_wall_normal = Vector3.ZERO
	_wall_jump_lock = 0.0
	_cam_lead = Vector3.ZERO
	camera_delta = Vector2.ZERO
	grabbed_by = 0
	grabbing_id = 0
	grab_phase = 0
	hug_timer = 0.0
	hug_partner = 0
	hug_victim = false
	_celebrating = false
	clear_powerup()
	visuals.reset_visual_state()
	_fall_reported = false
	is_alive = true
	visible = true
	# Bring the nametag back with the body (per role: hide-and-seek hiders
	# keep their intentionally hidden tag for the whole match).
	_set_name_tag_visible(role != GameConstants.HS_ROLE_HIDER)
	collision_shape.set_deferred("disabled", false)
	_net_pos = pos
	_net_received = false
	_sync_accum = 0.0
	var direction: Vector3 = -pos
	if round_manager != null and round_manager.has_method("respawn_facing_for"):
		direction = round_manager.respawn_facing_for(self, pos)
	if direction.length_squared() < 0.001:
		direction = Vector3(0.0, 0.0, -1.0)
	face_direction(direction)


func celebrate() -> void:
	_celebrating = true
	move_input = Vector2.ZERO
	# Animation removed: movement-core only.


func set_input_enabled(enabled: bool) -> void:
	input_enabled = enabled
	if not enabled:
		# Pause/settings must leave no one-frame action behind. Online matches keep
		# simulating while the local menu is open, so stale buffered inputs would
		# otherwise execute after the controls disappear or immediately on resume.
		move_input = Vector2.ZERO
		jump_requested = false
		push_requested = false
		dash_requested = false
		_jump_buffer = 0.0
		_key_charge_t = 0.0
		_push_charge = 0.0
		camera_delta = Vector2.ZERO


# ---------------------------------------------------------------------------
# Networking

## Bots far from the host's own player sync less often (0.09-0.14 s instead
## of 0.05 s): they are small on every remote screen and the existing
## exponential interpolation hides the wider gap. Near bots keep 20 Hz.
func _sync_interval() -> float:
	if not is_bot or round_manager == null:
		return SYNC_INTERVAL
	var focus: Node = round_manager.get("local_player")
	if focus == null or not is_instance_valid(focus):
		return SYNC_INTERVAL
	var d2 := global_position.distance_squared_to((focus as Node3D).global_position)
	if d2 < 225.0:
		return SYNC_INTERVAL
	return 0.09 if d2 < 900.0 else 0.14


func _send_sync(delta: float) -> void:
	if not NetworkManager.online:
		return
	_sync_accum += delta
	if _sync_accum < _sync_interval():
		return
	_sync_accum = 0.0
	_sync_state.rpc(global_position, visuals.rotation.y, visuals.get_net_anim(), velocity)


@rpc("authority", "call_remote", "unreliable_ordered")
func _sync_state(pos: Vector3, yaw: float, anim: int, vel: Vector3) -> void:
	if not is_inside_tree() or multiplayer == null:
		return
	# Host-side sanity check: ignore physically impossible jumps (> 25 m in < 0.25 s).
	var now := Time.get_ticks_msec()
	if _net_received and multiplayer.is_server():
		var dt := float(now - _net_last_ms) / 1000.0
		if dt < 0.25 and pos.distance_to(_net_pos) > 25.0:
			return
	_net_last_ms = now
	if not _net_received:
		global_position = pos
	_net_received = true
	_net_pos = pos
	_net_yaw = yaw
	_net_vel = vel
	visuals.set_move_speed(Vector2(vel.x, vel.z).length())
	visuals.apply_net_anim(anim)


func _interpolate_remote(delta: float) -> void:
	if not _net_received:
		return
	var target := _net_pos + _net_vel * 0.04
	if global_position.distance_to(target) > 6.0:
		global_position = target
	else:
		global_position = global_position.lerp(target, 1.0 - exp(-16.0 * delta))
	visuals.rotation.y = lerp_angle(visuals.rotation.y, _net_yaw, 1.0 - exp(-16.0 * delta))


# ---------------------------------------------------------------------------
# Practice bots (simulated on the host)

## Debug statistics for bot AI. Snapshot & reset the rolling window (rates are per-second).
## active_bots is the number of live bots in the match, passed by the caller (e.g. bench / debug HUD);
## pass -1 to report it as unknown.
static func bot_ai_stats(active_bots: int = -1) -> Dictionary:
	var now := Time.get_ticks_usec()
	if _ai_stats_window_start == 0:
		_ai_stats_window_start = now
	var elapsed := maxf(float(now - _ai_stats_window_start) / 1000000.0, 0.001)
	var snap := {
		"active_bots": active_bots,
		"window_seconds": elapsed,
		"decisions": _ai_stats_decisions,
		"decisions_per_sec": float(_ai_stats_decisions) / elapsed,
		"target_searches": _ai_stats_target_searches,
		"target_searches_per_sec": float(_ai_stats_target_searches) / elapsed,
		"hazard_checks": _ai_stats_hazard_checks,
		"hazard_checks_per_sec": float(_ai_stats_hazard_checks) / elapsed,
	}
	_ai_stats_window_start = now
	_ai_stats_decisions = 0
	_ai_stats_target_searches = 0
	_ai_stats_hazard_checks = 0
	return snap


## Refresh arena-scoped AI caches (map_info + hazard refs) when the arena changes.
## Rebuilt once per map, not per tick.
func _ai_ensure_arena_caches() -> void:
	var arena: Node3D = null
	if round_manager != null and round_manager.arena != null and is_instance_valid(round_manager.arena):
		arena = round_manager.arena
	if arena == _ai_arena and _ai_cache_built:
		return
	_ai_arena = arena
	_ai_cache_built = true
	_ai_map_info = {}
	_ai_hazards.clear()
	if arena != null:
		var mi: Variant = arena.get("map_info")
		if mi is Dictionary:
			_ai_map_info = mi
		_collect_hazard_refs(arena)
	else:
		# No arena yet (e.g. still streaming in): one global group scan, then cached.
		for h in get_tree().get_nodes_in_group("hazards"):
			if is_instance_valid(h) and h is Node3D:
				_ai_hazards.append(h)


## Recursively collects hazard markers under `node` (they are parented to rotating pivots, not the arena root).
func _collect_hazard_refs(node: Node) -> void:
	for child in node.get_children():
		if child is Node3D and child.is_in_group("hazards"):
			_ai_hazards.append(child)
		_collect_hazard_refs(child)


## O(1) sanity check on the cached target: gone? dead? no longer an enemy?
func _ai_target_valid() -> bool:
	var t := _ai_target
	return t != null and is_instance_valid(t) and t.is_alive and is_enemy(t)


## Crowded matches on LOW and the lowest presets run the bot brain less often
## than the physics body. Movement direction persists between decisions, so
## the character still moves smoothly while perception raycasts and target
## scans are cut. HIGH and MEDIUM below 12 players keep their original cadence:
## time-slicing HIGH changed reaction/attack/jump timing, so it was rejected.
func _bot_ai_step_interval() -> float:
	if round_manager == null:
		return 0.0
	var count: int = round_manager.players.size()
	if count < 6:
		return 0.0
	match int(SettingsManager.get_setting("graphics_preset")):
		SettingsManager.PRESET_POTATO:
			return 1.0 / 20.0
		SettingsManager.PRESET_LOW:
			return 1.0 / 30.0
		SettingsManager.PRESET_MEDIUM:
			return 1.0 / 30.0 if count >= 12 else 0.0
		_:
			return 0.0


## Called by the round manager once the bot knows the match population. Lowers
## AI detail and seeds the thinker phase so 32 bots never evaluate on one frame.
func apply_bot_budget() -> void:
	if not is_bot:
		return
	visuals.set_quality(_visual_quality())
	visuals.set_shadow_casting(not _bot_visual_budget())
	var interval := _bot_ai_step_interval()
	if interval > 0.0:
		_bot_ai_accum = randf() * interval


func _dispatch_bot_think(step: float) -> void:
	if round_manager != null and (int(round_manager.mode) == GameConstants.MODE_RACE or int(round_manager.mode) == GameConstants.MODE_TRAMPOLINE):
		_bot_think_race(step)
	elif round_manager != null and round_manager.is_vanish_map():
		_bot_think_vanish(step)
	elif round_manager != null and int(round_manager.mode) == GameConstants.MODE_HIDE:
		_bot_think_hs(step)
	else:
		_bot_think(step)


## A crowded match on anything below HIGH drops the outline pass and character
## shadows for bots. Humans keep full detail: only AI bodies spend the budget.
func _bot_visual_budget() -> bool:
	if not is_bot or round_manager == null:
		return false
	if int(round_manager.bot_count) < 12:
		return false
	return int(SettingsManager.get_setting("graphics_preset")) != SettingsManager.PRESET_HIGH


func _tick_nameplate_cull(delta: float) -> void:
	if name_plate == null:
		return
	_nameplate_cull_t += delta
	if _nameplate_cull_t < 0.3:
		return
	_nameplate_cull_t = 0.0
	var cam := get_viewport().get_camera_3d()
	var culled := false
	if cam != null and is_alive:
		var limit := 30.0
		match int(SettingsManager.get_setting("graphics_preset")):
			SettingsManager.PRESET_POTATO:
				limit = 18.0
			SettingsManager.PRESET_LOW:
				limit = 22.0
			SettingsManager.PRESET_MEDIUM:
				limit = 30.0
			_:
				limit = 40.0
		culled = global_position.distance_squared_to(cam.global_position) > limit * limit
	if culled != _nameplate_culled:
		_nameplate_culled = culled
		_set_name_tag_visible(_nameplate_enabled)


func _vexor_opening(target) -> bool:
	if target == null or not is_instance_valid(target):
		return false
	var to_self := Vector3(global_position.x - target.global_position.x, 0.0, global_position.z - target.global_position.z)
	if to_self.length() < 0.1:
		return true
	var dir := to_self.normalized()
	var yaw := float(target.facing_yaw)
	var face := Vector3(-sin(yaw), 0.0, -cos(yaw))
	if face.dot(dir) < 0.2:
		return true
	if target.velocity.dot(dir) < -0.5:
		return true                       # retreating exposes the quarry's back
	return float(target._push_timer) > 0.0 or float(target._stun) > 0.0


func _bot_think(delta: float) -> void:
	_bot_timer -= delta
	_bot_jump_timer -= delta
	if _bot_attack_pending:
		_bot_attack_reaction = maxf(0.0, _bot_attack_reaction - delta)
	_ai_ensure_arena_caches()
	var info: Dictionary = _ai_map_info
	var r_max := float(info.get("bot_radius", 11.0))
	var r_min := float(info.get("bot_min_radius", 0.0))
	var scan_interval := float(BOT_TARGET_SCAN_INTERVALS[bot_difficulty])
	var hazard_interval := float(BOT_HAZARD_INTERVALS[bot_difficulty])
	# ROKKO Charger: prioritize aggressive target acquisition
	if is_bot and boss_id == "boss_grom":
		scan_interval = 0.12  # ~2.5x faster than Medium default (0.30s)
	if _baby:
		scan_interval *= BABY_SCAN_INTERVAL_SCALE
		hazard_interval *= BABY_HAZARD_INTERVAL_SCALE
	var move_scale := float(BOT_MOVE_SCALES[bot_difficulty])
	if _baby:
		move_scale *= BABY_MOVE_SCALE

	# Bots only acquire opponents they could currently see or hear. Difficulty
	# controls how often they look and how well they predict, never hidden state.
	_ai_next_target_scan -= delta
	if _ai_next_target_scan <= 0.0:
		_ai_next_target_scan = scan_interval
		# VEXOR Hunter: fixates on its current quarry while it stays valid and perceived.
		if not (is_bot and boss_id == "boss_monitor" and _ai_target_valid() and _bot_can_perceive(_ai_target)):
			_ai_target = _nearest_enemy()
		_ai_stats_decisions += 1
	elif not _ai_target_valid() or not _bot_can_perceive(_ai_target):
		_ai_target = _nearest_enemy()
		_ai_next_target_scan = scan_interval
	var nearest := _ai_target
	var tracked_position := Vector3.ZERO
	if nearest != null:
		tracked_position = nearest.global_position
		var lead_time: float = float([0.0, 0.08, 0.18][bot_difficulty])
		# VEXOR Hunter: distance-scaled anticipation, aiming where the quarry will be.
		if is_bot and boss_id == "boss_monitor":
			lead_time = clampf(GameConstants.combat_ground_distance(self, nearest) / 8.0, 0.0, 0.40)
		tracked_position += Vector3(nearest.velocity.x, 0.0, nearest.velocity.z) * lead_time

	# MIRROX Trickster: reads the player's rhythm, mirrors it, and feints to bait.
	if is_bot and boss_id == "boss_echo" and nearest != null:
		_mirror_phase_t = maxf(0.0, _mirror_phase_t - delta)
		var target_push := float(nearest._push_timer)
		if target_push > 0.0 and _mirror_prev_push <= 0.0:
			var used_mode := int(nearest.arm_mode)
			var had_beat := _mirror_last_mode != -1
			var repeated := (_mirror_last_mode == used_mode)
			_mirror_last_mode = used_mode
			if _mirror_phase == 1:
				# the bait landed: drop the feint and counter immediately
				_mirror_phase = 0
				_mirror_phase_t = 0.85
			elif had_beat and not repeated:
				# the player broke their pattern, so the mirror loses the beat
				_mirror_phase = 1
				_mirror_phase_t = 0.75
		_mirror_prev_push = target_push
		if _mirror_phase_t <= 0.0:
			_mirror_phase = 1 - _mirror_phase
			_mirror_phase_t = 1.35 if _mirror_phase == 0 else 0.8

	if _bot_attack_pending and _bot_attack_reaction <= 0.0:
		_bot_finish_attack()

	if _bot_timer <= 0.0:
		_bot_timer = float(BOT_RETARGET_INTERVALS[bot_difficulty]) * randf_range(0.86, 1.14)
		# VEXOR Hunter: re-reads the quarry's stance quickly so it can lunge the
		# instant the back turns, instead of waiting out the slower default tick.
		if is_bot and boss_id == "boss_monitor":
			_bot_timer = 0.22
		var chase_chance: float = float([0.30, 0.62, 0.86][bot_difficulty])
		# ROKKO Charger: near-guaranteed pursuit when a valid target exists
		if is_bot and boss_id == "boss_grom":
			chase_chance = 0.98
		if _baby:
			chase_chance *= BABY_CHASE_SCALE
		# VEXOR Hunter: watches and waits at a stalking distance. It only closes
		# the gap when the quarry turns its back or is otherwise committed.
		if is_bot and boss_id == "boss_monitor" and nearest != null:
			var to_prey: Vector3 = nearest.global_position - global_position
			to_prey.y = 0.0
			var prey_dist := to_prey.length()
			if _vexor_opening(nearest) or prey_dist > 6.2:
				_bot_target = tracked_position          # lunge on the opening
			elif prey_dist > 0.15:
				# Circle the quarry at standoff; never charge a guarded front.
				var radial := to_prey.normalized()
				var tangent := Vector3(-radial.z, 0.0, radial.x)
				var prey_pos := Vector3(nearest.global_position.x, 0.0, nearest.global_position.z)
				_bot_target = prey_pos - radial * 4.6 + tangent * 1.8
			else:
				_bot_target = Vector3(nearest.global_position.x, 0.0, nearest.global_position.z)
		elif is_bot and boss_id == "boss_echo" and nearest != null:
			# MIRROX Trickster: mimic by closing on the beat, or feint by circling.
			if _mirror_phase == 1:
				var to_p: Vector3 = nearest.global_position - global_position
				to_p.y = 0.0
				if to_p.length() > 0.15:
					var radial := to_p.normalized()
					var tangent := Vector3(-radial.z, 0.0, radial.x)
					var ppos := Vector3(nearest.global_position.x, 0.0, nearest.global_position.z)
					_bot_target = ppos - radial * 3.8 + tangent * 2.6
				else:
					_bot_target = tracked_position
			else:
				_bot_target = tracked_position
		elif is_bot and boss_id == "boss_champion" and nearest != null:
			# ZENTRAX Champion: take the inside line and drive the opponent outward.
			var champ_pos := Vector3(global_position.x, 0.0, global_position.z)
			var opp_pos := Vector3(nearest.global_position.x, 0.0, nearest.global_position.z)
			var opp_r := opp_pos.length()
			var opp_gap := GameConstants.combat_ground_distance(self, nearest)
			if champ_pos.length() > r_max * 0.70 and (opp_r < champ_pos.length() or opp_gap > 3.2):
				_bot_target = Vector3.ZERO          # never trade from the rim: reset inside
			elif opp_r > 0.35:
				# Stand between the arena centre and the opponent, within punching reach.
				var out_dir := opp_pos / opp_r
				_bot_target = opp_pos - out_dir * 2.4
			else:
				_bot_target = tracked_position
		elif nearest != null and randf() < chase_chance:
			_bot_target = tracked_position
		else:
			# ROKKO Charger: even when wander roll fails, steer toward tracked target
			# rather than pure random wandering, maintaining pursuit momentum.
			if is_bot and boss_id == "boss_grom" and nearest != null:
				var dir := tracked_position - global_position
				dir.y = 0.0
				if dir.length() > 0.5:
					_bot_target = global_position + dir.normalized() * r_max
				else:
					_bot_target = tracked_position
			else:
				var a := randf() * TAU
				var r := randf_range(maxf(r_min + 0.8, 1.5), maxf(r_max * 0.78, r_min + 1.6))
				_bot_target = Vector3(cos(a) * r, 0.0, sin(a) * r)
	if nearest != null and not (is_bot and boss_id in ["boss_monitor", "boss_echo", "boss_champion"]):
		var target_gap: Vector3 = _bot_target - tracked_position
		if target_gap.length_squared() < (16.0 if bot_difficulty == GameManager.BOT_DIFFICULTY_HARD else 7.0):
			_bot_target = tracked_position

	var to := _bot_target - global_position
	to.y = 0.0
	bot_world_dir = Vector3.ZERO if to.length() < 0.45 else to.normalized() * move_scale
	# Stay on the platform. Better bots reserve a larger safety margin, but no
	# profile gets immunity to edges or hazards.
	var flat := Vector3(global_position.x, 0.0, global_position.z)
	var edge_margin: float = float([0.35, 0.70, 1.05][bot_difficulty])
	if _baby:
		edge_margin *= BABY_EDGE_SCALE
	if flat.length() > r_max - edge_margin:
		bot_world_dir = -flat.normalized() * move_scale
		_bot_target = Vector3.ZERO if r_min <= 0.0 else flat.normalized() * (r_min + r_max) * 0.5
	elif r_min > 0.0 and flat.length() < r_min + edge_margin and flat.length() > 0.01:
		bot_world_dir = flat.normalized() * move_scale
		_bot_target = flat.normalized() * (r_min + r_max) * 0.5

	# Hazard awareness scales from delayed jumps to quick steering, while all
	# profiles query the same authored hazard markers.
	if is_on_floor():
		_ai_next_hazard_check -= delta
		if _ai_next_hazard_check <= 0.0:
			_ai_next_hazard_check = hazard_interval
			_ai_stats_hazard_checks += 1
			var away := Vector3.ZERO
			var hazard_radius: float = float([2.0, 2.7, 3.3][bot_difficulty])
			if _baby:
				hazard_radius *= BABY_HAZARD_RADIUS_SCALE
			for h in _ai_hazards:
				if h == null or not is_instance_valid(h):
					continue
				var hd := global_position - h.global_position
				hd.y = 0.0
				if hd.length_squared() < hazard_radius * hazard_radius:
					jump_requested = true
					if hd.length() > 0.05:
						away += hd.normalized() / maxf(hd.length(), 0.35)
			if bot_difficulty == GameManager.BOT_DIFFICULTY_HARD and away.length() > 0.01:
				bot_world_dir = (bot_world_dir + away.normalized()).normalized() * move_scale
	if _bot_jump_timer <= 0.0:
		_bot_jump_timer = [randf_range(4.8, 7.2), randf_range(3.2, 5.6), randf_range(2.5, 4.3)][bot_difficulty]
		if _baby:
			_bot_jump_timer *= BABY_JUMP_INTERVAL_SCALE
		jump_requested = true

	# A legal attack is queued, then fires only after the profile's reaction
	# delay. This replaces the old immediate perfect Hard-bot response.
	if nearest != null and not _bot_attack_pending and _push_timer <= 0.0:
		var charge_min: float = float([0.18, 0.36, 0.62][bot_difficulty])
		if _baby:
			charge_min = BABY_CHARGE_MIN
		var ch := randf_range(charge_min, 0.92)
		var grab_chance: float = float([0.12, 0.25, 0.34][bot_difficulty])
		if _baby:
			grab_chance *= BABY_GRAB_SCALE
		var attack_mode := GameConstants.ARM_MODE_GRAB if is_bot and boss_id == "boss_boinga" else GameConstants.ARM_MODE_GRAB if randf() < grab_chance else GameConstants.ARM_MODE_PUNCH
		# VEXOR Hunter: when the quarry is already near the rim, finish with a
		# knockback punch instead of a grab that would pull it back to safety.
		if is_bot and boss_id == "boss_monitor":
			var prey_flat := Vector3(nearest.global_position.x, 0.0, nearest.global_position.z)
			if prey_flat.length() > r_max * 0.66:
				attack_mode = GameConstants.ARM_MODE_PUNCH
		# MIRROX Trickster: attacks with the same arm style the player is using.
		if is_bot and boss_id == "boss_echo":
			attack_mode = int(nearest.arm_mode)
		# ZENTRAX Champion: punch from the inside line, grab to win a bad angle back.
		if is_bot and boss_id == "boss_champion":
			var champ_r := Vector2(global_position.x, global_position.z).length()
			var opp_r := Vector2(nearest.global_position.x, nearest.global_position.z).length()
			attack_mode = GameConstants.ARM_MODE_PUNCH if champ_r + 0.4 < opp_r else GameConstants.ARM_MODE_GRAB
		var nd := GameConstants.combat_ground_distance(self, nearest)
		var can_strike := true
		if is_bot and boss_id == "boss_monitor":
			# VEXOR Hunter: commits only on an opening, or when already point-blank.
			can_strike = _vexor_opening(nearest) or nd < 2.2
		if is_bot and boss_id == "boss_echo" and _mirror_phase == 1:
			can_strike = false                # a feint never swings; it baits a swing
		if is_bot and boss_id == "boss_champion":
			var champ_r := Vector2(global_position.x, global_position.z).length()
			var opp_r := Vector2(nearest.global_position.x, nearest.global_position.z).length()
			var bad_angle := opp_r > r_max * 0.35 and champ_r >= opp_r - 0.4
			var opp_busy := float(nearest._push_timer) > 0.0 or float(nearest._stun) > 0.0
			can_strike = not bad_angle or opp_busy or nd < 2.3
		if can_strike and nd < GameConstants.arm_range(attack_mode, ch) * 0.94:
			_bot_attack_pending = true
			_bot_attack_target_id = int(nearest.peer_id)
			_bot_attack_mode = attack_mode
			_bot_attack_charge = ch
			_bot_attack_reaction = float(BOT_ATTACK_REACTIONS[bot_difficulty]) * randf_range(0.86, 1.16)
			if _baby:
				_bot_attack_reaction *= BABY_REACTION_SCALE
		elif can_strike and nd > 3.5 and nd < 8.5 and _dash_cd <= 0.0 and flat.length() < r_max - edge_margin - 1.0:
			var dash_rate: float = float([0.05, 0.13, 0.24][bot_difficulty])
			if _baby:
				dash_rate *= BABY_DASH_SCALE
			if randf() < dash_rate * delta:
				dash_requested = true


func _bot_finish_attack() -> void:
	var target: Node = round_manager.players.get(_bot_attack_target_id) if round_manager != null else null
	_bot_attack_pending = false
	_bot_attack_target_id = 0
	if target == null or not is_instance_valid(target) or not target.is_alive or not is_enemy(target):
		return
	if not _bot_can_perceive(target):
		return
	var max_range := GameConstants.arm_range(_bot_attack_mode, _bot_attack_charge)
	if GameConstants.combat_ground_distance(self, target) > max_range + GameConstants.ARM_LENIENCE:
		return
	var aim: Vector3 = target.global_position - global_position
	aim.y = 0.0
	if aim.length() < 0.01:
		return
	var accuracy := float(BOT_ATTACK_ACCURACY[bot_difficulty])
	if _baby:
		accuracy *= BABY_ACCURACY_SCALE
	var accurate := randf() <= accuracy
	var error_deg: float
	if accurate:
		var aim_spread := float([18.0, 8.0, 3.5][bot_difficulty])
		if _baby:
			aim_spread *= BABY_AIM_ERROR_SCALE
		error_deg = randf_range(-aim_spread, aim_spread)
	else:
		error_deg = randf_range(42.0, 78.0) * (-1.0 if randf() < 0.5 else 1.0)
	var aimed := aim.normalized().rotated(Vector3.UP, deg_to_rad(error_deg))
	facing_yaw = atan2(-aimed.x, -aimed.z)
	visuals.rotation.y = facing_yaw
	arm_mode = _bot_attack_mode
	_push_charge = _bot_attack_charge
	push_requested = true

## Hide and seek bots: hiders walk to a hiding spot and freeze, seekers patrol the rooms and
## catch hiders they actually bump into (they do not know where anybody is).
func _bot_think_hs(delta: float) -> void:
	bot_world_dir = Vector3.ZERO
	if round_manager == null or round_manager.arena == null or not is_on_floor():
		return
	_ai_ensure_arena_caches()
	var info: Dictionary = _ai_map_info
	if not info.has("rooms"):
		return
	var rooms: Array = info["rooms"]
	var graph: Dictionary = info["graph"]
	var room_w := float(info.get("room_width", 8.0))
	var room_d := float(info.get("room_depth", 8.0))
	var move_scale := float(BOT_HS_MOVE_SCALES[bot_difficulty])
	if _baby:
		move_scale *= BABY_MOVE_SCALE
	_bot_hs_replan_t = maxf(0.0, _bot_hs_replan_t - delta)
	_bot_hs_memory_time = maxf(0.0, _bot_hs_memory_time - delta)

	if role == GameConstants.HS_ROLE_HIDER:
		# A skilled hider may relocate only after perceiving a nearby seeker. Room
		# and cover selection use map geometry, never live opponent coordinates.
		if _bot_idle:
			if bot_difficulty != GameManager.BOT_DIFFICULTY_HARD or _bot_hs_replan_t > 0.0:
				return
			_bot_hs_replan_t = 0.40
			var close_seeker := _nearest_perceived_hs_role(GameConstants.HS_ROLE_SEEKER)
			if close_seeker == null or close_seeker.global_position.distance_squared_to(global_position) > 64.0:
				return
			_bot_idle = false
			_bot_path.clear()
			if round_manager.disguise_cooldown_left(peer_id) <= 0.001:
				var current_prop := int(round_manager.hs_props.get(peer_id, -1))
				var next_prop: int = (current_prop + 5 + randi() % (PropsLib.PROP_COUNT - 1)) % PropsLib.PROP_COUNT
				round_manager.request_disguise(self, next_prop)
		if _bot_path.is_empty():
			var here := MapBuilder.room_at(rooms, global_position, room_w, room_d)
			var dest := _best_hide_room(rooms) if bot_difficulty == GameManager.BOT_DIFFICULTY_HARD else 1 + randi() % maxi(rooms.size() - 1, 1)
			if rooms.size() > 2 and dest == here:
				dest = 1 + (dest % (rooms.size() - 1)) # a detected hider actually relocates
			_bot_path = MapBuilder.plan_path(graph, rooms, here, dest)
			var spots: Array = rooms[dest]["spots"]
			if not spots.is_empty():
				var chosen: Vector3 = spots[randi() % spots.size()]
				if bot_difficulty == GameManager.BOT_DIFFICULTY_HARD:
					chosen = _safest_hide_spot(spots)
				_bot_path.append(chosen)
			_bot_path_i = 0
	else:
		if round_manager.is_locked(self) or hug_timer > 0.0:
			return
		# Seekers patrol the authored room graph. They pursue only a prop they
		# personally perceived (near inspection, or visible movement), with short
		# difficulty-scaled memory after line of sight is lost.
		if _bot_hs_replan_t <= 0.0:
			_bot_hs_replan_t = float([1.10, 0.62, 0.34][bot_difficulty])
			var quarry := _nearest_perceived_hs_role(GameConstants.HS_ROLE_HIDER, true)
			if quarry != null:
				_bot_hs_memory_position = quarry.global_position
				_bot_hs_memory_time = float([0.7, 1.3, 2.0][bot_difficulty])
				var here_h := MapBuilder.room_at(rooms, global_position, room_w, room_d)
				var target_room := MapBuilder.room_at(rooms, _bot_hs_memory_position, room_w, room_d)
				_bot_path = MapBuilder.plan_path(graph, rooms, here_h, target_room)
				_bot_path.append(_bot_hs_memory_position)
				_bot_path_i = 0
			elif _bot_hs_memory_time > 0.0:
				var here_memory := MapBuilder.room_at(rooms, global_position, room_w, room_d)
				var memory_room := MapBuilder.room_at(rooms, _bot_hs_memory_position, room_w, room_d)
				_bot_path = MapBuilder.plan_path(graph, rooms, here_memory, memory_room)
				_bot_path.append(_bot_hs_memory_position)
				_bot_path_i = 0
			elif _bot_path_i >= _bot_path.size():
				var here_patrol := MapBuilder.room_at(rooms, global_position, room_w, room_d)
				var dest_patrol := randi() % rooms.size()
				if rooms.size() > 1 and dest_patrol == here_patrol:
					dest_patrol = (dest_patrol + 1 + randi() % (rooms.size() - 1)) % rooms.size()
				_bot_path = MapBuilder.plan_path(graph, rooms, here_patrol, dest_patrol)
				# Inspect one authored prop spot in the room instead of identifying a
				# hidden player remotely. Better profiles simply patrol more often.
				var inspect_spots: Array = rooms[dest_patrol]["spots"]
				if not inspect_spots.is_empty():
					_bot_path.append(inspect_spots[randi() % inspect_spots.size()])
				_bot_path_i = 0

		_bot_scan_t -= delta
		if _bot_scan_t <= 0.0:
			_bot_scan_t = float(BOT_HS_SCAN_INTERVALS[bot_difficulty])
			_ai_stats_target_searches += 1
			var catch_margin: float = float([-0.65, -0.28, 0.05][bot_difficulty])
			var catch_range: float = GameConstants.HS_CATCH_RANGE + catch_margin
			var catch_chance: float = float([0.35, 0.72, 0.94][bot_difficulty])
			if _baby:
				catch_chance *= BABY_GRAB_SCALE
			_hs_try_catch_nearby(catch_range * catch_range, catch_chance)

	# Follow graph waypoints with difficulty-scaled precision and recovery.
	if _bot_path_i < _bot_path.size():
		var wp: Vector3 = _bot_path[_bot_path_i]
		var to := wp - global_position
		to.y = 0.0
		var arrive_distance: float = float([0.95, 0.70, 0.50][bot_difficulty])
		if to.length() < arrive_distance:
			_bot_path_i += 1
		else:
			bot_world_dir = to.normalized() * move_scale
			_bot_stuck_t += delta
			var stuck_limit: float = float([1.35, 0.85, 0.55][bot_difficulty])
			if _bot_stuck_t >= stuck_limit:
				_bot_stuck_t = 0.0
				if global_position.distance_to(_bot_last_pos) < 0.22:
					jump_requested = true
					if bot_difficulty == GameManager.BOT_DIFFICULTY_HARD:
						_bot_path.clear()
						_bot_path_i = 0
					else:
						_bot_path_i += 1
				_bot_last_pos = global_position
	elif role == GameConstants.HS_ROLE_HIDER:
		_bot_idle = true

func _nearest_hs_role(wanted_role: int) -> Node:
	return _nearest_perceived_hs_role(wanted_role, wanted_role == GameConstants.HS_ROLE_HIDER)


func _nearest_perceived_hs_role(wanted_role: int, hidden_target := false) -> Node:
	var best: Node = null
	var best_d2 := INF
	if round_manager == null:
		return null
	for id in round_manager.players:
		var p: Node = round_manager.players[id]
		if p == self or not is_instance_valid(p) or not p.is_alive or int(p.role) != wanted_role:
			continue
		var d2: float = p.global_position.distance_squared_to(global_position)
		if d2 >= best_d2:
			continue
		if not (_bot_can_detect_hider(p) if hidden_target else _bot_can_perceive(p)):
			continue
		best_d2 = d2
		best = p
	return best


func _bot_can_perceive(target: Node) -> bool:
	if target == null or not is_instance_valid(target):
		return false
	var gap: Vector3 = target.global_position - global_position
	gap.y = 0.0
	var distance := gap.length()
	if distance <= float(BOT_HEARING_RANGES[bot_difficulty]):
		return true
	if distance > float(BOT_VISUAL_RANGES[bot_difficulty]):
		return false
	return _has_line_of_sight(target)


## Disguised hiders are not automatically identified just because their player
## node exists. A seeker recognizes close inspected props, or conspicuous moving
## props in line of sight; stationary props at range remain genuinely hidden.
func _bot_can_detect_hider(target: Node) -> bool:
	if target == null or not is_instance_valid(target):
		return false
	var distance := GameConstants.combat_ground_distance(self, target)
	var inspect_range: float = float([2.45, 2.85, 3.25][bot_difficulty])
	var movement_range: float = float([6.5, 8.5, 11.0][bot_difficulty])
	# Outside the farthest detection radius LOS cannot change the result.
	if distance > maxf(inspect_range, movement_range):
		return false
	if not _has_line_of_sight(target):
		return false
	if distance <= inspect_range:
		return true
	var movement := Vector2(target.velocity.x, target.velocity.z).length()
	var movement_threshold: float = float([3.8, 2.4, 1.2][bot_difficulty])
	return movement >= movement_threshold and distance <= movement_range


func _best_hide_room(rooms: Array) -> int:
	var best := 1 if rooms.size() > 1 else 0
	var best_score := -INF
	var seeker_spawn: Vector3 = rooms[0]["center"] if not rooms.is_empty() else Vector3.ZERO
	for i in rooms.size():
		var spots: Array = rooms[i]["spots"]
		if i == 0 or spots.is_empty():
			continue
		var center: Vector3 = rooms[i]["center"]
		# Static map-quality score: distance from the known seeker start plus the
		# number of authored hiding options. No live seeker position is consulted.
		var score := center.distance_squared_to(seeker_spawn) * 0.035 + float(spots.size()) * 1.5 + randf() * 0.4
		if score > best_score:
			best_score = score
			best = i
	return best


func _safest_hide_spot(spots: Array) -> Vector3:
	var best: Vector3 = spots[0]
	var best_score := -INF
	var space := get_world_3d().direct_space_state
	for spot_value in spots:
		var spot: Vector3 = spot_value
		var score := randf() * 0.2
		# Count nearby walls/furniture as cover in four directions. This is map
		# geometry available equally to a human looking at the room.
		for direction in [Vector3.RIGHT, Vector3.LEFT, Vector3.FORWARD, Vector3.BACK]:
			var q := PhysicsRayQueryParameters3D.create(spot + Vector3.UP * 0.7, spot + Vector3.UP * 0.7 + direction * 2.6, GameConstants.LAYER_WORLD)
			if not space.intersect_ray(q).is_empty():
				score += 1.0
		if score > best_score:
			best_score = score
			best = spot
	return best

func _hs_try_catch_nearby(catch_d2: float, chance: float) -> void:
	if round_manager == null or _push_timer > 0.0:
		return
	var best: Node = null
	var best_d2 := catch_d2
	for id in round_manager.players:
		var p: Node = round_manager.players[id]
		if p == self or not is_instance_valid(p) or not p.is_alive or int(p.role) != GameConstants.HS_ROLE_HIDER:
			continue
		var d2: float = p.global_position.distance_squared_to(global_position)
		if d2 >= best_d2:
			continue
		if not _bot_can_detect_hider(p):
			continue
		best_d2 = d2
		best = p
	if best != null and randf() <= chance:
		var dv: Vector3 = best.global_position - global_position
		facing_yaw = atan2(-dv.x, -dv.z)
		visuals.rotation.y = facing_yaw
		push_requested = true


func _nearest_enemy() -> Node:
	_ai_stats_target_searches += 1
	var best: Node = null
	var best_d2 := INF
	if round_manager != null:
		# Direct dictionary iteration: no temporary Array allocation, no SceneTree scan.
		for id in round_manager.players:
			var p: Node = round_manager.players[id]
			if p == self or not is_instance_valid(p) or not p.is_alive or not is_enemy(p):
				continue
			var d2: float = p.global_position.distance_squared_to(global_position)
			# Distance-first prune avoids perception raycasts for candidates that
			# could not replace the current nearest target.
			if d2 >= best_d2:
				continue
			if not _bot_can_perceive(p):
				continue
			best_d2 = d2
			best = p
		return best
	for p in get_tree().get_nodes_in_group("players"):
		if p == self or not p.is_alive or not is_enemy(p):
			continue
		var d2: float = p.global_position.distance_squared_to(global_position)
		if d2 >= best_d2:
			continue
		if not _bot_can_perceive(p):
			continue
		best_d2 = d2
		best = p
	return best


func _nearest_other_player() -> Node:
	return _nearest_enemy()


# ---------------------------------------------------------------------------
# Effects

func _setup_particles() -> void:
	land_particles = CPUParticles3D.new()
	land_particles.emitting = false
	land_particles.one_shot = true
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	var calm := bool(SettingsManager.get_setting("reduced_motion"))
	land_particles.amount = 2 if calm else (2 if preset == SettingsManager.PRESET_POTATO else (4 if preset == SettingsManager.PRESET_LOW else 10))
	land_particles.lifetime = 0.45
	land_particles.explosiveness = 1.0
	land_particles.mesh = _puff_mesh()
	land_particles.direction = Vector3(0, 1, 0)
	land_particles.spread = 80.0
	land_particles.initial_velocity_min = 1.5
	land_particles.initial_velocity_max = 3.0
	land_particles.gravity = Vector3(0, -3.0, 0)
	land_particles.scale_amount_min = 0.5
	land_particles.scale_amount_max = 1.0
	land_particles.color = Color(1, 1, 1, 0.8)
	land_particles.emission_shape = CPUParticles3D.EMISSION_SHAPE_SPHERE
	land_particles.emission_sphere_radius = 0.3
	land_particles.position = Vector3(0, 0.1, 0)
	add_child(land_particles)
	# Dash trail: world-space sparks left behind while dashing (quality-scaled).
	dash_trail = CPUParticles3D.new()
	dash_trail.emitting = false
	dash_trail.amount = 2 if calm else (2 if preset == SettingsManager.PRESET_POTATO else (8 if preset == SettingsManager.PRESET_LOW else (16 if preset == SettingsManager.PRESET_MEDIUM else 24)))
	dash_trail.lifetime = 0.38
	dash_trail.explosiveness = 0.35
	dash_trail.local_coords = false
	dash_trail.mesh = _puff_mesh()
	dash_trail.direction = Vector3(0, 1, 0)
	dash_trail.spread = 55.0
	dash_trail.initial_velocity_min = 0.6
	dash_trail.initial_velocity_max = 1.8
	dash_trail.gravity = Vector3(0, -1.5, 0)
	dash_trail.scale_amount_min = 0.45
	dash_trail.scale_amount_max = 0.95
	dash_trail.color = Color(0.5, 0.9, 1.0, 0.9)
	dash_trail.emission_shape = CPUParticles3D.EMISSION_SHAPE_SPHERE
	dash_trail.emission_sphere_radius = 0.32
	dash_trail.position = Vector3(0, 0.75, 0)
	add_child(dash_trail)


## "Where am I?" helper, drawn only on the local player's screen: a white ring with a dark outline on the
## floor (readable on any tile colour, even one that matches the player's colour) and a bobbing arrow.
func _build_local_marker() -> void:
	var ring := MeshInstance3D.new()
	ring.name = "LocalRing"
	ring.mesh = Scenery.torus(0.74, 0.86, 28, 6)
	ring.material_override = Scenery.mat(Color(1, 1, 1), 0.5, true, 0.9)
	ring.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	ring.position = Vector3(0, 0.05, 0)
	add_child(ring)
	var outline := MeshInstance3D.new()
	outline.name = "LocalRingOutline"
	outline.mesh = Scenery.torus(0.86, 0.95, 28, 6)
	outline.material_override = Scenery.mat(Color(0.05, 0.05, 0.1), 0.5, true, 0.85)
	outline.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	outline.position = Vector3(0, 0.045, 0)
	add_child(outline)
	var cone := CylinderMesh.new()
	cone.top_radius = 0.0
	cone.bottom_radius = 0.2
	cone.height = 0.4
	cone.radial_segments = 8
	cone.rings = 1
	_marker_arrow = MeshInstance3D.new()
	_marker_arrow.name = "LocalArrow"
	_marker_arrow.mesh = cone
	_marker_arrow.material_override = Scenery.mat(Color(1.0, 0.9, 0.2), 0.4, true)
	_marker_arrow.rotation.x = PI                 # tip points down at the player
	_marker_arrow.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	_marker_arrow.position = Vector3(0, 3.0, 0)
	add_child(_marker_arrow)


func _tick_marker(delta: float) -> void:
	if _marker_arrow == null or not is_instance_valid(_marker_arrow):
		return
	_marker_t += delta
	_marker_arrow.position.y = 3.0 + sin(_marker_t * 4.0) * 0.1
	_marker_arrow.visible = is_alive


## Power-up from the floor (runs on every peer: the aura is visual; the effect is read by the owner's movement code).
func _shield_material(color: Color) -> ShaderMaterial:
	var mat := ShaderMaterial.new()
	mat.shader = SHIELD_SHADER
	mat.set_shader_parameter("glow_color", Color(color.r, color.g, color.b, 0.55))
	mat.set_shader_parameter("pulse_speed", 5.0)
	mat.set_shader_parameter("pulse_amount", 0.35)
	mat.set_shader_parameter("rim_power", 5.0)
	mat.set_shader_parameter("emission_strength", 4.0)
	return mat


func _magnet_material(color: Color) -> ShaderMaterial:
	var mat := ShaderMaterial.new()
	mat.shader = MAGNET_SHADER
	mat.set_shader_parameter("glow_color", Color(color.r, color.g, color.b, 0.55))
	mat.set_shader_parameter("swirl_speed", 3.0)
	mat.set_shader_parameter("pulse_speed", 4.0)
	mat.set_shader_parameter("emission_strength", 4.0)
	return mat


## Power-up from the floor (runs on every peer: the aura is visual; the effect is read by the owner's movement code).
func apply_powerup(type: int, duration: float) -> void:
	_pu_type = type
	_pu_time = duration
	if type == MAGNET_PU:
		# Magnet state changed: mark every player's carrier list dirty so each
		# authority rebuilds its own cache next tick.
		if round_manager != null:
			for p in round_manager.players.values():
				p._magnet_candidates_stale = true
	if _pu_aura == null or not is_instance_valid(_pu_aura):
		var aura_quality: int = int(SettingsManager.get_setting("graphics_preset"))
		var cheap_aura := SettingsManager == null or aura_quality == SettingsManager.PRESET_POTATO
		_pu_aura = MeshInstance3D.new()
		_pu_aura.mesh = Scenery.sphere(1.15, 8 if cheap_aura else 14, 5 if cheap_aura else 8)
		_pu_aura.position = Vector3(0, 1.0, 0)
		_pu_aura.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
		add_child(_pu_aura)
	var cols: Array[Color] = [Color(1.0, 0.85, 0.12), Color(0.35, 0.95, 0.4), Color(0.3, 0.85, 1.0), Color(1.0, 0.45, 0.15), Color(0.9, 0.25, 0.9)]
	var col := cols[clampi(type, 0, 4)]
	# Shield and magnet are drawn as open cylinders; the sphere aura is only
	# useful for the remaining rounded power-ups.
	_pu_aura.visible = type != SHIELD_PU and type != MAGNET_PU
	var cheap_aura := SettingsManager != null and int(SettingsManager.get_setting("graphics_preset")) == SettingsManager.PRESET_POTATO
	if type == SHIELD_PU and not cheap_aura:
		_pu_aura.material_override = _shield_material(col)
	else:
		# POTATO: every aura (shield included) keeps the cheap translucent look
		# instead of the animated emission / swirl shaders.
		_pu_aura.material_override = Scenery.mat(col, 0.3, true, 0.3)
	if _pu_field != null and is_instance_valid(_pu_field):
		_pu_field.queue_free()
		_pu_field = null
	# Persistent open cylinder around shield/magnet carriers (quality-scaled:
	# skipped on POTATO, flat translucent on LOW, animated shader above).
	if _pu_cyl != null and is_instance_valid(_pu_cyl):
		_pu_cyl.queue_free()
		_pu_cyl = null
	if (type == SHIELD_PU or type == MAGNET_PU) and not cheap_aura:
		_pu_cyl = MeshInstance3D.new()
		var cyl_r := 1.35 if type == SHIELD_PU else MAGNET_RANGE
		_pu_cyl.mesh = Scenery.cylinder(cyl_r, cyl_r, 2.3, 28)
		_pu_cyl.position = Vector3(0, 1.15, 0)
		_pu_cyl.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
		if type == SHIELD_PU:
			_pu_cyl.material_override = _shield_material(col) if int(SettingsManager.get_setting("graphics_preset")) != SettingsManager.PRESET_LOW else Scenery.mat(col, 0.22, true, 0.3)
		else:
			_pu_cyl.material_override = _magnet_material(col) if int(SettingsManager.get_setting("graphics_preset")) != SettingsManager.PRESET_LOW else Scenery.mat(col, 0.14, true, 0.3)
		var preset := int(SettingsManager.get_setting("graphics_preset"))
		var sparks := 0
		if preset == SettingsManager.PRESET_HIGH:
			sparks = 24
		elif preset == SettingsManager.PRESET_MEDIUM:
			sparks = 14
		elif preset == SettingsManager.PRESET_LOW:
			sparks = 6
		if sparks > 0:
			var fx := CPUParticles3D.new()
			fx.name = "CylinderSparks"
			fx.amount = sparks
			fx.lifetime = 1.1
			fx.preprocess = 0.8
			fx.local_coords = true
			fx.mesh = _puff_mesh()
			fx.direction = Vector3(0, 1, 0)
			fx.spread = 18.0
			fx.initial_velocity_min = 0.7
			fx.initial_velocity_max = 1.7
			fx.gravity = Vector3(0, 0.35, 0)
			fx.scale_amount_min = 0.32
			fx.scale_amount_max = 0.7
			fx.color = Color(col.r, col.g, col.b, 0.8)
			fx.emission_shape = CPUParticles3D.EMISSION_SHAPE_SPHERE
			fx.emission_sphere_radius = maxf(0.4, cyl_r * 0.92)
			fx.position = Vector3(0, -1.0, 0)
			_pu_cyl.add_child(fx)
		add_child(_pu_cyl)
	if bool(SettingsManager.get_setting("effects")):
		_spawn_ability_cylinder(global_position + Vector3(0, 0.12, 0), col, 2.4, 3.0, 0.7)
		_spawn_burst(global_position + Vector3(0, 1.0, 0), Color(col.r, col.g, col.b, 0.95), 12 if _visual_quality() == 0 else 28, 7.5)
	if is_local:
		GameManager.vibrate(30)


func clear_powerup() -> void:
	if _pu_cyl != null and is_instance_valid(_pu_cyl):
		_pu_cyl.queue_free()
	_pu_cyl = null
	if _pu_field != null and is_instance_valid(_pu_field):
		_pu_field.queue_free()
	_pu_field = null
	_pu_type = -1
	_pu_time = 0.0
	if _pu_aura != null and is_instance_valid(_pu_aura):
		_pu_aura.queue_free()
	_pu_aura = null
	if round_manager != null:
		for p in round_manager.players.values():
			p._magnet_candidates_stale = true


func _tick_powerup(delta: float) -> void:
	if _pu_time <= 0.0:
		return
	_pu_time -= delta
	if _pu_time <= 0.0 or not is_alive:
		clear_powerup()
	else:
		# Intensify shield pulse and magnet swirl as the power-up nears expiry.
		var urgency = clamp((2.0 - _pu_time) / 2.0, 0.0, 1.0)
		if _pu_type == SHIELD_PU and _pu_aura != null and is_instance_valid(_pu_aura):
			var mat := _pu_aura.material_override
			if mat is ShaderMaterial:
				mat.set_shader_parameter("pulse_amount", 0.35 + urgency * 0.25)
				mat.set_shader_parameter("emission_strength", 4.0 + urgency * 3.0)
		elif _pu_type == MAGNET_PU and _pu_field != null and is_instance_valid(_pu_field):
			var mat := _pu_field.material_override
			if mat is ShaderMaterial:
				mat.set_shader_parameter("swirl_speed", 3.0 + urgency * 2.0)
				mat.set_shader_parameter("emission_strength", 4.0 + urgency * 3.0)
		# Blink the aura in the last two seconds, whatever the power-up is.
		if _pu_time < 2.0 and _pu_aura != null and is_instance_valid(_pu_aura):
			_pu_aura.visible = int(_pu_time * 6.0) % 2 == 0


static var _puff_mesh_cache: Mesh = null

func _puff_mesh() -> Mesh:
	if _puff_mesh_cache != null:
		return _puff_mesh_cache
	var s := SphereMesh.new()
	s.radius = 0.12
	s.height = 0.24
	s.radial_segments = Scenery.detail_segments(6)
	s.rings = Scenery.detail_rings(3)
	# Cheap default material for the landing dust (bursts use the arena-owned
	# puff mesh and override it with the burst shader when effects are allowed).
	# vertex_color_use_as_albedo lets CPUParticles3D.color tint each particle.
	var m := StandardMaterial3D.new()
	m.albedo_color = Color(1, 1, 1, 0.85)
	m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	m.vertex_color_use_as_albedo = true
	s.material = m
	_puff_mesh_cache = s
	return s

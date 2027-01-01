# Phase 2B Boss Showcase Script
# Displays all five Story bosses with their actual visual profiles and procedural kits
# Uses the real ContenderVisuals pipeline (Phase 2A) and boss kits (Phase 2B)

extends Node3D

# Boss identity data (from boss_identity.gd PROFILES dict)
const BOSS_GROM = "boss_grom"
const BOSS_BOINGA = "boss_boinga"
const BOSS_MONITOR = "boss_monitor"
const BOSS_ECHO = "boss_echo"
const BOSS_CHAMPION = "boss_champion"

const BOSS_NAMES = {
	BOSS_GROM: "ROKKO",
	BOSS_BOINGA: "ZUMBO",
	BOSS_MONITOR: "VEXOR",
	BOSS_ECHO: "MIRROX",
	BOSS_CHAMPION: "ZENTRAX",
}

# Hardcoded boss colors - no dictionary lookups that cause scope issues
const C_BODY_1 = Color(0.82, 0.14, 0.08)
const C_BODY_2 = Color(0.58, 0.95, 0.22)
const C_BODY_3 = Color(0.32, 0.18, 0.66)
const C_BODY_4 = Color(0.95, 0.30, 0.72)
const C_BODY_5 = Color(1.0, 0.82, 0.30)

const C_ACCENT_1 = Color(1.0, 0.42, 0.10)
const C_ACCENT_2 = Color(1.0, 0.84, 0.15)
const C_ACCENT_3 = Color(0.10, 0.88, 1.0)
const C_ACCENT_4 = Color(0.12, 0.90, 0.98)
const C_ACCENT_5 = Color(0.45, 0.16, 0.78)

const C_DETAIL_1 = Color(0.15, 0.14, 0.16)
const C_DETAIL_2 = Color(0.12, 0.22, 0.15)
const C_DETAIL_3 = Color(0.09, 0.12, 0.20)
const C_DETAIL_4 = Color(0.12, 0.10, 0.16)
const C_DETAIL_5 = Color(0.88, 0.86, 0.80)

const KIT_IDS_1 = "grom_charger"
const KIT_IDS_2 = "boinga_spring"
const KIT_IDS_3 = "monitor_visor"
const KIT_IDS_4 = "echo_split"
const KIT_IDS_5 = "champion_royal"

var Boss_POSITIONS = [
	Vector3(-12, 0.5, 0),
	Vector3(-6, 0.5, 0),
	Vector3(0, 0.5, 0),
	Vector3(6, 0.5, 0),
	Vector3(12, 0.5, 0),
]

# Method dispatch: map index to build parameters
func _dispatch_build(visuals, i) -> void:
	var body_colors = [C_BODY_1, C_BODY_2, C_BODY_3, C_BODY_4, C_BODY_5]
	var accent_colors = [C_ACCENT_1, C_ACCENT_2, C_ACCENT_3, C_ACCENT_4, C_ACCENT_5]
	var detail_colors = [C_DETAIL_1, C_DETAIL_2, C_DETAIL_3, C_DETAIL_4, C_DETAIL_5]
	var kit_ids = [KIT_IDS_1, KIT_IDS_2, KIT_IDS_3, KIT_IDS_4, KIT_IDS_5]
	visuals.build(body_colors[i], detail_colors[i], accent_colors[i])
	visuals.set_boss_kit(kit_ids[i])
	# Diagnostic: confirm the real model, skeleton and kit actually attached.
	var skel: Skeleton3D = visuals.get_visible_skeleton()
	print("[DIAG] boss %d model_root=%s skeleton=%s bones=%d kit=%s kit_nodes=%d" % [
		i,
		str(visuals.model_root != null),
		str(skel != null),
		(skel.get_bone_count() if skel != null else -1),
		visuals.boss_kit_id,
		visuals.boss_kit_nodes.size(),
	])

func _ready() -> void:
	# Lighting
	var KEY_LIGHT = DirectionalLight3D.new()
	KEY_LIGHT.rotation_degrees = Vector3(-38, 32, 0)
	KEY_LIGHT.light_energy = 0.86
	KEY_LIGHT.light_color = Color(1.0, 0.97, 0.9)
	add_child(KEY_LIGHT)

	var FILL_LIGHT = DirectionalLight3D.new()
	FILL_LIGHT.rotation_degrees = Vector3(-12, -125, 0)
	FILL_LIGHT.light_energy = 0.30
	FILL_LIGHT.light_color = Color(0.72, 0.84, 1.0)
	add_child(FILL_LIGHT)

	var RIMLIGHT = DirectionalLight3D.new()
	RIMLIGHT.rotation_degrees = Vector3(-62, 190, 0)
	RIMLIGHT.light_energy = 0.30
	RIMLIGHT.light_color = Color(1.0, 0.95, 0.75)
	add_child(RIMLIGHT)

	# Camera
	var CAM = Camera3D.new()
	CAM.position = Vector3(0, 3.0, -17)
	CAM.fov = 60.0
	CAM.near = 0.05
	CAM.far = 50.0
	add_child(CAM)
	# look_at needs the node in the tree; do it after add_child.
	CAM.look_at(Vector3(0, 1.1, 0))

	# World environment (properties live on the inner Environment resource)
	var env = Environment.new()
	env.background_mode = Environment.BG_COLOR
	env.background_color = Color(0.10, 0.12, 0.30, 1.0)
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.ambient_light_color = Color(0.72, 0.82, 1.0)
	env.ambient_light_energy = 0.60
	env.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env.tonemap_exposure = 0.98
	env.adjustment_enabled = true
	env.adjustment_brightness = 1.0
	env.adjustment_contrast = 1.03
	env.adjustment_saturation = 1.06
	var WORLD_ENV = WorldEnvironment.new()
	WORLD_ENV.environment = env
	add_child(WORLD_ENV)
	CAM.environment = env

	# Showcase all five bosses
	var boss_names = ["ROKKO", "ZUMBO", "VEXOR", "MIRROX", "ZENTRAX"]
	# Camera sits on -Z looking toward +Z, so +X renders on the LEFT of frame.
	# Step from +12 down to -12 so ROKKO is first (far left) left-to-right.
	var boss_positions = [Vector3(10, 0.0, 0), Vector3(5, 0.0, 0), Vector3(0, 0.0, 0), Vector3(-5, 0.0, 0), Vector3(-10, 0.0, 0)]

	# Simple ground so the characters read as standing and cast shadows.
	var ground := MeshInstance3D.new()
	var plane := PlaneMesh.new()
	plane.size = Vector2(40, 20)
	ground.mesh = plane
	var gmat := StandardMaterial3D.new()
	gmat.albedo_color = Color(0.16, 0.18, 0.26)
	gmat.roughness = 0.95
	ground.material_override = gmat
	ground.position = Vector3(0, -0.01, 0)
	add_child(ground)

	for i in range(5):
		var boss_name: String = boss_names[i]
		var boss_pos: Vector3 = boss_positions[i]

		# Create ContenderVisuals node
		var visuals = ContenderVisuals.new()
		visuals.name = "Boss " + str(i + 1) + " " + boss_name
		visuals.position = boss_pos
		visuals.rotation.y = PI
		add_child(visuals)

		# Build with correct colors based on index
		_dispatch_build(visuals, i)

		# Add name label
		var label = Label3D.new()
		label.text = boss_name
		label.position = Vector3(0, 1.6, 0)
		label.billboard = true
		label.no_depth_test = true
		label.font_size = 24
		visuals.add_child(label)

	print("Showcase initialized: 5 bosses")
	print("Bosses: ROKKO, ZUMBO, VEXOR, MIRROX, ZENTRAX")
	print("Camera: position=(0, 3.0, -17), target=(0, 1.1, 0)")
	print("Ready for viewport rendering.")

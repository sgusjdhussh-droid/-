extends RefCounted
## Procedural accessory kits for the five Story bosses (Phase 2B).
##
## Pure geometry: no imported assets, no animation tracks, no skeleton changes.
## Each kit returns parts grouped by an existing bone name; ContenderVisuals
## attaches them with BoneAttachment3D so they follow the normal procedural
## animation.  Geometry is deliberately small and low-poly so it reads at a
## distance without hiding the eyes, arms or feet.

const Scenery := preload("res://scripts/scenery.gd")

## Bones that exist in contender.glb.  Kits may only reference these; the test
## checks the list against the live skeleton as well.
const BONES := [
	"Root", "Torso", "Head",
	"Arm_L", "Hand_L", "Arm_R", "Hand_R",
	"Leg_L", "Foot_L", "Leg_R", "Foot_R",
	"Eye_L", "Eye_R", "Jaw",
]

const ORANGE := Color(1.0, 0.40, 0.07)
const CHARCOAL := Color(0.16, 0.14, 0.15)
const LIME := Color(0.62, 0.95, 0.20)
const SPRING_YELLOW := Color(1.0, 0.86, 0.16)
const BOOT_TEAL := Color(0.08, 0.55, 0.46)
const CYAN := Color(0.12, 0.88, 1.0)
const NAVY := Color(0.07, 0.10, 0.22)
const PINK := Color(1.0, 0.32, 0.72)
const DARK := Color(0.10, 0.09, 0.14)
const GOLD := Color(1.0, 0.82, 0.22)
const ROYAL := Color(0.42, 0.14, 0.72)
const GEM := Color(0.95, 0.30, 0.62)


static func _root(bone: String) -> Node3D:
	var node := Node3D.new()
	node.name = "BossKit_" + bone
	return node


static func _part(parent: Node3D, mesh: Mesh, color: Color, pos: Vector3,
		rot := Vector3.ZERO, unshaded := false) -> MeshInstance3D:
	var mi := Scenery.mesh_instance(mesh, Scenery.mat(color, 0.55, unshaded), pos, false)
	mi.rotation_degrees = rot
	parent.add_child(mi)
	return mi


## Returns [{"bone": String, "node": Node3D}, ...] for a kit id, or [].
static func build(kit_id: String) -> Array:
	match kit_id:
		"grom_charger":
			return _grom_charger()
		"boinga_spring":
			return _boinga_spring()
		"monitor_visor":
			return _monitor_visor()
		"echo_split":
			return _echo_split()
		"champion_royal":
			return _champion_royal()
	return []


## ROKKO: forward-charging horns and chunky shoulder reinforcement.
static func _grom_charger() -> Array:
	var head := _root("Head")
	# Two low horns angled outward.  Cylinders point along local +Y, so the Z
	# rotation leans them out; the small X tilt leans them forward.
	_part(head, Scenery.cylinder(0.0, 0.085, 0.34, 8), ORANGE,
		Vector3(0.27, 0.50, 0.03), Vector3(-10, 0, -26))
	_part(head, Scenery.cylinder(0.0, 0.085, 0.34, 8), ORANGE,
		Vector3(-0.27, 0.50, 0.03), Vector3(-10, 0, 26))
	# Reinforced brow plate, kept above the eyes.
	_part(head, Scenery.box(Vector3(0.36, 0.08, 0.14)), CHARCOAL,
		Vector3(0.0, 0.56, 0.38), Vector3(-18, 0, 0))
	var torso := _root("Torso")
	for side in [-1.0, 1.0]:
		_part(torso, Scenery.box(Vector3(0.22, 0.14, 0.30)), CHARCOAL,
			Vector3(side * 0.44, 0.30, 0.0), Vector3(0, 0, side * -12))
		_part(torso, Scenery.box(Vector3(0.17, 0.05, 0.24)), ORANGE,
			Vector3(side * 0.44, 0.39, 0.0), Vector3(0, 0, side * -12))
	return [{"bone": "Head", "node": head}, {"bone": "Torso", "node": torso}]


## ZUMBO: oversized spring boots and a bouncy antenna.
static func _boinga_spring() -> Array:
	var head := _root("Head")
	# A short spring stack with a bright ball on top: visible from every angle.
	_part(head, Scenery.torus(0.055, 0.105, 10, 6), SPRING_YELLOW, Vector3(0.0, 0.66, 0.05))
	_part(head, Scenery.torus(0.055, 0.105, 10, 6), SPRING_YELLOW, Vector3(0.0, 0.75, 0.05))
	_part(head, Scenery.sphere(0.075, 10, 5), LIME, Vector3(0.0, 0.85, 0.05))
	var left := _root("Foot_L")
	var right := _root("Foot_R")
	for root in [left, right]:
		for i in 3:
			_part(root, Scenery.torus(0.10, 0.17, 10, 6), SPRING_YELLOW,
				Vector3(0.0, 0.02 + 0.08 * i, 0.0))
		var shell := _part(root, Scenery.sphere(0.18, 12, 6), BOOT_TEAL,
			Vector3(0.0, 0.15, -0.03))
		shell.scale = Vector3(1.10, 0.88, 1.38)
	return [{"bone": "Head", "node": head},
		{"bone": "Foot_L", "node": left}, {"bone": "Foot_R", "node": right}]


## VEXOR: a slim cyan brow visor, temple fins and a single tall antenna.
static func _monitor_visor() -> Array:
	var head := _root("Head")
	_part(head, Scenery.box(Vector3(0.68, 0.06, 0.12)), CYAN,
		Vector3(0.0, 0.57, 0.52), Vector3(-6, 0, 0))
	for side in [-1.0, 1.0]:
		_part(head, Scenery.box(Vector3(0.09, 0.20, 0.16)), NAVY,
			Vector3(side * 0.40, 0.49, 0.20), Vector3(0, side * -18, side * 10))
	# Antenna: a thin stalk with a bright tip, the strongest distant silhouette.
	_part(head, Scenery.cylinder(0.012, 0.022, 0.36, 6), NAVY,
		Vector3(0.25, 0.80, 0.02), Vector3(4, 0, 0))
	_part(head, Scenery.sphere(0.055, 8, 4), CYAN, Vector3(0.25, 0.99, 0.02), Vector3.ZERO, true)
	var torso := _root("Torso")
	for side in [-1.0, 1.0]:
		_part(torso, Scenery.box(Vector3(0.11, 0.06, 0.26)), NAVY,
			Vector3(side * 0.42, 0.30, 0.01), Vector3(0, 0, side * -8))
		_part(torso, Scenery.box(Vector3(0.12, 0.02, 0.27)), CYAN,
			Vector3(side * 0.42, 0.35, 0.01), Vector3(0, 0, side * -8))
	return [{"bone": "Head", "node": head}, {"bone": "Torso", "node": torso}]


## MIRROX: deliberately asymmetrical head shards and mismatched shoulders.
static func _echo_split() -> Array:
	var head := _root("Head")
	# Tall cyan fin on the left, small pink plate on the right.
	_part(head, Scenery.box(Vector3(0.10, 0.30, 0.16)), CYAN,
		Vector3(0.28, 0.54, 0.04), Vector3(0, 18, -24))
	_part(head, Scenery.box(Vector3(0.15, 0.10, 0.16)), PINK,
		Vector3(-0.27, 0.48, 0.10), Vector3(0, -12, 18))
	# A half-visor shard over one eye sells the "mirrored" trickster read.
	_part(head, Scenery.box(Vector3(0.26, 0.055, 0.06)), CYAN,
		Vector3(0.14, 0.55, 0.56), Vector3(-4, -12, 0))
	var torso := _root("Torso")
	_part(torso, Scenery.box(Vector3(0.16, 0.10, 0.30)), CYAN,
		Vector3(0.44, 0.30, 0.0), Vector3(0, 0, -12))
	var pad := _part(torso, Scenery.sphere(0.13, 10, 5), PINK,
		Vector3(-0.44, 0.29, 0.0))
	pad.scale = Vector3(1.15, 0.80, 1.0)
	return [{"bone": "Head", "node": head}, {"bone": "Torso", "node": torso}]


## ZENTRAX: a royal crown, purple pauldrons with gold trim and a short cape.
static func _champion_royal() -> Array:
	var head := _root("Head")
	_part(head, Scenery.cylinder(0.30, 0.27, 0.15, 16), GOLD, Vector3(0.0, 0.64, 0.05))
	for i in 5:
		var a := float(i) * TAU / 5.0
		_part(head, Scenery.cylinder(0.0, 0.055, 0.20, 6), GOLD,
			Vector3(cos(a) * 0.24, 0.80, 0.05 + sin(a) * 0.24))
	_part(head, Scenery.cylinder(0.0, 0.065, 0.30, 6), GOLD, Vector3(0.0, 0.87, 0.05))
	_part(head, Scenery.sphere(0.055, 8, 4), GEM, Vector3(0.0, 0.66, 0.35))
	var torso := _root("Torso")
	for side in [-1.0, 1.0]:
		_part(torso, Scenery.box(Vector3(0.20, 0.11, 0.28)), ROYAL,
			Vector3(side * 0.44, 0.31, 0.0), Vector3(0, 0, side * -10))
		_part(torso, Scenery.box(Vector3(0.22, 0.04, 0.30)), GOLD,
			Vector3(side * 0.44, 0.38, 0.0), Vector3(0, 0, side * -10))
	# Short cape/collar plate behind the torso, small enough not to clip legs.
	_part(torso, Scenery.box(Vector3(0.36, 0.40, 0.06)), ROYAL,
		Vector3(0.0, 0.12, -0.25), Vector3(6, 0, 0))
	return [{"bone": "Head", "node": head}, {"bone": "Torso", "node": torso}]

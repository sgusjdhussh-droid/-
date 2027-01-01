extends RefCounted
## Builds the geometry of every map into the arena node.
## build() returns a Dictionary describing the map:
##   spawns        : Array[Vector3]         spawn points (arena maps, group 0)
##   spawn_groups  : Array[Array]           houses: [hider spawns, seeker spawns]
##   bot_radius    : float                  bots try to stay inside this radius (arena maps)
##   bot_min_radius: float                  ... and outside this one (donut)
##   cam_radius    : float                  spectator camera orbit radius
##   cam_height    : float
##   kind          : 0 arena, 1 house, 2 trampoline arena
##   rooms / graph : houses only, used by hide-and-seek bots for navigation
## Usage: const MapBuilder := preload("res://scripts/map_builder.gd")

const GameConstants := preload("res://scripts/game_constants.gd")
const Scenery := preload("res://scripts/scenery.gd")
const PropsLib := preload("res://scripts/props.gd")
const HammerScene := preload("res://scenes/obstacles/rotating_hammer.tscn")
const PlatformScene := preload("res://scenes/obstacles/moving_platform.tscn")
const TileScene := preload("res://scenes/obstacles/falling_floor_tile.tscn")
const BumperScript := preload("res://scripts/obstacles/bumper.gd")
const ArenaLayerScript := preload("res://scripts/obstacles/arena_layer.gd")
const FloorZoneScript := preload("res://scripts/obstacles/floor_zone.gd")

## Floor tier ratios for the tiered arenas: each entry is the outer radius of the next tier,
## as a fraction of the full radius. The last tier left is the solid core.
const TIER_RATIOS := [0.80, 0.60, 0.42]
const TIER_RATIOS_SMALL := [0.75, 0.55]
const MAP_CLOUD := 0
const MAP_RING := 1
const MAP_TILES := 2
const MAP_ISLANDS := 3
const MAP_DONUT := 4
const MAP_VILLA := 5
const MAP_FLAT := 6
const MAP_BOUNCE_DOME := 7
const MAP_NEON_SPRINGS := 8
const MAP_CANDY_CLOUD := 9
const MAP_SKY_BOUNCE := 10
const MAP_PINBALL_BOUNCE := 11
const MAP_TWISTER := 12
const MAP_SCHOOL := 13
const MAP_WAREHOUSE := 14
const MAP_MUSEUM := 15
const MAP_FAMILY_FLAT := 16
const MAP_PLAZA := 17
const MAP_MINI_TILES := 18
const MAP_SPLIT_RING := 19
const MAP_ICE_RINK := 20
const MAP_CONVEYOR_MILL := 21
const MAP_WIND_TUNNEL := 22
const MAP_RACE_RUSH := 23
const MAP_VANISH_FLOOR := 24
const MAP_SWIM_RUN := 25
const WaterZoneScript := preload("res://scripts/obstacles/water_zone.gd")

const HOUSE_FURNITURE_SCALE := 1.15
const HOUSE_WALL_H := 5.0     # tall rooms: jumping never touches the ceiling and the camera has room
# Wayfinding identities are deliberately independent of room type: two bedrooms
# still receive different colours and block codes, so every room is memorable.
const ROOM_IDENTITY_COLORS := [
	Color("#d4ace9"), Color("#8bcce8"), Color("#9bd5bd"),
	Color("#ebcb81"), Color("#ad9bea"), Color("#82cec9"),
	Color("#e8aacc"), Color("#b9d998"), Color("#efb58b"),
	Color("#9aaeea"), Color("#dfa8b5"), Color("#96c5b1"),
]

# Curated rather than alternating blindly: the bright original palette remains
# on the maps where its candy/party identity fits, while the more architectural
# and competitive maps keep the restrained refreshed palette.
const LEGACY_PALETTE_MAPS := [MAP_CLOUD, MAP_TILES, MAP_ISLANDS, MAP_DONUT, MAP_VILLA,
	MAP_BOUNCE_DOME, MAP_CANDY_CLOUD, MAP_PINBALL_BOUNCE, MAP_SCHOOL, MAP_MUSEUM, MAP_MINI_TILES]
static var _legacy_palette := false


static func uses_legacy_palette(map_id: int) -> bool:
	return map_id in LEGACY_PALETTE_MAPS


static func _palette_color(refreshed: Color, legacy: Color) -> Color:
	return legacy if _legacy_palette else refreshed


## Assigns the generated photographic library to every map object while keeping
## emissive/translucent gameplay markers on their lightweight flat material.
static func _map_mat(color: Color, roughness := 0.7, unshaded := false, alpha := 1.0) -> Material:
	if unshaded or alpha < 1.0:
		return Scenery.mat(color, roughness, unshaded, alpha)
	var c := Color(color.r, color.g, color.b, alpha)
	var max_c := maxf(c.r, maxf(c.g, c.b))
	var min_c := minf(c.r, minf(c.g, c.b))
	var saturation := max_c - min_c
	var surface := "concrete"
	if roughness <= 0.58 or saturation < 0.09:
		surface = "metal"
	elif c.r > c.g * 1.13 and c.g > c.b * 1.10 and roughness < 0.88:
		surface = "wood"
	elif saturation > 0.34 and roughness < 0.84:
		surface = "rubber"
	elif roughness > 0.91:
		surface = "stone"
	return Scenery.surface_mat(surface, c, roughness, 1.35)


static func build(map_id: int, arena: Node3D, archive_preview := false) -> Dictionary:
	# Old saves/network packets may still contain a retired duplicate ID. Keep
	# construction deterministic and safe even when build() is called directly.
	if map_id < 0 or map_id >= GameConstants.MAPS.size() or (not archive_preview and not GameConstants.map_is_active(map_id)):
		map_id = MAP_CLOUD
	_legacy_palette = uses_legacy_palette(map_id)
	var info := {}
	match map_id:
		MAP_TWISTER:
			info = _build_twister(arena)
		MAP_RING:
			info = _build_ring(arena)
		MAP_TILES:
			info = _build_tiles(arena)
		MAP_ISLANDS:
			info = _build_islands(arena)
		MAP_DONUT:
			info = _build_donut(arena)
		MAP_VILLA:
			info = _build_house(arena, 4, 3, 9.5, 9.5, 7771, 0)
		MAP_FLAT:
			info = _build_house(arena, 3, 2, 9.0, 9.0, 4242, 1)
		MAP_FAMILY_FLAT:
			info = _build_house(arena, 4, 2, 9.5, 9.5, 5151, 5)
		MAP_PLAZA:
			info = _build_plaza(arena)
		MAP_MINI_TILES:
			info = _build_mini_tiles(arena)
		MAP_SPLIT_RING:
			info = _build_split_ring(arena)
		MAP_ICE_RINK:
			info = _build_ice_rink(arena)
		MAP_CONVEYOR_MILL:
			info = _build_conveyor_mill(arena)
		MAP_WIND_TUNNEL:
			info = _build_wind_tunnel(arena)
		MAP_SCHOOL:
			info = _build_school(arena)
		MAP_WAREHOUSE:
			info = _build_house(arena, 3, 3, 10.0, 10.0, 1802, 3)
		MAP_MUSEUM:
			info = _build_house(arena, 4, 2, 10.0, 10.0, 1803, 4)
		MAP_RACE_RUSH:
			info = _build_race_rush(arena)
		MAP_VANISH_FLOOR:
			info = _build_vanish_floor(arena)
		MAP_SWIM_RUN:
			info = _build_swim_run(arena)
		MAP_BOUNCE_DOME:
			info = _build_trampoline(arena, 0)
		MAP_NEON_SPRINGS:
			info = _build_trampoline(arena, 1)
		MAP_CANDY_CLOUD:
			info = _build_trampoline(arena, 2)
		MAP_SKY_BOUNCE:
			info = _build_trampoline(arena, 3)
		MAP_PINBALL_BOUNCE:
			info = _build_trampoline(arena, 4)
		_:
			info = _build_cloud(arena)
	info["palette_style"] = "legacy" if _legacy_palette else "refreshed"
	# One final pass over the whole arena: batches walls, furniture, decor pieces,
	# trampoline pads, hoops, lamp pools and everything else that is static.
	# Per-tier passes already collapsed the floor rings; those MMIs are not
	# MeshInstance3D and are skipped here. Scripted subtrees (obstacles, zones,
	# players) are never touched.
	_batch_meshes(arena)
	return info


# ---------------------------------------------------------------------------
# Shared helpers

static func _ring_spawns(count: int, radius: float, offset := 0.0, y := 0.6) -> Array:
	var out: Array = []
	for i in count:
		var a := float(i) * TAU / float(count) + offset
		out.append(Vector3(cos(a) * radius, y, sin(a) * radius))
	return out


static func _static_disc(arena: Node3D, radius: float, color: Color, side: Color, pos := Vector3.ZERO) -> StaticBody3D:
	var body := StaticBody3D.new()
	body.collision_layer = 1
	body.collision_mask = 0
	body.position = pos
	var shape := CollisionShape3D.new()
	var cyl := CylinderShape3D.new()
	cyl.radius = radius
	cyl.height = 1.0
	shape.shape = cyl
	shape.position.y = -0.5
	body.add_child(shape)
	body.add_child(Scenery.mesh_instance(Scenery.cylinder(radius, radius - 0.4, 1.0, 48), _map_mat(color, 0.7), Vector3(0, -0.5, 0)))
	# Stepped engineered substructure replaces the old pointed cone silhouette.
	body.add_child(Scenery.mesh_instance(Scenery.cylinder(radius - 0.4, radius * 0.72, 0.8, 32), _map_mat(side, 0.9), Vector3(0, -1.35, 0)))
	body.add_child(Scenery.mesh_instance(Scenery.cylinder(radius * 0.72, radius * 0.48, 0.7, 28), _map_mat(side.darkened(0.12), 0.92), Vector3(0, -2.05, 0)))
	body.add_child(Scenery.mesh_instance(Scenery.cylinder(radius * 0.48, radius * 0.30, 0.6, 24), _map_mat(side.darkened(0.22), 0.94), Vector3(0, -2.70, 0)))
	var rim := MeshInstance3D.new()
	var torus := Scenery.torus(radius - 0.4, radius + 0.1, 48, 8)
	rim.mesh = torus
	rim.material_override = _map_mat(Color(1, 1, 1), 0.5)
	rim.position.y = -0.05
	body.add_child(rim)
	arena.add_child(body)
	return body


## ---------------------------------------------------------------------------
## Tiered floors (Sudden Death)
## The floor of an arena is built from concentric tiers instead of one solid disc, so Sudden Death
## can drop the outer tier, then the next, and the survivors are really pushed together.
## Nothing overlaps: each tier owns its own ring of collision segments plus its own checker tiles,
## so there is no coplanar ridge under the players' feet.
## Returns {"outer", "middle", "inner", "all"} (all = outer -> inner).
static func _tiered_disc(arena: Node3D, radius: float, color: Color, side: Color, _cell := 2.0,
		ratios: Array = TIER_RATIOS) -> Dictionary:
	var bounds: Array = [radius]
	for r in ratios:
		bounds.append(radius * float(r))
	var seg_count := 24 if radius >= 12.0 else (20 if radius >= 8.0 else 16)
	var tiers: Array = []
	for i in bounds.size():
		var r_out := float(bounds[i])
		var r_in := 0.0
		if i + 1 < bounds.size():
			r_in = float(bounds[i + 1])
		var tier := _make_tier(arena, i, i + 1 < bounds.size())
		# Every surviving tier shares one exact top material and elevation. The
		# arena reads as one calm disc before and during Sudden Death rather than
		# square paving clipped into rings.
		var plate: Color = color
		if r_in <= 0.05:
			# Solid core: a single cylinder, so no seams under the last survivors.
			var cshape := CollisionShape3D.new()
			var cyl := CylinderShape3D.new()
			cyl.radius = r_out
			cyl.height = 1.0
			cshape.shape = cyl
			cshape.position.y = -0.5
			tier.add_child(cshape)
			tier.add_child(Scenery.mesh_instance(Scenery.cylinder(r_out, r_out - 0.3, 1.0, 40),
				Scenery.floor_mat(plate, 0.72, 3.0), Vector3(0, -0.5, 0)))
		else:
			# Ring tier: short slabs around the circle (same trick the donut map uses).
			var width := r_out - r_in
			var mid := (r_out + r_in) * 0.5
			var seg_len := TAU * mid / float(seg_count) * 1.14
			for k in seg_count:
				var a := float(k) * TAU / float(seg_count)
				var pos := Vector3(cos(a) * mid, 0.0, sin(a) * mid)
				var shape := CollisionShape3D.new()
				var box := BoxShape3D.new()
				box.size = Vector3(width, 1.0, seg_len)
				shape.shape = box
				shape.position = pos + Vector3(0, -0.5, 0)
				shape.rotation.y = -a
				tier.add_child(shape)
			# One exact annular visual removes the radial box seams/overlaps while
			# the hidden collision slabs remain slightly overlapped and watertight.
			tier.add_child(Scenery.mesh_instance(Scenery.annulus(r_in, r_out, 1.0, 56),
				Scenery.floor_mat(plate, 0.72, 3.0), Vector3(0, -0.5, 0)))
		# No square checker overlay: the authored annulus/cylinder itself is the
		# level visible surface, aligned exactly with its collision top.
		tiers.append(tier)

	var outer: Node3D = tiers[0]
	# Classic floating-island underside + white rim live on the outer tier, so they break away with it.
	outer.add_child(Scenery.mesh_instance(Scenery.cylinder(radius - 0.4, radius * 0.72, 0.8, 36),
		_map_mat(side, 0.9), Vector3(0, -1.35, 0)))
	outer.add_child(Scenery.mesh_instance(Scenery.cylinder(radius * 0.72, radius * 0.48, 0.7, 28),
		_map_mat(side.darkened(0.12), 0.92), Vector3(0, -2.05, 0)))
	outer.add_child(Scenery.mesh_instance(Scenery.cylinder(radius * 0.48, radius * 0.30, 0.6, 24),
		_map_mat(side.darkened(0.22), 0.94), Vector3(0, -2.70, 0)))
	var rim := MeshInstance3D.new()
	rim.mesh = Scenery.torus(radius - 0.4, radius + 0.1, 48, 8)
	rim.material_override = _map_mat(Color(1, 1, 1), 0.5)
	rim.position.y = -0.05
	outer.add_child(rim)
	# Ring slabs of each tier share one cached mesh + material: collapse them into
	# MultiMesh instances. MMIs are parented to their own tier, so Sudden Death
	# still drops them exactly as before.
	for t in tiers:
		_batch_meshes(t)
	return {
		"outer": outer,
		"middle": tiers[mini(1, tiers.size() - 1)],
		"inner": tiers[tiers.size() - 1],
		"all": tiers,
		"radii": bounds,
	}


## `drops` false builds the solid core: a plain StaticBody3D that Sudden Death can never remove,
## so there is always a small island left to fight on.
static func _make_tier(arena: Node3D, index: int, drops: bool) -> Node3D:
	var tier := StaticBody3D.new()
	if drops:
		tier.set_script(ArenaLayerScript)
		tier.set("layer_index", index)
	tier.name = "FloorTier%d" % index
	tier.position = Vector3.ZERO
	arena.obstacles_root.add_child(tier)
	return tier


## Tier whose annulus contains `r` (used to parent obstacles so they fall with their own floor).
static func _tier_at(tiers: Dictionary, r: float) -> Node3D:
	var list: Array = tiers.get("all", [])
	var radii: Array = tiers.get("radii", [])
	for i in list.size():
		if i + 1 >= radii.size():
			return list[i]
		if r >= float(radii[i + 1]):
			return list[i]
	return list[list.size() - 1]


## Square floor built from three nested tiers (the plaza).
static func _tiered_box(arena: Node3D, half: float, color: Color, side: Color,
		ratios: Array = [0.70, 0.46]) -> Dictionary:
	var bounds: Array = [half]
	for r in ratios:
		bounds.append(half * float(r))
	var tiers: Array = []
	for i in bounds.size():
		var outer_h := float(bounds[i])
		var inner_h := 0.0
		if i + 1 < bounds.size():
			inner_h = float(bounds[i + 1])
		var tier := _make_tier(arena, i, i + 1 < bounds.size())
		# Square shrink stages follow the same comfort rule as circular arenas:
		# one level, coherent material across every surviving tier.
		var plate: Color = color
		if inner_h <= 0.05:
			tier.add_child(_slab_shape(Vector3(outer_h * 2.0, 1.0, outer_h * 2.0), Vector3(0, -0.5, 0)))
			tier.add_child(Scenery.mesh_instance(Scenery.box(Vector3(outer_h * 2.0, 1.0, outer_h * 2.0)),
				Scenery.floor_mat(plate, 0.72, 3.0), Vector3(0, -0.5, 0), false))
		else:
			var band := outer_h - inner_h
			var mid := (outer_h + inner_h) * 0.5
			var strips := [
				{"size": Vector3(outer_h * 2.0, 1.0, band), "pos": Vector3(0, -0.5, mid)},
				{"size": Vector3(outer_h * 2.0, 1.0, band), "pos": Vector3(0, -0.5, -mid)},
				{"size": Vector3(band, 1.0, inner_h * 2.0), "pos": Vector3(mid, -0.5, 0)},
				{"size": Vector3(band, 1.0, inner_h * 2.0), "pos": Vector3(-mid, -0.5, 0)},
			]
			# The four strips form one square ring. They share the same top height and
			# material; no raised decorative plates create visual or physical ridges.
			for st in strips:
				var size: Vector3 = st["size"]
				var pos: Vector3 = st["pos"]
				tier.add_child(_slab_shape(size, pos))
				tier.add_child(Scenery.mesh_instance(Scenery.box(size), Scenery.floor_mat(plate, 0.72, 3.0), pos, false))
		tiers.append(tier)
	var outer_tier: Node3D = tiers[0]
	outer_tier.add_child(Scenery.mesh_instance(Scenery.cylinder(half * 0.98, half * 0.3, half * 0.5, 32),
		_map_mat(side, 0.9), Vector3(0, -1.0 - half * 0.25, 0), false))
	for t in tiers:
		_batch_meshes(t)
	return {"outer": outer_tier, "middle": tiers[mini(1, tiers.size() - 1)],
		"inner": tiers[tiers.size() - 1], "all": tiers, "radii": bounds}


static func _slab_shape(size: Vector3, pos: Vector3) -> CollisionShape3D:
	var shape := CollisionShape3D.new()
	var box := BoxShape3D.new()
	box.size = size
	shape.shape = box
	shape.position = pos
	return shape


## Solid bouncy posts. Parented to the floor tier they stand on, so they fall away with it.
static func _bumpers(parent: Node3D, positions: Array, color: Color) -> void:
	for bp in positions:
		var bumper := Node3D.new()
		bumper.set_script(BumperScript)
		bumper.name = "Bumper%d" % parent.get_child_count()
		bumper.set("color", color)
		bumper.position = bp
		parent.add_child(bumper)


static func _sweeper(arena: Node3D, pos: Vector3, arm: float, speed: float, color: Color, height := 0.55,
		parent: Node3D = null) -> void:
	var s := HammerScene.instantiate()
	s.configure(arm, speed, height, color, true, 0.0, Vector3(1.2, 0.5, 0.8))
	s.pole_height = 2.2
	s.knockback = 9.0
	s.round_manager = arena.round_manager
	s.position = pos
	var host: Node3D = parent if parent != null else arena.obstacles_root
	host.add_child(s)


static func _hammer(arena: Node3D, pos: Vector3, arm: float, speed: float, color: Color, phase := 0.0,
		parent: Node3D = null) -> void:
	var h := HammerScene.instantiate()
	h.configure(arm, speed, 1.0, color, false, phase)
	h.round_manager = arena.round_manager
	h.position = pos
	var host: Node3D = parent if parent != null else arena.obstacles_root
	host.add_child(h)


static func _crumble_ring(arena: Node3D, count: int, radius: float, tile_size: Vector3,
		parent: Node3D = null) -> void:
	var host: Node3D = parent if parent != null else arena.obstacles_root
	# V9: every ring tile gets the SAME size and is narrow enough that its inner edge never reaches the
	# neighbour (tiles are rotated around the ring, so a fixed width used to overlap on the inside).
	var fit_width := 2.0 * (radius - tile_size.x * 0.5) * sin(PI / float(count)) - 0.1
	var ring_size := Vector3(tile_size.x - 0.06, tile_size.y, minf(tile_size.z, fit_width))
	for i in count:
		var a := float(i) * TAU / float(count)
		var tile := TileScene.instantiate()
		tile.name = "RingTile%d" % i
		var surface_colors := [Color(0.33, 0.47, 0.52), Color(0.43, 0.40, 0.48), Color(0.58, 0.45, 0.28)]
		tile.configure(ring_size, surface_colors[i % surface_colors.size()])
		tile.position = Vector3(cos(a) * radius, -0.2, sin(a) * radius)
		tile.rotation.y = -a
		host.add_child(tile)


static func _is_low_quality() -> bool:
	# LOW and POTATO share the weak-device paths; POTATO adds its own reductions.
	return int(SettingsManager.get_setting("graphics_preset")) in [SettingsManager.PRESET_LOW, SettingsManager.PRESET_POTATO]


const _BATCH_MIN_INSTANCES := 2

## Merge static MeshInstance3D under `root` into MultiMeshInstance3D groups.
## Guarantees:
##  - subtrees with a script are never touched, so moving obstacles (hammers,
##    sweepers, falling tiles, FloorZones) and anything spawned later (players)
##    keep their individual transforms;
##  - collision (CollisionShape3D / StaticBody3D bodies) is never touched;
##  - groups are keyed on (mesh resource, material resource, cast_shadow,
##    visibility range): only identical geometry+material collapses;
##  - groups of 1 stay individual.
## Multi-surface meshes stay individual because their materials are per-surface.
static func _batch_meshes(root: Node3D) -> void:
	var groups: Dictionary = {}
	_collect_batch(root, Transform3D.IDENTITY, true, groups)
	var idx := 0
	for key in groups:
		var entries: Array = groups[key]
		if entries.size() < _BATCH_MIN_INSTANCES:
			continue
		var first: MeshInstance3D = entries[0]["mi"]
		var mmi := MultiMeshInstance3D.new()
		mmi.name = "Batch%d" % idx
		idx += 1
		var mm := MultiMesh.new()
		mm.transform_format = MultiMesh.TRANSFORM_3D
		mm.mesh = first.mesh
		mm.instance_count = entries.size()
		var i := 0
		for e in entries:
			var mi := e["mi"] as MeshInstance3D
			mm.set_instance_transform(i, e["xform"])
			i += 1
		mmi.multimesh = mm
		var mat: Material = first.material_override
		if mat == null and first.mesh.surface_get_material_count() > 0:
			mat = first.mesh.surface_get_material(0)
		mmi.material_override = mat
		mmi.cast_shadow = first.cast_shadow
		mmi.visibility_range_begin = first.visibility_range_begin
		mmi.visibility_range_end = first.visibility_range_end
		mmi.visibility_range_begin_margin = first.visibility_range_begin_margin
		mmi.visibility_range_end_margin = first.visibility_range_end_margin
		root.add_child(mmi)
		for e in entries:
			var mi := e["mi"] as MeshInstance3D
			mi.get_parent().remove_child(mi)
			mi.free()


static var _pool_mat: StandardMaterial3D

## Shared lamp pool material: flat warm light with additive blend. One instance
## for every lamp pool in every map - pools batch into a MultiMesh instead of
## one unique material each. Appearance is identical to the previous per-lamp dup.
static func _lamp_pool_mat() -> StandardMaterial3D:
	if _pool_mat == null:
		var m := StandardMaterial3D.new()
		m.albedo_color = Color(1.0, 0.9, 0.55, 0.16)
		m.roughness = 1.0
		m.metallic = 0.0
		m.metallic_specular = 0.35
		m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
		m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
		m.blend_mode = BaseMaterial3D.BLEND_MODE_ADD
		_pool_mat = m
	return _pool_mat


static func _collect_batch(node: Node, parent_xform: Transform3D, is_root: bool, groups: Dictionary) -> void:
	# A scripted node means a dynamic subtree (obstacles, floor zones, players):
	# leave every visual child alone.
	if not is_root and node.get_script() != null:
		return
	var xform := parent_xform
	if not is_root and node is Node3D:
		xform = parent_xform * (node as Node3D).transform
	if node is MeshInstance3D:
		_add_batch_candidate(node as MeshInstance3D, xform, groups)
		return
	for child in node.get_children():
		_collect_batch(child, xform, false, groups)


static func _add_batch_candidate(mi: MeshInstance3D, xform: Transform3D, groups: Dictionary) -> void:
	var mesh := mi.mesh
	if mesh == null:
		return
	if mesh.get_surface_count() != 1:
		return   # multi-surface meshes stay individual
	var mat: Material = mi.material_override
	if mat == null and mesh.surface_get_material_count() > 0:
		mat = mesh.surface_get_material(0)
	if mat == null:
		return
	var key := "%d|%d|%d|%s|%s" % [mesh.get_instance_id(), mat.get_instance_id(), int(mi.cast_shadow),
		"%.4f" % mi.visibility_range_begin, "%.4f" % mi.visibility_range_end]
	if not groups.has(key):
		groups[key] = []
	groups[key].append({"mi": mi, "xform": xform})


static func _sky_decor(arena: Node3D, sea_y := -16.0) -> void:
	# Professional high-altitude context: atmospheric shelf, stepped terraces,
	# broad-canopy trees and engineered signal structures. No puff-cloud fields.
	var radius := 120.0 if _is_low_quality() else 160.0
	Scenery.build_atmospheric_horizon(arena.decor_root, sea_y, radius, 4242)
	# One pool of water waits under every map: the world is water and ice only.
	Scenery.build_water_floor(arena.decor_root, GameConstants.FALL_Y - 0.4, 190.0)   # wave crests reach the kill plane


static func _balloons(arena: Node3D, ring_radius: float) -> void:
	# Kept under the historical helper name for call-site compatibility. These
	# are architectural wayfinding beacons, not balloons or cone-like ornaments.
	if _is_low_quality():
		return
	var metals := [Color(0.31, 0.38, 0.43), Color(0.38, 0.33, 0.46), Color(0.30, 0.45, 0.45)]
	for i in 3:
		var a := float(i) * TAU / 3.0 + 0.3
		var pos := Vector3(cos(a) * ring_radius, 0.0, sin(a) * ring_radius)
		var tower := Node3D.new()
		tower.name = "SignalBeacon%d" % i
		tower.position = pos
		arena.decor_root.add_child(tower)
		tower.add_child(Scenery.mesh_instance(Scenery.cylinder(0.55, 0.75, 0.35, 12), Scenery.surface_mat("concrete", metals[i].lightened(0.3), 0.9, 0.8), Vector3(0, 0.18, 0), false))
		tower.add_child(Scenery.mesh_instance(Scenery.cylinder(0.10, 0.14, 5.0, 8), Scenery.surface_mat("metal", Color(0.8, 0.82, 0.85), 0.5, 0.6), Vector3(0, 2.65, 0), false))
		tower.add_child(Scenery.mesh_instance(Scenery.box(Vector3(1.8, 0.12, 0.12)), Scenery.surface_mat("hazard", Color(1, 1, 1), 0.5, 0.8), Vector3(0, 4.4, 0), false))
		var marker := Scenery.mesh_instance(Scenery.box(Vector3(0.75, 0.75, 0.10)), _map_mat(GameConstants.ARENA_PALETTE[i], 0.62), Vector3(0.48, 3.75, 0), false)
		tower.add_child(marker)


# ---------------------------------------------------------------------------
# MAP 0: Cloud Arena (large) - the original arena: sweeper, 3 hammers, crumbling ring, bridges

static func _build_cloud(arena: Node3D) -> Dictionary:
	var radius := 13.0
	var tiers := _tiered_disc(arena, radius,
		_palette_color(Color(0.42, 0.50, 0.55), Color(1.0, 0.6, 0.2)),
		_palette_color(Color(0.25, 0.30, 0.38), Color(0.5, 0.35, 0.7)), 2.0)
	var core: Node3D = tiers["inner"]
	core.add_child(Scenery.mesh_instance(Scenery.cylinder(1.6, 1.6, 0.2, 32), _map_mat(Color(1, 1, 1), 0.5), Vector3(0, -0.05, 0)))

	# The centre sweeper lives on the solid core, so it survives until the very end.
	var sweeper := HammerScene.instantiate()
	sweeper.name = "CenterSweeper"
	sweeper.configure(4.0, 1.05, 0.55, Color(1.0, 0.56, 0.16), true, 0.0, Vector3(1.2, 0.5, 0.8))
	sweeper.pole_height = 2.2
	sweeper.knockback = 9.0
	sweeper.round_manager = arena.round_manager
	core.add_child(sweeper)

	# The three hammers stand on the tier that holds radius 9: they fall away with that floor.
	var hammer_tier := _tier_at(tiers, 9.0)
	var speeds := [1.3, -1.6, 1.9]
	var colors := [Color(0.95, 0.27, 0.27), Color(0.62, 0.36, 0.95), Color(0.2, 0.85, 0.95)]
	for i in 3:
		var a := float(i) * TAU / 3.0 + PI / 2.0
		var hammer := HammerScene.instantiate()
		hammer.name = "Hammer%d" % i
		hammer.configure(3.0, speeds[i], 1.0, colors[i], false, float(i) * 2.1)
		hammer.round_manager = arena.round_manager
		hammer.position = Vector3(cos(a) * 9.0, 0.0, sin(a) * 9.0)
		hammer_tier.add_child(hammer)

	_crumble_ring(arena, 32, 14.5, Vector3(2.75, 0.4, 2.8), tiers["outer"])

	var island_colors := [Color(0.45, 0.9, 0.3), Color(1.0, 0.42, 0.72)] if _legacy_palette else [Color(0.38, 0.56, 0.42), Color(0.55, 0.39, 0.48)]
	for i in 2:
		var sign_x := 1.0 if i == 0 else -1.0
		var island := Scenery.build_island(arena, Vector3(26.0 * sign_x, 0.0, 0.0), 3.6, island_colors[i], Color(1.0, 0.6, 0.2), true)
		island.name = "Island%d" % i
		island.add_child(Scenery.mesh_instance(Scenery.cylinder(0.25, 0.3, 3.5, 10), _map_mat(Color(1, 1, 1), 0.6), Vector3(0, 1.75, -2.2)))
		island.add_child(Scenery.mesh_instance(Scenery.box(Vector3(1.2, 0.7, 0.05)), _map_mat(island_colors[i].lightened(0.2), 0.6), Vector3(0.6, 3.1, -2.2)))
		var platform := PlatformScene.instantiate()
		platform.name = "Bridge%d" % i
		platform.configure(Vector3(18.0 * sign_x, -0.25, 0.0), Vector3(21.0 * sign_x, -0.25, 0.0), 6.0, Color(0.62, 0.36, 0.95), 0.5 * float(i))
		platform.round_manager = arena.round_manager
		arena.obstacles_root.add_child(platform)

	_sky_decor(arena)
	_balloons(arena, 20.0)
	return {
		"kind": 0, "spawns": _ring_spawns(12, 5.2, TAU / 24.0), "bot_radius": 7.2, "bot_min_radius": 0.0,
		"cam_radius": 24.0, "cam_height": 15.0, "shrinkable": true,
	}


# ---------------------------------------------------------------------------
# MAP 1: Mini Ring (small) - one tight platform, a fast sweeper, crumbling rim

# MAP 12: Twister Arena — safe central spawns and opposing sweepers.
static func _build_twister(arena: Node3D) -> Dictionary:
	var radius := 14.0
	var tiers := _tiered_disc(arena, radius, Color(0.28, 0.55, 0.56), Color(0.24, 0.29, 0.40), 2.0)
	var core: Node3D = tiers["inner"]
	var mid_tier := _tier_at(tiers, 6.0)
	var outer_tier := _tier_at(tiers, 10.0)
	_sweeper(arena, Vector3(-6.0, 0, 0), 3.2, 1.1, Color(1.0, 0.38, 0.23), 0.55, mid_tier)
	_sweeper(arena, Vector3(6.0, 0, 0), 3.2, -1.1, Color(0.62, 0.36, 0.95), 0.55, mid_tier)
	_hammer(arena, Vector3(0, 0, 10.0), 2.0, 1.3, Color(1.0, 0.8, 0.2), 0.0, outer_tier)
	_hammer(arena, Vector3(0, 0, -10.0), 2.0, -1.3, Color(1.0, 0.8, 0.2), 1.5, outer_tier)
	# Two solid bumper posts on the middle tier: they bounce players toward the sweepers.
	_bumpers(mid_tier, [Vector3(0, 0, 4.4), Vector3(0, 0, -4.4)], Color(0.2, 0.85, 0.95))
	_crumble_ring(arena, 28, 15.5, Vector3(2.9, 0.4, 2.9), tiers["outer"])
	_sky_decor(arena)
	_balloons(arena, 21.0)
	return {
		"kind": 0, "spawns": _ring_spawns(12, 3.0, TAU / 24.0), "bot_radius": 8.0, "bot_min_radius": 0.0,
		"cam_radius": 25.0, "cam_height": 16.0, "shrinkable": true,
	}


static func _build_ring(arena: Node3D) -> Dictionary:
	var radius := 8.0
	var tiers := _tiered_disc(arena, radius, Color(0.28, 0.55, 0.63), Color(0.28, 0.31, 0.44), 2.0, TIER_RATIOS_SMALL)
	var core: Node3D = tiers["inner"]
	var mid_tier := _tier_at(tiers, 5.6)
	_sweeper(arena, Vector3.ZERO, 3.2, 1.5, Color(1.0, 0.45, 0.2), 0.55, core)
	_hammer(arena, Vector3(5.6, 0, 0), 1.9, -1.8, Color(0.95, 0.27, 0.27), 0.0, mid_tier)
	_hammer(arena, Vector3(-5.6, 0, 0), 1.9, 1.8, Color(0.62, 0.36, 0.95), 1.5, mid_tier)
	_crumble_ring(arena, 22, 9.6, Vector3(2.9, 0.4, 2.9), tiers["outer"])
	_sky_decor(arena)
	_balloons(arena, 16.0)
	# Spawns avoid the two hammer poles (at +/-x): use the top and bottom arcs.
	var spawns: Array = []
	for i in 12:
		var a := float(i) * TAU / 12.0 + TAU / 24.0
		var r := 4.6 if i % 2 == 0 else 3.6
		var p := Vector3(cos(a) * r, 0.6, sin(a) * r)
		if absf(p.z) < 1.4 and absf(p.x) > 3.0:
			p.z = 2.2 * (1.0 if p.z >= 0.0 else -1.0)
		spawns.append(p)
	return {
		"kind": 0, "spawns": spawns, "bot_radius": 5.2, "bot_min_radius": 0.0,
		"cam_radius": 18.0, "cam_height": 12.0, "shrinkable": true,
	}


# ---------------------------------------------------------------------------
# MAP 2: Tile Rush (large) - a stable tiled field around a solid centre.
# V9.1: stepping on a tile never makes it fall; the sweeper supplies the danger.

static func _build_tiles(arena: Node3D) -> Dictionary:
	var cell := 3.2
	var n := 4        # grid -4..4 => 9 x 9
	var center_body := StaticBody3D.new()
	center_body.name = "MainPlatform"
	center_body.collision_layer = 1
	center_body.collision_mask = 0
	var cshape := CollisionShape3D.new()
	var cbox := BoxShape3D.new()
	cbox.size = Vector3(cell * 3.0, 1.0, cell * 3.0)
	cshape.shape = cbox
	cshape.position.y = -0.5
	center_body.add_child(cshape)
	center_body.add_child(Scenery.mesh_instance(Scenery.box(Vector3(cell * 3.0, 1.0, cell * 3.0)), _map_mat(Color(1.0, 0.6, 0.2), 0.7), Vector3(0, -0.5, 0)))
	for ix in range(-1, 2):
		for iz in range(-1, 2):
			var center_colors: Array = GameConstants.ARENA_PALETTE if _legacy_palette else [Color(0.37, 0.52, 0.56), Color(0.47, 0.43, 0.51), Color(0.60, 0.47, 0.30)]
			var c: Color = center_colors[(absi(ix) * 2 + absi(iz) + 1) % center_colors.size()]
			center_body.add_child(Scenery.mesh_instance(Scenery.box(Vector3(cell * 0.99, 0.12, cell * 0.99)), Scenery.floor_mat(c, 0.6), Vector3(float(ix) * cell, 0.0, float(iz) * cell), false))
	arena.add_child(center_body)
	var idx := 0
	for ix in range(-n, n + 1):
		for iz in range(-n, n + 1):
			if absi(ix) <= 1 and absi(iz) <= 1:
				continue
			var tile := TileScene.instantiate()
			tile.name = "Tile%d" % idx
			idx += 1
			var tile_colors: Array = GameConstants.ARENA_PALETTE if _legacy_palette else [Color(0.34, 0.49, 0.54), Color(0.45, 0.41, 0.50), Color(0.58, 0.46, 0.30)]
			tile.visual_pitch = cell
			tile.configure(Vector3(cell - 0.08, 0.4, cell - 0.08), tile_colors[(absi(ix) + absi(iz)) % tile_colors.size()], false)
			tile.position = Vector3(float(ix) * cell, -0.2, float(iz) * cell)
			arena.obstacles_root.add_child(tile)
	_sweeper(arena, Vector3.ZERO, 3.3, 1.35, Color(0.95, 0.27, 0.27), 0.55)
	_sky_decor(arena)
	_balloons(arena, 24.0)
	return {
		"kind": 0, "spawns": _ring_spawns(12, 4.3, TAU / 24.0), "bot_radius": 12.5, "bot_min_radius": 0.0,
		"cam_radius": 30.0, "cam_height": 20.0, "shrinkable": false, "stable_tiles": true,
	}


# ---------------------------------------------------------------------------
# MAP 3: Island Hop (medium) - a centre island with four satellite islands reached by shuttle bridges

static func _build_islands(arena: Node3D) -> Dictionary:
	var tiers := _tiered_disc(arena, 6.0,
		_palette_color(Color(0.38, 0.58, 0.43), Color(0.45, 0.9, 0.3)),
		_palette_color(Color(0.32, 0.34, 0.43), Color(0.55, 0.4, 0.75)), 2.0, TIER_RATIOS_SMALL)
	var core: Node3D = tiers["inner"]
	_sweeper(arena, Vector3.ZERO, 2.6, 1.7, Color(1.0, 0.56, 0.16), 0.55, core)
	# Four bumper posts guard the way to the bridges: the middle island squeezes the fight.
	_bumpers(_tier_at(tiers, 4.4), [Vector3(2.6, 0, 2.6), Vector3(-2.6, 0, 2.6),
		Vector3(2.6, 0, -2.6), Vector3(-2.6, 0, -2.6)], Color(1.0, 0.42, 0.72))
	var island_colors := [Color(1.0, 0.42, 0.72), Color(0.2, 0.85, 0.95), Color(1.0, 0.85, 0.12), Color(0.62, 0.36, 0.95)] if _legacy_palette else [Color(0.55, 0.39, 0.48), Color(0.30, 0.55, 0.60), Color(0.65, 0.53, 0.29), Color(0.44, 0.38, 0.58)]
	for i in 4:
		var a := float(i) * TAU / 4.0 + PI / 4.0
		var dir := Vector3(cos(a), 0.0, sin(a))
		var island := Scenery.build_island(arena, dir * 19.0, 3.6, island_colors[i], Color(1.0, 0.6, 0.2), true)
		island.name = "Island%d" % i
		island.add_child(Scenery.mesh_instance(Scenery.cylinder(0.25, 0.3, 3.0, 10), _map_mat(Color(1, 1, 1), 0.6), Vector3(0, 1.5, 0)))
		island.add_child(Scenery.mesh_instance(Scenery.sphere(0.5, 12, 6), _map_mat(island_colors[i].lightened(0.3), 0.5), Vector3(0, 3.1, 0)))
		var platform := PlatformScene.instantiate()
		platform.name = "Bridge%d" % i
		platform.configure(dir * 7.8 + Vector3(0, -0.25, 0), dir * 15.0 + Vector3(0, -0.25, 0), 5.0 + float(i) * 0.6, Color(0.62, 0.36, 0.95), 0.25 * float(i))
		platform.round_manager = arena.round_manager
		arena.obstacles_root.add_child(platform)
	_sky_decor(arena)
	_balloons(arena, 26.0)
	return {
		"kind": 0, "spawns": _ring_spawns(12, 3.9, TAU / 24.0), "bot_radius": 4.2, "bot_min_radius": 0.0,
		"cam_radius": 26.0, "cam_height": 17.0, "shrinkable": true,
	}


# ---------------------------------------------------------------------------
# MAP 4: Hammer Donut (small) - a ring-shaped track with a void in the middle

static func _build_donut(arena: Node3D) -> Dictionary:
	var mid := 9.0
	var width := 6.0
	var segs := 24
	var body := StaticBody3D.new()
	body.name = "MainPlatform"
	body.collision_layer = 1
	body.collision_mask = 0
	var seg_len := TAU * mid / float(segs) * 1.12
	for i in segs:
		var a := float(i) * TAU / float(segs)
		var pos := Vector3(cos(a) * mid, -0.5, sin(a) * mid)
		var shape := CollisionShape3D.new()
		var box := BoxShape3D.new()
		box.size = Vector3(width, 1.0, seg_len)
		shape.shape = box
		shape.position = pos
		shape.rotation.y = -a
		body.add_child(shape)
	# A single authored annulus has no tangential slab overlap or broken top seams.
	body.add_child(Scenery.mesh_instance(Scenery.annulus(mid - width * 0.5, mid + width * 0.5, 1.0, 64),
		Scenery.floor_mat(_palette_color(Color(0.34, 0.51, 0.57), Color(1.0, 0.6, 0.2)), 0.72, 1.6), Vector3(0, -0.5, 0)))
	# Stepped structural ring, not a pointed floating cone.
	body.add_child(Scenery.mesh_instance(Scenery.annulus(mid - width * 0.42, mid + width * 0.42, 0.65, 56),
		_map_mat(_palette_color(Color(0.30, 0.33, 0.43), Color(0.5, 0.35, 0.7)), 0.92), Vector3(0, -1.30, 0), false))
	_batch_meshes(body)
	arena.add_child(body)
	_hammer(arena, Vector3(0, 0, mid), 2.4, 1.7, Color(0.95, 0.27, 0.27), 0.0)
	_hammer(arena, Vector3(0, 0, -mid), 2.4, -2.0, Color(0.2, 0.85, 0.95), 1.0)
	# A tall decorative pillar in the void
	arena.decor_root.add_child(Scenery.mesh_instance(Scenery.cylinder(0.6, 1.2, 14.0, 12), _map_mat(Color(0.62, 0.36, 0.95), 0.7), Vector3(0, -7.0, 0)))
	_sky_decor(arena)
	_balloons(arena, 19.0)
	var spawns: Array = []
	for deg in [-50, -30, -10, 10, 30, 50, 130, 150, 170, 190, 210, 230]:
		var a := deg_to_rad(float(deg))
		spawns.append(Vector3(cos(a) * mid, 0.6, sin(a) * mid))
	return {
		"kind": 0, "spawns": spawns, "bot_radius": 11.0, "bot_min_radius": 6.8,
		"cam_radius": 22.0, "cam_height": 15.0,
	}


# ---------------------------------------------------------------------------
# HOUSES (hide and seek): a grid of rooms with doorways, furniture and free hiding spots

static func _wall(parent: Node3D, size: Vector3, pos: Vector3, color: Color) -> void:
	var body := StaticBody3D.new()
	body.name = "SolidBarrier"
	body.collision_layer = GameConstants.LAYER_WORLD
	body.collision_mask = 0
	body.position = pos
	body.add_to_group("solid_barriers")
	body.set_meta("barrier_size", size)
	var shape := CollisionShape3D.new()
	var box := BoxShape3D.new()
	box.size = size
	shape.shape = box
	body.add_child(shape)
	body.add_child(Scenery.mesh_instance(Scenery.box(size), _map_mat(color, 0.85), Vector3.ZERO))
	parent.add_child(body)


## Wall segment along X (horizontal=true) or along Z, optionally with a doorway in the middle.
static func _wall_with_door(parent: Node3D, center: Vector3, length: float, horizontal: bool, door: bool, height: float, thick: float, color: Color) -> void:
	var door_w := 2.4
	var door_h := 2.35
	if not door:
		var size := Vector3(length, height, thick) if horizontal else Vector3(thick, height, length)
		_wall(parent, size, center + Vector3(0, height * 0.5, 0), color)
		return
	var side := (length - door_w) * 0.5
	var off := door_w * 0.5 + side * 0.5
	if horizontal:
		_wall(parent, Vector3(side, height, thick), center + Vector3(-off, height * 0.5, 0), color)
		_wall(parent, Vector3(side, height, thick), center + Vector3(off, height * 0.5, 0), color)
		_wall(parent, Vector3(door_w, height - door_h, thick), center + Vector3(0, door_h + (height - door_h) * 0.5, 0), color)
	else:
		_wall(parent, Vector3(thick, height, side), center + Vector3(0, height * 0.5, -off), color)
		_wall(parent, Vector3(thick, height, side), center + Vector3(0, height * 0.5, off), color)
		_wall(parent, Vector3(thick, height - door_h, door_w), center + Vector3(0, door_h + (height - door_h) * 0.5, 0), color)


# ---------------------------------------------------------------------------
# TRAMPOLINE ARENAS: large spring floor + satellite bounce pads. The floor
# bodies carry a metadata impulse consumed by the owning player's controller.

static func _make_trampoline_surface(parent: Node3D, name_text: String, pos: Vector3,
		radius: float, color: Color, bounce_strength: float, rim_color: Color) -> StaticBody3D:
	var body := StaticBody3D.new()
	body.name = name_text
	body.position = pos
	body.collision_layer = GameConstants.LAYER_WORLD
	body.collision_mask = 0
	body.add_to_group("trampoline_surfaces")
	body.set_meta("bounce_strength", bounce_strength)
	var collision := CollisionShape3D.new()
	var cylinder := CylinderShape3D.new()
	cylinder.radius = radius
	cylinder.height = 0.48
	collision.shape = cylinder
	collision.position.y = -0.24
	body.add_child(collision)
	body.add_child(Scenery.mesh_instance(Scenery.cylinder(radius, radius, 0.48, 48), Scenery.surface_mat("metal", rim_color, 0.52, 1.4), Vector3(0, -0.24, 0)))
	body.add_child(Scenery.mesh_instance(Scenery.cylinder(radius - 0.12, radius - 0.12, 0.12, 48), Scenery.surface_mat("rubber", color, 0.88, 2.2), Vector3(0, 0.015, 0), false))
	var center := MeshInstance3D.new()
	var torus := Scenery.torus(radius * 0.72, radius * 0.78, 36, 8)
	center.mesh = torus
	center.material_override = _map_mat(Color.WHITE, 0.35, true)
	center.position.y = 0.09
	body.add_child(center)
	parent.add_child(body)
	return body


static func _make_parkour_block(parent: Node3D, name_text: String, top_center: Vector3,
		size: Vector3, color: Color, feature: String, rotation_x := 0.0) -> StaticBody3D:
	var body := StaticBody3D.new()
	body.name = name_text
	body.position = top_center
	body.rotation.x = rotation_x
	body.collision_layer = GameConstants.LAYER_WORLD
	body.collision_mask = 0
	body.add_to_group("trampoline_parkour")
	body.set_meta("parkour_feature", feature)
	var collision := CollisionShape3D.new()
	var box := BoxShape3D.new()
	box.size = size
	collision.shape = box
	collision.position.y = -size.y * 0.5
	body.add_child(collision)
	body.add_child(Scenery.mesh_instance(Scenery.box(size), _map_mat(color, 0.76),
		Vector3(0, -size.y * 0.5, 0), false))
	# A bright edge tells players which face is the safe landing top.
	body.add_child(Scenery.mesh_instance(Scenery.box(Vector3(size.x * 0.88, 0.08, size.z * 0.88)),
		_map_mat(color.lightened(0.24), 0.62), Vector3(0, 0.02, 0), false))
	parent.add_child(body)
	return body


static func _make_mountain_stage(parent: Node3D, name_text: String, top_center: Vector3,
		radius: float, height: float, color: Color) -> StaticBody3D:
	var body := StaticBody3D.new()
	body.name = name_text
	body.position = top_center
	body.collision_layer = GameConstants.LAYER_WORLD
	body.collision_mask = 0
	body.add_to_group("trampoline_parkour")
	body.add_to_group("trampoline_mountain")
	body.set_meta("parkour_feature", "mountain")
	var collision := CollisionShape3D.new()
	var cylinder := CylinderShape3D.new()
	cylinder.radius = radius
	cylinder.height = height
	collision.shape = cylinder
	collision.position.y = -height * 0.5
	body.add_child(collision)
	body.add_child(Scenery.mesh_instance(Scenery.cylinder(radius, radius * 1.06, height, 36),
		Scenery.surface_mat("stone", color, 0.96, 3.4), Vector3(0, -height * 0.5, 0), false))
	parent.add_child(body)
	return body


static func _build_trampoline(arena: Node3D, style: int) -> Dictionary:
	var legacy_palettes := [
		[Color(0.12, 0.82, 0.95), Color(0.22, 0.35, 0.92), Color(0.95, 0.36, 0.72)],
		[Color(0.12, 0.95, 0.82), Color(0.16, 0.18, 0.42), Color(0.72, 0.28, 1.0)],
		[Color(1.0, 0.48, 0.72), Color(0.55, 0.28, 0.92), Color(1.0, 0.82, 0.22)],
		[Color(0.42, 0.92, 0.55), Color(0.18, 0.55, 0.95), Color(0.95, 0.78, 0.3)],
		[Color(1.0, 0.48, 0.2), Color(0.24, 0.22, 0.42), Color(0.25, 0.88, 0.95)],
	]
	var refreshed_palettes := [
		[Color(0.26, 0.63, 0.70), Color(0.28, 0.36, 0.62), Color(0.64, 0.38, 0.55)],
		[Color(0.25, 0.68, 0.60), Color(0.20, 0.23, 0.39), Color(0.52, 0.34, 0.68)],
		[Color(0.68, 0.43, 0.56), Color(0.43, 0.34, 0.64), Color(0.70, 0.60, 0.29)],
		[Color(0.38, 0.66, 0.44), Color(0.28, 0.48, 0.68), Color(0.68, 0.59, 0.33)],
		[Color(0.70, 0.40, 0.25), Color(0.28, 0.27, 0.40), Color(0.30, 0.65, 0.69)],
	]
	var palettes: Array = legacy_palettes if _legacy_palette else refreshed_palettes
	var palette: Array = palettes[posmod(style, palettes.size())]
	var main_radius: float = [12.0, 11.0, 12.8, 11.8, 10.8][posmod(style, 5)]
	var bounce: float = [15.5, 16.5, 15.0, 17.0, 17.5][posmod(style, 5)]
	_make_trampoline_surface(arena, "CombatHubTrampoline", Vector3.ZERO, main_radius, palette[0], bounce, palette[1])

	# A single readable route runs from the combat hub to a real mountain summit.
	# Broad pads are brawl spaces; the empty air between them is the hazard.
	var launch_z := main_radius + 4.6
	var fork_z := main_radius + 13.0
	var merge_z := main_radius + 22.0
	var ridge_z := main_radius + 38.0
	var landing_z := main_radius + 53.0
	var mountain_z := main_radius + 67.0
	var fork_x := 4.1 + float(style % 3) * 0.35
	var route: Array = [Vector3.ZERO]

	_make_trampoline_surface(arena, "RouteLaunch", Vector3(0, 0.45, launch_z), 3.25,
		palette[2], bounce + 1.0, palette[1])
	route.append(Vector3(0, 0.55, launch_z))
	# Two optional recovery springs lengthen the opening route and give beginners
	# a readable alternative to the narrow centre line. They are real collidable
	# bounce pads, not decorative sprites.
	var recovery_z := launch_z + 8.0
	var recovery_route: Array = []
	for side in [-1.0, 1.0]:
		var recovery := Vector3(side * 6.0, 1.2, recovery_z)
		_make_trampoline_surface(arena, "RecoverySpring%s" % ("L" if side < 0.0 else "R"), recovery,
			2.55, palette[0] if side < 0.0 else palette[2], bounce + 0.6, palette[1])
		# Side springs are optional recovery choices, not sequential waypoints;
		# including both here would make bots zig-zag across the route.
		recovery_route.append(recovery + Vector3.UP * 0.1)
	var alternate_route: Array = []
	for side in [-1.0, 1.0]:
		var fork := Vector3(side * fork_x, 2.0, fork_z)
		_make_trampoline_surface(arena, "ForkSpring%s" % ("L" if side < 0.0 else "R"), fork,
			2.85, palette[0] if side < 0.0 else palette[2], bounce + 0.8, palette[1])
		# The left fork is the bot's main line; the right fork remains a real
		# alternate choice for people instead of a mandatory zig-zag waypoint.
		if side < 0.0:
			route.append(fork + Vector3.UP * 0.1)
		else:
			alternate_route.append(fork + Vector3.UP * 0.1)
	_make_trampoline_surface(arena, "ClimbEntrySpring", Vector3(0, 4.0, merge_z), 3.3,
		palette[2], bounce + 0.4, palette[1])
	route.append(Vector3(0, 4.1, merge_z))

	# Three separated climb blocks force deliberate jumps while still providing
	# enough room for two players to punch or recover from a near miss.
	var climb_positions := [
		Vector3(-1.7 if style % 2 == 0 else 1.7, 5.25, merge_z + 5.5),
		Vector3(1.7 if style % 2 == 0 else -1.7, 6.45, merge_z + 10.2),
		Vector3(0, 7.55, merge_z + 14.8),
	]
	for i in climb_positions.size():
		var climb_pos: Vector3 = climb_positions[i]
		_make_parkour_block(arena, "ClimbStep%d" % i, climb_pos, Vector3(4.0, 0.75, 3.4),
			palette[(i + 1) % palette.size()], "climb")
		route.append(climb_pos + Vector3.UP * 0.1)

	_make_trampoline_surface(arena, "RidgeSpring", Vector3(0, 8.1, ridge_z), 3.25,
		palette[0], bounce, palette[1])
	route.append(Vector3(0, 8.2, ridge_z))

	# The sloped bridge is a genuine slide: its collision and visible surface use
	# the same transform, descending toward a low recovery trampoline.
	var slide_length := 13.0
	var slide_drop := 5.2
	var slide_angle := asin(slide_drop / slide_length)
	var slide_center := Vector3(0, 5.55, ridge_z + 6.0)
	_make_parkour_block(arena, "MountainSlide", slide_center, Vector3(5.2, 0.42, slide_length),
		palette[1].lightened(0.16), "slide", slide_angle)
	route.append(slide_center)
	_make_trampoline_surface(arena, "SlideRecoverySpring", Vector3(0, 2.75, landing_z), 3.5,
		palette[2], bounce + 1.2, palette[1])
	route.append(Vector3(0, 2.85, landing_z))

	# A stepped, collidable mountain provides the destination instead of a purely
	# decorative backdrop. Front ledges create the final climb to the summit pad.
	var rock: Color = palette[1].lerp(Color(0.34, 0.31, 0.29), 0.58)
	_make_mountain_stage(arena, "MountainBase", Vector3(0, 3.0, mountain_z), 10.0, 6.0, rock)
	_make_mountain_stage(arena, "MountainMiddle", Vector3(0, 6.1, mountain_z + 0.5), 7.0, 6.1, rock.lightened(0.06))
	_make_mountain_stage(arena, "MountainSummit", Vector3(0, 9.1, mountain_z + 0.8), 4.7, 6.0, rock.lightened(0.12))
	# Two broad-platform sweepers add timing decisions without narrowing the
	# landing pads. Their shared 20 s locked / 20 s moving cycle is deterministic.
	_sweeper(arena, Vector3(-4.5, 0.0, 0.0), 2.4, 1.10, Color(0.95, 0.45, 0.20), 0.55)
	_sweeper(arena, Vector3(4.5, 3.0, mountain_z), 2.4, -1.10, Color(0.62, 0.36, 0.95), 0.55)
	var final_climb := [
		# Each ledge sits just outside the solid stage at its height; none is
		# buried inside the mountain collision.
		Vector3(-3.0, 4.25, mountain_z - 7.4),
		Vector3(2.4, 5.75, mountain_z - 7.4),
		Vector3(-1.8, 7.35, mountain_z - 5.2),
	]
	for i in final_climb.size():
		var ledge: Vector3 = final_climb[i]
		_make_parkour_block(arena, "MountainLedge%d" % i, ledge, Vector3(3.5, 0.65, 2.8),
			rock.lightened(0.10 + float(i) * 0.05), "mountain_climb")
		route.append(ledge + Vector3.UP * 0.1)
	var summit := Vector3(0, 9.25, mountain_z + 0.8)
	_make_trampoline_surface(arena, "SummitTrampoline", summit, 4.35, palette[2], bounce + 1.5, palette[1])
	route.append(summit + Vector3.UP * 0.1)
	# An explicit checker finish line on the summit pad. The trigger and the
	# visible line share the same centre and radius in the metadata below.
	var finish_center := summit + Vector3(0, 0.12, 0)
	for row in 2:
		for col in 6:
			var checker := Color(0.96, 0.96, 0.90) if (row + col) % 2 == 0 else Color(0.10, 0.12, 0.18)
			var tile_pos := finish_center + Vector3((float(col) - 2.5) * 0.65, 0.0, (float(row) - 0.5) * 0.65)
			arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.65, 0.025, 0.65)),
				_map_mat(checker, 0.6, true), tile_pos, false))
	for sx in [-3.8, 3.8]:
		arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.18, 2.4, 0.18)),
			_map_mat(Color(0.95, 0.95, 0.90), 0.5), summit + Vector3(sx, 1.2, 0), false))
	arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(7.8, 0.18, 0.18)),
		_map_mat(palette[2], 0.5), summit + Vector3(0, 2.4, 0), false))

	# Summit beacon: a visual goal visible from the opening combat hub.
	var beacon := Node3D.new()
	beacon.name = "MountainGoalBeacon"
	beacon.position = summit + Vector3(0, 0.2, 0)
	beacon.add_to_group("trampoline_mountain_goal")
	beacon.add_child(Scenery.mesh_instance(Scenery.cylinder(0.12, 0.16, 5.0, 8),
		_map_mat(Color(0.92, 0.94, 0.96), 0.45), Vector3(0, 2.5, 0), false))
	beacon.add_child(Scenery.mesh_instance(Scenery.box(Vector3(2.2, 1.1, 0.08)),
		_map_mat(palette[2], 0.58), Vector3(1.0, 4.35, 0), false))
	arena.add_child(beacon)

	_sky_decor(arena)
	_balloons(arena, 30.0)
	return {
		"kind": 2,
		"spawns": _ring_spawns(12, minf(main_radius * 0.58, 7.0), TAU / 24.0, 0.65),
		"bot_radius": main_radius - 1.0,
		"bot_min_radius": 0.0,
		"cam_radius": 78.0,
		"cam_height": 44.0,
		"cam_target": Vector3(0, 4.0, mountain_z * 0.46),
		"parkour_route": route,
		"alternate_route": alternate_route,
		"recovery_route": recovery_route,
		"route_features": ["bounce_gaps", "recovery_springs", "combat_pads", "climb", "slide", "timed_hazards", "finish_line", "mountain_goal"],
		"mountain_goal": summit,
		"trampoline": {
			"finish": summit + Vector3(0, 0.10, 0),
			"finish_radius": 4.0,
			"waypoints": route,
			"alternate_waypoints": alternate_route,
			"recovery_waypoints": recovery_route,
			"checkpoints": [
				Vector3(0, 0.65, launch_z),
				Vector3(0, 4.10, merge_z),
				Vector3(0, 8.20, ridge_z),
				Vector3(0, 2.85, landing_z),
			],
		},
	}

## School: one long open corridor with eight purpose-specific rooms, rather
## than the house generator's maze. Collision and bot graph share the doors.
static func _build_school(arena: Node3D) -> Dictionary:
	var school := Node3D.new()
	school.name = "School"
	arena.add_child(school)
	var wall_color := _palette_color(Color(0.66, 0.61, 0.49), Color(0.94, 0.88, 0.70))
	var floor := StaticBody3D.new()
	floor.name = "SchoolFloor"
	floor.collision_layer = 1
	floor.collision_mask = 0
	var floor_shape := CollisionShape3D.new()
	var floor_box := BoxShape3D.new()
	floor_box.size = Vector3(32.0, 1.0, 24.0)
	floor_shape.shape = floor_box
	floor_shape.position.y = -0.5
	floor.add_child(floor_shape)
	floor.add_child(Scenery.mesh_instance(Scenery.box(Vector3(32, 1, 24)), _map_mat(Color(0.70, 0.77, 0.70), 0.9), Vector3(0, -0.5, 0), false))
	school.add_child(floor)
	# Four boundary walls and classroom partitions. The corridor stays open.
	_wall_with_door(school, Vector3(0, 0, -12), 32.3, true, false, HOUSE_WALL_H, 0.3, wall_color)
	_wall_with_door(school, Vector3(0, 0, 12), 32.3, true, false, HOUSE_WALL_H, 0.3, wall_color)
	_wall_with_door(school, Vector3(-16, 0, 0), 24.3, false, false, HOUSE_WALL_H, 0.3, wall_color)
	_wall_with_door(school, Vector3(16, 0, 0), 24.3, false, false, HOUSE_WALL_H, 0.3, wall_color)
	for x in [-8.0, 0.0, 8.0]:
		_wall_with_door(school, Vector3(x, 0, -8), 8.0, false, false, HOUSE_WALL_H, 0.3, wall_color)
		_wall_with_door(school, Vector3(x, 0, 8), 8.0, false, false, HOUSE_WALL_H, 0.3, wall_color)
	var rooms: Array = []
	var graph: Dictionary = {}
	# Intermediate corridor waypoints prevent diagonal paths clipping door frames.
	for col in 4:
		var cx := -12.0 + float(col) * 8.0
		rooms.append({"center": Vector3(cx, 0.6, 0), "type": "corridor", "spots": []})
		graph[col] = []
	for col in 3:
		var crossing := Vector3(-8.0 + float(col) * 8.0, 0.6, 0)
		graph[col].append({"to": col + 1, "door": crossing})
		graph[col + 1].append({"to": col, "door": crossing})
	var hider_spawns: Array = []
	var kinds := ["classroom", "classroom", "library", "office", "cafeteria", "art", "storage", "classroom"]
	var palettes := [Color(0.65, 0.82, 0.73), Color(0.72, 0.81, 0.91), Color(0.76, 0.67, 0.56), Color(0.83, 0.77, 0.64), Color(0.95, 0.78, 0.56), Color(0.79, 0.69, 0.88), Color(0.65, 0.68, 0.69), Color(0.72, 0.83, 0.71)]
	# Existing recognizable props preserve the disguise game's visual language.
	var furniture := [[17, 1], [17, 10], [10, 10], [17, 11], [3, 7], [3, 13], [15, 15], [17, 1]]
	for row in 2:
		var z := -8.0 if row == 0 else 8.0
		var door_z := -4.0 if row == 0 else 4.0
		for col in 4:
			var n := row * 4 + col
			var x := -12.0 + float(col) * 8.0
			var center := Vector3(x, 0.6, z)
			var door := Vector3(x, 0.6, door_z)
			var identity := _room_identity_color(n, 6, palettes[n])
			var room_floor: Color = palettes[n].lerp(identity, 0.62)
			_wall_with_door(school, Vector3(x, 0, door_z), 8.0, true, true, HOUSE_WALL_H, 0.3, wall_color)
			school.add_child(Scenery.mesh_instance(Scenery.box(Vector3(7.7, 0.05, 7.7)), _map_mat(room_floor, 0.9), Vector3(x, 0.025, z), false))
			_add_room_color_band(school, Vector3(x, 0, z), 8.0, 8.0, identity.darkened(0.10))
			_add_room_identity_pattern(school, Vector3(x, 0, z), 8.0, 8.0, n, identity)
			# A chalkboard gives classrooms and the art room a visible identity.
			# It is visual-only and stays clear of the playable paths.
			if kinds[n] == "classroom" or kinds[n] == "art":
				var board_z := z + (-3.82 if row == 0 else 3.82)
				school.add_child(Scenery.mesh_instance(Scenery.box(Vector3(3.2, 1.1, 0.06)), _map_mat(Color(0.12, 0.28, 0.23), 0.9), Vector3(x, 1.9, board_z), false))
			# Two corners contain furniture, the other two are unobstructed hiding spots.
			_place_furniture(school, furniture[n][0], Vector3(x - 2.25, 0, z - 2.25), 0.0)
			_place_furniture(school, furniture[n][1], Vector3(x + 2.25, 0, z - 2.25), 0.0)
			var spots := [Vector3(x - 2.25, 0.6, z + 2.0), Vector3(x + 2.25, 0.6, z + 2.0)]
			var idx := rooms.size()
			rooms.append({"center": center, "type": kinds[n], "spots": spots,
				"identity": n, "identity_color": identity})
			graph[idx] = [{"to": col, "door": door}]
			graph[col].append({"to": idx, "door": door})
			hider_spawns.append(spots[0])
			hider_spawns.append(spots[1])
			# Coloured board above the doorway marks each kind of room without extra collision.
			if not _is_low_quality():
				school.add_child(Scenery.mesh_instance(Scenery.box(Vector3(2.0, 0.35, 0.06)), _map_mat(palettes[n].darkened(0.35), 0.8), Vector3(x, 2.65, door_z + (0.17 if row == 0 else -0.17)), false))
	var seeker_spawns: Array = []
	for i in 8:
		seeker_spawns.append(Vector3(-2.1 + float(i % 4) * 1.4, 0.6, -0.8 + float(i / 4) * 1.6))
	# Sealed like the houses: ceiling + one lamp per corridor section and classroom.
	_build_ceiling(school, 32.0, 24.0, Vector3(-16.0, 0.0, -12.0), HOUSE_WALL_H, 0.3, wall_color)
	for lamp_room in rooms:
		_build_lamp(school, lamp_room["center"], HOUSE_WALL_H, 8.0, 8.0)
	return {"kind": 1, "spawns": hider_spawns, "spawn_groups": [hider_spawns, seeker_spawns], "rooms": rooms, "graph": graph, "room_width": 8.0, "room_depth": 8.0, "bot_radius": 0.0, "bot_min_radius": 0.0, "cam_radius": 30.0, "cam_height": 24.0}


static func _build_house(arena: Node3D, cols: int, rows: int, rw: float, rd: float, seed_value: int, style: int = 0) -> Dictionary:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed_value
	var house := Node3D.new()
	house.name = "House"
	arena.add_child(house)
	var total_w := float(cols) * rw
	var total_d := float(rows) * rd
	var origin := Vector3(-total_w * 0.5, 0.0, -total_d * 0.5)
	var wall_h := HOUSE_WALL_H
	var thick := 0.3
	# Legacy maps keep their recognizable warm/bright shell; refreshed maps use
	# muted walls that stay distinct from ceramic and appliance furniture.
	var legacy_walls := [Color(0.97, 0.88, 0.76), Color(0.78, 0.86, 0.94), Color(0.95, 0.88, 0.62), Color(0.58, 0.62, 0.66), Color(0.83, 0.78, 0.93), Color(0.99, 0.93, 0.82)]
	var refreshed_walls := [Color(0.67, 0.57, 0.47), Color(0.52, 0.63, 0.70), Color(0.69, 0.62, 0.43), Color(0.47, 0.51, 0.55), Color(0.59, 0.53, 0.68), Color(0.69, 0.61, 0.49)]
	var wall_palette: Array = legacy_walls if _legacy_palette else refreshed_walls
	var wall_color: Color = wall_palette[clampi(style, 0, 5)]

	# Hand-authored topology families, always connected. Each theme has different
	# door placement; graph entries below use these same doors for bot pathing.
	var room_count := cols * rows
	var door_h: Dictionary = {}
	var door_v: Dictionary = {}
	if style == 5:
		# Real family flat: top row hall - living - kitchen - bathroom, bottom row bedrooms + storage.
		_open_door(door_h, door_v, Vector2i(0, 0), Vector2i(1, 0))
		_open_door(door_h, door_v, Vector2i(1, 0), Vector2i(2, 0))
		_open_door(door_h, door_v, Vector2i(2, 0), Vector2i(3, 0))
		_open_door(door_h, door_v, Vector2i(0, 0), Vector2i(0, 1))
		_open_door(door_h, door_v, Vector2i(1, 0), Vector2i(1, 1))
		_open_door(door_h, door_v, Vector2i(3, 0), Vector2i(3, 1))
		_open_door(door_h, door_v, Vector2i(1, 1), Vector2i(2, 1))
	elif style == 0 or style == 3:
		# Open rows with alternating cross-links; warehouse gets extra passages.
		for z in rows:
			for x in range(cols - 1):
				_open_door(door_h, door_v, Vector2i(x, z), Vector2i(x + 1, z))
		for z in range(rows - 1):
			var x := (cols - 1) if z % 2 == 0 else 0
			_open_door(door_h, door_v, Vector2i(x, z), Vector2i(x, z + 1))
			if style == 3:
				_open_door(door_h, door_v, Vector2i(cols / 2, z), Vector2i(cols / 2, z + 1))
	else:
		# Open columns, linked by a central spine. The school has extra links;
		# the museum alternates links to produce a different gallery circuit.
		for x in cols:
			for z in range(rows - 1):
				_open_door(door_h, door_v, Vector2i(x, z), Vector2i(x, z + 1))
		for x in range(cols - 1):
			var z := 0 if style == 1 else (x % rows if style == 4 else rows / 2)
			_open_door(door_h, door_v, Vector2i(x, z), Vector2i(x + 1, z))
			if style == 2 and x % 2 == 0:
				_open_door(door_h, door_v, Vector2i(x, 0), Vector2i(x + 1, 0))

	# ---- Room types (room 0 is the entrance hall where the seekers wait)
	var type_cycle := ["living", "bedroom", "kitchen", "bathroom", "office", "bedroom", "storage", "living", "bathroom", "kitchen", "bedroom", "office"]
	if style == 5:
		type_cycle = ["living", "living", "kitchen", "bathroom", "bedroom", "bedroom", "bedroom", "storage"]
	elif style == 1:
		type_cycle = ["living", "kitchen", "bathroom", "bedroom", "office", "bedroom"]
	elif style == 2:
		type_cycle = ["office", "office", "office", "storage", "office", "bathroom", "office", "living"]
	elif style == 3:
		type_cycle = ["storage", "storage", "office", "storage", "storage", "storage", "bathroom"]
	elif style == 4:
		type_cycle = ["living", "living", "office", "storage", "living", "office", "living"]
	# Strongly separated room identities. Legacy maps recover the original light
	# values; refreshed maps distinguish rooms by hue and value without glare.
	var legacy_floor_colors := {
		"living": Color(0.86, 0.72, 0.5), "bedroom": Color(0.72, 0.62, 0.86), "kitchen": Color(0.9, 0.9, 0.78),
		"bathroom": Color(0.6, 0.85, 0.92), "office": Color(0.7, 0.82, 0.66), "storage": Color(0.78, 0.7, 0.62),
	}
	var refreshed_floor_colors := {
		"living": Color(0.70, 0.53, 0.32), "bedroom": Color(0.51, 0.40, 0.65), "kitchen": Color(0.70, 0.68, 0.42),
		"bathroom": Color(0.34, 0.63, 0.70), "office": Color(0.38, 0.58, 0.42), "storage": Color(0.47, 0.45, 0.43),
	}
	var floor_colors: Dictionary = legacy_floor_colors if _legacy_palette else refreshed_floor_colors

	# ---- Ground + floors
	var ground := StaticBody3D.new()
	ground.collision_layer = 1
	ground.collision_mask = 0
	var gshape := CollisionShape3D.new()
	var gbox := BoxShape3D.new()
	gbox.size = Vector3(total_w + 40.0, 1.0, total_d + 40.0)
	gshape.shape = gbox
	gshape.position.y = -0.55
	ground.add_child(gshape)
	ground.add_child(Scenery.mesh_instance(Scenery.box(Vector3(total_w + 40.0, 1.0, total_d + 40.0)), Scenery.surface_mat("stone", _palette_color(Color(0.30, 0.48, 0.31), Color(0.45, 0.78, 0.38)), 0.94, 3.5), Vector3(0, -0.55, 0), false))
	house.add_child(ground)

	var rooms: Array = []
	var graph: Dictionary = {}
	var ri := 0
	for rz in rows:
		for rx in cols:
			var center := origin + Vector3((float(rx) + 0.5) * rw, 0.0, (float(rz) + 0.5) * rd)
			var rtype: String = str(type_cycle[ri % type_cycle.size()])
			var fcol: Color = floor_colors[rtype]
			if style == 2:
				fcol = Color(0.76, 0.84, 0.72) if ri % 2 == 0 else Color(0.87, 0.80, 0.62)
			elif style == 3:
				fcol = Color(0.48, 0.53, 0.58) if ri % 2 == 0 else Color(0.64, 0.58, 0.46)
			elif style == 4:
				fcol = Color(0.76, 0.65, 0.82) if ri % 2 == 0 else Color(0.85, 0.73, 0.59)
			var identity := _room_identity_color(ri, style, fcol)
			# Type still informs the base material, but a strong identity tint makes
			# repeated bedrooms/offices visibly different even in legacy palettes.
			fcol = fcol.lerp(identity, 0.72)
			var floor_surface := "ceramic" if rtype in ["kitchen", "bathroom"] else ("concrete" if rtype == "storage" else "wood")
			house.add_child(Scenery.mesh_instance(Scenery.box(Vector3(rw - 0.1, 0.06, rd - 0.1)), Scenery.surface_mat(floor_surface, fcol, -1.0, 3.2), center + Vector3(0, 0.0, 0), false))
			# A shared woven material gives rugs visible fibre without extra geometry.
			var rug_darkness := 0.20 if _legacy_palette else 0.28
			house.add_child(Scenery.mesh_instance(Scenery.box(Vector3(rw * 0.35, 0.02, rd * 0.35)), Scenery.surface_mat("fabric", fcol.darkened(rug_darkness), 0.92, 2.2), center + Vector3(0, 0.04, 0), false))
			if not _legacy_palette:
				var inlay := fcol.lightened(0.20)
				house.add_child(Scenery.mesh_instance(Scenery.box(Vector3(rw - 0.45, 0.025, 0.10)), _map_mat(inlay, 0.86), center + Vector3(0, 0.055, -rd * 0.5 + 0.28), false))
				house.add_child(Scenery.mesh_instance(Scenery.box(Vector3(rw - 0.45, 0.025, 0.10)), _map_mat(inlay, 0.86), center + Vector3(0, 0.055, rd * 0.5 - 0.28), false))
				house.add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.10, 0.025, rd - 0.45)), _map_mat(inlay, 0.86), center + Vector3(-rw * 0.5 + 0.28, 0.055, 0), false))
				house.add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.10, 0.025, rd - 0.45)), _map_mat(inlay, 0.86), center + Vector3(rw * 0.5 - 0.28, 0.055, 0), false))
			_add_room_color_band(house, center, rw, rd, identity.darkened(0.10))
			_add_room_identity_pattern(house, center, rw, rd, ri, identity)
			rooms.append({"center": center + Vector3(0, 0.6, 0), "type": rtype, "spots": [], "x": rx, "z": rz,
				"identity": ri, "identity_color": identity})
			graph[ri] = []
			ri += 1

	# ---- Walls: outer frame
	for rx in cols:
		var cx := origin.x + (float(rx) + 0.5) * rw
		_wall_with_door(house, Vector3(cx, 0, origin.z), rw + thick, true, false, wall_h, thick, wall_color)
		_wall_with_door(house, Vector3(cx, 0, origin.z + total_d), rw + thick, true, false, wall_h, thick, wall_color)
	for rz in rows:
		var cz := origin.z + (float(rz) + 0.5) * rd
		_wall_with_door(house, Vector3(origin.x, 0, cz), rd + thick, false, false, wall_h, thick, wall_color)
		_wall_with_door(house, Vector3(origin.x + total_w, 0, cz), rd + thick, false, false, wall_h, thick, wall_color)

	# ---- Walls: inner edges (east and south edge of every room) + navigation graph
	for rz in rows:
		for rx in cols:
			var idx := rz * cols + rx
			var rc: Vector3 = rooms[idx]["center"]
			if rx < cols - 1:
				var has_door := door_h.has("%d,%d" % [rx, rz])
				var wc := Vector3(rc.x + rw * 0.5, 0, rc.z)
				_wall_with_door(house, wc, rd + thick, false, has_door, wall_h, thick, wall_color)
				if has_door:
					var other := rz * cols + rx + 1
					graph[idx].append({"to": other, "door": Vector3(wc.x, 0.6, wc.z)})
					graph[other].append({"to": idx, "door": Vector3(wc.x, 0.6, wc.z)})
			if rz < rows - 1:
				var has_door2 := door_v.has("%d,%d" % [rx, rz])
				var wc2 := Vector3(rc.x, 0, rc.z + rd * 0.5)
				_wall_with_door(house, wc2, rw + thick, true, has_door2, wall_h, thick, wall_color)
				if has_door2:
					var other2 := (rz + 1) * cols + rx
					graph[idx].append({"to": other2, "door": Vector3(wc2.x, 0.6, wc2.z)})
					graph[other2].append({"to": idx, "door": Vector3(wc2.x, 0.6, wc2.z)})

	# ---- Closed apartment: solid ceiling (nobody can leave, camera stays inside) + one lamp per room
	_build_ceiling(house, total_w, total_d, origin, wall_h, thick, wall_color)
	for lamp_room in rooms:
		_build_lamp(house, lamp_room["center"], wall_h, rw, rd)

	# ---- Furniture and free hiding spots (never on the cross-shaped walking lanes)
	for i in rooms.size():
		var room: Dictionary = rooms[i]
		var rc2: Vector3 = room["center"]
		var rtype2: String = room["type"]
		var inset_x := rw * 0.5 - 1.55
		var inset_z := rd * 0.5 - 1.55
		var slots: Array = [
			Vector3(-inset_x, 0, -inset_z), Vector3(inset_x, 0, -inset_z),
			Vector3(-inset_x, 0, inset_z), Vector3(inset_x, 0, inset_z),
		]
		# Edge-middle slots only where the edge has no doorway.
		var rx2: int = room["x"]
		var rz2: int = room["z"]
		if rz2 == 0 or not door_v.has("%d,%d" % [rx2, rz2 - 1]):
			slots.append(Vector3(0, 0, -(rd * 0.5 - 0.95)))
		if rz2 == rows - 1 or not door_v.has("%d,%d" % [rx2, rz2]):
			slots.append(Vector3(0, 0, rd * 0.5 - 0.95))
		if rx2 == 0 or not door_h.has("%d,%d" % [rx2 - 1, rz2]):
			slots.append(Vector3(-(rw * 0.5 - 0.95), 0, 0))
		if rx2 == cols - 1 or not door_h.has("%d,%d" % [rx2, rz2]):
			slots.append(Vector3(rw * 0.5 - 0.95, 0, 0))
		# shuffle slots deterministically
		for s in range(slots.size() - 1, 0, -1):
			var j := rng.randi() % (s + 1)
			var tmp: Vector3 = slots[s]
			slots[s] = slots[j]
			slots[j] = tmp
		var set_ids: Array = PropsLib.ROOM_SETS[rtype2]
		if style == 2 and rtype2 == "office":
			set_ids = [17, 1, 10, 17, 1, 15]
		elif style == 3 and rtype2 == "storage":
			set_ids = [15, 15, 15, 10, 16, 14]
		elif style == 4 and rtype2 == "living":
			set_ids = [10, 13, 12, 3, 15, 1]
		var furniture_count := mini(set_ids.size() - 1, maxi(slots.size() - 3, 1))
		if i == 0:
			furniture_count = mini(furniture_count, 2)   # entrance hall stays roomy
		var spots: Array = []
		for s in slots.size():
			var local: Vector3 = slots[s]
			var wpos := Vector3(rc2.x + local.x, 0.0, rc2.z + local.z)
			if s < furniture_count:
				var pid := int(set_ids[(s + rng.randi() % 3) % set_ids.size()])
				_place_furniture(house, pid, wpos, atan2(local.x, local.z))
			else:
				spots.append(Vector3(wpos.x, 0.6, wpos.z))
		# One hiding alcove (a screen with a side gap) in a free corner of rooms big enough for it.
		if i > 0 and rw >= 8.0 and rd >= 8.0:
			for s2 in range(furniture_count, slots.size()):
				var cl: Vector3 = slots[s2]
				if absf(absf(cl.x) - inset_x) < 0.01 and absf(absf(cl.z) - inset_z) < 0.01:
					var nook_spot := _build_nook(house, rc2, cl, rw, rd, wall_color.darkened(0.12))
					for q in range(spots.size() - 1, -1, -1):
						var sp: Vector3 = spots[q]
						if absf(sp.x - nook_spot.x) < 0.01 and absf(sp.z - nook_spot.z) < 0.01:
							spots.remove_at(q)
					spots.push_front(nook_spot)       # hiders spawn inside the alcove first
					break
		room["spots"] = spots

	# ---- Spawns: hiders spread over the rooms (not the entrance hall), seekers wait in room 0
	var hider_spawns: Array = []
	var round_robin := 0
	while hider_spawns.size() < 14:
		var ridx := 1 + (round_robin % maxi(rooms.size() - 1, 1))
		var spots_here: Array = rooms[ridx]["spots"]
		var pick := round_robin / maxi(rooms.size() - 1, 1)
		if spots_here.size() > 0:
			hider_spawns.append(spots_here[pick % spots_here.size()])
		else:
			var rcx: Vector3 = rooms[ridx]["center"]
			hider_spawns.append(rcx + Vector3(float(pick) * 0.9 - 1.0, 0, 0))
		round_robin += 1
		if round_robin > 80:
			break
	var seeker_spawns: Array = []
	var hall: Vector3 = rooms[0]["center"]
	for i in 12:
		seeker_spawns.append(hall + Vector3(-1.4 + float(i % 4) * 0.95, 0.0, -0.9 + float(i / 4) * 0.95))

	# The apartment is sealed, so there is no outside scenery to draw (lighter on weak devices).

	var cam_r := maxf(total_w, total_d) * 0.75 + 6.0
	return {
		"kind": 1, "spawns": hider_spawns, "spawn_groups": [hider_spawns, seeker_spawns],
		"rooms": rooms, "graph": graph, "room_width": rw, "room_depth": rd, "bot_radius": 0.0, "bot_min_radius": 0.0,
		"cam_radius": cam_r, "cam_height": cam_r * 0.8,
	}


## Room-specific upper-wall bands make adjacent spaces readable even when
## furniture blocks the floor. They sit above the 2.35 m door opening, so no
## coloured slab crosses a doorway or changes collision/navigation.
static func _add_room_color_band(parent: Node3D, center: Vector3, rw: float, rd: float, color: Color) -> void:
	var y := 3.18
	var h := 0.46
	var inset := 0.17
	var mat := _map_mat(color, 0.9)
	parent.add_child(Scenery.mesh_instance(Scenery.box(Vector3(rw - 0.42, h, 0.055)), mat, center + Vector3(0, y, -rd * 0.5 + inset), false))
	parent.add_child(Scenery.mesh_instance(Scenery.box(Vector3(rw - 0.42, h, 0.055)), mat, center + Vector3(0, y, rd * 0.5 - inset), false))
	parent.add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.055, h, rd - 0.42)), mat, center + Vector3(-rw * 0.5 + inset, y, 0), false))
	parent.add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.055, h, rd - 0.42)), mat, center + Vector3(rw * 0.5 - inset, y, 0), false))


static func _room_identity_color(room_index: int, style: int, base: Color) -> Color:
	var identity: Color = ROOM_IDENTITY_COLORS[posmod(room_index + style * 3, ROOM_IDENTITY_COLORS.size())]
	return base.lerp(identity, 0.68)


## Four wall blocks form a binary-like code unique to the room, mirrored by
## small floor tiles. These landmarks are visual only: they add no collision and
## can never narrow a door or hiding lane.
static func _add_room_identity_pattern(parent: Node3D, center: Vector3, rw: float, rd: float,
		room_index: int, accent: Color) -> void:
	var holder := Node3D.new()
	holder.name = "RoomLandmark%d" % room_index
	holder.set_meta("room_identity", room_index)
	holder.set_meta("pattern_kind", posmod(room_index, 6))
	parent.add_child(holder)
	var wall_z := center.z - rd * 0.5 + 0.19
	var code := room_index + 1
	for bit in 4:
		var raised := (code & (1 << bit)) != 0
		var block_h := 0.82 if raised else 0.38
		var block_y := 3.72 if raised else 3.50
		var block_color := accent.lightened(0.18) if raised else accent.darkened(0.24)
		var block := Scenery.mesh_instance(Scenery.box(Vector3(0.48, block_h, 0.07)),
			_map_mat(block_color, 0.78), Vector3(center.x - 1.02 + float(bit) * 0.68, block_y, wall_z), false)
		holder.add_child(block)
		# A matching tile code remains visible when furniture hides the wall.
		var tile := Scenery.mesh_instance(Scenery.box(Vector3(0.42, 0.018, 0.42)),
			_map_mat(block_color, 0.82), Vector3(center.x - 1.02 + float(bit) * 0.68, 0.072, center.z - rd * 0.30), false)
		holder.add_child(tile)
	# A different central bar orientation every third room strengthens silhouette
	# recognition without relying on colour alone.
	var emblem := Scenery.mesh_instance(Scenery.box(Vector3(1.25, 0.18, 0.075)),
		_map_mat(accent.lightened(0.30), 0.72), Vector3(center.x, 4.35, wall_z - 0.01), false)
	emblem.rotation.z = float(posmod(room_index, 3) - 1) * 0.42
	holder.add_child(emblem)
	# Large inlaid floor bars remain readable while running and from the overhead
	# camera. Length, offset and angle vary per room, so adjacent repeated room
	# types do not share a silhouette.
	var floor_angle := float(posmod(room_index, 4)) * PI * 0.25
	var floor_forward := Vector3(sin(floor_angle), 0.0, cos(floor_angle))
	for bar_index in 3:
		var bar_length := minf(rw, rd) * (0.24 + 0.055 * float(posmod(room_index + bar_index, 3)))
		var bar_pos := center + floor_forward * (float(bar_index) - 1.0) * 0.42 + Vector3.UP * 0.086
		var floor_bar := Scenery.mesh_instance(Scenery.box(Vector3(bar_length, 0.018, 0.16)),
			_map_mat(accent.lightened(0.08 * float(bar_index)), 0.76), bar_pos, false)
		floor_bar.rotation.y = floor_angle
		holder.add_child(floor_bar)


## Sealed ceiling. The collider blocks players and the spring-arm camera; the visible quad faces DOWN only,
## so it is seen from inside but is invisible from the spectator camera above (back-face culled).
static func _build_ceiling(parent: Node3D, total_w: float, total_d: float, origin: Vector3, wall_h: float, thick: float, color: Color) -> void:
	var cx := origin.x + total_w * 0.5
	var cz := origin.z + total_d * 0.5
	var body := StaticBody3D.new()
	body.name = "Ceiling"
	body.add_to_group("spawn_blocking_overhead")
	body.collision_layer = 1
	body.collision_mask = 0
	var shape := CollisionShape3D.new()
	var box := BoxShape3D.new()
	box.size = Vector3(total_w + thick * 2.0, 0.6, total_d + thick * 2.0)
	shape.shape = box
	shape.position = Vector3(cx, wall_h + 0.3, cz)
	body.add_child(shape)
	var plane := PlaneMesh.new()
	plane.size = Vector2(total_w + thick, total_d + thick)
	var mi := MeshInstance3D.new()
	mi.mesh = plane
	mi.material_override = Scenery.mat(color.lerp(Color("#e7d9ee"), 0.44), 0.94)
	mi.position = Vector3(cx, wall_h, cz)
	mi.rotation.x = PI          # flip so the visible side points down into the rooms
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	body.add_child(mi)
	parent.add_child(body)


## Ceiling lamp with a warm, bounded OmniLight on Medium/High. Low/Potato keep
## the same soft floor pool without the dynamic-light cost. Range is smaller
## than a room, so light belongs to the lamp and never bleeds through the flat.
static func _build_lamp(parent: Node3D, room_center: Vector3, wall_h: float, rw: float, rd: float) -> void:
	var x := room_center.x
	var z := room_center.z
	var cord_len := 0.5
	var bulb_y := wall_h - cord_len - 0.26
	parent.add_child(Scenery.mesh_instance(Scenery.cylinder(0.02, 0.02, cord_len, 4), _map_mat(Color(0.2, 0.2, 0.22), 0.9, true), Vector3(x, wall_h - cord_len * 0.5, z), false))
	parent.add_child(Scenery.mesh_instance(Scenery.cylinder(0.08, 0.34, 0.22, 10), _map_mat(Color(0.76, 0.67, 0.42), 0.8, true), Vector3(x, wall_h - cord_len - 0.08, z), false))
	parent.add_child(Scenery.mesh_instance(Scenery.sphere(0.13, 8, 4), _map_mat(Color(1.0, 0.90, 0.58), 0.5, true), Vector3(x, bulb_y, z), false))
	parent.add_child(Scenery.mesh_instance(Scenery.cylinder(minf(rw, rd) * 0.42, minf(rw, rd) * 0.42, 0.01, 20), _lamp_pool_mat(), Vector3(x, 0.075, z), false))
	if not _is_low_quality():
		var light := OmniLight3D.new()
		light.name = "LocalLampLight"
		light.position = Vector3(x, bulb_y - 0.12, z)
		light.light_color = Color(1.0, 0.91, 0.78)
		light.light_energy = 0.88
		light.omni_range = minf(rw, rd) * 0.48
		light.omni_attenuation = 1.35
		light.shadow_enabled = false
		light.distance_fade_enabled = true
		light.distance_fade_begin = 18.0
		light.distance_fade_length = 8.0
		parent.add_child(light)


## Alcove in a room corner: a screen parallel to the wall + a short side screen, 1 m gap beside the wall.
## Returns the spawn / hiding position inside the alcove.
static func _build_nook(parent: Node3D, room_center: Vector3, corner: Vector3, rw: float, rd: float, color: Color) -> Vector3:
	var sx := signf(corner.x)
	var sz := signf(corner.z)
	var h := 2.4
	var x_wall := sx * (rw * 0.5 - 0.15)
	var x_in := sx * (rw * 0.5 - 2.85)
	var z_front := sz * (rd * 0.5 - 2.45)
	var front_len := absf(x_wall - x_in)
	_wall(parent, Vector3(front_len, h, 0.15), Vector3(room_center.x + (x_wall + x_in) * 0.5, h * 0.5, room_center.z + z_front), color)
	var side_len := 1.3
	_wall(parent, Vector3(0.15, h, side_len), Vector3(room_center.x + x_in, h * 0.5, room_center.z + z_front + sz * side_len * 0.5), color)
	return Vector3(room_center.x + corner.x, 0.6, room_center.z + corner.z)


# ---------------------------------------------------------------------------
# LIGHT FALL MAPS (weak devices): few nodes, no clouds, small size

static func _light_decor(arena: Node3D) -> void:
	Scenery.build_atmospheric_horizon(arena.decor_root, -30.0, 120.0, 909)


## MAP 17 Plaza: one square slab with four coloured quarters and a central sweeper.
static func _build_plaza(arena: Node3D) -> Dictionary:
	var half := 10.0
	var tiers := _tiered_box(arena, half, Color(0.42, 0.50, 0.55), Color(0.25, 0.30, 0.38))
	var core: Node3D = tiers["inner"]
	var mid_tier := _tier_at(tiers, 6.5)
	_sweeper(arena, Vector3.ZERO, 3.6, 1.4, Color(0.95, 0.27, 0.27), 0.55, core)
	# Four solid bumper posts on the middle tier: they block the way and bounce players
	# back toward the sweeper, and they fall away with their own floor plate.
	_bumpers(mid_tier, [Vector3(4.6, 0, 4.6), Vector3(-4.6, 0, 4.6), Vector3(4.6, 0, -4.6), Vector3(-4.6, 0, -4.6)],
		Color(1.0, 0.42, 0.72))
	_light_decor(arena)
	return {
		"kind": 0, "spawns": _ring_spawns(12, 4.4, TAU / 24.0), "bot_radius": 6.0, "bot_min_radius": 0.0,
		"cam_radius": 20.0, "cam_height": 14.0, "shrinkable": true,
	}


## MAP 18 Mini Tiles: 5 x 5 crumbling tiles (the 9 x 9 map is heavy on weak phones).
static func _build_mini_tiles(arena: Node3D) -> Dictionary:
	var cell := 3.4
	var idx := 0
	for ix in range(-2, 3):
		for iz in range(-2, 3):
			var tile := TileScene.instantiate()
			tile.name = "Tile%d" % idx
			idx += 1
			var tile_colors: Array = GameConstants.ARENA_PALETTE if _legacy_palette else [Color(0.34, 0.49, 0.54), Color(0.45, 0.41, 0.50), Color(0.58, 0.46, 0.30)]
			tile.visual_pitch = cell
			tile.configure(Vector3(cell - 0.08, 0.4, cell - 0.08), tile_colors[(absi(ix) + absi(iz)) % tile_colors.size()])
			tile.position = Vector3(float(ix) * cell, -0.2, float(iz) * cell)
			arena.obstacles_root.add_child(tile)
	_light_decor(arena)
	return {
		"kind": 0, "spawns": _ring_spawns(8, 4.2, TAU / 16.0), "bot_radius": 6.0, "bot_min_radius": 0.0,
		"cam_radius": 18.0, "cam_height": 13.0, "shrinkable": true,
	}


## MAP 19 Split Ring: a small disc with a sweeper and a hammer.
static func _build_split_ring(arena: Node3D) -> Dictionary:
	var radius := 8.0
	var tiers := _tiered_disc(arena, radius, Color(0.28, 0.57, 0.62), Color(0.24, 0.29, 0.40), 2.0, TIER_RATIOS_SMALL)
	var core: Node3D = tiers["inner"]
	var mid_tier := _tier_at(tiers, 5.2)
	_sweeper(arena, Vector3.ZERO, 3.2, 1.5, Color(0.95, 0.27, 0.27), 0.55, core)
	_hammer(arena, Vector3(0, 0, 5.2), 1.8, -2.0, Color(0.62, 0.36, 0.95), 0.5, mid_tier)
	_bumpers(mid_tier, [Vector3(-4.6, 0, -2.6), Vector3(4.6, 0, -2.6)], Color(0.95, 0.27, 0.27))
	_light_decor(arena)
	return {
		"kind": 0, "spawns": _ring_spawns(10, 5.0, TAU / 20.0), "bot_radius": 5.2, "bot_min_radius": 0.0,
		"cam_radius": 18.0, "cam_height": 13.0, "shrinkable": true,
	}


## Floor hazard (obstacles/floor_zone.gd). kind: 0 conveyor, 1 ice, 2 fan. yaw_deg turns the local +X (belt / wind direction).
static func _zone(arena: Node3D, parent: Node3D, kind: int, pos: Vector3, yaw_deg: float, size: Vector2,
		strength := 3.0, color := Color(0.25, 0.27, 0.33), phase := 0.0) -> Node3D:
	var z := Node3D.new()
	z.set_script(FloorZoneScript)
	z.name = "Zone%d" % parent.get_child_count()
	z.set("kind", kind)
	z.set("size", size)
	z.set("strength", strength)
	z.set("color", color)
	z.set("phase", phase)
	z.set("round_manager", arena.round_manager)
	z.position = pos
	z.rotation_degrees.y = yaw_deg
	parent.add_child(z)
	return z


## MAP 20 Ice Rink: a small disc whose middle is ice (slow to start, slow to stop) with a sweeper on top.
static func _build_ice_rink(arena: Node3D) -> Dictionary:
	var radius := 9.0
	var tiers := _tiered_disc(arena, radius, Color(0.78, 0.93, 1.0), Color(0.25, 0.4, 0.7), 2.0, TIER_RATIOS_SMALL)
	var core: Node3D = tiers["inner"]
	var mid_tier := _tier_at(tiers, 5.8)
	_zone(arena, core, 1, Vector3.ZERO, 0.0, Vector2(6.4, 6.4))
	_sweeper(arena, Vector3.ZERO, 3.0, 1.3, Color(0.95, 0.27, 0.27), 0.55, core)
	_bumpers(mid_tier, [Vector3(0, 0, 5.85), Vector3(5.07, 0, -2.92), Vector3(-5.07, 0, -2.92)], Color(0.3, 0.75, 1.0))
	_light_decor(arena)
	return {
		"kind": 0, "spawns": _ring_spawns(8, 4.0, TAU / 16.0), "bot_radius": 5.4, "bot_min_radius": 0.0,
		"cam_radius": 19.0, "cam_height": 13.0, "shrinkable": true,
	}


## MAP 21 Conveyor Mill: four belts run clockwise around a central platform (the middle tier ring).
static func _build_conveyor_mill(arena: Node3D) -> Dictionary:
	var half := 10.0
	var tiers := _tiered_box(arena, half, Color(0.55, 0.6, 0.7), Color(0.3, 0.3, 0.45))
	var core: Node3D = tiers["inner"]
	var mid_tier := _tier_at(tiers, 5.5)
	var belt := Vector2(8.6, 2.6)
	var col := Color(0.22, 0.24, 0.3)
	_zone(arena, mid_tier, 0, Vector3(0, 0, -5.5), 0.0, belt, 3.4, col)      # north side, runs east
	_zone(arena, mid_tier, 0, Vector3(5.5, 0, 0), -90.0, belt, 3.4, col)     # east side, runs south
	_zone(arena, mid_tier, 0, Vector3(0, 0, 5.5), 180.0, belt, 3.4, col)     # south side, runs west
	_zone(arena, mid_tier, 0, Vector3(-5.5, 0, 0), 90.0, belt, 3.4, col)     # west side, runs north
	_sweeper(arena, Vector3.ZERO, 3.0, 1.4, Color(0.95, 0.27, 0.27), 0.55, core)
	_light_decor(arena)
	return {
		"kind": 0, "spawns": _ring_spawns(8, 3.8, TAU / 16.0), "bot_radius": 6.5, "bot_min_radius": 0.0,
		"cam_radius": 20.0, "cam_height": 14.0, "shrinkable": true,
	}


## MAP 22 Wind Tunnel: four fans on the rim blow across the disc in a pinwheel, in pulses.
static func _build_wind_tunnel(arena: Node3D) -> Dictionary:
	var radius := 9.5
	var tiers := _tiered_disc(arena, radius, Color(0.5, 0.85, 0.7), Color(0.2, 0.4, 0.45))
	var core: Node3D = tiers["inner"]
	var outer := _tier_at(tiers, 8.6)
	_hammer(arena, Vector3.ZERO, 2.2, 1.6, Color(0.95, 0.27, 0.27), 0.0, core)
	_zone(arena, outer, 2, Vector3(-8.3, 0, -3.8), 0.0, Vector2(13.0, 4.2), 5.2, Color.WHITE, 0.0)     # blows east
	_zone(arena, outer, 2, Vector3(3.8, 0, -8.3), -90.0, Vector2(13.0, 4.2), 5.2, Color.WHITE, 1.0)    # blows south
	_zone(arena, outer, 2, Vector3(8.3, 0, 3.8), 180.0, Vector2(13.0, 4.2), 5.2, Color.WHITE, 2.0)     # blows west
	_zone(arena, outer, 2, Vector3(-3.8, 0, 8.3), 90.0, Vector2(13.0, 4.2), 5.2, Color.WHITE, 3.0)     # blows north
	_light_decor(arena)
	var spawns: Array = []
	for i in 8:
		var a := float(i) * TAU / 8.0 + TAU / 16.0
		spawns.append(Vector3(cos(a) * 4.8, 0.6, sin(a) * 4.8))
	return {
		"kind": 0, "spawns": spawns, "bot_radius": 6.5, "bot_min_radius": 0.0,
		"cam_radius": 21.0, "cam_height": 15.0, "shrinkable": true,
	}


# ---------------------------------------------------------------------------
# MAP 23: Race Rush - an obstacle race along +Z: sweepers, a swimming pool, a gap-jump
# section with hammers and a final sprint to the finish line. Falling = back to the last checkpoint.

static func _race_block(arena: Node3D, size: Vector3, top_center: Vector3, color: Color) -> StaticBody3D:
	var body := StaticBody3D.new()
	body.collision_layer = 1
	body.collision_mask = 0
	body.position = top_center - Vector3(0.0, size.y * 0.5, 0.0)
	var shape := CollisionShape3D.new()
	var box := BoxShape3D.new()
	box.size = size
	shape.shape = box
	body.add_child(shape)
	body.add_child(Scenery.mesh_instance(Scenery.box(size), _map_mat(color, 0.72), Vector3.ZERO))
	arena.add_child(body)
	return body


static func _build_race_rush(arena: Node3D) -> Dictionary:
	var track := Color(0.36, 0.62, 0.86)
	var accent := Color(1.0, 0.62, 0.2)
	var pad := Color(0.52, 0.42, 0.78)
	_race_block(arena, Vector3(20.0, 1.0, 18.0), Vector3(0, 0, 3.0), accent)                  # start
	_race_block(arena, Vector3(16.0, 1.0, 30.0), Vector3(0, 0, 27.0), track)                  # runway
	_sweeper(arena, Vector3(0, 0, 21.0), 3.4, 1.4, Color(1.0, 0.45, 0.2))
	_sweeper(arena, Vector3(0, 0, 31.0), 3.4, -1.7, Color(0.95, 0.27, 0.27))
	_bumpers(arena.obstacles_root, [Vector3(-5.5, 0, 37.0), Vector3(5.5, 0, 37.0)], Color(0.95, 0.35, 0.65))
	# Swimming pool (z 42..68): floor 3.2 m down, side walls, water volume + translucent surface.
	_race_block(arena, Vector3(16.0, 1.0, 26.0), Vector3(0, -3.2, 55.0), Color(0.25, 0.45, 0.62))
	for sx in [-8.5, 8.5]:
		_race_block(arena, Vector3(1.0, 4.3, 26.0), Vector3(sx, 0.9, 55.0), pad)
	var water := Area3D.new()
	water.set_script(WaterZoneScript)
	water.set("size", Vector3(16.0, 3.6, 26.0))
	water.position = Vector3(0, -1.5, 55.0)
	arena.add_child(water)
	var surface := Scenery.mesh_instance(Scenery.box(Vector3(16.0, 3.5, 26.0)), Scenery.mat(Color(0.18, 0.55, 0.95), 0.15, false, 0.5), Vector3(0, -1.55, 55.0), false)
	arena.add_child(surface)
	_race_block(arena, Vector3(16.0, 1.0, 10.0), Vector3(0, 0, 73.0), accent)                 # checkpoint 2
	# Gap-jump platforms with hammers.
	var wp: Array = [Vector3(0, 0, 12.0), Vector3(0, 0, 40.0), Vector3(0, 0, 55.0), Vector3(0, 0, 73.0)]
	for i in 7:
		var px := 3.5 * (1.0 if i % 2 == 0 else -1.0)
		var pz := 84.0 + float(i) * 7.5
		_race_block(arena, Vector3(5.5, 1.0, 5.5), Vector3(px, 0, pz), pad if i % 2 == 0 else track)
		wp.append(Vector3(px, 0, pz))
		if i == 2 or i == 4 or i == 5:
			_hammer(arena, Vector3(px, 0, pz), 2.2, 2.0 if i % 2 == 0 else -2.0, Color(0.62, 0.36, 0.95), float(i))
	_race_block(arena, Vector3(16.0, 1.0, 28.0), Vector3(0, 0, 148.0), track)                 # final sprint
	_sweeper(arena, Vector3(0, 0, 140.0), 3.4, 1.8, Color(1.0, 0.45, 0.2))
	_sweeper(arena, Vector3(0, 0, 148.0), 3.4, -2.0, Color(0.95, 0.27, 0.27))
	wp.append(Vector3(0, 0, 140.0))
	wp.append(Vector3(0, 0, 160.0))
	# Finish arch + checker strip.
	var finish_z := 156.0
	arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(16.0, 0.06, 2.0)), _map_mat(Color(1, 1, 1), 0.6), Vector3(0, 0.03, finish_z), false))
	for sx in [-7.5, 7.5]:
		arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.7, 7.0, 0.7)), _map_mat(Color(0.95, 0.2, 0.25), 0.6), Vector3(sx, 3.5, finish_z), false))
	arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(16.0, 1.1, 0.7)), _map_mat(Color(0.95, 0.2, 0.25), 0.6), Vector3(0, 7.0, finish_z), false))
	_race_block(arena, Vector3(16.0, 4.0, 1.0), Vector3(0, 1.5, 162.5), pad)                  # back wall
	_sky_decor(arena)
	var spawns: Array = []
	for row in 2:
		for c in 6:
			spawns.append(Vector3(-8.0 + 3.2 * float(c), 0.6, -5.0 + 3.5 * float(row)))
	return {
		"kind": 3, "spawns": spawns, "bot_radius": 300.0, "bot_min_radius": 0.0,
		"cam_radius": 60.0, "cam_height": 50.0, "shrinkable": false,
		"race": {"finish_z": finish_z, "finish_half_width": 8.0, "checkpoint_radius": 8.0, "waypoints": wp,
			"checkpoints": [Vector3(0, 0.6, 40.0), Vector3(0, 0.6, 73.0), Vector3(-3.5, 0.6, 106.5)]},
	}


# ---------------------------------------------------------------------------
# MAP 24: Vanishing Floor - a 7x7 grid of tiles. The host collapses random tiles on a timer that
# speeds up (plus the normal "step on it and it crumbles"). Last one standing wins.

static func _build_vanish_floor(arena: Node3D) -> Dictionary:
	var n := 7
	var cell := 3.4
	var palette := [Color(0.25, 0.75, 0.95), Color(0.98, 0.62, 0.22), Color(0.62, 0.45, 0.95), Color(0.35, 0.85, 0.55)]
	for gx in n:
		for gz in n:
			var tile := TileScene.instantiate()
			tile.name = "VanishTile_%d_%d" % [gx, gz]
			tile.visual_pitch = cell
			tile.configure(Vector3(cell - 0.12, 0.4, cell - 0.12), palette[(gx + gz) % palette.size()])
			tile.position = Vector3((float(gx) - float(n - 1) * 0.5) * cell, -0.2, (float(gz) - float(n - 1) * 0.5) * cell)
			arena.obstacles_root.add_child(tile)
	_sky_decor(arena)
	_balloons(arena, 18.0)
	var spawns: Array = []
	for i in 12:
		var a := float(i) * TAU / 12.0
		spawns.append(Vector3(cos(a) * 6.0, 0.6, sin(a) * 6.0))
	return {
		"kind": 0, "spawns": spawns, "bot_radius": 11.0, "bot_min_radius": 0.0,
		"cam_radius": 20.0, "cam_height": 16.0, "shrinkable": false, "vanish": true,
	}


# ---------------------------------------------------------------------------
# MAP 25: Swim Run - a whole lake. Start dock, 4 current zones (calm, sideways, against you,
# with you), sweepers and bumpers on the surface, two islands, finish gate in the water.
# Swimmers float by themselves; walls of docks / islands are climbed automatically.

static func _water_box(arena: Node3D, center: Vector3, size: Vector3, flow: Vector3) -> void:
	var water := Area3D.new()
	water.set_script(WaterZoneScript)
	water.set("size", size)
	water.set("flow", flow)
	water.position = center
	arena.add_child(water)


static func _build_swim_run(arena: Node3D) -> Dictionary:
	var dock := Color(0.82, 0.62, 0.38)
	var pad := Color(0.52, 0.42, 0.78)
	var surface_y := -0.6
	var floor_y := -5.1
	var lake_len := 160.0
	var lake_z0 := 11.0
	var lake_center_z := lake_z0 + lake_len * 0.5
	_race_block(arena, Vector3(26.0, 1.0, 16.0), Vector3(0, 0, 3.0), dock)                             # start dock
	_race_block(arena, Vector3(44.0, 1.0, lake_len), Vector3(0, floor_y, lake_center_z), Color(0.22, 0.42, 0.55))
	for sx in [-22.5, 22.5]:
		_race_block(arena, Vector3(1.0, 8.0, lake_len), Vector3(sx, 1.5, lake_center_z), pad)
	# Four current zones (each 40 long) + the translucent surface drawn once.
	var flows := [Vector3.ZERO, Vector3(3.5, 0, 0), Vector3(0, 0, -2.2), Vector3(0, 0, 2.5)]
	for i in 4:
		var zc := lake_z0 + 20.0 + float(i) * 40.0
		_water_box(arena, Vector3(0, surface_y - 2.5, zc), Vector3(44.0, 5.0, 40.0), flows[i])
	arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(44.0, 5.0, lake_len)), Scenery.mat(Color(0.14, 0.55, 0.95), 0.12, false, 0.5), Vector3(0, surface_y - 2.5, lake_center_z), false))
	# Surface hazards.
	_sweeper(arena, Vector3(0, -2.6, 38.0), 3.6, 1.5, Color(1.0, 0.45, 0.2), 1.6)
	_sweeper(arena, Vector3(-11.0, -2.6, 62.0), 3.4, -1.8, Color(0.95, 0.27, 0.27), 1.6)
	_sweeper(arena, Vector3(11.0, -2.6, 62.0), 3.4, 1.8, Color(0.95, 0.27, 0.27), 1.6)
	_bumpers(arena.obstacles_root, [Vector3(-14.0, -0.6, 78.0), Vector3(-6.0, -0.6, 86.0), Vector3(6.0, -0.6, 78.0), Vector3(14.0, -0.6, 86.0)], Color(0.95, 0.35, 0.65))
	# Islands (rest + checkpoint), offset from the straight line so the middle stays swimmable.
	_race_block(arena, Vector3(8.0, 1.0, 8.0), Vector3(-9.0, -0.3, 75.0), dock)
	_race_block(arena, Vector3(8.0, 1.0, 8.0), Vector3(9.0, -0.3, 115.0), dock)
	# Keep the island checkpoint clear: the hammer guards the water beside the
	# island instead of spawning a recovering player inside its collision head.
	_hammer(arena, Vector3(-9.0, -2.6, 75.0), 2.2, 2.0, Color(0.62, 0.36, 0.95), 0.0)
	_sweeper(arena, Vector3(0, -2.6, 104.0), 3.6, -1.6, Color(1.0, 0.45, 0.2), 1.6)
	_sweeper(arena, Vector3(0, -2.6, 144.0), 3.6, 1.9, Color(0.95, 0.27, 0.27), 1.6)
	# Optional stepping lanes. Keep the central swim route open and the edges
	# unguarded so a player can deliberately jump or fall back into the lake.
	var step_colors := [Color("#a38ae4"), Color("#73cee9"), Color("#efc65f"), Color("#e89acb")]
	for i in 8:
		var side := -1.0 if i < 4 else 1.0
		var leg := i % 4
		var step_z := (19.0 if side < 0.0 else 121.0) + 5.2 * leg
		var platform := _race_block(arena, Vector3(4.5, 0.7, 3.5), Vector3(side * (9.0 + 1.4 * (leg % 2)), -0.04 + 0.1 * (leg % 2), step_z), step_colors[i % step_colors.size()])
		platform.name = "Swim_Step_%02d" % (i + 1)
	# Optional end-to-end platform route. The existing right-hand four steps
	# remain in place and form its middle leg. No railing blocks lake access.
	var linked_z := [13.5, 19.0, 24.5, 30.0, 35.5, 41.0, 46.5, 52.0, 57.5, 63.0,
		68.5, 74.0, 79.5, 85.0, 90.5, 96.0, 101.5, 107.0, 112.5,
		142.0, 147.5, 153.0, 158.5, 164.0, 169.5]
	for i in linked_z.size():
		var z: float = linked_z[i]
		var x := 9.0 + (1.1 if i % 2 == 1 else 0.0)
		var length := 3.7 if i % 3 == 1 else 4.2
		var step := _race_block(arena, Vector3(4.4, 0.72, length), Vector3(x, 0.08 + (0.10 if i % 3 == 1 else 0.0), z), step_colors[(i + 1) % step_colors.size()])
		step.name = "Swim_Route_Platform_%02d" % (i + 1)
	# Finish gate over the water + the finish dock behind it.
	var finish_z := 163.0
	for sx in [-20.5, 20.5]:
		arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.8, 12.0, 0.8)), _map_mat(Color(0.95, 0.2, 0.25), 0.6), Vector3(sx, 1.0, finish_z), false))
	arena.add_child(Scenery.mesh_instance(Scenery.box(Vector3(42.0, 1.2, 0.8)), _map_mat(Color(0.95, 0.2, 0.25), 0.6), Vector3(0, 7.0, finish_z), false))
	_race_block(arena, Vector3(44.0, 1.0, 12.0), Vector3(0, 0, 177.0), dock)
	_race_block(arena, Vector3(44.0, 6.0, 1.0), Vector3(0, 1.0, 183.5), pad)
	_sky_decor(arena)
	var spawns: Array = []
	for row in 2:
		for c in 6:
			spawns.append(Vector3(-10.0 + 4.0 * float(c), 0.6, -4.0 + 3.5 * float(row)))
	return {
		"kind": 3, "spawns": spawns, "bot_radius": 300.0, "bot_min_radius": 0.0,
		"cam_radius": 70.0, "cam_height": 55.0, "shrinkable": false,
		"race": {"finish_z": finish_z, "finish_half_width": 21.0, "checkpoint_radius": 12.0, "min_y": -4.0,
			"waypoints": [Vector3(0, 0, 12.0), Vector3(0, 0, 50.0), Vector3(0, 0, 90.0), Vector3(0, 0, 130.0), Vector3(0, 0, 175.0)],
			"checkpoints": [Vector3(-9.0, 0.3, 75.0), Vector3(9.0, 0.3, 115.0)]},
	}


static func _open_door(door_h: Dictionary, door_v: Dictionary, a: Vector2i, b: Vector2i) -> void:
	if a.y == b.y:
		var left := a if a.x < b.x else b
		door_h["%d,%d" % [left.x, left.y]] = true
	else:
		var top := a if a.y < b.y else b
		door_v["%d,%d" % [top.x, top.y]] = true


static func _place_furniture(parent: Node3D, pid: int, pos: Vector3, yaw: float) -> void:
	var body := StaticBody3D.new()
	body.name = "FurnitureBarrier%d" % pid
	body.collision_layer = GameConstants.LAYER_WORLD
	body.collision_mask = 0
	body.position = pos
	body.rotation.y = yaw
	body.add_to_group("solid_barriers")
	# V8: houses were built for a 1.6 m capsule; the contender is 2.1 m tall, so the furniture
	# is enlarged to keep rooms and doors in proportion with the character.
	var size := PropsLib.size_of(pid) * HOUSE_FURNITURE_SCALE
	body.set_meta("barrier_size", size)
	var shape := CollisionShape3D.new()
	var box := BoxShape3D.new()
	box.size = size
	shape.shape = box
	shape.position = Vector3(0, size.y * 0.5, 0)
	body.add_child(shape)
	var prop_visual := PropsLib.build(pid)
	prop_visual.scale = Vector3.ONE * HOUSE_FURNITURE_SCALE
	body.add_child(prop_visual)
	parent.add_child(body)


## Shortest list of waypoints between two rooms (BFS over the door graph).
static func plan_path(graph: Dictionary, rooms: Array, from_room: int, to_room: int) -> Array:
	if from_room == to_room:
		return [rooms[to_room]["center"]]
	var prev: Dictionary = {from_room: -1}
	var via: Dictionary = {}
	var queue: Array = [from_room]
	while not queue.is_empty():
		var cur: int = queue.pop_front()
		if cur == to_room:
			break
		for edge in graph.get(cur, []):
			var nb: int = int(edge["to"])
			if prev.has(nb):
				continue
			prev[nb] = cur
			via[nb] = edge["door"]
			queue.append(nb)
	if not prev.has(to_room):
		return [rooms[to_room]["center"]]
	var rev: Array = []
	var node := to_room
	while node != from_room:
		rev.append(rooms[node]["center"])
		rev.append(via[node])
		node = int(prev[node])
	rev.reverse()
	return rev


## Index of the room that contains a world position.
static func room_at(rooms: Array, pos: Vector3, rw: float, rd: float) -> int:
	var best := 0
	var best_d := INF
	for i in rooms.size():
		var c: Vector3 = rooms[i]["center"]
		var d := Vector2(c.x - pos.x, c.z - pos.z).length()
		if d < best_d:
			best_d = d
			best = i
	return best

extends RefCounted
## Shared 3D scenery builders (sky, sun, clouds, islands) used by the arena,
## the main menu background and the customisation preview.
## Everything is built from Godot primitive meshes: no external models required.
## Usage: const Scenery := preload("res://scripts/scenery.gd")

# Photorealistic 512 px materials shared by every map and quality tier. They
# remain small enough for weak phones and replace flat painted surfaces without
# changing any gameplay geometry or collision.
const REALISTIC_TEXTURE_ROOT := "res://assets/textures/realistic/"
const REALISTIC_SURFACES := {
	"concrete": ["concrete_albedo.png", "concrete_normal.png", 0.88, 0.62],
	"stone": ["stone_albedo.png", "stone_normal.png", 0.84, 0.82],
	"wood": ["wood_albedo.png", "wood_normal.png", 0.72, 0.68],
	"ceramic": ["ceramic_albedo.png", "ceramic_normal.png", 0.48, 0.72],
	"metal": ["metal_albedo.png", "metal_normal.png", 0.52, 0.46],
	"rubber": ["rubber_albedo.png", "rubber_normal.png", 0.93, 0.58],
	"fabric": ["fabric_albedo.png", "fabric_normal.png", 0.90, 0.52],
	"hazard": ["hazard_albedo.png", "hazard_normal.png", 0.55, 0.70],     # yellow/black warning paint on worn steel
	"spikes": ["spikes_albedo.png", "spikes_normal.png", 0.40, 0.60],     # scratched, rusty spike steel
	"belt": ["belt_albedo.png", "belt_normal.png", 0.88, 0.80],           # ribbed conveyor rubber
	"foliage": ["foliage_albedo.png", "foliage_normal.png", 0.86, 0.55],   # tree crowns
	"ice": ["ice_albedo.png", "ice_normal.png", 0.34, 0.78],              # pale frozen blocks around the water
}

# Punchy colour grade: deeper shadows and richer colour than a flat bright
# wash, without returning to the old clipped HDR look (1.45 saturation /
# 1.34 contrast / strong bloom). Exposure and brightness come down, contrast
# and saturation go up, and the ambient fill drops so lit/shadow sides model
# properly instead of everything being lifted towards white.
const COMFORT_EXPOSURE := 0.90
const COMFORT_BRIGHTNESS := 0.94
const COMFORT_CONTRAST := 1.10
const COMFORT_SATURATION := 1.15
const HIGH_GLOW_INTENSITY := 0.08
const HIGH_GLOW_BLOOM := 0.02
const HIGH_GLOW_THRESHOLD := 1.4
const HIGH_SUN_ENERGY := 1.12
const MEDIUM_SUN_ENERGY := 1.08
const LOW_SUN_ENERGY := 1.02
const DAY_AMBIENT_HIGH := 0.72
const DAY_AMBIENT_MEDIUM := 0.70
const DAY_AMBIENT_LOW := 0.66

# The world is water-and-ice only: one bright daytime sky, no night variant.
const SUN_ROTATION_DAY := Vector3(-52.0, 38.0, 0.0)
const SKY_SHADER := preload("res://assets/shaders/sky_dual.gdshader")
const SKY_IMAGE_ROOT := "res://assets/sky/"
const HAZARD_SHADER := preload("res://assets/shaders/hazard_surface.gdshader")
const DAY_HDR_PATH := "res://assets/sky/puresky_day_1k.hdr"


# ---------------------------------------------------------------------------
# Shared resource cache. Identical procedural materials / meshes are built once
# and reused; callers that need to tweak a property use dup_material() (or dup
# inside the build call) to get their own mutable copy. Bounded: when a cache
# fills, it is cleared wholesale - cached values are cheap and re-derivable.
const RESOURCE_CACHE_LIMIT := 512

static var _mat_cache: Dictionary = {}
static var _floor_cache: Dictionary = {}
static var _mesh_cache: Dictionary = {}
static var _res_stats := {
	"mat_hits": 0, "mat_misses": 0,
	"floor_hits": 0, "floor_misses": 0,
	"mesh_hits": 0, "mesh_misses": 0,
	"duplicates": 0, "evictions": 0,
}


static func _f3(v: float) -> String:
	return "%.4f" % v


static func _color_key(color: Color) -> String:
	return "%s,%s,%s,%s" % [_f3(color.r), _f3(color.g), _f3(color.b), _f3(color.a)]


static func _cache_put(cache: Dictionary, key: String, value: Resource) -> void:
	if cache.size() >= RESOURCE_CACHE_LIMIT:
		cache.clear()               # bounded growth; entries re-derive on demand
		_res_stats["evictions"] = int(_res_stats["evictions"]) + 1
	cache[key] = value


## Returns an independent, mutable copy of a shared material. Tracked for the
## debug statistics ("duplicates").
static func dup_material(m: Material) -> Material:
	_res_stats["duplicates"] = int(_res_stats["duplicates"]) + 1
	return m.duplicate()


## Debug statistics snapshot for the resource caches (does not reset).
static func cache_stats() -> Dictionary:
	return {
		"mat_hits": int(_res_stats["mat_hits"]), "mat_misses": int(_res_stats["mat_misses"]),
		"mat_cache_size": _mat_cache.size(),
		"floor_hits": int(_res_stats["floor_hits"]), "floor_misses": int(_res_stats["floor_misses"]),
		"floor_cache_size": _floor_cache.size(),
		"mesh_hits": int(_res_stats["mesh_hits"]), "mesh_misses": int(_res_stats["mesh_misses"]),
		"mesh_cache_size": _mesh_cache.size(),
		"duplicates": int(_res_stats["duplicates"]), "evictions": int(_res_stats["evictions"]),
		"limit": RESOURCE_CACHE_LIMIT,
	}


static func mat(color: Color, roughness := 0.75, unshaded := false, alpha := 1.0) -> StandardMaterial3D:
	var rim_enabled := not _potato()
	var key := "%s|%s|%d|%s|%d" % [_color_key(color), _f3(roughness), 1 if unshaded else 0, _f3(alpha), int(rim_enabled)]
	var cached: StandardMaterial3D = _mat_cache.get(key) as StandardMaterial3D
	if cached != null:
		_res_stats["mat_hits"] = int(_res_stats["mat_hits"]) + 1
		return cached
	var m := StandardMaterial3D.new()
	m.albedo_color = Color(color.r, color.g, color.b, alpha)
	m.roughness = roughness
	m.metallic = 0.0
	m.metallic_specular = 0.35
	if unshaded:
		m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	else:
		if rim_enabled:
			# Soft cartoon rim light: makes every shape pop and look less flat.
			m.rim_enabled = true
			m.rim = 0.28
			m.rim_tint = 0.55
	if alpha < 1.0:
		m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	_cache_put(_mat_cache, key, m)
	_res_stats["mat_misses"] = int(_res_stats["mat_misses"]) + 1
	return m


## Shared photorealistic material. A single 512 px albedo/normal pair is reused
## across every instance; UV repetition supplies detail without extra geometry.
## All quality tiers use the same surface, while the existing render-scale,
## shadow and post-process presets continue to protect weak devices.
static func surface_mat(surface: String, color := Color.WHITE, roughness := -1.0,
		uv_scale := 1.0, normal_strength := -1.0) -> StandardMaterial3D:
	if not REALISTIC_SURFACES.has(surface):
		surface = "concrete"
	var data: Array = REALISTIC_SURFACES[surface]
	var resolved_roughness: float = float(data[2]) if roughness < 0.0 else roughness
	var resolved_normal: float = float(data[3]) if normal_strength < 0.0 else normal_strength
	var key := "surface|%s|%s|%s|%s|%s" % [surface, _color_key(color), _f3(resolved_roughness), _f3(uv_scale), _f3(resolved_normal)]
	var cached: StandardMaterial3D = _mat_cache.get(key) as StandardMaterial3D
	if cached != null:
		_res_stats["mat_hits"] = int(_res_stats["mat_hits"]) + 1
		return cached
	var m := StandardMaterial3D.new()
	# Preserve map identity with a restrained tint while letting the generated
	# photographic material remain recognisable instead of becoming flat paint.
	var tint_strength := 0.62 if surface in ["rubber", "fabric"] else 0.46
	var tint := Color.WHITE.lerp(color, tint_strength)
	# Water-and-ice world: every surface is lifted towards a bright, cold tone
	# so the arenas read as pale ice and sunlit water, never as dark stone.
	tint = tint.lightened(0.14).lerp(Color(0.88, 0.94, 1.0), 0.14)
	tint.a = color.a
	m.albedo_color = tint
	m.albedo_texture = load(REALISTIC_TEXTURE_ROOT + str(data[0])) as Texture2D
	m.normal_enabled = true
	m.normal_texture = load(REALISTIC_TEXTURE_ROOT + str(data[1])) as Texture2D
	m.normal_scale = resolved_normal
	m.roughness = resolved_roughness
	m.metallic = 0.46 if surface == "metal" else (0.5 if surface in ["spikes", "hazard"] else 0.0)
	m.metallic_specular = 0.62 if surface in ["metal", "spikes"] else 0.36
	m.uv1_scale = Vector3.ONE * maxf(0.25, uv_scale)
	m.texture_filter = BaseMaterial3D.TEXTURE_FILTER_LINEAR_WITH_MIPMAPS
	if color.a < 1.0:
		m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	_cache_put(_mat_cache, key, m)
	_res_stats["mat_misses"] = int(_res_stats["mat_misses"]) + 1
	return m


## Floors use one shared stone surface on every tier. The `cell_size` parameter
## controls texture repetition and keeps a stable texel density on large slabs.
static func floor_mat(color: Color, roughness := 0.82, cell_size := 1.5) -> Material:
	var uv_scale := clampf(cell_size * 0.75, 0.75, 4.0)
	var key := "photo_floor|%s|%s|%s" % [_color_key(color), _f3(roughness), _f3(uv_scale)]
	var cached: Material = _floor_cache.get(key) as Material
	if cached != null:
		_res_stats["floor_hits"] = int(_res_stats["floor_hits"]) + 1
		return cached
	var m: Material = surface_mat("stone", color, roughness, uv_scale)
	_cache_put(_floor_cache, key, m)
	_res_stats["floor_misses"] = int(_res_stats["floor_misses"]) + 1
	return m


## Furniture has no per-vertex semantic labels, so this inexpensive heuristic
## selects a plausible shared surface from colour/value/roughness. Builders may
## still call surface_mat directly when the material is known.
static func prop_mat(color: Color, roughness := 0.7, uv_scale := 1.0) -> StandardMaterial3D:
	var max_c := maxf(color.r, maxf(color.g, color.b))
	var min_c := minf(color.r, minf(color.g, color.b))
	var saturation := max_c - min_c
	var surface := "fabric"
	if color.r > color.g * 1.12 and color.g > color.b * 1.12 and roughness >= 0.58:
		surface = "wood"
	elif saturation < 0.16 and max_c > 0.56 and roughness >= 0.58:
		surface = "ceramic"
	elif saturation < 0.19 or roughness < 0.52:
		surface = "metal"
	elif roughness > 0.84:
		surface = "rubber"
	return surface_mat(surface, color, roughness, uv_scale)


static func _low_quality() -> bool:
	return SettingsManager != null and int(SettingsManager.get_setting("graphics_preset")) in [SettingsManager.PRESET_LOW, SettingsManager.PRESET_POTATO]


## POTATO is even cheaper than LOW: it reads the same weak-device paths plus
## its own extra reductions (detail factor, cloud puffs, sky decor).
static func _potato() -> bool:
	return SettingsManager != null and int(SettingsManager.get_setting("graphics_preset")) == SettingsManager.PRESET_POTATO


static func _detail_factor() -> float:
	# Four distinct geometry tiers: Potato .35x, Low .5x, Medium .75x, High 1x.
	if SettingsManager == null:
		return 0.75
	match int(SettingsManager.get_setting("graphics_preset")):
		SettingsManager.PRESET_LOW:
			return 0.5
		SettingsManager.PRESET_HIGH:
			return 1.0
		SettingsManager.PRESET_POTATO:
			return 0.35
		_:
			return 0.75


## Scale primitive mesh detail for weak devices without changing gameplay/collision shapes.
static func detail_segments(requested: int, minimum := 4) -> int:
	return maxi(minimum, int(round(float(requested) * _detail_factor())))


static func detail_rings(requested: int, minimum := 3) -> int:
	return maxi(minimum, int(round(float(requested) * _detail_factor())))


static func mesh_instance(mesh: Mesh, material: Material, pos := Vector3.ZERO, cast_shadow := true) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	mi.mesh = mesh
	mi.material_override = material
	mi.position = pos
	if not cast_shadow:
		mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	return mi


static func sphere(radius: float, segments := 16, rings := 8) -> SphereMesh:
	var segs := detail_segments(segments)
	var rgs := detail_rings(rings)
	var key := "sphere|%s|%d|%d" % [_f3(radius), segs, rgs]
	var cached: SphereMesh = _mesh_cache.get(key) as SphereMesh
	if cached != null:
		_res_stats["mesh_hits"] = int(_res_stats["mesh_hits"]) + 1
		return cached
	var s := SphereMesh.new()
	s.radius = radius
	s.height = radius * 2.0
	s.radial_segments = segs
	s.rings = rgs
	_cache_put(_mesh_cache, key, s)
	_res_stats["mesh_misses"] = int(_res_stats["mesh_misses"]) + 1
	return s


static func box(size: Vector3) -> BoxMesh:
	var key := "box|%s,%s,%s" % [_f3(size.x), _f3(size.y), _f3(size.z)]
	var cached: BoxMesh = _mesh_cache.get(key) as BoxMesh
	if cached != null:
		_res_stats["mesh_hits"] = int(_res_stats["mesh_hits"]) + 1
		return cached
	var b := BoxMesh.new()
	b.size = size
	_cache_put(_mesh_cache, key, b)
	_res_stats["mesh_misses"] = int(_res_stats["mesh_misses"]) + 1
	return b


static func cylinder(top: float, bottom: float, height: float, segments := 24) -> CylinderMesh:
	var segs := detail_segments(segments)
	var key := "cyl|%s|%s|%s|%d" % [_f3(top), _f3(bottom), _f3(height), segs]
	var cached: CylinderMesh = _mesh_cache.get(key) as CylinderMesh
	if cached != null:
		_res_stats["mesh_hits"] = int(_res_stats["mesh_hits"]) + 1
		return cached
	var c := CylinderMesh.new()
	c.top_radius = top
	c.bottom_radius = bottom
	c.height = height
	c.radial_segments = segs
	_cache_put(_mesh_cache, key, c)
	_res_stats["mesh_misses"] = int(_res_stats["mesh_misses"]) + 1
	return c


static func capsule(radius: float, height: float) -> CapsuleMesh:
	var segs := detail_segments(16)
	var rgs := detail_rings(6)
	var key := "cap|%s|%s|%d|%d" % [_f3(radius), _f3(height), segs, rgs]
	var cached: CapsuleMesh = _mesh_cache.get(key) as CapsuleMesh
	if cached != null:
		_res_stats["mesh_hits"] = int(_res_stats["mesh_hits"]) + 1
		return cached
	var c := CapsuleMesh.new()
	c.radius = radius
	c.height = height
	c.radial_segments = segs
	c.rings = rgs
	_cache_put(_mesh_cache, key, c)
	_res_stats["mesh_misses"] = int(_res_stats["mesh_misses"]) + 1
	return c


static func torus(inner_radius: float, outer_radius: float, rings := 48, ring_segments := 8) -> TorusMesh:
	var rgs := detail_segments(rings, 12)
	var segs := detail_segments(ring_segments, 4)
	var key := "torus|%s|%s|%d|%d" % [_f3(inner_radius), _f3(outer_radius), rgs, segs]
	var cached: TorusMesh = _mesh_cache.get(key) as TorusMesh
	if cached != null:
		_res_stats["mesh_hits"] = int(_res_stats["mesh_hits"]) + 1
		return cached
	var t := TorusMesh.new()
	t.inner_radius = inner_radius
	t.outer_radius = outer_radius
	t.rings = rgs
	t.ring_segments = segs
	_cache_put(_mesh_cache, key, t)
	_res_stats["mesh_misses"] = int(_res_stats["mesh_misses"]) + 1
	return t


## Sky + key light + fog. Returns {"world_env", "env", "sun"}.
## The world has one bright daytime sky; the night variant was removed.
static func build_environment(parent: Node, shadows: bool, graphics_preset: int) -> Dictionary:
	var world_env := WorldEnvironment.new()
	world_env.name = "WorldEnvironment"
	var env := Environment.new()
	configure_environment(env, graphics_preset)
	env.fog_enabled = graphics_preset == SettingsManager.PRESET_HIGH
	env.fog_light_color = Color(0.74, 0.88, 1.0)
	env.fog_density = 0.0025
	env.fog_sky_affect = 0.0
	env.glow_enabled = graphics_preset == SettingsManager.PRESET_HIGH
	if env.glow_enabled:
		env.glow_intensity = HIGH_GLOW_INTENSITY
		env.glow_bloom = HIGH_GLOW_BLOOM
		env.glow_hdr_threshold = HIGH_GLOW_THRESHOLD
	world_env.environment = env
	parent.add_child(world_env)

	var sun := DirectionalLight3D.new()
	sun.name = "Sun"
	configure_key_light(sun, graphics_preset, shadows)
	sun.directional_shadow_mode = DirectionalLight3D.SHADOW_PARALLEL_2_SPLITS
	sun.directional_shadow_split_1 = 0.3
	sun.directional_shadow_blend_splits = true
	sun.directional_shadow_max_distance = 70.0
	sun.shadow_bias = 0.04
	sun.shadow_normal_bias = 1.2
	sun.shadow_blur = 1.4
	parent.add_child(sun)
	return {"world_env": world_env, "env": env, "sun": sun}


static func key_light_energy(graphics_preset: int) -> float:
	return HIGH_SUN_ENERGY if graphics_preset == SettingsManager.PRESET_HIGH else (MEDIUM_SUN_ENERGY if graphics_preset == SettingsManager.PRESET_MEDIUM else LOW_SUN_ENERGY)


static func configure_key_light(light: DirectionalLight3D, graphics_preset: int, shadows: bool) -> void:
	light.rotation_degrees = SUN_ROTATION_DAY
	light.light_energy = key_light_energy(graphics_preset)
	light.light_color = Color(1.0, 0.95, 0.84)
	light.shadow_enabled = shadows


## Direction of the sun in the sky (the light node shines along -Z, so the body sits on +Z).
static func sky_body_direction() -> Vector3:
	var b := Basis.from_euler(Vector3(deg_to_rad(SUN_ROTATION_DAY.x), deg_to_rad(SUN_ROTATION_DAY.y), deg_to_rad(SUN_ROTATION_DAY.z)))
	return b.z.normalized()


static func build_sky_material() -> ShaderMaterial:
	var m := ShaderMaterial.new()
	m.shader = SKY_SHADER
	m.set_shader_parameter("body_dir", sky_body_direction())
	# Picture based sky (sun and drifting clouds). Falls back to the procedural look if a file is missing.
	var body_path := SKY_IMAGE_ROOT + "sun.png"
	var cloud_path := SKY_IMAGE_ROOT + "clouds_day.png"
	var star_path := SKY_IMAGE_ROOT + "stars.png"
	if ResourceLoader.exists(body_path) and ResourceLoader.exists(cloud_path) and ResourceLoader.exists(star_path):
		m.set_shader_parameter("body_tex", load(body_path))
		m.set_shader_parameter("cloud_tex", load(cloud_path))
		m.set_shader_parameter("star_tex", load(star_path))
		m.set_shader_parameter("body_additive", 1.0)
		m.set_shader_parameter("body_tex_radius", 1.0)
		m.set_shader_parameter("use_images", 1.0)
	m.set_shader_parameter("top_color", Color(0.10, 0.36, 0.85))
	m.set_shader_parameter("horizon_color", Color(0.72, 0.87, 0.99))
	m.set_shader_parameter("ground_color", Color(0.46, 0.60, 0.72))
	m.set_shader_parameter("body_color", Color(1.0, 0.96, 0.82))
	m.set_shader_parameter("halo_color", Color(1.0, 0.82, 0.52))
	m.set_shader_parameter("cloud_color", Color(1.0, 1.0, 1.0))
	m.set_shader_parameter("body_size", 0.05)
	m.set_shader_parameter("halo_power", 60.0)
	m.set_shader_parameter("halo_strength", 0.6)
	m.set_shader_parameter("star_amount", 0.0)
	m.set_shader_parameter("cloud_amount", 0.6)
	m.set_shader_parameter("energy", 1.0)
	return m


static func configure_environment(env: Environment, graphics_preset: int) -> void:
	var sky := Sky.new()
	sky.sky_material = build_sky_material()
	sky.radiance_size = Sky.RADIANCE_SIZE_64 if graphics_preset != SettingsManager.PRESET_HIGH else Sky.RADIANCE_SIZE_128
	sky.process_mode = Sky.PROCESS_MODE_QUALITY   # radiance is rendered once; the animated clouds are drawn only in the visible pass
	env.background_mode = Environment.BG_SKY
	env.sky = sky
	# Ambient comes from a plain colour (cheap, predictable, identical on every tier).
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.reflected_light_source = Environment.REFLECTION_SOURCE_SKY
	env.ambient_light_color = Color(0.86, 0.93, 1.0)
	env.ambient_light_energy = DAY_AMBIENT_HIGH if graphics_preset == SettingsManager.PRESET_HIGH else (DAY_AMBIENT_MEDIUM if graphics_preset != SettingsManager.PRESET_POTATO else DAY_AMBIENT_LOW)
	env.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env.tonemap_exposure = COMFORT_EXPOSURE
	env.adjustment_enabled = graphics_preset != SettingsManager.PRESET_POTATO
	env.adjustment_brightness = COMFORT_BRIGHTNESS
	env.adjustment_contrast = COMFORT_CONTRAST
	env.adjustment_saturation = COMFORT_SATURATION


## Death floor under the map: a bright pool of water. Its surface is exactly at
## the kill height, so whoever falls dies the moment they touch it. Picture
## textures + a flowing, bubbling shader + rising bubbles + pale ice spires.
static func build_water_floor(root: Node3D, y: float, radius: float) -> void:
	var base := "res://assets/textures/realistic/water_"
	if not ResourceLoader.exists(base + "albedo.png"):
		return
	var mat := ShaderMaterial.new()
	mat.shader = HAZARD_SHADER
	mat.set_shader_parameter("albedo_tex", load(base + "albedo.png"))
	mat.set_shader_parameter("normal_tex", load(base + "normal.png"))
	mat.set_shader_parameter("emission_tex", load(base + "emission.png"))
	mat.set_shader_parameter("emission_energy", 0.34)
	mat.set_shader_parameter("roughness_value", 0.30)
	mat.set_shader_parameter("alpha_value", 0.96)
	mat.set_shader_parameter("wave_amp", 0.30)
	mat.set_shader_parameter("uv_scale", 0.05)
	mat.set_shader_parameter("scroll", Vector2(0.028, 0.018))
	mat.set_shader_parameter("flow_warp", 0.03)
	mat.set_shader_parameter("bubble_color", Color(0.82, 0.94, 1.0))
	mat.set_shader_parameter("bubble_strength", 0.48)
	mat.set_shader_parameter("bubble_scale", 0.34)
	var plane := PlaneMesh.new()
	plane.size = Vector2(radius * 2.0, radius * 2.0)
	# The previous 96x96 grid was wasteful on weak devices. The waves remain
	# smooth at this distance while POTATO cuts the vertex count by almost 9x.
	var hazard_subdiv := 32 if _potato() else (48 if _low_quality() else 64)
	plane.subdivide_width = hazard_subdiv
	plane.subdivide_depth = hazard_subdiv
	var mi := MeshInstance3D.new()
	mi.name = "WaterFloor"
	mi.mesh = plane
	mi.material_override = mat
	mi.position = Vector3(0.0, y, 0.0)
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	root.add_child(mi)
	if not _potato():
		var glow := OmniLight3D.new()
		glow.name = "WaterGlow"
		glow.position = Vector3(0.0, y + 6.0, 0.0)
		glow.omni_range = 76.0
		glow.light_energy = 0.55
		glow.light_color = Color(0.55, 0.82, 1.0)
		glow.shadow_enabled = false
		root.add_child(glow)
		_water_particles(root, y)
		_ice_pillars(root, y)


## Sprite material for the rising bubbles / splashes (billboards that always face the camera).
static func sprite_particle_mat(path: String, additive: bool) -> StandardMaterial3D:
	var m := StandardMaterial3D.new()
	m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	if additive:
		m.blend_mode = BaseMaterial3D.BLEND_MODE_ADD
	m.billboard_mode = BaseMaterial3D.BILLBOARD_ENABLED
	m.billboard_keep_scale = true
	m.vertex_color_use_as_albedo = true
	m.cull_mode = BaseMaterial3D.CULL_DISABLED
	if ResourceLoader.exists(path):
		m.albedo_texture = load(path) as Texture2D
	return m


## Rising bubbles and a light spray everywhere under the map: the water breathes.
static func _water_particles(root: Node3D, y: float) -> void:
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	var divider := 1
	if preset == SettingsManager.PRESET_LOW:
		divider = 4
	elif preset == SettingsManager.PRESET_MEDIUM:
		divider = 2
	var tex_root := "res://assets/textures/realistic/"
	var fade := Gradient.new()
	fade.set_color(0, Color(1, 1, 1, 1))
	fade.set_color(1, Color(1, 1, 1, 0))
	var shrink := Curve.new()
	shrink.add_point(Vector2(0.0, 0.25))
	shrink.add_point(Vector2(0.35, 1.0))
	shrink.add_point(Vector2(0.9, 0.7))
	shrink.add_point(Vector2(1.0, 0.0))
	var tint := Color(0.88, 0.96, 1.0)
	var bubble_quad := QuadMesh.new()
	bubble_quad.size = Vector2(1.0, 1.0)
	var bm := sprite_particle_mat(tex_root + "water_bubble.png", false)
	bm.albedo_color = tint
	bubble_quad.material = bm
	var bubbles := CPUParticles3D.new()
	bubbles.name = "RisingBubbles"
	bubbles.mesh = bubble_quad
	bubbles.amount = int(260 / divider)
	bubbles.lifetime = 3.2
	bubbles.preprocess = 3.2
	bubbles.emission_shape = CPUParticles3D.EMISSION_SHAPE_BOX
	bubbles.emission_box_extents = Vector3(48.0, 0.1, 48.0)
	bubbles.direction = Vector3.UP
	bubbles.spread = 14.0
	bubbles.gravity = Vector3(0.0, 0.5, 0.0)
	bubbles.initial_velocity_min = 0.9
	bubbles.initial_velocity_max = 2.6
	bubbles.scale_amount_min = 0.7
	bubbles.scale_amount_max = 2.0
	bubbles.scale_amount_curve = shrink
	bubbles.color_ramp = fade
	bubbles.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	bubbles.position = Vector3(0.0, y + 0.1, 0.0)
	root.add_child(bubbles)
	# A soft spray of droplets drifts above the surface so the pool reads as
	# water, not as a flat blue plane.
	var spray_quad := QuadMesh.new()
	spray_quad.size = Vector2(0.8, 0.8)
	var sm := sprite_particle_mat(tex_root + "water_splash.png", false)
	sm.albedo_color = Color(0.80, 0.94, 1.0, 0.85)
	spray_quad.material = sm
	var spray := CPUParticles3D.new()
	spray.name = "WaterSpray"
	spray.mesh = spray_quad
	spray.amount = int(90 / divider)
	spray.lifetime = 3.0
	spray.preprocess = 3.0
	spray.emission_shape = CPUParticles3D.EMISSION_SHAPE_BOX
	spray.emission_box_extents = Vector3(44.0, 0.1, 44.0)
	spray.direction = Vector3.UP
	spray.spread = 26.0
	spray.gravity = Vector3(0.0, -1.4, 0.0)
	spray.initial_velocity_min = 1.4
	spray.initial_velocity_max = 4.2
	spray.scale_amount_min = 0.5
	spray.scale_amount_max = 1.6
	spray.scale_amount_curve = shrink
	spray.color_ramp = fade
	spray.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	spray.position = Vector3(0.0, y + 0.1, 0.0)
	root.add_child(spray)


## Pale ice spires + half-sunk frozen boulders around the pool (parallax + scale
## reference). Each block catches the daylight so the water line reads clearly.
static func _ice_pillars(root: Node3D, y: float) -> void:
	if _low_quality():
		return
	var rng := RandomNumberGenerator.new()
	rng.seed = 9001
	var glow_col := Color(0.62, 0.86, 1.0)
	var cap_col := Color(0.86, 0.95, 1.0)
	var glow_mat := mat(glow_col, 1.0, true, 0.82)
	var cap_mat := mat(cap_col, 0.52, true, 0.96)
	for i in 16:
		var a := TAU * float(i) / 16.0 + rng.randf_range(-0.2, 0.2)
		var dist := rng.randf_range(34.0, 86.0)
		var r := rng.randf_range(1.8, 4.2)
		var h := rng.randf_range(6.0, 18.0)
		var pillar := Node3D.new()
		pillar.name = "IceSpire%d" % i
		pillar.position = Vector3(cos(a) * dist, y + h * 0.5 - 0.6, sin(a) * dist)
		pillar.rotation = Vector3(rng.randf_range(-0.05, 0.05), rng.randf() * TAU, rng.randf_range(-0.05, 0.05))
		root.add_child(pillar)
		pillar.add_child(mesh_instance(cylinder(r * 0.62, r, h, 14), surface_mat("ice", Color(0.92, 0.97, 1.0), 0.34, maxf(2.0, h * 0.25), 0.78), Vector3.ZERO, false))
		pillar.add_child(mesh_instance(cylinder(r * 0.80, r * 0.66, 0.70, 14), cap_mat, Vector3(0, h * 0.5, 0), false))
		# Independent coloured collars stop the silhouettes reading as black spikes
		# without increasing collision complexity or draw cost on low presets.
		pillar.add_child(mesh_instance(torus(r * 0.78, r * 1.02, 24, 6), cap_mat, Vector3(0, h * 0.18, 0), false))
		pillar.add_child(mesh_instance(torus(r * 0.95, r * 1.18, 24, 6), glow_mat, Vector3(0, -h * 0.5 + 0.75, 0), false))
	for i in 34:
		var a2 := rng.randf() * TAU
		var d2 := rng.randf_range(20.0, 80.0)
		var br := rng.randf_range(0.9, 2.6)
		var boulder := mesh_instance(sphere(br, 12, 7), surface_mat("ice", Color(0.88, 0.95, 1.0), 0.30, 1.6), Vector3(cos(a2) * d2, y + br * 0.15, sin(a2) * d2), false)
		boulder.scale = Vector3(rng.randf_range(0.9, 1.5), rng.randf_range(0.55, 0.9), rng.randf_range(0.9, 1.4))
		boulder.rotation.y = rng.randf() * TAU
		boulder.name = "IceBlock%d" % i
		root.add_child(boulder)


## A field of puffy clouds rendered with a single MultiMesh (one draw call).
static func build_cloud_field(parent: Node, count: int, min_radius: float, max_radius: float,
		min_y: float, max_y: float, seed_value := 1337) -> MultiMeshInstance3D:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed_value
	var mmi := MultiMeshInstance3D.new()
	mmi.name = "Clouds"
	var mm := MultiMesh.new()
	mm.transform_format = MultiMesh.TRANSFORM_3D
	mm.mesh = sphere(1.0, 12, 6)
	var puffs_per_cloud := 1 if _potato() else (2 if _low_quality() else 4)
	mm.instance_count = count * puffs_per_cloud
	var i := 0
	for c in count:
		var angle := rng.randf_range(0.0, TAU)
		var radius := rng.randf_range(min_radius, max_radius)
		var center := Vector3(cos(angle) * radius, rng.randf_range(min_y, max_y), sin(angle) * radius)
		var base_scale := rng.randf_range(2.0, 4.5)
		for p in puffs_per_cloud:
			var offset := Vector3(rng.randf_range(-1.0, 1.0) * base_scale, rng.randf_range(-0.2, 0.3) * base_scale, rng.randf_range(-0.6, 0.6) * base_scale)
			var s := base_scale * rng.randf_range(0.5, 1.0)
			var basis := Basis.IDENTITY.scaled(Vector3(s * 1.3, s * 0.7, s))
			mm.set_instance_transform(i, Transform3D(basis, center + offset))
			i += 1
	mmi.multimesh = mm
	mmi.material_override = mat(Color(1, 1, 1), 1.0, true)
	mmi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	if _potato():
		# Beyond camera reach ~110 units: cull (self-fade avoids a hard pop).
		mmi.visibility_range_end = 130.0
		mmi.visibility_range_fade_mode = GeometryInstance3D.VISIBILITY_RANGE_FADE_SELF
	parent.add_child(mmi)
	return mmi


## Huge flat "cloud sea" far below the arena: marks the fall zone visually.
static func build_cloud_sea(parent: Node, y: float, radius: float) -> MeshInstance3D:
	var disc := cylinder(radius, radius, 0.5, 40)
	var alpha := 1.0 if _potato() else 0.9
	var mi := mesh_instance(disc, mat(Color(0.95, 0.97, 1.0), 1.0, true, alpha), Vector3(0, y, 0), false)
	mi.name = "CloudSea"
	if _potato():
		mi.visibility_range_end = 120.0
		mi.visibility_range_fade_mode = GeometryInstance3D.VISIBILITY_RANGE_FADE_SELF
	parent.add_child(mi)
	return mi


## Floating island: a coloured disc with a rocky cone underneath.
static func build_island(parent: Node, pos: Vector3, radius: float, top_color: Color, side_color: Color, with_collision: bool) -> Node3D:
	var root: Node3D
	if with_collision:
		var body := StaticBody3D.new()
		body.collision_layer = 1
		body.collision_mask = 0
		var shape := CollisionShape3D.new()
		var cyl := CylinderShape3D.new()
		cyl.radius = radius
		cyl.height = 1.0
		shape.shape = cyl
		shape.position.y = -0.5
		body.add_child(shape)
		root = body
	else:
		root = Node3D.new()
	root.position = pos
	var top := mesh_instance(cylinder(radius, radius, 0.4, 32), mat(top_color, 0.7), Vector3(0, -0.2, 0))
	root.add_child(top)
	var side := mesh_instance(cylinder(radius, radius * 0.86, 0.8, 32), mat(side_color, 0.84), Vector3(0, -0.8, 0))
	root.add_child(side)
	# Layered load-bearing base replaces the old long pointed cone.
	root.add_child(mesh_instance(cylinder(radius * 0.86, radius * 0.68, 0.65, 24), mat(side_color.darkened(0.18), 0.9), Vector3(0, -1.52, 0)))
	root.add_child(mesh_instance(cylinder(radius * 0.68, radius * 0.48, 0.55, 20), mat(side_color.darkened(0.28), 0.94), Vector3(0, -2.12, 0)))
	parent.add_child(root)
	return root


## Decorative far islands around the horizon.
static func build_distant_islands(parent: Node) -> void:
	var colors := [Color(0.45, 0.9, 0.3), Color(1.0, 0.56, 0.16), Color(0.62, 0.36, 0.95), Color(0.2, 0.85, 0.95), Color(1.0, 0.42, 0.72)]
	for i in 5:
		var angle := i * TAU / 5.0 + 0.4
		var dist := 70.0 + 10.0 * (i % 2)
		var pos := Vector3(cos(angle) * dist, -6.0 - 4.0 * (i % 3), sin(angle) * dist)
		var island := build_island(parent, pos, 7.0 + 2.0 * (i % 2), colors[i % colors.size()], Color(0.55, 0.4, 0.75), false)
		var trunk := mesh_instance(cylinder(0.35, 0.48, 2.4, 8), mat(Color(0.38, 0.27, 0.18)), Vector3(0, 1.2, 0))
		island.add_child(trunk)
		var crown := mesh_instance(sphere(2.2, 12, 7), mat(Color(0.25, 0.52, 0.32), 0.9), Vector3(0, 3.0, 0))
		crown.scale = Vector3(1.25, 0.72, 1.0)
		island.add_child(crown)


## Seam-free annular platform mesh.  Ring arenas previously placed many box
## meshes around a circle; their tangential overlap produced visible wedges and
## z-fighting.  This one authored surface has exact radial boundaries while the
## independent collision slabs may retain a tiny hidden overlap for safety.
static func annulus(inner_radius: float, outer_radius: float, height: float, segments := 48) -> ArrayMesh:
	var segs := detail_segments(segments, 16)
	var key := "annulus:%s:%s:%s:%d" % [_f3(inner_radius), _f3(outer_radius), _f3(height), segs]
	if _mesh_cache.has(key):
		_res_stats["mesh_hits"] = int(_res_stats["mesh_hits"]) + 1
		return _mesh_cache[key]
	var st := SurfaceTool.new()
	st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var top_y := height * 0.5
	var bottom_y := -height * 0.5
	for i in segs:
		var a0 := TAU * float(i) / float(segs)
		var a1 := TAU * float(i + 1) / float(segs)
		var co0 := Vector3(cos(a0), 0, sin(a0))
		var co1 := Vector3(cos(a1), 0, sin(a1))
		var ot0 := co0 * outer_radius + Vector3.UP * top_y
		var ot1 := co1 * outer_radius + Vector3.UP * top_y
		var it0 := co0 * inner_radius + Vector3.UP * top_y
		var it1 := co1 * inner_radius + Vector3.UP * top_y
		# top, winding upward
		_st_tri(st, it0, ot0, ot1, Vector3.UP)
		_st_tri(st, it0, ot1, it1, Vector3.UP)
		var ob0 := co0 * outer_radius + Vector3.UP * bottom_y
		var ob1 := co1 * outer_radius + Vector3.UP * bottom_y
		var out_n := (co0 + co1).normalized()
		_st_tri(st, ob0, ot0, ot1, out_n)
		_st_tri(st, ob0, ot1, ob1, out_n)
		if inner_radius > 0.01:
			var ib0 := co0 * inner_radius + Vector3.UP * bottom_y
			var ib1 := co1 * inner_radius + Vector3.UP * bottom_y
			var in_n := -(co0 + co1).normalized()
			_st_tri(st, ib0, it1, it0, in_n)
			_st_tri(st, ib0, ib1, it1, in_n)
	st.generate_tangents()
	var mesh := st.commit()
	_cache_put(_mesh_cache, key, mesh)
	_res_stats["mesh_misses"] = int(_res_stats["mesh_misses"]) + 1
	return mesh


static func _st_tri(st: SurfaceTool, a: Vector3, b: Vector3, c: Vector3, normal: Vector3) -> void:
	st.set_normal(normal)
	st.set_uv(Vector2(0, 0))
	st.add_vertex(a)
	st.set_normal(normal)
	st.set_uv(Vector2(1, 0))
	st.add_vertex(b)
	st.set_normal(normal)
	st.set_uv(Vector2(1, 1))
	st.add_vertex(c)


## Restrained high-altitude horizon: layered atmospheric shelves and distant
## engineered terraces.  It deliberately avoids ordinary puff clouds and the
## pointed cone islands that made the old Classic maps look toy-like.
static func build_atmospheric_horizon(parent: Node, y: float, radius: float, seed_value := 1337) -> Node3D:
	var root := Node3D.new()
	root.name = "ArchitecturalHorizon"
	parent.add_child(root)
	var haze := mesh_instance(cylinder(radius, radius, 0.35, 48), mat(Color(0.56, 0.67, 0.73), 1.0, true, 0.82), Vector3(0, y, 0), false)
	haze.name = "HazeShelf"
	root.add_child(haze)
	if _potato():
		return root
	var rng := RandomNumberGenerator.new()
	rng.seed = seed_value
	var count := 4 if _low_quality() else 8
	for i in count:
		var a := TAU * float(i) / float(count) + rng.randf_range(-0.13, 0.13)
		var dist := rng.randf_range(radius * 0.38, radius * 0.53)
		var center := Vector3(cos(a) * dist, y + rng.randf_range(6.0, 12.0), sin(a) * dist)
		var terrace := Node3D.new()
		terrace.name = "Terrace%d" % i
		terrace.position = center
		root.add_child(terrace)
		var r := rng.randf_range(3.6, 6.2)
		terrace.add_child(mesh_instance(cylinder(r, r, 0.5, 20), surface_mat("stone", Color(0.5, 0.58, 0.6), 0.95, 2.0), Vector3.ZERO, false))
		terrace.add_child(mesh_instance(cylinder(r * 0.82, r * 0.9, 0.75, 20), surface_mat("concrete", Color(0.4, 0.46, 0.5), 0.95, 2.0), Vector3(0, -0.62, 0), false))
		# Broad-canopy trees use trunks and layered crowns, never pointed cones.
		if not _low_quality() and i % 2 == 0:
			for t in 2:
				var tx := (-1.0 if t == 0 else 1.0) * r * 0.34
				terrace.add_child(mesh_instance(cylinder(0.16, 0.2, 1.5, 8), surface_mat("wood", Color(0.62, 0.48, 0.38), 0.95, 0.8), Vector3(tx, 0.95, 0), false))
				var crown := mesh_instance(sphere(0.85, 10, 6), surface_mat("foliage", Color(0.7, 0.9, 0.7), 0.9, 1.5), Vector3(tx, 2.0, 0), false)
				crown.scale = Vector3(1.25, 0.78, 1.0)
				terrace.add_child(crown)
	return root

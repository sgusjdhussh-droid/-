extends Control
## Story Mode stage badge artwork drawn procedurally.
##
## Normal stages keep the approved friendly pastel look: a chunky ink outline,
## a darker lower rim that reads as a small platform pedestal, a glossy face
## with an upper highlight, a soft contact shadow and a couple of hand-drawn
## hatch ticks.
##
## Boss stages use the same control but switch to a boss encounter treatment
## driven by the `boss_visual` dictionary from scripts/story_bosses.gd:
##   * a thicker dark metallic / armor frame (round, angular, split or royal
##     multi-layer silhouette per boss),
##   * a dramatic inner face in the boss's own palette,
##   * a subtle glow ring (plus an optional lightweight pulse),
##   * a distinctive emblem (horns / spring / visor / mirror / crown),
##   * warning / energy decorative details.
## It is only the artwork: the owning Button keeps focus ring, press squash
## and hover lift, so this control stays mouse-transparent.
##
## Usage: const StoryBadge := preload("res://scripts/story_badge.gd")

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const MobileUX := preload("res://scripts/mobile_ux.gd")

var accent := Color("#ffc828")
var completed := false
var boss := false
var hovered := false
## Filled with StoryBosses.visual(boss_id) for boss stages; {} for normals.
var boss_visual: Dictionary = {}
var _last_size := Vector2.ZERO
var _drawn_hover := false
var _pulse_time := 0.0
var _last_drawn_phase := 0.0


func _ready() -> void:
	mouse_filter = Control.MOUSE_FILTER_IGNORE
	set_process(boss and not boss_visual.is_empty())


func _notification(what: int) -> void:
	if what == NOTIFICATION_RESIZED:
		queue_redraw()


## Lightweight boss-only glow pulse. Runs only on the five boss badges, skips
## entirely when reduced motion is on, and only redraws when the phase moved
## noticeably, so it never costs frames for ordinary stages.
func _process(delta: float) -> void:
	if not boss or boss_visual.is_empty() or is_queued_for_deletion():
		return
	var parent := get_parent()
	var now := false
	if parent is BaseButton:
		var parent_button := parent as BaseButton
		now = parent_button.is_hovered() or parent_button.has_focus()
	if now != _drawn_hover or size != _last_size:
		_drawn_hover = now
		_last_size = size
		hovered = now
		queue_redraw()
	_pulse_time += delta
	# Cheap dirty check: only redraw when the visible glow actually moved.
	var target := sin(_pulse_time * 2.6)
	if absf(target - _last_drawn_phase) > 0.06:
		queue_redraw()


## Light upper face of a normal badge for its chapter accent.
func _face_color() -> Color:
	if completed:
		return Color("#ffe39a")
	var base: Color = accent.lerp(Color(1, 1, 1), 0.58)
	# Pale pink base keeps the large stage number high-contrast for every
	# chapter accent while each chapter still gets a tinted family.
	return base.lerp(Color("#ffd9ec"), 0.62)


func _draw() -> void:
	var w := size.x
	var h := size.y
	if w < 4.0 or h < 4.0:
		return
	if boss and not boss_visual.is_empty():
		_draw_boss(w, h)
		return
	_draw_normal(w, h)


# ---------------------------------------------------------------------------
# Normal stage badge (approved pastel look, unchanged)

func _draw_normal(w: float, h: float) -> void:
	var c := Vector2(w * 0.5, h * 0.5)
	var r := minf(w, h) * 0.5 - 3.0
	if r <= 2.0:
		return
	var ink := Cartoon.PURPLE_DARK
	var rim_h := r * 0.14
	var rim_color: Color = (accent.darkened(0.18) if not completed else Color("#ff9f2e"))
	if hovered:
		rim_color = rim_color.lightened(0.10)
	# Soft ground shadow under the platform pedestal.
	draw_circle(Vector2(c.x, c.y + rim_h * 1.9), r * 1.01, Color(0.04, 0.01, 0.10, 0.34))
	# Lower pedestal disc: reads as a small floating platform rim.
	draw_circle(Vector2(c.x, c.y + rim_h * 0.9), r, ink)
	draw_circle(Vector2(c.x, c.y + rim_h * 0.9), r * 0.93, rim_color)
	draw_circle(Vector2(c.x, c.y + rim_h * 0.9), r * 0.86, rim_color.darkened(0.10))
	# Outline behind the top face so the ink ring stays crisp on every edge.
	draw_circle(c, r, ink)
	# Top face and its slightly lighter centre for the bevel.
	var face := _face_color()
	draw_circle(c, r * 0.93, face)
	draw_circle(Vector2(c.x, c.y - r * 0.04), r * 0.84, face.lightened(0.10))
	# Glossy highlight crescent across the upper-left of the face.
	draw_arc(c + Vector2(0, -r * 0.05), r * 0.60, deg_to_rad(198.0), deg_to_rad(287.0), 14, Color(1, 1, 1, 0.46 if not completed else 0.58), r * 0.20)
	# A small specular dot for the bouncy toy look.
	draw_circle(c + Vector2(-r * 0.46, -r * 0.48), r * 0.075, Color(1, 1, 1, 0.80))
	# Hand-drawn sketch ticks: two tiny ink strokes on the lower-left rim.
	for i in 2:
		var a := deg_to_rad(72.0 + float(i) * 16.0)
		var p0 := c + Vector2(cos(a), sin(a)) * r * 0.80
		var p1 := c + Vector2(cos(a), sin(a)) * r * 0.91
		draw_line(p0, p1, Color(ink.r, ink.g, ink.b, 0.38), 1.5)


# ---------------------------------------------------------------------------
# Boss encounter badge

func _draw_boss(w: float, h: float) -> void:
	var v := boss_visual
	var primary: Color = v.get("primary", Color("#c91f3a"))
	var secondary: Color = v.get("secondary", Color("#ff8a2b"))
	var dark: Color = v.get("dark", Color("#2d2a30"))
	var metal: Color = v.get("metal", Color("#6f7480"))
	var glow: Color = v.get("glow", Color("#ff7a1f"))
	var highlight: Color = v.get("highlight", Color("#ffd37a"))
	var ink: Color = v.get("ink", Color("#1b1216"))
	var emblem := str(v.get("emblem", "horns"))
	var frame := str(v.get("frame", "round"))
	var c := Vector2(w * 0.5, h * 0.5)
	# Leave room for the glow halo so nothing clips at the cell edge.
	var r := minf(w, h) * 0.5 - 3.5
	if r <= 4.0:
		return
	var pulse_wave := 0.0 if MobileUX.should_reduce_motion() else sin(_pulse_time * 2.6)
	_last_drawn_phase = pulse_wave
	var pulse := 0.5 + 0.5 * pulse_wave
	var hover_boost := 1.0 if hovered else 0.0

	# Drop shadow under the armor.
	draw_circle(Vector2(c.x, c.y + r * 0.17), r * 1.0, Color(0.02, 0.0, 0.05, 0.42))
	# Outer energy glow ring (soft layered translucent circles).
	var glow_strength := 0.16 + 0.08 * pulse + 0.20 * hover_boost
	for i in 3:
		draw_circle(c, r * (1.0 - float(i) * 0.03), Color(glow.r, glow.g, glow.b, glow_strength * (0.40 + float(i) * 0.22)))

	# Outer dark armor silhouette, thicker than the normal badge's ink ring.
	_draw_frame_shape(c, r * 1.0, ink)
	_draw_frame_shape(c, r * 0.94, metal.darkened(0.36))
	_draw_frame_shape(c, r * 0.88, metal)
	# Lower bevel lip so the frame reads as thick metal.
	_draw_frame_shape(Vector2(c.x, c.y + r * 0.045), r * 0.835, metal.darkened(0.46))
	_draw_frame_shape(c, r * 0.82, dark)

	# Dramatic inner face in the boss's own palette.
	var face_r := r * 0.755
	_draw_frame_shape(c, face_r, primary.darkened(0.24))
	_draw_frame_shape(Vector2(c.x, c.y - face_r * 0.03), face_r * 0.945, primary.darkened(0.06))
	_draw_frame_shape(Vector2(c.x, c.y - face_r * 0.07), face_r * 0.85, primary.lightened(0.07).lerp(secondary, 0.16))
	# Subtle upper gloss crescent for the comic-book shine.
	draw_arc(c + Vector2(0, -face_r * 0.08), face_r * 0.68, deg_to_rad(203.0), deg_to_rad(283.0), 12, Color(1, 1, 1, 0.15 + 0.10 * hover_boost), face_r * 0.15)

	# Per-boss silhouette details (rivets, energy rings, scan ticks, splits...).
	_draw_frame_details(c, r, frame, emblem, metal, glow, secondary, highlight, ink, pulse, hover_boost)
	# The emblem sits in the lower half of the face, below the number that the
	# owning button places in the upper half, so the two never overlap.
	_draw_emblem(c + Vector2(0, face_r * 0.40), face_r * 0.60, emblem, glow, highlight, secondary, ink, primary, dark, pulse, hover_boost)


## Draws the outer silhouette for each boss frame type: plain circle for round
## bosses, a faceted plate for the hunter, fused offset discs for the
## trickster, and a double-rim royal disc for the champion.
func _draw_frame_shape(c: Vector2, r: float, col: Color) -> void:
	var frame := str(boss_visual.get("frame", "round"))
	match frame:
		"angular":
			draw_colored_polygon(_regular_poly(c, r, 8, PI / 8.0), col)
		"split":
			draw_circle(c + Vector2(-r * 0.06, 0), r * 0.98, col)
			draw_circle(c + Vector2(r * 0.07, r * 0.02), r * 0.94, col)
		"royal":
			draw_colored_polygon(_regular_poly(c, r, 12, PI / 12.0), col)
		_:
			draw_circle(c, r, col)


func _regular_poly(c: Vector2, r: float, sides: int, rotation := 0.0) -> PackedVector2Array:
	var pts := PackedVector2Array()
	for i in sides:
		var a := rotation + TAU * float(i) / float(sides)
		pts.append(c + Vector2(cos(a), sin(a)) * r)
	return pts


## Decorative details that differ per boss so each frame reads distinctly.
func _draw_frame_details(c: Vector2, r: float, frame: String, emblem: String, metal: Color, glow: Color, secondary: Color, highlight: Color, ink: Color, pulse: float, hover_boost: float) -> void:
	match emblem:
		"horns":
			# Heavy armored charger: rivets around the gunmetal rim + heavy
			# impact bolts and two angular armor notches at the top.
			for i in 8:
				var a := TAU * float(i) / 8.0 + PI / 8.0
				var p := c + Vector2(cos(a), sin(a)) * r * 0.88
				draw_circle(p, r * 0.040, ink)
				draw_circle(p, r * 0.025, Color("#e3e5ea"))
			for side in [-1.0, 1.0]:
				var bp := c + Vector2(side * r * 0.56, -r * 0.68)
				draw_line(bp + Vector2(-r * 0.08, r * 0.04), bp + Vector2(r * 0.08, -r * 0.04), Color("#ffb347"), maxf(1.6, r * 0.05))
			# Angry brow notches: two dark armor slashes above the emblem.
			for side in [-1.0, 1.0]:
				var n0 := c + Vector2(side * r * 0.66, r * 0.10)
				var n1 := c + Vector2(side * r * 0.90, r * 0.26)
				draw_line(n0, n1, ink, maxf(2.0, r * 0.07))
				draw_line(n0, n1, secondary, maxf(1.0, r * 0.035))
		"spring":
			# Bouncy boss: dynamic circular energy arcs around the rim.
			var spin := _pulse_time * 1.6
			var ring_a := 0.50 + 0.25 * pulse + 0.25 * hover_boost
			draw_arc(c, r * 0.90, deg_to_rad(-30.0 + spin), deg_to_rad(120.0 + spin), 20, Color(glow.r, glow.g, glow.b, ring_a), maxf(1.8, r * 0.065))
			draw_arc(c, r * 0.90, deg_to_rad(150.0 + spin), deg_to_rad(260.0 + spin), 16, Color(glow.r, glow.g, glow.b, ring_a), maxf(1.8, r * 0.065))
			# Yellow warning studs around the rim.
			for i in 6:
				var a := TAU * float(i) / 6.0
				var p := c + Vector2(cos(a), sin(a)) * r * 0.885
				draw_circle(p, r * 0.050, ink)
				draw_circle(p, r * 0.032, highlight)
		"visor":
			# Precise hunter: clean geometric ticks and scanning-gate notches at
			# the four cardinal points.
			for i in 4:
				var a := TAU * float(i) / 4.0 + PI / 4.0
				var p0 := c + Vector2(cos(a), sin(a)) * r * 0.86
				var p1 := c + Vector2(cos(a), sin(a)) * r * 0.96
				draw_line(p0, p1, ink, maxf(2.2, r * 0.075))
				draw_line(p0, c + Vector2(cos(a), sin(a)) * r * 0.945, Color(glow.r, glow.g, glow.b, 0.9), maxf(1.2, r * 0.038))
			# Small scan pips near the lower sides.
			for side in [-1.0, 1.0]:
				var pp := c + Vector2(side * r * 0.62, r * 0.62)
				draw_circle(pp, r * 0.046, ink)
				draw_circle(pp, r * 0.030, glow)
		"mirror":
			# Trickster: split-color rim (left magenta, right cyan) with thin
			# offset "echo" arcs on each side and asymmetric glints.
			draw_arc(c, r * 0.885, deg_to_rad(118.0), deg_to_rad(242.0), 22, Color(secondary.r, secondary.g, secondary.b, 0.96), maxf(2.6, r * 0.115))
			draw_arc(c, r * 0.885, deg_to_rad(-62.0), deg_to_rad(62.0), 22, Color(glow.r, glow.g, glow.b, 0.96), maxf(2.6, r * 0.115))
			draw_arc(c + Vector2(-r * 0.10, 0), r * 0.885, deg_to_rad(130.0), deg_to_rad(230.0), 16, Color(highlight.r, highlight.g, highlight.b, 0.55), maxf(1.2, r * 0.035))
			draw_arc(c + Vector2(r * 0.10, 0), r * 0.885, deg_to_rad(-50.0), deg_to_rad(50.0), 16, Color(highlight.r, highlight.g, highlight.b, 0.55), maxf(1.2, r * 0.035))
			draw_circle(c + Vector2(-r * 0.62, -r * 0.64), r * 0.055, highlight)
			draw_circle(c + Vector2(r * 0.62, r * 0.56), r * 0.042, glow)
		_:
			# Final champion: multi-layer royal rim, gold rim illumination, small
			# shield studs at the cardinal points and a restrained radiant glow.
			draw_arc(c, r * 0.905, 0.0, TAU, 40, Color(glow.r, glow.g, glow.b, 0.55 + 0.22 * pulse + 0.15 * hover_boost), maxf(2.2, r * 0.055))
			# Second thin inner gold line for the layered royal frame.
			draw_arc(c, r * 0.80, 0.0, TAU, 40, Color(glow.r, glow.g, glow.b, 0.42), maxf(1.4, r * 0.028))
			for i in 12:
				var a := TAU * float(i) / 12.0 + PI / 12.0
				var p := c + Vector2(cos(a), sin(a)) * r * 0.885
				draw_circle(p, r * 0.034, ink)
				draw_circle(p, r * 0.021, highlight)
			# Shield studs: bigger gold tokens at N/S/E/W.
			for i in 4:
				var a := TAU * float(i) / 4.0
				var p := c + Vector2(cos(a), sin(a)) * r * 0.885
				draw_circle(p, r * 0.066, ink)
				draw_circle(p, r * 0.050, Color("#ffe066"))
				draw_circle(p + Vector2(-r * 0.014, -r * 0.014), r * 0.019, Color(1, 1, 1, 0.85))


## Emblem silhouettes. `p` is the emblem centre, `s` its half-size (square
## box p +/- s), colours come from the boss visual theme.
func _draw_emblem(p: Vector2, s: float, emblem: String, glow: Color, highlight: Color, secondary: Color, ink: Color, primary: Color, dark: Color, pulse: float, hover_boost: float) -> void:
	match emblem:
		"horns":
			# ROKKO: a pair of heavy forward-charging bull horns sweeping outward
			# and up, with a hot charge core between them.
			for side in [-1.0, 1.0]:
				var horn := PackedVector2Array([
					p + Vector2(side * s * 0.18, s * 0.30),
					p + Vector2(side * s * 0.64, -s * 0.02),
					p + Vector2(side * s * 1.02, -s * 0.62),
					p + Vector2(side * s * 0.96, -s * 0.06),
					p + Vector2(side * s * 0.60, s * 0.60),
					p + Vector2(side * s * 0.12, s * 0.66),
				])
				draw_colored_polygon(horn, ink)
				var horn_in := PackedVector2Array([
					p + Vector2(side * s * 0.26, s * 0.34),
					p + Vector2(side * s * 0.60, s * 0.10),
					p + Vector2(side * s * 0.88, -s * 0.40),
					p + Vector2(side * s * 0.84, s * 0.06),
					p + Vector2(side * s * 0.56, s * 0.48),
					p + Vector2(side * s * 0.22, s * 0.52),
				])
				draw_colored_polygon(horn_in, highlight if side < 0.0 else secondary)
			var core := PackedVector2Array([
				p + Vector2(0, s * 0.02), p + Vector2(s * 0.15, s * 0.38),
				p + Vector2(0, s * 0.74), p + Vector2(-s * 0.15, s * 0.38),
			])
			draw_colored_polygon(core, ink)
			var core_in := PackedVector2Array([
				p + Vector2(0, s * 0.12), p + Vector2(s * 0.095, s * 0.38),
				p + Vector2(0, s * 0.64), p + Vector2(-s * 0.095, s * 0.38),
			])
			draw_colored_polygon(core_in, Color(glow.r, glow.g, glow.b, 0.82 + 0.18 * pulse))
		"spring":
			# ZUMBO: a chunky coil spring over a bouncing ball with energy arcs.
			var top := p + Vector2(0, -s * 0.82)
			var bottom := p + Vector2(0, s * 0.18)
			var coil_w := s * 0.50
			var segs := 4
			var coil := PackedVector2Array()
			for i in segs * 2 + 1:
				var t := float(i) / float(segs * 2)
				var y := lerpf(top.y, bottom.y, t)
				var x := p.x + (coil_w if i % 2 == 1 else -coil_w)
				coil.append(Vector2(x, y))
			draw_polyline(coil, ink, maxf(3.4, s * 0.24))
			draw_polyline(coil, secondary, maxf(2.2, s * 0.15))
			draw_polyline(coil, Color(1, 1, 1, 0.58 + hover_boost * 0.2), maxf(1.0, s * 0.05))
			# Base plate.
			draw_line(top + Vector2(-coil_w * 1.2, 0), top + Vector2(coil_w * 1.2, 0), ink, maxf(2.8, s * 0.19))
			draw_line(top + Vector2(-coil_w * 1.05, 0), top + Vector2(coil_w * 1.05, 0), highlight, maxf(1.6, s * 0.10))
			# Bouncing ball below (yellow with ink ring and shine).
			var ball_c := p + Vector2(0, s * 0.52)
			draw_circle(ball_c, s * 0.34, ink)
			draw_circle(ball_c, s * 0.27, highlight)
			draw_circle(ball_c + Vector2(-s * 0.09, -s * 0.09), s * 0.085, Color(1, 1, 1, 0.85))
			for side in [-1.0, 1.0]:
				draw_arc(ball_c + Vector2(side * s * 0.34, s * 0.04), s * 0.36, deg_to_rad(-55.0 if side > 0.0 else 125.0), deg_to_rad(55.0 if side > 0.0 else 235.0), 10, Color(glow.r, glow.g, glow.b, 0.78 + 0.2 * pulse), maxf(1.6, s * 0.085))
		"visor":
			# VEXOR: a sharp horizontal visor band with scanning slit and pips.
			var w := s * 1.0
			var h := s * 0.38
			var band := PackedVector2Array([
				p + Vector2(-w, 0), p + Vector2(-w * 0.70, -h), p + Vector2(w, -h),
				p + Vector2(w, h * 0.2), p + Vector2(w * 0.68, h), p + Vector2(-w * 0.92, h * 0.40),
			])
			draw_colored_polygon(band, ink)
			var band_in := PackedVector2Array([
				p + Vector2(-w * 0.88, 0), p + Vector2(-w * 0.62, -h * 0.70), p + Vector2(w * 0.88, -h * 0.70),
				p + Vector2(w * 0.88, h * 0.10), p + Vector2(w * 0.60, h * 0.70), p + Vector2(-w * 0.80, h * 0.24),
			])
			draw_colored_polygon(band_in, Color(glow.r, glow.g, glow.b, 0.86 + 0.14 * pulse))
			draw_line(p + Vector2(-w * 0.70, -s * 0.04), p + Vector2(w * 0.74, -s * 0.04), Color(1, 1, 1, 0.92), maxf(1.8, s * 0.11))
			draw_circle(p + Vector2(w * 0.66, s * 0.20), s * 0.105, ink)
			draw_circle(p + Vector2(w * 0.66, s * 0.20), s * 0.065, highlight)
			draw_line(p + Vector2(-w * 0.94, s * 0.50), p + Vector2(-w * 0.70, s * 0.24), ink, maxf(1.8, s * 0.095))
			draw_line(p + Vector2(-w * 0.50, -h * 1.20), p + Vector2(w * 0.38, -h * 1.20), Color(glow.r, glow.g, glow.b, 0.55), maxf(1.1, s * 0.05))
			draw_line(p + Vector2(w * 0.24, h * 1.24), p + Vector2(w * 0.66, h * 1.24), Color(glow.r, glow.g, glow.b, 0.55), maxf(1.1, s * 0.05))
		"mirror":
			# MIRROX: a diamond mirror split down the middle: magenta on the left
			# half, cyan on the right half, with an offset echo twin behind.
			var twin := PackedVector2Array([
				p + Vector2(s * 0.24, -s * 0.84), p + Vector2(s * 0.84, s * 0.06),
				p + Vector2(s * 0.24, s * 0.82), p + Vector2(s * 0.00, s * 0.06),
			])
			draw_colored_polygon(twin, ink)
			var main := PackedVector2Array([
				p + Vector2(0, -s * 0.88), p + Vector2(s * 0.66, s * 0.04),
				p + Vector2(0, s * 0.88), p + Vector2(-s * 0.66, s * 0.04),
			])
			draw_colored_polygon(main, ink)
			var half_true := PackedVector2Array([
				p + Vector2(-s * 0.04, -s * 0.64), p + Vector2(-s * 0.48, s * 0.04), p + Vector2(-s * 0.04, s * 0.64),
			])
			draw_colored_polygon(half_true, Color(secondary.r, secondary.g, secondary.b, 0.96))
			var half_false := PackedVector2Array([
				p + Vector2(s * 0.04, -s * 0.64), p + Vector2(-s * 0.04, -s * 0.64), p + Vector2(-s * 0.04, s * 0.64), p + Vector2(s * 0.04, s * 0.64), p + Vector2(s * 0.48, s * 0.04),
			])
			draw_colored_polygon(half_false, Color(glow.r, glow.g, glow.b, 0.96))
			draw_line(p + Vector2(-s * 0.27, -s * 0.32), p + Vector2(-s * 0.14, -s * 0.04), Color(1, 1, 1, 0.78), maxf(1.3, s * 0.08))
			draw_line(p + Vector2(s * 0.10, s * 0.18), p + Vector2(s * 0.28, s * 0.42), highlight, maxf(1.3, s * 0.08))
			# A detached echo shard to the lower-right, kept inside the emblem box.
			var shard := PackedVector2Array([
				p + Vector2(s * 0.66, s * 0.44), p + Vector2(s * 0.90, s * 0.56), p + Vector2(s * 0.74, s * 0.88),
			])
			draw_colored_polygon(shard, ink)
			draw_colored_polygon(PackedVector2Array([p + Vector2(s * 0.70, s * 0.55), p + Vector2(s * 0.83, s * 0.60), p + Vector2(s * 0.74, s * 0.79)]), Color(glow.r, glow.g, glow.b, 0.9))
		_:
			# ZENTRAX: a royal crown with three tall points, gold with ivory tips
			# over a small champion shield medallion. Every point stays inside the
			# emblem's half-size box (p +/- s) so nothing can poke through the
			# badge frame at any size.
			var base_y := p.y + s * 0.34
			# Closed outline: left wall up, three peaks, right wall down, and the
			# flat underside back to the start. Closing it explicitly avoids an
			# open edge that Godot's polygon triangulator fills as a bounding box.
			var crown := PackedVector2Array([
				p + Vector2(-s * 0.82, base_y), p + Vector2(-s * 0.82, -s * 0.04),
				p + Vector2(-s * 0.52, s * 0.06), p + Vector2(-s * 0.26, -s * 0.40),
				p + Vector2(0, -s * 0.74), p + Vector2(s * 0.26, -s * 0.40),
				p + Vector2(s * 0.52, s * 0.06), p + Vector2(s * 0.82, -s * 0.04),
				p + Vector2(s * 0.82, base_y), p + Vector2(0, base_y),
			])
			draw_colored_polygon(crown, ink)
			var crown_in := PackedVector2Array([
				p + Vector2(-s * 0.68, base_y - s * 0.12), p + Vector2(-s * 0.68, s * 0.04),
				p + Vector2(-s * 0.44, s * 0.14), p + Vector2(-s * 0.22, -s * 0.26),
				p + Vector2(0, -s * 0.54), p + Vector2(s * 0.22, -s * 0.26),
				p + Vector2(s * 0.44, s * 0.14), p + Vector2(s * 0.68, s * 0.04),
				p + Vector2(s * 0.68, base_y - s * 0.12), p + Vector2(0, base_y - s * 0.12),
			])
			draw_colored_polygon(crown_in, secondary)
			draw_line(p + Vector2(-s * 0.64, base_y - s * 0.20), p + Vector2(s * 0.64, base_y - s * 0.20), Color(highlight.r, highlight.g, highlight.b, 0.92), maxf(1.5, s * 0.10))
			draw_circle(p + Vector2(0, -s * 0.42), s * 0.075, highlight)
			draw_circle(p + Vector2(-s * 0.26, -s * 0.30), s * 0.060, highlight)
			draw_circle(p + Vector2(s * 0.26, -s * 0.30), s * 0.060, highlight)
			draw_circle(p + Vector2(0, s * 0.04), s * 0.10, ink)
			draw_circle(p + Vector2(0, s * 0.04), s * 0.062, glow)
			# Small champion shield directly beneath the crown.
			var sh := PackedVector2Array([
				p + Vector2(-s * 0.24, s * 0.52), p + Vector2(0, s * 0.46), p + Vector2(s * 0.24, s * 0.52),
				p + Vector2(s * 0.20, s * 0.74), p + Vector2(0, s * 0.90), p + Vector2(-s * 0.20, s * 0.74),
			])
			draw_colored_polygon(sh, ink)
			var sh_in := PackedVector2Array([
				p + Vector2(-s * 0.17, s * 0.55), p + Vector2(0, s * 0.51), p + Vector2(s * 0.17, s * 0.55),
				p + Vector2(s * 0.14, s * 0.71), p + Vector2(0, s * 0.83), p + Vector2(-s * 0.14, s * 0.71),
			])
			draw_colored_polygon(sh_in, Color(glow.r, glow.g, glow.b, 0.94))

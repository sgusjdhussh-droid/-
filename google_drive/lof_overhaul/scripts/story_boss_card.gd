extends Control
## Boss stage card artwork for the Story Mode level-select board.
##
## Replaces the circular boss badge for the five boss stages only (global stages
## 3, 6, 9, 12, 15). The premium 3D frame and the boss portrait were authored in
## Blender (assets/ui/boss_cards/boss_card_<boss>.png + portrait_<boss>.png,
## with the editable .blend sources and GLB frames beside them); this control
## composes them and paints every DYNAMIC state in Godot:
##   * hover / focus / selected glow halo (behind the card)
##   * window backing plate and locked veil (above the portrait)
##   * stage number medallion, selected ring, completed rim (above the frame)
##   * completed check medallion (top-right) and lock marker (locked state)
## The boss identity caption (`StoryBossCardName_*`: "BOSS ROKKO" /
## "الزعيم روكو", ...) is a real Label added by main_menu.gd so localisation
## and RTL work with the rest of the UI. The lower window area carries no
## plate or background, so the boss portrait shows through behind it.
##
## It is only artwork: the owning Button (kept as `StoryStageButton_c_s`)
## handles press/focus/audio feedback, so this control is mouse-transparent.
##
## Painting is split across explicit sibling layers (halo, portrait, backplate,
## frame, badges, markers) added in back-to-front order so the stacking never
## depends on draw-order subtleties.
##
## Node contract kept from the old badge: `boss` (bool) and `boss_visual`
## (Dictionary from scripts/story_bosses.gd) are read by the Story UI tests.

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const CARD_DIR := "res://assets/ui/boss_cards/"
## Fractions written by Blender (boss_cards_meta.json): the card body is
## CARD_FRACTION of the square frame texture; the portrait window is
## WINDOW_FRACTION. The frame PNG is drawn slightly larger than the card so the
## 3D ornaments (spikes, crown, coils) poke out around the body.
const CARD_FRACTION := 0.8889
const WINDOW_FRACTION := 0.6311
## The portrait is lifted slightly inside its window so the boss sits nicely
## above the identity caption (the overflow is tucked under the opaque frame
## border). Unchanged from the approved design.
const PORTRAIT_LIFT := 0.05

var accent := Color("#ffc828")
var completed := false:
	set(v):
		completed = v
		_dirty = true
var boss := true
var hovered := false
var focused := false
var selected := false:
	set(v):
		selected = v
		_dirty = true
var locked := false:
	set(v):
		locked = v
		_dirty = true
## StoryBosses.visual(boss_id): palette + name_key + card id.
var boss_visual: Dictionary = {}
var stage_number := 1

var _frame_tex: Texture2D
var _portrait_tex: Texture2D
var _halo: Control
var _portrait_rect: TextureRect
var _backplate: Control
var _veil: Control
var _frame_rect: TextureRect
var _badges: Control
var _check_icon: Control
var _lock_icon: Control
var _lock_label: Label
var _last_size := Vector2.ZERO
var _glow_t := 0.0
var _dirty := true


func _ready() -> void:
	mouse_filter = Control.MOUSE_FILTER_IGNORE
	_build()
	resized.connect(_on_resized)
	_layout()


func _process(delta: float) -> void:
	if is_queued_for_deletion():
		return
	var parent := get_parent()
	var now_hover := false
	var now_focus := false
	if parent is BaseButton:
		now_hover = (parent as BaseButton).is_hovered()
		now_focus = (parent as BaseButton).has_focus()
	if now_hover != hovered or now_focus != focused or size != _last_size:
		hovered = now_hover
		focused = now_focus
		_last_size = size
		_dirty = true
	if _dirty:
		_dirty = false
		_layout()
		_queue_paint()
	# Only the halo animates while hovered / focused / selected.
	if (hovered or focused or selected) and not locked and _halo != null:
		_glow_t += delta
		_halo.queue_redraw()


func _notification(what: int) -> void:
	if what == NOTIFICATION_RESIZED:
		_on_resized()


func _on_resized() -> void:
	_layout()
	_queue_paint()


func _queue_paint() -> void:
	for layer in [_halo, _backplate, _veil, _badges, _check_icon, _lock_icon]:
		if layer != null and is_instance_valid(layer):
			layer.queue_redraw()


# ---------------------------------------------------------------- build

func _build() -> void:
	var card_id := str(boss_visual.get("card", ""))
	if not card_id.is_empty():
		var fp := CARD_DIR + "boss_card_%s.png" % card_id
		if ResourceLoader.exists(fp):
			_frame_tex = load(fp) as Texture2D
		var pp := CARD_DIR + "portrait_%s.png" % card_id
		if ResourceLoader.exists(pp):
			_portrait_tex = load(pp) as Texture2D

	# 1. halo / drop shadow, behind everything (spills outside the card body)
	_halo = _layer("StoryBossCardHalo", _draw_halo)

	# 2. window backing plate, behind the portrait
	_backplate = _layer("StoryBossCardBackplate", _draw_backplate)

	# 3. the real boss portrait (rendered from the final boss GLB)
	_portrait_rect = TextureRect.new()
	_portrait_rect.name = "StoryBossCardPortrait"
	_portrait_rect.texture = _portrait_tex
	_portrait_rect.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	_portrait_rect.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_COVERED
	_portrait_rect.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(_portrait_rect)

	# 4. locked veil, above the portrait and under the frame (no caption plate)
	_veil = _layer("StoryBossCardVeil", _draw_veil)

	# 5. the Blender-authored 3D frame (transparent window hole)
	_frame_rect = TextureRect.new()
	_frame_rect.name = "StoryBossCardFrame"
	_frame_rect.texture = _frame_tex
	_frame_rect.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	_frame_rect.stretch_mode = TextureRect.STRETCH_SCALE
	_frame_rect.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(_frame_rect)

	# 6. state badges above the frame: number medallion disc, selected ring, completed rim
	_badges = _layer("StoryBossCardBadges", _draw_badges)

	# 7. dynamic markers: completed check medallion, lock icon + caption
	_check_icon = _layer("StoryBossCompletedIcon", _draw_check_icon)
	_lock_icon = _layer("StoryBossLockIcon", _draw_lock_icon)
	_lock_label = Cartoon.label(GameManager.t("color_locked_short"), 11, Cartoon.WHITE, HORIZONTAL_ALIGNMENT_CENTER)
	_lock_label.name = "StoryBossLockLabel"
	_lock_label.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_lock_label.add_theme_color_override("font_outline_color", Color("#1b1216"))
	_lock_label.add_theme_constant_override("outline_size", 4)
	add_child(_lock_label)


## Creates a full-rect paint layer whose `draw` callback is `painter`.
func _layer(layer_name: String, painter: Callable) -> Control:
	var c := Control.new()
	c.name = layer_name
	c.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(c)
	c.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	c.draw.connect(painter)
	return c


# ---------------------------------------------------------------- layout

## Portrait window rectangle: centred, WINDOW/CARD of the card body.
func _window_rect() -> Rect2:
	var win := size.x * (WINDOW_FRACTION / CARD_FRACTION)
	var off := (size.x - win) * 0.5
	return Rect2(off, off, win, win)


func _layout() -> void:
	if size.x < 8.0:
		return
	var s := size.x
	var win := _window_rect()
	# frame PNG: the card body is CARD_FRACTION of the image -> draw image larger than card
	var fsize := s / CARD_FRACTION
	var foff := (s - fsize) * 0.5
	if _frame_rect != null:
		_frame_rect.position = Vector2(foff, foff)
		_frame_rect.size = Vector2(fsize, fsize)
		var hi := (hovered or focused) and not locked
		_frame_rect.modulate = Color(1.10, 1.10, 1.12, 1.0) if hi else Color(1, 1, 1, 1)
		if locked:
			_frame_rect.modulate = Color(0.48, 0.50, 0.58, 1.0)
	if _portrait_rect != null:
		_portrait_rect.position = Vector2(win.position.x, win.position.y - win.size.y * PORTRAIT_LIFT)
		_portrait_rect.size = win.size
		_portrait_rect.modulate = Color(1, 1, 1, 1) if not locked else Color(0.42, 0.44, 0.55, 1.0)
	# completed check medallion (top-right corner, above the frame)
	var chk_d := s * 0.25
	if _check_icon != null:
		_check_icon.position = Vector2(s * 0.86 - chk_d * 0.5, s * 0.135 - chk_d * 0.5)
		_check_icon.size = Vector2(chk_d, chk_d)
		_check_icon.visible = completed and not locked
		if _check_icon.visible:
			_check_icon.queue_redraw()
	# locked icon + caption centred in the portrait area ABOVE the boss identity
	# caption (which the menu draws over the lower window, so the locked caption
	# must not sit behind it)
	if _lock_icon != null:
		var lk := s * 0.22
		_lock_icon.position = Vector2((s - lk) * 0.5, s * 0.215 - lk * 0.5)
		_lock_icon.size = Vector2(lk, lk)
		_lock_icon.visible = locked
		if locked:
			_lock_icon.queue_redraw()
	if _lock_label != null:
		_lock_label.visible = locked
		_lock_label.position = Vector2(0, s * 0.325)
		_lock_label.size = Vector2(s, s * 0.18)
		_lock_label.add_theme_font_size_override("font_size", int(clampf(s * 0.078, 9.0, 13.0)))


# ---------------------------------------------------------------- painting

func _boss_col(name_key: String, fallback: Color) -> Color:
	return boss_visual.get(name_key, fallback)


## Layer 1: drop shadow, or the pulsing hover / focus / selected halo.
func _draw_halo() -> void:
	if _halo == null or size.x < 8.0:
		return
	var s := size.x
	var glow := _boss_col("glow", Color("#ff7a1f"))
	var active := (hovered or focused or selected) and not locked
	if active:
		var pulse := 0.5 + 0.5 * sin(_glow_t * 5.0)
		var strength := 0.50 + 0.25 * pulse
		for i in 3:
			var grow := 3.0 + float(i) * 3.5
			var r := Rect2(-grow, -grow, s + grow * 2.0, s + grow * 2.0)
			_rounded_rect_outline(_halo, r, 10.0 + grow, Color(glow.r, glow.g, glow.b, strength * (0.62 - float(i) * 0.18)), 3.0 - float(i) * 0.5)
	else:
		_rounded_rect(_halo, Rect2(2.0, 4.0, s - 2.0, s - 2.0), 9.0, Color(0.02, 0.0, 0.06, 0.32))


## Layer 2: window backing plate behind the portrait (boss-tinted dark panel
## with a soft top sheen; the portrait itself is drawn on top of it).
func _draw_backplate() -> void:
	if _backplate == null or size.x < 8.0:
		return
	var win := _window_rect()
	var primary := _boss_col("primary", Color("#c91f3a"))
	var dark := _boss_col("dark", Color("#2d2a30"))
	_rounded_rect(_backplate, win.grow(1.0), 7.0, dark.darkened(0.35))
	_rounded_rect(_backplate, win.grow(-1.0), 6.0, primary.darkened(0.22))
	_rounded_rect(_backplate, Rect2(win.position.x + 3.0, win.position.y + 3.0, win.size.x - 6.0, win.size.y * 0.42), 6.0, Color(1, 1, 1, 0.06))


## Layer 4: locked veil over the portrait. The open card paints nothing here so
## the whole portrait window shows through behind the identity caption.
func _draw_veil() -> void:
	if _veil == null or size.x < 8.0:
		return
	var win := _window_rect()
	if locked:
		_rounded_rect(_veil, win.grow(-1.0), 6.0, Color(0.03, 0.03, 0.08, 0.62))


## Layer 6: state badges painted over the frame.
func _draw_badges() -> void:
	if _badges == null or size.x < 8.0:
		return
	var s := size.x
	var card := Rect2(0, 0, s, s)
	var primary := _boss_col("primary", Color("#c91f3a"))
	var highlight := _boss_col("highlight", Color("#ffd37a"))
	var ink := _boss_col("ink", Color("#1b1216"))

	# selected: bold highlight ring hugging the card body
	if selected and not locked:
		_rounded_rect_outline(_badges, card.grow(1.0), 10.0, Color(highlight.r, highlight.g, highlight.b, 0.95), 3.0)
	# completed: subtle golden rim
	elif completed and not locked:
		_rounded_rect_outline(_badges, card.grow(0.5), 9.0, Color(highlight.r, highlight.g, highlight.b, 0.62), 2.0)

	# stage number medallion (top-left corner): boss-coloured disc pinned over
	# the frame corner; the number itself is the `StoryStageNumber_c_s` label.
	# Locked cards keep the medallion in a muted slate so the number still has
	# a clean backing.
	var d := s * 0.34
	var cx := s * 0.135
	var cy := s * 0.135
	var outer := Rect2(cx - d * 0.5, cy - d * 0.5 + 1.0, d, d)
	var face_col := primary.darkened(0.10)
	var rim_col := highlight.lerp(Color.WHITE, 0.25)
	if locked:
		face_col = Color(0.26, 0.27, 0.34)
		rim_col = Color(0.55, 0.57, 0.66)
	_rounded_rect(_badges, Rect2(outer.position.x, outer.position.y + 2.0, d, d), d * 0.5, Color(0.02, 0.0, 0.06, 0.45))
	_rounded_rect(_badges, outer, d * 0.5, ink)
	var inner := outer.grow(-2.0)
	_rounded_rect(_badges, inner, d * 0.5 - 2.0, rim_col)
	_rounded_rect(_badges, inner.grow(-2.5), d * 0.5 - 4.5, face_col)
	_rounded_rect(_badges, Rect2(inner.position.x + d * 0.16, inner.position.y + d * 0.10, d * 0.42, d * 0.16), d * 0.08, Color(1, 1, 1, 0.20))


## Layer 7a: gold medallion with a bold dark check mark (completed indicator).
func _draw_check_icon() -> void:
	if _check_icon == null or _check_icon.size.x < 4.0:
		return
	var d := minf(_check_icon.size.x, _check_icon.size.y)
	var ink := _boss_col("ink", Color("#1b1216"))
	var rect := Rect2(0.0, 1.0, d, d)
	_rounded_rect(_check_icon, Rect2(rect.position.x, rect.position.y + 2.0, d, d), d * 0.5, Color(0.02, 0.0, 0.06, 0.42))
	_rounded_rect(_check_icon, rect, d * 0.5, ink)
	_rounded_rect(_check_icon, rect.grow(-2.0), d * 0.5 - 2.0, Cartoon.YELLOW)
	_rounded_rect(_check_icon, rect.grow(-3.6), d * 0.5 - 3.6, Color("#ffe38f"))
	var c := Vector2(d * 0.5, 1.0 + d * 0.5)
	var r := d * 0.5 - 1.0
	var p1 := c + Vector2(-r * 0.42, 0.0)
	var p2 := c + Vector2(-r * 0.10, r * 0.32)
	var p3 := c + Vector2(r * 0.46, -r * 0.34)
	_check_icon.draw_polyline(PackedVector2Array([p1, p2, p3]), ink, maxf(2.5, r * 0.26), true)


## Layer 7b: padlock marker for the locked state.
func _draw_lock_icon() -> void:
	if _lock_icon == null or _lock_icon.size.x < 4.0:
		return
	var d := minf(_lock_icon.size.x, _lock_icon.size.y)
	var c := _lock_icon.size * 0.5
	var r := d * 0.5 - 1.0
	var ink := Color("#1b1216")
	var body := Rect2(c.x - r * 0.55, c.y - r * 0.08, r * 1.10, r * 0.86)
	_lock_icon.draw_arc(c + Vector2(0, -r * 0.12), r * 0.36, PI, TAU, 20, ink, r * 0.20, true)
	_rounded_rect(_lock_icon, body.grow(r * 0.14), r * 0.28, ink)
	_rounded_rect(_lock_icon, body, r * 0.20, Cartoon.CREAM)
	_rounded_rect(_lock_icon, Rect2(body.position.x + body.size.x * 0.30, body.position.y + body.size.y * 0.26, body.size.x * 0.40, body.size.y * 0.26), r * 0.08, ink)


# ---------------------------------------------------------------- draw helpers

func _box(fill: Color, radius: int, border: int, border_col := Color(0, 0, 0, 0)) -> StyleBoxFlat:
	var sb := StyleBoxFlat.new()
	sb.bg_color = fill
	sb.set_corner_radius_all(radius)
	sb.set_border_width_all(border)
	sb.border_color = border_col
	sb.anti_aliasing = true
	return sb


func _rounded_rect(target: CanvasItem, rect: Rect2, radius: float, col: Color) -> void:
	if rect.size.x <= 0.0 or rect.size.y <= 0.0:
		return
	target.draw_style_box(_box(col, int(round(radius)), 0), rect)


func _rounded_rect_outline(target: CanvasItem, rect: Rect2, radius: float, col: Color, width: float) -> void:
	if rect.size.x <= 0.0 or rect.size.y <= 0.0:
		return
	var sb := StyleBoxFlat.new()
	sb.bg_color = Color(0, 0, 0, 0)
	sb.set_corner_radius_all(int(round(radius)))
	sb.set_border_width_all(int(maxf(1.0, round(width))))
	sb.border_color = col
	sb.anti_aliasing = true
	target.draw_style_box(sb, rect)

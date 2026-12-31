extends Control
## On-screen controls for phones using the new cartoon assets.
## LEFT  : virtual joystick with joystick_bg.png base + joystick.png knob
## RIGHT : four independent action buttons - Jump, Punch, Grab, Dash
##
## Mobile UX improvements:
## - Hand-drawn circular artwork with comfortable 56dp targets
## - Every control owns a disjoint circular hit region: targets never overlap or transfer fingers
## - Press feedback, cooldown progress and denied feedback animate only the touched control
## - The dedicated Controls Editor moves one control at a time; gameplay presses never relocate buttons
## - Haptic feedback, left-handed layout and safe-area clamping
## - Positions are stored as viewport fractions so one layout survives phone rotation/aspect changes

const MobileUX := preload("res://scripts/mobile_ux.gd")
const Cartoon := preload("res://scripts/cartoon_ui.gd")
const UIKit := preload("res://scripts/ui_kit.gd")
const HUD_VIVID_SHADER := preload("res://assets/shaders/hud_vivid.gdshader")

signal jump_pressed
signal push_pressed
signal dash_pressed

const DEAD_ZONE := 0.12
const TOP_RESERVED := 0.14   # top strip reserved for the HUD's native buttons
# Every target includes its own accessibility-sized circle. A visible gap keeps
# both the artwork and the effective hit regions unambiguously independent.
const ACTION_GAP_DP := 12.0
const HIT_RADIUS_SCALE := 1.0
const PRESS_TRAVEL_FRACTION := 0.055
const DENIED_FLASH_SECONDS := 0.22
# Retained for save/test compatibility with 9.6.1. Repositioning now lives only
# in the dedicated editor so an attack charge cannot accidentally move a button.
const REPOSITION_HOLD_SECONDS := 0.55
const REPOSITION_START_DISTANCE := 14.0
const REPOSITION_CANCEL_DISTANCE := 24.0

var enabled := true
var input_exclusion_controls: Array[Control] = []

# Joystick
var _joy_touch := -1
var _joy_center: Vector2 = Vector2.ZERO
var _joy_pos: Vector2 = Vector2.ZERO
var _joy_vector: Vector2 = Vector2.ZERO

# Camera drag
var _cam_touch := -1
var _cam_delta: Vector2 = Vector2.ZERO

# Action buttons
var _jump_touch := -1
var _punch_touch := -1
var _grab_touch := -1
var _jump_down := false
var _punch_down := false
var _grab_down := false
var _jump_queued := false
var _punch_queued := false
var _grab_queued := false
# Punch and Grab are fully independent touch channels. Each owns its timer,
# release value, queue and visual state; pressing one can never reset, charge or
# release the other. The two compatibility fields remain drain-only aliases for
# older callers/tests and are never used to drive gameplay.
var _punch_charge_t := 0.0
var _grab_charge_t := 0.0
var _punch_charge_release := 0.0
var _grab_charge_release := 0.0
var _charge_t := 0.0
var _charge_release := 0.0

# Arm mode (punch vs grab)
var _arm_mode := 0  # 0 = punch, 1 = grab
var _role_ui := 0   # 0 normal, 1 hider (no attack), 2 seeker (instant CATCH)
var _can_switch_mode := true
var _swapped := false

# Dash
var _dash_touch := -1
var _dash_down := false
var _dash_queued := false
var _dash_cd_frac := 0.0

# Attack cooldown (shared for punch/grab)
var _attack_cd_frac := 0.0

# Visual state tracking for independent press/denied feedback.
var _jump_pressed_visual := false
var _punch_pressed_visual := false
var _grab_pressed_visual := false
var _dash_pressed_visual := false
var _denied_flash := {"jump": 0.0, "punch": 0.0, "grab": 0.0, "dash": 0.0}
var _last_action_pressed := ""

# Per-finger reposition gestures. Each entry owns exactly one control and never
# hit-tests another button after touch-down, so dragging across a neighbour cannot
# trigger or move that neighbour. Dictionary fields: control, origin, offset,
# started, cancelled, dragging.
var _reposition_gestures: Dictionary = {}
var _reposition_anim_t := 0.0

# Textures
var _joy_bg_tex: Texture2D
var _joy_knob_tex: Texture2D
var _jump_tex: Texture2D
var _punch_tex: Texture2D
var _grab_tex: Texture2D
var _dash_tex: Texture2D

# Layout rects
var _joy_bg_rect: Rect2
var _joy_knob_rect: Rect2
var _jump_rect: Rect2
var _punch_rect: Rect2
var _grab_rect: Rect2
var _dash_rect: Rect2

var _jump_center: Vector2
var _punch_center: Vector2
var _grab_center: Vector2
var _dash_center: Vector2

var _joy_home: Vector2 = Vector2.ZERO   # layout position of the joystick base
var _joy_radius := 80.0                 # visible/hit radius (3x layout)
var _joy_layout_radius := 80.0          # classic radius used for anchoring/repair clamps
var _btn_radius := 54.0
var _jump_r := 70.0
var _punch_r := 59.0
var _grab_r := 59.0
var _dash_r := 48.0

# Layout editor (V8): when true the controls can be dragged around instead of being used.
var edit_mode := false
var _edit_sel := ""
var _edit_touch := -1

# Button size multipliers (relative to _btn_radius)
# V9: medium sized buttons (V8 was 54 * 1.3 = 70 px radius for Jump, which looked far too wide).
const BTN_BASE_RADIUS := 40.0
const BTN_JUMP_MULT := 1.2
const BTN_ACTION_MULT := 1.0
const BTN_DASH_MULT := 0.9
const JOY_BASE_RADIUS := 76.0
# Holder (base) radius is 3x the layout radius (the original design); the knob
# is deliberately the heaviest element at 0.26 of the holder, because the old
# thin disc read as a speck inside the ring. Finger travel keeps its absolute
# distance (see _joy_travel_radius), so full deflection is unchanged.
const JOY_SIZE_MULT := 3.0
const JOY_KNOB_FRACTION := 0.30
const JOY_TRAVEL_LAYOUT_MULT := 1.5
const JOY_TRAVEL := 0.5          # how far the knob may travel, as a fraction of the base radius
const SCALE_MIN := 0.4
const SCALE_MAX := 2.0


func _ready() -> void:
	mouse_filter = Control.MOUSE_FILTER_IGNORE
	var vivid_material := ShaderMaterial.new()
	vivid_material.shader = HUD_VIVID_SHADER
	material = vivid_material
	add_to_group("touch_controls")
	MobileUX.init()

	# Load textures
	_joy_bg_tex = load("res://assets/ui/gameplay/joystick_bg.png")
	_joy_knob_tex = load("res://assets/ui/gameplay/joystick.png")
	_jump_tex = load("res://assets/ui/gameplay/jump.png")
	_punch_tex = load("res://assets/ui/gameplay/punch.png")
	_grab_tex = load("res://assets/ui/gameplay/grab.png")
	_dash_tex = load("res://assets/ui/gameplay/dash.png")

	resized.connect(_layout)
	SettingsManager.settings_changed.connect(func(_k: String, _v: Variant) -> void: _layout())
	call_deferred("_layout")


func _process(delta: float) -> void:
	# Charge each attack independently. Multi-touch must never make the two
	# buttons behave like connected keys.
	if _punch_down and _role_ui == 0:
		_punch_charge_t += delta
		queue_redraw()
	if _grab_down and _role_ui == 0:
		_grab_charge_t += delta
		queue_redraw()
	var feedback_active := false
	for key in _denied_flash:
		var remaining := maxf(0.0, float(_denied_flash[key]) - delta)
		_denied_flash[key] = remaining
		feedback_active = feedback_active or remaining > 0.0
	if feedback_active:
		queue_redraw()


func _layout() -> void:
	var s := size
	var safe := MobileUX.safe_insets(get_viewport())
	# Scale the touch targets with the actual viewport. The HUD may run at a
	# portrait/mobile resolution or in a smaller embedded viewport.
	var ui_scale := minf(1.0, minf(s.x / 1280.0, s.y / 720.0))
	# MobileUX returns a target DIAMETER in viewport units, while this script
	# stores radii. Treating 56dp as a radius made compact layouts overlap so
	# badly that the Punch centre could trigger Jump. Keep the joystick roomy,
	# and guarantee that even the smaller Dash button meets the 56dp target.
	var min_touch_diameter := MobileUX.min_touch_size(true, get_viewport())
	_joy_layout_radius = maxf(JOY_BASE_RADIUS * float(SettingsManager.get_setting("joystick_size")) * ui_scale, min_touch_diameter * 0.55)
	_btn_radius = maxf(BTN_BASE_RADIUS * float(SettingsManager.get_setting("button_size")) * ui_scale, min_touch_diameter / (2.0 * BTN_DASH_MULT))
	_swapped = bool(SettingsManager.get_setting("controls_swapped"))

	var left := safe.x
	var top := safe.y
	var usable_w := s.x - safe.x - safe.z
	var usable_h := s.y - safe.y - safe.w

	# Joystick position (left side by default) - FIXED BASE (non-floating)
	var joy_x := left + usable_w * 0.104
	if _swapped:
		joy_x = left + usable_w * 0.896

	_joy_center = Vector2(joy_x, top + usable_h * 0.82)
	_joy_layout_radius *= _ov_scale("joy")
	_joy_radius = _joy_layout_radius * JOY_SIZE_MULT
	# Clamp with the classic layout radius: the enlarged holder may bleed a
	# little past the corner, but the anchor fractions never shift.
	_joy_center = _clamp_control_center(_ov_center("joy", _joy_center), _joy_layout_radius)
	_joy_home = _joy_center
	var joy_diam := _joy_radius * 2.0
	_joy_bg_rect = Rect2(_joy_center - Vector2(_joy_radius, _joy_radius), Vector2(joy_diam, joy_diam))
	# V9 knob art is tightly cropped (visible disc = 92% of the picture).
	var knob_r := _joy_radius * JOY_KNOB_FRACTION
	_joy_knob_rect = Rect2(Vector2(0, 0), Vector2(knob_r * 2.0, knob_r * 2.0))

	# Four independent actions in a thumb-friendly 2x2 cluster. Positions derive
	# from the actual radii rather than percentages, so even 640x360 phones retain
	# a visible/effective gap between every pair of circular targets.
	var jump_r := _btn_radius * BTN_JUMP_MULT * _ov_scale("jump")
	var action_r := _btn_radius * BTN_ACTION_MULT
	var punch_r := action_r * _ov_scale("punch")
	var grab_r := action_r * _ov_scale("grab")
	var dash_r := _btn_radius * BTN_DASH_MULT * _ov_scale("dash")
	_jump_r = jump_r
	_punch_r = punch_r
	_grab_r = grab_r
	_dash_r = dash_r
	var right := left + usable_w
	var bottom := top + usable_h
	var action_gap := maxf(ACTION_GAP_DP * ui_scale, min_touch_diameter * 0.18)
	var edge_gap := maxf(14.0 * ui_scale, min_touch_diameter * 0.22)
	var outward_x := right - edge_gap - jump_r if not _swapped else left + edge_gap + jump_r
	var inward_sign := -1.0 if not _swapped else 1.0
	var bottom_y := bottom - edge_gap - jump_r
	var inward_x := outward_x + inward_sign * (jump_r + punch_r + action_gap)
	var upper_out_y := bottom_y - (jump_r + grab_r + action_gap)
	var upper_in_y := bottom_y - (punch_r + dash_r + action_gap)

	_jump_center = _clamp_control_center(_ov_center("jump", Vector2(outward_x, bottom_y)), jump_r)
	_punch_center = _clamp_control_center(_ov_center("punch", Vector2(inward_x, bottom_y)), punch_r)
	_grab_center = _clamp_control_center(_ov_center("grab", Vector2(outward_x, upper_out_y)), grab_r)
	_dash_center = _clamp_control_center(_ov_center("dash", Vector2(inward_x, upper_in_y)), dash_r)
	# Old/custom layouts may contain touching targets. Repair them deterministically
	# at load without coupling their stored offsets; new editor moves are clamped
	# before saving by _independent_center_for().
	_jump_center = _independent_center_for("jump", _jump_center, ["joy"], action_gap)
	_punch_center = _independent_center_for("punch", _punch_center, ["joy", "jump"], action_gap)
	_grab_center = _independent_center_for("grab", _grab_center, ["joy", "jump", "punch"], action_gap)
	_dash_center = _independent_center_for("dash", _dash_center, ["joy", "jump", "punch", "grab"], action_gap)

	_jump_rect = Rect2(_jump_center - Vector2(jump_r, jump_r), Vector2(jump_r * 2.0, jump_r * 2.0))
	_punch_rect = Rect2(_punch_center - Vector2(punch_r, punch_r), Vector2(punch_r * 2.0, punch_r * 2.0))
	_grab_rect = Rect2(_grab_center - Vector2(grab_r, grab_r), Vector2(grab_r * 2.0, grab_r * 2.0))
	_dash_rect = Rect2(_dash_center - Vector2(dash_r, dash_r), Vector2(dash_r * 2.0, dash_r * 2.0))

	queue_redraw()


# ---------------------------------------------------------------------------
# V8 layout customisation: every control (joystick, jump, punch, grab, dash) can be dragged
# anywhere and scaled 0.6x - 1.6x. Positions are stored as screen fractions, so they survive
# rotation and different phones. ctl_<name>_x / _y = -1 means "use the default spot".

const CONTROL_NAMES := ["joy", "jump", "punch", "grab", "dash"]


func _ov_center(control_name: String, default_c: Vector2) -> Vector2:
	var fx := float(SettingsManager.get_setting("ctl_%s_x" % control_name))
	var fy := float(SettingsManager.get_setting("ctl_%s_y" % control_name))
	if fx < 0.0 or fy < 0.0:
		return default_c
	return Vector2(clampf(fx, 0.03, 0.97) * size.x, clampf(fy, 0.05, 0.97) * size.y)


func _ov_scale(control_name: String) -> float:
	return clampf(float(SettingsManager.get_setting("ctl_%s_s" % control_name)), SCALE_MIN, SCALE_MAX)


## Keeps the complete target inside the current phone's safe, reachable region.
## This is applied both when loading saved fractions and on every drag frame, so
## notches, aspect-ratio changes and map changes can never strand a button.
func _clamp_control_center(pos: Vector2, radius: float) -> Vector2:
	var safe := MobileUX.safe_insets(get_viewport())
	var left := safe.x + radius
	var right := size.x - safe.z - radius
	var top := maxf(safe.y, size.y * TOP_RESERVED) + radius
	var bottom := size.y - safe.w - radius
	if right < left:
		left = size.x * 0.5
		right = left
	if bottom < top:
		top = size.y * 0.5
		bottom = top
	return Vector2(clampf(pos.x, left, right), clampf(pos.y, top, bottom))


func _fallback_separation_direction(control_name: String) -> Vector2:
	match control_name:
		"jump": return Vector2.DOWN
		"grab": return Vector2.UP
		"punch", "dash": return Vector2.RIGHT if _swapped else Vector2.LEFT
		"joy": return Vector2.LEFT if _swapped else Vector2.RIGHT
	return Vector2.RIGHT


## Returns a clamped centre whose complete circular target remains separated
## from every named target. Only `control_name` moves; neighbours never rise,
## slide or animate as a side effect of this control's edit/repair.
func _independent_center_for(control_name: String, requested: Vector2, others: Array, gap := -1.0) -> Vector2:
	var radius := _control_radius(control_name)
	var resolved_gap: float = gap
	if resolved_gap < 0.0:
		resolved_gap = maxf(8.0, MobileUX.min_touch_size(true, get_viewport()) * 0.18)
	var pos := _clamp_control_center(requested, radius)
	for _pass in 8:
		var changed := false
		for other_value in others:
			var other_name := String(other_value)
			if other_name == control_name or not CONTROL_NAMES.has(other_name):
				continue
			var other_radius := _control_radius(other_name)
			if other_radius <= 0.0:
				continue
			var other_pos := _control_center(other_name)
			var delta := pos - other_pos
			var distance := delta.length()
			var required := radius + other_radius + resolved_gap
			if distance + 0.01 >= required:
				continue
			if distance < 0.001:
				delta = _fallback_separation_direction(control_name)
			else:
				delta /= distance
			pos = _clamp_control_center(other_pos + delta * required, radius)
			changed = true
		if not changed:
			break
	return pos


func _control_center(control_name: String) -> Vector2:
	match control_name:
		"joy": return _joy_center
		"jump": return _jump_center
		"punch": return _punch_center
		"grab": return _grab_center
		"dash": return _dash_center
	return Vector2.ZERO


func _control_radius(control_name: String) -> float:
	match control_name:
		# Layout/repair uses the classic radius so the enlarged visual holder
		# never pushes the joystick away from its anchored corner position.
		"joy": return _joy_layout_radius
		"jump": return _jump_r
		"punch": return _punch_r
		"grab": return _grab_r
		"dash": return _dash_r
	return 0.0


func selected_control() -> String:
	return _edit_sel


func select_control(control_name: String) -> void:
	_edit_sel = control_name
	queue_redraw()


## Grows / shrinks the selected control by `delta` (e.g. 0.1).
func scale_selected(delta: float) -> void:
	if _edit_sel == "":
		return
	var key := "ctl_%s_s" % _edit_sel
	SettingsManager.set_setting(key, clampf(float(SettingsManager.get_setting(key)) + delta, SCALE_MIN, SCALE_MAX))
	_layout()


func reset_layout() -> void:
	for n in CONTROL_NAMES:
		SettingsManager.set_setting("ctl_%s_x" % n, -1.0, false)
		SettingsManager.set_setting("ctl_%s_y" % n, -1.0, false)
		SettingsManager.set_setting("ctl_%s_s" % n, 1.0, false)
	SettingsManager.save_settings()
	_layout()


func _edit_pick(pos: Vector2) -> String:
	var best := ""
	var best_score := INF
	for n in CONTROL_NAMES:
		var d := pos.distance_to(_control_center(n))
		var rad := _control_radius(n)
		if d <= rad * 1.25 and d / maxf(rad, 1.0) < best_score:
			best = n
			best_score = d / maxf(rad, 1.0)
	return best


func _edit_move_to(pos: Vector2) -> void:
	if _edit_sel == "" or size.x < 1.0 or size.y < 1.0:
		return
	_store_control_center(_edit_sel, pos)


func _store_control_center(control_name: String, pos: Vector2) -> void:
	if not CONTROL_NAMES.has(control_name) or size.x < 1.0 or size.y < 1.0:
		return
	var others: Array = []
	for value in CONTROL_NAMES:
		var other_name := String(value)
		if other_name != control_name:
			others.append(other_name)
	var gap := maxf(8.0, MobileUX.min_touch_size(true, get_viewport()) * 0.18)
	var safe_pos := _independent_center_for(control_name, pos, others, gap)
	# A corner can leave no legal direction at extreme custom scales. Reject that
	# single move rather than pushing a neighbour or saving overlapping regions.
	for value in others:
		var other_name := String(value)
		var required := _control_radius(control_name) + _control_radius(other_name) + gap
		if safe_pos.distance_to(_control_center(other_name)) + 0.01 < required:
			safe_pos = _control_center(control_name)
			break
	# Only this control's two keys are written: no shared group offset exists.
	SettingsManager.set_setting("ctl_%s_x" % control_name, safe_pos.x / size.x, false)
	SettingsManager.set_setting("ctl_%s_y" % control_name, safe_pos.y / size.y, false)
	_layout()


func _edit_input(event: InputEvent) -> void:
	var local_pos := Vector2.ZERO
	var pressed := false
	var released := false
	var moved := false
	if event is InputEventScreenTouch:
		local_pos = event.position
		pressed = event.pressed
		released = not event.pressed
	elif event is InputEventScreenDrag:
		local_pos = event.position
		moved = true
	elif event is InputEventMouseButton and event.button_index == MOUSE_BUTTON_LEFT:
		local_pos = event.position
		pressed = event.pressed
		released = not event.pressed
	elif event is InputEventMouseMotion and (event.button_mask & MOUSE_BUTTON_MASK_LEFT) != 0:
		local_pos = event.position
		moved = true
	else:
		return
	if pressed:
		var hit := _edit_pick(local_pos)
		if hit != "":
			_edit_sel = hit
			_edit_touch = 1
			queue_redraw()
	elif moved and _edit_touch != -1:
		_edit_move_to(local_pos)
	elif released and _edit_touch != -1:
		_edit_touch = -1
		SettingsManager.save_settings()


func _draw_edit_overlay() -> void:
	var font := ThemeDB.fallback_font
	for n in CONTROL_NAMES:
		var c := _control_center(n)
		var rad := _control_radius(n)
		var selected: bool = String(n) == _edit_sel
		draw_arc(c, rad * 1.08, 0.0, TAU, 48, Color(0.3, 0.95, 1.0, 1.0) if selected else Color(1, 1, 1, 0.75), 4.0 if selected else 2.0, true)
		var label: String = String(n).to_upper()
		draw_string(font, c + Vector2(-rad, rad * 1.08 + 20.0), label, HORIZONTAL_ALIGNMENT_CENTER, rad * 2.0, 18, Color(1, 1, 1, 0.95))


# ---------------------------------------------------------------------------
# In-game independent hold-and-drag repositioning

func _now_seconds() -> float:
	return float(Time.get_ticks_msec()) / 1000.0


func _control_touch(control_name: String) -> int:
	match control_name:
		"joy": return _joy_touch
		"jump": return _jump_touch
		"punch": return _punch_touch
		"grab": return _grab_touch
		"dash": return _dash_touch
	return -1


func _begin_reposition_candidate(idx: int, control_name: String, pos: Vector2) -> void:
	if not CONTROL_NAMES.has(control_name):
		return
	_reposition_gestures[idx] = {
		"control": control_name,
		"origin": pos,
		"offset": _control_center(control_name) - pos,
		"started": _now_seconds(),
		"cancelled": false,
		"dragging": false,
	}


## Returns true while this move belongs to a reposition drag. A fast ordinary
## joystick/action swipe cancels the candidate before the hold threshold; it is
## still captured by its original control and can never activate a neighbour.
func _update_reposition_gesture(idx: int, pos: Vector2) -> bool:
	if not _reposition_gestures.has(idx):
		return false
	var gesture: Dictionary = _reposition_gestures[idx]
	if bool(gesture.get("cancelled", false)):
		return false
	var origin: Vector2 = gesture["origin"]
	var distance := pos.distance_to(origin)
	var elapsed := _now_seconds() - float(gesture["started"])
	if not bool(gesture.get("dragging", false)):
		if elapsed < REPOSITION_HOLD_SECONDS:
			if distance > REPOSITION_CANCEL_DISTANCE:
				gesture["cancelled"] = true
				_reposition_gestures[idx] = gesture
			return false
		if distance < REPOSITION_START_DISTANCE:
			return false
		gesture["dragging"] = true
		_reposition_gestures[idx] = gesture
		_cancel_gameplay_for_reposition(String(gesture["control"]), idx)
		MobileUX.haptic_medium()
	var control_name := String(gesture["control"])
	var offset: Vector2 = gesture["offset"]
	_store_control_center(control_name, pos + offset)
	_consume()
	return true


func _cancel_gameplay_for_reposition(control_name: String, idx: int) -> void:
	# Queues that have not yet been consumed are cancelled. More importantly,
	# release cannot emit a charged Punch/Grab after the gesture becomes a drag.
	match control_name:
		"joy":
			_joy_vector = Vector2.ZERO
		"jump":
			if _jump_touch == idx:
				_jump_down = false
				_jump_queued = false
				_jump_pressed_visual = false
		"punch":
			if _punch_touch == idx:
				_punch_down = false
				_punch_queued = false
				_punch_pressed_visual = false
				_punch_charge_t = 0.0
				_punch_charge_release = 0.0
		"grab":
			if _grab_touch == idx:
				_grab_down = false
				_grab_queued = false
				_grab_pressed_visual = false
				_grab_charge_t = 0.0
				_grab_charge_release = 0.0
		"dash":
			if _dash_touch == idx:
				_dash_down = false
				_dash_queued = false
				_dash_pressed_visual = false


func _finish_reposition_gesture(idx: int) -> bool:
	if not _reposition_gestures.has(idx):
		return false
	var gesture: Dictionary = _reposition_gestures[idx]
	var dragging := bool(gesture.get("dragging", false))
	_reposition_gestures.erase(idx)
	if not dragging:
		return false
	var control_name := String(gesture["control"])
	match control_name:
		"joy":
			if _joy_touch == idx:
				_joy_touch = -1
				_joy_vector = Vector2.ZERO
		"jump":
			if _jump_touch == idx: _jump_touch = -1
		"punch":
			if _punch_touch == idx: _punch_touch = -1
		"grab":
			if _grab_touch == idx: _grab_touch = -1
		"dash":
			if _dash_touch == idx: _dash_touch = -1
	SettingsManager.save_settings()
	MobileUX.haptic_selection()
	queue_redraw()
	return true


func _is_control_dragging(control_name: String) -> bool:
	for value in _reposition_gestures.values():
		var gesture := value as Dictionary
		if String(gesture.get("control", "")) == control_name and bool(gesture.get("dragging", false)):
			return true
	return false


func _hold_progress(control_name: String) -> float:
	for value in _reposition_gestures.values():
		var gesture := value as Dictionary
		if String(gesture.get("control", "")) != control_name or bool(gesture.get("cancelled", false)):
			continue
		if bool(gesture.get("dragging", false)):
			return 1.0
		return clampf((_now_seconds() - float(gesture["started"])) / REPOSITION_HOLD_SECONDS, 0.0, 1.0)
	return 0.0


# ---------------------------------------------------------------------------
# Public API used by player_controller.gd

func get_move_vector() -> Vector2:
	if not enabled:
		return Vector2.ZERO
	return _joy_vector


func is_jump_down() -> bool:
	return _jump_down


func consume_jump() -> bool:
	var v := _jump_queued
	_jump_queued = false
	return v


func consume_push() -> bool:
	# Do not short-circuit: countdown/pause cleanup must drain BOTH queues.
	# Otherwise a simultaneous Grab can survive behind a consumed Punch and fire
	# on the first playable frame.
	var punch := consume_punch()
	var grab := consume_grab()
	return punch or grab


func consume_punch() -> bool:
	var value := _punch_queued
	_punch_queued = false
	return value


func consume_grab() -> bool:
	var value := _grab_queued
	_grab_queued = false
	return value


func consume_punch_charge() -> float:
	var value := _punch_charge_release
	_punch_charge_release = 0.0
	return value


func consume_grab_charge() -> float:
	var value := _grab_charge_release
	_grab_charge_release = 0.0
	return value


func consume_charge() -> float:
	# Backward-compatible drain for countdown/pause cleanup. Gameplay consumes
	# the matching per-button charge through the two methods above.
	var value := maxf(_punch_charge_release, _grab_charge_release)
	value = maxf(value, _charge_release)
	_punch_charge_release = 0.0
	_grab_charge_release = 0.0
	_charge_release = 0.0
	return value


func is_attack_down() -> bool:
	return _punch_down or _grab_down


func get_charge_fraction() -> float:
	if _role_ui != 0:
		return 0.0
	return maxf(clampf(_punch_charge_t / 0.85, 0.0, 1.0) if _punch_down else 0.0,
		clampf(_grab_charge_t / 0.85, 0.0, 1.0) if _grab_down else 0.0)


func set_role_ui(role: int) -> void:
	_role_ui = role
	_release_all()
	queue_redraw()


func consume_dash() -> bool:
	var v := _dash_queued
	_dash_queued = false
	return v


func consume_arm_mode() -> bool:
	return false


func consume_mode() -> bool:
	# Backward compatibility alias
	return consume_arm_mode()


func set_status(dash_frac: float, attack_frac: float, arm_mode: int, can_switch_mode := true) -> void:
	var changed := absf(dash_frac - _dash_cd_frac) > 0.01 or absf(attack_frac - _attack_cd_frac) > 0.01 or arm_mode != _arm_mode or can_switch_mode != _can_switch_mode
	_dash_cd_frac = clampf(dash_frac, 0.0, 1.0)
	_attack_cd_frac = clampf(attack_frac, 0.0, 1.0)
	_arm_mode = arm_mode
	_can_switch_mode = can_switch_mode
	if changed:
		queue_redraw()


func flash_denied(which: String) -> void:
	var target := which
	if which == "attack":
		target = _last_action_pressed if _last_action_pressed in ["punch", "grab"] else "punch"
	if not _denied_flash.has(target):
		return
	_denied_flash[target] = DENIED_FLASH_SECONDS
	MobileUX.haptic_error()
	queue_redraw()


func consume_camera_delta() -> Vector2:
	var d := _cam_delta
	_cam_delta = Vector2.ZERO
	return d


func set_enabled(value: bool) -> void:
	enabled = value
	visible = value
	if not value:
		_release_all()


func _release_all() -> void:
	_joy_touch = -1
	_cam_touch = -1
	_jump_touch = -1
	_punch_touch = -1
	_grab_touch = -1
	_dash_touch = -1
	_dash_down = false
	_dash_queued = false
	_jump_down = false
	_punch_down = false
	_grab_down = false
	_punch_charge_t = 0.0
	_grab_charge_t = 0.0
	_punch_charge_release = 0.0
	_grab_charge_release = 0.0
	_charge_t = 0.0
	_charge_release = 0.0
	_joy_vector = Vector2.ZERO
	_cam_delta = Vector2.ZERO
	_jump_queued = false
	_punch_queued = false
	_grab_queued = false
	# A pause/role change can happen while a finger is down. Clear the visual
	# latches too, or controls reappear looking permanently pressed.
	_jump_pressed_visual = false
	_punch_pressed_visual = false
	_grab_pressed_visual = false
	_dash_pressed_visual = false
	for key in _denied_flash:
		_denied_flash[key] = 0.0
	_last_action_pressed = ""
	_reposition_gestures.clear()
	queue_redraw()


# ---------------------------------------------------------------------------
# Touch handling

func _input(event: InputEvent) -> void:
	if edit_mode:
		_edit_input(event)
		return
	if not enabled or not visible:
		return
	if event is InputEventScreenTouch:
		if event.pressed:
			_touch_began(event.index, event.position)
		else:
			_touch_ended(event.index)
	elif event is InputEventScreenDrag:
		_touch_moved(event.index, event.position, event.relative)


## Returns the action whose own circular target contains the touch. Layout and
## editor clamping guarantee these circles are disjoint, so no touch coordinate
## can belong to two buttons and source order can never trigger a neighbour.
func _nearest_action_at(pos: Vector2) -> StringName:
	var best: StringName = &""
	var best_score := INF
	var jump_r := _jump_r
	var dash_r := _dash_r
	var d := pos.distance_to(_jump_center)
	if d <= jump_r * HIT_RADIUS_SCALE:
		best = &"jump"
		best_score = d / maxf(jump_r, 1.0)
	if _role_ui != 1:
		d = pos.distance_to(_punch_center)
		var score := d / maxf(_punch_r, 1.0)
		if d <= _punch_r * HIT_RADIUS_SCALE and score < best_score:
			best = &"punch"
			best_score = score
		d = pos.distance_to(_grab_center)
		score = d / maxf(_grab_r, 1.0)
		if d <= _grab_r * HIT_RADIUS_SCALE and score < best_score:
			best = &"grab"
			best_score = score
	d = pos.distance_to(_dash_center)
	var dash_score := d / maxf(dash_r, 1.0)
	if d <= dash_r * HIT_RADIUS_SCALE and dash_score < best_score:
		best = &"dash"
	return best


func _touch_began(idx: int, pos: Vector2) -> void:
	for control in input_exclusion_controls:
		if is_instance_valid(control) and control.is_visible_in_tree() and control.get_global_rect().has_point(pos):
			return
	if pos.y < size.y * TOP_RESERVED:
		return # HUD strip: let other buttons handle it

	var action := _nearest_action_at(pos)
	if action != &"":
		# One finger owns an action until release. A second finger on the same
		# control is consumed but never steals ownership and leaves it stuck.
		match action:
			&"jump":
				if _jump_touch == -1:
					_last_action_pressed = "jump"
					_jump_touch = idx
					_jump_down = true
					_jump_queued = true
					_jump_pressed_visual = true
					jump_pressed.emit()
					MobileUX.haptic_light()
			&"punch":
				if _punch_touch == -1:
					_last_action_pressed = "punch"
					_punch_touch = idx
					_punch_down = true
					_punch_queued = _role_ui == 2 # hide-and-seek catch is instant
					_punch_pressed_visual = true
					_punch_charge_t = 0.0
					_punch_charge_release = 0.0
					push_pressed.emit()
					MobileUX.haptic_light()
			&"grab":
				if _grab_touch == -1:
					_last_action_pressed = "grab"
					_grab_touch = idx
					_grab_down = true
					_grab_queued = _role_ui == 2 # hide-and-seek catch is instant
					_grab_pressed_visual = true
					_grab_charge_t = 0.0
					_grab_charge_release = 0.0
					push_pressed.emit()
					MobileUX.haptic_light()
			&"dash":
				if _dash_touch == -1:
					_last_action_pressed = "dash"
					_dash_touch = idx
					_dash_down = true
					_dash_queued = true
					_dash_pressed_visual = true
					MobileUX.haptic_medium()
		# Gameplay owns the touch until release but never turns it into a layout
		# edit. Layout changes are explicit in Settings > Edit controls.
		_consume()
		queue_redraw()
		return

	# Only a touch that starts inside the visible base owns movement. Keep
	# its existing finger capture and bounded travel until release.
	if _is_joystick_side(pos):
		if _joy_touch != -1:
			_consume()
			return
		_joy_touch = idx
		var offset: Vector2 = pos - _joy_center
		var max_r: float = _joy_travel_radius()
		if offset.length() > max_r:
			offset = offset.normalized() * max_r
		_joy_pos = _joy_center + offset
		MobileUX.haptic_selection()
		_joy_vector = _stick_vector_from_offset(offset, max_r)
		_consume()
	elif _cam_touch == -1:
		_cam_touch = idx
		_consume()
	queue_redraw()


func _touch_moved(idx: int, pos: Vector2, relative: Vector2) -> void:
	if idx == _joy_touch:
		var offset: Vector2 = pos - _joy_center
		var max_r: float = _joy_travel_radius()
		# Clamp knob position to base radius (non-floating joystick)
		if offset.length() > max_r:
			offset = offset.normalized() * max_r
		_joy_pos = _joy_center + offset
		_joy_vector = _stick_vector_from_offset(offset, max_r)
		_consume()
		queue_redraw()
	elif idx == _cam_touch:
		_cam_delta += relative
		_consume()


func _touch_ended(idx: int) -> void:
	if idx == _joy_touch:
		_joy_touch = -1
		_joy_vector = Vector2.ZERO
		_joy_pos = _joy_center
	elif idx == _cam_touch:
		_cam_touch = -1
	elif idx == _jump_touch:
		_jump_touch = -1
		_jump_down = false
		_jump_pressed_visual = false
	elif idx == _punch_touch:
		_punch_touch = -1
		if _punch_down and _role_ui == 0:
			_punch_queued = true
			_punch_charge_release = clampf(_punch_charge_t / 0.85, 0.0, 1.0)
		_punch_down = false
		_punch_pressed_visual = false
		_punch_charge_t = 0.0
	elif idx == _grab_touch:
		_grab_touch = -1
		if _grab_down and _role_ui == 0:
			_grab_queued = true
			_grab_charge_release = clampf(_grab_charge_t / 0.85, 0.0, 1.0)
		_grab_down = false
		_grab_pressed_visual = false
		_grab_charge_t = 0.0
	elif idx == _dash_touch:
		_dash_touch = -1
		_dash_down = false
		_dash_pressed_visual = false
	queue_redraw()


func _joy_travel_radius() -> float:
	# Previous absolute travel: layout radius * old 3x holder * JOY_TRAVEL.
	return _joy_layout_radius * JOY_TRAVEL_LAYOUT_MULT


func _is_joystick_side(pos: Vector2) -> bool:
	return pos.distance_squared_to(_joy_home) <= _joy_radius * _joy_radius


## Smoothstep response preserves precise slow walking near the centre while
## still reaching full speed at the rim. Direction remains exactly radial.
func _stick_vector_from_offset(offset: Vector2, max_r: float) -> Vector2:
	if max_r <= 0.001:
		return Vector2.ZERO
	var raw := offset / max_r
	var length := minf(raw.length(), 1.0)
	if length <= DEAD_ZONE:
		return Vector2.ZERO
	var strength := clampf((length - DEAD_ZONE) / (1.0 - DEAD_ZONE), 0.0, 1.0)
	strength = strength * strength * (3.0 - 2.0 * strength)
	strength *= float(SettingsManager.get_setting("joystick_sensitivity"))
	return raw.normalized() * minf(strength, 1.0)


func _consume() -> void:
	get_viewport().set_input_as_handled()


# ---------------------------------------------------------------------------
# Drawing

func _draw() -> void:
	var op_j := float(SettingsManager.get_setting("joystick_opacity"))
	var op_b := float(SettingsManager.get_setting("button_opacity"))
	_draw_reposition_feedback()

	# Draw joystick background. A dragged stick lifts slightly while its saved
	# centre follows the finger, making movement unmistakable on a busy map.
	if _joy_bg_tex != null:
		var joy_rect := _scaled_rect(_joy_bg_rect, 1.08 if _is_control_dragging("joy") else 1.0)
		draw_texture_rect(_joy_bg_tex, joy_rect, false, Color(1, 1, 1, op_j))

	# Draw joystick knob (moves with finger)
	var knob_pos := _joy_center if _joy_touch == -1 else _joy_pos
	var knob_rect := Rect2(knob_pos - _joy_knob_rect.size * 0.5, _joy_knob_rect.size)
	if _joy_knob_tex != null:
		draw_texture_rect(_joy_knob_tex, knob_rect, false, Color(1, 1, 1, op_j))

	# Jump button
	_draw_action_button("jump", _jump_rect, _jump_tex, _jump_pressed_visual, op_b)

	# The four touch actions are always visible; Punch and Grab are distinct.
	if _role_ui != 1:
		_draw_action_button("punch", _punch_rect, _punch_tex, _punch_pressed_visual, op_b,
			_attack_cd_frac if _arm_mode == 0 else 0.0)
		if _punch_down and _role_ui == 0:
			# Punch owns its charge ring; Grab cannot change it.
			var f := clampf(_punch_charge_t / 0.85, 0.0, 1.0)
			var ring_color := Color(1.0, 1.0 - 0.7 * f, 0.2, 0.95)
			var action_r := _punch_r
			draw_arc(_punch_center, action_r * 1.13, -PI * 0.5, -PI * 0.5 + TAU * f, 40, ring_color, 5.0, true)

	if _role_ui != 1:
		_draw_action_button("grab", _grab_rect, _grab_tex, _grab_pressed_visual, op_b,
			_attack_cd_frac if _arm_mode == 1 else 0.0)
		if _grab_down and _role_ui == 0:
			var f := clampf(_grab_charge_t / 0.85, 0.0, 1.0)
			var ring_color := Color(1.0, 1.0 - 0.7 * f, 0.2, 0.95)
			var action_r := _grab_r
			draw_arc(_grab_center, action_r * 1.13, -PI * 0.5, -PI * 0.5 + TAU * f, 40, ring_color, 5.0, true)

	# Dash button
	var dash_color := Color(1.0, 0.75, 0.15) if _dash_cd_frac <= 0.0 else Color(0.55, 0.5, 0.4)
	_draw_action_button("dash", _dash_rect, _dash_tex, _dash_pressed_visual, op_b, _dash_cd_frac, dash_color)
	if edit_mode:
		_draw_edit_overlay()


func _scaled_rect(rect: Rect2, factor: float) -> Rect2:
	return Rect2(rect.get_center() - rect.size * factor * 0.5, rect.size * factor)


func _draw_reposition_feedback() -> void:
	if edit_mode:
		return
	for n in CONTROL_NAMES:
		var control_name := String(n)
		var progress := _hold_progress(control_name)
		if progress <= 0.0:
			continue
		var center := _control_center(control_name)
		var radius := _control_radius(control_name)
		var dragging := _is_control_dragging(control_name)
		if dragging:
			var pulse := 1.0 + sin(_reposition_anim_t * 9.0) * 0.035
			draw_circle(center + Vector2(0.0, radius * 0.12), radius * 1.16, Color(0.0, 0.0, 0.0, 0.24))
			draw_circle(center, radius * 1.18 * pulse, Color(0.12, 0.88, 1.0, 0.16))
			for value in _reposition_gestures.values():
				var gesture: Dictionary = value
				if String(gesture.get("control", "")) == control_name and bool(gesture.get("dragging", false)):
					draw_line(gesture["origin"], center, Color(0.35, 0.95, 1.0, 0.42), 3.0, true)
					break
		var ring_color := Color(0.35, 0.95, 1.0, 0.96) if dragging else Color(1.0, 0.9, 0.25, 0.92)
		draw_arc(center, radius * (1.23 if dragging else 1.13), -PI * 0.5, -PI * 0.5 + TAU * progress, 48, ring_color, 5.0 if dragging else 3.0, true)


func _draw_action_button(control_name: String, rect: Rect2, texture: Texture2D, down: bool, opacity: float, cooldown: float = 0.0, base_color: Color = Color(1, 1, 1, 1)) -> void:
	var accent := base_color
	match control_name:
		"jump": accent = Color(0.12, 0.88, 0.92)
		"punch": accent = Color(1.0, 0.27, 0.56)
		"grab": accent = Color(1.0, 0.76, 0.18)
		"dash": accent = Color(1.0, 0.68, 0.12)
	var radius := minf(rect.size.x, rect.size.y) * 0.5
	var press_offset := Vector2(0.0, radius * PRESS_TRAVEL_FRACTION) if down else Vector2.ZERO
	var draw_rect := _scaled_rect(rect, 0.94 if down else 1.0)
	draw_rect.position += press_offset
	# Each button has its own shadow/halo. Their radii stay inside the enforced
	# visual gap, so the four controls never read as a connected piano cluster.
	var shadow_center := rect.get_center() + Vector2(0.0, radius * (0.13 if not down else 0.09))
	draw_circle(shadow_center, radius * (0.98 if not down else 0.90), Color(0.02, 0.02, 0.10, 0.26 * opacity))
	draw_circle(draw_rect.get_center(), radius * (1.01 if not down else 0.94), Color(accent.r, accent.g, accent.b, (0.13 if not down else 0.24) * opacity))

	if texture != null:
		# Preserve the hand-drawn icon's source aspect and move only this button.
		var tex_size := Vector2(texture.get_size())
		var fit := minf(draw_rect.size.x / tex_size.x, draw_rect.size.y / tex_size.y)
		var fitted_size := tex_size * fit
		var fitted_rect := Rect2(draw_rect.get_center() - fitted_size * 0.5, fitted_size)
		var shade := 0.88 if down else 1.0
		draw_texture_rect(texture, fitted_rect, false, Color(shade, shade, shade, opacity))
	else:
		draw_circle(draw_rect.get_center(), radius * 0.92, Color(accent.r, accent.g, accent.b, 0.92 * opacity))
		draw_arc(draw_rect.get_center(), radius * 0.92, 0.0, TAU, 48, Color(1, 1, 1, 0.9 * opacity), 3.0, true)

	if down:
		draw_arc(draw_rect.get_center(), radius * 1.02, 0.0, TAU, 48, Color(1, 1, 1, 0.90 * opacity), 4.0, true)

	# Cooldown is an outer progress ring, never an opaque sector over the icon.
	if cooldown > 0.01:
		var ring_r := radius * 1.08
		draw_arc(draw_rect.get_center(), ring_r, 0.0, TAU, 48, Color(0.02, 0.02, 0.08, 0.55 * opacity), 5.0, true)
		var ready_fraction := 1.0 - clampf(cooldown, 0.0, 1.0)
		if ready_fraction > 0.01:
			draw_arc(draw_rect.get_center(), ring_r, -PI * 0.5, -PI * 0.5 + TAU * ready_fraction, 40, Color(accent.r, accent.g, accent.b, 0.95 * opacity), 5.0, true)

	# Denied input flashes only the last touched control.
	var denied := float(_denied_flash.get(control_name, 0.0))
	if denied > 0.0:
		var phase := denied / DENIED_FLASH_SECONDS
		var pulse := 1.05 + sin(phase * PI * 4.0) * 0.035
		draw_arc(draw_rect.get_center(), radius * pulse, 0.0, TAU, 48, Color(1.0, 0.18, 0.14, 0.95 * opacity), 6.0, true)

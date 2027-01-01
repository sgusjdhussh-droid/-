extends RefCounted
## Mobile UX utilities — haptics, safe areas, touch targets, reduced motion,
## text scaling, orientation handling, and battery/performance awareness.
## All helpers are stateless and safe to call from any thread (main only in practice).

static var _cartoon_ui: RefCounted = null
static var _ui_kit: RefCounted = null

static func _get_cartoon_ui() -> RefCounted:
	if _cartoon_ui == null:
		_cartoon_ui = load("res://scripts/cartoon_ui.gd")
	return _cartoon_ui

static func _get_ui_kit() -> RefCounted:
	if _ui_kit == null:
		_ui_kit = load("res://scripts/ui_kit.gd")
	return _ui_kit

const OS_MIN_TOUCH_TARGET := 48.0          # dp, Material Design minimum
const OS_RECOMMENDED_TOUCH_TARGET := 56.0  # dp, comfortable for thumbs
const SAFE_AREA_CACHE_TTL := 0.5           # seconds before re-querying display server

static var _last_safe_query := -1.0
static var _cached_safe_insets := Vector4.ZERO
static var _haptics_supported := false
static var _haptics_checked := false
static var _reduced_motion := false
static var _battery_saver := false
static var _is_tablet := false


## ---------------------------------------------------------------------------
## Initialisation / feature detection

static func init() -> void:
	if _haptics_checked:
		return
	_haptics_checked = true
	# Godot 4: check for vibration/haptics support
	_haptics_supported = OS.has_feature("vibration")
	_reduced_motion = _detect_reduced_motion()
	_battery_saver = _detect_battery_saver()
	_is_tablet = _detect_tablet()
	print("[MobileUX] haptics=", _haptics_supported, " reduced_motion=", _reduced_motion, " battery_saver=", _battery_saver, " tablet=", _is_tablet)


static func _detect_reduced_motion() -> bool:
	# Check OS-level reduced motion preference
	if OS.has_feature("reduced_motion"):
		return true
	var env := OS.get_environment("GTK_REDUCE_MOTION")
	if env == "":
		env = OS.get_environment("REDUCE_MOTION")
	return env == "1" or (env != "" and env.to_lower() == "true")


static func _detect_battery_saver() -> bool:
	# Low power mode detection varies by platform
	if OS.has_feature("low_power_mode"):
		return true  # Feature exists, assume it's active
	return false


static func _detect_tablet() -> bool:
	var size := DisplayServer.window_get_size()
	if size.x <= 0 or size.y <= 0:
		return false
	var dpi := DisplayServer.screen_get_dpi()
	if dpi <= 0:
		dpi = 160.0
	var w_in := size.x / dpi
	var h_in := size.y / dpi
	var diag := sqrt(w_in * w_in + h_in * h_in)
	return diag >= 7.0 or maxf(w_in, h_in) * dpi >= 600.0


## ---------------------------------------------------------------------------
## Haptics

static func haptic_light() -> void:
	if not _haptics_supported or _battery_saver:
		return
	_vibrate(10)


static func haptic_medium() -> void:
	if not _haptics_supported or _battery_saver:
		return
	_vibrate(25)


static func haptic_heavy() -> void:
	if not _haptics_supported or _battery_saver:
		return
	_vibrate(50)


static func haptic_selection() -> void:
	if not _haptics_supported or _battery_saver:
		return
	_vibrate(5)


static func haptic_success() -> void:
	if not _haptics_supported or _battery_saver:
		return
	_vibrate(15)
	var timer := Timer.new()
	timer.one_shot = true
	timer.wait_time = 0.1
	timer.timeout.connect(func() -> void: _vibrate(15))
	_get_tree_root().add_child(timer)
	timer.start()


static func haptic_error() -> void:
	if not _haptics_supported or _battery_saver:
		return
	_vibrate(10)
	var timer1 := Timer.new()
	timer1.one_shot = true
	timer1.wait_time = 0.1
	timer1.timeout.connect(func() -> void: _vibrate(10))
	_get_tree_root().add_child(timer1)
	timer1.start()
	var timer2 := Timer.new()
	timer2.one_shot = true
	timer2.wait_time = 0.2
	timer2.timeout.connect(func() -> void: _vibrate(10))
	_get_tree_root().add_child(timer2)
	timer2.start()


static func _get_tree_root() -> Node:
	var tree := Engine.get_main_loop() as SceneTree
	if tree != null:
		return tree.root
	return null


static func _vibrate(duration_ms: int) -> void:
	if OS.has_method("vibrate_handheld"):
		OS.call("vibrate_handheld", duration_ms)


## ---------------------------------------------------------------------------
## Safe insets with caching

static func safe_insets(viewport: Viewport) -> Vector4:
	if not SettingsManager.is_mobile():
		return Vector4.ZERO
	var now := Time.get_ticks_msec() * 0.001
	if now - _last_safe_query < SAFE_AREA_CACHE_TTL:
		return _cached_safe_insets
	_last_safe_query = now
	var safe := DisplayServer.get_display_safe_area()
	var win := DisplayServer.window_get_size()
	if win.x <= 0 or win.y <= 0 or safe.size.x <= 0 or safe.size.y <= 0:
		_cached_safe_insets = Vector4.ZERO
		return _cached_safe_insets
	var vs := viewport.get_visible_rect().size
	var sx := vs.x / float(win.x)
	var sy := vs.y / float(win.y)
	_cached_safe_insets = Vector4(
		maxf(float(safe.position.x) * sx, 0.0),
		maxf(float(safe.position.y) * sy, 0.0),
		maxf(float(win.x - (safe.position.x + safe.size.x)) * sx, 0.0),
		maxf(float(win.y - (safe.position.y + safe.size.y)) * sy, 0.0)
	)
	return _cached_safe_insets


static func apply_safe_margins(container: MarginContainer, viewport: Viewport, extra := 16) -> void:
	if not is_instance_valid(container) or not is_instance_valid(viewport):
		return
	var insets := safe_insets(viewport)
	container.add_theme_constant_override("margin_left", int(ceil(insets.x)) + extra)
	container.add_theme_constant_override("margin_top", int(ceil(insets.y)) + extra)
	container.add_theme_constant_override("margin_right", int(ceil(insets.z)) + extra)
	container.add_theme_constant_override("margin_bottom", int(ceil(insets.w)) + extra)


## ---------------------------------------------------------------------------
## Touch target sizing

static func min_touch_size(recommended := false, viewport: Viewport = null) -> float:
	var base := OS_RECOMMENDED_TOUCH_TARGET if recommended else OS_MIN_TOUCH_TARGET
	if _is_tablet:
		base *= 1.15
	return base * _ui_scale_factor(viewport)


static func ensure_min_touch_size(control: Control, recommended := false, viewport: Viewport = null) -> void:
	if not is_instance_valid(control):
		return
	var min_dp := min_touch_size(recommended, viewport)
	control.custom_minimum_size = Vector2(maxf(control.custom_minimum_size.x, min_dp), maxf(control.custom_minimum_size.y, min_dp))


static func _ui_scale_factor(viewport: Viewport = null) -> float:
	if viewport == null:
		var tree := Engine.get_main_loop() as SceneTree
		if tree != null:
			viewport = tree.root.get_viewport()
	if viewport == null:
		return 1.0
	var vs := viewport.get_visible_rect().size
	var win := DisplayServer.window_get_size()
	if win.x <= 0 or win.y <= 0:
		return 1.0
	return minf(vs.x / win.x, vs.y / win.y)


## ---------------------------------------------------------------------------
## Text scaling for readability

static func readable_font_size(base_size: int, min_size := 16) -> int:
	if not SettingsManager.is_mobile():
		return base_size
	var scale := _ui_scale_factor()
	var target := int(ceil(base_size * maxf(1.0, 1.0 / scale)))
	return maxi(target, min_size)


static func apply_readable_font(control: Control, base_size: int, theme_type := "font_size") -> void:
	if not is_instance_valid(control):
		return
	control.add_theme_font_size_override(theme_type, readable_font_size(base_size))


## ---------------------------------------------------------------------------
## Reduced motion

static func should_reduce_motion() -> bool:
	var manual := false
	var tree := Engine.get_main_loop() as SceneTree
	if tree != null and tree.root != null and tree.root.has_node("SettingsManager"):
		manual = bool(tree.root.get_node("SettingsManager").get_setting("reduced_motion"))
	return manual or _reduced_motion or _battery_saver


static func high_contrast_enabled() -> bool:
	var tree := Engine.get_main_loop() as SceneTree
	if tree == null or tree.root == null or not tree.root.has_node("SettingsManager"):
		return false
	return bool(tree.root.get_node("SettingsManager").get_setting("high_contrast_ui"))


static func tween_duration(base: float) -> float:
	if should_reduce_motion():
		return base * 0.2
	return base


static func tween_trans_ease() -> Array:
	if should_reduce_motion():
		return [Tween.TRANS_LINEAR, Tween.EASE_IN_OUT]
	return [Tween.TRANS_BACK, Tween.EASE_OUT]


## ---------------------------------------------------------------------------
## Battery / performance awareness

static func is_battery_saver() -> bool:
	return _battery_saver


static func should_disable_ambient() -> bool:
	return _battery_saver or _reduced_motion


static func should_reduce_particles() -> bool:
	# Reduced motion and battery saver both call for fewer transient particles;
	# gameplay-critical hit feedback remains through sound/haptics.
	return should_reduce_motion()


## ---------------------------------------------------------------------------
## Orientation & keyboard

static func is_landscape(viewport: Viewport = null) -> bool:
	if viewport == null:
		var tree := Engine.get_main_loop() as SceneTree
		if tree != null:
			viewport = tree.root.get_viewport()
	if viewport == null:
		return false
	var vs := viewport.get_visible_rect().size
	return vs.x > vs.y


static func keyboard_height() -> float:
	if not SettingsManager.is_mobile():
		return 0.0
	# Godot 4.3+ has virtual keyboard height
	if OS.has_feature("virtual_keyboard"):
		# Approximate - actual API varies
		return 0.0
	return 0.0


static func adjust_for_keyboard(container: Control, viewport: Viewport) -> void:
	var kh := keyboard_height()
	if kh > 0.0 and is_instance_valid(container):
		container.add_theme_constant_override("margin_bottom", int(ceil(kh)) + 16)


## ---------------------------------------------------------------------------
## Touch-friendly slider

static func touch_slider(min_v: float, max_v: float, step: float, value: float, on_changed: Callable, suffix := "") -> BoxContainer:
	var row := BoxContainer.new()
	row.add_theme_constant_override("separation", 12)
	row.mouse_filter = Control.MOUSE_FILTER_PASS
	var label := Label.new()
	label.text = "%s (%s)" % [suffix, _fmt(value, step, "")] if suffix != "" else ""
	var slider := HSlider.new()
	slider.min_value = min_v
	slider.max_value = max_v
	slider.step = step
	slider.value = value
	slider.custom_minimum_size = Vector2(0, 56)
	slider.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	slider.focus_mode = Control.FOCUS_NONE
	slider.value_changed.connect(func(v: float) -> void:
		on_changed.call(v)
		label.text = "%s (%s)" % [suffix, _fmt(v, step, "")] if suffix != "" else ""
	)
	row.add_child(slider)
	row.add_child(label)
	return row


static func _fmt(v: float, step: float, suffix: String) -> String:
	if step >= 1.0:
		return "%d%s" % [int(v), suffix]
	return "%.2f%s" % [v, suffix]


## ---------------------------------------------------------------------------
## Touch-friendly toggle (larger hit area)

static func touch_toggle(text: String, pressed: bool, on_toggled: Callable) -> BoxContainer:
	var row := BoxContainer.new()
	row.add_theme_constant_override("separation", 16)
	row.mouse_filter = Control.MOUSE_FILTER_PASS
	var label := Label.new()
	label.text = text
	label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	label.mouse_filter = Control.MOUSE_FILTER_PASS
	row.add_child(label)
	var toggle := CheckButton.new()
	toggle.button_pressed = pressed
	toggle.custom_minimum_size = Vector2(72, 48)
	toggle.focus_mode = Control.FOCUS_NONE
	toggle.mouse_filter = Control.MOUSE_FILTER_PASS
	toggle.toggled.connect(func(v: bool) -> void:
		haptic_selection()
		on_toggled.call(v)
	)
	row.add_child(toggle)
	label.gui_input.connect(func(event: InputEvent) -> void:
		if event is InputEventScreenTouch and event.pressed:
			toggle.button_pressed = not toggle.button_pressed
			toggle.emit_signal("toggled", toggle.button_pressed)
	)
	return row


## ---------------------------------------------------------------------------
## Toast / snackbar with mobile-safe positioning

static func show_mobile_toast(parent: CanvasLayer, text: String, duration := 2.5, action_text := "", action_callback: Callable = Callable()) -> void:
	var toast := PanelContainer.new()
	toast.theme = _get_cartoon_ui().theme()
	toast.add_theme_stylebox_override("panel", _get_cartoon_ui().stylebox(Color(0.05, 0.02, 0.12, 0.95), 16, Color(1, 1, 1, 0.2), 2, 16, 8, Color(0, 0, 0, 0.4), Vector2(0, 4)))
	var box := HBoxContainer.new()
	box.add_theme_constant_override("separation", 12)
	box.mouse_filter = Control.MOUSE_FILTER_PASS
	var label := Label.new()
	label.text = text
	label.add_theme_font_size_override("font_size", readable_font_size(18))
	label.add_theme_color_override("font_color", Color.WHITE)
	label.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	box.add_child(label)
	if action_text != "" and action_callback != null:
		var btn := Button.new()
		btn.text = action_text
		btn.custom_minimum_size = Vector2(96, 40)
		btn.add_theme_font_size_override("font_size", readable_font_size(16))
		btn.pressed.connect(func() -> void:
			haptic_light()
			action_callback.call()
			toast.queue_free()
		)
		box.add_child(btn)
	toast.add_child(box)
	parent.add_child(toast)
	_get_ui_kit().safe_margin_container(parent.get_viewport(), 12).add_child(toast)
	var tw := toast.create_tween()
	tw.tween_property(toast, "modulate:a", 1.0, 0.2).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)
	tw.tween_interval(duration)
	tw.tween_property(toast, "modulate:a", 0.0, 0.3).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_IN)
	tw.tween_callback(toast.queue_free)


## ---------------------------------------------------------------------------
## Loading overlay with progress

static func show_loading(parent: Control, text := "", cancellable := false, on_cancel: Callable = Callable()) -> Control:
	var overlay := ColorRect.new()
	overlay.color = Color(0.02, 0.01, 0.05, 0.9)
	overlay.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	overlay.mouse_filter = Control.MOUSE_FILTER_STOP
	var box := VBoxContainer.new()
	box.alignment = BoxContainer.ALIGNMENT_CENTER
	box.add_theme_constant_override("separation", 16)
	var spinner := TextureProgressBar.new()
	spinner.custom_minimum_size = Vector2(64, 64)
	spinner.value = 50
	box.add_child(spinner)
	var label := Label.new()
	label.text = text
	label.add_theme_font_size_override("font_size", readable_font_size(20))
	label.add_theme_color_override("font_color", Color.WHITE)
	box.add_child(label)
	if cancellable and on_cancel != null:
		var btn := Button.new()
		btn.text = GameManager.t("cancel")
		btn.custom_minimum_size = Vector2(120, 48)
		btn.pressed.connect(func() -> void:
			haptic_light()
			on_cancel.call()
			overlay.queue_free()
		)
		box.add_child(btn)
	overlay.add_child(box)
	parent.add_child(overlay)
	return overlay


static func update_loading(overlay: Control, progress: float, text := "") -> void:
	if not is_instance_valid(overlay):
		return
	var box := overlay.get_child(0)
	var spinner := box.get_child(0)
	var label := box.get_child(1)
	spinner.value = progress * 100
	if text != "":
		label.text = text


## ---------------------------------------------------------------------------
## Pull-to-refresh helper (for scrollable lists)

static func make_pull_refresh(scroll: ScrollContainer, on_refresh: Callable) -> void:
	var indicator := Control.new()
	indicator.name = "PullRefreshIndicator"
	indicator.custom_minimum_size = Vector2(0, 60)
	indicator.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var label := Label.new()
	label.text = GameManager.t("pull_to_refresh")
	label.add_theme_font_size_override("font_size", readable_font_size(14))
	label.add_theme_color_override("font_color", Color(1, 1, 1, 0.6))
	label.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	label.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	label.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	indicator.add_child(label)
	var vbox := scroll.get_child(0)
	if vbox:
		vbox.add_child_below_node(vbox.get_child(0), indicator)
	var dragged := false
	var start_y := 0.0
	scroll.gui_input.connect(func(event: InputEvent) -> void:
		if event is InputEventScreenTouch:
			if event.pressed and scroll.get_v_scroll() == 0:
				dragged = true
				start_y = event.position.y
				indicator.modulate.a = 0.0
			elif not event.pressed and dragged:
				dragged = false
				if event.position.y - start_y > 80.0:
					haptic_medium()
					on_refresh.call()
		elif event is InputEventScreenDrag and dragged:
			var dy: float = event.position.y - start_y
			if dy > 0:
				indicator.modulate.a = clampf(dy / 120.0, 0.0, 1.0)
	)
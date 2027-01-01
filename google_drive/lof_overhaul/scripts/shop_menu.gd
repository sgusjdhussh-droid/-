extends Control
## Dedicated hat shop opened from the main menu.
## Uses the same cartoon theme and button artwork as the menu, with a live
## turntable preview and the same accessories the customisation screen uses.

signal closed

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const UIKit := preload("res://scripts/ui_kit.gd")
const MobileUX := preload("res://scripts/mobile_ux.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const Scenery := preload("res://scripts/scenery.gd")
const VisualsScript := preload("res://scripts/character/contender_visuals.gd")
const AccessoriesLib := preload("res://scripts/accessories.gd")
const CoinBadge := preload("res://scripts/coin_badge.gd")

var _selected := ""
var _equipped_ids: Array = []    # up to two accessories worn at once

var _header_title: Label
var _close_button: Button
var _coin_badge
var _body_scroll: ScrollContainer
var _body: BoxContainer
var _right_scroll: ScrollContainer
var _preview_frame: PanelContainer
var _preview_container: SubViewportContainer
var _preview_char: Node3D
var _preview_cam: Camera3D
var _preview_world: Node3D
var _preview_dragging := false
var _spin_resume := 0.0
var _grid: GridContainer
var _info: Label
var _action: Button


func _ready() -> void:
	layout_direction = Control.LAYOUT_DIRECTION_RTL if GameManager.is_rtl() else Control.LAYOUT_DIRECTION_LTR
	process_mode = Node.PROCESS_MODE_ALWAYS
	set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_equipped_ids = SaveManager.equipped_ids()
	_selected = str(_equipped_ids[0]) if _equipped_ids.size() > 0 else ""
	_build()
	get_viewport().size_changed.connect(_on_viewport_resized)
	_on_viewport_resized()
	SaveManager.profile_changed.connect(_refresh)


func _build() -> void:
	UIKit.dim_background(self)
	var panel := Cartoon.overlay_panel()
	Cartoon.set_panel_margins(panel, 84, 34, 76, 34)
	var box := UIKit.vbox(8)
	panel.add_child(box)

	var header := UIKit.hbox(10)
	# Stable LTR header: close arrow keeps the top-right corner in both
	# languages; the title keeps its own text direction.
	header.layout_direction = Control.LAYOUT_DIRECTION_LTR
	_header_title = Cartoon.title(GameManager.t("shop"), 40)
	_header_title.name = "ShopTitle"
	header.add_child(_header_title)
	header.add_child(UIKit.spacer())
	_coin_badge = CoinBadge.new(SaveManager.coins, 24)
	_coin_badge.name = "ShopCoins"
	header.add_child(_coin_badge)
	_close_button = Cartoon.back_button(_close, "close")
	_close_button.name = "CloseButton"
	header.add_child(_close_button)
	box.add_child(header)

	# On short screens the whole body becomes one scroll area; on wide screens
	# it fills the frame and the item list keeps its own scroll.
	_body_scroll = preload("res://scripts/touch_scroll_container.gd").new()
	_body_scroll.name = "ShopBodyScroll"
	_body_scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	_body_scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_AUTO
	_body_scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_body_scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_body_scroll.resized.connect(_fit_body_height)
	box.add_child(_body_scroll)

	_body = BoxContainer.new()
	_body.name = "ShopBody"
	_body.add_theme_constant_override("separation", 12)
	_body.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_body.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_body_scroll.add_child(_body)
	UIKit.pad_scroll(_body_scroll, 14)

	_preview_frame = Cartoon.panel(Color(1, 1, 1, 0.08), 14, 8)
	_preview_frame.name = "PreviewFrame"
	_preview_frame.custom_minimum_size = Vector2(420, 0)
	_preview_frame.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_preview_frame.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_preview_frame.size_flags_stretch_ratio = 1.0
	_body.add_child(_preview_frame)

	_preview_container = SubViewportContainer.new()
	_preview_container.name = "PreviewViewport"
	_preview_container.stretch = true
	_preview_container.custom_minimum_size = Vector2(420, 0)
	_preview_container.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_preview_container.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_preview_container.gui_input.connect(_on_preview_gui_input)
	var viewport := SubViewport.new()
	viewport.own_world_3d = true
	viewport.transparent_bg = true
	viewport.render_target_update_mode = SubViewport.UPDATE_ALWAYS
	_preview_container.add_child(viewport)
	_preview_frame.add_child(_preview_container)
	_build_preview_world(viewport)

	_right_scroll = preload("res://scripts/touch_scroll_container.gd").new()
	_right_scroll.name = "ShopScroll"
	_right_scroll.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	_right_scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_AUTO
	_right_scroll.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_right_scroll.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_right_scroll.size_flags_stretch_ratio = 1.2
	_right_scroll.custom_minimum_size = Vector2(0, 260)
	_body.add_child(_right_scroll)

	var right := UIKit.vbox(8)
	right.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	right.size_flags_vertical = Control.SIZE_EXPAND_FILL
	_right_scroll.add_child(right)
	UIKit.pad_scroll(_right_scroll, 14)

	right.add_child(Cartoon.icon_label(GameManager.t("accessories"), "crown", 24, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT))
	_grid = GridContainer.new()
	_grid.name = "ShopGrid"
	_grid.columns = 2
	_grid.add_theme_constant_override("h_separation", 8)
	_grid.add_theme_constant_override("v_separation", 8)
	right.add_child(_grid)

	_info = Cartoon.wrapped_label("", 17, Cartoon.WHITE)
	_info.name = "ShopInfo"
	right.add_child(_info)
	_action = Cartoon.button("", _on_action, Cartoon.STYLE_PRIMARY, Vector2(0, 58))
	_action.name = "ShopAction"
	_action.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	# The purchase/preview action is the shop's primary verb: keep it in the
	# fixed footer below the scrolling grid instead of hiding it below the fold.
	box.add_child(_action)

	add_child(UIKit.fullscreen_panel(panel))
	UIKit.add_fade_in(panel)
	_refresh()


func _build_preview_world(viewport: SubViewport) -> void:
	var world := Node3D.new()
	world.name = "ShopPreviewWorld"
	viewport.add_child(world)
	_preview_world = world

	var cam := Camera3D.new()
	cam.name = "PreviewCamera"
	cam.fov = 38.0
	cam.near = 0.05
	cam.far = 60.0
	cam.position = Vector3(0, 1.45, 5.0)
	cam.look_at_from_position(cam.position, Vector3(0, 1.05, 0), Vector3.UP)
	cam.current = true
	world.add_child(cam)
	_preview_cam = cam

	var key := DirectionalLight3D.new()
	key.rotation_degrees = Vector3(-38, 32, 0)
	key.light_energy = 0.86
	key.light_color = Color(1.0, 0.97, 0.9)
	world.add_child(key)
	var fill := DirectionalLight3D.new()
	fill.rotation_degrees = Vector3(-12, -125, 0)
	fill.light_energy = 0.30
	fill.light_color = Color(0.72, 0.84, 1.0)
	world.add_child(fill)
	var rim := DirectionalLight3D.new()
	rim.rotation_degrees = Vector3(-62, 190, 0)
	rim.light_energy = 0.30
	rim.light_color = Color(1.0, 0.95, 0.75)
	world.add_child(rim)

	var env_node := WorldEnvironment.new()
	var env := Environment.new()
	env.background_mode = Environment.BG_COLOR
	env.background_color = Color(0.10, 0.12, 0.30, 0.0)
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.ambient_light_color = Color(0.72, 0.82, 1.0)
	env.ambient_light_energy = 0.60
	env.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env.tonemap_exposure = Scenery.COMFORT_EXPOSURE
	env.adjustment_enabled = true
	env.adjustment_brightness = Scenery.COMFORT_BRIGHTNESS
	env.adjustment_contrast = Scenery.COMFORT_CONTRAST
	env.adjustment_saturation = Scenery.COMFORT_SATURATION
	env_node.environment = env
	world.add_child(env_node)

	var disc := Scenery.mesh_instance(Scenery.cylinder(1.15, 1.25, 0.22, 40),
		Scenery.mat(Color(1.0, 0.66, 0.22), 0.62), Vector3(0, -0.11, 0))
	world.add_child(disc)
	var disc_edge := Scenery.mesh_instance(Scenery.cylinder(1.28, 1.32, 0.10, 40),
		Scenery.mat(Color(0.42, 0.20, 0.66), 0.7), Vector3(0, -0.26, 0))
	world.add_child(disc_edge)

	_preview_char = Node3D.new()
	_preview_char.name = "ShopPreviewCharacter"
	_preview_char.set_script(VisualsScript)
	_preview_char.demo_mode = true
	_preview_char.demo_spin = true
	world.add_child(_preview_char)
	_preview_char.rotation.y = PI
	_preview_char.build(GameConstants.get_color(SaveManager.color_index), GameConstants.get_detail_color(SaveManager.detail_color_index))
	_preview_char.set_hat(_selected)
	_frame_preview_camera()


func _refresh() -> void:
	if _coin_badge == null or not is_instance_valid(_coin_badge):
		return
	_equipped_ids = SaveManager.equipped_ids()
	_coin_badge.set_value(SaveManager.coins)
	_refresh_grid()


func _refresh_grid() -> void:
	if _grid == null:
		return
	for child in _grid.get_children():
		_grid.remove_child(child)
		child.queue_free()

	var none_owned := _equipped_ids.is_empty()
	var none_tile := Cartoon.accessory_tile(
		"hat_none",
		GameManager.t("acc_none"),
		"",
		"",
		_selected == "",
		none_owned,
		func() -> void: _select("")
	)
	none_tile.name = "Item_none"
	_grid.add_child(none_tile)

	var coins := SaveManager.coins
	for item in AccessoriesLib.ITEMS:
		var id := str(item["id"])
		var owned := SaveManager.owned_hats.has(id)
		var equipped := _equipped_ids.has(id)
		var price := int(item["price"])
		var affordable := coins >= price
		var badge_icon := "crown" if equipped else ("check" if owned else ("coin" if affordable else "lock"))
		var badge_text := "" if owned else str(price)
		var button := Cartoon.accessory_tile(
			"hat_" + id,
			GameManager.t(str(item["key"])),
			badge_icon,
			badge_text,
			_selected == id,
			owned,
			func() -> void: _select(id)
		)
		button.name = "Item_" + id
		if not owned and not affordable and _selected != id:
			button.modulate = Color(1, 0.92, 0.92)
		_grid.add_child(button)

	_refresh_selection()


func _refresh_selection() -> void:
	if _action == null or _info == null:
		return
	if _selected == "":
		# Fresh profiles own nothing, so a lone "None" label under the grid reads
		# like a missing control. Prompt for the first tap instead.
		_info.text = GameManager.t("acc_none") if not _equipped_ids.is_empty() else GameManager.t("shop_hint")
		_action.visible = not _equipped_ids.is_empty()
		_action.disabled = false
		_action.text = GameManager.t("acc_unequip")
		Cartoon.set_icon(_action, "close")
		return

	var item_name: String = GameManager.t(AccessoriesLib.key_of(_selected))
	var owned := SaveManager.owned_hats.has(_selected)
	var worn := _equipped_ids.has(_selected)
	_action.visible = true
	if worn:
		_info.text = "%s  (%s)" % [item_name, GameManager.t("acc_equipped")]
		_action.disabled = true
		_action.text = GameManager.t("acc_equipped")
		Cartoon.set_icon(_action, "crown")
	elif owned:
		_info.text = "%s  (%s)" % [item_name, GameManager.t("acc_owned")]
		_action.disabled = false
		_action.text = GameManager.t("acc_equip")
		Cartoon.set_icon(_action, "check")
	else:
		var price := AccessoriesLib.price_of(_selected)
		var affordable := SaveManager.coins >= price
		_info.text = "%s — %d %s" % [item_name, price, GameManager.t("coins")]
		if not affordable:
			_info.text += "  ·  " + GameManager.t("need_coins")
		_action.disabled = not affordable
		_action.text = (GameManager.t("acc_buy") % price) if affordable else GameManager.t("need_coins")
		Cartoon.set_icon(_action, "coin" if affordable else "lock")


func _select(id: String) -> void:
	if not AccessoriesLib.is_valid(id):
		return
	_selected = id
	if _preview_char != null and is_instance_valid(_preview_char):
		# Wearing it already shows the full equipped set; otherwise try it on alone.
		_preview_char.set_hat(SaveManager.equipped_hat if _equipped_ids.has(id) else id)
		_frame_preview_camera()
	_refresh_grid()


func _on_action() -> void:
	if _selected == "":
		SaveManager.equip_hat("")
	elif SaveManager.owned_hats.has(_selected):
		if SaveManager.toggle_hat(_selected) == "full":
			GameManager.toast(GameManager.t("acc_slot_full"))
	else:
		var err := SaveManager.buy_hat(_selected)
		if err == "need_coins":
			GameManager.toast(GameManager.t("need_coins"))
			return
		if err == "":
			if SaveManager.toggle_hat(_selected) == "full":
				GameManager.toast(GameManager.t("acc_slot_full"))
			else:
				GameManager.toast(GameManager.t("acc_bought"))
	_equipped_ids = SaveManager.equipped_ids()
	NetworkManager.update_local_info()
	_refresh()


func _close() -> void:
	closed.emit()


func _on_viewport_resized() -> void:
	if _body == null or _grid == null:
		return
	var view := get_viewport().get_visible_rect().size
	var compact := view.x < 900.0
	_header_title.add_theme_font_size_override("font_size", 30 if compact else 40)
	_close_button.custom_minimum_size = Vector2(56, 56)
	_body.vertical = compact
	_preview_frame.custom_minimum_size = Vector2(0, 260) if compact else Vector2(420, 0)
	_preview_container.custom_minimum_size = Vector2(0, 260) if compact else Vector2(420, 0)
	_grid.columns = 3 if view.x < 500.0 else 4
	_fit_body_height()
	_frame_preview_camera()


# Wide layout: the body fills the frame and the item list scrolls internally.
# Stacked layout: a single outer scroll owns the page, so the item list must
# not nest another scroll that clips the action button.
func _fit_body_height() -> void:
	if _body == null or not is_instance_valid(_body):
		return
	var compact := _body.vertical
	var frame_height := _body_scroll.size.y if _body_scroll != null else 0.0
	_body.custom_minimum_size.y = 0.0 if compact else maxf(frame_height, 0.0)
	if _right_scroll != null:
		if compact:
			_right_scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
			_right_scroll.custom_minimum_size.y = 0.0
		else:
			_right_scroll.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_AUTO
			_right_scroll.custom_minimum_size.y = 260.0


func _frame_preview_camera() -> void:
	if _preview_cam == null or _preview_char == null or _preview_world == null:
		return
	await get_tree().process_frame
	if not is_instance_valid(_preview_char) or not is_instance_valid(_preview_cam):
		return
	var aabb := _character_aabb()
	if aabb.size.y <= 0.5:
		_preview_cam.position = Vector3(0.0, 1.55, 5.4)
		_preview_cam.look_at_from_position(_preview_cam.position, Vector3(0.0, 1.05, 0.0), Vector3.UP)
		return

	var top := aabb.position.y + aabb.size.y
	var bottom := aabb.position.y
	var centre_y := (top + bottom) * 0.5
	var height := top - bottom
	var half_fov := deg_to_rad(_preview_cam.fov) * 0.5
	var want_h := height * 0.5 / maxf(0.05, tan(half_fov))
	var aspect := 1.0
	if _preview_container != null and _preview_container.size.y > 1.0:
		aspect = maxf(0.4, _preview_container.size.x / _preview_container.size.y)
	var want_w := (aabb.size.x * 0.5) / maxf(0.05, tan(half_fov) * aspect)
	var dist := maxf(maxf(want_h, want_w) * 1.08, 3.2)
	_preview_cam.position = Vector3(0.0, centre_y + height * 0.18, dist)
	_preview_cam.look_at_from_position(
		_preview_cam.position,
		Vector3(0.0, centre_y - height * 0.06, 0.0),
		Vector3.UP
	)


func _character_aabb() -> AABB:
	var result := AABB()
	var first := true
	for child in _preview_char.find_children("*", "MeshInstance3D", true, false):
		var mi := child as MeshInstance3D
		if mi == null or mi.mesh == null or not mi.is_visible_in_tree():
			continue
		var box := mi.global_transform * mi.get_aabb()
		if first:
			result = box
			first = false
		else:
			result = result.merge(box)
	return result


func _on_preview_gui_input(event: InputEvent) -> void:
	if _preview_char == null:
		return
	var mb := event as InputEventMouseButton
	if mb != null and mb.button_index == MOUSE_BUTTON_LEFT:
		_preview_dragging = mb.pressed
		if mb.pressed:
			_preview_char.demo_spin = false
		else:
			_spin_resume = 1.5
	var st := event as InputEventScreenTouch
	if st != null:
		_preview_dragging = st.pressed
		if st.pressed:
			_preview_char.demo_spin = false
		else:
			_spin_resume = 1.5
	var sg := event as InputEventScreenDrag
	if sg != null:
		_preview_char.rotation.y -= sg.relative.x * 0.012
		return
	var md := event as InputEventMouseMotion
	if md != null and _preview_dragging:
		_preview_char.rotation.y -= md.relative.x * 0.012


func _process(delta: float) -> void:
	if _preview_char == null or _preview_dragging:
		return
	if _spin_resume > 0.0:
		_spin_resume -= delta
		if _spin_resume <= 0.0:
			_preview_char.demo_spin = true
			_spin_resume = 0.0

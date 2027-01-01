extends Node3D

const COUNTER_FONT := preload("res://assets/fonts/game_font.tres")
## Quick tutorial — "learn the basics" playground.
##
## Flow (each step advances only on the real action, never on a timer):
##   1. MOVE    walk at least 2 m
##   2. JUMP    press jump
##   3. CLIMB   walk up the stairs / hop onto the crate (auto step-up + auto-jump)
##   4. PUNCH   press push / punch
##   5. DASH    press dash
##   6. BOT     a training bot appears, a cage + goal open, push the bot in
##
## The instructions are pinned to the TOP of the screen on their own band, so
## they never cover the character or the on-screen controls, and they are large
## enough to read on a phone.

const PlayerScene := preload("res://scenes/player_character.tscn")
const Scenery := preload("res://scripts/scenery.gd")
const TimeOfDayController := preload("res://scripts/time_of_day_controller.gd")
const Cartoon := preload("res://scripts/cartoon_ui.gd")
const GameConstants := preload("res://scripts/game_constants.gd")

const STEP_KEYS := ["tutorial_move", "tutorial_jump", "tutorial_climb", "tutorial_attack", "tutorial_dash", "tutorial_bot"]
## Theme-coloured SVG icons are far more legible than the old cropped PNG
## art (the joystick PNG was only the knob, so it read as a blank dot).
const STEP_ICONS := [
	"res://assets/icons/joystick.svg",
	"res://assets/icons/jump.svg",
	"res://assets/icons/jump.svg",
	"res://assets/icons/punch.svg",
	"res://assets/icons/dash.svg",
	"res://assets/icons/target.svg",
]

var player: Node = null
var bot: Node = null
var step := 0
var _start_position := Vector3.ZERO
var _bot_spawned := false
var _arena_ready := false
var tutorial_completed := false
var _goal_position := Vector3(0.0, 0.0, -0.4)
var _time_of_day: Node3D = null

@onready var touch_controls: Control = $TutorialUI/Mobile_Controls
@onready var _exit_button: Button = $TutorialUI/Margin/Row/ExitTutorial

var _banner: PanelContainer
var _banner_icon: TextureRect
var _banner_text: Label
var _step_dots: HBoxContainer
var _progress_text: Label
var _lesson_menu: OptionButton
var _restart_button: Button
var _practice_option := -1
var _parkour_active := false
var _parkour_finished := false
var _parkour_goal := 9
var _parkour_stage_only := false
var _parkour_checkpoint := 0
var _parkour_hazards: Array[Area3D] = []
var _parkour_clock := 0.0
var _parkour_attempt_time := 0.0
var _parkour_falls := 0
var _parkour_best_times: Dictionary = {}
var _parkour_new_record := false
var _parkour_hit_cooldown := 0.0
var _parkour_platforms: Array[Vector3] = []
const TRAINING_START := Vector3(0, 0.8, 0)
const PARKOUR_OPTION := 6
const TILES_OPTION := 7
const POWER_OPTION := 8
const PARKOUR_STAGE_OPTION := 13
const Powerups := preload("res://scripts/powerups.gd")
const POWER_START := Vector3(-8, 0.8, 11)
const POWER_PICKUP := Vector3(-8, 0.8, 7)
const POWER_GOAL := Vector3(-8, 0.05, 0)
var _power_kind := -1
var _power_stage := 0
var _power_props: Node3D
var _power_target: Node3D
const PRACTICE_TILE := preload("res://scenes/obstacles/falling_floor_tile.tscn")
const TILE_START := Vector3(-7, 0.8, 7)
var _practice_tile: StaticBody3D
var _tile_lesson := false
var _tile_complete := false


func _ready() -> void:
	var ui_theme := Cartoon.theme()
	touch_controls.theme = ui_theme
	$TutorialUI/Margin.theme = ui_theme

	_build_world()
	_build_banner()

	touch_controls.input_exclusion_controls.append(_exit_button)
	_exit_button.pressed.connect(_exit_tutorial)
	_exit_button.text = GameManager.t("tutorial_exit")
	Cartoon.set_icon(_exit_button, "exit")

	player = PlayerScene.instantiate()
	player.setup(1, SaveManager.player_name, SaveManager.color_index, false, SaveManager.detail_color_index)
	player.position = Vector3(0, 0.8, 0)
	add_child(player)
	player.face_direction(Vector3(0, 0, -1))
	player.jump_performed.connect(_on_jump)
	player.attack_performed.connect(_on_attack)
	player.practice_punch_targeted.connect(_on_practice_punch)
	_start_position = player.global_position
	_show_step()
	if GameManager.tutorial_open_parkour:
		GameManager.tutorial_open_parkour = false
		_lesson_menu.select(PARKOUR_OPTION)
		_practice_lesson(PARKOUR_OPTION)


func _build_world() -> void:
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	_time_of_day = TimeOfDayController.new()
	_time_of_day.name = "TimeOfDay"
	add_child(_time_of_day)
	_time_of_day.setup(bool(SettingsManager.get_setting("shadows")), preset)
	_build_climb_course()
	_build_parkour_course()


## The instruction band: pinned to the very top of the screen, above everything.
func _build_banner() -> void:
	var root := Control.new()
	root.name = "TutorialBanner"
	root.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	$TutorialUI.add_child(root)

	var safe := UIKit_safe_margin(root)

	_banner = PanelContainer.new()
	_banner.theme = Cartoon.theme()
	_banner.add_theme_stylebox_override("panel", Cartoon.stylebox(Color(0.10, 0.04, 0.24, 0.94), 20, Cartoon.YELLOW, 4, 14))
	_banner.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_banner.mouse_filter = Control.MOUSE_FILTER_IGNORE
	safe.add_child(_banner)

	var row := HBoxContainer.new()
	row.add_theme_constant_override("separation", 12)
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_banner.add_child(row)

	_banner_icon = TextureRect.new()
	_banner_icon.custom_minimum_size = Vector2(48, 48)
	_banner_icon.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	_banner_icon.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	_banner_icon.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	_banner_icon.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_banner_icon.modulate = Cartoon.YELLOW
	row.add_child(_banner_icon)

	var col := VBoxContainer.new()
	col.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	col.add_theme_constant_override("separation", 2)
	col.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.add_child(col)

	_banner_text = Label.new()
	_banner_text.theme = Cartoon.theme()
	_banner_text.add_theme_font_size_override("font_size", 26)
	_banner_text.add_theme_color_override("font_color", Cartoon.WHITE)
	_banner_text.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	_banner_text.mouse_filter = Control.MOUSE_FILTER_IGNORE
	col.add_child(_banner_text)

	_progress_text = Label.new()
	_progress_text.add_theme_font_override("font", COUNTER_FONT)
	_progress_text.add_theme_font_size_override("font_size", 17)
	_progress_text.mouse_filter = Control.MOUSE_FILTER_IGNORE
	col.add_child(_progress_text)
	var restart := Button.new()
	restart.theme = Cartoon.theme()
	Cartoon.set_icon(restart, "reset")
	restart.text = "إعادة التدريب" if GameManager.is_rtl() else "Restart training"
	restart.pressed.connect(_restart_practice)
	_restart_button = restart
	restart.custom_minimum_size = Vector2(160, 64)
	restart.size_flags_vertical = Control.SIZE_SHRINK_BEGIN
	_exit_button.get_parent().add_child(restart)
	touch_controls.input_exclusion_controls.append(restart)
	_lesson_menu = OptionButton.new()
	_lesson_menu.theme = Cartoon.theme()
	_lesson_menu.custom_minimum_size = Vector2(160, 64)
	_lesson_menu.size_flags_vertical = Control.SIZE_SHRINK_BEGIN
	var arabic := GameManager.is_rtl()
	var names := ["الحركة", "القفز", "التسلّق", "الضرب", "الاندفاع", "دفع الخصم", "باركور فردي", "البلاطات الساقطة", "نجمة السرعة", "حذاء القفز", "الدرع", "القبضة العملاقة", "المغناطيس"] if arabic else ["Move", "Jump", "Climb", "Punch", "Dash", "Push the bot", "Solo parkour", "Falling tiles", "Speed Star", "Spring Boots", "Bubble Shield", "Giant Fist", "Magnet"]
	names.append_array(["باركور: القفز", "باركور: المراوغة", "باركور: الذراع"] if arabic else ["Parkour: Jump", "Parkour: Dodge", "Parkour: Beam"])
	for label in names:
		_lesson_menu.add_item(label)
	_lesson_menu.item_selected.connect(_practice_lesson)
	_exit_button.get_parent().add_child(_lesson_menu)
	touch_controls.input_exclusion_controls.append(_lesson_menu)
	_step_dots = HBoxContainer.new()
	_step_dots.add_theme_constant_override("separation", 6)
	_step_dots.mouse_filter = Control.MOUSE_FILTER_IGNORE
	col.add_child(_step_dots)
	for i in STEP_KEYS.size():
		var dot := Panel.new()
		dot.custom_minimum_size = Vector2(26, 6)
		dot.add_theme_stylebox_override("panel", Cartoon.stylebox(Color(1, 1, 1, 0.25), 3, Color(0, 0, 0, 0), 0, 0))
		_step_dots.add_child(dot)


## Tiny helper: a full-width margin container with the phone's safe insets.
func UIKit_safe_margin(parent: Control) -> MarginContainer:
	var m := MarginContainer.new()
	m.set_anchors_and_offsets_preset(Control.PRESET_TOP_WIDE)
	m.mouse_filter = Control.MOUSE_FILTER_IGNORE
	for side in ["left", "right"]:
		m.add_theme_constant_override("margin_" + side, 14)
	m.add_theme_constant_override("margin_top", 92)
	parent.add_child(m)
	return m


func _physics_process(_delta: float) -> void:
	if _power_kind >= 0:
		_update_power_drill(_delta)
		return
	if _tile_lesson:
		_update_tile_lesson()
		return
	if _parkour_active:
		if not _parkour_finished:
			_parkour_attempt_time += _delta
		_update_parkour_hazards(_delta)
		_update_parkour()
		return
	if step == 0 and is_instance_valid(player):
		var d: Vector3 = player.global_position - _start_position
		d.y = 0.0
		if d.length() >= 2.0:
			_advance()
	_check_climb()
	_check_dash()
	_check_bot_goal()


func _on_jump() -> void:
	if _power_kind >= 0:
		if _power_kind == 1 and _power_stage == 1 and player._pu_type == 1:
			_complete_power_drill()
		return
	if not _tile_lesson and not _parkour_active and step == 1:
		_advance()


## Called by the touch controls through the player's attack signal.
func _on_attack() -> void:
	if _power_kind < 0 and not _tile_lesson and not _parkour_active and step == 3:
		_advance()


## The player has no dash signal, so the dash is detected from its cooldown
## timer: it only becomes non-zero when a dash actually started.
func _check_dash() -> void:
	if step != 4 or not is_instance_valid(player):
		return
	var cd = player.get("_dash_cd")
	if cd != null and float(cd) > 0.0:
		_advance()


func _advance() -> void:
	step += 1
	if step >= STEP_KEYS.size():
		step = STEP_KEYS.size() - 1
		_show_step()
		return
	_show_step()
	if step == 5:
		_spawn_training_bot()


## Stairs (0.4 m risers) and a crate: the player practises the V8 movement assist.
## The stairs are climbed by simply walking; the crate by running into it (auto-jump)
## or with a normal jump.
func _build_climb_course() -> void:
	var stone := Scenery.mat(Color(0.86, 0.78, 0.62), 0.8)
	var top := Scenery.mat(Color(0.95, 0.62, 0.25), 0.7)
	for i in 3:
		var h := 0.4 * float(i + 1)
		_add_block(Vector3(4.0, h, 1.6), Vector3(8.0, h * 0.5, 4.0 - 1.6 * float(i)), stone)
	_add_block(Vector3(4.0, 1.2, 3.2), Vector3(8.0, 0.6, -1.6), top)
	_add_block(Vector3(0.9, 0.9, 0.9), Vector3(3.5, 0.45, 5.0), top)


func _add_block(size: Vector3, pos: Vector3, material: Material) -> void:
	var body := StaticBody3D.new()
	body.collision_layer = GameConstants.LAYER_WORLD
	body.collision_mask = 0
	body.position = pos
	var shape := CollisionShape3D.new()
	var box := BoxShape3D.new()
	box.size = size
	shape.shape = box
	body.add_child(shape)
	body.add_child(Scenery.mesh_instance(Scenery.box(size), material, Vector3.ZERO))
	add_child(body)


func _check_climb() -> void:
	if step != 2 or not is_instance_valid(player):
		return
	if player.global_position.y >= 0.9 and player.is_on_floor():
		_advance()


func _check_bot_goal() -> void:
	if step != 5 or tutorial_completed or not is_instance_valid(bot):
		return
	var delta: Vector3 = bot.global_position - _goal_position
	delta.y = 0.0
	if delta.length() <= 1.45:
		tutorial_completed = true
		if _banner_text != null:
			_banner_text.text = GameManager.t("tutorial_complete")
		if _step_dots != null:
			for dot in _step_dots.get_children():
				(dot as Panel).add_theme_stylebox_override("panel", Cartoon.stylebox(Color(0.35, 0.95, 0.55), 3, Color(0, 0, 0, 0), 0, 0))


## Spawns a real bot plus a small cage with an open goal so the player can
## practise pushing somebody for real.
func _spawn_training_bot() -> void:
	if _bot_spawned:
		if is_instance_valid(bot) and not bot.visible:
			bot.respawn(Vector3(0, 0.8, -5.0))
			bot.process_mode = Node.PROCESS_MODE_INHERIT
		return
	_bot_spawned = true

	bot = PlayerScene.instantiate()
	bot.setup(100, "Bot", (SaveManager.color_index + 3) % GameConstants.color_count(), true, SaveManager.detail_color_index)
	bot.position = Vector3(0, 0.8, -5.0)
	add_child(bot)
	bot.face_direction(Vector3(0, 0, 1))

	_build_cage()


## A simple ring of posts with one open side: push the bot through the gap.
func _build_cage() -> void:
	if _arena_ready:
		return
	_arena_ready = true
	var centre := Vector3(0, 0, -5.0)
	var radius := 4.5
	var post_mat := Scenery.mat(Color(0.98, 0.85, 0.25), 0.55)
	var gap_from := 0.55          # opening faces +Z (towards the player)
	var gap_to := 1.25
	var count := 18
	for i in count:
		var a := TAU * float(i) / float(count)
		var t := wrapf(a, 0.0, TAU) / TAU
		if t > gap_from and t < gap_to:
			continue
		var p := centre + Vector3(cos(a) * radius, 0.0, sin(a) * radius)
		var post := Scenery.mesh_instance(Scenery.cylinder(0.16, 0.2, 1.6, 10), post_mat, p + Vector3(0, 0.8, 0))
		add_child(post)
	# goal marker in the gap
	var goal := Scenery.mesh_instance(Scenery.box(Vector3(2.6, 0.06, 0.6)),
		Scenery.mat(Color(0.35, 0.95, 0.55), 0.5), centre + Vector3(0, 0.03, radius + 0.1))
	add_child(goal)


func _show_step() -> void:
	var idx := clampi(step, 0, STEP_KEYS.size() - 1)
	if _lesson_menu != null:
		_lesson_menu.select(idx)
	if _progress_text != null:
		var pattern := "الخطوة %d من %d · المتبقي %d" if GameManager.is_rtl() else "Step %d of %d · %d remaining"
		_progress_text.text = pattern % [idx + 1, STEP_KEYS.size(), STEP_KEYS.size() - idx - 1]
	if _banner_text != null:
		_banner_text.text = GameManager.t(STEP_KEYS[idx])
	if _banner_icon != null:
		var icon_ok := ResourceLoader.exists(STEP_ICONS[idx])
		_banner_icon.visible = icon_ok
		if icon_ok:
			_banner_icon.texture = load(STEP_ICONS[idx])
	# step dots: filled = done, yellow = current
	if _step_dots != null:
		for i in _step_dots.get_child_count():
			var dot: Panel = _step_dots.get_child(i)
			var col := Color(1, 1, 1, 0.22)
			if i < step:
				col = Color(0.35, 0.95, 0.55)
			elif i == step:
				col = Cartoon.YELLOW
			dot.add_theme_stylebox_override("panel", Cartoon.stylebox(col, 3, Color(0, 0, 0, 0), 0, 0))


func _restart_practice() -> void:
	if _parkour_active:
		_practice_lesson(_practice_option)
	else:
		get_tree().reload_current_scene()


func _practice_lesson(index: int) -> void:
	_practice_option = index
	if is_instance_valid(_power_props):
		_power_props.queue_free()
		_power_props = null
	_power_kind = index - POWER_OPTION if index >= POWER_OPTION and index < POWER_OPTION + Powerups.TYPES.size() else -1
	_power_stage = 0
	_power_target = null
	if is_instance_valid(_practice_tile):
		_practice_tile.queue_free()
		_practice_tile = null
	_tile_lesson = index == TILES_OPTION
	_tile_complete = false
	var stage_pick := index - PARKOUR_STAGE_OPTION
	var is_stage := stage_pick >= 0 and stage_pick < 3
	_parkour_active = index == PARKOUR_OPTION or is_stage
	_parkour_stage_only = is_stage
	var arabic := GameManager.is_rtl()
	_restart_button.text = ("أعد المستوى" if arabic else "Retry stage") if is_stage else (("أعد الباركور" if arabic else "Retry parkour") if _parkour_active else ("إعادة التدريب" if arabic else "Restart training"))
	_parkour_finished = false
	_parkour_checkpoint = stage_pick * 3 if is_stage else 0
	_parkour_goal = (stage_pick + 1) * 3 if is_stage else 9
	_parkour_clock = 0.0
	_parkour_attempt_time = 0.0
	_parkour_falls = 0
	_parkour_new_record = false
	_parkour_hit_cooldown = 0.0
	tutorial_completed = false
	touch_controls._release_all()
	if is_instance_valid(bot):
		bot.visible = not _parkour_active and index == 5
		bot.process_mode = Node.PROCESS_MODE_INHERIT if bot.visible else Node.PROCESS_MODE_DISABLED
		bot.collision_shape.set_deferred("disabled", not bot.visible)
	if _power_kind >= 0:
		_start_power_drill()
		return
	if _tile_lesson:
		_start_tile_lesson()
		return
	if _parkour_active:
		player.respawn(_parkour_platforms[_parkour_checkpoint] + Vector3.UP * 0.85)
		player.face_direction(Vector3.FORWARD)
		_banner_icon.texture = Cartoon.icon("jump")
		_step_dots.hide()
		_show_parkour_status()
		return
	_step_dots.show()
	player.respawn(TRAINING_START)
	player.face_direction(Vector3.FORWARD)
	_start_position = TRAINING_START
	step = clampi(index, 0, STEP_KEYS.size() - 1)
	if step == 5:
		_spawn_training_bot()
		bot.respawn(Vector3(0, 0.8, -5.0))
		bot.visible = true
		bot.process_mode = Node.PROCESS_MODE_INHERIT
	_show_step()


func _start_power_drill() -> void:
	player.respawn(POWER_START)
	player.face_direction(Vector3.FORWARD)
	_step_dots.hide()
	_banner_icon.texture = Cartoon.icon("jump" if _power_kind == 1 else "target")
	_power_props = Node3D.new()
	_power_props.name = "Powerup_Practice"
	add_child(_power_props)
	var pickup := Powerups.make_pickup_visual(_power_kind)
	pickup.name = "Practice_Pickup"
	pickup.position = POWER_PICKUP
	_power_props.add_child(pickup)
	if _power_kind in [0, 2]:
		var marker := Scenery.mesh_instance(Scenery.cylinder(1.15, 1.15, 0.09, 24), Scenery.mat(Color("#83e7e6"), 0.6), POWER_GOAL, false)
		_power_props.add_child(marker)
	_banner_text.text = "امشِ لحد الأداة عشان تلتقطها" if GameManager.is_rtl() else "Walk up to collect the power-up."
	_progress_text.text = "١ / ٢" if GameManager.is_rtl() else "1 / 2"


func _update_power_drill(delta: float) -> void:
	if _power_stage != 0 and _power_stage != 1:
		return
	if _power_stage == 0:
		if player.global_position.distance_to(POWER_PICKUP) > Powerups.PICKUP_RADIUS:
			return
		player.apply_powerup(_power_kind, float(Powerups.TYPES[_power_kind]["duration"]))
		_power_props.get_node("Practice_Pickup").queue_free()
		_power_stage = 1
		if _power_kind == 3:
			var target := PlayerScene.instantiate()
			target.name = "Giant_Fist_Practice_Bot"
			target.setup(101, "Bot", (SaveManager.color_index + 3) % GameConstants.color_count(), true, SaveManager.detail_color_index)
			target.position = POWER_PICKUP + Vector3(0, 0, -4.5)
			_power_props.add_child(target)
			target.face_direction(Vector3.BACK)
			_power_target = target
		elif _power_kind == 4:
			_power_target = Powerups.make_pickup_visual(0)
			_power_target.position = POWER_PICKUP + Vector3(3.8, 0.9, 0)
			_power_props.add_child(_power_target)
		var instructions := ["اجري للعلامة قبل ما السرعة تخلص", "اضغط زر القفز وإنت لابس الحذاء", "ادخل العلامة: الدرع هيمتص دفعة تدريبية", "واجه الخصم واضربه بزر اللكمة", "خليك مكانك وشوف الأداة التانية وهي بتنجذب للمغناطيس"] if GameManager.is_rtl() else ["Run to the marker before the boost expires.", "Press Jump while Spring Boots are active.", "Enter the marker to block a practice hit with the shield.", "Face the bot and land a punch.", "Stay near the spot and watch the magnet pull in a second item."]
		_banner_text.text = instructions[_power_kind]
		_progress_text.text = "٢ / ٢" if GameManager.is_rtl() else "2 / 2"
		return
	if player._pu_type != _power_kind or player._pu_time <= 0.0:
		_power_stage = 3
		_banner_text.text = "انتهت القدرة؛ اختار نفس الدرس تاني" if GameManager.is_rtl() else "Power expired. Select this lesson again to retry."
		return
	if _power_kind == 4:
		var goal: Vector3 = player.global_position + Vector3.UP * 0.9
		_power_target.global_position = Powerups.magnet_next_position(_power_target.global_position, goal, delta)
		if _power_target.global_position.distance_to(goal) <= 0.48:
			_power_target.queue_free()
			player.apply_powerup(0, float(Powerups.TYPES[0]["duration"]))
			_complete_power_drill()
		return
	if _power_kind in [1, 3]:
		return
	var offset: Vector3 = player.global_position - POWER_GOAL
	if Vector2(offset.x, offset.z).length() > 1.15 or absf(offset.y) > 2.0:
		return
	if _power_kind == 2:
		player.apply_knockback(Vector3(0, 0, 6))
		if player._pu_type == 2:
			return
	_complete_power_drill()


func _on_practice_punch(target: Node, direction: Vector3, charge: float) -> void:
	if _power_kind != 3 or _power_stage != 1 or target != _power_target or player._pu_type != 3:
		return
	var multiplier := Powerups.FIST_MULTIPLIER
	var force := (direction * GameConstants.punch_force(charge) + Vector3.UP * GameConstants.punch_lift(charge)) * multiplier
	target.apply_knockback(force, GameConstants.PUNCH_FORCE * multiplier, GameConstants.PUNCH_LIFT * multiplier)
	player.clear_powerup()
	_complete_power_drill()


func _complete_power_drill() -> void:
	_power_stage = 2
	_banner_text.text = "تمام! استخدمت القدرة بنجاح" if GameManager.is_rtl() else "Power-up used successfully!"
	_progress_text.text = "تم الدرس" if GameManager.is_rtl() else "Lesson complete"
	GameManager.toast(_progress_text.text, 2.4, GameManager.Notice.SUCCESS)


func _start_tile_lesson() -> void:
	player.respawn(TILE_START)
	player.face_direction(Vector3.FORWARD)
	_practice_tile = PRACTICE_TILE.instantiate()
	_practice_tile.name = "Training_Falling_Tile"
	_practice_tile.configure(Vector3(3.4, 0.4, 3.4), Color("#af99ec"))
	_practice_tile.position = Vector3(-7, 0.28, 3.0)
	add_child(_practice_tile)
	_step_dots.hide()
	_banner_icon.texture = Cartoon.icon("jump")
	_banner_text.text = "ادخل على البلاطة، وبعد ما تهتز انط بعيد عنها" if GameManager.is_rtl() else "Step onto the tile, then jump clear when it shakes."
	_progress_text.text = "انتظر اهتزاز البلاطة" if GameManager.is_rtl() else "Watch for the tile to shake"


func _update_tile_lesson() -> void:
	if _tile_complete or not is_instance_valid(_practice_tile):
		return
	# Only the tile's actual player detector can cause the warning state.
	if _practice_tile.state != _practice_tile.TileState.WARNING and _practice_tile.state != _practice_tile.TileState.FALLING:
		return
	var offset: Vector3 = player.global_position - _practice_tile.global_position
	if _practice_tile.state == _practice_tile.TileState.WARNING and maxf(absf(offset.x), absf(offset.z)) > 2.0 and offset.y > 0.15 and not player.is_on_floor():
		_tile_complete = true
		GameManager.toast("تم درس البلاطات" if GameManager.is_rtl() else "Tile lesson complete", 2.4, GameManager.Notice.SUCCESS)
		_banner_text.text = "تمام! خرجت من البلاطة قبل ما تقع" if GameManager.is_rtl() else "Nice! You jumped clear of the falling tile."
		_progress_text.text = "تم الدرس" if GameManager.is_rtl() else "Lesson complete"
	elif _practice_tile.state == _practice_tile.TileState.FALLING:
		_progress_text.text = "اختار الدرس تاني للإعادة" if GameManager.is_rtl() else "Select this lesson again to retry"


func _build_parkour_course() -> void:
	var colors := [Color("#a493ed"), Color("#6ad6ed"), Color("#efc759"), Color("#ee96c8")]
	var offsets := [0.0, 0.0, 1.7, -0.5, -1.8, 0.1, 1.8, 0.5, -0.7, 0.0]
	for i in offsets.size():
		var pos := Vector3(47.0 + offsets[i], 5.0 + minf(float(i), 6.0) * 0.30, 2.0 - 4.35 * i)
		var wide := i % 3 == 0
		var size := Vector3(5.4 if wide else 3.1, 0.65, 4.2 if wide else 2.5)
		_parkour_platforms.append(pos)
		_add_block(size, pos - Vector3.UP * (size.y * 0.5), Scenery.mat(colors[i % colors.size()], 0.62))
		var platform := get_child(get_child_count() - 1)
		platform.name = "Solo_Parkour_Platform_%02d" % (i + 1)
		if i in [2, 5, 7]:
			_add_block(Vector3(1.1, 0.75, 0.55), pos + Vector3(0.85, 0.375, 0.0), Scenery.mat(colors[(i + 1) % colors.size()], 0.66))
		if wide:
			for side in [-1.0, 1.0]:
				var marker := Scenery.mesh_instance(Scenery.cylinder(0.12, 0.14, 1.8, 8), Scenery.mat(colors[2], 0.55), pos + Vector3(side * 2.45, 0.9, -0.9), false)
				add_child(marker)

	# Stage 1: read the gaps and go around low foam hurdles.
	_add_block(Vector3(0.82, 0.46, 0.48), _parkour_platforms[1] + Vector3(-0.87, 0.23, 0.1), Scenery.surface_mat("hazard", colors[2], 0.72, 0.8))
	get_child(get_child_count() - 1).name = "Stage_01_Foam_Hurdle"
	# Stage 2: posts stagger the approach before the moving gate.
	for i in 2:
		var post := Vector3(0.58, 0.94, 0.48)
		var offset := Vector3(-0.98 if i == 0 else 0.98, post.y * 0.5, 0.68 if i == 0 else -0.68)
		_add_block(post, _parkour_platforms[4] + offset, Scenery.surface_mat("hazard", colors[3], 0.7, 0.8))
		get_child(get_child_count() - 1).name = "Stage_02_Slalom_Post_%02d" % (i + 1)
	_add_parkour_hazard("Rolling_Ball", _parkour_platforms[3] + Vector3(0, 0.53, -1.12), true)
	_add_parkour_hazard("Sliding_Gate", _parkour_platforms[6] + Vector3(0, 0.48, -0.8), false)

	# Stage 3: jump or time a pass around the rotating beam.
	_add_parkour_hazard("Rotating_Beam", _parkour_platforms[9] + Vector3(1.32, 0.38, -0.91), false)

	# Visible finish stripe; decorative only, so the platform collision is unchanged.
	var finish := _parkour_platforms[-1]
	for column in 8:
		for row in 2:
			var tile_color := Color("#f8eaff") if (column + row) % 2 == 0 else Color("#523b8a")
			var offset := Vector3((column - 3.5) * 0.58, 0.012, (row - 0.5) * 0.32)
			add_child(Scenery.mesh_instance(Scenery.box(Vector3(0.58, 0.02, 0.32)), Scenery.mat(tile_color, 0.8), finish + offset, false))


func _add_parkour_hazard(label: String, origin: Vector3, ball: bool) -> void:
	var hazard := Area3D.new()
	hazard.name = label
	hazard.position = origin
	hazard.set_meta("home", origin)
	hazard.set_meta("ball", ball)
	hazard.collision_layer = 0
	hazard.collision_mask = GameConstants.LAYER_PLAYERS
	hazard.monitorable = false
	var collision := CollisionShape3D.new()
	var display: Node3D
	if ball:
		var sphere := SphereShape3D.new()
		sphere.radius = 0.53
		collision.shape = sphere
		display = Scenery.mesh_instance(Scenery.sphere(0.53, 24, 12), Scenery.surface_mat("hazard", Color("#f6aa51"), 0.62, 0.8), Vector3.ZERO)
	else:
		var size := Vector3(2.15, 0.27, 0.28) if label == "Rotating_Beam" else Vector3(1.0, 0.96, 0.48)
		var box := BoxShape3D.new()
		box.size = size
		collision.shape = box
		display = Scenery.mesh_instance(Scenery.box(size), Scenery.surface_mat("hazard", Color("#79e0da") if label == "Rotating_Beam" else Color("#f077aa"), 0.64, 0.8), Vector3.ZERO)
	display.name = "Hazard_Surface"
	hazard.add_child(collision)
	hazard.add_child(display)
	add_child(hazard)
	_parkour_hazards.append(hazard)


func _update_parkour_hazards(delta: float) -> void:
	_parkour_clock += delta
	_parkour_hit_cooldown = maxf(_parkour_hit_cooldown - delta, 0.0)
	for hazard in _parkour_hazards:
		var ball: bool = hazard.get_meta("ball")
		var home: Vector3 = hazard.get_meta("home")
		if hazard.name == &"Rotating_Beam":
			hazard.rotation.y = _parkour_clock * 1.52
			if _parkour_hit_cooldown <= 0.0 and hazard.overlaps_body(player):
				var radial: Vector3 = player.global_position - hazard.global_position
				var tangent := Vector3(radial.z, 0, -radial.x).normalized()
				player.apply_knockback(tangent * 4.6 + Vector3.UP * 2.2)
				_parkour_hit_cooldown = 0.6
			continue
		var previous := hazard.position.x
		hazard.position.x = home.x + sin(_parkour_clock * (1.48 if ball else 1.12) + (0.0 if ball else 1.8)) * 1.82
		var dx := hazard.position.x - previous
		if ball:
			(hazard.get_node("Hazard_Surface") as Node3D).rotate_z(-dx / 0.53)
		if _parkour_hit_cooldown <= 0.0 and hazard.overlaps_body(player):
			var side := signf(dx) if absf(dx) > 0.001 else 1.0
			player.apply_knockback(Vector3(side * 4.6, 2.2, 0.35))
			_parkour_hit_cooldown = 0.6


func _update_parkour() -> void:
	var pos: Vector3 = player.global_position
	if pos.y < 3.0 or absf(pos.x - 47.0) > 16.0 or pos.z > 14.0 or pos.z < -51.0:
		if not _parkour_finished:
			_parkour_falls += 1
		player.respawn(_parkour_platforms[_parkour_checkpoint] + Vector3.UP * 0.85)
		player.face_direction(Vector3.FORWARD)
		return
	if not player.is_on_floor() or _parkour_finished:
		return
	var next := mini(_parkour_checkpoint + 3, _parkour_goal)
	var diff: Vector3 = pos - _parkour_platforms[next]
	if absf(diff.x) < 2.6 and absf(diff.z) < 2.05 and absf(diff.y) < 1.3:
		_parkour_checkpoint = next
		_parkour_finished = next == _parkour_goal
		if _parkour_finished:
			var previous := float(_parkour_best_times.get(_practice_option, INF))
			if _parkour_attempt_time < previous:
				_parkour_best_times[_practice_option] = _parkour_attempt_time
				_parkour_new_record = true
		_show_parkour_status()
		if _parkour_finished:
			GameManager.toast(_banner_text.text, 2.8, GameManager.Notice.SUCCESS)
		else:
			GameManager.toast("تم حفظ نقطة الرجوع" if GameManager.is_rtl() else "Checkpoint saved", 2.2, GameManager.Notice.CHECKPOINT)


func _show_parkour_status() -> void:
	var arabic := GameManager.is_rtl()
	var stage := mini(2, int(_parkour_checkpoint / 3.0))
	var hints_ar := ["١ — اقفز الفجوات وتفادى الحاجز", "٢ — عدّي بين الأعمدة وراقب الكرة والبوابة", "٣ — اقفز فوق الذراع الدوّار"]
	var hints_en := ["1 — Jump the gaps and clear the hurdle", "2 — Weave through posts and time the gate", "3 — Jump over the rotating beam"]
	if _parkour_finished:
		_banner_text.text = ("أنهيت المستوى!" if arabic else "Stage complete!") if _parkour_stage_only else ("وصلت للنهاية!" if arabic else "Course complete!")
	else:
		_banner_text.text = hints_ar[stage] if arabic else hints_en[stage]
	if _parkour_finished:
		var stats := "الوقت: %.1f ث  |  مرات السقوط: %d" if arabic else "Time: %.1f s  |  Falls: %d"
		_progress_text.text = stats % [_parkour_attempt_time, _parkour_falls]
		var best := float(_parkour_best_times.get(_practice_option, _parkour_attempt_time))
		var best_label := "أفضل وقت: %.1f ث" if arabic else "Best time: %.1f s"
		if _parkour_new_record:
			best_label = "أفضل وقت جديد: %.1f ث" if arabic else "New best: %.1f s"
		_progress_text.text += "  |  " + (best_label % best)
	elif _parkour_stage_only:
		_progress_text.text = ("المستوى %d من 3" if arabic else "Stage %d of 3") % (stage + 1)
	else:
		_progress_text.text = ("نقطة الحفظ %d / 3" if arabic else "Checkpoint %d / 3") % (_parkour_checkpoint / 3)


func _exit_tutorial() -> void:
	GameManager.go_to_main_menu()

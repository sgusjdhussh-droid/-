extends Node
const Picker := preload("res://scripts/map_picker.gd")
const Maps := preload("res://scripts/game_constants.gd")
var failures := 0

func check(ok: bool, message: String) -> void:
	print("[MAP-TOUCH] ", "PASS " if ok else "FAIL ", message)
	if not ok:
		failures += 1

func frames(count: int) -> void:
	for i in count:
		await get_tree().process_frame

func touch(pos: Vector2, down: bool) -> void:
	var event := InputEventScreenTouch.new()
	event.position = pos
	event.pressed = down
	Input.parse_input_event(event)
	Input.flush_buffered_events()

func drag(from: Vector2, to: Vector2) -> void:
	var event := InputEventScreenDrag.new()
	event.position = to
	event.relative = to - from
	event.screen_relative = event.relative
	Input.parse_input_event(event)
	Input.flush_buffered_events()

func _ready() -> void:
	get_tree().root.content_scale_mode = Window.CONTENT_SCALE_MODE_DISABLED
	var args := OS.get_cmdline_user_args()
	var compact := args.has("compact")
	get_tree().root.size = Vector2i(900, 540) if compact else Vector2i(1280, 720)
	SettingsManager.settings["language"] = "en"
	for map in Maps.MAPS:
		if not SaveManager.unlocked_maps.has(str(map["key"])):
			SaveManager.unlocked_maps.append(str(map["key"]))
	var picker := Picker.new()
	var ids: Array[int] = []
	for i in Maps.MAPS.size():
		ids.append(i)
	picker.setup(ids, 0)
	add_child(picker)
	await frames(5)
	var sc: ScrollContainer = picker._grid_scroll
	var tile: Button = picker._tiles[1]
	var press := tile.get_global_rect().get_center()
	var calls := [0, 0, 0]
	tile.pressed.connect(func() -> void: calls[0] += 1)
	sc.scroll_started.connect(func() -> void: calls[1] += 1)
	tile.button_down.connect(func() -> void: calls[2] += 1)
	check(sc.get_v_scroll_bar().max_value > sc.get_v_scroll_bar().page, "map catalog overflows vertically")
	var initial := sc.scroll_vertical
	touch(press, true)
	await frames(2)
	var pos := press
	for i in 4:
		var next := pos - Vector2(0, 23)
		drag(pos, next)
		pos = next
		await get_tree().create_timer(0.025).timeout
	var at_release := sc.scroll_vertical
	touch(pos, false)
	await get_tree().create_timer(0.12).timeout
	check(at_release > initial + 20 and calls[1] == 1, "swiping a card scrolls its real content")
	check(calls[2] == 1 and calls[0] == 0, "press feedback survives but drag does not select")
	check(sc.scroll_vertical > at_release, "inertia continues after release")
	sc.scroll_vertical = 0
	await frames(3)
	press = tile.get_global_rect().get_center()
	touch(press, true)
	touch(press, false)
	await frames(2)
	check(calls[0] == 1, "a normal touch still selects the card")
	get_tree().quit(1 if failures else 0)

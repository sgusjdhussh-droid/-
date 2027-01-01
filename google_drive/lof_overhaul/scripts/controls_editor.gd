extends CanvasLayer
## V8 controls editor: the real touch controls in edit mode on a dark stage.
## Drag any control (joystick, jump, punch, grab, dash) to move it; select it and use + / - to resize.
## Everything is saved as screen fractions in the settings, so it works on every phone shape.

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const TouchControlsScript := preload("res://scripts/touch_controls.gd")

var _controls: Control
var _info: Label


static func open(parent: Node) -> void:
	# `load()` is intentionally dynamic here because this is the script's own
	# factory. Give Godot 4.7 an explicit base type instead of inferring Variant.
	var ed: CanvasLayer = load("res://scripts/controls_editor.gd").new() as CanvasLayer
	parent.get_tree().root.add_child(ed)


func _ready() -> void:
	layer = 150
	process_mode = Node.PROCESS_MODE_ALWAYS
	var bg := ColorRect.new()
	bg.color = Color(0.07, 0.09, 0.15, 0.96)
	bg.set_anchors_preset(Control.PRESET_FULL_RECT)
	bg.mouse_filter = Control.MOUSE_FILTER_STOP
	add_child(bg)
	_controls = TouchControlsScript.new()
	_controls.set_anchors_preset(Control.PRESET_FULL_RECT)
	_controls.edit_mode = true
	add_child(_controls)

	var bar := HBoxContainer.new()
	bar.set_anchors_preset(Control.PRESET_CENTER_TOP)
	bar.position = Vector2(0, 14)
	bar.alignment = BoxContainer.ALIGNMENT_CENTER
	bar.add_theme_constant_override("separation", 10)
	bar.mouse_filter = Control.MOUSE_FILTER_PASS
	add_child(bar)
	bar.set_anchors_and_offsets_preset(Control.PRESET_TOP_WIDE, Control.PRESET_MODE_MINSIZE, 12)
	bar.add_child(Cartoon.button(GameManager.t("controls_done"), _done, Cartoon.STYLE_PRIMARY, Vector2(150, 52)))
	bar.add_child(Cartoon.button("–", func() -> void: _controls.scale_selected(-0.05), Cartoon.STYLE_NORMAL, Vector2(64, 52)))
	_info = Cartoon.label(GameManager.t("controls_hint"), 16, Color(1, 1, 1, 0.9))
	_info.custom_minimum_size = Vector2(260, 0)
	_info.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	_info.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	bar.add_child(_info)
	bar.add_child(Cartoon.button("+", func() -> void: _controls.scale_selected(0.05), Cartoon.STYLE_NORMAL, Vector2(64, 52)))
	bar.add_child(Cartoon.button(GameManager.t("controls_reset"), func() -> void: _controls.reset_layout(), Cartoon.STYLE_DANGER, Vector2(150, 52)))


func _process(_delta: float) -> void:
	if _controls == null:
		return
	var sel: String = _controls.selected_control()
	if sel == "":
		_info.text = GameManager.t("controls_hint")
	else:
		_info.text = "%s  ×%.2f" % [sel.to_upper(), float(SettingsManager.get_setting("ctl_%s_s" % sel))]


func _done() -> void:
	SettingsManager.save_settings()
	queue_free()

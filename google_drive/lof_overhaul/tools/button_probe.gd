extends Node

const Cartoon := preload("res://scripts/cartoon_ui.gd")

func _ready() -> void:
	var vp := SubViewport.new()
	vp.size = Vector2i(1000, 300)
	vp.render_target_update_mode = SubViewport.UPDATE_ALWAYS
	add_child(vp)
	var bg := ColorRect.new()
	bg.color = Color(0.25, 0.15, 0.35)
	bg.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	vp.add_child(bg)
	var v := VBoxContainer.new()
	v.position = Vector2(50, 40)
	v.custom_minimum_size = Vector2(900, 0)
	v.add_theme_constant_override("separation", 20)
	vp.add_child(v)
	var b = Cartoon.button("GAMEPLAY", func() -> void: pass, Cartoon.STYLE_GHOST, Vector2(400, 60), "flag")
	v.add_child(b)
	await get_tree().process_frame
	await get_tree().process_frame
	print("BTN rect=", b.get_global_rect())
	print("BTN font_color=", b.get_theme_color("font_color"), " outline=", b.get_theme_constant("outline_size"), b.get_theme_color("font_outline_color"))
	for ch in b.get_children():
		print("   child ", ch.get_class(), " ", ch.name, " rect=", ch.get_global_rect(), " min=", ch.get_combined_minimum_size())
		for gc in ch.get_children():
			print("      gc ", gc.get_class(), " ", gc.name, " rect=", gc.get_global_rect(), " min=", gc.get_combined_minimum_size())
			for hc in gc.get_children():
				print("         hc ", hc.get_class(), " ", hc.name, " rect=", hc.get_global_rect(), " min=", hc.get_combined_minimum_size(), " h=", hc.size_flags_horizontal, ",v=", hc.size_flags_vertical, " outline=", hc.get_theme_constant("outline_size"), hc.get_theme_color("font_outline_color"))
	var img := vp.get_texture().get_image()
	img.save_png("/tmp/opencode/button_probe.png")
	get_tree().quit()

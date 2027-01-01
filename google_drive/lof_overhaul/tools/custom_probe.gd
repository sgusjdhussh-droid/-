extends Node

func _ready() -> void:
	var stage := SubViewport.new()
	stage.size = Vector2i(1280, 720)
	add_child(stage)
	var c = preload("res://scenes/ui/customization_menu.tscn").instantiate()
	stage.add_child(c)
	for i in 8:
		await get_tree().process_frame
	for p in c.find_children("*", "PanelContainer", true, false):
		if p.get_parent() is MarginContainer:
			print("PROBE panel rect=", p.get_global_rect(), " min=", p.get_combined_minimum_size())
			var box = p.get_child(0)
			print("PROBE box rect=", box.get_global_rect(), " min=", box.get_combined_minimum_size())
	for name in ["BodyScroll"]:
		var n = c.find_child(name, true, false)
		if n: print("PROBE ", name, " rect=", n.get_global_rect(), " clip=", n.clip_contents, " min=", n.get_combined_minimum_size(), " scroll_v=", n.scroll_vertical, " vmax=", n.get_v_scroll_bar().max_value if n is ScrollContainer else -1)
	var rs = c.get("_right_scroll")
	if rs:
		print("PROBE RightScroll rect=", rs.get_global_rect(), " clip=", rs.clip_contents, " min=", rs.get_combined_minimum_size(), " vmax=", rs.get_v_scroll_bar().max_value, " vpage=", rs.get_v_scroll_bar().page)
		var rc = rs.get_child(0)
		print("PROBE RightChild rect=", rc.get_global_rect(), " min=", rc.get_combined_minimum_size())
		for ch in rc.get_children():
			print("   CHILD ", ch.get_class(), " ", ch.name, " rect=", ch.get_global_rect(), " vis=", ch.visible)
	for b in c.find_children("*", "Button", true, false):
		if b.text != "":
			print("PROBE BTN ", b.text.substr(0, 24), " rect=", b.get_global_rect())
	get_tree().quit()

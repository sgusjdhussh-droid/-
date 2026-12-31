extends Node

func _ready() -> void:
	var stage := SubViewport.new()
	stage.size = Vector2i(1280, 720)
	add_child(stage)
	var l = preload("res://scenes/lobby.tscn").instantiate()
	stage.add_child(l)
	for i in 6:
		await get_tree().process_frame
	var sc = l.get("_connect_scroll")
	print("PROBE scroll rect=", sc.get_global_rect(), " vmax=", sc.get_v_scroll_bar().max_value, " vpage=", sc.get_v_scroll_bar().page)
	var pad = sc.get_child(0)
	var cw = pad.get_child(0)
	for ch in cw.get_children():
		print("CW ", ch.get_class(), " ", ch.name, " rect=", ch.get_global_rect(), " min=", ch.get_combined_minimum_size())
		for gc in ch.get_children():
			print("   GC ", gc.get_class(), " ", gc.name, " rect=", gc.get_global_rect(), " min=", gc.get_combined_minimum_size())
	var hc = l.get("_host_col")
	for ch in hc.get_children():
		print("HOST ", ch.get_class(), " ", ch.name, " rect=", ch.get_global_rect(), " min=", ch.get_combined_minimum_size())
	get_tree().quit()

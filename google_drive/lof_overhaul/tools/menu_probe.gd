extends Node

const MAIN := preload("res://scenes/main_menu.tscn")
const CUSTOM := preload("res://scenes/ui/customization_menu.tscn")

func _ready() -> void:
	var vp := SubViewport.new()
	vp.size = Vector2i(1280, 720)
	vp.render_target_update_mode = SubViewport.UPDATE_ALWAYS
	add_child(vp)
	var menu: Node = MAIN.instantiate()
	vp.add_child(menu)
	for i in 8:
		await get_tree().process_frame
	print("=== MAIN MENU ===")
	var card: Control = menu.get("_card")
	if card != null:
		print("CARD rect=", card.get_global_rect())
	var by_key: Dictionary = menu.get("_menu_buttons_by_key")
	for key in ["play", "customize", "settings", "multiplayer", "tutorial_title", "quit", "how_to_play", "rewards", "credits"]:
		var b: Button = by_key.get(key)
		if b != null:
			print("BTN %-14s rect=%s text=%s fs=%d" % [key, b.get_global_rect(), b.text, b.get_theme_font_size("font_size")])
			for ch in b.get_children():
				if ch is MarginContainer:
					for row in ch.get_children():
						for kid in row.get_children():
							print("     %s rect=%s minx=%.0f" % [kid.name, kid.get_global_rect(), kid.get_combined_minimum_size().x])
	menu.queue_free()
	for i in 4:
		await get_tree().process_frame
	var c: Node = CUSTOM.instantiate()
	vp.add_child(c)
	for i in 8:
		await get_tree().process_frame
	print("=== CUSTOMIZE ===")
	var badge: Control = c.get("_wallet_badge")
	if badge != null:
		print("WALLET rect=", badge.get_global_rect(), " imin=", badge.get_combined_minimum_size())
	for b in c.find_children("*", "Button", true, false):
		if b.is_visible_in_tree():
			print("CB %-22s rect=%s text=%s" % [b.name, b.get_global_rect(), b.text.substr(0, 18)])
	get_tree().quit()

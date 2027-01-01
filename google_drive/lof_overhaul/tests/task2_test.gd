extends Node

var failures := 0


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	if ok:
		print("[TASK2] PASS ", label)
	else:
		failures += 1
		print("[TASK2] FAIL ", label)


func run_test() -> void:
	# Story Mode is a permanent main-menu button (not nested in Play anymore).
	var menu = load("res://scenes/main_menu.tscn").instantiate()
	add_child(menu)
	await get_tree().process_frame
	await get_tree().process_frame
	var story_btn = menu.find_child("StoryModeButton", true, false)
	check(story_btn != null, "Story Mode button exists on the main menu")
	check(story_btn == null or (menu._menu_buttons as Array).has(story_btn),
		"Story Mode is one of the main-menu buttons")
	menu._open_mode_select()
	await get_tree().process_frame
	check(menu._overlay.find_child("StoryEntry", true, false) == null,
		"Play overlay does not nest a duplicate Story entry")

	if story_btn != null and story_btn is Button:
		# Close the Play overlay first: the overlay opens one screen at a time.
		menu._close_overlay()
		await get_tree().create_timer(0.3).timeout
		(story_btn as Button).pressed.emit()
		await get_tree().process_frame
		var screen = menu._overlay.find_child("StoryPanel", true, false) if menu._overlay != null else null
		check(screen != null, "Story Mode screen opens from the main menu")
		if screen != null:
			var back = screen.find_child("StoryBack", true, false)
			check(back != null, "Story board has a Back button")
			if back != null:
				(back as Button).pressed.emit()
				await get_tree().create_timer(0.3).timeout
				check(menu._overlay == null and menu.find_child("StoryModeButton", true, false) != null,
					"Back returns to the main menu")
	else:
		check(false, "Story Mode button is a Button")

	if failures == 0:
		print("[TASK2] All tests passed.")
	else:
		print("[TASK2] %d test(s) failed." % failures)
	get_tree().quit(0 if failures == 0 else 1)

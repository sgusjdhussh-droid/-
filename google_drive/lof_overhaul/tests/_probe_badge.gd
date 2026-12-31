extends Control
## Temporary visual probe for StoryBadge boss emblems (not part of the game).

const StoryBadge := preload("res://scripts/story_badge.gd")
const StoryBosses := preload("res://scripts/story_bosses.gd")

const BOSS_IDS := ["boss_grom", "boss_boinga", "boss_monitor", "boss_echo", "boss_champion"]

func _ready() -> void:
	var bg := ColorRect.new()
	bg.color = Color("#5b2f9f")
	bg.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	bg.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(bg)
	for i in BOSS_IDS.size():
		var art: Control = StoryBadge.new()
		art.set("boss", true)
		art.set("boss_visual", StoryBosses.visual(BOSS_IDS[i]))
		art.position = Vector2(40.0 + float(i) * 250.0, 40.0)
		art.size = Vector2(224.0, 224.0)
		add_child(art)

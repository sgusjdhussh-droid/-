extends Node
func _ready() -> void:
	var n := Node.new()
	print("has=", n.has_meta("nope"))
	var v = n.get_meta("nope", null)
	print("got=", v)
	n.queue_free()
	get_tree().quit()

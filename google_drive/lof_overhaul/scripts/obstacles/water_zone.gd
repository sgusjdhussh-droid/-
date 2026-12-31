extends Area3D
## V8 water: a box volume. Players inside swim: they float chest-deep, Jump swims up, the run
## speed drops, and an optional `flow` (m/s) pushes them like a river current.
## Only the player_controller reacts (enter_water / exit_water), so no RPCs are needed.

var size := Vector3(10.0, 3.0, 10.0)
var flow := Vector3.ZERO
var surface_y := 0.0           # world height of the water surface (set when added to the tree)


func _ready() -> void:
	collision_layer = 0
	collision_mask = 2            # GameConstants.LAYER_PLAYERS
	monitoring = true
	surface_y = global_position.y + size.y * 0.5
	var shape := CollisionShape3D.new()
	var box := BoxShape3D.new()
	box.size = size
	shape.shape = box
	add_child(shape)
	body_entered.connect(func(b: Node) -> void:
		if b.has_method("enter_water"):
			b.enter_water(self))
	body_exited.connect(func(b: Node) -> void:
		if b.has_method("exit_water"):
			b.exit_water(self))

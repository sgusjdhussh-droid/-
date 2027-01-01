extends ScrollContainer
## Preserve the native scroll gesture and inertia. Decorative wrappers and
## release-triggered buttons must not block the pointer's ancestor chain.

func _ready() -> void:
	scroll_deadzone = 12
	get_tree().node_added.connect(_on_node_added)
	_prepare_branch(self)

func _on_node_added(node: Node) -> void:
	if node is Control and is_ancestor_of(node):
		_prepare_control_by_id.call_deferred(node.get_instance_id())

func _prepare_control_by_id(instance_id: int) -> void:
	if is_instance_id_valid(instance_id):
		var node := instance_from_id(instance_id) as Node
		if node != null:
			_prepare_control(node)

func _prepare_branch(node: Node) -> void:
	for child in node.get_children():
		_prepare_control(child)
		if not child is ScrollContainer:
			_prepare_branch(child)

func _prepare_control(node: Node) -> void:
	if not is_instance_valid(node) or not node is Control:
		return
	var ancestor := node.get_parent()
	while ancestor != null and not ancestor is ScrollContainer:
		ancestor = ancestor.get_parent()
	if ancestor != self or node is ScrollContainer or node is ScrollBar:
		return
	# Inputs with their own drag gestures (text selection, sliders, color
	# picker) keep ownership. Ordinary cards and toggle buttons use release.
	if node is LineEdit or node is TextEdit or node is Slider or node is ColorPicker or node is ColorPickerButton:
		return
	if node is BaseButton:
		node.action_mode = BaseButton.ACTION_MODE_BUTTON_RELEASE
	if node.mouse_filter == Control.MOUSE_FILTER_STOP:
		node.mouse_filter = Control.MOUSE_FILTER_PASS

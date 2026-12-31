extends StyleBox
## A flat, cartoon "blocky hexagon" surface for the Classic setup sheet and the
## main-menu ghost buttons. Godot's StyleBoxFlat can only round corners, so this
## small StyleBox paints an elongated hexagon directly: flat top/bottom edges,
## pointed left/right ends. It scales to any button size and keeps crisp paint,
## unlike a stretching texture.
##
## The drop shadow is part of the same draw call (a second offset polygon), so
## buttons keep the printed, hard-shadow look used by the rest of the UI.

var fill_color := Color(0, 0, 0, 0)
var border_color := Color(1, 1, 1, 0.5)
var border_width := 2.0
## Horizontal length of the angled left/right ends. Clamped to the shortest
## side so tiny icon chips still read as hexagons instead of diamonds.
var corner := 18.0
var shadow_color := Color(0, 0, 0, 0)
var shadow_offset := Vector2.ZERO
## Optional inner top-edge highlight (subtle painted bevel).
var highlight_color := Color(0, 0, 0, 0)


func _draw(canvas_item: RID, rect: Rect2) -> void:
	if rect.size.x <= 0.0 or rect.size.y <= 0.0:
		return
	var points := _hex_points(rect)
	if shadow_color.a > 0.0 and (shadow_offset.x != 0.0 or shadow_offset.y != 0.0):
		var shadow_rect := Rect2(rect.position + shadow_offset, rect.size)
		RenderingServer.canvas_item_add_polygon(
			canvas_item, _hex_points(shadow_rect), PackedColorArray([shadow_color])
		)
	if fill_color.a > 0.0:
		RenderingServer.canvas_item_add_polygon(
			canvas_item, points, PackedColorArray([fill_color])
		)
	if highlight_color.a > 0.0 and rect.size.y > 20.0:
		var inset := maxf(2.0, border_width + 2.0)
		var top := _hex_points(rect.grow(-inset))
		var cols := PackedColorArray()
		var line := PackedVector2Array([top[0], top[1], top[2]])
		cols.resize(line.size())
		cols.fill(highlight_color)
		RenderingServer.canvas_item_add_polyline(
			canvas_item, line, cols, maxf(1.0, border_width * 0.6), true
		)
	if border_width > 0.0 and border_color.a > 0.0:
		var outline := points.duplicate()
		outline.append(points[0])
		var colors := PackedColorArray()
		colors.resize(outline.size())
		colors.fill(border_color)
		RenderingServer.canvas_item_add_polyline(
			canvas_item, outline, colors, border_width, true
		)


func _hex_points(rect: Rect2) -> PackedVector2Array:
	var c := minf(corner, minf(rect.size.x * 0.42, rect.size.y * 0.46))
	var mid := rect.position.y + rect.size.y * 0.5
	return PackedVector2Array([
		Vector2(rect.position.x + c, rect.position.y),
		Vector2(rect.end.x - c, rect.position.y),
		Vector2(rect.end.x, mid),
		Vector2(rect.end.x - c, rect.end.y),
		Vector2(rect.position.x + c, rect.end.y),
		Vector2(rect.position.x, mid),
	])

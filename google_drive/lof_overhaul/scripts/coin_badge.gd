extends PanelContainer
## Polished wallet badge used by the customisation economy.
## The visual is built from controls so it follows the cartoon theme and scales
## cleanly on every screen without another imported texture.

const Cartoon := preload("res://scripts/cartoon_ui.gd")
const UIKit := preload("res://scripts/ui_kit.gd")

var _amount: Label
var _coin_rect: TextureRect
var _coin_t := 0.0
var _coin_frame_i := 0

# One shared set of 12 AtlasTextures for every badge in the game. Building a
# fresh AtlasTexture per animation tick would allocate garbage on weak phones.
static var _frames: Array = []


static func _sheet_frames() -> Array:
	if not _frames.is_empty():
		return _frames
	var sheet := load("res://assets/ui/gameplay/coinsheet.png") as Texture2D
	if sheet == null:
		return _frames
	# coinsheet.png is 1344x756: two rows of six spin frames. Regions hug the
	# painted coin in each frame so the spin stays centred.
	var regions := [
		Rect2(44, 100, 222, 230), Rect2(292, 100, 207, 230), Rect2(535, 100, 165, 230),
		Rect2(766, 125, 54, 180), Rect2(891, 100, 155, 230), Rect2(1088, 100, 204, 230),
		Rect2(44, 51, 222, 230), Rect2(294, 51, 204, 230), Rect2(540, 51, 154, 230),
		Rect2(766, 82, 54, 165), Rect2(884, 51, 165, 230), Rect2(1088, 50, 210, 230),
	]
	for r in regions:
		var atlas := AtlasTexture.new()
		atlas.atlas = sheet
		atlas.region = r
		_frames.append(atlas)
	return _frames


func _init(value := 0, font_size := 26, compact := false) -> void:
	name = "CoinBadge"
	mouse_filter = Control.MOUSE_FILTER_IGNORE
	theme = Cartoon.theme()
	# The dark rounded chip read as a smudge over the purple board: the wallet
	# now just reads as a spinning coin next to the amount. The badge keeps its
	# own height and centres itself, so a tall menu header can never stretch it
	# and push the coin to the bottom edge of the old black box.
	size_flags_vertical = Control.SIZE_SHRINK_CENTER
	custom_minimum_size = Vector2(0, 48 if compact else 56)
	add_theme_stylebox_override("panel", StyleBoxEmpty.new())
	var row := UIKit.hbox(8 if compact else 10)
	row.alignment = BoxContainer.ALIGNMENT_CENTER
	row.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(row)
	var coin_size := 30 if compact else 36
	var coin_holder := Control.new()
	coin_holder.name = "CoinIcon"
	coin_holder.custom_minimum_size = Vector2(coin_size, coin_size)
	coin_holder.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	coin_holder.mouse_filter = Control.MOUSE_FILTER_IGNORE
	row.add_child(coin_holder)
	# New supplied coin art: the spin sprite sheet (coinsheet.png, 6x2 frames)
	# replaces the old vector coin glyph. Frames advance in _process.
	_coin_rect = TextureRect.new()
	_coin_rect.name = "CoinGlyph"
	_coin_rect.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	_coin_rect.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	_coin_rect.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	_coin_rect.mouse_filter = Control.MOUSE_FILTER_IGNORE
	_coin_rect.texture = _coin_frame(0)
	coin_holder.add_child(_coin_rect)
	_amount = Cartoon.label(str(value), 22 if compact else font_size, Cartoon.YELLOW, HORIZONTAL_ALIGNMENT_LEFT)
	_amount.name = "Amount"
	_amount.size_flags_vertical = Control.SIZE_SHRINK_CENTER
	row.add_child(_amount)
	set_value(value)


func _coin_frame(i: int) -> Texture2D:
	var frames := _sheet_frames()
	if frames.is_empty():
		return null
	return frames[posmod(i, frames.size())]


func _process(delta: float) -> void:
	if _coin_rect == null or not is_visible_in_tree():
		return
	_coin_t += delta
	if _coin_t >= 0.11:
		_coin_t = 0.0
		_coin_frame_i = (_coin_frame_i + 1) % 12
		_coin_rect.texture = _coin_frame(_coin_frame_i)


func set_value(value: int) -> void:
	if _amount == null:
		return
	_amount.text = str(maxi(0, value))
	tooltip_text = "%s: %s" % [GameManager.t("coins"), _amount.text]
	accessibility_name = tooltip_text

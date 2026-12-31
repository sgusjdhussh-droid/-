extends RefCounted
## V8 ranked ladder for the Classic tournament. Rank points (RP) are stored in SaveManager.
## 8 tiers, placement based gains and losses. Bronze can never go below 0 RP.

const TIERS := [
	{"key": "rank_bronze", "min": 0, "color": Color(0.80, 0.50, 0.25)},
	{"key": "rank_silver", "min": 100, "color": Color(0.78, 0.82, 0.88)},
	{"key": "rank_gold", "min": 250, "color": Color(1.0, 0.82, 0.25)},
	{"key": "rank_platinum", "min": 450, "color": Color(0.45, 0.90, 0.85)},
	{"key": "rank_diamond", "min": 700, "color": Color(0.45, 0.70, 1.0)},
	{"key": "rank_crown", "min": 1000, "color": Color(1.0, 0.45, 0.75)},
	{"key": "rank_ace", "min": 1400, "color": Color(0.80, 0.45, 1.0)},
	{"key": "rank_conqueror", "min": 2000, "color": Color(1.0, 0.35, 0.30)},
]


static func tier_index(points: int) -> int:
	var idx := 0
	for i in TIERS.size():
		if points >= int(TIERS[i]["min"]):
			idx = i
	return idx


static func icon(points: int) -> Texture2D:
	return icon_for_tier(tier_index(points))


static func icon_for_tier(idx: int) -> Texture2D:
	var path := "res://assets/ranks/rank_%d.png" % clampi(idx, 0, TIERS.size() - 1)
	return load(path) as Texture2D if ResourceLoader.exists(path) else null


## A badge picture control (empty control when the image is missing).
static func icon_rect(tier_idx: int, px: float) -> TextureRect:
	var tr := TextureRect.new()
	tr.texture = icon_for_tier(tier_idx)
	tr.custom_minimum_size = Vector2(px, px)
	tr.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	tr.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	tr.pivot_offset = Vector2(px, px) * 0.5
	tr.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return tr


static func tier_name(points: int) -> String:
	return GameManager.t(str(TIERS[tier_index(points)]["key"]))


static func tier_color(points: int) -> Color:
	return TIERS[tier_index(points)]["color"]


## RP needed for the next tier, or -1 at the top tier.
static func points_to_next(points: int) -> int:
	var idx := tier_index(points)
	if idx >= TIERS.size() - 1:
		return -1
	return int(TIERS[idx + 1]["min"]) - points


## Placement 1 = best. +40 for the champion down to -16 for last place (scaled by field size).
static func delta_for(placement: int, total: int) -> int:
	var f := float(clampi(placement, 1, total) - 1) / maxf(float(total - 1), 1.0)
	var d := int(round(lerpf(32.0, -16.0, f)))
	if placement == 1:
		d += 8
	return d


## Localised points value ("0 RP" / "0 نقطة رتبة"). Kept in one place so no
## Arabic screen ever falls back to the English abbreviation.
static func points_text(points: int) -> String:
	return GameManager.t("rank_points_value") % points


## Points still needed for the next tier, already localised. Empty at the top.
static func next_rank_text(points: int) -> String:
	var nxt := points_to_next(points)
	return GameManager.t("rank_top") if nxt < 0 else GameManager.t("rank_to_next") % nxt


static func summary_text() -> String:
	var pts: int = SaveManager.rank_points
	var nxt := points_to_next(pts)
	var tail := "" if nxt < 0 else "  (%s)" % (GameManager.t("rank_to_next") % nxt)
	return "%s — %s%s" % [tier_name(pts), points_text(pts), tail]


## Applies a finished tournament. Returns {old, new, delta, tier_up, tier_down}.
static func apply_result(placement: int, total: int) -> Dictionary:
	var old: int = SaveManager.rank_points
	var delta := delta_for(placement, total)
	var new_points := maxi(0, old + delta)
	SaveManager.rank_points = new_points
	SaveManager.classic_played += 1
	if placement == 1:
		SaveManager.classic_wins += 1
	SaveManager.save_profile()
	var oi := tier_index(old)
	var ni := tier_index(new_points)
	return {"old": old, "new": new_points, "delta": new_points - old, "tier_up": ni > oi, "tier_down": ni < oi}

extends RefCounted
## Shared visual language for the redesigned menu surfaces.
##
## Every colour, spacing step, type size, radius and shadow used by the main
## menu and the match-setup ("Classic") screen lives here (or in the Theme that
## CartoonUI builds) so both screens stay in sync and no screen hardcodes its
## own palette. Values follow the existing cartoon identity: saturated purple,
## warm cream, thick ink outlines and hard offset shadows.
##
## Usage: const T := preload("res://scripts/ui_tokens.gd")

# ---------------------------------------------------------------------------
# Palette

const INK := Color("#24113f")
const INK_SOFT := Color("#4b2f6e")
const INK_ON_CREAM := Color("#24113f")
const INK_ON_CREAM_MUTED := Color("#5a3a7c")

const PURPLE_DARK := Color("#2a154d")
const PURPLE_DEEP := Color("#3a1d66")
const PURPLE := Color("#6b3ab5")
const PURPLE_LIGHT := Color("#8a5bd0")
const PURPLE_PANEL := Color("#4e2a86")
const PURPLE_SHEET := Color(0.31, 0.16, 0.52, 0.96)

const CREAM := Color("#fff4de")
const CREAM_HOVER := Color("#fff9ec")
const CREAM_PRESSED := Color("#f1dfc0")
const CREAM_BORDER := Color("#3a1f63")
const CREAM_TEXT := INK_ON_CREAM
const CREAM_TEXT_MUTED := INK_ON_CREAM_MUTED

const LILAC := Color("#ddd0f2")
const LILAC_HOVER := Color("#eadffa")
const LILAC_PRESSED := Color("#c9b6e5")

const YELLOW := Color("#ffc828")
const YELLOW_HOVER := Color("#ffd95a")
const YELLOW_PRESSED := Color("#e8ae12")
const YELLOW_LIGHT := Color("#ffe589")

const PINK := Color("#f43f8e")
const PINK_LIGHT := Color("#ff74ae")

const WHITE_WARM := Color("#fffaf3")
const TEXT_ON_PURPLE := Color("#fff6e9")
const TEXT_MUTED_ON_PURPLE := Color("#dbcbef")
const TEXT_FAINT_ON_PURPLE := Color("#c7b3e2")
const SKY := Color("#42b8f5")

const SHADOW_COLOR := Color(0.08, 0.02, 0.16, 0.55)
const SHADOW_SOFT := Color(0.08, 0.02, 0.16, 0.32)
const OVERLAY_DIM := Color(0.05, 0.02, 0.12, 0.42)
const OVERLAY_DIM_STRONG := Color(0.05, 0.02, 0.12, 0.58)
const DIVIDER_ON_PURPLE := Color(1, 1, 1, 0.14)
const SHEET_FADE_END := Color(0.16, 0.08, 0.30, 0.82)

# Scrollbar: the grabber is deliberately bright because it is the main
# affordance that tells players the setup sheet continues below the fold.
const SCROLL_TRACK := Color(0.08, 0.03, 0.16, 0.45)
const SCROLL_GRABBER := Color(1, 0.82, 0.24, 0.86)
const SCROLL_GRABBER_HOVER := YELLOW_LIGHT
const SCROLL_GRABBER_PRESSED := CREAM

# ---------------------------------------------------------------------------
# Spacing scale (8 / 16 / 24 / 32)

const SPACE_XS := 4
const SPACE_S := 8
const SPACE_M := 16
const SPACE_L := 24
const SPACE_XL := 32

const PAGE_MARGIN_WIDE := 32
const PAGE_MARGIN_COMPACT := 12
const PLAY_PANEL_MAX_WIDTH := 960.0

# ---------------------------------------------------------------------------
# Type scale (small copy never drops below 14 px)

const FS_CAPTION := 14
const FS_BODY := 16
const FS_BODY_LARGE := 18
const FS_CARD_TITLE := 14
const FS_CARD_VALUE := 22
const FS_SECTION := 24
const FS_SCREEN_TITLE := 30
const FS_PRIMARY := 40
const FS_PRIMARY_COMPACT := 32
const FS_TITLE_COMPACT := 24
const FS_PLAY := 44

# ---------------------------------------------------------------------------
# Shape / elevation

const RADIUS_SMALL := 12
const RADIUS_CARD := 18
const RADIUS_PANEL := 28
const RADIUS_PILL := 999
const BORDER_THIN := 2
const BORDER_MEDIUM := 3
const BORDER_THICK := 4
const BORDER_HEAVY := 5
const SHADOW_BUTTON := 5
const SHADOW_CARD := 4
const SHADOW_PANEL := 10

# ---------------------------------------------------------------------------
# Motion (short, cheap UI tweens; disabled by reduced-motion)

const DUR_FAST := 0.12
const DUR_HOVER := 0.16
const DUR_ENTER := 0.42
const STAGGER := 0.045

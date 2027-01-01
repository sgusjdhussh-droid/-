extends Node
## Round flow. The HOST (peer 1, or the local game in practice mode) is the
## single source of truth for: state, timer, eliminations, ranks, winner, pushes.
## Clients mirror the state through "authority" RPCs and only send requests.

const GameConstants := preload("res://scripts/game_constants.gd")
const PlayerScene := preload("res://scenes/player_character.tscn")
const PropsLib := preload("res://scripts/props.gd")
const PowerupsScript := preload("res://scripts/powerups.gd")
const AccessoriesLib := preload("res://scripts/accessories.gd")
const THROW_RELEASE_DELAY := GameConstants.THROW_TOTAL_TIME   # 2x faster wind-up + release; matches ContenderAnimator.THROW_TOTAL

enum State { WAITING, COUNTDOWN, PLAYING, ENDED }

signal state_changed(state: int)
signal timer_updated(remaining: float)
signal player_eliminated(peer_id: int, player_name: String, alive_count: int)
signal round_ended(results: Array, headline: String)
signal announce(text: String, duration: float)
signal local_player_eliminated
signal players_changed
signal knockout_scored(killer_id: int, victim_id: int, killer_name: String, victim_name: String)
signal disguise_changed(peer_id: int, prop_id: int)

@export var countdown_time := 2.4
@export var ready_timeout := 8.0

var state: int = State.WAITING
var round_duration: float = GameConstants.ROUND_DURATION
var elapsed := 0.0
var remaining: float = GameConstants.ROUND_DURATION
var countdown_left := 0.0
var practice := false
var powerups: Node            # floor power-ups (scripts/powerups.gd)
var is_host := true

var players: Dictionary = {}     # id -> player node
var _peer_by_instance: Dictionary = {}  # instance id -> peer id (O(1) contact lookup)
var alive: Dictionary = {}       # id -> bool
var ranks: Dictionary = {}       # id -> int
var falls: Dictionary = {}       # id -> int (practice)
var local_player: Node = null
var arena: Node3D = null

var _ready_peers: Dictionary = {}
var _ready_wait := 0.0
var _time_sync_accum := 0.0
var _pending_elims: Array = []
var _last_push_time: Dictionary = {}
var _last_body_bump_time: Dictionary = {} # sorted player-pair key -> host elapsed time
var stats: Dictionary = {}       # id -> {attacks,hits,grabs,escapes,dodges,kos}  (host-authoritative)
var _grabs: Dictionary = {}      # attacker id -> {"target": int, "t": float}
var _escape_attempts: Dictionary = {} # target id -> {"count": int, "last": float}
var _last_hit_by: Dictionary = {}  # victim id -> {"by": int, "time": float}
var _ended := false
var _cd_phase := 0

# Game mode / teams / hide and seek
var mode: int = GameConstants.MODE_FFA
var cfg: Dictionary = {}
var team_of: Dictionary = {}       # id -> team index
var hs_props: Dictionary = {}      # hider id -> prop id (host decides, everybody mirrors)
var hs_prop_changed_at: Dictionary = {} # hider id -> authoritative match elapsed time
var _hs_hugs: Dictionary = {}      # hider id -> {"seeker": id, "t": float}
var _hs_seek_announced := false
var bot_count := 0
var bot_difficulty := GameManager.BOT_DIFFICULTY_MEDIUM
var _spawn_group_totals: Dictionary = {} # group -> participant count, used to spread starts around every map

# Story Mode Boss tracking
var is_boss_mode := false
var boss_target_kos := 0
var boss_peer_id := -1
var human_peer_id := -1
var human_boss_kos := 0

# Knockout mode. The HOST is the only writer; clients mirror host snapshots (never increment locally).
var ko_kos: Dictionary = {}        # id -> validated knockouts
var ko_falls: Dictionary = {}      # id -> times knocked out / fallen
var ko_last_ms: Dictionary = {}    # id -> host time (ms) of the latest knockout, -1 = none yet
var ko_seq := 0                    # host: number of validated knockout events so far
var _ko_applied_seq := 0           # last event number applied on this peer (makes mirroring idempotent)
var _ko_respawn_at: Dictionary = {}    # host: id -> elapsed time when the respawn happens
var _ko_protect_until: Dictionary = {} # host: id -> elapsed time until hits are ignored

# Host-driven arena modifiers. Clients only mirror the selected modifier via RPC.
enum ArenaEvent { NONE, LOW_GRAVITY, SPEED_SURGE, SLIPPERY_FLOOR, DASH_FRENZY, TILE_TREMOR }
var current_event: int = ArenaEvent.NONE
var event_remaining := 0.0
var _event_cycle_timer := 16.0
var _last_event := ArenaEvent.NONE
var _sd_active := false           # Sudden Death: the outer floor tiers / tiles start to crumble in the last quarter
var _sd_timer := 0.0
var _sd_loose_guard := 2          # never drop the last few crumbling tiles: the round must stay playable
# Race mode (Classic tournament). Host-side state.
var race_finished: Dictionary = {}     # id -> elapsed seconds when the finish line was crossed
var race_cp: Dictionary = {}           # id -> index of the last checkpoint reached (-1 = start)
var _race_respawn_until: Dictionary = {} # id -> ignore duplicate fall reports until this host time
var _race_announced := false
var _race_sync_accum := 0.0
# Trampoline is a parkour race with safe recovery, not a timed KO scoreboard.
var trampoline_finished: Dictionary = {} # id -> elapsed seconds at the summit
var trampoline_cp: Dictionary = {}       # id -> last reached recovery checkpoint
var _trampoline_respawn_until: Dictionary = {}
# Hide-and-seek falls recover to the correct role spawn; a catch still eliminates.
var _hs_respawn_until: Dictionary = {}
var _vanish_timer := 3.0                # vanishing-floor map: seconds until the next forced collapse

var _sd_pieces: Array[Node] = []  # cached arena_crumble_tiles list; rebuilt once per round
var _sd_scanned := false
var _last_timer_secs: int = -1    # timer_updated is only emitted when the displayed value changes
var _last_timer_flash: int = -1
var _music_accum := 1.0           # music intensity is recomputed at 4 Hz (1.0 forces an immediate first pass)


func setup(arena_node: Node3D) -> void:
	arena = arena_node
	cfg = GameManager.get_match_config()
	mode = int(cfg.get("mode", GameConstants.MODE_FFA))
	bot_count = int(cfg.get("bots", 0))
	bot_difficulty = GameManager.sanitize_bot_difficulty(int(cfg.get("bot_difficulty", GameManager.BOT_DIFFICULTY_MEDIUM)))
	cfg["bot_difficulty"] = bot_difficulty
	practice = GameManager.practice_mode and mode == GameConstants.MODE_FFA
	SaveManager.begin_match_progression()
	if GameManager.classic_session() and int(cfg.get("classic_stage", 0)) == 0:
		GameManager.begin_classic_progression()
	is_host = multiplayer.is_server()
	# round_time is authoritative for every mode.  Defaults still differ by mode,
	# but solo practice, teams, Hide and Seek and both respawn modes are all
	# configurable through the same validated path.
	round_duration = clampf(float(cfg.get("round_time", GameConstants.default_round_time(mode))),
		GameConstants.MIN_ROUND_TIME, GameConstants.MAX_ROUND_TIME)
	remaining = round_duration
	_build_teams()
	_spawn_all()
	
	# === Story Mode Boss Mode Activation ===
	is_boss_mode = false
	boss_target_kos = 0
	boss_peer_id = -1
	human_peer_id = -1
	human_boss_kos = 0
	
	if cfg.has("story") and cfg.story and cfg.has("boss") and cfg.boss != "" and cfg.has("target_kos") and int(cfg.target_kos) > 0 and bot_count == 1:
		# Valid Story Mode boss configuration: activate boss mode
		is_boss_mode = true
		boss_target_kos = int(cfg.target_kos)
		
		# Identify the human and boss instances from the player registry
		for id in players:
			var p = players[id]
			if not p.is_bot and id == 1:  # Human player (peer 1 in non-online)
				human_peer_id = id
			if p.is_bot:
				boss_peer_id = id  # The single configured boss bot
	powerups = PowerupsScript.new()
	powerups.name = "PowerUps"          # same node path on every peer (needed for the RPCs)
	add_child(powerups)
	powerups.setup(self)
	if mode == GameConstants.MODE_HIDE and is_host:
		_hs_assign_props()
	if NetworkManager.online:
		NetworkManager.player_left.connect(_on_player_left)
	if is_host:
		_ready_peers[1] = true
		if not NetworkManager.online:
			_begin_countdown()
	else:
		_announce_client_ready()
	state_changed.emit(state)
	if practice:
		announce.emit(GameManager.t("practice_tip"), 4.0)
	if GameManager.classic_session():
		announce.emit(GameManager.classic_stage_title(), 3.5)
		GameManager.classic_info = {}
		if int(cfg.get("classic_stage", 0)) == 0 and NetworkManager.online and not NetworkManager.is_host:
			GameManager.classic_rank_done = false      # a new tournament starts: rank points count again


## Same result on every peer: humans come from the lobby snapshot, bots from the host's config.
func _build_teams() -> void:
	team_of.clear()
	var ids: Array = NetworkManager.get_sorted_ids() if NetworkManager.online else [1]
	for id in ids:
		var info: Dictionary = NetworkManager.get_player_info(int(id))
		var tm := int(info.get("team", 0))
		if not NetworkManager.online:
			tm = int(cfg.get("solo_team", 0))
		team_of[int(id)] = clampi(tm, 0, 3)
	var bt: Array = cfg.get("bot_teams", [])
	for b in bot_count:
		team_of[100 + b] = clampi(int(bt[b]) if b < bt.size() else 0, 0, 3)


func is_team_mode() -> bool:
	return GameConstants.uses_teams(mode)


## Brawler rules are explicit and shared by local input, host validation and
## body contact. Hide keeps only its catch/hug action; Race/Swim stays non-combat.
## Trampoline keeps its existing combat, but a fall now recovers safely instead
## of removing the player from the parkour race.
func is_combat_allowed() -> bool:
	return mode != GameConstants.MODE_HIDE and mode != GameConstants.MODE_RACE


func is_knockout() -> bool:
	return mode == GameConstants.MODE_KNOCKOUT


## Only Knockout uses the KO score/respawn loop. Trampoline has its own safe
## parkour recovery and first-to-the-summit result; Hide has role spawns.
func is_respawn_score_mode() -> bool:
	return mode == GameConstants.MODE_KNOCKOUT


func is_trampoline_race() -> bool:
	return mode == GameConstants.MODE_TRAMPOLINE


func hider_team() -> int:
	return int(cfg.get("hider_team", 0))


func role_of(id: int) -> int:
	if mode != GameConstants.MODE_HIDE:
		return GameConstants.HS_ROLE_NONE
	return GameConstants.HS_ROLE_HIDER if int(team_of.get(id, 0)) == hider_team() else GameConstants.HS_ROLE_SEEKER


## Seekers cannot move while the hiders run and hide.
func is_locked(p: Node) -> bool:
	return mode == GameConstants.MODE_HIDE and state == State.PLAYING and elapsed < GameConstants.HS_HIDE_TIME and int(p.role) == GameConstants.HS_ROLE_SEEKER


func hide_time_left() -> float:
	if mode != GameConstants.MODE_HIDE or state != State.PLAYING:
		return 0.0
	return maxf(GameConstants.HS_HIDE_TIME - elapsed, 0.0)


func _announce_client_ready() -> void:
	# Give the host a moment to finish loading its own arena.
	await get_tree().create_timer(0.4).timeout
	if is_inside_tree() and NetworkManager.online:
		_rpc_client_ready.rpc_id(1)


func t(key: String) -> String:
	return GameManager.t(key)


# ---------------------------------------------------------------------------
# Spawning

func _spawn_all() -> void:
	if arena != null and arena.has_method("reset_spawn_plan"):
		arena.reset_spawn_plan()
	var ids: Array = []
	if NetworkManager.online:
		ids = NetworkManager.get_sorted_ids()
	elif not bool(cfg.get("menu_background", false)):
		ids = [1]
	var counters := [0, 0]
	# Tournament spectators (already eliminated humans) get no character; they watch with the orbit camera.
	var spectators: Array = cfg.get("classic_out", []) if NetworkManager.online else []
	# Count each spawn group before creating anybody. Arena.get_spawn_point uses
	# this to distribute a two-player duel just as evenly as a twelve-player lobby.
	_spawn_group_totals = {0: 0, 1: 0}
	for spawn_id in ids:
		if spectators.has(int(spawn_id)):
			continue
		var spawn_group := 1 if role_of(int(spawn_id)) == GameConstants.HS_ROLE_SEEKER else 0
		_spawn_group_totals[spawn_group] = int(_spawn_group_totals[spawn_group]) + 1
	for b in bot_count:
		var bot_group := 1 if role_of(100 + b) == GameConstants.HS_ROLE_SEEKER else 0
		_spawn_group_totals[bot_group] = int(_spawn_group_totals[bot_group]) + 1
	if spectators.has(multiplayer.get_unique_id() if NetworkManager.online else 1):
		_announce_spectator.call_deferred()
	for id in ids:
		if spectators.has(int(id)):
			continue
		var info: Dictionary = NetworkManager.get_player_info(int(id))
		var name_text := str(info.get("name", "Player"))
		var color := int(info.get("color", 0))
		var hat := str(info.get("hat", ""))
		var detail := int(info.get("detail", -1))
		var detail_custom := Color.html(str(info.get("detail_custom", "f20d99")))
		detail_custom.a = 1.0
		if not NetworkManager.online:
			name_text = SaveManager.player_name
			color = SaveManager.color_index
			hat = SaveManager.equipped_hat
			detail = SaveManager.detail_color_index
			detail_custom = SaveManager.custom_detail_color
		var grp := 1 if role_of(int(id)) == GameConstants.HS_ROLE_SEEKER else 0
		_spawn_player(int(id), name_text, color, false, counters[grp], grp, hat, detail, detail_custom)
		counters[grp] += 1
	for b in bot_count:
		var bid := 100 + b
		var bgrp := 1 if role_of(bid) == GameConstants.HS_ROLE_SEEKER else 0
		var base_color := SaveManager.color_index
		var bot_hats: Array = AccessoriesLib.ids()
		var bot_hat: String = str(bot_hats[(b * 3 + 1) % bot_hats.size()]) if b % 2 == 0 else ""
		_spawn_player(bid, "Bot %d" % (b + 1), (base_color + 1 + b * 2) % GameConstants.color_count(), true, counters[bgrp], bgrp, bot_hat)
		counters[bgrp] += 1
	players_changed.emit()


func _announce_spectator() -> void:
	await get_tree().create_timer(0.6).timeout
	if is_inside_tree():
		local_player_eliminated.emit()


func _spawn_player(id: int, pname: String, color: int, bot: bool, spawn_index: int, group := 0, hat := "", detail := -1, detail_custom := Color(0.95, 0.30, 0.85)) -> void:
	var p := PlayerScene.instantiate()
	var tm := int(team_of.get(id, 0))
	if is_team_mode() and mode == GameConstants.MODE_TEAMS:
		color = GameConstants.team_color_index(tm)     # team colour on the whole character
	p.setup(id, pname, color, bot, detail, bot_difficulty if bot else GameManager.BOT_DIFFICULTY_MEDIUM, detail_custom, cfg.boss if bot and cfg.has("boss") and cfg.boss != "" and bot_count == 1 else "")
	p.hat_id = hat
	p.set_team_info(tm, mode == GameConstants.MODE_TEAMS, role_of(id))
	p.round_manager = self
	arena.get_node("Players").add_child(p)
	# The crowd budget depends on the round's bot count, so it can only be
	# resolved once the body is inside the tree and knows its manager. Applies
	# to AI bodies only.
	p.apply_bot_budget()
	var group_total := maxi(1, int(_spawn_group_totals.get(group, 1)))
	var sp: Vector3 = arena.get_spawn_point(spawn_index, group, group_total)
	p.global_position = sp
	var spawn_facing: Vector3 = arena.get_spawn_facing(sp) if arena.has_method("get_spawn_facing") else -sp
	if has_method("respawn_facing_for"):
		spawn_facing = respawn_facing_for(p, sp)
	p.face_direction(spawn_facing)
	players[id] = p
	_peer_by_instance[p.get_instance_id()] = id
	alive[id] = true
	falls[id] = 0
	stats[id] = {"attacks": 0, "hits": 0, "grabs": 0, "escapes": 0, "dodges": 0, "kos": 0}
	ko_kos[id] = 0
	ko_falls[id] = 0
	ko_last_ms[id] = -1
	if p.is_local:
		local_player = p


# ---------------------------------------------------------------------------
# Main loop

func _process(delta: float) -> void:
	match state:
		State.WAITING:
			if is_host and NetworkManager.online:
				_ready_wait += delta
				if _all_clients_ready() or _ready_wait > ready_timeout:
					_begin_countdown()
		State.COUNTDOWN:
			countdown_left -= delta
			_update_countdown_phase()
			if is_host and countdown_left <= 0.0:
				_begin_playing()
		State.PLAYING:
			elapsed += delta
			if mode == GameConstants.MODE_HIDE:
				remaining = maxf(round_duration - maxf(elapsed - GameConstants.HS_HIDE_TIME, 0.0), 0.0)
				if not _hs_seek_announced and elapsed >= GameConstants.HS_HIDE_TIME:
					_hs_seek_announced = true
					announce.emit(t("hs_seekers_go"), 1.8)
					AudioManager.play_ui("go", 0.0)
			else:
				remaining = maxf(round_duration - elapsed, 0.0)
			# Emit only when the displayed value changes: whole-second ticks, plus the
			# blink phase while the timer is in the <=10s red-flash window (HUD derives
			# text and color entirely from the received `remaining`).
			var timer_secs := int(ceil(remaining))
			var timer_flash := (int(remaining * 2.0) % 2) if remaining <= 10.0 else -1
			if timer_secs != _last_timer_secs or timer_flash != _last_timer_flash:
				_last_timer_secs = timer_secs
				_last_timer_flash = timer_flash
				timer_updated.emit(remaining)
			_music_accum += delta
			if _music_accum >= 0.25:
				_music_accum = 0.0
				_update_music_intensity()
			if is_host:
				_host_check_falls()
				_process_grabs(delta)
				_process_hugs(delta)
				_process_pending_elims()
				_ko_process_respawns()
				if mode == GameConstants.MODE_RACE:
					_race_tick()
				elif mode == GameConstants.MODE_TRAMPOLINE:
					_trampoline_tick()
				elif bool(_map_info().get("vanish", false)):
					_vanish_tick(delta)
				else:
					_process_arena_events(delta)
					_process_sudden_death(delta)
				if NetworkManager.online and (mode == GameConstants.MODE_RACE or mode == GameConstants.MODE_TRAMPOLINE):
					_race_sync_accum += delta
					if _race_sync_accum >= 0.25:
						_race_sync_accum = 0.0
						_rpc_race_snapshot.rpc(_race_snapshot())
				if NetworkManager.online:
					_time_sync_accum += delta
					if _time_sync_accum >= 0.5:
						_time_sync_accum = 0.0
						_rpc_time_sync.rpc(elapsed)
				if remaining <= 0.0:
					_end_round("time_up")
			elif current_event != ArenaEvent.NONE:
				event_remaining = maxf(0.0, event_remaining - delta)
		_:
			pass


# ---------------------------------------------------------------------------
# Arena events — short, readable gameplay twists. The host selects and broadcasts
# the event; movement modifiers are applied locally by each authoritative player.

## Last 25 % of a classic / team round on a "shrinkable" map: the floor really gives way, so the
## safe area shrinks and the survivors are forced together instead of waiting out the clock.
## Two kinds of pieces cooperate, and both use the same host-authority flow:
##   * arena_layer.gd  - whole floor tiers (outermost first, one per tick);
##   * falling_tile.gd - single crumbling tiles (up to 3 per tick, farthest first).
## Maps that cannot shrink simply never announce it (see "shrinkable" in map_builder.gd).
## Layered music: calm -> tension (last 30 s or <= 4 players left) -> chaos (Sudden Death). Runs on every peer.
func _update_music_intensity() -> void:
	if mode == GameConstants.MODE_HIDE:
		AudioManager.set_music_intensity(1 if remaining < 20.0 else 0)
		return
	var level := 0
	if remaining < 30.0 or (not is_respawn_score_mode() and players.size() > 4 and _count_alive() <= 4):
		level = 1
	if _sd_active or (remaining < 10.0 and not is_respawn_score_mode()):
		level = 2
	AudioManager.set_music_intensity(level)


func _exit_tree() -> void:
	Engine.time_scale = 1.0              # never leave a hit-stop running when the round scene goes away
	AudioManager.set_music_intensity(0)


func _process_sudden_death(delta: float) -> void:
	if mode == GameConstants.MODE_HIDE or is_respawn_score_mode():
		return
	if not bool(_map_info().get("shrinkable", false)):
		return
	if remaining > round_duration * 0.20:
		return
	if not _sd_scanned:
		_sd_scanned = true
		for node in get_tree().get_nodes_in_group("arena_crumble_tiles"):
			if node.has_method("can_be_event_triggered"):
				_sd_pieces.append(node)
	var pieces: Array[Node] = []
	for p in _sd_pieces:
		if is_instance_valid(p) and p.can_be_event_triggered():
			pieces.append(p)
	_sd_pieces = pieces  # drop freed/dropped tiles so later ticks stay cheap
	if pieces.is_empty():
		return
	if not _sd_active:
		_sd_active = true
		_sd_timer = 2.0
		_sd_loose_guard = maxi(2, int(round(_count_loose(pieces) * 0.30)))
		announce.emit(t("sudden_death"), 1.8)
		AudioManager.play("alarm", 0.0, -3.0)
		if NetworkManager.online:
			_rpc_sudden_death.rpc()
		return
	_sd_timer -= delta
	if _sd_timer > 0.0:
		return
	_sd_timer = [3.2, 2.8, 2.5][GameConstants.player_band(players.size())]
	# Whole floor tiers go first, one per tick: that is the big, readable "the arena just got smaller".
	var tier: Node = _next_tier(pieces)
	if tier != null:
		_collapse_piece(tier)
		return
	var loose := _loose_pieces(pieces)
	if loose.size() <= _sd_loose_guard:
		return
	loose.sort_custom(func(a, b) -> bool: return _piece_rank(a) > _piece_rank(b))
	var collapse_count := mini(loose.size(), 1 + GameConstants.player_band(players.size()))
	for i in collapse_count:
		_collapse_piece(loose[i])


## True on maps that can actually shrink (used by the HUD/tests).
func sudden_death_supported() -> bool:
	return bool(_map_info().get("shrinkable", false))


func _map_info() -> Dictionary:
	if arena == null or not is_instance_valid(arena):
		return {}
	var info: Variant = arena.get("map_info")
	return info if info is Dictionary else {}


## Higher rank = collapses first. Floor tiers return ~1e9 so they always beat single tiles.
func _piece_rank(piece: Node) -> float:
	if piece.has_method("collapse_rank"):
		return float(piece.call("collapse_rank"))
	return piece.global_position.length_squared()


func _is_tier(piece: Node) -> bool:
	return piece.has_method("collapse_rank")


func _next_tier(pieces: Array) -> Node:
	var best: Node = null
	var best_rank := -1.0
	for piece in pieces:
		if not _is_tier(piece):
			continue
		var rank := _piece_rank(piece)
		if rank > best_rank:
			best_rank = rank
			best = piece
	return best


func _loose_pieces(pieces: Array) -> Array:
	var out: Array = []
	for piece in pieces:
		if not _is_tier(piece):
			out.append(piece)
	return out


func _count_loose(pieces: Array) -> int:
	return _loose_pieces(pieces).size()


func _collapse_piece(piece: Node) -> void:
	piece.trigger()
	if NetworkManager.online:
		piece._rpc_trigger.rpc()


@rpc("authority", "call_remote", "reliable")
func _rpc_sudden_death() -> void:
	_sd_active = true
	announce.emit(t("sudden_death"), 1.8)
	AudioManager.play("alarm", 0.0, -3.0)


func _process_arena_events(delta: float) -> void:
	if mode == GameConstants.MODE_HIDE:
		return
	if current_event != ArenaEvent.NONE:
		event_remaining = maxf(0.0, event_remaining - delta)
		if event_remaining <= 0.0:
			_set_arena_event(ArenaEvent.NONE, 0.0)
			_event_cycle_timer = _adaptive_event_interval()
		return
	_event_cycle_timer -= delta
	if _event_cycle_timer <= 0.0:
		_start_random_arena_event()


func _adaptive_event_interval() -> float:
	# Population scaling is centralized in GameConstants and shared by offline
	# and LAN matches. A global event is an accent, never the default state.
	var progress := clampf(elapsed / maxf(round_duration, 1.0), 0.0, 1.0)
	var total_players := maxi(players.size(), GameConstants.MIN_PLAYERS)
	var survivor_ratio := float(_count_alive()) / float(maxi(players.size(), 1))
	return GameConstants.arena_event_interval(total_players, progress, survivor_ratio)


func _start_random_arena_event() -> void:
	var choices := [ArenaEvent.LOW_GRAVITY, ArenaEvent.SPEED_SURGE, ArenaEvent.SLIPPERY_FLOOR, ArenaEvent.DASH_FRENZY]
	# Tile tremors only make sense on maps that actually contain crumble tiles.
	if not get_tree().get_nodes_in_group("arena_crumble_tiles").is_empty():
		choices.append(ArenaEvent.TILE_TREMOR)
	if choices.has(_last_event) and choices.size() > 1:
		choices.erase(_last_event)
	var chosen: int = choices[randi() % choices.size()]
	_last_event = chosen
	_set_arena_event(chosen, GameConstants.arena_event_duration(players.size()))
	if chosen == ArenaEvent.TILE_TREMOR:
		_trigger_tile_tremor()


func _trigger_tile_tremor() -> void:
	# The host selects a small random subset; each tile uses its own reliable
	# authority RPC so every peer observes the exact same collapse sequence.
	if not is_host:
		return
	var candidates: Array[Node] = []
	for node in get_tree().get_nodes_in_group("arena_crumble_tiles"):
		if node.has_method("can_be_event_triggered") and node.can_be_event_triggered():
			candidates.append(node)
	if candidates.is_empty():
		return
	candidates.shuffle()
	var trigger_count := GameConstants.tile_tremor_count(players.size(), candidates.size())
	for i in trigger_count:
		var tile: Node = candidates[i]
		# RPC is call_remote, so the host must trigger its local copy explicitly.
		# Otherwise only clients see the selected tiles collapse.
		tile.trigger()
		if NetworkManager.online:
			tile._rpc_trigger.rpc()


func _set_arena_event(event_id: int, duration: float) -> void:
	_apply_arena_event(event_id, duration)
	if NetworkManager.online:
		_rpc_set_arena_event.rpc(event_id, duration)


@rpc("authority", "call_remote", "reliable")
func _rpc_set_arena_event(event_id: int, duration: float) -> void:
	_apply_arena_event(event_id, duration)


func _apply_arena_event(event_id: int, duration: float) -> void:
	# Clamp network-provided values so malformed packets cannot create invalid state.
	current_event = clampi(event_id, ArenaEvent.NONE, ArenaEvent.TILE_TREMOR)
	event_remaining = clampf(duration, 0.0, 30.0)
	match current_event:
		ArenaEvent.LOW_GRAVITY:
			announce.emit(t("event_low_gravity"), 2.5)
		ArenaEvent.SPEED_SURGE:
			announce.emit(t("event_speed_surge"), 2.5)
		ArenaEvent.SLIPPERY_FLOOR:
			announce.emit(t("event_slippery"), 2.5)
		ArenaEvent.DASH_FRENZY:
			announce.emit(t("event_dash_frenzy"), 2.5)
		ArenaEvent.TILE_TREMOR:
			announce.emit(t("event_tile_tremor"), 2.8)
		_:
			pass


func _all_clients_ready() -> bool:
	for id in NetworkManager.players.keys():
		if not _ready_peers.has(id):
			return false
	return true


func _update_countdown_phase() -> void:
	if _cd_phase == 0:
		_cd_phase = 1
		announce.emit(t("ready_txt"), 1.1)
		AudioManager.play_ui("countdown", 0.0)
	elif _cd_phase == 1 and countdown_left <= countdown_time * 0.5:
		_cd_phase = 2
		announce.emit(t("set_txt"), 1.1)
		AudioManager.play_ui("countdown", 0.0, 2.0)


# ---------------------------------------------------------------------------
# State transitions (host) + mirrored application (everyone)

func _begin_countdown() -> void:
	if state != State.WAITING:
		return
	_apply_state(State.COUNTDOWN)
	if NetworkManager.online:
		_rpc_set_state.rpc(State.COUNTDOWN)


func _begin_playing() -> void:
	if state != State.COUNTDOWN:
		return
	_apply_state(State.PLAYING)
	if NetworkManager.online:
		_rpc_set_state.rpc(State.PLAYING)
		if mode == GameConstants.MODE_RACE or mode == GameConstants.MODE_TRAMPOLINE:
			_rpc_race_snapshot.rpc(_race_snapshot())


func _apply_state(new_state: int) -> void:
	state = new_state
	if new_state != State.PLAYING:
		AudioManager.set_music_intensity(0)
	match new_state:
		State.COUNTDOWN:
			countdown_left = countdown_time
			_cd_phase = 0
		State.PLAYING:
			elapsed = 0.0
			remaining = round_duration
			# A RoundManager can be reused for a rematch. Never carry a previous
			# race's winner, checkpoint or fall guard into the new round.
			race_finished.clear()
			race_cp.clear()
			trampoline_finished.clear()
			trampoline_cp.clear()
			_race_respawn_until.clear()
			_trampoline_respawn_until.clear()
			_hs_respawn_until.clear()
			_race_announced = false
			_race_sync_accum = 0.0
			# Start the arena-event clock from the actual PLAYING transition,
			# not from scene construction (loading/countdown time must not consume it).
			_event_cycle_timer = _adaptive_event_interval()
			_last_event = ArenaEvent.NONE
			_sd_active = false
			_sd_pieces.clear()
			_sd_scanned = false
			_last_timer_secs = -1
			_last_timer_flash = -1
			_music_accum = 1.0
			if is_host:
				_set_arena_event(ArenaEvent.NONE, 0.0)
			else:
				_apply_arena_event(ArenaEvent.NONE, 0.0)
			if mode == GameConstants.MODE_HIDE and local_player != null:
				announce.emit(t("hs_hide_now") if int(local_player.role) == GameConstants.HS_ROLE_HIDER else t("hs_blindfold"), 2.5)
			else:
				announce.emit(t("go"), 1.0)
			AudioManager.play_ui("go", 0.0)
		_:
			pass
	state_changed.emit(state)


@rpc("authority", "call_remote", "reliable")
func _rpc_set_state(new_state: int) -> void:
	_apply_state(new_state)


@rpc("authority", "call_remote", "unreliable_ordered")
func _rpc_time_sync(host_elapsed: float) -> void:
	if state != State.PLAYING:
		return
	if absf(host_elapsed - elapsed) > 0.3:
		elapsed = host_elapsed
	else:
		elapsed = lerpf(elapsed, host_elapsed, 0.25)


@rpc("any_peer", "call_remote", "reliable")
func _rpc_client_ready() -> void:
	if not multiplayer.is_server():
		return
	var sender := multiplayer.get_remote_sender_id()
	_ready_peers[sender] = true
	if mode == GameConstants.MODE_HIDE:
		_rpc_hs_props.rpc_id(sender, hs_props, hs_prop_changed_at)
	# Late joiner (slow load): bring them up to date.
	if state != State.WAITING:
		_rpc_set_state.rpc_id(sender, state)
		if state == State.PLAYING:
			_rpc_time_sync.rpc_id(sender, elapsed)
		if is_respawn_score_mode():
			_rpc_ko_snapshot.rpc_id(sender, ko_seq, _ko_snapshot())
		if mode == GameConstants.MODE_RACE or mode == GameConstants.MODE_TRAMPOLINE:
			_rpc_race_snapshot.rpc_id(sender, _race_snapshot())


# ---------------------------------------------------------------------------
# Falls / eliminations

## Called by the authority of a player when it drops below the fall height.
func report_fall(p: Node) -> void:
	if practice:
		_on_practice_fall(p)
		return
	if is_host:
		_queue_elimination(p.peer_id)
	else:
		_rpc_report_fall.rpc_id(1, p.peer_id)


@rpc("any_peer", "call_remote", "reliable")
func _rpc_report_fall(id: int) -> void:
	if not multiplayer.is_server():
		return
	var sender := multiplayer.get_remote_sender_id()
	if sender != id or not players.has(id):
		return # you may only report your own fall
	var p: Node = players[id]
	# Validate against the host's copy (tolerant: the puppet lags a little).
	if p.global_position.y > GameConstants.FALL_Y + 8.0:
		return
	_queue_elimination(id)


## Host backup: catches players whose fall report got lost.
func _host_check_falls() -> void:
	for id in players.keys():
		# Race/parkour participants stay in the recovery loop even if a stale
		# alive flag was left false by an older packet. Caught/eliminated players
		# in the other modes remain out of play.
		if not bool(alive.get(id, false)) and mode != GameConstants.MODE_RACE and mode != GameConstants.MODE_TRAMPOLINE:
			continue
		var p: Node = players.get(id)
		if p != null and p.global_position.y < GameConstants.FALL_Y - 1.5:
			_queue_elimination(int(id))


func _queue_elimination(id: int) -> void:
	if mode == GameConstants.MODE_HIDE:
		if state == State.PLAYING and players.has(id) and bool(alive.get(id, false)):
			_hs_respawn(id)        # a fall is a recovery, not a catch/elimination
		return
	if mode == GameConstants.MODE_TRAMPOLINE:
		if state == State.PLAYING and players.has(id):
			_trampoline_respawn(id) # parkour recovery; never a KO or elimination
		return
	if mode == GameConstants.MODE_RACE:
		if state == State.PLAYING and players.has(id):
			# Even a already-finished player must not fall through the world while
			# other qualifiers are still racing. Their recorded finish time stays.
			_race_respawn(id)      # a fall only costs time: back to the last checkpoint
		return
	if state != State.PLAYING or not bool(alive.get(id, false)):
		return
	if _pending_elims.has(id):
		return
	if is_respawn_score_mode() and elapsed < float(_ko_protect_until.get(id, -1.0)) - GameConstants.KO_SPAWN_PROTECT + GameConstants.KO_FALL_GRACE:
		return # stale fall report from before the respawn
	_pending_elims.append(id)


## Eliminations are processed once per frame so simultaneous falls share a rank.
func _process_pending_elims() -> void:
	if _pending_elims.is_empty():
		return
	if is_respawn_score_mode():
		_ko_process_pending()
		return
	var alive_count := _count_alive()
	var batch: Array = _pending_elims.duplicate()
	_pending_elims.clear()
	var rank := alive_count
	if batch.size() >= alive_count:
		rank = 1 # everybody left fell together: shared first place (draw)
	for id in batch:
		_eliminate(int(id), rank)
		if NetworkManager.online:
			_rpc_eliminate.rpc(int(id), rank)
	_check_end()


@rpc("authority", "call_remote", "reliable")
func _rpc_eliminate(id: int, rank: int) -> void:
	_eliminate(id, rank)


func _eliminate(id: int, rank: int) -> void:
	if not bool(alive.get(id, false)):
		return
	alive[id] = false
	ranks[id] = rank
	for aid in _grabs.keys():
		if aid == id or int(_grabs[aid]["target"]) == id:
			_release_grab(int(aid))
	if is_host and _last_hit_by.has(id):
		var lh: Dictionary = _last_hit_by[id]
		if Time.get_ticks_msec() / 1000.0 - float(lh["time"]) <= GameConstants.KO_CREDIT_WINDOW and stats.has(int(lh["by"])):
			var kst: Dictionary = stats[int(lh["by"])]
			kst["kos"] = int(kst["kos"]) + 1
	var p: Node = players.get(id)
	var pname := "?"
	if p != null:
		pname = p.player_name
		if mode == GameConstants.MODE_HIDE:
			if arena != null:
				arena.spawn_splash(p.global_position + Vector3(0, 0.3, 0))
			p.become_puddle()
		else:
			if arena != null and arena.has_method("spawn_poof"):
				arena.spawn_poof(p.last_position + Vector3(0, 1, 0))
			if arena != null and arena.has_method("spawn_hazard_burst"):
				arena.spawn_hazard_burst(p.last_position)
			p.eliminate()
		if p.is_local:
			local_player_eliminated.emit()
	if p != null:
		AudioManager.play_character_3d("fall", (p as Node3D).global_position)
	else:
		AudioManager.play_character("fall", 0.05)
	player_eliminated.emit(id, pname, _count_alive())
	players_changed.emit()


func _count_alive() -> int:
	var n := 0
	for id in alive.keys():
		if alive[id]:
			n += 1
	return n


func _check_end() -> void:
	if practice or _ended or mode == GameConstants.MODE_RACE or mode == GameConstants.MODE_TRAMPOLINE:
		return
	# === Story Mode Boss Target Check (must come first, overrides all other conditions) ===
	if is_boss_mode and boss_target_kos > 0 and human_boss_kos >= boss_target_kos:
		_end_round("boss_target_reached")
		return
	if mode == GameConstants.MODE_HIDE:
		var hiders := _count_alive_role(GameConstants.HS_ROLE_HIDER)
		var seekers := _count_alive_role(GameConstants.HS_ROLE_SEEKER)
		if hiders == 0:
			_end_round("seekers_win")
		elif seekers == 0:
			_end_round("hiders_win")
		return
	if is_respawn_score_mode():
		_ko_check_end()
		return
	if mode == GameConstants.MODE_TEAMS:
		var teams_alive := _alive_teams()
		if teams_alive.size() <= 1:
			_end_round("team_win" if teams_alive.size() == 1 else "draw")
		return
	var n := _count_alive()
	if players.size() >= 2 and n <= 1:
		_end_round("last_standing")
	elif n == 0:
		_end_round("draw")


func _count_alive_role(r: int) -> int:
	var n := 0
	for id in alive.keys():
		if bool(alive[id]) and role_of(int(id)) == r:
			n += 1
	return n


func _alive_teams() -> Array:
	var out: Array = []
	for id in alive.keys():
		if bool(alive[id]):
			var tm := int(team_of.get(int(id), 0))
			if not out.has(tm):
				out.append(tm)
	return out


func _on_practice_fall(p: Node) -> void:
	var id: int = p.peer_id
	falls[id] = int(falls.get(id, 0)) + 1
	if arena != null:
		arena.spawn_poof(p.last_position + Vector3(0, 1, 0))
		if arena.has_method("spawn_hazard_burst"):
			arena.spawn_hazard_burst(p.last_position)
	p.eliminate()
	if p != null:
		AudioManager.play_character_3d("fall", (p as Node3D).global_position)
	else:
		AudioManager.play_character("fall", 0.05)
	if p.is_local:
		announce.emit(t("you_fell"), 1.5)
	player_eliminated.emit(id, p.player_name, _count_alive())
	await get_tree().create_timer(1.6).timeout
	if not is_inside_tree() or not is_instance_valid(p):
		return
	if state == State.PLAYING or state == State.COUNTDOWN:
		var sp: Vector3 = arena.get_spawn_point(randi() % 8)
		p.respawn(sp)
		players_changed.emit()


# ---------------------------------------------------------------------------
# Hide-and-seek fall recovery

func _hs_respawn(id: int) -> void:
	if not is_host or not players.has(id) or arena == null:
		return
	if elapsed < float(_hs_respawn_until.get(id, -1.0)):
		return
	_hs_respawn_until[id] = elapsed + GameConstants.FALL_RESPAWN_GUARD
	var group := 1 if role_of(id) == GameConstants.HS_ROLE_SEEKER else 0
	var groups: Array = arena.map_info.get("spawn_groups", [])
	var list: Array = groups[clampi(group, 0, maxi(0, groups.size() - 1))] if not groups.is_empty() else []
	var pos := Vector3(0, 0.6, 0)
	if not list.is_empty():
		pos = arena.get_spawn_point(int(id) % list.size(), group, list.size())
	else:
		pos = arena.get_spawn_point(int(id), group, 1)
	falls[id] = int(falls.get(id, 0)) + 1
	_apply_hs_respawn(id, pos)
	if NetworkManager.online:
		_rpc_hs_respawn.rpc(id, pos)


func _apply_hs_respawn(id: int, pos: Vector3) -> void:
	var p: Node = players.get(id)
	if p == null or not is_instance_valid(p):
		return
	for aid in _grabs.keys():
		if int(aid) == id or int(_grabs[aid]["target"]) == id:
			_release_grab(int(aid))
	_hs_hugs.erase(id)
	for hid in _hs_hugs.keys():
		if int((_hs_hugs[hid] as Dictionary).get("seeker", -1)) == id:
			_hs_hugs.erase(hid)
	_pending_elims.erase(id)
	_last_hit_by.erase(id)
	alive[id] = true
	p.respawn(pos)
	# respawn() intentionally clears transient visual state. Restore the hider's
	# authoritative disguise so the recovery does not accidentally reveal them
	# or leave the replicated prop dictionary and the visible body disagreeing.
	if role_of(id) == GameConstants.HS_ROLE_HIDER and hs_props.has(id):
		p.set_disguise(int(hs_props[id]))
	players_changed.emit()


@rpc("authority", "call_remote", "reliable")
func _rpc_hs_respawn(id: int, pos: Vector3) -> void:
	if multiplayer.is_server():
		return
	_apply_hs_respawn(id, pos)


# ---------------------------------------------------------------------------
# Rubber arm validation (host authoritative)
# Clients only REQUEST an attack (mode + the target they aimed at). The host re-checks
# state, cooldown, distance, line of sight and dodge frames, then decides the outcome.
# One request can hit at most one target, and the server cooldown caps the request rate,
# so a hit can never be registered twice.

func are_enemies(a_id: int, b_id: int) -> bool:
	if a_id == b_id or not is_combat_allowed():
		return false
	if mode == GameConstants.MODE_FFA or mode == GameConstants.MODE_KNOCKOUT or mode == GameConstants.MODE_TRAMPOLINE:
		return true
	return int(team_of.get(a_id, 0)) != int(team_of.get(b_id, 0))   # no friendly fire in team modes


## Body collision requests carry only the target id. The host derives every
## physical value from replicated roots/velocities and the shared constants.
func request_body_bump(pusher: Node, target: Node) -> void:
	if pusher == null or target == null:
		return
	if is_host:
		_server_body_bump(int(pusher.peer_id), int(target.peer_id))
	elif NetworkManager.online and pusher.is_multiplayer_authority():
		_rpc_request_body_bump.rpc_id(1, int(target.peer_id))


@rpc("any_peer", "call_remote", "reliable")
func _rpc_request_body_bump(target_id: int) -> void:
	if multiplayer.is_server():
		_server_body_bump(multiplayer.get_remote_sender_id(), target_id)


func _motion_velocity(p: Node) -> Vector3:
	if not NetworkManager.online or p.is_multiplayer_authority():
		return p.velocity
	return p.get("_net_vel") as Vector3


## Host-authoritative light frontal shoulder displacement. Forged contact
## packets are harmless because mode, life, teams, held/respawn state, roots,
## line of sight, velocity, facing, approach direction and pair cooldown are all
## revalidated.
func _server_body_bump(pusher_id: int, target_id: int) -> void:
	if state != State.PLAYING or not is_combat_allowed():
		return
	if pusher_id == target_id or not players.has(pusher_id) or not players.has(target_id):
		return
	if not bool(alive.get(pusher_id, false)) or not bool(alive.get(target_id, false)):
		return
	if not are_enemies(pusher_id, target_id):
		return
	if _is_held(pusher_id) or _is_held(target_id) or _grabs.has(pusher_id) or _grabs.has(target_id):
		return
	if is_respawn_score_mode() and (elapsed < float(_ko_protect_until.get(pusher_id, -1.0)) \
			or elapsed < float(_ko_protect_until.get(target_id, -1.0))):
		return
	var a: Node = players[pusher_id]
	var b: Node = players[target_id]
	if absf(b.global_position.y - a.global_position.y) > GameConstants.BODY_BUMP_HEIGHT:
		return
	var flat: Vector3 = b.global_position - a.global_position
	flat.y = 0.0
	var gap: float = flat.length()
	if gap < 0.001 or gap > GameConstants.BODY_BUMP_RANGE:
		return
	var direction: Vector3 = flat / gap
	var motion: Vector3 = _motion_velocity(a)
	if not NetworkManager.online or a.is_multiplayer_authority():
		var contact_velocity: Vector3 = a.get("_body_contact_velocity")
		if not contact_velocity.is_zero_approx():
			motion = contact_velocity
	motion.y = 0.0
	if motion.length() < GameConstants.BODY_BUMP_MIN_SPEED:
		return
	if motion.dot(direction) < GameConstants.BODY_BUMP_MIN_APPROACH:
		return
	var facing := Vector3(-sin(float(a.facing_yaw)), 0.0, -cos(float(a.facing_yaw)))
	if facing.dot(direction) < GameConstants.BODY_BUMP_MIN_FORWARD_DOT:
		return
	if not _clear_line(a, b):
		return
	var pair_key := "%d:%d" % [mini(pusher_id, target_id), maxi(pusher_id, target_id)]
	if elapsed - float(_last_body_bump_time.get(pair_key, -10.0)) < GameConstants.BODY_BUMP_COOLDOWN:
		return
	_last_body_bump_time[pair_key] = elapsed
	_last_hit_by[target_id] = {"by": pusher_id, "time": Time.get_ticks_msec() / 1000.0}
	_deliver_body_bump(pusher_id, target_id, direction * GameConstants.BODY_BUMP_FORCE + Vector3.UP * GameConstants.BODY_BUMP_LIFT)


func request_arm(attacker: Node, arm_mode: int, target_id: int, dir: Vector3, charge := 0.5) -> void:
	if is_host:
		_server_arm(attacker.peer_id, arm_mode, target_id, dir, charge)
	else:
		_rpc_request_arm.rpc_id(1, arm_mode, target_id, dir, charge)


@rpc("any_peer", "call_remote", "reliable")
func _rpc_request_arm(arm_mode: int, target_id: int, dir: Vector3, charge: float) -> void:
	if not multiplayer.is_server():
		return
	_server_arm(multiplayer.get_remote_sender_id(), arm_mode, target_id, dir, charge)


## Backwards compatible entry (used by the automated net test): a medium punch request.
func request_push(pusher: Node, target: Node, dir: Vector3) -> void:
	request_arm(pusher, GameConstants.ARM_MODE_PUNCH, target.peer_id, dir, 0.5)


func _server_push(pusher_id: int, target_id: int, dir: Vector3) -> void:
	_server_arm(pusher_id, GameConstants.ARM_MODE_PUNCH, target_id, dir, 0.5)


## The host recomputes range, force and cooldown from the (clamped) charge.
func _server_arm(attacker_id: int, arm_mode: int, target_id: int, dir: Vector3, charge: float) -> void:
	if state != State.PLAYING or not players.has(attacker_id) or not is_combat_allowed():
		return
	if arm_mode != GameConstants.ARM_MODE_PUNCH and arm_mode != GameConstants.ARM_MODE_GRAB:
		return
	if is_nan(charge) or is_inf(charge) or is_nan(dir.x) or is_nan(dir.y) or is_nan(dir.z) \
			or is_inf(dir.x) or is_inf(dir.y) or is_inf(dir.z):
		return
	charge = clampf(charge, 0.0, 1.0)
	if not bool(alive.get(attacker_id, false)):
		return
	var now := Time.get_ticks_msec() / 1000.0
	var cd := GameConstants.arm_server_cooldown(arm_mode, charge)
	# A punch while carrying is a throw, not a new arm attack. It can only
	# affect the victim in this attacker's own active grab.
	if _grabs.has(attacker_id):
		var held: Dictionary = _grabs[attacker_id]
		var held_id := int(held["target"])
		if bool(held.get("throwing", false)) or arm_mode != GameConstants.ARM_MODE_PUNCH or target_id != held_id or int(held["phase"]) != 1:
			return
		if not bool(alive.get(held_id, false)) or not players.has(held_id):
			_release_grab(attacker_id)
			return
		_last_push_time[attacker_id] = now
		var throw_stats: Dictionary = stats[attacker_id]
		throw_stats["attacks"] = int(throw_stats["attacks"]) + 1
		var throw_dir := Vector3(dir.x, 0.0, dir.z)
		if throw_dir.length() < 0.01:
			var holder: Node = players[attacker_id]
			throw_dir = Vector3(-sin(holder.facing_yaw), 0.0, -cos(holder.facing_yaw))
		throw_dir = throw_dir.normalized()
		held["throwing"] = true
		held["throw_time"] = THROW_RELEASE_DELAY
		held["throw_dir"] = throw_dir
		held["throw_charge"] = charge
		return
	if now - float(_last_push_time.get(attacker_id, -10.0)) < cd:
		return # server-side cooldown: spamming requests can never create extra hits
	_last_push_time[attacker_id] = now
	var st: Dictionary = stats[attacker_id]
	st["attacks"] = int(st["attacks"]) + 1          # every validated attempt counts once
	if target_id == 0 or target_id == attacker_id or not players.has(target_id):
		return                                       # a miss: cooldown consumed, stat counted
	if not bool(alive.get(target_id, false)) or not are_enemies(attacker_id, target_id):
		return
	if _is_held(target_id):
		return                                       # one grab per victim at a time
	if is_respawn_score_mode() and elapsed < float(_ko_protect_until.get(target_id, -1.0)):
		return                                       # freshly respawned: cannot be hit yet
	var a: Node = players[attacker_id]
	var b: Node = players[target_id]
	var flat: Vector3 = b.global_position - a.global_position
	flat.y = 0.0
	var rng := GameConstants.arm_range(arm_mode, charge)
	if absf(b.global_position.y - a.global_position.y) > GameConstants.ARM_VERTICAL_REACH:
		return                                       # do not connect across different heights
	# Validate against physics roots on both peers; visual animation transforms
	# (including run-cycle Z motion) are deliberately excluded.
	var surface_distance := maxf(GameConstants.combat_ground_distance(a, b) - GameConstants.ARM_TARGET_RADIUS, 0.0)
	if surface_distance > rng + GameConstants.ARM_LENIENCE:
		return                                       # too far apart even allowing for network lag
	var requested_dir := Vector3(dir.x, 0.0, dir.z)
	if requested_dir.length() < 0.01 or (flat.length() > 0.01 and requested_dir.normalized().dot(flat.normalized()) < 0.15):
		return                                       # target is outside the submitted attack cone
	if not _clear_line(a, b):
		return                                       # arms do not pass through walls
	# Dash frames: animation removed, movement-core only.
	if arm_mode == GameConstants.ARM_MODE_PUNCH:
		st["hits"] = int(st["hits"]) + 1
		_last_hit_by[target_id] = {"by": attacker_id, "time": now}
		var d := Vector3(dir.x, 0.0, dir.z)
		if d.length() < 0.01:
			d = flat
		if d.length() < 0.01:
			d = Vector3(1, 0, 0)
		d = d.normalized()
		# The impulse is defined by the host from the charge: weak tap = small push, held = strong push.
		var fist: float = float(powerups.consume_fist(attacker_id)) if powerups != null else 1.0
		_deliver_push(target_id, (d * GameConstants.punch_force(charge) + Vector3.UP * GameConstants.punch_lift(charge)) * fist, GameConstants.PUNCH_FORCE * fist, GameConstants.PUNCH_LIFT * fist)
	else:
		st["hits"] = int(st["hits"]) + 1
		st["grabs"] = int(st["grabs"]) + 1
		_last_hit_by[target_id] = {"by": attacker_id, "time": now}
		_grabs[attacker_id] = {"target": target_id, "t": 0.0, "phase": 0, "throwing": false}
		_broadcast_grab(attacker_id, target_id, true, 0)


func _clear_line(a: Node3D, b: Node3D) -> bool:
	if arena == null:
		return true
	var space := arena.get_world_3d().direct_space_state
	if space == null:
		return true
	# Sample the target capsule at several heights instead of only chest level.
	# A clear arm path to any part of the body is a valid contact.
	for height in [0.2, 0.8, 1.4]:
		var offset := Vector3(0, height, 0)
		var q := PhysicsRayQueryParameters3D.create(a.global_position + offset, b.global_position + offset, GameConstants.LAYER_WORLD)
		if space.intersect_ray(q).is_empty():
			return true
	return false


func _is_held(target_id: int) -> bool:
	for k in _grabs.keys():
		if int(_grabs[k]["target"]) == target_id:
			return true
	return false


## Host: advance every grab. Phase 0 = pull the victim in (max 1.3 s), phase 1 = victim hangs in the
## holder's hands for 2 s and is dropped afterwards. Ends early on death / breaking away.
func _process_grabs(delta: float) -> void:
	if _grabs.is_empty():
		return
	for aid in _grabs.keys():
		var g: Dictionary = _grabs[aid]
		var tid: int = int(g["target"])
		g["t"] = float(g["t"]) + delta
		var a: Node = players.get(aid)
		var b: Node = players.get(tid)
		var end := false
		if a == null or b == null or not bool(alive.get(aid, false)) or not bool(alive.get(tid, false)):
			end = true
		elif bool(g.get("throwing", false)):
			g["throw_time"] = maxf(0.0, float(g.get("throw_time", 0.0)) - delta)
			if float(g["throw_time"]) <= 0.0:
				var throw_dir: Vector3 = g.get("throw_dir", Vector3.ZERO)
				var charge := clampf(float(g.get("throw_charge", 0.0)), 0.0, 1.0)
				var throw_impulse := throw_dir * GameConstants.punch_force(charge) + Vector3.UP * GameConstants.punch_lift(charge)
				throw_impulse += a.velocity * 0.35
				var throw_stats: Dictionary = stats.get(int(aid), {})
				if not throw_stats.is_empty():
					throw_stats["hits"] = int(throw_stats["hits"]) + 1
				_last_hit_by[tid] = {"by": int(aid), "time": Time.get_ticks_msec() / 1000.0}
				_release_grab(int(aid))
				_deliver_push(tid, throw_impulse * 1.5, GameConstants.PUNCH_FORCE * 1.5, GameConstants.PUNCH_LIFT * 1.5)
				continue
		elif int(g["phase"]) == 0:
			var flat: Vector3 = b.global_position - a.global_position
			flat.y = 0.0
			var dist := flat.length()
			if float(g["t"]) >= GameConstants.GRAB_PULL_MAX_TIME:
				end = true      # the pull failed
			elif dist <= GameConstants.GRAB_HOLD_DISTANCE:
				g["phase"] = 1  # pulled in: lift the victim into the hands
				g["t"] = 0.0
				_broadcast_grab(int(aid), tid, true, 1)
			elif dist > GameConstants.GRAB_RANGE + 2.2:
				end = true      # the target broke away by running
		else:
			if float(g["t"]) >= GameConstants.GRAB_HANG_TIME:
				end = true      # two seconds are over: drop
		if end:
			_release_grab(int(aid))


func _release_grab(attacker_id: int) -> void:
	if not _grabs.has(attacker_id):
		return
	var tid: int = int(_grabs[attacker_id]["target"])
	_grabs.erase(attacker_id)
	_escape_attempts.erase(tid)
	_broadcast_grab(attacker_id, tid, false, 0)


func _broadcast_grab(attacker_id: int, target_id: int, on: bool, phase: int) -> void:
	_apply_grab(attacker_id, target_id, on, phase)
	if NetworkManager.online:
		_rpc_grab_state.rpc(attacker_id, target_id, on, phase)


@rpc("authority", "call_remote", "reliable")
func _rpc_grab_state(attacker_id: int, target_id: int, on: bool, phase: int) -> void:
	_apply_grab(attacker_id, target_id, on, phase)


func _apply_grab(attacker_id: int, target_id: int, on: bool, phase: int) -> void:
	var a: Node = players.get(attacker_id)
	var b: Node = players.get(target_id)
	if a != null and is_instance_valid(a):
		a.set_grab_links(target_id if on else 0, a.grabbed_by, phase)
	if b != null and is_instance_valid(b):
		b.set_grab_links(b.grabbing_id, attacker_id if on else 0, phase)


## Escape input from the held player's authority. Jump/dash can break the pull;
## five punch taps in the escape window break either pull or carry phase.
func request_escape(p: Node, instant := true) -> void:
	if is_host:
		_server_escape(p.peer_id, instant)
	else:
		_rpc_request_escape.rpc_id(1, instant)


@rpc("any_peer", "call_remote", "reliable")
func _rpc_request_escape(instant: bool) -> void:
	if not multiplayer.is_server():
		return
	_server_escape(multiplayer.get_remote_sender_id(), instant)


func _server_escape(target_id: int, instant := true) -> void:
	for aid in _grabs.keys():
		if int(_grabs[aid]["target"]) != target_id:
			continue
		var phase := int(_grabs[aid]["phase"])
		if instant:
			if phase == 0: # retain the existing jump/dash escape during the pull
				_count_grab_escape(target_id)
				_release_grab(int(aid))
			return
		var now := Time.get_ticks_msec() / 1000.0
		var attempt: Dictionary = _escape_attempts.get(target_id, {"count": 0, "last": -10.0})
		var elapsed_since_last := now - float(attempt["last"])
		if elapsed_since_last > GameConstants.GRAB_ESCAPE_WINDOW:
			attempt["count"] = 0
		elif elapsed_since_last < GameConstants.GRAB_ESCAPE_MIN_INTERVAL:
			return # ignore duplicate/implausibly rapid RPCs
		attempt["count"] = int(attempt["count"]) + 1
		attempt["last"] = now
		_escape_attempts[target_id] = attempt
		if int(attempt["count"]) >= GameConstants.GRAB_ESCAPE_PRESSES:
			_count_grab_escape(target_id)
			_release_grab(int(aid))
		return


func _count_grab_escape(target_id: int) -> void:
	var st: Dictionary = stats.get(target_id, {})
	if not st.is_empty():
		st["escapes"] = int(st["escapes"]) + 1


func _deliver_body_bump(pusher_id: int, target_id: int, impulse: Vector3) -> void:
	if NetworkManager.online:
		_rpc_apply_shoulder_contact.rpc(pusher_id, target_id, impulse)
	else:
		_apply_shoulder_contact_local(pusher_id, target_id, impulse)


@rpc("authority", "call_local", "reliable")
func _rpc_apply_shoulder_contact(pusher_id: int, target_id: int, impulse: Vector3) -> void:
	_apply_shoulder_contact_local(pusher_id, target_id, impulse)


func _apply_shoulder_contact_local(pusher_id: int, target_id: int, impulse: Vector3) -> void:
	var pusher: Node = players.get(pusher_id)
	var target: Node = players.get(target_id)
	if pusher != null:
		pusher.apply_shoulder_contact(impulse, true)
	if target != null:
		target.apply_shoulder_contact(impulse, false)
		if target.is_multiplayer_authority():
			target.apply_body_bump(impulse)


@rpc("authority", "call_remote", "reliable")
func _rpc_apply_body_bump(target_id: int, impulse: Vector3) -> void:
	var target: Node = players.get(target_id)
	if target != null and target.is_multiplayer_authority():
		target.apply_body_bump(impulse)
		target.apply_shoulder_contact(impulse, false)


func _deliver_push(target_id: int, impulse: Vector3, max_horizontal := 22.0, max_upward := 8.0) -> void:
	var b: Node = players[target_id]
	var auth := b.get_multiplayer_authority()
	if auth == multiplayer.get_unique_id():
		b.apply_knockback(impulse, max_horizontal, max_upward)
	elif NetworkManager.online:
		_rpc_apply_push.rpc_id(auth, target_id, impulse, max_horizontal, max_upward)


@rpc("authority", "call_remote", "reliable")
func _rpc_apply_push(target_id: int, impulse: Vector3, max_horizontal := 22.0, max_upward := 8.0) -> void:
	var b: Node = players.get(target_id)
	if b != null and b.is_multiplayer_authority():
		b.apply_knockback(impulse, max_horizontal, max_upward)


# ---------------------------------------------------------------------------
# Hide and seek (host authoritative): disguises, catching, hug + melt

func _hs_assign_props() -> void:
	var pool: Array = []
	for i in PropsLib.PROP_COUNT:
		pool.append(i)
	pool.shuffle()
	var n := 0
	hs_props.clear()
	hs_prop_changed_at.clear()
	for id in players.keys():
		if role_of(int(id)) == GameConstants.HS_ROLE_HIDER:
			hs_props[int(id)] = int(pool[n % pool.size()])     # unique while props are left (18 types)
			# The first deliberate choice is available as soon as play begins.
			hs_prop_changed_at[int(id)] = -GameConstants.HS_DISGUISE_COOLDOWN
			n += 1
	_hs_apply_props()


func _hs_apply_props() -> void:
	for id in hs_props.keys():
		var p: Node = players.get(int(id))
		if p != null and is_instance_valid(p) and p.is_alive:
			p.set_disguise(int(hs_props[id]))


@rpc("authority", "call_remote", "reliable")
func _rpc_hs_props(props: Dictionary, changed_at: Dictionary = {}) -> void:
	hs_props = props.duplicate()
	hs_prop_changed_at = changed_at.duplicate()
	_hs_apply_props()


## Seconds until this hider may choose another disguise.  The host timestamp is
## mirrored with the prop change, so the button and server validation agree.
func disguise_cooldown_left(id: int) -> float:
	if mode != GameConstants.MODE_HIDE or role_of(id) != GameConstants.HS_ROLE_HIDER:
		return INF
	return maxf(GameConstants.HS_DISGUISE_COOLDOWN - (elapsed - float(hs_prop_changed_at.get(id, -GameConstants.HS_DISGUISE_COOLDOWN))), 0.0)


func request_disguise(hider: Node, prop_id: int) -> void:
	if hider == null or not is_instance_valid(hider):
		return
	if is_host:
		_server_choose_disguise(int(hider.peer_id), prop_id)
	elif NetworkManager.online and hider.is_multiplayer_authority():
		_rpc_request_disguise.rpc_id(1, prop_id)


@rpc("any_peer", "call_remote", "reliable")
func _rpc_request_disguise(prop_id: int) -> void:
	if multiplayer.is_server():
		_server_choose_disguise(multiplayer.get_remote_sender_id(), prop_id)


func _server_choose_disguise(id: int, prop_id: int) -> void:
	# Never trust a client-supplied role, player id, timer, or prop range.
	if mode != GameConstants.MODE_HIDE or state != State.PLAYING or _ended:
		return
	if prop_id < 0 or prop_id >= PropsLib.PROP_COUNT:
		return
	if role_of(id) != GameConstants.HS_ROLE_HIDER or not bool(alive.get(id, false)):
		return
	if not players.has(id) or disguise_cooldown_left(id) > 0.001:
		return
	hs_props[id] = prop_id
	hs_prop_changed_at[id] = elapsed
	_apply_hs_prop(id, prop_id)
	if NetworkManager.online:
		_rpc_hs_prop_changed.rpc(id, prop_id, elapsed)


func _apply_hs_prop(id: int, prop_id: int) -> void:
	var p: Node = players.get(id)
	if p != null and is_instance_valid(p) and p.is_alive:
		p.set_disguise(prop_id)
	disguise_changed.emit(id, prop_id)


@rpc("authority", "call_remote", "reliable")
func _rpc_hs_prop_changed(id: int, prop_id: int, changed_at: float) -> void:
	if prop_id < 0 or prop_id >= PropsLib.PROP_COUNT:
		return
	hs_props[id] = prop_id
	hs_prop_changed_at[id] = changed_at
	_apply_hs_prop(id, prop_id)


func request_catch(seeker: Node, target_id: int) -> void:
	if is_host:
		_server_catch(seeker.peer_id, target_id)
	else:
		_rpc_request_catch.rpc_id(1, target_id)


@rpc("any_peer", "call_remote", "reliable")
func _rpc_request_catch(target_id: int) -> void:
	if not multiplayer.is_server():
		return
	_server_catch(multiplayer.get_remote_sender_id(), target_id)


func _server_catch(seeker_id: int, target_id: int) -> void:
	if mode != GameConstants.MODE_HIDE or state != State.PLAYING or _ended:
		return
	if elapsed < GameConstants.HS_HIDE_TIME:
		return                                           # seekers are still blindfolded
	if not players.has(seeker_id) or not players.has(target_id) or seeker_id == target_id:
		return
	if role_of(seeker_id) != GameConstants.HS_ROLE_SEEKER or role_of(target_id) != GameConstants.HS_ROLE_HIDER:
		return
	if not bool(alive.get(seeker_id, false)) or not bool(alive.get(target_id, false)):
		return
	if _hs_hugs.has(target_id) or _hs_is_hugging(seeker_id):
		return                                           # no repeated captures while the animation plays
	var now := Time.get_ticks_msec() / 1000.0
	if now - float(_last_push_time.get(seeker_id, -10.0)) < GameConstants.HS_CATCH_COOLDOWN * 0.7:
		return
	_last_push_time[seeker_id] = now
	var st: Dictionary = stats[seeker_id]
	st["attacks"] = int(st["attacks"]) + 1
	var a: Node = players[seeker_id]
	var b: Node = players[target_id]
	var flat: Vector3 = b.global_position - a.global_position
	flat.y = 0.0
	if flat.length() > GameConstants.HS_CATCH_RANGE + GameConstants.ARM_LENIENCE:
		return
	if not _clear_line(a, b):
		return
	st["hits"] = int(st["hits"]) + 1
	st["kos"] = int(st["kos"]) + 1
	# Snapshot survival on the authority when the catch is validated; clients
	# consume this replicated result value instead of their local elapsed clock.
	stats[target_id]["hide_seconds"] = maxi(0, int(minf(elapsed, round_duration)))
	_hs_hugs[target_id] = {"seeker": seeker_id, "t": 0.0}
	_apply_hug(seeker_id, target_id, GameConstants.HS_HUG_TIME)
	if NetworkManager.online:
		_rpc_hs_hug.rpc(seeker_id, target_id, GameConstants.HS_HUG_TIME)


func _hs_is_hugging(seeker_id: int) -> bool:
	for k in _hs_hugs.keys():
		if int(_hs_hugs[k]["seeker"]) == seeker_id:
			return true
	return false


@rpc("authority", "call_remote", "reliable")
func _rpc_hs_hug(seeker_id: int, hider_id: int, duration: float) -> void:
	_apply_hug(seeker_id, hider_id, duration)


## Runs on every peer: seeker raises the arms and hugs, the hider is revealed and melts.
func _apply_hug(seeker_id: int, hider_id: int, duration: float) -> void:
	var s_node: Node = players.get(seeker_id)
	var h_node: Node = players.get(hider_id)
	if s_node == null or h_node == null or not is_instance_valid(s_node) or not is_instance_valid(h_node):
		return
	s_node.begin_hug_seeker(hider_id, duration)
	h_node.begin_hug_victim(seeker_id, duration)
	AudioManager.play_character("push", 0.1, 0.0)
	announce.emit(t("hs_found") % h_node.player_name, 1.6)


## Host: when the hug is over the hider is out (a puddle stays behind).
func _process_hugs(delta: float) -> void:
	if _hs_hugs.is_empty():
		return
	for hid in _hs_hugs.keys():
		var h: Dictionary = _hs_hugs[hid]
		h["t"] = float(h["t"]) + delta
		if float(h["t"]) >= GameConstants.HS_HUG_TIME:
			_hs_hugs.erase(hid)
			if bool(alive.get(hid, false)):
				var rank := _count_alive()
				_eliminate(int(hid), rank)
				if NetworkManager.online:
					_rpc_eliminate.rpc(int(hid), rank)
				_check_end()


# ---------------------------------------------------------------------------
# Knockout mode (host authoritative)
# A fall is reported by the player's authority (or caught by the host backup check), queued, and
# validated once per frame here. The host alone decides who gets credit (last validated punch / grab
# within KO_CREDIT_WINDOW), bumps the score and broadcasts one reliable event with a full snapshot.
# Clients only mirror that snapshot; they have no RPC with which to add points.

func _ko_attribute(victim: int) -> int:
	if not _last_hit_by.has(victim):
		return 0
	var lh: Dictionary = _last_hit_by[victim]
	var by := int(lh["by"])
	if by == victim or not players.has(by):
		return 0
	if Time.get_ticks_msec() / 1000.0 - float(lh["time"]) > GameConstants.KO_CREDIT_WINDOW:
		return 0
	return by


## Host: handles every fall queued this frame. Victims are processed in id order, each at most
## once (the alive flag flips immediately), so simultaneous falls are all counted exactly once.
func _ko_process_pending() -> void:
	var batch: Array = _pending_elims.duplicate()
	_pending_elims.clear()
	batch.sort()
	for id in batch:
		_ko_register(int(id))
	_check_end()


func _ko_register(victim: int) -> void:
	if not is_host or state != State.PLAYING or _ended:
		return
	if not players.has(victim) or not bool(alive.get(victim, false)):
		return                                       # duplicate / stale report: ignored
	var killer := _ko_attribute(victim)
	_last_hit_by.erase(victim)                       # a hit can be credited only once
	alive[victim] = false
	ko_falls[victim] = int(ko_falls.get(victim, 0)) + 1
	if killer != 0:
		ko_kos[killer] = int(ko_kos.get(killer, 0)) + 1
		ko_last_ms[killer] = int(elapsed * 1000.0)
		if stats.has(killer):
			stats[killer]["kos"] = int(stats[killer]["kos"]) + 1
	# --- Boss story mode KO tracking ---
	if is_boss_mode and boss_peer_id != -1 and human_peer_id != -1:
		if killer == human_peer_id and victim == boss_peer_id:
			human_boss_kos += 1
	# The boss KO on human does NOT increment human_boss_kos
	_ko_respawn_at[victim] = elapsed + GameConstants.KO_RESPAWN_DELAY
	for aid in _grabs.keys():
		if int(aid) == victim or int(_grabs[aid]["target"]) == victim:
			_release_grab(int(aid))
	ko_seq += 1
	var snap := _ko_snapshot()
	_apply_ko_event(victim, killer, ko_seq, snap)
	if NetworkManager.online:
		_rpc_ko_event.rpc(victim, killer, ko_seq, snap)


## id -> [kos, falls, last_ms, alive]. Small enough to send whole with every event.
func _ko_snapshot() -> Dictionary:
	var snap: Dictionary = {}
	for id in players.keys():
		snap[int(id)] = [int(ko_kos.get(id, 0)), int(ko_falls.get(id, 0)), int(ko_last_ms.get(id, -1)), 1 if bool(alive.get(id, false)) else 0]
	return snap


func _ko_load_snapshot(snap: Dictionary) -> void:
	for id in snap.keys():
		var v: Array = snap[id]
		if v.size() < 4 or not players.has(int(id)):
			continue
		ko_kos[int(id)] = int(v[0])
		ko_falls[int(id)] = int(v[1])
		ko_last_ms[int(id)] = int(v[2])
		alive[int(id)] = int(v[3]) == 1


## Runs on every peer. The score always comes from the snapshot (never "+1 locally").
func _apply_ko_event(victim: int, killer: int, seq: int, snap: Dictionary) -> void:
	if seq <= _ko_applied_seq:
		return
	_ko_applied_seq = seq
	_ko_load_snapshot(snap)
	var v_node: Node = players.get(victim)
	var vname := "?"
	if v_node != null and is_instance_valid(v_node):
		vname = v_node.player_name
		if arena != null and arena.has_method("spawn_poof"):
			arena.spawn_poof(v_node.last_position + Vector3(0, 1, 0))
		if arena != null and arena.has_method("spawn_hazard_burst"):
			arena.spawn_hazard_burst(v_node.last_position)
		v_node.eliminate()
		if v_node.is_local:
			announce.emit(t("you_fell") if killer == 0 else t("ko_knocked_out_by") % _player_name_of(killer), 1.6)
	var kname := _player_name_of(killer) if killer != 0 else ""
	if killer != 0 and local_player != null and killer == local_player.peer_id:
		announce.emit(t("ko_you_scored"), 1.0)
		GameManager.vibrate(60)
	if v_node != null and is_instance_valid(v_node):
		AudioManager.play_character_3d("fall", (v_node as Node3D).global_position)
	else:
		AudioManager.play_character("fall", 0.05)
	knockout_scored.emit(killer, victim, kname, vname)
	players_changed.emit()


func _player_name_of(id: int) -> String:
	var p: Node = players.get(id)
	if p != null and is_instance_valid(p):
		return p.player_name
	return "?"


@rpc("authority", "call_remote", "reliable")
func _rpc_ko_event(victim: int, killer: int, seq: int, snap: Dictionary) -> void:
	if multiplayer.is_server():
		return
	_apply_ko_event(victim, killer, seq, snap)


## Late loader catch-up (see _rpc_client_ready): scores plus who is currently down.
@rpc("authority", "call_remote", "reliable")
func _rpc_ko_snapshot(seq: int, snap: Dictionary) -> void:
	if multiplayer.is_server() or seq < _ko_applied_seq:
		return
	_ko_applied_seq = seq
	_ko_load_snapshot(snap)
	for id in players.keys():
		var p: Node = players[id]
		if p != null and is_instance_valid(p) and not bool(alive.get(id, true)) and p.is_alive:
			p.eliminate()
	players_changed.emit()


## Host: bring back everybody whose respawn delay is over.
func _ko_process_respawns() -> void:
	if not is_respawn_score_mode() or _ko_respawn_at.is_empty() or _ended:
		return
	for id in _ko_respawn_at.keys():
		if elapsed < float(_ko_respawn_at[id]):
			continue
		_ko_respawn_at.erase(id)
		if not players.has(id) or bool(alive.get(id, false)):
			continue
		var pos := _ko_pick_spawn(int(id))
		_ko_protect_until[id] = elapsed + GameConstants.KO_SPAWN_PROTECT
		_apply_ko_respawn(int(id), pos)
		if NetworkManager.online:
			_rpc_ko_respawn.rpc(int(id), pos)


## The spawn point that is farthest from every other living player (a little randomness breaks ties).
func _ko_pick_spawn(id: int) -> Vector3:
	var spawns: Array = arena.map_info.get("spawns", []) if arena != null else []
	if spawns.is_empty():
		return arena.get_spawn_point(0) if arena != null else Vector3(0, 0.6, 0)
	var best: Vector3 = spawns[0]
	var best_score := -1.0
	for s in spawns:
		var nearest := 50.0
		for oid in players.keys():
			if int(oid) == id or not bool(alive.get(oid, false)):
				continue
			var q: Node = players[oid]
			if q == null or not is_instance_valid(q):
				continue
			var d: Vector3 = q.global_position - s
			d.y = 0.0
			nearest = minf(nearest, d.length())
		var sc := nearest + randf() * 0.5
		if sc > best_score:
			best_score = sc
			best = s
	return best


func _apply_ko_respawn(id: int, pos: Vector3) -> void:
	var p: Node = players.get(id)
	alive[id] = true
	if p != null and is_instance_valid(p):
		p.respawn(pos)
	players_changed.emit()


@rpc("authority", "call_remote", "reliable")
func _rpc_ko_respawn(id: int, pos: Vector3) -> void:
	if multiplayer.is_server():
		return
	_apply_ko_respawn(id, pos)


# ---------------------------------------------------------------------------
# Vanishing floor: the host collapses random tiles, faster and in bigger groups as time passes.

func is_vanish_map() -> bool:
	return bool(_map_info().get("vanish", false))


func _vanish_tick(delta: float) -> void:
	_vanish_timer -= delta
	if _vanish_timer > 0.0:
		return
	var t := clampf(elapsed / maxf(round_duration, 1.0), 0.0, 1.0)
	_vanish_timer = lerpf(2.4, 0.7, t)
	var candidates: Array[Node] = []
	for node in get_tree().get_nodes_in_group("arena_crumble_tiles"):
		if node.has_method("can_be_event_triggered") and node.can_be_event_triggered():
			candidates.append(node)
	if candidates.is_empty():
		return
	candidates.shuffle()
	var count := 1 + int(elapsed / 18.0)
	for i in mini(count, candidates.size()):
		var tile: Node = candidates[i]
		tile.trigger()                         # RPC is call_remote: the host triggers its own copy
		if NetworkManager.online:
			tile._rpc_trigger.rpc()


# ---------------------------------------------------------------------------
# Race / parkour recovery direction

## Respawn always faces the next authored objective. The old -position fallback
## pointed back toward the start on long +Z races and could face a wall indoors.
func respawn_facing_for(p: Node, pos: Vector3) -> Vector3:
	var id := int(p.peer_id)
	match mode:
		GameConstants.MODE_RACE:
			return _race_respawn_direction(id, pos)
		GameConstants.MODE_TRAMPOLINE:
			return _trampoline_respawn_direction(id, pos)
		GameConstants.MODE_HIDE:
			return _hide_respawn_direction(id, pos)
	if arena != null and arena.has_method("get_spawn_facing"):
		return arena.get_spawn_facing(pos)
	var fallback: Vector3 = -pos
	fallback.y = 0.0
	return fallback.normalized() if fallback.length_squared() > 0.001 else Vector3(0, 0, -1)


func _direction_to(target: Vector3, from: Vector3) -> Vector3:
	var direction := target - from
	direction.y = 0.0
	return direction.normalized() if direction.length_squared() > 0.001 else Vector3(0, 0, -1)


func _race_respawn_direction(id: int, pos: Vector3) -> Vector3:
	var info := race_info()
	var cps: Array = info.get("checkpoints", [])
	var idx := int(race_cp.get(id, -1))
	var target := Vector3.ZERO
	if idx + 1 < cps.size():
		target = cps[idx + 1]
	if target != Vector3.ZERO and float(target.z) < pos.z - 2.0:
		target = Vector3.ZERO
	if target == Vector3.ZERO:
		for waypoint in info.get("waypoints", []):
			if float(waypoint.z) > pos.z + 1.0:
				target = waypoint
				break
	if target == Vector3.ZERO:
		target = Vector3(pos.x, pos.y, float(info.get("finish_z", pos.z + 10.0)) + 6.0)
	return _direction_to(target, pos)


func _trampoline_respawn_direction(id: int, pos: Vector3) -> Vector3:
	var info := trampoline_info()
	var cps: Array = info.get("checkpoints", [])
	var idx := int(trampoline_cp.get(id, -1))
	var target := Vector3.ZERO
	if idx + 1 < cps.size():
		target = cps[idx + 1]
	if target == Vector3.ZERO:
		for waypoint in info.get("waypoints", []):
			if float(waypoint.z) > pos.z + 1.0:
				target = waypoint
				break
	if target == Vector3.ZERO:
		target = info.get("finish", Vector3(0, 9.25, 80.0)) as Vector3
	return _direction_to(target, pos)


func _hide_respawn_direction(id: int, pos: Vector3) -> Vector3:
	# Start from the same role's authored spawn group, not from the void
	# position. A fall outside the house must not choose a random room or face
	# back toward the world origin through a wall.
	var group := 1 if role_of(id) == GameConstants.HS_ROLE_SEEKER else 0
	var groups: Array = _map_info().get("spawn_groups", [])
	var spawn := pos
	if not groups.is_empty():
		var list: Array = groups[clampi(group, 0, groups.size() - 1)]
		var nearest_spawn := INF
		for candidate_value in list:
			var candidate: Vector3 = candidate_value
			var distance := Vector2(candidate.x - pos.x, candidate.z - pos.z).length_squared()
			if distance < nearest_spawn:
				nearest_spawn = distance
				spawn = candidate
	var rooms: Array = _map_info().get("rooms", [])
	var target := Vector3.ZERO
	var nearest_room := INF
	var want_corridor := role_of(id) == GameConstants.HS_ROLE_SEEKER
	for room_value in rooms:
		var room: Dictionary = room_value
		var is_corridor := str(room.get("type", "")) == "corridor"
		if is_corridor != want_corridor:
			continue
		var center: Vector3 = room.get("center", spawn)
		var distance := Vector2(center.x - spawn.x, center.z - spawn.z).length_squared()
		if distance < nearest_room:
			nearest_room = distance
			target = center
	if target == Vector3.ZERO:
		# Some compact houses have no corridor metadata; use the nearest room
		# rather than falling back to an arbitrary world direction.
		for room_value in rooms:
			var room: Dictionary = room_value
			var center: Vector3 = room.get("center", spawn)
			var distance := Vector2(center.x - spawn.x, center.z - spawn.z).length_squared()
			if distance < nearest_room:
				nearest_room = distance
				target = center
	if target != Vector3.ZERO and Vector2(target.x - spawn.x, target.z - spawn.z).length_squared() > 0.25:
		return _direction_to(target, spawn)
	if arena != null and arena.has_method("get_spawn_facing"):
		return arena.get_spawn_facing(spawn)
	return _direction_to(Vector3.ZERO, spawn)


# ---------------------------------------------------------------------------
# Race / parkour authoritative snapshots

## Checkpoint and finish dictionaries are host-owned. Replicate them at a low
## cadence so remote HUDs and late joiners do not invent their own race state.
func _race_snapshot() -> Dictionary:
	return {
		"race_finished": race_finished.duplicate(),
		"race_cp": race_cp.duplicate(),
		"trampoline_finished": trampoline_finished.duplicate(),
		"trampoline_cp": trampoline_cp.duplicate(),
		"falls": falls.duplicate(),
	}


func _apply_race_snapshot(snapshot: Dictionary) -> void:
	if is_host:
		return
	if snapshot.get("race_finished", {}) is Dictionary:
		race_finished = (snapshot["race_finished"] as Dictionary).duplicate()
	if snapshot.get("race_cp", {}) is Dictionary:
		race_cp = (snapshot["race_cp"] as Dictionary).duplicate()
	if snapshot.get("trampoline_finished", {}) is Dictionary:
		trampoline_finished = (snapshot["trampoline_finished"] as Dictionary).duplicate()
	if snapshot.get("trampoline_cp", {}) is Dictionary:
		trampoline_cp = (snapshot["trampoline_cp"] as Dictionary).duplicate()
	if snapshot.get("falls", {}) is Dictionary:
		falls = (snapshot["falls"] as Dictionary).duplicate()


@rpc("authority", "call_remote", "reliable")
func _rpc_race_snapshot(snapshot: Dictionary) -> void:
	if multiplayer.is_server():
		return
	_apply_race_snapshot(snapshot)


# ---------------------------------------------------------------------------
# Race (Classic tournament)

func race_info() -> Dictionary:
	return arena.map_info.get("race", {}) if arena != null else {}


func trampoline_info() -> Dictionary:
	return arena.map_info.get("trampoline", {}) if arena != null else {}


## The next point a bot should run to: the first waypoint clearly ahead of it.
func race_goal_for(p: Node) -> Vector3:
	var wps: Array = race_info().get("waypoints", [])
	for w in wps:
		if float(w.z) > p.global_position.z + 2.5:
			return w
	return Vector3(0, 0, float(race_info().get("finish_z", 150.0)) + 6.0)


func _race_tick() -> void:
	var info := race_info()
	if info.is_empty():
		return
	if not _race_announced:
		_race_announced = true
		announce.emit(t("race_go"), 2.0)
	var finish_z := float(info["finish_z"])
	var finish_half_width := float(info.get("finish_half_width", 1000.0))
	var checkpoint_radius := float(info.get("checkpoint_radius", 8.0))
	var cps: Array = info["checkpoints"]
	for id in players.keys():
		if race_finished.has(id):
			continue
		var p: Node = players[id]
		var z: float = p.global_position.z
		var upright: bool = p.global_position.y > float(info.get("min_y", -1.0))
		var idx := int(race_cp.get(id, -1))
		while idx + 1 < cps.size() and upright and z >= float(cps[idx + 1].z):
			var cp: Vector3 = cps[idx + 1]
			var lateral := absf(p.global_position.x - cp.x)
			if lateral > checkpoint_radius:
				break
			idx += 1
		race_cp[id] = idx
		var inside_finish_gate := absf(p.global_position.x) <= finish_half_width
		if upright and inside_finish_gate and z >= finish_z:
			race_finished[id] = elapsed
			if p.is_local:
				announce.emit(t("race_finished"), 2.0)
	var need := mini(int(cfg.get("qualifiers", players.size())), players.size())
	if race_finished.size() >= maxi(need, 1):
		_end_round("race_done")


func _race_respawn(id: int) -> void:
	# The host chooses one checkpoint position and sends that exact transform to
	# every peer. V9 only teleported the host's puppet, leaving the owning client
	# below the kill plane with _fall_reported stuck true. A finished player is
	# recovered too, without changing the finish time already recorded.
	if not is_host or not players.has(id) or arena == null:
		return
	if elapsed < float(_race_respawn_until.get(id, -1.0)):
		return
	_race_respawn_until[id] = elapsed + GameConstants.FALL_RESPAWN_GUARD
	var cps: Array = race_info().get("checkpoints", [])
	var idx := int(race_cp.get(id, -1))
	var pos: Vector3 = arena.get_spawn_point(int(id) % 12) if idx < 0 or idx >= cps.size() else cps[idx]
	# Use the authored checkpoint exactly; random lateral offsets could put a
	# player over a gap or inside a hammer on narrow race platforms.
	falls[id] = int(falls.get(id, 0)) + 1
	_apply_race_respawn(id, pos)
	if NetworkManager.online:
		_rpc_race_respawn.rpc(id, pos)


func _apply_race_respawn(id: int, pos: Vector3) -> void:
	var p: Node = players.get(id)
	if p == null or not is_instance_valid(p):
		return
	for aid in _grabs.keys():
		if int(aid) == id or int(_grabs[aid]["target"]) == id:
			_release_grab(int(aid))
	if arena != null and arena.has_method("spawn_hazard_burst"):
		arena.spawn_hazard_burst(p.global_position)
	alive[id] = true
	_pending_elims.erase(id)
	_last_hit_by.erase(id)
	p.respawn(pos)
	players_changed.emit()


@rpc("authority", "call_remote", "reliable")
func _rpc_race_respawn(id: int, pos: Vector3) -> void:
	if multiplayer.is_server():
		return
	_apply_race_respawn(id, pos)


# ---------------------------------------------------------------------------
# Trampoline parkour race (safe recovery + first summit finisher)

func trampoline_goal_for(p: Node) -> Vector3:
	var info := trampoline_info()
	var route: Array = info.get("waypoints", [])
	if route.is_empty():
		return info.get("finish", p.global_position + Vector3(0, 0, 10)) as Vector3
	var nearest := 0
	var nearest_d := INF
	for i in route.size():
		var d: float = (route[i] as Vector3).distance_squared_to(p.global_position)
		if d < nearest_d:
			nearest_d = d
			nearest = i
	for i in range(nearest + 1, route.size()):
		if (route[i] as Vector3).distance_to(p.global_position) > 2.0:
			return route[i]
	return info.get("finish", route[route.size() - 1]) as Vector3


func _trampoline_tick() -> void:
	var info := trampoline_info()
	if info.is_empty():
		return
	if not _race_announced:
		_race_announced = true
		announce.emit(t("trampoline_go"), 2.0)
	var cps: Array = info.get("checkpoints", [])
	var finish: Vector3 = info.get("finish", Vector3.ZERO) as Vector3
	var finish_radius := float(info.get("finish_radius", 4.0))
	for id in players.keys():
		if trampoline_finished.has(id):
			continue
		var p: Node = players[id]
		var idx := int(trampoline_cp.get(id, -1))
		while idx + 1 < cps.size():
			var cp: Vector3 = cps[idx + 1]
			var flat := Vector2(p.global_position.x - cp.x, p.global_position.z - cp.z).length()
			if flat <= 3.8 and absf(p.global_position.y - cp.y) <= 2.8:
				idx += 1
			else:
				break
		trampoline_cp[id] = idx
		var flat_finish := Vector2(p.global_position.x - finish.x, p.global_position.z - finish.z).length()
		if flat_finish <= finish_radius and absf(p.global_position.y - finish.y) <= 2.2:
			# The first valid summit crossing ends the round immediately. No KO
			# target, timer score or later finisher can replace that winner.
			trampoline_finished[id] = elapsed
			if p.is_local:
				announce.emit(t("race_finished"), 2.0)
			_end_round("trampoline_finished")
			return


func _trampoline_respawn(id: int) -> void:
	# Recover even a player whose summit time was already recorded; the finish
	# dictionary is intentionally left untouched.
	if not is_host or not players.has(id) or arena == null:
		return
	if elapsed < float(_trampoline_respawn_until.get(id, -1.0)):
		return
	_trampoline_respawn_until[id] = elapsed + GameConstants.FALL_RESPAWN_GUARD
	var cps: Array = trampoline_info().get("checkpoints", [])
	var idx := int(trampoline_cp.get(id, -1))
	var pos: Vector3 = arena.get_spawn_point(int(id) % 12, 0, 12) if idx < 0 or idx >= cps.size() else cps[idx]
	# Parkour recovery is not a fall/KO penalty. The player returns to the last
	# safe checkpoint without changing the no-fall scoreboard.
	_apply_trampoline_respawn(id, pos)
	if NetworkManager.online:
		_rpc_trampoline_respawn.rpc(id, pos)


func _apply_trampoline_respawn(id: int, pos: Vector3) -> void:
	var p: Node = players.get(id)
	if p == null or not is_instance_valid(p):
		return
	for aid in _grabs.keys():
		if int(aid) == id or int(_grabs[aid]["target"]) == id:
			_release_grab(int(aid))
	if arena != null and arena.has_method("spawn_poof"):
		arena.spawn_poof(p.last_position + Vector3(0, 1, 0))
	_pending_elims.erase(id)
	_last_hit_by.erase(id)
	alive[id] = true
	p.respawn(pos)
	players_changed.emit()


@rpc("authority", "call_remote", "reliable")
func _rpc_trampoline_respawn(id: int, pos: Vector3) -> void:
	if multiplayer.is_server():
		return
	_apply_trampoline_respawn(id, pos)


func _trampoline_build_results() -> Array:
	var ids: Array = players.keys()
	var finish: Vector3 = trampoline_info().get("finish", Vector3.ZERO) as Vector3
	ids.sort_custom(func(a, b) -> bool:
		var af := trampoline_finished.has(a)
		var bf := trampoline_finished.has(b)
		if af != bf:
			return af
		if af and bf:
			return float(trampoline_finished[a]) < float(trampoline_finished[b])
		var ac := int(trampoline_cp.get(a, -1))
		var bc := int(trampoline_cp.get(b, -1))
		if ac != bc:
			return ac > bc
		var ad := (players[a] as Node3D).global_position.distance_to(finish)
		var bd := (players[b] as Node3D).global_position.distance_to(finish)
		if not is_equal_approx(ad, bd):
			return ad < bd
		return int(a) < int(b)
	)
	var cps: Array = trampoline_info().get("checkpoints", [])
	var out: Array = []
	var rank := 1
	for id in ids:
		var p: Node = players[id]
		var tag := ("%.1fs" % float(trampoline_finished[id])) if trampoline_finished.has(id) else "%d/%d" % [int(trampoline_cp.get(id, -1)) + 1, cps.size()]
		out.append({"id": id, "name": p.player_name, "color": p.color_index, "rank": rank,
			"points": maxi(0, players.size() - rank + 1), "falls": 0,
			"total": 0, "bot": p.is_bot, "stats": stats.get(id, {}), "tag": tag,
			"finished": trampoline_finished.has(id)})
		rank += 1
	return out


func trampoline_standings() -> Array:
	return _trampoline_build_results()


func _race_build_results() -> Array:
	var fin: Array = race_finished.keys()
	fin.sort_custom(func(a, b) -> bool: return float(race_finished[a]) < float(race_finished[b]))
	var rest: Array = []
	for id in players.keys():
		if not race_finished.has(id):
			rest.append(id)
	rest.sort_custom(func(a, b) -> bool: return players[a].global_position.z > players[b].global_position.z)
	var out: Array = []
	var rank := 1
	for id in fin + rest:
		var p: Node = players[id]
		var tag := ("%.1fs" % float(race_finished[id])) if race_finished.has(id) else "%dm" % int(maxf(p.global_position.z, 0.0))
		out.append({"id": id, "name": p.player_name, "color": p.color_index, "rank": rank, "points": maxi(0, players.size() - rank + 1),
			"falls": int(falls.get(id, 0)), "total": 0, "bot": p.is_bot, "stats": stats.get(id, {}), "tag": tag,
			"finished": race_finished.has(id)})
		rank += 1
	return out


func knockout_target_score() -> int:
	return GameConstants.knockout_target(players.size(), round_duration)


## Host: the population-aware target ends Knockout at once. Trampoline is handled
## separately by _trampoline_tick and ends on the first summit finisher.
func _ko_check_end() -> void:
	if _ended or state != State.PLAYING:
		return
	if mode == GameConstants.MODE_TRAMPOLINE:
		return
	var target_score := knockout_target_score()
	for id in ko_kos.keys():
		if int(ko_kos[id]) >= target_score:
			_end_round("target_reached")
			return


## Live or final standings, best first, ties share a rank (see GameConstants.ko_rank_entries).
func ko_standings() -> Array:
	var entries: Array = []
	for id in players.keys():
		entries.append({"id": int(id), "kos": int(ko_kos.get(id, 0)), "falls": int(ko_falls.get(id, 0)), "last_ms": int(ko_last_ms.get(id, -1))})
	return GameConstants.ko_rank_entries(entries)


func _ko_build_results() -> Array:
	var out: Array = []
	for e in ko_standings():
		var id := int(e["id"])
		var p: Node = players[id]
		var rank := int(e["rank"])
		var pts := GameConstants.ko_points(rank, int(e["kos"]))
		if not p.is_bot:
			NetworkManager.add_score(id, pts)
		out.append({"id": id, "name": p.player_name, "color": p.color_index, "rank": rank, "points": pts, "falls": int(e["falls"]),
			"kos": int(e["kos"]), "ko_mode": true, "total": NetworkManager.get_score(id), "bot": p.is_bot, "stats": stats.get(id, {})})
	NetworkManager.broadcast_players()
	return out


# ---------------------------------------------------------------------------
# Round end

func _winning_team(reason: String) -> int:
	if mode == GameConstants.MODE_HIDE:
		if reason == "seekers_win":
			return 1 - hider_team()
		if reason == "hiders_win":
			return hider_team()
		# time is up: hiders win if somebody survived
		return hider_team() if _count_alive_role(GameConstants.HS_ROLE_HIDER) > 0 else 1 - hider_team()
	var ta := _alive_teams()
	if ta.size() == 1:
		return int(ta[0])
	if ta.is_empty():
		return -1
	# time is up with several teams alive: the team with most survivors wins (tie = draw)
	var best := -1
	var best_n := -1
	var tie := false
	for tm in ta:
		var n := 0
		for id in alive.keys():
			if bool(alive[id]) and int(team_of.get(int(id), 0)) == int(tm):
				n += 1
		if n > best_n:
			best_n = n
			best = int(tm)
			tie = false
		elif n == best_n:
			tie = true
	return -1 if tie else best


func _end_round(reason: String) -> void:
	if _ended:
		return
	_ended = true
	# An arena event must not leak into the results phase (slippery floor, low gravity...).
	if current_event != ArenaEvent.NONE:
		_set_arena_event(ArenaEvent.NONE, 0.0)
	var results: Array = []
	var win_team := -1
	if is_team_mode():
		win_team = _winning_team(reason)
		for id in players.keys():
			var p: Node = players[id]
			var tm := int(team_of.get(int(id), 0))
			var won := win_team >= 0 and tm == win_team
			var pts := 3 if won else 0
			var tag := t(GameConstants.TEAM_KEYS[tm])
			var result_stats: Dictionary = (stats.get(id, {}) as Dictionary).duplicate(true)
			if mode == GameConstants.MODE_HIDE:
				var is_hider := role_of(int(id)) == GameConstants.HS_ROLE_HIDER
				tag = t("hs_hider") if is_hider else t("hs_seeker")
				if is_hider and not result_stats.has("hide_seconds"):
					result_stats["hide_seconds"] = maxi(0, int(minf(elapsed, round_duration)))
			if not p.is_bot:
				NetworkManager.add_score(int(id), pts)
			results.append({"id": id, "name": p.player_name, "color": GameConstants.team_color_index(tm) if mode == GameConstants.MODE_TEAMS else p.color_index, "rank": 1 if won else 2, "points": pts, "falls": int(falls.get(id, 0)), "total": NetworkManager.get_score(int(id)), "bot": p.is_bot, "stats": result_stats, "tag": tag, "team": tm})
		results.sort_custom(func(x, y) -> bool: return int(x["rank"]) < int(y["rank"]))
		NetworkManager.broadcast_players()
	elif mode == GameConstants.MODE_RACE:
		results = _race_build_results()
	elif mode == GameConstants.MODE_TRAMPOLINE:
		results = _trampoline_build_results()
	elif is_respawn_score_mode():
		results = _ko_build_results()
	else:
		for id in alive.keys():
			if alive[id]:
				ranks[id] = 1
		if practice:
			# Rank by fewest falls (bots included)
			var ids := players.keys()
			ids.sort_custom(func(x, y) -> bool: return int(falls.get(x, 0)) < int(falls.get(y, 0)))
			var rank := 1
			for id in ids:
				var p: Node = players[id]
				results.append({"id": id, "name": p.player_name, "color": p.color_index, "rank": rank, "points": 0, "falls": int(falls.get(id, 0)), "total": 0, "bot": p.is_bot})
				rank += 1
		else:
			# Boss mode rank adjustment: when boss target not met, boss outranks human
			if is_boss_mode and human_peer_id != -1 and boss_peer_id != -1 and human_boss_kos < boss_target_kos:
				ranks[boss_peer_id] = 1
				ranks[human_peer_id] = 2
			for id in players.keys():
				var p: Node = players[id]
				var rank: int = int(ranks.get(id, 1))
				var pts := maxi(0, 4 - rank)
				if not p.is_bot:
					NetworkManager.add_score(int(id), pts)
				results.append({"id": id, "name": p.player_name, "color": p.color_index, "rank": rank, "points": pts, "falls": int(falls.get(id, 0)), "total": NetworkManager.get_score(int(id)), "bot": p.is_bot, "stats": stats.get(id, {})})
			results.sort_custom(func(x, y) -> bool: return int(x["rank"]) < int(y["rank"]))
			NetworkManager.broadcast_players()
	_apply_end(results, reason, win_team)
	if NetworkManager.online:
		_rpc_round_ended.rpc(results, reason, win_team)


@rpc("authority", "call_remote", "reliable")
func _rpc_round_ended(results: Array, reason: String, win_team: int) -> void:
	if state == State.ENDED:
		return
	_apply_end(results, reason, win_team)


func _apply_end(results: Array, reason: String, win_team := -1) -> void:
	state = State.ENDED
	state_changed.emit(state)
	var winners: Array = []
	for r in results:
		if int(r["rank"]) == 1:
			# A progress leader is not a summit winner when time expires or the
			# lobby empties before anybody reaches the finish line.
			if (mode == GameConstants.MODE_RACE or mode == GameConstants.MODE_TRAMPOLINE) and not bool(r.get("finished", false)):
				continue
			winners.append(r)
			var p: Node = players.get(r["id"])
			if p != null and p.is_alive:
				p.celebrate()
				if arena != null:
					arena.celebrate_at(p.global_position)
	var headline := ""
	if is_team_mode():
		if win_team < 0:
			headline = t("draw")
		elif mode == GameConstants.MODE_HIDE:
			headline = t("hs_seekers_win") if win_team != hider_team() else t("hs_hiders_win")
		else:
			headline = t("team_wins") % t(GameConstants.TEAM_KEYS[win_team])
	elif mode == GameConstants.MODE_RACE or mode == GameConstants.MODE_TRAMPOLINE:
		var finished_winner := winners.size() == 1 and bool(winners[0].get("finished", false))
		headline = t("winner") % str(winners[0]["name"]) if finished_winner else t("draw")
	elif is_respawn_score_mode():
		headline = t("winner") % str(winners[0]["name"]) if winners.size() == 1 else t("draw")
	elif practice:
		headline = t("practice_complete")
	elif reason == "draw" or (winners.size() > 1 and reason == "last_standing"):
		headline = t("draw")
	elif winners.size() == 1:
		headline = t("winner") % str(winners[0]["name"])
	else:
		headline = t("survivors_win")
	if reason == "time_up":
		announce.emit(t("time_up"), 1.5)
	var local_won := false
	var local_in_results := false
	var local_result_stats: Dictionary = {}
	for r in results:
		if local_player != null and int(r["id"]) == local_player.peer_id:
			local_in_results = true
			var race_mode := mode == GameConstants.MODE_RACE or mode == GameConstants.MODE_TRAMPOLINE
			local_won = int(r["rank"]) == 1 and (not race_mode or bool(r.get("finished", false)))
			local_result_stats = (r.get("stats", {}) as Dictionary).duplicate(true)
	# Ties shown as a draw must not unlock the win challenge.
	if reason == "draw" or (not is_team_mode() and winners.size() > 1 and (is_respawn_score_mode() or reason == "last_standing")):
		local_won = false
	if not practice and local_in_results and not GameManager.classic_session():
		# Results are host-authored and replicated, so clients use this snapshot
		# instead of a potentially stale local stats dictionary.
		var my_drops := maxi(0, int(local_result_stats.get("kos", 0)))
		var my_grabs := maxi(0, int(local_result_stats.get("grabs", 0)))
		var my_hide_seconds := maxi(0, int(local_result_stats.get("hide_seconds", 0)))
		SaveManager.record_match(local_won, my_drops, my_grabs, my_hide_seconds)
	AudioManager.play_ui("victory", 0.0)
	round_ended.emit(results, headline)


# ---------------------------------------------------------------------------
# Disconnections

func _on_player_left(id: int, _pname: String) -> void:
	if not players.has(id):
		return
	if is_host and state == State.PLAYING and mode == GameConstants.MODE_RACE:
		# Race uses checkpoint recovery, not elimination. Remove the leaver's
		# progress and re-evaluate the qualifier count instead of stranding the
		# remaining players until the timer expires.
		_race_respawn_until.erase(id)
		race_cp.erase(id)
		race_finished.erase(id)
		_remove_player(id)
		if players.size() < 2:
			_end_round("opponents_left")
		return
	if is_host and state == State.PLAYING and mode == GameConstants.MODE_TRAMPOLINE:
		_trampoline_respawn_until.erase(id)
		trampoline_cp.erase(id)
		trampoline_finished.erase(id)
		_remove_player(id)
		if players.size() < 2:
			_end_round("opponents_left")
		return
	if is_host and state == State.PLAYING and is_respawn_score_mode():
		# Respawning mode: nobody is "eliminated" for good. Drop pending work for the leaver, keep everyone else's score.
		_pending_elims.erase(id)
		_ko_respawn_at.erase(id)
		_ko_protect_until.erase(id)
		_last_hit_by.erase(id)
		for aid in _grabs.keys():
			if int(aid) == id or int(_grabs[aid]["target"]) == id:
				_release_grab(int(aid))
	elif is_host and state == State.PLAYING and bool(alive.get(id, false)):
		var rank := _count_alive()
		_eliminate(id, rank)
		if NetworkManager.online:
			_rpc_eliminate.rpc(id, rank)
	_remove_player(id)
	if is_host:
		if state == State.PLAYING:
			_check_end()
			if is_respawn_score_mode() and not _ended and players.size() < 2:
				_end_round("opponents_left")
		elif state == State.WAITING and NetworkManager.online and _all_clients_ready():
			_begin_countdown()


## O(1) reverse lookup used by body-contact reporting: the physics collider
## is the player node itself, so no scan of every player per collision.
func peer_id_for_node(node: Object) -> int:
	if node == null:
		return -1
	return int(_peer_by_instance.get(node.get_instance_id(), -1))


func _remove_player(id: int) -> void:
	var p: Node = players.get(id)
	if p != null and is_instance_valid(p):
		_peer_by_instance.erase(p.get_instance_id())
		p.queue_free()
	players.erase(id)
	alive.erase(id)
	ko_kos.erase(id)
	ko_falls.erase(id)
	ko_last_ms.erase(id)
	race_cp.erase(id)
	race_finished.erase(id)
	trampoline_cp.erase(id)
	trampoline_finished.erase(id)
	_race_respawn_until.erase(id)
	_trampoline_respawn_until.erase(id)
	_hs_respawn_until.erase(id)
	_ready_peers.erase(id)
	players_changed.emit()

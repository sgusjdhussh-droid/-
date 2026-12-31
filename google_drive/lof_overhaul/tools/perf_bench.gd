extends Node
## Dev-only performance benchmark (not part of the shipped game).
##   BENCH_BOTS=16 BENCH_PRESET=2 BENCH_SECONDS=10 \
##     godot --path . res://tools/perf_bench.tscn
## BENCH_BOTS is the TOTAL player count (1 local + bots; the shipped UI caps
## at GameConstants.MAX_TOTAL, the bench bypasses that cap on purpose to
## stress-test bot/physics cost). BENCH_BUILDS=1 instead times MapBuilder.build
## for every map id into an off-tree host.

const PlayerScript := preload("res://scripts/player_controller.gd")
const Builder := preload("res://scripts/map_builder.gd")
const GameConstants := preload("res://scripts/game_constants.gd")

var _t0_ms := 0
var _phys_ticks := 0
var _target_time_scale := 0.0


func _physics_process(_delta: float) -> void:
	_phys_ticks += 1
	# The game's hit-stop resets Engine.time_scale to 1.0; re-assert ours.
	if _target_time_scale > 0.0:
		Engine.time_scale = _target_time_scale


func _ms() -> int:
	return int(Time.get_ticks_usec() / 1000)


func _ready() -> void:
	Engine.max_fps = int(OS.get_environment("BENCH_FPS_CAP")) if OS.get_environment("BENCH_FPS_CAP") != "" else 60
	if OS.get_environment("BENCH_TIME_SCALE") != "":
		_target_time_scale = float(OS.get_environment("BENCH_TIME_SCALE"))
		Engine.time_scale = _target_time_scale
	var total := int(OS.get_environment("BENCH_BOTS")) if OS.get_environment("BENCH_BOTS") != "" else 16
	var preset := int(OS.get_environment("BENCH_PRESET")) if OS.get_environment("BENCH_PRESET") != "" else SettingsManager.PRESET_HIGH
	var seconds := float(OS.get_environment("BENCH_SECONDS")) if OS.get_environment("BENCH_SECONDS") != "" else 10.0
	var map_id := int(OS.get_environment("BENCH_MAP")) if OS.get_environment("BENCH_MAP") != "" else 0
	SettingsManager.apply_preset(preset)
	if OS.get_environment("BENCH_BUILDS") == "1":
		_run_builds(preset)
		return
	GameManager.solo_cfg = GameManager.default_cfg()
	GameManager.solo_cfg["map"] = map_id
	GameManager.solo_cfg["bots"] = maxi(total - 1, 0)
	GameManager.solo_cfg["bot_teams"] = GameManager.make_bot_teams(GameManager.solo_cfg)
	GameManager.solo_cfg["round_time"] = 300.0
	_t0_ms = _ms()
	var arena: Node = load("res://scenes/arena.tscn").instantiate()
	add_child(arena)
	var rm: Node = arena.get("round_manager")
	var spawned_ms := -1
	while _ms() - _t0_ms < 30000:
		await get_tree().process_frame
		if spawned_ms < 0 and rm != null and int(rm.get("players").size()) >= total:
			spawned_ms = _ms() - _t0_ms
		if rm != null and int(rm.get("state")) == 2 and spawned_ms >= 0:
			break
	var entry_ms := _ms() - _t0_ms
	# Warm-up beat so shader compilation / first-frame hitches are not sampled.
	await get_tree().create_timer(1.0).timeout
	PlayerScript.bot_ai_stats()  # reset rolling window
	_phys_ticks = 0
	var phys_frames_start := Engine.get_physics_frames()
	var frames := 0
	var fps_sum := 0.0
	var phys_sum := 0.0
	var proc_sum := 0.0
	var frame_us_sum := 0.0
	var last_us := Time.get_ticks_usec()
	var sample_end := Time.get_ticks_usec() + int(seconds * 1000000.0)
	while Time.get_ticks_usec() < sample_end:
		await get_tree().process_frame
		var now := Time.get_ticks_usec()
		frame_us_sum += float(now - last_us)
		last_us = now
		frames += 1
		fps_sum += float(Engine.get_frames_per_second())
		phys_sum += Performance.get_monitor(Performance.TIME_PHYSICS_PROCESS)
		proc_sum += Performance.get_monitor(Performance.TIME_PROCESS)
	var stats: Dictionary = PlayerScript.bot_ai_stats(total)
	var alive := 0
	var falls := 0
	for p in rm.get("players").values():
		if bool(p.get("is_alive")):
			alive += 1
		falls += int(p.get("falls"))
	var n := maxi(frames, 1)
	print("[BENCH] total=%d preset=%d map=%d entry_ms=%d spawn_ms=%d fps=%.1f phys=%.3f proc=%.3f frame_ms=%.3f phys_ticks_s=%.1f time_scale=%.2f searches_s=%.1f hazards_s=%.1f decisions_s=%.1f alive=%d falls=%d frames=%d" % [
		total, preset, map_id, entry_ms, spawned_ms,
		fps_sum / float(n), phys_sum / float(n), proc_sum / float(n), frame_us_sum / float(n) / 1000.0,
		float(Engine.get_physics_frames() - phys_frames_start) / seconds, Engine.time_scale,
		float(stats.get("target_searches_per_sec", 0.0)), float(stats.get("hazard_checks_per_sec", 0.0)),
		float(stats.get("decisions_per_sec", 0.0)), alive, falls, frames])
	get_tree().quit(0)


func _run_builds(preset: int) -> void:
	var times: Array = []
	for id in GameConstants.MAPS.size():
		var host: Node3D = load("res://tests/map_test_fixture.gd").new()
		var t0 := _ms()
		Builder.build(id, host, true)
		times.append(_ms() - t0)
		host.free()
	print("[BENCH-BUILDS] preset=%d times_ms=%s total_ms=%d" % [preset, str(times), times.reduce(func(a, b): return int(a) + int(b), 0)])
	get_tree().quit(0)

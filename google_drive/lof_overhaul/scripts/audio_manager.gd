extends Node
## Autoload: AudioManager
## V9.2 original sound set: project-made WAV effects, layered music and ambience.
## Every shipped source clip is reproducibly synthesized by tools/generate_original_audio.py.
## The in-code synthesizer remains only as a resilient fallback for missing assets.


const MIX_RATE := 44100
const MUSIC_RATE := 22050
const MUSIC_BASE_DB := -12.0
const MUSIC_DUCK_DB := -9.0
const POOL_SIZE := 14
const POOL_SIZE_3D := 4
const SOUND_COOLDOWN := 0.045
const AUDIO_ROOT := "res://assets/audio/"

## Original one-shot effects live in assets/audio/original_sfx/<event>_<n>.wav.
## Multiple numbered files for one event are varied without using any old recording.
const RECORDED_SFX_DIR := "res://assets/audio/original_sfx/"
const RECORDED_SFX_EXTS := ["wav", "ogg", "mp3"]
const RECORDED_SFX_EVENTS := ["click", "jump", "land", "push", "hit", "fall", "crack", "countdown", "go", "victory", "footstep_a", "footstep_b", "whoosh", "alarm", "pickup"]
const SYNTH_FALLBACK := true
const BUNDLED_GAME_AUDIO_ENABLED := false
const GENERATED_MUSIC := true
## event: [cooldown_sec, chance 0..1, minimum requested volume_db]
const RECORDED_SFX_RULES := {
	"click": [0.08, 1.0, -30.0],
	"jump": [0.15, 1.0, -30.0],
	"land": [0.15, 1.0, -30.0],
	"push": [0.12, 1.0, -30.0],
	"hit": [0.1, 1.0, -30.0],
	"fall": [0.3, 1.0, -30.0],
	"crack": [0.25, 1.0, -30.0],
	"countdown": [0.2, 1.0, -30.0],
	"go": [0.3, 1.0, -30.0],
	"victory": [0.5, 1.0, -30.0],
	"footstep_a": [0.15, 1.0, -30.0],
	"footstep_b": [0.15, 1.0, -30.0],
	"whoosh": [0.15, 1.0, -30.0],
	"alarm": [0.4, 1.0, -30.0],
	"pickup": [0.12, 1.0, -30.0],
}

## Optional direct overrides used by the procedural fallback registry.
const OPTIONAL_FILES := {}

var _sfx: Dictionary = {}
var _pool: Array[AudioStreamPlayer] = []
var _pool3d: Array[AudioStreamPlayer3D] = []
# Lightweight UI cue pool. UI sounds deliberately live outside the optional
# bundled gameplay-audio pack so menu feedback keeps working on every build.
var _ui_pool: Array[AudioStreamPlayer] = []
var _ui_streams: Dictionary = {}
var _ui_last: Dictionary = {}
var _last_played: Dictionary = {}
var _music_player: AudioStreamPlayer
var _music_thread: Thread
var _layer_players: Array[AudioStreamPlayer] = []     # [pulse, chaos] aligned extra music layers
var _layer_db: Array[float] = [-60.0, -60.0]
var _music_level := 0                                 # 0 calm, 1 pulse (tension), 2 chaos (sudden death)
var _duck_db := 0.0
var _recorded_sfx_files: Dictionary = {}
var _recorded_sfx_last: Dictionary = {}
var _recorded_sfx_ready := false
var _countdown_step := 0


func _ready() -> void:
	if not BUNDLED_GAME_AUDIO_ENABLED:
		set_process(false)
		return
	process_mode = Node.PROCESS_MODE_ALWAYS
	for i in POOL_SIZE:
		var p := AudioStreamPlayer.new()
		p.bus = "SFX"
		add_child(p)
		_pool.append(p)
	for i in POOL_SIZE_3D:
		var p := AudioStreamPlayer3D.new()
		p.attenuation_model = AudioStreamPlayer3D.ATTENUATION_LOGARITHMIC
		p.max_distance = 12.0
		p.unit_size = 1.5
		p.bus = "Character"
		add_child(p)
		_pool3d.append(p)
	if SYNTH_FALLBACK:
		_generate_sfx()
	_setup_recorded_sfx()
	_start_music()


func _exit_tree() -> void:
	if _music_thread != null and _music_thread.is_started():
		_music_thread.wait_to_finish()
	if _music_player != null:
		_music_player.stop()
		_music_player.stream = null
	for player in _layer_players:
		player.stop()
		player.stream = null
	for player in _pool:
		player.stop()
		player.stream = null
	for player in _pool3d:
		player.stop()
		player.stream = null
	_recorded_sfx_files.clear()
	_sfx.clear()


func _process(delta: float) -> void:
	if _music_player == null:
		return
	# Music ducks while someone is talking in voice chat (optional setting).
	var target := 0.0
	if bool(SettingsManager.get_setting("audio_ducking")) and VoiceChat.has_voice_activity():
		target = MUSIC_DUCK_DB
	_duck_db = move_toward(_duck_db, target, 40.0 * delta)
	_music_player.volume_db = MUSIC_BASE_DB + _duck_db
	for i in _layer_players.size():
		var want := MUSIC_BASE_DB + _duck_db - 3.0 if _music_level > i else -60.0
		_layer_db[i] = move_toward(_layer_db[i], want, 70.0 * delta)
		_layer_players[i].volume_db = _layer_db[i]


## 0 = calm loop, 1 = adds the tension pulse, 2 = adds the chaos layer (all layers stay in sync).
func set_music_intensity(level: int) -> void:
	_music_level = clampi(level, 0, 2)


## Background music uses the new original three-layer WAV set when present.
## The generated loop remains a worker-thread fallback so a damaged install is not silent.
func _start_music() -> void:
	_music_player = AudioStreamPlayer.new()
	_music_player.bus = _valid_bus("Music")
	_music_player.volume_db = MUSIC_BASE_DB
	add_child(_music_player)
	var path := ""
	for ext in ["ogg", "mp3", "wav"]:
		if ResourceLoader.exists(AUDIO_ROOT + "music." + ext):
			path = AUDIO_ROOT + "music." + ext
			break
	if path != "":
		_music_player.stream = _load_loop_stream(path)
		_layer_players.clear()
		var ext := path.get_extension()
		for suffix in ["music_pulse", "music_chaos"]:
			var layer_path := AUDIO_ROOT + "%s.%s" % [suffix, ext]
			if not ResourceLoader.exists(layer_path):
				continue
			var lp := AudioStreamPlayer.new()
			lp.bus = _valid_bus("Music")
			lp.volume_db = -60.0
			lp.stream = _load_loop_stream(layer_path)
			add_child(lp)
			_layer_players.append(lp)
		# All three original files have the same exact sample count and start in
		# this frame, keeping the tension/chaos layers phase aligned.
		if _music_player.stream != null:
			_music_player.play()
			for lp in _layer_players:
				lp.play()
			return
	if not GENERATED_MUSIC:
		return
	_music_thread = Thread.new()
	_music_thread.start(_music_worker)


func _load_loop_stream(path: String) -> AudioStream:
	var stream := load(path) as AudioStream
	if stream == null:
		return null
	# Imported resources are shared. Duplicate before changing loop metadata so
	# another player cannot inherit an unrelated state.
	stream = stream.duplicate()
	if stream is AudioStreamWAV:
		(stream as AudioStreamWAV).loop_mode = AudioStreamWAV.LOOP_FORWARD
	elif "loop" in stream:
		stream.set("loop", true)
	return stream


func _music_worker() -> void:
	var bufs: Array = [_build_music(), _build_music_extra(1), _build_music_extra(2)]
	_on_music_built.call_deferred(bufs)


func _on_music_built(bufs: Array) -> void:
	if _music_thread != null and _music_thread.is_started():
		_music_thread.wait_to_finish()
	if _music_player == null:
		return
	_music_player.stream = _make_stream(bufs[0], true, 1.0, MUSIC_RATE, 0.5)
	_layer_players.clear()
	for i in 2:
		var lp := AudioStreamPlayer.new()
		lp.bus = _valid_bus("Music")
		lp.volume_db = -60.0
		lp.stream = _make_stream(bufs[i + 1], true, 0.8, MUSIC_RATE, 0.5)
		add_child(lp)
		_layer_players.append(lp)
	# Start every layer in the same frame so the loops stay aligned (all are exactly 4 bars long).
	_music_player.play()
	for lp in _layer_players:
		lp.play()


## Extra loop layers, same length / tempo as the base loop.
## 1 = pulse: steady eighth-note hats, hand-clap on beats 3 and 7, octave bass pulse.
## 2 = chaos: sixteenth hats, kick on every quarter, high warbling "zaghroota"-style trill.
func _build_music_extra(layer: int) -> PackedFloat32Array:
	var r := MUSIC_RATE
	var eighth := 0.3
	var bar := eighth * 8.0
	var bass := [38.0, 38.0, 43.0, 45.0]
	var b := PackedFloat32Array()
	for i in 4:
		var t0 := float(i) * bar
		var bf := _note(float(bass[i]))
		for k in 8:
			var tk := t0 + float(k) * eighth
			if layer == 1:
				b = _add_tone(b, tk, 0.05, 1200.0, 900.0, 0.14, 1, 0.001, 2.0, r)
				b = _add_tone(b, tk, 0.18, bf * 2.0, bf * 2.0, 0.16, 2, 0.01, 1.5, r)
				if k == 2 or k == 6:
					b = _add_tone(b, tk, 0.09, 1800.0, 1400.0, 0.26, 1, 0.001, 1.6, r)
			else:
				b = _add_tone(b, tk, 0.04, 1500.0, 1100.0, 0.12, 1, 0.001, 2.0, r)
				b = _add_tone(b, tk + eighth * 0.5, 0.04, 1500.0, 1100.0, 0.10, 1, 0.001, 2.0, r)
				if k % 2 == 0:
					b = _add_tone(b, tk, 0.18, 150.0, 60.0, 0.5, 0, 0.002, 1.6, r)
		if layer == 2 and i == 3:
			for w in 16:
				var f := 1500.0 if w % 2 == 0 else 1950.0
				b = _add_tone(b, t0 + float(w) * 0.13, 0.12, f, f, 0.10, 0, 0.01, 1.2, r)
	b.resize(int(4.0 * bar * float(r)))
	return b


## Fallback loop: maqam Hijaz on D, "maqsum" drum pattern, drone bass and
## a soft lead. Four bars at 100 BPM; normally the original V9.2 WAV layers load instead.
func _build_music() -> PackedFloat32Array:
	var r := MUSIC_RATE
	var eighth := 0.3
	var bar := eighth * 8.0
	var dum := [1, 0, 0, 0, 1, 0, 0, 0]
	var tak := [0, 1, 0, 1, 0, 0, 1, 0]
	var bass := [38.0, 38.0, 43.0, 45.0]
	var lead := [
		[74, 75, 78, 75, 74, -1, 70, -1],
		[69, 70, 74, 75, 78, -1, 75, -1],
		[79, 78, 75, 74, 75, 78, 79, -1],
		[78, 75, 74, 70, 69, 70, 74, -1],
	]
	var b := PackedFloat32Array()
	for i in 4:
		var t0 := float(i) * bar
		var bf := _note(float(bass[i]))
		b = _add_tone(b, t0, bar, _note(50.0), _note(50.0), 0.05, 0, 0.2, 0.5, r)
		b = _add_tone(b, t0, bar, _note(57.0), _note(57.0), 0.04, 0, 0.2, 0.5, r)
		var mel: Array = lead[i]
		for k in 8:
			var tk := t0 + float(k) * eighth
			if int(dum[k]) == 1:
				# Soft cushioned kick (sine, gentle attack) instead of a hard click.
				b = _add_tone(b, tk, 0.22, 145.0, 62.0, 0.26, 0, 0.012, 1.8, r)
				b = _add_tone(b, tk, 0.42, bf, bf, 0.20, 0, 0.03, 1.4, r)
			if int(tak[k]) == 1:
				# Brushed hat: filtered noise at low level, no 1.1 kHz square click.
				b = _add_tone(b, tk, 0.06, 0.0, 0.0, 0.055, 3, 0.004, 2.6, r)
			var m := int(mel[k])
			if m < 0:
				continue
			var f := _note(float(m))
			# Pure sine melody with a soft bell partial - smooth, never buzzy.
			b = _add_tone(b, tk, 0.46, f, f, 0.115, 0, 0.02, 1.5, r)
			b = _add_tone(b, tk, 0.30, f * 2.0, f * 2.0, 0.028, 0, 0.03, 2.2, r)
	b.resize(int(4.0 * bar * float(r)))
	return b


# ---------------------------------------------------------------------------
# Original recorded-to-file sound-effect layer
# ---------------------------------------------------------------------------
func _setup_recorded_sfx() -> void:
	for event in RECORDED_SFX_EVENTS:
		var found: Array = []
		for n in range(1, 13):
			for ext in RECORDED_SFX_EXTS:
				var path: String = "%s%s_%d.%s" % [RECORDED_SFX_DIR, event, n, ext]
				if ResourceLoader.exists(path):
					var stream = load(path)
					if stream != null:
						found.append(stream)
					break
		if not found.is_empty():
			_recorded_sfx_files[event] = found
	_recorded_sfx_ready = not _recorded_sfx_files.is_empty()


## Returns true when a project-made WAV handled this event. The original touch
## owner/category is retained, including 3D attenuation for character events.
func _recorded_sfx_play(sfx_name: String, volume_db: float, category: String, position: Variant = null) -> bool:
	if not _recorded_sfx_ready or not RECORDED_SFX_EVENTS.has(sfx_name):
		return false
	var files: Array = _recorded_sfx_files.get(sfx_name, [])
	if files.is_empty():
		return false
	if sfx_name == "go":
		_countdown_step = 0
	var rule: Array = RECORDED_SFX_RULES.get(sfx_name, [0.1, 1.0, -30.0])
	if volume_db < float(rule[2]):
		return true
	var now := Time.get_ticks_msec() / 1000.0
	if now - float(_recorded_sfx_last.get(sfx_name, -1000.0)) < float(rule[0]):
		return true
	if randf() > float(rule[1]):
		return true
	if bool(SettingsManager.get_setting("game_audio_muted")) or bool(SettingsManager.get_setting("muted")):
		return true
	_recorded_sfx_last[sfx_name] = now
	var step := 0
	if sfx_name == "countdown":
		step = _countdown_step
		_countdown_step += 1
	var stream = files[step % files.size()] if sfx_name == "countdown" else files.pick_random()
	if position != null:
		_play_recorded_stream_3d(stream, position as Vector3, volume_db, category)
	else:
		_play_recorded_stream(stream, volume_db, category)
	return true


func _play_recorded_stream(stream: AudioStream, volume_db: float, category: String) -> void:
	var routed_bus := _valid_bus(category)
	var player := _find_free_player(_bus_priority(routed_bus))
	if player == null:
		return
	player.stop()
	player.stream = stream
	player.bus = routed_bus
	player.set_meta("audio_priority", _bus_priority(routed_bus))
	player.set_meta("audio_started_ms", Time.get_ticks_msec())
	player.pitch_scale = randf_range(0.96, 1.04)
	var max_db := -2.0 if bool(SettingsManager.get_setting("audio_comfort")) else 0.0
	player.volume_db = clampf(volume_db, -24.0, max_db)
	player.play()


func _find_free_player_3d(request_priority: int) -> AudioStreamPlayer3D:
	for p in _pool3d:
		if not p.playing:
			return p
	var candidate: AudioStreamPlayer3D = null
	var lowest_priority := 999
	var oldest_time := 2147483647
	for p in _pool3d:
		var priority := int(p.get_meta("audio_priority", 0))
		var started := int(p.get_meta("audio_started_ms", 0))
		if priority < lowest_priority or (priority == lowest_priority and started < oldest_time):
			lowest_priority = priority
			oldest_time = started
			candidate = p
	if request_priority < lowest_priority:
		return null
	return candidate


## Plays an original effect at a 3D position so it attenuates with distance from the listener.
func _play_recorded_stream_3d(stream: AudioStream, position: Vector3, volume_db: float, category: String) -> void:
	var routed_bus := _valid_bus(category)
	var player := _find_free_player_3d(_bus_priority(routed_bus))
	if player == null:
		return
	player.stop()
	player.stream = stream
	player.bus = routed_bus
	player.global_position = position
	player.set_meta("audio_priority", _bus_priority(routed_bus))
	player.set_meta("audio_started_ms", Time.get_ticks_msec())
	player.pitch_scale = randf_range(0.96, 1.04)
	var max_db := -2.0 if bool(SettingsManager.get_setting("audio_comfort")) else 0.0
	player.volume_db = clampf(volume_db, -24.0, max_db)
	player.play()


func play(sfx_name: String, pitch_variation := 0.06, volume_db := 0.0, category := "SFX") -> void:
	if _recorded_sfx_play(sfx_name, volume_db, category):
		return
	if not _sfx.has(sfx_name):
		return
	var now := Time.get_ticks_msec() / 1000.0
	var last := float(_last_played.get(sfx_name, -1000.0))
	if now - last < SOUND_COOLDOWN:
		return
	_last_played[sfx_name] = now
	var routed_bus := _valid_bus(category)
	var player := _find_free_player(_bus_priority(routed_bus))
	if player == null:
		return
	player.stop()
	player.stream = _sfx[sfx_name]
	player.bus = routed_bus
	player.set_meta("audio_priority", _bus_priority(routed_bus))
	player.set_meta("audio_started_ms", Time.get_ticks_msec())
	var variation_limit := 0.10 if bool(SettingsManager.get_setting("audio_comfort")) else 0.18
	var safe_variation := clampf(pitch_variation, 0.0, variation_limit)
	player.pitch_scale = randf_range(1.0 - safe_variation, 1.0 + safe_variation)
	# Never allow individual effects to add gain above unity; generated and imported assets
	# are both kept below digital full scale by the master mix.
	var max_effect_db := -2.0 if bool(SettingsManager.get_setting("audio_comfort")) else 0.0
	player.volume_db = clampf(volume_db, -24.0, max_effect_db)
	player.play()


func play_ui(sfx_name: String, pitch_variation := 0.03, volume_db := -4.0) -> void:
	play(sfx_name, pitch_variation, volume_db, "UI")


func play_character(sfx_name: String, pitch_variation := 0.06, volume_db := -2.0) -> void:
	play(sfx_name, pitch_variation, volume_db, "Character")


## Plays a character effect at a 3D position with distance attenuation.
func play_character_3d(sfx_name: String, position: Vector3, pitch_variation := 0.06, volume_db := -2.0) -> void:
	if _recorded_sfx_play(sfx_name, volume_db, "Character", position):
		return
	play(sfx_name, pitch_variation, volume_db, "Character")


func play_environment(sfx_name: String, pitch_variation := 0.04, volume_db := -6.0) -> void:
	play(sfx_name, pitch_variation, volume_db, "Environment")


func _valid_bus(requested: String) -> String:
	return requested if AudioServer.get_bus_index(requested) >= 0 else "SFX"


## ---------------------------------------------------------------------------
## UI cues (always available, independent of the optional gameplay audio pack)
##
## Three very short, soft tones: hover, click and confirm. They share a tiny
## player pool, are routed to the "UI" bus and are skipped when the player
## mutes game audio or the UI channel. No sample is loaded from disk and no
## thread is started, so this stays cheap on low-end phones.

func click() -> void:
	_play_ui_cue("click", 0.055, -7.0)


func hover() -> void:
	_play_ui_cue("hover", 0.05, -15.0)


func confirm() -> void:
	_play_ui_cue("confirm", 0.08, -5.5)


func _play_ui_cue(kind: String, cooldown: float, volume_db: float) -> void:
	if not _ui_audible():
		return
	var now := Time.get_ticks_msec() / 1000.0
	var last := float(_ui_last.get(kind, -1000.0))
	if now - last < cooldown:
		return
	_ui_last[kind] = now
	_ensure_ui_pool()
	var player: AudioStreamPlayer = null
	for p in _ui_pool:
		if not p.playing:
			player = p
			break
	if player == null and not _ui_pool.is_empty():
		player = _ui_pool[0]
	if player == null:
		return
	player.stream = _ui_stream(kind)
	player.bus = _valid_bus("UI")
	player.volume_db = volume_db - (2.0 if bool(SettingsManager.get_setting("audio_comfort")) else 0.0)
	player.pitch_scale = randf_range(0.985, 1.015)
	player.play()


func _ui_audible() -> bool:
	if SettingsManager == null:
		return false
	if bool(SettingsManager.get_setting("muted")) or bool(SettingsManager.get_setting("game_audio_muted")):
		return false
	if float(SettingsManager.get_setting("ui_volume")) <= 0.001:
		return false
	var idx := AudioServer.get_bus_index(_valid_bus("UI"))
	return idx < 0 or not AudioServer.is_bus_mute(idx)


func _ensure_ui_pool() -> void:
	if not _ui_pool.is_empty():
		return
	for i in 4:
		var p := AudioStreamPlayer.new()
		p.bus = _valid_bus("UI")
		p.process_mode = Node.PROCESS_MODE_ALWAYS
		add_child(p)
		_ui_pool.append(p)


func _ui_stream(kind: String) -> AudioStream:
	if _ui_streams.has(kind):
		return _ui_streams[kind]
	var b := PackedFloat32Array()
	match kind:
		"hover":
			b = _add_tone(b, 0.0, 0.035, 900.0, 840.0, 0.10, 0, 0.003, 2.2)
		"confirm":
			b = _add_tone(b, 0.0, 0.055, 560.0, 720.0, 0.16, 0, 0.004, 1.8)
			b = _add_tone(b, 0.045, 0.085, 760.0, 1020.0, 0.13, 0, 0.004, 1.7)
		_:
			b = _add_tone(b, 0.0, 0.050, 520.0, 380.0, 0.16, 0, 0.006, 2.4)
			b = _add_tone(b, 0.0, 0.028, 0.0, 0.0, 0.05, 3, 0.005, 3.0)
	var stream := _make_stream(b, false, 0.5)
	_ui_streams[kind] = stream
	return stream


func _bus_priority(bus_name: String) -> int:
	match bus_name:
		"UI":
			return 3
		"Character":
			return 2
		_:
			return 1


func _find_free_player(request_priority: int) -> AudioStreamPlayer:
	for p in _pool:
		if not p.playing:
			return p
	var candidate: AudioStreamPlayer = null
	var lowest_priority := 999
	var oldest_time := 2147483647
	for p in _pool:
		var priority := int(p.get_meta("audio_priority", 0))
		var started := int(p.get_meta("audio_started_ms", 0))
		if priority < lowest_priority or (priority == lowest_priority and started < oldest_time):
			lowest_priority = priority
			oldest_time = started
			candidate = p
	if request_priority < lowest_priority:
		return null
	return candidate


# ---------------------------------------------------------------------------
# Synthesis helpers

func _make_stream(samples: PackedFloat32Array, loop := false, level := 1.0, rate := MIX_RATE, smooth := 0.42) -> AudioStreamWAV:
	var stream := AudioStreamWAV.new()
	stream.format = AudioStreamWAV.FORMAT_16_BITS
	stream.mix_rate = rate
	stream.stereo = false
	# Two cascaded one-pole low-pass filters: they roll off the harsh, buzzy top
	# end that phone speakers turn into "zzz". Applied twice for a steeper slope.
	var data := samples.duplicate()
	var y := 0.0
	for i in data.size():
		y += (data[i] - y) * smooth
		data[i] = y
	var z := 0.0
	for i in data.size():
		z += (data[i] - z) * smooth
		data[i] = z
	var peak := 0.0
	for sample in data:
		peak = maxf(peak, absf(sample))
	var gain := minf(1.0, 0.72 / peak) if peak > 0.0001 else 1.0
	gain *= level
	# Short fade-out so one-shot sounds never end with a click.
	var fade := mini(data.size(), int(0.008 * float(rate)))
	var bytes := PackedByteArray()
	bytes.resize(data.size() * 2)
	for i in data.size():
		var v := data[i] * gain
		if not loop and i >= data.size() - fade:
			v *= float(data.size() - i) / float(maxi(1, fade))
		bytes.encode_s16(i * 2, int(clampf(v, -1.0, 1.0) * 32000.0))
	stream.data = bytes
	if loop:
		stream.loop_mode = AudioStreamWAV.LOOP_FORWARD
		stream.loop_begin = 0
		stream.loop_end = data.size()
	return stream


## Mixes a tone into `buf` (returned, because packed arrays may be copied on write).
## wave: 0 sine, 1 square, 2 triangle, 3 noise
func _add_tone(buf: PackedFloat32Array, start_time: float, duration: float, freq_start: float,
		freq_end: float, volume: float, wave := 0, attack := 0.005, decay_power := 1.0, rate := MIX_RATE) -> PackedFloat32Array:
	var start := int(start_time * rate)
	var count := int(duration * rate)
	if count <= 0:
		return buf
	var needed := start + count
	if buf.size() < needed:
		buf.resize(needed)
	var phase := 0.0
	var nz := 0.0
	var attack_samples := maxf(1.0, attack * rate)
	for i in count:
		var t := float(i) / float(count)
		var freq := lerpf(freq_start, freq_end, t)
		phase += freq / float(rate)
		var env := minf(1.0, float(i) / attack_samples) * pow(1.0 - t, decay_power)
		var s := 0.0
		match wave:
			0:
				s = sin(phase * TAU)
			1:
				s = tanh(sin(phase * TAU) * 2.2) * 0.85  # soft square, no harsh aliasing
			2:
				s = 4.0 * absf(fmod(phase, 1.0) - 0.5) - 1.0
			_:
				nz += (randf_range(-1.0, 1.0) - nz) * 0.3  # filtered noise: whoosh, not hiss
				s = nz * 2.2
		buf[start + i] += s * volume * env
	return buf


func _note(midi: float) -> float:
	return 440.0 * pow(2.0, (midi - 69.0) / 12.0)


func _register(sfx_name: String, buf: PackedFloat32Array, level := 1.0) -> void:
	var path: String = OPTIONAL_FILES.get(sfx_name, "")
	if path != "" and ResourceLoader.exists(path):
		_sfx[sfx_name] = load(path)
	else:
		_sfx[sfx_name] = _make_stream(buf, false, level)


func _generate_sfx() -> void:
	# ------------------------------------------------------------------
	# Soothing, soft-synth sound set.
	# Rules used here so nothing feels harsh or "buzzy" on a phone speaker:
	#   * wave 0 (pure sine) or wave 3 (soft filtered noise) only - no square/saw
	#   * low volumes (0.12 - 0.34) and long attacks (no click on the very first sample)
	#   * everything sits in the 200-900 Hz comfort band, no 1.5 kHz + piercing beeps
	#   * every sound decays smoothly to silence (no hard cut = no "zzz" tail)
	# ------------------------------------------------------------------
	var b := PackedFloat32Array()

	# UI click: a very soft wooden "tock" - short, warm, never piercing.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.055, 520.0, 380.0, 0.16, 0, 0.008, 2.4)
	b = _add_tone(b, 0.0, 0.03, 0.0, 0.0, 0.05, 3, 0.006, 3.0)
	_register("click", b, 0.5)

	# Jump: gentle rising "boop" (sine), rounded attack so it never pops.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.19, 300.0, 560.0, 0.24, 0, 0.018, 1.4)
	b = _add_tone(b, 0.0, 0.19, 600.0, 1120.0, 0.05, 0, 0.02, 1.8)
	_register("jump", b, 0.75)

	# Footsteps: soft cushioned taps, barely audible on purpose.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.05, 0.0, 0.0, 0.055, 3, 0.004, 3.2)
	b = _add_tone(b, 0.0, 0.07, 96.0, 68.0, 0.10, 0, 0.006, 2.4)
	_register("footstep_a", b, 0.42)
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.048, 0.0, 0.0, 0.05, 3, 0.004, 3.4)
	b = _add_tone(b, 0.0, 0.068, 108.0, 74.0, 0.09, 0, 0.007, 2.6)
	_register("footstep_b", b, 0.42)

	# Land: soft pillow thud, no snap.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.10, 0.0, 0.0, 0.14, 3, 0.01, 2.6)
	b = _add_tone(b, 0.0, 0.16, 130.0, 78.0, 0.22, 0, 0.012, 1.8)
	_register("land", b, 0.7)

	# Push: airy swoosh then a soft body bump (rounder than a punch).
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.20, 0.0, 0.0, 0.10, 3, 0.06, 1.4)
	b = _add_tone(b, 0.06, 0.14, 220.0, 130.0, 0.20, 0, 0.014, 1.8)
	_register("push", b, 0.8)

	# Whoosh (hammer swing near the camera) - breathy, not hissy.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.30, 0.0, 0.0, 0.075, 3, 0.14, 1.1)
	_register("whoosh", b, 0.5)

	# Hammer hit: low soft "thump" instead of a metal clang.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.10, 0.0, 0.0, 0.14, 3, 0.008, 2.2)
	b = _add_tone(b, 0.0, 0.28, 150.0, 70.0, 0.30, 0, 0.012, 1.6)
	b = _add_tone(b, 0.0, 0.16, 380.0, 210.0, 0.07, 0, 0.02, 2.4)
	_register("hit", b, 0.85)

	# Fall / elimination: a mellow slide down (no whistle shriek).
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.55, 620.0, 280.0, 0.20, 0, 0.05, 1.2)
	b = _add_tone(b, 0.0, 0.55, 310.0, 140.0, 0.10, 0, 0.06, 1.4)
	_register("fall", b, 0.75)

	# Tile crack: soft crumbling, mostly filtered noise, no high ping.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.13, 0.0, 0.0, 0.12, 3, 0.006, 2.0)
	b = _add_tone(b, 0.0, 0.09, 420.0, 240.0, 0.06, 0, 0.01, 2.6)
	_register("crack", b, 0.7)

	# Countdown beep: warm mid tone (sine), soft edges.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.13, 523.0, 523.0, 0.18, 0, 0.014, 1.6)
	_register("countdown", b, 0.7)

	# GO: a bright-but-soft two note chime, pleasing not alarming.
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.34, 659.0, 659.0, 0.20, 0, 0.016, 1.3)
	b = _add_tone(b, 0.0, 0.34, 988.0, 988.0, 0.08, 0, 0.02, 1.6)
	_register("go", b, 0.8)

	# Sudden Death alarm: a gentle pulsing two-note motif instead of a siren.
	b = PackedFloat32Array()
	for i in 3:
		var at := float(i) * 0.34
		b = _add_tone(b, at, 0.16, 494.0, 494.0, 0.16, 0, 0.02, 1.4)
		b = _add_tone(b, at + 0.17, 0.16, 587.0, 587.0, 0.16, 0, 0.02, 1.4)
	_register("alarm", b, 0.75)

	# Power-up pickup: soft rising two-note chime (sine, bell-like decay).
	b = PackedFloat32Array()
	b = _add_tone(b, 0.0, 0.09, 659.0, 659.0, 0.16, 0, 0.008, 1.8)
	b = _add_tone(b, 0.07, 0.18, 880.0, 988.0, 0.14, 0, 0.01, 1.5)
	_register("pickup", b, 0.8)

	# Victory: warm major arpeggio with a soft pad - no bright triangle lead.
	b = PackedFloat32Array()
	var melody := [72, 76, 79, 84, 79, 84]
	for i in melody.size():
		var f := _note(melody[i])
		b = _add_tone(b, i * 0.115, 0.30, f, f, 0.14, 0, 0.02, 1.5)
		b = _add_tone(b, i * 0.115, 0.20, f * 2.0, f * 2.0, 0.035, 0, 0.03, 2.0)
	b = _add_tone(b, 0.69, 0.95, _note(72), _note(72), 0.09, 0, 0.05, 1.2)
	b = _add_tone(b, 0.69, 0.95, _note(76), _note(76), 0.09, 0, 0.05, 1.2)
	b = _add_tone(b, 0.69, 0.95, _note(79), _note(79), 0.09, 0, 0.05, 1.2)
	_register("victory", b, 0.85)

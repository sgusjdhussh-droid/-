extends Node
## Engine-level verification that the replacement source WAVs are imported and routed.

var failures := 0


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	print("[V92-AUDIO] %s %s" % ["PASS" if ok else "FAIL", label])
	if not ok:
		failures += 1


func run_test() -> void:
	await get_tree().process_frame
	check(AudioManager._recorded_sfx_ready, "original SFX bank is ready")
	check(AudioManager._recorded_sfx_files.size() == AudioManager.RECORDED_SFX_EVENTS.size(),
		"every routed gameplay event has a replacement WAV")
	check(AudioManager._music_player != null and AudioManager._music_player.stream is AudioStreamWAV,
		"new original base music is loaded")
	check(AudioManager._layer_players.size() == 2,
		"pulse and chaos music layers are loaded")
	if AudioManager._music_player != null and AudioManager._music_player.stream is AudioStreamWAV:
		check((AudioManager._music_player.stream as AudioStreamWAV).loop_mode == AudioStreamWAV.LOOP_FORWARD,
			"base music uses seamless forward looping")
	for event in AudioManager.RECORDED_SFX_EVENTS:
		var files: Array = AudioManager._recorded_sfx_files.get(event, [])
		check(not files.is_empty() and files[0] is AudioStreamWAV, "%s imports as WAV" % event)
	AudioManager.play_ui("click", 0.0, -12.0)
	AudioManager.play_character("jump", 0.0, -12.0)
	AudioManager.set_music_intensity(2)
	await get_tree().process_frame
	check(AudioManager._music_level == 2, "music intensity still reaches the chaos layer")
	print("[V92-AUDIO] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)

class_name MusicPlayer
extends AudioStreamPlayer

const SETTINGS_PATH := "user://settings.cfg"

var enabled := true


func setup(stream_path: String) -> void:
	var s: AudioStream = load(stream_path)
	if s is AudioStreamMP3:
		(s as AudioStreamMP3).loop = true
	stream = s
	var cfg := ConfigFile.new()
	if cfg.load(SETTINGS_PATH) == OK:
		enabled = cfg.get_value("audio", "music", true)
	if enabled:
		play()


var _island_stream: AudioStream


# switch between island music ("" = back to the island track) and e.g. battle music
func play_track(path: String) -> void:
	if _island_stream == null:
		_island_stream = stream
	var s: AudioStream = _island_stream if path == "" else load(path)
	if s is AudioStreamMP3:
		(s as AudioStreamMP3).loop = true
	stream = s
	if enabled:
		play()


func toggle() -> bool:
	enabled = not enabled
	if enabled:
		play()
	else:
		stop()
	var cfg := ConfigFile.new()
	cfg.load(SETTINGS_PATH)
	cfg.set_value("audio", "music", enabled)
	cfg.save(SETTINGS_PATH)
	return enabled


func _notification(what: int) -> void:
	if what == NOTIFICATION_APPLICATION_PAUSED or what == NOTIFICATION_APPLICATION_FOCUS_OUT:
		stream_paused = true
	elif what == NOTIFICATION_APPLICATION_RESUMED or what == NOTIFICATION_APPLICATION_FOCUS_IN:
		stream_paused = false

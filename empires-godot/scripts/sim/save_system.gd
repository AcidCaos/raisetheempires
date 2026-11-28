class_name SaveSystem
extends RefCounted

# local save of the sim session (same dictionary the python server keeps per player).
# atomic write (tmp + rename) and rolling backups save.json.1 .. save.json.N.

const PATH := "user://save.json"
const KEEP_BACKUPS := 5


static func exists(path := PATH) -> bool:
	return FileAccess.file_exists(path)


static func load_session(path := PATH) -> Dictionary:
	for candidate in [path] + range(1, KEEP_BACKUPS + 1).map(func(n): return "%s.%d" % [path, n]):
		if not FileAccess.file_exists(candidate):
			continue
		var data: Variant = SimUtil.load_json(candidate)
		if data is Dictionary and data.has("user_object"):
			if candidate != path:
				push_warning("save: main file unreadable, restored " + candidate)
			return SimUtil.normalize(data)
	return {}


static func store(session: Dictionary, path := PATH, rotate := false) -> bool:
	var tmp := path + ".tmp"
	var f := FileAccess.open(tmp, FileAccess.WRITE)
	if f == null:
		push_error("save: cannot write " + tmp)
		return false
	var data := session.duplicate()
	data.erase("backup")   # python keeps nested in-session backups; files are the backups here
	f.store_string(JSON.stringify(data))
	f.close()
	var dir := DirAccess.open(path.get_base_dir())
	if rotate and FileAccess.file_exists(path):
		for n in range(KEEP_BACKUPS - 1, 0, -1):
			var a := "%s.%d" % [path, n]
			if FileAccess.file_exists(a):
				dir.rename(a, "%s.%d" % [path, n + 1])
		dir.copy(path, path + ".1")
	if FileAccess.file_exists(path):
		dir.remove(path)
	return dir.rename(tmp, path) == OK

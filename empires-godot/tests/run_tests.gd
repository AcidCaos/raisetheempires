extends SceneTree

# headless test runner (no addon needed):
#   Godot --headless --path empires-godot -s res://tests/run_tests.gd
# replays the python oracle fixtures from tools/record_oracle.py and checks bit-exact rng.

const VOLATILE := ["backup", "saved_on"]

var failures := 0
var passes := 0


func _init() -> void:
	var t0 := Time.get_ticks_msec()
	if not GameData.ensure_loaded():
		push_error("game data missing, run tools/build.py")
		quit(2)
		return
	print("[test] game data loaded in %d ms" % (Time.get_ticks_msec() - t0))
	test_rng()
	var dir := DirAccess.open("res://tests/fixtures")
	if dir:
		for f in dir.get_files():
			if f.ends_with(".json") and f != "rng.json":
				test_oracle("res://tests/fixtures/" + f)
	test_save_roundtrip()
	print("[test] %d passed, %d failed" % [passes, failures])
	quit(1 if failures > 0 else 0)


func check(ok: bool, label: String) -> void:
	if ok:
		passes += 1
	else:
		failures += 1
		printerr("[FAIL] " + label)


func test_rng() -> void:
	var data: Variant = SimUtil.load_json("res://tests/fixtures/rng.json")
	if data == null:
		check(false, "rng fixture missing")
		return
	for g: Dictionary in data:
		var sim := Sim.new({"user_object": {"userInfo": {"world": {
			"randSeedW": int(g.w), "randSeedZ": int(g.z), "rewardRandSeedW": int(g.w), "rewardRandSeedZ": int(g.z)}}}})
		var ok := true
		for v: Variant in g.ints:
			if sim.roll_random() != int(v):
				ok = false
				break
		for v: Variant in g.floats:
			if absf(sim.roll_reward_random_float() - float(v)) > 1e-12:
				ok = false
				break
		check(ok, "rng seeds w=%d z=%d" % [int(g.w), int(g.z)])


static func strip(d: Variant) -> Variant:
	if d is Dictionary:
		var c: Dictionary = d.duplicate(true)
		for k in VOLATILE:
			c.erase(k)
		return c
	return d


func test_oracle(path: String) -> void:
	var fx: Dictionary = SimUtil.normalize(SimUtil.load_json(path))
	var sim := Sim.new(fx.initial_session.duplicate(true))
	var backend := Backend.new(sim)
	var name: String = fx.name
	for idx in fx.steps.size():
		var st: Dictionary = fx.steps[idx]
		var label := "%s step %d %s %s" % [name, idx, st.call, str(st.params[0]) if st.params.size() > 0 else ""]
		if st.error != null:
			print("[test] %s: python raised %s (skipped)" % [label, st.error])
			break
		sim.fixed_now = float(st.now)
		var resp := backend.call_service(st.call, st.params.duplicate(true))
		var d1 := SimUtil.diff(SimUtil.normalize(JSON.parse_string(JSON.stringify(resp))), st.response)
		var d2 := SimUtil.diff(strip(SimUtil.normalize(JSON.parse_string(JSON.stringify(sim.session)))), strip(st.session))
		check(d1 == "" and d2 == "", label + ("" if d1 == "" else "\n    response " + d1) + ("" if d2 == "" else "\n    session " + d2))
		if d2 != "":
			# continue from the oracle's state so one mismatch doesn't cascade
			sim.session = strip(st.session).duplicate(true)


# SaveSystem round trip with a Steele-sized island (1,401 objects); budget 300 ms on desktop
func test_save_roundtrip() -> void:
	var sim := Sim.new({})
	sim.fixed_now = 1700000000.0
	Backend.new(sim).call_service("UserService.initUser")
	var steele: Dictionary = GameData.allies.get("-1", {})
	sim.world().objects = steele.get("objects", []).duplicate(true)
	var path := "user://test_save.json"
	var t0 := Time.get_ticks_usec()
	SaveSystem.store(sim.session, path, true)
	var loaded := SaveSystem.load_session(path)
	var ms := (Time.get_ticks_usec() - t0) / 1000.0
	print("[test] save+load %d objects: %.1f ms" % [sim.world().objects.size(), ms])
	var d := SimUtil.diff(strip(loaded), SimUtil.normalize(JSON.parse_string(JSON.stringify(strip(sim.session)))))
	check(d == "" and ms < 300.0, "save round trip " + d)
	for f in [path, path + ".1"]:
		if FileAccess.file_exists(f):
			DirAccess.remove_absolute(ProjectSettings.globalize_path(f))

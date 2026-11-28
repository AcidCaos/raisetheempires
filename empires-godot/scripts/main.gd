extends Node

var terrain: IslandTerrain
var camera: CameraController
var music: MusicPlayer
var hud: Hud
var dialogs: Dialogs
var game: Game
var _quit_dialog: ConfirmationDialog


func _ready() -> void:
	var cfg := GameConfig.data()
	if cfg.is_empty():
		return
	var args := OS.get_cmdline_user_args()
	if "--sim-panel" in args:
		var layer := CanvasLayer.new()
		add_child(layer)
		layer.add_child(SimPanel.new())
		return
	if "--asset-browser" in args:
		var browser := AssetBrowser.new()
		add_child(browser)
		var i := args.find("--asset-browser")
		browser.build(GameConfig.island(), args[i + 1] if i + 1 < args.size() else "")
		return
	if "--load-save" in args:   # debug: start from a snapshot (tutorial bot --snapshot)
		var src: String = args[args.find("--load-save") + 1]
		DirAccess.copy_absolute(ProjectSettings.globalize_path(src) if src.begins_with("user://") else src, ProjectSettings.globalize_path("user://save.json"))
	elif "--new-game" in args:
		for f in ["user://save.json", "user://save.json.1"]:
			if FileAccess.file_exists(f):
				DirAccess.remove_absolute(ProjectSettings.globalize_path(f))

	terrain = IslandTerrain.new()
	terrain.name = "Terrain"
	add_child(terrain)
	terrain.build(cfg)

	camera = CameraController.new()
	camera.name = "Camera"
	add_child(camera)
	camera.make_current()
	camera.setup(cfg, terrain.map_rect(), terrain.lit_center())
	var zi := args.find("--flash-zoom")
	if zi >= 0 and zi + 1 < args.size():
		camera.set_flash_zoom(float(args[zi + 1]))

	var sfx := Sfx.new()
	sfx.name = "Sfx"
	add_child(sfx)

	music = MusicPlayer.new()
	music.name = "Music"
	add_child(music)
	music.setup(cfg.music.islandmusic)

	hud = Hud.new()
	hud.name = "HUD"
	add_child(hud)
	hud.build(cfg.get("hud", {}), music.enabled)
	hud.action.connect(_on_hud_action)

	dialogs = Dialogs.new()
	dialogs.name = "Dialogs"
	add_child(dialogs)

	game = Game.new()
	game.name = "Game"
	add_child(game)
	game.music = music
	game.setup(cfg, terrain, camera, hud, dialogs)
	move_child(game, terrain.get_index() + 1)   # roads/objects above terrain, below dialogs

	var ui_i := args.find("--ui")
	if ui_i >= 0 and ui_i + 1 < args.size():
		if args[ui_i + 1] == "feedback":
			var c := terrain.lit_center()
			Feedback.float_text(game.world, c + Vector2(-120, -40), "-1 Energy", "energy")
			Feedback.float_text(game.world, c + Vector2(80, 0), "+1 XP", "xp")
			Feedback.toast(dialogs, "Progress!", 0)
			Feedback.toast(dialogs, "NEW TASK", 1)
		else:
			var scr := dialogs.open(args[ui_i + 1])
			if scr:
				UiGallery.fill(scr)
	var bi := args.find("--battle")
	if bi >= 0 and bi + 1 < args.size():
		game.start_quest_battle(args[bi + 1], "--auto" in args)
	var ci := args.find("--campaign")
	if ci >= 0 and ci + 1 < args.size():
		game.sim.player().inventory.items["U01"] = 3
		game.sim.player().inventory.items["V61"] = 2
		game.start_campaign_battle(args[ci + 1], ["V61", "U01"], ["-1"] if "--ally" in args else [], "--auto" in args)
	var vi := args.find("--visit")
	if vi >= 0 and vi + 1 < args.size():
		game.visit.start(args[vi + 1])
		for o: Dictionary in GameData.allies.get(args[vi + 1], {}).get("objects", []).slice(0, 60):
			if str(o.itemName).begins_with("tree") and game.visit.energy > 3:
				game.visit.tap(o)
	var oq := args.find("--open-quest")   # debug: quest dialog
	if oq >= 0 and oq + 1 < args.size():
		game.ui.open_quest(args[oq + 1])
	if "--open-store" in args:   # debug: the game's real store / inventory screens
		game.ui.open_store()
	if "--open-inventory" in args:
		game.sim.player().inventory.items["S6"] = 1
		game.ui.open_inventory()
	if "--battle-select" in args:   # debug: campaign popup of the current chapter
		game.open_strategic_map()
		game.strategic.open_prompt(game.strategic.current_chapter())
	if "--map" in args:
		game.open_strategic_map()
	if "--touch-test" in args:   # debug: placement through simulated touches only
		add_child(TouchTest.new(game))
	var tb := args.find("--tutorial-bot")
	if tb >= 0:
		add_child(TutorialBot.new(game, float(args[tb + 1]) if tb + 1 < args.size() and args[tb + 1].is_valid_float() else 600.0))
	var sm := args.find("--smoke")
	if sm >= 0:
		var t := SmokeTest.new(game, float(args[sm + 1]) if sm + 1 < args.size() and args[sm + 1].is_valid_float() else 60.0)
		add_child(t)

	var pbi := args.find("--prebattle")   # debug: pre-battle setup of campaign <chapter> battle <idx>
	if pbi >= 0 and pbi + 1 < args.size():
		game.sim.player().inventory.items["U01"] = 3
		game.sim.player().inventory.items["V61"] = 2
		game.open_strategic_map()
		var ch: String = args[pbi + 1]
		var idx := int(args[pbi + 2]) if pbi + 2 < args.size() and args[pbi + 2].is_valid_int() else 0
		var isl: Dictionary = game.strategic.islands(ch)[idx]
		game.strategic.add_child(PreBattle.new(game, ch, idx, isl, StrategicMap._fleet_units(isl.get("fleet"))))
	if "--debug-buildmap" in args:   # tint every non-land build cell red (terrain build map check)
		var dbg := Node2D.new()
		dbg.z_index = 30
		dbg.draw.connect(func():
			for c: Vector2i in terrain.build_map:
				if terrain.build_map[c] != "L":
					var pts := PackedVector2Array()
					for p in Iso.footprint(1, 1):
						pts.append(p + Iso.cell_to_screen(c.x, c.y))
					dbg.draw_colored_polygon(pts, Color(1, 0, 0, 0.35) if terrain.build_map[c] == "W" else Color(1, 1, 0, 0.35)))
		game.world.add_child(dbg)
	var shi := args.find("--shots")   # debug: screenshot every 0.5 s into <dir> (any mode), quit after <n>
	if shi >= 0 and shi + 1 < args.size():
		_shots(args[shi + 1], int(args[shi + 2]) if shi + 2 < args.size() and args[shi + 2].is_valid_int() else 20)

	_quit_dialog = ConfirmationDialog.new()
	_quit_dialog.dialog_text = "Quit Empires & Allies?"
	_quit_dialog.confirmed.connect(get_tree().quit)
	add_child(_quit_dialog)


func _on_hud_action(id: String) -> void:
	Sfx.play("buttonClick")
	match id:
		"sfx":
			Sfx.instance.toggle()
		"music":
			hud.set_music_state(music.toggle())
		"zoomin":
			camera.zoom_step(1)
		"zoomout":
			camera.zoom_step(-1)


func _notification(what: int) -> void:
	if what == NOTIFICATION_WM_GO_BACK_REQUEST and _quit_dialog:
		if game and game.placement and game.placement.active:
			game.placement.cancel()
			return
		if dialogs and dialogs.handle_back():
			return
		_quit_dialog.popup_centered()


func _shots(dir: String, n: int) -> void:
	DirAccess.make_dir_recursive_absolute(dir)
	for i in n:
		await get_tree().create_timer(0.5).timeout
		get_viewport().get_texture().get_image().save_jpg("%s/shot_%03d.jpg" % [dir, i], 0.85)
	get_tree().quit()

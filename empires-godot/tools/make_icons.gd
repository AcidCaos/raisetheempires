extends SceneTree

# launcher icon = Empire Medal (templates/img/epoints.png, 90x90): 192 legacy + 432 adaptive layers.
#   Godot --headless --path empires-godot -s res://tools/make_icons.gd -- <epoints.png>

func _init() -> void:
	var src := Image.load_from_file(OS.get_cmdline_user_args()[0])
	src.convert(Image.FORMAT_RGBA8)
	var main := src.duplicate() as Image
	main.resize(192, 192, Image.INTERPOLATE_LANCZOS)
	main.save_png("res://icon.png")
	var med := src.duplicate() as Image
	med.resize(264, 264, Image.INTERPOLATE_LANCZOS)   # adaptive safe zone = inner 66%
	var fg := Image.create(432, 432, false, Image.FORMAT_RGBA8)
	fg.blend_rect(med, Rect2i(0, 0, 264, 264), Vector2i(84, 84))
	fg.save_png("res://icon_foreground.png")
	var bg := Image.create(432, 432, false, Image.FORMAT_RGBA8)
	bg.fill(Color8(31, 74, 140))
	bg.save_png("res://icon_background.png")
	quit()

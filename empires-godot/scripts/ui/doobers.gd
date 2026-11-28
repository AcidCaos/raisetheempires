class_name Doobers
extends RefCounted

# reward pickups (RewardPickup.as): the loot stack art pops out in a sine arc (0.5-0.75 s, x +-10..40
# alternating, up 20-50), squashes on landing, then flies to its hud counter in 0.4 s. flash waited 8-10 s
# for a mouse-over; touch has no hover, so it collects itself shortly after landing.

const COLLECT_DELAY := 0.7
const HUD_PANEL := {"coins": "coins", "xp": "xp", "energy": "energy", "cash": "cash"}

static var _dir := 1.0


static func image(kind: String, amount: int) -> Texture2D:
	var e: Dictionary = Catalog.data.get("loot", {}).get(kind, {})
	for row: Array in e.get("images", []):
		if amount < int(row[0]):
			return GameUi.tex(row[1])
	var rows: Array = e.get("images", [])
	return GameUi.tex(rows[-1][1]) if not rows.is_empty() else null


# parent: node the pickup lives in (world or battle stage); at: parent-local spawn point;
# target: screen point of the hud counter (null = fade out in place)
static func spawn(parent: Node2D, at: Vector2, kind: String, amount: int, target: Variant, delay := 0.0) -> void:
	var tex := image(kind, amount)
	if tex == null or amount <= 0:
		return
	var holder := Node2D.new()
	holder.position = at
	holder.z_index = 200
	var spr := Sprite2D.new()
	spr.texture = tex
	spr.offset = Vector2(0, -tex.get_size().y * 0.5)
	var k := 60.0 / tex.get_size().x   # scaleto60
	spr.scale = Vector2(k, k)
	holder.add_child(spr)
	holder.visible = delay <= 0.0
	parent.add_child(holder)
	var tw := holder.create_tween()
	if delay > 0.0:
		tw.tween_interval(delay)
		tw.tween_callback(func(): holder.visible = true)
	var t := randf_range(0.5, 0.75)
	var dx := randf_range(10.0, 40.0) * _dir
	_dir = -_dir
	var up := randf_range(20.0, 50.0)
	tw.set_parallel(true)
	tw.tween_property(holder, "position:x", at.x + dx, t).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
	tw.tween_property(holder, "position:y", at.y - up, t * 0.5).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_OUT)
	tw.chain().tween_property(holder, "position:y", at.y + 10, t * 0.5).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN)
	# landing squash (scaleY * 0.5 yoyo 0.08 s)
	tw.chain().tween_property(spr, "scale:y", k * 0.5, 0.08)
	tw.chain().tween_property(spr, "scale:y", k, 0.08)
	tw.chain().tween_interval(COLLECT_DELAY)
	tw.chain().tween_callback(func(): _collect(holder, kind, amount, target))


static func _collect(holder: Node2D, kind: String, amount: int, target: Variant) -> void:
	if not is_instance_valid(holder):
		return
	var e: Dictionary = Catalog.data.get("loot", {}).get(kind, {})
	var snd: String = e.get("sound", "xpPickup")
	Sfx.play(snd if snd != "xpPickup" else "xpPickup0%d" % (randi() % 3 + 1))
	var label := "XP" if kind == "xp" else kind.capitalize()
	Feedback.float_text(holder.get_parent(), holder.position + Vector2(0, -40), "+%d %s" % [amount, label], kind, 24)
	var tw := holder.create_tween().set_parallel(true)
	if target is Vector2:
		var local: Vector2 = holder.get_parent().get_global_transform_with_canvas().affine_inverse() * (target as Vector2)
		tw.tween_property(holder, "position:x", local.x, 0.4)
		tw.tween_property(holder, "position:y", local.y, 0.4).set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN)
		tw.tween_property(holder, "scale", Vector2(0.6, 0.6), 0.4)
	else:
		tw.tween_property(holder, "modulate:a", 0.0, 0.4)
	tw.chain().tween_callback(holder.queue_free)


# screen position of the hud counter for a reward kind (wood/oil have no hud counter: coins bar)
static func hud_target(hud: Hud, kind: String) -> Variant:
	var p: Control = hud.panels.get(HUD_PANEL.get(kind, "coins"))
	if p == null:
		return null
	return p.get_global_rect().get_center()

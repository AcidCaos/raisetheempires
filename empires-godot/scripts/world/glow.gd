class_name Glow
extends RefCounted

# flash GlowFilter(color, 1, 8, 8, 20) look-alike (BattleUnit highlight, tutorial object highlight): silhouette
# copies of every sprite under the art node, offset on two rings behind it. copies follow animation frames.

const _SHADER := """
shader_type canvas_item;
uniform vec4 glow : source_color = vec4(1.0);
void fragment() {
	COLOR = vec4(glow.rgb, texture(TEXTURE, UV).a * glow.a);
}
"""
static var _shader: Shader


static func set_glow(art: Node2D, color: Variant, radius := 3.0) -> void:
	var old := art.get_node_or_null("GlowCopies")
	if old:
		old.free()
	if color == null:
		return
	if _shader == null:
		_shader = Shader.new()
		_shader.code = _SHADER
	var holder := Node2D.new()
	holder.name = "GlowCopies"
	holder.show_behind_parent = true
	var sprites := art.get_children().filter(func(c): return (c is Sprite2D or c is AnimatedSprite2D) and c.visible)
	for ring: Array in [[radius, 1.0], [radius * 1.8, 0.45]]:
		var mat := ShaderMaterial.new()
		mat.shader = _shader
		mat.set_shader_parameter("glow", Color(color, (color as Color).a * float(ring[1])))
		for i in 8:
			var off := Vector2.from_angle(TAU * i / 8.0) * float(ring[0])
			for s: Node2D in sprites:
				var c: Node2D = s.duplicate(0)
				c.material = mat
				c.position = s.position + off
				holder.add_child(c)
				if s is AnimatedSprite2D and (s as AnimatedSprite2D).is_playing():   # same fps from the same frame: stays in step
					var src := s as AnimatedSprite2D
					var dst := c as AnimatedSprite2D
					dst.play(src.animation)
					dst.set_frame_and_progress(src.frame, src.frame_progress)
	art.add_child(holder)
	art.move_child(holder, 0)

shader_type canvas_item;

// the original multiplies each tile by terrain_mask.png's alpha (Tileset.createTileAnimation)
// and darkens tiles outside purchased expansions (ZGameUtils.ExpansionTransform = 0xAAAAAA).
uniform sampler2D mask_tex : filter_linear;
uniform vec3 tint = vec3(1.0);

void fragment() {
	vec4 c = texture(TEXTURE, UV);
	COLOR = vec4(c.rgb * tint, c.a * texture(mask_tex, UV).a);
}

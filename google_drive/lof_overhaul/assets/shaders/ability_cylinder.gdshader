// Ability shockwave cylinder: an expanding open tube of light spawned when
// an ability fires (dash, punch/grab, power-up pickup, shield break). The
// shell fades in from both rims, carries rising energy stripes, and is driven
// by the "fade" uniform (1 at spawn -> 0 at the end of the tween) while the
// owner scales the mesh outward.
shader_type spatial;
render_mode unshaded, cull_disabled, depth_draw_never;

uniform vec4 glow_color : source_color = vec4(0.4, 0.85, 1.0, 1.0);
uniform float fade : hint_range(0.0, 1.0) = 1.0;
uniform float energy : hint_range(0.0, 4.0) = 1.8;
uniform float stripe_speed = 2.6;
uniform float stripe_density = 5.0;

void fragment() {
	// UV.y runs along the cylinder height on CylinderMesh: fade both rims so
	// the tube has no hard top/bottom edge.
	float rim = smoothstep(0.0, 0.28, UV.y) * (1.0 - smoothstep(0.72, 1.0, UV.y));
	float stripes = 0.55 + 0.45 * sin((UV.y * stripe_density - TIME * stripe_speed) * 6.2831);
	float flicker = 0.9 + 0.1 * sin(TIME * 23.0 + UV.x * 40.0);
	float a = fade * rim * stripes * flicker;
	ALBEDO = glow_color.rgb;
	EMISSION = glow_color.rgb * energy * stripes * fade;
	ALPHA = clamp(a * glow_color.a, 0.0, 1.0);
}

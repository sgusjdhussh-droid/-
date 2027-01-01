// The water floor under every map: one bright pool of water with flowing
// picture textures, slow swells and bubbles that swell and pop on the surface.
// Image layers (albedo + normal + emission) are flowed with a swirling UV warp, big slow swells
// move the surface, and bubbles swell and pop on it. Particles add rising bubbles on top.
shader_type spatial;
render_mode cull_disabled;

uniform sampler2D albedo_tex : source_color, filter_linear_mipmap, repeat_enable;
uniform sampler2D normal_tex : hint_normal, filter_linear_mipmap, repeat_enable;
uniform sampler2D emission_tex : source_color, filter_linear_mipmap, repeat_enable;
uniform float uv_scale = 0.07;
uniform vec2 scroll = vec2(0.03, 0.012);
uniform float flow_warp = 0.05;          // how strongly the picture is bent while it flows
uniform float emission_energy = 1.6;
uniform float roughness_value = 0.6;
uniform float alpha_value = 1.0;
uniform float wave_amp = 0.0;
uniform float pulse = 0.18;
uniform vec3 bubble_color : source_color = vec3(1.0, 0.55, 0.15);
uniform float bubble_strength = 1.0;
uniform float bubble_scale = 0.35;       // bubbles per metre

varying vec3 wpos;

float hash12(vec2 p) {
	vec3 p3 = fract(vec3(p.xyx) * 0.1031);
	p3 += dot(p3, p3.yzx + 33.33);
	return fract((p3.x + p3.y) * p3.z);
}

void vertex() {
	vec3 w = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz;
	if (wave_amp > 0.0) {
		float s1 = sin(w.x * 0.21 + TIME * 0.8) * cos(w.z * 0.17 + TIME * 0.6);
		float s2 = sin(w.x * 0.47 - TIME * 1.3 + w.z * 0.31) * 0.4;
		VERTEX.y += (s1 + s2) * wave_amp;
	}
	wpos = w;
}

vec2 warp(vec2 uv, float t) {
	return uv + flow_warp * vec2(sin(uv.y * 9.0 + t * 0.9), cos(uv.x * 8.0 + t * 0.7));
}

void fragment() {
	vec2 base = wpos.xz * uv_scale;
	vec2 a = warp(base + scroll * TIME, TIME);
	vec2 b = warp(base * 0.63 - vec2(scroll.y, scroll.x) * TIME * 1.4 + vec2(0.37, 0.11), TIME * 1.3 + 2.0);
	vec3 c1 = texture(albedo_tex, a).rgb;
	vec3 c2 = texture(albedo_tex, b).rgb;
	ALBEDO = mix(c1, c2, 0.5);
	NORMAL_MAP = mix(texture(normal_tex, a).rgb, texture(normal_tex, b).rgb, 0.5);
	ROUGHNESS = roughness_value;
	// Gentle specular: a mirror-smooth pool would reflect the bright sky as a
	// white sheet at grazing angles and hide the blue water underneath.
	SPECULAR = 0.35;
	float flick = 1.0 + pulse * sin(TIME * 1.7 + wpos.x * 0.05) + pulse * 0.6 * sin(TIME * 3.1 + wpos.z * 0.09);
	vec3 e = mix(texture(emission_tex, a).rgb, texture(emission_tex, b).rgb, 0.5);

	// Bubbles: each grid cell owns one bubble that grows, brightens, then pops as a ring.
	vec2 g = wpos.xz * bubble_scale;
	vec2 id = floor(g);
	vec2 f = fract(g);
	float r = hash12(id);
	vec2 centre = vec2(hash12(id + 7.1), hash12(id + 13.7)) * 0.6 + 0.2;
	float life = fract(TIME * (0.18 + r * 0.22) + r * 9.0);
	float d = length(f - centre);
	float grow = life * 0.36;
	float body = smoothstep(grow, grow * 0.55, d) * smoothstep(0.0, 0.15, life) * (1.0 - smoothstep(0.82, 0.9, life));
	float ring = smoothstep(0.035, 0.0, abs(d - grow * 1.25)) * smoothstep(0.82, 0.88, life) * (1.0 - smoothstep(0.93, 1.0, life));
	float present = step(0.22, r);
	e += bubble_color * (body * 0.9 + ring * 2.2) * present * bubble_strength;
	ALBEDO += bubble_color * body * 0.15 * present * bubble_strength;

	EMISSION = e * emission_energy * flick;
	ALPHA = alpha_value;
}

// One cheap procedural shader for EVERY graphics preset, so the sky looks the
// same on a weak phone and on a PC.
// Gradient + sun disc with halo + soft drifting clouds.
// The clouds are skipped in the radiance (reflection) pass to stay cheap.
shader_type sky;

uniform vec3 top_color : source_color = vec3(0.14, 0.40, 0.85);
uniform vec3 horizon_color : source_color = vec3(0.70, 0.86, 0.98);
uniform vec3 ground_color : source_color = vec3(0.45, 0.58, 0.68);
uniform vec3 body_dir = vec3(0.4, 0.7, 0.6);
uniform vec3 body_color : source_color = vec3(1.0, 0.95, 0.80);
uniform vec3 halo_color : source_color = vec3(1.0, 0.80, 0.50);
uniform vec3 cloud_color : source_color = vec3(1.0, 1.0, 1.0);
uniform float body_size = 0.045;
uniform float halo_power = 48.0;
uniform float halo_strength = 0.55;
uniform float star_amount = 0.0;
uniform float cloud_amount = 0.5;
uniform float energy = 1.0;

// Image sky: when use_images > 0.5 the sun and clouds come from real picture files
// (assets/sky/*.png, made by tools/generate_textures.py). The procedural code stays as a fallback.
uniform float use_images = 0.0;
uniform sampler2D body_tex : source_color, filter_linear_mipmap, repeat_disable;
uniform sampler2D star_tex : source_color, filter_linear_mipmap, repeat_enable;
uniform sampler2D cloud_tex : source_color, filter_linear_mipmap, repeat_enable;
uniform float body_additive = 1.0;       // the sun adds light to the sky
uniform float body_tex_radius = 1.0;     // radius of the disc inside the picture

float hash21(vec2 p) {
	p = fract(p * vec2(123.34, 456.21));
	p += dot(p, p + 45.32);
	return fract(p.x * p.y);
}

float vnoise(vec2 p) {
	vec2 i = floor(p);
	vec2 f = fract(p);
	f = f * f * (3.0 - 2.0 * f);
	float a = hash21(i);
	float b = hash21(i + vec2(1.0, 0.0));
	float c = hash21(i + vec2(0.0, 1.0));
	float d = hash21(i + vec2(1.0, 1.0));
	return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm(vec2 p) {
	float v = 0.0;
	float a = 0.5;
	for (int i = 0; i < 4; i++) {
		v += a * vnoise(p);
		p = p * 2.03 + vec2(7.1, 3.7);
		a *= 0.5;
	}
	return v;
}

void sky() {
	vec3 dir = normalize(EYEDIR);
	float h = dir.y;
	vec3 col;
	if (h >= 0.0) {
		col = mix(horizon_color, top_color, pow(h, 0.55));
	} else {
		col = mix(horizon_color, ground_color, pow(-h, 0.35));
	}

	vec3 bd = normalize(body_dir);
	float d = dot(dir, bd);

	// Warm glow around the sun.
	col += halo_color * halo_strength * pow(max(d, 0.0), halo_power);
	col += halo_color * 0.18 * pow(max(d, 0.0), 6.0);

	if (!AT_CUBEMAP_PASS && use_images > 0.5) {
		if (star_amount > 0.01) {
			vec2 suv = vec2(atan(dir.x, dir.z) / 6.2831853 + 0.5, acos(clamp(dir.y, -1.0, 1.0)) / 3.1415927);
			vec3 st = textureLod(star_tex, suv, 0.0).rgb;
			col += st * star_amount * smoothstep(-0.02, 0.22, h);
		}
		if (h > 0.02 && cloud_amount > 0.01) {
			vec2 cu = dir.xz / (h + 0.22) * 0.6 + vec2(TIME * 0.006, TIME * 0.003);
			vec4 cl = texture(cloud_tex, cu);
			float fade = smoothstep(0.02, 0.25, h);
			col = mix(col, cl.rgb * cloud_color, clamp(cl.a * cloud_amount * fade * 1.4, 0.0, 0.92));
		}
	} else if (!AT_CUBEMAP_PASS) {
		// Optional stars (kept for future daylight variants).
		if (star_amount > 0.01 && h > 0.0) {
			vec2 su = dir.xz / (dir.y + 0.35) * 38.0;
			vec2 id = floor(su);
			vec2 fp = fract(su) - 0.5;
			float r = hash21(id);
			float tw = 0.65 + 0.35 * sin(TIME * (1.5 + r * 3.0) + r * 40.0);
			float star = step(0.965, r) * smoothstep(0.22, 0.0, length(fp)) * tw;
			col += vec3(0.85, 0.92, 1.0) * star * star_amount * smoothstep(0.0, 0.25, h);
		}
		// Soft clouds: a flat layer projected over the sky.
		if (h > 0.02 && cloud_amount > 0.01) {
			vec2 cu = dir.xz / (h + 0.18) * 1.6 + vec2(TIME * 0.012, TIME * 0.006);
			float n = fbm(cu);
			float c = smoothstep(0.50, 0.78, n) * cloud_amount * smoothstep(0.02, 0.22, h);
			col = mix(col, cloud_color, clamp(c, 0.0, 0.85));
		}
	}

	// Sun disc.
	if (use_images > 0.5 && !AT_CUBEMAP_PASS) {
		if (d > 0.0) {
			vec3 rt = normalize(cross(vec3(0.0, 1.0, 0.0), bd));
			vec3 up = cross(bd, rt);
			vec2 q = vec2(dot(dir, rt), dot(dir, up)) / max(body_size * 1.0, 0.001) * body_tex_radius;
			vec2 buv = q * 0.25 + 0.5;
			if (abs(q.x) < 2.0 && abs(q.y) < 2.0) {
				vec4 bt = texture(body_tex, buv);
				if (body_additive > 0.5) {
					col += bt.rgb * 1.2;
				} else {
					col = mix(col, bt.rgb * 1.1, bt.a);
				}
			}
		}
	} else {
		float disc = smoothstep(cos(body_size * 1.12), cos(body_size), d);
		col = mix(col, body_color, disc);
	}

	COLOR = col * energy;
}

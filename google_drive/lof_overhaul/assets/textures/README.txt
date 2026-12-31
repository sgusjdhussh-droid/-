Texture library (procedural, tileable, 512 px):
 surfaces : concrete stone wood ceramic metal rubber fabric hazard spikes belt ice  (albedo + normal)
 water   : water (albedo + normal + emission) used by assets/shaders/hazard_surface.gdshader
 sprites : water_bubble.png water_splash.png
 sky     : assets/sky/sun.png stars.png clouds_day.png used by assets/shaders/sky_dual.gdshader
Re-run `python3 tools/generate_textures.py` from the project root to regenerate the
classic surfaces, and `python3 tools/generate_ice_textures.py` for the water,
ice and bubble art (that one needs no extra python packages).

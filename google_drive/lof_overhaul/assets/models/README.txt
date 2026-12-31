Character model lives in contender/:
  contender.glb                                  animated contender model used by
                                                 scripts/character/contender_visuals.gd
  contender_The_Contender_Smooth6500_Atlas.png    atlas re-extracted by Godot from the GLB
  contender_atlas.png                             original external atlas variant, retained
  textures/contender_atlas.png                    embedded-atlas copy, retained

Godot may refresh the extracted atlas when it imports contender.glb. All three atlas
copies are kept intentionally; none is required to be deleted.

Optional folder for other 3D models. The game does not require any additional file here;
the procedural fallback characters are built in code.

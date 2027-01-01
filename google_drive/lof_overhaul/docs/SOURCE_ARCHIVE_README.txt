Last One Falls! 9.8.0 — Corrected Godot Source
================================================

Release metadata
- Godot: 4.7 stable
- Game version: 9.8.0
- Android version code: 17
- Package: com.lastonefalls.game
- Android architectures: ARMv7 + ARM64

Open
1. Install Godot 4.7 stable.
2. Import project.godot from this folder.
3. Let the first import complete, then run the project.

What changed
- Movement touch starts anywhere below the HUD instead of a hidden side zone.
- Punch and Grab multitouch charge/release channels are independent.
- Hide-and-seek spawning stays on clear room floors below sealed ceilings.
- Hide rooms use stronger independent colours, wall block codes and floor patterns.
- Trampoline maps have exclusive spaced combat parkour to climb/slide up a mountain.
- Normal shrinking floors are level coherent surfaces without square checker overlays.

Validation
- Read docs/REPORTS.md (all release notes and validation reports merged into one file).
- Release notes are available in English and Arabic.
- Real Godot render evidence is in validation_evidence_v980/.
- 285 Python checks and 36 direct Godot runtime scenes passed.
- Rendered animation and real multiprocess ENet/persistence suites passed.

Important boundary
No Android SDK/device was attached to the validation environment, so this is a
validated source release, not an APK/AAB delivery. Run a final two-device mobile
comfort/notch/haptics check before store submission.

Security
No private Android signing key or signing password is included. The Android export
preset intentionally contains blank keystore fields. Configure signing privately on
the trusted release machine and never commit or redistribute the keystore.

Integrity
From the project root, verify SOURCE_MANIFEST_SHA256.txt with:
  sha256sum -c SOURCE_MANIFEST_SHA256.txt

The archive's own SHA-256 is supplied alongside the ZIP in the delivery folder.

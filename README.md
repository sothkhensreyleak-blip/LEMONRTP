# LemonRTP 1.7.2

Animation-focused update based on LemonRTP 1.7.1 CLEAN source.

## What changed
- Added a cinematic portal/vortex particle layer during the existing camera lift/drop.
- Added rotating portal rings, sparks, rising energy particles and transition bursts.
- Kept the existing RTP flow, safe-location finder, cooldown, GUI, commands, Lands hook,
  biome messaging and existing config/message keys.

## Build
Requires Java 25 and Gradle. Run:

```bash
gradle clean build
```

The plugin JAR is generated in `build/libs/`.

## GitHub Actions
Push this project to GitHub. The workflow at `.github/workflows/build.yml` builds it
and uploads the JAR as an Actions artifact.

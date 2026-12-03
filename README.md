# LemonRTP 1.0.0
Crownixed — cinematic crimson/purple portal RTP plugin for Paper.

## Build
- Install JDK 25 and Gradle 8.14+ (or use Gradle wrapper from your setup).
- From this folder run: `gradle build`
- Output JAR: `build/libs/LemonRTP-1.0.0.jar`
- Put the JAR in your Paper server's `plugins/` folder and restart.

## Command
- `/rtp` — run the portal RTP animation.

## Configuration
Edit `plugins/LemonRTP/config.yml`. Set `rtp.radius`, `rtp.attempts`, and existing world names.

## Notes
This implementation creates portal visuals from particles and animates player movement with smooth easing. Bukkit/Paper alone does not expose a true independent cinematic camera, so view rotation is player yaw/pitch rather than a free camera. For a full camera cutscene, integrate a compatible packet library such as PacketEvents and test against your exact Paper build.

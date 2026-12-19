# LemonRTP 1.7.2

LemonRTP source project for Paper servers. This version keeps the existing RTP destination selection, GUI, cooldown, messages, and Lands hook while changing the animation to a camera-only lift-and-return sequence.

## Camera animation

- The player is teleported once to the selected safe RTP location and remains there.
- An invisible marker armor stand is used as a temporary camera anchor.
- The vanilla `ClientboundSetCameraPacket` is sent reflectively, so ProtocolLib is not required.
- The camera anchor rises, then returns toward the player. The camera target is restored to the player and the temporary entity is removed when the animation ends or is skipped.
- If the server's internal camera packet cannot be accessed, the plugin safely skips the camera animation rather than moving the player vertically.

This camera packet integration relies on the vanilla Paper/Spigot server internals and should be tested on the exact server build before production use. No third-party plugin is required.

## Build on GitHub

1. Create a GitHub repository and upload the contents of this ZIP to the repository root (not the ZIP file itself).
2. Open **Actions** and run **Build LemonRTP**, or push a commit to `main` / `master`.
3. Open the completed workflow run and download the `LemonRTP-1.7.2` artifact.
4. Put the generated JAR in the server's `plugins` folder and restart the server.

The workflow uses Java 25 and Gradle 9.2.1. The JAR is generated under `build/libs/`.

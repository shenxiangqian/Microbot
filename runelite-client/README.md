# runelite-client

What it does: Main RuneLite client fork that embeds the hidden, always-on Microbot plugin, overlays, and config panels. Builds shaded artifacts for end users.

Public entry points
- `net.runelite.client.MicrobotLauncher` (application main class)
- `net.runelite.client.RuneLite` (direct upstream-compatible entry point)
- `net.runelite.client.plugins.microbot.MicrobotPlugin` (plugin descriptor/boot)
- Gradle tasks: `:client:runDebug`, `:client:assemble` (`shadowJar` + `microbotReleaseJar`)

Microbot launcher arguments
- `--disable-sounds` mutes game music, game sound effects, area sounds, RuneLite notification audio, and event-routed plugin sounds.
- `--session-id <id> --character-id <id> [--display-name <name>]` selects a Jagex Account character and leaves the client on the login screen. When the display name is omitted, it is resolved from the Jagex accounts API.
- `--fps <1-360>` enables FPS Control, persists the global FPS limit, and uses the supplied value for focused and unfocused targets.
- `--low-detail` enables Low Detail, persists `lowmemory.lowDetail=true`, and preserves the existing lower-plane setting.
- Detailed Chinese implementation and handoff notes: `../docs/MICROBOT_LAUNCHER_ZH.md`

How to run/test
- Fast compile: `./gradlew :client:compileJava`
- Run with JDWP: `./gradlew :client:runDebug`
- Assemble shaded jars: `./gradlew :client:assemble`
- Tests are disabled by default; if enabled, use `./gradlew :client:runTests` (or `runDebugTests` for debugger).

Key invariants/constraints
- Never block/sleep on the client thread; use script/executor threads and `ClientThread.runOnClientThreadOptional` for client access.
- Use Queryable caches only via `Microbot.getRs2XxxCache().query()`/`.getStream()`; do not instantiate caches/queryables manually.
- Preserve hidden/always-on plugin descriptor and Microbot config panel wiring.
- Version and commit values are injected during `processResources`; keep `gradle.properties` values in sync when packaging.

Links
- Architecture: `../docs/ARCHITECTURE.md`
- ADRs: `../docs/decisions/`
- API guide: `src/main/java/net/runelite/client/plugins/microbot/api/QUERYABLE_API.md`

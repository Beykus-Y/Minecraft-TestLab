# Dedicated server adapter

TestLab separates the pinned headless server lane from the existing client
renderer. The first server profile uses Minecraft Java 26.4, Java 25, Fabric
Loader 0.20.1 and Fabric Installer 1.1.2. It downloads the official Mojang
server announced by the pinned version metadata and the actual published
Fabric API 0.169.3+26.4, Hopperwright 0.1.0-alpha.2 and PackOrigin
0.1.0-alpha.2. No downloaded binaries or saves are committed or published.

## Automatic GameTest lane

Trusted same-repository PRs build a test-only JAR under `server-fixture`.
The official Fabric server GameTest entry point loads the pinned published
mods in a real server process, with no EULA file written by the adapter.
It checks exact mod versions, creates the Hopperwright container in the
GameTest world and invokes the real PackOrigin server command. The adapter
requires an actual passed GameTest, returned evidence and normal process exit.
This is not a normal listening server, an authenticated client test or a
complete mod QA suite.

## Optional normal dedicated lane

Read the [Minecraft EULA](https://www.minecraft.net/eula) yourself and only
enable the dedicated workflow's acceptance input if you personally agree.
It defaults off. The equivalent local operator invocation from the repo root is:

```sh
python3 tools/run_dedicated.py normal --accept-minecraft-eula \
  --reports build/testlab-dedicated-normal
```

The acceptance file is written only to the throwaway server directory after
that opt-in. The server stays in online mode, binds loopback on a dynamic port,
and has RCON, Query and management access disabled. The adapter uses only its
stdin console, verifies the ready message and both installed mods, runs a
fixed non-network fixture sequence, then issues `stop` and requires clean
exit. It does not accept a URL, arbitrary console command, preexisting
save, or authentication credentials.

Both lanes preserve allowlisted diagnostic markers and structured evidence
only. A game download, zero exit code, or a marker produced by the wrapper
cannot by itself satisfy acceptance. Multiplayer, legacy loaders and
distribution-platform policies are separate validation work.

# YC_MCSync

Migrate a Minecraft client environment from one PC to another, in game, with an 8-digit code.

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11-brightgreen)]()
[![Loader](https://img.shields.io/badge/Loader-Fabric-blue)]()
[![License](https://img.shields.io/badge/License-MIT-yellow)]()

<!-- TODO: screenshots of the export and import screens -->

## Installation

1. Install Minecraft 1.21.11 with Fabric Loader 0.18.1 or newer, Fabric API, Java 21.
2. Put `yc-mcsync-0.6.2-mc1.21.11.jar` into `mods/`.
3. Start the game. Click **YC_MCSync** on the main menu.

Export: click export, check the list, copy the 8-digit code.
Import: click import, enter the code, check the differences, confirm, restart the game.

The code is valid for 24 hours and can be used up to 10 times.

## What it moves

Moves: `mods/`, `resourcepacks/`, `shaderpacks/`, `config/`, `options.txt`, `servers.dat`, and any extra directories you select on the export screen.

Does not move: `saves/`, launcher account credentials.

A single file over 200 MB cannot be exported. Import checks the Minecraft version and loader first, and removes an old mod with the same Mod ID to avoid a crash. Import backs up the old environment first; the last 5 backups can be restored in game.

## How files are transferred

Mods, resource packs and shaders that are publicly listed are matched by hash on Modrinth. On import they are downloaded directly from Modrinth, with the MCIM mirror tried first in China. These files do not go through the relay and do not use relay quota.

Only unlisted files and small config files go through the relay. The release jar includes a demo relay run by the author. The home screen shows the 6h and 24h usage. If there is no network, the mod disables itself and says so.

For heavy or long-term use, run your own relay server, see below.

## Server

Source is in this repository: `mc-sync-mod/` is the client mod, `mc-sync-server/` is the relay server. Both need Java 21.

Build the server:

```bash
cd mc-sync-server
gradle bootJar
```

Edit `application.properties`:

```properties
server.port=8080
mcsync.storage-dir=./mc-sync-data
mcsync.ttl-hours=24
mcsync.max-downloads=10

mcsync.quota.upload-6h-mb=100
mcsync.quota.upload-24h-mb=300
mcsync.quota.download-6h-mb=200
mcsync.quota.download-24h-mb=500

# Must match ModConfig.SIGNING_SECRET in the client
mcsync.hmac-secret=YOUR_CUSTOM_SECRET_KEY
```

Run it:

```bash
java -Xmx512m -jar mc-sync-server-0.6.0.jar
```

To point a client at your own server, edit `SERVER_URL` and `SIGNING_SECRET` in `mc-sync-mod/src/main/java/com/mcsync/config/ModConfig.java`, then:

```bash
cd mc-sync-mod
gradle build
```

The jar is in `mc-sync-mod/build/libs/`.

## License

[MIT License](LICENSE)

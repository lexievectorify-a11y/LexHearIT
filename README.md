# LexHearIT

<img src="./assets/Icon-LexHearIT.jpeg" height="88" alt="LexHearIT app icon">

A Material 3 music player for Android — local library first, with YouTube search and playback.

[![Latest release](https://img.shields.io/github/v/release/lexievectorify-a11y/LexHearIT?include_prereleases)](https://github.com/lexievectorify-a11y/LexHearIT/releases)
[![License](https://img.shields.io/github/license/lexievectorify-a11y/LexHearIT)](https://www.gnu.org/licenses/gpl-3.0)

[<img src="assets/badge_github.png" alt="Get it on GitHub" height="40">](https://github.com/lexievectorify-a11y/LexHearIT/releases/latest)

## About

LexHearIT is a rebranded, locally focused fork of [OuterTune](https://github.com/OuterTune/OuterTune),
which itself is a fork of [InnerTune](https://github.com/z-huang/InnerTune). It keeps the local music
library and player, and adds YouTube video search and playback resolved **on the device** — every
request goes out through the user's own internet connection, with no backend or proxy service involved.

## Features

- **Local library** — scans your music folders via MediaStore, with custom tag extraction
- **Local playback** — MP3, OGG, FLAC and other formats supported by Android
- **YouTube search** — use the existing search bar to find videos online
- **YouTube playback** — on-device InnerTube resolution using the VISIONOS client, so playback is not
  affected by the datacenter-IP 403 errors seen in older clients
- Material 3 design with a LexHearIT theme, icon and accent palette
- Multiple queues, synchronized lyrics (LRC / TTML), sleep timer and Android Auto support
- Android 8 (Oreo, API 26) and higher

> [!NOTE]
> Online playback depends on YouTube's private InnerTube API. Client versions change from time to
> time; if playback starts failing again, the client definitions in `AudioResolver.kt` need updating.

## Screenshots

The gallery in [`assets/gallery`](./assets/gallery) shows the upstream base UI and will be refreshed
with LexHearIT screenshots as builds are tested on devices.

## Building

Local builds require Android SDK 37 and JDK 21 (see [`CONTRIBUTING.md`](./CONTRIBUTING.md)).
The repository also builds via GitHub Actions:

- Pushing to `canary` (or opening a pull request) runs `build.yml`, which builds `assembleCoreDebug`
  and uploads an installable debug APK artifact.
- Release and pre-release workflows are manual (`workflow_dispatch`) and require signing secrets
  (`KEYSTORE`, `KEYSTORE_PROPERTIES`) in the repository settings.

## Help & Support

For bug reports or feature requests, open a [GitHub issue](https://github.com/lexievectorify-a11y/LexHearIT/issues).

## Attribution

This project builds on the work of:

- [OuterTune](https://github.com/OuterTune/OuterTune) and [InnerTune](https://github.com/z-huang/InnerTune)
- [Gramophone](https://github.com/FoedusProgramme/Gramophone) — lyrics parser and playback helpers
- [Musicolet](https://play.google.com/store/apps/details?id=in.krosbits.musicolet) — inspiration for the local player

Licensed under [GPL-3.0](./LICENSE).

## Disclaimer

This project and its contents are not affiliated with, funded, authorized, endorsed by, or in any way
associated with YouTube, Google LLC or any of its affiliates and subsidiaries. Any trademark, service
mark, trade name, or other intellectual property rights used in this project are owned by the
respective owners.

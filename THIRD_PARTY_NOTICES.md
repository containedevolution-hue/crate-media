# Third-party components

- QR images are generated locally with [qrcode-generator 2.0.4](licenses/web/qrcode-generator-LICENSE.txt). Android scans with JourneyApps ZXing Android Embedded and ZXing Core, listed in the [Android notices](licenses/android/INDEX.md).

Crate media's original code is Apache 2.0. Existing components retain their own licenses. This repository does not claim ownership of them or change their terms.

- **Rust server dependencies:** The exact resolved versions are in `Cargo.lock`. The [Rust dependency notices](licenses/rust/INDEX.md) give each dependency's license, source download and copied license/notice files. SQLite is included through the bundled SQLite binding and is public domain. Components with source-availability conditions can be obtained from the linked exact upstream crate sources.

- **Android:** AndroidX, Jetpack Compose, Media3, Android support tooling and Kotlin components use Apache 2.0 or the licenses identified in the [Android notices](licenses/android/INDEX.md). The Android app includes its dependency notices as assets. The Gradle wrapper is an unmodified Apache 2.0 component from the Gradle project; its license and notice are in `licenses/gradle`.

- **Game emulation:** The bundled binjgb Game Boy and Game Boy Color core is MIT licensed, copyright Ben Smith. Its [license and source information](licenses/games/binjgb/component.txt) accompany the Windows/browser bundle and Android player. Original cartridge files are supplied by the person using Crate media.

- **Browser:** Hls.js is BSD-2-Clause; its copyright and license are in `licenses/web`. esbuild and TypeScript are build tools and are not runtime hosted services. Bundled legal comments remain beside the browser bundle.

- **FFmpeg and FFprobe:** Separate local programs, not included in the public Crate media packages. FFmpeg's license depends on how its publisher built it; a build with GPL-enabled components retains those terms. The installer can use the official Windows Package Manager entry `Gyan.FFmpeg`. See [FFmpeg legal information](https://ffmpeg.org/legal.html), [FFmpeg source](https://ffmpeg.org/download.html#get-sources), and the installed build publisher's notices. Installing or copying those programs locally does not relicense them as Apache 2.0.

- **Caddy:** Separate local Apache 2.0 program downloaded unmodified from [Caddy releases](https://github.com/caddyserver/caddy/releases/tag/v2.11.9). The installer checks the pinned publisher digest. Its release archive includes licenses; those remain in its installed directory. [Caddy source and license](https://github.com/caddyserver/caddy/tree/v2.11.9) include its dependency notices.

- **DuckDNS and public certificate authorities:** Optional network services for address updates and HTTPS certificate issuance. They do not supply the media player or relay media. Their own service terms apply.

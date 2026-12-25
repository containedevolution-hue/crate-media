# Build and release

Game player source and its locally bundled binjgb core live under `web/src/games`. The web build assembles `web/dist/games`; Android's build copies that output into its generated assets directory. Game code and the WebAssembly core load only when Play opens a cartridge. Android therefore also requires the web Node dependencies. The core's MIT license ships with both products.

`artwork/crate-media-original.png` is the original identity artwork. `scripts/prepare-artwork.ps1` prepares its browser PNG, Android-safe PNG and multi-resolution Windows ICO after an artwork change. Commit those runtime formats with the original. Windows resource compilation embeds the ICO in the server and installer; the installer also assigns it to the Start shortcuts. Android copies its PNG into generated resources during the build.

Builds require Windows x64, Rust with the MSVC toolchain and Visual C++ build tools, Node.js/npm, JDK 17 or newer compatible with Gradle, and Android SDK platform/build tools 36. FFmpeg/FFprobe and Caddy are runtime programs installed separately. No hosted build or runtime account is required for local builds.

```powershell
Set-Location web
npm ci
npm run build
Set-Location ..
cargo build --release --locked
```

For local development, set `CRATE_MEDIA_DATA` to a private directory outside the source tree, then run `target\release\crate-media.exe serve`. `CRATE_MEDIA_WEB` can select the compiled browser directory; otherwise a packaged server uses its adjacent `web` folder. `crate-media.exe manage` opens the locally unlocked management page. Never print or share its owner-key fragment.

Android's `local.properties` supplies the local SDK location. Run `android\gradlew.bat :app:assembleDebug` from the Android directory for a development APK. For a release APK use `scripts\build-android.ps1`. It creates or reuses a private keystore under the current user's LocalAppData; a different keystore cannot update an existing installation. Back up that key and its private password file separately. Neither belongs in GitHub or a release archive.

`scripts\package.ps1` builds the Windows server and browser, assembles the portable ZIP, and builds the small Rust installer with that ZIP embedded. It does not install the service or open an app. The setup payload does not redistribute FFmpeg or Caddy: the installer locates/installs FFmpeg and downloads the pinned, checksum-verified Caddy release. Necessary dependency licenses are included in the package. Run `scripts\collect-notices.py` after dependency changes before packaging; it requires downloaded Cargo and Gradle dependencies.

The standalone repository publishes directly to `main` on GitHub. Publish only completed source and artifacts; do not stage personal data, credentials or generated build folders. `scripts\publish.ps1 -Version 0.4.3` requires a clean, pushed main checkout and creates an immutable tagged release with SHA-256 hashes. Never overwrite an existing release to replace a different build. This project does not use Contained Evolution's Cloudflare publishing targets.

Builds and signing checks are allowed. Chris performs the experience walkthrough. Do not run browser or playback acceptance checks or add general test suites without his request. A narrowly scoped security check must name its concern and use disposable files.

## Source ownership

| Area | Maintained source | Verification |
|---|---|---|
| Home server | `src/` | Server tests and local pairing checks |
| Browser and handheld assets | `web/` | Web build |
| Android app | `android/app/src/main/java/` | Android build and playback checks |
| Android license notices | `licenses/android/` and `NOTICE` | Run `gradlew.bat :app:mergeDebugAssets` from `android/` and inspect the merged `notices/` folder |
| Distribution | `scripts/` | Inspect portable package contents before publishing |

The Android build generates the notice assets through `android/notices.gradle.kts`. Edit the source notices and refresh dependency notices with the collector. Keep generated files out of the source tree.

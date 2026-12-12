# Crate media

## What it is

- Your own movies, TV shows and music, streamed from your home Windows computer. Open Crate media on an Android phone or in a computer's browser. The home computer and media drive must stay on and connected.

- A standalone, open-source project. Your collection, connection keys and device approvals stay on your home computer. Contained Evolution sign-in and storage are not involved. There is no Crate media subscription or media relay.

- This is the first release. Android and Windows packages are in [Downloads](https://github.com/containedevolution-hue/crate-media/releases). Installable builds and your own playback checks are separate; please report problems through [GitHub Issues](https://github.com/containedevolution-hue/crate-media/issues).

## How you use it

- On Windows, download and run **Crate-media-Setup.exe**. Approve the Windows administrator prompt. The installer uses FFmpeg already installed on the computer, or installs it through Windows Package Manager. It downloads Caddy for secure connections. The browser player is included. See [installation and internet connection](docs/install.md).

- Open **Crate media** from the Windows Start menu. Open **Server → Choose a folder** and choose **Movies**, **TV Shows** or **Music**. If Windows has not allowed the background service to read a private folder, use **Add media folders** in the Start menu. That helper grants read access only to the folder you select.

- Use **Home**, **Movies**, **TV Shows**, **Music** and **Search** to browse. Choose a title, then **Play** or **Resume**. Shows are grouped by show and season. For reliable automatic grouping, keep each show in its own folder and include an episode number such as `S01E02` in each file name. Music uses the artist, album and track information already inside each song when available.

- Open a title's **Edit details** to supply its title, artwork or other information yourself. A local `poster.jpg`, `cover.jpg` or `folder.jpg` beside your media can provide initial artwork. No online artwork service is needed.

- For your phone, finish the secure address setup first. Install **Crate-media-Android.apk** from Downloads. In the Windows **Server** page, create a pairing code. Enter the HTTPS address and code in Android. Compare the short verification text on both devices, then approve the phone on the computer. Pair another computer by opening that same HTTPS address in its browser. Device approvals happen only on the home computer.

- In the player, choose audio, subtitles and quality when needed. **Original** asks for direct playback when the device supports it. Otherwise the computer prepares a compatible stream. Changing position in a prepared stream starts a fresh stream from that point. Playback begins after a small buffer; it does not download your entire collection.

## Tools and capabilities inside it

- Movie shelves, TV shows with seasons and episodes, albums, artists, songs and search. Artwork and details can be edited on a paired device.

- Music playlists, a play queue, previous and next, shuffle and repeat. Android music continues with the screen locked and supplies system media, Bluetooth and notification controls. Android pauses video when the app leaves the foreground.

- Shared playback progress and **Continue watching** across your approved devices. This first release has one owner and one shared library rather than separate viewer profiles.

- Local server controls for folders, scanning, pairing, approving and revoking devices, and the secure address. Revoking a device stops its active streams and prevents further access.

- Direct file streaming where supported, remuxing where possible, and temporary video or audio conversion where needed. Video conversion tries NVIDIA, Windows Media Foundation, then an available software encoder. These are attempts, not a promise that every codec or graphics driver will work. Two streams can be prepared at a time. Other compatible files can play directly.

- Playback uses ordinary device buffering and a rolling server cache. A buffer can run out if the internet or home computer disconnects. This release does not offer an offline movie download button, disc copying, casting, TV apps or automatic internet metadata.

- Repeated cards, shelves, details and player controls follow the [screen templates](docs/layouts.md).

## Connected tools

- FFmpeg and FFprobe read file information and prepare streams locally. Caddy provides HTTPS and renews certificates. These are local open-source programs with their own licenses; they do not host your collection. See [third-party notices](THIRD_PARTY_NOTICES.md).

- An optional DuckDNS address follows changes to your home internet address. DuckDNS receives your address update, not the movie stream. A domain you already own can be used instead. Public certificate services receive the hostname needed to issue its certificate. Your router must forward the selected internet ports to the home computer.

- No direct connection to a Contained Evolution app or tool is included. The [versioned API](docs/api.md) allows a future player to connect with the same device approval process.

## Your work

- Original media stays in its selected folders. Crate media reads it in place. Editing a title, changing artwork, removing a folder or uninstalling the program does not rewrite or delete the original files.

- Library details, artwork copies, playlists, progress, approved devices and private connection settings are kept on your home computer. Temporary prepared streams are kept separately and removed after playback expires. The default cache allowance is 2 GB; exceeding it ends prepared streams so the temporary cache can be cleared.

- Back up your media separately. Back up the private Crate media data folder if you want to preserve your edits, playlists and approvals. That folder contains access keys: keep its backup private and never put it on GitHub. See [installation](docs/install.md) for its location.

- Disconnecting a drive leaves its titles visible as unavailable. Reconnecting it allows later scans to find them again. Disconnected folders cannot supply new streams.

Original Crate media code is [Apache 2.0](LICENSE). [Build instructions](docs/build.md) are available for contributors.

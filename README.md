# Crate media

## What it is

- Your own movies, TV shows, music and classic handheld games, supplied from your home Windows computer. Open Crate media on an Android phone or in a computer's browser. The home computer and media drive must stay on for files that are not kept on the phone.

- A standalone, open-source project. Your collection, connection keys and device approvals stay on your home computer. Contained Evolution sign-in and storage are not involved. There is no Crate media subscription or media relay.

- This is a preview release. Android and Windows packages are in [Downloads](https://github.com/containedevolution-hue/crate-media/releases). Installable builds and your own playback checks are separate; please report problems through [GitHub Issues](https://github.com/containedevolution-hue/crate-media/issues).

## How you use it

- To connect a private assistant, follow [Sessions setup](docs/install.md#sessions). On Windows choose **Sessions → Owner access → Owner QR code**. On Android tap **Scan QR code** on the first pairing screen or in **Connection** if media already works. Match the text and choose **Approve owner** on Windows. The phone confirms owner access and opens Sessions. You can also enter codes manually as described in the setup guide. Only give an owner code to your own device. It allows reading Codex conversations, sending work to your computer and responding to supported command approvals.

- On Windows open **Crate media** from Start and choose **Sessions** in the top navigation. Choose **Conversations** for your chats, **Replies** for playback or **Owner access** to pair a phone or revoke owner access. **Settings** lets you choose a workspace, speech speed and automatic reading or announce and wait. The collector keeps working when you close the browser. Keep the browser open for spoken playback.

- Open **Sessions**. Follow conversations for new answers, or choose **New session**. Type or **Dictate**, check the destination and words with **Review**, then press **Send**. Sending follows that conversation. **Unfollow** stops collecting future replies. **Archive** archives the conversation in Codex. A request requiring your attention appears in the session and on the conversation list. Inspect the command and working folder before choosing **Approve once** or **Decline**. Other prompts and work started in another client may require the original computer or app.

- Connect an earpiece and choose **Start listening**. The default pauses playing media while each answer is read. **Settings** lets you lower media volume, announce the name and wait for Play, show a notification, or collect silently. Set a different choice inside any conversation. Use **Replies** to revisit an answer. Android notification settings, battery limits and audio routing affect delivery. Choose **Stop** to end listening.

- On Windows, **Dictate** focuses your message for Windows + H. On Android, tap **Voice command** and say “Open” and a session name, “New session”, “Define” and a term, “Play”, “Pause”, “Previous”, “Next”, “Repeat” or “Stop”. A matched name opens a conversation from the loaded list. Headsets that send a Next command can use the button action you choose in Settings. Dictation and commands use your installed speech recognizer. Activate them with the button.

- In **Dictionary**, search by term or meaning, filter by subject, hear a definition or save a short explanation with one discussion reference. Reading a definition during a reply returns to the interrupted sentence.

- In **Connections**, choose the built-in device voice or supply an ElevenLabs key and select a voice. ElevenLabs receives spoken text. OpenRouter receives the selected text or media details when you request a summary or description. These optional services can incur charges. Enter your own credentials only on a trusted owner device. Disconnect a provider to remove its stored key. Enable **MCP** (Model Context Protocol) to let a configured local assistant search media and submit edits. Review suggestions before applying them. Supply artwork or lyrics you can use.

- Choose **Settings → Sign out of Sessions** to clear private access on this phone. If the phone is offline or lost, **Owner access → Revoke access** on Windows disconnects all owner devices. Your media library has separate pairing and storage.

- On Windows, download and run **Crate-media-Setup.exe**. Approve the Windows administrator prompt. The installer uses FFmpeg already installed on the computer, or installs it through Windows Package Manager. It downloads Caddy for secure connections. The browser player is included. See [installation and internet connection](docs/install.md).

- Open **Crate media** from the Windows Start menu. Open **Server** and choose **Add movies**, **Add TV shows**, **Add music** or **Add games**. If Windows has not allowed the background service to read a private folder, use **Add media folders** in the Start menu. That helper grants read access only to the folder you select.

- Use **Home**, **Movies**, **TV Shows**, **Music**, **Games** and **Search** to browse. Choose a title, then **Play** or **Resume**. Shows are grouped by show and season. For reliable automatic grouping, keep each show in its own folder and include an episode number such as `S01E02` in each file name. Music uses the artist, album and track information already inside each song when available.

- Open a title's **Edit details** to supply its title, artwork or other information yourself. A local `poster.jpg`, `cover.jpg` or `folder.jpg` beside your media can provide initial artwork. No online artwork service is needed.

- For your phone, finish the secure address setup first. Install **Crate-media-Android.apk** from Downloads. On the Windows **Server** page, choose **Media QR code** for shared devices or **Owner QR code** for your own phone with Sessions. Tap **Scan QR code** on Android and allow camera access. For manual entry choose **Create pairing code** and enter the address and code on Android. Compare the short verification text on both devices, then approve the phone on the computer. Pair another computer by opening that same HTTPS address in its browser. Device approvals happen only on the home computer.

- In the player, choose audio, subtitles and quality when needed. **Original** asks for direct playback when the device supports it. Otherwise the computer prepares a compatible stream. Changing position in a prepared stream starts a fresh stream from that point. Playback begins after a small buffer; it does not download your entire collection.

- In Android, open a title and choose **Keep on phone**. Open **On phone** to see transfer status, or turn on **Keep full library**. Turn that choice off to stop automatically selecting future titles. Remove individual downloads from their title details. Removing a download leaves the home original in place.

- In **On phone**, select **Music**, **Movies**, **TV** or **Games**, then **Add files from phone**. After adding files, their collection opens so you can choose one immediately. Open **On phone** again for the file list and short copy status near the top. **Watch folder** also finds new files in a folder you choose. Android grants access only to your selections. Keep those originals available until their copies finish.

- Use **Sync now** on Wi-Fi. Android also schedules background sync, but may delay it while saving battery. Transfers resume after interruptions. Separate additions with matching filenames get numbered names, such as `Song (1).mp3`. A retry of the same transfer does not create an extra copy.

- For a direct Wi-Fi or wired connection, see **Server → Local connection** on the computer. In Android **On phone → Wi-Fi / USB**, use **Find computer addresses**, choose the matching private address and **Save and sync**. For a cable, connect USB and enable **USB tethering** in the phone's connection settings, then select the computer's USB network address. A cable connection depends on device support; it is not ordinary USB file browsing. Clear the optional address to return to the normal home address on Wi-Fi.

## Tools and capabilities inside it

- Open **Games → Add games** in the browser to add Game Boy (`.gb`) or Game Boy Color (`.gbc`) files, or a ZIP containing them. Each cartridge must be under 16 MB. A ZIP can be up to 32 MB, with up to 50 cartridges and 128 MB unpacked. Other consoles are not supported. You supply the game files; none are included. Nintendo owns the Game Boy names and has no connection with Crate media. **Server → Add games** can also index a folder containing unpacked cartridges.

- On Android, open **Games → Add games from phone → Add files from phone**. You can add cartridges or ZIP collections. Phone cartridges use the same Wi-Fi copying and **Keep on phone** controls as the rest of the collection. Folder watching finds unpacked `.gb` and `.gbc` files.

- Choose a game and **Play**. The player fills the screen and has **A**, **B**, **START**, **SELECT** and two joysticks: one for left/right and one for up/down. Open the round **☰** control at the bottom left for settings; the options scroll sideways in their own bottom strip. **Use D-pad** or **Use joysticks** changes the control immediately. **Orientation** chooses automatic, locked portrait or locked landscape. Browsers that cannot lock physical rotation still apply the chosen player layout; Android locks the device orientation. **✕** closes the game and returns to your collection.

- Hold a direction while pressing **A** or **B**, or hold **B** and press **A** at the same time. Each button stays held until you release it. You can slide across the connected D-pad, including diagonals. Jumping, running and repeated taps follow the game’s own controls. Crate does not add double-jump or rapid-fire actions.

- Game settings also offer **Pause**, **Resume** and sound on/off. Keyboard controls are arrows or W/A/S/D for direction, X for A, Z for B, Enter for Start and Shift for Select. Leaving the player pauses the game; choose **Resume** to continue.

- Movie shelves, TV shows with seasons and episodes, albums, artists, songs and search. Artwork and details can be edited on a paired device.

- Music playlists, a play queue, previous and next, shuffle and repeat. Android music continues with the screen locked and supplies system media, Bluetooth and notification controls. Android pauses video when the app leaves the foreground.

- Shared playback progress and **Continue watching** across your approved devices. The collection has one owner and one shared library rather than separate viewer profiles.

- Local server controls for folders, scanning, pairing, approving and revoking devices, and the secure address. Revoking a device stops its active streams and prevents further access.

- Direct file streaming where supported, remuxing where possible, and temporary video or audio conversion where needed. Video conversion tries NVIDIA, Windows Media Foundation, then an available software encoder. These are attempts, not a promise that every codec or graphics driver will work. Two streams can be prepared at a time. Other compatible files can play directly.

- Playback uses ordinary device buffering and a rolling server cache. A buffer can run out if the internet or home computer disconnects. Choose **Keep on phone** in Android title details to download the original for offline playback. Offline files must be playable by the phone itself; the computer can prepare compatible streams only while connected. Disc copying, casting, TV apps and automatic internet metadata are not included.

- Repeated cards, shelves, details and player controls follow the [screen templates](docs/layouts.md).

## Connected tools

- FFmpeg and FFprobe read file information and prepare streams locally. Caddy provides HTTPS and renews certificates. These are local open-source programs with their own licenses; they do not host your collection. See [third-party notices](THIRD_PARTY_NOTICES.md).

- An optional DuckDNS address follows changes to your home internet address. DuckDNS receives your address update, not the movie stream. A domain you already own can be used instead. Public certificate services receive the hostname needed to issue its certificate. Your router must forward the selected internet ports to the home computer.

- No direct connection to a Contained Evolution app or tool is included. The [versioned API](docs/api.md) allows a future player to connect with the same device approval process.

## Your work

- Game progress is kept automatically on the device where you play, separately from the original cartridge. Returning to that game on the same device resumes it. Cartridge file copying does not synchronize game progress between devices. Clearing browser data or uninstalling Android removes that device's game progress. Games and their progress do not use Contained Evolution Account storage. Previously stored CE cartridges remain there; download and add them to Crate explicitly if you want them in this collection.

- The app's Windows, Android and browser artwork uses the [original black record crate](artwork/crate-media-original.png): a CM monogram on the record and a ticket tucked into the crate.

- Sessions uses the current Windows profile and its signed-in Codex account. Each home computer serves one active owner workspace at a time. Use separate Windows profiles for separate owners. Sign out and revoke owner devices before switching profiles. New profiles start with empty dictionaries. The private dictionary, waiting replies, saved progress and protected provider keys stay under the Windows profile. Applied library edits are visible to people with media access. Lyrics stay in the owner's private collection. Assistant providers and Android speech services have their own data practices.

- Original media stays in its selected folders. Crate media reads it in place. Phone uploads create additional originals in the computer's private Crate media data folder under **incoming**, grouped into movies, TV, music and games. Back up that folder too. It appears as a media folder on the Server page after the first completed copy. Editing a title, changing artwork, removing a folder or uninstalling the program does not rewrite or delete the original files.

- Library details, artwork copies, playlists, progress, approved devices and private connection settings are kept on your home computer. Temporary prepared streams are kept separately and removed after playback expires. The default cache allowance is 2 GB; exceeding it ends prepared streams so the temporary cache can be cleared.

- Android keeps downloaded originals in its private app storage. Uninstalling Android removes those downloads and its local library records. Files you selected from Android Files remain in their original locations. A local library listing and playback progress remain available offline; progress is sent home when syncing returns. Revoking a phone stops future server access, but cannot erase files already downloaded to it.

- Back up your media separately. Back up the private Crate media data folder if you want to preserve your edits, playlists and approvals. That folder contains access keys: keep its backup private and never put it on GitHub. See [installation](docs/install.md) for its location.

- Disconnecting a drive leaves its titles visible as unavailable. Reconnecting it allows later scans to find them again. Disconnected folders cannot supply new streams.

Original Crate media code is [Apache 2.0](LICENSE). [Build instructions](docs/build.md) are available for contributors.

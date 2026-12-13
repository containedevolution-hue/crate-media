# Screen templates

These are the reusable layouts for the browser and Android interfaces. Use the same control names and content order when adding another instance.

- **Navigation:** Crate media identity, then Home, Movies, TV Shows, Music, Games, Sessions for the unlocked Windows owner, and Search. Browser Server controls appear only for the locally unlocked owner. Android Connection supplies the server address and pairing entry. Android On phone opens storage and transfer controls.

- **Poster card:** Artwork or a title initial, a progress strip when partly watched, then title and a short supporting line. Movies and shows use portrait artwork. Music albums and artists use square artwork. Selecting the card opens the relevant title or group.

- **Shelf:** Section title above a horizontal row of cards. Home uses Continue watching, Movies, TV shows, Music and Games. A shelf with no items is omitted. An empty collection has a short heading and an Add or Choose folders action when available.

- **Collection grid:** Page heading followed by consistent cards. TV show cards open episodes, with All seasons and one choice per season. Album and artist cards open songs. Search has its input above results.

- **Title details:** Kind, show or artist; title; duration and episode information when relevant; description; then Play or Resume, Play from beginning when available, Edit details, and Keep on phone or Remove phone download on Android. A phone original waiting for upload explains that status instead of offering server edits. Songs also offer Add to queue and Add to playlist. Close returns to the previous collection.

- **Song row:** Track position or artwork when available, title, artist and album, then queue and details actions. Playlists use the same title information with reorder and remove actions.

- **Player:** Current title and media area, preparation or error text when needed, full-title seek bar with elapsed and total time, transport controls, then applicable quality/audio/subtitle choices. Queue, shuffle and repeat remain accessible. Minimize or the docked player keeps controls available while browsing.

- **Forms and dialogs:** A clear purpose, fields with visible names, a named action and Close or Cancel. Folder administration and connection secrets belong on the home computer. Pairing offers Media QR code, Owner QR code and manual entry. Android opens Scan QR code in a rounded window in the current orientation. The heading and close button sit above the camera preview, Start camera, Or choose a QR image and the instructions. Show the verification text before approval. Approval and the Android confirmation identify the access level.

- **Phone storage:** On phone heading and Close; Music/Movies/TV/Games choices; Add files from phone and Sync now; brief transfer or error status; a bounded file list with title, copy status and Remove entry or Remove copy; Keep full library; Watch folder and Stop watching. Wi-Fi / USB expands the optional computer address, Find computer addresses and Save and sync. Successful import closes this dialog and opens the corresponding collection. File titles open details. Removing a phone entry preserves its original and any completed computer copy.

All screens use charcoal, warm neutral text and red highlights. Artwork comes from the person's collection. No navy blue, externally hosted fonts, remote sample posters or invented library entries are used.

- **Game player:** Full-screen charcoal player with the title and an always available close X at the top. Portrait puts the game display and Start/Select above the two joysticks or connected D-pad and A/B buttons. Landscape places directional controls on the left, display and Start/Select in the middle, and A/B on the right. A reserved bottom strip contains the round three-line settings control at the left. It opens options toward the right; the options scroll horizontally within that strip. The strip never overlays the display or controls. The left/right joystick never sends up/down, and the up/down joystick never sends left/right. The connected cross D-pad accepts sliding and diagonals. Direction, A, B, Start and Select have independent held states for simultaneous presses and repeated taps. Options are the immediate joysticks/D-pad toggle, Automatic/Lock portrait/Lock landscape, Pause/Resume and Sound on/off.

- **Game importing:** Browser Games uses the existing section heading, cards and details, with Add games alongside the heading. Android Games uses the same collection layout and opens On phone for adding files. Server uses its existing folder choices with Add games. ZIP contents supply cartridge files only; no archive directory becomes a destination path.

- **App artwork:** White background, black lattice crate, black vinyl record with a coral CM crate monogram label, and an ivory ticket with the visible endings of Crate and Media. The original is in [artwork](../artwork/crate-media-original.png). Windows, Android and browser icon formats derive from it.

- **Owner navigation** adds Sessions beside Android's On phone and Connection. Sessions, Dictionary, Connections and Settings share a horizontally scrolling selector and listening controls. In the Windows owner view, Sessions uses the same chips as Music for Conversations, Replies, Dictionary, Connections, Settings and Owner access. Owner access keeps the device count, code and revoke action together. Shared users see only the media navigation.
- **Conversation row** shows the name, follow state and short distinguishing ID. The conversation opens with its name, actions, notification choice, messages, draft and send controls. Each approval shows the requesting session, folder, reason and command where provided.
- **Dictionary entry** shows term and full name, definition, then one discussion reference. Read and Edit follow the definition. Subject filters and search use the same entry.
- **Connection panel** shows provider name, what it receives, optional credential field and connect or disconnect action. The media proposal shows its title, field and proposed replacement before Apply or Reject.

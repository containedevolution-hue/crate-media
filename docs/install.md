# Install and connect

## Windows home computer

1. Download **Crate-media-Setup.exe** from the [release page](https://github.com/containedevolution-hue/crate-media/releases). Windows x64 is required. The first installer is not signed with a commercial Windows publisher certificate, so Windows may show an unknown-publisher message. Check the release's SHA-256 file before running it.
2. Run the installer and approve the administrator prompt. Windows Package Manager is needed if FFmpeg is not installed already. Caddy is downloaded from its publisher and checked against a pinned SHA-256 digest. Installation needs internet access.

   The administrator window names the step being performed. Wait for the Crate media completion message. If installation stops, its message gives the failed step, the Windows error and the location of the setup details. You can run a newer installer over an unfinished installation; existing library data and media are preserved.
3. Open **Crate media** from the Start menu. Choose folders in **Server**. The background service runs as **Local Service**, without administrator rights. Use the Start menu's **Add media folders** helper for a folder that Windows has not made readable to the service. The helper asks for administrator approval and grants **read and execute**, not write, to that selected folder and inheriting children.
4. Keep the computer awake while you want to stream. Windows sleep, a disconnected drive, a stopped service or an internet outage prevents streaming. A laptop should be connected to power for extended playback.

The installer places programs in `C:\Program Files\Crate media` and private library data in `C:\ProgramData\Crate media`. The data folder is restricted to the installing owner, Windows administrators, System and Local Service. It contains `owner.key`, the library database, connection settings, artwork copies, HTTPS certificate data and temporary streams. Do not share it or expose it through a file server.

The local management address is `http://127.0.0.1:43821`. Use the Start menu shortcut to unlock it. It listens only on the home computer. Do not forward port 43821, share its owner key, or copy the shortcut's unlocked address to another person.

## A secure address for your phone

The default direct connection is:

`phone → your HTTPS hostname → your router → Caddy on the home computer → Crate media`

Your media travels over your own home internet connection. Crate media does not operate a relay or charge for bandwidth. The home and mobile internet providers still supply the connection.

1. Create a free hostname at [DuckDNS](https://www.duckdns.org/), or use an existing domain. A new paid domain is not required. If using an existing domain, point its DNS record directly at your home internet address rather than a proxy that is not intended for video streaming.
2. In **Server → Secure internet connection**, enter `https://your-name.duckdns.org`. Enter the DuckDNS name without `.duckdns.org` and its token. Leave the token field blank later to keep the saved token. It is never displayed back to a paired device.
3. In your router, reserve a local IP address for the home computer. Forward **TCP 80** and **TCP 443** to that computer's same ports. Port 80 allows certificate issuance and redirects visitors to HTTPS; media uses HTTPS on 443. The Windows installer creates narrow firewall rules for Caddy on those two TCP ports. It does not change your router.
4. Caddy starts when an HTTPS hostname is configured and requests a public certificate. The computer, DNS and router forwarding must all be ready. Address updates and certificate renewal happen automatically while the service runs. The Server page reports setup information; a saved address alone does not prove outside access works.
5. On the phone, use mobile data to open the HTTPS address. Do not bypass a certificate warning. Then pair the phone. Some routers do not send the public address back into the home network; outside access and home Wi-Fi behavior can differ.

If the router's internet address is shared upstream through carrier-grade NAT, direct port forwarding may not work. You would then need a public address from the provider or a separately chosen VPN/relay approach. Crate media does not silently switch to a hosted relay.

Only paired devices can read the collection. The public website offers the limited pairing request flow. Server administration is blocked at the HTTPS front door and checked again by the local server. A recoverable media collection does not replace protecting the computer and access keys.

## Android

1. Download **Crate-media-Android.apk** from the release page on your phone. Android may ask you to allow installation from the browser you used to download it. The APK is signed with the project's own release key; later APK updates must use that same key.
2. On Windows choose **Server → Media QR code** for a shared device or **Owner QR code** for media and private Sessions together. On Android tap **Scan QR code** and allow camera access. The camera opens inside the app without turning the screen. Point it at the code or tap **Or choose a QR image** to read a saved picture. Use **×** to close. The scan supplies the address and temporary code. If the phone already plays media, use **Connection → Scan QR code** for owner access without disconnecting. For manual media pairing, open Crate media and enter your server's HTTPS address, a device name and the 10-character media code from **Server → Create pairing code** on Windows. Dashes appear automatically as you type. You can also paste a code with or without dashes.
3. Match the verification text and choose **Approve media** or **Approve owner** on the computer. Only approve owner access for your own phone. Android confirms the access level when connected. A code expires after five minutes and is consumed by a request. The resulting device credential is stored with Android Keystore protection.
4. Use **Connection → Reconnect** after restoring the home connection. Revoke a lost phone from the computer's **Server** page. Clearing app data or reinstalling may require pairing again.

## Updates and removal

Run a newer Windows installer over the current installation. It stops the service, replaces the programs, preserves the private library and starts the service again. Update Android with a newer APK from the same project.

Use **Uninstall Crate media** from the Windows Start menu to remove the service, its firewall rules, shortcuts and installed programs. Media and private ProgramData remain. Folder read permissions remain because the selected folder may have other uses; remove **Local Service** access in that folder's Windows Security settings if desired.

The portable ZIP contains the server, browser player, manuals and installation helpers for people who want to run it themselves. Extract it, open `crate-media.exe` and leave its server window open. Then double-click **Open Crate media.cmd** beside it to open your library in the browser. Closing the server window stops the portable server. Close that window before running the ordinary installer.

The portable ZIP does not include FFmpeg or Caddy, an already configured internet address, or an automatic background service. Use the installer for the ordinary setup.

## Sessions

1. Pair Android with Crate media normally. On the computer, sign into Codex in your personal Windows profile. The background collector requires Python 3.11 or newer, Windows and internet access for its dependencies. Run the included **scripts/sessions/install.ps1** in PowerShell as that user. It places the collector in your local Listening Inbox folder and starts it at sign-in. Sign out of Windows and back in after upgrading the collector. A computer running an older Listening Inbox uses its existing database.
2. To share the secure address, place an empty file named `listening-inbox.enabled` in the Crate media data folder and restart the CrateMedia service. Existing owners who already enabled this connection can skip this step. Removing that file and restarting disconnects the service. A restart interrupts streaming.
3. Open **Crate media** from the Windows Start menu and select **Sessions** in the top navigation. Under **Settings**, choose the workspace folder for new Codex conversations. The default is a private Workspace folder. Choose **Owner access → Owner QR code** to pair as described above. Creating another owner code replaces the previous one. For manual entry after approving the phone for media, use **Owner access → Create code** to get a separate 16-character code valid for five minutes. Open Android **Connection → Owner access** and enter it. Use **Show code** to check the letters and **Hide code** to cover them again. Never give this code to a media guest. Windows must stay signed in and awake.
4. For an optional local MCP connection, enable MCP under **Sessions → Connections**. In your assistant's local server settings choose standard input and output. Use the Python program in your local Listening Inbox folder under **app → .venv → Scripts → python.exe** and pass the full path to **app → media_tools.py** as the single argument. The server exposes media search and proposals only. Review pending changes in **Connections**. Disable MCP to stop tool access. Keep API keys out of assistant messages.
5. To move to another owner, revoke all owner devices and sign out of Windows. The next owner uses their own Windows profile, Codex account, companion installation and owner codes. Media permissions and copies on the phone are managed separately.


## Updating phone storage and syncing

Install the newer Windows setup on the home computer and install the newer Android APK over the existing app. Keep the existing Android app installed so its pairing remains available. Existing media folders, server settings and device approvals are retained.

Android **On phone** manages local files and Wi-Fi transfers. Downloaded copies use the phone app's private storage. Your selected Android Files originals remain where you put them. Files copied from Android arrive in **incoming** inside the Windows Crate media data folder and become library entries after scanning. Include incoming media in your backup.

For a cable, Android must offer USB tethering and Windows must recognize its network adapter. Ordinary charging or USB file-transfer mode alone does not provide this connection. Open the computer's **Server → Local connection** after enabling tethering; choose its USB adapter address in Android **On phone → Wi-Fi / USB**, then **Save and sync**. HTTPS still uses your existing home name and certificate. A configured private address has no internet fallback. Clear it after disconnecting if you want normal Wi-Fi sync through the home address.

USB tethering can offer the phone's mobile internet to Windows. Keep Windows using its home connection for internet access so home-address updates continue to describe the home connection. A cable is optional; use Wi-Fi until the actual phone/cable setup has been checked.

Android decides when background work can run. **Sync now** requests an immediate job; leaving the app open can help during the first large copy. Battery-saving settings or a force stop can postpone jobs. Transfers resume from saved offsets. Wi-Fi is required unless you explicitly select a private direct connection for USB.

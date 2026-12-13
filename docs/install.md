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
2. In **Server → Secure internet address**, enter `https://your-name.duckdns.org`. Enter the DuckDNS name without `.duckdns.org` and its token. Leave the token field blank later to keep the saved token. It is never displayed back to a paired device.
3. In your router, reserve a local IP address for the home computer. Forward **TCP 80** and **TCP 443** to that computer's same ports. Port 80 allows certificate issuance and redirects visitors to HTTPS; media uses HTTPS on 443. The Windows installer creates narrow firewall rules for Caddy on those two TCP ports. It does not change your router.
4. Caddy starts when an HTTPS hostname is configured and requests a public certificate. The computer, DNS and router forwarding must all be ready. Address updates and certificate renewal happen automatically while the service runs. The Server page reports setup information; a saved address alone does not prove outside access works.
5. On the phone, use mobile data to open the HTTPS address. Do not bypass a certificate warning. Then pair the phone. Some routers do not send the public address back into the home network; outside access and home Wi-Fi behavior can differ.

If the router's internet address is shared upstream through carrier-grade NAT, direct port forwarding may not work. You would then need a public address from the provider or a separately chosen VPN/relay approach. Crate media does not silently switch to a hosted relay.

Only paired devices can read the collection. The public website offers the limited pairing request flow. Server administration is blocked at the HTTPS front door and checked again by the local server. A recoverable media collection does not replace protecting the computer and access keys.

## Android

1. Download **Crate-media-Android.apk** from the release page on your phone. Android may ask you to allow installation from the browser you used to download it. The APK is signed with the project's own release key; later APK updates must use that same key.
2. Open Crate media and enter your server's HTTPS address, a device name and a fresh pairing code created on the home computer.
3. Match the verification text and approve the request on the home computer. A code expires after five minutes and is consumed by a request. The resulting device credential is stored with Android Keystore protection.
4. Use **Connection → Reconnect** after restoring the home connection. Revoke a lost phone from the computer's **Server** page. Clearing app data or reinstalling may require pairing again.

## Updates and removal

Run a newer Windows installer over the current installation. It stops the service, replaces the programs, preserves the private library and starts the service again. Update Android with a newer APK from the same project.

Use **Uninstall Crate media** from the Windows Start menu to remove the service, its firewall rules, shortcuts and installed programs. Media and private ProgramData remain. Folder read permissions remain because the selected folder may have other uses; remove **Local Service** access in that folder's Windows Security settings if desired.

The portable ZIP contains the server, browser player, manuals and installation helpers for people who want to run it themselves. Extract it, open `crate-media.exe` and leave its server window open. Then double-click **Open Crate media.cmd** beside it to open your library in the browser. Closing the server window stops the portable server. Close that window before running the ordinary installer.

The portable ZIP does not include FFmpeg or Caddy, an already configured internet address, or an automatic background service. Use the installer for the ordinary setup.

## Optional Listening Inbox connection

On a computer running Listening Inbox, the owner can enable its phone connection by placing an empty file named `listening-inbox.enabled` in the Crate media data folder and restarting the CrateMedia service. Remove that file and restart to turn the connection off. Restarting interrupts streams.

Listening Inbox uses the same secure address. Open **Phone access** in Listening Inbox on Windows to create its own pairing code. A Crate media device approval gives no access to your replies. Choose **Revoke access** in Listening Inbox to disconnect that phone.

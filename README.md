# Armory Download Manager

Android 10 or newer.

## What is inside
- **Downloads:** up to 32 connections per file, pause and resume, queue, speed limit, Wi-Fi only.
  Keeps going with the screen off and picks up again after network changes.
- **Browser:** uses Android System WebView (the Chromium engine), with ad and tracker blocking
  and a "Media" button for direct video and audio links.
- **AI:** an assistant that searches the web, reads pages, checks direct file links and shows
  download cards. Nothing downloads until you tap Download.
- **Videos:** VLC based player for videos on your phone, and HLS (.m3u8) live streams you can
  watch and record.
- **Accent color:** eight choices in Settings.
- **VPN:** WireGuard. Import a `.conf` file from your VPN provider or your own server.

## Set up the AI assistant
1. Open the **AI** tab and tap **Setup**.
2. Pick Gemini, Claude, or another OpenAI compatible service, and paste your own API key.
   Gemini keys come from aistudio.google.com, Claude keys from console.anthropic.com.
3. Tap **Show available models** to change the model, then **Save**.

The service you choose receives your messages and any page you tick "Include the open Browser
page" for. Your cookies are never sent to it. Usage limits and charges are set by that service.
Without a key you can still paste a link into the tab to find its direct file links.

## Background downloads
When the app first downloads something it asks to run without battery limits. Allow it, or turn
it on later under **Settings > Background downloading**. Some phone makers also need Armory to
be locked in the recent apps list or set to "No restrictions" in their own battery settings.

## Get the APK from GitHub
1. Create a new repository on github.com (tick "Add a README file").
2. **Add file > Upload files**, choose `ArmoryDownloadManager.zip`, then **Commit changes**.
3. **Add file > Create new file**. Name it exactly `.github/workflows/build-apk.yml`,
   paste the contents of `build-apk.yml`, then **Commit changes**.
4. Open the **Actions** tab and wait for "Build APK" to finish with a green tick.
5. Open **Releases** on the repository page and download `ArmoryDownloadManager.apk`.
6. Open the file on your phone and allow installing from your browser when Android asks.

If the build fails, open the failed run, tap the red step and copy the error text.

## Limits
- Download speed is capped by your connection and by the server. Extra connections help only
  when the server supports partial requests.
- Encrypted or DRM protected streams, DASH streams, HLS with separate audio or byte ranges
  cannot be recorded.
- The ad blocker works by domain. It cannot remove ads served from the same domain as the
  video, such as YouTube's.
- No VPN server is included, and there is no kill switch.
- Wi-Fi and mobile data are not combined.
- The assistant can be wrong. Check the file name, size and site before you download.
  Its web search can be refused by the search site, and it cannot see links that a page only
  creates with scripts unless you share that page from the Browser tab.
- Web videos that need a sign in may not play in the player.
- The VLC engine makes the APK much larger. It is built for ARM phones only.
- This is a debug build for your own devices. Each GitHub build is signed with a new key, so
  uninstall the old version before installing a newer one (files in Download/Armory stay).
- Never upload a VPN `.conf` file to GitHub.

## Third party
- LibVLC for Android (`org.videolan.android:libvlc-all` 3.7.7) by VideoLAN, GNU LGPL 2.1 or
  later. Source: https://code.videolan.org/videolan/libvlcjni . Some bundled codecs carry their
  own licences, so check them before publishing the app to others.
- WireGuard tunnel library (`com.wireguard.android:tunnel`), Apache License 2.0.
  WireGuard is a registered trademark of Jason A. Donenfeld.
- Optional block list downloaded in the app: StevenBlack/hosts (MIT).

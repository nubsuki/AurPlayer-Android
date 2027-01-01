<div align="center">

<img src="docs/banner.png" alt="AurPlayer, a simple Android app for YouTube Music" width="100%" />

<br />
<br />

[![Download for Android](https://img.shields.io/badge/Download_for_Android-E60A5A?style=for-the-badge&logo=android&logoColor=white)](https://github.com/nubsuki/AurPlayer-Android/releases/latest)
[![Buy Me a Coffee](https://img.shields.io/badge/Buy_Me_a_Coffee-FFDD00?style=for-the-badge&logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/nubsuki)

[![Release](https://img.shields.io/github/v/release/nubsuki/AurPlayer-Android?style=flat-square&color=E60A5A)](https://github.com/nubsuki/AurPlayer-Android/releases)
[![Downloads](https://img.shields.io/github/downloads/nubsuki/AurPlayer-Android/total?style=flat-square&color=E60A5A)](https://github.com/nubsuki/AurPlayer-Android/releases)
[![Stars](https://img.shields.io/github/stars/nubsuki/AurPlayer-Android?style=flat-square&color=E60A5A)](https://github.com/nubsuki/AurPlayer-Android/stargazers)
[![License](https://img.shields.io/github/license/nubsuki/AurPlayer-Android?style=flat-square&color=E60A5A)](LICENSE)

[Features](#features) · [Screenshots](#screenshots) · [Download](#download) · [Library](#library) · [Plugins](#plugins) · [Other versions](#other-versions)

</div>

AurPlayer plays YouTube Music on your phone, and keeps playing when you leave the app. It is made with Kotlin, and the build was made with help of Claude.

## Features

- **Background play**: keeps the music playing with the screen off, with controls in the notifications.
- **Listen Along**: host a party, or join an open one, and hear the same music at the same time. It works with the Windows app too, and you can see the open parties at [aurplayer.nubsuki.xyz](https://aurplayer.nubsuki.xyz).
- **Library**: plays music from your own Navidrome server, also when you have no internet.
- **Plugins**: add optional features from a zip.
- **Update notice**: tells you when a new version is out.

Tap the gear at the top of the app to open the settings.

## Screenshots

<table align="center">
  <tr>
    <td align="center"><img src="docs/home.png" alt="YouTube Music in AurPlayer" width="190" /></td>
    <td align="center"><img src="docs/player.png" alt="A song playing" width="190" /></td>
    <td align="center"><img src="docs/controls.png" alt="The music controls in the notifications" width="190" /></td>
    <td align="center"><img src="docs/listen-along.png" alt="Hosting a party in Listen Along" width="190" /></td>
  </tr>
  <tr>
    <td align="center"><strong>Home</strong></td>
    <td align="center"><strong>Player</strong></td>
    <td align="center"><strong>Controls</strong></td>
    <td align="center"><strong>Listen Along</strong></td>
  </tr>
</table>

## Download

AurPlayer needs Android 11 or newer, and is not on the Play Store.

1. Get the `.apk` file from [Releases](https://github.com/nubsuki/AurPlayer-Android/releases/latest).
2. Open it on your phone. Android may ask you to allow installs from your browser first.

To update, install the new version the same way. Your sign-in and plugins stay.

## Library

Library is a separate player for your own music. It works with [Navidrome](https://www.navidrome.org) and other servers with the Subsonic API.

1. Open the settings and tap **Library** at the top.
2. Log in with your server's address, your username and your password.

Keep playlists on your phone for when you have no internet, or let the app save songs while you play them.

Tap **Online** to go back to YouTube Music. The app opens in the mode you used last.

Servers need HTTPS, except in your home network. The app does not keep your password, only an encrypted login token. When you log out, you can keep your saved songs or delete them.

## Plugins

AurPlayer comes without plugins. You can find optional ones in [AurPlayer-Plugins](https://github.com/nubsuki/AurPlayer-Plugins).

1. Download the zip of each plugin you want from [its releases](https://github.com/nubsuki/AurPlayer-Plugins/releases/latest). You do not need to extract it.
2. In AurPlayer, open the settings and tap **+** in the **Plugins** tab.
3. Pick a zip. Do this again for each plugin.

> [!WARNING]
> Only install plugins you trust, because they can see and change your YouTube Music page.

## Other versions

| App | Works on | About |
| --- | --- | --- |
| [AurPlayer-Rust](https://github.com/nubsuki/AurPlayer-Rust) | Windows, for now | The new desktop version |
| [AurPlayer-Electron](https://github.com/nubsuki/AurPlayer) | Windows, Linux and macOS (experimental) | The first desktop version |

Compared with the Electron version, the Rust version is **over 95% smaller**, and uses **18 to 34% less memory** and **34 to 43% less CPU**. See [how it was measured](https://github.com/nubsuki/AurPlayer-Rust#performance).

## Disclaimer

This is an independent open-source project and is not affiliated with, endorsed by, or sponsored by YouTube, Google LLC, or Alphabet Inc.

## License

AurPlayer for Android uses the [GNU General Public License v3.0](LICENSE).

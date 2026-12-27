<p align="center"><img src="docs/icon.png" width="96" alt=""></p>
<h1 align="center">SyncDeck for Android</h1>
<p align="center"><b>Your phone and PC, in step.</b></p>
<p align="center">
  <a href="https://github.com/athathin/SyncDeck-Android/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/athathin/SyncDeck-Android?label=release&color=7C5CFF"></a>
  <img alt="Android 8 and later" src="https://img.shields.io/badge/Android-8%2B-2B2F3A">
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/github/license/athathin/SyncDeck-Android?color=2B2F3A"></a>
</p>
<p align="center">
  <a href="https://github.com/athathin/SyncDeck-Android/releases/latest/download/SyncDeck.apk"><b>Download the APK</b></a> ·
  <a href="https://github.com/athathin/SyncDeck">SyncDeck for Windows</a> ·
  <a href="https://github.com/athathin/AppDeck#the-deck-apps">The Deck apps</a>
</p>

<p align="center"><img src="docs/screenshots/home.png" width="240" alt="Home"> <img src="docs/screenshots/updates.png" width="240" alt="Settings › System"></p>

SyncDeck for Android keeps folders the same on the phone and your PC over your home Wi-Fi, backs up the camera, shows each one's photos on the other, sends files and the clipboard both ways, and shows the phone's notifications and calls on the PC. It talks only to your own PC, encrypted.

## Show, Don't Tell

| Feature | Preview |
| :-- | :-- |
| **Home**<br>The PC, quick send of files and the clipboard, camera backup and synced folders. | <a href="docs/screenshots/home.png"><img src="docs/screenshots/home.png" width="240" alt="Home"></a> |
| **Settings**<br>Laid out like every Deck app: SyncDeck's own sections, a light or dark look (Appearance), and System: updates by itself, Check now, the release notes and Uninstall. | <a href="docs/screenshots/updates.png"><img src="docs/screenshots/updates.png" width="240" alt="Settings › System"></a> |

## Everything it does

- **Folder sync** both ways or one way, with a 30-day bin of what was replaced or removed.
- **Camera backup** of new photos and videos.
- **Photos** both ways: the PC's Pictures folder on the phone, and the phone's photos and videos on the PC, to open, copy, save,
  share or delete.
- **Send** files from the share menu, and the **clipboard** (text) both ways.
- **Notifications on the PC**, with reply and dismiss there.
- **Calls on the PC**: answer or decline from the PC, start calls from it.
- **Stay connected** while on your home Wi-Fi, so the PC reaches the phone at once.

## Downloads

- [**SyncDeck.apk**](https://github.com/athathin/SyncDeck-Android/releases/latest/download/SyncDeck.apk): the latest version, for Android 8 and later. Open it on the phone; Android asks once to allow installing apps from your browser or file manager.
- [All releases and their notes](https://github.com/athathin/SyncDeck-Android/releases).
- On the PC: [SyncDeck for Windows](https://github.com/athathin/SyncDeck).

## Updates

SyncDeck keeps itself up to date from this page's releases (**Settings › System**, on by default): once a day, when it opens, it downloads the latest release and hands it to Android's installer, which may ask you to confirm. After an update the **release notes** show what changed, once (*Don't show again* turns that off; Settings shows them any time). [Report a bug, request a feature, or share a thought](https://github.com/athathin/SyncDeck-Android/issues/new/choose).

## Build from source

With JDK 17 or later and the Android SDK (Android Studio has both):

```powershell
git clone https://github.com/athathin/SyncDeck-Android
cd SyncDeck-Android
.\gradlew.bat assembleRelease
```

Your own build is signed with your own key, so Android installs it only in place of the release APK after that one is removed (and the release updates won't install over your build).

## The Deck apps

SyncDeck for Android is one of the Deck apps: small Windows (and Android) apps that work offline, in the same look. [AppDeck](https://github.com/athathin/AppDeck) installs and updates all of them.

| | App | What it's for |
| :-: | :-- | :-- |
| <img src="https://raw.githubusercontent.com/athathin/AppDeck/main/docs/icon.png" width="32" alt=""> | [AppDeck](https://github.com/athathin/AppDeck) | One place for all the Deck apps: open, install, update and remove them, PC and phone. |
| <img src="https://raw.githubusercontent.com/athathin/BarDeck/main/docs/icon.png" width="32" alt=""> | [BarDeck](https://github.com/athathin/BarDeck) | A floating bar in place of the Windows 11 taskbar, with its own Start, search, Alt+Tab and quick settings. |
| <img src="https://raw.githubusercontent.com/athathin/ChatDeck/main/docs/icon.png" width="32" alt=""> | [ChatDeck](https://github.com/athathin/ChatDeck) | Offline AI chat on your own PC (Ollama), with a Code mode and a memory. |
| <img src="https://raw.githubusercontent.com/athathin/CleanDeck/main/docs/icon.png" width="32" alt=""> | [CleanDeck](https://github.com/athathin/CleanDeck) | Uninstaller that also removes the leftovers, with a backup of everything it removes. |
| <img src="https://raw.githubusercontent.com/athathin/DiskDeck/main/docs/icon.png" width="32" alt=""> | [DiskDeck](https://github.com/athathin/DiskDeck) | Shows what fills your drives as a map of blocks, with clean-up and duplicates. |
| <img src="https://raw.githubusercontent.com/athathin/FileDeck/main/docs/icon.png" width="32" alt=""> | [FileDeck](https://github.com/athathin/FileDeck) | File manager with tabs, two folders side by side, instant search, previews and fast copying. |
| <img src="https://raw.githubusercontent.com/athathin/GameDeck/main/GameDeck/Assets/icon.png" width="32" alt=""> | [GameDeck](https://github.com/athathin/GameDeck) · [for Android](https://github.com/athathin/GameDeck-Android) | Every PC game launcher in one library, with a controller-driven Big Picture mode. |
| <img src="https://raw.githubusercontent.com/athathin/MusicDeck/main/docs/icon.png" width="32" alt=""> | [MusicDeck](https://github.com/athathin/MusicDeck) · [for Android](https://github.com/athathin/MusicDeck-Android) | Music player for your own files, plus streaming from YouTube, SoundCloud and Bandcamp. |
| <img src="https://raw.githubusercontent.com/athathin/NetDeck/main/docs/icon.png" width="32" alt=""> | [NetDeck](https://github.com/athathin/NetDeck) | The devices on your network, watched from the tray, with alerts, health and tools. |
| <img src="https://raw.githubusercontent.com/athathin/PackDeck/main/docs/icon.png" width="32" alt=""> | [PackDeck](https://github.com/athathin/PackDeck) | Archive tool on 7-Zip: open, extract and create .zip, .7z, .rar and more from the right-click menu. |
| <img src="https://raw.githubusercontent.com/athathin/PlanDeck/main/docs/icon.png" width="32" alt=""> | [PlanDeck](https://github.com/athathin/PlanDeck) · [for Android](https://github.com/athathin/PlanDeck-Android) | Notes, tasks, calendar and reminders, with desktop sticky notes and a phone app. |
| <img src="https://raw.githubusercontent.com/athathin/SenseDeck/main/docs/icon.png" width="32" alt=""> | [SenseDeck](https://github.com/athathin/SenseDeck) | Hardware monitor: temperatures, loads, fans, battery and drive health, with history and alerts. |
| <img src="https://raw.githubusercontent.com/athathin/SpecDeck/main/docs/icon.png" width="32" alt=""> | [SpecDeck](https://github.com/athathin/SpecDeck) | Everything that's in your PC, part by part, with upgrade advice and reports that are safe to share. |
| <img src="https://raw.githubusercontent.com/athathin/SyncDeck/main/docs/icon.png" width="32" alt=""> | [SyncDeck](https://github.com/athathin/SyncDeck) · **for Android** | Keeps folders in step between your PC and phone over Wi-Fi, plus phone notifications and calls on the PC. |
| <img src="https://raw.githubusercontent.com/athathin/TapDeck/main/docs/icon.png" width="32" alt=""> | [TapDeck](https://github.com/athathin/TapDeck) · [for Android](https://github.com/athathin/TapDeck-Android) | Turns your phone into a button panel for your PC: programs, games, keys and more, one tap each. |
| <img src="https://raw.githubusercontent.com/athathin/TidyDeck/main/docs/icon.png" width="32" alt=""> | [TidyDeck](https://github.com/athathin/TidyDeck) | Boxes on your desktop that keep its files and shortcuts in order. |

## License

[MIT](LICENSE). Copyright (c) 2026 athathin.

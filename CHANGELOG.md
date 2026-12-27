# Changelog

What changed in each version of SyncDeck. The newest version is always on the
[releases page](https://github.com/athathin/SyncDeck-Android/releases/latest), and SyncDeck installs it by itself (Settings › System).

## 0.3.10 (27 Dec 2026)

New (with SyncDeck 0.4.9 on the PC):
- The PC knows this phone's battery level and whether it is charging, while the phone stays connected.
- "Calls on the PC" also tells the PC about a call in progress, and shows the last calls there. Android asks for the call log first:
  Settings › Notifications & calls › Allow.
- The PC is told which notifications are missed calls, and the number to call back.

Fixed:
- Buttons that open their app, such as YouTube's "Play", did nothing when pressed on the PC. Android wants SyncDeck to have "Display over other
  apps" for that: Settings › Notifications & calls › Allow. A locked phone turns its screen on and asks to be unlocked first.
- A ringing call went away on the PC after half a second when the phone showed its full-screen call page.
- A file you edit on the phone while a sync runs is left alone until the next sync, instead of being replaced by the PC's copy.
- Two "phone copy" files made in the same minute no longer replace each other.

## 0.3.1 (23 Dec 2026)

Changed:
- Pairing directions name the PC's Settings › Phone, where pairing is now.

Fixed:
- When the PC's address changes, the phone finds it again by itself, also when the PC is on this phone's own hotspot. Before, it had
  to be paired again.

## 0.3.0 (22 Dec 2026)

New:
- Photos: the pictures and videos on the PC. Tap to open; the ⋮ menu has Open with, Copy, Save as, Share and Delete. Needs
  SyncDeck 0.4.0 on the PC.
- This phone's photos show up on the PC's new Photos page (Settings › PC › Photos turns it off).

## 0.2.2 (22 Dec 2026)

Changed:
- Looking for a new version no longer runs into GitHub's limit of 60 checks an hour, which all your apps and devices on one connection
  share. If GitHub still says no, the app tells you when to try again instead of showing "403".

Fixed:
- Release notes that couldn't be loaded right after an update are shown the next time the app opens.

## 0.2.1 (22 Dec 2026)

Fixed:
- A synced folder that is gone from the phone (renamed, SD card out), or that can't be read, is no longer taken for an emptied
  one, which removed its files on the PC too. Nothing is removed any more, and SyncDeck says what's wrong.
- Picking another PC folder for a synced folder no longer removes the phone's files: the two are compared afresh.
- One folder that can't be synced no longer keeps the others from syncing.

## 0.2.0 (19 Dec 2026)

New:
- **Light theme**: Settings › Appearance has Dark, Light and Follow the phone, like the PC apps. The look changes at once.
- **Settings**, laid out like every Deck app's: SyncDeck's own sections (PC, Notifications & calls, Permissions),
  then Appearance, System (updates and Uninstall) and Support (donate, GitHub page, report a problem).
  The pairing screen has a gear too, so Settings can be opened before pairing.
- **Uninstall** from Settings › System.

## 0.1.1 (13 Dec 2026)

New:
- **Sent notifications** have their own channel, "Sent to the PC", and pop up like the "files from the PC" ones
  instead of sitting silently in the shade. When some files couldn't be sent, the note says so in the same way.

## 0.1.0 (13 Dec 2026)

The first release on GitHub. Version numbers start again from 0.1.0 here.

New:
- **Updates**: SyncDeck installs new versions from GitHub by itself, once a day when it opens (Android may ask you
  to confirm; Settings › Updates, on by default). Check now, any time, from the same place.
- **Release notes** after each update: what changed, as updates and bug fixes, with a link to report a bug, request a
  feature, or share a thought. Settings › Updates shows them again, or turns them off.

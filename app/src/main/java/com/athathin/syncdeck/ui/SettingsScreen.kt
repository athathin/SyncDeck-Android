package com.athathin.syncdeck.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.athathin.syncdeck.Calls
import com.athathin.syncdeck.Engine
import com.athathin.syncdeck.MainActivity
import com.athathin.syncdeck.MainViewModel
import com.athathin.syncdeck.MirrorListener
import com.athathin.syncdeck.updates.DeckSettings
import com.athathin.syncdeck.updates.Kit
import com.athathin.syncdeck.updates.SettingsPage

/** SyncDeck's settings, laid out like every Deck app's: its own sections, then Appearance, System and Support. */
@Composable
fun SettingsScreen(vm: MainViewModel, activity: MainActivity, tick: Long) {
    val paired = remember(tick) { vm.store.pc != null }
    val own = buildList {
        if (paired) add(SettingsPage("PC", Icons.Filled.Computer, "Connection, clipboard, unpair") { PcPage(vm, tick) })
        add(SettingsPage("Notifications & calls", Icons.Filled.Notifications, "This phone's notifications and calls on the PC") { AlertsPage(vm, activity, tick) })
        add(SettingsPage("Permissions", Icons.Filled.Lock, "Files access, notification settings") { PermissionsPage(activity, tick) })
    }
    DeckSettings(pages = own, onClose = { vm.showSettings = false })
    if (vm.pickingApps) AppsPicker(vm.store) { vm.pickingApps = false }
}

@Composable
private fun PcPage(vm: MainViewModel, tick: Long) {
    val store = vm.store
    val pc = remember(tick) { store.pc }
    var confirmUnpair by remember { mutableStateOf(false) }

    Kit.Heading("Connection")
    Kit.SwitchCard("Stay connected", "While on Wi-Fi, SyncDeck keeps in touch with the PC: text copied there arrives here at once, files sent from it come down, and folders it changed sync right away. Shows a quiet notification. Off: it checks every 15 minutes and when you open the app.",
                   remember(tick) { store.stayConnected }) { vm.stayConnected(it) }

    Kit.Heading("Clipboard")
    Kit.SwitchCard("Text copied on the PC comes to this phone's clipboard", null, remember(tick) { store.clipFromPc }) { store.clipFromPc = it }
    Kit.Card {
        Kit.Note("To send this phone's clipboard to the PC: the \"Send clipboard\" button, the notification's button, or add the \"Send clipboard to PC\" tile to Quick Settings.")
    }

    Kit.Heading("Photos")
    Kit.SwitchCard("Show this phone's photos on the PC", "The Photos page of SyncDeck on the PC shows this phone's photos and videos, and can open, save, share or delete them (deleted ones wait in this app's bin for 30 days). Needs \"Stay connected\".",
                   remember(tick) { store.photosOnPc }) { store.photosOnPc = it }

    Kit.Heading("Paired PC")
    Kit.Card {
        Kit.Title(pc?.name ?: "")
        Kit.Note(pc?.hosts?.joinToString(", ") ?: "")
        Kit.Note("Encrypted, home network only; the app talks only to this PC.")
        Kit.SmallButton("Unpair", Modifier.padding(top = 10.dp), danger = true) { confirmUnpair = true }
    }

    if (confirmUnpair) AlertDialog(
        onDismissRequest = { confirmUnpair = false },
        containerColor = Pd.Panel,
        title = { Text("Unpair from ${pc?.name}?") },
        text = { Text("Syncing stops. Files stay on the phone and on the PC. To sync again, pair again.") },
        confirmButton = { TextButton(onClick = { confirmUnpair = false; vm.unpair() }) { Text("Unpair", color = Pd.Bad) } },
        dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AlertsPage(vm: MainViewModel, activity: MainActivity, tick: Long) {
    val store = vm.store
    val access = remember(tick) { MirrorListener.hasAccess(activity) }

    Kit.Heading("Notifications")
    Kit.Card {
        val mirror = remember(tick) { store.mirrorNotes }
        val pcWants = remember(tick) { store.state?.notifications }
        SwitchRow("Notifications on the PC", "This phone's notifications show up on the PC, with their buttons: reply to messages there, and closing one there clears it here. Needs \"Stay connected\" and the home Wi-Fi.",
                  mirror) { vm.mirror(it, activity) }
        if (mirror) {
            if (!access) {
                Spacer(Modifier.height(6.dp))
                Muted("SyncDeck needs notification access: turn it on for SyncDeck on the page that opens.", 13, Pd.Warn)
                Muted("If Android says it's a restricted setting: open App info, tap ⋮ (top right) › Allow restricted settings, then try again.", 12)
                Row {
                    TextButton(onClick = activity::askForNotificationAccess) { Text("Give access") }
                    TextButton(onClick = activity::openAppInfo) { Text("App info") }
                }
            } else if (pcWants == false) {
                Spacer(Modifier.height(6.dp))
                Muted("The PC isn't showing them: turn on \"Show the phone's notifications\" in SyncDeck's Settings there (SyncDeck 0.2 or newer).", 12, Pd.Warn)
            }
            if (access && !remember(tick) { MirrorListener.canOpenApps(activity) }) {
                Spacer(Modifier.height(6.dp))
                Muted("Some buttons open their app, such as YouTube's \"Play\". For those to work from the PC, Android wants SyncDeck to have \"Display over other apps\".", 12, Pd.Warn)
                Row {
                    TextButton(onClick = activity::askToOpenApps) { Text("Allow") }
                    TextButton(onClick = activity::openAppInfo) { Text("App info") }
                }
            }
            TextButton(onClick = { vm.pickingApps = true }) {
                val off = remember(tick) { store.mirrorBlocked.size }
                Text(if (off == 0) "Apps: all" else "Apps: all but $off")
            }
        }
    }

    Kit.Heading("Calls")
    Kit.Card {
        val calls = remember(tick) { store.callAlerts }
        val missing = remember(tick) { Calls.missing(activity) }
        SwitchRow("Calls on the PC", "A call ringing here rings on the PC too: answer it there (then talk on the phone or earbuds), decline it, or decline with a text. Calls can also be started from the PC (its tray menu), finding people by name.",
                  calls) { vm.calls(it, activity) }
        if (calls) {
            if (!access) {
                Spacer(Modifier.height(6.dp))
                Muted("Calls are noticed through notification access: turn it on for SyncDeck.", 13, Pd.Warn)
                TextButton(onClick = activity::askForNotificationAccess) { Text("Give access") }
            }
            if (missing.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                val what = missing.map {
                    when (it) {
                        android.Manifest.permission.ANSWER_PHONE_CALLS -> "answering"
                        android.Manifest.permission.CALL_PHONE -> "calling"
                        android.Manifest.permission.READ_CONTACTS -> "contacts"
                        android.Manifest.permission.READ_CALL_LOG -> "recent calls"
                        else -> "texts"
                    }
                }
                Muted("Not allowed yet: ${what.joinToString(", ")}. If Android won't ask again: App info › Permissions.", 12, Pd.Warn)
                Row {
                    TextButton(onClick = activity::askForCallPermissions) { Text("Allow") }
                    TextButton(onClick = activity::openAppInfo) { Text("App info") }
                }
            }
        }
    }
}

@Composable
private fun PermissionsPage(activity: MainActivity, tick: Long) {
    val files = remember(tick) { Engine.hasFiles(activity) }
    Kit.Card {
        Kit.Title("All files access")
        Kit.Note(if (files) "On." else "Off. SyncDeck needs it to sync folders and save files from the PC.")
        if (!files) Kit.SmallButton("Turn on", Modifier.padding(top = 10.dp), onClick = activity::askForFiles)
    }
    Kit.Card {
        Kit.Title("Notifications")
        Kit.Note("Which of SyncDeck's own notifications Android shows (sync, sent files, Stay connected).")
        Kit.SmallButton("Notification settings", Modifier.padding(top = 10.dp), onClick = activity::openNotificationSettings)
    }
}

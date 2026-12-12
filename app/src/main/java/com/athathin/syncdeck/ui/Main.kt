package com.athathin.syncdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.athathin.syncdeck.BuildConfig
import com.athathin.syncdeck.Engine
import com.athathin.syncdeck.MainActivity
import com.athathin.syncdeck.MainViewModel
import com.athathin.syncdeck.Page
import com.athathin.syncdeck.data.Direction
import com.athathin.syncdeck.data.FolderView
import java.io.File
import kotlinx.coroutines.delay

/** The app: pairing first; then Home, Folders, Sent & received and the bin, with Settings from the top bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Main(vm: MainViewModel, activity: MainActivity) {
    val tick by vm.store.changed.collectAsState()
    val pc = remember(tick) { vm.store.pc }
    if (pc == null) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { PairScreen(vm, activity::scan) }
        return
    }
    Scaffold(
        containerColor = Pd.Background,
        topBar = {
            TopAppBar(
                title = { Text(when (vm.page) { Page.Home -> "SyncDeck"; Page.Folders -> "Folders"; Page.Files -> "Sent & received"; Page.Bin -> "Bin" }, fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = { vm.syncNow() }) { Icon(Icons.Filled.Sync, contentDescription = "Sync now") }
                    IconButton(onClick = { vm.showSettings = true }) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Pd.Background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Pd.Panel) {
                for ((p, icon, label) in listOf(
                    Triple(Page.Home, Icons.Filled.Home, "Home"),
                    Triple(Page.Folders, Icons.Filled.Folder, "Folders"),
                    Triple(Page.Files, Icons.Filled.SwapVert, "Sent"),
                    Triple(Page.Bin, Icons.Filled.Delete, "Bin"),
                )) {
                    NavigationBarItem(selected = vm.page == p, onClick = { vm.page = p }, icon = { Icon(icon, contentDescription = null) }, label = { Text(label) })
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (vm.page) {
                Page.Home -> HomePage(vm, activity, tick)
                Page.Folders -> FoldersPage(vm, tick)
                Page.Files -> FilesPage(vm, activity, tick)
                Page.Bin -> BinPage(vm, activity, tick)
            }
            vm.message?.let { text ->
                LaunchedEffect(text) {
                    delay(4500)
                    if (vm.message == text) vm.message = null
                }
                Snackbar(Modifier.align(Alignment.BottomCenter).padding(12.dp), containerColor = Pd.Key, contentColor = Pd.Text,
                         action = { TextButton(onClick = { vm.message = null }) { Text("OK") } }) { Text(text) }
            }
        }
    }
    if (vm.showSettings) SettingsDialog(vm, activity, tick)
    vm.picking?.let { folder ->
        FolderPicker(
            title = "Phone folder for ${folder.name}",
            start = vm.store.links[folder.id]?.let(::File) ?: File(Engine.receivedDir().parentFile?.parentFile, "SyncDeck/${folder.name}"),
            suggest = folder.name,
            onPick = { vm.picking = null; vm.linkFolder(folder, it) },
            onCancel = { vm.picking = null },
        )
    }
    if (vm.pickingNew) {
        FolderPicker(
            title = "Phone folder to sync",
            start = Engine.receivedDir().parentFile?.parentFile ?: File("/storage/emulated/0"),
            suggest = null,
            onPick = { dir -> vm.pickingNew = false; vm.newFolder(dir, Direction.BOTH) },
            onCancel = { vm.pickingNew = false },
        )
    }
    vm.editing?.let { DirectionDialog(vm, it) }
}

// ---------- pieces ----------

@Composable
fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(16.dp)).background(Pd.Panel)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(16.dp),
    ) { content() }
}

@Composable
fun Muted(text: String, size: Int = 13, color: Color = Pd.Muted, lines: Int = Int.MAX_VALUE) =
    Text(text, color = color, fontSize = size.sp, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
fun SwitchRow(title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Pd.Text, fontSize = 15.sp)
            if (detail != null) Muted(detail, 12)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = on, onCheckedChange = onChange)
    }
}

fun ago(ms: Long): String {
    if (ms <= 0) return "never"
    val s = (System.currentTimeMillis() - ms) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> "${s / 3600} h ago"
        else -> java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))
    }
}

fun size(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
    else -> "%.2f GB".format(bytes / 1073741824.0)
}

private fun LazyListScope.gap() = item { Spacer(Modifier.height(80.dp)) }

// ---------- home ----------

@Composable
private fun HomePage(vm: MainViewModel, activity: MainActivity, tick: Long) {
    val store = vm.store
    val busy by Engine.busy.collectAsState()
    val pc = store.pc ?: return
    val state = remember(tick) { store.state }
    val problem = remember(tick) { store.problem }
    val hasFiles = remember(tick) { Engine.hasFiles(activity) }
    val camera = remember(tick) { store.cameraFolder != null }
    val statuses = remember(tick) { store.statuses }
    val last = statuses.values.maxOfOrNull { it.at } ?: 0L

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
        if (!hasFiles) item {
            Card(onClick = activity::askForFiles) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = Pd.Warn)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Allow access to the phone's files", color = Pd.Text, fontWeight = FontWeight.SemiBold)
                        Muted("To sync folders and save files from the PC, SyncDeck needs \"All files access\". Tap to turn it on.")
                    }
                }
            }
        }
        item {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val ok = problem == null && store.lastContact > 0 && System.currentTimeMillis() - store.lastContact < 30 * 60_000
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (ok) Pd.Good else if (problem != null) Pd.Warn else Pd.Faint))
                    Spacer(Modifier.width(10.dp))
                    Text(pc.name, color = Pd.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                Muted(problem ?: if (state?.paused == true) "Folder syncing is paused on the PC." else "Last sync ${ago(last)}")
                if (busy != null) {
                    Spacer(Modifier.height(10.dp))
                    Muted(busy!!, 12, lines = 1)
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Pd.Accent, trackColor = Pd.Key)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.syncNow() }) { Icon(Icons.Filled.Sync, null); Spacer(Modifier.width(6.dp)); Text("Sync now") }
                }
            }
        }
        item {
            Card {
                Text("Quick send", color = Pd.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Spacer(Modifier.height(4.dp))
                Muted("Files go to the PC's \"From phone\" folder; in any app you can also Share › Send to PC. Text copied on the PC lands on this phone's clipboard.")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = activity::pickFilesToSend) { Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Send files") }
                    OutlinedButton(onClick = activity::sendClipboard) { Icon(Icons.Filled.ContentPaste, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Send clipboard") }
                }
            }
        }
        item {
            Card {
                SwitchRow("Camera backup", "New photos and videos (DCIM/Camera) go to the PC when you're home. Removing them on the phone keeps them on the PC.", camera) { vm.camera(it) }
                if (camera) store.cameraFolder?.let { id ->
                    state?.folders?.firstOrNull { it.id == id }?.let { Muted("On the PC: " + it.pcPath, 12, lines = 2) }
                    statuses[id]?.let { s -> Muted("Last backup ${ago(s.at)} · ${s.report.files} files", 12) }
                }
            }
        }
        item {
            val linked = state?.folders?.count { store.links.containsKey(it.id) } ?: 0
            val waiting = state?.folders?.count { !store.links.containsKey(it.id) && it.kind != "camera" } ?: 0
            Card(onClick = { vm.page = Page.Folders }) {
                Text("Folders", color = Pd.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Spacer(Modifier.height(4.dp))
                Muted(when {
                    state == null -> "Waiting to hear from the PC."
                    state.folders.isEmpty() -> "None yet. Add folders on the PC (SyncDeck › Folders › Add a folder) or start one here on the Folders page."
                    waiting > 0 -> "$linked synced · $waiting waiting for a phone folder: tap to choose"
                    else -> "$linked synced"
                })
            }
        }
        gap()
    }
}

// ---------- folders ----------

@Composable
private fun FoldersPage(vm: MainViewModel, tick: Long) {
    val store = vm.store
    val state = remember(tick) { store.state }
    val links = remember(tick) { store.links }
    val statuses = remember(tick) { store.statuses }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
        val folders = state?.folders.orEmpty().sortedWith(compareBy({ it.kind == "camera" }, { it.name.lowercase() }))
        if (folders.isEmpty()) item {
            Card { Muted("No folders yet. On the PC: SyncDeck › Folders › Add a folder. Or sync a phone folder: the button below makes a matching folder on the PC.") }
        }
        items(folders, key = { it.id }) { f ->
            val linked = links[f.id]
            val status = statuses[f.id]
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (f.kind == "camera") Icons.Filled.CameraAlt else Icons.Filled.Folder, null, tint = Pd.AccentSoft)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, color = Pd.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Muted(Direction.label(f.direction) + if (f.direction != Direction.BOTH && f.mirrorDeletes) ", removals too" else "", 12)
                    }
                    if (linked != null) {
                        IconButton(onClick = { vm.syncNow(f.id) }) { Icon(Icons.Filled.Sync, "Sync ${f.name}", tint = Pd.Muted) }
                        if (f.kind != "camera") IconButton(onClick = { vm.editing = f }) { Icon(Icons.Filled.Edit, "Change ${f.name}", tint = Pd.Muted) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Muted("PC: " + f.pcPath, 12, lines = 1)
                if (linked == null) {
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { vm.picking = f }) { Text("Choose the phone folder") }
                } else {
                    Muted("Phone: " + linked.removePrefix("/storage/emulated/0/"), 12, lines = 1)
                    status?.let { s ->
                        val r = s.report
                        val parts = mutableListOf("Synced ${ago(s.at)}", "${r.files} files")
                        if (r.up > 0) parts += "${r.up} up"
                        if (r.down > 0) parts += "${r.down} down"
                        if (r.removed > 0) parts += "${r.removed} removed"
                        if (r.conflicts > 0) parts += "${r.conflicts} kept twice"
                        Muted(parts.joinToString(" · "), 12)
                        r.error?.let { Muted(it, 12, Pd.Warn) } ?: if (r.errors > 0) Muted("${r.errors} files couldn't sync (tried again next time)", 12, Pd.Warn) else Unit
                    }
                    Row {
                        TextButton(onClick = { vm.picking = f }) { Text("Change phone folder", color = Pd.Muted, fontSize = 13.sp) }
                        TextButton(onClick = {
                            if (f.kind == "camera") vm.camera(false) else { vm.store.unlink(f.id); vm.message = "${f.name} isn't synced on this phone any more. Its files stay." }
                        }) {
                            Icon(Icons.Filled.LinkOff, null, Modifier.size(16.dp), tint = Pd.Muted)
                            Spacer(Modifier.width(4.dp))
                            Text("Stop on this phone", color = Pd.Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        item {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                OutlinedButton(onClick = { vm.pickingNew = true }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Sync a phone folder") }
            }
        }
        gap()
    }
}

@Composable
private fun DirectionDialog(vm: MainViewModel, folder: FolderView) {
    var direction by remember { mutableStateOf(folder.direction) }
    var mirror by remember { mutableStateOf(folder.mirrorDeletes) }
    AlertDialog(
        onDismissRequest = { vm.editing = null },
        containerColor = Pd.Panel,
        title = { Text(folder.name) },
        text = {
            Column {
                for ((d, text) in listOf(
                    Direction.BOTH to "Both ways: the PC and the phone stay the same",
                    Direction.TO_PHONE to "PC → phone only: the phone gets a copy",
                    Direction.TO_PC to "Phone → PC only: a backup of this phone folder",
                )) {
                    Row(Modifier.fillMaxWidth().clickable { direction = d }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = direction == d, onClick = { direction = d })
                        Text(text, color = Pd.Text, fontSize = 14.sp)
                    }
                }
                if (direction != Direction.BOTH) {
                    Spacer(Modifier.height(6.dp))
                    SwitchRow("Removals too", "Files removed on the sending side are removed on the other (into its bin).", mirror) { mirror = it }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.editing = null; vm.changeFolder(folder, direction, direction != Direction.BOTH && mirror) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { vm.editing = null }) { Text("Cancel") } },
    )
}

// ---------- sent & received ----------

@Composable
private fun FilesPage(vm: MainViewModel, activity: MainActivity, tick: Long) {
    val history = remember(tick) { vm.store.history() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
        item {
            Card {
                Muted("Files from the PC (right-click › Send to phone, or Send files in SyncDeck there) are saved in Download/SyncDeck. Files you send go to the PC's \"From phone\" folder.")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = activity::pickFilesToSend) { Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Send files") }
                    if (history.any { it.done }) OutlinedButton(onClick = { vm.store.clearHistory() }) { Text("Clear list") }
                }
            }
        }
        if (history.isEmpty()) item { Card { Muted("Nothing sent or received yet.") } }
        items(history, key = { it.id + it.dir }) { s ->
            val file = File(s.path)
            Card(onClick = if (s.dir == "in" && file.exists()) ({ activity.open(file) }) else null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (s.dir == "in") Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward, null,
                         tint = if (s.dir == "in") Pd.Good else Pd.AccentSoft)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, color = Pd.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val what = when {
                            s.dir == "in" -> "From the PC"
                            s.done -> "Sent to the PC"
                            s.error != null -> "Waiting to send: ${s.error}"
                            else -> "Waiting to send"
                        }
                        Muted("$what · ${size(s.size)} · ${ago(s.at)}", 12, if (!s.done && s.error != null) Pd.Warn else Pd.Muted, lines = 2)
                    }
                }
            }
        }
        gap()
    }
}

// ---------- the phone's bin ----------

@Composable
private fun BinPage(vm: MainViewModel, activity: MainActivity, tick: Long) {
    val items = remember(tick) { vm.bin.all() }
    var confirmEmpty by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
        item {
            Card {
                Muted("Files a sync removed or replaced on this phone wait here for 30 days. Restore puts a file back where it was. Files the phone removed on the PC are in the PC's restore bin.")
                if (items.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { confirmEmpty = true }) { Text("Empty the bin (${items.size} · ${size(items.sumOf { it.size })})") }
                }
            }
        }
        if (items.isEmpty()) item { Card { Muted("The bin is empty.") } }
        items(items, key = { it.id }) { b ->
            Card {
                Text(b.name, color = Pd.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Muted("${b.folder} · ${b.reason} · ${ago(b.at)} · ${size(b.size)}", 12, lines = 2)
                Row {
                    TextButton(onClick = {
                        val back = vm.bin.restore(b.id)
                        vm.message = if (back != null) "Put back: ${back.path.removePrefix("/storage/emulated/0/")}" else "Couldn't put it back."
                    }) { Icon(Icons.Filled.Restore, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Restore") }
                    TextButton(onClick = { activity.open(File(b.stored)) }) { Text("Open", color = Pd.Muted) }
                    TextButton(onClick = { vm.bin.delete(b.id) }) { Text("Delete", color = Pd.Muted) }
                }
            }
        }
        gap()
    }
    if (confirmEmpty) AlertDialog(
        onDismissRequest = { confirmEmpty = false },
        containerColor = Pd.Panel,
        title = { Text("Empty the bin?") },
        text = { Text("${items.size} files will be deleted for good.") },
        confirmButton = { TextButton(onClick = { confirmEmpty = false; vm.bin.empty() }) { Text("Empty", color = Pd.Bad) } },
        dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } },
    )
}

// ---------- settings ----------

@Composable
private fun SettingsDialog(vm: MainViewModel, activity: MainActivity, tick: Long) {
    val store = vm.store
    val pc = remember(tick) { store.pc }
    var confirmUnpair by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler { vm.showSettings = false }
    run {
        Surface(color = Pd.Background, modifier = Modifier.fillMaxSize().clickable(enabled = false) {}) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                    IconButton(onClick = { vm.showSettings = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Text("Settings", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
                LazyColumn {
                    item {
                        Card {
                            SwitchRow("Stay connected", "While on Wi-Fi, SyncDeck keeps in touch with the PC: text copied there arrives here at once, files sent from it come down, and folders it changed sync right away. Shows a quiet notification. Off: it checks every 15 minutes and when you open the app.",
                                      remember(tick) { store.stayConnected }) { vm.stayConnected(it) }
                            SwitchRow("Text copied on the PC comes to this phone's clipboard", null, remember(tick) { store.clipFromPc }) { store.clipFromPc = it }
                            Spacer(Modifier.height(6.dp))
                            Muted("To send this phone's clipboard to the PC: the \"Send clipboard\" button, the notification's button, or add the \"Send clipboard to PC\" tile to Quick Settings.", 12)
                        }
                    }
                    item {
                        Card {
                            val mirror = remember(tick) { store.mirrorNotes }
                            val access = remember(tick) { com.athathin.syncdeck.MirrorListener.hasAccess(activity) }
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
                                TextButton(onClick = { vm.pickingApps = true }) {
                                    val off = remember(tick) { store.mirrorBlocked.size }
                                    Text(if (off == 0) "Apps: all" else "Apps: all but $off")
                                }
                            }
                        }
                    }
                    item {
                        Card {
                            val calls = remember(tick) { store.callAlerts }
                            val access = remember(tick) { com.athathin.syncdeck.MirrorListener.hasAccess(activity) }
                            val missing = remember(tick) { com.athathin.syncdeck.Calls.missing(activity) }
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
                    item {
                        Card {
                            val files = remember(tick) { Engine.hasFiles(activity) }
                            Text("Permissions", color = Pd.Text, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Muted(if (files) "All files access: on" else "All files access: off (needed to sync folders)", 13, if (files) Pd.Muted else Pd.Warn)
                                Spacer(Modifier.weight(1f))
                                if (!files) TextButton(onClick = activity::askForFiles) { Text("Turn on") }
                            }
                            TextButton(onClick = activity::openNotificationSettings) { Text("Notification settings") }
                        }
                    }
                    item {
                        Card {
                            Text("PC", color = Pd.Text, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Muted("${pc?.name} · ${pc?.hosts?.joinToString(", ")}")
                            Muted("Encrypted, home network only; the app talks only to this PC.", 12)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = { confirmUnpair = true }) { Text("Unpair", color = Pd.Bad) }
                        }
                    }
                    item { com.athathin.syncdeck.updates.UpdatesSection(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                    item { Box(Modifier.fillMaxWidth().padding(16.dp)) { Muted("SyncDeck ${BuildConfig.VERSION_NAME}", 12) } }
                }
            }
        }
    }
    if (vm.pickingApps) AppsPicker(store) { vm.pickingApps = false }
    if (confirmUnpair) AlertDialog(
        onDismissRequest = { confirmUnpair = false },
        containerColor = Pd.Panel,
        title = { Text("Unpair from ${pc?.name}?") },
        text = { Text("Syncing stops. Files stay on the phone and on the PC. To sync again, pair again.") },
        confirmButton = { TextButton(onClick = { confirmUnpair = false; vm.unpair() }) { Text("Unpair", color = Pd.Bad) } },
        dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text("Cancel") } },
    )
}

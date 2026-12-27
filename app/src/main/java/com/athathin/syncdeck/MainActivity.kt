package com.athathin.syncdeck

import com.athathin.syncdeck.updates.Look
import com.athathin.syncdeck.updates.UpdateColors
import com.athathin.syncdeck.updates.Updates
import com.athathin.syncdeck.updates.UpdatesHost
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.athathin.syncdeck.ui.Main
import com.athathin.syncdeck.ui.Pd
import com.athathin.syncdeck.ui.SyncDeckTheme
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

class MainActivity : FragmentActivity() {
    private val vm: MainViewModel by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val askPhone = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.store.touch()
        vm.callsGranted()
    }
    private val askStorage = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.store.touch() }
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.sendFiles(uris)
    }

    private val pickPlace = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result -> result.data?.data?.let(vm::saveTo) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        Look.init(this)
        Updates.init(this, "SyncDeck", selfUpdate = true) { UpdateColors(Pd.Background, Pd.Panel, Pd.Line, Pd.Text, Pd.Muted, Pd.Accent) }
        setContent {
            SyncDeckTheme {
                UpdatesHost()
                Box(Modifier.fillMaxSize().background(Pd.Background)) {
                    Main(vm, this@MainActivity)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.start()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && getSharedPreferences("ui", MODE_PRIVATE).getBoolean("askedNotes", false).not()) {
            getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("askedNotes", true).apply()
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        vm.store.touch()   // permissions may have changed in Settings
        if (vm.store.mirrorNotes) MirrorListener.rebind(this)
    }

    override fun onStop() {
        vm.stop()
        super.onStop()
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        val data = intent.data
        if (data?.scheme == "syncdeck") {
            vm.pairWithLink(data.toString())
            return
        }
        when (intent.getStringExtra("page")) {
            "files" -> vm.page = Page.Files
            "folders" -> vm.page = Page.Folders
        }
        intent.removeExtra("page")
    }

    /** Opens the system page where SyncDeck gets "All files access" (Android 11+), or asks the old way. */
    fun askForFiles() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val specific = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            runCatching { startActivity(specific) }.onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            askStorage.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    fun openNotificationSettings() {
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    /** Android's page where SyncDeck gets notification access (the app's own switch from Android 11 on). */
    fun askForNotificationAccess() {
        val specific = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, android.content.ComponentName(this, MirrorListener::class.java).flattenToString())
        else null
        runCatching { startActivity(specific ?: Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    }

    /** Android's "Display over other apps", without which nothing pressed on the PC can open an app here. */
    fun askToOpenApps() {
        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            .onFailure { openAppInfo() }
    }

    /** Asks for what calls on the PC need (Android asks once per permission; later, App info › Permissions). */
    fun askForCallPermissions() {
        val missing = Calls.missing(this)
        if (missing.isNotEmpty()) askPhone.launch(missing.toTypedArray()) else vm.callsGranted()
    }

    /** App info, where Android 13+ hides "Allow restricted settings" for apps installed from a file. */
    fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    fun pickFilesToSend() = pickFiles.launch(arrayOf("*/*"))

    fun sendClipboard() = startActivity(Intent(this, ClipActivity::class.java))

    fun open(file: java.io.File) {
        runCatching { startActivity(Notes.viewIntent(this, file)) }.onFailure { vm.message = "No app here opens ${file.name}." }
    }

    // ---------- a picture from the PC ----------

    private fun uriOf(file: java.io.File) = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)

    private fun typeOf(file: java.io.File) = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"

    fun openWith(file: java.io.File) = startActivity(Intent.createChooser(Notes.viewIntent(this, file), "Open with"))

    fun copy(file: java.io.File) {
        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newUri(contentResolver, file.name, uriOf(file)))
        vm.message = "${file.name} is copied: paste it in a message or a note."
    }

    fun share(file: java.io.File) {
        val uri = uriOf(file)
        val send = Intent(Intent.ACTION_SEND).setType(typeOf(file)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newUri(contentResolver, file.name, uri)   // (the share sheet shows the picture)
        startActivity(Intent.createChooser(send, null))
    }

    /** Android's own "where to, and what name" page; the file is written once it's answered. */
    fun saveAs(file: java.io.File) {
        vm.saving = file
        val ask = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(typeOf(file)).putExtra(Intent.EXTRA_TITLE, file.name)
        runCatching { pickPlace.launch(ask) }.onFailure { vm.message = "This phone has no page to choose a place." }
    }

    /** Play services' QR scanner: no camera permission needed, it runs in Play services. */
    fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { vm.pairWithLink(it.rawValue) }
            .addOnFailureListener { vm.pairError = "The QR scanner isn't available on this phone. Type the code instead." }
    }
}

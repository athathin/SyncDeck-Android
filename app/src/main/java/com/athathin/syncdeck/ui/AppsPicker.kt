package com.athathin.syncdeck.ui

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.athathin.syncdeck.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class AppRow(val pkg: String, val name: String, val icon: ImageBitmap?)

/** Which apps' notifications go to the PC: every app with a launcher icon, on unless switched off here. */
@Composable
fun AppsPicker(store: Store, onClose: () -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppRow>?>(null) }
    var blocked by remember { mutableStateOf(store.mirrorBlocked) }
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != context.packageName }
                .map { info ->
                    AppRow(info.packageName, pm.getApplicationLabel(info).toString(),
                           runCatching { pm.getApplicationIcon(info).toBitmap(72, 72).asImageBitmap() }.getOrNull())
                }
                .sortedBy { it.name.lowercase() }
        }
    }
    androidx.activity.compose.BackHandler { onClose() }
    Surface(color = Pd.Background, modifier = Modifier.fillMaxSize().clickable(enabled = false) {}) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Apps on the PC", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
                              placeholder = { Text("Find an app") })
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Muted("Notifications of the apps switched on show up on the PC. Silent ones, ongoing ones (music, downloads, navigation) and calls stay on the phone.", 12)
            }
            val list = apps
            if (list == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pd.Accent) }
            } else {
                val shown = if (filter.isBlank()) list else list.filter { it.name.contains(filter.trim(), ignoreCase = true) }
                LazyColumn {
                    items(shown, key = { it.pkg }) { app ->
                        val on = app.pkg !in blocked
                        fun set(v: Boolean) {
                            blocked = if (v) blocked - app.pkg else blocked + app.pkg
                            store.mirrorBlocked = blocked
                        }
                        Row(Modifier.fillMaxWidth().clickable { set(!on) }.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (app.icon != null) Image(app.icon, null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(app.name, color = Pd.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Switch(checked = on, onCheckedChange = { set(it) })
                        }
                    }
                }
            }
        }
    }
}

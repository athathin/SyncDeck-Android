package com.athathin.syncdeck.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.athathin.syncdeck.MainActivity
import com.athathin.syncdeck.MainViewModel
import com.athathin.syncdeck.data.PcPicture
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** The PC's pictures, newest first, by month. A tap opens one; its ⋮ (or holding it) has the rest. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotosPage(vm: MainViewModel, activity: MainActivity) {
    val pictures = vm.pictures
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                pictures.load()
                delay(20_000)
            }
        }
    }
    val items = pictures.items
    val months = remember(items) {
        val format = SimpleDateFormat("LLLL yyyy", Locale.getDefault())
        items.orEmpty().groupBy { format.format(Date(it.m)) }
    }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive(108.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 60.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                val pc = vm.store.pc?.name ?: "the PC"
                val problem = pictures.problem
                val text = when {
                    problem != null -> problem
                    items == null -> "Getting the pictures on $pc…"
                    items.isEmpty() -> "No pictures in the PC's pictures folder. Which folder is shown here is set in SyncDeck on the PC: Settings › Phone › Photos."
                    else -> "${items.size} pictures and videos on $pc"
                } + if (problem == null && pictures.cloud > 0) " (${pictures.cloud} more are only in its cloud storage)" else ""
                Box(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) { Muted(text, color = if (problem != null) Pd.Warn else Pd.Muted) }
            }
            for ((month, list) in months) {
                item(key = month, span = { GridItemSpan(maxLineSpan) }) {
                    Text(month.replaceFirstChar { it.uppercase() }, color = Pd.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp))
                }
                items(list, key = { it.id }) { p -> Tile(vm, activity, p) }
            }
        }
        if (vm.viewing == null) pictures.busy?.let { Pill(it, Modifier.align(Alignment.BottomCenter)) }
    }
}

@Composable
private fun Pill(text: String, modifier: Modifier) = Text(
    text, modifier.padding(16.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xE6262935)).padding(horizontal = 16.dp, vertical = 9.dp),
    color = Color.White, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(vm: MainViewModel, activity: MainActivity, p: PcPicture) {
    var menu by remember { mutableStateOf(false) }
    val small by produceState<Bitmap?>(vm.pictures.smallNow(p), p.key) { value = vm.pictures.small(p) }
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(Pd.Panel)
        .combinedClickable(onClickLabel = "Open", onLongClickLabel = "More", onLongClick = { menu = true }) { vm.openPicture(p, activity) }) {
        val picture = small
        if (picture != null) Image(picture.asImageBitmap(), p.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(if (p.v) Icons.Filled.PlayArrow else Icons.Filled.Image, p.name, Modifier.align(Alignment.Center), tint = Pd.Faint)
        if (p.v && picture != null) Icon(Icons.Filled.PlayArrow, "Video", Modifier.align(Alignment.BottomStart).padding(6.dp).size(22.dp).clip(CircleShape).background(Color(0x99000000)), tint = Color.White)
        Box(Modifier.align(Alignment.TopEnd)) {
            IconButton(onClick = { menu = true }, Modifier.size(40.dp)) {
                Icon(Icons.Filled.MoreVert, "More for ${p.name}", Modifier.size(24.dp).clip(CircleShape).background(Color(0x80000000)).padding(3.dp), tint = Color.White)
            }
            PictureMenu(vm, activity, p, menu, inViewer = false) { menu = false }
        }
    }
}

/** The ⋮ menu: the same choices as the right-click menu on the PC. */
@Composable
private fun PictureMenu(vm: MainViewModel, activity: MainActivity, p: PcPicture, open: Boolean, inViewer: Boolean, close: () -> Unit) {
    @Composable
    fun choice(text: String, icon: ImageVector, run: () -> Unit) =
        DropdownMenuItem(text = { Text(text, color = Pd.Text) }, leadingIcon = { Icon(icon, null, tint = Pd.Muted) }, onClick = { close(); run() })
    DropdownMenu(open, onDismissRequest = close, containerColor = Pd.Key) {
        if (!inViewer) choice("Open", Icons.Filled.Image) { vm.openPicture(p, activity) }
        choice("Open with…", Icons.AutoMirrored.Filled.OpenInNew) { vm.withPicture(p) { activity.openWith(it) } }
        choice("Copy", Icons.Filled.ContentCopy) { vm.withPicture(p) { activity.copy(it) } }
        choice("Save as…", Icons.Filled.Save) { vm.withPicture(p) { activity.saveAs(it) } }
        choice("Share", Icons.Filled.Share) { vm.withPicture(p) { activity.share(it) } }
        choice("Delete", Icons.Filled.Delete) { vm.deleting = p }
    }
}

@Composable
fun DeletePictureDialog(vm: MainViewModel, p: PcPicture) = AlertDialog(
    onDismissRequest = { vm.deleting = null },
    containerColor = Pd.Panel,
    title = { Text("Delete from the PC?") },
    text = { Text("${p.name} is removed from ${vm.store.pc?.name}. It waits in the restore bin of SyncDeck there, where it can be put back.") },
    confirmButton = { TextButton(onClick = { vm.deleting = null; vm.deletePicture(p) }) { Text("Delete", color = Pd.Bad) } },
    dismissButton = { TextButton(onClick = { vm.deleting = null }) { Text("Cancel") } },
)

/** One picture over the whole screen: swipe to the next, pinch or double-tap to zoom. */
@Composable
fun PictureViewer(vm: MainViewModel, activity: MainActivity, start: PcPicture) {
    // (videos open in the phone's player)
    val photos = remember(vm.pictures.items) { vm.pictures.items.orEmpty().filter { !it.v } }
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) { vm.viewing = null }
        return
    }
    val pager = rememberPagerState(photos.indexOfFirst { it.id == start.id }.coerceAtLeast(0)) { photos.size }
    var zoomed by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    BackHandler { vm.viewing = null }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { awaitEachGesture { awaitFirstDown() } }) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { photos.getOrNull(it)?.id ?: it }, userScrollEnabled = !zoomed) { i ->
            photos.getOrNull(i)?.let { p -> Zoomable(vm, p, current = pager.currentPage == i) { if (pager.currentPage == i) zoomed = it } }
        }
        val p = photos[pager.currentPage.coerceIn(photos.indices)]
        Row(Modifier.fillMaxWidth().background(Color(0x66000000)).windowInsetsPadding(WindowInsets.safeDrawing).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.viewing = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            Text(p.name, Modifier.weight(1f), color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                PictureMenu(vm, activity, p, menu, inViewer = true) { menu = false }
            }
        }
        (vm.message ?: vm.pictures.busy)?.let { text ->
            Pill(text, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
            LaunchedEffect(vm.message) {
                val shown = vm.message ?: return@LaunchedEffect
                delay(4500)
                if (vm.message == shown) vm.message = null
            }
        }
    }
}

@Composable
private fun Zoomable(vm: MainViewModel, p: PcPicture, current: Boolean, onZoom: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    var problem by remember { mutableStateOf<String?>(null) }
    val large by produceState<Bitmap?>(null, p.key) {
        value = try {
            vm.pictures.large(p).also { if (it == null) problem = "This phone can't show this kind of picture. Try Open with…" }
        } catch (e: IOException) {
            problem = e.message
            null
        }
    }
    LaunchedEffect(current) {
        scale = 1f
        move = Offset.Zero
        if (current) onZoom(false)
    }
    Box(Modifier.fillMaxSize()
        .pointerInput(p.key) {
            var lastTap = 0L
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var moved = false
                do {
                    val event = awaitPointerEvent()
                    val pan = event.calculatePan()
                    if (pan.getDistance() > 4f || event.changes.size > 1) moved = true
                    // one finger on a picture that isn't zoomed belongs to the pager
                    if (event.changes.size > 1 || scale > 1f) {
                        scale = (scale * event.calculateZoom()).coerceIn(1f, 8f)
                        val most = Offset(size.width * (scale - 1) / 2, size.height * (scale - 1) / 2)
                        move = Offset((move.x + pan.x).coerceIn(-most.x, most.x), (move.y + pan.y).coerceIn(-most.y, most.y))
                        onZoom(scale > 1f)
                        if (moved) event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                if (moved) lastTap = 0L
                else if (down.uptimeMillis - lastTap < 300) {
                    scale = if (scale > 1f) 1f else 2.5f
                    move = Offset.Zero
                    onZoom(scale > 1f)
                    lastTap = 0L
                } else lastTap = down.uptimeMillis
            }
        }, contentAlignment = Alignment.Center) {
        val shown = large ?: vm.pictures.smallNow(p)
        if (shown != null) Image(shown.asImageBitmap(), p.name, Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale; scaleY = scale; translationX = move.x; translationY = move.y
        }, contentScale = ContentScale.Fit)
        if (problem != null) Text(problem!!, Modifier.padding(32.dp), color = Color.White)
        else if (large == null) CircularProgressIndicator(color = Color.White)
    }
}

package com.athathin.syncdeck.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.athathin.syncdeck.MainViewModel
import com.athathin.syncdeck.R
import com.athathin.syncdeck.data.DEFAULT_PORT

/** Pairing with the PC: scan the QR code SyncDeck shows on the PC, or type its six-digit code. */
@Composable
fun PairScreen(vm: MainViewModel, onScan: () -> Unit) {
    var byCode by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground), contentDescription = null,
            modifier = Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)).background(Pd.Gradient),
        )
        Spacer(Modifier.height(16.dp))
        Text("Connect to your PC", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Pd.Text)
        Spacer(Modifier.height(10.dp))
        Text(
            "Folders kept in step with your PC, files and text sent both ways, all over your home Wi-Fi. On the PC, open SyncDeck › Settings › Phone › Pair a phone. " +
                "The phone must be on the same Wi-Fi as the PC.",
            color = Pd.Muted, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(26.dp))

        if (vm.pairBusy) {
            CircularProgressIndicator(color = Pd.Accent)
            Spacer(Modifier.height(12.dp))
            Text("Connecting…", color = Pd.Muted)
        } else if (!byCode) {
            Button(onClick = onScan, modifier = Modifier.widthIn(min = 240.dp).height(52.dp)) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                Spacer(Modifier.size(10.dp))
                Text("Scan the QR code", fontSize = 16.sp)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { byCode = true; vm.search() }, modifier = Modifier.widthIn(min = 240.dp).height(48.dp)) {
                Text("Type the code instead")
            }
        } else {
            CodeEntry(vm)
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { byCode = false }) { Text("Scan the QR code instead", color = Pd.Muted) }
        }

        vm.pairError?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = Pd.Bad, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
        }

        Spacer(Modifier.height(28.dp))
        Text(
            "The connection is encrypted, and the app only talks to the PC you paired with.",
            color = Pd.Muted.copy(alpha = 0.7f), fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp),
        )
    }
}

@Composable
private fun CodeEntry(vm: MainViewModel) {
    var host by remember { mutableStateOf<String?>(null) }
    var typedAddress by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var byAddress by remember { mutableStateOf(false) }

    // the first PC found is picked when it is the only one
    LaunchedEffect(vm.found) { if (host == null && vm.found.size == 1) host = vm.found[0].host }

    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("PCs on this Wi-Fi", color = Pd.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (vm.searching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Pd.Accent)
            else IconButton(onClick = vm::search) { Icon(Icons.Filled.Refresh, contentDescription = "Search again", tint = Pd.Muted) }
        }

        if (vm.found.isEmpty() && !vm.searching) {
            Text("None found. Is SyncDeck running on the PC? You can also type the PC's address.", color = Pd.Muted, fontSize = 13.sp,
                 modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }

        for (pc in vm.found) {
            val selected = !byAddress && host == pc.host
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (selected) Pd.Accent.copy(alpha = 0.22f) else Pd.Panel)
                    .clickable { host = pc.host; byAddress = false }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Computer, contentDescription = null, tint = if (selected) Pd.Text else Pd.Muted)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(pc.info.pc, color = Pd.Text, fontWeight = FontWeight.SemiBold)
                    Text(pc.host, color = Pd.Muted, fontSize = 12.sp)
                }
            }
        }

        if (byAddress) {
            OutlinedTextField(
                value = typedAddress, onValueChange = { typedAddress = it.trim() },
                label = { Text("PC's address (e.g. 192.168.1.20)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        } else {
            TextButton(onClick = { byAddress = true }) { Text("Type the PC's address instead", color = Pd.Muted) }
        }

        OutlinedTextField(
            value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) },
            label = { Text("Six-digit code shown on the PC") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            textStyle = TextStyle(fontSize = 22.sp, letterSpacing = 4.sp, color = Pd.Text),
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )

        val target = if (byAddress) typedAddress.takeIf { it.isNotEmpty() } else host
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { target?.let { vm.pairWithCode(it, DEFAULT_PORT, code) } },
            enabled = target != null && code.length == 6,
            modifier = Modifier.widthIn(min = 240.dp).height(52.dp),
        ) { Text("Pair", fontSize = 16.sp) }
    }
}

package nl.fordos.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fordos.core.Priority
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    DASHBOARD("Dashboard", Icons.Default.Home),
    MESSAGES("Berichten", Icons.Default.Email),
    MESH("Mesh", Icons.Default.Share),
    LORA("LoRa", Icons.Default.Place),
    AI("AI", Icons.Default.Face),
    DIAG("Diagnose", Icons.Default.Build),
}

@Composable
fun FordosAppUi(rt: FordosRuntime, requestPermissions: () -> Unit) {
    val state by rt.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(Tab.DASHBOARD) }
    MaterialTheme {
        Scaffold(bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(t.icon, null) }, label = { Text(t.label, fontSize = 10.sp) })
                }
            }
        }) { pad ->
            Box(Modifier.padding(pad).padding(12.dp)) {
                when (tab) {
                    Tab.DASHBOARD -> Dashboard(state, rt, requestPermissions)
                    Tab.MESSAGES -> Messages(state, rt)
                    Tab.MESH -> MeshExplorer(state)
                    Tab.LORA -> Placeholder("LoRa Lab", "Milestone 4", listOf(
                        "Hardware selecteren (Meshtastic-apparaat via Bluetooth)", "Verbinding opbouwen", "Firmwareversie en radio-instellingen (EU868)",
                        "Batterijstatus", "Testbericht versturen/ontvangen (PRIVATE_APP-poort)", "RSSI en SNR", "Verbindingslogboek"))
                    Tab.AI -> Placeholder("Offline AI Lab", "Milestone 6 (parallel spoor)", listOf(
                        "Model selecteren en laden (LiteRT-LM / llama.cpp)", "Lokale chat zonder internet", "Huishoudprofiel (lokaal)",
                        "Lokale kennisbank met bronvermelding", "Tokens/s, geheugen, verwerkingstijd", "Indicator: AI draait lokaal"))
                    Tab.DIAG -> Diagnostics(state, rt)
                }
            }
        }
    }
}

@Composable
private fun Row2(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Dashboard(s: UiState, rt: FordosRuntime, requestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("FORDOS PoC · Dashboard", style = MaterialTheme.typography.titleLarge)
        Text("Technische testversie. Alleen fictieve testberichten gebruiken.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        SelectionContainer { Row2("Apparaat-ID", s.nodeId) }
        SelectionContainer { Row2("Sleutel-vingerafdruk", s.fingerprint) }
        Row2("Bekende sleutels", "${s.contacts.count { it.direct }} ontmoet · ${s.contacts.count { !it.direct }} via anderen")
        Row2("Besturingssysteem", s.os)
        Row2("Bluetooth", s.bluetooth)
        Row2("LoRa", "niet gekoppeld (M4)")
        Row2("Internet", if (s.online) "beschikbaar (niet gebruikt)" else "offline")
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row2("Gedetecteerde apparaten", s.peers.size.toString())
        Row2("Berichten in wachtrij", s.counters.stored.toString())
        Row2("  waarvan voor anderen (relais)", s.counters.relayed.toString())
        Row2("Verzonden (aangemaakt)", s.counters.created.toString())
        Row2("Overgedragen aan relais/ontvanger", s.counters.handedOver.toString())
        Row2("Daadwerkelijk afgeleverd (bevestigd)", s.counters.delivered.toString())
        Row2("Verlopen", s.counters.expired.toString())
        Row2("Ontvangen", s.counters.inbox.toString())
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Doorgeefstation (relais) toestaan", Modifier.weight(1f))
            Switch(checked = s.relayEnabled, onCheckedChange = { rt.setRelayEnabled(it) })
        }
        Spacer(Modifier.height(8.dp))
        if (!s.meshRunning) Button(onClick = {
            if (MainActivity.hasBluetoothPermissions(ctx)) MeshService.start(ctx) else requestPermissions()
        }, Modifier.fillMaxWidth()) { Text("Start Mesh Test Mode") }
        if (!MainActivity.hasBluetoothPermissions(ctx)) Text("Geef eerst Bluetooth-toestemming (knop vraagt erom).", style = MaterialTheme.typography.bodySmall)
        else OutlinedButton(onClick = { MeshService.stop(ctx) }, Modifier.fillMaxWidth()) { Text("Stop Mesh Test Mode") }
    }
}

@Composable
private fun Messages(s: UiState, rt: FordosRuntime) {
    var dest by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var prio by remember { mutableStateOf(Priority.NORMAL) }
    var ttl by remember { mutableStateOf("24") }
    var error by remember { mutableStateOf<String?>(null) }
    // Alleen toestellen waarvan de sleutel bekend is: daarnaar kan versleuteld worden verstuurd.
    val withKey = s.contacts.map { it.nodeId }.toSet()
    val known = (s.peers.mapNotNull { it.nodeId } + s.contacts.map { it.nodeId }).distinct().filter { it in withKey }
    LazyColumn {
        item {
            Text("Nieuw testbericht", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(dest, { dest = it }, label = { Text("Ontvanger (apparaat-ID, 16 hextekens)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (known.isNotEmpty()) Row(Modifier.padding(vertical = 4.dp)) {
                known.take(3).forEach { id -> AssistChip(onClick = { dest = id }, label = { Text(id.take(8), fontSize = 11.sp) }, modifier = Modifier.padding(end = 4.dp)) }
            }
            OutlinedTextField(text, { text = it }, label = { Text("Tekst (fictief)") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Priority.entries.forEach { p -> FilterChip(selected = prio == p, onClick = { prio = p }, label = { Text(p.name) }, modifier = Modifier.padding(end = 4.dp)) }
                OutlinedTextField(ttl, { ttl = it.filter(Char::isDigit) }, label = { Text("Geldig (uur)") }, singleLine = true, modifier = Modifier.width(110.dp))
            }
            Text("End-to-end versleuteld: alleen de ontvanger kan het lezen. Transport: Bluetooth LE (LoRa vanaf M4)", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                error = null
                rt.sendMessage(dest, text, prio, ttl.toIntOrNull() ?: 24) { error = it }
                text = ""
            }, enabled = dest.length == 16 && text.isNotBlank()) { Text("In wachtrij plaatsen") }
            Spacer(Modifier.height(12.dp))
            Text("Verzonden", style = MaterialTheme.typography.titleMedium)
        }
        items(s.outbox) { MessageRow(it, "aan") }
        item { Spacer(Modifier.height(12.dp)); Text("Ontvangen", style = MaterialTheme.typography.titleMedium) }
        items(s.inbox) { MessageRow(it, "van") }
        item { Spacer(Modifier.height(12.dp)); Text("Wachtrij (incl. doorgegeven berichten van anderen; inhoud niet getoond)", style = MaterialTheme.typography.titleMedium) }
        items(s.queue) { MessageRow(it, "naar") }
    }
}

@Composable
private fun MessageRow(m: MessageView, dir: String) {
    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(Modifier.padding(8.dp)) {
            Text(m.text, fontWeight = FontWeight.Medium)
            Text("$dir ${m.peer.take(8)} · ${m.state} · ${m.priority}${m.hops?.let { " · $it hops" } ?: ""} · geldig tot ${m.expires} · id ${m.id}", fontSize = 11.sp)
        }
    }
}

@Composable
private fun MeshExplorer(s: UiState) {
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
    LazyColumn {
        item {
            Text("Waargenomen apparaten", style = MaterialTheme.typography.titleMedium)
            Text("Alleen directe waarnemingen van dit toestel; dit is geen dekkingskaart.", style = MaterialTheme.typography.bodySmall)
        }
        items(s.peers) { p ->
            Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Column(Modifier.padding(8.dp)) {
                    Text(p.nodeId ?: "(nog niet geïdentificeerd)", fontFamily = FontFamily.Monospace)
                    Text("BLE-adres ${p.address} · ${p.status}", fontSize = 12.sp)
                    Text("Laatst gezien ${fmt.format(Date(p.lastSeenMs))} · RSSI ${p.rssi ?: "-"} dBm · uitgewisseld ${p.exchanged} · ${p.transports}", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun Placeholder(title: String, milestone: String, items: List<String>) {
    Column {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text("Nog niet gebouwd — gepland in $milestone.", color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(8.dp))
        items.forEach { Text("• $it") }
    }
}

@Composable
private fun Diagnostics(s: UiState, rt: FordosRuntime) {
    val ctx = LocalContext.current
    var dest by remember { mutableStateOf("") }
    var count by remember { mutableStateOf("30") }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let { rt.post { val data = rt.log.toCsv(); ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(data.toByteArray()) } } }
    }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { rt.post { val data = rt.log.toJson(); ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(data.toByteArray()) } } }
    }
    Column {
        Text("Diagnostiek", style = MaterialTheme.typography.titleLarge)
        Text("Scenario A — directe overdracht: reeks testberichten naar één apparaat. Meetwaarden staan per ontmoeting in het logboek (type 'encounter').", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(dest, { dest = it }, label = { Text("Ontvanger-ID") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(count, { count = it.filter(Char::isDigit) }, label = { Text("Aantal") }, singleLine = true, modifier = Modifier.width(90.dp))
        }
        Row {
            Button(onClick = { rt.sendTestSeries(dest, (count.toIntOrNull() ?: 30).coerceIn(1, 200)) }, enabled = dest.length == 16) { Text("Start reeks") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { csv.launch("fordos-log-${System.currentTimeMillis()}.csv") }) { Text("CSV") }
            Spacer(Modifier.width(4.dp))
            OutlinedButton(onClick = { json.launch("fordos-log-${System.currentTimeMillis()}.json") }) { Text("JSON") }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        LazyColumn { items(s.log) { Text(it, fontSize = 10.sp, fontFamily = FontFamily.Monospace) } }
    }
}

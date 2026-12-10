import SwiftUI
import FordosCore

struct RootView: View {
    var body: some View {
        TabView {
            DashboardView().tabItem { Label("Dashboard", systemImage: "gauge") }
            MessagesView().tabItem { Label("Berichten", systemImage: "envelope") }
            MeshExplorerView().tabItem { Label("Mesh", systemImage: "point.3.connected.trianglepath.dotted") }
            PlaceholderView(title: "LoRa Lab", milestone: "Milestone 4", items: [
                "Meshtastic-apparaat via Bluetooth koppelen", "Firmwareversie en radio-instellingen (EU868)", "Batterijstatus",
                "Testbericht versturen/ontvangen", "RSSI en SNR", "Verbindingslogboek"])
                .tabItem { Label("LoRa", systemImage: "antenna.radiowaves.left.and.right") }
            PlaceholderView(title: "Offline AI Lab", milestone: "Milestone 6", items: [
                "Apple Foundation Models / LiteRT-LM / llama.cpp", "Lokale chat zonder internet", "Huishoudprofiel",
                "Lokale kennisbank met bronvermelding", "Snelheid en geheugen", "Indicator: AI draait lokaal"])
                .tabItem { Label("AI", systemImage: "cpu") }
            DiagnosticsView().tabItem { Label("Diagnose", systemImage: "wrench.and.screwdriver") }
        }
    }
}

private struct KV: View {
    let k: String; let v: String
    var body: some View { HStack { Text(k).foregroundColor(.secondary); Spacer(); Text(v).bold() } }
}

struct DashboardView: View {
    @EnvironmentObject var mesh: MeshController
    var body: some View {
        NavigationView {
            Form {
                Section(footer: Text("Technische testversie. Alleen fictieve testberichten gebruiken.")) {
                    KV(k: "Apparaat-ID", v: mesh.nodeId).textSelection(.enabled)
                    KV(k: "App-versie", v: MeshController.appVersion)
                    KV(k: "Sleutel-vingerafdruk", v: mesh.fingerprint).textSelection(.enabled)
                    KV(k: "Bekende sleutels", v: "\(mesh.contacts.filter { $0.direct }.count) ontmoet · \(mesh.contacts.filter { !$0.direct }.count) via anderen")
                    KV(k: "Besturingssysteem", v: "iOS \(UIDevice.current.systemVersion) · \(UIDevice.current.model)")
                    KV(k: "Bluetooth", v: mesh.bluetoothState)
                    KV(k: "LoRa", v: "niet gekoppeld (M4)")
                }
                if let c = mesh.counters {
                    Section {
                        KV(k: "Gedetecteerde apparaten", v: "\(mesh.peers.count)")
                        KV(k: "Berichten in wachtrij", v: "\(c.stored)")
                        KV(k: "  waarvan relais", v: "\(c.relayed)")
                        KV(k: "Verzonden (aangemaakt)", v: "\(c.created)")
                        KV(k: "Overgedragen", v: "\(c.handedOver)")
                        KV(k: "Afgeleverd (bevestigd)", v: "\(c.delivered)")
                        KV(k: "Verlopen", v: "\(c.expired)")
                        KV(k: "Ontvangen", v: "\(c.inbox)")
                    }
                }
                Section {
                    Toggle("Doorgeefstation (relais) toestaan", isOn: Binding(get: { mesh.relayEnabled }, set: { mesh.setRelay($0) }))
                    if mesh.running { Button("Stop Mesh Test Mode", role: .destructive) { mesh.stop() } }
                    else { Button("Start Mesh Test Mode") { mesh.start() } }
                }
            }.navigationTitle("FORDOS PoC")
        }
    }
}

struct MessagesView: View {
    @EnvironmentObject var mesh: MeshController
    @State private var dest = ""
    @State private var text = ""
    @State private var priority: Int32 = 1
    @State private var ttl = "24"
    @State private var error: String?

    /// Toestellen in de buurt plus eerdere gesprekspartners (blijft beschikbaar na herstart van de app).
    private var knownIds: [String] {
        var seen = Set<String>(), out: [String] = []
        // Alleen toestellen waarvan de sleutel bekend is: daarnaar kan versleuteld worden verstuurd.
        let withKey = Set(mesh.contacts.map { $0.nodeId })
        for id in mesh.peers.compactMap({ $0.nodeId }) + mesh.outbox.map({ $0.peer }) + mesh.inbox.map({ $0.peer }) + mesh.contacts.map({ $0.nodeId })
        where withKey.contains(id) && id != mesh.nodeId && !id.isEmpty && seen.insert(id).inserted { out.append(id) }
        return out
    }

    var body: some View {
        NavigationView {
            Form {
                Section(header: Text("Nieuw testbericht"), footer: Text("End-to-end versleuteld: alleen de ontvanger kan het lezen; tussenstations zien inhoud en afzender niet. Kiesbaar zijn alleen toestellen waarvan de sleutel bekend is (zelf ontmoet of via een ander toestel). Transport: Bluetooth LE.")) {
                    TextField("Ontvanger (16 hextekens)", text: $dest).autocapitalization(.none).disableAutocorrection(true)
                    ForEach(knownIds.prefix(3), id: \.self) { id in
                        Button("Kies \(String(id.prefix(8)))") { dest = id }
                    }
                    TextField("Tekst (fictief)", text: $text)
                    Picker("Prioriteit", selection: $priority) { Text("HIGH").tag(Int32(0)); Text("NORMAL").tag(Int32(1)); Text("LOW").tag(Int32(2)) }
                    TextField("Geldig (uur)", text: $ttl).keyboardType(.numberPad)
                    if let e = error { Text(e).foregroundColor(.red) }
                    Button("In wachtrij plaatsen") {
                        mesh.send(dest: dest, text: text, priority: priority, ttlHours: Int32(ttl) ?? 24) { error = $0 }
                        text = ""
                    }.disabled(dest.count != 16 || text.isEmpty)
                }
                Section(header: Text("Verzonden")) { ForEach(mesh.outbox, id: \.messageId) { MessageRow(m: $0, dir: "aan") } }
                Section(header: Text("Ontvangen")) { ForEach(mesh.inbox, id: \.messageId) { MessageRow(m: $0, dir: "van") } }
                Section(header: Text("Wachtrij (inhoud van anderen niet getoond)")) { ForEach(mesh.queueItems, id: \.messageId) { MessageRow(m: $0, dir: "naar") } }
            }.navigationTitle("Berichten")
        }
    }
}

struct MessageRow: View {
    let m: MessageItem; let dir: String
    var body: some View {
        VStack(alignment: .leading) {
            Text(m.text).bold()
            Text("\(dir) \(String(m.peer.prefix(8))) · \(m.state) · \(m.priority)\(m.hops >= 0 ? " · \(m.hops) hops" : "") · geldig tot \(Date(timeIntervalSince1970: TimeInterval(m.expiresAtSec)).formatted(date: .numeric, time: .shortened))")
                .font(.caption2)
        }
    }
}

struct MeshExplorerView: View {
    @EnvironmentObject var mesh: MeshController
    var body: some View {
        NavigationView {
            List {
                Section(footer: Text("Alleen directe waarnemingen van dit toestel; geen dekkingskaart.")) {
                    ForEach(mesh.peers) { p in
                        VStack(alignment: .leading) {
                            Text(p.nodeId ?? "(nog niet geïdentificeerd)").font(.system(.body, design: .monospaced))
                            Text("\(p.status) · RSSI \(p.rssi.map(String.init) ?? "-") dBm · uitgewisseld \(p.exchanged) · BLE").font(.caption)
                            Text("Laatst gezien \(p.lastSeen.formatted(date: .omitted, time: .standard))").font(.caption2)
                        }
                    }
                }
            }.navigationTitle("Mesh Explorer")
        }
    }
}

struct PlaceholderView: View {
    let title: String; let milestone: String; let items: [String]
    var body: some View {
        NavigationView {
            List {
                Section(header: Text("Nog niet gebouwd — gepland in \(milestone)")) { ForEach(items, id: \.self) { Text("• \($0)") } }
            }.navigationTitle(title)
        }
    }
}

struct DiagnosticsView: View {
    @EnvironmentObject var mesh: MeshController
    @State private var exportURL: URL?
    var body: some View {
        NavigationView {
            List {
                Section {
                    HStack {
                        Button("Exporteer CSV") { mesh.exportLog(json: false) { exportURL = $0 } }
                        Spacer()
                        Button("Exporteer JSON") { mesh.exportLog(json: true) { exportURL = $0 } }
                    }
                    if let url = exportURL { ShareLink(item: url) { Label("Deel \(url.lastPathComponent)", systemImage: "square.and.arrow.up") } }
                }
                Section(header: Text("Logboek (nieuwste eerst)")) {
                    ForEach(Array(mesh.log.enumerated()), id: \.offset) { Text($0.element).font(.system(size: 10, design: .monospaced)) }
                }
            }.navigationTitle("Diagnostiek")
        }
    }
}

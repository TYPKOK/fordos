import Foundation
import CoreBluetooth
import FordosCore

/// FORDOS GATT-profiel v1 — identiek aan Android (PROTOCOL_SPECIFICATION.md §3).
enum GattProfile {
    static let service = CBUUID(string: "F0D10001-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    static let protocolInfo = CBUUID(string: "F0D10002-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    static let status = CBUUID(string: "F0D10007-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    /// Kanaalcode (gelijk aan Kotlin Channel.code) → characteristic.
    static let channels: [Int32: CBUUID] = [
        1: CBUUID(string: "F0D10003-0B5E-4A6C-9E7A-3C1D2B4F5A60"), // HANDSHAKE
        2: CBUUID(string: "F0D10004-0B5E-4A6C-9E7A-3C1D2B4F5A60"), // INVENTORY
        3: CBUUID(string: "F0D10005-0B5E-4A6C-9E7A-3C1D2B4F5A60"), // DATA
        4: CBUUID(string: "F0D10006-0B5E-4A6C-9E7A-3C1D2B4F5A60"), // ACK
    ]
    static let subscribeOrder: [Int32] = [3, 4, 2, 1]
    static func channel(of uuid: CBUUID) -> Int32? { channels.first { $0.value == uuid }?.key }
}

struct PeerView: Identifiable {
    let id: String          // CoreBluetooth-identifier
    var nodeId: String?
    var lastSeen: Date
    var rssi: Int?
    var status: String
    var exchanged: Int
}

/// Eigenaar van de gedeelde kern en van beide Bluetooth-rollen.
/// Alle aanroepen naar `engine` lopen via `queue` (serieel); UI-updates via de main thread.
final class MeshController: NSObject, ObservableObject {
    let queue = DispatchQueue(label: "nl.fordos.core")
    private(set) var engine: FordosEngine!
    private var central: CBCentralManager!
    private var peripheralManager: CBPeripheralManager!
    private var characteristics: [Int32: CBMutableCharacteristic] = [:]
    private var outgoing: [UUID: CentralConnection] = [:]
    private var incoming: [UUID: IncomingSession] = [:]
    private var cooldownUntil: [UUID: Date] = [:]
    /// Eerder ontdekte toestellen. Nodig omdat iOS elk toestel maar één keer per scan meldt
    /// (AllowDuplicates=false): zonder deze lijst komt er na de eerste synchronisatie nooit een nieuwe verbinding.
    private var known: [UUID: CBPeripheral] = [:]
    private var lastScanRestart = Date.distantPast
    fileprivate var knownNode: [UUID: String] = [:]
    private let defaults = UserDefaults.standard
    private let snapshotURL = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("mesh-snapshot.bin")
    private var saveScheduled = false

    @Published var running = false
    @Published var bluetoothState = "onbekend"
    @Published var nodeId = ""
    @Published var relayEnabled = true
    @Published var counters: CounterSnapshot?
    @Published var peers: [PeerView] = []
    @Published var outbox: [MessageItem] = []
    @Published var inbox: [MessageItem] = []
    @Published var queueItems: [MessageItem] = []
    @Published var log: [String] = []
    @Published var contacts: [ContactItem] = []
    @Published var fingerprint = ""

    /// Bijv. "0.1.0 (13)": zelfde notatie als TestFlight, zodat testresultaten aan een build te koppelen zijn.
    static let appVersion: String = {
        let i = Bundle.main.infoDictionary
        return "\(i?["CFBundleShortVersionString"] as? String ?? "?") (\(i?["CFBundleVersion"] as? String ?? "?"))"
    }()

    static let defaultNetworkKey = "FORDOS-TESTNET-2026"

    override init() {
        super.init()
        let key = defaults.string(forKey: "network_key") ?? Self.defaultNetworkKey
        let relay = defaults.object(forKey: "relay") as? Bool ?? true
        queue.sync {
            // M3: identiteit = sleutelpaar in de Keychain; het apparaat-ID volgt uit de publieke sleutel.
            engine = FordosEngine(identity: IdentityStore.load(), cryptoProvider: CryptoKitProvider(), networkKey: key, relayEnabled: relay)
            if engine.isNewIdentity {
                let ok = IdentityStore.save(engine.identityData())
                engine.event(type: "identity_created", detail: "keychain=\(ok ? "ok" : "MISLUKT") fingerprint=\(engine.fingerprint)")
            }
            defaults.removeObject(forKey: "node_id") // ID van vóór M3 (willekeurig) is vervallen
            if let data = try? Data(contentsOf: snapshotURL) {
                if let err = engine.restore(data: data) { engine.event(type: "snapshot_restore_failed", detail: err) }
            }
            engine.event(type: "app_start", detail: "app \(Self.appVersion) · iOS \(ProcessInfo.processInfo.operatingSystemVersionString)")
            engine.setOnChange { [weak self] in self?.scheduleSave(); self?.publish() }
        }
        // Restore-identifiers: iOS mag de app op de achtergrond opnieuw starten voor Bluetooth-gebeurtenissen
        // (niet na geforceerd afsluiten door de gebruiker).
        central = CBCentralManager(delegate: self, queue: queue, options: [CBCentralManagerOptionRestoreIdentifierKey: "fordos-central"])
        peripheralManager = CBPeripheralManager(delegate: self, queue: queue, options: [CBPeripheralManagerOptionRestoreIdentifierKey: "fordos-peripheral"])
        queue.async { self.tick() }
        // Testmodus blijft aan na herstart of update van de app, tot de gebruiker hem zelf stopt.
        if defaults.bool(forKey: "running") { start() }
    }

    // MARK: publieke acties (vanuit UI)

    func start() { defaults.set(true, forKey: "running"); queue.async { self.running = true; self.startRoles(); self.publish() } }

    func stop() {
        defaults.set(false, forKey: "running")
        queue.async {
            self.running = false
            self.central.stopScan()
            self.peripheralManager.stopAdvertising()
            self.outgoing.values.forEach { $0.close(reason: "stop") }
            self.incoming.values.forEach { $0.link?.closeNormal() }
            self.incoming.removeAll()
            self.engine.event(type: "mesh_stopped", detail: "")
            self.publish()
        }
    }

    func setRelay(_ on: Bool) { queue.async { self.engine.setRelay(enabled: on); self.defaults.set(on, forKey: "relay"); self.publish() } }

    func send(dest: String, text: String, priority: Int32, ttlHours: Int32, completion: @escaping (String?) -> Void) {
        queue.async {
            let err = self.engine.createMessage(destHex: dest, text: text, priority: priority, ttlHours: ttlHours)
            if err == nil { self.onNewLocalMessage() }
            DispatchQueue.main.async { completion(err) }
        }
    }

    func exportLog(json: Bool, completion: @escaping (URL?) -> Void) {
        queue.async {
            let text = json ? self.engine.logJson() : self.engine.logCsv()
            let url = FileManager.default.temporaryDirectory.appendingPathComponent("fordos-log-\(Int(Date().timeIntervalSince1970)).\(json ? "json" : "csv")")
            try? text.write(to: url, atomically: true, encoding: .utf8)
            DispatchQueue.main.async { completion(url) }
        }
    }

    // MARK: intern (op `queue`)

    private func tick() {
        engine.expire()
        if running {
            reconnectKnown()
            if Date().timeIntervalSince(lastScanRestart) > 60 { restartScan() } // nieuwe/gewijzigde Bluetooth-adressen vinden
        }
        publish()
        queue.asyncAfter(deadline: .now() + 15) { [weak self] in self?.tick() }
    }

    private func onNewLocalMessage() {
        cooldownUntil.removeAll()
        outgoing.values.forEach { $0.link?.refreshOffer() }
        incoming.values.forEach { $0.link?.refreshOffer() }
        if running { reconnectKnown(); restartScan() }
    }

    /// Opnieuw verbinden met bekende toestellen waarvan de afkoelperiode voorbij is.
    private func reconnectKnown() {
        guard central.state == .poweredOn else { return }
        for p in known.values { connect(p, reason: "reconnect") }
    }

    private func restartScan() {
        guard central.state == .poweredOn else { return }
        central.stopScan()
        central.scanForPeripherals(withServices: [GattProfile.service], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
        lastScanRestart = Date()
    }

    fileprivate func connect(_ p: CBPeripheral, reason: String) {
        if outgoing[p.identifier] != nil { return }
        if let until = cooldownUntil[p.identifier], until > Date() { return }
        if outgoing.count >= 3 { return }
        engine.event(type: "connect_attempt", detail: "id=\(p.identifier.uuidString) reason=\(reason)")
        let conn = CentralConnection(owner: self, peripheral: p)
        outgoing[p.identifier] = conn
        updatePeer(p.identifier, status: "verbinden…")
        central.connect(p, options: nil)
        queue.asyncAfter(deadline: .now() + 15) { [weak self, weak conn] in
            guard let self = self, let conn = conn, conn.link?.isAuthenticated != true else { return }
            // Geen verbinding binnen 15 s: toestel waarschijnlijk weg of van adres gewisseld.
            if conn.link == nil { self.known[p.identifier] = nil }
            conn.close(reason: "timeout")
        }
    }

    private func scheduleSave() {
        guard !saveScheduled else { return }
        saveScheduled = true
        queue.asyncAfter(deadline: .now() + 0.5) {
            self.saveScheduled = false
            try? FileManager.default.createDirectory(at: self.snapshotURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            // Bestandsbescherming: alleen leesbaar wanneer het toestel ontgrendeld is geweest.
            try? self.engine.snapshot().write(to: self.snapshotURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
    }

    fileprivate func publish() {
        let c = engine.counters()
        let out = engine.outbox(), inb = engine.inbox(), q = engine.queue(), l = engine.recentLog(max: 200)
        let id = engine.nodeIdHex, relay = engine.relayEnabled, cts = engine.contacts(), fp = engine.fingerprint
        let state: String
        switch central?.state {
        case .poweredOn?: state = running ? "aan · mesh actief" : "aan · mesh gestopt"
        case .poweredOff?: state = "uit"
        case .unauthorized?: state = "geen toestemming"
        case .unsupported?: state = "niet ondersteund"
        default: state = "onbekend"
        }
        DispatchQueue.main.async {
            self.counters = c; self.outbox = out; self.inbox = inb; self.queueItems = q; self.log = l
            self.nodeId = id; self.relayEnabled = relay; self.bluetoothState = state
            self.contacts = cts; self.fingerprint = fp
        }
    }

    fileprivate func updatePeer(_ id: UUID, nodeId: String? = nil, rssi: Int? = nil, status: String? = nil, exchangedDelta: Int = 0) {
        DispatchQueue.main.async {
            let key = id.uuidString
            var p = self.peers.first { $0.id == key } ?? PeerView(id: key, nodeId: nil, lastSeen: Date(), rssi: nil, status: "gezien", exchanged: 0)
            if let n = nodeId { p.nodeId = n }
            if let r = rssi { p.rssi = r }
            if let s = status { p.status = s }
            p.lastSeen = Date()
            p.exchanged += exchangedDelta
            self.peers.removeAll { $0.id == key }
            self.peers.insert(p, at: 0)
        }
    }

    private func startRoles() {
        guard running else { return }
        if central.state == .poweredOn && !central.isScanning {
            // Op de achtergrond negeert iOS AllowDuplicates en scant het minder vaak.
            central.scanForPeripherals(withServices: [GattProfile.service], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
            lastScanRestart = Date()
            engine.event(type: "scan_started", detail: "")
        }
        if peripheralManager.state == .poweredOn && characteristics.isEmpty { addService() }
    }

    private func addService() {
        let svc = CBMutableService(type: GattProfile.service, primary: true)
        var chars: [CBMutableCharacteristic] = [
            CBMutableCharacteristic(type: GattProfile.protocolInfo, properties: [.read], value: nil, permissions: [.readable]),
            CBMutableCharacteristic(type: GattProfile.status, properties: [.read], value: nil, permissions: [.readable]),
        ]
        for (code, uuid) in GattProfile.channels {
            let c = CBMutableCharacteristic(type: uuid, properties: [.write, .notify], value: nil, permissions: [.writeable])
            characteristics[code] = c
            chars.append(c)
        }
        svc.characteristics = chars
        peripheralManager.add(svc)
    }

    private func logEncounter(role: String, id: UUID, link: LinkHandle?, outcome: String, extra: String = "") {
        engine.event(type: "encounter", detail: "role=\(role) id=\(id.uuidString) peer=\(link?.peerIdHex ?? "-") \(link?.statsSummary() ?? "") outcome=\(outcome) \(extra)")
    }

    // MARK: inkomende verbinding (wij zijn peripheral)

    fileprivate final class IncomingSession {
        let central: CBCentral
        var subscribed = Set<Int32>()
        var link: LinkHandle?
        var pending: [(Int32, Data)] = []
        init(central: CBCentral) { self.central = central }
    }

    private func flush(_ s: IncomingSession) {
        while let (code, data) = s.pending.first, let ch = characteristics[code] {
            if peripheralManager.updateValue(data, for: ch, onSubscribedCentrals: [s.central]) {
                s.pending.removeFirst()
            } else {
                return // wachtrij vol: verder in peripheralManagerIsReady(toUpdateSubscribers:)
            }
        }
    }

    // MARK: uitgaande verbinding (wij zijn central)

    fileprivate final class CentralConnection: NSObject, CBPeripheralDelegate {
        unowned let owner: MeshController
        let peripheral: CBPeripheral
        let discoveredAt = Date()
        var connectedAt: Date?
        var link: LinkHandle?
        var chars: [Int32: CBCharacteristic] = [:]
        var toSubscribe: [Int32] = []
        var writes: [(Int32, Data)] = []
        var writing = false
        var closed = false

        init(owner: MeshController, peripheral: CBPeripheral) {
            self.owner = owner; self.peripheral = peripheral
            super.init()
            peripheral.delegate = self
        }

        func close(reason: String) {
            guard !closed else { return }
            closed = true
            if link == nil { owner.logEncounter(role: "central", id: peripheral.identifier, link: nil, outcome: reason) }
            link?.closeNormal()
            owner.central.cancelPeripheralConnection(peripheral)
            owner.outgoing[peripheral.identifier] = nil
            // Beide toestellen zijn central én peripheral. Om botsende gelijktijdige verbindingen te beperken
            // wacht het toestel met de hoogste NodeId langer; het andere neemt meestal het initiatief.
            var wait: TimeInterval = 20
            if let peer = link?.peerIdHex ?? owner.knownNode[peripheral.identifier] {
                owner.knownNode[peripheral.identifier] = peer
                if owner.engine.nodeIdHex > peer { wait = 45 }
            }
            owner.cooldownUntil[peripheral.identifier] = Date().addingTimeInterval(wait)
        }

        func write(_ code: Int32, _ data: Data) { writes.append((code, data)); pump() }

        private func pump() {
            guard !writing, !closed, let (code, data) = writes.first, let c = chars[code] else { return }
            writes.removeFirst()
            writing = true
            peripheral.writeValue(data, for: c, type: .withResponse)
        }

        func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
            guard error == nil, let svc = p.services?.first(where: { $0.uuid == GattProfile.service }) else { close(reason: "no_service"); return }
            p.discoverCharacteristics(nil, for: svc)
        }

        func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
            for c in service.characteristics ?? [] { if let code = GattProfile.channel(of: c.uuid) { chars[code] = c } }
            guard chars.count == 4 else { close(reason: "incomplete_service"); return }
            toSubscribe = GattProfile.subscribeOrder
            subscribeNext()
        }

        private func subscribeNext() {
            if let code = toSubscribe.first, let c = chars[code] {
                p_setNotify(c)
            } else {
                startLink()
            }
        }
        private func p_setNotify(_ c: CBCharacteristic) { peripheral.setNotifyValue(true, for: c) }

        func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor c: CBCharacteristic, error: Error?) {
            guard error == nil else { close(reason: "subscribe_failed"); return }
            if !toSubscribe.isEmpty { toSubscribe.removeFirst() }
            subscribeNext()
        }

        private func startLink() {
            // NB: .withResponse geeft 512 (lange/prepared writes); Android weigert die. Gebruik ATT-MTU − 3.
            let size = Int32(peripheral.maximumWriteValueLength(for: .withoutResponse))
            let l = owner.engine.createLink(isCentral: true, maxFragmentSize: size) { [weak self] ch, data in
                self?.write(ch.int32Value, data as Data)
            }
            link = l
            let id = peripheral.identifier
            l.setOnSyncComplete { [weak self] in
                guard let self = self else { return }
                self.owner.updatePeer(id, nodeId: l.peerIdHex, status: "gesynchroniseerd", exchangedDelta: Int(l.exchanged))
                self.owner.queue.asyncAfter(deadline: .now() + 1) { self.close(reason: "sync_complete") }
            }
            l.setOnClosed { [weak self] reason in
                guard let self = self else { return }
                self.owner.logEncounter(role: "central", id: id, link: l, outcome: reason)
                self.close(reason: reason)
            }
            l.start()
        }

        func peripheral(_ p: CBPeripheral, didWriteValueFor c: CBCharacteristic, error: Error?) {
            writing = false
            if error != nil { link?.closeTransportLost(); return }
            pump()
        }

        func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
            guard error == nil, let code = GattProfile.channel(of: c.uuid), let v = c.value else { return }
            link?.onFragment(channel: code, data: v)
        }
    }
}

// MARK: - CBCentralManagerDelegate

extension MeshController: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        engine.event(type: "central_state", detail: "\(c.state.rawValue)")
        startRoles(); publish()
    }

    func centralManager(_ c: CBCentralManager, willRestoreState dict: [String: Any]) {
        engine.event(type: "central_restored", detail: "")
        running = true
        if let ps = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral] {
            ps.forEach { c.cancelPeripheralConnection($0) } // schone start; opnieuw ontdekken
        }
    }

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        guard running else { return }
        updatePeer(p.identifier, rssi: RSSI.intValue)
        if known[p.identifier] == nil { engine.event(type: "device_discovered", detail: "id=\(p.identifier.uuidString) rssi=\(RSSI)") }
        known[p.identifier] = p
        connect(p, reason: "discovered")
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) {
        guard let conn = outgoing[p.identifier] else { c.cancelPeripheralConnection(p); return }
        conn.connectedAt = Date()
        updatePeer(p.identifier, status: "verbonden (central)")
        p.discoverServices([GattProfile.service])
    }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        outgoing[p.identifier]?.close(reason: "connect_failed")
    }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        outgoing[p.identifier]?.link?.closeTransportLost()
        outgoing[p.identifier]?.close(reason: "disconnected")
        updatePeer(p.identifier, status: "verbroken")
    }
}

// MARK: - CBPeripheralManagerDelegate

extension MeshController: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ pm: CBPeripheralManager) {
        engine.event(type: "peripheral_state", detail: "\(pm.state.rawValue)")
        startRoles(); publish()
    }

    func peripheralManager(_ pm: CBPeripheralManager, willRestoreState dict: [String: Any]) {
        engine.event(type: "peripheral_restored", detail: "")
        running = true
        if let services = dict[CBPeripheralManagerRestoredStateServicesKey] as? [CBMutableService],
           let svc = services.first(where: { $0.uuid == GattProfile.service }) {
            for c in svc.characteristics ?? [] {
                if let mc = c as? CBMutableCharacteristic, let code = GattProfile.channel(of: mc.uuid) { characteristics[code] = mc }
            }
        }
    }

    func peripheralManager(_ pm: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if let error = error { engine.event(type: "add_service_failed", detail: error.localizedDescription); return }
        // Op de achtergrond verplaatst iOS de service-UUID naar de "overflow area": alleen andere iOS-apparaten
        // die expliciet naar deze UUID scannen zien hem dan (zie KNOWN_LIMITATIONS.md).
        pm.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [GattProfile.service]])
    }

    func peripheralManagerDidStartAdvertising(_ pm: CBPeripheralManager, error: Error?) {
        engine.event(type: error == nil ? "advertising_started" : "advertising_failed", detail: error?.localizedDescription ?? "")
    }

    func peripheralManager(_ pm: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        let value: Data
        switch request.characteristic.uuid {
        case GattProfile.protocolInfo: value = engine.protocolInfo()
        case GattProfile.status:
            let c = engine.counters()
            value = Data([UInt8(min(c.stored, 255)), UInt8(min(c.relayed, 255)), engine.relayEnabled ? 1 : 0])
        default: pm.respond(to: request, withResult: .attributeNotFound); return
        }
        guard request.offset <= value.count else { pm.respond(to: request, withResult: .invalidOffset); return }
        request.value = value.subdata(in: request.offset..<value.count)
        pm.respond(to: request, withResult: .success)
    }

    func peripheralManager(_ pm: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        for r in requests {
            guard let code = GattProfile.channel(of: r.characteristic.uuid), let v = r.value, r.offset == 0 else {
                pm.respond(to: requests[0], withResult: .requestNotSupported); return
            }
            var s = incoming[r.central.identifier]
            let newSession = s?.link.map { $0.needsNewSession(channel: code, data: v) } ?? engine.isHelloFragment(channel: code, data: v)
            if newSession {
                // De central begint opnieuw (HELLO) zonder dat iOS een nieuwe aanmelding meldde: verse sessie.
                s?.link?.closeTransportLost()
                let fresh = IncomingSession(central: r.central)
                fresh.subscribed = Set(GattProfile.channels.keys)
                incoming[r.central.identifier] = fresh
                engine.event(type: "session_restart", detail: "role=peripheral id=\(r.central.identifier.uuidString)")
                startIncomingLink(fresh)
                s = fresh
            }
            s?.link?.onFragment(channel: code, data: v)
        }
        pm.respond(to: requests[0], withResult: .success)
    }

    func peripheralManager(_ pm: CBPeripheralManager, central: CBCentral, didSubscribeTo c: CBCharacteristic) {
        guard let code = GattProfile.channel(of: c.uuid) else { return }
        // Nieuwe verbinding van een bekende central terwijl de oude sessie nog bestaat (afmelding gemist):
        // oude sessie opruimen, anders wordt er nooit een nieuwe sessie gestart.
        if let old = incoming[central.identifier], old.subscribed.contains(code) || old.link?.isClosed == true {
            old.link?.closeTransportLost()
            incoming[central.identifier] = nil
        }
        let s = incoming[central.identifier] ?? IncomingSession(central: central)
        incoming[central.identifier] = s
        s.subscribed.insert(code)
        updatePeer(central.identifier, status: "verbonden (peripheral)")
        guard s.subscribed.count == 4, s.link == nil else { return }
        startIncomingLink(s)
    }

    private func startIncomingLink(_ s: IncomingSession) {
        let central = s.central
        let l = engine.createLink(isCentral: false, maxFragmentSize: Int32(central.maximumUpdateValueLength)) { [weak self, weak s] ch, data in
            guard let self = self, let s = s else { return }
            s.pending.append((ch.int32Value, data as Data))
            self.flush(s)
        }
        s.link = l
        let id = central.identifier
        l.setOnSyncComplete { [weak self] in self?.updatePeer(id, nodeId: l.peerIdHex, status: "gesynchroniseerd (peripheral)", exchangedDelta: Int(l.exchanged)) }
        l.setOnClosed { [weak self, weak s] reason in
            guard let self = self else { return }
            self.logEncounter(role: "peripheral", id: id, link: l, outcome: reason)
            if let s = s, self.incoming[id] === s { self.incoming[id] = nil }
        }
        l.start()
    }

    func peripheralManager(_ pm: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom c: CBCharacteristic) {
        if let s = incoming.removeValue(forKey: central.identifier) { s.link?.closeTransportLost() }
        updatePeer(central.identifier, status: "verbroken")
    }

    func peripheralManagerIsReady(toUpdateSubscribers pm: CBPeripheralManager) {
        incoming.values.forEach { flush($0) }
    }
}

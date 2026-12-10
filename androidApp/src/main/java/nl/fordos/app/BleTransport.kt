package nl.fordos.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import nl.fordos.core.*

/**
 * Bluetooth Low Energy-transport: tegelijk peripheral (GATT-server + adverteren) en central (scannen + verbinden).
 * Alle protocol-logica zit in de gedeelde kern (PeerLink); deze klasse verplaatst alleen bytes.
 * Alle toestand wordt alleen op de kern-thread (runtime.handler) gewijzigd.
 */
@SuppressLint("MissingPermission")
class BleTransport(private val context: Context, private val rt: FordosRuntime) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private var server: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private val centrals = HashMap<String, CentralConn>()
    private val peripherals = HashMap<String, PeripheralSession>()
    private val cooldownUntil = HashMap<String, Long>()

    @Volatile var running = false
        private set

    var maxCentralConnections = 3
    var cooldownMs = 20_000L

    fun bluetoothStatus(): String = when {
        adapter == null -> "niet beschikbaar"
        adapter?.isEnabled != true -> "uit"
        running -> "aan · mesh actief"
        else -> "aan · mesh gestopt"
    }

    fun start() = rt.post {
        if (running) return@post
        val a = adapter
        if (a == null || !a.isEnabled) { rt.log.event("ble_unavailable"); rt.publish(); return@post }
        running = true
        openServer()
        startAdvertising()
        startScan()
        rt.log.event("mesh_started")
        rt.publish()
    }

    fun stop() = rt.post {
        if (!running) return@post
        running = false
        rt.handler.removeCallbacks(restartScan)
        runCatching { scanner?.stopScan(scanCallback) }
        runCatching { advertiser?.stopAdvertising(advertiseCallback) }
        centrals.values.toList().forEach { it.close("stop") }
        peripherals.values.toList().forEach { it.link?.close(CloseReason.NORMAL) }
        peripherals.clear()
        runCatching { server?.close() }
        server = null
        rt.log.event("mesh_stopped")
        rt.publish()
    }

    /** Nieuw eigen bericht: lopende sessies opnieuw laten aanbieden en wachttijden opheffen. */
    fun onNewLocalMessage() {
        cooldownUntil.clear()
        centrals.values.forEach { it.link?.refreshOffer() }
        peripherals.values.forEach { it.link?.refreshOffer() }
    }

    private fun updatePeer(address: String, nodeId: String? = null, rssi: Int? = null, status: String? = null, exchangedDelta: Int = 0) {
        val old = rt.peers[address]
        rt.peers[address] = PeerView(
            address = address,
            nodeId = nodeId ?: old?.nodeId,
            lastSeenMs = System.currentTimeMillis(),
            rssi = rssi ?: old?.rssi,
            status = status ?: old?.status ?: "gezien",
            exchanged = (old?.exchanged ?: 0) + exchangedDelta,
        )
    }

    // ------------------------------------------------------------------ Peripheral-rol

    private fun openServer() {
        val s = manager.openGattServer(context, serverCallback) ?: run { rt.log.event("gatt_server_failed"); return }
        val svc = BluetoothGattService(GattProfile.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        svc.addCharacteristic(BluetoothGattCharacteristic(GattProfile.PROTOCOL_INFO, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
        svc.addCharacteristic(BluetoothGattCharacteristic(GattProfile.STATUS, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
        for (ch in Channel.entries) {
            val c = BluetoothGattCharacteristic(
                GattProfile.uuidOf(ch),
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
            c.addDescriptor(BluetoothGattDescriptor(GattProfile.CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
            svc.addCharacteristic(c)
        }
        s.addService(svc)
        server = s
    }

    private fun protocolInfo(): ByteArray =
        ByteWriter().u8(PeerLink.PROTOCOL_VERSION).bytes(rt.nodeId.bytes).u8(PeerLink.CAPABILITIES).u8(GattProfile.PLATFORM_ANDROID).toByteArray()

    private fun statusInfo(): ByteArray {
        val c = rt.node.counters()
        return ByteWriter().u16(c.stored.coerceAtMost(0xFFFF)).u16(c.relayed.coerceAtMost(0xFFFF)).u8(if (rt.node.config.relayEnabled) 1 else 0).toByteArray()
    }

    /** Eén verbonden central (ander apparaat dat met ons verbindt). */
    private inner class PeripheralSession(val device: BluetoothDevice) {
        var mtu = 23
        val subscribed = HashSet<Channel>()
        var link: PeerLink? = null
        val notifyQueue = ArrayDeque<Pair<Channel, ByteArray>>()
        var notifying = false
        val connectedAt = System.currentTimeMillis()

        fun startLink() {
            if (link != null) return
            val l = PeerLink(rt.node, rt.registry, rt.networkKey.encodeToByteArray(), isCentral = false,
                maxFragmentSize = mtu - 3, transmit = { ch, bytes -> enqueue(ch, bytes) })
            link = l
            l.onSyncComplete = { updatePeer(device.address, l.peerId?.toString(), status = "gesynchroniseerd (peripheral)", exchangedDelta = l.stats.bundlesSent + l.stats.bundlesReceived) }
            l.onClosed = { reason -> logEncounter("peripheral", device.address, null, connectedAt, null, l, reason.name) }
            l.start()
        }

        fun enqueue(ch: Channel, bytes: ByteArray) { notifyQueue.addLast(ch to bytes); pump() }

        fun pump() {
            if (notifying) return
            val s = server ?: return
            val (ch, bytes) = notifyQueue.removeFirstOrNull() ?: return
            val c = s.getService(GattProfile.SERVICE)?.getCharacteristic(GattProfile.uuidOf(ch)) ?: return
            notifying = true
            val ok = if (Build.VERSION.SDK_INT >= 33) {
                s.notifyCharacteristicChanged(device, c, false, bytes) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.value = bytes
                @Suppress("DEPRECATION")
                s.notifyCharacteristicChanged(device, c, false)
            }
            if (!ok) { notifying = false; rt.log.event("notify_failed", "device" to device.address); link?.close(CloseReason.TRANSPORT_LOST) }
        }
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) = rt.post {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                peripherals.getOrPut(device.address) { PeripheralSession(device) }
                updatePeer(device.address, status = "verbonden (peripheral)")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                peripherals.remove(device.address)?.link?.close(CloseReason.TRANSPORT_LOST)
                updatePeer(device.address, status = "verbroken")
            }
            rt.publish()
        }.let { }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) = rt.post { peripherals[device.address]?.mtu = mtu }.let { }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic) {
            val value = when (characteristic.uuid) {
                GattProfile.PROTOCOL_INFO -> protocolInfo()
                GattProfile.STATUS -> statusInfo()
                else -> null
            }
            if (value == null || offset > value.size) server?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
            else server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value.copyOfRange(offset, value.size))
        }

        override fun onCharacteristicWriteRequest(device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            val ch = GattProfile.channelOf(characteristic.uuid)
            val ok = ch != null && !preparedWrite && offset == 0 && value != null
            if (responseNeeded) server?.sendResponse(device, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, offset, null)
            if (ok) rt.post {
                val ps = peripherals.getOrPut(device.address) { PeripheralSession(device) }
                if (PeerLink.needsNewSession(ps.link, ch!!, value!!)) {
                    // Central begint opnieuw over dezelfde verbinding: verse sessie (zie PeerLink.needsNewSession).
                    ps.link?.close(CloseReason.TRANSPORT_LOST)
                    ps.link = null
                    rt.log.event("session_restart", "role" to "peripheral", "device" to device.address)
                    ps.startLink()
                }
                ps.link?.onFragment(ch, value)
            }
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
            val ch = GattProfile.channelOf(descriptor.characteristic.uuid) ?: return
            val enable = value != null && value.isNotEmpty() && value[0].toInt() != 0
            rt.post {
                val ps = peripherals.getOrPut(device.address) { PeripheralSession(device) }
                if (enable) ps.subscribed += ch else ps.subscribed -= ch
                if (ps.subscribed.containsAll(Channel.entries)) ps.startLink()
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) = rt.post {
            peripherals[device.address]?.let { it.notifying = false; it.pump() }
        }.let { }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) = rt.post { rt.log.event("advertising_started") }.let { }
        override fun onStartFailure(errorCode: Int) = rt.post { rt.log.event("advertising_failed", "code" to errorCode) }.let { }
    }

    private fun startAdvertising() {
        advertiser = adapter?.bluetoothLeAdvertiser ?: run { rt.log.event("advertising_unsupported"); return }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .build()
        // Alleen de service-UUID (16 bytes) in het advertentiepakket; geen apparaatnaam of identiteit.
        val data = AdvertiseData.Builder().addServiceUuid(ParcelUuid(GattProfile.SERVICE)).setIncludeDeviceName(false).build()
        advertiser?.startAdvertising(settings, data, advertiseCallback)
    }

    // ------------------------------------------------------------------ Central-rol

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = rt.post { onDiscovered(result) }.let { }
        override fun onBatchScanResults(results: MutableList<ScanResult>) = rt.post { results.forEach { onDiscovered(it) } }.let { }
        override fun onScanFailed(errorCode: Int) = rt.post { rt.log.event("scan_failed", "code" to errorCode) }.let { }
    }

    private fun startScan() {
        scanner = adapter?.bluetoothLeScanner ?: return
        // Filter op service-UUID: vereist om op Android ook met uitgeschakeld scherm te mogen scannen.
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(GattProfile.SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner?.startScan(filters, settings, scanCallback)
        rt.log.event("scan_started")
        // Android zet scans die langer dan 30 minuten lopen terug naar 'opportunistisch': elke 25 min herstarten.
        // (Max. 5 scanstarts per 30 s per app; dit blijft daar ruim onder.)
        rt.handler.removeCallbacks(restartScan)
        rt.handler.postDelayed(restartScan, 25 * 60_000L)
    }

    private val restartScan = Runnable {
        if (!running) return@Runnable
        runCatching { scanner?.stopScan(scanCallback) }
        rt.log.event("scan_restart")
        startScan()
    }

    private fun onDiscovered(result: ScanResult) {
        if (!running) return
        val address = result.device.address
        val now = System.currentTimeMillis()
        val isNew = rt.peers[address] == null
        updatePeer(address, rssi = result.rssi)
        if (isNew) rt.log.event("device_discovered", "address" to address, "rssi" to result.rssi)
        if (centrals.containsKey(address) || peripherals.containsKey(address)) return
        if ((cooldownUntil[address] ?: 0) > now) return
        if (centrals.size >= maxCentralConnections) return
        val conn = CentralConn(result.device, now, result.rssi)
        centrals[address] = conn
        conn.connect()
    }

    /** Uitgaande verbinding naar een ander FORDOS-apparaat. */
    private inner class CentralConn(val device: BluetoothDevice, val discoveredAt: Long, val rssi: Int) {
        var gatt: BluetoothGatt? = null
        var mtu = 23
        var link: PeerLink? = null
        var connectedAt: Long? = null
        var servicesAt: Long? = null
        private val ops = ArrayDeque<() -> Boolean>()
        private var opBusy = false
        private var closed = false
        private val chars = HashMap<Channel, BluetoothGattCharacteristic>()

        fun connect() {
            updatePeer(device.address, status = "verbinden…")
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            rt.handler.postDelayed({ if (link?.state != LinkState.IDLE && !closed && link?.stats?.authenticatedAtMs == null) close("timeout") }, 15_000)
        }

        fun close(reason: String) {
            if (closed) return
            closed = true
            link?.close(CloseReason.NORMAL)
            if (link == null) logEncounter("central", device.address, rssi, discoveredAt, connectedAt, null, reason)
            runCatching { gatt?.disconnect(); gatt?.close() }
            centrals.remove(device.address)
            cooldownUntil[device.address] = System.currentTimeMillis() + cooldownMs
            rt.publish()
        }

        private fun enqueue(op: () -> Boolean) { ops.addLast(op); next() }
        private fun next() {
            if (opBusy || closed) return
            val op = ops.removeFirstOrNull() ?: return
            opBusy = true
            if (!op()) { rt.log.event("gatt_op_failed", "device" to device.address); close("gatt_op_failed") }
        }
        private fun opDone() { opBusy = false; next() }

        private fun write(ch: Channel, bytes: ByteArray) = enqueue {
            val g = gatt ?: return@enqueue false
            val c = chars[ch] ?: return@enqueue false
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION") run { c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; c.value = bytes; g.writeCharacteristic(c) }
            }
        }

        private fun subscribe(ch: Channel) = enqueue {
            val g = gatt ?: return@enqueue false
            val c = chars[ch] ?: return@enqueue false
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(GattProfile.CCCD) ?: return@enqueue false
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION") run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
            }
        }

        private fun startLink() = enqueue {
            val l = PeerLink(rt.node, rt.registry, rt.networkKey.encodeToByteArray(), isCentral = true,
                maxFragmentSize = mtu - 3, transmit = { ch, bytes -> write(ch, bytes) })
            link = l
            l.onSyncComplete = {
                updatePeer(device.address, l.peerId?.toString(), status = "gesynchroniseerd", exchangedDelta = l.stats.bundlesSent + l.stats.bundlesReceived)
                // Korte ontmoeting afgerond: verbinding vrijgeven voor anderen (batterij en capaciteit).
                rt.handler.postDelayed({ close("sync_complete") }, 1_000)
            }
            l.onClosed = { reason ->
                logEncounter("central", device.address, rssi, discoveredAt, connectedAt, l, reason.name)
                if (!closed) close(reason.name)
            }
            l.start()
            opDone()
            true
        }

        private fun handleNotify(uuid: java.util.UUID, value: ByteArray) {
            val ch = GattProfile.channelOf(uuid) ?: return
            link?.onFragment(ch, value)
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = rt.post {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    connectedAt = System.currentTimeMillis()
                    updatePeer(device.address, status = "verbonden (central)")
                    if (!g.requestMtu(517)) g.discoverServices()
                } else {
                    link?.close(CloseReason.TRANSPORT_LOST)
                    close("disconnected_status_$status")
                }
            }.let { }

            override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) = rt.post {
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
                g.discoverServices()
            }.let { }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = rt.post {
                servicesAt = System.currentTimeMillis()
                val svc = g.getService(GattProfile.SERVICE)
                if (svc == null) { rt.log.event("not_fordos", "device" to device.address); close("no_service"); return@post }
                for (ch in Channel.entries) svc.getCharacteristic(GattProfile.uuidOf(ch))?.let { chars[ch] = it }
                if (chars.size != Channel.entries.size) { close("incomplete_service"); return@post }
                GattProfile.SUBSCRIBE_ORDER.forEach { subscribe(it) }
                startLink()
            }.let { }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = rt.post {
                if (status != BluetoothGatt.GATT_SUCCESS) { close("subscribe_failed_$status"); return@post }
                opDone()
            }.let { }

            override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = rt.post {
                if (status != BluetoothGatt.GATT_SUCCESS) { rt.log.event("write_failed", "status" to status); link?.close(CloseReason.TRANSPORT_LOST); return@post }
                opDone()
            }.let { }

            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                val copy = value.copyOf()
                rt.post { handleNotify(characteristic.uuid, copy) }
            }

            @Deprecated("Android 12 en ouder")
            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT >= 33) return
                @Suppress("DEPRECATION") val copy = characteristic.value?.copyOf() ?: return
                rt.post { handleNotify(characteristic.uuid, copy) }
            }
        }
    }

    /** Registreert meetwaarden per ontmoeting (TEST_PLAN.md, deel 19 van de opdracht). */
    private fun logEncounter(role: String, address: String, rssi: Int?, startMs: Long, connectedMs: Long?, link: PeerLink?, outcome: String) {
        val s = link?.stats
        rt.log.event(
            "encounter",
            "role" to role, "address" to address, "peer" to link?.peerId, "rssi" to rssi,
            "connect_ms" to connectedMs?.let { it - startMs },
            "auth_ms" to s?.authenticatedAtMs?.let { it - startMs },
            "sync_ms" to s?.syncCompleteAtMs?.let { it - startMs },
            "bundles_sent" to s?.bundlesSent, "bundles_received" to s?.bundlesReceived,
            "bytes_sent" to s?.bytesSent, "bytes_received" to s?.bytesReceived,
            "fragments_rejected" to s?.fragmentsRejected,
            "success" to (s?.syncCompleteAtMs != null), "outcome" to outcome,
        )
    }
}

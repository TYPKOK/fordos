package nl.fordos.app

import nl.fordos.core.Channel
import java.util.UUID

/** FORDOS GATT-profiel v1 — identiek op iOS (zie PROTOCOL_SPECIFICATION.md §3). */
object GattProfile {
    val SERVICE: UUID = UUID.fromString("F0D10001-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    val PROTOCOL_INFO: UUID = UUID.fromString("F0D10002-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    val HANDSHAKE: UUID = UUID.fromString("F0D10003-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    val INVENTORY: UUID = UUID.fromString("F0D10004-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    val DATA: UUID = UUID.fromString("F0D10005-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    val ACK: UUID = UUID.fromString("F0D10006-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    val STATUS: UUID = UUID.fromString("F0D10007-0B5E-4A6C-9E7A-3C1D2B4F5A60")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    fun uuidOf(ch: Channel): UUID = when (ch) {
        Channel.HANDSHAKE -> HANDSHAKE
        Channel.INVENTORY -> INVENTORY
        Channel.DATA -> DATA
        Channel.ACK -> ACK
    }

    fun channelOf(uuid: UUID): Channel? = Channel.entries.firstOrNull { uuidOf(it) == uuid }

    /** Volgorde van abonneren; HANDSHAKE als laatste = signaal "klaar" voor de peripheral. */
    val SUBSCRIBE_ORDER = listOf(Channel.DATA, Channel.ACK, Channel.INVENTORY, Channel.HANDSHAKE)

    const val PLATFORM_ANDROID = 2
    const val PLATFORM_IOS = 1
}

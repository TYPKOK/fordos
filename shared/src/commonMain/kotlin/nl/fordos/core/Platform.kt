package nl.fordos.core

/**
 * Platformafhankelijke primitieven. Bewust minimaal: alleen gestandaardiseerde
 * algoritmen uit de platformbibliotheken (geen eigen cryptografie).
 */
expect object PlatformCrypto {
    fun sha256(data: ByteArray): ByteArray
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray
    fun randomBytes(size: Int): ByteArray
}

/** Klok-abstractie zodat tests en simulaties de tijd kunnen sturen. */
fun interface Clock {
    /** Milliseconden sinds 1970-01-01 UTC. */
    fun nowMillis(): Long
}

/** Tijdsvaste vergelijking om timing-lekken bij MAC-controle te voorkomen. */
fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
    if (a.size != b.size) return false
    var diff = 0
    for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
    return diff == 0
}

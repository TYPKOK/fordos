package nl.fordos.core

// Kern-tests draaien op de JVM; CryptoKit is alleen vanuit Swift bereikbaar (zie iosApp en scripts/crypto-interop.swift).
actual fun testCrypto(): E2eCrypto = throw UnsupportedOperationException("Kern-tests draaien op de JVM")

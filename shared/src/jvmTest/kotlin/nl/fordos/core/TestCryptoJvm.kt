package nl.fordos.core

actual fun testCrypto(): E2eCrypto = BcCrypto()

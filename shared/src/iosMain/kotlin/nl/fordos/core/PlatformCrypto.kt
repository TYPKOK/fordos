package nl.fordos.core

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault

// LET OP: deze iOS-implementatie is op Linux niet gecompileerd; eerst bouwen op een Mac.
@OptIn(ExperimentalForeignApi::class)
actual object PlatformCrypto {
    actual fun sha256(data: ByteArray): ByteArray {
        val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
        val input = if (data.isEmpty()) ByteArray(1) else data
        input.usePinned { inp ->
            out.usePinned { o ->
                CC_SHA256(inp.addressOf(0), data.size.convert(), o.addressOf(0).reinterpret<UByteVar>())
            }
        }
        return out
    }

    actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
        val k = if (key.isEmpty()) ByteArray(1) else key
        val d = if (data.isEmpty()) ByteArray(1) else data
        k.usePinned { kp ->
            d.usePinned { dp ->
                out.usePinned { o ->
                    CCHmac(kCCHmacAlgSHA256, kp.addressOf(0), key.size.convert(), dp.addressOf(0), data.size.convert(), o.addressOf(0))
                }
            }
        }
        return out
    }

    actual fun randomBytes(size: Int): ByteArray {
        val out = ByteArray(size)
        if (size == 0) return out
        out.usePinned { o ->
            val status = SecRandomCopyBytes(kSecRandomDefault, size.convert(), o.addressOf(0))
            check(status == 0) { "SecRandomCopyBytes faalde: $status" }
        }
        return out
    }
}

package com.nocapocket.android.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.nocapocket.android.BuildConfig
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI

enum class VaultSecretSlot(val keyName: String, val displayName: String, val hintPrefix: String) {
    NVIDIA("NVIDIA_API_KEY", "NVIDIA Build (NIM 1M)", "nvapi-"),
    GEMINI("GEMINI_API_KEY", "Google Gemini API", "AIza"),
    OPENAI("OPENAI_API_KEY", "OpenAI", "sk-"),
    OPENROUTER("OPENROUTER_API_KEY", "OpenRouter", "sk-or-"),
    ANTHROPIC("ANTHROPIC_API_KEY", "Anthropic", "sk-ant-"),
    CUSTOM_KEY("CUSTOM_OPENAI_API_KEY", "Custom OpenAI Key", "sk-"),
    CUSTOM_URL("CUSTOM_OPENAI_BASE_URL", "Custom OpenAI HTTPS URL", "https://")
}

data class VaultSlotStatus(
    val slot: VaultSecretSlot,
    val configured: Boolean,
    val maskedPreview: String,
    val sourceLabel: String
)

/**
 * Hardware-backed Android Keystore (AES-256-GCM) API Key Vault.
 *
 * Security guarantees:
 * 1) Encrypted at rest with MasterKey.KeyScheme.AES256_GCM in Android Keystore (TEE / StrongBox).
 * 2) Excluded from Android Auto Backup and USB device transfer via data_extraction_rules.xml.
 * 3) Write-only UI pattern: raw secrets are NEVER exposed back to Compose UI state or logs.
 * 4) Strict HTTPS + private-IP SSRF validation for custom OpenAI-compatible base URLs.
 */
class SecureKeyVault(context: Context) {

    private val encryptedPrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context.applicationContext,
            VAULT_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveSecret(slot: VaultSecretSlot, rawValue: String): Result<Unit> {
        val cleaned = rawValue.trim()
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Value cannot be empty."))
        }
        if (slot == VaultSecretSlot.CUSTOM_URL) {
            val validation = validateExternalHttpsUrl(cleaned)
            if (validation.isFailure) return Result.failure(validation.exceptionOrNull()!!)
        }
        if (cleaned.length > 512) {
            return Result.failure(IllegalArgumentException("Credential exceeds maximum allowed length."))
        }
        encryptedPrefs.edit().putString(slot.keyName, cleaned).apply()
        return Result.success(Unit)
    }

    fun clearSecret(slot: VaultSecretSlot) {
        encryptedPrefs.edit().remove(slot.keyName).apply()
    }

    fun wipeAllSecrets() {
        encryptedPrefs.edit().clear().apply()
    }

    /**
     * Internal read used exclusively by CloudProviderClient for outbound HTTPS headers.
     * Never pass the returned value into UI state, Toast/Snackbar, or Logcat.
     */
    internal fun getSecret(slot: VaultSecretSlot): String {
        val fromVault = encryptedPrefs.getString(slot.keyName, null)?.trim().orEmpty()
        if (fromVault.isNotEmpty()) return fromVault
        return readBuildConfigFallback(slot)
    }

    fun isConfigured(slot: VaultSecretSlot): Boolean = getSecret(slot).isNotEmpty()

    fun getStatusSnapshot(): List<VaultSlotStatus> = VaultSecretSlot.entries.map { slot ->
        val fromVault = encryptedPrefs.getString(slot.keyName, null)?.trim().orEmpty()
        val fromBuild = readBuildConfigFallback(slot)
        when {
            fromVault.isNotEmpty() -> VaultSlotStatus(
                slot = slot,
                configured = true,
                maskedPreview = maskForDisplay(slot, fromVault),
                sourceLabel = "Keystore AES-256 Vault"
            )
            fromBuild.isNotEmpty() -> VaultSlotStatus(
                slot = slot,
                configured = true,
                maskedPreview = maskForDisplay(slot, fromBuild),
                sourceLabel = "BuildConfig"
            )
            else -> VaultSlotStatus(
                slot = slot,
                configured = false,
                maskedPreview = "Not configured",
                sourceLabel = "Empty"
            )
        }
    }

    private fun readBuildConfigFallback(slot: VaultSecretSlot): String = when (slot) {
        VaultSecretSlot.NVIDIA -> BuildConfig.NVIDIA_API_KEY.trim()
        VaultSecretSlot.GEMINI -> BuildConfig.GEMINI_API_KEY.trim()
        VaultSecretSlot.OPENAI -> BuildConfig.OPENAI_API_KEY.trim()
        VaultSecretSlot.OPENROUTER -> BuildConfig.OPENROUTER_API_KEY.trim()
        VaultSecretSlot.ANTHROPIC -> BuildConfig.ANTHROPIC_API_KEY.trim()
        VaultSecretSlot.CUSTOM_KEY -> BuildConfig.CUSTOM_OPENAI_API_KEY.trim()
        VaultSecretSlot.CUSTOM_URL -> BuildConfig.CUSTOM_OPENAI_BASE_URL.trim()
    }

    private fun maskForDisplay(slot: VaultSecretSlot, secret: String): String {
        if (slot == VaultSecretSlot.CUSTOM_URL) {
            return runCatching {
                val uri = URI(secret)
                "${uri.scheme}://${uri.host}"
            }.getOrDefault("https://(configured)")
        }
        val suffix = if (secret.length >= 4) secret.takeLast(4) else "••••"
        return "${slot.hintPrefix}••••$suffix"
    }

    companion object {
        const val VAULT_PREFS_NAME = "noca_secure_key_vault"

        private fun isBlockedIpv4(a: Int, b: Int, c: Int, d: Int): Boolean {
            if (a !in 0..255 || b !in 0..255 || c !in 0..255 || d !in 0..255) return true
            if (a == 0 || a == 10 || a == 127) return true
            if (a == 100 && b in 64..127) return true // CGNAT
            if (a == 169 && b == 254) return true // Link-local & metadata
            if (a == 172 && b in 16..31) return true // RFC1918
            if (a == 192 && b == 0 && c == 0) return true
            if (a == 192 && b == 168) return true // RFC1918
            if (a == 198 && (b == 18 || b == 19)) return true
            if (a >= 224) return true // Multicast / reserved
            return false
        }

        private fun isBlockedAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress ||
                addr.isLinkLocalAddress || addr.isSiteLocalAddress || addr.isMulticastAddress
            ) {
                return true
            }
            val bytes = addr.address
            if (addr is Inet4Address && bytes.size == 4) {
                return isBlockedIpv4(
                    bytes[0].toInt() and 0xff,
                    bytes[1].toInt() and 0xff,
                    bytes[2].toInt() and 0xff,
                    bytes[3].toInt() and 0xff
                )
            }
            if (bytes.size == 16) {
                val b0 = bytes[0].toInt() and 0xff
                val b1 = bytes[1].toInt() and 0xff
                // Unique local fc00::/7 or link-local fe80::/10
                if ((b0 and 0xfe) == 0xfc) return true
                if (b0 == 0xfe && (b1 and 0xc0) == 0x80) return true
                // IPv4-mapped IPv6 ::ffff:a.b.c.d
                val isMapped = (0..9).all { bytes[it].toInt() == 0 } &&
                    (bytes[10].toInt() and 0xff) == 0xff &&
                    (bytes[11].toInt() and 0xff) == 0xff
                if (isMapped) {
                    return isBlockedIpv4(
                        bytes[12].toInt() and 0xff,
                        bytes[13].toInt() and 0xff,
                        bytes[14].toInt() and 0xff,
                        bytes[15].toInt() and 0xff
                    )
                }
            }
            return false
        }

        fun validateExternalHttpsUrl(rawUrl: String): Result<String> {
            return runCatching {
                val uri = URI(rawUrl.trim())
                require(uri.scheme.equals("https", ignoreCase = true)) {
                    "Custom cloud endpoint must use HTTPS."
                }
                require(uri.userInfo.isNullOrEmpty()) {
                    "URL must not embed credentials."
                }
                val host = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]")?.trimEnd('.')
                    ?: error("Endpoint host is missing.")
                val noZone = host.substringBefore('%')
                val mappedHex = Regex("^::ffff:(?:0:)?([0-9a-f]{1,4}):([0-9a-f]{1,4})$").matchEntire(noZone)
                val mappedDotted = Regex("^::ffff:(?:0:)?(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").matchEntire(noZone)
                val ipv4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").matchEntire(noZone)

                val blocked = noZone == "localhost" ||
                    noZone.endsWith(".localhost") ||
                    noZone.endsWith(".local") ||
                    noZone.endsWith(".internal") ||
                    noZone.endsWith(".home.arpa") ||
                    noZone == "::1" ||
                    noZone == "::" ||
                    noZone == "0.0.0.0" ||
                    noZone.startsWith("fc") ||
                    noZone.startsWith("fd") ||
                    noZone.startsWith("ff") ||
                    Regex("^fe[89ab][0-9a-f]?:").containsMatchIn(noZone) ||
                    (ipv4 != null && isBlockedIpv4(
                        ipv4.groupValues[1].toInt(),
                        ipv4.groupValues[2].toInt(),
                        ipv4.groupValues[3].toInt(),
                        ipv4.groupValues[4].toInt()
                    )) ||
                    (mappedDotted != null && isBlockedIpv4(
                        mappedDotted.groupValues[1].toInt(),
                        mappedDotted.groupValues[2].toInt(),
                        mappedDotted.groupValues[3].toInt(),
                        mappedDotted.groupValues[4].toInt()
                    )) ||
                    (mappedHex != null && run {
                        val hi = mappedHex.groupValues[1].toInt(16)
                        val lo = mappedHex.groupValues[2].toInt(16)
                        isBlockedIpv4((hi shr 8) and 0xff, hi and 0xff, (lo shr 8) and 0xff, lo and 0xff)
                    })

                require(!blocked) {
                    "Private, loopback, and metadata hosts are blocked for cloud endpoints."
                }
                rawUrl.trim().trimEnd('/')
            }
        }

        /**
         * Performs DNS resolution on IO threads to prevent DNS-rebinding or wildcard-DNS
         * SSRF bypasses pointing to private, loopback, or cloud metadata IPs.
         */
        fun validateResolvedPublicUrl(rawUrl: String): Result<String> {
            return validateExternalHttpsUrl(rawUrl).mapCatching { cleanUrl ->
                val host = URI(cleanUrl).host?.removePrefix("[")?.removeSuffix("]")
                    ?: error("Endpoint host is missing.")
                val addresses = InetAddress.getAllByName(host)
                require(addresses.isNotEmpty()) { "Endpoint hostname could not be resolved." }
                require(addresses.none { isBlockedAddress(it) }) {
                    "Endpoint resolved to a blocked private, loopback, or metadata IP address."
                }
                cleanUrl
            }
        }

        fun validateLocalEndpointUrl(rawUrl: String): Result<String> {
            return runCatching {
                val uri = URI(rawUrl.trim())
                val scheme = uri.scheme?.lowercase() ?: error("Local endpoint scheme is missing.")
                require(scheme == "http" || scheme == "https") {
                    "Local endpoint must use http:// or https://."
                }
                require(uri.userInfo.isNullOrEmpty()) {
                    "Local endpoint must not embed credentials."
                }
                val host = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]")
                    ?: error("Local endpoint host is missing.")
                if (scheme == "http") {
                    val isLoopbackOrLan = host == "127.0.0.1" ||
                        host == "localhost" ||
                        host == "::1" ||
                        host.startsWith("10.") ||
                        host.startsWith("192.168.") ||
                        Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\.").containsMatchIn(host)
                    require(isLoopbackOrLan) {
                        "Cleartext HTTP local endpoints are restricted to 127.0.0.1 or private LAN addresses; use HTTPS for remote hosts."
                    }
                }
                rawUrl.trim().trimEnd('/')
            }
        }

        fun scrubSecrets(text: String): String {
            return text
                .replace(Regex("nvapi-[A-Za-z0-9_-]{8,}"), "[REDACTED_KEY]")
                .replace(Regex("sk-(?:ant-|proj-|or-v1-)?[A-Za-z0-9_-]{8,}"), "[REDACTED_KEY]")
                .replace(Regex("AIza[A-Za-z0-9_-]{12,}"), "[REDACTED_KEY]")
                .replace(Regex("Bearer\\s+[A-Za-z0-9._~+/=-]{8,}", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
        }
    }
}

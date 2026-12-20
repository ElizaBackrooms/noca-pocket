package com.nocapocket.android.router

import com.nocapocket.android.BuildConfig
import com.nocapocket.android.model.ModelProvider
import com.nocapocket.android.security.SecureKeyVault
import com.nocapocket.android.security.VaultSecretSlot
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class CloudCatalogItem(
    val id: String,
    val ownedBy: String,
    val contextHint: String
)

/**
 * Native Android OkHttp client reading credentials strictly from the hardware-backed
 * Android Keystore SecureKeyVault (with BuildConfig fallback).
 * Supports NVIDIA Developer Program (NIM 1M), Google Gemini REST API (via x-goog-api-key header),
 * OpenAI, OpenRouter, Anthropic, and Custom HTTPS OpenAI-compatible endpoints.
 */
class CloudProviderClient(private val vault: SecureKeyVault) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun isProviderConfigured(provider: ModelProvider): Boolean = when (provider) {
        ModelProvider.CLOUD_NVIDIA -> vault.isConfigured(VaultSecretSlot.NVIDIA)
        ModelProvider.CLOUD_OPENAI -> vault.isConfigured(VaultSecretSlot.OPENAI)
        ModelProvider.CLOUD_OPENROUTER -> vault.isConfigured(VaultSecretSlot.OPENROUTER)
        ModelProvider.CLOUD_ANTHROPIC -> vault.isConfigured(VaultSecretSlot.ANTHROPIC)
        ModelProvider.CLOUD_CUSTOM ->
            vault.isConfigured(VaultSecretSlot.CUSTOM_URL) && vault.isConfigured(VaultSecretSlot.CUSTOM_KEY)
        ModelProvider.CLOUD_GEMINI ->
            vault.isConfigured(VaultSecretSlot.GEMINI) || BuildConfig.NOCA_CLOUD_ENDPOINT.isNotBlank()
        ModelProvider.ON_DEVICE, ModelProvider.LOCAL_HTTP -> true
    }

    fun callCloudProvider(
        provider: ModelProvider,
        modelId: String,
        prompt: String,
        systemInstruction: String = DEFAULT_SYSTEM_INSTRUCTION
    ): String? {
        return when (provider) {
            ModelProvider.CLOUD_NVIDIA -> {
                val key = vault.getSecret(VaultSecretSlot.NVIDIA)
                if (key.isBlank()) return null
                callOpenAiCompatible(
                    endpointUrl = "https://integrate.api.nvidia.com/v1/chat/completions",
                    apiKey = key,
                    modelId = modelId.ifBlank { "nvidia/nemotron-3.5-lightning" },
                    prompt = prompt,
                    systemInstruction = systemInstruction
                )
            }

            ModelProvider.CLOUD_GEMINI -> {
                val key = vault.getSecret(VaultSecretSlot.GEMINI)
                if (key.isBlank()) return null
                callGeminiRest(
                    apiKey = key,
                    modelId = if (modelId.isBlank() || modelId == "gemini-helium") "gemini-2.5-flash" else modelId,
                    prompt = prompt,
                    systemInstruction = systemInstruction
                )
            }

            ModelProvider.CLOUD_OPENAI -> {
                val key = vault.getSecret(VaultSecretSlot.OPENAI)
                if (key.isBlank()) return null
                callOpenAiCompatible(
                    endpointUrl = "https://api.openai.com/v1/chat/completions",
                    apiKey = key,
                    modelId = modelId.ifBlank { "gpt-4.1" },
                    prompt = prompt,
                    systemInstruction = systemInstruction
                )
            }

            ModelProvider.CLOUD_OPENROUTER -> {
                val key = vault.getSecret(VaultSecretSlot.OPENROUTER)
                if (key.isBlank()) return null
                callOpenAiCompatible(
                    endpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                    apiKey = key,
                    modelId = modelId.ifBlank { "openrouter/auto" },
                    prompt = prompt,
                    systemInstruction = systemInstruction,
                    extraHeaders = mapOf("X-Title" to "NOCA Pocket Android")
                )
            }

            ModelProvider.CLOUD_CUSTOM -> {
                val rawBase = vault.getSecret(VaultSecretSlot.CUSTOM_URL)
                val key = vault.getSecret(VaultSecretSlot.CUSTOM_KEY)
                if (rawBase.isBlank() || key.isBlank()) return null
                val safeBase = SecureKeyVault.validateResolvedPublicUrl(rawBase).getOrNull() ?: return null
                val endpoint = if (safeBase.endsWith("/chat/completions")) safeBase else "$safeBase/chat/completions"
                callOpenAiCompatible(
                    endpointUrl = endpoint,
                    apiKey = key,
                    modelId = modelId.ifBlank { "default" },
                    prompt = prompt,
                    systemInstruction = systemInstruction
                )
            }

            ModelProvider.CLOUD_ANTHROPIC -> {
                val key = vault.getSecret(VaultSecretSlot.ANTHROPIC)
                if (key.isBlank()) return null
                callAnthropic(
                    apiKey = key,
                    modelId = modelId.ifBlank { "claude-sonnet-4-20250514" },
                    prompt = prompt,
                    systemInstruction = systemInstruction
                )
            }

            else -> null
        }
    }

    fun fetchNvidiaCatalog(): List<CloudCatalogItem> {
        return try {
            val reqBuilder = Request.Builder()
                .url("https://integrate.api.nvidia.com/v1/models")
                .header("Accept", "application/json")
            val key = vault.getSecret(VaultSecretSlot.NVIDIA)
            if (key.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $key")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr = json.optJSONArray("data") ?: return emptyList()
                val items = mutableListOf<CloudCatalogItem>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    if (id.isNotBlank()) {
                        val lower = id.lowercase()
                        val hint = when {
                            lower.contains("llama-4") || lower.contains("nemotron-3.5") -> "1M ctx"
                            lower.contains("nemotron") || lower.contains("deepseek") || lower.contains("qwen") -> "128K ctx"
                            else -> "NIM Cloud"
                        }
                        items.add(
                            CloudCatalogItem(
                                id = id,
                                ownedBy = obj.optString("owned_by", id.substringBefore("/")),
                                contextHint = hint
                            )
                        )
                    }
                }
                items
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun callGeminiRest(
        apiKey: String,
        modelId: String,
        prompt: String,
        systemInstruction: String
    ): String? {
        return try {
            val cleanModel = modelId.replace(Regex("[^A-Za-z0-9._-]"), "")
            val payload = JSONObject().apply {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", systemInstruction) })
                    })
                })
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", prompt) })
                        })
                    })
                })
            }

            // Pass API key strictly via x-goog-api-key header (never query string)
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                json.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun callOpenAiCompatible(
        endpointUrl: String,
        apiKey: String,
        modelId: String,
        prompt: String,
        systemInstruction: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): String? {
        return try {
            val payload = JSONObject().apply {
                put("model", modelId)
                put("temperature", 0.15)
                put("max_tokens", 1200)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemInstruction)
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    })
                })
            }

            val reqBuilder = Request.Builder()
                .url(endpointUrl)
                .header("Authorization", "Bearer $apiKey")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))

            extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                json.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun callAnthropic(
        apiKey: String,
        modelId: String,
        prompt: String,
        systemInstruction: String
    ): String? {
        return try {
            val payload = JSONObject().apply {
                put("model", modelId)
                put("max_tokens", 1200)
                put("system", systemInstruction)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    })
                })
            }

            val req = Request.Builder()
                .url("https://api.anthropic.com/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                json.optJSONArray("content")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val DEFAULT_SYSTEM_INSTRUCTION =
            "You are NOCA Pocket running natively on Android with OpenShell Sandbox governance. Reply concisely."
    }
}

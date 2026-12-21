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

data class CloudCallResult(
    val text: String? = null,
    val error: String? = null,
    val httpCode: Int? = null
) {
    val isSuccess: Boolean get() = !text.isNullOrBlank()
}

/**
 * Native Android OkHttp client reading credentials strictly from the hardware-backed
 * Android Keystore SecureKeyVault (with BuildConfig fallback).
 * Supports multimodal screen vision (JPEG base64) + structured diagnostics across
 * NVIDIA Developer Program (NIM 1M), Google Gemini REST API (via x-goog-api-key header),
 * OpenAI, OpenRouter, Anthropic, and Custom HTTPS OpenAI-compatible endpoints.
 */
class CloudProviderClient(private val vault: SecureKeyVault) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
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
        systemInstruction: String = DEFAULT_SYSTEM_INSTRUCTION,
        screenshotBase64: String? = null
    ): String? = callCloudProviderDetailed(
        provider = provider,
        modelId = modelId,
        prompt = prompt,
        systemInstruction = systemInstruction,
        screenshotBase64 = screenshotBase64
    ).text

    fun callCloudProviderDetailed(
        provider: ModelProvider,
        modelId: String,
        prompt: String,
        systemInstruction: String = DEFAULT_SYSTEM_INSTRUCTION,
        screenshotBase64: String? = null
    ): CloudCallResult {
        val allowVision = !screenshotBase64.isNullOrBlank() && supportsVision(provider, modelId)
        val imagePayload = if (allowVision) screenshotBase64 else null

        val primary = dispatchProviderCall(provider, modelId, prompt, systemInstruction, imagePayload)
        if (!primary.isSuccess && imagePayload != null && primary.httpCode in setOf(400, 415, 422)) {
            // Gracefully retry text-only if the remote model rejects image_url payloads
            return dispatchProviderCall(provider, modelId, prompt, systemInstruction, null)
        }
        return primary
    }

    fun testVaultSlot(slot: VaultSecretSlot): CloudCallResult {
        val (provider, modelId) = when (slot) {
            VaultSecretSlot.NVIDIA -> ModelProvider.CLOUD_NVIDIA to "nvidia/nemotron-3.5-lightning"
            VaultSecretSlot.GEMINI -> ModelProvider.CLOUD_GEMINI to "gemini-2.5-flash"
            VaultSecretSlot.OPENAI -> ModelProvider.CLOUD_OPENAI to "gpt-4.1"
            VaultSecretSlot.OPENROUTER -> ModelProvider.CLOUD_OPENROUTER to "openrouter/auto"
            VaultSecretSlot.ANTHROPIC -> ModelProvider.CLOUD_ANTHROPIC to "claude-sonnet-4-20250514"
            VaultSecretSlot.CUSTOM_URL, VaultSecretSlot.CUSTOM_KEY -> ModelProvider.CLOUD_CUSTOM to "default"
        }
        if (!isProviderConfigured(provider)) {
            return CloudCallResult(error = "${slot.displayName} is not saved in the Vault yet.")
        }
        return callCloudProviderDetailed(
            provider = provider,
            modelId = modelId,
            prompt = "Reply with OK.",
            systemInstruction = "Reply with only the word OK."
        )
    }

    private fun dispatchProviderCall(
        provider: ModelProvider,
        modelId: String,
        prompt: String,
        systemInstruction: String,
        screenshotBase64: String?
    ): CloudCallResult {
        return when (provider) {
            ModelProvider.CLOUD_NVIDIA -> {
                val key = vault.getSecret(VaultSecretSlot.NVIDIA)
                if (key.isBlank()) return CloudCallResult(error = "NVIDIA API key is missing.")
                callOpenAiCompatible(
                    endpointUrl = "https://integrate.api.nvidia.com/v1/chat/completions",
                    apiKey = key,
                    modelId = modelId.ifBlank { "nvidia/nemotron-3.5-lightning" },
                    prompt = prompt,
                    systemInstruction = systemInstruction,
                    screenshotBase64 = screenshotBase64
                )
            }

            ModelProvider.CLOUD_GEMINI -> {
                val key = vault.getSecret(VaultSecretSlot.GEMINI)
                if (key.isBlank()) return CloudCallResult(error = "Gemini API key is missing.")
                callGeminiRest(
                    apiKey = key,
                    modelId = if (modelId.isBlank() || modelId == "gemini-helium") "gemini-2.5-flash" else modelId,
                    prompt = prompt,
                    systemInstruction = systemInstruction,
                    screenshotBase64 = screenshotBase64
                )
            }

            ModelProvider.CLOUD_OPENAI -> {
                val key = vault.getSecret(VaultSecretSlot.OPENAI)
                if (key.isBlank()) return CloudCallResult(error = "OpenAI API key is missing.")
                callOpenAiCompatible(
                    endpointUrl = "https://api.openai.com/v1/chat/completions",
                    apiKey = key,
                    modelId = modelId.ifBlank { "gpt-4.1" },
                    prompt = prompt,
                    systemInstruction = systemInstruction,
                    screenshotBase64 = screenshotBase64
                )
            }

            ModelProvider.CLOUD_OPENROUTER -> {
                val key = vault.getSecret(VaultSecretSlot.OPENROUTER)
                if (key.isBlank()) return CloudCallResult(error = "OpenRouter API key is missing.")
                callOpenAiCompatible(
                    endpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                    apiKey = key,
                    modelId = modelId.ifBlank { "openrouter/auto" },
                    prompt = prompt,
                    systemInstruction = systemInstruction,
                    extraHeaders = mapOf("X-Title" to "NOCA Pocket Android"),
                    screenshotBase64 = screenshotBase64
                )
            }

            ModelProvider.CLOUD_CUSTOM -> {
                val rawBase = vault.getSecret(VaultSecretSlot.CUSTOM_URL)
                val key = vault.getSecret(VaultSecretSlot.CUSTOM_KEY)
                if (rawBase.isBlank() || key.isBlank()) {
                    return CloudCallResult(error = "Custom endpoint URL and API key are required.")
                }
                val safeBase = SecureKeyVault.validateResolvedPublicUrl(rawBase).getOrElse {
                    return CloudCallResult(error = it.message ?: "Custom endpoint URL failed validation.")
                }
                val endpoint = if (safeBase.endsWith("/chat/completions")) safeBase else "$safeBase/chat/completions"
                callOpenAiCompatible(
                    endpointUrl = endpoint,
                    apiKey = key,
                    modelId = modelId.ifBlank { "default" },
                    prompt = prompt,
                    systemInstruction = systemInstruction,
                    screenshotBase64 = screenshotBase64
                )
            }

            ModelProvider.CLOUD_ANTHROPIC -> {
                val key = vault.getSecret(VaultSecretSlot.ANTHROPIC)
                if (key.isBlank()) return CloudCallResult(error = "Anthropic API key is missing.")
                callAnthropic(
                    apiKey = key,
                    modelId = modelId.ifBlank { "claude-sonnet-4-20250514" },
                    prompt = prompt,
                    systemInstruction = systemInstruction,
                    screenshotBase64 = screenshotBase64
                )
            }

            else -> CloudCallResult(error = "Unsupported cloud provider.")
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
        systemInstruction: String,
        screenshotBase64: String? = null
    ): CloudCallResult {
        return try {
            val cleanModel = modelId.replace(Regex("[^A-Za-z0-9._-]"), "")
            val userParts = JSONArray().apply {
                put(JSONObject().apply { put("text", prompt) })
                if (!screenshotBase64.isNullOrBlank()) {
                    put(JSONObject().apply {
                        put("inlineData", JSONObject().apply {
                            put("mimeType", "image/jpeg")
                            put("data", screenshotBase64)
                        })
                    })
                }
            }
            val payload = JSONObject().apply {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", systemInstruction) })
                    })
                })
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", userParts)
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
                val rawBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return CloudCallResult(
                        error = formatHttpError("Gemini", resp.code, rawBody),
                        httpCode = resp.code
                    )
                }
                val json = JSONObject(rawBody)
                val text = json.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.takeIf { it.isNotBlank() }
                if (text != null) {
                    CloudCallResult(text = text, httpCode = resp.code)
                } else {
                    CloudCallResult(error = "Gemini returned an empty response.", httpCode = resp.code)
                }
            }
        } catch (e: Exception) {
            CloudCallResult(error = "Gemini connection failed: ${e.message ?: "network error"}")
        }
    }

    private fun callOpenAiCompatible(
        endpointUrl: String,
        apiKey: String,
        modelId: String,
        prompt: String,
        systemInstruction: String,
        extraHeaders: Map<String, String> = emptyMap(),
        screenshotBase64: String? = null
    ): CloudCallResult {
        return try {
            val userContent: Any = if (!screenshotBase64.isNullOrBlank()) {
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", prompt)
                    })
                    put(JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", JSONObject().apply {
                            put("url", "data:image/jpeg;base64,$screenshotBase64")
                        })
                    })
                }
            } else {
                prompt
            }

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
                        put("content", userContent)
                    })
                })
            }

            val reqBuilder = Request.Builder()
                .url(endpointUrl)
                .header("Authorization", "Bearer $apiKey")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))

            extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return CloudCallResult(
                        error = formatHttpError("Cloud API", resp.code, rawBody),
                        httpCode = resp.code
                    )
                }
                val json = JSONObject(rawBody)
                val text = json.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?.takeIf { it.isNotBlank() }
                if (text != null) {
                    CloudCallResult(text = text, httpCode = resp.code)
                } else {
                    CloudCallResult(error = "Model returned an empty response.", httpCode = resp.code)
                }
            }
        } catch (e: Exception) {
            CloudCallResult(error = "Cloud connection failed: ${e.message ?: "network error"}")
        }
    }

    private fun callAnthropic(
        apiKey: String,
        modelId: String,
        prompt: String,
        systemInstruction: String,
        screenshotBase64: String? = null
    ): CloudCallResult {
        return try {
            val userContent: Any = if (!screenshotBase64.isNullOrBlank()) {
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "image")
                        put("source", JSONObject().apply {
                            put("type", "base64")
                            put("media_type", "image/jpeg")
                            put("data", screenshotBase64)
                        })
                    })
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", prompt)
                    })
                }
            } else {
                prompt
            }

            val payload = JSONObject().apply {
                put("model", modelId)
                put("max_tokens", 1200)
                put("system", systemInstruction)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userContent)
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
                val rawBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return CloudCallResult(
                        error = formatHttpError("Anthropic", resp.code, rawBody),
                        httpCode = resp.code
                    )
                }
                val json = JSONObject(rawBody)
                val text = json.optJSONArray("content")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.takeIf { it.isNotBlank() }
                if (text != null) {
                    CloudCallResult(text = text, httpCode = resp.code)
                } else {
                    CloudCallResult(error = "Anthropic returned an empty response.", httpCode = resp.code)
                }
            }
        } catch (e: Exception) {
            CloudCallResult(error = "Anthropic connection failed: ${e.message ?: "network error"}")
        }
    }

    companion object {
        const val DEFAULT_SYSTEM_INSTRUCTION =
            "You are NOCA Pocket running natively on Android with OpenShell Sandbox governance. Reply concisely."

        fun supportsVision(provider: ModelProvider, modelId: String): Boolean {
            val lower = modelId.lowercase()
            return when (provider) {
                ModelProvider.CLOUD_GEMINI -> true
                ModelProvider.CLOUD_OPENAI -> true
                ModelProvider.CLOUD_ANTHROPIC -> true
                ModelProvider.CLOUD_OPENROUTER -> true
                ModelProvider.CLOUD_NVIDIA -> lower.contains("llama-4") || lower.contains("vision") || lower.contains("vl")
                else -> false
            }
        }

        fun formatHttpError(providerLabel: String, code: Int, rawBody: String): String {
            val detail = runCatching {
                val obj = JSONObject(rawBody)
                obj.optJSONObject("error")?.optString("message")
                    ?: obj.optString("detail")
                    ?: obj.optString("message")
            }.getOrNull()?.take(140).orEmpty()

            return when (code) {
                401, 403 -> "$providerLabel rejected the API key (HTTP $code). Double-check it in the Router Vault."
                404 -> "$providerLabel model not found (HTTP 404). Try switching models in the Router tab."
                429 -> "$providerLabel rate limit reached (HTTP 429). Wait a moment and try again."
                else -> if (detail.isNotBlank()) "$providerLabel error ($code): $detail" else "$providerLabel error (HTTP $code)."
            }
        }
    }
}

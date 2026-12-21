package com.nocapocket.android

import com.nocapocket.android.agent.NocaAccessibilityService
import com.nocapocket.android.model.ModelProvider
import com.nocapocket.android.model.NetworkPolicyMode
import com.nocapocket.android.model.OpenShellPolicy
import com.nocapocket.android.model.isCloud
import com.nocapocket.android.router.CloudProviderClient
import com.nocapocket.android.router.NocaModelRouter
import com.nocapocket.android.security.SecureKeyVault
import com.nocapocket.android.security.VaultSecretSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NocaCoreTest {

    @Test
    fun openShellDefaultPolicyAllowsCloudKeysImmediately() {
        val policy = OpenShellPolicy()
        assertEquals(NetworkPolicyMode.CLOUD_ALLOWLIST, policy.networkMode)
        assertTrue(policy.allowUiAutomation)
        assertTrue(policy.allowAppIntents)
        assertTrue(policy.requireApprovalForDestructive)
    }

    @Test
    fun modelProviderCloudClassificationIsAccurate() {
        assertFalse(ModelProvider.ON_DEVICE.isCloud())
        assertFalse(ModelProvider.LOCAL_HTTP.isCloud())
        assertTrue(ModelProvider.CLOUD_NVIDIA.isCloud())
        assertTrue(ModelProvider.CLOUD_GEMINI.isCloud())
        assertTrue(ModelProvider.CLOUD_OPENAI.isCloud())
        assertTrue(ModelProvider.CLOUD_OPENROUTER.isCloud())
        assertTrue(ModelProvider.CLOUD_ANTHROPIC.isCloud())
        assertTrue(ModelProvider.CLOUD_CUSTOM.isCloud())
    }

    @Test
    fun preferredModelIdForVaultSlotRoutesToCloudModels() {
        assertEquals("nvidia-llama4-scout-1m", NocaModelRouter.preferredModelIdForSlot(VaultSecretSlot.NVIDIA))
        assertEquals("cloud-gemini-helium", NocaModelRouter.preferredModelIdForSlot(VaultSecretSlot.GEMINI))
        assertEquals("cloud-openai-gpt41", NocaModelRouter.preferredModelIdForSlot(VaultSecretSlot.OPENAI))
        assertEquals("cloud-openrouter-auto", NocaModelRouter.preferredModelIdForSlot(VaultSecretSlot.OPENROUTER))
        assertEquals("cloud-anthropic-sonnet", NocaModelRouter.preferredModelIdForSlot(VaultSecretSlot.ANTHROPIC))
        assertNull(NocaModelRouter.preferredModelIdForSlot(VaultSecretSlot.CUSTOM_URL))
    }

    @Test
    fun visionCapabilityDetectionMatchesProviders() {
        assertTrue(CloudProviderClient.supportsVision(ModelProvider.CLOUD_GEMINI, "gemini-2.5-flash"))
        assertTrue(CloudProviderClient.supportsVision(ModelProvider.CLOUD_NVIDIA, "meta/llama-4-scout-17b-16e-instruct"))
        assertFalse(CloudProviderClient.supportsVision(ModelProvider.CLOUD_NVIDIA, "deepseek-ai/deepseek-r1"))
        assertTrue(CloudProviderClient.supportsVision(ModelProvider.CLOUD_OPENAI, "gpt-4.1"))
        assertTrue(CloudProviderClient.supportsVision(ModelProvider.CLOUD_ANTHROPIC, "claude-sonnet-4-20250514"))
    }

    @Test
    fun secureKeyVaultBlocksPrivateAndMetadataSsrfUrls() {
        assertTrue(SecureKeyVault.validateExternalHttpsUrl("https://api.openai.com/v1").isSuccess)
        assertTrue(SecureKeyVault.validateExternalHttpsUrl("http://api.openai.com/v1").isFailure)
        assertTrue(SecureKeyVault.validateExternalHttpsUrl("https://169.254.169.254/latest").isFailure)
        assertTrue(SecureKeyVault.validateExternalHttpsUrl("https://127.0.0.1/v1").isFailure)
        assertTrue(SecureKeyVault.validateExternalHttpsUrl("https://192.168.1.50/v1").isFailure)
        assertTrue(SecureKeyVault.validateExternalHttpsUrl("https://[::ffff:127.0.0.1]/v1").isFailure)
    }

    @Test
    fun secureKeyVaultLocalEndpointValidationRestrictsCleartextToLan() {
        assertTrue(SecureKeyVault.validateLocalEndpointUrl("http://127.0.0.1:11434/v1").isSuccess)
        assertTrue(SecureKeyVault.validateLocalEndpointUrl("http://192.168.1.12:8080/v1").isSuccess)
        assertTrue(SecureKeyVault.validateLocalEndpointUrl("https://my-nim.example.com/v1").isSuccess)
        assertTrue(SecureKeyVault.validateLocalEndpointUrl("http://public.example.com/v1").isFailure)
    }

    @Test
    fun scrubSecretsRedactsApiKeysAndBearerTokens() {
        val raw = "Failed with nvapi-1234567890abcdef and AIzaSyA1234567890123 and Bearer secret_token_value"
        val scrubbed = SecureKeyVault.scrubSecrets(raw)
        assertFalse(scrubbed.contains("nvapi-1234567890abcdef"))
        assertFalse(scrubbed.contains("AIzaSyA1234567890123"))
        assertFalse(scrubbed.contains("secret_token_value"))
        assertTrue(scrubbed.contains("[REDACTED_KEY]"))
        assertTrue(scrubbed.contains("Bearer [REDACTED]"))
    }

    @Test
    fun clampGesturePointPreventsNegativeAndOutOfBoundsGestureCrashes() {
        val (nx, ny) = NocaAccessibilityService.clampGesturePoint(-250f, -40f, 1080, 2400)
        assertEquals(2f, nx, 0.01f)
        assertEquals(2f, ny, 0.01f)

        val (ox, oy) = NocaAccessibilityService.clampGesturePoint(1500f, 3000f, 1080, 2400)
        assertEquals(1078f, ox, 0.01f)
        assertEquals(2398f, oy, 0.01f)

        val (okX, okY) = NocaAccessibilityService.clampGesturePoint(540f, 1200f, 1080, 2400)
        assertEquals(540f, okX, 0.01f)
        assertEquals(1200f, okY, 0.01f)
    }

    @Test
    fun matchesEnabledServiceEntryRecognizesFullShortAndRelativeComponentNames() {
        val pkg = "com.nocapocket.android"
        val cls = "com.nocapocket.android.agent.NocaAccessibilityService"

        assertTrue(NocaAccessibilityService.matchesEnabledServiceEntry("$pkg/$cls", pkg, cls))
        assertTrue(NocaAccessibilityService.matchesEnabledServiceEntry("$pkg/.agent.NocaAccessibilityService", pkg, cls))
        assertTrue(NocaAccessibilityService.matchesEnabledServiceEntry("  $pkg/.agent.NocaAccessibilityService  ", pkg, cls))
        assertFalse(NocaAccessibilityService.matchesEnabledServiceEntry("com.other.app/$cls", pkg, cls))
        assertFalse(NocaAccessibilityService.matchesEnabledServiceEntry("$pkg/.agent.OtherService", pkg, cls))
        assertFalse(NocaAccessibilityService.matchesEnabledServiceEntry("", pkg, cls))
    }
}

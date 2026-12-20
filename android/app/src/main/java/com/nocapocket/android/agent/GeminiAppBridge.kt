package com.nocapocket.android.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

/**
 * Native Android bridge connecting NOCA Pocket directly to the Google Gemini app
 * installed on the phone (`com.google.android.apps.bard`) with graceful fallbacks
 * to the Google app assistant (`com.google.android.googlequicksearchbox`) or
 * Android's system Assist intent.
 */
object GeminiAppBridge {

    const val GEMINI_PACKAGE = "com.google.android.apps.bard"
    const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"

    fun isGeminiAppInstalled(context: Context): Boolean {
        val pm = context.packageManager
        return isPackageInstalled(pm, GEMINI_PACKAGE) || isPackageInstalled(pm, GOOGLE_APP_PACKAGE)
    }

    fun isDedicatedGeminiInstalled(context: Context): Boolean {
        return isPackageInstalled(context.packageManager, GEMINI_PACKAGE)
    }

    private fun isPackageInstalled(pm: PackageManager, pkg: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun launchGeminiApp(context: Context): Result<String> {
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(GEMINI_PACKAGE)
            ?: Intent(Intent.ACTION_ASSIST).setPackage(GOOGLE_APP_PACKAGE)

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            if (isDedicatedGeminiInstalled(context)) {
                "Launched Google Gemini app ($GEMINI_PACKAGE)."
            } else {
                "Launched Android Gemini / Google Assistant."
            }
        }
    }

    fun launchGeminiVoiceAssistant(context: Context): Result<String> {
        val intent = Intent(Intent.ACTION_VOICE_COMMAND).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            "Triggered Android voice assistant (Gemini Live / Assist)."
        }
    }

    fun handoffPromptToGemini(context: Context, prompt: String): Result<String> {
        val cleaned = prompt.trim()
        if (cleaned.isEmpty()) {
            return launchGeminiApp(context)
        }

        val shareToGemini = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, cleaned)
            setPackage(GEMINI_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return runCatching {
            if (shareToGemini.resolveActivity(context.packageManager) != null) {
                context.startActivity(shareToGemini)
                "Handed off prompt directly to Google Gemini app ($GEMINI_PACKAGE)."
            } else {
                val chooser = Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, cleaned)
                    },
                    "Send to Gemini"
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(chooser)
                "Opened Android share sheet to hand off prompt to Gemini."
            }
        }
    }

    fun handoffImageToGemini(context: Context, imageUri: Uri, prompt: String? = null): Result<String> {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            if (!prompt.isNullOrBlank()) {
                putExtra(Intent.EXTRA_TEXT, prompt)
            }
            setPackage(GEMINI_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return runCatching {
            if (shareIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(shareIntent)
                "Sent screenshot + prompt to Google Gemini app ($GEMINI_PACKAGE)."
            } else {
                val fallback = Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "image/*"
                        putExtra(Intent.EXTRA_STREAM, imageUri)
                        if (!prompt.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, prompt)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "Share screenshot to Gemini"
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
                "Opened share sheet to send screenshot to Gemini."
            }
        }
    }
}

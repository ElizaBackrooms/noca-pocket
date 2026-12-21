package com.nocapocket.android.agent

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.view.KeyEvent
import com.nocapocket.android.security.SecureKeyVault

/**
 * Full-device Android hardware and system intent controls so NOCA Pocket operates
 * like a true phone-native assistant (flashlight, volume, media playback, URLs,
 * alarms, timers, SMS drafts, and dialer) — not a desktop shell wrapper.
 */
object NocaDeviceActions {

    fun executeDeviceControl(context: Context, rawAction: String): String {
        val action = rawAction.lowercase().trim().replace('-', '_').replace(' ', '_')
        return when (action) {
            "flashlight_on", "torch_on", "light_on" -> setFlashlight(context, true)
            "flashlight_off", "torch_off", "light_off" -> setFlashlight(context, false)
            "volume_up", "louder" -> adjustVolume(context, AudioManager.ADJUST_RAISE, "Turned volume up.")
            "volume_down", "quieter", "lower_volume" -> adjustVolume(context, AudioManager.ADJUST_LOWER, "Turned volume down.")
            "volume_mute", "mute" -> adjustVolume(context, AudioManager.ADJUST_MUTE, "Muted volume.")
            "volume_unmute", "unmute" -> adjustVolume(context, AudioManager.ADJUST_UNMUTE, "Unmuted volume.")
            "volume_max", "max_volume" -> setMaxVolume(context)
            "media_play_pause", "play_pause", "pause", "resume", "play" ->
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "Toggled playback.")
            "media_next", "next_song", "skip", "next_track" ->
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT, "Skipped to next track.")
            "media_prev", "media_previous", "previous_song", "previous_track" ->
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Went back to previous track.")
            "lock_screen", "lock" -> {
                val ok = NocaAccessibilityService.instance?.navigateGlobal("lock_screen") == true
                if (ok) "Locked screen." else "Enable Accessibility to lock screen."
            }
            "power_dialog", "power_menu" -> {
                val ok = NocaAccessibilityService.instance?.navigateGlobal("power_dialog") == true
                if (ok) "Opened power menu." else "Enable Accessibility to open power menu."
            }
            "split_screen" -> {
                val ok = NocaAccessibilityService.instance?.navigateGlobal("split_screen") == true
                if (ok) "Toggled split screen." else "Enable Accessibility for split screen."
            }
            else -> "Unsupported device control: $rawAction"
        }
    }

    private fun setFlashlight(context: Context, enabled: Boolean): String {
        return runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return "Camera flashlight is unavailable."
            val torchCameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "No flashlight found on this phone."
            cm.setTorchMode(torchCameraId, enabled)
            if (enabled) "Flashlight turned on." else "Flashlight turned off."
        }.getOrElse { "Couldn't toggle flashlight: ${it.message}" }
    }

    private fun adjustVolume(context: Context, direction: Int, okMessage: String): String {
        return runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return "Audio service unavailable."
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            okMessage
        }.getOrElse { "Couldn't adjust volume: ${it.message}" }
    }

    private fun setMaxVolume(context: Context): String {
        return runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return "Audio service unavailable."
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
            "Set volume to max."
        }.getOrElse { "Couldn't set volume: ${it.message}" }
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int, okMessage: String): String {
        return runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return "Audio service unavailable."
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            okMessage
        }.getOrElse { "Couldn't control media: ${it.message}" }
    }

    fun openSafeUrl(context: Context, rawUrl: String): String {
        val cleaned = rawUrl.trim().let {
            if (it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)) it
            else "https://$it"
        }
        val validated = SecureKeyVault.validateExternalHttpsUrl(cleaned).getOrNull()
            ?: return "Blocked unsafe URL."
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(validated))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Opened $validated."
        }.getOrElse { "Couldn't open link: ${it.message}" }
    }

    fun setAlarm(context: Context, timeSpec: String, label: String): String {
        val match = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?", RegexOption.IGNORE_CASE).find(timeSpec)
            ?: return "Please give a valid alarm time like 7:30 am."
        var hour = match.groupValues[1].toIntOrNull() ?: return "Invalid alarm hour."
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        val meridiem = match.groupValues[3].lowercase()
        if (meridiem == "pm" && hour in 1..11) hour += 12
        if (meridiem == "am" && hour == 12) hour = 0
        hour = hour.coerceIn(0, 23)
        val safeMin = minute.coerceIn(0, 59)

        return runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, safeMin)
                putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "NOCA Alarm" })
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            String.format("Set alarm for %02d:%02d.", hour, safeMin)
        }.getOrElse { "Couldn't set alarm: ${it.message}" }
    }

    fun setTimer(context: Context, secondsRaw: String, label: String): String {
        val seconds = secondsRaw.trim().toIntOrNull()?.coerceIn(5, 86400)
            ?: return "Please specify timer length in seconds."
        return runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "NOCA Timer" })
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (seconds >= 60 && seconds % 60 == 0) {
                "Started ${seconds / 60}-minute timer."
            } else {
                "Started ${seconds}-second timer."
            }
        }.getOrElse { "Couldn't set timer: ${it.message}" }
    }

    fun composeSms(context: Context, phone: String, message: String): String {
        val cleanPhone = phone.replace(Regex("[^0-9+*#]"), "")
        return runCatching {
            val uri = Uri.parse("smsto:${Uri.encode(cleanPhone)}")
            val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
                if (message.isNotBlank()) putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened Messages draft."
        }.getOrElse { "Couldn't open Messages: ${it.message}" }
    }

    fun openDialer(context: Context, phone: String): String {
        val cleanPhone = phone.replace(Regex("[^0-9+*#]"), "")
        return runCatching {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(cleanPhone)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            if (cleanPhone.isNotBlank()) "Opened dialer for $cleanPhone." else "Opened phone dialer."
        }.getOrElse { "Couldn't open dialer: ${it.message}" }
    }
}

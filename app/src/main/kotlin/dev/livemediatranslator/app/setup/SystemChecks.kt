package dev.livemediatranslator.app.setup

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import dev.livemediatranslator.app.capture.CaptionReaderService

/**
 * What the onboarding checklist asks the system, and the screens it opens.
 * The Live Caption settings key and intent action live only here.
 */
object SystemChecks {

    /** Android System Intelligence stores the Live Caption switch here (1 = on). */
    private const val LIVE_CAPTION_KEY = "odi_captions_enabled"
    private const val LIVE_CAPTION_SETTINGS = "com.android.settings.action.live_caption"
    private const val ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    private val STORES = setOf("com.android.vending", "com.sec.android.app.samsungapps", "com.amazon.venezia")
    /** One UI's "Installed apps" row on the Accessibility page. */
    private const val SAMSUNG_INSTALLED_APPS_KEY = "accessibility_installed_services"

    /** One UI lists third-party accessibility apps under Accessibility → Installed apps. */
    val isSamsung: Boolean get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    /** The Live Caption switch, or null when this app may not read it. */
    fun liveCaptionOn(context: Context): Boolean? = try {
        Settings.Secure.getInt(context.contentResolver, LIVE_CAPTION_KEY, 0) == 1
    } catch (e: SecurityException) {
        null
    }

    /** Calls [onChange] when the Live Caption switch changes; returns the unregister call. */
    fun watchLiveCaption(context: Context, onChange: () -> Unit): () -> Unit {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        return try {
            context.contentResolver.registerContentObserver(Settings.Secure.getUriFor(LIVE_CAPTION_KEY), false, observer)
            ({ context.contentResolver.unregisterContentObserver(observer) })
        } catch (e: SecurityException) {
            {}
        }
    }

    fun serviceEnabled(context: Context): Boolean {
        val me = ComponentName(context, CaptionReaderService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    /**
     * Android 13+ blocks accessibility for apps not installed from a store
     * until the user allows restricted settings in App info.
     */
    fun mayNeedRestrictedSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val installer = try {
            context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
        } catch (e: Exception) {
            null
        }
        return installer !in STORES
    }

    /** The one-time adb grant that lets the switch turn the reader back on. */
    const val GRANT_COMMAND = "adb shell pm grant dev.livemediatranslator android.permission.WRITE_SECURE_SETTINGS"

    fun canSwitchReaderOn(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /**
     * Turns the caption reader off, e.g. for banking apps that
     * refuse to run while an accessibility service is on. Needs no
     * permission: the running service disables itself.
     */
    fun turnReaderOff(context: Context): Boolean {
        // One UI turns Live Caption off too; remember it, to switch it back on later.
        prefs(context).edit().putBoolean(KEY_LIVE_CAPTION_WAS_ON, liveCaptionOn(context) != false).apply()
        if (canSwitchReaderOn(context)) {
            val me = ComponentName(context, CaptionReaderService::class.java).flattenToString()
            val list = enabledServices(context).filterNot { it.equals(me, ignoreCase = true) }
            Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
            return true
        }
        val service = CaptionReaderService.instance ?: return false
        service.disableSelf()
        return true
    }

    /**
     * Turns the caption reader on; only with the adb grant, otherwise
     * returns false and the caller opens Accessibility settings. One UI
     * turns Live Caption off when an accessibility service changes, so if
     * Live Caption was on before the reader went off (or is on now), it is
     * switched back on.
     */
    fun turnReaderOn(context: Context): Boolean {
        if (!canSwitchReaderOn(context)) return false
        val liveCaptionWasOn = liveCaptionOn(context) == true || prefs(context).getBoolean(KEY_LIVE_CAPTION_WAS_ON, false)
        val me = ComponentName(context, CaptionReaderService::class.java).flattenToString()
        val list = enabledServices(context).filterNot { it.equals(me, ignoreCase = true) } + me
        val cr = context.contentResolver
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        if (liveCaptionWasOn) {
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    Settings.Secure.putInt(cr, LIVE_CAPTION_KEY, 1)
                } catch (_: SecurityException) {
                }
            }, LIVE_CAPTION_RESTORE_MS)
        }
        return true
    }

    private fun enabledServices(context: Context): List<String> =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.filter { it.isNotBlank() }.orEmpty()

    private const val LIVE_CAPTION_RESTORE_MS = 1500L
    private const val KEY_LIVE_CAPTION_WAS_ON = "live_caption_was_on"

    private fun prefs(context: Context) = context.getSharedPreferences("reader_switch", Context.MODE_PRIVATE)

    fun openLiveCaptionSettings(activity: Activity) {
        start(activity, Intent(LIVE_CAPTION_SETTINGS), Intent(Settings.ACTION_CAPTIONING_SETTINGS), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    /**
     * Our service's own page where the system allows it, else the
     * Accessibility page with the right row highlighted (our service, or on
     * One UI "Installed apps"). The details page needs the calling package,
     * set only by startActivityForResult; One UI 9 also requires the
     * system-only OPEN_ACCESSIBILITY_DETAILS_SETTINGS permission, so there it
     * always falls back.
     */
    fun openServiceSettings(activity: Activity) {
        val me = ComponentName(activity, CaptionReaderService::class.java)
        val details = Intent(ACCESSIBILITY_DETAILS).putExtra(Intent.EXTRA_COMPONENT_NAME, me.flattenToString())
        val list = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            val key = if (isSamsung) SAMSUNG_INSTALLED_APPS_KEY else me.flattenToString()
            putExtra(":settings:fragment_args_key", key)
            putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) })
        }
        start(activity, details, list, forResult = true)
    }

    fun openAppInfo(activity: Activity) {
        start(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
    }

    /** Starts the first intent that resolves. */
    private fun start(activity: Activity, vararg intents: Intent, forResult: Boolean = false) {
        for (i in intents) {
            try {
                @Suppress("DEPRECATION") // no result is used; only the calling package matters
                if (forResult) activity.startActivityForResult(i, 0) else activity.startActivity(i)
                return
            } catch (e: ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
        }
    }
}

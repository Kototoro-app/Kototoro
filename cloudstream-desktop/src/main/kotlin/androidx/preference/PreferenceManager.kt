package androidx.preference

import android.content.Context
import android.content.SharedPreferences
import org.skepsun.kototoro.cloudstream.desktop.CloudstreamPluginSettings

/**
 * AndroidX's default preferences, which the Windows compatibility runtime lacks; plugins read their settings through it
 * when they load (Stremio, ViStream). The store is the one Cloudstream's `DataStore` uses on Windows, as on Android
 * both are the app's default preferences.
 */
object PreferenceManager {
	private const val DEFAULT_PREFERENCES = "cloudstream_default_preferences"

	private val walker = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE)

	@JvmStatic
	fun getDefaultSharedPreferences(context: Context): SharedPreferences =
		CloudstreamPluginSettings.record(
			context.getSharedPreferences(DEFAULT_PREFERENCES, Context.MODE_PRIVATE), DEFAULT_PREFERENCES, walker.callerClass,
		)

	@JvmStatic
	fun getDefaultSharedPreferencesName(@Suppress("UNUSED_PARAMETER") context: Context): String = DEFAULT_PREFERENCES
}

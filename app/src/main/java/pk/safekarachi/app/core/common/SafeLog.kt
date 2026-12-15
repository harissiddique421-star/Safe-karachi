package pk.safekarachi.app.core.common

import android.util.Log
import com.google.firebase.crashlytics.FirebaseCrashlytics
import pk.safekarachi.app.BuildConfig

/**
 * The only logger the app uses. It never logs tokens, coordinates, phone
 * numbers or email addresses: messages are scrubbed before they reach Logcat
 * or Crashlytics.
 */
object SafeLog {
    private val coordinate = Regex("""-?\d{1,3}\.\d{3,}""")
    private val email = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""")
    private val phone = Regex("""\+?\d[\d\s-]{8,}\d""")
    private val longToken = Regex("""[A-Za-z0-9_\-:]{40,}""")

    fun scrub(message: String): String = message
        .replace(longToken, "[token]")
        .replace(email, "[email]")
        .replace(coordinate, "[coord]")
        .replace(phone, "[phone]")

    fun d(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.d(tag, scrub(message))
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        val clean = scrub(message)
        Log.w(tag, clean)
        record(clean, error)
    }

    fun e(tag: String, message: String, error: Throwable? = null) {
        val clean = scrub(message)
        Log.e(tag, clean)
        record(clean, error)
    }

    private fun record(message: String, error: Throwable?) {
        if (!BuildConfig.FIREBASE_CONFIGURED) return
        runCatching {
            val crashlytics = FirebaseCrashlytics.getInstance()
            crashlytics.log(message)
            // Record only the exception type and scrubbed message, never raw data.
            if (error != null) crashlytics.recordException(RuntimeException("${error.javaClass.simpleName}: ${scrub(error.message ?: "")}"))
        }
    }
}

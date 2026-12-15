package pk.safekarachi.app.data.firebase

import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.HttpsCallableReference
import pk.safekarachi.app.BuildConfig
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Chooses where backend calls go. With SERVER_URL set (the free Vercel
 * server) calls go to "$SERVER_URL/api/<name>" using the same callable
 * protocol, so sign-in and App Check tokens are attached by the Firebase SDK.
 * Without it, calls go to Firebase Cloud Functions (needs the Blaze plan), and
 * debug builds with emulators always use the local Functions emulator.
 */
@Singleton
class Backend @Inject constructor(private val functions: FirebaseFunctions) {
    fun callable(name: String, timeoutSeconds: Long = 30): HttpsCallableReference {
        val base = BuildConfig.SERVER_URL.trimEnd('/')
        val useServer = base.startsWith("https://") && !(BuildConfig.DEBUG && BuildConfig.USE_EMULATORS)
        val ref = if (useServer) functions.getHttpsCallableFromUrl(URL("$base/api/$name")) else functions.getHttpsCallable(name)
        ref.setTimeout(timeoutSeconds, TimeUnit.SECONDS)
        return ref
    }
}

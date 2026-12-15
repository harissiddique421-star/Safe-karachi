package pk.safekarachi.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.crashlytics.FirebaseCrashlytics
import dagger.hilt.android.HiltAndroidApp
import pk.safekarachi.app.core.notifications.Channels
import javax.inject.Inject

@HiltAndroidApp
class SafeKarachiApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        Channels.create(this)
        if (!BuildConfig.FIREBASE_CONFIGURED) return
        FirebaseApp.initializeApp(this)
        // App Check: Play Integrity in release; debug provider for development
        // builds. Each comes from its build type's source set (src/debug, src/release)
        // because the debug provider library is only on the debug classpath.
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(appCheckProviderFactory())
        // No crash reports from debug builds; never attach user identifiers.
        FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = !BuildConfig.DEBUG
    }
}

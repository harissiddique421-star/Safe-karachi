package pk.safekarachi.app.di

import android.content.Context
import androidx.room.Room
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import pk.safekarachi.app.BuildConfig
import pk.safekarachi.app.core.database.PendingSosDao
import pk.safekarachi.app.core.database.RoomPendingSosStore
import pk.safekarachi.app.core.database.SafeKarachiDatabase
import pk.safekarachi.app.core.location.FusedLocationProvider
import pk.safekarachi.app.core.network.ConnectivityNetworkMonitor
import pk.safekarachi.app.data.firebase.FirebaseAuthRepository
import pk.safekarachi.app.data.firebase.FirebaseBloodRepository
import pk.safekarachi.app.data.firebase.FirebaseSosRepository
import pk.safekarachi.app.data.firebase.FirestoreDirectoryRepository
import pk.safekarachi.app.data.firebase.FirestoreFamilyRepository
import pk.safekarachi.app.data.firebase.FirestoreJourneyRepository
import pk.safekarachi.app.data.firebase.FirestoreProfileRepository
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.BloodRepository
import pk.safekarachi.domain.repository.DirectoryRepository
import pk.safekarachi.domain.repository.FamilyRepository
import pk.safekarachi.domain.repository.JourneyRepository
import pk.safekarachi.domain.repository.LocationProvider
import pk.safekarachi.domain.repository.NetworkMonitor
import pk.safekarachi.domain.repository.PendingSosStore
import pk.safekarachi.domain.repository.ProfileRepository
import pk.safekarachi.domain.repository.SosRepository
import pk.safekarachi.domain.util.AppClock
import pk.safekarachi.domain.util.IdGenerator
import java.time.Instant
import javax.inject.Singleton

/** Cloud Functions region; must match functions/src/index.ts. */
const val FUNCTIONS_REGION = "asia-south1"
private const val EMULATOR_HOST = "10.0.2.2"

@Module
@InstallIn(SingletonComponent::class)
object FirebaseModule {
    @Provides @Singleton
    fun auth(): FirebaseAuth = FirebaseAuth.getInstance().apply {
        if (BuildConfig.DEBUG && BuildConfig.USE_EMULATORS) useEmulator(EMULATOR_HOST, 9099)
    }

    @Provides @Singleton
    fun firestore(): FirebaseFirestore = FirebaseFirestore.getInstance().apply {
        if (BuildConfig.DEBUG && BuildConfig.USE_EMULATORS) useEmulator(EMULATOR_HOST, 8080)
    }

    @Provides @Singleton
    fun functions(): FirebaseFunctions = FirebaseFunctions.getInstance(FUNCTIONS_REGION).apply {
        if (BuildConfig.DEBUG && BuildConfig.USE_EMULATORS) useEmulator(EMULATOR_HOST, 5001)
    }
}

@Module
@InstallIn(SingletonComponent::class)
object LocalModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): SafeKarachiDatabase =
        Room.databaseBuilder(context, SafeKarachiDatabase::class.java, "safe_karachi.db").build()

    @Provides
    fun pendingSosDao(db: SafeKarachiDatabase): PendingSosDao = db.pendingSosDao()

    @Provides
    fun clock(): AppClock = AppClock { Instant.now() }

    @Provides
    fun ids(): IdGenerator = IdGenerator.Random
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun authRepository(impl: FirebaseAuthRepository): AuthRepository
    @Binds abstract fun profileRepository(impl: FirestoreProfileRepository): ProfileRepository
    @Binds abstract fun sosRepository(impl: FirebaseSosRepository): SosRepository
    @Binds abstract fun familyRepository(impl: FirestoreFamilyRepository): FamilyRepository
    @Binds abstract fun journeyRepository(impl: FirestoreJourneyRepository): JourneyRepository
    @Binds abstract fun directoryRepository(impl: FirestoreDirectoryRepository): DirectoryRepository
    @Binds abstract fun bloodRepository(impl: FirebaseBloodRepository): BloodRepository
    @Binds abstract fun pendingSosStore(impl: RoomPendingSosStore): PendingSosStore
    @Binds abstract fun locationProvider(impl: FusedLocationProvider): LocationProvider
    @Binds abstract fun networkMonitor(impl: ConnectivityNetworkMonitor): NetworkMonitor
}

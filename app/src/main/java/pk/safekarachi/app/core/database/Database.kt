package pk.safekarachi.app.core.database

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import pk.safekarachi.domain.model.PendingSosOperation
import pk.safekarachi.domain.model.SosIncidentType
import pk.safekarachi.domain.repository.PendingSosStore
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local record of the current SOS attempt. Survives process death and reboot,
 * so the app can show "your last alert was not sent" or resume an active one.
 * Holds no location or personal data. The database is excluded from backups.
 */
@Entity(tableName = "pending_sos")
data class PendingSosEntity(
    @PrimaryKey val clientRequestId: String,
    val type: String,
    val createdAtMillis: Long,
    val attempts: Int,
    val lastError: String?,
    val incidentId: String?,
)

@Dao
interface PendingSosDao {
    @Query("SELECT * FROM pending_sos ORDER BY createdAtMillis DESC LIMIT 1")
    suspend fun latest(): PendingSosEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PendingSosEntity)

    @Query("DELETE FROM pending_sos WHERE clientRequestId = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM pending_sos")
    suspend fun clearAll()
}

@Database(entities = [PendingSosEntity::class], version = 1, exportSchema = true)
abstract class SafeKarachiDatabase : RoomDatabase() {
    abstract fun pendingSosDao(): PendingSosDao
}

@Singleton
class RoomPendingSosStore @Inject constructor(private val dao: PendingSosDao) : PendingSosStore {
    override suspend fun current(): PendingSosOperation? = dao.latest()?.let {
        PendingSosOperation(
            clientRequestId = it.clientRequestId,
            type = SosIncidentType.fromWire(it.type),
            createdAt = Instant.ofEpochMilli(it.createdAtMillis),
            attempts = it.attempts,
            lastError = it.lastError,
            incidentId = it.incidentId,
        )
    }

    override suspend fun save(operation: PendingSosOperation) = dao.upsert(
        PendingSosEntity(
            clientRequestId = operation.clientRequestId,
            type = operation.type.wireValue,
            createdAtMillis = operation.createdAt.toEpochMilli(),
            attempts = operation.attempts,
            lastError = operation.lastError,
            incidentId = operation.incidentId,
        ),
    )

    override suspend fun clear(clientRequestId: String) = dao.delete(clientRequestId)
}

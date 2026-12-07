package app.rivo.vpn.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ConfigDao {
    @Query("SELECT * FROM configurations ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<VpnConfigEntity>>

    @Query("SELECT * FROM configurations ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<VpnConfigEntity>

    @Query("SELECT * FROM configurations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): VpnConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: VpnConfigEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<VpnConfigEntity>)

    @Query("DELETE FROM configurations WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM configurations WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("UPDATE configurations SET collectionId = :collectionId, updatedAt = :updatedAt WHERE id IN (:ids)")
    suspend fun setCollectionForIds(ids: List<String>, collectionId: String?, updatedAt: Long)

    @Query("UPDATE configurations SET collectionId = NULL WHERE collectionId = :collectionId")
    suspend fun clearCollectionId(collectionId: String)

    @Query("UPDATE configurations SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE configurations SET favorite = :favorite, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean, updatedAt: Long)

    @Query("UPDATE configurations SET lastConnectedAt = :ts, connectCount = connectCount + 1 WHERE id = :id")
    suspend fun recordConnection(id: String, ts: Long)
}

@Dao
interface CollectionDao {
    @Query("SELECT * FROM collections ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ConfigCollectionEntity>>

    @Query("SELECT * FROM collections ORDER BY createdAt DESC")
    suspend fun getAllOnce(): List<ConfigCollectionEntity>

    @Query("SELECT * FROM collections WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ConfigCollectionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConfigCollectionEntity)

    @Query("UPDATE collections SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM connection_history ORDER BY startedAt DESC LIMIT 200")
    fun observeLatest(): Flow<List<ConnectionHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ConnectionHistoryEntity)

    @Query("DELETE FROM connection_history")
    suspend fun clearAll()
}

@Dao
interface LogDao {
    @Query("SELECT * FROM connection_logs ORDER BY timestamp DESC, id DESC LIMIT 500")
    fun observeLatest(): Flow<List<ConnectionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ConnectionLogEntity)

    @Query("DELETE FROM connection_logs WHERE id NOT IN (SELECT id FROM connection_logs ORDER BY timestamp DESC, id DESC LIMIT 500)")
    suspend fun trimTo500()

    @Query("DELETE FROM connection_logs")
    suspend fun clearAll()
}

@Dao
interface ProxyDao {
    @Query("SELECT * FROM proxies ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProxyEntity>>

    @Query("SELECT * FROM proxies ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<ProxyEntity>

    @Query("SELECT * FROM proxies WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProxyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProxyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ProxyEntity>)

    @Query("DELETE FROM proxies WHERE id = :id")
    suspend fun deleteById(id: String)
}

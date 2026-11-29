package app.rivo.vpn.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        VpnConfigEntity::class,
        ConfigCollectionEntity::class,
        ConnectionHistoryEntity::class,
        ConnectionLogEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class RivoDatabase : RoomDatabase() {
    abstract fun configDao(): ConfigDao
    abstract fun collectionDao(): CollectionDao
    abstract fun historyDao(): HistoryDao
    abstract fun logDao(): LogDao

    companion object {
        fun build(context: Context): RivoDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                RivoDatabase::class.java,
                "rivo_vpn.db",
            ).fallbackToDestructiveMigration(dropAllTables = true).build()
        }
    }
}

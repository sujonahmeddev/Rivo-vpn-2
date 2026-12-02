package app.rivo.vpn.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        VpnConfigEntity::class,
        ConfigCollectionEntity::class,
        ConnectionHistoryEntity::class,
        ConnectionLogEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
abstract class RivoDatabase : RoomDatabase() {
    abstract fun configDao(): ConfigDao
    abstract fun collectionDao(): CollectionDao
    abstract fun historyDao(): HistoryDao
    abstract fun logDao(): LogDao

    companion object {
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE configurations ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE configurations ADD COLUMN sourceMessage TEXT")
                db.execSQL("ALTER TABLE configurations ADD COLUMN sourceLink TEXT")
            }
        }

        /**
         * v4 → v5 adds the protocol type / sub-type / typed protocol payload
         * columns. Purely additive: every existing DNSTT + SSH row keeps its
         * values and reads back with `protocol = DNSTT` and an empty
         * protocolData, so nothing users already stored is reset.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE configurations ADD COLUMN subtype TEXT")
                db.execSQL("ALTER TABLE configurations ADD COLUMN protocolDataCipher TEXT")
            }
        }

        /**
         * v5 -> v6 adds the sender's button label. Purely additive: every row
         * written before this keeps its message and link and reads back with an
         * empty label, which falls back to a name derived from the link.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE configurations ADD COLUMN sourceLinkLabel TEXT")
            }
        }

        fun build(context: Context): RivoDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                RivoDatabase::class.java,
                "rivo_vpn.db",
            )
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }
}

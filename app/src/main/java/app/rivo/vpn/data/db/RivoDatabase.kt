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
        ProxyEntity::class,
    ],
    version = 10,
    exportSchema = false,
)
abstract class RivoDatabase : RoomDatabase() {
    abstract fun configDao(): ConfigDao
    abstract fun collectionDao(): CollectionDao
    abstract fun historyDao(): HistoryDao
    abstract fun logDao(): LogDao
    abstract fun proxyDao(): ProxyDao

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

        /**
         * v6 -> v7 lets a history row remember that its session used a locked
         * file, so the screen can show a padlock instead of a protocol.
         *
         * Existing rows are backfilled from what they already say: the protocol
         * label of a session recorded before this column existed is the leak this
         * release removes, so a row whose label is the neutral badge becomes a
         * locked row, and its label is blanked in the same pass.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE connection_history ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE connection_history SET locked = 1, protocolLabel = '' " +
                        "WHERE protocolLabel = 'LOCKED'",
                )
            }
        }

        /**
         * v7 -> v8, data only: a history row that names a file its sender locked
         * stops printing the protocol.
         *
         * This is the repair for something that could not be fixed at the time.
         * Rows written before v7 stored `protocol.displayName`, and the ones
         * written by v1.1.21 stored it for locked files too - the config knew it
         * was locked, the recording path just never asked. Those rows are sitting
         * on people's phones with "DNSTT + SSH" in them.
         *
         * The join is on configId, never on the label: matching by name would be
         * a guess, and one wrong match here prints the protocol of a locked file.
         * Rows whose config is gone keep their label - there is nothing left to
         * consult, and inventing a verdict from the text is exactly what leaked.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE connection_history SET locked = 1, protocolLabel = '' " +
                        "WHERE configId IN (SELECT id FROM configurations WHERE locked = 1)",
                )
            }
        }

        /**
         * v8 -> v9 adds the proxies table for the SSH Proxy Manager.
         *
         * Purely additive: the table starts empty and no existing row is read.
         * SSH configurations keep every value they have; the inline proxy fields
         * they carry from 1.1.26 are moved onto proxy records by the one-time
         * SshProxyMigration at app start instead, because protocolData is
         * ciphered and cannot be touched from SQL.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS proxies (" +
                        "id TEXT NOT NULL PRIMARY KEY," +
                        "name TEXT NOT NULL," +
                        "type TEXT NOT NULL," +
                        "address TEXT NOT NULL," +
                        "port INTEGER NOT NULL," +
                        "username TEXT NOT NULL DEFAULT ''," +
                        "passwordCipher TEXT," +
                        "createdAt INTEGER NOT NULL," +
                        "updatedAt INTEGER NOT NULL)",
                )
            }
        }

        /**
         * v9 -> v10 adds the sender's structured rich message. Purely additive:
         * every row written before this keeps its plain `sourceMessage` and
         * reads back with `sourceMessageRich = null`, which renders exactly as
         * it did before — as formatted-less plain text.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE configurations ADD COLUMN sourceMessageRich TEXT")
            }
        }

        fun build(context: Context): RivoDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                RivoDatabase::class.java,
                "rivo_vpn.db",
            )
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }
}

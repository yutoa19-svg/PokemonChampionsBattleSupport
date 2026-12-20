package com.example.pokemonchampionsbattlesupport.data.userdb

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.dao.BattleHistoryDao
import com.example.pokemonchampionsbattlesupport.data.userdb.dao.PartyDao
import com.example.pokemonchampionsbattlesupport.data.userdb.dao.UserPokemonDao
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleTimelinePointEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity

@Database(
    entities = [
        UserPokemonEntity::class,
        PartyEntity::class,
        BattleMatchEntity::class,
        BattleTimelinePointEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class UserDatabase : RoomDatabase() {
    abstract fun userPokemonDao(): UserPokemonDao

    abstract fun partyDao(): PartyDao

    abstract fun battleHistoryDao(): BattleHistoryDao

    companion object {
        private const val DATABASE_NAME = "user_data.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `battle_matches` (
                        `match_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `played_at_epoch_ms` INTEGER NOT NULL,
                        `player_name` TEXT NOT NULL,
                        `opponent_name` TEXT NOT NULL,
                        `player_rate` REAL NOT NULL,
                        `opponent_rate` REAL NOT NULL,
                        `is_win` INTEGER NOT NULL,
                        `total_turns` INTEGER NOT NULL,
                        `player_preview_ids_csv` TEXT NOT NULL,
                        `opponent_preview_ids_csv` TEXT NOT NULL,
                        `player_selected_1_id` INTEGER,
                        `player_selected_2_id` INTEGER,
                        `player_selected_3_id` INTEGER,
                        `opponent_selected_1_id` INTEGER,
                        `opponent_selected_2_id` INTEGER,
                        `opponent_selected_3_id` INTEGER
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `battle_timeline_points` (
                        `point_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `match_id` INTEGER NOT NULL,
                        `sequence_index` INTEGER NOT NULL,
                        `phase_type` TEXT NOT NULL,
                        `turn_number` INTEGER NOT NULL,
                        `win_rate` REAL NOT NULL,
                        `player_active_pokemon_id` INTEGER,
                        `opponent_active_pokemon_id` INTEGER,
                        `player_action_text` TEXT NOT NULL,
                        `opponent_action_text` TEXT NOT NULL,
                        `player_switch_from_id` INTEGER,
                        `opponent_switch_from_id` INTEGER,
                        `field_summary` TEXT NOT NULL,
                        `snapshot_json` TEXT NOT NULL,
                        FOREIGN KEY(`match_id`) REFERENCES `battle_matches`(`match_id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_battle_timeline_points_match_id`
                    ON `battle_timeline_points` (`match_id`)
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `parties` ADD COLUMN `is_favorite` INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var instance: UserDatabase? = null

        fun getInstance(context: Context): UserDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    UserDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
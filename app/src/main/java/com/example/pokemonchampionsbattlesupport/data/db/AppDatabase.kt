package com.example.pokemonchampionsbattlesupport.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.pokemonchampionsbattlesupport.data.db.dao.AbilityDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.ItemDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.MegaEvolutionDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.MoveDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.NatureDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.PokemonDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.PokemonMoveDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.StatusDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.TypeChartDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.TypeDao
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MegaEvolutionEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonMoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.StatusEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.TypeChartEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.TypeEntity

@Database(
    entities = [
        TypeEntity::class,
        TypeChartEntity::class,
        StatusEntity::class,
        AbilityEntity::class,
        ItemEntity::class,
        NatureEntity::class,
        MoveEntity::class,
        PokemonEntity::class,
        PokemonMoveEntity::class,
        MegaEvolutionEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun typeDao(): TypeDao

    abstract fun typeChartDao(): TypeChartDao

    abstract fun statusDao(): StatusDao

    abstract fun abilityDao(): AbilityDao

    abstract fun itemDao(): ItemDao

    abstract fun natureDao(): NatureDao

    abstract fun moveDao(): MoveDao

    abstract fun pokemonDao(): PokemonDao

    abstract fun pokemonMoveDao(): PokemonMoveDao

    abstract fun megaEvolutionDao(): MegaEvolutionDao

    companion object {
        private const val ASSET_PATH = "databases/pokemon_master.db"
        private const val DATABASE_NAME = "pokemon_master.db"
        private const val PREF_NAME = "master_db_meta"
        private const val KEY_ASSET_VERSION = "asset_version"
        // pokemon_master.db を更新したらこの番号を +1 する
        private const val MASTER_DB_ASSET_VERSION = 6

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: run {
                    val appContext = context.applicationContext
                    val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    val savedVersion = prefs.getInt(KEY_ASSET_VERSION, 0)
                    if (savedVersion < MASTER_DB_ASSET_VERSION) {
                        appContext.deleteDatabase(DATABASE_NAME)
                        prefs.edit().putInt(KEY_ASSET_VERSION, MASTER_DB_ASSET_VERSION).commit()
                    }
                    Room.databaseBuilder(
                        appContext,
                        AppDatabase::class.java,
                        DATABASE_NAME,
                    )
                        .createFromAsset(ASSET_PATH)
                        .fallbackToDestructiveMigration()
                        .build()
                }.also { instance = it }
            }
        }
    }
}
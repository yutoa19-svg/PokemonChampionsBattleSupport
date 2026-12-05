package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ItemDao {
    @Query("SELECT * FROM items ORDER BY item_id")
    fun observeAll(): Flow<List<ItemEntity>>

    @Query("SELECT * FROM items WHERE item_id = :itemId")
    suspend fun getById(itemId: Int): ItemEntity?
}

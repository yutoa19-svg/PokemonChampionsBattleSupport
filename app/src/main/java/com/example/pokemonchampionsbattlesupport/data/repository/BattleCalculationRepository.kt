package com.example.pokemonchampionsbattlesupport.data.repository

import com.example.pokemonchampionsbattlesupport.data.db.dao.MegaEvolutionDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.NatureDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.StatusDao
import com.example.pokemonchampionsbattlesupport.data.db.dao.TypeChartDao
import com.example.pokemonchampionsbattlesupport.data.db.entity.MegaEvolutionEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.StatusEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.DamageResult
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class BattleCalculationRepository(
    private val typeChartDao: TypeChartDao,
    private val natureDao: NatureDao,
    private val statusDao: StatusDao? = null,
    private val megaEvolutionDao: MegaEvolutionDao? = null,
) {

    suspend fun getNatureModifier(natureId: Int): NatureModifier {
        val entity = natureDao.getById(natureId)
        return MasterDataMapper.toNatureModifier(entity)
    }

    suspend fun getTypeEffectiveness(
        moveTypeId: Int,
        defenderType1Id: Int,
        defenderType2Id: Int?,
    ): Double {
        val mult1 = typeChartDao.getMultiplier(moveTypeId, defenderType1Id) ?: 1.0
        val mult2 = if (defenderType2Id != null && defenderType2Id != defenderType1Id) {
            typeChartDao.getMultiplier(moveTypeId, defenderType2Id) ?: 1.0
        } else {
            1.0
        }
        return mult1 * mult2
    }

    fun observeUiStatuses(): Flow<List<StatusEntity>> {
        return statusDao?.observeUiStatuses() ?: emptyFlow()
    }

    suspend fun getAllStatuses(): List<StatusEntity> {
        return statusDao?.getAllStatuses() ?: emptyList()
    }

    suspend fun getUiStatusesByTarget(target: String): List<StatusEntity> {
        return statusDao?.getUiStatusesByTarget(target) ?: emptyList()
    }

    suspend fun getStatusById(statusId: Int): StatusEntity? {
        return statusDao?.getStatusById(statusId)
    }

    suspend fun findMegaPokemonId(itemId: Int, basePokemonId: Int): Int? {
        return megaEvolutionDao?.findMegaPokemonId(itemId, basePokemonId)
    }

    suspend fun getMegaEvolutionsForPokemon(basePokemonId: Int): List<MegaEvolutionEntity> {
        return megaEvolutionDao?.getByBasePokemonId(basePokemonId) ?: emptyList()
    }

    suspend fun calculateMoveDamage(
        attacker: BattleParticipant,
        defender: BattleParticipant,
        move: MoveEntity,
        isCritical: Boolean = false,
        otherMultiplier: Double = 1.0,
    ): DamageResult {
        val power = move.power ?: 0
        val categoryNormalized = move.category.trim().lowercase()

        if (power <= 0 || categoryNormalized == "変化" || categoryNormalized == "status") {
            return DamageCalculator.calculate(
                power = 0,
                attackStat = 1,
                defenseStat = 1,
                targetMaxHp = defender.actualStats.hp,
            )
        }

        val isPhysical = categoryNormalized == "物理" || categoryNormalized == "physical"

        val attackerStats = attacker.actualStats
        val defenderStats = defender.actualStats

        val attackStat = if (isPhysical) attackerStats.attack else attackerStats.spAttack
        val defenseStat = if (isPhysical) defenderStats.defense else defenderStats.spDefense
        val attackRank = if (isPhysical) attacker.attackRank else attacker.spAttackRank
        val defenseRank = if (isPhysical) defender.defenseRank else defender.spDefenseRank

        val isStab = (move.typeId == attacker.pokemon.type1Id) ||
                (attacker.pokemon.type2Id != null && move.typeId == attacker.pokemon.type2Id)

        val effectiveness = getTypeEffectiveness(
            moveTypeId = move.typeId,
            defenderType1Id = defender.pokemon.type1Id,
            defenderType2Id = defender.pokemon.type2Id,
        )

        return DamageCalculator.calculate(
            level = attacker.level,
            power = power,
            attackStat = attackStat,
            defenseStat = defenseStat,
            targetMaxHp = defenderStats.hp,
            attackRank = attackRank,
            defenseRank = defenseRank,
            isCritical = isCritical,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = isPhysical && attacker.isBurned,
            otherMultiplier = otherMultiplier,
        )
    }
}
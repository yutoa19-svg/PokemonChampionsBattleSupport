package com.example.pokemonchampionsbattlesupport.domain.simulator

import com.example.pokemonchampionsbattlesupport.data.db.entity.StatusEntity

/**
 * バトル中に現在適用されている1つの状態
 */
data class ActiveStatus(
    val master: StatusEntity,
    val remainingTurns: Int? = master.defaultTurns,
)

object BattleStatusManager {

    /**
     * 状態を付与する
     * - 状態異常（isMajorAilment == true）は1体に1つまで（既存を上書き）
     * - 同じ statusId がすでにある場合は残りターンを上書き
     * - overrideTurns: ひかりのねんど・さらさら岩などで8ターンに延長したい場合に指定
     */
    fun applyStatus(
        currentList: List<ActiveStatus>,
        newStatus: StatusEntity,
        overrideTurns: Int? = null,
    ): List<ActiveStatus> {
        val turns = overrideTurns ?: newStatus.defaultTurns

        val filtered = currentList.filterNot { active ->
            val isSameStatus = active.master.statusId == newStatus.statusId
            val isConflictingAilment = newStatus.isMajorAilment && active.master.isMajorAilment
            isSameStatus || isConflictingAilment
        }

        return filtered + ActiveStatus(master = newStatus, remainingTurns = turns)
    }

    /**
     * ターン終了時の処理
     * - remainingTurns が設定されている状態を -1 し、0以下で自動削除
     */
    fun onTurnEnd(currentList: List<ActiveStatus>): List<ActiveStatus> {
        return currentList.mapNotNull { active ->
            val turns = active.remainingTurns
            if (turns == null) {
                active
            } else {
                val nextTurns = turns - 1
                if (nextTurns > 0) active.copy(remainingTurns = nextTurns) else null
            }
        }
    }

    /**
     * ポケモン交代時の処理
     * - resetOnSwitch == true の状態変化を一括削除
     * - 状態異常（どく・やけど等）や交代で消えない状態はそのまま残す
     */
    fun onPokemonSwitch(currentList: List<ActiveStatus>): List<ActiveStatus> {
        return currentList.filterNot { it.master.resetOnSwitch }
    }

    /**
     * 任意の状態を手動解除する
     */
    fun removeStatus(
        currentList: List<ActiveStatus>,
        statusId: Int,
    ): List<ActiveStatus> {
        return currentList.filterNot { it.master.statusId == statusId }
    }
}
package com.example.pokemonchampionsbattlesupport.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeBug
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeDark
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeDragon
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeElectric
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeFairy
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeFighting
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeFire
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeFlying
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeGhost
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeGrass
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeGround
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeIce
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeNormal
import com.example.pokemonchampionsbattlesupport.ui.theme.TypePoison
import com.example.pokemonchampionsbattlesupport.ui.theme.TypePsychic
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeRock
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeSteel
import com.example.pokemonchampionsbattlesupport.ui.theme.TypeWater

fun pokemonTypeColorById(typeId: Int): Color = when (typeId) {
    400000 -> TypeNormal
    400001 -> TypeFire
    400002 -> TypeWater
    400003 -> TypeElectric
    400004 -> TypeGrass
    400005 -> TypeIce
    400006 -> TypeFighting
    400007 -> TypePoison
    400008 -> TypeGround
    400009 -> TypeFlying
    400010 -> TypePsychic
    400011 -> TypeBug
    400012 -> TypeRock
    400013 -> TypeGhost
    400014 -> TypeDragon
    400015 -> TypeDark
    400016 -> TypeSteel
    400017 -> TypeFairy
    else -> TypeNormal
}

fun pokemonTypeColorByName(typeName: String): Color = when (typeName.trim()) {
    "ノーマル" -> TypeNormal
    "ほのお" -> TypeFire
    "みず" -> TypeWater
    "でんき" -> TypeElectric
    "くさ" -> TypeGrass
    "こおり" -> TypeIce
    "かくとう" -> TypeFighting
    "どく" -> TypePoison
    "じめん" -> TypeGround
    "ひこう" -> TypeFlying
    "エスパー" -> TypePsychic
    "むし" -> TypeBug
    "いわ" -> TypeRock
    "ゴースト" -> TypeGhost
    "ドラゴン" -> TypeDragon
    "あく" -> TypeDark
    "はがね" -> TypeSteel
    "フェアリー" -> TypeFairy
    else -> TypeNormal
}

fun pokemonTypeNameById(typeId: Int): String = when (typeId) {
    400000 -> "ノーマル"
    400001 -> "ほのお"
    "400002".toInt() -> "みず"
    400003 -> "でんき"
    400004 -> "くさ"
    400005 -> "こおり"
    400006 -> "かくとう"
    400007 -> "どく"
    400008 -> "じめん"
    400009 -> "ひこう"
    400010 -> "エスパー"
    400011 -> "むし"
    400012 -> "いわ"
    400013 -> "ゴースト"
    400014 -> "ドラゴン"
    400015 -> "あく"
    400016 -> "はがね"
    400017 -> "フェアリー"
    else -> "ノーマル"
}

/**
 * 角にタイプ色の斜め三角タグを表示する技カード（図鑑・技選択ダイアログ共通）。
 * category / pp を渡すと「分類アイコン（物理・特殊・変化）＋ 威力 / 命中 / PP」を表示する。
 */
@Composable
fun MoveCornerTagCard(
    moveName: String,
    typeColor: Color,
    supportingText: String = "",
    modifier: Modifier = Modifier,
    category: String? = null,
    power: Int? = null,
    accuracy: Int? = null,
    pp: Int? = null,
    cornerSize: Dp = 26.dp,
    isTopRight: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val cardModifier = if (onClick != null) {
        modifier.fillMaxWidth().clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }

    Surface(
        modifier = cardModifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            CornerTypeTagCanvas(
                color = typeColor,
                cornerSize = cornerSize,
                isTopRight = isTopRight,
                modifier = Modifier.matchParentSize(),
            )

            if (category != null || pp != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = moveName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (category != null) {
                            MoveCategoryIcon(category = category, height = 18.dp)
                        }
                        val powerText = power?.toString() ?: "—"
                        val accText = accuracy?.toString() ?: "—"
                        val ppText = pp?.toString() ?: "—"
                        Text(
                            text = "$powerText / $accText / $ppText",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (supportingText.isNotBlank()) {
                        Text(
                            text = supportingText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = moveName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (supportingText.isNotBlank()) {
                        Text(
                            text = supportingText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 育成画面の「技 1〜4」選択スロット用カード（選択済みのときのみ角タグを表示）
 */
@Composable
fun MoveSlotCard(
    slotLabel: String,
    moveName: String,
    typeColor: Color?,
    detailText: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    category: String? = null,
    cornerSize: Dp = 26.dp,
    isTopRight: Boolean = false,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (typeColor != null) {
                CornerTypeTagCanvas(
                    color = typeColor,
                    cornerSize = cornerSize,
                    isTopRight = isTopRight,
                    modifier = Modifier.matchParentSize(),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = slotLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (category != null) {
                            MoveCategoryIcon(category = category, height = 15.dp)
                        }
                        if (!detailText.isNullOrBlank()) {
                            Text(
                                text = detailText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = moveName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (typeColor != null) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun CornerTypeTagCanvas(
    color: Color,
    cornerSize: Dp,
    isTopRight: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val tagPx = cornerSize.toPx()
        val path = Path().apply {
            if (isTopRight) {
                moveTo(size.width - tagPx, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width, tagPx)
            } else {
                moveTo(0f, 0f)
                lineTo(tagPx, 0f)
                lineTo(0f, tagPx)
            }
            close()
        }
        drawPath(path = path, color = color)
    }
}
package com.example.pokemonchampionsbattlesupport.ui.common

import android.content.Context
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.pokemonchampionsbattlesupport.R
import java.io.IOException

val ALL_POKEMON_TYPE_IDS: List<Int> = (400000..400017).toList()

private object AssetIconCache {
    private val cache = mutableMapOf<String, ImageBitmap?>()

    @Synchronized
    fun getOrLoad(context: Context, assetPath: String): ImageBitmap? {
        if (cache.containsKey(assetPath)) return cache[assetPath]
        val loaded = try {
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        } catch (_: IOException) {
            null
        }
        cache[assetPath] = loaded
        return loaded
    }
}

@DrawableRes
fun pokemonTypeDrawableRes(typeId: Int?): Int? = when (typeId) {
    400000 -> R.drawable.type_400000
    400001 -> R.drawable.type_400001
    400002 -> R.drawable.type_400002
    400003 -> R.drawable.type_400003
    400004 -> R.drawable.type_400004
    400005 -> R.drawable.type_400005
    400006 -> R.drawable.type_400006
    400007 -> R.drawable.type_400007
    400008 -> R.drawable.type_400008
    400009 -> R.drawable.type_400009
    400010 -> R.drawable.type_400010
    400011 -> R.drawable.type_400011
    400012 -> R.drawable.type_400012
    400013 -> R.drawable.type_400013
    400014 -> R.drawable.type_400014
    400015 -> R.drawable.type_400015
    400016 -> R.drawable.type_400016
    400017 -> R.drawable.type_400017
    else -> null
}

fun pokemonTypeIdByName(typeName: String?): Int? = when (typeName?.trim()) {
    "ノーマル" -> 400000
    "ほのお" -> 400001
    "みず" -> 400002
    "でんき" -> 400003
    "くさ" -> 400004
    "こおり" -> 400005
    "かくとう" -> 400006
    "どく" -> 400007
    "じめん" -> 400008
    "ひこう" -> 400009
    "エスパー" -> 400010
    "むし" -> 400011
    "いわ" -> 400012
    "ゴースト" -> 400013
    "ドラゴン" -> 400014
    "あく" -> 400015
    "はがね" -> 400016
    "フェアリー" -> 400017
    else -> null
}

@Composable
fun PokemonTypeBadgeImage(
    typeId: Int?,
    modifier: Modifier = Modifier,
    height: Dp = 18.dp,
    contentDescription: String? = null,
) {
    val resId = pokemonTypeDrawableRes(typeId) ?: return
    Image(
        painter = painterResource(id = resId),
        contentDescription = contentDescription,
        contentScale = ContentScale.FillHeight,
        modifier = modifier.height(height),
    )
}

@Composable
fun PokemonTypeBadgeImageByName(
    typeName: String?,
    modifier: Modifier = Modifier,
    height: Dp = 18.dp,
) {
    PokemonTypeBadgeImage(
        typeId = pokemonTypeIdByName(typeName),
        modifier = modifier,
        height = height,
        contentDescription = typeName,
    )
}

/**
 * 選出用・コンパクト表示用の正方形タイプアイコン（assets/icons/types_square/410000.png 〜 410017.png）。
 * typeId は 400000..400017 または 410000..410017 のどちらを渡しても対応する。
 */
@Composable
fun SquareTypeIcon(
    typeId: Int?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    contentDescription: String? = null,
) {
    if (typeId == null) return
    val squareId = if (typeId in 400000..400017) typeId + 10000 else typeId
    val context = LocalContext.current
    val bitmap = remember(squareId) {
        AssetIconCache.getOrLoad(context, "icons/types_square/$squareId.png")
    } ?: return
    Image(
        bitmap = bitmap,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = modifier.size(size),
    )
}

/**
 * 道具アイコン（assets/icons/item/{itemId}.png）。
 */
@Composable
fun ItemIcon(
    itemId: Int?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    contentDescription: String? = null,
) {
    if (itemId == null) return
    val context = LocalContext.current
    val bitmap = remember(itemId) {
        AssetIconCache.getOrLoad(context, "icons/item/$itemId.png")
            ?: AssetIconCache.getOrLoad(context, "icons/items/$itemId.png")
    } ?: return
    Image(
        bitmap = bitmap,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = modifier.size(size),
    )
}

/**
 * 技分類アイコン（assets/icons/move_category/{physical|special|status}.png）。
 */
@Composable
fun MoveCategoryIcon(
    category: String?,
    modifier: Modifier = Modifier,
    height: Dp = 16.dp,
) {
    val fileKey = when (category?.trim()) {
        "物理", "physical", "Physical" -> "physical"
        "特殊", "special", "Special" -> "special"
        "変化", "status", "Status" -> "status"
        else -> return
    }
    val context = LocalContext.current
    val bitmap = remember(fileKey) {
        AssetIconCache.getOrLoad(context, "icons/move_category/$fileKey.png")
    } ?: return
    Image(
        bitmap = bitmap,
        contentDescription = category,
        contentScale = ContentScale.FillHeight,
        modifier = modifier.height(height),
    )
}

/**
 * 履歴画面用の状態異常アイコン（assets/icons/status/300000.png 〜 300006.png）。
 */
@Composable
fun StatusConditionIcon(
    statusName: String?,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    val statusId = when (statusName?.trim()) {
        "ひんし" -> 300000
        "どく" -> 300001
        "もうどく" -> 300002
        "まひ" -> 300003
        "やけど" -> 300004
        "ねむり" -> 300005
        "こおり" -> 300006
        else -> return
    }
    val context = LocalContext.current
    val bitmap = remember(statusId) {
        AssetIconCache.getOrLoad(context, "icons/status/$statusId.png")
    } ?: return
    Image(
        bitmap = bitmap,
        contentDescription = statusName,
        contentScale = ContentScale.Fit,
        modifier = modifier.size(size),
    )
}

/**
 * 共通タイプフィルターバー。
 * - タイプアイコンを押すとそのタイプを持つポケモンに絞り込む（最大2タイプまでAND絞り込み）
 * - 選択済みタイプをもう一度押すと解除、何も選択されていない場合はすべて表示
 */
@Composable
fun PokemonTypeFilterBar(
    selectedTypeIds: Set<Int>,
    onToggleType: (Int) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    badgeHeight: Dp = 22.dp,
) {
    val firstRow = remember { ALL_POKEMON_TYPE_IDS.take(9) }
    val secondRow = remember { ALL_POKEMON_TYPE_IDS.drop(9) }
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selectedTypeIds.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "タイプ絞り込み中 (${selectedTypeIds.size}/2)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "すべて表示",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable(onClick = onClear)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(firstRow, secondRow).forEach { rowIds ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rowIds.forEach { typeId ->
                        val isSelected = typeId in selectedTypeIds
                        val isDimmed = selectedTypeIds.isNotEmpty() && !isSelected
                        val shape = RoundedCornerShape(6.dp)
                        Box(
                            modifier = Modifier
                                .clip(shape)
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.Transparent
                                    },
                                    shape = shape,
                                )
                                .clickable { onToggleType(typeId) }
                                .padding(2.dp)
                                .alpha(if (isDimmed) 0.35f else 1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            PokemonTypeBadgeImage(
                                typeId = typeId,
                                height = badgeHeight,
                            )
                        }
                    }
                }
            }
        }
    }
}

fun toggleTypeFilterSelection(current: List<Int>, typeId: Int): List<Int> {
    return when {
        typeId in current -> current - typeId
        current.size >= 2 -> listOf(current.last(), typeId)
        else -> current + typeId
    }
}

fun matchesTypeFilter(
    type1Id: Int?,
    type2Id: Int?,
    selectedTypeIds: Collection<Int>,
): Boolean {
    if (selectedTypeIds.isEmpty()) return true
    return selectedTypeIds.all { selected ->
        selected == type1Id || selected == type2Id
    }
}

fun containsNormalizedJapanese(target: String, query: String): Boolean {
    if (query.isBlank()) return true
    return toKatakanaLowerCase(target).contains(toKatakanaLowerCase(query))
}

private fun toKatakanaLowerCase(text: String): String {
    val sb = StringBuilder(text.length)
    for (ch in text) {
        val converted = if (ch in 'ぁ'..'ゖ') (ch.code + 0x60).toChar() else ch.lowercaseChar()
        sb.append(converted)
    }
    return sb.toString()
}

/**
 * 姿名の表示ルール:
 * - 「通常」は表示しない
 * - メガシンカ: 「メガ〜」「メガ〜X」「メガ〜Y」「メガ〜Z」
 * - リージョン: 「アローラ〜」「ガラル〜」「ヒスイ〜」
 * - ロトム: 「〜ロトム」（例: ヒートロトム）
 * - それ以外: 「名前(姿名)」
 */
fun formatPokemonDisplayName(rawName: String): String {
    val normalized = rawName.trim()
        .replace('（', '(')
        .replace('）', ')')

    val match = Regex("^(.+?)\\((.+?)\\)$").matchEntire(normalized) ?: return normalized
    val base = match.groupValues[1].trim()
    val form = match.groupValues[2].trim()

    if (form == "通常" || form == "通常のすがた" || form.isEmpty()) {
        return base
    }

    if (form.startsWith("メガ")) {
        val suffix = form
            .removePrefix("メガシンカ")
            .removePrefix("メガ")
            .trim()
        return when {
            suffix in listOf("X", "Y", "Z") -> "メガ$base$suffix"
            suffix.isEmpty() -> "メガ$base"
            else -> "メガ$base$suffix"
        }
    }

    when {
        form.startsWith("アローラ") -> return "アローラ$base"
        form.startsWith("ガラル") -> return "ガラル$base"
        form.startsWith("ヒスイ") -> return "ヒスイ$base"
    }

    if (base == "ロトム") {
        val rotomPrefix = form.removeSuffix("ロトム").trim()
        return "${rotomPrefix}ロトム"
    }

    return "$base($form)"
}
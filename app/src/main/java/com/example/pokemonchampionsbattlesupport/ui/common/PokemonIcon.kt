package com.example.pokemonchampionsbattlesupport.ui.common

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException

private object PokemonIconCache {
    private val cache = mutableMapOf<Int, ImageBitmap?>()

    // DBの pokemon_id と実ファイル名がズレている個体の補正マップ
    private val idAliasMap = mapOf(
        100476 to 100376, // メタグロス
        100512 to 400512, // ヤナッキー
    )

    fun getOrLoad(context: Context, pokemonId: Int): ImageBitmap? {
        if (cache.containsKey(pokemonId)) return cache[pokemonId]

        val candidateIds = buildList {
            idAliasMap[pokemonId]?.let { add(it) }
            add(pokemonId)
            if (pokemonId >= 100000) {
                val baseFormId = 100000 + (pokemonId % 1000)
                if (baseFormId != pokemonId) {
                    idAliasMap[baseFormId]?.let { add(it) }
                    add(baseFormId)
                }
            }
        }.distinct()

        var loaded: ImageBitmap? = null
        for (candidateId in candidateIds) {
            loaded = tryLoadAsset(context, candidateId)
            if (loaded != null) break
        }

        cache[pokemonId] = loaded
        return loaded
    }

    private fun tryLoadAsset(context: Context, assetId: Int): ImageBitmap? {
        return try {
            context.assets.open("icons/pokemon/$assetId.png").use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        } catch (_: IOException) {
            null
        }
    }
}

private val fallbackPalette = listOf(
    Color(0xFF4F6D7A),
    Color(0xFFC05746),
    Color(0xFF3E7CB1),
    Color(0xFF5B8C5A),
    Color(0xFFD19C1D),
    Color(0xFF7A5C99),
    Color(0xFF2F8F9D),
    Color(0xFFB56576),
)

/**
 * assets/icons/pokemon/{pokemonId}.png があれば表示し、
 * 未配置の場合は丸枠＋短縮名（pokemonId == null は未公開として「？」）を表示する共通アイコン。
 */
@Composable
fun PokemonIcon(
    pokemonId: Int?,
    pokemonName: String?,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    type1Id: Int? = null,
    isFainted: Boolean = false,
) {
    val context = LocalContext.current
    val bitmap = remember(pokemonId) {
        if (pokemonId != null) PokemonIconCache.getOrLoad(context, pokemonId) else null
    }

    val bgColor = when {
        pokemonId == null -> MaterialTheme.colorScheme.surfaceVariant
        isFainted -> Color(0xFF555555)
        else -> {
            val idx = ((type1Id ?: pokemonId).coerceAtLeast(0)) % fallbackPalette.size
            fallbackPalette[idx]
        }
    }

    val borderColor = if (isFainted) {
        Color(0xFF888888)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.5.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = pokemonName ?: "ポケモン",
                contentScale = ContentScale.Crop,
                alpha = if (isFainted) 0.4f else 1f,
                modifier = Modifier.size(size),
            )
        } else {
            val label = when {
                pokemonId == null -> "？"
                !pokemonName.isNullOrBlank() -> pokemonName.take(2)
                else -> "#$pokemonId"
            }
            Text(
                text = label,
                color = if (pokemonId == null) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                fontSize = (size.value * 0.30f).coerceIn(9f, 18f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}
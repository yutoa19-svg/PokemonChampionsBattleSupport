package com.example.pokemonchampionsbattlesupport.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 画面が表示されている間、Activity の画面向きを指定値（PORTRAIT / LANDSCAPE 等）に切り替える。
 */
@Composable
fun LockScreenOrientation(orientation: Int) {
    val context = LocalContext.current
    DisposableEffect(orientation) {
        val activity = context.findActivity()
        val previous = activity?.requestedOrientation
        if (activity != null && activity.requestedOrientation != orientation) {
            activity.requestedOrientation = orientation
        }
        onDispose {
            if (activity != null && !activity.isChangingConfigurations && previous != null) {
                activity.requestedOrientation = previous
            }
        }
    }
}
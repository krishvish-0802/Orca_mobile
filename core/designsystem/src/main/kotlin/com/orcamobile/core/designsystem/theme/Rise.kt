package com.orcamobile.core.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Comes in as it first shows: rising a little from below, fading and swelling
 * into place with a springy settle, [index] beats after the first of its
 * group, so a screen's pieces arrive one after another instead of all at once.
 */
@Composable
fun Modifier.rise(index: Int = 0): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index * RISE_STAGGER_MILLIS)
        progress.animateTo(1f, OrcaMotion.bouncy())
    }
    return graphicsLayer {
        val shown = progress.value
        alpha = shown.coerceIn(0f, 1f)
        translationY = (1f - shown) * RISE_DISTANCE.toPx()
        val scale = 0.94f + 0.06f * shown
        scaleX = scale
        scaleY = scale
    }
}

/** Between one piece of a group rising and the next, and how far each rises. */
private const val RISE_STAGGER_MILLIS = 55L
private val RISE_DISTANCE = 28.dp

package com.orcamobile.core.designsystem.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring

/**
 * The app's motion: springs, not curves, so everything moves with weight and
 * can be interrupted mid-flight without a jolt.
 */
object OrcaMotion {
    /** Settles with a visible overshoot: presses, toggles, indicators, panels let go. */
    fun <T> bouncy(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.66f, stiffness = 230f)

    /** Glides to rest without overshoot: screens, sheets, content changes. */
    fun <T> smooth(): FiniteAnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 190f)

    /** Quick and firm, a slight give: small state changes, colours. */
    fun <T> snappy(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.82f, stiffness = 480f)

    /** How far a press sinks: to this fraction of its size. */
    const val PRESSED_SCALE = 0.95f
}

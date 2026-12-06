package wrklabs.chess.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith

/*
 * How screens change: Material's fade through. The old screen fades out quickly, then the new one fades in while it
 * grows the last few percent to its size. Short, so the app still feels instant.
 */

private const val OUT_MS = 90
private const val IN_MS = 210
private const val FROM_SCALE = 0.96f

/** One page or drill giving way to another. */
fun fadeThrough(): ContentTransform =
    (fadeIn(tween(IN_MS, delayMillis = OUT_MS, easing = LinearOutSlowInEasing)) +
        scaleIn(tween(IN_MS, delayMillis = OUT_MS, easing = LinearOutSlowInEasing), initialScale = FROM_SCALE))
        .togetherWith(fadeOut(tween(OUT_MS, easing = FastOutSlowInEasing)))

/** A screen that opens over the pages (a review, the analysis board, the editor). */
val overlayEnter: EnterTransition =
    fadeIn(tween(IN_MS, easing = LinearOutSlowInEasing)) + scaleIn(tween(IN_MS, easing = LinearOutSlowInEasing), initialScale = FROM_SCALE)

/** The same screen closing, back to the page under it. */
val overlayExit: ExitTransition = fadeOut(tween(150, easing = FastOutSlowInEasing))

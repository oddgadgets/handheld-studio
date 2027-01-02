package dev.oddgadgets.handheldstudio

/** The easing curves the effects share, for 0..1 (clamped). */

/** Fast out, settling gently at the end (cubic ease-out). */
internal fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }

/** Slow at both ends (smoothstep). */
internal fun smoothstep(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

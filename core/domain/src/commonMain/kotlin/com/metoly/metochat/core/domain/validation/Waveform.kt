@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import kotlin.math.roundToInt

/** Turns input levels sampled while recording into the bars stored with a voice message. */
public object Waveform {

    /**
     * Averages [levels] (0..1 each, in recording order) into [bars] values of 0..100, scaled so
     * the loudest bar is 100 (quiet recordings still show a shape). Empty when [levels] is.
     */
    public fun fromLevels(levels: List<Float>, bars: Int = MessageLimits.WAVEFORM_BARS): List<Int> {
        if (levels.isEmpty() || bars <= 0) return emptyList()
        val count = minOf(bars, levels.size)
        val averages = List(count) { bar ->
            val from = bar * levels.size / count
            val to = maxOf(from + 1, (bar + 1) * levels.size / count)
            var sum = 0f
            for (index in from until to) sum += levels[index].coerceIn(0f, 1f)
            sum / (to - from)
        }
        val loudest = averages.max()
        if (loudest <= 0f) return List(count) { 0 }
        return averages.map { (it / loudest * MAX_BAR).roundToInt().coerceIn(0, MAX_BAR) }
    }

    private const val MAX_BAR = 100
}

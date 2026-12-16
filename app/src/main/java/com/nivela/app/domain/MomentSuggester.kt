package com.nivela.app.domain

import com.nivela.app.Moment
import java.time.LocalTime

internal sealed interface MomentSuggestion {
    data class Suggested(val moment: Moment) : MomentSuggestion
    data class Ambiguous(val candidates: List<Moment>) : MomentSuggestion
}

internal object MomentSuggester {
    private val FASTING_START = LocalTime.of(5, 0)
    private val AFTER_BREAKFAST_START = LocalTime.of(8, 30)
    private val BEFORE_LUNCH_START = LocalTime.of(11, 30)
    private val AFTER_LUNCH_START = LocalTime.of(13, 30)
    private val BEFORE_DINNER_START = LocalTime.of(17, 0)
    private val AFTER_DINNER_START = LocalTime.of(19, 30)
    private val LATE_NIGHT_START = LocalTime.of(21, 30)

    fun suggest(time: LocalTime): MomentSuggestion = when {
        time.isBefore(FASTING_START) -> MomentSuggestion.Ambiguous(
            listOf(Moment.BEDTIME, Moment.FASTING),
        )
        time.isBefore(AFTER_BREAKFAST_START) -> MomentSuggestion.Suggested(Moment.FASTING)
        time.isBefore(BEFORE_LUNCH_START) -> MomentSuggestion.Suggested(Moment.AFTER_BREAKFAST)
        time.isBefore(AFTER_LUNCH_START) -> MomentSuggestion.Suggested(Moment.BEFORE_LUNCH)
        time.isBefore(BEFORE_DINNER_START) -> MomentSuggestion.Suggested(Moment.AFTER_LUNCH)
        time.isBefore(AFTER_DINNER_START) -> MomentSuggestion.Suggested(Moment.BEFORE_DINNER)
        time.isBefore(LATE_NIGHT_START) -> MomentSuggestion.Suggested(Moment.AFTER_DINNER)
        else -> MomentSuggestion.Ambiguous(
            listOf(Moment.AFTER_DINNER, Moment.BEDTIME),
        )
    }
}

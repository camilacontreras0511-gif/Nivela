package com.nivela.app.domain

import com.nivela.app.Moment
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class MomentSuggesterTest {

    @Test
    fun `franja de ayunas cubre de 05_00 a 08_29`() {
        assertEquals(
            MomentSuggestion.Suggested(Moment.FASTING),
            MomentSuggester.suggest(LocalTime.of(5, 0)),
        )
        assertEquals(
            MomentSuggestion.Suggested(Moment.FASTING),
            MomentSuggester.suggest(LocalTime.of(8, 29)),
        )
    }

    @Test
    fun `franja 2 h despues del desayuno cubre de 08_30 a 11_29`() {
        assertEquals(
            MomentSuggestion.Suggested(Moment.AFTER_BREAKFAST),
            MomentSuggester.suggest(LocalTime.of(8, 30)),
        )
        assertEquals(
            MomentSuggestion.Suggested(Moment.AFTER_BREAKFAST),
            MomentSuggester.suggest(LocalTime.of(11, 29)),
        )
    }

    @Test
    fun `franja antes del almuerzo cubre de 11_30 a 13_29 incluyendo 12_40`() {
        assertEquals(
            MomentSuggestion.Suggested(Moment.BEFORE_LUNCH),
            MomentSuggester.suggest(LocalTime.of(11, 30)),
        )
        assertEquals(
            MomentSuggestion.Suggested(Moment.BEFORE_LUNCH),
            MomentSuggester.suggest(LocalTime.of(12, 40)),
        )
        assertEquals(
            MomentSuggestion.Suggested(Moment.BEFORE_LUNCH),
            MomentSuggester.suggest(LocalTime.of(13, 29)),
        )
    }

    @Test
    fun `franja 2 h despues del almuerzo cubre de 13_30 a 16_59`() {
        assertEquals(
            MomentSuggestion.Suggested(Moment.AFTER_LUNCH),
            MomentSuggester.suggest(LocalTime.of(13, 30)),
        )
        assertEquals(
            MomentSuggestion.Suggested(Moment.AFTER_LUNCH),
            MomentSuggester.suggest(LocalTime.of(16, 59)),
        )
    }

    @Test
    fun `franja antes de cenar cubre de 17_00 a 19_29`() {
        assertEquals(
            MomentSuggestion.Suggested(Moment.BEFORE_DINNER),
            MomentSuggester.suggest(LocalTime.of(17, 0)),
        )
        assertEquals(
            MomentSuggestion.Suggested(Moment.BEFORE_DINNER),
            MomentSuggester.suggest(LocalTime.of(19, 29)),
        )
    }

    @Test
    fun `franja 2 h despues de cenar cubre de 19_30 a 21_29`() {
        assertEquals(
            MomentSuggestion.Suggested(Moment.AFTER_DINNER),
            MomentSuggester.suggest(LocalTime.of(19, 30)),
        )
        assertEquals(
            MomentSuggestion.Suggested(Moment.AFTER_DINNER),
            MomentSuggester.suggest(LocalTime.of(21, 29)),
        )
    }

    @Test
    fun `franja nocturna ambigua de 21_30 a 23_59 sugiere despues de cenar o antes de dormir`() {
        val expected = MomentSuggestion.Ambiguous(listOf(Moment.AFTER_DINNER, Moment.BEDTIME))
        assertEquals(expected, MomentSuggester.suggest(LocalTime.of(21, 30)))
        assertEquals(expected, MomentSuggester.suggest(LocalTime.of(22, 45)))
        assertEquals(expected, MomentSuggester.suggest(LocalTime.of(23, 59)))
    }

    @Test
    fun `franja de madrugada ambigua de 00_00 a 04_59 sugiere antes de dormir o en ayunas`() {
        val expected = MomentSuggestion.Ambiguous(listOf(Moment.BEDTIME, Moment.FASTING))
        assertEquals(expected, MomentSuggester.suggest(LocalTime.of(0, 0)))
        assertEquals(expected, MomentSuggester.suggest(LocalTime.of(3, 15)))
        assertEquals(expected, MomentSuggester.suggest(LocalTime.of(4, 59)))
    }
}

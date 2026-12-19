package com.nivela.app

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nivela.app.data.GlucoseReadingEntity
import com.nivela.app.data.NivelaDatabase
import com.nivela.app.data.ReadingOrigin
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadingNotificationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun opensPersistedReadingWithSuggestionAndSavesDifferentMoment() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = NivelaDatabase.getInstance(context)
        val dao = database.glucoseReadingDao()
        val id = UUID.randomUUID().toString()
        val time = "2026-12-11T12:40"
        val reading = GlucoseReadingEntity(
            id = id,
            deviceId = "test-meter",
            sequenceNumber = 1,
            valueMgDl = 111,
            originalTimestamp = time,
            effectiveTimestamp = time,
            importedAt = System.currentTimeMillis(),
            origin = ReadingOrigin.GD50,
        )
        runBlocking { dao.insert(reading) }
        try {
            ActivityScenario.launch<MainActivity>(ReadingNotifications.readingIntent(context, id)).use {
                compose.onNodeWithText("¿Fue antes del almuerzo?").assertExists()
                compose.onNodeWithText("Cambiar").performClick()
                compose.onNodeWithText("Antes de dormir").performClick()
                compose.waitUntil(timeoutMillis = 5_000) {
                    runBlocking {
                        val saved = dao.findById(id)
                        saved != null && saved.moment == Moment.BEDTIME.name && saved.originalTimestamp == time
                    }
                }
            }
        } finally {
            database.openHelper.writableDatabase.delete("glucose_readings", "id = ?", arrayOf(id))
        }
    }
}

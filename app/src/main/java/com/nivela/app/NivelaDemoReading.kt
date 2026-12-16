package com.nivela.app

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

internal data class LinkedMeal(val id: String, val title: String)

internal data class DemoReadingDetails(
    val moment: Moment? = null,
    val note: String = "",
    val linkedMeal: LinkedMeal? = null,
) {
    val foodDescription: String
        get() = listOfNotNull(linkedMeal?.title, note.takeIf { it.isNotBlank() })
            .distinct()
            .joinToString(" · ")
}

private val DemoReadingLock = Any()

internal class DemoReadingStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "nivela-demo-reading.json"))

    fun load(): DemoReadingDetails = synchronized(DemoReadingLock) {
        try {
            val json = JSONObject(file.readFully().toString(Charsets.UTF_8))
            val linkedMeal = json.optJSONObject("linkedMeal")
            DemoReadingDetails(
                moment = Moment.entries.firstOrNull { it.name == json.optString("moment") },
                note = json.optString("note"),
                linkedMeal = linkedMeal?.let { value ->
                    LinkedMeal(value.getString("id"), value.getString("title"))
                },
            )
        } catch (_: IOException) {
            DemoReadingDetails()
        } catch (_: JSONException) {
            DemoReadingDetails()
        }
    }

    fun save(state: DemoReadingDetails): Unit = synchronized(DemoReadingLock) {
        val data = JSONObject()
            .put("moment", state.moment?.name)
            .put("note", state.note)
            .put("linkedMeal", state.linkedMeal?.let { meal ->
                JSONObject().put("id", meal.id).put("title", meal.title)
            })
            .toString()
            .toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(data)
            file.finishWrite(output)
        } catch (error: IOException) {
            file.failWrite(output)
            throw error
        }
        if (!file.readFully().contentEquals(data)) throw IOException("Demo reading could not be saved")
    }
}

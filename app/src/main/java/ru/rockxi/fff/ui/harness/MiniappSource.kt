package ru.rockxi.fff.ui.harness

import android.content.Context
import java.time.LocalDate
import kotlinx.serialization.json.*
import ru.rockxi.fff.data.calories.*
import ru.rockxi.fff.data.gym.GymDatabase
import ru.rockxi.fff.data.remote.HttpRemoteApi

internal typealias MiniappSource = suspend (Set<String>, String) -> String

internal fun miniappSource(context: Context): MiniappSource = { sources, token ->
    val today = LocalDate.now()
    buildJsonObject {
        if ("gym" in sources) {
            val rows = GymDatabase.get(context).gymDao().daySummary(today.toString())
            put("gym", buildJsonObject {
                put("date", today.toString())
                put("exercises", buildJsonArray {
                    rows.take(100).forEach {
                        add(buildJsonObject {
                            put("name", it.exerciseName.take(120))
                            put("sets", it.setCount)
                            put("repetitions", it.totalRepetitions)
                        })
                    }
                })
            })
        }
        if ("calories" in sources) {
            val total = CalorieRepository(CalorieDatabase.get(context)).dailySummary(today).total
            put("calories", buildJsonObject {
                put("date", today.toString())
                put("kcal", total.caloriesKcal)
                put("proteinMg", total.proteinMg)
                put("fatMg", total.fatMg)
                put("carbMg", total.carbMg)
            })
        }
        if ("remote" in sources) {
            val hosts = HttpRemoteApi().hosts(token)
            put("remote", buildJsonArray { hosts.take(100).forEach { add(it.name.take(120)) } })
        }
    }.toString()
}

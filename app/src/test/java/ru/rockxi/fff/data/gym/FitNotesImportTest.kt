package ru.rockxi.fff.data.gym

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FitNotesImportTest {
    private val header = "Date,Exercise,Category,Weight,Weight Unit,Reps,Distance,Distance Unit,Time,Comment"
    private val csv = listOf(
        "\uFEFF$header",
        "2025-01-03,Жим,Грудь,100,lbs,8,,,,",
        "2025-01-03,Жим,Грудь,100,lbs,8,,,,",
        "2025-01-04,Бег,Кардио,,,,5,km,25:10,\"Темп, ровный\nв конце\"",
        "2025-01-04,Турник,Спина,,,10,,,,",
    ).joinToString("\r\n")
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun overlappingImportsPreserveIdenticalSetsUnitsCommentsAndExistingHistory() = runBlocking {
        val db = GymDatabase.inMemory(context)
        try {
            val repo = GymRepository(db)
            val date = LocalDate.parse("2025-01-03")
            val bench = repo.createExercise(repo.categories().first { it.name == "Грудь" }.id, "Жим")
            repo.addExternalWeightSet(bench, date, 5, 80000)
            val rows = FitNotesCsv.read(csv.byteInputStream())
            assertEquals(4, repo.importFitNotes(rows))
            assertEquals(0, repo.importFitNotes(rows))
            val extended = csv + "\n2025-01-03,Жим,Грудь,100,lbs,8,,,,"
            assertEquals(1, repo.importFitNotes(FitNotesCsv.read(extended.byteInputStream())))
            val sets = repo.exerciseSets(bench, date)
            assertEquals(3, sets.count { it.set.weightGrams == 45359L })
            assertEquals(80000L, sets.single { it.isAllTimeRecord }.set.weightGrams)
            val cardio = repo.exercises().first { it.name == "Бег" }
            val run = repo.exerciseHistory(cardio.id).single()
            assertFalse(run.isAllTimeRecord)
            assertEquals("5", run.set.distance)
            assertEquals("km", run.set.distanceUnit)
            assertEquals("25:10", run.set.duration)
            assertEquals("Темп, ровный\nв конце", run.set.comment)
            assertEquals(10, repo.exerciseHistory(repo.exercises().first { it.name == "Турник" }.id).single().set.repetitions)
            val bad = runCatching { FitNotesCsv.read((csv + "\nBAD,Ошибка,Спина,1,kg,2,,,,").byteInputStream()) }
            assertTrue(bad.exceptionOrNull()?.message.orEmpty().contains("6"))
            assertTrue(runCatching { FitNotesCsv.read("Date,Measurement,Value\n2026-01-01,Weight,70".byteInputStream()) }.isFailure)
        } finally { db.close() }
    }

    @Test fun exportRoundTripsAllDatesModesCommentsAndIdenticalSets() = runBlocking {
        val original = GymDatabase.inMemory(context)
        val restored = GymDatabase.inMemory(context)
        try {
            val source = GymRepository(original)
            val target = GymRepository(restored)
            source.importFitNotes(FitNotesCsv.read(csv.byteInputStream()))
            val pullUp = source.exercises().first { it.name == "Турник" }
            source.addBodyWeightSet(pullUp.id, LocalDate.parse("2024-12-30"), 12, 72_125)
            val output = java.io.ByteArrayOutputStream()
            assertEquals(5, source.exportFitNotes(output))
            val text = output.toString("UTF-8")
            assertEquals(header, text.lineSequence().first())
            assertTrue(text.lineSequence().drop(1).first().startsWith("2024-12-30,Турник,Спина,72.125,kg,12,"))
            assertTrue(text.contains("\"Темп, ровный\nв конце\""))
            val rows = FitNotesCsv.read(output.toByteArray().inputStream())
            assertEquals(0, source.importFitNotes(rows))
            assertEquals(5, target.importFitNotes(rows))
            val set = target.daySets(LocalDate.parse("2024-12-30")).single()
            assertEquals(GymSetMode.BODY_WEIGHT, set.mode)
            assertEquals(72125L, set.bodyWeightGrams)
            assertNull(set.comment)
            val again = java.io.ByteArrayOutputStream()
            target.exportFitNotes(again)
            assertArrayEquals(output.toByteArray(), again.toByteArray())
        } finally {
            original.close()
            restored.close()
        }
    }

    @Test fun unquotedExerciseCommasPreserveNamesOrderAndImportKeys() {
        val raw = "2024-01-02,Жим, узкий, сидя,Руки,25.0,kgs,8,,,,"
        val quoted = raw.replace("Жим, узкий, сидя", "\"Жим, узкий, сидя\"")
        val categoryExample = "2024-01-03,Сгибание,Руки,15,kgs,10,,,,"
        fun read(line: String) = FitNotesCsv.read(listOf(header, line, line, categoryExample).joinToString("\n").byteInputStream())
        val rows = read(raw)
        assertEquals(read(quoted), rows)
        assertEquals("Жим, узкий, сидя", rows.first().values.exercise)
        assertNotEquals(rows[0].key, rows[1].key)
    }

    @Test fun ambiguousTextBoundariesAndUnrelatedExtraColumnsAreRejected() {
        val examples = listOf(header,
            "2024-01-01,X,Arms,5,kgs,8,,,,",
            "2024-01-01,Y,\"Upper,Arms\",5,kgs,8,,,,")
        for (invalid in listOf("2024-01-02,X,Upper,Arms,5,kgs,8,,,,",
            "2024-01-02,X,Arms,5,kgs,8,,,,one,two")) {
            val error = runCatching { FitNotesCsv.read((examples + invalid).joinToString("\n").byteInputStream()) }.exceptionOrNull()
            assertTrue(error?.message.orEmpty().contains("записи 4"))
        }
    }

    @Test fun olderWeightHeaderAndQuotedNames() {
        val old = "Date,Exercise,Category,Weight (kgs),Reps,Distance,Distance Unit,Time,Comment\n" +
            "2020-01-03,\"Bench, flat\",Chest,72.5,8,,,,"
        val row = FitNotesCsv.read(old.byteInputStream()).single().values
        assertEquals(72500L, row.grams)
        assertEquals("Bench, flat", row.exercise)
    }

    @Test fun versionOneUpgradesWithExistingIdsLoadsAndBodyWeights() = runBlocking {
        val name = "gym-v1-${System.nanoTime()}.db"
        val schemaFile = listOf("schemas", "app/schemas").map { File("$it/ru.rockxi.fff.data.gym.GymDatabase/1.json") }.first { it.isFile }
        val tables = JSONObject(schemaFile.readText()).getJSONObject("database").getJSONArray("entities")
        val helper = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    for (i in 0 until tables.length()) {
                        val table = tables.getJSONObject(i)
                        fun execute(sql: String) = db.execSQL(sql.replace("${'$'}{TABLE_NAME}", table.getString("tableName")))
                        execute(table.getString("createSql"))
                        val indices = table.getJSONArray("indices")
                        for (j in 0 until indices.length()) execute(indices.getJSONObject(j).getString("createSql"))
                    }
                    db.execSQL("INSERT INTO gym_categories VALUES(7,'Спина',0)")
                    db.execSQL("INSERT INTO gym_exercises VALUES(12,7,'Турник',0)")
                    db.execSQL("INSERT INTO gym_workout_days VALUES('2023-01-01',123)")
                    db.execSQL("INSERT INTO gym_sets VALUES(99,12,'2023-01-01',8,'BODY_WEIGHT',NULL,75000,456)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build())
        helper.writableDatabase
        helper.close()
        val db = Room.databaseBuilder(context, GymDatabase::class.java, name).addMigrations(GymDatabase.MIGRATION_1_2).build()
        try {
            val repo = GymRepository(db)
            val old = repo.exerciseHistory(12).single().set
            assertEquals(GymSetEntity(99,12,"2023-01-01",8,GymSetMode.BODY_WEIGHT,bodyWeightGrams = 75000,createdAt = 456), old)
            assertEquals(4, repo.importFitNotes(FitNotesCsv.read(csv.byteInputStream())))
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}

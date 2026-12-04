package ru.rockxi.fff.data.gym

import org.apache.commons.csv.CSVFormat
import java.io.OutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.LocalDate

internal data class FitNotesValues(
    val date: LocalDate, val category: String, val exercise: String,
    val grams: Long?, val reps: Int, val distance: String?, val distanceUnit: String?,
    val duration: String?, val comment: String?,
)

internal data class FitNotesRow(val values: FitNotesValues, val position: Int, val key: String) {
    val date get() = values.date
}

// Keep the original importer’s key encoding so existing imports remain idempotent.
internal class FitNotesKeys {
    private val digest = MessageDigest.getInstance("SHA-256")
    private val occurrences = mutableMapOf<String, Int>()

    fun next(row: FitNotesValues): String = with(row) {
        val identity = listOf(date, category, exercise, grams, reps, distance, distanceUnit, duration, comment)
            .joinToString("") { value -> value?.toString()?.let { "${it.length}:$it" } ?: "-:" }
        val hash = android.util.Base64.encodeToString(digest.digest(identity.toByteArray()), android.util.Base64.NO_WRAP)
        val occurrence = occurrences.getOrDefault(hash, 0)
        occurrences[hash] = occurrence + 1
        "$hash/$occurrence"
    }
}

internal data class GymCsvSet(
    @androidx.room.Embedded val entry: GymSetEntity,
    val category: String,
    val exercise: String,
) {
    fun values() = with(entry) {
        FitNotesValues(LocalDate.parse(localDate), category, exercise, bodyWeightGrams ?: weightGrams,
            repetitions, distance, distanceUnit, duration, FitNotesCsv.exportComment(this))
    }
}

internal object FitNotesCsv {
    // Android workout CSV has a single Weight field. Keep the FFF mode in the optional comment.
    const val bodyMarker = "[FFF:BODY_WEIGHT]"
    const val commentMarker = "[FFF:COMMENT]"

    fun exportComment(entry: GymSetEntity): String? = when {
        entry.mode == GymSetMode.BODY_WEIGHT -> listOfNotNull(bodyMarker, entry.comment).joinToString("\n")
        entry.comment?.startsWith("[FFF:") == true -> "$commentMarker\n${entry.comment}"
        else -> entry.comment
    }

    fun write(rows: List<GymCsvSet>, output: OutputStream) {
        CSVFormat.RFC4180.print(output.bufferedWriter(Charsets.UTF_8)).use { csv ->
            csv.printRecord("Date", "Exercise", "Category", "Weight", "Weight Unit", "Reps", "Distance", "Distance Unit", "Time", "Comment")
            for (record in rows) with(record.values()) {
                val weight = grams?.let { BigDecimal.valueOf(it, 3).stripTrailingZeros().toPlainString() }
                csv.printRecord(date, exercise, category, weight, weight?.let { "kg" },
                    reps.takeIf { it > 0 }, distance, distanceUnit, duration, comment)
            }
        }
    }

    private const val maxBytes = 16 * 1024 * 1024
    private val weightUnits = mapOf(
        "kg" to BigDecimal("1000"), "kgs" to BigDecimal("1000"), "lb" to BigDecimal("453.59237"),
        "lbs" to BigDecimal("453.59237"), "st" to BigDecimal("6350.29318"),
    )
    private val time = Regex("""(?:\d+:)?\d+:[0-5]\d(?:\.\d+)?""")

    fun validTime(value: String) = time.matches(value)

    fun read(input: InputStream): List<FitNotesRow> {
        val reader = object : java.io.FilterInputStream(input) {
            var consumed = 0
            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                val count = super.read(buffer, off, len)
                if (count > 0) consumed += count
                require(consumed <= maxBytes) { "CSV больше 16 МБ. Экспортируйте меньший период." }
                return count
            }
        }.bufferedReader(Charsets.UTF_8)
        reader.mark(1)
        if (reader.read() != '\uFEFF'.code) reader.reset()
        val values = mutableListOf<FitNotesValues?>()
        val pending = mutableMapOf<Int, List<String>>()
        val categories = mutableSetOf<String>()
        val format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build()
        format.parse(reader).use { parser ->
            val names = parser.headerNames.map { it.trim().lowercase() }
            val columns = names.withIndex().associate { it.value to it.index }
            require(columns.keys.containsAll(listOf("date", "category", "exercise", "reps"))) {
                "Выберите CSV тренировок из FitNotes → Settings → Spreadsheet Export."
            }
            for (record in parser) {
                val index = values.size
                require(index < 100_000) { "В файле больше 100 000 подходов." }
                val fields = record.toList()
                if (fields.size > names.size) {
                    pending[index] = fields
                    values.add(null)
                } else {
                    val row = parseValues(fields, columns, index + 2)
                    values.add(row)
                    categories.add(row.category)
                }
            }
            // A well-formed row later in the file may identify the category of an earlier split name.
            for ((index, fields) in pending) {
                val repaired = repairSplitName(fields, names, categories, index + 2)
                values[index] = parseValues(repaired, columns, index + 2)
            }
        }
        require(values.isNotEmpty()) { "В CSV нет записей тренировок." }
        val keys = FitNotesKeys()
        return values.mapIndexed { index, value ->
            val row = requireNotNull(value)
            FitNotesRow(row, index, keys.next(row))
        }
    }

    private fun repairSplitName(fields: List<String>, names: List<String>, categories: Set<String>, line: Int): List<String> {
        val message = "В записи $line лишняя запятая. Заключите название или комментарий с запятой в двойные кавычки."
        require(names.take(6) == listOf("date", "exercise", "category", "weight", "weight unit", "reps")) { message }
        val weightIndex = 3 + fields.size - names.size
        // Only realign the text fields when the shifted load and unit confirm the boundary.
        require(fields[weightIndex].trim().replace(',', '.').toBigDecimalOrNull() != null &&
            fields[weightIndex + 1].trim().lowercase() in weightUnits) { message }
        val textFields = fields.subList(1, weightIndex)
        val maxCategoryLength = categories.maxOfOrNull { it.length } ?: 0
        var category = ""
        var split: Int? = null
        for (i in textFields.lastIndex downTo 1) {
            category = if (i == textFields.lastIndex) textFields[i] else textFields[i] + "," + category
            val name = category.trim()
            if (name.length > maxCategoryLength) break
            if (name in categories) {
                require(split == null) { message }
                split = i
            }
        }
        val boundary = requireNotNull(split) { message }
        return listOf(fields.first(), textFields.take(boundary).joinToString(","),
            textFields.drop(boundary).joinToString(",")) + fields.drop(weightIndex)
    }

    private fun parseValues(fields: List<String>, columns: Map<String, Int>, line: Int): FitNotesValues {
        fun field(name: String): String? =
            columns[name.lowercase()]?.let(fields::getOrNull)?.trim()?.ifBlank { null }
        try {
            val date = LocalDate.parse(requireNotNull(field("Date")))
            require(date.year in 1..9999)
            val exercise = requireNotNull(field("Exercise"))
            val category = field("Category") ?: "Без категории"
            val reps = field("Reps")?.toInt() ?: 0
            require(reps >= 0)
            val kg = field("Weight (kg)") ?: field("Weight (kgs)")
            val lb = field("Weight (lbs)") ?: field("Weight (lb)")
            val weight = kg ?: lb ?: field("Weight")
            val unit = when {
                kg != null -> "kg"
                lb != null -> "lb"
                else -> field("Weight Unit")?.lowercase()
            }
            val grams = weight?.let {
                require(it.length <= 32 && !it.contains('e', ignoreCase = true))
                val value = it.replace(',', '.').toBigDecimal()
                if (value.signum() == 0) 0L else {
                    val factor = requireNotNull(weightUnits[unit]) { "Неизвестная единица веса" }
                    value.multiply(factor).setScale(0, RoundingMode.HALF_UP).longValueExact()
                }
            }
            val legacyDistanceUnit = listOf("km", "mi", "m", "miles").firstOrNull { field("Distance ($it)") != null }
            val distance = field("Distance") ?: legacyDistanceUnit?.let { field("Distance ($it)") }
            distance?.let { require(it.replace(',', '.').toBigDecimal().signum() >= 0) }
            val distanceUnit = field("Distance Unit") ?: legacyDistanceUnit
            val duration = field("Time")
            duration?.let { require(validTime(it)) }
            val comment = field("Comment") ?: field("Notes")
            require(grams != null || reps > 0 || distance != null || duration != null || comment != null)
            return FitNotesValues(date, category, exercise, grams, reps, distance, distanceUnit, duration, comment)
        } catch (e: RuntimeException) {
            throw IllegalArgumentException("Проверьте запись $line: дату, название упражнения, значения и единицы измерения.", e)
        }
    }
}

package ru.rockxi.fff.ui.gym

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.DateTimeFormatter
import java.time.LocalDate
import java.util.Locale
import ru.rockxi.fff.data.gym.*
import ru.rockxi.fff.ui.components.*
import ru.rockxi.fff.ui.theme.FffMetrics

private val GymBg = Color(0xFF06110C); private val GymSurface = Color(0xFF0C2117); private val GymGreen = Color(0xFF65F2AB)
private val GymGold = Color(0xFFFFD76A); private val GymText = Color(0xFFF0FFF7); private val GymMuted = Color(0xFF8CAD9C)
private val GymHistorySurface = Color(0xFF151B18); private val GymHistoryBorder = Color(0xFF38413D); private val GymHistoryText = Color(0xFFBEC7C2)

@Composable internal fun GymScreen(viewModel: GymViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsState(); var calendar by remember { mutableStateOf(false) }; var creatingExercise by remember { mutableStateOf(false) }; var exerciseEditor by remember { mutableStateOf<GymExerciseEntity?>(null) }; var addingSet by remember { mutableStateOf(false) }; var setEditor by remember { mutableStateOf<GymSetEntity?>(null) }; var deletingSetId by remember { mutableStateOf<Long?>(null) }; var deletingExercise by remember { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var showExercisePicker by rememberSaveable { mutableStateOf(false) }
    var metricsDraft by remember { mutableStateOf<GymSetEntity?>(null) }
    val resolver = LocalContext.current.contentResolver
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.readImport { resolver.openInputStream(uri) }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) viewModel.exportCsv { resolver.openOutputStream(uri, "wt") }
    }
    BackHandler(enabled = settings) { if (!state.busy) settings = false }
    var importHelp by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.selectedExercise?.id) {
        if (state.selectedExercise != null) showExercisePicker = false
    }
    BackHandler(enabled = showExercisePicker && state.selectedExercise == null) {
        if (!state.busy) showExercisePicker = false
    }
    BackHandler(enabled = state.selectedExercise != null) {
        if (state.historyVisible) viewModel.closeExerciseHistory() else viewModel.closeExercise()
    }
    Box(Modifier.fillMaxSize().background(GymBg)) {
        if (settings) {
            GymSettingsScreen(!state.busy, back = { settings = false }, importCsv = { importHelp = true },
                exportCsv = { saveCsv.launch("FFF-Gym-${LocalDate.now()}.csv") })
        } else if (state.selectedExercise == null && showExercisePicker) {
            ExercisePickerScreen(state, back = { showExercisePicker = false },
                open = viewModel::openExercise, create = { creatingExercise = true })
        } else if (state.selectedExercise == null) DayScreen(state, onBack, { calendar = true }, { showExercisePicker = true }, viewModel::startWorkoutDay, viewModel::openExercise, viewModel::selectDate, { settings = true })
        else if (state.historyVisible) ExerciseHistoryScreen(state, viewModel::closeExerciseHistory)
        else ExerciseScreen(state, viewModel::closeExercise, {
            val last = state.latestSet
            if (last?.mode == GymSetMode.METRICS) metricsDraft = last.copy(id = 0, localDate = state.date.toString(), importKey = null,
                createdAt = System.currentTimeMillis(), comment = null)
            else addingSet = true
        }, { if (it?.mode == GymSetMode.METRICS) metricsDraft = it else setEditor = it }, { exerciseEditor = state.selectedExercise }, { deletingExercise = true }, { deletingSetId = it }, viewModel::openExerciseHistory, { previous ->
            val copy = previous.copy(id = 0, localDate = state.date.toString(), createdAt = System.currentTimeMillis(), importKey = null)
            if (previous.mode == GymSetMode.METRICS) viewModel.saveMetrics(copy) {}
            else {
                val draft = gymSetDraft(previous, null)
                viewModel.saveSet(null, draft.mode, draft.weight, draft.repetitions, { addingSet = true }) {}
            }
        })
        if (state.busy && state.selectedExercise == null) {
            LinearProgressIndicator(Modifier.align(Alignment.TopCenter).statusBarsPadding().fillMaxWidth(), color = GymGreen)
        }
        if (state.error != null && state.importPreview == null) {
            FffModal("Не удалось выполнить действие", viewModel::clearError) { Text(state.error.orEmpty()) }
        }
    }
    if (importHelp) FffModal("Импорт из FitNotes", { importHelp = false }, "Выбрать CSV", {
        importHelp = false
        filePicker.launch(arrayOf("*/*"))
    }) {
        Text("В FitNotes откройте Settings → Spreadsheet Export. Выберите Workout и сохраните CSV через Save Export.")
    }
    state.importPreview?.let { rows ->
        val stats = remember(rows) { "Дней: ${rows.distinctBy { it.date }.size} · Записей: ${rows.size}" }
        FffModal("Перенести тренировки?", viewModel::cancelImport, if (state.busy) "Переносим…" else "Импортировать",
            viewModel::confirmImport, confirmEnabled = !state.busy, dismissEnabled = !state.busy) {
            Text(stats, fontWeight = FontWeight.Bold)
            Text("Тренировки добавятся в дневник. Уже перенесённые подходы будут пропущены.")
            state.error?.let { Text(it, color = Color(0xFFFF8DA7)) }
        }
    }
    state.importMessage?.let { message ->
        FffModal("Импорт завершён", { settings = false; viewModel.cancelImport() }) { Text(message) }
    }
    state.exportedSets?.let { count ->
        FffModal("CSV сохранён", viewModel::dismissExport) { Text("Экспортировано подходов: $count.") }
    }
    if (calendar) GymCalendar(state, { calendar = false }, viewModel::previousMonth, viewModel::nextMonth, {
        viewModel.selectToday(); calendar = false
    }) { date -> viewModel.selectDate(date); calendar = false }
    if (creatingExercise || exerciseEditor != null) ExerciseModal(state, exerciseEditor, { creatingExercise = false; exerciseEditor = null }) { id, category, name ->
        if (id == null) viewModel.createExercise(category, name) { createdId -> creatingExercise = false; exerciseEditor = null; viewModel.openExercise(createdId) }
        else viewModel.updateExercise(id, category, name) { creatingExercise = false; exerciseEditor = null }
    }
    metricsDraft?.let { draft -> MetricsModal(draft, state.busy, { metricsDraft = null }) { updated ->
        viewModel.saveMetrics(updated) { metricsDraft = null }
    } }
    if (addingSet || setEditor != null) SetModal(setEditor, state.latestSet, state.busy, { addingSet = false; setEditor = null }) { id, mode, weight, reps, invalid, done -> viewModel.saveSet(id, mode, weight, reps, invalid) { done(); addingSet = false; setEditor = null } }
    deletingSetId?.let { id -> FffModal("Удалить подход?", { deletingSetId = null }, if(state.busy) "Удаление…" else "Удалить", { viewModel.deleteSet(id) { deletingSetId = null } }, confirmEnabled=!state.busy, dismissEnabled=!state.busy, destructive = true) { Text("Подход будет удалён безвозвратно.") } }
    if (deletingExercise) state.selectedExercise?.let { exercise -> FffModal("Удалить упражнение?", { deletingExercise=false }, if(state.busy) "Удаление…" else "Удалить", { viewModel.deleteExercise(exercise.id) { deletingExercise=false; viewModel.closeExercise() } }, confirmEnabled=!state.busy, dismissEnabled=!state.busy, destructive=true) { Text("Упражнение и все его подходы будут удалены безвозвратно.") } }
}

@Composable private fun GymSettingsScreen(
    enabled: Boolean, back: () -> Unit, importCsv: () -> Unit, exportCsv: () -> Unit,
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = FffMetrics.pageGutter)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(back, enabled = enabled) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад", tint = GymText) }
            Text("Настройки", color = GymText, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                Text("Данные тренировок", Modifier.padding(bottom = 6.dp), color = GymMuted, fontSize = 13.sp)
                GymSettingsAction("Импорт", "Добавить тренировки из CSV FitNotes", Icons.Rounded.FileOpen, enabled, importCsv)
                HorizontalDivider(color = GymSurface)
                GymSettingsAction("Экспорт", "Сохранить весь дневник в CSV FitNotes", Icons.Rounded.SaveAlt, enabled, exportCsv)
            }
        }
    }
}

@Composable private fun GymSettingsAction(
    title: String, description: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean, action: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = action).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint = GymGreen)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, color = GymText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(description, color = GymMuted, fontSize = 13.sp, lineHeight = 17.sp)
        }
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = GymMuted)
    }
}

// Drag offsets are pixels so the label tracks the finger at every display density.
private class GymDateSwipe {
    var width by mutableIntStateOf(0)
    var offset by mutableFloatStateOf(0f)
        private set
    private var animation: Job? = null

    fun stop() { animation?.cancel() }

    fun dragBy(delta: Float) {
        offset = (offset + delta).coerceIn(-width.toFloat(), width.toFloat())
    }

    fun settle(scope: CoroutineScope, days: Int, onSettled: () -> Unit) {
        stop()
        animation = scope.launch {
            animate(offset, -days * width.toFloat(), animationSpec = tween(180)) { value, _ -> offset = value }
            if (days != 0) onSettled()
        }
    }
}

private val gymWeekday = DateTimeFormatter.ofPattern("EEEE", Locale("ru"))
private val gymFullDate = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru"))

@Composable private fun GymDateLabels(date: LocalDate, today: LocalDate, swipe: GymDateSwipe, modifier: Modifier) {
    Box(modifier.clipToBounds().onSizeChanged { swipe.width = it.width }, contentAlignment = Alignment.Center) {
        for (days in -1..1) {
            val labelDate = remember(date, days) { date.plusDays(days.toLong()) }
            val weekday = remember(labelDate) { labelDate.format(gymWeekday) }
            val label = remember(labelDate) { labelDate.format(gymFullDate) }
            Column(
                Modifier.fillMaxWidth()
                    .offset { IntOffset((swipe.offset + days * swipe.width).roundToInt(), 0) }
                    .then(if (days == 0) Modifier else Modifier.clearAndSetSemantics {}),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(if (labelDate == today) "Сегодня · $weekday" else weekday,
                    color = GymMuted, fontSize = 12.sp, lineHeight = 16.sp)
                Text(label, color = GymText, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable private fun DayScreen(
    s: GymState, back: () -> Unit, calendar: () -> Unit, choose: () -> Unit, start: () -> Unit,
    open: (Long) -> Unit, select: (LocalDate) -> Unit, settings: () -> Unit,
) {
    val enabled = !s.busy
    val swipe = remember(s.date) { GymDateSwipe() }
    val scope = rememberCoroutineScope()
    val onSelect by rememberUpdatedState(select)
    val settle: (Int) -> Unit = { days ->
        swipe.settle(scope, days) { onSelect(s.date.plusDays(days.toLong())) }
    }
    DisposableEffect(swipe) { onDispose { swipe.stop() } }
    LaunchedEffect(s.error) { if (s.error != null) settle(0) }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .pointerInput(s.date, enabled) {
                if (!enabled) return@pointerInput
                val threshold = 48.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { swipe.stop() },
                    onHorizontalDrag = { _, delta -> swipe.dragBy(delta) },
                    onDragCancel = { settle(0) },
                    onDragEnd = {
                        settle(when {
                            swipe.offset >= threshold -> -1
                            swipe.offset <= -threshold -> 1
                            else -> 0
                        })
                    },
                )
            }
            .padding(horizontal = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад", Modifier.size(20.dp), tint = GymText) }
            Text("Дневник", Modifier.weight(1f), color = GymText, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
            IconButton(settings, enabled = enabled) {
                Icon(Icons.Rounded.Settings, "Настройки", Modifier.size(20.dp), tint = GymGreen)
            }
        }
        Surface(color = GymSurface, shape = RoundedCornerShape(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ settle(-1) }, enabled = enabled) {
                    Icon(Icons.Rounded.ChevronLeft, "Предыдущий день", Modifier.size(18.dp), tint = GymText)
                }
                Row(
                    Modifier.weight(1f).clickable(enabled = enabled, onClickLabel = "Открыть календарь", onClick = calendar)
                        .heightIn(min = 48.dp).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    GymDateLabels(s.date, s.today, swipe, Modifier.weight(1f, fill = false).widthIn(max = 164.dp).fillMaxWidth())
                    Icon(Icons.Rounded.CalendarMonth, "Календарь тренировок",
                        Modifier.padding(top = 16.dp).size(14.dp), tint = GymGreen)
                }
                IconButton({ settle(1) }, enabled = enabled) {
                    Icon(Icons.Rounded.ChevronRight, "Следующий день", Modifier.size(18.dp), tint = GymText)
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 10.dp)) {
            if (s.summary.isEmpty()) item {
                val started = s.monthActivity.any { it.localDate == s.date.toString() }
                Text(if (started) "Тренировка начата" else "Пока нет упражнений", color = GymText, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
                Text("Добавьте упражнение, чтобы записать первый подход.", color = GymMuted, fontSize = 14.sp, lineHeight = 18.sp)
                if (!started) TextButton(start, enabled = enabled) { Text("Отметить день тренировки", color = GymGreen, fontSize = 13.sp) }
            }
            items(s.summary, key = { it.exerciseId }) { exercise ->
                Column(Modifier.fillMaxWidth().clickable(enabled = enabled) { open(exercise.exerciseId) }.heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(exercise.exerciseName, color = GymText, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text("${exercise.categoryName} · Подходов: ${exercise.setCount}", color = GymMuted, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = GymGreen)
                    }
                    val sets = s.daySets[exercise.exerciseId].orEmpty()
                    sets.take(3).forEachIndexed { index, set ->
                        Row(Modifier.padding(top = 4.dp)) {
                            Text((index + 1).toString(), Modifier.width(24.dp), color = GymMuted, fontSize = 13.sp, lineHeight = 18.sp)
                            Text(setSummary(set), color = GymText, fontSize = 14.sp, lineHeight = 18.sp)
                        }
                    }
                    if (sets.size > 3) Text("Ещё ${sets.size - 3}", color = GymMuted, fontSize = 12.sp, lineHeight = 16.sp)
                }
                HorizontalDivider(color = GymSurface)
            }
        }
        Button(choose, Modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 48.dp), enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = GymGreen, contentColor = GymBg)) {
            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Добавить упражнение", fontSize = 13.sp)
        }
    }
}

private fun setSummary(set: GymSetEntity) = if (set.mode == GymSetMode.METRICS) setWeightLabel(set)
    else "${setWeightLabel(set)} × ${set.repetitions}"

@Composable private fun GymCalendar(s: GymState, dismiss: () -> Unit, previous: () -> Unit, next: () -> Unit, today: () -> Unit, select: (LocalDate) -> Unit) {
    val activity = s.monthActivity.associateBy { it.localDate }
    FffModal("Календарь тренировок", dismiss, dismissEnabled = !s.busy) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(previous, enabled=!s.busy) { Icon(Icons.Rounded.ChevronLeft, "Предыдущий месяц", tint=GymGreen) }
            Text(formatGymMonth(s.month), Modifier.weight(1f), color=GymText, fontWeight=FontWeight.Bold, textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            IconButton(next, enabled=!s.busy) { Icon(Icons.Rounded.ChevronRight, "Следующий месяц", tint=GymGreen) }
        }
        Row(Modifier.fillMaxWidth()) { listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEach { Text(it, Modifier.weight(1f), color=GymMuted, fontSize=12.sp, textAlign=androidx.compose.ui.text.style.TextAlign.Center) } }
        gymCalendarGrid(s.month).chunked(7).forEach { week -> Row(Modifier.fillMaxWidth()) { week.forEach { cell ->
            val date=cell.date; val stats=date?.let { activity[it.toString()] }; val selected=date==s.date
            Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp).background(if(selected) Color(0xFF174D35) else Color.Transparent, RoundedCornerShape(10.dp)).clickable(enabled=date!=null && !s.busy) { date?.let(select) }, contentAlignment=Alignment.Center) {
                if(date!=null) Column(horizontalAlignment=Alignment.CenterHorizontally) { Text(date.dayOfMonth.toString(), color=if(date==s.today) GymGreen else GymText, fontWeight=if(selected) FontWeight.Bold else FontWeight.Normal); if(stats!=null) { Box(Modifier.size(5.dp).background(GymGreen, RoundedCornerShape(50))); Text("${stats.setCount}п", color=GymMuted, fontSize=8.sp) } }
            }
        } } }
        val trained=s.monthActivity.count { it.setCount>0 }; val sets=s.monthActivity.sumOf { it.setCount }; val reps=s.monthActivity.sumOf { it.totalRepetitions }
        Text("${s.monthActivity.size} дней · $trained с подходами · $sets подходов · $reps повторов", color=GymMuted, fontSize=12.sp)
        OutlinedButton(today, Modifier.fillMaxWidth(), enabled=!s.busy, border=BorderStroke(1.dp,GymGreen)) { Icon(Icons.Rounded.Today,null,tint=GymGreen); Spacer(Modifier.width(6.dp)); Text("Сегодня",color=GymGreen) }
    }
}

@Composable private fun ExerciseScreen(s: GymState, back: () -> Unit, addSet: () -> Unit, editSet: (GymSetEntity?) -> Unit, editExercise: () -> Unit, deleteExercise: () -> Unit, delete: (Long) -> Unit, openHistory: () -> Unit, repeatSet: (GymSetEntity) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = FffMetrics.pageGutter), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Row(verticalAlignment = Alignment.CenterVertically) { IconButton(back, enabled=!s.busy) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "К списку", tint = GymText) }; Column(Modifier.weight(1f)) { Text(s.selectedExercise!!.name, color = GymText, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text("${s.categories.firstOrNull { it.id == s.selectedExercise.categoryId }?.name.orEmpty()} · ${formatGymDay(s.date, s.today)}", color = GymMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }; IconButton(editExercise, enabled=!s.busy) { Icon(Icons.Rounded.Edit, "Редактировать упражнение", tint = GymGreen) }; IconButton(deleteExercise, enabled=!s.busy) { Icon(Icons.Rounded.DeleteForever, "Удалить упражнение", tint=Color(0xFFFF8DA7)) } } }
        item { Button(addSet, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled=!s.busy, colors = ButtonDefaults.buttonColors(containerColor = GymGreen, contentColor = GymBg)) { Icon(Icons.Rounded.Add, null); Text("Добавить подход") } }
        val previous = s.sets.lastOrNull()?.set ?: s.previousSets.firstOrNull()?.set
        if (previous != null) item {
            OutlinedButton({ repeatSet(previous) }, Modifier.fillMaxWidth(), enabled = !s.busy) {
                Icon(Icons.Rounded.Replay, null, tint = GymGreen)
                Spacer(Modifier.width(6.dp))
                Text("Повторить · ${setSummary(previous)}", color = GymGreen)
            }
        }
        if (s.sets.isEmpty()) item { Text(if (s.date == s.today) "Сегодня подходов пока нет" else "На эту дату подходов пока нет", color = GymMuted) }
        else items(s.sets, key = { "current-${it.set.id}" }) { item -> SetCard(item, !s.busy, { editSet(item.set) }, { delete(item.set.id) }) }
        item { PreviousSetsPreview(s.previousSets, s.latestSet != null, openHistory) }
    }
}
@Composable private fun SetCard(item: GymSetWithRecord, enabled: Boolean, edit: () -> Unit, delete: () -> Unit) {
    val set = item.set
    val tint = if (item.isAllTimeRecord) GymGold else GymText
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(setSummary(set), color = tint, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            if (item.isAllTimeRecord) Text("Личный рекорд", color = GymGold, fontSize = 12.sp)
            set.comment?.let { Text(it, color = GymMuted) }
        }
        IconButton(edit, enabled = enabled) { Icon(Icons.Rounded.Edit, "Изменить подход", tint = GymMuted) }
        IconButton(delete, enabled = enabled) { Icon(Icons.Rounded.Delete, "Удалить подход", tint = GymMuted) }
    }
    HorizontalDivider(color = GymSurface)
}

internal const val GYM_HISTORY_PREVIEW_LIMIT = 6
internal fun previewGymPreviousSets(sets: List<GymSetWithRecord>): List<GymSetWithRecord> = sets.take(GYM_HISTORY_PREVIEW_LIMIT)
internal data class GymHistoryGroup(val date: LocalDate, val sets: List<GymSetWithRecord>)
internal fun groupGymHistorySets(sets: List<GymSetWithRecord>): List<GymHistoryGroup> =
    sets.groupBy { LocalDate.parse(it.set.localDate) }
        .map { (date, entries) -> GymHistoryGroup(date, entries) }
        .sortedByDescending { it.date }

@Composable private fun PreviousSetsPreview(sets: List<GymSetWithRecord>, hasHistory: Boolean, openHistory: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = GymHistorySurface, border = BorderStroke(1.dp, GymHistoryBorder)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Предыдущие подходы", color = GymHistoryText, fontWeight = FontWeight.Bold); Text("Последние результаты для ориентира", color = GymMuted, fontSize = 12.sp) }
                TextButton(openHistory, Modifier.heightIn(min = 48.dp), enabled = hasHistory) { Text("Вся история", color = if (hasHistory) GymGreen else GymMuted) }
            }
            if (sets.isEmpty()) Text("Предыдущих подходов ещё нет", color = GymMuted)
            else previewGymPreviousSets(sets).forEach { HistoricalSetRow(it, showDate = true) }
        }
    }
}

@Composable private fun ExerciseHistoryScreen(s: GymState, back: () -> Unit) {
    val groups = remember(s.historySets) { groupGymHistorySets(s.historySets) }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = FffMetrics.pageGutter), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(FffMetrics.itemGap)) {
        item { Row(verticalAlignment = Alignment.CenterVertically) { IconButton(back, enabled = !s.busy) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Вернуться к упражнению", tint = GymText) }; Column(Modifier.weight(1f)) { Text("История подходов", color = GymText, fontSize = 23.sp, fontWeight = FontWeight.Bold); Text(s.selectedExercise?.name.orEmpty(), color = GymMuted) } } }
        if (groups.isEmpty()) item { Text("История пока пуста", color = GymMuted) }
        groups.forEach { group ->
            item(key = "date-${group.date}") { Text(group.date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), color = GymHistoryText, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
            items(group.sets, key = { "history-${it.set.id}" }) { HistoricalSetRow(it, showDate = false) }
        }
    }
}

@Composable private fun HistoricalSetRow(item: GymSetWithRecord, showDate: Boolean) {
    val date = remember(item.set.localDate) { LocalDate.parse(item.set.localDate).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) }
    Surface(Modifier.fillMaxWidth().semantics { contentDescription = "Исторический подход${if (showDate) " от $date" else ""}" }, shape = RoundedCornerShape(14.dp), color = GymHistorySurface, border = BorderStroke(1.dp, GymHistoryBorder)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(setSummary(item.set), color = GymHistoryText, fontWeight = FontWeight.SemiBold)
                if (item.isAllTimeRecord) Text("Рекорд", color = GymMuted, fontSize = 13.sp)
                item.set.comment?.let { Text(it, color = GymMuted) } }
            if (showDate) Text(date, color = GymMuted, fontSize = 12.sp)
        }
    }
}

@Composable private fun ExercisePickerScreen(
    state: GymState, back: () -> Unit, open: (Long) -> Unit, create: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val groups = remember(state.exercises, query) {
        state.exercises.filter { it.name.contains(query.trim(), ignoreCase = true) }.groupBy { it.categoryId }
    }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
            .padding(horizontal = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back, enabled = !state.busy) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад", Modifier.size(20.dp), tint = GymText)
            }
            Text("Упражнения", Modifier.weight(1f), color = GymText, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            TextButton(create, enabled = !state.busy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Создать", fontSize = 13.sp)
            }
        }
        BasicTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Поиск по названию" },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = GymText),
            cursorBrush = SolidColor(GymGreen),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { input ->
                Row(
                    Modifier.fillMaxWidth().background(GymSurface, RoundedCornerShape(12.dp))
                        .heightIn(min = 48.dp).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), tint = GymMuted)
                    Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        if (query.isEmpty()) Text("Поиск по названию", color = GymMuted, fontSize = 14.sp)
                        input()
                    }
                    if (query.isNotEmpty()) IconButton({ query = "" }) {
                        Icon(Icons.Rounded.Close, "Очистить поиск", Modifier.size(16.dp), tint = GymMuted)
                    }
                }
            },
        )
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(vertical = 6.dp)) {
            if (groups.isEmpty() && !state.busy) item {
                Text(
                    if (query.isBlank()) "Создайте первое упражнение" else "Упражнений не найдено",
                    Modifier.padding(12.dp), color = GymMuted, fontSize = 14.sp,
                )
            }
            state.categories.forEach { category ->
                val exercises = groups[category.id] ?: return@forEach
                item(key = "category-${category.id}") {
                    Text(category.name, Modifier.padding(start = 8.dp, top = 10.dp, bottom = 2.dp),
                        fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = GymGreen)
                }
                items(exercises, key = { it.id }) { exercise ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !state.busy) { focus.clearFocus(); open(exercise.id) }
                            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(exercise.name, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 18.sp, color = GymText)
                        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = GymMuted)
                    }
                    HorizontalDivider(color = GymSurface)
                }
            }
        }
    }
}

@Composable private fun ExerciseModal(s: GymState, current: GymExerciseEntity?, dismiss: () -> Unit, save: (Long?, Long, String) -> Unit) { var name by remember(current) { mutableStateOf(current?.name.orEmpty()) }; var category by remember(current, s.categories) { mutableStateOf(current?.categoryId ?: s.categories.firstOrNull()?.id ?: 0) }; var error by remember { mutableStateOf<String?>(null) }; FffModal(if(current==null) "Новое упражнение" else "Упражнение", dismiss, if(s.busy) "Сохранение…" else "Сохранить", { if(name.isBlank()) error="Введите название" else save(current?.id, category, name.trim()) }, confirmEnabled = category != 0L && !s.busy, dismissEnabled=!s.busy) { FffTextInput("Название", name, { name=it; error=null }, error=error); Spacer(Modifier.height(10.dp)); Text("Категория"); s.categories.forEach { FffChoiceRow(category==it.id, { if(!s.busy) category=it.id }, it.name) } } }
@Composable private fun SetModal(current: GymSetEntity?, latest: GymSetEntity?, busy:Boolean, dismiss: () -> Unit, save: (Long?, GymSetMode, String, String, (SetValidation)->Unit, ()->Unit)->Unit) { val defaults = gymSetDraft(current, latest); var mode by remember(current, latest) { mutableStateOf(defaults.mode) }; var weight by remember(current, latest) { mutableStateOf(defaults.weight) }; var reps by remember(current, latest) { mutableStateOf(defaults.repetitions) }; var validation by remember(current, latest) { mutableStateOf(SetValidation()) }; FffModal(if(current==null) "Новый подход" else "Изменить подход", dismiss, if(busy) "Сохранение…" else "Сохранить", { save(current?.id, mode, weight, reps, { validation=it }, {}) }, confirmEnabled=!busy, dismissEnabled=!busy) { FffChoiceRow(mode==GymSetMode.EXTERNAL_WEIGHT, { if(!busy) mode=GymSetMode.EXTERNAL_WEIGHT }, "Вес снаряда"); FffChoiceRow(mode==GymSetMode.BODY_WEIGHT, { if(!busy) mode=GymSetMode.BODY_WEIGHT }, "Собственный вес", supportingText="Укажите фактический вес тела"); Spacer(Modifier.height(8.dp)); FffTextInput(if(mode==GymSetMode.BODY_WEIGHT) "Собственный вес, кг" else "Вес, кг", weight, { if(!busy) { weight=it; validation=validation.copy(weightError=null) } }, kind=FffInputKind.MONEY, error=validation.weightError); FffTextInput("Повторения", reps, { if(!busy) { reps=it; validation=validation.copy(repetitionsError=null) } }, kind=FffInputKind.MONEY, error=validation.repetitionsError) } }


@Composable private fun MetricsModal(
    draft: GymSetEntity, busy: Boolean, dismiss: () -> Unit, save: (GymSetEntity) -> Unit,
) {
    var distance by remember(draft) { mutableStateOf(draft.distance.orEmpty()) }
    var unit by remember(draft) { mutableStateOf(draft.distanceUnit.orEmpty()) }
    var duration by remember(draft) { mutableStateOf(draft.duration.orEmpty()) }
    var reps by remember(draft) { mutableStateOf(draft.repetitions.takeIf { it > 0 }?.toString().orEmpty()) }
    var weight by remember(draft) { mutableStateOf(draft.weightGrams?.let { formatWeight(it).removeSuffix(" кг") }.orEmpty()) }
    var comment by remember(draft) { mutableStateOf(draft.comment.orEmpty()) }
    var error by remember(draft) { mutableStateOf<String?>(null) }
    FffModal(if (draft.id == 0L) "Новый подход" else "Изменить подход", dismiss, "Сохранить", {
        val count = if (reps.isBlank()) 0 else reps.toIntOrNull()
        val grams = try {
            weight.replace(',', '.').toBigDecimalOrNull()?.movePointRight(3)?.longValueExact()
        } catch (_: ArithmeticException) { null }
        val dist = distance.replace(',', '.').toBigDecimalOrNull()
        error = when {
            count == null || count < 0 -> "Введите целое число повторений"
            weight.isNotBlank() && grams == null -> "Проверьте вес в килограммах"
            distance.isNotBlank() && (dist == null || dist.signum() < 0) -> "Проверьте дистанцию"
            duration.isNotBlank() && !FitNotesCsv.validTime(duration.trim()) -> "Введите время в формате мин:сек или ч:мин:сек"
            listOf(reps, weight, duration, distance, comment).all { it.isBlank() } -> "Запишите результат подхода"
            else -> null
        }
        if (error == null) save(draft.copy(repetitions = count ?: 0, weightGrams = grams,
            distance = distance.trim().ifBlank { null }, distanceUnit = unit.trim().ifBlank { null },
            duration = duration.trim().ifBlank { null }, comment = comment.trim().ifBlank { null }))
    }, confirmEnabled = !busy, dismissEnabled = !busy) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FffTextInput("Дистанция", distance, { distance = it }, Modifier.weight(1f), kind = FffInputKind.MONEY)
                FffTextInput("Единица", unit, { unit = it }, Modifier.weight(1f))
            }
            FffTextInput("Время", duration, { duration = it }, supportingText = "Мин:сек или ч:мин:сек")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FffTextInput("Вес, кг", weight, { weight = it }, Modifier.weight(1f), kind = FffInputKind.MONEY)
                FffTextInput("Повторы", reps, { reps = it }, Modifier.weight(1f), kind = FffInputKind.MONEY)
            }
            FffTextInput("Комментарий", comment, { comment = it }, singleLine = false)
            error?.let { Text(it, color = Color(0xFFFF8DA7)) }
        }
    }
}

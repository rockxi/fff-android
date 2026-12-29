package ru.rockxi.fff.ui.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.delay
import ru.rockxi.fff.data.finance.*
import ru.rockxi.fff.ui.components.*
import ru.rockxi.fff.ui.theme.*
import java.math.BigDecimal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import java.time.format.DateTimeFormatter

private enum class FinanceTab(val title: String) { OVERVIEW("Обзор"), BUDGETS("Бюджеты"), OPERATIONS("Операции"), ANALYTICS("Аналитика"), MANAGE("Ещё") }
private enum class DialogKind { ENTRY, ACCOUNT, CATEGORY, BUDGET, ALLOCATION }
private data class DeleteRequest(val title: String, val detail: String, val action: () -> Unit)

internal fun shouldCloseBudgetDetailsOnBack(isBudgetsTab: Boolean, selectedBudgetId: Long?): Boolean =
    isBudgetsTab && selectedBudgetId != null

@Composable
fun FinanceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val model: FinanceViewModel = viewModel(factory = FinanceViewModel.factory(RepositoryFinanceStore(FinanceRepository(FinanceDatabase.get(context)))))
    val state by model.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(FinanceTab.OVERVIEW) }
    var dialog by remember { mutableStateOf<DialogKind?>(null) }
    var selectedBudgetId by remember { mutableStateOf<Long?>(null) }
    var deleteRequest by remember { mutableStateOf<DeleteRequest?>(null) }
    var editingAccount by remember { mutableStateOf<AccountEntity?>(null) }
    var editingCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var editingEntry by remember { mutableStateOf<LedgerEntryEntity?>(null) }
    // Do not save a transient document grant across Activity recreation. If the
    // screen is recreated, the user selects the backup again instead of leaving
    // an invalid URI in saved state.
    var pendingRestoreUri by remember { mutableStateOf<String?>(null) }
    var backupPickerInFlight by remember { mutableStateOf(false) }
    val resolver = context.applicationContext.contentResolver
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        backupPickerInFlight = false
        if (uri != null) model.createBackup(openOutput = { resolver.openOutputStream(uri) })
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        backupPickerInFlight = false
        pendingRestoreUri = uri?.toString()
    }
    fun openDialog(kind: DialogKind) { model.clearError(); dialog = kind }
    fun closeDialog() { model.clearError(); dialog = null }
    BackHandler(enabled = shouldCloseBudgetDetailsOnBack(tab == FinanceTab.BUDGETS, selectedBudgetId)) {
        selectedBudgetId = null
    }

    Scaffold(
        containerColor = FffBackground,
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") }
                if (tab == FinanceTab.OPERATIONS || tab == FinanceTab.ANALYTICS) {
                    AccountFilter(state, model::selectAccounts)
                }
            }
        },
        floatingActionButton = {
            if (availableEntryKinds(state).isNotEmpty()) ExtendedFloatingActionButton(
                text = { Text("Операция") }, icon = { Icon(Icons.Rounded.Add, null) },
                onClick = { openDialog(DialogKind.ENTRY) }, containerColor = FffMint, contentColor = Color(0xFF07100D),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0B0F14)) {
                FinanceTab.entries.forEach { item ->
                    val icon = when(item) { FinanceTab.OVERVIEW -> Icons.Rounded.AccountBalanceWallet; FinanceTab.BUDGETS -> Icons.Rounded.Savings; FinanceTab.OPERATIONS -> Icons.AutoMirrored.Rounded.ReceiptLong; FinanceTab.ANALYTICS -> Icons.Rounded.PieChart; FinanceTab.MANAGE -> Icons.Rounded.Tune }
                    NavigationBarItem(selected = tab == item, onClick = {
                        if (tab != item) selectedBudgetId = null
                        tab = item
                    }, icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp)) }, label = {
                        Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    }, alwaysShowLabel = true)
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = FffMint)
                else -> AnimatedContent(tab, transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) }, label = "finance-tab") { selected -> when(selected) {
                    FinanceTab.OVERVIEW -> Overview(state, onAdd = ::openDialog)
                    FinanceTab.BUDGETS -> if (selectedBudgetId == null) Budgets(state, model::changeMonth, ::openDialog) { selectedBudgetId = it } else BudgetDetails(state, selectedBudgetId!!, { selectedBudgetId = null }, { editingEntry = it }) { entry -> deleteRequest = DeleteRequest("Удалить операцию?", "Баланс счетов будет пересчитан. Отменить это действие нельзя.") { model.deleteEntry(entry.id) } }
                    FinanceTab.OPERATIONS -> Operations(state, { editingEntry = it }) { entry -> deleteRequest = DeleteRequest("Удалить операцию?", "Баланс счетов будет пересчитан. Отменить это действие нельзя.") { model.deleteEntry(entry.id) } }
                    FinanceTab.ANALYTICS -> FinanceAnalyticsDashboard(
                        state = state,
                        onPreset = model::selectAnalyticsPreset,
                        onCustom = model::selectAnalyticsRange,
                        onExport = { format ->
                            model.exportAnalytics(format) { document ->
                                if (document != null) shareFinanceReport(context, format, document)
                            }
                        },
                    )
                    FinanceTab.MANAGE -> Management(
                        state, ::openDialog,
                        archiveAccount = model::archiveAccount,
                        archiveCategory = model::archiveCategory,
                        archiveBudget = model::archiveBudget,
                        requestAccountDelete = { entity -> deleteRequest = DeleteRequest("Удалить счёт «${entity.name}»?", "Удалить можно только архивный счёт без операций.") { model.deleteAccount(entity.id) } },
                        requestCategoryDelete = { entity -> deleteRequest = DeleteRequest("Удалить категорию «${entity.name}»?", "Удалить можно только архивную категорию без операций.") { model.deleteCategory(entity.id) } },
                        editAccount = { model.clearError(); editingAccount = it },
                        editCategory = { entity -> model.clearError(); editingCategory = entity },
                        requestBudgetDelete = { entity -> deleteRequest = DeleteRequest("Удалить бюджет «${entity.name}»?", "Удалить можно только архивный бюджет без категорий.") { model.deleteBudget(entity.id) } },
                        backupWorking = state.backupBusy || backupPickerInFlight,
                        exportBackup = {
                            if (!state.backupBusy && !backupPickerInFlight) {
                                backupPickerInFlight = true
                                exportLauncher.launch("fff-finance-${java.time.LocalDate.now()}.json")
                            }
                        },
                        importBackup = {
                            if (!state.backupBusy && !backupPickerInFlight) {
                                backupPickerInFlight = true
                                importLauncher.launch(arrayOf("application/json", "text/plain"))
                            }
                        },
                    )
                } }
            }
            if (dialog == null) {
                state.error?.let { ErrorBanner(it, Modifier.align(Alignment.TopCenter)) }
                if (state.error == null) state.notice?.let { NoticeBanner(it, Modifier.align(Alignment.TopCenter)) }
            }
        }
    }
    when(dialog) {
        DialogKind.ACCOUNT -> AccountDialog(state.error, ::closeDialog) { name, currency, balance, digits -> model.createAccount(name, currency, balance, digits) { if (it) closeDialog() } }
        DialogKind.CATEGORY -> CategoryDialog(state, ::closeDialog) { name, kind, budget, emoji, debit -> model.createCategory(name, kind, budget, emoji, debit) { if (it) closeDialog() } }
        DialogKind.BUDGET -> BudgetDialog(state.error, ::closeDialog) { name, currency -> model.createBudget(name, currency) { if (it) closeDialog() } }
        DialogKind.ALLOCATION -> AllocationDialog(state, ::closeDialog) { budget, amount -> model.setAllocation(budget, amount) { if (it) closeDialog() } }
        DialogKind.ENTRY -> EntryDialog(state, ::closeDialog) { kind, amount, account, category, target, note, rate, complete ->
            model.addEntry(kind, amount, account, category, target, note, rate) { success ->
                complete(success)
                if (success) closeDialog()
            }
        }
        null -> Unit
    }
    deleteRequest?.let { request ->
        FffModal(request.title, { deleteRequest = null }, "Удалить", {
            deleteRequest = null
            request.action()
        }, destructive = true) { Text(request.detail, color = FffMuted, fontSize = 13.sp, lineHeight = 19.sp) }
    }
    pendingRestoreUri?.let { uriText ->
        FffModal(
            title = "Восстановить резервную копию?",
            onDismiss = { pendingRestoreUri = null },
            confirmText = "Заменить данные",
            onConfirm = {
                pendingRestoreUri = null
                model.restoreBackup(openInput = { resolver.openInputStream(android.net.Uri.parse(uriText)) })
            },
            confirmEnabled = !state.backupBusy,
            dismissEnabled = !state.backupBusy,
            destructive = true,
        ) {
            Text("Все текущие данные Finance будут заменены содержимым выбранной копии. Операцию нельзя отменить.", color = FffMuted, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
    editingAccount?.let { account ->
        var digits by remember(account.id) { mutableStateOf(account.decimals) }
        FormDialog("Точность счёта", state.error, { editingAccount = null }, {
            model.setDecimals(account.id, digits) { if (it) editingAccount = null }
        }) {
            Text("${account.name} · ${account.currency}")
            PrecisionPicker(digits) { digits = it }
        }
    }
    editingCategory?.let { category ->
        EditCategoryDialog(state, category, { model.clearError(); editingCategory = null }) { name, budget, emoji, debit ->
            model.updateCategory(category.id, name, budget, emoji, debit) { if (it) { model.clearError(); editingCategory = null } }
        }
    }
    editingEntry?.let { entry ->
        EditEntryDialog(state, entry, { model.clearError(); editingEntry = null }) { kind, amount, account, category, target, note, occurredAt, rate ->
            model.updateEntry(entry, kind, amount, account, category, target, note, occurredAt, rate) { if (it) { model.clearError(); editingEntry = null } }
        }
    }
}

@Composable private fun Budgets(state: FinanceUiState, changeMonth: (Long) -> Unit, onAdd: (DialogKind) -> Unit, onBudget: (Long) -> Unit) = LazyColumn(
    Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 10.dp, 14.dp, 92.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick={changeMonth(-1)}) { Icon(Icons.Rounded.ChevronLeft,"Предыдущий месяц") }
        Text(state.selectedMonth.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru"))).replaceFirstChar { it.uppercase() }, Modifier.weight(1f), textAlign=androidx.compose.ui.text.style.TextAlign.Center, fontWeight=FontWeight.Bold)
        IconButton(onClick={changeMonth(1)}) { Icon(Icons.Rounded.ChevronRight,"Следующий месяц") }
    } }
    item { Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton({onAdd(DialogKind.BUDGET)}, Modifier.weight(1f)) { Text("Новый", maxLines=1) }
        Button({onAdd(DialogKind.ALLOCATION)}, Modifier.weight(1f)) { Text("Распределить", maxLines=1) }
    } }
    items(state.budgetStatuses, key={ financeItemKey("budget", it.budget.id) }) { status -> BudgetCard(status) { onBudget(status.budget.id) } }
}

@Composable private fun BudgetDetails(state: FinanceUiState, budgetId: Long, onBack: () -> Unit, edit: (LedgerEntryEntity) -> Unit, requestDelete: (LedgerEntryEntity) -> Unit) {
    val budget = state.allBudgets.firstOrNull { it.id == budgetId } ?: return
    val status = state.budgetStatuses.firstOrNull { it.budget.id == budgetId }
    val breakdown = remember(budgetId, state.selectedMonth, state.allCategories, state.entries) {
        budgetBreakdown(budgetId, state.selectedMonth, state.allCategories, state.entries)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 8.dp, 14.dp, 92.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "budget-detail:header") { Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "К бюджетам") }; Column { Text(budget.name, fontSize = 22.sp, fontWeight = FontWeight.Bold); Text(state.selectedMonth.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru"))), color = FffMuted) } } }
        if (status != null) item(key = "budget-detail:status") { BudgetCard(status, {}) }
        item(key = "budget-detail:categories-heading") { SectionTitle("По категориям") }
        if (breakdown.categories.isEmpty()) item(key = "budget-detail:categories-empty") { EmptyText("В этом месяце расходов пока нет") }
        items(breakdown.categories, key = { financeItemKey("budget-category", it.category.id) }) { item ->
            Row(Modifier.fillMaxWidth().background(FffSurface, RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item.category.emoji, fontSize = 28.sp)
                Text(item.category.name, Modifier.padding(start = 12.dp).weight(1f))
                Text(formatMoney(item.amountMinor, budget.currency), color = Color(0xFFFF7C9B), fontWeight = FontWeight.Bold)
            }
        }
        item(key = "budget-detail:operations-heading") { SectionTitle("Операции") }
        items(breakdown.entries, key = { financeItemKey("budget-entry", it.id) }) { entry -> EntryRow(entry, state, { edit(entry) }, { requestDelete(entry) }) }
    }
}

@Composable private fun BudgetCard(status: BudgetStatus, onClick: () -> Unit) {
    val ratio = if(status.allocatedMinor <= 0) if(status.spentMinor > 0) 1f else 0f else (status.spentMinor.toDouble()/status.allocatedMinor).coerceIn(0.0,1.0).toFloat()
    val overspent = status.remainingMinor < 0
    Column(Modifier.fillMaxWidth().background(FffSurface,RoundedCornerShape(16.dp)).border(1.dp,if(overspent) Color(0xFFFF7C9B) else FffLine,RoundedCornerShape(16.dp)).clickable(onClick=onClick).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth()) { Text(status.budget.name,Modifier.weight(1f),fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis);Text(status.budget.currency,color=FffMuted,fontSize=11.sp) }
        LinearProgressIndicator(progress={ratio},Modifier.fillMaxWidth(),color=if(overspent) Color(0xFFFF7C9B) else FffMint,trackColor=FffLine)
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text("Выделено ${formatMoney(status.allocatedMinor,status.budget.currency)}",Modifier.fillMaxWidth(),fontSize=11.sp,color=FffMuted,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text("Потрачено ${formatMoney(status.spentMinor,status.budget.currency)}",Modifier.fillMaxWidth(),fontSize=11.sp,color=FffMuted,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Text((if(overspent) "Перерасход " else "Осталось ")+formatMoney(kotlin.math.abs(status.remainingMinor),status.budget.currency),color=if(overspent) Color(0xFFFF7C9B) else FffMint,fontWeight=FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun Overview(state: FinanceUiState, onAdd: (DialogKind) -> Unit) = LazyColumn(
    Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 14.dp, 14.dp, 92.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    item {
        if (state.accounts.isEmpty()) EmptyCard("Пока нет счетов", "Создайте первый локальный счёт, чтобы добавлять операции.", "Создать счёт") { onAdd(DialogKind.ACCOUNT) }
        else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val activeCurrencies = state.accounts.map { it.currency }.toSet()
            state.currencySummaries.filter { it.currency in activeCurrencies }.forEach { MetricCard("БАЛАНС · ${it.currency}", formatMoney(it.balanceMinor, it.currency, state.allAccounts.precision(it.currency)), FffViolet) }
        }
    }
    if (state.accounts.isNotEmpty()) {
        item { SectionTitle("Счета") }
        items(state.accounts, key = { financeItemKey("overview-account", it.id) }) { AccountCard(it) }
        item { SectionTitle("Последние операции") }
        if (state.entries.isEmpty()) item { EmptyText("Операций пока нет") }
        items(state.entries.take(5), key = { financeItemKey("overview-entry", it.id) }) { EntryRow(it, state) }
    }
}

@Composable private fun Operations(state: FinanceUiState, onEdit: (LedgerEntryEntity) -> Unit, onDelete: (LedgerEntryEntity) -> Unit) {
    val zone = remember { java.time.ZoneId.systemDefault() }
    var today by remember(zone) { mutableStateOf(java.time.LocalDate.now(zone)) }
    LaunchedEffect(zone) {
        while (true) {
            delay(30_000)
            today = java.time.LocalDate.now(zone)
        }
    }
    val ids = state.selectedAccountIds
    val visibleAccounts = state.allAccounts.filter { ids == null || it.id in ids }
    val timeline = remember(state.entries, state.allAccounts, ids, today, zone) {
        operationsTimeline(state.entries.forAccounts(ids), state.allAccounts.filter { ids == null || it.id in ids }, zone, today)
    }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 14.dp, 14.dp, 92.dp), verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        item(key = "operations-today-title") { SectionTitle("Сегодня") }
        if (timeline.todayExpenseMinorByCurrency.isEmpty()) {
            item(key = "operations-today-empty") { EmptyText("Нет счетов для подсчёта") }
        } else {
            items(timeline.todayExpenseMinorByCurrency.entries.toList(), key = { "operations-today:${it.key}" }) { (currency, amount) ->
                MetricCard("РАСХОДЫ СЕГОДНЯ · $currency", formatMoney(amount, currency, visibleAccounts.precision(currency)), Color(0xFFFF7C9B))
            }
        }
        item(key = "operations-history-title") { SectionTitle("История по дням") }
        if (timeline.days.isEmpty()) item(key = "operations-empty") { EmptyText(if (ids == null) "Добавьте первую операцию кнопкой ниже" else "Нет операций по выбранным счетам") }
        timeline.days.forEach { day ->
            item(key = "operation-day:${day.date}") { DayHeading(day, visibleAccounts) }
            items(day.entries, key = { financeItemKey("operation-entry", it.id) }) { entry -> EntryRow(entry, state, { onEdit(entry) }, { onDelete(entry) }, showDate = false) }
        }
    }
}

@Composable private fun DayHeading(day: OperationDayGroup, visibleAccounts: List<AccountEntity>) {
    Row(
        Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(formatOperationDayDate(day.date), color = FffMint, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 12.dp)) {
            day.expenseMinorByCurrency.forEach { (currency, amount) ->
                Text(formatMoney(amount, currency, visibleAccounts.precision(currency)), color = Color(0xFFFF7C9B), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
        }
    }
}

@Composable private fun Management(
    state: FinanceUiState,
    onAdd: (DialogKind) -> Unit,
    archiveAccount: (Long, Boolean) -> Unit,
    archiveCategory: (Long, Boolean) -> Unit,
    archiveBudget: (Long, Boolean) -> Unit,
    requestAccountDelete: (AccountEntity) -> Unit,
    requestCategoryDelete: (CategoryEntity) -> Unit,
    editAccount: (AccountEntity) -> Unit,
    editCategory: (CategoryEntity) -> Unit,
    requestBudgetDelete: (BudgetEntity) -> Unit,
    backupWorking: Boolean,
    exportBackup: () -> Unit,
    importBackup: () -> Unit,
) = LazyColumn(
    Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 14.dp, 14.dp, 92.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    item { ManagementHeading("Счета", "Новый счёт") { onAdd(DialogKind.ACCOUNT) } }
    if (state.allAccounts.isEmpty()) item { EmptyText("Счетов нет") }
    items(state.allAccounts, key = { "a${it.id}" }) { entity -> ManageRow(entity.name, "${entity.currency} · ${formatMoney(entity.balanceMinor, entity.currency, entity.decimals)}", entity.archived, { archiveAccount(entity.id, !entity.archived) }, { requestAccountDelete(entity) }, { editAccount(entity) }) }
    item { Spacer(Modifier.height(8.dp)); ManagementHeading("Категории", "Новая категория") { onAdd(DialogKind.CATEGORY) } }
    if (state.allCategories.isEmpty()) item { EmptyText("Категорий нет") }
    items(state.allCategories, key = { "c${it.id}" }) { entity -> val budget=state.allBudgets.firstOrNull{it.id==entity.budgetId}?.name ?: "Без бюджета"
        val account = state.allAccounts.find { it.id == entity.debitAccountId }
        val source = account?.let { " · ${it.name} (${it.currency})" }.orEmpty()
        ManageRow("${entity.emoji}  ${entity.name}", (if(entity.kind == CategoryKind.INCOME) "Доход" else "Расход")+" · $budget$source", entity.archived, { archiveCategory(entity.id, !entity.archived) }, { requestCategoryDelete(entity) }, { editCategory(entity) }) }
    item { Spacer(Modifier.height(8.dp)); ManagementHeading("Бюджеты", "Новый бюджет") { onAdd(DialogKind.BUDGET) } }
    items(state.allBudgets, key = { "b${it.id}" }) { entity -> ManageRow(entity.name, entity.currency, entity.archived, { archiveBudget(entity.id, !entity.archived) }, { requestBudgetDelete(entity) }) }
    item {
        Spacer(Modifier.height(8.dp)); SectionTitle("Резервная копия")
        Text("Экспорт включает счета, бюджеты, категории, операции и архив.", color = FffMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
        if (backupWorking) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = FffMint)
            Text("Обработка резервной копии…", Modifier.padding(start = 10.dp), color = FffMuted, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(exportBackup, Modifier.weight(1f), enabled = !backupWorking) { Icon(Icons.Rounded.UploadFile, null); Text("Сохранить") }
            Button(importBackup, Modifier.weight(1f), enabled = !backupWorking) { Icon(Icons.Rounded.Download, null); Text("Загрузить") }
        }
    }
}

@Composable private fun ManagementHeading(title: String, action: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    SectionTitle(title, Modifier.weight(1f)); TextButton(onClick = onClick) { Icon(Icons.Rounded.Add, null); Text(action) }
}

@Composable private fun MetricCard(label: String, value: String, accent: Color) = Column(Modifier.fillMaxWidth().background(accent.copy(alpha=.09f), RoundedCornerShape(18.dp)).border(1.dp, accent.copy(alpha=.2f), RoundedCornerShape(18.dp)).padding(18.dp)) {
    Text(label, color = accent, fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.2.sp)
    Text(value, color = FffText, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
}
@Composable private fun AccountCard(a: AccountEntity) = Row(Modifier.fillMaxWidth().background(FffSurface, RoundedCornerShape(15.dp)).border(1.dp, FffLine, RoundedCornerShape(15.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Icons.Rounded.CreditCard, null, tint = FffMint); Column(Modifier.padding(start=12.dp).weight(1f)) { Text(a.name, fontWeight=FontWeight.SemiBold, maxLines=1, overflow=TextOverflow.Ellipsis); Text(a.currency, color=FffMuted, fontSize=11.sp) }; Text(formatMoney(a.balanceMinor, a.currency, a.decimals), fontWeight=FontWeight.Bold)
}
@Composable private fun EntryRow(e: LedgerEntryEntity, state: FinanceUiState, onEdit: (() -> Unit)? = null, onDelete: (() -> Unit)? = null, showDate: Boolean = true) {
    val color = when(e.kind) { EntryKind.INCOME -> FffMint; EntryKind.EXPENSE -> Color(0xFFFF7C9B); EntryKind.TRANSFER -> FffViolet }
    val title = when(e.kind) { EntryKind.TRANSFER -> "Перевод"; else -> state.allCategories.firstOrNull { it.id == e.categoryId }?.name ?: "Вне бюджета" }
    val source = state.allAccounts.firstOrNull { it.id == e.accountId } ?: return
    val currency = source.currency
    Row(Modifier.fillMaxWidth().background(FffSurface, RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment=Alignment.CenterVertically) {
        val pattern = if(showDate) "dd MMM, HH:mm" else "HH:mm"
        Column(Modifier.weight(1f)) {
            Text(title, maxLines=1, overflow=TextOverflow.Ellipsis)
            if (e.kind == EntryKind.TRANSFER && e.exchangeRate != null) {
                val target = state.allAccounts.find { it.id == e.transferAccountId }
                if (target != null) {
                    val received = e.credit(source, target)
                    Text("→ ${target.name} · ${formatMoney(received, target.currency, target.decimals)}", color = FffMint, fontSize = 12.sp)
                    Text("Курс ${e.exchangeRate} ${TransferPair(currency, target.currency).quote}", color = FffMuted, fontSize = 11.sp)
                }
            }
            if (e.budgetAmountMinor != null && e.budgetCurrency != null) {
                Text("${formatMoney(e.budgetAmountMinor,e.budgetCurrency)} · курс ${e.exchangeRate}", color=FffMint, fontSize=11.sp)
            }
            Text(SimpleDateFormat(pattern, Locale("ru")).format(Date(e.occurredAt)) + if(e.note.isBlank()) "" else " · ${e.note}", color=FffMuted, fontSize=11.sp, maxLines=1, overflow=TextOverflow.Ellipsis) }
        Text((if(e.kind==EntryKind.INCOME) "+" else if(e.kind==EntryKind.EXPENSE) "−" else "") + formatMoney(e.amountMinor, currency, source.decimals), color=color, fontWeight=FontWeight.Bold)
        if(onEdit != null) IconButton(onClick=onEdit) { Icon(Icons.Rounded.Edit, "Редактировать", tint=FffMint) }
        if(onDelete != null) IconButton(onClick=onDelete) { Icon(Icons.Rounded.DeleteOutline, "Удалить", tint=Color(0xFFFF7C9B)) }
    }
}
@Composable private fun ManageRow(name: String, meta: String, archived: Boolean, archive: () -> Unit, delete: () -> Unit, edit: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().background(FffSurface, RoundedCornerShape(14.dp)).padding(10.dp), verticalAlignment=Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(name, color=if(archived) FffMuted else FffText, maxLines=1, overflow=TextOverflow.Ellipsis); Text(if(archived) "$meta · В архиве" else meta, color=FffMuted, fontSize=11.sp) }
    if(edit != null && !archived) IconButton(onClick=edit) { Icon(Icons.Rounded.Edit, "Редактировать") }
    TextButton(onClick=archive) { Text(if(archived) "Вернуть" else "В архив") }
    if(archived) IconButton(onClick=delete) { Icon(Icons.Rounded.DeleteForever, "Удалить навсегда", tint=Color(0xFFFF7C9B)) }
}

@Composable private fun EmptyCard(title: String, text: String, action: String, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().background(FffSurface, RoundedCornerShape(18.dp)).border(1.dp,FffLine,RoundedCornerShape(18.dp)).padding(20.dp)) { Text(title,fontSize=20.sp,fontWeight=FontWeight.Bold); Text(text,color=FffMuted,fontSize=13.sp,lineHeight=19.sp,modifier=Modifier.padding(vertical=9.dp)); Button(onClick=onClick){Text(action)} }
@Composable private fun EmptyText(text: String) = Text(text,color=FffMuted,modifier=Modifier.fillMaxWidth().background(FffSurface,RoundedCornerShape(14.dp)).padding(18.dp))
@Composable private fun SectionTitle(text: String, modifier: Modifier = Modifier) = Text(text, modifier=modifier, fontWeight=FontWeight.Bold,fontSize=18.sp)
@Composable private fun ErrorBanner(text: String, modifier: Modifier = Modifier) = Text(text,color=Color.White,fontSize=12.sp,modifier=modifier.fillMaxWidth().background(Color(0xFF8F2743)).padding(12.dp))
@Composable private fun NoticeBanner(text: String, modifier: Modifier = Modifier) = Text(text,color=Color(0xFF07100D),fontSize=12.sp,modifier=modifier.fillMaxWidth().background(FffMint).padding(12.dp))

@Composable private fun PrecisionPicker(digits: Int, change: (Int) -> Unit) {
    Text("Знаков после запятой", color = FffMuted)
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ change(digits - 1) }, enabled = digits > 0) { Icon(Icons.Rounded.Remove, "Меньше") }
        Text(digits.toString(), fontWeight = FontWeight.Bold)
        IconButton({ change(digits + 1) }, enabled = digits < 8) { Icon(Icons.Rounded.Add, "Больше") }
        Text(BigDecimal.ONE.setScale(digits).toPlainString().replace('.', ','), color = FffMint)
    }
}

@Composable private fun AccountDialog(error: String?, dismiss: () -> Unit, save: (String,String,String,Int)->Unit) {
    var name by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("RUB") }
    var balance by remember { mutableStateOf("") }
    var digits by remember(currency.trim().uppercase() == "BTC") {
        mutableStateOf(if (currency.trim().uppercase() == "BTC") 8 else 2)
    }
    var submitted by remember { mutableStateOf(false) }
    val balanceError = moneyFieldError(balance, true, true, digits)
    FormDialog("Новый счёт", error, dismiss, {
        submitted = true
        if (requiredNameError(name)==null && currencyFieldError(currency)==null && balanceError==null)
            save(name,currency,balance,digits)
    }) {
        Field("Название",name,error=if(submitted) requiredNameError(name) else null){name=it}
        Field("Валюта",currency,FffInputKind.CURRENCY,"RUB, USD, USDT, BTC",if(submitted) currencyFieldError(currency) else null){currency=it}
        PrecisionPicker(digits) { digits = it }
        Field("Начальный баланс",balance,FffInputKind.MONEY,error=if(submitted) balanceError else null){balance=it}
    }
}
@Composable private fun CategoryDialog(state: FinanceUiState, dismiss: () -> Unit, save: (String,CategoryKind,Long?,String,Long?)->Unit) {
    var debit by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }; var kind by remember { mutableStateOf(CategoryKind.EXPENSE) }; var budget by remember { mutableStateOf<Long?>(null) }; var emoji by remember { mutableStateOf("🛒") }; var submitted by remember { mutableStateOf(false) }
    val nameError=if(submitted) requiredNameError(name) else null
    FormDialog("Новая категория", state.error, dismiss, { submitted=true; if(requiredNameError(name)==null) save(name,kind,budget,emoji,debit) }) { Field("Название",name,error=nameError){name=it}; Text("Смайлик", color=FffMuted, fontSize=12.sp); EmojiPicker(emoji){emoji=it}; ChoiceRow(listOf("Расход" to CategoryKind.EXPENSE,"Доход" to CategoryKind.INCOME),kind){kind=it; debit=null}
        if (kind == CategoryKind.EXPENSE) DebitAccountPicker(state, debit) { debit=it }
        BudgetAssignmentList(state.budgets,budget){budget=it}
    }
}
@Composable private fun EditCategoryDialog(state: FinanceUiState, category: CategoryEntity, dismiss: () -> Unit, save: (String,Long?,String,Long?)->Unit) {
    var debit by remember { mutableStateOf(category.debitAccountId) }
    var name by remember(category.id) { mutableStateOf(category.name) }; var budget by remember(category.id) { mutableStateOf<Long?>(category.budgetId) }; var emoji by remember(category.id) { mutableStateOf(category.emoji) }; var submitted by remember(category.id) { mutableStateOf(false) }
    val nameError=if(submitted) requiredNameError(name) else null
    FormDialog("Редактировать категорию", state.error, dismiss, { submitted=true; if(requiredNameError(name)==null) save(name,budget,emoji,debit) }) {
        Field("Название",name,error=nameError){name=it}; Text("Смайлик", color=FffMuted, fontSize=12.sp); EmojiPicker(emoji){emoji=it}
        if (category.kind == CategoryKind.EXPENSE) DebitAccountPicker(state, debit) { debit=it }
        Text(if(category.kind == CategoryKind.EXPENSE) "Категория расходов" else "Категория доходов", color=FffMuted, fontSize=12.sp)
        BudgetAssignmentList(state.budgets,budget){budget=it}
    }
}
@Composable private fun BudgetDialog(error:String?,dismiss:()->Unit,save:(String,String)->Unit){var name by remember{mutableStateOf("")};var currency by remember{mutableStateOf("RUB")};var submitted by remember{mutableStateOf(false)};val nameError=if(submitted) requiredNameError(name) else null;val currencyError=if(submitted) currencyFieldError(currency) else null;FormDialog("Новый бюджет",error,dismiss,{submitted=true;if(requiredNameError(name)==null&&currencyFieldError(currency)==null)save(name,currency)}){Field("Название",name,error=nameError){name=it};Field("Валюта",currency,FffInputKind.CURRENCY,"Например RUB, USD или USDT",currencyError){currency=it}}}
@Composable private fun AllocationDialog(state:FinanceUiState,dismiss:()->Unit,save:(Long?,String)->Unit){var budget by remember{mutableStateOf<Long?>(state.budgets.firstOrNull()?.id)};var amount by remember{mutableStateOf("")};var submitted by remember{mutableStateOf(false)};val budgetError=if(submitted&&budget==null)"Выберите бюджет" else null;val amountError=if(submitted)moneyFieldError(amount,allowZero=true) else null;FormDialog("Бюджет на месяц",state.error,dismiss,{submitted=true;if(budget!=null&&moneyFieldError(amount,allowZero=true)==null)save(budget,amount)}){SelectList("Бюджет",state.budgets,budget,{it.id},{"${it.name} · ${it.currency}"},budgetError){budget=it};Field("Сумма",amount,FffInputKind.MONEY,"Например: 25000",amountError){amount=it}}}
@Composable private fun DebitAccountPicker(state: FinanceUiState, selected: Long?, select: (Long?) -> Unit) {
    Text("Счёт списания", color=FffMuted, fontSize=12.sp)
    FffChoiceRow(selected == null, { select(null) }, "Выбирать при покупке")
    state.accounts.forEach { account ->
        FffChoiceRow(selected == account.id, { select(account.id) }, "${account.name} · ${account.currency}")
    }
}

internal data class Exchange(val source: AccountEntity, val budget: BudgetEntity)

internal fun OperationFormState.exchange(state: FinanceUiState): Exchange? {
    if (kind != EntryKind.EXPENSE) return null
    val category = state.allCategories.find { it.id == categoryId } ?: return null
    val budget = state.allBudgets.find { it.id == category.budgetId } ?: return null
    val source = state.allAccounts.find { it.id == accountId } ?: return null
    return if (source.currency != budget.currency) Exchange(source, budget) else null
}

internal fun OperationFormState.choose(state: FinanceUiState, id: Long): OperationFormState {
    val debit = state.expenseCategories.find { it.id == id }?.debitAccountId
    return copy(accountId = debit ?: accountId, categoryId = id)
}

private fun Exchange.convert(amount: String, rate: String): Result<Long>? =
    FinanceViewModel.parseMoney(amount, source.decimals)?.let { minor ->
        runCatching { convertedMinor(minor, rate, sourceDecimals = source.decimals) }
    }

@Composable private fun ExchangeField(
    exchange: Exchange,
    amount: String,
    rate: String,
    conversion: Result<Long>?,
    modifier: Modifier = Modifier,
    submitted: Boolean = false,
    change: (String) -> Unit,
) {
    val (account, budget) = exchange
    Text("${account.name} · $amount ${account.currency}", fontWeight = FontWeight.Bold)
    Field("Курс · ${budget.currency} за 1 ${account.currency}", rate, FffInputKind.MONEY,
        modifier = modifier, error = when {
            rate.isNotBlank() -> conversion?.exceptionOrNull()?.message
            submitted -> "Укажите курс обмена"
            else -> null
        }, onChange = change)
    conversion?.getOrNull()?.let {
        Text("Из бюджета «${budget.name}» · ${formatMoney(it, budget.currency)}", color = FffMint)
    }
}

private data class TransferPair(val from: String, val to: String, val debitDigits: Int = 2, val creditDigits: Int = 2) {
    val quote: String get() = if (from == "RUB") "RUB за 1 $to" else "$to за 1 $from"
}

private fun OperationFormState.transferPair(state: FinanceUiState): TransferPair? {
    if (kind != EntryKind.TRANSFER) return null
    val from = state.allAccounts.find { it.id == accountId } ?: return null
    val to = state.allAccounts.find { it.id == targetAccountId } ?: return null
    return TransferPair(from.currency, to.currency, from.decimals, to.decimals).takeIf { it.from != it.to }
}

@Composable private fun TransferFields(state: FinanceUiState, form: OperationFormState, amount: String,
    rate: String, error: String?, select: (Long) -> Unit, change: (String) -> Unit) {
    SelectList("Счёт назначения", form.transferTargets(state.accounts), form.targetAccountId,
        { it.id }, { "${it.name} · ${it.currency}" }, error, select)
    val pair = form.transferPair(state) ?: return
    Field("Курс · ${pair.quote}", rate, FffInputKind.MONEY, onChange = change)
    val minor = FinanceViewModel.parseMoney(amount, pair.debitDigits) ?: return
    if (minor <= 0 || rate.isBlank()) return
    val result = runCatching { transferCredit(minor, pair.from, pair.to, rate.trim(), pair.debitDigits, pair.creditDigits) }
    result.getOrNull()?.let {
        Text("Списание · ${formatMoney(minor, pair.from, pair.debitDigits)}", color = FffMuted)
        Text("Зачисление · ${formatMoney(it, pair.to, pair.creditDigits)}", color = FffMint, fontWeight = FontWeight.Bold)
    }
    result.exceptionOrNull()?.let { Text(it.message.orEmpty(), color = Color(0xFFFF8DA8)) }
}

@Composable private fun EntryDialog(state: FinanceUiState, dismiss: () -> Unit, save:(EntryKind,String,Long?,Long?,Long?,String,String?,(Boolean)->Unit)->Unit) {
    var rate by remember { mutableStateOf("") }
    var conversion by remember { mutableStateOf<Exchange?>(null) }
    var previousAccount by remember { mutableStateOf<Long?>(null) }
    val allowed = availableEntryKinds(state)
    var form by remember { mutableStateOf(OperationFormState(kind = allowed.firstOrNull() ?: EntryKind.EXPENSE, accountId = state.accounts.firstOrNull()?.id)) }; var amount by remember { mutableStateOf("") }; var note by remember { mutableStateOf("") }
    var transferRate by remember(form.accountId, form.targetAccountId) { mutableStateOf("") }
    val cats = form.categories(state); var submitted by remember { mutableStateOf(false) }; var saving by remember { mutableStateOf(false) }
    val amountFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        amountFocusRequester.requestFocus()
        keyboardController?.show()
    }
    val amountError=if(submitted)moneyFieldError(amount,allowZero=false, decimals=state.digits(form.accountId)) else null;val accountError=if(submitted&&form.accountId==null)"Выберите счёт" else null;val targetError=if(submitted&&form.kind==EntryKind.TRANSFER&&form.targetAccountId==null)"Выберите счёт назначения" else null
    fun submit(categoryId: Long? = form.categoryId) {
        submitted=true
        val valid = moneyFieldError(amount,allowZero=false, decimals=state.digits(form.accountId))==null && form.accountId!=null &&
            (form.kind!=EntryKind.TRANSFER || form.targetAccountId!=null)
        if (valid && !saving) {
            val exchange = form.exchange(state)
            if (exchange != null && conversion == null) {
                rate = ""
                conversion = exchange
                return
            }
            saving=true
            save(form.kind,amount,form.accountId,categoryId,form.targetAccountId,note,if (form.kind == EntryKind.TRANSFER) transferRate else rate.takeIf { exchange != null }) { success -> if (!success) saving=false }
        }
    }
    conversion?.let { exchange ->
        val converted = exchange.convert(amount, rate)
        FffModal("Курс на момент покупки", { conversion = null; form = form.copy(accountId = previousAccount, categoryId = null) }, "Списать", { submit() },
            confirmEnabled = !saving && converted?.isSuccess == true,
            dismissEnabled = !saving) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExchangeField(exchange, amount, rate, converted) { rate = it }
                state.error?.let { Text(it, color = Color(0xFFFF8DA8)) }
            }
        }
        return
    }
    FffModal(
        title="Новая операция",
        onDismiss=dismiss,
        confirmText=if(form.kind==EntryKind.TRANSFER) "Сохранить" else null,
        onConfirm=if(form.kind==EntryKind.TRANSFER) ({ submit() }) else null,
        confirmEnabled=!saving,
        dismissEnabled=!saving,
    ) { Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        ChoiceRow(listOf("Расход" to EntryKind.EXPENSE,"Доход" to EntryKind.INCOME,"Перевод" to EntryKind.TRANSFER).filter { it.second in allowed },form.kind){form=form.selectKind(it)}
        Field(if (form.kind == EntryKind.TRANSFER) "Сумма списания" else "Сумма",amount,FffInputKind.MONEY,"Например: 1250,50",amountError,Modifier.focusRequester(amountFocusRequester)){amount=it}; SelectList("Счёт",state.accounts,form.accountId,{it.id},{"${it.name} · ${it.currency}"},accountError){form=form.selectSource(it,state)}
        if (form.kind == EntryKind.TRANSFER) TransferFields(state, form, amount, transferRate, targetError,
            { form = form.copy(targetAccountId = it) }, { transferRate = it })
        Field("Комментарий (необязательно)",note){note=it}
        if(form.kind!=EntryKind.TRANSFER) CategoryTiles(state.accounts, cats, form.categoryId, showSelection = submitted, onOutOfBudget = { form=form.copy(categoryId=null); submit(null) }) { categoryId -> previousAccount = form.accountId; form=form.choose(state,categoryId); submit(categoryId) }
        if(state.error!=null) Text(state.error,color=Color(0xFFFF8DA8),fontSize=12.sp,lineHeight=17.sp)
    } }
}

@Composable private fun EditEntryDialog(state: FinanceUiState, entry: LedgerEntryEntity, dismiss: () -> Unit, save:(EntryKind,String,Long?,Long?,Long?,String,Long,String?)->Unit) {
    val zone = remember { java.time.ZoneId.systemDefault() }
    var form by remember(entry.id) { mutableStateOf(OperationFormState(entry.kind, entry.accountId, entry.categoryId, entry.transferAccountId)) }
    val exchange = form.exchange(state)
    val pair = form.transferPair(state)
    var rate by remember(entry.id, exchange, pair) {
        if (pair != null && form.accountId == entry.accountId && form.targetAccountId == entry.transferAccountId)
            return@remember mutableStateOf(entry.exchangeRate.orEmpty())
        mutableStateOf(if (exchange?.source?.id == entry.accountId && exchange.budget.currency == entry.budgetCurrency) entry.exchangeRate.orEmpty() else "")
    }
    var amount by remember(entry.id) { mutableStateOf(BigDecimal.valueOf(entry.amountMinor, state.allAccounts.first { it.id == entry.accountId }.decimals).stripTrailingZeros().toPlainString()) }
    var note by remember(entry.id) { mutableStateOf(entry.note) }
    var date by remember(entry.id, zone) { mutableStateOf(java.time.Instant.ofEpochMilli(entry.occurredAt).atZone(zone).toLocalDate().toString()) }
    var submitted by remember(entry.id) { mutableStateOf(false) }
    val rateFocus = remember { FocusRequester() }
    val converted = exchange?.convert(amount, rate)
    val amountError = moneyFieldError(amount, allowZero=false, decimals=state.digits(form.accountId))
    val dateError = if (submitted) operationDateError(date) else null
    val accountError = if (submitted && form.accountId == null) "Выберите счёт" else null
    val targetError = if (submitted && form.kind == EntryKind.TRANSFER && form.targetAccountId == null) "Выберите счёт назначения" else null
    FffModal("Редактировать операцию", dismiss, "Сохранить", {
        submitted = true
        if (amountError == null && operationDateError(date) == null && form.accountId != null && (form.kind != EntryKind.TRANSFER || form.targetAccountId != null)) {
            if (exchange != null && converted?.isSuccess != true) {
                rateFocus.requestFocus()
                return@FffModal
            }
            val localDate = java.time.LocalDate.parse(date)
            val oldTime = java.time.Instant.ofEpochMilli(entry.occurredAt).atZone(zone).toLocalTime()
            save(form.kind, amount, form.accountId, form.categoryId, form.targetAccountId, note, localDate.atTime(oldTime).atZone(zone).toInstant().toEpochMilli(), rate.takeIf { exchange != null || pair != null })
        }
    }) { Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(10.dp)) {
        ChoiceRow(listOf("Расход" to EntryKind.EXPENSE,"Доход" to EntryKind.INCOME,"Перевод" to EntryKind.TRANSFER), form.kind) { form = form.selectKind(it).selectSource(form.accountId, state) }
        Field("Сумма", amount, FffInputKind.MONEY, error=amountError.takeIf { submitted }) { amount=it }
        Field("Дата (ГГГГ-ММ-ДД)", date, support="Например: 2026-09-11", error=dateError) { date=it }
        SelectList("Счёт", state.accounts, form.accountId, {it.id}, {"${it.name} · ${it.currency}"}, accountError) { form=form.selectSource(it,state) }
        if (form.kind == EntryKind.TRANSFER) TransferFields(state, form, amount, rate, targetError,
            { form = form.copy(targetAccountId = it) }, { rate = it })
        Field("Комментарий (необязательно)",note){note=it}
        if(form.kind!=EntryKind.TRANSFER) CategoryTiles(state.accounts, form.categories(state), form.categoryId, onOutOfBudget={form=form.copy(categoryId=null)}) { form=form.choose(state,it) }
        if (exchange != null) {
            ExchangeField(exchange, amount, rate, converted, Modifier.focusRequester(rateFocus), submitted) { rate = it }
        }
        state.error?.let { Text(it,color=Color(0xFFFF8DA8),fontSize=12.sp) }
    } }
}

internal fun operationDateError(value: String): String? = runCatching { java.time.LocalDate.parse(value) }
    .fold(onSuccess = { null }, onFailure = { "Введите дату в формате ГГГГ-ММ-ДД" })

@Composable private fun FormDialog(title:String,error:String?,dismiss:()->Unit,save:()->Unit,content:@Composable ColumnScope.()->Unit)=FffModal(title,dismiss,"Сохранить",save) { Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){content(); if(error!=null) Text(error,color=Color(0xFFFF8DA8),fontSize=12.sp,lineHeight=17.sp)} }
@Composable private fun Field(label:String,value:String,kind:FffInputKind=FffInputKind.TEXT,support:String?=null,error:String?=null,modifier:Modifier=Modifier,onChange:(String)->Unit)=FffTextInput(label,value,onChange,modifier=modifier,kind=kind,supportingText=support,error=error)
@Composable private fun <T> ChoiceRow(values:List<Pair<String,T>>,selected:T,onSelect:(T)->Unit)=Column(Modifier.selectableGroup(),verticalArrangement=Arrangement.spacedBy(4.dp)){values.forEach{(label,value)->FffChoiceRow(selected==value,{onSelect(value)},label)}}
@Composable private fun <T> SelectList(label:String, values:List<T>, selected:Long?, id:(T)->Long, name:(T)->String,error:String?=null,select:(Long)->Unit)=Column(Modifier.selectableGroup(),verticalArrangement=Arrangement.spacedBy(4.dp)){Text(label,color=if(error==null)FffMuted else Color(0xFFFF7C9B),fontSize=12.sp); if(values.isEmpty()) Text("Нет доступных вариантов",color=Color(0xFFFF7C9B),fontSize=12.sp) else values.forEach{v->FffChoiceRow(selected==id(v),{select(id(v))},name(v))};error?.let{Text(it,color=Color(0xFFFF7C9B),fontSize=12.sp)}}

@Composable private fun BudgetAssignmentList(values: List<BudgetEntity>, selected: Long?, select: (Long?) -> Unit) =
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Бюджет", color = FffMuted, fontSize = 12.sp)
        FffChoiceRow(selected == null, { select(null) }, "Без бюджета")
        values.forEach { budget ->
            FffChoiceRow(selected == budget.id, { select(budget.id) }, "${budget.name} · ${budget.currency}")
        }
        if (selected == null) Text("Не учитывается в лимитах бюджетов", color = FffMuted, fontSize = 11.sp)
    }

internal val categoryEmoji = listOf(
    "🛒","🛍️","🧺","🍔","🍕","🍣","🍜","🥗","🍎","🥐","🍰","🍫","☕","🍵","🍺","🍷",
    "🏠","🏢","🏡","🛋️","🛏️","🧹","🧼","🔧","🔨","💡","🚿","🪴","🔑","📦","🧾","🏷️",
    "🚕","🚗","🚌","🚇","🚲","🛴","🏍️","⛽","🅿️","✈️","🚆","🚢","🧳","🗺️","🏖️","🏕️",
    "🎁","❤️","💐","💍","👶","🧸","🐾","🐶","🐱","🎉","🎂","🥳","👨‍👩‍👧‍👦","🤝","💌","🌟",
    "💊","🩺","🏥","🦷","👓","🧘","🏋️","🏃","🚴","⚽","🏀","🎾","🏊","💆","🧴","🩹",
    "🎮","🎬","🎵","🎧","📚","🎨","📷","🎭","🎟️","🧩","🎲","📰","📺","🎤","🎸","🏆",
    "📱","💻","⌨️","🖥️","🖨️","📡","🌐","🔌","🔋","💾","🛠️","🤖","📺","⌚","🎙️","☁️",
    "👕","👖","👗","👟","🧥","👜","💄","💇","✂️","🧵","🧶","👒","⌚","💍","🕶️","👔",
    "🎓","🏫","✏️","📝","📖","🔬","🧪","📐","🧠","🌍","🗣️","📊","📌","🗂️","✅","💡",
    "💰","💵","💳","🏦","📈","📉","💼","🪙","🧮","🧾","💸","💎","🤝","🏧","🤑","⚖️",
)

@Composable private fun EmojiPicker(selected: String, onSelect: (String) -> Unit) = Column(Modifier.selectableGroup(),verticalArrangement = Arrangement.spacedBy(6.dp)) {
    fourColumnRows(categoryEmoji).forEach { row -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        row.forEach { emoji -> Surface(
            modifier = Modifier.weight(1f).heightIn(min=56.dp).semantics { contentDescription = "Смайлик $emoji" }.selectable(selected=selected==emoji,role=Role.RadioButton,onClick={onSelect(emoji)}),
            shape = RoundedCornerShape(12.dp),
            color = if(selected == emoji) FffMint.copy(alpha=.22f) else FffSurface,
            border = androidx.compose.foundation.BorderStroke(1.dp, if(selected == emoji) FffMint else FffLine),
        ) { Box(contentAlignment=Alignment.Center) { Text(emoji, fontSize=24.sp, modifier=Modifier.padding(vertical=12.dp), textAlign=androidx.compose.ui.text.style.TextAlign.Center); FffSelectionBadge(selected==emoji,if(selected==emoji) "$emoji выбрано" else "$emoji не выбрано",Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp)) } } }
        repeat(4-row.size) { Spacer(Modifier.weight(1f)) }
    } }
}

@Composable
private fun CategoryTiles(
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    selected: Long?,
    showSelection: Boolean = true,
    onOutOfBudget: () -> Unit,
    onSelect: (Long) -> Unit,
) = Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("Категория", color = FffMuted, fontSize = 12.sp)
    val choices: List<CategoryEntity?> = listOf(null) + categories
    choices.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            row.forEach { category ->
                val debit = category?.debitAccountId?.let { id -> accounts.find { it.id == id } }
                val name = (category?.name ?: "Вне бюджета") + (debit?.let { " · ${it.currency}" } ?: "")
                // In an edit, null is a real choice. A new operation starts without a checked tile.
                val checked = showSelection && category?.id == selected
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = 80.dp)
                        .semantics { contentDescription = "Категория $name" }
                        .selectable(selected = checked, role = Role.RadioButton) {
                            dispatchCategoryChoice(category, onOutOfBudget, onSelect)
                        },
                    shape = RoundedCornerShape(14.dp),
                    color = if (checked) FffMint.copy(alpha = .18f) else FffSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (checked) FffMint else FffLine),
                ) {
                    Box {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(category?.emoji ?: "🧾", fontSize = 30.sp)
                            Text(
                                name, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        if (checked) {
                            FffSelectionBadge(
                                true, "$name выбрано",
                                Modifier.align(Alignment.TopEnd).padding(3.dp).size(18.dp),
                            )
                        }
                    }
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

internal fun dispatchCategoryChoice(category: CategoryEntity?, onOutOfBudget: () -> Unit, onSelect: (Long) -> Unit) {
    if (category == null) onOutOfBudget() else onSelect(category.id)
}

private fun FinanceUiState.digits(id: Long?) = allAccounts.find { it.id == id }?.decimals ?: 2

internal fun formatMoney(minor: Long, currencyCode: String = "RUB", digits: Int = 2): String {
    val locale = Locale("ru","RU")
    val unit = runCatching { Currency.getInstance(currencyCode) }.getOrNull()
    val formatter = if (unit == null) NumberFormat.getNumberInstance(locale)
        else NumberFormat.getCurrencyInstance(locale).apply { currency = unit }
    formatter.maximumFractionDigits = digits
    formatter.minimumFractionDigits = digits
    return formatter.format(BigDecimal.valueOf(minor, digits)) + if (unit == null) " $currencyCode" else ""
}
private fun saturatedMoney(left: Long, right: Long): Long = if (Long.MAX_VALUE - left < right) Long.MAX_VALUE else left + right

@Composable
internal fun AccountFilter(state: FinanceUiState, onSelect: (Set<Long>?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val accounts = state.allAccounts
    val ids = state.selectedAccountIds
    val selected = accounts.filter { ids == null || it.id in ids }
    val label = when {
        ids == null -> "Все счета"
        selected.isEmpty() -> "Счета не выбраны"
        selected.size == 1 -> selected.first().name
        else -> "Выбрано счетов: ${selected.size}"
    }
    val shape = RoundedCornerShape(14.dp)
    val offset = with(LocalDensity.current) { 47.dp.roundToPx() }
    Box {
        Row(
            Modifier.widthIn(max = 230.dp).heightIn(min = 48.dp)
                .clickable(role = Role.Button) { expanded = true }
                .padding(vertical = 5.dp).background(FffSurface, shape)
                .border(1.dp, FffLine, shape).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.AccountBalanceWallet, "Фильтр счетов", Modifier.size(17.dp), tint = FffMint)
            Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
            Icon(Icons.Rounded.ExpandMore, null, Modifier.size(16.dp), tint = FffMuted)
        }
        if (expanded) Popup(
            alignment = Alignment.TopEnd,
            offset = IntOffset(0, offset),
            onDismissRequest = { expanded = false },
            properties = PopupProperties(focusable = true),
        ) {
            Surface(shape = RoundedCornerShape(20.dp), color = FffSurface, contentColor = FffText,
                shadowElevation = 8.dp, border = androidx.compose.foundation.BorderStroke(1.dp, FffLine)) {
                Column(Modifier.width(288.dp).padding(14.dp)) {
                    Text("Счета", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onSelect(null) }) { Text("Выбрать все", fontSize = 13.sp) }
                        TextButton(onClick = { onSelect(emptySet()) }) { Text("Снять выделение", fontSize = 13.sp) }
                    }
                    HorizontalDivider(color = FffLine)
                    if (accounts.isEmpty()) Text("Пока нет счетов", Modifier.padding(vertical = 12.dp), color = FffMuted)
                    LazyColumn(Modifier.heightIn(max = 310.dp)) {
                        items(accounts, key = { it.id }) { account ->
                            val checked = ids == null || account.id in ids
                            Row(
                                Modifier.fillMaxWidth().clip(shape).toggleable(checked, role = Role.Checkbox) {
                                    val current = ids ?: accounts.map { it.id }.toSet()
                                    val next = if (checked) current - account.id else current + account.id
                                    onSelect(if (accounts.all { it.id in next }) null else next)
                                }.padding(vertical = 9.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(account.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(account.currency + if (account.archived) " · архив" else "", fontSize = 12.sp, color = FffMuted)
                                }
                                FffSelectionBadge(checked, account.name)
                            }
                        }
                    }
                }
            }
        }
    }
}

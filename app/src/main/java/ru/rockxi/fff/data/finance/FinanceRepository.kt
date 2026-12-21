package ru.rockxi.fff.data.finance

import androidx.room.withTransaction
import java.util.Currency
import java.time.YearMonth
import java.time.ZoneId
import java.io.InputStream
import java.io.OutputStream
import java.time.Clock

data class BudgetStatus(val budget: BudgetEntity, val allocatedMinor: Long, val spentMinor: Long, val remainingMinor: Long)

internal class FinanceRepository(private val database: FinanceDatabase) {
    private val dao = database.financeDao()

    suspend fun createAccount(name: String, currency: String, initialBalanceMinor: Long = 0, decimals: Int = 2): Long {
        require(decimals in 0..8)
        require(name.isNotBlank()) { "Account name is required" }
        require(initialBalanceMinor >= 0) { "Initial balance cannot be negative" }
        val normalized = currency.trim().uppercase()
        require(validFinanceCurrency(normalized)) { "Invalid currency" }
        return dao.insertAccount(AccountEntity(name = name.trim(), currency = normalized, balanceMinor = initialBalanceMinor, decimals = decimals))
    }

    suspend fun setDecimals(id: Long, decimals: Int) = database.withTransaction {
        require(decimals in 0..8)
        val account = requireNotNull(dao.account(id))
        if (decimals == account.decimals) return@withTransaction
        val balance = rescale(account.balanceMinor, account.decimals, decimals)
        for (entry in dao.entries(accountId = id)) {
            if (entry.accountId == id) {
                val amount = rescale(entry.amountMinor, account.decimals, decimals)
                dao.updateEntry(entry.copy(amountMinor = amount,
                    budgetAmountMinor = budgetMinor(entry.kind, amount, decimals, entry.exchangeRate)))
            } else {
                val source = requireNotNull(dao.account(entry.accountId))
                entry.credit(source, account.copy(decimals = decimals))
            }
        }
        dao.updateAccount(account.copy(balanceMinor = balance, decimals = decimals))
    }

    suspend fun archiveAccount(id: Long, archived: Boolean = true) {
        require(dao.setAccountArchived(id, archived) == 1) { "Account not found" }
    }

    suspend fun deleteAccount(id: Long) = database.withTransaction {
        val account = requireNotNull(dao.account(id)) { "Account not found" }
        require(account.archived) { "Сначала переместите счёт в архив" }
        require(dao.boundCategories(id) == 0) { "Сначала отвяжите счёт от категорий" }
        require(dao.accountUsage(id) == 0) { "Сначала удалите связанные операции" }
        require(dao.deleteAccount(id) == 1) { "Account not found" }
    }

    suspend fun createCategory(name: String, kind: CategoryKind, budgetId: Long? = null, emoji: String = "🏷️", debitAccountId: Long? = null): Long {
        validateDebitAccount(kind, debitAccountId)
        require(name.isNotBlank()) { "Category name is required" }
        val selected = budgetId?.let { requireNotNull(dao.budget(it)) { "Budget not found" } }
        require(selected?.archived != true) { "Нельзя выбрать архивный бюджет" }
        val normalizedEmoji = emoji.trim()
        require(validEmoji(normalizedEmoji)) { "Выберите один смайлик" }
        return dao.insertCategory(CategoryEntity(name = name.trim(), kind = kind, budgetId = selected?.id, emoji = normalizedEmoji, debitAccountId = debitAccountId))
    }

    suspend fun updateCategory(id: Long, name: String, budgetId: Long?, emoji: String, debitAccountId: Long? = null) = database.withTransaction {
        require(name.isNotBlank()) { "Введите название категории" }
        val category = requireNotNull(dao.category(id)) { "Категория не найдена" }
        validateDebitAccount(category.kind, debitAccountId)
        require(!category.archived) { "Сначала верните категорию из архива" }
        val budget = budgetId?.let { requireNotNull(dao.budget(it)) { "Бюджет не найден" } }
        require(budget?.archived != true) { "Нельзя выбрать архивный бюджет" }
        val normalizedEmoji = emoji.trim()
        require(validEmoji(normalizedEmoji)) { "Выберите один смайлик" }
        if (category.kind == CategoryKind.EXPENSE && budget != null) {
            require(dao.categoryExpenseCurrencies(id).all { it == budget.currency }) {
                "Валюта нового бюджета не совпадает с валютой существующих расходов"
            }
        }
        require(dao.updateCategory(id, name.trim(), budgetId, normalizedEmoji, debitAccountId) == 1) { "Категория не найдена" }
    }

    private suspend fun validateDebitAccount(kind: CategoryKind, id: Long?) {
        if (id != null) require(kind == CategoryKind.EXPENSE && dao.account(id)?.archived == false) {
            "Выберите активный счёт списания"
        }
    }

    suspend fun createBudget(name: String, currency: String): Long {
        require(name.isNotBlank()) { "Budget name is required" }
        val normalized = currency.trim().uppercase()
        require(validFinanceCurrency(normalized)) { "Invalid currency" }
        return dao.insertBudget(BudgetEntity(name = name.trim(), currency = normalized))
    }

    suspend fun budgets(includeArchived: Boolean = false) = dao.budgets(includeArchived)

    suspend fun archiveBudget(id: Long, archived: Boolean = true) {
        require(dao.setBudgetArchived(id, archived) == 1) { "Budget not found" }
    }

    suspend fun deleteBudget(id: Long) = database.withTransaction {
        val budget = requireNotNull(dao.budget(id)) { "Budget not found" }
        require(budget.archived) { "Сначала переместите бюджет в архив" }
        require(dao.budgetUsage(id) == 0) { "Сначала удалите или перенесите категории бюджета" }
        require(dao.budgetAllocationUsage(id) == 0) { "Сначала удалите распределения бюджета" }
        require(dao.deleteBudget(id) == 1) { "Budget not found" }
    }

    suspend fun allocate(budgetId: Long, month: YearMonth, amountMinor: Long) {
        require(amountMinor >= 0) { "Allocation cannot be negative" }
        requireNotNull(dao.budget(budgetId)) { "Budget not found" }
        dao.setAllocation(BudgetAllocationEntity(budgetId, month.toString(), amountMinor))
    }

    suspend fun removeAllocation(budgetId: Long, month: YearMonth) {
        requireNotNull(dao.budget(budgetId)) { "Budget not found" }
        require(dao.deleteAllocation(budgetId, month.toString()) == 1) { "Распределение бюджета не найдено" }
    }

    suspend fun budgetStatus(budgetId: Long, month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): BudgetStatus {
        val budget = requireNotNull(dao.budget(budgetId)) { "Budget not found" }
        val from = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val until = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val allocated = dao.allocation(budgetId, month.toString()) ?: 0
        val spent = saturated(dao.spentAmounts(budgetId, from, until))
        return BudgetStatus(budget, allocated, spent, allocated - spent)
    }

    suspend fun archiveCategory(id: Long, archived: Boolean = true) {
        require(dao.setCategoryArchived(id, archived) == 1) { "Category not found" }
    }

    suspend fun deleteCategory(id: Long) = database.withTransaction {
        val category = requireNotNull(dao.category(id)) { "Category not found" }
        require(category.archived) { "Сначала переместите категорию в архив" }
        require(dao.categoryUsage(id) == 0) { "Сначала удалите связанные операции" }
        require(dao.deleteCategory(id) == 1) { "Category not found" }
    }

    suspend fun deleteEntry(id: Long) = database.withTransaction {
        val entry = requireNotNull(dao.entry(id)) { "Операция не найдена" }
        val source = requireNotNull(dao.account(entry.accountId)) { "Счёт операции не найден" }
        when (entry.kind) {
            EntryKind.INCOME -> requireBalanceUpdated(source.id, exactBalance(source.balanceMinor, -entry.amountMinor))
            EntryKind.EXPENSE -> requireBalanceUpdated(source.id, exactBalance(source.balanceMinor, entry.amountMinor))
            EntryKind.TRANSFER -> {
                val target = requireNotNull(entry.transferAccountId?.let { dao.account(it) }) { "Счёт назначения не найден" }
                requireBalanceUpdated(source.id, exactBalance(source.balanceMinor, entry.amountMinor))
                val credit = entry.credit(source, target)
                requireBalanceUpdated(target.id, exactBalance(target.balanceMinor, -credit))
            }
        }
        require(dao.deleteEntry(id) == 1) { "Операция не найдена" }
    }

    suspend fun updateEntry(
        id: Long,
        kind: EntryKind,
        accountId: Long,
        categoryId: Long?,
        transferAccountId: Long?,
        amountMinor: Long,
        note: String,
        occurredAt: Long,
        rate: String? = null,
    ): Long = database.withTransaction {
        val previous = requireNotNull(dao.entry(id)) { "Операция не найдена" }
        if (kind == EntryKind.TRANSFER && previous.kind == kind && previous.accountId == accountId &&
            previous.transferAccountId == transferAccountId && previous.amountMinor == amountMinor &&
            previous.exchangeRate == rate?.trim()?.replace(',', '.')) {
            dao.updateEntry(previous.copy(note = note.trim(), occurredAt = occurredAt))
            return@withTransaction id
        }
        deleteEntry(id)
        when (kind) {
            EntryKind.INCOME -> addIncome(accountId, categoryId, amountMinor, note, occurredAt)
            EntryKind.EXPENSE -> addCategorized(kind, accountId, categoryId, amountMinor, note, occurredAt, rate)
            EntryKind.TRANSFER -> transfer(accountId, requireNotNull(transferAccountId) { "Выберите счёт назначения" }, amountMinor, note, occurredAt, rate)
        }
    }

    suspend fun exportBackup(): String = database.withTransaction {
        FinanceBackupCodec.encode(FinanceBackup(
            formatVersion = 2,
            exportedAt = System.currentTimeMillis(),
            accounts = dao.accounts(true).map { BackupAccount(it.id, it.name, it.currency, it.balanceMinor, it.archived, it.createdAt, it.decimals) },
            budgets = dao.budgets(true).map { BackupBudget(it.id, it.name, it.currency, it.archived) },
            allocations = dao.allocations().map { BackupAllocation(it.budgetId, it.month, it.amountMinor) },
            categories = (dao.categories(CategoryKind.INCOME, true) + dao.categories(CategoryKind.EXPENSE, true)).map { BackupCategory(it.id, it.name, it.kind.name, it.archived, it.createdAt, it.budgetId, it.emoji, it.debitAccountId) },
            entries = dao.entries().map { BackupEntry(it.id, it.kind.name, it.amountMinor, it.accountId, it.transferAccountId, it.categoryId, it.note, it.occurredAt, it.exchangeRate, it.budgetCurrency, it.creditDecimals) },
        ))
    }

    suspend fun exportBackup(output: OutputStream) {
        output.writer(Charsets.UTF_8).use { it.write(exportBackup()) }
    }

    suspend fun restoreBackup(input: InputStream) = restoreBackup(
        input.bufferedReader(Charsets.UTF_8).use { reader ->
            val result = StringBuilder()
            val chunk = CharArray(8 * 1024)
            while (true) {
                val count = reader.read(chunk)
                if (count < 0) break
                require(result.length + count <= MAX_BACKUP_CHARS) { "Резервная копия слишком большая" }
                result.append(chunk, 0, count)
            }
            result.toString()
        },
    )

    suspend fun restoreBackup(document: String) {
        require(document.length <= MAX_BACKUP_CHARS) { "Резервная копия слишком большая" }
        val backup = FinanceBackupCodec.decode(document)
        require(backup.formatVersion in 1..2) { "Неподдерживаемая версия резервной копии" }
        val accounts = backup.accounts.map {
            require(it.id != 0L && it.name.isNotBlank()) { "Некорректный счёт в копии" }
            require(it.decimals in 0..8)
            AccountEntity(it.id, it.name.trim(), normalizeCurrency(it.currency), it.balanceMinor, it.archived, it.createdAt, it.decimals)
        }
        val budgets = backup.budgets.map {
            require(it.id != 0L && it.name.isNotBlank()) { "Некорректный бюджет в копии" }
            BudgetEntity(it.id, it.name.trim(), normalizeCurrency(it.currency), it.archived)
        }
        val budgetIds = budgets.map { it.id }.toSet()
        val accountIds = accounts.map { it.id }.toSet()
        require(accountIds.size == accounts.size && budgetIds.size == budgets.size) { "Повторяющиеся идентификаторы в копии" }
        require(budgets.map { it.name }.toSet().size == budgets.size) { "Повторяющиеся названия бюджетов в копии" }
        val budgetsById = budgets.associateBy { it.id }
        val accountsById = accounts.associateBy { it.id }
        val categories = backup.categories.map {
            require(it.budgetId == null || it.budgetId in budgetIds) { "Категория ссылается на отсутствующий бюджет" }
            require(it.id != 0L && it.name.isNotBlank() && validEmoji(it.emoji)) { "Некорректная категория в копии" }
            require(it.debitAccountId == null || (it.kind == "EXPENSE" && it.debitAccountId in accountIds))
            CategoryEntity(it.id, it.name.trim(), parseCategoryKind(it.kind), it.archived, it.createdAt, it.budgetId, it.emoji.trim(), it.debitAccountId)
        }
        val categoryIds = categories.map { it.id }.toSet()
        require(categoryIds.size == categories.size) { "Повторяющиеся категории в копии" }
        val allocations = backup.allocations.map {
            require(it.budgetId in budgetIds && it.amountMinor >= 0) { "Некорректный бюджет в копии" }
            YearMonth.parse(it.month)
            BudgetAllocationEntity(it.budgetId, it.month, it.amountMinor)
        }
        require(allocations.map { it.budgetId to it.month }.toSet().size == allocations.size) { "Повторяющиеся распределения в копии" }
        val categoriesById = categories.associateBy { it.id }
        val entries = backup.entries.map {
            require(it.id != 0L && it.amountMinor > 0 && it.accountId in accountIds) { "Некорректная операция в копии" }
            val kind = parseEntryKind(it.kind)
            if (kind == EntryKind.TRANSFER) {
                require(it.transferAccountId in accountIds && it.transferAccountId != it.accountId && it.categoryId == null) { "Некорректный перевод в копии" }
                val from = accountsById.getValue(it.accountId).currency
                val to = accountsById.getValue(requireNotNull(it.transferAccountId)).currency
                require(it.budgetCurrency == null && (from != to || it.exchangeRate == null))
                val precision = if (backup.formatVersion == 1) 2 else requireNotNull(it.creditDecimals)
                require(precision in 0..8)
                return@map LedgerEntryEntity(it.id, kind, it.amountMinor, it.accountId, it.transferAccountId,
                    note = it.note, occurredAt = it.occurredAt, exchangeRate = it.exchangeRate, creditDecimals = precision).also { entry ->
                    entry.credit(accountsById.getValue(it.accountId), accountsById.getValue(it.transferAccountId))
                }
            } else {
                require(it.transferAccountId == null) { "Некорректная категория операции" }
                it.categoryId?.let { categoryId ->
                    require(categoryId in categoryIds) { "Некорректная категория операции" }
                    val category = categoriesById.getValue(categoryId)
                    require(category.kind.name == kind.name) { "Тип категории операции не совпадает" }
                    if (kind == EntryKind.EXPENSE && category.budgetId != null) require(budgetsById.getValue(category.budgetId).currency == (it.budgetCurrency ?: accountsById.getValue(it.accountId).currency)) { "Валюта бюджета операции не совпадает" }
                }
            }
            require((it.exchangeRate == null) == (it.budgetCurrency == null))
            if (it.budgetCurrency != null) {
                require(kind == EntryKind.EXPENSE && it.categoryId != null)
                require(normalizeCurrency(it.budgetCurrency) == it.budgetCurrency && it.budgetCurrency != accountsById.getValue(it.accountId).currency)
            }
            LedgerEntryEntity(it.id, kind, it.amountMinor, it.accountId, it.transferAccountId, it.categoryId,
                it.note, it.occurredAt, it.exchangeRate, it.budgetCurrency, budgetMinor(kind, it.amountMinor, accountsById.getValue(it.accountId).decimals, it.exchangeRate))
        }
        require(entries.map { it.id }.toSet().size == entries.size) { "Повторяющиеся операции в копии" }
        database.withTransaction {
            dao.clearEntries(); dao.clearCategories(); dao.clearAllocations(); dao.clearBudgets(); dao.clearAccounts()
            if (accounts.isNotEmpty()) dao.insertAccounts(accounts)
            if (budgets.isNotEmpty()) dao.insertBudgets(budgets)
            if (allocations.isNotEmpty()) dao.insertAllocations(allocations)
            if (categories.isNotEmpty()) dao.insertCategories(categories)
            if (entries.isNotEmpty()) dao.insertEntries(entries)
        }
    }

    suspend fun addIncome(accountId: Long, categoryId: Long?, amountMinor: Long, note: String = "", occurredAt: Long = System.currentTimeMillis()): Long =
        addCategorized(EntryKind.INCOME, accountId, categoryId, amountMinor, note, occurredAt)

    suspend fun addExpense(accountId: Long, categoryId: Long?, amountMinor: Long, note: String = "",
                           occurredAt: Long = System.currentTimeMillis(), rate: String? = null): Long = database.withTransaction {
        val debit = categoryId?.let { dao.category(it)?.debitAccountId } ?: accountId
        addCategorized(EntryKind.EXPENSE, debit, categoryId, amountMinor, note, occurredAt, rate)
    }

    private suspend fun addCategorized(kind: EntryKind, accountId: Long, categoryId: Long?, amountMinor: Long,
                                       note: String, occurredAt: Long, rate: String? = null): Long = database.withTransaction {
        require(amountMinor > 0) { "Amount must be positive" }
        val account = requireNotNull(dao.account(accountId)) { "Account not found" }
        require(!account.archived) { "Счёт в архиве. Выберите другой счёт в настройках категории" }
        val category = categoryId?.let { requireNotNull(dao.category(it)) { "Category not found" } }
        if (category != null) require(!category.archived && category.kind.name == kind.name)
        val budget = if (kind == EntryKind.EXPENSE) category?.budgetId?.let { requireNotNull(dao.budget(it)) } else null
        val target = budget?.currency?.takeIf { it != account.currency }
        val exchange = target?.let { requireNotNull(rate) { "Укажите курс обмена" }.trim().replace(',', '.') }
        val converted = budgetMinor(kind, amountMinor, account.decimals, exchange)
        val delta = if (kind == EntryKind.INCOME) amountMinor else -amountMinor
        val balance = try { Math.addExact(account.balanceMinor, delta) } catch (_: ArithmeticException) {
            throw IllegalArgumentException("Balance overflow")
        }
        dao.setBalance(accountId, balance)
        dao.insertEntry(LedgerEntryEntity(kind = kind, amountMinor = amountMinor, accountId = accountId, categoryId = categoryId, note = note.trim(), occurredAt = occurredAt, exchangeRate = exchange, budgetCurrency = target, budgetAmountMinor = converted))
    }

    suspend fun transfer(fromAccountId: Long, toAccountId: Long, amountMinor: Long, note: String = "", occurredAt: Long = System.currentTimeMillis(), rate: String? = null): Long = database.withTransaction {
        require(amountMinor > 0) { "Amount must be positive" }
        require(fromAccountId != toAccountId) { "Transfer accounts must differ" }
        val from = requireNotNull(dao.account(fromAccountId)) { "Source account not found" }
        val to = requireNotNull(dao.account(toAccountId)) { "Destination account not found" }
        require(!from.archived && !to.archived) { "Account is archived" }
        val exchange = rate?.takeIf { from.currency != to.currency }?.trim()?.replace(',', '.')
        val credit = transferCredit(amountMinor, from.currency, to.currency, exchange, from.decimals, to.decimals)
        val fromBalance = try { Math.subtractExact(from.balanceMinor, amountMinor) } catch (_: ArithmeticException) {
            throw IllegalArgumentException("Source balance overflow")
        }
        val toBalance = try { Math.addExact(to.balanceMinor, credit) } catch (_: ArithmeticException) {
            throw IllegalArgumentException("Destination balance overflow")
        }
        dao.setBalance(fromAccountId, fromBalance)
        dao.setBalance(toAccountId, toBalance)
        dao.insertEntry(LedgerEntryEntity(kind = EntryKind.TRANSFER, amountMinor = amountMinor, accountId = fromAccountId, transferAccountId = toAccountId, note = note.trim(), occurredAt = occurredAt, exchangeRate = exchange, creditDecimals = to.decimals))
    }

    suspend fun accounts(includeArchived: Boolean = false) = dao.accounts(includeArchived)
    suspend fun categories(kind: CategoryKind, includeArchived: Boolean = false) = dao.categories(kind, includeArchived)
    suspend fun entries(accountId: Long? = null, from: Long = Long.MIN_VALUE, to: Long = Long.MAX_VALUE) = dao.entries(accountId, from, to)
    suspend fun totals(accountId: Long? = null, from: Long = Long.MIN_VALUE, to: Long = Long.MAX_VALUE): FinanceTotals {
        return FinanceTotals(
            incomeMinor = saturated(dao.amounts(EntryKind.INCOME, accountId, from, to)),
            expenseMinor = saturated(dao.amounts(EntryKind.EXPENSE, accountId, from, to)),
        )
    }

    suspend fun analytics(
        range: FinanceAnalyticsRange? = null,
        zone: ZoneId = ZoneId.systemDefault(),
        clock: Clock = Clock.system(zone),
        accountIds: Set<Long>? = null,
    ): FinanceAnalyticsReport {
        val resolvedRange = range ?: FinanceAnalyticsRange.currentMonth(java.time.LocalDate.now(clock.withZone(zone)))
        val from = resolvedRange.startInclusive?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
        val to = resolvedRange.endInclusive?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()?.minus(1) ?: Long.MAX_VALUE
        return FinanceAnalyticsCalculator.calculate(
            entries = dao.entries(from = from, to = to).forAccounts(accountIds),
            accounts = dao.accounts(includeArchived = true),
            categories = dao.categories(CategoryKind.INCOME, true) + dao.categories(CategoryKind.EXPENSE, true),
            requestedRange = resolvedRange,
            zone = zone,
            clock = clock,
        )
    }

    suspend fun exportAnalytics(
        range: FinanceAnalyticsRange? = null,
        format: FinanceReportExporter.Format,
        zone: ZoneId = ZoneId.systemDefault(),
        clock: Clock = Clock.system(zone),
        accountIds: Set<Long>? = null,
    ): String = FinanceReportExporter.export(analytics(range, zone, clock, accountIds), format)

    private fun saturated(values: List<Long>): Long = values.fold(0L) { total, value ->
        if (Long.MAX_VALUE - total < value) Long.MAX_VALUE else total + value
    }

    private fun normalizeCurrency(value: String): String {
        val normalized = value.trim().uppercase()
        require(validFinanceCurrency(normalized)) { "Некорректная валюта в копии" }
        return normalized
    }

    private fun validEmoji(value: String): Boolean {
        val codePoints = value.trim().codePoints().toArray()
        if (codePoints.isEmpty() || codePoints.size > 12) return false
        var hasEmoji = false
        for (codePoint in codePoints) {
            val emojiBase = codePoint in 0x1F000..0x1FAFF || codePoint in 0x2600..0x27BF ||
                codePoint in 0x2300..0x23FF || codePoint in 0x2B00..0x2BFF || codePoint in 0x2190..0x21FF
            val joinerOrStyle = codePoint == 0x200D || codePoint == 0xFE0F || codePoint == 0x20E3
            if (!emojiBase && !joinerOrStyle) return false
            hasEmoji = hasEmoji || emojiBase
        }
        return hasEmoji
    }
    private fun parseCategoryKind(value: String) = runCatching { CategoryKind.valueOf(value) }
        .getOrElse { throw IllegalArgumentException("Некорректный тип категории в копии") }
    private fun parseEntryKind(value: String) = runCatching { EntryKind.valueOf(value) }
        .getOrElse { throw IllegalArgumentException("Некорректный тип операции в копии") }
    private suspend fun requireBalanceUpdated(id: Long, balance: Long) {
        require(dao.setBalance(id, balance) == 1) { "Счёт операции не найден" }
    }
    private fun exactBalance(balance: Long, delta: Long): Long = try {
        Math.addExact(balance, delta)
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException("Удаление операции приведёт к переполнению баланса")
    }

    private companion object { const val MAX_BACKUP_CHARS = 16 * 1024 * 1024 }
}

internal fun validFinanceCurrency(code: String) =
    code == "BTC" || code == "USDT" || (code.length == 3 && runCatching { Currency.getInstance(code) }.isSuccess)

internal fun rescale(amount: Long, from: Int, to: Int): Long = try {
    java.math.BigDecimal.valueOf(amount, from).movePointRight(to).longValueExact()
} catch (_: ArithmeticException) {
    throw IllegalArgumentException("Невозможно изменить точность без потери суммы. Проверьте баланс и операции.")
}

internal fun List<AccountEntity>.precision(currency: String) =
    filter { it.currency == currency }.maxOfOrNull { it.decimals } ?: 2

private fun budgetMinor(kind: EntryKind, amount: Long, decimals: Int, rate: String?): Long? = when {
    kind != EntryKind.EXPENSE -> null
    rate != null -> convertedMinor(amount, rate, sourceDecimals = decimals)
    decimals == 2 -> null
    else -> java.math.BigDecimal.valueOf(amount, decimals).setScale(2, java.math.RoundingMode.HALF_UP).movePointRight(2).longValueExact()
}

// A transfer keeps its original rounding even after the receiving account gains precision.
internal fun LedgerEntryEntity.credit(source: AccountEntity, target: AccountEntity): Long {
    val precision = creditDecimals ?: 2
    val original = transferCredit(amountMinor, source.currency, target.currency, exchangeRate, source.decimals, precision)
    return rescale(original, precision, target.decimals)
}

// RUB pairs are always quoted in rubles per foreign unit, including on reversal.
internal fun transferCredit(amount: Long, from: String, to: String, rate: String?, sourceDecimals: Int = 2, targetDecimals: Int = 2): Long {
    if (from == to) return rescale(amount, sourceDecimals, targetDecimals)
    return convertedMinor(amount, requireNotNull(rate) { "Укажите курс обмена" }, divide = from == "RUB", sourceDecimals, targetDecimals)
}

internal fun convertedMinor(amount: Long, rate: String, divide: Boolean = false, sourceDecimals: Int = 2, targetDecimals: Int = 2): Long {
    require(rate.matches(Regex("[0-9]{1,12}([.,][0-9]{1,12})?"))) { "Укажите курс больше нуля, до 12 знаков после запятой" }
    val decimal = rate.replace(',', '.').toBigDecimal()
    require(decimal.signum() > 0) { "Курс должен быть больше нуля" }
    val scaled = java.math.BigDecimal.valueOf(amount, sourceDecimals).movePointRight(targetDecimals)
    val rounded = if (divide) scaled.divide(decimal, 0, java.math.RoundingMode.HALF_UP)
        else decimal.multiply(scaled).setScale(0, java.math.RoundingMode.HALF_UP)
    require(rounded.signum() > 0 && rounded <= Long.MAX_VALUE.toBigDecimal()) { "Проверьте курс и сумму списания" }
    return rounded.longValueExact()
}

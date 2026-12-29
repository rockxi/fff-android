package ru.rockxi.fff.data.finance

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.YearMonth
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class FinanceRepositoryTest {
    private lateinit var db: FinanceDatabase
    private lateinit var repo: FinanceRepository

    @Before fun setUp() {
        db = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext())
        repo = FinanceRepository(db)
    }

    @Test fun editingExpenseCategoryKeepsOneDebitAndUpdatesBudgetConversion() = runBlocking {
        val wallet = repo.createAccount("Кошелёк", "USDT", 10_000)
        val cafe = repo.createCategory("Кафе", CategoryKind.EXPENSE)
        val taxi = repo.createCategory("Такси", CategoryKind.EXPENSE)
        val budget = repo.createBudget("Дом", "RUB")
        val groceries = repo.createCategory("Продукты", CategoryKind.EXPENSE, budget)
        val original = repo.addExpense(wallet, cafe, 100, "Чек", 123L)
        suspend fun change(id: Long, category: Long?, rate: String? = null) =
            repo.updateEntry(id, EntryKind.EXPENSE, wallet, category, null, 100, "Чек", 123L, rate)

        val changed = change(original, taxi)
        assertEquals(taxi, repo.entries().single().categoryId)
        assertEquals(9_900L, repo.accounts().single().balanceMinor)

        assertFails { change(changed, groceries) }
        assertEquals(taxi, repo.entries().single().categoryId)
        val budgeted = change(changed, groceries, "90,50")
        assertEquals(groceries, repo.entries().single().categoryId)
        assertEquals(9_050L, repo.entries().single().budgetAmountMinor)

        change(budgeted, null)
        val cleared = repo.entries().single()
        assertEquals(null, cleared.categoryId)
        assertEquals(null, cleared.budgetAmountMinor)
        assertEquals(null, cleared.exchangeRate)
        assertEquals(9_900L, repo.accounts().single().balanceMinor)
    }

    @Test fun foreignExpenseUsesBoundAccountAndHistoricalRate() = runBlocking {
        val rub = repo.createAccount("Ежедневные", "RUB", 50000)
        val usd = repo.createAccount("Валютный", "USD", 20000)
        val budget = repo.createBudget("Семья", "RUB")
        val month = YearMonth.of(2026, 12)
        repo.allocate(budget, month, 1000000)
        val category = repo.createCategory("Часы", CategoryKind.EXPENSE, budget, debitAccountId = usd)
        val date = month.atDay(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        for (bad in listOf(null, "0", "-1", "1e99", "0.00000001")) {
            assertFails { repo.addExpense(rub, category, 10000, occurredAt = date, rate = bad) }
        }
        repo.addExpense(rub, category, 10000, occurredAt = date, rate = "92,50")
        assertEquals(50000L, repo.accounts().single { it.id == rub }.balanceMinor)
        assertEquals(10000L, repo.accounts().single { it.id == usd }.balanceMinor)
        assertEquals(75000L, repo.budgetStatus(budget, month, ZoneOffset.UTC).remainingMinor)
        repo.restoreBackup(repo.exportBackup())
        assertEquals(usd, repo.categories(CategoryKind.EXPENSE).single().debitAccountId)
        val entry = repo.entries().single()
        assertEquals("92.50", entry.exchangeRate)
        assertEquals(925000L, entry.budgetAmountMinor)
        assertFails { repo.updateEntry(entry.id, entry.kind, usd, category, null, 101, "", date, "0") }
        val replacement = repo.updateEntry(entry.id, entry.kind, usd, category, null, 101, "", date, "90.5")
        assertEquals(9141L, repo.budgetStatus(budget, month, ZoneOffset.UTC).spentMinor)
        repo.deleteEntry(replacement)
        assertEquals(20000L, repo.accounts().single { it.id == usd }.balanceMinor)
        assertEquals(0L, repo.budgetStatus(budget, month, ZoneOffset.UTC).spentMinor)
    }

    @Test fun exchangeTransferRoundTripsAndReversesBothCurrencies() = runBlocking {
        val rub = repo.createAccount("Карта", "RUB", 2_000_000)
        val usd = repo.createAccount("Доллары", "USD")
        val usdt = repo.createAccount("Кошелёк", "usdt")
        assertEquals("USDT", repo.accounts().single { it.id == usdt }.currency)
        for (invalid in listOf(null, "0", "-1", "1e3", "92,1.2")) {
            assertFails { repo.transfer(rub, usd, 925000, rate = invalid) }
        }
        val id = repo.transfer(rub, usd, 925000, rate = "92,50")
        suspend fun balance(account: Long) = repo.accounts().single { it.id == account }.balanceMinor
        assertEquals(1_075_000L, balance(rub))
        assertEquals(10000L, balance(usd))
        repo.restoreBackup(repo.exportBackup())
        assertEquals("92.50", repo.entries().single().exchangeRate)
        assertFails { repo.updateEntry(id, EntryKind.TRANSFER, rub, null, usdt, 925000, "", 1L, "0") }
        assertEquals(10000L, balance(usd))
        val changed = repo.updateEntry(id, EntryKind.TRANSFER, rub, null, usdt, 900000, "", 1L, "90")
        assertEquals(0L, balance(usd))
        assertEquals(10000L, balance(usdt))
        val reverse = repo.transfer(usdt, rub, 101, rate = "90.5")
        assertEquals(1_109_141L, balance(rub))
        repo.deleteEntry(reverse)
        repo.deleteEntry(changed)
        assertEquals(2_000_000L, balance(rub))
        assertEquals(0L, balance(usdt))
        assertEquals(9950L, transferCredit(10000, "USD", "USDT", "0.995"))
    }

    @Test fun satoshiSurvivesPrecisionChangesAndBackups() = runBlocking {
        val btc = repo.createAccount("Wallet", "BTC", 1, 2)
        val rub = repo.createAccount("Cash", "RUB", 1000000)
        repo.setDecimals(btc, 8)
        repo.addIncome(btc, null, 1)
        val transfer = repo.transfer(rub, btc, 100000, rate="10000000")
        repo.restoreBackup(repo.exportBackup())
        suspend fun wallet() = repo.accounts().single { it.id == btc }
        assertEquals(1010001L, wallet().balanceMinor)
        assertFails { repo.setDecimals(btc, 2) }
        assertEquals(8, wallet().decimals)
        repo.deleteEntry(transfer)
        assertEquals(1000001L, wallet().balanceMinor)
        val summary = repo.analytics(FinanceAnalyticsRange.preset(FinanceAnalyticsPreset.ALL_TIME)).currencies.single()
        assertEquals(8, summary.decimals)
        assertEquals(1L, summary.incomeMinor)
        repo.addExpense(btc, null, 1)
        assertEquals(1000000L, wallet().balanceMinor)
        assertFails { repo.setDecimals(btc, 2) }
    }

    @Test fun increasingTargetPrecisionPreservesHistoricalRounding() = runBlocking {
        val rub = repo.createAccount("Cash", "RUB", 10000)
        val btc = repo.createAccount("Old", "BTC", 0)
        val id = repo.transfer(rub, btc, 10000, rate="3000")
        repo.setDecimals(btc, 8)
        assertEquals(3000000L, repo.accounts().single { it.id == btc }.balanceMinor)
        repo.updateEntry(id, EntryKind.TRANSFER, rub, null, btc, 10000, "note", 1, "3000")
        repo.deleteEntry(id)
        assertEquals(0L, repo.accounts().single { it.id == btc }.balanceMinor)
    }

    @After fun tearDown() = db.close()

    @Test fun accountAndCategoryCrudIncludingArchive() = runBlocking {
        val account = repo.createAccount(" Cash ", "rub", 1_000)
        val category = repo.createCategory(" Food ", CategoryKind.EXPENSE)
        assertEquals("Cash", repo.accounts().single().name)
        assertEquals("RUB", repo.accounts().single().currency)
        assertEquals("Food", repo.categories(CategoryKind.EXPENSE).single().name)

        repo.archiveAccount(account)
        repo.archiveCategory(category)
        assertTrue(repo.accounts().isEmpty())
        assertTrue(repo.categories(CategoryKind.EXPENSE).isEmpty())
        assertEquals(1, repo.accounts(includeArchived = true).size)
        assertEquals(1, repo.categories(CategoryKind.EXPENSE, includeArchived = true).size)
    }

    @Test fun categoryCanBeEditedAndExpenseHistoryProtectsBudgetCurrency() = runBlocking {
        val rubBudget = repo.budgets().first { it.currency == "RUB" }
        val otherRub = repo.createBudget("Другой", "RUB")
        val usdBudget = repo.createBudget("USD budget", "USD")
        val account = repo.createAccount("Cash", "RUB", 1_000)
        val category = repo.createCategory("Food", CategoryKind.EXPENSE, rubBudget.id, "🍔")
        repo.addExpense(account, category, 100)

        repo.updateCategory(category, "Продукты", otherRub, "🛒")
        assertEquals("Продукты", repo.categories(CategoryKind.EXPENSE).single { it.id == category }.name)
        assertEquals("🛒", repo.categories(CategoryKind.EXPENSE).single { it.id == category }.emoji)
        assertEquals(otherRub, repo.categories(CategoryKind.EXPENSE).single { it.id == category }.budgetId)
        assertFails { repo.updateCategory(category, "Food", usdBudget, "🍜") }
        val unchanged = repo.categories(CategoryKind.EXPENSE).single { it.id == category }
        assertEquals(otherRub, unchanged.budgetId)
        assertEquals("Продукты", unchanged.name)
        assertEquals("🛒", unchanged.emoji)
    }

    @Test fun categoryEditRulesAllowSafeMovesAndRejectArchivedTargetsAndInvalidEmoji() = runBlocking {
        val rub = repo.budgets().first()
        val usd = repo.createBudget("USD", "USD")
        val noHistory = repo.createCategory("Draft", CategoryKind.EXPENSE, rub.id, "📝")
        repo.updateCategory(noHistory, "Travel", usd, "👨‍👩‍👧‍👦")
        assertEquals(usd, repo.categories(CategoryKind.EXPENSE).single { it.id == noHistory }.budgetId)

        val account = repo.createAccount("Cash", "RUB")
        val income = repo.createCategory("Salary", CategoryKind.INCOME, rub.id, "💰")
        repo.addIncome(account, income, 100)
        repo.updateCategory(income, "Salary updated", usd, "💵")
        assertEquals(usd, repo.categories(CategoryKind.INCOME).single { it.id == income }.budgetId)

        repo.archiveBudget(rub.id)
        assertFails { repo.createCategory("Blocked", CategoryKind.EXPENSE, rub.id, "🍔") }
        assertFails { repo.updateCategory(noHistory, "Blocked", rub.id, "🍔") }
        assertFails { repo.updateCategory(noHistory, "Bad emoji", usd, "text") }
        repo.archiveCategory(noHistory)
        assertFails { repo.updateCategory(noHistory, "Archived", usd, "🍜") }
    }

    @Test fun freshDatabaseSeedsNamedRubBudgets() = runBlocking {
        assertEquals(listOf("Аринка", "Общие", "Ежедневные"), repo.budgets().map { it.name })
        assertTrue(repo.budgets().all { it.currency == "RUB" })
    }

    @Test fun allocationSpentRemainingRespectMonthAndBudget() = runBlocking {
        val daily = repo.budgets().single { it.name == "Ежедневные" }
        val common = repo.budgets().single { it.name == "Общие" }
        val account = repo.createAccount("Cash", "RUB", 100_000)
        val food = repo.createCategory("Food", CategoryKind.EXPENSE, daily.id)
        val rent = repo.createCategory("Rent", CategoryKind.EXPENSE, common.id)
        val month = YearMonth.of(2026, 9)
        repo.allocate(daily.id, month, 30_000)
        repo.addExpense(account, food, 5_000, occurredAt = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        repo.addExpense(account, food, 2_000, occurredAt = month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        repo.addExpense(account, rent, 9_000, occurredAt = month.atDay(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())

        val status = repo.budgetStatus(daily.id, month, ZoneOffset.UTC)
        assertEquals(30_000, status.allocatedMinor)
        assertEquals(5_000, status.spentMinor)
        assertEquals(25_000, status.remainingMinor)
        assertEquals(2_000, repo.budgetStatus(daily.id, month.plusMonths(1), ZoneOffset.UTC).spentMinor)
    }

    @Test fun categoryWithoutBudgetCanBeCreatedEditedAndDoesNotAffectBudgetTotals() = runBlocking {
        val daily = repo.budgets().single { it.name == "Ежедневные" }
        val account = repo.createAccount("Cash", "RUB", 10_000)
        val category = repo.createCategory("Coffee", CategoryKind.EXPENSE, budgetId = null, emoji = "☕")
        val month = YearMonth.of(2026, 9)
        val occurredAt = month.atDay(3).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        assertEquals(null, repo.categories(CategoryKind.EXPENSE).single { it.id == category }.budgetId)
        repo.addExpense(account, category, 500, occurredAt = occurredAt)
        assertEquals(9_500, repo.accounts().single { it.id == account }.balanceMinor)
        assertEquals(500, repo.totals().expenseMinor)
        assertEquals(0, repo.budgetStatus(daily.id, month, ZoneOffset.UTC).spentMinor)

        repo.updateCategory(category, "Daily coffee", daily.id, "🥤")
        assertEquals(daily.id, repo.categories(CategoryKind.EXPENSE).single { it.id == category }.budgetId)
        repo.updateCategory(category, "Coffee", null, "☕")
        assertEquals(null, repo.categories(CategoryKind.EXPENSE).single { it.id == category }.budgetId)
        assertEquals(0, repo.budgetStatus(daily.id, month, ZoneOffset.UTC).spentMinor)
    }

    @Test fun outOfBudgetIncomeAndExpenseChangeBalanceButNeverBudgetStatus() = runBlocking {
        val daily = repo.budgets().single { it.name == "Ежедневные" }
        val account = repo.createAccount("Cash", "RUB", 10_000)
        val month = YearMonth.of(2026, 9)
        val occurredAt = month.atDay(10).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        repo.allocate(daily.id, month, 8_000)

        repo.addIncome(account, null, 2_000, occurredAt = occurredAt)
        repo.addExpense(account, null, 750, occurredAt = occurredAt)

        assertEquals(11_250, repo.accounts().single { it.id == account }.balanceMinor)
        assertTrue(repo.entries().filter { it.kind != EntryKind.TRANSFER }.all { it.categoryId == null })
        val status = repo.budgetStatus(daily.id, month, ZoneOffset.UTC)
        assertEquals(0, status.spentMinor)
        assertEquals(8_000, status.remainingMinor)
        val analytics = repo.analytics(
            FinanceAnalyticsRange.custom(month.atDay(1), month.atEndOfMonth()),
            ZoneOffset.UTC,
        ).currencies.single()
        assertEquals(750, analytics.expenseMinor)
        assertEquals(OUT_OF_BUDGET_CATEGORY_NAME, analytics.expensesByCategory.single().categoryName)
        assertEquals(OUT_OF_BUDGET_CATEGORY_EMOJI, analytics.expensesByCategory.single().emoji)
    }

    @Test fun backupRoundTripPreservesOutOfBudgetMarker() = runBlocking {
        val account = repo.createAccount("Cash", "RUB", 1_000)
        repo.addExpense(account, null, 125, "outside")
        val document = repo.exportBackup()

        repo.restoreBackup(document.byteInputStream())

        val entry = repo.entries().single { it.note == "outside" }
        assertEquals(EntryKind.EXPENSE, entry.kind)
        assertEquals(null, entry.categoryId)
        assertEquals(875, repo.accounts().single { it.id == account }.balanceMinor)
    }

    @Test fun expenseRequiresAccountAndBudgetCurrencyMatch() = runBlocking {
        val rubBudget = repo.budgets().first()
        val usd = repo.createAccount("USD", "USD", 100)
        val category = repo.createCategory("Food", CategoryKind.EXPENSE, rubBudget.id)
        assertFails { repo.addExpense(usd, category, 1) }
    }

    @Test fun sqliteForeignKeyRejectsDanglingCategoryBudget() = runBlocking {
        assertDatabaseRejects {
            db.financeDao().insertCategory(CategoryEntity(name = "Invalid", kind = CategoryKind.EXPENSE, budgetId = 999_999))
        }
    }

    @Test fun migrationFromV1PreservesDataAndAssignsFallbackBudget() = runBlocking {
        db.close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-v1-${System.nanoTime()}.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(sql: androidx.sqlite.db.SupportSQLiteDatabase) {
                    sql.execSQL("CREATE TABLE accounts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, currency TEXT NOT NULL, balanceMinor INTEGER NOT NULL, archived INTEGER NOT NULL, createdAt INTEGER NOT NULL)")
                    sql.execSQL("CREATE TABLE categories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, archived INTEGER NOT NULL, createdAt INTEGER NOT NULL)")
                    sql.execSQL("CREATE TABLE ledger_entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, kind TEXT NOT NULL, amountMinor INTEGER NOT NULL, accountId INTEGER NOT NULL, transferAccountId INTEGER, categoryId INTEGER, note TEXT NOT NULL, occurredAt INTEGER NOT NULL, FOREIGN KEY(accountId) REFERENCES accounts(id) ON DELETE RESTRICT, FOREIGN KEY(transferAccountId) REFERENCES accounts(id) ON DELETE RESTRICT, FOREIGN KEY(categoryId) REFERENCES categories(id) ON DELETE RESTRICT)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_accountId ON ledger_entries(accountId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_transferAccountId ON ledger_entries(transferAccountId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_categoryId ON ledger_entries(categoryId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_occurredAt ON ledger_entries(occurredAt)")
                    sql.execSQL("CREATE TRIGGER ledger_entries_validate_insert BEFORE INSERT ON ledger_entries BEGIN SELECT CASE WHEN NEW.amountMinor <= 0 THEN RAISE(ABORT, 'amount must be positive') END; END")
                    sql.execSQL("INSERT INTO accounts VALUES (7,'Cash','RUB',900,0,1)")
                    sql.execSQL("INSERT INTO accounts VALUES (10,'Dollar','USD',900,0,1)")
                    sql.execSQL("INSERT INTO categories VALUES (${Long.MIN_VALUE},'Occupied negative','EXPENSE',0,1)")
                    sql.execSQL("INSERT INTO categories VALUES (${Long.MAX_VALUE},'Food','EXPENSE',0,1)")
                    sql.execSQL("INSERT INTO ledger_entries VALUES (9,'EXPENSE',100,7,NULL,${Long.MAX_VALUE},'old',1)")
                    sql.execSQL("INSERT INTO ledger_entries VALUES (11,'EXPENSE',50,10,NULL,${Long.MAX_VALUE},'old-usd',1)")
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build(),
        )
        helper.writableDatabase
        helper.close()

        val migrated = Room.databaseBuilder(context, FinanceDatabase::class.java, name)
            .addMigrations(FinanceDatabase.MIGRATION_1_2, FinanceDatabase.MIGRATION_2_3, FinanceDatabase.MIGRATION_3_4, FinanceDatabase.MIGRATION_4_5, FinanceDatabase.MIGRATION_5_6).build()
        try {
            val dao = migrated.financeDao()
            assertEquals(900, dao.account(7)!!.balanceMinor)
            assertEquals("Food", dao.category(Long.MAX_VALUE)!!.name)
            assertEquals(2L, dao.category(Long.MAX_VALUE)!!.budgetId)
            val migratedEntries = dao.entries()
            assertEquals(setOf(9L, 11L), migratedEntries.map { it.id }.toSet())
            assertEquals(setOf("old", "old-usd"), migratedEntries.map { it.note }.toSet())
            assertTrue(dao.budgets().map { it.name }.containsAll(listOf("Аринка", "Общие", "Ежедневные", "Общие (USD)")))
            val rubEntry = migratedEntries.single { it.id == 9L }
            val usdEntry = migratedEntries.single { it.id == 11L }
            assertTrue(rubEntry.categoryId != usdEntry.categoryId)
            val rubCategory = dao.category(rubEntry.categoryId!!)!!
            val usdCategory = dao.category(usdEntry.categoryId!!)!!
            assertEquals(Long.MIN_VALUE + 1, usdCategory.id)
            assertEquals("RUB", dao.budget(rubCategory.budgetId!!)!!.currency)
            assertEquals("USD", dao.budget(usdCategory.budgetId!!)!!.currency)
            val migratedRepo = FinanceRepository(migrated)
            val january1970 = YearMonth.of(1970, 1)
            assertEquals(100, migratedRepo.budgetStatus(rubCategory.budgetId!!, january1970, ZoneOffset.UTC).spentMinor)
            assertEquals(50, migratedRepo.budgetStatus(usdCategory.budgetId!!, january1970, ZoneOffset.UTC).spentMinor)
            assertDatabaseRejects {
                dao.insertEntry(LedgerEntryEntity(kind = EntryKind.EXPENSE, amountMinor = 1, accountId = 10, categoryId = Long.MAX_VALUE))
            }
        } finally {
            migrated.close()
            context.deleteDatabase(name)
            db = FinanceDatabase.inMemory(context)
            repo = FinanceRepository(db)
        }
    }

    @Test fun incomeExpenseTransferBalancesFiltersAndTotals() = runBlocking {
        val cash = repo.createAccount("Cash", "RUB", 10_000)
        val bank = repo.createAccount("Bank", "RUB")
        val salary = repo.createCategory("Salary", CategoryKind.INCOME)
        val food = repo.createCategory("Food", CategoryKind.EXPENSE)
        repo.addIncome(cash, salary, 5_000, occurredAt = 100)
        repo.addExpense(cash, food, 2_000, occurredAt = 200)
        repo.transfer(cash, bank, 4_000, occurredAt = 300)

        val accounts = repo.accounts().associateBy { it.id }
        assertEquals(9_000, accounts.getValue(cash).balanceMinor)
        assertEquals(4_000, accounts.getValue(bank).balanceMinor)
        assertEquals(listOf(EntryKind.TRANSFER, EntryKind.EXPENSE), repo.entries(cash, from = 150).map { it.kind })
        assertEquals(1, repo.entries(bank).size)
        val totals = repo.totals(from = 0, to = 250)
        assertEquals(5_000, totals.incomeMinor)
        assertEquals(2_000, totals.expenseMinor)
    }

    @Test fun updateEntryChangesFieldsDateAndBalancesAtomically() = runBlocking {
        val cash = repo.createAccount("Cash", "RUB", 10_000)
        val bank = repo.createAccount("Bank", "RUB", 1_000)
        val food = repo.createCategory("Food", CategoryKind.EXPENSE)
        val salary = repo.createCategory("Salary", CategoryKind.INCOME)
        val original = repo.addExpense(cash, food, 2_000, "old", occurredAt = 100)

        val replacement = repo.updateEntry(original, EntryKind.INCOME, bank, salary, null, 3_000, "edited", 999)

        assertEquals(10_000, repo.accounts().single { it.id == cash }.balanceMinor)
        assertEquals(4_000, repo.accounts().single { it.id == bank }.balanceMinor)
        val entry = repo.entries().single()
        assertEquals(replacement, entry.id)
        assertEquals(EntryKind.INCOME, entry.kind)
        assertEquals(999, entry.occurredAt)
        assertEquals("edited", entry.note)
    }

    @Test fun failedEntryUpdateRestoresOriginalEntryAndBalances() = runBlocking {
        val cash = repo.createAccount("Cash", "RUB", 10_000)
        val usd = repo.createAccount("USD", "USD", 5_000)
        val food = repo.createCategory("Food", CategoryKind.EXPENSE)
        val original = repo.addExpense(cash, food, 2_000, "original", occurredAt = 100)

        assertFails { repo.updateEntry(original, EntryKind.TRANSFER, cash, null, usd, 3_000, "invalid", 999) }

        assertEquals(8_000, repo.accounts().single { it.id == cash }.balanceMinor)
        assertEquals(5_000, repo.accounts().single { it.id == usd }.balanceMinor)
        val entry = repo.entries().single()
        assertEquals(original, entry.id)
        assertEquals("original", entry.note)
        assertEquals(100, entry.occurredAt)
    }

    @Test fun rejectsInvalidAmountCurrencyAndTransfer() = runBlocking {
        assertFails { repo.createAccount("Cash", "not-money") }
        val rub = repo.createAccount("RUB", "RUB")
        val usd = repo.createAccount("USD", "USD")
        val food = repo.createCategory("Food", CategoryKind.EXPENSE)
        assertFails { repo.addExpense(rub, food, 0) }
        assertFails { repo.transfer(rub, rub, 1) }
        assertFails { repo.transfer(rub, usd, 1) }
    }

    @Test fun rejectsWrongCategoryKindAndArchivedEntities() = runBlocking {
        val account = repo.createAccount("Cash", "RUB")
        val income = repo.createCategory("Salary", CategoryKind.INCOME)
        assertFails { repo.addExpense(account, income, 100) }
        repo.archiveAccount(account)
        assertFails { repo.addIncome(account, income, 100) }
    }

    @Test fun rejectsBalanceOverflowWithoutPartialMutation() = runBlocking {
        val full = repo.createAccount("Full", "RUB", Long.MAX_VALUE)
        val other = repo.createAccount("Other", "RUB", 1)
        val income = repo.createCategory("Income", CategoryKind.INCOME)
        assertFails { repo.addIncome(full, income, 1) }
        assertFails { repo.transfer(other, full, 1) }
        assertEquals(Long.MAX_VALUE, repo.accounts().first { it.id == full }.balanceMinor)
        assertEquals(1, repo.accounts().first { it.id == other }.balanceMinor)
        assertTrue(repo.entries().isEmpty())
    }

    @Test fun totalsSaturateInsteadOfOverflowing() = runBlocking {
        val account = repo.createAccount("Cash", "RUB")
        val income = repo.createCategory("Income", CategoryKind.INCOME)
        // Directly restore the balance between valid entries so their aggregate exceeds Long.MAX_VALUE.
        repo.addIncome(account, income, Long.MAX_VALUE)
        db.financeDao().setBalance(account, 0)
        repo.addIncome(account, income, 1)
        assertEquals(Long.MAX_VALUE, repo.totals().incomeMinor)
    }

    @Test fun sqliteBoundaryAllowsOutOfBudgetAndRejectsMalformedRawDaoEntries() = runBlocking {
        val account = repo.createAccount("Cash", "RUB")
        val category = repo.createCategory("Food", CategoryKind.EXPENSE)
        val dao = db.financeDao()
        assertDatabaseRejects { dao.insertEntry(LedgerEntryEntity(kind = EntryKind.EXPENSE, amountMinor = 0, accountId = account, categoryId = category)) }
        dao.insertEntry(LedgerEntryEntity(kind = EntryKind.INCOME, amountMinor = 1, accountId = account))
        assertDatabaseRejects { dao.insertEntry(LedgerEntryEntity(kind = EntryKind.INCOME, amountMinor = 1, accountId = account, categoryId = category)) }
        assertDatabaseRejects { dao.insertEntry(LedgerEntryEntity(kind = EntryKind.TRANSFER, amountMinor = 1, accountId = account, transferAccountId = account)) }
        assertDatabaseRejects { dao.insertEntry(LedgerEntryEntity(kind = EntryKind.TRANSFER, amountMinor = 1, accountId = account, transferAccountId = account + 1, categoryId = category)) }
        assertEquals(1, dao.entries().size)
        assertEquals(null, dao.entries().single().categoryId)
    }

    @Test fun sqliteBoundaryRejectsUnknownEntryKind() = runBlocking {
        val account = repo.createAccount("Cash", "RUB")
        assertDatabaseRejects {
            db.openHelper.writableDatabase.execSQL(
                "INSERT INTO ledger_entries(kind, amountMinor, accountId, transferAccountId, categoryId, note, occurredAt) VALUES ('UNKNOWN', 1, ?, NULL, NULL, '', 1)",
                arrayOf(account),
            )
        }
        assertTrue(db.financeDao().entries().isEmpty())
    }

    @Test fun operationDeletionReversesIncomeExpenseAndTransferAtomically() = runBlocking {
        val cash = repo.createAccount("Cash", "RUB", 1_000)
        val card = repo.createAccount("Card", "RUB")
        val salary = repo.createCategory("Salary", CategoryKind.INCOME, emoji = "💰")
        val food = repo.createCategory("Food", CategoryKind.EXPENSE, emoji = "🍜")
        val income = repo.addIncome(cash, salary, 100)
        val expense = repo.addExpense(cash, food, 40)
        val transfer = repo.transfer(cash, card, 60)

        repo.deleteEntry(transfer)
        assertEquals(1_060, repo.accounts().single { it.id == cash }.balanceMinor)
        assertEquals(0, repo.accounts().single { it.id == card }.balanceMinor)
        repo.deleteEntry(expense)
        assertEquals(1_100, repo.accounts().single { it.id == cash }.balanceMinor)
        repo.deleteEntry(income)
        assertEquals(1_000, repo.accounts().single { it.id == cash }.balanceMinor)
        assertTrue(repo.entries().isEmpty())
    }

    @Test fun operationDeletionOverflowRollsBackBalanceAndHistory() = runBlocking {
        val account = repo.createAccount("Cash", "RUB")
        val income = repo.createCategory("Salary", CategoryKind.INCOME)
        val entry = repo.addIncome(account, income, 1)
        db.financeDao().setBalance(account, Long.MIN_VALUE)

        assertFails { repo.deleteEntry(entry) }

        assertEquals(Long.MIN_VALUE, repo.accounts().single { it.id == account }.balanceMinor)
        assertEquals(entry, repo.entries().single().id)
    }

    @Test fun permanentDeletionRequiresArchiveAndNoDependencies() = runBlocking {
        val budget = repo.createBudget("Trip", "RUB")
        val category = repo.createCategory("Tickets", CategoryKind.EXPENSE, budget, "✈️")
        val account = repo.createAccount("Cash", "RUB", 100)
        val entry = repo.addExpense(account, category, 10)
        assertFails { repo.deleteAccount(account) }
        repo.archiveAccount(account)
        assertFails { repo.deleteAccount(account) }
        repo.archiveCategory(category)
        assertFails { repo.deleteCategory(category) }
        repo.archiveBudget(budget)
        assertFails { repo.deleteBudget(budget) }

        repo.deleteEntry(entry)
        repo.deleteAccount(account)
        repo.deleteCategory(category)
        repo.allocate(budget, YearMonth.of(2026, 9), 100)
        assertFails { repo.deleteBudget(budget) }
        repo.removeAllocation(budget, YearMonth.of(2026, 9))
        repo.deleteBudget(budget)
        assertTrue(repo.accounts(true).none { it.id == account })
        assertTrue(repo.categories(CategoryKind.EXPENSE, true).none { it.id == category })
        assertTrue(repo.budgets(true).none { it.id == budget })
    }

    @Test fun backupRoundTripPreservesEveryTableArchiveIdAndEmoji() = runBlocking {
        val budget = repo.createBudget("Travel", "USD")
        val account = repo.createAccount("Wallet", "USD", 1_000)
        val category = repo.createCategory("Flights", CategoryKind.EXPENSE, budget, "🛫")
        repo.allocate(budget, YearMonth.of(2026, 10), 900)
        val entry = repo.addExpense(account, category, 125, "ticket", 123456)
        repo.archiveAccount(account)
        repo.archiveCategory(category)
        repo.archiveBudget(budget)
        val document = repo.exportBackup()
        val extra = repo.createAccount("Must disappear", "RUB")

        repo.restoreBackup(document.byteInputStream())

        assertTrue(repo.accounts(true).none { it.id == extra })
        assertEquals(AccountEntity(account, "Wallet", "USD", 875, true, repo.accounts(true).single { it.id == account }.createdAt), repo.accounts(true).single { it.id == account })
        assertEquals("🛫", repo.categories(CategoryKind.EXPENSE, true).single { it.id == category }.emoji)
        assertTrue(repo.budgets(true).single { it.id == budget }.archived)
        assertEquals(900L, db.financeDao().allocation(budget, "2026-10"))
        assertEquals(entry, repo.entries().single { it.note == "ticket" }.id)
    }

    @Test fun backupRoundTripPreservesCategoryWithoutBudget() = runBlocking {
        val account = repo.createAccount("Wallet", "EUR", 1_000)
        val category = repo.createCategory("Gift", CategoryKind.EXPENSE, budgetId = null, emoji = "🎁")
        repo.addExpense(account, category, 125)

        val document = repo.exportBackup()
        assertTrue(document.contains("\"budgetId\": null"))
        repo.restoreBackup(document)

        assertEquals(null, repo.categories(CategoryKind.EXPENSE).single { it.id == category }.budgetId)
        assertEquals(875, repo.accounts().single { it.id == account }.balanceMinor)
        assertEquals(category, repo.entries().single().categoryId)
    }

    @Test fun invalidBackupLeavesExistingDatabaseUntouched() = runBlocking {
        val account = repo.createAccount("Cash", "RUB", 500)
        val category = repo.createCategory("Food", CategoryKind.EXPENSE)
        repo.addExpense(account, category, 25)
        val valid = FinanceBackupCodec.decode(repo.exportBackup())
        val invalidEntry = valid.entries.single().copy(kind = EntryKind.INCOME.name)
        val invalid = FinanceBackupCodec.encode(valid.copy(entries = listOf(invalidEntry)))

        assertFails { repo.restoreBackup(invalid) }

        assertEquals(475, repo.accounts().single { it.id == account }.balanceMinor)
        assertEquals(EntryKind.EXPENSE, repo.entries().single().kind)
    }

    @Test fun oversizedStringBackupIsRejectedBeforeDecodeWithoutMutation() = runBlocking {
        val account = repo.createAccount("Keep", "RUB", 321)
        val oversized = "{" + "x".repeat(16 * 1024 * 1024) + "}"

        assertFails { repo.restoreBackup(oversized) }

        assertEquals(321, repo.accounts().single { it.id == account }.balanceMinor)
    }

    @Test fun backupCodecRejectsWrongPrimitiveTypesWithoutMutation() = runBlocking {
        val account = repo.createAccount("Keep", "RUB", 123)
        val valid = repo.exportBackup()
        val malformed = listOf(
            valid.replaceFirst("\"formatVersion\": 2", "\"formatVersion\": \"1\""),
            valid.replaceFirst("\"name\": \"Keep\"", "\"name\": 7"),
            valid.replaceFirst("\"archived\": false", "\"archived\": \"false\""),
        )

        malformed.forEach { document -> assertFails { repo.restoreBackup(document) } }

        assertEquals(123, repo.accounts().single { it.id == account }.balanceMinor)
    }

    @Test fun failedBudgetDeleteChecksAndDeleteAreAtomicAndPreserveDependencies() = runBlocking {
        val budget = repo.createBudget("Protected", "RUB")
        repo.allocate(budget, YearMonth.of(2027, 1), 500)
        repo.archiveBudget(budget)

        assertFails { repo.deleteBudget(budget) }

        assertTrue(repo.budgets(true).any { it.id == budget })
        assertEquals(500L, db.financeDao().allocation(budget, "2027-01"))
    }

    @Test fun migrationFromV2PreservesRowsAndAddsArchiveAndEmojiDefaults() = runBlocking {
        db.close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-v2-v3-${System.nanoTime()}.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(sql: androidx.sqlite.db.SupportSQLiteDatabase) {
                    sql.execSQL("CREATE TABLE accounts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, currency TEXT NOT NULL, balanceMinor INTEGER NOT NULL, archived INTEGER NOT NULL, createdAt INTEGER NOT NULL)")
                    sql.execSQL("CREATE TABLE budgets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, currency TEXT NOT NULL)")
                    sql.execSQL("CREATE UNIQUE INDEX index_budgets_name ON budgets(name)")
                    sql.execSQL("CREATE TABLE budget_allocations (budgetId INTEGER NOT NULL, month TEXT NOT NULL, amountMinor INTEGER NOT NULL, PRIMARY KEY(budgetId,month), FOREIGN KEY(budgetId) REFERENCES budgets(id) ON DELETE CASCADE)")
                    sql.execSQL("CREATE INDEX index_budget_allocations_budgetId ON budget_allocations(budgetId)")
                    sql.execSQL("CREATE TABLE categories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, archived INTEGER NOT NULL, createdAt INTEGER NOT NULL, budgetId INTEGER NOT NULL DEFAULT 2, FOREIGN KEY(budgetId) REFERENCES budgets(id) ON DELETE RESTRICT)")
                    sql.execSQL("CREATE INDEX index_categories_budgetId ON categories(budgetId)")
                    sql.execSQL("CREATE TABLE ledger_entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, kind TEXT NOT NULL, amountMinor INTEGER NOT NULL, accountId INTEGER NOT NULL, transferAccountId INTEGER, categoryId INTEGER, note TEXT NOT NULL, occurredAt INTEGER NOT NULL, FOREIGN KEY(accountId) REFERENCES accounts(id) ON DELETE RESTRICT, FOREIGN KEY(transferAccountId) REFERENCES accounts(id) ON DELETE RESTRICT, FOREIGN KEY(categoryId) REFERENCES categories(id) ON DELETE RESTRICT)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_accountId ON ledger_entries(accountId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_transferAccountId ON ledger_entries(transferAccountId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_categoryId ON ledger_entries(categoryId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_occurredAt ON ledger_entries(occurredAt)")
                    sql.execSQL("INSERT INTO budgets VALUES(8,'Legacy','EUR')")
                    sql.execSQL("INSERT INTO accounts VALUES(9,'Cash','EUR',75,1,100)")
                    sql.execSQL("INSERT INTO categories VALUES(10,'Food','EXPENSE',1,101,8)")
                    sql.execSQL("INSERT INTO budget_allocations VALUES(8,'2026-09',50)")
                    sql.execSQL("INSERT INTO ledger_entries VALUES(11,'EXPENSE',25,9,NULL,10,'meal',102)")
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build(),
        )
        helper.writableDatabase
        helper.close()
        val migrated = Room.databaseBuilder(context, FinanceDatabase::class.java, name)
            .addMigrations(FinanceDatabase.MIGRATION_2_3, FinanceDatabase.MIGRATION_3_4, FinanceDatabase.MIGRATION_4_5, FinanceDatabase.MIGRATION_5_6).build()
        try {
            val migratedRepo = FinanceRepository(migrated)
            assertEquals("🏷️", migratedRepo.categories(CategoryKind.EXPENSE, true).single().emoji)
            assertTrue(migratedRepo.accounts(true).single().archived)
            assertFalse(migratedRepo.budgets(true).single().archived)
            assertEquals(11, migratedRepo.entries().single().id)
            assertEquals(50L, migrated.financeDao().allocation(8, "2026-09"))
        } finally {
            migrated.close()
            context.deleteDatabase(name)
            db = FinanceDatabase.inMemory(context)
            repo = FinanceRepository(db)
        }
    }


    @Test fun migrationFromV3PreservesBudgetAssignmentsAndAllowsNullBudget() = runBlocking {
        db.close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-v3-v4-${System.nanoTime()}.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(sql: androidx.sqlite.db.SupportSQLiteDatabase) {
                    sql.execSQL("CREATE TABLE accounts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, currency TEXT NOT NULL, balanceMinor INTEGER NOT NULL, archived INTEGER NOT NULL, createdAt INTEGER NOT NULL)")
                    sql.execSQL("CREATE TABLE budgets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, currency TEXT NOT NULL, archived INTEGER NOT NULL DEFAULT 0)")
                    sql.execSQL("CREATE UNIQUE INDEX index_budgets_name ON budgets(name)")
                    sql.execSQL("CREATE TABLE budget_allocations (budgetId INTEGER NOT NULL, month TEXT NOT NULL, amountMinor INTEGER NOT NULL, PRIMARY KEY(budgetId,month), FOREIGN KEY(budgetId) REFERENCES budgets(id) ON DELETE CASCADE)")
                    sql.execSQL("CREATE INDEX index_budget_allocations_budgetId ON budget_allocations(budgetId)")
                    sql.execSQL("CREATE TABLE categories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, archived INTEGER NOT NULL, createdAt INTEGER NOT NULL, budgetId INTEGER NOT NULL DEFAULT 2, emoji TEXT NOT NULL DEFAULT '🏷️', FOREIGN KEY(budgetId) REFERENCES budgets(id) ON DELETE RESTRICT)")
                    sql.execSQL("CREATE INDEX index_categories_budgetId ON categories(budgetId)")
                    sql.execSQL("CREATE TABLE ledger_entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, kind TEXT NOT NULL, amountMinor INTEGER NOT NULL, accountId INTEGER NOT NULL, transferAccountId INTEGER, categoryId INTEGER, note TEXT NOT NULL, occurredAt INTEGER NOT NULL, FOREIGN KEY(accountId) REFERENCES accounts(id) ON DELETE RESTRICT, FOREIGN KEY(transferAccountId) REFERENCES accounts(id) ON DELETE RESTRICT, FOREIGN KEY(categoryId) REFERENCES categories(id) ON DELETE RESTRICT)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_accountId ON ledger_entries(accountId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_transferAccountId ON ledger_entries(transferAccountId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_categoryId ON ledger_entries(categoryId)")
                    sql.execSQL("CREATE INDEX index_ledger_entries_occurredAt ON ledger_entries(occurredAt)")
                    sql.execSQL("INSERT INTO budgets VALUES(8,'Legacy','EUR',0)")
                    sql.execSQL("INSERT INTO accounts VALUES(9,'Cash','EUR',975,0,100)")
                    sql.execSQL("INSERT INTO categories VALUES(10,'Food','EXPENSE',0,101,8,'🍝')")
                    sql.execSQL("INSERT INTO ledger_entries VALUES(11,'EXPENSE',25,9,NULL,10,'meal',102)")
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build(),
        )
        helper.writableDatabase
        helper.close()
        val migrated = Room.databaseBuilder(context, FinanceDatabase::class.java, name)
            .addMigrations(FinanceDatabase.MIGRATION_3_4, FinanceDatabase.MIGRATION_4_5, FinanceDatabase.MIGRATION_5_6).build()
        try {
            val migratedRepo = FinanceRepository(migrated)
            assertEquals(8L, migratedRepo.categories(CategoryKind.EXPENSE).single { it.id == 10L }.budgetId)
            assertEquals(null, migratedRepo.entries().single().exchangeRate)
            assertEquals(null, migratedRepo.categories(CategoryKind.EXPENSE).single().debitAccountId)
            assertEquals(11L, migratedRepo.entries().single().id)
            val noBudget = migratedRepo.createCategory("No budget", CategoryKind.EXPENSE, null, "🧾")
            assertEquals(null, migratedRepo.categories(CategoryKind.EXPENSE).single { it.id == noBudget }.budgetId)
            migratedRepo.addExpense(9, noBudget, 10)
            assertEquals(10, migratedRepo.totals().expenseMinor - 25)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
            db = FinanceDatabase.inMemory(context)
            repo = FinanceRepository(db)
        }
    }

    private suspend fun assertFails(block: suspend () -> Unit) {
        var failed = false
        try { block() } catch (_: IllegalArgumentException) { failed = true }
        assertTrue("Expected IllegalArgumentException", failed)
    }

    private suspend fun assertDatabaseRejects(block: suspend () -> Unit) {
        var failed = false
        try { block() } catch (_: android.database.sqlite.SQLiteException) { failed = true }
        assertTrue("Expected SQLite constraint failure", failed)
    }
}

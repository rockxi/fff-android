package ru.rockxi.fff.data.finance

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo

enum class CategoryKind { INCOME, EXPENSE }
enum class EntryKind { INCOME, EXPENSE, TRANSFER }

@Entity(tableName = "budgets", indices = [Index(value = ["name"], unique = true)])
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val currency: String,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
)

@Entity(
    tableName = "budget_allocations",
    primaryKeys = ["budgetId", "month"],
    foreignKeys = [ForeignKey(entity = BudgetEntity::class, parentColumns = ["id"], childColumns = ["budgetId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("budgetId")],
)
data class BudgetAllocationEntity(val budgetId: Long, val month: String, val amountMinor: Long)

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val currency: String,
    val balanceMinor: Long = 0,
    val archived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "2") val decimals: Int = 2,
)

@Entity(
    tableName = "categories",
    foreignKeys = [ForeignKey(entity = BudgetEntity::class, parentColumns = ["id"], childColumns = ["budgetId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["debitAccountId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("budgetId"), Index("debitAccountId")],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: CategoryKind,
    val archived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val budgetId: Long? = null,
    @ColumnInfo(defaultValue = "'🏷️'") val emoji: String = "🏷️",
    val debitAccountId: Long? = null,
)

@Entity(
    tableName = "ledger_entries",
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["transferAccountId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("accountId"), Index("transferAccountId"), Index("categoryId"), Index("occurredAt")],
)
data class LedgerEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: EntryKind,
    val amountMinor: Long,
    val accountId: Long,
    val transferAccountId: Long? = null,
    val categoryId: Long? = null,
    val note: String = "",
    val occurredAt: Long = System.currentTimeMillis(),
    val exchangeRate: String? = null,
    val budgetCurrency: String? = null,
    val budgetAmountMinor: Long? = null,
    val creditDecimals: Int? = null,
)

internal fun List<LedgerEntryEntity>.forAccounts(ids: Set<Long>?): List<LedgerEntryEntity> =
    if (ids == null) this else filter { it.accountId in ids || it.transferAccountId in ids }

package com.personal.fintrack.data

import androidx.room.withTransaction
import com.personal.fintrack.data.db.AppDatabase
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.MerchantRule
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import kotlinx.coroutines.flow.Flow

class Repository(private val db: AppDatabase) {
    private val accounts = db.accounts()
    private val categories = db.categories()
    private val txns = db.txns()
    private val rules = db.merchantRules()

    // ---- Observe ----
    fun accountsWithBalance(): Flow<List<AccountWithBalance>> = accounts.observeWithBalance()
    fun allAccounts(): Flow<List<Account>> = accounts.observeAll()
    fun categories(): Flow<List<Category>> = categories.observeAll()
    fun rows(from: Long, to: Long): Flow<List<TxnRow>> = txns.observeRows(from, to)
    fun allRows(): Flow<List<TxnRow>> = txns.observeAllRows()
    fun demoCount(): Flow<Int> = txns.observeDemoCount()

    // ---- Seed ----
    suspend fun ensureSeeded() = db.withTransaction {
        if (categories.count() == 0) categories.insertAll(Defaults.categories())
        if (accounts.count() == 0) accounts.insertAll(Defaults.accounts())
    }

    // ---- Transactions ----
    suspend fun getTxn(id: Long): Txn? = txns.get(id)

    suspend fun saveTxn(txn: Txn) = db.withTransaction {
        txns.upsert(txn.copy(updatedAt = System.currentTimeMillis()))
        learnCategory(txn)
    }

    suspend fun deleteTxn(id: Long) = txns.delete(id)

    /** Suggest a category for a payee from learned rules, then from history. */
    suspend fun suggestCategory(payee: String): Long? {
        val key = payee.trim().lowercase()
        if (key.isEmpty()) return null
        return rules.find(key)?.categoryId ?: txns.lastCategoryForPayee(key)
    }

    private suspend fun learnCategory(txn: Txn) {
        val payee = txn.payeeName?.trim()?.lowercase().orEmpty()
        val categoryId = txn.categoryId ?: return
        if (payee.isEmpty() || txn.kind == TxnKind.TRANSFER) return
        val existing = rules.find(payee)
        if (existing?.categoryId != categoryId) {
            rules.upsert(MerchantRule(id = existing?.id ?: 0, pattern = payee, categoryId = categoryId))
        }
    }

    // ---- Accounts ----
    suspend fun getAccount(id: Long): Account? = accounts.get(id)

    suspend fun saveAccount(account: Account) {
        val toSave = if (account.id == 0L) account.copy(sortOrder = accounts.maxSortOrder() + 1) else account
        accounts.upsert(toSave)
    }

    /** Accounts with transactions can only be archived, so history stays intact. */
    suspend fun deleteAccountIfUnused(id: Long): Boolean {
        if (txns.countForAccount(id) > 0) return false
        accounts.delete(id)
        return true
    }

    // ---- Categories ----
    suspend fun saveCategory(category: Category) {
        val toSave = if (category.id == 0L) category.copy(sortOrder = categories.maxSortOrder() + 1) else category
        categories.upsert(toSave)
    }

    // ---- Demo & reset ----
    suspend fun loadDemoData() = db.withTransaction {
        ensureSeeded()
        txns.insertAll(DemoData.generate(accounts.all(), categories.all()))
    }

    suspend fun removeDemoData(): Int = txns.deleteDemo()

    suspend fun clearAllData() = db.withTransaction {
        txns.clear()
        db.rawMessages().clear()
        rules.clear()
        accounts.clear()
        categories.clear()
        ensureSeeded()
    }
}

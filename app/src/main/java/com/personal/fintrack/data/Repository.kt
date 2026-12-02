package com.personal.fintrack.data

import android.content.SharedPreferences
import androidx.room.withTransaction
import com.personal.fintrack.data.db.AppDatabase
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.MerchantRule
import com.personal.fintrack.data.model.Person
import com.personal.fintrack.data.model.PersonWithBalance
import com.personal.fintrack.data.model.Pot
import com.personal.fintrack.data.model.PotAllocation
import com.personal.fintrack.data.model.PotWithBalance
import com.personal.fintrack.data.model.SplitShare
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnKind
import com.personal.fintrack.data.model.TxnRow
import com.personal.fintrack.data.model.TxnSource
import com.personal.fintrack.data.model.TxnStatus
import com.personal.fintrack.data.model.RawMessage
import com.personal.fintrack.capture.AccountHint
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * @param demoPrefs remembers what "Load demo data" changed besides transactions
 *   (opening balances, pots, people) so "Remove demo data" can undo exactly that.
 */
class Repository(private val db: AppDatabase, private val demoPrefs: SharedPreferences) {
    private val accounts = db.accounts()
    private val categories = db.categories()
    private val txns = db.txns()
    private val rules = db.merchantRules()
    private val people = db.people()
    private val splits = db.splits()
    private val pots = db.pots()

    // ---- Observe ----
    fun accountsWithBalance(): Flow<List<AccountWithBalance>> = accounts.observeWithBalance()
    fun allAccounts(): Flow<List<Account>> = accounts.observeAll()
    fun categories(): Flow<List<Category>> = categories.observeAll()
    fun rows(from: Long, to: Long): Flow<List<TxnRow>> = txns.observeRows(from, to)
    fun allRows(): Flow<List<TxnRow>> = txns.observeAllRows()
    fun rowsForPerson(personId: Long): Flow<List<TxnRow>> = txns.observeRowsForPerson(personId)
    fun rowsForPot(potId: Long): Flow<List<TxnRow>> = txns.observeRowsForPot(potId)
    fun demoCount(): Flow<Int> = txns.observeDemoCount()
    fun peopleWithBalance(): Flow<List<PersonWithBalance>> = people.observeWithBalance()
    fun allPeople(): Flow<List<Person>> = people.observeAll()
    fun potsWithBalance(): Flow<List<PotWithBalance>> = pots.observeWithBalance()
    fun allPots(): Flow<List<Pot>> = pots.observeAll()
    fun reviewRows(): Flow<List<TxnRow>> = txns.observeReviewRows()
    fun reviewCount(): Flow<Int> = txns.observeReviewCount()
    fun lastCaptured(): Flow<Long?> = db.rawMessages().observeLastCaptured()
    suspend fun rawForTxn(id: Long): List<RawMessage> = db.rawMessages().forTxn(id)

    // ---- Seed ----
    suspend fun ensureSeeded() = db.withTransaction {
        if (categories.count() == 0) categories.insertAll(Defaults.categories())
        if (accounts.count() == 0) accounts.insertAll(Defaults.accounts())
    }

    // ---- Transactions ----
    suspend fun getTxn(id: Long): Txn? = txns.get(id)
    suspend fun splitsForTxn(id: Long): List<SplitShare> = splits.forTxn(id)
    suspend fun allocationsForTxn(id: Long): List<PotAllocation> = pots.allocationsForTxn(id)

    /**
     * Saves a transaction with its split shares and pot allocations in one database transaction.
     * Shares / allocations are replaced; pass empty lists to remove them. Returns the transaction id.
     */
    suspend fun saveTxn(
        txn: Txn,
        shares: List<SplitShare> = emptyList(),
        allocations: List<PotAllocation> = emptyList(),
    ): Long = db.withTransaction {
        // Saving from the editor means the user has checked it: confirm, and learn the account's digits
        // if the captured message named an account we couldn't match.
        val before = if (txn.id != 0L) txns.get(txn.id) else null
        learnAccountDigits(before?.accountHint, txn.accountId)
        val saved = txn.copy(updatedAt = System.currentTimeMillis(), status = TxnStatus.CONFIRMED, accountHint = null)
        val returned = txns.upsert(saved)
        val id = if (txn.id != 0L) txn.id else returned
        splits.deleteForTxn(id)
        if (txn.kind == TxnKind.SPEND) splits.insertAll(shares.map { it.copy(id = 0, txnId = id) })
        pots.deleteAllocationsForTxn(id)
        if (txn.kind == TxnKind.TRANSFER) {
            pots.insertAllocations(allocations.filter { it.amountPaise > 0 }.map { it.copy(id = 0, txnId = id, timestamp = txn.timestamp) })
        }
        learnCategory(txn)
        id
    }

    /** Deleting an auto-captured transaction keeps its messages (marked ignored) so they aren't captured again. */
    suspend fun deleteTxn(id: Long) = db.withTransaction {
        db.rawMessages().unlinkTxn(id)
        splits.deleteForTxn(id)
        pots.deleteAllocationsForTxn(id)
        txns.delete(id)
    }

    /** Suggest a category for a payee from learned rules, then from history. */
    suspend fun suggestCategory(payee: String): Long? {
        val key = payee.trim().lowercase()
        if (key.isEmpty()) return null
        return rules.find(key)?.categoryId ?: txns.lastCategoryForPayee(key)
    }

    private suspend fun learnCategory(txn: Txn) {
        val payee = txn.payeeName?.trim()?.lowercase().orEmpty()
        val categoryId = txn.categoryId ?: return
        if (payee.isEmpty() || txn.kind == TxnKind.TRANSFER || txn.kind.needsPerson) return
        val existing = rules.find(payee)
        val potId = txn.potId ?: existing?.potId
        if (existing?.categoryId != categoryId || existing.potId != potId) {
            rules.upsert(MerchantRule(id = existing?.id ?: 0, pattern = payee, categoryId = categoryId, potId = potId))
        }
    }

    private suspend fun learnAccountDigits(hint: String?, accountId: Long) {
        val digits = AccountHint.decode(hint)?.last4 ?: return
        val account = accounts.get(accountId) ?: return
        if (account.last4 == null) accounts.upsert(account.copy(last4 = digits))
    }

    // ---- Review inbox ----

    /** Accept an auto-captured transaction as it is (optionally on a different account). */
    suspend fun confirmTxn(id: Long, accountId: Long? = null) = db.withTransaction {
        val t = txns.get(id) ?: return@withTransaction
        val account = accountId ?: t.accountId
        learnAccountDigits(t.accountHint, account)
        txns.upsert(t.copy(accountId = account, status = TxnStatus.CONFIRMED, accountHint = null, updatedAt = System.currentTimeMillis()))
        learnCategory(t)
        // Other pending items naming the same unknown account now resolve too.
        t.accountHint?.let { hint ->
            txns.reviewRowsNow().filter { it.txn.accountHint == hint && it.txn.id != id }.forEach { other ->
                txns.upsert(other.txn.copy(accountId = account, accountHint = null))
            }
        }
    }

    /** "Not a transaction": remove it, keep its messages marked ignored. */
    suspend fun ignoreTxn(id: Long) = deleteTxn(id)

    // ---- Accounts ----
    suspend fun getAccount(id: Long): Account? = accounts.get(id)

    suspend fun saveAccount(account: Account) {
        val toSave = if (account.id == 0L) account.copy(sortOrder = accounts.maxSortOrder() + 1) else account
        accounts.upsert(toSave)
        // The user has taken over this balance; demo removal must no longer reset it.
        forgetDemoId(KEY_DEMO_ACCOUNTS, account.id)
    }

    /** Accounts with transactions or pots can only be archived, so history stays intact. */
    suspend fun deleteAccountIfUnused(id: Long): Boolean {
        if (txns.countForAccount(id) > 0 || pots.all().any { it.accountId == id }) return false
        accounts.delete(id)
        return true
    }

    // ---- Categories ----
    suspend fun saveCategory(category: Category) {
        val toSave = if (category.id == 0L) category.copy(sortOrder = categories.maxSortOrder() + 1) else category
        categories.upsert(toSave)
    }

    /** Monthly limit for a category; null removes it. */
    suspend fun setCategoryLimit(id: Long, limitPaise: Long?) = categories.setLimit(id, limitPaise?.takeIf { it > 0 })

    // ---- People ----
    suspend fun getPerson(id: Long): Person? = people.get(id)

    suspend fun savePerson(person: Person): Long {
        val returned = people.upsert(person.copy(name = person.name.trim()))
        return if (person.id != 0L) person.id else returned
    }

    /** Finds a person by name (case-insensitive) or creates them. */
    suspend fun personFor(name: String): Long =
        people.findByName(name.trim())?.id ?: people.upsert(Person(name = name.trim()))

    /**
     * Gives up on collecting what [personId] still owes from split bills.
     * The written-off amount becomes your own spend on the original transactions. Returns paise written off.
     */
    suspend fun writeOff(personId: Long, owedPaise: Long): Long = db.withTransaction {
        var remaining = owedPaise
        for (share in splits.openForPerson(personId)) {
            if (remaining <= 0) break
            val open = share.amountPaise - share.writtenOffPaise
            val take = minOf(open, remaining)
            splits.upsert(share.copy(writtenOffPaise = share.writtenOffPaise + take))
            remaining -= take
        }
        owedPaise - remaining
    }

    // ---- Pots ----
    suspend fun getPot(id: Long): Pot? = pots.get(id)

    suspend fun savePot(pot: Pot) {
        val toSave = if (pot.id == 0L) pot.copy(sortOrder = pots.maxSortOrder() + 1) else pot
        pots.upsert(toSave)
    }

    suspend fun deletePotIfUnused(id: Long): Boolean {
        if (pots.allocationCount(id) > 0 || pots.paymentCount(id) > 0) return false
        pots.delete(id)
        return true
    }

    // ---- Demo & reset ----
    suspend fun loadDemoData() = db.withTransaction {
        ensureSeeded()
        // Give accounts the user hasn't set up realistic opening balances (undone on removal).
        val allAccounts = accounts.all()
        val changedAccounts = mutableListOf<Long>()
        for (a in allAccounts) {
            val demoOpening = DemoData.openingBalances[a.name] ?: continue
            if (!a.openingBalanceSet) {
                accounts.upsert(a.copy(openingBalancePaise = demoOpening, openingBalanceSet = true))
                changedAccounts += a.id
            }
        }
        val accountsNow = accounts.all()
        val categoriesNow = categories.all()
        val sbi = accountsNow.firstOrNull { it.name == "SBI" }
        val insurance = categoriesNow.firstOrNull { it.name == "Insurance" }

        val potIds = mutableListOf<Long>()
        val existingPots = pots.all().associateBy { it.name }
        val potIdByName = existingPots.mapValues { it.value.id }.toMutableMap()
        if (sbi != null) {
            for (p in DemoData.pots) {
                if (p.name in potIdByName) continue
                val id = pots.upsert(
                    Pot(
                        accountId = sbi.id, name = p.name, icon = p.icon, color = p.color,
                        categoryId = insurance?.id, cadence = p.cadence, monthlyPaise = p.monthlyPaise,
                        targetPaise = p.targetPaise, dueDay = p.dueDay,
                        dueEpochDay = p.dueInMonths?.let { LocalDate.now().plusMonths(it).withDayOfMonth(10).toEpochDay() },
                        openingPaise = p.openingPaise, sortOrder = pots.maxSortOrder() + 1,
                    ),
                )
                potIdByName[p.name] = id
                potIds += id
            }
        }

        val personIds = mutableListOf<Long>()
        val personIdByName = mutableMapOf<String, Long>()
        for (name in DemoData.people) {
            val existing = people.findByName(name)
            personIdByName[name] = existing?.id ?: people.upsert(Person(name = name)).also { personIds += it }
        }

        for (entry in DemoData.generate(accountsNow, categoriesNow)) {
            val txn = entry.txn.copy(
                potId = entry.potName?.let(potIdByName::get),
                personId = entry.personName?.let(personIdByName::get),
            )
            val id = txns.upsert(txn)
            if (entry.shares.isNotEmpty()) {
                splits.insertAll(entry.shares.mapNotNull { (n, amt) -> personIdByName[n]?.let { SplitShare(txnId = id, personId = it, amountPaise = amt) } })
            }
            if (entry.allocations.isNotEmpty()) {
                pots.insertAllocations(entry.allocations.mapNotNull { (n, amt) ->
                    potIdByName[n]?.let { PotAllocation(potId = it, txnId = id, amountPaise = amt, timestamp = txn.timestamp) }
                })
            }
        }
        demoPrefs.edit()
            .putString(KEY_DEMO_ACCOUNTS, changedAccounts.joinToString(","))
            .putString(KEY_DEMO_POTS, potIds.joinToString(","))
            .putString(KEY_DEMO_PEOPLE, personIds.joinToString(","))
            .apply()
    }

    /** Removes demo transactions and undoes the demo's opening balances, pots and people. */
    suspend fun removeDemoData(): Int = db.withTransaction {
        val demoTxnIds = txns.all().filter { it.source == TxnSource.DEMO }.map { it.id }
        demoTxnIds.forEach { splits.deleteForTxn(it); pots.deleteAllocationsForTxn(it) }
        val removed = txns.deleteDemo()
        for (id in ids(KEY_DEMO_ACCOUNTS)) {
            accounts.get(id)?.let { accounts.upsert(it.copy(openingBalancePaise = 0, openingBalanceSet = false)) }
        }
        for (id in ids(KEY_DEMO_POTS)) if (pots.allocationCount(id) == 0 && pots.paymentCount(id) == 0) pots.delete(id)
        val stillUsed = splits.all().map { it.personId }.toSet() + txns.all().mapNotNull { it.personId }
        for (id in ids(KEY_DEMO_PEOPLE)) if (id !in stillUsed) people.get(id)?.let { people.upsert(it.copy(archived = true)) }
        demoPrefs.edit().clear().apply()
        removed
    }

    private fun ids(key: String): List<Long> =
        demoPrefs.getString(key, "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }

    private fun forgetDemoId(key: String, id: Long) {
        val remaining = ids(key).filter { it != id }
        demoPrefs.edit().putString(key, remaining.joinToString(",")).apply()
    }

    suspend fun clearAllData() = db.withTransaction {
        splits.clear()
        pots.clearAllocations()
        pots.clear()
        txns.clear()
        people.clear()
        db.rawMessages().clear()
        rules.clear()
        accounts.clear()
        categories.clear()
        demoPrefs.edit().clear().apply()
        ensureSeeded()
    }

    private companion object {
        const val KEY_DEMO_ACCOUNTS = "accounts"
        const val KEY_DEMO_POTS = "pots"
        const val KEY_DEMO_PEOPLE = "people"
    }
}

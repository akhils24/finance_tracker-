package com.personal.fintrack.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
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
import com.personal.fintrack.data.model.RawMessage
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnRow
import kotlinx.coroutines.flow.Flow

/** Balance = opening + inflows − outflows + transfers in − transfers out (confirmed only). */
private const val ACCOUNTS_WITH_BALANCE = """
    SELECT a.*, a.openingBalancePaise
      + COALESCE((SELECT SUM(CASE WHEN t.kind IN ('INCOME','REFUND','BORROWED','REPAYMENT_RECEIVED') THEN t.amountPaise ELSE -t.amountPaise END)
                  FROM transactions t WHERE t.accountId = a.id AND t.status = 'CONFIRMED'), 0)
      + COALESCE((SELECT SUM(t.amountPaise) FROM transactions t
                  WHERE t.counterAccountId = a.id AND t.kind = 'TRANSFER' AND t.status = 'CONFIRMED'), 0)
      AS balancePaise
    FROM accounts a WHERE a.archived = 0 ORDER BY a.sortOrder, a.id
"""

private const val TXN_ROW_SELECT = """
    SELECT t.*, a.name AS accountName, a.type AS accountType, ca.name AS counterAccountName,
           c.name AS categoryName, c.icon AS categoryIcon, c.color AS categoryColor,
           c.excludedFromSpend AS categoryExcluded,
           COALESCE((SELECT SUM(s.amountPaise - s.writtenOffPaise) FROM split_shares s WHERE s.txnId = t.id), 0) AS splitOthersPaise,
           (SELECT COUNT(*) FROM split_shares s WHERE s.txnId = t.id) AS splitCount,
           p.name AS personName, pot.name AS potName
    FROM transactions t
    JOIN accounts a ON a.id = t.accountId
    LEFT JOIN accounts ca ON ca.id = t.counterAccountId
    LEFT JOIN categories c ON c.id = t.categoryId
    LEFT JOIN people p ON p.id = t.personId
    LEFT JOIN pots pot ON pot.id = t.potId
"""

/** Positive = they owe me. Split shares + money lent + repayments I made − repayments received − money borrowed. */
private const val PEOPLE_WITH_BALANCE = """
    SELECT p.*,
      COALESCE((SELECT SUM(s.amountPaise - s.writtenOffPaise) FROM split_shares s WHERE s.personId = p.id), 0)
      + COALESCE((SELECT SUM(CASE t.kind
                    WHEN 'LENT' THEN t.amountPaise
                    WHEN 'REPAYMENT_MADE' THEN t.amountPaise
                    WHEN 'REPAYMENT_RECEIVED' THEN -t.amountPaise
                    WHEN 'BORROWED' THEN -t.amountPaise
                    ELSE 0 END)
                  FROM transactions t WHERE t.personId = p.id AND t.status = 'CONFIRMED'), 0)
      AS owesMePaise
    FROM people p WHERE p.archived = 0 ORDER BY p.name COLLATE NOCASE
"""

/** Pot balance = already saved + allocations − payments made from it (+ refunds back into it). */
private const val POTS_WITH_BALANCE = """
    SELECT pot.*, a.name AS accountName, pot.openingPaise
      + COALESCE((SELECT SUM(al.amountPaise) FROM pot_allocations al WHERE al.potId = pot.id), 0)
      - COALESCE((SELECT SUM(CASE WHEN t.kind = 'REFUND' THEN -t.amountPaise ELSE t.amountPaise END)
                  FROM transactions t WHERE t.potId = pot.id AND t.status = 'CONFIRMED'), 0)
      AS balancePaise
    FROM pots pot JOIN accounts a ON a.id = pot.accountId
    WHERE pot.archived = 0 ORDER BY pot.sortOrder, pot.id
"""

@Dao
interface AccountDao {
    @Query(ACCOUNTS_WITH_BALANCE)
    fun observeWithBalance(): Flow<List<AccountWithBalance>>

    @Query("SELECT * FROM accounts ORDER BY archived, sortOrder, id")
    fun observeAll(): Flow<List<Account>>

    @Query("SELECT * FROM accounts ORDER BY sortOrder, id")
    suspend fun all(): List<Account>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: Long): Account?

    @Upsert
    suspend fun upsert(account: Account): Long

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun count(): Int

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM accounts")
    suspend fun maxSortOrder(): Int

    @Insert
    suspend fun insertAll(list: List<Account>)

    @Query("DELETE FROM accounts")
    suspend fun clear()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY type, sortOrder, id")
    fun observeAll(): Flow<List<Category>>

    @Query("SELECT * FROM categories ORDER BY type, sortOrder, id")
    suspend fun all(): List<Category>

    @Upsert
    suspend fun upsert(category: Category): Long

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM categories")
    suspend fun maxSortOrder(): Int

    @Query("UPDATE categories SET monthlyLimitPaise = :limitPaise WHERE id = :id")
    suspend fun setLimit(id: Long, limitPaise: Long?)

    @Insert
    suspend fun insertAll(list: List<Category>)

    @Query("DELETE FROM categories")
    suspend fun clear()
}

@Dao
interface TxnDao {
    @Query("$TXN_ROW_SELECT WHERE t.timestamp >= :from AND t.timestamp < :to ORDER BY t.timestamp DESC")
    fun observeRows(from: Long, to: Long): Flow<List<TxnRow>>

    @Query("$TXN_ROW_SELECT ORDER BY t.timestamp DESC")
    fun observeAllRows(): Flow<List<TxnRow>>

    @Query("$TXN_ROW_SELECT WHERE t.personId = :personId OR t.id IN (SELECT txnId FROM split_shares WHERE personId = :personId) ORDER BY t.timestamp DESC")
    fun observeRowsForPerson(personId: Long): Flow<List<TxnRow>>

    @Query("$TXN_ROW_SELECT WHERE t.potId = :potId OR t.id IN (SELECT txnId FROM pot_allocations WHERE potId = :potId) ORDER BY t.timestamp DESC")
    fun observeRowsForPot(potId: Long): Flow<List<TxnRow>>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun get(id: Long): Txn?

    @Query("SELECT * FROM transactions")
    suspend fun all(): List<Txn>

    @Upsert
    suspend fun upsert(txn: Txn): Long

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :accountId OR counterAccountId = :accountId")
    suspend fun countForAccount(accountId: Long): Int

    @Query("SELECT categoryId FROM transactions WHERE LOWER(payeeName) = LOWER(:payee) AND categoryId IS NOT NULL ORDER BY timestamp DESC LIMIT 1")
    suspend fun lastCategoryForPayee(payee: String): Long?

    /** Possible duplicates of a captured message: same amount, nearby in time. */
    @Query("SELECT * FROM transactions WHERE amountPaise = :amountPaise AND timestamp BETWEEN :from AND :to")
    suspend fun candidates(amountPaise: Long, from: Long, to: Long): List<Txn>

    @Query("$TXN_ROW_SELECT WHERE t.status = 'NEEDS_REVIEW' ORDER BY t.timestamp DESC")
    fun observeReviewRows(): Flow<List<TxnRow>>

    @Query("$TXN_ROW_SELECT WHERE t.status = 'NEEDS_REVIEW'")
    suspend fun reviewRowsNow(): List<TxnRow>

    @Query("SELECT COUNT(*) FROM transactions WHERE status = 'NEEDS_REVIEW'")
    fun observeReviewCount(): Flow<Int>

    @Query("DELETE FROM transactions WHERE source = 'DEMO'")
    suspend fun deleteDemo(): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE source = 'DEMO'")
    fun observeDemoCount(): Flow<Int>

    @Insert
    suspend fun insertAll(list: List<Txn>)

    @Query("DELETE FROM transactions")
    suspend fun clear()
}

/** (transactionId, source) pairs for the raw messages merged into some transactions. */
data class RawLink(val transactionId: Long, val source: com.personal.fintrack.data.model.TxnSource)

@Dao
interface RawMessageDao {
    @Query("SELECT * FROM raw_messages")
    suspend fun all(): List<RawMessage>

    @Insert
    suspend fun insert(raw: RawMessage): Long

    @Query("SELECT COUNT(*) FROM raw_messages WHERE fingerprint = :fingerprint AND receivedAt >= :since")
    suspend fun countFingerprintSince(fingerprint: String, since: Long): Int

    @Query("UPDATE raw_messages SET transactionId = :txnId, parseStatus = 'PARSED' WHERE id = :rawId")
    suspend fun link(rawId: Long, txnId: Long)

    @Query("UPDATE raw_messages SET transactionId = NULL, parseStatus = 'IGNORED' WHERE transactionId = :txnId")
    suspend fun unlinkTxn(txnId: Long)

    @Query("SELECT transactionId, source FROM raw_messages WHERE transactionId IN (:txnIds)")
    suspend fun linksFor(txnIds: List<Long>): List<RawLink>

    @Query("SELECT * FROM raw_messages WHERE transactionId = :txnId ORDER BY receivedAt")
    suspend fun forTxn(txnId: Long): List<RawMessage>

    @Query("SELECT MAX(receivedAt) FROM raw_messages")
    fun observeLastCaptured(): Flow<Long?>

    @Insert
    suspend fun insertAll(list: List<RawMessage>)

    @Query("DELETE FROM raw_messages")
    suspend fun clear()
}

@Dao
interface MerchantRuleDao {
    @Query("SELECT * FROM merchant_rules WHERE pattern = :pattern LIMIT 1")
    suspend fun find(pattern: String): MerchantRule?

    @Query("SELECT * FROM merchant_rules")
    suspend fun all(): List<MerchantRule>

    @Upsert
    suspend fun upsert(rule: MerchantRule): Long

    @Insert
    suspend fun insertAll(list: List<MerchantRule>)

    @Query("DELETE FROM merchant_rules")
    suspend fun clear()
}

@Dao
interface PersonDao {
    @Query(PEOPLE_WITH_BALANCE)
    fun observeWithBalance(): Flow<List<PersonWithBalance>>

    @Query("SELECT * FROM people WHERE archived = 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<Person>>

    @Query("SELECT * FROM people")
    suspend fun all(): List<Person>

    @Query("SELECT * FROM people WHERE id = :id")
    suspend fun get(id: Long): Person?

    @Query("SELECT * FROM people WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun findByName(name: String): Person?

    @Upsert
    suspend fun upsert(person: Person): Long

    @Insert
    suspend fun insertAll(list: List<Person>)

    @Query("DELETE FROM people")
    suspend fun clear()
}

@Dao
interface SplitDao {
    @Query("SELECT * FROM split_shares WHERE txnId = :txnId")
    suspend fun forTxn(txnId: Long): List<SplitShare>

    /** Open (not fully written off) shares for a person, oldest first. */
    @Query("""SELECT s.* FROM split_shares s JOIN transactions t ON t.id = s.txnId
              WHERE s.personId = :personId AND s.amountPaise > s.writtenOffPaise ORDER BY t.timestamp""")
    suspend fun openForPerson(personId: Long): List<SplitShare>

    @Query("SELECT * FROM split_shares")
    suspend fun all(): List<SplitShare>

    @Query("DELETE FROM split_shares WHERE txnId = :txnId")
    suspend fun deleteForTxn(txnId: Long)

    @Upsert
    suspend fun upsert(share: SplitShare): Long

    @Insert
    suspend fun insertAll(list: List<SplitShare>)

    @Query("DELETE FROM split_shares")
    suspend fun clear()
}

@Dao
interface PotDao {
    @Query(POTS_WITH_BALANCE)
    fun observeWithBalance(): Flow<List<PotWithBalance>>

    @Query("SELECT * FROM pots WHERE archived = 0 ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<Pot>>

    @Query("SELECT * FROM pots")
    suspend fun all(): List<Pot>

    @Query("SELECT * FROM pots WHERE id = :id")
    suspend fun get(id: Long): Pot?

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM pots")
    suspend fun maxSortOrder(): Int

    @Upsert
    suspend fun upsert(pot: Pot): Long

    @Query("SELECT COUNT(*) FROM pot_allocations WHERE potId = :potId")
    suspend fun allocationCount(potId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE potId = :potId")
    suspend fun paymentCount(potId: Long): Int

    @Query("DELETE FROM pots WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insertAll(list: List<Pot>)

    @Query("DELETE FROM pots")
    suspend fun clear()

    // ---- allocations ----
    @Query("SELECT * FROM pot_allocations WHERE txnId = :txnId")
    suspend fun allocationsForTxn(txnId: Long): List<PotAllocation>

    @Query("DELETE FROM pot_allocations WHERE txnId = :txnId")
    suspend fun deleteAllocationsForTxn(txnId: Long)

    @Query("SELECT * FROM pot_allocations")
    suspend fun allAllocations(): List<PotAllocation>

    @Insert
    suspend fun insertAllocations(list: List<PotAllocation>)

    @Query("DELETE FROM pot_allocations")
    suspend fun clearAllocations()
}

package com.personal.fintrack.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.AccountWithBalance
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.MerchantRule
import com.personal.fintrack.data.model.RawMessage
import com.personal.fintrack.data.model.Txn
import com.personal.fintrack.data.model.TxnRow
import kotlinx.coroutines.flow.Flow

/** Balance = opening + inflows − outflows + transfers in − transfers out (confirmed only). */
private const val ACCOUNTS_WITH_BALANCE = """
    SELECT a.*, a.openingBalancePaise
      + COALESCE((SELECT SUM(CASE WHEN t.kind IN ('INCOME','REFUND','BORROWED') THEN t.amountPaise ELSE -t.amountPaise END)
                  FROM transactions t WHERE t.accountId = a.id AND t.status = 'CONFIRMED'), 0)
      + COALESCE((SELECT SUM(t.amountPaise) FROM transactions t
                  WHERE t.counterAccountId = a.id AND t.kind = 'TRANSFER' AND t.status = 'CONFIRMED'), 0)
      AS balancePaise
    FROM accounts a WHERE a.archived = 0 ORDER BY a.sortOrder, a.id
"""

private const val TXN_ROW_SELECT = """
    SELECT t.*, a.name AS accountName, a.type AS accountType, ca.name AS counterAccountName,
           c.name AS categoryName, c.icon AS categoryIcon, c.color AS categoryColor,
           c.excludedFromSpend AS categoryExcluded
    FROM transactions t
    JOIN accounts a ON a.id = t.accountId
    LEFT JOIN accounts ca ON ca.id = t.counterAccountId
    LEFT JOIN categories c ON c.id = t.categoryId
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

    @Query("DELETE FROM transactions WHERE source = 'DEMO'")
    suspend fun deleteDemo(): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE source = 'DEMO'")
    fun observeDemoCount(): Flow<Int>

    @Insert
    suspend fun insertAll(list: List<Txn>)

    @Query("DELETE FROM transactions")
    suspend fun clear()
}

@Dao
interface RawMessageDao {
    @Query("SELECT * FROM raw_messages")
    suspend fun all(): List<RawMessage>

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

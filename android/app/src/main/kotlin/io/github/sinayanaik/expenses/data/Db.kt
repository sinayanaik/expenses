package io.github.sinayanaik.expenses.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.Upsert
import io.github.sinayanaik.expenses.core.Beside
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray

// The same tables and columns as js/db.js, so that sync can send them as they are.
// Only the amount differs: whole paise here, rupees there.

/** Bookkeeping that every synced row carries. */
data class Sync(
    @ColumnInfo(name = "updated_at") val updatedAt: String? = null,              // set by the server
    val dirty: Boolean = false,                                                  // waiting to be sent
    @ColumnInfo(name = "_v") val version: Long = 0,                              // counts edits
    val seed: Boolean = false,                                                   // starter row nobody has edited
    @ColumnInfo(name = "stable_key") val stableKey: String? = null,              // what a stableId() was made from
) {
    companion object {
        /** Marks a row as edited: it has to be sent, and is no longer a starter row. */
        fun edited(before: Sync?, stableKey: String? = null) =
            Sync(before?.updatedAt, dirty = true, version = (before?.version ?: 0) + 1, seed = false, stableKey = stableKey ?: before?.stableKey)
    }
}

/** A row that is synced. Never removed: a delete sets [deletedAt], so that the other devices hear of it. */
interface Row {
    val id: String
    val deletedAt: String?
    val sync: Sync
}

@Entity(tableName = "payment_methods", indices = [Index("dirty")])
data class MethodRow(
    @PrimaryKey override val id: String,
    val name: String,
    val type: String,
    val bank: String? = null,
    val last4: String? = null,
    val keywords: List<String> = emptyList(),
    @ColumnInfo(name = "is_default") val isDefault: Boolean = false,
    val archived: Boolean = false,
    @ColumnInfo(name = "deleted_at") override val deletedAt: String? = null,
    @Embedded override val sync: Sync = Sync(),
    /** What the account had, or what you owed on a credit card, at [balanceAt]. What it is now follows from the entries: balanceOf(). */
    @ColumnInfo(name = "balance_paise") val balancePaise: Long? = null,
    @ColumnInfo(name = "balance_at") val balanceAt: String? = null,
    @ColumnInfo(name = "limit_paise") val limitPaise: Long? = null,
    @ColumnInfo(name = "bill_day") val billDay: Int? = null,
    /** The account that a debit card or UPI takes its money from. */
    @ColumnInfo(name = "pays_from") val paysFrom: String? = null,
    /** A card's bill is due on this day of the month, or [dueAfter] so many days after it was made. */
    @ColumnInfo(name = "due_day") val dueDay: Int? = null,
    @ColumnInfo(name = "due_after") val dueAfter: Int? = null,
    /** The card whose limit this one shares. */
    @ColumnInfo(name = "limit_from") val limitFrom: String? = null,
    /** A pay later app: to everything else it is a credit card. True or null: a project without this column then only has to wait for the rows that need it. */
    @ColumnInfo(name = "pay_later") val payLater: Boolean? = null,
) : Row {
    val hasDetails get() = payLater == true || balancePaise != null || limitPaise != null || billDay != null || paysFrom != null || dueDay != null || dueAfter != null || limitFrom != null
    fun withDetailsOf(o: MethodRow) = copy(balancePaise = o.balancePaise, balanceAt = o.balanceAt, limitPaise = o.limitPaise, billDay = o.billDay, paysFrom = o.paysFrom,
        dueDay = o.dueDay, dueAfter = o.dueAfter, limitFrom = o.limitFrom, payLater = o.payLater)
}

@Entity(tableName = "categories", indices = [Index("dirty")])
data class CategoryRow(
    @PrimaryKey override val id: String,
    val name: String,
    val kind: String = "expense",
    val icon: String? = null,
    val color: String? = null,
    @ColumnInfo(name = "parent_id") val parentId: String? = null,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "deleted_at") override val deletedAt: String? = null,
    @Embedded override val sync: Sync = Sync(),
) : Row

@Entity(tableName = "merchant_rules", indices = [Index("merchant_key"), Index("dirty")])
data class RuleRow(
    @PrimaryKey override val id: String,
    @ColumnInfo(name = "merchant_key") val merchantKey: String,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    @ColumnInfo(name = "payment_method_id") val paymentMethodId: String? = null,
    val hits: Int = 1,
    @ColumnInfo(name = "deleted_at") override val deletedAt: String? = null,
    @Embedded override val sync: Sync = Sync(),
) : Row

@Entity(tableName = "transactions",
    indices = [Index("occurred_on"), Index("fingerprint"), Index("category_id"), Index("payment_method_id"), Index("created_at"), Index("dirty")])
data class TransactionRow(
    @PrimaryKey override val id: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val direction: String,
    @ColumnInfo(name = "occurred_on") val occurredOn: String,
    val merchant: String? = null,
    @ColumnInfo(name = "merchant_key") val merchantKey: String? = null,
    @ColumnInfo(name = "payment_method_id") val paymentMethodId: String? = null,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    val notes: String? = null,
    val tags: List<String> = emptyList(),
    val source: String = "manual",
    @ColumnInfo(name = "raw_sms") val rawSms: String? = null,
    @ColumnInfo(name = "ref_no") val refNo: String? = null,
    val fingerprint: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "deleted_at") override val deletedAt: String? = null,
    @Embedded override val sync: Sync = Sync(),
    /** The rent, loan or person that it is for. */
    @ColumnInfo(name = "commitment_id") val commitmentId: String? = null,
) : Row

/** What you have promised to pay besides card bills, and what you lent. Which months are paid is not stored: cardsOf() works it out. The columns are explained at Commitment. */
@Entity(tableName = "commitments", indices = [Index("dirty")])
data class CommitmentRow(
    @PrimaryKey override val id: String,
    val kind: String,
    val name: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
    val payee: String? = null,
    @ColumnInfo(name = "payee_key") val payeeKey: String? = null,
    @ColumnInfo(name = "price_paise") val pricePaise: Long? = null,
    val every: Int = 1,
    @ColumnInfo(name = "starts_on") val startsOn: String? = null,
    @ColumnInfo(name = "due_day") val dueDay: Int? = null,
    val times: Int? = null,
    @ColumnInfo(name = "times_all") val timesAll: Int? = null,
    @ColumnInfo(name = "counts_from") val countsFrom: String? = null,
    @ColumnInfo(name = "made_on") val madeOn: String? = null,
    @ColumnInfo(name = "payment_method_id") val paymentMethodId: String? = null,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    @ColumnInfo(name = "done_at") val doneAt: String? = null,
    @ColumnInfo(name = "deleted_at") override val deletedAt: String? = null,
    @Embedded override val sync: Sync = Sync(),
) : Row

/** A bill, an instalment or autopay that is still to be paid. Whether an entry has paid it is not stored: cardsOf() works it out. */
@Entity(tableName = "reminders", indices = [Index("dirty")])
data class ReminderRow(
    @PrimaryKey override val id: String,
    val kind: String,
    val payee: String? = null,
    @ColumnInfo(name = "payee_key") val payeeKey: String? = null,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long? = null,
    @ColumnInfo(name = "min_paise") val minPaise: Long? = null,
    @ColumnInfo(name = "due_on") val dueOn: String,
    val bank: String? = null,
    val last4: String? = null,
    @ColumnInfo(name = "raw_sms") val rawSms: String? = null,
    /** When you marked it as paid. */
    @ColumnInfo(name = "done_at") val doneAt: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "deleted_at") override val deletedAt: String? = null,
    @Embedded override val sync: Sync = Sync(),
    /** The card, when you typed the bill in. Otherwise its SMS says which. */
    @ColumnInfo(name = "payment_method_id") val paymentMethodId: String? = null,
    /** The day a card bill was made. */
    @ColumnInfo(name = "billed_on") val billedOn: String? = null,
    /** The rent or loan that this is one month of: one that you changed or skipped, or said is paid. */
    @ColumnInfo(name = "commitment_id") val commitmentId: String? = null,
    /** The card bill has so much that your entries do not, and you said that it can stay so. */
    @ColumnInfo(name = "gap_ok_paise") val gapOkPaise: Long? = null,
) : Row

/** Settings and sync positions, as in js/db.js. */
@Entity(tableName = "meta")
data class MetaRow(@PrimaryKey val key: String, val value: String?)

/**
 * A payment SMS that waits for you. Only on this phone, never synced.
 * Once you save or skip it the text is erased, and [bodyHash] alone tells a later inbox scan to leave it out.
 */
@Entity(tableName = "pending_sms", indices = [Index("body_hash")])
data class PendingSms(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val body: String?,                                                           // null: dealt with
    @ColumnInfo(name = "body_hash") val bodyHash: String,
    val fingerprint: String?,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    /** These three only for a receipt: what its line in [body] cannot carry, see [Beside]. Erased with it. An unknown payee is "". */
    val payee: String? = null,
    val note: String? = null,
    val doubt: String? = null,
) {
    fun beside() = payee?.let { Beside(it, note, doubt) }
}

class Converters {
    @TypeConverter fun toJson(list: List<String>): String = JSONArray(list).toString()
    @TypeConverter fun fromJson(json: String): List<String> = JSONArray(json).run { List(length()) { getString(it) } }
}

@Dao
interface LedgerDao {
    @Query("SELECT * FROM payment_methods WHERE deleted_at IS NULL ORDER BY name COLLATE NOCASE") suspend fun methods(): List<MethodRow>
    @Query("SELECT * FROM categories WHERE deleted_at IS NULL") suspend fun categories(): List<CategoryRow>
    @Query("SELECT * FROM merchant_rules WHERE deleted_at IS NULL") suspend fun rules(): List<RuleRow>
    @Query("SELECT * FROM transactions WHERE deleted_at IS NULL") suspend fun transactions(): List<TransactionRow>
    @Query("SELECT * FROM reminders WHERE deleted_at IS NULL") suspend fun reminders(): List<ReminderRow>
    @Query("SELECT * FROM commitments WHERE deleted_at IS NULL") suspend fun commitments(): List<CommitmentRow>
    @Query("SELECT * FROM transactions WHERE deleted_at IS NULL ORDER BY created_at DESC LIMIT :n") suspend fun newestTransactions(n: Int): List<TransactionRow>

    @Query("SELECT * FROM payment_methods WHERE id = :id") suspend fun method(id: String): MethodRow?
    @Query("SELECT * FROM categories WHERE id = :id") suspend fun category(id: String): CategoryRow?
    @Query("SELECT * FROM merchant_rules WHERE id = :id") suspend fun rule(id: String): RuleRow?
    @Query("SELECT * FROM transactions WHERE id = :id") suspend fun transaction(id: String): TransactionRow?
    @Query("SELECT * FROM reminders WHERE id = :id") suspend fun reminder(id: String): ReminderRow?
    @Query("SELECT * FROM commitments WHERE id = :id") suspend fun commitment(id: String): CommitmentRow?
    @Query("SELECT * FROM transactions WHERE fingerprint = :fingerprint AND deleted_at IS NULL LIMIT 1") suspend fun withFingerprint(fingerprint: String): TransactionRow?
    /** Also those whose amount was changed since: the fingerprint has what the SMS said. */
    @Query("SELECT * FROM transactions WHERE deleted_at IS NULL AND (amount_paise = :paise OR fingerprint LIKE '%|' || :amount || '|%')")
    suspend fun withAmount(paise: Long?, amount: String): List<TransactionRow>
    /** The saved entries that came from this SMS or one just like it ("Save anyway" adds #… to the fingerprint). */
    @Query("SELECT * FROM transactions WHERE deleted_at IS NULL AND (fingerprint = :fingerprint OR substr(fingerprint, 1, length(:fingerprint) + 1) = :fingerprint || '#')")
    suspend fun savedFrom(fingerprint: String): List<TransactionRow>
    @Query("SELECT COUNT(*) FROM transactions WHERE category_id = :id AND deleted_at IS NULL") suspend fun entriesInCategory(id: String): Int

    // Deleted ones too
    @Query("SELECT * FROM payment_methods") suspend fun everyMethod(): List<MethodRow>
    @Query("SELECT * FROM categories") suspend fun everyCategory(): List<CategoryRow>
    @Query("SELECT * FROM merchant_rules") suspend fun everyRule(): List<RuleRow>
    @Query("SELECT * FROM transactions") suspend fun everyTransaction(): List<TransactionRow>
    @Query("SELECT * FROM transactions WHERE deleted_at IS NOT NULL") suspend fun deletedTransactions(): List<TransactionRow>
    @Query("SELECT * FROM reminders") suspend fun everyReminder(): List<ReminderRow>
    @Query("SELECT * FROM commitments") suspend fun everyCommitment(): List<CommitmentRow>

    /** What another row refers to comes before it: a card whose limit others share, then those cards, then what pays from any of them. */
    @Query("SELECT * FROM payment_methods WHERE dirty ORDER BY pays_from IS NOT NULL, limit_from IS NOT NULL") suspend fun methodsToSend(): List<MethodRow>
    @Query("SELECT * FROM categories WHERE dirty") suspend fun categoriesToSend(): List<CategoryRow>
    @Query("SELECT * FROM merchant_rules WHERE dirty") suspend fun rulesToSend(): List<RuleRow>
    @Query("SELECT * FROM transactions WHERE dirty") suspend fun transactionsToSend(): List<TransactionRow>
    @Query("SELECT * FROM reminders WHERE dirty") suspend fun remindersToSend(): List<ReminderRow>
    @Query("SELECT * FROM commitments WHERE dirty") suspend fun commitmentsToSend(): List<CommitmentRow>
    @Query("SELECT (SELECT COUNT(*) FROM payment_methods WHERE dirty) + (SELECT COUNT(*) FROM categories WHERE dirty) + (SELECT COUNT(*) FROM merchant_rules WHERE dirty) + (SELECT COUNT(*) FROM transactions WHERE dirty) + (SELECT COUNT(*) FROM reminders WHERE dirty) + (SELECT COUNT(*) FROM commitments WHERE dirty)")
    fun toSend(): Flow<Int>
    /** The same, but every edit counts: it also grows when a row that waits already is edited again. */
    @Query("SELECT (SELECT TOTAL(_v) FROM payment_methods WHERE dirty) + (SELECT TOTAL(_v) FROM categories WHERE dirty) + (SELECT TOTAL(_v) FROM merchant_rules WHERE dirty) + (SELECT TOTAL(_v) FROM transactions WHERE dirty) + (SELECT TOTAL(_v) FROM reminders WHERE dirty) + (SELECT TOTAL(_v) FROM commitments WHERE dirty)")
    fun editsToSend(): Flow<Long>

    // Only for a row that gets another id. To delete one, set deleted_at.
    @Query("DELETE FROM payment_methods WHERE id = :id") suspend fun dropMethod(id: String)
    @Query("DELETE FROM categories WHERE id = :id") suspend fun dropCategory(id: String)
    @Query("DELETE FROM merchant_rules WHERE id = :id") suspend fun dropRule(id: String)
    @Query("DELETE FROM transactions WHERE id = :id") suspend fun dropTransaction(id: String)
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun dropReminder(id: String)
    @Query("DELETE FROM commitments WHERE id = :id") suspend fun dropCommitment(id: String)

    @Upsert suspend fun put(row: MethodRow)
    @Upsert suspend fun put(row: CategoryRow)
    @Upsert suspend fun put(row: RuleRow)
    @Upsert suspend fun put(row: TransactionRow)
    @Upsert suspend fun put(row: ReminderRow)
    @Upsert suspend fun put(row: CommitmentRow)

    @Query("SELECT value FROM meta WHERE `key` = :key") suspend fun meta(key: String): String?
    @Query("SELECT * FROM meta WHERE substr(`key`, 1, length(:prefix)) = :prefix") suspend fun metaStarting(prefix: String): List<MetaRow>
    /** All but what the app keeps book of for itself, which no screen shows. */
    @Query("SELECT * FROM meta WHERE `key` NOT IN ('${Ledger.ALARM_AT}', '${Ledger.LOOKED_ON}', '${Replica.LAST_SYNC}', '${Replica.STUCK}') AND substr(`key`, 1, length('${Replica.PULLED}')) <> '${Replica.PULLED}' ORDER BY `key`")
    fun settings(): Flow<List<MetaRow>>
    @Query("DELETE FROM meta WHERE `key` = :key") suspend fun dropMeta(key: String)
    @Upsert suspend fun put(row: MetaRow)

    @Insert suspend fun add(sms: PendingSms): Long
    @Query("SELECT * FROM pending_sms WHERE id = :id AND body IS NOT NULL") suspend fun waiting(id: Long): PendingSms?
    @Query("SELECT * FROM pending_sms WHERE body IS NOT NULL ORDER BY received_at DESC, id DESC") suspend fun waiting(): List<PendingSms>
    /** A bit more than asked for: [amount] as it is written in a fingerprint. */
    @Query("SELECT * FROM pending_sms WHERE body IS NOT NULL AND fingerprint LIKE '%|' || :amount || '|%'") suspend fun waitingWithAmount(amount: String): List<PendingSms>
    @Query("SELECT * FROM pending_sms") suspend fun everySms(): List<PendingSms>
    @Update suspend fun change(sms: PendingSms)
    /** Erases the text, not the row. */
    @Query("UPDATE pending_sms SET body = NULL, fingerprint = NULL, payee = NULL, note = NULL, doubt = NULL WHERE id = :id") suspend fun finish(id: Long)
}

// 2: balance, limit, bill day and "takes money from" of a payment method. 3: reminders. 4: receipts that wait. 5: due date and shared limit of a card, the card and date of a bill.
// 6: commitments, what an entry or a reminder is a part of, and pay later apps. 7: what you left of a bill that does not add up
@Database(version = 7, entities = [MethodRow::class, CategoryRow::class, RuleRow::class, CommitmentRow::class, TransactionRow::class, ReminderRow::class, MetaRow::class, PendingSms::class],
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7)])
@TypeConverters(Converters::class)
abstract class Db : RoomDatabase() {
    abstract fun dao(): LedgerDao

    companion object {
        // Without a way to upgrade, a new version must refuse to open an old database rather than empty it
        fun open(context: Context, name: String = "expenses.db"): Db = Room.databaseBuilder(context, Db::class.java, name).build()
        fun inMemory(context: Context): Db = Room.inMemoryDatabaseBuilder(context, Db::class.java).build()
    }
}

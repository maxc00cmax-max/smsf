package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * The ledger's only door. Nothing here deletes: a reset inserts a baseline, and every total is
 * recomputed from the rows between that baseline and now.
 */
@Dao
interface MoneyLedgerDao {

    /** Ignored when this provider row is already stored, which is what makes re-capture harmless. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMovement(entity: MoneyMovementEntity): Long

    @Query("SELECT COUNT(*) FROM money_movements WHERE operationNumber = :operationNumber")
    suspend fun countByOperationNumber(operationNumber: String): Int

    @Insert
    suspend fun insertBaseline(entity: MoneyBaselineEntity): Long

    @Query("SELECT baselineMs FROM money_baselines WHERE direction = :direction ORDER BY baselineMs DESC, id DESC LIMIT 1")
    suspend fun currentBaseline(direction: String): Long?

    /** Every past baseline, newest first. Kept so the period before a reset is still readable. */
    @Query("SELECT * FROM money_baselines ORDER BY baselineMs DESC, id DESC")
    suspend fun baselines(): List<MoneyBaselineEntity>

    /**
     * The totals between two instants, with one movement counted once.
     *
     * The write path already refuses a second row with an operation number it has seen, but that is a
     * read-then-write check: two captures of the same message a millisecond apart can both pass it,
     * and one of them arrives as a notification while the other arrives as an SMS. So the sum itself
     * keeps only the first row for each operation number, which is the same rule the parser's own
     * totals use and the same rule the tests assert.
     */
    @Query(
        """
        SELECT
          COALESCE(SUM(CASE WHEN m.direction = 'RECEIVED' THEN m.amountMinor ELSE 0 END), 0) AS receivedMinor,
          COALESCE(SUM(CASE WHEN m.direction = 'RECEIVED' THEN 1 ELSE 0 END), 0) AS receivedCount,
          COALESCE(SUM(CASE WHEN m.direction = 'SENT' THEN m.amountMinor ELSE 0 END), 0) AS sentPrincipalMinor,
          COALESCE(SUM(CASE WHEN m.direction = 'SENT' THEN 1 ELSE 0 END), 0) AS sentCount,
          COALESCE(SUM(CASE WHEN m.direction = 'SENT' THEN COALESCE(m.feeMinor, 0) ELSE 0 END), 0) AS feeMinor,
          COALESCE(SUM(CASE WHEN m.direction = 'SKIPPED' THEN 1 ELSE 0 END), 0) AS skippedCount,
          COALESCE(SUM(CASE WHEN m.currency <> 'EGP' THEN 1 ELSE 0 END), 0) AS otherCurrencyCount
        FROM money_movements m
        WHERE m.occurredAtMs >= :fromMs AND m.occurredAtMs <= :toMs
          AND (
            m.operationNumber IS NULL
            OR m.id = (
              SELECT MIN(d.id) FROM money_movements d
              WHERE d.operationNumber = m.operationNumber
                AND d.occurredAtMs >= :fromMs AND d.occurredAtMs <= :toMs
            )
          )
        """
    )
    suspend fun totalsBetween(fromMs: Long, toMs: Long): MoneyTotalsRow

    /** The messages behind a total, so a wrong parse is visible instead of folded in. */
    @Query(
        "SELECT * FROM money_movements WHERE occurredAtMs >= :fromMs AND occurredAtMs <= :toMs " +
            "ORDER BY occurredAtMs ASC, id ASC LIMIT :limit"
    )
    suspend fun movementsBetween(fromMs: Long, toMs: Long, limit: Int = 50): List<MoneyMovementEntity>
}

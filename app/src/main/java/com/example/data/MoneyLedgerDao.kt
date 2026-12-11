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

    @Query(
        """
        SELECT
          COALESCE(SUM(CASE WHEN direction = 'RECEIVED' THEN amountMinor ELSE 0 END), 0) AS receivedMinor,
          COALESCE(SUM(CASE WHEN direction = 'RECEIVED' THEN 1 ELSE 0 END), 0) AS receivedCount,
          COALESCE(SUM(CASE WHEN direction = 'SENT' THEN amountMinor ELSE 0 END), 0) AS sentPrincipalMinor,
          COALESCE(SUM(CASE WHEN direction = 'SENT' THEN 1 ELSE 0 END), 0) AS sentCount,
          COALESCE(SUM(CASE WHEN direction = 'SENT' THEN COALESCE(feeMinor, 0) ELSE 0 END), 0) AS feeMinor,
          COALESCE(SUM(CASE WHEN direction = 'SKIPPED' THEN 1 ELSE 0 END), 0) AS skippedCount,
          COALESCE(SUM(CASE WHEN currency <> 'EGP' THEN 1 ELSE 0 END), 0) AS otherCurrencyCount
        FROM money_movements
        WHERE occurredAtMs >= :fromMs AND occurredAtMs <= :toMs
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

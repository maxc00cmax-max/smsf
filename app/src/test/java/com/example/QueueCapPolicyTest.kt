package com.example

import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.DispatchStatus
import com.example.data.QueueCapPolicy
import com.example.data.SmsDispatchEntity
import com.example.data.channel.DispatchChannelNames
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The queue ceiling.
 *
 * What would have to break for these tests to fail: the queue growing past its cap, the newest being
 * dropped instead of the oldest, a dropped row disappearing from the log, or the drain sending more
 * than a batch at a time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueCapPolicyTest {

    private lateinit var db: AppDatabase

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun close() {
        db.close()
    }

    private suspend fun queue(count: Int) {
        val dao = db.smsDispatchDao()
        for (index in 1..count) {
            dao.insert(
                SmsDispatchEntity(
                    originalSender = "بنك",
                    matchedSection = "قسم",
                    messageBody = "رسالة $index",
                    targetPhone = "01000000000",
                    subscriptionId = 1,
                    dedupeHash = "hash-$index",
                    channel = DispatchChannelNames.SMS,
                    status = DispatchStatus.PENDING,
                    createdAtMs = 1_000L + index
                )
            )
        }
    }

    @Test
    fun `the queue is trimmed to the cap and the oldest go first`() = runBlocking {
        queue(8)
        val dropped = QueueCapPolicy.trim(db.smsDispatchDao(), nowMs = 2_000L, cap = 5)

        assertEquals(3, dropped)
        assertEquals(5, db.smsDispatchDao().countQueued())
        val ids = db.smsDispatchDao().oldestQueuedIds(10)
        val bodies = ids.map { db.smsDispatchDao().getById(it)?.messageBody }
        assertTrue(
            "the oldest three must be the ones that went: $bodies",
            bodies.containsAll(listOf("رسالة 4", "رسالة 5", "رسالة 6"))
        )
        assertTrue("the newest must survive: $bodies", bodies.contains("رسالة 8"))
    }

    @Test
    fun `a dropped row is still in the log, with a reason`() = runBlocking {
        queue(4)
        QueueCapPolicy.trim(db.smsDispatchDao(), nowMs = 2_000L, cap = 2)
        assertEquals("nothing queued beyond the cap", 2, db.smsDispatchDao().countQueued())

        val droppedRows = (1..4).mapNotNull { db.smsDispatchDao().getById(it.toLong()) }
            .filter { it.status == DispatchStatus.DROPPED }
        assertEquals(2, droppedRows.size)
        assertTrue(droppedRows.all { it.errorReason == QueueCapPolicy.DROP_REASON })
    }

    @Test
    fun `a burst of six hundred and twenty loses nothing`() = runBlocking {
        // Her question in round two, and the answer that matters: volume must not cost a message.
        // The working ceiling is a safety net far above any burst, so a 620 message morning drops
        // nothing at all.
        queue(620)
        assertEquals(0, QueueCapPolicy.trim(db.smsDispatchDao(), nowMs = 2_000L))
        assertEquals(620, db.smsDispatchDao().countQueued())
        val dropped = (1..620).mapNotNull { db.smsDispatchDao().getById(it.toLong()) }
            .count { it.status == DispatchStatus.DROPPED }
        assertEquals("nothing may be dropped by volume", 0, dropped)
    }

    @Test
    fun `a queue inside the cap is left alone`() = runBlocking {
        queue(3)
        assertEquals(0, QueueCapPolicy.trim(db.smsDispatchDao(), nowMs = 2_000L, cap = 5))
        assertEquals(3, db.smsDispatchDao().countQueued())
    }

    @Test
    fun `the drain is a batch, never the whole backlog`() {
        assertEquals(20, QueueCapPolicy.drainBatch(queued = 5_000))
        assertEquals(3, QueueCapPolicy.drainBatch(queued = 3))
        assertEquals(0, QueueCapPolicy.drainBatch(queued = 0))
    }
}

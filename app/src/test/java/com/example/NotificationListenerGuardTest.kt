package com.example

import com.example.sms.NotificationListenerGuard
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round four: the notification listener must never throw into the framework.
 *
 * What would have to break for these tests to fail: an exception escaping a listener callback, which
 * takes the whole app process down with it and stops SMS forwarding too, or cancellation being
 * swallowed, which would leave the service unable to stop its own work.
 */
class NotificationListenerGuardTest {

    @Test
    fun `an exception inside the callback does not escape`() {
        var reachedAfter = false
        NotificationListenerGuard.guard { throw IllegalStateException("a notification with no text") }
        reachedAfter = true
        assertEquals("the callback returned normally", true, reachedAfter)
    }

    @Test
    fun `an error is swallowed the same way an exception is`() {
        var reachedAfter = false
        NotificationListenerGuard.guard { throw StackOverflowError() }
        reachedAfter = true
        assertEquals("the callback returned normally", true, reachedAfter)
    }

    @Test
    fun `cancellation is not swallowed`() {
        var thrown: Throwable? = null
        try {
            NotificationListenerGuard.guard { throw CancellationException("the service is stopping") }
        } catch (t: Throwable) {
            thrown = t
        }
        assertEquals(
            "cancellation must reach the caller",
            true,
            thrown is CancellationException
        )
    }

    @Test
    fun `a normal callback runs once`() {
        var runs = 0
        NotificationListenerGuard.guard { runs++ }
        assertEquals(1, runs)
    }
}

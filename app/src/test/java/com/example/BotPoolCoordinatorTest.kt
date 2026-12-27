package com.example

import com.example.data.ChannelSelection
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.DispatchChannelNames
import com.example.data.channel.TelegramChannel
import com.example.data.channel.TelegramCredentials
import com.example.sms.BotPoolCoordinator
import com.example.sms.TelegramDestinationDispatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotPoolCoordinatorTest {

    private val now = 1_765_000_000_000L

    private val botA = DispatchDestination.telegram(botToken = "111:tokenA", chatId = "-100555", label = "بوت ١")
    private val botB = DispatchDestination.telegram(botToken = "222:tokenB", chatId = "-100555", label = "بوت ٢")
    private val otherChatBot = DispatchDestination.telegram(botToken = "333:tokenC", chatId = "-100999", label = "بوت آخر")

    private fun config(bots: List<DispatchDestination>) = ForwardingConfig(
        smsForwardingEnabled = true,
        sectionName = "VF-Cash",
        matchMode = SectionMatchMode.ALL_SMS,
        smsRuleVerified = true,
        channelSelection = ChannelSelection.TELEGRAM_ONLY,
        destinations = bots,
        hasDestinationStore = true,
        isForwardingEnabled = true
    )

    private fun row(id: Long = 12L, destinationId: String = botA.id, createdAtMs: Long = now) = SmsDispatchEntity(
        id = id,
        originalSender = "VF-Cash",
        matchedSection = "VF-Cash",
        messageBody = "تم استلام 500 جنيه",
        targetPhone = "",
        subscriptionId = 1,
        dedupeHash = "hash-$id",
        destinationId = destinationId,
        destinationLabel = "بوت ١",
        channel = DispatchChannelNames.TELEGRAM,
        createdAtMs = createdAtMs
    )

    @Test
    fun `round robin sends each message to exactly one bot sharing the same chat`() = runBlocking {
        val pool = BotPoolCoordinator()
        val cfg = config(listOf(botA, botB))
        val targets = mutableListOf<String>()

        val first = TelegramDestinationDispatch.sendWithPool(row(1L), cfg, pool, now) { creds ->
            targets += creds.botToken
            ChannelSendResult.Accepted
        }
        val second = TelegramDestinationDispatch.sendWithPool(row(2L), cfg, pool, now + 1000L) { creds ->
            targets += creds.botToken
            ChannelSendResult.Accepted
        }

        assertEquals(ChannelSendResult.Accepted, first.finalResult)
        assertEquals(ChannelSendResult.Accepted, second.finalResult)
        assertEquals(2, targets.size)
        assertEquals(setOf(botA.botToken, botB.botToken), targets.toSet())
        assertNull(first.rescuedByBot)
        assertNull(second.rescuedByBot)
    }

    @Test
    fun `rate limited bot fails over immediately to the backup bot in the same chat`() = runBlocking {
        val pool = BotPoolCoordinator()
        val cfg = config(listOf(botA, botB))
        val attempted = mutableListOf<String>()

        val result = TelegramDestinationDispatch.sendWithPool(row(5L), cfg, pool, now) { creds ->
            attempted += creds.botToken
            if (creds.botToken == botA.botToken) {
                ChannelSendResult.Retry("rate_limited", 30_000L)
            } else {
                ChannelSendResult.Accepted
            }
        }

        assertEquals(ChannelSendResult.Accepted, result.finalResult)
        assertEquals(listOf(botA.botToken, botB.botToken), attempted)
        assertEquals(botB.id, result.rescuedByBot?.id)
        assertEquals(1, result.failedAttempts.size)
        assertFalse(pool.isAvailable(botA.id, now + 10_000L))
        assertTrue(pool.isAvailable(botA.id, now + 35_000L))
    }

    @Test
    fun `dead token fails over immediately and marks bot unavailable`() = runBlocking {
        val pool = BotPoolCoordinator()
        val cfg = config(listOf(botA, botB))

        val result = TelegramDestinationDispatch.sendWithPool(row(6L), cfg, pool, now) { creds ->
            if (creds.botToken == botA.botToken) {
                ChannelSendResult.CredentialInvalid("token_rejected")
            } else {
                ChannelSendResult.Accepted
            }
        }

        assertEquals(ChannelSendResult.Accepted, result.finalResult)
        assertEquals(botB.id, result.rescuedByBot?.id)
        assertTrue(pool.healthOf(botA.id)?.permanentlyDisabled == true)
        assertFalse(pool.isAvailable(botA.id, now + 60 * 60_000L))
    }

    @Test
    fun `unconfirmed mid flight send stops without retrying another bot to avoid duplicates`() = runBlocking {
        val pool = BotPoolCoordinator()
        val cfg = config(listOf(botA, botB))
        val attempted = mutableListOf<String>()

        val result = TelegramDestinationDispatch.sendWithPool(row(7L), cfg, pool, now) { creds ->
            attempted += creds.botToken
            ChannelSendResult.Unconfirmed("unconfirmed_delivery")
        }

        assertEquals(ChannelSendResult.Unconfirmed("unconfirmed_delivery"), result.finalResult)
        assertEquals(1, attempted.size)
        assertNull(result.rescuedByBot)
    }

    @Test
    fun `removed destination does not redirect to a bot serving a different chat`() = runBlocking {
        val pool = BotPoolCoordinator()
        val result = TelegramDestinationDispatch.sendWithPool(row(8L, botA.id), config(listOf(otherChatBot)), pool, now) {
            ChannelSendResult.Accepted
        }
        assertEquals(ChannelSendResult.Rejected("destination_unavailable"), result.finalResult)
        assertNull(result.attemptedBot)
    }

    @Test
    fun `three transient failures in ten minutes open circuit for thirty minutes then recover`() {
        val pool = BotPoolCoordinator()
        assertFalse(pool.recordTransientFailure(botA.id, "no_network", now))
        assertFalse(pool.recordTransientFailure(botA.id, "no_network", now + 60_000L))
        assertTrue(pool.recordTransientFailure(botA.id, "no_network", now + 120_000L))

        assertFalse(pool.isAvailable(botA.id, now + 10 * 60_000L))
        assertTrue(pool.isAvailable(botA.id, now + 33 * 60_000L))
        assertTrue(pool.recordSuccess(botA.id, now + 34 * 60_000L))
        assertNull(pool.healthOf(botA.id))
    }

    @Test
    fun `alert sanitizer strips raw dumps, placeholders, and stack traces`() {
        val raw = "Input(token=secret) خطأ {{bad}} في البوت\nat com.example.Foo(Bar.kt:12)\njava.io.IOException: boom"
        val clean = BotPoolCoordinator.sanitizeForUser(raw)
        assertFalse(clean.contains("Input("))
        assertFalse(clean.contains("{{"))
        assertFalse(clean.contains("at com.example"))
        assertFalse(clean.contains("java.io"))
        assertTrue(clean.contains("خطأ"))

        val alert = BotPoolCoordinator.buildFailureAlertText(
            failedBotLabel = "بوت ١",
            reasonArabic = "توكين البوت مرفوض",
            rescuedByBotLabel = "بوت ٢",
            lastMessagePreview = "تم استلام 500 جنيه",
            pendingCount = 3
        )
        assertTrue(alert.contains("بوت ١"))
        assertTrue(alert.contains("بوت ٢"))
        assertTrue(alert.contains("500 جنيه"))
        assertTrue(alert.contains("3"))
    }

    @Test
    fun `telegram message formatting shows yellow for normal, red for delayed, and divider`() {
        val channel = TelegramChannel(TelegramCredentials(botToken = "1:abc", chatId = "123"))
        val fresh = channel.formatMessage(row(id = 12L, createdAtMs = now), nowMs = now + 5_000L)
        assertNotNull(fresh)
        assertTrue(fresh.startsWith("🟡 #12 | SMS | VF-Cash"))
        assertTrue(fresh.contains("تم استلام 500 جنيه"))
        assertTrue(fresh.endsWith(TelegramChannel.MESSAGE_DIVIDER))

        val delayed = channel.formatMessage(row(id = 13L, createdAtMs = now), nowMs = now + 3 * 60_000L)
        assertTrue(delayed.startsWith("🔴 #13 | SMS | VF-Cash"))
        assertTrue(delayed.endsWith(TelegramChannel.MESSAGE_DIVIDER))
    }

    @Test
    fun `sanitizer regexes escape all literal braces for Android ICU compatibility`() {
        val patterns = listOf(
            BotPoolCoordinator.RAW_INPUT_DUMP_REGEX.pattern,
            BotPoolCoordinator.TEMPLATE_PLACEHOLDER_REGEX.pattern,
            BotPoolCoordinator.STRAY_BRACES_REGEX.pattern
        )
        for (pattern in patterns) {
            var escaped = false
            var inCharClass = false
            for (i in pattern.indices) {
                val ch = pattern[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\') {
                    escaped = true
                    continue
                }
                if (ch == '[') {
                    inCharClass = true
                    continue
                }
                if (ch == ']') {
                    inCharClass = false
                    continue
                }
                if (!inCharClass && (ch == '{' || ch == '}')) {
                    throw AssertionError("Unescaped '$ch' at index $i in pattern: $pattern")
                }
            }
        }
    }

    @Test
    fun `sanitizer handles VPN and network strings containing regex metacharacters`() {
        val input = "تغيّرت الشبكة أو VPN [tun0] (10.0.0.1/24)+?* {{old}} stray {{ and }}"
        val cleaned = BotPoolCoordinator.sanitizeForUser(input)
        assertTrue(cleaned.contains("[tun0]"))
        assertTrue(cleaned.contains("(10.0.0.1/24)+?*"))
        assertFalse(cleaned.contains("{{"))
        assertFalse(cleaned.contains("}}"))
    }

    @Test
    fun `twelve bots sharing one chat collapse into one row while other chats and sms stay separate`() {
        val twelveBots = (1..12).map { i ->
            DispatchDestination.telegram(botToken = "$i:tok$i", chatId = "-100555", label = "بوت $i")
        }
        val otherChat = DispatchDestination.telegram(botToken = "99:other", chatId = "-100999", label = "بوت آخر")
        val sms = DispatchDestination.sms("01012345678", label = "SMS")

        val collapsed = TelegramDestinationDispatch.collapseByChatPool(twelveBots + otherChat + sms)
        assertEquals(3, collapsed.size)
        assertEquals(twelveBots.first().id, collapsed[0].id)
        assertEquals(otherChat.id, collapsed[1].id)
        assertEquals(sms.id, collapsed[2].id)

        val memberIds = TelegramDestinationDispatch.poolMemberIds(collapsed[0], twelveBots + otherChat + sms)
        assertEquals(12, memberIds.size)
        assertEquals(twelveBots.map { it.id }.toSet(), memberIds.toSet())
    }

    @Test
    fun `twelve bots sharing one chat distribute twelve messages evenly without repeats`() = runBlocking {
        val pool = BotPoolCoordinator()
        val twelveBots = (1..12).map { i ->
            DispatchDestination.telegram(botToken = "$i:tok$i", chatId = "-100555", label = "بوت $i")
        }
        val cfg = config(twelveBots)
        val hits = mutableListOf<String>()

        for (i in 1..12) {
            val res = TelegramDestinationDispatch.sendWithPool(
                row(id = i.toLong(), destinationId = twelveBots.first().id, createdAtMs = now + i),
                cfg,
                pool,
                now + i
            ) { creds ->
                hits += creds.botToken
                ChannelSendResult.Accepted
            }
            assertEquals(ChannelSendResult.Accepted, res.finalResult)
        }

        assertEquals(12, hits.size)
        assertEquals(twelveBots.map { it.botToken }.toSet(), hits.toSet())
    }

    @Test
    fun `when every bot fails a retryable error wins over a permanent error so the message is rescheduled`() = runBlocking {
        val pool = BotPoolCoordinator()
        val botC = DispatchDestination.telegram(botToken = "333:tokenC", chatId = "-100555", label = "بوت ٣")
        val cfg = config(listOf(botA, botB, botC))

        val res = TelegramDestinationDispatch.sendWithPool(row(99L), cfg, pool, now) { creds ->
            when (creds.botToken) {
                botA.botToken -> ChannelSendResult.Retry("rate_limited", 30_000L)
                botB.botToken -> ChannelSendResult.Retry("http_502", 10_000L)
                else -> ChannelSendResult.CredentialInvalid("token_rejected")
            }
        }

        assertEquals(ChannelSendResult.Retry("http_502", 10_000L), res.finalResult)
        assertEquals(3, res.failedAttempts.size)
        assertNull(res.rescuedByBot)
        assertTrue(pool.healthOf(botC.id)?.permanentlyDisabled == true)
    }

    @Test
    fun `direct bot test hits every bot token once even when all share the same chat and flags the broken bot`() = runBlocking {
        val fourBots = (1..4).map { i ->
            DispatchDestination.telegram(botToken = "$i:tok$i", chatId = "-100555", label = "بوت $i")
        }
        val calledTokens = mutableListOf<String>()

        val outcomes = TelegramDestinationDispatch.testBotsDirectly(fourBots) { _, creds ->
            calledTokens += creds.botToken
            if (creds.botToken == "3:tok3") {
                ChannelSendResult.CredentialInvalid("token_rejected")
            } else {
                ChannelSendResult.Accepted
            }
        }

        assertEquals(fourBots.map { it.botToken }, calledTokens)
        assertEquals(4, outcomes.size)
        assertEquals(3, outcomes.count { it.result is ChannelSendResult.Accepted })
        val failed = outcomes.single { it.result !is ChannelSendResult.Accepted }
        assertEquals(fourBots[2].id, failed.bot.id)
        assertEquals(ChannelSendResult.CredentialInvalid("token_rejected"), failed.result)
    }

    @Test
    fun `seven bots in one card distribute fourteen notifications evenly two each with zero duplicates`() = runBlocking {
        val pool = BotPoolCoordinator()
        val sevenBots = (1..7).map { i ->
            DispatchDestination.telegram(botToken = "100$i:tok$i", chatId = "-100777", label = "بوت $i")
        }
        val cfg = config(sevenBots)
        val counts = mutableMapOf<String, Int>()

        for (msg in 1..14) {
            val res = TelegramDestinationDispatch.sendWithPool(
                row(id = msg.toLong(), destinationId = sevenBots.first().id, createdAtMs = now + msg),
                cfg,
                pool,
                now + msg
            ) { creds ->
                counts[creds.botToken] = (counts[creds.botToken] ?: 0) + 1
                ChannelSendResult.Accepted
            }
            assertEquals(ChannelSendResult.Accepted, res.finalResult)
        }

        assertEquals(7, counts.size)
        assertTrue(counts.values.all { it == 2 })
    }

    @Test
    fun `circular failover wraps from last bot back to first bot and skips chat_not_found`() = runBlocking {
        val pool = BotPoolCoordinator()
        val sevenBots = (1..7).map { i ->
            DispatchDestination.telegram(botToken = "200$i:tok$i", chatId = "-100777", label = "بوت $i")
        }
        val cfg = config(sevenBots)

        // Advance cursor to index 4 (5th bot).
        repeat(4) { i ->
            TelegramDestinationDispatch.sendWithPool(row(i.toLong() + 1L, sevenBots.first().id), cfg, pool, now) {
                ChannelSendResult.Accepted
            }
        }

        val attemptedOrder = mutableListOf<String>()
        val targetBot = sevenBots[2] // 3rd bot — reached only after wrapping 5 -> 6 -> 7 -> 1 -> 2 -> 3
        val res = TelegramDestinationDispatch.sendWithPool(row(50L, sevenBots.first().id), cfg, pool, now + 10_000L) { creds ->
            attemptedOrder += creds.botToken
            when (creds.botToken) {
                sevenBots[4].botToken -> ChannelSendResult.Rejected("chat_not_found")
                sevenBots[5].botToken -> ChannelSendResult.Retry("rate_limited", 20_000L)
                sevenBots[6].botToken -> ChannelSendResult.CredentialInvalid("bot_blocked")
                sevenBots[0].botToken -> ChannelSendResult.Rejected("chat_migrated")
                sevenBots[1].botToken -> ChannelSendResult.Retry("rate_limited", 15_000L)
                targetBot.botToken -> ChannelSendResult.Accepted
                else -> error("unexpected bot ${creds.botToken}")
            }
        }

        assertEquals(ChannelSendResult.Accepted, res.finalResult)
        assertEquals(
            listOf(
                sevenBots[4].botToken,
                sevenBots[5].botToken,
                sevenBots[6].botToken,
                sevenBots[0].botToken,
                sevenBots[1].botToken,
                targetBot.botToken
            ),
            attemptedOrder
        )
        assertEquals(targetBot.id, res.rescuedByBot?.id)
    }

    @Test
    fun `disabling two of seven bots still distributes evenly across remaining five healthy bots`() = runBlocking {
        val pool = BotPoolCoordinator()
        val sevenBots = (1..7).mapIndexed { idx, i ->
            DispatchDestination.telegram(botToken = "300$i:tok$i", chatId = "-100888", label = "بوت $i")
                .copy(enabled = idx !in setOf(0, 3))
        }
        val cfg = config(sevenBots)
        val counts = mutableMapOf<String, Int>()

        for (msg in 1..10) {
            val res = TelegramDestinationDispatch.sendWithPool(
                row(id = msg.toLong(), destinationId = sevenBots[1].id, createdAtMs = now + msg),
                cfg,
                pool,
                now + msg
            ) { creds ->
                counts[creds.botToken] = (counts[creds.botToken] ?: 0) + 1
                ChannelSendResult.Accepted
            }
            assertEquals(ChannelSendResult.Accepted, res.finalResult)
        }

        assertEquals(5, counts.size)
        assertTrue(counts.values.all { it == 2 })
    }

    @Test
    fun `two cards with different chat ids collapse to one row each and rotate independently`() = runBlocking {
        val pool = BotPoolCoordinator()
        val cardOne = (1..3).map { i ->
            DispatchDestination.telegram(botToken = "400$i:tok$i", chatId = "-100111", label = "كارت1-$i")
        }
        val cardTwo = (1..4).map { i ->
            DispatchDestination.telegram(botToken = "500$i:tok$i", chatId = " -100222 ", label = "كارت2-$i")
        }
        val all = cardOne + cardTwo
        val cfg = config(all)

        val collapsed = TelegramDestinationDispatch.collapseByChatPool(all)
        assertEquals(2, collapsed.size)

        val cardOneHits = mutableMapOf<String, Int>()
        val cardTwoHits = mutableMapOf<String, Int>()
        for (i in 1..12) {
            TelegramDestinationDispatch.sendWithPool(row(i.toLong(), collapsed[0].id), cfg, pool, now + i) { creds ->
                cardOneHits[creds.botToken] = (cardOneHits[creds.botToken] ?: 0) + 1
                ChannelSendResult.Accepted
            }
            TelegramDestinationDispatch.sendWithPool(row(100L + i, collapsed[1].id), cfg, pool, now + i) { creds ->
                cardTwoHits[creds.botToken] = (cardTwoHits[creds.botToken] ?: 0) + 1
                ChannelSendResult.Accepted
            }
        }

        assertEquals(3, cardOneHits.size)
        assertTrue(cardOneHits.values.all { it == 4 })
        assertEquals(4, cardTwoHits.size)
        assertTrue(cardTwoHits.values.all { it == 3 })
    }

    @Test
    fun `cleanTelegramInput strips invisible bidi marks and persisted cursor survives restart`() {
        val dirty = DispatchDestination.telegram(
            botToken = "\u200E123456:ABCDEFGHIJKLMNOPQRSTUVWXYZ12345\u200F",
            chatId = "\u2066-100555\u2069 ",
            label = " بوت ١ "
        )
        assertEquals("123456:ABCDEFGHIJKLMNOPQRSTUVWXYZ12345", dirty.botToken)
        assertEquals("-100555", dirty.chatId)
        assertEquals("tg-123456--100555", dirty.id)

        val persisted = mutableMapOf<String, Int>()
        val bots = (1..3).map { i ->
            DispatchDestination.telegram(botToken = "600$i:tok$i", chatId = "-100555", label = "ب$i")
        }
        val pool1 = BotPoolCoordinator().apply {
            attachCursorStore(read = { persisted[it] ?: 0 }, write = { k, v -> persisted[k] = v })
        }
        val firstPick = pool1.orderedCandidates(bots, "-100555", now).first().id

        val poolAfterRestart = BotPoolCoordinator().apply {
            attachCursorStore(read = { persisted[it] ?: 0 }, write = { k, v -> persisted[k] = v })
        }
        val secondPick = poolAfterRestart.orderedCandidates(bots, "-100555", now).first().id
        assertFalse(firstPick == secondPick)
    }

    @Test
    fun `single bot alone delivers all messages even after transient test failures`() = runBlocking {
        val pool = BotPoolCoordinator()
        val cfg = config(listOf(botA))

        repeat(3) { i ->
            TelegramDestinationDispatch.recordTestOutcome(
                botA,
                ChannelSendResult.Rejected("chat_not_found"),
                now + i * 1_000L
            )
        }
        val delivered = mutableListOf<String>()
        for (i in 1..4) {
            val res = TelegramDestinationDispatch.sendWithPool(
                row(id = i.toLong(), destinationId = botA.id, createdAtMs = now + 5_000L + i),
                cfg,
                pool,
                now + 5_000L + i
            ) { creds ->
                delivered += creds.botToken
                ChannelSendResult.Accepted
            }
            assertEquals(ChannelSendResult.Accepted, res.finalResult)
        }
        assertEquals(4, delivered.size)
        assertEquals(setOf(botA.botToken), delivered.toSet())
    }

    @Test
    fun `two bots distribute evenly and fail over bidirectionally plus cooling fallback`() = runBlocking {
        val pool = BotPoolCoordinator()
        val cfg = config(listOf(botA, botB))
        val hits = mutableListOf<String>()

        for (i in 1..6) {
            val res = TelegramDestinationDispatch.sendWithPool(
                row(id = i.toLong(), destinationId = botA.id, createdAtMs = now + i),
                cfg,
                pool,
                now + i
            ) { creds ->
                hits += creds.botToken
                ChannelSendResult.Accepted
            }
            assertEquals(ChannelSendResult.Accepted, res.finalResult)
        }
        assertEquals(3, hits.count { it == botA.botToken })
        assertEquals(3, hits.count { it == botB.botToken })

        // Force botA into temporary rate-limit cooldown.
        pool.recordRateLimit(botA.id, 30_000L, now + 100L)
        // While healthy botB succeeds, cooling botA is not touched.
        val healthyRes = TelegramDestinationDispatch.sendWithPool(row(20L, botA.id), cfg, pool, now + 5_000L) { creds ->
            assertEquals(botB.botToken, creds.botToken)
            ChannelSendResult.Accepted
        }
        assertEquals(ChannelSendResult.Accepted, healthyRes.finalResult)

        // When botB suddenly fails, cooling botA acts as fallback and rescues the message.
        val rescueAttempts = mutableListOf<String>()
        val rescued = TelegramDestinationDispatch.sendWithPool(row(21L, botA.id), cfg, pool, now + 6_000L) { creds ->
            rescueAttempts += creds.botToken
            if (creds.botToken == botB.botToken) ChannelSendResult.CredentialInvalid("token_rejected")
            else ChannelSendResult.Accepted
        }
        assertEquals(ChannelSendResult.Accepted, rescued.finalResult)
        assertEquals(listOf(botB.botToken, botA.botToken), rescueAttempts)
        assertEquals(botA.id, rescued.rescuedByBot?.id)
    }

    @Test
    fun `dynamic pool scaling from one to two to seven and back to one never starves or fails`() = runBlocking {
        val pool = BotPoolCoordinator()
        val bots = (1..7).map { i ->
            DispatchDestination.telegram(botToken = "700$i:tok$i", chatId = "-100321", label = "ب$i")
        }

        // Start with 1 bot, expand to 2, then 7, then shrink back to 1.
        for (size in listOf(1, 2, 7, 2, 1)) {
            val active = bots.take(size)
            val cfg = config(active)
            val roundHits = mutableMapOf<String, Int>()
            repeat(size * 2) { idx ->
                val res = TelegramDestinationDispatch.sendWithPool(
                    row(id = (size * 100L + idx), destinationId = active.first().id, createdAtMs = now + idx),
                    cfg,
                    pool,
                    now + idx
                ) { creds ->
                    roundHits[creds.botToken] = (roundHits[creds.botToken] ?: 0) + 1
                    ChannelSendResult.Accepted
                }
                assertEquals(ChannelSendResult.Accepted, res.finalResult)
            }
            assertEquals(size, roundHits.size)
            assertTrue(roundHits.values.all { it == 2 })
        }
    }

    @Test
    fun `selectOnePerChatForTest rotates across bots in a single card while keeping one per chat`() {
        val pool = BotPoolCoordinator()
        val card1 = listOf(botA, botB)
        val firstBatch = TelegramDestinationDispatch.selectOnePerChatForTest(card1, pool, now)
        val secondBatch = TelegramDestinationDispatch.selectOnePerChatForTest(card1, pool, now + 1_000L)
        assertEquals(1, firstBatch.size)
        assertEquals(1, secondBatch.size)
        assertFalse("consecutive test-all clicks must rotate across bots in the card", firstBatch.first().id == secondBatch.first().id)

        val multiCard = listOf(botA, botB, otherChatBot)
        val perCard = TelegramDestinationDispatch.selectOnePerChatForTest(multiCard, pool, now + 2_000L)
        assertEquals(2, perCard.size)
        assertEquals(setOf("-100555", "-100999"), perCard.map { it.chatId.trim() }.toSet())
    }
}

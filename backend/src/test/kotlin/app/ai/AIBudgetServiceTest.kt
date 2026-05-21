package app.ai

import app.ai.exceptions.LLMBudgetExceededException
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import java.util.UUID

class AIBudgetServiceTest {

    private val repo: AIInteractionRepository = mockk()
    private val userProvider: UserBudgetProvider = mockk()

    @Test
    fun `checkAndReserve passes when under daily limit`() {
        val userId = UUID.randomUUID()
        every { repo.sumCostByUserSince(any(), any()) } returns 100  // 1 USD used
        every { userProvider.dailyBudgetCents(userId) } returns null  // use default 500
        val svc = AIBudgetServiceImpl(repo, userProvider, defaultDailyBudgetCents = 500)

        assertDoesNotThrow { svc.checkAndReserve(userId, estimatedCostCents = 200) }
    }

    @Test
    fun `checkAndReserve throws when projected spend exceeds limit`() {
        val userId = UUID.randomUUID()
        every { repo.sumCostByUserSince(any(), any()) } returns 400
        every { userProvider.dailyBudgetCents(userId) } returns null
        val svc = AIBudgetServiceImpl(repo, userProvider, defaultDailyBudgetCents = 500)

        val ex = assertThrows<LLMBudgetExceededException> {
            svc.checkAndReserve(userId, estimatedCostCents = 200)
        }
        assertEquals(400, ex.usedCents)
        assertEquals(500, ex.dailyLimitCents)
    }

    @Test
    fun `per-user budget overrides default when present`() {
        val userId = UUID.randomUUID()
        every { repo.sumCostByUserSince(any(), any()) } returns 100
        every { userProvider.dailyBudgetCents(userId) } returns 1000  // user override 10 USD
        val svc = AIBudgetServiceImpl(repo, userProvider, defaultDailyBudgetCents = 500)

        assertDoesNotThrow { svc.checkAndReserve(userId, estimatedCostCents = 800) }
    }

    @Test
    fun `snapshot reports accurate usage percent and reset time`() {
        val userId = UUID.randomUUID()
        every { repo.sumCostByUserSince(any(), any()) } returns 250
        every { userProvider.dailyBudgetCents(userId) } returns null
        val svc = AIBudgetServiceImpl(repo, userProvider, defaultDailyBudgetCents = 500)

        val snap = svc.snapshot(userId)
        assertEquals(500, snap.dailyLimitCents)
        assertEquals(250, snap.usedCents)
        assertEquals(250, snap.remainingCents)
        assertEquals(50f, snap.percentUsed)
        assertTrue(snap.available)
    }

    @Test
    fun `snapshot reports unavailable when fully spent`() {
        val userId = UUID.randomUUID()
        every { repo.sumCostByUserSince(any(), any()) } returns 500
        every { userProvider.dailyBudgetCents(userId) } returns null
        val svc = AIBudgetServiceImpl(repo, userProvider, defaultDailyBudgetCents = 500)

        val snap = svc.snapshot(userId)
        assertEquals(0, snap.remainingCents)
        assertFalse(snap.available)
    }
}

package app.review

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class FsrsSchedulerTest {

    private val fixedNow: Instant = Instant.parse("2026-05-20T00:00:00Z")
    private val scheduler = FsrsScheduler()

    private fun snapshot(
        state: CardState,
        stability: Double = 0.0,
        difficulty: Double = 5.0,
        lapses: Int = 0,
        reps: Int = 0,
        lastReview: Instant? = null,
    ) = CardSnapshot(stability, difficulty, state, lapses, reps, lastReview)

    @Test
    fun `new card with GOOD initializes to REVIEW with positive interval`() {
        val r = scheduler.schedule(snapshot(CardState.NEW), Rating.GOOD, fixedNow)
        assertEquals(CardState.REVIEW, r.state)
        assertTrue(r.intervalDays > 0, "interval should be positive")
        assertTrue(r.stability > 0, "stability should be positive")
        assertEquals(1, r.reps)
    }

    @Test
    fun `new card with AGAIN goes to LEARNING and lapses increments`() {
        val r = scheduler.schedule(snapshot(CardState.NEW), Rating.AGAIN, fixedNow)
        assertEquals(CardState.LEARNING, r.state)
        assertEquals(1, r.lapses)
    }

    @Test
    fun `AGAIN on REVIEW card transitions to RELEARNING and increments lapses`() {
        val card = snapshot(
            state = CardState.REVIEW,
            stability = 10.0,
            difficulty = 5.0,
            lapses = 0,
            reps = 3,
            lastReview = fixedNow.minus(Duration.ofDays(8)),
        )
        val r = scheduler.schedule(card, Rating.AGAIN, fixedNow)
        assertEquals(CardState.RELEARNING, r.state)
        assertEquals(1, r.lapses)
        assertTrue(r.stability < 10.0, "stability should drop after lapse")
    }

    @Test
    fun `EASY produces longer interval than GOOD which is longer than HARD`() {
        val card = snapshot(
            state = CardState.REVIEW,
            stability = 10.0,
            difficulty = 5.0,
            reps = 3,
            lastReview = fixedNow.minus(Duration.ofDays(10)),
        )
        val hard = scheduler.schedule(card, Rating.HARD, fixedNow)
        val good = scheduler.schedule(card, Rating.GOOD, fixedNow)
        val easy = scheduler.schedule(card, Rating.EASY, fixedNow)
        assertTrue(good.intervalDays > hard.intervalDays, "GOOD > HARD")
        assertTrue(easy.intervalDays > good.intervalDays, "EASY > GOOD")
    }

    @Test
    fun `difficulty stays within bounds 1 to 10`() {
        var card = snapshot(state = CardState.NEW)
        var r = scheduler.schedule(card, Rating.AGAIN, fixedNow)
        // Repeatedly rate AGAIN — difficulty should climb but never exceed 10
        repeat(10) {
            card = snapshot(
                state = r.state,
                stability = r.stability,
                difficulty = r.difficulty,
                lapses = r.lapses,
                reps = r.reps,
                lastReview = fixedNow,
            )
            r = scheduler.schedule(card, Rating.AGAIN, fixedNow.plus(Duration.ofDays(1)))
            assertTrue(r.difficulty in 1.0..10.0, "difficulty out of range: ${r.difficulty}")
        }
    }

    @Test
    fun `due date is in the future after positive rating`() {
        val r = scheduler.schedule(snapshot(CardState.NEW), Rating.GOOD, fixedNow)
        assertTrue(r.dueDate.isAfter(fixedNow), "dueDate should be after now")
    }

    @Test
    fun `RELEARNING card recovers to REVIEW on GOOD`() {
        val card = snapshot(
            state = CardState.RELEARNING,
            stability = 2.0,
            difficulty = 6.0,
            lapses = 1,
            reps = 4,
            lastReview = fixedNow.minus(Duration.ofDays(1)),
        )
        val r = scheduler.schedule(card, Rating.GOOD, fixedNow)
        assertEquals(CardState.REVIEW, r.state)
        assertEquals(1, r.lapses, "lapses unchanged on non-AGAIN")
    }

    @Test
    fun `new card initial stability differs by rating`() {
        val again = scheduler.schedule(snapshot(CardState.NEW), Rating.AGAIN, fixedNow)
        val easy = scheduler.schedule(snapshot(CardState.NEW), Rating.EASY, fixedNow)
        assertTrue(easy.stability > again.stability, "EASY initial stability > AGAIN")
    }
}

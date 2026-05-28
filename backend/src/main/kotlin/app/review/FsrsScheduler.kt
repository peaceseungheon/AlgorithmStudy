package app.review

import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import kotlin.math.exp
import kotlin.math.pow

object FsrsParams {
    // FSRS-4 default weights (17개)
    val W = doubleArrayOf(
        0.4072, 1.1829, 3.1262, 15.4722, 7.2102, 0.5316, 1.0651, 0.0234,
        1.616, 0.1544, 1.0824, 1.9813, 0.0953, 0.2975, 2.2042, 0.2407, 2.9466,
    )
    const val REQUEST_RETENTION = 0.9
    const val MAXIMUM_INTERVAL = 36500
    const val DECAY = -0.5
    const val FACTOR = 19.0 / 81.0
}

data class CardSnapshot(
    val stability: Double,
    val difficulty: Double,
    val state: CardState,
    val lapses: Int,
    val reps: Int,
    val lastReview: Instant?,
)

data class ScheduledCard(
    val stability: Double,
    val difficulty: Double,
    val state: CardState,
    val lapses: Int,
    val reps: Int,
    val intervalDays: Double,
    val dueDate: Instant,
)

@Component
class FsrsScheduler {

    // NEW-state placeholder until the first rating. DB CHECK requires
    // difficulty BETWEEN 1.0 AND 10.0 (V1__init.sql), so we seed the FSRS
    // mid-point (5.0). initialSchedule() recomputes difficulty on first rate.
    fun newCard(now: Instant): ScheduledCard = ScheduledCard(
        stability = 0.0,
        difficulty = 5.0,
        state = CardState.NEW,
        lapses = 0,
        reps = 0,
        intervalDays = 0.0,
        dueDate = now,
    )

    fun schedule(card: CardSnapshot, rating: Rating, now: Instant): ScheduledCard =
        if (card.state == CardState.NEW) initialSchedule(rating, now)
        else updateSchedule(card, rating, now)

    private fun initialSchedule(rating: Rating, now: Instant): ScheduledCard {
        val s = initialStability(rating)
        val d = initialDifficulty(rating)
        val nextState = if (rating == Rating.AGAIN) CardState.LEARNING else CardState.REVIEW
        val interval = nextInterval(s).coerceAtLeast(0.0)
        return ScheduledCard(
            stability = s,
            difficulty = d,
            state = nextState,
            lapses = if (rating == Rating.AGAIN) 1 else 0,
            reps = 1,
            intervalDays = interval,
            dueDate = now.plus(Duration.ofSeconds((interval * 86_400).toLong())),
        )
    }

    private fun updateSchedule(card: CardSnapshot, rating: Rating, now: Instant): ScheduledCard {
        val elapsedDays = elapsed(card.lastReview ?: now, now)
        val r = retrievability(elapsedDays, card.stability.coerceAtLeast(0.01))

        val nextS = when (rating) {
            Rating.AGAIN -> stabilityAfterLapse(card.difficulty, card.stability, r)
            else -> stabilityAfterRecall(card.difficulty, card.stability, r, rating)
        }.coerceAtLeast(0.01)

        val nextD = nextDifficulty(card.difficulty, rating)
        val nextLapses = card.lapses + if (rating == Rating.AGAIN) 1 else 0
        val nextState = when {
            rating == Rating.AGAIN -> CardState.RELEARNING
            card.state == CardState.LEARNING || card.state == CardState.RELEARNING -> CardState.REVIEW
            else -> card.state
        }
        val interval = nextInterval(nextS).coerceIn(0.0, FsrsParams.MAXIMUM_INTERVAL.toDouble())
        return ScheduledCard(
            stability = nextS,
            difficulty = nextD,
            state = nextState,
            lapses = nextLapses,
            reps = card.reps + 1,
            intervalDays = interval,
            dueDate = now.plus(Duration.ofSeconds((interval * 86_400).toLong())),
        )
    }

    private fun initialStability(rating: Rating): Double =
        FsrsParams.W[rating.value - 1].coerceAtLeast(0.1)

    private fun initialDifficulty(rating: Rating): Double {
        val d = FsrsParams.W[4] - (rating.value - 3) * FsrsParams.W[5]
        return d.coerceIn(1.0, 10.0)
    }

    private fun retrievability(elapsedDays: Double, stability: Double): Double =
        (1.0 + FsrsParams.FACTOR * elapsedDays / stability).pow(FsrsParams.DECAY)

    private fun stabilityAfterRecall(d: Double, s: Double, r: Double, rating: Rating): Double {
        val hardPenalty = if (rating == Rating.HARD) FsrsParams.W[15] else 1.0
        val easyBonus = if (rating == Rating.EASY) FsrsParams.W[16] else 1.0
        return s * (1 + exp(FsrsParams.W[8]) *
            (11 - d) *
            s.pow(-FsrsParams.W[9]) *
            (exp((1 - r) * FsrsParams.W[10]) - 1) *
            hardPenalty * easyBonus)
    }

    private fun stabilityAfterLapse(d: Double, s: Double, r: Double): Double =
        FsrsParams.W[11] *
            d.pow(-FsrsParams.W[12]) *
            ((s + 1).pow(FsrsParams.W[13]) - 1) *
            exp((1 - r) * FsrsParams.W[14])

    private fun nextDifficulty(d: Double, rating: Rating): Double {
        val delta = -FsrsParams.W[6] * (rating.value - 3)
        val next = d + delta
        val initialD = initialDifficulty(Rating.GOOD)
        return (FsrsParams.W[7] * initialD + (1 - FsrsParams.W[7]) * next).coerceIn(1.0, 10.0)
    }

    private fun nextInterval(stability: Double): Double {
        val r = FsrsParams.REQUEST_RETENTION
        return (stability / FsrsParams.FACTOR) * (r.pow(1.0 / FsrsParams.DECAY) - 1)
    }

    private fun elapsed(last: Instant, now: Instant): Double =
        Duration.between(last, now).toMillis() / 86_400_000.0
}

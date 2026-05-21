---
name: implementing-fsrs-algorithm
description: FSRS(Free Spaced Repetition Scheduler) v4 알고리즘을 Spring Boot 백엔드에 구현한다. ReviewCard의 stability/difficulty/due_date 갱신, Again/Hard/Good/Easy 평가 처리, 신규 카드 초기화, ReviewLog 기록, 회귀 테스트를 다룬다. 간격 반복, FSRS, 복습 알고리즘, ReviewCard 평가 구현 시 반드시 사용한다.
---

# Implementing FSRS Algorithm — FSRS 간격 반복 알고리즘 구현

## 왜 이 스킬이 필요한가

FSRS는 Anki SM-2의 후속으로, 카드의 망각 곡선을 더 정확히 모델링한다. 알고리즘 자체는 공식이 명확하지만, 신규 카드 초기화/평가별 갱신 공식/예외 상태(LEARNING/RELEARNING) 처리에서 흔히 실수가 나온다. 잘못 구현하면 복습 큐가 무의미해지고 사용자는 곧 도구를 떠난다.

## 알고리즘 개요 (FSRS v4 단순화 버전)

**카드 상태 변수:**
- `stability` (S): 카드를 잊지 않을 만한 안정성 (일 단위)
- `difficulty` (D): 카드의 주관적 난이도 (1~10)
- `state`: NEW | LEARNING | REVIEW | RELEARNING
- `lapses`: 누적 실패 횟수
- `due_date`: 다음 복습 예정
- `last_review`: 마지막 평가 시각

**평가 척도:** AGAIN(1), HARD(2), GOOD(3), EASY(4)

**핵심 흐름:**
1. 평가 입력 → 경과 일수(elapsed_days) 계산
2. retrievability(R) 계산 — "지금 시점 망각하지 않을 확률"
3. 다음 stability(S') 계산 (rating, S, D, R 기반)
4. 다음 difficulty(D') 계산 (rating 기반)
5. interval = stability를 일 단위로 변환, due_date = now + interval
6. state 전이 (LEARNING → REVIEW, AGAIN → RELEARNING 등)
7. ReviewLog 기록

## 1. 파라미터 (FSRS-4 권장 기본값)

```kotlin
object FsrsParams {
  // FSRS-4 default weights (17개)
  val W = doubleArrayOf(
    0.4072, 1.1829, 3.1262, 15.4722, 7.2102, 0.5316, 1.0651, 0.0234,
    1.616, 0.1544, 1.0824, 1.9813, 0.0953, 0.2975, 2.2042, 0.2407, 2.9466
  )
  const val REQUEST_RETENTION = 0.9  // 목표 회상률 90%
  const val MAXIMUM_INTERVAL = 36500  // 100년 (사실상 무제한)
  const val DECAY = -0.5
  const val FACTOR = 19.0 / 81.0
}
```

(파라미터 출처: open-spaced-repetition/fsrs4anki. 정확한 값은 매번 알고리즘 업데이트 시 확인.)

## 2. 데이터 클래스

```kotlin
enum class Rating(val value: Int) { AGAIN(1), HARD(2), GOOD(3), EASY(4) }
enum class CardState { NEW, LEARNING, REVIEW, RELEARNING }

data class CardSnapshot(
  val stability: Double,
  val difficulty: Double,
  val state: CardState,
  val lapses: Int,
  val lastReview: Instant?,
)

data class ScheduledCard(
  val stability: Double,
  val difficulty: Double,
  val state: CardState,
  val lapses: Int,
  val intervalDays: Double,
  val dueDate: Instant,
)
```

## 3. 알고리즘 구현 핵심

```kotlin
@Component
class FsrsScheduler(private val clock: Clock) {

  fun newCard(now: Instant): ScheduledCard = ScheduledCard(
    stability = 0.0,           // 첫 평가 시 초기화됨
    difficulty = 0.0,
    state = CardState.NEW,
    lapses = 0,
    intervalDays = 0.0,
    dueDate = now,
  )

  fun schedule(card: CardSnapshot, rating: Rating, now: Instant): ScheduledCard {
    return if (card.state == CardState.NEW) initialSchedule(rating, now)
    else updateSchedule(card, rating, now)
  }

  private fun initialSchedule(rating: Rating, now: Instant): ScheduledCard {
    val s = initialStability(rating)
    val d = initialDifficulty(rating)
    val nextState = when (rating) {
      Rating.AGAIN -> CardState.LEARNING
      else -> CardState.REVIEW
    }
    val interval = nextInterval(s)
    return ScheduledCard(
      stability = s,
      difficulty = d,
      state = nextState,
      lapses = 0,
      intervalDays = interval,
      dueDate = now.plus(Duration.ofSeconds((interval * 86400).toLong())),
    )
  }

  private fun updateSchedule(card: CardSnapshot, rating: Rating, now: Instant): ScheduledCard {
    val elapsedDays = elapsed(card.lastReview!!, now)
    val r = retrievability(elapsedDays, card.stability)

    val nextS = when (rating) {
      Rating.AGAIN -> stabilityAfterLapse(card.difficulty, card.stability, r)
      else -> stabilityAfterRecall(card.difficulty, card.stability, r, rating)
    }
    val nextD = nextDifficulty(card.difficulty, rating)
    val nextLapses = card.lapses + if (rating == Rating.AGAIN) 1 else 0
    val nextState = when {
      rating == Rating.AGAIN -> CardState.RELEARNING
      card.state == CardState.LEARNING || card.state == CardState.RELEARNING -> CardState.REVIEW
      else -> card.state
    }
    val interval = nextInterval(nextS).coerceAtMost(FsrsParams.MAXIMUM_INTERVAL.toDouble())
    return ScheduledCard(
      stability = nextS,
      difficulty = nextD,
      state = nextState,
      lapses = nextLapses,
      intervalDays = interval,
      dueDate = now.plus(Duration.ofSeconds((interval * 86400).toLong())),
    )
  }

  private fun initialStability(rating: Rating): Double =
    FsrsParams.W[rating.value - 1].coerceAtLeast(0.1)

  private fun initialDifficulty(rating: Rating): Double {
    val d = FsrsParams.W[4] - (rating.value - 3) * FsrsParams.W[5]
    return d.coerceIn(1.0, 10.0)
  }

  private fun retrievability(elapsedDays: Double, stability: Double): Double =
    Math.pow(1.0 + FsrsParams.FACTOR * elapsedDays / stability, FsrsParams.DECAY)

  private fun stabilityAfterRecall(d: Double, s: Double, r: Double, rating: Rating): Double {
    val hardPenalty = if (rating == Rating.HARD) FsrsParams.W[15] else 1.0
    val easyBonus = if (rating == Rating.EASY) FsrsParams.W[16] else 1.0
    return s * (1 + Math.exp(FsrsParams.W[8]) *
      (11 - d) *
      Math.pow(s, -FsrsParams.W[9]) *
      (Math.exp((1 - r) * FsrsParams.W[10]) - 1) *
      hardPenalty * easyBonus)
  }

  private fun stabilityAfterLapse(d: Double, s: Double, r: Double): Double {
    return FsrsParams.W[11] *
      Math.pow(d, -FsrsParams.W[12]) *
      (Math.pow(s + 1, FsrsParams.W[13]) - 1) *
      Math.exp((1 - r) * FsrsParams.W[14])
  }

  private fun nextDifficulty(d: Double, rating: Rating): Double {
    val delta = -FsrsParams.W[6] * (rating.value - 3)
    val next = d + delta
    // mean reversion towards initial good difficulty
    val initialD = initialDifficulty(Rating.GOOD)
    return (FsrsParams.W[7] * initialD + (1 - FsrsParams.W[7]) * next).coerceIn(1.0, 10.0)
  }

  private fun nextInterval(stability: Double): Double {
    // I = S / FACTOR * (R^(1/DECAY) - 1) 형태, 단순화 가능
    val r = FsrsParams.REQUEST_RETENTION
    return (stability / FsrsParams.FACTOR) * (Math.pow(r, 1.0 / FsrsParams.DECAY) - 1)
  }

  private fun elapsed(last: Instant, now: Instant): Double =
    Duration.between(last, now).toMillis() / 86_400_000.0
}
```

> **주의:** 위 공식은 FSRS-4 명세 기반이지만, 정확한 값을 검증하려면 [open-spaced-repetition/fsrs.js](https://github.com/open-spaced-repetition/fsrs.js) 또는 동일 저자의 다른 언어 구현체와 케이스별로 대조하여 회귀 테스트로 잠가둔다.

## 4. Spring 통합

```kotlin
@Service
class ReviewSchedulingService(
  private val cardRepo: ReviewCardRepository,
  private val logRepo: ReviewLogRepository,
  private val scheduler: FsrsScheduler,
  private val clock: Clock,
) {

  @Transactional
  fun rateCard(userId: UUID, cardId: UUID, rating: Rating): ScheduledCard {
    val card = cardRepo.findByIdAndUserId(cardId, userId)
      ?: throw ReviewCardNotFoundException(cardId)

    val now = Instant.now(clock)
    val snapshot = card.toSnapshot()
    val scheduled = scheduler.schedule(snapshot, rating, now)

    card.apply {
      stability = scheduled.stability
      difficulty = scheduled.difficulty
      state = scheduled.state
      lapses = scheduled.lapses
      dueDate = scheduled.dueDate
      lastReview = now
    }
    cardRepo.save(card)

    logRepo.save(ReviewLog(
      reviewCardId = card.id,
      rating = rating,
      reviewedAt = now,
      elapsedDays = snapshot.lastReview?.let { Duration.between(it, now).toMillis() / 86_400_000.0 } ?: 0.0,
      scheduledDays = scheduled.intervalDays,
      prevStability = snapshot.stability,
      prevDifficulty = snapshot.difficulty,
    ))

    return scheduled
  }

  @Transactional
  fun createCardOnFirstAccept(userId: UUID, problemId: UUID) {
    if (cardRepo.existsByUserIdAndProblemId(userId, problemId)) return
    val now = Instant.now(clock)
    val initial = scheduler.newCard(now)
    cardRepo.save(ReviewCard(
      userId = userId,
      problemId = problemId,
      stability = initial.stability,
      difficulty = initial.difficulty,
      state = initial.state,
      lapses = 0,
      dueDate = initial.dueDate,
      lastReview = null,
    ))
  }

  fun dueQueue(userId: UUID, limit: Int): List<ReviewCard> {
    return cardRepo.findByUserIdAndDueDateBeforeOrderByDueDate(userId, Instant.now(clock), Pageable.ofSize(limit))
  }
}
```

## 5. 카드 생성 트리거

`AttemptService`에서 첫 ACCEPTED 시:

```kotlin
@Transactional
fun applyJudgeResult(attemptId: UUID, result: JudgeResult) {
  val attempt = attemptRepo.findById(attemptId).orElseThrow()
  attempt.judgeResult = result
  attempt.status = result.status
  attemptRepo.save(attempt)

  if (result.status == AttemptStatus.ACCEPTED) {
    reviewSchedulingService.createCardOnFirstAccept(attempt.userId, attempt.problemId)
  }
}
```

## 6. 테스트 (회귀 잠금이 핵심)

```kotlin
class FsrsSchedulerTest {
  private val fixedNow = Instant.parse("2026-05-20T00:00:00Z")
  private val clock = Clock.fixed(fixedNow, ZoneOffset.UTC)
  private val scheduler = FsrsScheduler(clock)

  @Test fun `new card with GOOD initializes to REVIEW with positive interval`() {
    val result = scheduler.schedule(snapshot(state = NEW), Rating.GOOD, fixedNow)
    assertEquals(CardState.REVIEW, result.state)
    assertTrue(result.intervalDays > 0)
    assertTrue(result.stability > 0)
  }

  @Test fun `AGAIN on REVIEW card transitions to RELEARNING and increments lapses`() {
    val card = snapshot(state = REVIEW, stability = 10.0, difficulty = 5.0, lapses = 0,
                        lastReview = fixedNow.minus(Duration.ofDays(8)))
    val result = scheduler.schedule(card, Rating.AGAIN, fixedNow)
    assertEquals(CardState.RELEARNING, result.state)
    assertEquals(1, result.lapses)
    assertTrue(result.stability < 10.0)
  }

  @Test fun `EASY produces longer interval than GOOD`() {
    val card = snapshot(state = REVIEW, stability = 10.0, difficulty = 5.0,
                        lastReview = fixedNow.minus(Duration.ofDays(10)))
    val good = scheduler.schedule(card, Rating.GOOD, fixedNow)
    val easy = scheduler.schedule(card, Rating.EASY, fixedNow)
    assertTrue(easy.intervalDays > good.intervalDays)
  }

  // 골든 케이스: 알려진 입력 → 알려진 출력으로 잠금
  @Test fun `known case A produces stability 1234`() {
    // 다른 구현체(fsrs.js 등)로 미리 계산한 값을 기대값으로
    val result = scheduler.schedule(/* specific snapshot */, Rating.GOOD, fixedNow)
    assertEquals(/* expected stability */, result.stability, 0.01)
    assertEquals(/* expected interval */, result.intervalDays, 0.01)
  }
}
```

**골든 케이스 5개 이상 작성.** 파라미터 변경 시 의도된 회귀인지 즉시 검출.

## 작성 시 함정

| 함정 | 회피 |
|------|------|
| 신규 카드 평가를 update 경로로 처리 | initialSchedule로 분기, AGAIN/HARD/GOOD/EASY별 초기값 다름 |
| RELEARNING 상태 누락 | AGAIN 평가 시 REVIEW → RELEARNING 전이, 회복 후 REVIEW |
| difficulty 범위 [1, 10] 클램프 누락 | mean reversion 적용 후 즉시 coerceIn(1.0, 10.0) |
| elapsedDays를 정수로 | 부동소수점 사용 — 시간 단위 정밀도 |
| due_date를 LocalDate로 | Instant 사용. 시간대 문제 회피 |
| 첫 평가 ACCEPTED 시 카드 중복 생성 | UNIQUE(user_id, problem_id) + existsBy 체크 |
| ReviewLog 생략 | 사후 분석/파라미터 튜닝/회귀 검증에 필수 |
| 파라미터를 코드에 hardcoded | object Params로 분리하여 환경변수 override 가능하게 |

## 검증 체크리스트

- [ ] NEW → 첫 평가 후 적절한 state로 전이 (AGAIN→LEARNING, others→REVIEW)
- [ ] AGAIN 평가가 RELEARNING + lapses 증가 트리거
- [ ] EASY 인터벌 > GOOD 인터벌 > HARD 인터벌
- [ ] stability/difficulty가 valid 범위 내
- [ ] due_date가 미래 시각
- [ ] ReviewLog가 모든 평가에 기록됨
- [ ] 첫 ACCEPTED 시 카드 생성, 두 번째 ACCEPTED 시 중복 생성 X
- [ ] 골든 케이스 5개 이상 통과 (다른 FSRS 구현체와 일치)

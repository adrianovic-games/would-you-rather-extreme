package com.wouldyouratherextreme.game.domain

import kotlin.random.Random

/**
 * The state of one round on the shared phone: the list of questions,
 * which one is showing, which answer the group has picked, and whether the round is over.
 * The first [fixedCount] questions (the free openers) always stay in the same order at the start;
 * only the questions after them are shuffled.
 * It is a plain Kotlin class with no Android code, so it is easy to test.
 */
data class GameSession(
    val questions: List<Question>,
    val index: Int = 0,
    val choice: Choice? = null,
    /** True once the group has gone through the last question. */
    val finished: Boolean = false,
    /** How many questions at the start keep a fixed order (the free openers). */
    val fixedCount: Int = 0,
) {
    init {
        require(questions.isNotEmpty()) { "A game needs at least one question." }
        require(index in questions.indices) { "Question index $index is out of range." }
        require(fixedCount in 0..questions.size) { "fixedCount $fixedCount is out of range." }
    }

    val current: Question get() = questions[index]

    /** Human-friendly position, starting at 1. */
    val number: Int get() = index + 1

    val total: Int get() = questions.size

    val isLast: Boolean get() = index == questions.lastIndex

    val isFirst: Boolean get() = index == 0

    /** True when the group is somewhere in the middle of a round, so "Continue" makes sense. */
    val hasProgress: Boolean get() = !finished && index > 0

    /** Records the group's pick. Picking again simply replaces the earlier pick. */
    fun choose(choice: Choice): GameSession = copy(choice = choice)

    /** Moves to the next question and clears the pick. After the last question the round is finished. */
    fun next(): GameSession =
        if (isLast) copy(choice = null, finished = true)
        else copy(index = index + 1, choice = null)

    /** Goes back to the previous question (with no pick shown). On the first question nothing changes. */
    fun previous(): GameSession =
        if (isFirst) this else copy(index = index - 1, choice = null, finished = false)

    /**
     * Updates the round to a new set of playable questions, for example after Premium is unlocked.
     * The questions already in the round keep their order and the group stays where it is;
     * new questions are shuffled and added at the end. If the round was already over and new
     * questions were added, the round continues straight with the first new question.
     */
    fun withPool(pool: List<Question>, random: Random = Random.Default): GameSession =
        resume(questions.map { it.id }, index, finished, pool, random, fixedCount)

    /**
     * Starts a new round with the same questions: the fixed openers first, again in their order,
     * then all other questions in a new random order.
     */
    fun reshuffled(random: Random = Random.Default): GameSession {
        if (fixedCount > 0) return shuffled(questions, random, fixedCount)
        val fresh = shuffleAvoidingStart(questions, avoidFirst = questions.last(), random = random)
        return GameSession(fresh)
    }

    companion object {
        /**
         * A brand-new round: the first [fixedCount] questions of [pool] stay at the start in their order,
         * all others follow in a random order.
         */
        fun shuffled(pool: List<Question>, random: Random = Random.Default, fixedCount: Int = 0): GameSession {
            val fixed = fixedCount.coerceIn(0, pool.size)
            return GameSession(pool.take(fixed) + pool.drop(fixed).shuffled(random), fixedCount = fixed)
        }

        /**
         * Rebuilds a saved round (from the phone's storage) using the questions in [pool].
         * Saved questions that no longer exist are skipped; questions that are new since the save
         * (for example a newly bought pack) are shuffled and added at the end.
         * If nothing usable was saved, a brand-new shuffled round starts.
         */
        fun resume(
            savedIds: List<String>,
            savedIndex: Int,
            savedFinished: Boolean,
            pool: List<Question>,
            random: Random = Random.Default,
            fixedCount: Int = 0,
        ): GameSession {
            val byId = pool.associateBy { it.id }
            val kept = savedIds.distinct().mapNotNull { byId[it] }
            if (kept.isEmpty()) return shuffled(pool, random, fixedCount)
            val keptIds = kept.map { it.id }.toSet()
            val added = pool.filter { it.id !in keptIds }.shuffled(random)
            val all = kept + added
            return when {
                savedFinished && added.isNotEmpty() -> GameSession(all, index = kept.size, fixedCount = fixedCount)
                savedFinished -> GameSession(all, index = all.lastIndex, finished = true, fixedCount = fixedCount)
                else -> GameSession(all, index = savedIndex.coerceIn(kept.indices), fixedCount = fixedCount)
            }
        }

        /**
         * Shuffles [pool], but makes sure the round does not start with [avoidFirst]
         * (the question the group just finished on), so the same question never shows twice in a row.
         */
        private fun shuffleAvoidingStart(
            pool: List<Question>,
            avoidFirst: Question,
            random: Random,
        ): List<Question> {
            val shuffled = pool.shuffled(random)
            return if (shuffled.size > 1 && shuffled.first() == avoidFirst) {
                shuffled.drop(1) + shuffled.first()
            } else {
                shuffled
            }
        }
    }
}

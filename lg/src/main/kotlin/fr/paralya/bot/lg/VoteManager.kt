package fr.paralya.bot.lg

import dev.kord.cache.api.put
import dev.kord.cache.api.query
import dev.kord.core.Kord
import dev.kord.core.cache.idEq
import dev.kord.core.entity.User
import dev.kordex.core.koin.KordExKoinComponent
import fr.paralya.bot.common.cache.atomic
import fr.paralya.bot.common.cache.idEq
import fr.paralya.bot.common.cache.update
import fr.paralya.bot.common.snowflake
import fr.paralya.bot.lg.data.GamePhase.PhaseType
import fr.paralya.bot.lg.data.Target
import fr.paralya.bot.lg.data.VoteData
import fr.paralya.bot.lg.data.VoteResult
import fr.paralya.bot.lg.data.Voter
import fr.paralya.bot.lg.data.getGameData
import fr.paralya.bot.lg.data.setChoices
import fr.paralya.bot.lg.data.setCurrent
import fr.paralya.bot.lg.data.unvote
import fr.paralya.bot.lg.data.unvoteCorbeau
import fr.paralya.bot.lg.data.vote
import fr.paralya.bot.lg.data.voteCorbeau
import kotlinx.coroutines.sync.Mutex
import org.koin.core.component.inject
import kotlin.collections.orEmpty

/**
 * Manager class responsible for handling voting operations in the Werewolf game.
 * This provides a centralized way to manage votes for both day and night phases.
 */
@Suppress("TooManyFunctions")
class VoteManager : KordExKoinComponent {
	private val kord by inject<Kord>()
	private val botCache by lazy { kord.cache }
	private val voteMutex = Mutex()


	/**
	 * Gets the current vote for the specified game phase
	 * @param phase The game phase (DAY or NIGHT)
	 * @return The current VoteData for the specified phase, or null if none exists
	 */
	suspend fun getCurrentVote(phase: PhaseType?): VoteData? {
		val type = phase ?: botCache.getGameData().phase.type
		return botCache.query<VoteData> {
			idEq(VoteData::id, VoteData.currentIdFor(type))
		}.singleOrNull()
	}

	suspend fun rotate(phase: PhaseType, choices: List<Target>? = null): Pair<VoteData?, VoteData> =
		botCache.atomic(voteMutex) {
			val old = getCurrentVote(phase)
			old?.let { putVote(it.setCurrent(false).copy(id = System.currentTimeMillis().snowflake)) }
			val fresh = VoteData.createVote(phase, choices = choices.orEmpty())
				.let { if (choices != null) it.copy(corbeau = old?.corbeau) else it }
			putVote(fresh)
			old to fresh
		}

	private suspend fun updateCurrentVote(
		type: PhaseType? = null,
		transform: (VoteData) -> VoteData
	) = botCache.atomic(voteMutex) {
		val queryType = type ?: getGameData().phase.type
		update(block = {
			idEq(VoteData::type, queryType)
			idEq(VoteData::isCurrent, true)
		}, transform = transform)
	}

	suspend fun putVote(voteData: VoteData) =
		botCache.put(voteData)

	/**
	 * Registers a vote from a user for a target
	 * @param voterId The ID of the voter
	 * @param target The user being voted for
	 */
	suspend fun vote(voterId: Voter, target: User)  = updateCurrentVote { it.vote(voterId, target.id) }

    suspend fun unvote(voterId: Voter) = updateCurrentVote { it.unvote(voterId) }

	suspend fun setVoteChoices(choices: List<Target>) = updateCurrentVote { it.setChoices(choices) }

	/**
	 * Registers a vote from the Corbeau role
	 * @param targetId The ID of the player being marked by the Corbeau
	 */
	suspend fun voteCorbeau(targetId: Target) = updateCurrentVote(PhaseType.DAY) { it.voteCorbeau(targetId) }

    /**
     * Removes the Corbeau's vote
     */
	suspend fun unvoteCorbeau() = updateCurrentVote(PhaseType.DAY) { it.unvoteCorbeau() }


	/**
	 * Creates a new vote for the village (day phase)
	 * @return The newly created vote data
	 */
	suspend fun createVillageVote() = getOrCreateVote(PhaseType.DAY)

	/**
	 * Creates a new vote for the werewolves (night phase)
	 * @return The newly created vote data
	 */
	suspend fun createWerewolfVote() = getOrCreateVote(PhaseType.NIGHT)

	private suspend fun getOrCreateVote(phase: PhaseType): VoteData = botCache.atomic(voteMutex) {
		getCurrentVote(phase) ?: VoteData.createVote(phase).also { putVote(it) }
	}

	suspend fun resetVotes(phase: PhaseType) = botCache.atomic(voteMutex) {
        putVote(
            getCurrentVote(phase)?.copy(
                votes = emptyMap(),
                corbeau = null
            ) ?: return@atomic
        )
    }

	/**
	 * Finishes the current vote for a specific game phase
	 * @param phase The game phase (DAY or NIGHT)
	 * @return The finished vote data with current=false
	 */
	suspend fun finishCurrentVote(phase: PhaseType): VoteData? = rotate(phase).first

	/**
	 * Counts votes for a given vote, including corbeau bonus for day votes
	 * @param vote The vote data to count
	 * @return Map of target IDs to their vote counts
	 */
	fun getVoteCount(vote: VoteData): Map<Target, Int> {
		val voteCount = vote.votes.values.groupingBy { it }.eachCount().toMutableMap()

		// Add corbeau vote if present (only for day votes)
		if (vote.type == PhaseType.DAY && vote.corbeau != null) voteCount[vote.corbeau] = (voteCount[vote.corbeau] ?: 0) + 2

		return voteCount
	}

	/**
	 * Calculates the result of a vote
	 * @param vote The vote data to calculate results for
	 * @param isKillEnabled Whether to kill the voted player
	 * @param isForcedResult Whether to force the vote result
	 * @return The result of the vote as a VoteResult object
	 */
	fun calculateVoteResult(
		vote: VoteData,
		isKillEnabled: Boolean,
		isForcedResult: Boolean
	): VoteResult {
		val voteCount = getVoteCount(vote)
		if (voteCount.isEmpty()) return VoteResult.NoVotes
		val maxVote = voteCount.maxOfOrNull { it.value } ?: 0
		if (maxVote == 0) return VoteResult.NoVotes
		val maxVotedPlayers = voteCount.filter { it.value == maxVote }.keys

		return when {
			maxVotedPlayers.size > 1 && !isForcedResult -> VoteResult.Tie(maxVotedPlayers.toList())
			maxVotedPlayers.size == 1 && isKillEnabled -> VoteResult.Killed(maxVotedPlayers.first())
			else -> VoteResult.NoVotes
		}
	}
}

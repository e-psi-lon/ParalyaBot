package fr.paralya.bot.lg

import dev.kord.common.entity.Snowflake
import dev.kord.core.entity.Member
import dev.kord.core.entity.User
import dev.kord.rest.builder.message.embed
import dev.kord.rest.request.RestRequestException
import dev.kordex.core.checks.hasRole
import dev.kordex.core.checks.isNotBot
import dev.kordex.core.checks.notHasRole
import dev.kordex.core.commands.Arguments
import dev.kordex.core.commands.application.slash.EphemeralSlashCommandContext
import dev.kordex.core.commands.application.slash.PublicSlashCommand
import dev.kordex.core.commands.application.slash.ephemeralSubCommand
import dev.kordex.core.commands.application.slash.group
import dev.kordex.core.commands.converters.impl.member
import dev.kordex.core.commands.converters.impl.optionalSnowflake
import dev.kordex.core.commands.converters.impl.optionalString
import dev.kordex.core.components.forms.ModalForm
import dev.kordex.core.types.TranslatableContext
import dev.kordex.core.utils.dm
import dev.kordex.i18n.Key
import fr.paralya.bot.common.adminOnly
import fr.paralya.bot.common.contextTranslate
import fr.paralya.bot.common.runCatchingTypedException
import fr.paralya.bot.common.sendAsWebhook
import fr.paralya.bot.common.sendTemporaryMessage
import fr.paralya.bot.common.snowflake
import fr.paralya.bot.lg.data.GamePhase.PhaseType
import fr.paralya.bot.lg.data.LgChannelType
import fr.paralya.bot.lg.data.LgConfig
import fr.paralya.bot.lg.I18n as Lg
import fr.paralya.bot.lg.data.getGameData
import org.koin.core.component.inject
import kotlin.collections.joinToString
import kotlin.time.Duration.Companion.seconds

/**
 * Registers the commands related to the voting mechanism in the game
 * This includes commands for voting during the day and night phases.
 * But also the command to retract a vote, shows the vote list and some admin commands.
 *
 * @receiver The instance of the [LG] extension that will handle the commands.
 */
context(lg: LG)
suspend fun <A : Arguments, M : ModalForm> PublicSlashCommand<A, M>.registerVotingCommands() {
	val voteManagerLazy = this.inject<VoteManager>()
	registerVotingGroup(voteManagerLazy)
	unvoteCommand(voteManagerLazy)
	mostVotedCommand(voteManagerLazy)
}


context(lg: LG)
private suspend fun <A : Arguments, M : ModalForm> PublicSlashCommand<A, M>.registerVotingGroup(voteManagerLazy: Lazy<VoteManager>) = group(Lg.Vote.Command.name) {
	val voteManager by voteManagerLazy
	description = Lg.Vote.Command.description
	ephemeralSubCommand(::VoteArguments) {
		name = Lg.Vote.Village.Command.name
		description = Lg.Vote.Village.Command.description
		action {
			handleVote(
				PhaseType.DAY,
				LgChannelType.VOTES,
				arguments.target,
				arguments.reason,
				voteManager,
				true
			)
		}
	}
	ephemeralSubCommand(::VoteArguments) {
		name = Lg.Vote.Werewolf.Command.name
		description = Lg.Vote.Werewolf.Command.description
		action {
			handleVote(
				PhaseType.NIGHT,
				LgChannelType.LOUPS_VOTE,
				arguments.target,
				arguments.reason,
				voteManager
			)
		}
	}
	ephemeralSubCommand {
		name = Lg.Vote.List.Command.name
		description = Lg.Vote.List.Command.description

		action {
			val guild = guild ?: return@action
			val phase = validateVoteChannel(Lg.Vote.Response.Error.cantVoteHere) ?: return@action
			val vote = voteManager.getCurrentVote(phase)
			val isCorrectPhase = lg.botCache.getGameData().phase.type == phase
			if (vote?.votes.isNullOrEmpty() || !isCorrectPhase) {
				respond { content = Lg.Vote.List.Response.Error.noVotes.contextTranslate() }
				return@action
			}
			val voteCount = voteManager.getVoteCount(vote)
			val votersByTarget = vote.votes.entries.groupBy(
				keySelector = { entry -> entry.value },
				valueTransform = { entry -> entry.key }
			)
			val members = (vote.votes.keys + voteCount.keys).associateWith { guild.getMember(it) }
			respond {
				embed {
					title = Lg.Vote.List.Response.Success.Embed.title.contextTranslate()
					description = if (phase == PhaseType.DAY)
						Lg.Vote.List.Response.Success.Embed.Description.day.contextTranslate()
					else Lg.Vote.List.Response.Success.Embed.Description.night.contextTranslate()
					voteCount.entries.sortedByDescending { it.value }.forEach { (target, count) ->
						field(guild.getMember(target).mention, inline = false) {
							val voters = votersByTarget[target].orEmpty()
								.map { members.getValue(it) }
								.sortedBy { it.effectiveName.lowercase() }
								.joinToString(", ", prefix = "(", postfix = ")") { it.mention }
							if (target == vote.corbeau) {
								Lg.Vote.List.Response.Success.Embed.Field.WithCorbeau.description
									.contextTranslate(count, voters)
							} else Lg.Vote.List.Response.Success.Embed.Field.description
								.contextTranslate(count, voters)
						}
					}
				}
			}
		}
	}
	ephemeralSubCommand {
		name = Lg.Vote.Reset.Command.name
		description = Lg.Vote.Reset.Command.description
		adminOnly {
			val phase = validateVoteChannel(Lg.Vote.Response.Error.cantVoteHere) ?: return@adminOnly
			val vote = voteManager.getCurrentVote(phase)
			val votes = vote?.votes
			val isCorrectPhase = lg.botCache.getGameData().phase.type == phase
			if (votes.isNullOrEmpty() || !isCorrectPhase) {
				respond { content = Lg.Vote.Reset.Response.Error.noVotes.contextTranslate() }
				return@adminOnly
			}
			voteManager.resetVotes(phase)
			respond { content = Lg.Vote.Reset.Response.success.contextTranslate() }
		}
	}
}

context(lg: LG)
private suspend fun <A : Arguments, M : ModalForm> PublicSlashCommand<A, M>.unvoteCommand(voteManagerLazy: Lazy<VoteManager>) =
	ephemeralSubCommand(::UnvoteArguments) {
		val voteManager by voteManagerLazy
		name = Lg.Unvote.Command.name
		description = Lg.Unvote.Command.description

		action {
			val previousId = arguments.previousId
			val channelId = channel.id
			val votes = LgChannelType.VOTES.toId()
			val voteLoups = LgChannelType.LOUPS_VOTE.toId()
			val voteCorbeau = LgChannelType.CORBEAU.toId()
			val voteChannels: Set<Snowflake> = [votes, voteLoups, voteCorbeau]

			if (channelId !in voteChannels) {
				respond { content = Lg.Vote.Response.Error.cantVoteHere.contextTranslate() }
				return@action
			} else {
				when (channelId) {
					votes, voteLoups -> {
						val phase = if (channelId == votes) PhaseType.DAY else PhaseType.NIGHT
						val currentVote = voteManager.getCurrentVote(phase)
						val isCorrectPhase = lg.botCache.getGameData().phase.type == phase
						if (currentVote == null || !currentVote.votes.containsKey(user.id) || !isCorrectPhase) {
							respond { content = Lg.Unvote.Response.Error.noVote.contextTranslate() }
							return@action
						}
						voteManager.unvote(user.id)
						respond { content = Lg.Unvote.Response.success.contextTranslate() }
					}
					voteCorbeau -> {
						val currentVote = voteManager.getCurrentVote(PhaseType.DAY)
						val isCorrectPhase = lg.botCache.getGameData().phase.type == PhaseType.NIGHT
						if (currentVote?.corbeau == null || !isCorrectPhase) {
							respond { content = Lg.Unvote.Response.Error.noVote.contextTranslate() }
							return@action
						}
						voteManager.unvoteCorbeau()
						respond { content = Lg.Unvote.Response.success.contextTranslate() }
					}
				}
			}
			if (previousId != null) {
				val message = channel.getMessage(previousId)
				val result = runCatchingTypedException<RestRequestException, _> {
					message.delete(Lg.System.MessageDelete.VoteMessage.reason.contextTranslate())
				}
				if (result.isFailure) {
					val text= Lg.Unvote.Response.Error.failedToDelete.contextTranslate(this@action.user.mention)
					channel.sendTemporaryMessage(5.seconds) {
						content = text
					}
				}
			}
		}
	}

private fun List<Member>.mentions() = joinToString(", ") { it.mention }
context(lg: LG)
private suspend fun <A : Arguments, M : ModalForm> PublicSlashCommand<A, M>.mostVotedCommand(voteManagerLazy: Lazy<VoteManager>) =
	ephemeralSubCommand {
		val voteManager by voteManagerLazy
		name = Lg.MostVoted.Command.name
		description = Lg.MostVoted.Command.description

		adminOnly {
			val guild = guild ?: return@adminOnly
			val phase = validateVoteChannel(Lg.MostVoted.Response.Error.cantUseHere)
				?: return@adminOnly
			if (phase != PhaseType.DAY) {
				respond { content = Lg.MostVoted.Response.Error.onlyVillageVotes.contextTranslate() }
				return@adminOnly
			}
			val currentVote = voteManager.getCurrentVote(phase)
			if (currentVote?.votes.isNullOrEmpty()) {
				respond { content = Lg.MostVoted.Response.Error.noVotes.contextTranslate() }
				return@adminOnly
			}
			val voteCount = voteManager.getVoteCount(currentVote)
			val maxVotes = voteCount.values.maxOrNull() ?: 0
			val mostVotedPlayers = voteCount.filter { voteEntry -> voteEntry.value == maxVotes }.keys
			val winners = mostVotedPlayers.map { guild.getMember(it) }
			val isTie = winners.size > 1
			val text = (if (isTie) Lg.MostVoted.Response.Success.tie else Lg.MostVoted.Response.Success.single)
				.contextTranslate(maxVotes)
			val (reached, unreachable) = winners.partition { it.dm { content = text } != null }
			respond {
				content = when {
					isTie && unreachable.isEmpty() -> Lg.MostVoted.Response.Success.sentTie
						.contextTranslate(winners.mentions(), maxVotes)
					isTie && reached.isEmpty() -> Lg.MostVoted.Response.Error.failedToSendTieEveryoneFailed
						.contextTranslate(winners.mentions(), maxVotes)
					isTie -> Lg.MostVoted.Response.Error.failedToSendTie
						.contextTranslate(reached.mentions(), maxVotes, unreachable.mentions())
					unreachable.isEmpty() -> Lg.MostVoted.Response.Success.sentSingle
						.contextTranslate(winners.first().mention, maxVotes)
					else -> Lg.MostVoted.Response.Error.failedToSendSingle
						.contextTranslate(winners.first().mention, maxVotes)
				}
			}
		}
	}

context(_: LG)
suspend fun <C : EphemeralSlashCommandContext<*, *>> C.validateVoteChannel(errorMessage: Key): PhaseType? {
	val village = LgChannelType.VILLAGE.toId()
	val votes = LgChannelType.VOTES.toId()
	val loups = LgChannelType.LOUPS_CHAT.toId()
	val loupsVotes = LgChannelType.LOUPS_VOTE.toId()
	val dayChannels: Set<Snowflake> = [village, votes]
	val nightChannels: Set<Snowflake> = [loups, loupsVotes]

	return when (channel.id) {
		in dayChannels -> PhaseType.DAY
		in nightChannels -> PhaseType.NIGHT
		else -> {
			respond { content = errorMessage.contextTranslate() }
			null
		}
	}
}

context(lg: LG)
private suspend fun <A : Arguments, M : ModalForm> EphemeralSlashCommandContext<A, M>.handleVote(
	phase: PhaseType,
	voteChannelType: LgChannelType,
	target: User,
	reason: String?,
	voteManager: VoteManager,
	handleCorbeau: Boolean = false
) {
	val currentVote = voteManager.getCurrentVote(phase)
	if (handleCorbeau && channel.id == LgChannelType.CORBEAU.toId()) {
		if (phase != PhaseType.NIGHT) {
			respond { content = Lg.Vote.Response.Error.Corbeau.voteOnlyAtNight.contextTranslate() }
		}
		if (currentVote?.corbeau != null) {
			respond { content = Lg.Vote.Response.Error.Corbeau.alreadyVoted.contextTranslate() }
			return
		}
		voteManager.voteCorbeau(target.id)
		respond { content = Lg.Vote.Response.Success.Corbeau.vote.contextTranslate(target.mention) }
		return
	}
	val voteChannelId = voteChannelType.toId()
	if (channel.id != voteChannelId) {
		respond { content = Lg.Vote.Response.Error.cantVoteHere.contextTranslate() }
		return
	}
	if (currentVote == null) {
		respond { content = Lg.Vote.Response.Error.noCurrentVote.contextTranslate() }
		return
	}
	if (currentVote.choices.isNotEmpty() && target.id !in currentVote.choices) {
		respond { content = Lg.Vote.Response.Error.notInChoices.contextTranslate() }
		return
	}
	val hasAlreadyVoted = user.id in currentVote.votes
	voteManager.vote(user.id, target)
	respond { content = Lg.Vote.Response.Success.vote.contextTranslate(target.mention) }
	val effectiveMember = member?.asMember()
	voteChannelId.sendAsWebhook(
		lg.bot,
		effectiveMember?.effectiveName ?: Lg.Vote.Response.Success.Public.unknownEffectiveName.contextTranslate(),
		effectiveMember?.avatar?.cdnUrl?.toUrl(),
		"votes"
	) {
		content = getVotePublicResponse(target, reason, hasAlreadyVoted)
	}
}


/**
 * Gets the public response message for a vote.
 *
 * @param target The user being voted for.
 * @param reason An optional reason for the vote.
 * @param hasAlreadyVoted Indicates if the user has already voted.
 * @return The translated message for the vote response.
 */
suspend fun TranslatableContext.getVotePublicResponse(
	target: User,
	reason: String? = null,
	hasAlreadyVoted: Boolean = false,
) = when {
	hasAlreadyVoted && reason != null ->
		Lg.Vote.Response.Success.Public.changeReason.contextTranslate(target.mention, reason)
	hasAlreadyVoted -> Lg.Vote.Response.Success.Public.change.contextTranslate(target.mention)
	reason != null -> Lg.Vote.Response.Success.Public.voteReason.contextTranslate(target.mention, reason)
	else -> Lg.Vote.Response.Success.Public.vote.contextTranslate(target.mention)
}

/**
 * Arguments for the vote command.
 * This class defines the arguments that can be passed to the vote command.
 *
 * @property target The user to vote for.
 * @property reason An optional reason for the vote.
 */
private class VoteArguments : Arguments() {
	val target by member {
		name = Lg.Vote.Argument.Target.name
		description = Lg.Vote.Argument.Target.description
		validate {
			isNotBot()
			if (passed) {
				val config = getKoin().get<LgConfig>()
				hasRole(config.aliveRole.snowflake)
				notHasRole(config.deadRole.snowflake)
			}
		}
	}
	val reason by optionalString {
		name = Lg.Vote.Argument.Reason.name
		description = Lg.Vote.Argument.Reason.description
	}
}

private class UnvoteArguments : Arguments() {
	val previousId by optionalSnowflake {
		name = Lg.Unvote.Argument.PreviousId.name
		description = Lg.Unvote.Argument.PreviousId.description
	}
}

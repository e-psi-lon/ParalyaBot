package fr.paralya.bot.lg

import dev.kord.common.entity.Permission
import dev.kord.common.entity.Snowflake
import dev.kord.core.behavior.channel.editMemberPermission
import dev.kordex.core.commands.Arguments
import dev.kordex.core.commands.application.ApplicationCommandContext
import dev.kordex.core.commands.application.slash.EphemeralSlashCommandContext
import dev.kordex.core.commands.application.slash.PublicSlashCommand
import dev.kordex.core.commands.application.slash.ephemeralSubCommand
import dev.kordex.core.commands.converters.impl.defaultingBoolean
import dev.kordex.core.components.forms.ModalForm
import dev.kordex.i18n.Key
import fr.paralya.bot.common.addRolePermissions
import fr.paralya.bot.common.adminOnly
import fr.paralya.bot.common.contextTranslate
import fr.paralya.bot.common.getAsset
import fr.paralya.bot.common.getMembersWithAccess
import fr.paralya.bot.common.removeRolePermissions
import fr.paralya.bot.common.sendAsWebhook
import fr.paralya.bot.common.snowflake
import fr.paralya.bot.common.filterByRole
import fr.paralya.bot.lg.data.getGameData
import fr.paralya.bot.lg.data.GamePhase.PhaseType
import fr.paralya.bot.lg.data.LgChannelType
import fr.paralya.bot.lg.data.LgConfig
import fr.paralya.bot.lg.data.VoteData
import fr.paralya.bot.lg.data.VoteResult
import fr.paralya.bot.lg.data.getChannel
import fr.paralya.bot.lg.data.nextPhase
import fr.paralya.bot.lg.I18n as Lg
import org.koin.core.component.get

private val DAY_CHANNELS: Set<LgChannelType> = [
	LgChannelType.VILLAGE,
	LgChannelType.VOTES,
	LgChannelType.SUJETS
]

private sealed class PhaseTransition(
	val from: PhaseType,
	val to: PhaseType,
	val voteChannel: LgChannelType,   // channel of the vote being closed
	val alreadyThere: Key,
	val forcedSwitch: Key,
	val skippedKill: Key,
	val success: Key,
) {
	context(lg: LG, _: ApplicationCommandContext)
	open suspend fun onPhaseFinished(old: VoteData?) {}

	object Day : PhaseTransition(
		from = PhaseType.NIGHT, to = PhaseType.DAY, voteChannel = LgChannelType.LOUPS_VOTE,
		alreadyThere = Lg.Day.Response.Error.alreadyDay,
		forcedSwitch = Lg.Day.Response.Other.forcedSwitch,
		skippedKill = Lg.Day.Response.Other.skippedKill,
		success = Lg.Day.Response.success,
	)

	object Night : PhaseTransition(
		from = PhaseType.DAY, to = PhaseType.NIGHT, voteChannel = LgChannelType.VOTES,
		alreadyThere = Lg.Night.Response.Error.alreadyNight,
		forcedSwitch = Lg.Night.Response.Other.forcedSwitch,
		skippedKill = Lg.Night.Response.Other.skippedKill,
		success = Lg.Night.Response.success,
	) {
		context(lg: LG, _: ApplicationCommandContext)
		override suspend fun onPhaseFinished(old: VoteData?) {
			if (old?.corbeau != null) LgChannelType.VOTES.toId().sendAsWebhook(
				lg.bot,
				"\uD83D\uDC26\u200D⬛ Corbeau",
				lg.pluginRef.getAsset("black_bird"),
			) {
				content = Lg.Night.Response.Other.corbeau.contextTranslate(old.corbeau.value)
			}
		}
	}
}

context(lg: LG, _: ApplicationCommandContext)
private suspend fun applyPhasePermissions(toNight: Boolean, aliveRole: Snowflake) {
	val cache = lg.botCache
	val reason = (if (toNight) Lg.System.Permissions.Night.reason else Lg.System.Permissions.Day.reason)
		.contextTranslate()
	val dayPermissions = arrayOf(Permission.ViewChannel, Permission.SendMessages)

	DAY_CHANNELS.forEach { type ->
		val channel = cache.getChannel(type) ?: return@forEach
		if (toNight) {
			channel.removeRolePermissions(aliveRole, *dayPermissions)
			channel.id.sendAsWebhook(lg.bot, BOT_NICKNAME, lg.pluginRef.getAsset(PROFILE_PICTURE)) {
				content = Lg.System.separator.contextTranslate()
			}
		} else {
			channel.addRolePermissions(aliveRole, *dayPermissions)
		}
	}
	cache.getChannel(LgChannelType.SUJETS)?.activeThreads?.changeLockAll(toNight)

	val loupChat = cache.getChannel(LgChannelType.LOUPS_CHAT)
	val loupChannels = listOfNotNull(loupChat, cache.getChannel(LgChannelType.LOUPS_VOTE))
	loupChat?.getMembersWithAccess()?.filterByRole(aliveRole)?.collect { member ->
		loupChannels.forEach { channel ->
			channel.editMemberPermission(member.id) {
				allowed += Permission.ViewChannel
				if (toNight) allowed += Permission.SendMessages else denied += Permission.SendMessages
				this.reason = reason
			}
		}
	}
}

context(lg: LG)
private suspend fun <C : EphemeralSlashCommandContext<*, *>> C.transition(
	t: PhaseTransition,
	isForcedResult: Boolean,
	isKillEnabled: Boolean,
) {
	val guild = guild ?: return
	val gameData = lg.botCache.getGameData()
	val config = lg.get<LgConfig>()
	val voteManager = lg.get<VoteManager>()
	if (gameData.phase.type == t.to) {
		respond { content = t.alreadyThere.contextTranslate() }
		return
	}
	voteManager.getOrCreateVote(t.to)
	val currentVote = voteManager.getCurrentVote(t.from)
	val result = when {
		!isKillEnabled -> VoteResult.NoWinner
		currentVote == null -> VoteResult.NoVotes
		else -> voteManager.calculateVoteResult(currentVote, isForcedResult)
	}

	val components: MutableList<String> = []
	when (result) {
		is VoteResult.Killed -> {
			val member = guild.getMember(result.player)
			member.swapRoles(
				addRoleId = config.deadRole.snowflake,
				removeRoleId = config.aliveRole.snowflake,
				reason = Lg.System.Permissions.PlayerKilled.reason.contextTranslate(member.effectiveName)
			)
			components.add(Lg.DayCycle.Response.Success.killed.contextTranslate(member.effectiveName))
		}
		is VoteResult.NoVotes -> if (isForcedResult) {
			components.add(t.forcedSwitch.contextTranslate())
		} else {
			respond { content = Lg.DayCycle.Response.Other.noVotes.contextTranslate() }
			return
		}
		is VoteResult.NoWinner -> components.add(if (isForcedResult) t.forcedSwitch.contextTranslate() else t.skippedKill.contextTranslate())
		is VoteResult.Tie -> {
			val (old) = voteManager.rotate(t.from, choices = result.toList())
			t.onPhaseFinished(old)
			t.voteChannel.toId().sendAsWebhook(
				lg.bot,
				BOT_NICKNAME,
				lg.pluginRef.getAsset(PROFILE_PICTURE)) {
				content = Lg.DayCycle.Response.Other.equality.contextTranslate(
					result.players.joinToString(", ") { "<@${it.value}>" }
				)
			}
			respond { content = Lg.DayCycle.Response.Other.secondVote.contextTranslate() }
			return
		}
	}
	val (old, _) = voteManager.rotate(t.from)
	t.onPhaseFinished(old)
	lg.botCache.nextPhase()
	applyPhasePermissions(t.to == PhaseType.NIGHT, config.aliveRole.snowflake)
	components.add(t.success.contextTranslate())
	respond {
		content = components.joinToString("\n")
	}
}


/**
 * Registers the commands for managing the day and night cycle in the game.
 * This includes commands for starting a new day, ending the current day, and transitioning to night.
 *
 * @receiver The instance of the [LG] extension that will handle the commands.
 */
context(lg: LG)
suspend fun <A : Arguments, M : ModalForm> PublicSlashCommand<A, M>.registerDayCycleCommands() {
	ephemeralSubCommand(::DayArguments) {
		name = Lg.Day.Command.name
		description = Lg.Day.Command.description

		adminOnly {
			transition(PhaseTransition.Day, arguments.isForcedResult, arguments.isKillEnabled)
		}
	}
	ephemeralSubCommand(::NightArguments) {
		name = Lg.Night.Command.name
		description = Lg.Night.Command.description

		adminOnly {
			transition(PhaseTransition.Night, arguments.isForcedResult, arguments.isKillEnabled)
		}
	}
}

/**
 * Base class for day and night cycle arguments.
 * This class defines common arguments for both day and night commands.
 * It includes a force argument to force the transition and a kill argument to determine if a player should be
 * killed.
 *
 * @property isForcedResult Indicates whether to force the transition.
 * @property isKillEnabled Indicates whether to kill the player.
 */
private abstract class BaseDayCycleArguments(forceDescription: Key) : Arguments() {
	val isForcedResult by defaultingBoolean {
		name = Lg.DayCycle.Argument.Force.name
		description = forceDescription
		defaultValue = false
	}
	val isKillEnabled by defaultingBoolean {
		name = Lg.DayCycle.Argument.Kill.name
		description = Lg.DayCycle.Argument.Kill.description
		defaultValue = true
	}
}

private class DayArguments : BaseDayCycleArguments(Lg.Day.Argument.Force.description)

private class NightArguments : BaseDayCycleArguments(Lg.Night.Argument.Force.description)

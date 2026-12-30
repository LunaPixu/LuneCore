package net.lunapixu.lunecore.luckperms

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.{LiteralArgumentBuilder, RequiredArgumentBuilder}
import com.mojang.brigadier.context.CommandContext
import io.papermc.paper.command.brigadier.{CommandSourceStack, Commands}
import io.papermc.paper.command.brigadier.argument.ArgumentTypes
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.text.Component
import net.luckperms.api.model.user.UserManager
import net.luckperms.api.LuckPermsProvider
import net.lunapixu.lunecore.{LuneCommandContext, LuneCore}
import net.lunapixu.lunecore.luckperms.PrefixModifiedEvent
import net.lunapixu.lunecore.utils.{ArgUtils, StringUtils}
import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.entity.Player
import scala.util.Try

class PrefixCommand(plugin: LuneCore) extends ModifiesMeta(MetaType.Prefix):
  def createSetCommand: LiteralArgumentBuilder[CommandSourceStack] = Commands
    .literal(s"set${getMetaTypeLiteral.toLowerCase}")
    .requires { _.getSender.hasPermission(s"lunecore.set${getMetaTypeLiteral.toLowerCase}") }
    .`then`(prefixSubCommand).`then`(
      Commands.argument("player", ArgumentTypes.player).requires {
        _.getSender.hasPermission(s"lunecore.set${getMetaTypeLiteral.toLowerCase}.other")
      }.`then`(prefixSubCommand)
    )

  private def prefixSubCommand: RequiredArgumentBuilder[CommandSourceStack, String] = Commands
    .argument(getMetaTypeLiteral.toLowerCase, StringArgumentType.string).executes { ctx =>
      setPrefix(ctx, ArgUtils.tryGetPlayerArg(ctx))
    }

  private def setPrefix(ctx: CommandContext[CommandSourceStack], target: Option[Player]): Int =
    given config: FileConfiguration = plugin.getConfig()
    val context = LuneCommandContext(ctx)

    val commandOutput: Either[String, Option[PrefixModifiedEvent]] =
      for
        targetPlayer <- target.fold(context.executorAsPlayer) { p => Some(p) }.filter { _.isOnline }
          .toRight("Target is not an online player.")
        prefixStr <- Option(ctx.getArgument(getMetaTypeLiteral.toLowerCase, classOf[String]))
          .filter { _.strip.length > 0 }.map { s => guardFromFormatting(s, context) }
          .toRight(s"${getMetaTypeLiteral} cannot be empty.")
      yield
        given userManager: UserManager = LuckPermsProvider.get.getUserManager
        tryUpdateUserMeta(targetPlayer, prefixStr).flatMap {
          _ match
            case p: PrefixModifiedEvent => Some(p)
            case _                      => None
        }

    commandOutput match
      case Left(error) =>
        context.sender.sendMessage(Component.text(error, NamedTextColor.RED))
        0
      case Right(eventOption) => eventOption.fold {
          val message = context.sender.sendMessage(Component.text(
            s"A major error occurred when trying to edit ${getMetaTypeLiteral
                .toLowerCase}. Please contact an admin.",
            NamedTextColor.RED
          ))
          0
        } { event =>
          event.callEvent
          val message = makeUpdatedMetaComponent(event)
          context.sender.sendMessage(message)
          if context.senderAsPlayer.isDefined then
            plugin.getLogger.info(StringUtils.componentToPlainString(message))
          1
        }

  def createGetCommand: LiteralArgumentBuilder[CommandSourceStack] = Commands.literal("getprefix")
    .requires { _.getSender.hasPermission("lunecore.setprefix") }.executes { ctx =>
      given config: FileConfiguration = plugin.getConfig()
      getMeta(LuneCommandContext(ctx))
    }.`then`(
      Commands.argument("player", ArgumentTypes.player)
        .requires { _.getSender.hasPermission(s"lunecore.setprefix.other") }.executes { ctx =>
          given config: FileConfiguration = plugin.getConfig()
          getMeta(LuneCommandContext(ctx), ArgUtils.tryGetPlayerArg(ctx))
        }
    )

  protected def makeUpdatedMetaComponent(event: PrefixModifiedEvent): Component =
    val plainText = PlainTextComponentSerializer.plainText
    val mm = MiniMessage.miniMessage
    val oldNode = event.getOldNode
    val formerly = oldNode.node.fold("") { node =>
      s"\n  <grey><i>Was (<reset><formernode><grey><i>)."
    }
    // If this is a user's first time updating their meta, try to recover the old node text from raw data since cache will be non-existent
    val clipboardFormer = oldNode.rawString.fold(oldNode.node.fold("") { n =>
      s"\"${n.getMetaValue.strip}\""
    }) { str => s"\"${str}\"" }
    event.getUserAsPlayer.displayName.append(mm.deserialize(
      s" <gold>has had their ${getMetaTypeLiteral
          .toLowerCase} updated to (</gold><newnode><gold>)!${formerly}",
      newNodeResolver(Some(event.getNewNode.node)),
      oldNodeResolver(event.getOldNode.node, clipboardFormer)
    ))

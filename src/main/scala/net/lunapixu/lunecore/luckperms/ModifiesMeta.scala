package net.lunapixu.lunecore.luckperms

import com.mojang.brigadier.context.CommandContext
import io.papermc.paper.command.brigadier.CommandSourceStack
import java.util.concurrent.{CompletableFuture, TimeUnit}
import net.kyori.adventure.text.event.{ClickEvent, HoverEvent}
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.tag.resolver.{Placeholder, TagResolver}
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.Component
import net.luckperms.api.model.user.{User, UserManager}
import net.luckperms.api.node.types.{MetaNode, PrefixNode, SuffixNode}
import net.luckperms.api.LuckPermsProvider
import net.lunapixu.lunecore.luckperms.{PrefixModifiedEvent, SuffixModifiedEvent}
import net.lunapixu.lunecore.utils.StringUtils
import net.lunapixu.lunecore.LuneCommandContext
import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.entity.Player
import scala.jdk.CollectionConverters.*
import scala.util.Try

enum MetaType:
  case Prefix, Suffix

abstract class ModifiesMeta(private val metaType: MetaType):
  protected given configPath: String = s"commands.set-${metaType.toString.toLowerCase}"
  def getConfigPath = configPath
  def getMetaType = metaType
  def getMetaTypeLiteral = metaType.toString

  protected val timeoutSecs = 20

  protected def guardFromFormatting(string: String, context: LuneCommandContext): String =
    context.sender.hasPermission(s"lunecore.set${metaType.toString.toLowerCase}.formatting") match
      case true  => string
      case false => MiniMessage.miniMessage.escapeTags(
          StringUtils.escapeChattyFormat(string),
          oldNodeResolver(None, ""),
          newNodeResolver(None)
        )

  protected def tryUpdateUserMeta(player: Player, metaStr: String)(using
    config: FileConfiguration
  )(using userManager: UserManager): Option[PrefixModifiedEvent | SuffixModifiedEvent] = Try(
    updateUserMeta(userManager.loadUser(player.getUniqueId), metaStr)
      .orTimeout(timeoutSecs, TimeUnit.SECONDS).get
  ).toOption

  private def updateUserMeta(userFuture: CompletableFuture[User], metaStr: String)(using
    config: FileConfiguration
  )(using userManager: UserManager): CompletableFuture[PrefixModifiedEvent | SuffixModifiedEvent] =
    userFuture.handleAsync { (user, t) =>
      if t != null then throw t // If user cannot be found, rethrow error
      val userMetadata = user.getCachedData.getMetaData

      val metaNodes = metaType match
        case MetaType.Prefix => userMetadata.getPrefixes
        case MetaType.Suffix => userMetadata.getSuffixes

      val highestWeight = metaNodes.entrySet.asScala.map { entry => (entry.getValue, entry.getKey) }
        .foldLeft(1) { (acc, p: (value: String, weight: Integer)) => acc max p.weight }

      val metaPath = s"${metaType.toString.toLowerCase}-template"
      val rank = userMetadata.getPrimaryGroup
      val metaTemplate = Option(config.getString(s"${configPath}.${metaPath}.${rank}"))
        .getOrElse(config.getString(s"${configPath}.${metaPath}.default", getDefaultMetaTemplate))
      val formattedMeta = String.format(metaTemplate, metaStr)
      val metaNode: PrefixNode | SuffixNode = metaType.match
        case MetaType.Prefix => PrefixNode.builder.prefix(formattedMeta)
        case MetaType.Suffix => SuffixNode.builder.suffix(formattedMeta)
      .priority(highestWeight).build

      val cacheKey = s"lunecore.luckperms.plain${metaType.toString.toLowerCase}"
      val metaCache = MetaNode.builder(cacheKey, metaStr).build
      val oldCacheQuery = userMetadata.queryMetaValue(cacheKey)
      val (oldCache, oldCacheNode) = (Option(oldCacheQuery.result), Option(oldCacheQuery.node))

      val (oldNode, event) = buildMetaEventWrapper(metaNode, user, metaStr, oldCache)

      oldNode.foreach { n => user.data.remove(n) }
      user.data.add(metaNode)
      oldCacheNode.foreach { n => user.data.remove(n) }
      user.data.add(metaCache)
      userManager.saveUser(user).get(timeoutSecs, TimeUnit.SECONDS)

      // Return an event to indicate the update has gone through. The child class will then fire this event for other plugins to listen on.
      event
    }

  private def getDefaultMetaTemplate: String = metaType match
    case MetaType.Prefix => "%s "
    case MetaType.Suffix => "%s"

  private def buildMetaEventWrapper(
    metaNode: PrefixNode | SuffixNode,
    user: User,
    metaStr: String,
    oldStr: Option[String]
  ): (oldNode: Option[PrefixNode] | Option[SuffixNode], event: PrefixModifiedEvent | SuffixModifiedEvent) =
    val userMetadata = user.getCachedData.getMetaData
    metaNode match
      case prefix: PrefixNode =>
        val oldNode = Option(userMetadata.queryPrefix.node)
        (oldNode, PrefixModifiedEvent(user, (oldStr, oldNode), (metaStr, prefix)))
      case suffix: SuffixNode =>
        val oldNode = Option(userMetadata.querySuffix.node)
        (oldNode, SuffixModifiedEvent(user, (oldStr, oldNode), (metaStr, suffix)))

  protected def newNodeResolver(node: Option[PrefixNode | SuffixNode]) = Placeholder.component(
    "newnode",
    MiniMessage.miniMessage.deserialize(
      StringUtils.stringToMiniMessage(node.fold("") { _.getMetaValue.strip }),
      TagResolver.standard
    )
  )

  protected def oldNodeResolver(node: Option[PrefixNode | SuffixNode], clipboardFormer: String) =
    Placeholder.component(
      "formernode",
      MiniMessage.miniMessage.deserialize(
        StringUtils.stringToMiniMessage(node.fold("") { _.getMetaValue.strip }),
        TagResolver.standard
      ).clickEvent(ClickEvent.copyToClipboard(clipboardFormer))
        .hoverEvent(HoverEvent.showText(Component.text(s"Click to copy your ${metaType.toString
            .toLowerCase} to clipboard.")))
    )

  protected def getMeta(context: LuneCommandContext, target: Option[Player] = None)(using
    config: FileConfiguration
  ): Int =
    val getterResult: Either[Component, (metaStr: String, formatStr: String)] =
      for player <- target.fold(context.executorAsPlayer) { p => Some(p) }.filter { _.isOnline }
          .toRight(Component.text("Target is not an online player.", NamedTextColor.RED))
      yield
        val userManager = LuckPermsProvider.get.getUserManager
        val userMetadata = userManager.getUser(player.getUniqueId).getCachedData.getMetaData
        val plainMeta = Option(userMetadata.getMetaValue(s"lunecore.luckperms.plain${metaType
            .toString.toLowerCase}"))
        val metaStr = plainMeta.getOrElse(
          metaType match
            case MetaType.Prefix => userMetadata.getPrefix
            case MetaType.Suffix => userMetadata.getSuffix
        )

        val metaPath = s"${metaType.toString.toLowerCase}-template"
        val rank = userMetadata.getPrimaryGroup
        val formatStr = plainMeta match
          case Some(_) => Option(config.getString(s"${configPath}.${metaPath}.${rank}")).getOrElse(
              config.getString(s"${configPath}.${metaPath}.default", getDefaultMetaTemplate)
            )
          case None => getDefaultMetaTemplate
        (metaStr, formatStr)

    getterResult match
      case Left(error) =>
        context.sender.sendMessage(error)
        0
      case Right(metaStr, formatStr) =>
        val targetName = context.isTargettingSelf(target) match
          case true  => "Your"
          case false => target.fold("Player's") { p =>
              StringUtils.componentToPlainString(p.displayName) + "'s"
            }
        context.sender.sendMessage(buildGetMetaComponent(metaStr, formatStr, targetName))
        1

  private def buildGetMetaComponent(metaStr: String, metaFormat: String, ownerName: String)(using
    config: FileConfiguration
  ): Component =
    val mainMetaText = MiniMessage.miniMessage.deserialize(
      StringUtils.stringToMiniMessage(String.format(metaFormat.strip, metaStr)),
      TagResolver.standard
    ).appendNewline.append(Component.text(s"(${metaStr})", NamedTextColor.GRAY))
    val mainMetaComp = mainMetaText.clickEvent(ClickEvent.copyToClipboard(s"\"${metaStr}\""))
      .hoverEvent(HoverEvent.showText(Component.text(s"Click to copy the ${metaType.toString
          .toLowerCase} to clipboard.")))

    Component.text(s"${ownerName} ${metaType.toString.toLowerCase} is ", NamedTextColor.GOLD)
      .append(mainMetaComp)

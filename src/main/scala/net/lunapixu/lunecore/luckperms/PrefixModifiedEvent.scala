package net.lunapixu.lunecore.luckperms

import net.luckperms.api.model.user.User
import net.luckperms.api.node.types.PrefixNode
import org.bukkit.event.{Event, HandlerList}
import org.bukkit.Bukkit

object PrefixModifiedEvent:
  val handlerList: HandlerList = HandlerList()
  def getHandlerList = handlerList

class PrefixModifiedEvent(
  private val user: User,
  private val oldNode: (rawString: Option[String], node: Option[PrefixNode]),
  private val newNode: (rawString: String, node: PrefixNode)
) extends Event:
  def getUser = user
  def getOldNode = oldNode
  def getNewNode = newNode

  def getUserAsPlayer = Bukkit.getServer.getPlayer(user.getUniqueId)

  def getHandlers(): HandlerList = PrefixModifiedEvent.getHandlerList

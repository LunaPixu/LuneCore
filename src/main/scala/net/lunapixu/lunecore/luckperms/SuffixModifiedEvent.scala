package net.lunapixu.lunecore.luckperms

import net.luckperms.api.model.user.User
import net.luckperms.api.node.types.SuffixNode
import org.bukkit.event.{Event, HandlerList}
import org.bukkit.Bukkit

object SuffixModifiedEvent:
  val handlerList: HandlerList = HandlerList()
  def getHandlerList = handlerList

class SuffixModifiedEvent(
  private val user: User,
  private val oldNode: (rawString: Option[String], node: Option[SuffixNode]),
  private val newNode: (rawString: String, node: SuffixNode)
) extends Event:
  def getUser = user
  def getOldNode = oldNode
  def getNewNode = newNode

  def getUserAsPlayer = Bukkit.getServer.getPlayer(user.getUniqueId)

  def getHandlers(): HandlerList = SuffixModifiedEvent.getHandlerList

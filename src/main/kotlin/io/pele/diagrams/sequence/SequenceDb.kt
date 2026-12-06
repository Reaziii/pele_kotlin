package io.pele.diagrams.sequence

import io.pele.detect.DiagramType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.types.DiagramModel
import io.pele.util.JsHelpers
import io.pele.util.JsonParser
import io.pele.util.Yaml
import java.util.regex.Pattern

internal class SeqDbOptions(
  val wrap: Boolean? = null,
  val sequenceWrap: Boolean = false,
)

internal class SeqDb(options: SeqDbOptions = SeqDbOptions()) : DiagramModel {
  companion object {
    private const val WS = "[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
    private val RE_WRAP = Pattern.compile("^:?wrap:")
    private val RE_NOWRAP = Pattern.compile("^:?nowrap:")
    private val RE_WRAP_PREFIX = Pattern.compile("^:?(?:no)?wrap:")
    private val RE_BOX_FUNCTION = Pattern.compile("^(?:rgba?|hsla?)$WS*\\(")
    private val RE_LINE_TERMINATOR = Pattern.compile("[\\r\\u2028\\u2029]")
    private val RE_WORD = Pattern.compile("^\\w*")
    private val RE_NL_WS = Pattern.compile("\\n$WS+")

    private fun fail(message: String): Nothing =
      throw PeleError(message, PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "sequence"))

    private fun extractWrap(raw: String): SeqText {
      val text = JsHelpers.jsTrim(raw)
      val wrap = when {
        RE_WRAP.matcher(text).find() -> true
        RE_NOWRAP.matcher(text).find() -> false
        else -> null
      }
      val cleaned = if (wrap == null) text else JsHelpers.jsTrim(RE_WRAP_PREFIX.matcher(text).replaceFirst(""))
      return SeqText(cleaned, wrap)
    }

    private fun splitBox(str: String): Pair<String, String>? {
      val fn = RE_BOX_FUNCTION.matcher(str)
      if (fn.find()) {
        val close = str.lastIndexOf(')')
        if (close >= fn.end()) {
          if (RE_LINE_TERMINATOR.matcher(str.substring(fn.end())).find()) return null
          return str.substring(0, close + 1) to str.substring(close + 1)
        }
      }
      if (RE_LINE_TERMINATOR.matcher(str).find()) return null
      val wm = RE_WORD.matcher(str)
      wm.find()
      val word = wm.group()
      return word to str.substring(word.length)
    }

    private fun isJsTruthy(v: Any?): Boolean = when (v) {
      null -> false
      is Boolean -> v
      is Number -> {
        val d = v.toDouble()
        d != 0.0 && !d.isNaN()
      }
      is String -> v.isNotEmpty()
      else -> true
    }

    private fun jsToString(v: Any?): String = when (v) {
      null -> "null"
      is Double -> JsHelpers.jsNumberString(v)
      is Float -> JsHelpers.jsNumberString(v.toDouble())
      else -> v.toString()
    }
  }

  override val type: DiagramType = DiagramType.SEQUENCE
  val actors = LinkedHashMap<String, SeqActor>()
  val createdActors = LinkedHashMap<String, Int>()
  val destroyedActors = LinkedHashMap<String, Int>()
  val boxes = ArrayList<SeqBox>()
  val messages = ArrayList<SeqMessage>()
  val notes = ArrayList<SeqNote>()
  var title: String? = null
  var accTitle: String? = null
    private set
  var accDescr: String? = null
    private set

  private var prevActor: String? = null
  private var currentBox: SeqBox? = null
  private var lastCreated: String? = null
  private var lastDestroyed: String? = null
  private val wrapEnabled: Boolean? = options.wrap
  private val sequenceWrap: Boolean = options.sequenceWrap
  private val active = HashMap<String, Int>()

  fun autoWrap(): Boolean = wrapEnabled ?: sequenceWrap

  fun setAccTitle(text: String) {
    accTitle = JsHelpers.jsTrimStart(text)
  }

  fun setAccDescription(text: String) {
    accDescr = RE_NL_WS.matcher(text).replaceAll("\n")
  }

  fun setDiagramTitle(text: String) {
    title = text
  }

  fun parseMessage(str: String): SeqText = extractWrap(str)

  fun parseBoxData(str: String): SeqBoxData {
    val match = splitBox(str)
    var color = if (match != null && match.first.isNotEmpty()) JsHelpers.jsTrim(match.first) else "transparent"
    var boxTitle = if (match != null && match.second.isNotEmpty()) JsHelpers.jsTrim(match.second) else null
    if (!SequenceColors.isCssColor(color)) {
      color = "transparent"
      boxTitle = JsHelpers.jsTrim(str)
    }
    if (boxTitle == null) return SeqBoxData(null, color, null)
    val extracted = extractWrap(boxTitle)
    return SeqBoxData(extracted.text.ifEmpty { null }, color, extracted.wrap)
  }

  fun addBox(data: SeqBoxData) {
    val box = SeqBox(data.text, data.wrap ?: autoWrap(), data.color)
    currentBox = box
    boxes.add(box)
  }

  fun addActor(
    id: String,
    name: String,
    descriptionIn: SeqText?,
    typeIn: String?,
    metadata: String? = null,
  ) {
    var description = descriptionIn
    var type = typeIn
    var assignedBox = currentBox
    var doc: Map<String, Any?>? = null
    if (metadata != null) {
      val parsed: Any? = try {
        Yaml.parseYaml(if (metadata.contains('\n')) "$metadata\n" else "{\n$metadata\n}")
      } catch (e: Exception) {
        throw PeleError(
          "Config of participant \"$id\" is not valid YAML. ${e.message ?: ""}",
          PeleErrorCode.SYNTAX,
          PeleErrorInfo(type = "sequence"),
        )
      }
      @Suppress("UNCHECKED_CAST")
      if (parsed is Map<*, *>) doc = parsed as Map<String, Any?>
    }
    val docType = if (doc != null && doc.containsKey("type")) doc["type"] else null
    val docAlias = if (doc != null && doc.containsKey("alias")) doc["alias"] else null
    if (docType != null) type = jsToString(docType)
    if (isJsTruthy(docAlias) && (description == null || description.text == name)) {
      description = SeqText(jsToString(docAlias), description?.wrap, type)
    }

    val old = actors[id]
    if (old != null) {
      if (currentBox != null && old.box != null && currentBox !== old.box) {
        fail(
          "A same participant should only be defined in one Box: ${old.name} can't be in '${old.box?.name}' and in '${currentBox?.name}' at the same time.",
        )
      }
      assignedBox = old.box ?: currentBox
      old.box = assignedBox
      if (name == old.name && description == null) return
    }

    val resolvedDesc = if (description == null || type == null) SeqText(name, null, type) else description

    actors[id] = SeqActor(
      box = assignedBox,
      name = name,
      description = resolvedDesc.text,
      wrap = resolvedDesc.wrap ?: autoWrap(),
      prevActor = prevActor,
      type = type ?: "participant",
    )
    prevActor?.let { prevId -> actors[prevId]?.nextActor = id }
    currentBox?.actorKeys?.add(id)
    prevActor = id
  }

  fun addSignal(
    from: String? = null,
    to: String? = null,
    message: SeqText? = null,
    type: Int? = null,
    activate: Boolean = false,
    centralConnection: Int? = null,
  ): Boolean {
    if (type == LineType.ACTIVE_END) {
      val count = if (from != null) (active[from] ?: 0) else 0
      if (count < 1) fail("Trying to inactivate an inactive participant ($from)")
      active[from!!] = count - 1
    } else if (type == LineType.ACTIVE_START && from != null) {
      active[from] = (active[from] ?: 0) + 1
    }
    messages.add(
      SeqMessage(
        id = messages.size.toString(),
        from = from,
        to = to,
        message = message?.text ?: "",
        wrap = message?.wrap ?: autoWrap(),
        type = type,
        activate = activate,
        centralConnection = centralConnection ?: 0,
      ),
    )
    return true
  }

  fun addNote(actor: Any, placement: Int, message: SeqText) {
    val wrap = message.wrap ?: autoWrap()
    notes.add(SeqNote(actor, placement, message.text, wrap))
    val pair = if (actor is String) listOf(actor, actor) else @Suppress("UNCHECKED_CAST") (actor as List<String>)
    messages.add(
      SeqMessage(
        id = messages.size.toString(),
        from = pair[0],
        to = pair[1],
        message = message.text,
        wrap = wrap,
        type = LineType.NOTE,
        placement = placement,
      ),
    )
  }

  fun addLinks(actorId: String, text: SeqText) {
    val actor = actors[actorId] ?: return
    val parsed: Any? = try {
      JsonParser.parse(text.text)
    } catch (_: Exception) {
      return
    }
    when (parsed) {
      is String -> parsed.forEachIndexed { idx, ch -> actor.links[idx.toString()] = ch.toString() }
      is Map<*, *> -> for ((k, v) in parsed) actor.links[k.toString()] = v
      is List<*> -> parsed.forEachIndexed { idx, v -> actor.links[idx.toString()] = v }
    }
  }

  fun addALink(actorId: String, text: SeqText) {
    val actor = actors[actorId] ?: return
    val sep = text.text.indexOf('@')
    actor.links[JsHelpers.jsTrim(JsHelpers.slice(text.text, 0, sep - 1))] =
      JsHelpers.jsTrim(JsHelpers.slice(text.text, sep + 1))
  }

  fun addProperties(actorId: String, text: SeqText) {
    val actor = actors[actorId] ?: return
    val parsed: Any? = try {
      JsonParser.parse(text.text)
    } catch (_: Exception) {
      return
    }
    when (parsed) {
      is String -> parsed.forEachIndexed { idx, ch -> actor.properties[idx.toString()] = ch.toString() }
      is Map<*, *> -> for ((k, v) in parsed) actor.properties[k.toString()] = v
      is List<*> -> parsed.forEachIndexed { idx, v -> actor.properties[idx.toString()] = v }
    }
  }

  fun addDetails(actorId: String, text: SeqText) {
    actors[actorId]?.details = text.text
  }

  fun apply(root: SeqItem) {
    val lists = ArrayList<List<SeqItem>>()
    val at = ArrayList<Int>()
    var item: SeqItem? = root
    while (true) {
      if (item != null) {
        when (item) {
          is SeqItem.ListItem -> {
            lists.add(item.items)
            at.add(0)
          }
          is SeqStatement -> applyOne(item)
          is SeqItem.StrItem -> Unit
        }
      }
      val depth = lists.size - 1
      if (depth < 0) return
      val list = lists[depth]
      if (at[depth] < list.size) {
        item = list[at[depth]++]
      } else {
        lists.removeAt(depth)
        at.removeAt(depth)
        item = null
      }
    }
  }

  private fun applyOne(param: SeqStatement) {
    val actor = param.actor as? String
    when (param.type) {
      "sequenceIndex" -> messages.add(
        SeqMessage(
          id = messages.size.toString(),
          from = null,
          to = null,
          message = SeqNumbering(param.sequenceIndex, param.sequenceIndexStep, param.sequenceVisible == true),
          wrap = false,
          type = param.signalType,
        ),
      )
      "addParticipant" -> addActor(actor!!, actor, param.description, param.draw, param.config)
      "createParticipant" -> {
        val actorId = actor!!
        if (actors.containsKey(actorId)) {
          fail(
            "It is not possible to have actors with the same id, even if one is destroyed before the next is created. Use 'AS' aliases to simulate the behavior",
          )
        }
        lastCreated = actorId
        addActor(actorId, actorId, param.description, param.draw, param.config)
        createdActors[actorId] = messages.size
      }
      "destroyParticipant" -> {
        val actorId = actor!!
        lastDestroyed = actorId
        destroyedActors[actorId] = messages.size
      }
      "activeStart", "activeEnd", "centralConnection", "centralConnectionReverse" ->
        addSignal(actor, null, null, param.signalType)
      "addNote" -> addNote(param.actor!!, param.placement!!, param.text!!)
      "addLinks" -> addLinks(actor!!, param.text!!)
      "addALink" -> addALink(actor!!, param.text!!)
      "addProperties" -> addProperties(actor!!, param.text!!)
      "addDetails" -> addDetails(actor!!, param.text!!)
      "addMessage" -> {
        if (lastCreated != null) {
          if (param.to != lastCreated) {
            fail(
              "The created participant $lastCreated does not have an associated creating message after its declaration. Please check the sequence diagram.",
            )
          }
          lastCreated = null
        } else if (lastDestroyed != null) {
          if (param.to != lastDestroyed && param.from != lastDestroyed) {
            fail(
              "The destroyed participant $lastDestroyed does not have an associated destroying message after its declaration. Please check the sequence diagram.",
            )
          }
          lastDestroyed = null
        }
        addSignal(param.from, param.to, param.msg, param.signalType, param.activate == true, param.centralConnection)
      }
      "boxStart" -> addBox(param.boxData!!)
      "boxEnd" -> currentBox = null
      "loopStart" -> addSignal(null, null, param.loopText, param.signalType)
      "rectStart" -> addSignal(null, null, param.color, param.signalType)
      "optStart" -> addSignal(null, null, param.optText, param.signalType)
      "altStart", "else" -> addSignal(null, null, param.altText, param.signalType)
      "parStart", "and" -> addSignal(null, null, param.parText, param.signalType)
      "criticalStart" -> addSignal(null, null, param.criticalText, param.signalType)
      "option" -> addSignal(null, null, param.optionText, param.signalType)
      "breakStart" -> addSignal(null, null, param.breakText, param.signalType)
      "loopEnd", "rectEnd", "optEnd", "altEnd", "parEnd", "criticalEnd", "breakEnd" ->
        addSignal(null, null, null, param.signalType)
    }
  }
}

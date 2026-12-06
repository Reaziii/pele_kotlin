package io.pele.diagrams.eventmodeling

import io.pele.detect.DiagramType
import io.pele.diagrams.common.AccDescr
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.JS_NON_WS_CLASS
import io.pele.diagrams.common.JS_WS_CLASS
import io.pele.diagrams.common.LiteralLabel
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.locate
import io.pele.svg.Accessible
import io.pele.svg.Edges
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Entities
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal class EmLane(
  val index: Int,
  val label: String,
  val group: String,
  val namespace: String?,
)

internal class EmBox(
  val id: String,
  val kind: String,
  val entity: String,
  val name: String,
  val namespace: String?,
  val reset: Boolean,
  val lane: EmLane,
  val data: String?,
  val dataType: String?,
)

internal class EmRelation(
  val source: EmBox,
  val target: EmBox,
)

internal class EmNote(
  val frame: String,
  val text: String,
  val dataType: String?,
)

internal class EmSpecification(
  val frame: String,
  val given: List<String>,
  val whenList: List<String>,
  val then: List<String>,
)

internal class EventModelingModel(
  var title: String?,
  var accTitle: String?,
  var accDescr: String?,
  val boxes: List<EmBox>,
  val lanes: List<EmLane>,
  val relations: List<EmRelation>,
  val notes: List<EmNote>,
  val specifications: List<EmSpecification>,
  val entities: List<String>,
)

private object EventModelingParser {
  private val EM_ID = TokenType(name = "EM_ID", pattern = Pattern.compile("[_a-zA-Z][\\w_]*"))
  private val LONGER_EM_ID = listOf(EM_ID)

  private fun word(text: String): TokenType =
    TokenType(name = text, literal = text, longer = LONGER_EM_ID)

  private fun sign(text: String): TokenType =
    TokenType(name = text, literal = text)

  private val WORDS = arrayOf(
    "resetframe", "readmodel", "processor", "timeframe", "command", "entity", "event", "jsobj", "figma", "given", "json", "salt", "html",
    "text", "data", "note", "when", "then", "rmo", "cmd", "evt", "pcr", "uri",
  )

  private val TOKENS: List<TokenType> = buildList {
    add(TokenScanner.keyword("eventmodeling").copy(longer = LONGER_EM_ID))
    for (w in WORDS) add(word(w))
    add(sign("->>"))
    add(word("gwt"))
    add(word("ui"))
    add(word("md"))
    add(word("tf"))
    add(sign("[["))
    add(sign("]]"))
    add(word("rf"))
    add(sign("`"))
    add(sign("."))
    add(EM_ID)
    add(TokenType(name = "EM_FID", pattern = Pattern.compile("\\d{1,3}")))
    add(TokenType(name = "EM_DATA_INLINE", pattern = Pattern.compile("\\{(.*)\\}|\"(.*)\"|'(.*)'")))
    add(
      TokenType(
        name = "EM_DATA_BLOCK",
        pattern = Pattern.compile("\\{[\\t ]*\\r?\\n(?:[\\S\\s]*?\\r?\\n)?\\}(?:\\r?\\n|(?!$JS_NON_WS_CLASS))"),
      ),
    )
    add(AccDescr.accDescr("EM_ACC_DESCR"))
    add(TokenScanner.ACC_TITLE.copy(name = "EM_ACC_TITLE"))
    add(TokenScanner.titleBefore("\\w").copy(name = "EM_TITLE"))
    add(TokenType(name = "EM_WS", pattern = Pattern.compile("$JS_WS_CLASS+"), hidden = true))
    add(TokenScanner.YAML.copy(name = "EM_YAML"))
    add(TokenScanner.DIRECTIVE.copy(name = "EM_DIRECTIVE"))
    add(TokenScanner.SINGLE_LINE_COMMENT.copy(name = "EM_SINGLE_LINE_COMMENT"))
    add(TokenType(name = "EM_ML_COMMENT", pattern = Pattern.compile("/\\*[\\s\\S]*?\\*/"), hidden = true))
    add(TokenType(name = "EM_SL_COMMENT", pattern = Pattern.compile("//[^\\n\\r]*"), hidden = true))
  }

  private fun index(name: String): Int = TOKENS.indexOfFirst { it.name == name }
  private fun kinds(vararg names: String): Set<Int> = names.mapTo(HashSet()) { index(it) }

  private val K_KEYWORD = 0
  private val K_ARROW = index("->>")
  private val K_OPEN = index("[[")
  private val K_CLOSE = index("]]")
  private val K_TICK = index("`")
  private val K_DOT = index(".")
  private val K_ID = index("EM_ID")
  private val K_FRAME_ID = index("EM_FID")
  private val K_INLINE = index("EM_DATA_INLINE")
  private val K_BLOCK = index("EM_DATA_BLOCK")
  private val K_ACC_DESCR = index("EM_ACC_DESCR")
  private val K_ACC_TITLE = index("EM_ACC_TITLE")
  private val K_TITLE = index("EM_TITLE")
  private val K_ENTITY = index("entity")
  private val K_DATA = index("data")
  private val K_NOTE = index("note")
  private val K_GWT = index("gwt")
  private val K_GIVEN = index("given")
  private val K_WHEN = index("when")
  private val K_THEN = index("then")

  private val TIME_FRAME = kinds("tf", "timeframe")
  private val RESET_FRAME = kinds("rf", "resetframe")
  private val ENTITY_TYPE = kinds("rmo", "readmodel", "ui", "cmd", "command", "evt", "event", "pcr", "processor")
  private val DATA_TYPE = kinds("json", "jsobj", "figma", "salt", "uri", "md", "html", "text")

  private class EmFrameAst(
    val isReset: Boolean,
    var name: String = "",
    var modelEntityType: String = "",
    var entityIdentifier: String = "",
    val sourceFrames: MutableList<String> = ArrayList(),
    var dataReference: String? = null,
    var dataType: String? = null,
    var dataInlineValue: String? = null,
    val offset: Int,
  )

  private class EmDataAst(val name: String, val dataType: String?, val dataBlockValue: String)
  private class EmNoteAst(val sourceFrame: String, val dataType: String?, val dataBlockValue: String)
  private class EmGwtAst(
    val sourceFrame: String,
    val given: List<String>,
    val whenList: List<String>,
    val thenList: List<String>,
  )

  private val KINDS_MAP = mapOf(
    "ui" to "ui",
    "pcr" to "processor",
    "processor" to "processor",
    "rmo" to "readmodel",
    "readmodel" to "readmodel",
    "cmd" to "command",
    "command" to "command",
    "evt" to "event",
    "event" to "event",
  )

  private data class GroupInfo(val first: Int, val label: String, val prefix: String)

  private val GROUPS = mapOf(
    "trigger" to GroupInfo(0, "UI/Automation", "UI/A: "),
    "state" to GroupInfo(100, "Command/Read Model", "C/RM: "),
    "stream" to GroupInfo(200, "Events", "Stream: "),
  )

  private val RE_LEAD_WS = Pattern.compile("^\\s+")
  private val RE_LINE_LEAD_WS = Pattern.compile("\\n\\s+")

  private fun groupOf(kind: String): String =
    if (kind == "ui" || kind == "processor") "trigger" else if (kind == "event") "stream" else "state"

  private fun blockText(raw: String): String {
    val open = raw.indexOf('{')
    val close = raw.lastIndexOf('}')
    val inner = when {
      open != -1 && close > open -> raw.substring(open + 1, close)
      open == -1 && raw.length >= 2 -> raw.substring(1, raw.length - 1)
      else -> ""
    }
    val lines = inner.replace("\r", "").split('\n').toMutableList()
    while (lines.isNotEmpty() && JsHelpers.jsTrim(lines[0]).isEmpty()) lines.removeAt(0)
    while (lines.isNotEmpty() && JsHelpers.jsTrim(lines[lines.size - 1]).isEmpty()) lines.removeAt(lines.size - 1)
    var indent = Int.MAX_VALUE
    for (line in lines) {
      if (JsHelpers.jsTrim(line).isEmpty()) continue
      val leading = line.length - JsHelpers.jsTrimStart(line).length
      if (leading < indent) indent = leading
    }
    return lines.joinToString("\n") { line ->
      val cut = min(indent, line.length)
      JsHelpers.jsTrimEnd(line.substring(cut))
    }
  }

  fun parseAndBuild(src: String, externalTitle: String?): EventModelingModel {
    val tokens = TokenScanner.tokenize(src, TOKENS, "eventmodeling")
    val r = Reader(tokens, TOKENS, "eventmodeling")

    var title: String? = null
    var accTitle: String? = null
    var accDescr: String? = null
    val modelEntities = ArrayList<String>()
    val frames = ArrayList<EmFrameAst>()
    val dataEntities = ArrayList<EmDataAst>()
    val noteEntities = ArrayList<EmNoteAst>()
    val gwtEntities = ArrayList<EmGwtAst>()

    fun one(set: Set<Int>, expected: String): String =
      if (r.kind in set) r.take() else r.fail(expected)

    fun qualifiedName(): String {
      val sb = StringBuilder(r.expect(K_ID))
      while (r.accept(K_DOT)) {
        sb.append('.').append(r.expect(K_ID))
      }
      return sb.toString()
    }

    fun dataType(): String? {
      if (!r.accept(K_TICK)) return null
      val type = one(DATA_TYPE, "a data type")
      r.expect(K_TICK)
      return type
    }

    fun statements(): List<String> {
      val out = ArrayList<String>()
      do {
        one(ENTITY_TYPE, "an entity type")
        out.add(r.expect(K_ID))
      } while (r.kind in ENTITY_TYPE)
      return out
    }

    r.expect(K_KEYWORD)
    while (r.kind != -1) {
      val kind = r.kind
      when {
        kind == K_ACC_DESCR -> accDescr = r.take()
        kind == K_ACC_TITLE -> accTitle = r.take()
        kind == K_TITLE -> title = r.take()
        kind == K_ENTITY -> {
          r.i++
          modelEntities.add(qualifiedName())
        }
        kind in TIME_FRAME || kind in RESET_FRAME -> {
          val frame = EmFrameAst(isReset = kind in RESET_FRAME, offset = r.tokens.starts[r.i])
          r.i++
          frame.name = r.expect(K_FRAME_ID)
          frame.modelEntityType = one(ENTITY_TYPE, "an entity type")
          frame.entityIdentifier = qualifiedName()
          while (r.accept(K_ARROW)) frame.sourceFrames.add(r.expect(K_FRAME_ID))
          if (r.accept(K_OPEN)) {
            frame.dataReference = r.expect(K_ID)
            r.expect(K_CLOSE)
          }
          if (r.kind == K_TICK || r.kind == K_INLINE) {
            frame.dataType = dataType()
            frame.dataInlineValue = r.expect(K_INLINE)
          }
          frames.add(frame)
        }
        kind == K_DATA -> {
          r.i++
          val name = r.expect(K_ID)
          val type = dataType()
          val block = r.expect(K_BLOCK)
          dataEntities.add(EmDataAst(name, type, block))
        }
        kind == K_NOTE -> {
          r.i++
          val ref = r.expect(K_FRAME_ID)
          val type = dataType()
          val block = r.expect(K_BLOCK)
          noteEntities.add(EmNoteAst(ref, type, block))
        }
        kind == K_GWT -> {
          r.i++
          val ref = r.expect(K_FRAME_ID)
          r.expect(K_GIVEN)
          val given = statements()
          val whenList = if (r.accept(K_WHEN)) statements() else emptyList()
          r.expect(K_THEN)
          val thenList = statements()
          gwtEntities.add(EmGwtAst(ref, given, whenList, thenList))
        }
        else -> r.fail("a frame, an entity, a data block, a note, or a specification")
      }
    }

    val ids = HashSet<String>()
    for (frame in frames) {
      if (!ids.add(frame.name)) {
        val line = locate(src, frame.offset).line
        throw PeleError(
          "Duplicate event modeling frame ID \"${frame.name}\" on line $line",
          PeleErrorCode.SEMANTIC,
          PeleErrorInfo(type = "eventmodeling", line = line),
        )
      }
    }

    val dataMap = HashMap<String, String>()
    for (entity in dataEntities) dataMap.putIfAbsent(entity.name, entity.dataBlockValue)

    val laneOf = LinkedHashMap<String, EmLane>()
    val next = HashMap<String, Int>()
    fun lane(kind: String, namespace: String?): EmLane {
      val group = groupOf(kind)
      val key = if (namespace == null) group else "$group $namespace"
      return laneOf.getOrPut(key) {
        val info = GROUPS[group]!!
        var idx = info.first
        if (namespace != null) {
          idx = next[group] ?: (info.first + 1)
          next[group] = idx + 1
        }
        EmLane(idx, if (namespace == null) info.label else info.prefix + namespace, group, namespace)
      }
    }

    val boxes = ArrayList<EmBox>(frames.size)
    val relations = ArrayList<EmRelation>()
    for (idx in frames.indices) {
      val frame = frames[idx]
      val parts = frame.entityIdentifier.split('.')
      val namespace = if (parts.size == 2) parts[0] else null
      val kind = KINDS_MAP[frame.modelEntityType] ?: "event"
      var text = frame.dataInlineValue?.let { blockText(it) }
      frame.dataReference?.let { ref ->
        val block = dataMap[ref]
        if (block != null) text = blockText(block)
      }
      val box = EmBox(
        id = frame.name,
        kind = kind,
        entity = frame.entityIdentifier,
        name = if (parts.size == 2) parts[1] else frame.entityIdentifier,
        namespace = namespace,
        reset = frame.isReset,
        lane = lane(kind, namespace),
        data = text,
        dataType = frame.dataType,
      )
      boxes.add(box)

      if (frame.sourceFrames.isNotEmpty()) {
        val wanted = frame.sourceFrames.toHashSet()
        for (source in boxes) {
          if (source.id in wanted) relations.add(EmRelation(source, box))
        }
      } else if (idx > 0 && !box.reset) {
        for (i in idx - 1 downTo 0) {
          if (boxes[i].lane !== box.lane) {
            relations.add(EmRelation(boxes[i], box))
            break
          }
        }
      }
    }

    val resolvedTitle = title?.let { TokenScanner.titleValue(it) }?.ifEmpty { null } ?: externalTitle
    val resolvedAccTitle = accTitle?.let { RE_LEAD_WS.matcher(TokenScanner.accTitleValue(it)).replaceAll("") }
    val resolvedAccDescr = accDescr?.let { RE_LINE_LEAD_WS.matcher(TokenScanner.accDescrValue(it)).replaceAll("\n") }

    return EventModelingModel(
      title = resolvedTitle,
      accTitle = resolvedAccTitle,
      accDescr = resolvedAccDescr,
      boxes = boxes,
      lanes = laneOf.values.sortedWith(compareBy { it.index }),
      relations = relations,
      notes = noteEntities.map { EmNote(it.sourceFrame, blockText(it.dataBlockValue), it.dataType) },
      specifications = gwtEntities.map { EmSpecification(it.sourceFrame, it.given, it.whenList, it.thenList) },
      entities = modelEntities,
    )
  }
}

internal object EventModelingDiagram : Diagram<EventModelingModel> {
  override val type = DiagramType.EVENTMODELING
  override val keepComments = true

  private val SERIES = mapOf(
    "command" to 0,
    "event" to 1,
    "readmodel" to 2,
    "processor" to 6,
  )

  private const val BOX_PAD_X = 12.0
  private const val BOX_PAD_Y = 10.0
  private const val BOX_MIN_WIDTH = 96.0
  private const val BOX_GAP = 16.0
  private const val STAGGER = 80.0
  private const val LANE_PAD = 12.0
  private const val LANE_GAP = 8.0
  private const val DATA_COLUMNS = 48
  private const val NOTE_COLUMNS = 80
  private const val CARD_GAP = 8.0
  private const val RAIL_GAP = 8.0
  private const val CARD_MIN = 120.0
  private const val ARROW_ROOM = 20.0

  private class Placed(
    val box: EmBox,
    val name: Label,
    val data: List<String>,
    var x: Double,
    var y: Double,
    val w: Double,
    val h: Double,
  )

  private class Band(
    val lane: EmLane,
    val label: Label,
    var right: Double,
    var y: Double,
    var h: Double,
  )

  private class VerticalPlaced(
    val y: Double,
    val h: Double,
    val w: Double,
    val index: Int,
    val lane: Double,
  )

  private fun hardWrap(text: String, columns: Int): List<String> {
    val out = ArrayList<String>()
    for (line in Entities.decodeEntities(text).split('\n')) {
      if (line.length <= columns) {
        out.add(line)
        continue
      }
      val chars = ArrayList<String>(line.length)
      var i = 0
      while (i < line.length) {
        val cp = line.codePointAt(i)
        val count = Character.charCount(cp)
        chars.add(line.substring(i, i + count))
        i += count
      }
      if (chars.size <= columns) {
        out.add(line)
        continue
      }
      var k = 0
      while (k < chars.size) {
        out.add(chars.subList(k, min(k + columns, chars.size)).joinToString(""))
        k += columns
      }
    }
    return out
  }

  private fun linesSvg(rows: List<String>, x: Double, y: Double, step: Double, attrs: String): String {
    val body = StringBuilder()
    for (i in rows.indices) {
      if (rows[i].isNotEmpty()) {
        body.append("<tspan x=\"${num(x)}\" y=\"${num(y + i * step)}\">${esc(rows[i])}</tspan>")
      }
    }
    return if (body.isEmpty()) "" else "<text$attrs xml:space=\"preserve\">$body</text>"
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): EventModelingModel = EventModelingParser.parseAndBuild(source, title)

  override fun render(model: EventModelingModel, config: Config, options: RenderOptions): Rendered =
    FitWidth.turnToFit(options) { down -> draw(model, options, down) }

  private fun draw(model: EventModelingModel, options: RenderOptions, down: Boolean): Rendered {
    if (down) return verticalEventModel(model, options)
    val size = options.fontSize ?: 16.0
    val nameSize = JsHelpers.jsRound(size * 0.875)
    val small = JsHelpers.jsRound(size * 0.8125)
    val mono = JsHelpers.jsRound(size * 0.75)
    val monoStep = JsHelpers.jsRound(mono * 1.4)
    val smallStep = JsHelpers.jsRound(small * 1.5)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0

    fun widest(rows: List<String>, fontSize: Double, style: Int): Double {
      var width = 0.0
      for (row in rows) width = max(width, measurer.width(row, fontSize, style))
      return width
    }

    val bands = LinkedHashMap<EmLane, Band>()
    var labelColumn = 0.0
    for (lane in model.lanes) {
      val label = LabelLayout.layoutLabel(lane.label, false, measurer, small, 4000.0, TextStyle.BOLD)
      labelColumn = max(labelColumn, label.width)
      bands[lane] = Band(lane, label, Double.NEGATIVE_INFINITY, 0.0, 0.0)
    }
    labelColumn += 2.0 * LANE_PAD

    val placed = ArrayList<Placed>(model.boxes.size)
    val byBox = HashMap<EmBox, Placed>(model.boxes.size)
    var previous: Placed? = null
    for (box in model.boxes) {
      val band = bands[box.lane]!!
      val name = LabelLayout.layoutLabel(box.name, false, measurer, nameSize, 4000.0, TextStyle.BOLD)
      val data = if (!box.data.isNullOrEmpty()) hardWrap(box.data, DATA_COLUMNS) else emptyList()
      val w = max(BOX_MIN_WIDTH, max(name.width, widest(data, mono, TextStyle.MONO)) + 2.0 * BOX_PAD_X)
      val h = 2.0 * BOX_PAD_Y + name.height + (if (data.isNotEmpty()) 6.0 + data.size * monoStep else 0.0)
      var x = 0.0
      if (previous != null) {
        val stagger = previous.x + max(previous.w / 2.0, previous.w - STAGGER)
        x = if (previous.box.lane === box.lane) band.right + BOX_GAP else max(stagger, band.right + BOX_GAP)
      }
      val item = Placed(box, name, data, x, 0.0, w, h)
      band.right = x + w
      band.h = max(band.h, h)
      placed.add(item)
      byBox[box] = item
      previous = item
    }

    var contentRight = 0.0
    for (item in placed) contentRight = max(contentRight, item.x + item.w)
    val laneWidth = labelColumn + contentRight + LANE_PAD

    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val left = pad
    val top = pad + titleHeight

    var y = top
    val lanes = StringBuilder()
    for (band in bands.values) {
      band.y = y
      band.h += 2.0 * LANE_PAD
      lanes.append(
        "<g class=\"pele-cluster pele-em-lane\" data-id=\"${escText(band.lane.label)}\">" +
          "<rect x=\"${num(left)}\" y=\"${num(y)}\" width=\"${num(laneWidth)}\" height=\"${num(band.h)}\" fill=\"var(--_s)\"${Theme.ROUNDED}/>" +
          labelSvg(band.label, left + LANE_PAD + band.label.width / 2.0, y + band.h / 2.0, " class=\"pele-cluster-label\" font-size=\"${JsHelpers.jsNumberString(small)}\" font-weight=\"var(--_hw)\" fill=\"var(--_m)\"") +
          "</g>",
      )
      y += band.h + LANE_GAP
    }
    var bottom = if (bands.isNotEmpty()) y - LANE_GAP else top

    val nodes = StringBuilder()
    for (item in placed) {
      val band = bands[item.box.lane]!!
      item.x += left + labelColumn
      item.y = band.y + (band.h - item.h) / 2.0
      val series = SERIES[item.box.kind]
      val frame = "x=\"${num(item.x)}\" y=\"${num(item.y)}\" width=\"${num(item.w)}\" height=\"${num(item.h)}\""
      val shape = if (series == null) {
        "<rect $frame fill=\"var(--_bg)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>"
      } else {
        val color = Theme.seriesColor(series)
        "<rect $frame fill=\"var(--_bg)\"${Theme.ROUNDED}/><rect $frame fill=\"$color\" fill-opacity=\"0.22\" stroke=\"$color\"${Theme.ROUNDED}/>"
      }
      val nameY = item.y + BOX_PAD_Y + item.name.height / 2.0
      val text =
        labelSvg(item.name, item.x + item.w / 2.0, nameY, " class=\"pele-label\" font-size=\"${JsHelpers.jsNumberString(nameSize)}\" font-weight=\"var(--_hw)\"") +
          linesSvg(
            item.data,
            item.x + BOX_PAD_X,
            item.y + BOX_PAD_Y + item.name.height + 6.0 + monoStep / 2.0 + mono * 0.35,
            monoStep,
            " class=\"pele-em-data\" font-family=\"${Theme.FONT_MONO}\" font-size=\"${JsHelpers.jsNumberString(mono)}\"",
          )
      val resetCls = if (item.box.reset) " pele-em-reset" else ""
      nodes.append("<g class=\"pele-node pele-em-${item.box.kind}$resetCls\" data-id=\"${escText(item.box.id)}\">$shape$text</g>")
    }

    val edges = StringBuilder()
    val trim = Edges.markerTrim("arrow_point")
    for (relation in model.relations) {
      val s = byBox[relation.source] ?: continue
      val t = byBox[relation.target] ?: continue
      if (s === t) continue
      val d: String
      val head: String
      if (s.box.lane === t.box.lane) {
        val forward = t.x >= s.x
        val sx = if (forward) s.x + s.w else s.x
        val tx = if (forward) t.x else t.x + t.w
        val sy = s.y + s.h / 2.0
        val ty = t.y + t.h / 2.0
        val dir = if (tx >= sx) 1.0 else -1.0
        d = "M${num(sx)},${num(sy)}L${num(tx - dir * trim)},${num(ty)}"
        head = Edges.marker("arrow_point", tx, ty, dir, 0.0, "var(--_l)")
      } else {
        val isDown = t.y > s.y
        val from = max(s.x, t.x)
        val to = min(s.x + s.w, t.x + t.w)
        fun inset(w: Double): Double = min(24.0, w / 4.0)
        val sx = when {
          to - from >= 16.0 -> (from + to) / 2.0
          t.x > s.x -> s.x + s.w - inset(s.w)
          else -> s.x + inset(s.w)
        }
        val tx = when {
          to - from >= 16.0 -> sx
          t.x > s.x -> t.x + inset(t.w)
          else -> t.x + t.w - inset(t.w)
        }
        val sy = if (isDown) s.y + s.h else s.y
        val ty = if (isDown) t.y else t.y + t.h
        val dir = if (isDown) 1.0 else -1.0
        val end = ty - dir * trim
        val mid = (sy + end) / 2.0
        d = if (sx == tx) {
          "M${num(sx)},${num(sy)}V${num(end)}"
        } else {
          "M${num(sx)},${num(sy)}C${num(sx)},${num(mid)} ${num(tx)},${num(mid)} ${num(tx)},${num(end)}"
        }
        head = Edges.marker("arrow_point", tx, ty, 0.0, dir, "var(--_l)")
      }
      edges.append("<g class=\"pele-edge\" data-id=\"${escText(relation.source.id)}-${escText(relation.target.id)}\"><path d=\"$d\" fill=\"none\" stroke=\"var(--_l)\"/>$head</g>")
    }

    val names = HashMap<String, String>()
    for (box in model.boxes) names[box.id] = box.name
    val cards = StringBuilder()
    var cardsRight = 0.0
    fun card(kind: String, heading: String, frame: String, rows: List<String>) {
      val suffix = names[frame]?.let { " $it" } ?: ""
      val head = LabelLayout.layoutLabel("$heading · $frame$suffix", false, measurer, small, 4000.0, TextStyle.BOLD)
      val w = max(head.width, widest(rows, small, 0)) + 2.0 * BOX_PAD_X
      val h = 2.0 * BOX_PAD_Y + head.height + rows.size * smallStep
      val cy = bottom + (if (cards.isEmpty() && bands.isEmpty()) 0.0 else CARD_GAP)
      cards.append(
        "<g class=\"pele-em-$kind\" data-id=\"${escText(frame)}\">" +
          "<rect x=\"${num(left)}\" y=\"${num(cy)}\" width=\"${num(w)}\" height=\"${num(h)}\" fill=\"var(--_bg)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>" +
          labelSvg(head, left + BOX_PAD_X + head.width / 2.0, cy + BOX_PAD_Y + head.height / 2.0, " font-size=\"${JsHelpers.jsNumberString(small)}\" font-weight=\"var(--_hw)\"") +
          linesSvg(rows, left + BOX_PAD_X, cy + BOX_PAD_Y + head.height + smallStep / 2.0 + small * 0.35, smallStep, " font-size=\"${JsHelpers.jsNumberString(small)}\"") +
          "</g>",
      )
      bottom = cy + h
      cardsRight = max(cardsRight, w)
    }

    for (note in model.notes) card("note", "Note", note.frame, hardWrap(note.text, NOTE_COLUMNS))
    for (spec in model.specifications) {
      val rows = ArrayList<String>()
      rows.add("Given  ${spec.given.joinToString(", ")}")
      if (spec.whenList.isNotEmpty()) rows.add("When  ${spec.whenList.joinToString(", ")}")
      rows.add("Then  ${spec.then.joinToString(", ")}")
      card("specification", "Given / When / Then", spec.frame, rows.flatMap { hardWrap(it, NOTE_COLUMNS) })
    }

    val width = max(max(if (bands.isNotEmpty()) laneWidth else 0.0, cardsRight), title.width)
    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val totalHeight = ceil(bottom + pad).toInt()
    val content =
      labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        lanes + edges + nodes + cards
    return Rendered(
      svg = Root.svgDocument("eventmodeling", totalWidth, totalHeight, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = totalWidth,
      height = totalHeight,
      links = ArrayList(),
    )
  }

  private fun verticalEventModel(model: EventModelingModel, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.875)
    val mono = JsHelpers.jsRound(size * 0.75)
    val pad = options.padding ?: 8.0
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val room = max(160.0, (options.maxWidth ?: 320.0) - 2.0 * pad)

    val order = HashMap<EmBox, Int>(model.boxes.size)
    model.boxes.forEachIndexed { idx, box -> order[box] = idx }
    val runs = LinkedHashMap<EmBox, IntArray>()
    val passed = HashSet<EmBox>()
    for (relation in model.relations) {
      val s = order[relation.source] ?: continue
      val t = order[relation.target] ?: continue
      if (s == t) continue
      if (abs(s - t) < 2) {
        passed.add(model.boxes[max(s, t)])
        continue
      }
      val run = runs[relation.target]
      if (run != null) {
        run[0] = min(run[0], s)
        run[1] = max(run[1], s)
      } else {
        runs[relation.target] = intArrayOf(min(s, t), max(s, t))
      }
    }

    val railOf = HashMap<EmBox, Int>()
    val railEnds = ArrayList<Int>()
    for ((target, range) in runs.entries.sortedWith(compareBy { it.value[0] })) {
      val from = range[0]
      val to = range[1]
      var rail = railEnds.indexOfFirst { it < from }
      if (rail < 0) {
        rail = railEnds.size
        railEnds.add(to)
      } else {
        railEnds[rail] = to
      }
      railOf[target] = rail
    }

    val gutter = 24.0 + RAIL_GAP * max(0, railEnds.size - 1)
    val cardWidth = max(CARD_MIN, room - gutter)
    val textRoom = cardWidth - 2.0 * BOX_PAD_X
    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, room, TextStyle.BOLD)
    var y = pad + (if (title.height > 0.0) title.height + 12.0 else 0.0)
    var bottom = pad + title.height
    var width = max(title.width, cardWidth + gutter)
    val nodes = StringBuilder()
    val edges = StringBuilder()
    val cards = StringBuilder()
    val placed = HashMap<EmBox, VerticalPlaced>()
    fun text(raw: String, fontSize: Double, style: Int = 0): Label =
      LiteralLabel.literalLabel(Entities.decodeEntities(raw), measurer, fontSize, textRoom, style)

    model.boxes.forEachIndexed { index, box ->
      val laneRoom = if (box in passed) textRoom - ARROW_ROOM else textRoom
      val lane = LiteralLabel.breakLabel(
        LabelLayout.layoutLabel(box.lane.label, false, measurer, small, laneRoom, TextStyle.BOLD),
        measurer,
        laneRoom,
      )
      val name = LabelLayout.layoutLabel(box.name, false, measurer, small, textRoom - 36.0, TextStyle.BOLD)
      val data = if (!box.data.isNullOrEmpty()) text(box.data, mono, TextStyle.MONO) else null
      val w = max(
        max(cardWidth, lane.width + 2.0 * BOX_PAD_X),
        max(name.width + 2.0 * BOX_PAD_X + 36.0, (data?.width ?: 0.0) + 2.0 * BOX_PAD_X),
      )
      val headH = lane.height + 12.0
      val h = 2.0 * BOX_PAD_Y + name.height + (if (data != null) data.height + 6.0 else 0.0)
      val series = SERIES[box.kind]
      val cy = y + headH
      val frame = "x=\"${num(pad)}\" y=\"${num(cy)}\" width=\"${num(w)}\" height=\"${num(h)}\""
      val seriesRect = if (series == null) {
        ""
      } else {
        val color = Theme.seriesColor(series)
        "<rect $frame fill=\"$color\" fill-opacity=\"0.22\" stroke=\"$color\"${Theme.ROUNDED}/>"
      }
      val dataLines = if (data != null) {
        linesSvg(
          data.lines.map { line -> line.joinToString("") { it.text } },
          pad + BOX_PAD_X,
          cy + BOX_PAD_Y + name.height + 6.0 + data.lineHeight / 2.0 + mono * 0.35,
          data.lineHeight,
          " class=\"pele-em-data\" font-family=\"${Theme.FONT_MONO}\" font-size=\"${JsHelpers.jsNumberString(mono)}\"",
        )
      } else {
        ""
      }
      val resetCls = if (box.reset) " pele-em-reset" else ""
      nodes.append(
        "<g class=\"pele-cluster pele-em-lane\" data-id=\"${escText(box.lane.label)}\">" +
          LiteralLabel.leftLabelSvg(lane, pad + BOX_PAD_X, y, " class=\"pele-cluster-label\" font-size=\"${JsHelpers.jsNumberString(small)}\" font-weight=\"var(--_hw)\" fill=\"var(--_m)\"") +
          "<g class=\"pele-node pele-em-${box.kind}$resetCls\" data-id=\"${escText(box.id)}\"><rect $frame fill=\"var(--_bg)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>" +
          seriesRect +
          labelSvg(name, pad + BOX_PAD_X + name.width / 2.0, cy + BOX_PAD_Y + name.height / 2.0, " class=\"pele-label\" font-size=\"${JsHelpers.jsNumberString(small)}\" font-weight=\"var(--_hw)\"") +
          "<text class=\"pele-em-frame\" x=\"${num(pad + w - BOX_PAD_X)}\" y=\"${num(cy + BOX_PAD_Y + small)}\" text-anchor=\"end\" font-size=\"${JsHelpers.jsNumberString(mono)}\" fill=\"var(--_m)\">${esc(box.id)}</text>" +
          dataLines +
          "</g></g>",
      )
      placed[box] = VerticalPlaced(cy, h, w, index, lane.width)
      width = max(width, w + gutter)
      bottom = cy + h
      y = bottom + 28.0
    }

    for (relation in model.relations) {
      val s = placed[relation.source] ?: continue
      val t = placed[relation.target] ?: continue
      if (s === t) continue
      val isDown = t.y > s.y
      val dir = if (isDown) 1.0 else -1.0
      val sy = if (isDown) s.y + s.h else s.y
      val ty = if (isDown) t.y else t.y + t.h
      val d: String
      val head: String
      if (abs(s.index - t.index) == 1) {
        val cx = pad + max(min(s.w, t.w) / 2.0, BOX_PAD_X + (if (isDown) t else s).lane + 16.0)
        d = "M${num(cx)},${num(sy)}V${num(ty - dir * Edges.markerTrim("arrow_point"))}"
        head = Edges.marker("arrow_point", cx, ty, 0.0, dir, "var(--_l)")
      } else {
        val rail = pad + width - gutter + 12.0 + RAIL_GAP * (railOf[relation.target] ?: 0)
        val from = s.y + s.h / 2.0 - 5.0
        val to = t.y + t.h / 2.0 + 5.0
        d = "M${num(pad + s.w)},${num(from)}H${num(rail)}V${num(to)}H${num(pad + t.w + Edges.markerTrim("arrow_point"))}"
        head = Edges.marker("arrow_point", pad + t.w, to, -1.0, 0.0, "var(--_l)")
      }
      edges.append("<g class=\"pele-edge\" data-id=\"${escText(relation.source.id)}-${escText(relation.target.id)}\"><path d=\"$d\" fill=\"none\" stroke=\"var(--_l)\"/>$head</g>")
    }

    val names = HashMap<String, String>()
    for (box in model.boxes) names[box.id] = box.name
    fun card(kind: String, heading: String, frame: String, raw: String) {
      val suffix = names[frame]?.let { " $it" } ?: ""
      val head = LabelLayout.layoutLabel("$heading · $frame$suffix", false, measurer, small, textRoom, TextStyle.BOLD)
      val body = text(raw, small)
      val w = max(cardWidth, max(head.width + 2.0 * BOX_PAD_X, body.width + 2.0 * BOX_PAD_X))
      val h = 2.0 * BOX_PAD_Y + head.height + body.height
      cards.append(
        "<g class=\"pele-em-$kind\" data-id=\"${escText(frame)}\"><rect x=\"${num(pad)}\" y=\"${num(y)}\" width=\"${num(w)}\" height=\"${num(h)}\" fill=\"var(--_bg)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>" +
          labelSvg(head, pad + BOX_PAD_X + head.width / 2.0, y + BOX_PAD_Y + head.height / 2.0, " font-size=\"${JsHelpers.jsNumberString(small)}\" font-weight=\"var(--_hw)\"") +
          linesSvg(
            body.lines.map { line -> line.joinToString("") { it.text } },
            pad + BOX_PAD_X,
            y + BOX_PAD_Y + head.height + body.lineHeight / 2.0 + small * 0.35,
            body.lineHeight,
            " font-size=\"${JsHelpers.jsNumberString(small)}\"",
          ) +
          "</g>",
      )
      bottom = y + h
      y = bottom + CARD_GAP
      width = max(width, w)
    }

    for (note in model.notes) card("note", "Note", note.frame, note.text)
    for (spec in model.specifications) {
      val rows = ArrayList<String>()
      rows.add("Given  ${spec.given.joinToString(", ")}")
      if (spec.whenList.isNotEmpty()) rows.add("When  ${spec.whenList.joinToString(", ")}")
      rows.add("Then  ${spec.then.joinToString(", ")}")
      card("specification", "Given / When / Then", spec.frame, rows.joinToString("\n"))
    }

    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val height = ceil(bottom + pad).toInt()
    val content = labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
      edges + nodes + cards
    return Rendered(
      svg = Root.svgDocument("eventmodeling", totalWidth, height, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = totalWidth,
      height = height,
      links = ArrayList(),
    )
  }
}

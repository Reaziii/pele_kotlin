package io.pele.diagrams.railroad

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.JS_WS_CLASS
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Entities
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.util.IdentityHashMap
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal class RailroadDb {
  var notation: Notation = Notation.RAILROAD
  var title: String? = null
  var accTitle: String? = null
    private set
  var accDescr: String? = null
  val rules = ArrayList<RailroadRule>()
  private val byName = HashMap<String, RailroadRule>()

  fun setAccTitle(text: String) {
    accTitle = RE_LEAD_WS.matcher(text).replaceAll("")
  }

  fun setAccDescription(text: String) {
    accDescr = RE_NL_WS.matcher(text).replaceAll("\n")
  }

  fun addRule(rule: RailroadRule) {
    rules.add(rule)
    byName[rule.name] = rule
  }

  fun getRule(name: String): RailroadRule? = byName[name]

  companion object {
    private val RE_LEAD_WS = Pattern.compile("^$JS_WS_CLASS+")
    private val RE_NL_WS = Pattern.compile("\\n$JS_WS_CLASS+")
  }
}

internal object RailroadDiagram : Diagram<RailroadDb> {
  override val type = DiagramType.RAILROAD

  private val RE_KEYWORD = Pattern.compile("^$JS_WS_CLASS*railroad-(ebnf-|abnf-|peg-)?beta", Pattern.CASE_INSENSITIVE)
  private val RE_CONTROL = Pattern.compile("[\\n\\r\\t]")
  private val RE_SPACES_ONLY = Pattern.compile("^ +$")

  private const val LEAD = 12.0
  private const val HEAD_GAP = 6.0
  private const val RULE_GAP = 18.0
  private const val COUNT_SIZE = 12.0
  private const val ARROW = 7.0

  private enum class Kind {
    TERMINAL,
    NONTERMINAL,
    SPECIAL,
    SEQUENCE,
    CHOICE,
    BYPASS,
    LOOP,
    FOLDED,
  }

  private class Box(
    val kind: Kind,
    val width: Double,
    val up: Double,
    val down: Double,
    val kids: List<Box> = emptyList(),
    val text: String = "",
    val id: String = "",
    val reach: Double = 0.0,
  )

  private class Metrics(
    val measurer: TextMeasurer,
    val size: Double,
    val padding: Double,
    val height: Double,
    val gap: Double,
    val sep: Double,
    val arc: Double,
  )

  fun notationOf(source: String): Notation? {
    val m = RE_KEYWORD.matcher(source)
    if (!m.find()) return null
    return when (m.group(1)?.lowercase()) {
      "ebnf-" -> Notation.EBNF
      "abnf-" -> Notation.ABNF
      "peg-" -> Notation.PEG
      else -> Notation.RAILROAD
    }
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: io.pele.types.ParseLimits,
  ): RailroadDb {
    val notation = notationOf(source)
      ?: throw PeleError("No railroad diagram keyword found.", PeleErrorCode.SYNTAX, PeleErrorInfo(type = "railroad"))
    val db = RailroadDb()
    if (!title.isNullOrEmpty()) db.title = title
    val ast = RailroadCommon.parseByNotation(source, notation)
    db.notation = notation
    if (!ast.accDescr.isNullOrEmpty()) db.setAccDescription(ast.accDescr!!)
    if (!ast.accTitle.isNullOrEmpty()) db.setAccTitle(ast.accTitle!!)
    if (!ast.title.isNullOrEmpty()) db.title = ast.title
    for (rule in ast.rules) db.addRule(rule)
    return db
  }

  @Suppress("UNCHECKED_CAST")
  private fun option(config: Config, key: String, fallback: Double, max: Double): Double {
    val section = config["railroad"] as? Map<String, Any?> ?: return fallback
    val value = section[key] as? Number ?: return fallback
    val d = value.toDouble()
    return if (!d.isNaN() && d >= 0.0) min(d, max) else fallback
  }

  private fun shown(text: String): String {
    val s = if (text.contains("¶ß")) Entities.decodeEntities(text.replace("&", "&amp;")) else text
    if (s.indexOf('\n') < 0 && s.indexOf('\r') < 0 && s.indexOf('\t') < 0) return s
    val m = RE_CONTROL.matcher(s)
    val sb = StringBuilder()
    var last = 0
    while (m.find()) {
      sb.append(s, last, m.start())
      sb.append(
        when (s[m.start()]) {
          '\n' -> "\\n"
          '\r' -> "\\r"
          else -> "\\t"
        },
      )
      last = m.end()
    }
    sb.append(s, last, s.length)
    return sb.toString()
  }

  private fun <T> reverseTail(list: MutableList<T>, from: Int) {
    var i = from
    var j = list.size - 1
    while (i < j) {
      val held = list[i]
      list[i] = list[j]
      list[j] = held
      i++
      j--
    }
  }

  private fun even(value: Double): Double = ceil(value / 2.0) * 2.0

  private fun leaf(kind: Kind, text: String, id: String, style: Int, m: Metrics): Box {
    val half = m.height / 2.0
    val width = max(even(m.measurer.width(text, m.size, style) + 2.0 * m.padding), m.height)
    return Box(kind, width, half, half, emptyList(), text, id, 0.0)
  }

  private fun countLabel(min: Int, max: Double): String {
    if (max == Double.POSITIVE_INFINITY && min <= 1) return ""
    fun text(v: Int) = v.toString()
    fun textD(v: Double) = if (v.isFinite()) JsHelpers.jsNumberString(v) else "∞"
    if (max.isFinite() && min.toDouble() == max) return "${text(min)}×"
    if (max == Double.POSITIVE_INFINITY) return "≥${text(min)}×"
    return if (min == 0) "≤${textD(max)}×" else "${text(min)}–${textD(max)}×"
  }

  private fun below(offset: Double, above: Box, branch: Box, m: Metrics): Double =
    max(offset + above.down + m.sep + branch.up, 2.0 * m.arc)

  private fun bypass(kid: Box, m: Metrics): Box {
    val reach = max(kid.up + m.sep, 2.0 * m.arc)
    return Box(Kind.BYPASS, kid.width + 4.0 * m.arc, reach, kid.down, listOf(kid), "", "", reach)
  }

  private fun measure(root: RailroadNode, m: Metrics, room: Double = Double.POSITIVE_INFINITY): Box {
    val budgets = IdentityHashMap<RailroadNode, Double>()
    if (room != Double.POSITIVE_INFINITY) {
      val pendingNodes = ArrayList<RailroadNode>()
      val pendingWidths = ArrayList<Double>()
      pendingNodes.add(root)
      pendingWidths.add(room)
      var i = 0
      while (i < pendingNodes.size) {
        val node = pendingNodes[i]
        val width = pendingWidths[i]
        budgets[node] = width
        val around = when (node) {
          is RailroadNode.Choice, is RailroadNode.Optional -> 4.0 * m.arc
          is RailroadNode.Repetition -> (if (node.min == 0) 6.0 else 2.0) * m.arc
          is RailroadNode.Sequence -> 6.0 * m.arc
          else -> 0.0
        }
        val nextW = max(40.0, width - around)
        for (child in RailroadCommon.childrenOf(node)) {
          pendingNodes.add(child)
          pendingWidths.add(nextW)
        }
        i++
      }
    }
    return RailroadCommon.fold<RailroadNode, Box>(root, RailroadCommon::childrenOf) { node, kids ->
      val nodeRoom = budgets[node] ?: Double.POSITIVE_INFINITY
      when (node) {
        is RailroadNode.Terminal -> {
          val text = shown(node.value)
          val display = if (RE_SPACES_ONLY.matcher(text).matches()) "␣".repeat(text.length) else text
          leaf(Kind.TERMINAL, display, "", TextStyle.MONO, m)
        }
        is RailroadNode.NonTerminal -> leaf(Kind.NONTERMINAL, shown(node.name), node.name, 0, m)
        is RailroadNode.Special -> leaf(Kind.SPECIAL, "? ${shown(node.text)} ?", "", TextStyle.ITALIC, m)
        is RailroadNode.Sequence -> {
          var width = max(0, kids.size - 1) * m.gap
          var up = 0.0
          var down = 0.0
          for (kid in kids) {
            width += kid.width
            up = max(up, kid.up)
            down = max(down, kid.down)
          }
          val seq = Box(Kind.SEQUENCE, width, up, down, kids)
          if (width <= nodeRoom || kids.size < 2) {
            seq
          } else {
            val rows = ArrayList<Box>()
            var row = ArrayList<Box>()
            var rowW = 0.0
            fun flush() {
              var rUp = 0.0
              var rDown = 0.0
              for (kid in row) {
                rUp = max(rUp, kid.up)
                rDown = max(rDown, kid.down)
              }
              rows.add(Box(Kind.SEQUENCE, rowW, rUp, rDown, row))
              row = ArrayList()
              rowW = 0.0
            }
            val limit = max(40.0, nodeRoom - 6.0 * m.arc)
            for (kid in kids) {
              if (row.isNotEmpty() && rowW + m.gap + kid.width > limit) flush()
              rowW += (if (row.isNotEmpty()) m.gap else 0.0) + kid.width
              row.add(kid)
            }
            flush()
            if (rows.size < 2) {
              seq
            } else {
              var foldedWidth = 0.0
              var offset = 0.0
              for (i in rows.indices) {
                foldedWidth = max(foldedWidth, rows[i].width)
                if (i > 0) offset += rows[i - 1].down + max(m.sep, 2.0 * m.arc) + rows[i].up
              }
              Box(Kind.FOLDED, foldedWidth + 6.0 * m.arc, rows[0].up, offset + rows.last().down, rows)
            }
          }
        }
        is RailroadNode.Choice -> {
          var inner = 0.0
          var offset = 0.0
          for (i in kids.indices) {
            inner = max(inner, kids[i].width)
            if (i > 0) offset = below(offset, kids[i - 1], kids[i], m)
          }
          val last = kids.lastOrNull()
          Box(
            kind = Kind.CHOICE,
            width = inner + 4.0 * m.arc,
            up = if (kids.isNotEmpty()) kids[0].up else 0.0,
            down = if (last != null) offset + last.down else 0.0,
            kids = kids,
          )
        }
        is RailroadNode.Optional -> bypass(kids[0], m)
        is RailroadNode.Repetition -> {
          val min = node.min
          val maxVal = node.max
          val kid = kids[0]
          if (min == 1 && maxVal == 1.0) {
            kid
          } else {
            val text = countLabel(min, maxVal)
            val reach = max(kid.down + m.sep, 2.0 * m.arc)
            val labelW = if (text.isEmpty()) 0.0 else even(m.measurer.width(text, COUNT_SIZE, 0))
            val loop = Box(
              kind = Kind.LOOP,
              width = max(kid.width, labelW) + 2.0 * m.arc,
              up = kid.up,
              down = reach + (if (text.isEmpty()) ARROW / 2.0 + 1.0 else COUNT_SIZE + 6.0),
              kids = listOf(kid),
              text = text,
              reach = reach,
            )
            if (min == 0) bypass(loop, m) else loop
          }
        }
      }
    }
  }

  override fun render(model: RailroadDb, config: Config, options: RenderOptions): Rendered =
    FitWidth.tighten(options) { tight -> draw(model, config, options, tight) }

  private fun draw(model: RailroadDb, config: Config, options: RenderOptions, tight: Boolean): Rendered {
    val base = options.fontSize ?: 16.0
    val fontSize = option(config, "fontSize", 0.0, 200.0)
    val size = if (fontSize != 0.0) fontSize else JsHelpers.jsRound(base * 0.875)
    val headSize = if (fontSize != 0.0) fontSize else base
    val padding = option(config, "padding", -1.0, 200.0)
    val lineHeight = JsHelpers.jsRound(size * 1.5)
    val m = Metrics(
      measurer = options.measurer ?: PeleMetricsMeasurer,
      size = size,
      padding = if (padding < 0.0) 12.0 else padding,
      height = even(lineHeight + (if (padding < 0.0) 9.0 else 2.0 * padding)),
      gap = min(option(config, "horizontalSeparation", 16.0, 500.0), if (tight) 12.0 else Double.POSITIVE_INFINITY),
      sep = option(config, "verticalSeparation", 10.0, 500.0),
      arc = min(option(config, "arcRadius", 10.0, 200.0), if (tight) 6.0 else Double.POSITIVE_INFINITY),
    )
    val section = config["railroad"] as? Map<*, *>
    val radius = if (section?.get("showMarkers") == false) 0.0 else option(config, "markerRadius", 4.0, 50.0)
    val strokeWidth = option(config, "strokeWidth", 0.0, 20.0)
    val stroke = if (strokeWidth > 0.0) " stroke-width=\"${num(strokeWidth)}\"" else ""
    val pad = options.padding ?: 8.0
    val arc = m.arc
    val aStr = num(arc)
    fun turn(sweep: Int, dx: String, dy: String): String = "a$aStr,$aStr 0 0 $sweep $dx$aStr,$dy$aStr"
    val eastToSouth = turn(1, "", "")
    val southToEast = turn(0, "", "")
    val eastToNorth = turn(0, "", "-")
    val northToEast = turn(1, "", "-")
    val loopDown = turn(0, "-", "")
    val loopUp = turn(0, "-", "-")
    val title = LabelLayout.layoutLabel(
      model.title,
      false,
      m.measurer,
      base,
      if (tight) FitWidth.titleRoom(options) else 4000.0,
      TextStyle.BOLD,
    )
    val titleHeight = if (title.height > 0.0) title.height + 16.0 else 0.0
    val headHeight = JsHelpers.jsRound(headSize * 1.5)
    val textShift = size * 0.35
    val boxTop = m.height / 2.0
    val track = StringBuilder()
    val arrows = StringBuilder()
    val nodes = StringBuilder()

    fun line(x1: Double, y: Double, x2: Double) {
      if (x2 > x1) track.append('M').append(num(x1)).append(',').append(num(y)).append('H').append(num(x2))
    }

    fun place(root: Box, left: Double, baseline: Double) {
      val boxes = ArrayList<Box>()
      val at = ArrayList<Double>()
      boxes.add(root)
      at.add(left)
      at.add(baseline)
      while (boxes.isNotEmpty()) {
        val box = boxes.removeAt(boxes.size - 1)
        val y = at.removeAt(at.size - 1)
        val x = at.removeAt(at.size - 1)
        val kids = box.kids
        val right = x + box.width
        when (box.kind) {
          Kind.SEQUENCE -> {
            var kx = right
            for (i in kids.size - 1 downTo 0) {
              kx -= kids[i].width
              boxes.add(kids[i])
              at.add(kx)
              at.add(y)
              if (i > 0) line(kx - m.gap, y, kx)
              kx -= m.gap
            }
          }
          Kind.FOLDED -> {
            val start = x + 2.0 * arc
            val from = boxes.size
            var offset = 0.0
            line(x, y, start)
            for (i in kids.indices) {
              val kid = kids[i]
              val ky = y + offset
              boxes.add(kid)
              at.add(ky)
              at.add(start)
              if (i + 1 < kids.size) {
                val next = kids[i + 1]
                val nextOffset = offset + kid.down + max(m.sep, 2.0 * arc) + next.up
                val mid = y + offset + kid.down + max(m.sep, 2.0 * arc) / 2.0
                track.append("M${num(start + kid.width)},${num(ky)}H${num(right - 2.0 * arc)}V${num(mid)}H${num(x + arc)}V${num(y + nextOffset)}H${num(start)}")
                arrows.append("M${num(start - ARROW)},${num(y + nextOffset - ARROW / 2.0)}l${num(ARROW)},${num(ARROW / 2.0)}l${num(-ARROW)},${num(ARROW / 2.0)}z")
                offset = nextOffset
              } else {
                track.append("M${num(start + kid.width)},${num(ky)}H${num(right - arc)}V${num(y)}H${num(right)}")
              }
            }
            reverseTail(boxes, from)
            reverseTail(at, 2 * from)
          }
          Kind.CHOICE -> {
            val inner = box.width - 4.0 * arc
            val railIn = x + arc
            val railOut = right - arc
            val from = boxes.size
            var offset = 0.0
            for (i in kids.indices) {
              val kid = kids[i]
              if (i > 0) offset = below(offset, kids[i - 1], kid, m)
              val ky = y + offset
              val kx = x + 2.0 * arc + (inner - kid.width) / 2.0
              val last = i == kids.size - 1
              if (i == 0) {
                line(x, y, kx)
                line(kx + kid.width, y, right)
              } else {
                track.append(
                  if (last) "M${num(x)},${num(y)}${eastToSouth}V${num(ky - arc)}" else "M${num(railIn)},${num(ky - arc)}",
                )
                  .append(southToEast)
                if (kx > railIn + arc) track.append("H${num(kx)}")
                track.append("M${num(kx + kid.width)},${num(ky)}")
                if (kx > railIn + arc) track.append("H${num(railOut - arc)}")
                track.append(eastToNorth)
                if (last) track.append("V${num(y + arc)}$northToEast")
              }
              boxes.add(kid)
              at.add(ky)
              at.add(kx)
            }
            reverseTail(boxes, from)
            reverseTail(at, 2 * from)
          }
          Kind.BYPASS -> {
            val kid = kids[0]
            val kx = x + 2.0 * arc
            line(x, y, kx)
            line(kx + kid.width, y, right)
            track.append("M${num(x)},${num(y)}${eastToNorth}V${num(y - box.reach + arc)}${northToEast}H${num(right - 2.0 * arc)}${eastToSouth}V${num(y - arc)}$southToEast")
            boxes.add(kid)
            at.add(kx)
            at.add(y)
          }
          Kind.LOOP -> {
            val kid = kids[0]
            val kx = x + (box.width - kid.width) / 2.0
            val loopY = y + box.reach
            val middle = x + box.width / 2.0
            line(x, y, kx)
            line(kx + kid.width, y, right)
            track.append("M${num(x + arc)},${num(y)}${loopDown}V${num(loopY - arc)}${southToEast}H${num(right - arc)}${eastToNorth}V${num(y + arc)}$loopUp")
            arrows.append("M${num(middle - ARROW / 2.0)},${num(loopY)}l${num(ARROW)},${num(-ARROW / 2.0)}v${num(ARROW)}z")
            if (box.text.isNotEmpty()) {
              nodes.append("<text class=\"pele-edge-label pele-count\" x=\"${num(middle)}\" y=\"${num(loopY + COUNT_SIZE + 3.0)}\" font-size=\"${COUNT_SIZE.toInt()}\" fill=\"var(--_m)\">${esc(box.text)}</text>")
            }
            boxes.add(kid)
            at.add(kx)
            at.add(y)
          }
          Kind.TERMINAL, Kind.NONTERMINAL, Kind.SPECIAL -> {
            val text = box.text
            val space = if (text.startsWith(' ') || text.endsWith(' ') || text.contains("  ")) " xml:space=\"preserve\"" else ""
            val shape = "<rect x=\"${num(x)}\" y=\"${num(y - boxTop)}\" width=\"${num(box.width)}\" height=\"${num(m.height)}\""
            val label = "<text x=\"${num(x + box.width / 2.0)}\" y=\"${num(y + textShift)}\"$space"
            when (box.kind) {
              Kind.TERMINAL ->
                nodes.append("<g class=\"pele-node pele-terminal\">$shape rx=\"${num(boxTop)}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"$stroke/>$label font-family=\"${Theme.FONT_MONO}\">${esc(text)}</text></g>")
              Kind.NONTERMINAL ->
                nodes.append("<g class=\"pele-node pele-nonterminal\" data-id=\"${escText(box.id)}\">$shape fill=\"var(--_bg)\" stroke=\"var(--_b)\"$stroke${Theme.ROUNDED}/>$label>${esc(text)}</text></g>")
              else ->
                nodes.append(
                  "<g class=\"pele-node pele-special\">$shape fill=\"var(--_bg)\" stroke=\"var(--_b)\" stroke-dasharray=\"4 3\"$stroke${Theme.ROUNDED}/>" +
                    "$label font-style=\"italic\"><tspan fill=\"var(--_m)\">? </tspan>${esc(text.substring(2, text.length - 2))}<tspan fill=\"var(--_m)\"> ?</tspan></text></g>",
                )
            }
          }
        }
      }
    }

    val rules = StringBuilder()
    var width = title.width
    var top = pad + titleHeight
    var bottom = pad + title.height
    for (rule in model.rules) {
      val room = if (tight) max(80.0, (options.maxWidth ?: 320.0) - 2.0 * pad - 4.0 * radius - 2.0 * LEAD - 1.0) else Double.POSITIVE_INFINITY
      val box = measure(rule.definition, m, room)
      val name = shown(rule.name)
      val baseline = top + headHeight + HEAD_GAP + box.up
      val start = pad + 2.0 * radius
      val left = start + LEAD
      val end = left + box.width + LEAD
      track.setLength(0)
      arrows.setLength(0)
      nodes.setLength(0)
      line(start, baseline, left)
      line(left + box.width, baseline, end)
      place(box, left, baseline)
      val markers = if (radius > 0.0) {
        "<circle class=\"pele-marker pele-start\" cx=\"${num(pad + radius)}\" cy=\"${num(baseline)}\" r=\"${num(radius)}\" fill=\"var(--_l)\"/>" +
          "<circle class=\"pele-marker pele-end\" cx=\"${num(end + radius)}\" cy=\"${num(baseline)}\" r=\"${num(radius)}\" fill=\"var(--_l)\"/>"
      } else {
        ""
      }
      rules.append("<g class=\"pele-rule\" data-id=\"${escText(rule.name)}\">")
        .append("<text class=\"pele-rule-name\" x=\"${num(pad)}\" y=\"${num(top + headHeight / 2.0 + headSize * 0.35)}\" font-size=\"${num(headSize)}\" font-weight=\"var(--_hw)\" text-anchor=\"start\">${esc(name)}</text>")
        .append("<path class=\"pele-edge pele-track\" d=\"$track\" fill=\"none\" stroke=\"var(--_l)\"$stroke/>")
      if (arrows.isNotEmpty()) rules.append("<path class=\"pele-marker\" d=\"$arrows\" fill=\"var(--_l)\"/>")
      rules.append(markers).append(nodes).append("</g>")
      width = maxOf(width, end + 2.0 * radius - pad, m.measurer.width(name, headSize, TextStyle.BOLD))
      bottom = baseline + box.down
      top = bottom + m.sep + RULE_GAP
    }
    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val totalHeight = ceil(bottom + pad).toInt()
    val content = StringBuilder()
      .append(labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\""))
    if (rules.isNotEmpty()) {
      content.append("<g class=\"pele-rules\" transform=\"translate(0.5,0.5)\" font-size=\"${num(size)}\" text-anchor=\"middle\">$rules</g>")
    }
    return Rendered(
      svg = Root.svgDocument("railroad", totalWidth, totalHeight, base, options, Accessible(model.accTitle, model.accDescr), content.toString()),
      width = totalWidth,
      height = totalHeight,
      links = mutableListOf(),
    )
  }
}

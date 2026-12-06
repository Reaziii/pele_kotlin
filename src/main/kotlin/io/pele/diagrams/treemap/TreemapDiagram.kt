package io.pele.diagrams.treemap

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitText
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.svg.Accessible
import io.pele.svg.Ink
import io.pele.svg.PaletteContext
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
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

private object TreemapTokens {
  const val ACC_DESCR = 0
  const val ACC_TITLE = 1
  const val TITLE = 2
  const val KEYWORD = 3
  const val CLASS_DEF = 4
  const val STYLE_SEPARATOR = 5
  const val SEPARATOR = 6
  const val COMMA = 7
  const val INDENTATION = 8
  const val WHITESPACE = 9
  const val COMMENT = 10
  const val NEWLINE = 11
  const val ID = 12
  const val NUMBER = 13
  const val STRING = 14

  val TOKENS: List<TokenType> = listOf(
    TokenScanner.ACC_DESCR,
    TokenScanner.ACC_TITLE,
    TokenScanner.titleBefore("\\w"),
    TokenType("TREEMAP_KEYWORD", pattern = Pattern.compile("treemap-beta|treemap"), first = "t"),
    TokenType(
      "CLASS_DEF",
      pattern = Pattern.compile("classDef\\s+([a-zA-Z_][a-zA-Z0-9_]+)(?:\\s+([^;\\r\\n]*))?(?:;)?"),
      first = "c",
    ),
    TokenType("STYLE_SEPARATOR", literal = ":::", first = ":"),
    TokenType("SEPARATOR", literal = ":", first = ":"),
    TokenType("COMMA", literal = ",", first = ","),
    TokenType("INDENTATION", pattern = Pattern.compile("[ \\t]+"), first = " \t"),
    TokenType("WS", pattern = Pattern.compile("[ \\t]+"), hidden = true, first = " \t"),
    TokenType("ML_COMMENT", pattern = Pattern.compile("%%[^\\n]*"), hidden = true, first = "%"),
    TokenType("NL", pattern = Pattern.compile("\\r?\\n"), hidden = true, first = "\r\n"),
    TokenType("ID2", pattern = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*")),
    TokenType("NUMBER2", pattern = Pattern.compile("[0-9_.,]+"), first = "0123456789_.,"),
    TokenType("STRING2", pattern = Pattern.compile("\"[^\"]*\"|'[^']*'"), first = "\"'"),
  )
}

private sealed interface TreemapItemAst {
  val name: String
  var classSelector: String?
}

private class SectionAst(
  override val name: String,
  override var classSelector: String? = null,
) : TreemapItemAst

private class LeafAst(
  override val name: String,
  val value: Double,
  override var classSelector: String? = null,
) : TreemapItemAst

private sealed interface TreemapRowAst

private class NodeRowAst(
  val indent: Int? = null,
  val item: TreemapItemAst,
) : TreemapRowAst

private class ClassDefAst(
  val className: String,
  val styleText: String? = null,
) : TreemapRowAst

private class TreemapAst(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  val rows: MutableList<TreemapRowAst> = ArrayList(),
)

private object TreemapParser {
  private val RE_CLASS_DEF = Pattern.compile("classDef\\s+([A-Z_a-z]\\w+)(?:\\s+([^\\n\\r;]*))?;?")

  fun parse(src: String): TreemapAst {
    val r = Reader(TokenScanner.tokenize(src, TreemapTokens.TOKENS, "treemap"), TreemapTokens.TOKENS, "treemap")
    val kinds = r.kinds
    val ast = TreemapAst()

    fun classSelector(): String? = if (r.accept(TreemapTokens.STYLE_SEPARATOR)) r.expect(TreemapTokens.ID) else null

    r.expect(TreemapTokens.KEYWORD)
    while (r.kind != -1) {
      val kind = r.kind
      if (kind == TreemapTokens.ACC_DESCR) {
        ast.accDescr = TokenScanner.accDescrValue(r.take())
        continue
      }
      if (kind == TreemapTokens.ACC_TITLE) {
        ast.accTitle = TokenScanner.accTitleValue(r.take())
        continue
      }
      if (kind == TreemapTokens.TITLE) {
        ast.title = TokenScanner.titleValue(r.take())
        continue
      }
      if (kind != TreemapTokens.INDENTATION && kind != TreemapTokens.STRING && kind != TreemapTokens.CLASS_DEF) {
        r.fail("a node, a class definition, or a title")
      }

      val indent = if (kind == TreemapTokens.INDENTATION) r.take().length else null
      if (r.kind == TreemapTokens.CLASS_DEF) {
        val m = RE_CLASS_DEF.matcher(r.take())
        m.find()
        val rawStyle = m.group(2)
        ast.rows.add(ClassDefAst(className = m.group(1), styleText = if (!rawStyle.isNullOrEmpty()) rawStyle else null))
        continue
      }

      val tok = r.expect(TreemapTokens.STRING)
      val name = tok.substring(1, tok.length - 1)
      val after = if (kinds[r.i] == TreemapTokens.INDENTATION) r.i + 1 else r.i
      val item: TreemapItemAst = if (kinds[after] == TreemapTokens.SEPARATOR || kinds[after] == TreemapTokens.COMMA) {
        r.i = after + 1
        r.accept(TreemapTokens.INDENTATION)
        val numText = r.expect(TreemapTokens.NUMBER).replace(",", "")
        LeafAst(name, JsHelpers.jsParseFloat(numText))
      } else {
        SectionAst(name)
      }
      val selector = classSelector()
      if (selector != null) item.classSelector = selector
      ast.rows.add(NodeRowAst(indent, item))
    }
    return ast
  }
}

private object TreemapFormatter {
  private val RE_SPEC = Pattern.compile("^(?:.?[<>=^])?([-+( ])?(\\$)?0?\\d*(,)?(?:\\.(\\d+))?(~)?([a-zA-Z%])?\$")
  private val RE_EXP_ZERO = Pattern.compile("e([+-])0+(\\d+)")
  private val RE_TRAILING_ZERO = Pattern.compile("\\.?0+\$")

  private fun group(digits: String): String {
    val out = StringBuilder()
    var i = digits.length
    while (i > 0) {
      val chunk = digits.substring(max(0, i - 3), i)
      if (out.isEmpty()) out.append(chunk) else out.insert(0, "$chunk,")
      i -= 3
    }
    return out.toString()
  }

  private fun toJsPrecisionString(absVal: Double, p: Int): String {
    if (absVal == 0.0) return "0"
    if (absVal.isNaN()) return "NaN"
    if (absVal.isInfinite()) return "Infinity"
    val rounded = BigDecimal.valueOf(absVal).round(MathContext(max(1, p), RoundingMode.HALF_UP)).toDouble()
    return JsHelpers.jsNumberString(rounded).replace("E", "e")
  }

  private fun toFixed(absVal: Double, p: Int): String {
    if (absVal.isNaN()) return "NaN"
    if (absVal.isInfinite()) return "Infinity"
    return String.format(Locale.US, "%.${p}f", absVal)
  }

  fun formatter(spec: String): (Double) -> String {
    val target = if (spec == "\$0,0") "\$," else spec
    val matcher = RE_SPEC.matcher(target)
    val m = if (matcher.matches()) matcher else RE_SPEC.matcher(",").also { it.matches() }
    val signOpt = m.group(1)
    val dollarOpt = m.group(2) ?: ""
    val comma = m.group(3) != null
    val precStr = m.group(4)
    val trimTrailing = m.group(5) != null
    val type = m.group(6) ?: ""
    val plus = signOpt == "+"
    val precision = precStr?.let { min(it.toInt(), 20) }

    return { value ->
      val absVal = abs(value)
      var body: String
      var suffix = ""
      when (type) {
        "f" -> body = toFixed(absVal, precision ?: 6)
        "%" -> {
          body = toFixed(absVal * 100.0, precision ?: 6)
          suffix = "%"
        }
        "d" -> body = toFixed(JsHelpers.jsRound(absVal), 0)
        "e" -> {
          val p = precision ?: 6
          val raw = String.format(Locale.US, "%.${p}e", absVal)
          body = RE_EXP_ZERO.matcher(raw).replaceAll("e\$1\$2")
        }
        else -> body = toJsPrecisionString(absVal, max(1, precision ?: 12))
      }
      if (trimTrailing && body.contains('.') && !body.contains('e')) {
        body = RE_TRAILING_ZERO.matcher(body).replaceAll("")
      }
      if (comma && !body.contains('e')) {
        val dot = body.indexOf('.')
        body = if (dot == -1) group(body) else group(body.substring(0, dot)) + body.substring(dot)
      }
      val sign = if (value < 0.0) "-" else if (plus) "+" else ""
      sign + dollarOpt + body + suffix
    }
  }
}

internal class TreemapNode(
  val name: String,
  val children: MutableList<TreemapNode>? = null,
  var value: Double? = null,
  var classSelector: String? = null,
  var cssCompiledStyles: List<String>? = null,
)

private class TreemapItem(
  val level: Int,
  val name: String,
  val isLeaf: Boolean,
  val value: Double?,
  val classSelector: String?,
  val cssCompiledStyles: List<String>?,
)

internal class TreemapModel(
  val title: String?,
  val accTitle: String?,
  val accDescr: String?,
  val roots: List<TreemapNode>,
  val classes: Map<String, List<String>>,
)

private object TreemapBuilder {
  private val RE_LEAD_SPACE = Pattern.compile("^\\s+")
  private val RE_NL_SPACE = Pattern.compile("\\n\\s+")

  private fun buildHierarchy(items: List<TreemapItem>): List<TreemapNode> {
    val roots = ArrayList<TreemapNode>()
    val stack = ArrayList<Pair<TreemapNode, Int>>()
    for (item in items) {
      val node = TreemapNode(
        name = item.name,
        children = if (item.isLeaf) null else ArrayList(),
        value = if (item.isLeaf) item.value else null,
        classSelector = item.classSelector,
        cssCompiledStyles = item.cssCompiledStyles,
      )
      while (stack.isNotEmpty() && stack[stack.size - 1].second >= item.level) {
        stack.removeAt(stack.size - 1)
      }
      if (stack.isEmpty()) roots.add(node) else stack[stack.size - 1].first.children!!.add(node)
      if (!item.isLeaf) stack.add(Pair(node, item.level))
    }
    return roots
  }

  fun build(ast: TreemapAst, title: String?): TreemapModel {
    val classes = LinkedHashMap<String, MutableList<String>>()
    for (row in ast.rows) {
      if (row !is ClassDefAst) continue
      val styles = classes.getOrPut(row.className) { ArrayList() }
      val text = (row.styleText ?: "").replace("\\,", "§§§").replace(",", ";").replace("§§§", ",")
      for (s in text.split(';')) styles.add(s)
    }
    val items = ArrayList<TreemapItem>()
    for (row in ast.rows) {
      if (row !is NodeRowAst) continue
      val item = row.item
      val styles = item.classSelector?.let { classes[it] }
      items.add(
        TreemapItem(
          level = row.indent ?: 0,
          name = item.name,
          isLeaf = item is LeafAst,
          value = (item as? LeafAst)?.value,
          classSelector = item.classSelector,
          cssCompiledStyles = if (!styles.isNullOrEmpty()) styles else null,
        ),
      )
    }
    val finalTitle = if (!ast.title.isNullOrEmpty()) ast.title else title
    return TreemapModel(
      title = finalTitle,
      accTitle = ast.accTitle?.let { RE_LEAD_SPACE.matcher(it).replaceFirst("") },
      accDescr = ast.accDescr?.let { RE_NL_SPACE.matcher(it).replaceAll("\n") },
      roots = buildHierarchy(items),
      classes = classes,
    )
  }
}

private class TreemapBox(
  val node: TreemapNode,
  val parent: TreemapBox?,
  val series: Int,
  var value: Double,
) {
  val children = ArrayList<TreemapBox>()
  var headed = false
  var header = 0.0
  var x = 0.0
  var y = 0.0
  var w = 0.0
  var h = 0.0
}

private object TreemapLayout {
  private fun clamp(v: Double, low: Double, high: Double): Double = if (v >= low) min(v, high) else low

  private fun squarify(boxes: List<TreemapBox>, total: Double, x0: Double, y0: Double, w0: Double, h0: Double, gap: Double) {
    var x = x0
    var y = y0
    var w = w0
    var h = h0
    var rest = total
    var from = 0
    while (from < boxes.size) {
      val scale = (w * h) / rest
      val side = min(w, h)
      var sum = boxes[from].value * scale
      val largest = sum
      var worst = max((side * side * largest) / (sum * sum), (sum * sum) / (side * side * largest))
      var to = from + 1
      while (to < boxes.size) {
        val smallest = boxes[to].value * scale
        val next = sum + smallest
        val ratio = max((side * side * largest) / (next * next), (next * next) / (side * side * smallest))
        if (ratio > worst) break
        worst = ratio
        sum = next
        to++
      }

      val thickness = sum / side
      var offset = 0.0
      for (i in from until to) {
        val b = boxes[i]
        val length = if (i == to - 1) side - offset else (b.value * scale) / thickness
        val bx = if (w >= h) x else x + offset
        val by = if (w >= h) y + offset else y
        val bw = if (w >= h) thickness else length
        val bh = if (w >= h) length else thickness
        val gx = if (JsHelpers.jsRound(bx + bw - gap / 2.0) > JsHelpers.jsRound(bx + gap / 2.0)) gap / 2.0 else 0.0
        val gy = if (JsHelpers.jsRound(by + bh - gap / 2.0) > JsHelpers.jsRound(by + gap / 2.0)) gap / 2.0 else 0.0
        b.x = JsHelpers.jsRound(bx + gx)
        b.y = JsHelpers.jsRound(by + gy)
        b.w = JsHelpers.jsRound(bx + bw - gx) - b.x
        b.h = JsHelpers.jsRound(by + bh - gy) - b.y
        offset += length
        rest -= b.value
      }
      if (w >= h) {
        x += thickness
        w -= thickness
      } else {
        y += thickness
        h -= thickness
      }
      from = to
    }
  }

  fun layout(roots: List<TreemapNode>, width: Double, height: Double, gap: Double, header: Double, short: Double, side: Double): List<TreemapBox> {
    fun makeBox(node: TreemapNode, parent: TreemapBox?, series: Int): TreemapBox {
      val v = node.value
      val value = if (node.children == null && v != null && v.isFinite() && v > 0.0) v else 0.0
      return TreemapBox(node, parent, series, value)
    }

    val top = roots.mapIndexed { index, node -> makeBox(node, null, index) }
    val all = top.toMutableList()
    var i = 0
    while (i < all.size) {
      val parent = all[i]
      val ch = parent.node.children
      if (ch != null) {
        for (node in ch) {
          val child = makeBox(node, parent, parent.series)
          parent.children.add(child)
          all.add(child)
        }
      }
      i++
    }
    for (k in all.size - 1 downTo 0) {
      val b = all[k]
      if (b.parent != null) b.parent.value += b.value
    }

    val placed = ArrayList<TreemapBox>()
    fun place(children: List<TreemapBox>, x: Double, y: Double, wIn: Double, hIn: Double) {
      val shown = children.filter { it.value > 0.0 }.sortedByDescending { it.value }
      var total = 0.0
      for (b in shown) total += b.value
      if (shown.isEmpty() || !total.isFinite()) return
      val w = max(0.0, wIn)
      val h = max(0.0, hIn)
      if (w > 0.0 && h > 0.0) squarify(shown, total, x - gap / 2.0, y - gap / 2.0, w + gap, h + gap, gap)
      for (b in shown) {
        val x0 = clamp(b.x, x, x + w)
        val y0 = clamp(b.y, y, y + h)
        b.w = clamp(b.x + b.w, x0, x + w) - x0
        b.h = clamp(b.y + b.h, y0, y + h) - y0
        b.x = x0
        b.y = y0
        placed.add(b)
      }
    }

    place(top, 0.0, 0.0, width, height)
    var k = 0
    while (k < placed.size) {
      val b = placed[k]
      if (b.children.isNotEmpty()) {
        val topInset = if (b.h - header - side >= 12.0) header else short
        b.headed = b.w > max(24.0, 2.0 * side) && b.h - topInset - side >= 8.0
        b.header = if (b.headed) topInset else 0.0
        if (b.headed) {
          place(b.children, b.x + side, b.y + topInset, b.w - 2.0 * side, b.h - topInset - side)
        } else {
          place(b.children, b.x, b.y, b.w, b.h)
        }
      }
      k++
    }
    return placed
  }
}

internal object TreemapDiagram : Diagram<TreemapModel> {
  override val type: DiagramType = DiagramType.TREEMAP

  private const val HEADER = 28.0
  private const val SHORT_HEADER = 18.0
  private const val SIDE = 6.0
  private const val LINE = 1.25

  private fun titlePart(raw: String): String = JsHelpers.jsTrim(esc(JsHelpers.jsTrim(Entities.decodeEntities(raw))))

  private fun leafCount(roots: List<TreemapNode>): Int {
    var count = 0
    val stack = roots.toMutableList()
    while (stack.isNotEmpty()) {
      val node = stack.removeAt(stack.size - 1)
      val ch = node.children
      if (ch != null) {
        stack.addAll(ch)
      } else {
        val v = node.value
        if (v != null && v.isFinite() && v > 0.0) count++
      }
    }
    return count
  }

  private fun corners(attrs: String, b: TreemapBox): String {
    val cap = min(b.w, b.h) / 4.0
    val rounded = Theme.rounded(attrs)
    return if (cap < 4.0) rounded.replace("rx:var(--_r)", "rx:min(var(--_r),${num(cap)}px)") else rounded
  }

  private fun option(config: Config, key: String, fallback: Double, minVal: Double, maxVal: Double): Double {
    val value = (config["treemap"] as? Map<*, *>)?.get(key) as? Number ?: return fallback
    val d = value.toDouble()
    return if (d >= minVal) min(d, maxVal) else fallback
  }

  override fun parse(source: String, config: Config, title: String?, lineOffset: Int, limits: ParseLimits): TreemapModel =
    TreemapBuilder.build(TreemapParser.parse(source), title)

  override fun render(model: TreemapModel, config: Config, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.875)
    val tiny = JsHelpers.jsRound(size * 0.75)
    val least = JsHelpers.jsRound(size * 0.5625)
    val measurer: TextMeasurer = options.measurer ?: PeleMetricsMeasurer
    val treemap = config["treemap"] as? Map<*, *>
    val pad = options.padding ?: option(config, "diagramPadding", 8.0, 0.0, 2000.0)

    val width = JsHelpers.jsRound(FitWidth.capWidth(options, option(config, "nodeWidth", 64.0, 1.0, 400.0) * 10.0, 200.0, 2.0 * pad))
    val height = JsHelpers.jsRound(option(config, "nodeHeight", 40.0, 1.0, 400.0) * 10.0)
    val showValues = treemap?.get("showValues") != false
    val formatSpec = treemap?.get("valueFormat") as? String ?: ","
    val format = TreemapFormatter.formatter(formatSpec)
    val crowd = min(1.0, max(0.0, log10((width * height) / max(1, leafCount(model.roots)) / 800.0)))
    val boxes = TreemapLayout.layout(
      roots = model.roots,
      width = width,
      height = height,
      gap = option(config, "padding", JsHelpers.jsRound(2.0 + 2.0 * crowd), 0.0, 200.0),
      header = HEADER,
      short = SHORT_HEADER,
      side = JsHelpers.jsRound(3.0 + 3.0 * crowd),
    )

    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, FitWidth.titleRoom(options), TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 8.0 else 0.0
    val left = pad + max(0.0, (title.width - width) / 2.0)
    val top = pad + titleHeight

    val smallStr = JsHelpers.jsNumberString(small)
    val tinyStr = JsHelpers.jsNumberString(tiny)
    val sections = StringBuilder()
    val leaves = StringBuilder()

    for (b in boxes) {
      val node = b.node
      val style = Theme.resolveStyle(node.cssCompiledStyles ?: emptyList())
      val color = Theme.seriesColor(b.series)
      val x = left + b.x
      val y = top + b.y
      val name = JsHelpers.jsTrim(Entities.decodeEntities(node.name))
      val value = if (showValues) format(b.value) else ""
      val groupAttr = "data-id=\"${escText(node.name)}\">"
      val own = titlePart(node.name)
      val path = ArrayList<String>()
      if (own.isNotEmpty()) path.add(own)
      var p = b.parent
      while (p != null && !p.headed) {
        val section = titlePart(p.node.name)
        if (section.isNotEmpty()) path.add(0, section)
        p = p.parent
      }
      val full = path.joinToString(" \u203A ")
      fun tooltip(drawn: String?): String =
        if (full.isEmpty() || (drawn == name && full == own)) "" else "<title>$full</title>"

      val rect = "<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(b.w)}\" height=\"${num(b.h)}\" fill=\"$color\""
      val fixed = style.fontSize
      val textStyle = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val ink = if (Theme.setsFill(style.shape)) Ink.inkFill(style) else PaletteContext.seriesInkFill(b.series)

      if (node.children != null) {
        val text = StringBuilder()
        var drawn: String? = null
        if (b.headed) {
          val short = b.header < HEADER
          val labelSize = fixed ?: if (short) tiny else small
          val valueSize = fixed ?: tiny
          val room = b.w - 2.0 * SIDE - 4.0
          val valueWidth = if (value.isNotEmpty()) measurer.width(value, valueSize, textStyle) else 0.0
          val withValue = !short && valueWidth > 0.0 && room - valueWidth - 12.0 >= 3.0 * labelSize
          val label = if (labelSize * LINE < b.header) {
            FitText.fitText(name, if (withValue) room - valueWidth - 12.0 else room, labelSize, labelSize, measurer, textStyle or TextStyle.BOLD)
          } else {
            null
          }
          val baseline = y + b.header / 2.0 + 1.0
          drawn = label?.text
          if (label != null) {
            val fsAttr = if (short) " font-size=\"${JsHelpers.jsNumberString(labelSize)}\"" else ""
            text.append("<text x=\"${num(x + SIDE + 2.0)}\" y=\"${num(baseline + labelSize * 0.35)}\" font-weight=\"var(--_hw)\"$fsAttr$ink${style.text}>${esc(label.text)}</text>")
          }
          if (withValue && valueSize * LINE <= HEADER) {
            val valInk = ink.ifEmpty { " fill=\"var(--_m)\"" }
            text.append("<text class=\"pele-value\" x=\"${num(x + b.w - SIDE - 2.0)}\" y=\"${num(baseline + valueSize * 0.35)}\" font-size=\"$tinyStr\" text-anchor=\"end\"$valInk${style.text}>${esc(value)}</text>")
          }
        }
        val tint = if (Theme.setsFill(style.shape)) "" else " fill-opacity=\"0.12\""
        val shape = if (b.headed) {
          "$rect${corners("$tint stroke=\"$color\"${style.shape}", b)}/>"
        } else {
          "<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(b.w)}\" height=\"${num(b.h)}\" fill=\"none\"/>"
        }
        sections.append("<g class=\"pele-node pele-section${Theme.classNames(node.classSelector ?: "")}\" $groupAttr${tooltip(drawn)}$shape$text</g>")
        continue
      }

      var text = ""
      val room = b.w - 8.0
      val smallest = fixed ?: least
      val tallest = if (fixed == null) {
        min(size, floor((b.h - 4.0) / LINE))
      } else if (fixed * LINE <= b.h - 4.0) {
        fixed
      } else {
        0.0
      }
      val label = if (tallest >= smallest) FitText.fitText(name, room, tallest, smallest, measurer, textStyle) else null
      if (label != null) {
        val cx = num(x + b.w / 2.0)
        val cy = y + b.h / 2.0
        val valueSize = fixed ?: max(least, JsHelpers.jsRound(label.size * 0.8))
        val linesH = (label.size + valueSize) * LINE
        text = if (value.isNotEmpty() && linesH <= b.h - 4.0 && measurer.width(value, valueSize, textStyle) <= room) {
          val first = cy - linesH / 2.0 + (label.size * LINE) / 2.0
          val second = cy + linesH / 2.0 - (valueSize * LINE) / 2.0
          "<text x=\"$cx\" y=\"${num(first + label.size * 0.35)}\" font-size=\"${num(label.size)}\"$ink${style.text}>${esc(label.text)}</text>" +
            "<text class=\"pele-value\" x=\"$cx\" y=\"${num(second + valueSize * 0.35)}\" font-size=\"${num(valueSize)}\"$ink${style.text}>${esc(value)}</text>"
        } else {
          "<text x=\"$cx\" y=\"${num(cy + label.size * 0.35)}\" font-size=\"${num(label.size)}\"$ink${style.text}>${esc(label.text)}</text>"
        }
      }
      leaves.append("<g class=\"pele-node pele-leaf${Theme.classNames(node.classSelector ?: "")}\" $groupAttr${tooltip(label?.text)}$rect${corners(style.shape, b)}/>$text</g>")
    }

    val totalWidth = ceil(max(width, title.width) + 2.0 * pad).toInt()
    val totalHeight = ceil(height + titleHeight + 2.0 * pad).toInt()
    val content =
      labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (sections.isNotEmpty()) "<g class=\"pele-sections\" font-size=\"$smallStr\">$sections</g>" else "") +
        (if (leaves.isNotEmpty()) "<g class=\"pele-leaves\" text-anchor=\"middle\" fill=\"var(--_bg)\">$leaves</g>" else "")

    return Rendered(
      svg = Root.svgDocument("treemap", totalWidth, totalHeight, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = totalWidth,
      height = totalHeight,
      links = ArrayList(),
    )
  }
}

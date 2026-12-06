package io.pele.diagrams.ishikawa

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.LiteralLabel
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
import io.pele.svg.Edges
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.Chars
import io.pele.util.JsHelpers
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal class IshikawaNode(
  val text: String,
  val children: MutableList<IshikawaNode> = ArrayList(),
)

internal class IshikawaDb : DiagramModel {
  override val type: DiagramType = DiagramType.ISHIKAWA
  var title: String? = null
  var root: IshikawaNode? = null

  private class StackFrame(val level: Int, val node: IshikawaNode)
  private val stack = ArrayList<StackFrame>()
  private var baseLevel: Int? = null

  fun addNode(rawLevel: Int, text: String) {
    val node = IshikawaNode(text)
    if (root == null) {
      root = node
      stack.clear()
      stack.add(StackFrame(0, node))
      return
    }
    val base = baseLevel ?: rawLevel.also { baseLevel = it }
    val level = max(rawLevel - base + 1, 1)
    while (stack.size > 1 && stack.last().level >= level) stack.removeAt(stack.size - 1)
    stack.last().node.children.add(node)
    stack.add(StackFrame(level, node))
  }
}

private object IshikawaT {
  const val END = 0
  const val EOF = 1
  const val SPACELINE = 2
  const val NL = 3
  const val ISHIKAWA = 4
  const val SPACELIST = 5
  const val TEXT = 6
}

private val ISHIKAWA_TOKEN_NAMES = arrayOf("\$end", "EOF", "SPACELINE", "NL", "ISHIKAWA", "SPACELIST", "TEXT")
private const val ISHIKAWA_STOP = "'SPACELINE', 'NL', 'EOF'"

internal object IshikawaDiagram : Diagram<IshikawaDb> {
  override val type: DiagramType = DiagramType.ISHIKAWA

  private const val SLANT = 0.5
  private val LENGTH = hypot(SLANT, 1.0)
  private const val FIRST_ROW = 14.0
  private const val ROW_GAP = 6.0
  private const val BONE_END = 8.0
  private const val TWIG_STEP = 22.0
  private const val STUB = 18.0
  private const val TEXT_GAP = 5.0
  private const val PAIR_GAP = 26.0
  private const val HEAD_GAP = 34.0
  private const val TAIL = 28.0
  private const val BOX_PAD_X = 10.0
  private const val BOX_PAD_Y = 5.0

  private class Tokens(val types: IntArray, val starts: IntArray, val ends: IntArray)

  private fun keywordLen(src: String, at: Int): Int {
    val word = "ishikawa-beta"
    var k = 0
    while (k < 13) {
      val c = JsHelpers.charCodeAt(src, at + k)
      val w = word[k].code
      if (c != w && (c + 32 != w || c < 65 || c > 90)) break
      k++
    }
    if (k == 13 && !Chars.isWord(JsHelpers.charCodeAt(src, at + 13))) return 13
    return if (k >= 8 && !Chars.isWord(JsHelpers.charCodeAt(src, at + 8))) 8 else 0
  }

  private fun tokenize(src: String): Tokens {
    val types = ArrayList<Int>()
    val starts = ArrayList<Int>()
    val ends = ArrayList<Int>()
    val n = src.length
    var i = 0
    while (i < n) {
      var j = i
      var lastBreak = -1
      while (j < n && Chars.isSpace(src[j].code)) {
        if (src[j].code == 10) lastBreak = j
        j++
      }
      val type: Int
      var end: Int
      if (JsHelpers.charCodeAt(src, j) == 37 && JsHelpers.charCodeAt(src, j + 1) == 37) {
        type = IshikawaT.SPACELINE
        end = j + 2
        while (end < n) {
          val c = src[end].code
          if (c == 10 || c == 13 || c == 0x2028 || c == 0x2029) break
          end++
        }
      } else if (j == i) {
        val len = keywordLen(src, i)
        if (len > 0) {
          type = IshikawaT.ISHIKAWA
          end = i + len
        } else {
          type = IshikawaT.TEXT
          val nl = src.indexOf('\n', i)
          end = if (nl == -1) n else nl
        }
      } else if (lastBreak > i) {
        type = IshikawaT.SPACELINE
        end = lastBreak + 1
      } else if (lastBreak == i) {
        type = IshikawaT.NL
        end = i + 1
      } else {
        type = IshikawaT.SPACELIST
        end = j
      }
      types.add(type)
      starts.add(i)
      ends.add(end)
      i = end
    }
    types.add(IshikawaT.EOF)
    types.add(IshikawaT.END)
    starts.add(n)
    starts.add(n)
    ends.add(n)
    ends.add(n)
    return Tokens(types.toIntArray(), starts.toIntArray(), ends.toIntArray())
  }

  private fun parseIshikawa(src: String, db: IshikawaDb) {
    val tok = tokenize(src)
    val types = tok.types
    val starts = tok.starts
    val ends = tok.ends
    var i = 0
    fun fail(expected: String): Nothing {
      throw syntaxError("ishikawa", src, starts[i], "Expecting $expected, got '${ISHIKAWA_TOKEN_NAMES[types[i]]}'")
    }
    if (types[i] == IshikawaT.SPACELINE) {
      i++
      while (types[i] == IshikawaT.SPACELINE || types[i] == IshikawaT.NL) i++
      if (types[i] != IshikawaT.ISHIKAWA) fail("'SPACELINE', 'NL', 'ISHIKAWA'")
    } else if (types[i] != IshikawaT.ISHIKAWA) {
      fail("'SPACELINE', 'ISHIKAWA'")
    }
    i++
    if (types[i] == IshikawaT.NL) i++
    while (true) {
      val type = types[i]
      if (type == IshikawaT.TEXT || (type == IshikawaT.SPACELIST && types[i + 1] == IshikawaT.TEXT)) {
        val textIdx = if (type == IshikawaT.TEXT) i else i + 1
        i = textIdx + 1
        if (types[i] != IshikawaT.SPACELINE && types[i] != IshikawaT.NL && types[i] != IshikawaT.EOF) fail(ISHIKAWA_STOP)
        db.addNode(
          if (type == IshikawaT.TEXT) 0 else ends[textIdx - 1] - starts[textIdx - 1],
          JsHelpers.jsTrim(src.substring(starts[textIdx], ends[textIdx])),
        )
      } else if (type == IshikawaT.SPACELINE || type == IshikawaT.SPACELIST) {
        i++
        if (types[i] != IshikawaT.SPACELINE && types[i] != IshikawaT.NL && types[i] != IshikawaT.EOF) {
          fail(if (type == IshikawaT.SPACELIST) "$ISHIKAWA_STOP, 'TEXT'" else ISHIKAWA_STOP)
        }
      } else {
        fail("'SPACELINE', 'SPACELIST', 'TEXT'")
      }
      i++
      while (types[i] == IshikawaT.NL || types[i] == IshikawaT.EOF) i++
      if (types[i] == IshikawaT.END) return
    }
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): IshikawaDb {
    val db = IshikawaDb()
    db.title = title
    parseIshikawa(source, db)
    return db
  }

  private class Bone(
    val label: Label,
    val depth: Int,
    val parent: Int,
    val slot: Int,
    val kids: Int,
    var rise: Double = 0.0,
    var at: Double = 0.0,
    var textEnd: Double = 0.0,
  )

  private class Category(
    val node: IshikawaNode,
    val label: Label,
    val boxW: Double,
    val boxH: Double,
    val bones: List<Bone>,
    var rise: Double,
    val reach: Double,
  )

  private class Frame(
    val node: IshikawaNode,
    val depth: Int,
    val parent: Int,
    val slot: Int,
    var bone: Int = -1,
  )

  private fun arrange(node: IshikawaNode, up: Boolean, measurer: TextMeasurer, size: Double, small: Double): Category {
    val label = LabelLayout.layoutLabel(node.text, false, measurer, size, 180.0)
    val lineHeight = JsHelpers.jsRound(small * 1.5)
    val bones = ArrayList<Bone>()
    val rows = ArrayList<Int>()
    val stack = ArrayList<Frame>()

    fun push(children: List<IshikawaNode>, depth: Int, parent: Int) {
      val n = children.size
      for (slot in n - 1 downTo 0) {
        stack.add(Frame(children[if (up) n - 1 - slot else slot], depth, parent, slot))
      }
    }
    push(node.children, 2, -1)
    while (stack.isNotEmpty()) {
      val frame = stack.removeAt(stack.size - 1)
      if (frame.bone != -1) {
        rows.add(frame.bone)
        continue
      }
      val index = bones.size
      bones.add(
        Bone(
          label = LabelLayout.layoutLabel(frame.node.text, false, measurer, small, 200.0),
          depth = frame.depth,
          parent = frame.parent,
          slot = frame.slot,
          kids = frame.node.children.size,
        ),
      )
      if (frame.depth % 2 == 0) rows.add(index)
      else {
        frame.bone = index
        stack.add(frame)
      }
      push(frame.node.children, frame.depth + 1, index)
    }

    var rise = FIRST_ROW
    for (index in rows) {
      val height = max(bones[index].label.height, lineHeight) + ROW_GAP
      bones[index].rise = rise + height / 2.0
      rise += height
    }
    val boxW = label.width + 2.0 * BOX_PAD_X
    var reach = boxW / 2.0
    for (bone in bones) {
      val parent = if (bone.parent == -1) null else bones[bone.parent]
      if (bone.depth % 2 == 0) {
        bone.at = parent?.at ?: 0.0
        bone.textEnd = bone.at - (if (bone.kids > 0) (bone.kids + 1) * TWIG_STEP else STUB) - TEXT_GAP
      } else {
        bone.at = parent!!.at - (parent.kids - bone.slot) * TWIG_STEP
        bone.textEnd = bone.at - TEXT_GAP
      }
      reach = max(reach, bone.label.width - bone.textEnd)
    }
    return Category(node, label, boxW, label.height + 2.0 * BOX_PAD_Y, bones, rise + BONE_END, reach)
  }

  override fun render(model: IshikawaDb, config: Config, options: RenderOptions): Rendered {
    return FitWidth.turnToFit(options) { down -> draw(model, config, options, down) }
  }

  private fun draw(model: IshikawaDb, config: Config, options: RenderOptions, down: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRoundLong(size * 0.875)
    val smallD = small.toDouble()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    if (down) return verticalCauses(model, options)
    val root = model.root
    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    var body = ""
    var minX = 0.0
    var maxX = 0.0
    var minY = 0.0
    var maxY = 0.0

    if (root != null) {
      val head = LabelLayout.layoutLabel(root.text, false, measurer, size, 200.0, TextStyle.BOLD)
      val headH = max(head.height + 24.0, 48.0)
      val headW = head.width + 24.0 + headH / 2.0
      val categories = root.children.mapIndexed { i, node -> arrange(node, i % 2 == 0, measurer, size, smallD) }
      for (category in categories) category.rise = max(category.rise, headH / 2.0 + 14.0)
      val xs = ArrayList<Double>()
      var x = -HEAD_GAP
      var i = 0
      while (i < categories.size) {
        if (i > 0) {
          var room = 0.0
          for (side in 0 until 2) {
            val before = categories.getOrNull(i - 2 + side)
            val next = categories.getOrNull(i + side)
            if (before != null) room = max(room, before.reach + (next?.let { it.boxW / 2.0 } ?: 0.0))
          }
          x -= room + PAIR_GAP
        }
        xs.add(x)
        xs.add(x)
        i += 2
      }
      val tail = if (categories.isNotEmpty()) x - TAIL else -HEAD_GAP
      maxX = headW
      minX = tail
      minY = -headH / 2.0
      maxY = headH / 2.0
      val groups = StringBuilder()

      categories.forEachIndexed { idx, category ->
        val sign = if (idx % 2 == 0) -1 else 1
        val ax = xs[idx]
        fun px(at: Double, rise: Double): Double = ax + at - rise * SLANT
        val endX = px(0.0, category.rise)
        val endY = sign * category.rise
        val trim = Edges.ARROW - 1.0
        val d = StringBuilder("M${num(ax - (SLANT / LENGTH) * trim)},${num((sign * trim) / LENGTH)}L${num(endX)},${num(endY)}")
        val texts = StringBuilder()
        for (bone in category.bones) {
          val y = sign * bone.rise
          if (bone.depth % 2 == 0) {
            d.append("M${num(px(bone.at, bone.rise))},${num(y)}H${num(px(bone.textEnd + TEXT_GAP, bone.rise))}")
          } else {
            val from = category.bones[bone.parent].rise
            d.append("M${num(px(bone.at, from))},${num(sign * from)}L${num(px(bone.at, bone.rise))},${num(y)}")
          }
          val right = px(bone.textEnd, bone.rise)
          texts.append(labelSvg(bone.label, right - bone.label.width / 2.0, y, if (bone.depth > 2) " fill=\"var(--_m)\"" else ""))
          minX = min(minX, right - bone.label.width)
        }
        val boxY = endY + sign * (category.boxH / 2.0)
        minX = min(minX, endX - category.boxW / 2.0)
        maxX = max(maxX, endX + category.boxW / 2.0)
        minY = min(minY, boxY - category.boxH / 2.0)
        maxY = max(maxY, boxY + category.boxH / 2.0)
        groups
          .append("<g class=\"pele-ishikawa-category\" data-id=\"${escText(category.node.text)}\">")
          .append("<path class=\"pele-ishikawa-bones\" d=\"$d\" fill=\"none\" stroke=\"var(--_l)\"/>")
          .append(Edges.marker("arrow_point", ax, 0.0, SLANT / LENGTH, -sign / LENGTH, "var(--_l)"))
          .append("<rect x=\"${num(endX - category.boxW / 2.0)}\" y=\"${num(boxY - category.boxH / 2.0)}\" width=\"${num(category.boxW)}\" height=\"${num(category.boxH)}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>")
          .append(labelSvg(category.label, endX, boxY, " class=\"pele-label\""))
          .append(if (texts.isNotEmpty()) "<g class=\"pele-ishikawa-causes\" font-size=\"$small\">$texts</g>" else "")
          .append("</g>")
      }
      val r = headH / 2.0
      body =
        "<path class=\"pele-ishikawa-spine\" d=\"M${num(tail)},0H${num(-(Edges.ARROW - 1.0))}\" fill=\"none\" stroke=\"var(--_l)\"/>" +
          Edges.marker("arrow_point", 0.0, 0.0, 1.0, 0.0, "var(--_l)") +
          groups +
          "<g class=\"pele-ishikawa-head\" data-id=\"${escText(root.text)}\">" +
          "<path d=\"M0,${num(-r)}H${num(headW - r)}A${num(r)},${num(r)} 0 0 1 ${num(headW - r)},${num(r)}H0Z\" fill=\"var(--_s)\" stroke=\"var(--_b)\" stroke-linejoin=\"round\"/>" +
          labelSvg(head, 12.0 + head.width / 2.0, 0.0, " class=\"pele-label\" font-weight=\"var(--_hw)\"") +
          "</g>"
    }

    val inner = max(maxX - minX, title.width)
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()
    val ox = pad + (inner - (maxX - minX)) / 2.0 - minX
    val oy = pad + titleHeight - minY
    val content =
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (body.isNotEmpty()) "<g transform=\"translate(${num(ox)},${num(oy)})\">$body</g>" else "")
    val svg = Root.svgDocument(
      type = "ishikawa",
      width = width,
      height = height,
      fontSize = size,
      options = options,
      acc = Accessible(),
      content = content,
    )
    return Rendered(svg = svg, width = width, height = height, links = mutableListOf())
  }

  private class VertEntry(
    val node: IshikawaNode,
    val depth: Int,
    val parent: Int,
    var x: Double = 0.0,
    var y: Double = 0.0,
    var w: Double = 0.0,
    var h: Double = 0.0,
    var label: Label = LabelLayout.EMPTY,
  )

  private fun verticalCauses(model: IshikawaDb, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRoundLong(size * 0.875)
    val smallD = small.toDouble()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val room = max(140.0, (options.maxWidth ?: 320.0) - 2.0 * pad)
    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, FitWidth.titleRoom(options), TextStyle.BOLD)
    val order = ArrayList<VertEntry>()
    val pending = ArrayList<VertEntry>()
    if (model.root != null) pending.add(VertEntry(model.root!!, 0, -1))
    var depth = 0
    while (pending.isNotEmpty()) {
      val entry = pending.removeAt(pending.size - 1)
      val index = order.size
      order.add(entry)
      depth = max(depth, entry.depth)
      for (i in entry.node.children.size - 1 downTo 0) {
        pending.add(VertEntry(entry.node.children[i], entry.depth + 1, index))
      }
    }
    val indent = min(20.0, max(2.0, (room - 120.0) / max(1, depth)))
    var y = pad + (if (title.height != 0.0) title.height + 12.0 else 0.0)
    var width = title.width
    val nodes = StringBuilder()
    val edges = StringBuilder()

    for (entry in order) {
      entry.x = pad + entry.depth * indent
      val labelRoom = max(60.0, room - entry.depth * indent - 20.0)
      entry.label = LiteralLabel.breakLabel(
        LabelLayout.layoutLabel(
          entry.node.text,
          false,
          measurer,
          if (entry.depth < 2) size else smallD,
          labelRoom,
          if (entry.depth < 2) TextStyle.BOLD else 0,
        ),
        measurer,
        labelRoom,
      )
      entry.w = entry.label.width + 20.0
      entry.h = entry.label.height + 12.0
      entry.y = y
      y += entry.h + 12.0
      width = max(width, entry.x - pad + entry.w)
      val framed = entry.depth < 2
      val cls = when (entry.depth) {
        0 -> "pele-ishikawa-head"
        1 -> "pele-ishikawa-category"
        else -> "pele-ishikawa-cause"
      }
      nodes.append("<g class=\"pele-node $cls\" data-id=\"${escText(entry.node.text)}\">")
      if (framed) {
        nodes.append("<rect x=\"${num(entry.x)}\" y=\"${num(entry.y)}\" width=\"${num(entry.w)}\" height=\"${num(entry.h)}\" rx=\"${if (entry.depth == 0) 12 else 4}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"/>")
      }
      val attrs = " class=\"pele-label\"" +
        (if (entry.depth < 2) " font-weight=\"var(--_hw)\"" else "") +
        (if (entry.depth > 1) " font-size=\"$small\"" else "")
      nodes.append(labelSvg(entry.label, entry.x + entry.w / 2.0, entry.y + entry.h / 2.0, attrs))
      nodes.append("</g>")
      if (entry.parent >= 0) {
        val parent = order[entry.parent]
        val gx = parent.x + indent / 2.0
        edges.append("<path class=\"pele-edge\" d=\"M${num(gx)},${num(parent.y + parent.h)}V${num(entry.y + entry.h / 2.0)}H${num(entry.x)}\" fill=\"none\" stroke=\"var(--_b)\"/>")
      }
    }

    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val height = ceil(max(pad + title.height, y - 12.0) + pad).toInt()
    val content = labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") + edges + nodes
    val svg = Root.svgDocument(
      type = "ishikawa",
      width = totalWidth,
      height = height,
      fontSize = size,
      options = options,
      acc = Accessible(),
      content = content,
    )
    return Rendered(svg = svg, width = totalWidth, height = height, links = mutableListOf())
  }
}

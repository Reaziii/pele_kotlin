package io.pele.diagrams.packet

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitText
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.LiteralLabel
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.util.IdentityHashMap
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal class PacketBlockAst(
  var start: Int? = null,
  var end: Int? = null,
  var bits: Int? = null,
  var label: String = "",
)

internal class PacketAst(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  val blocks: MutableList<PacketBlockAst> = ArrayList(),
)

internal class PacketBlock(
  val start: Int,
  var end: Int,
  var bits: Int,
  val label: String,
)

internal data class PacketModel(
  override val type: DiagramType = DiagramType.PACKET,
  val title: String? = null,
  val accTitle: String? = null,
  val accDescr: String? = null,
  val bitsPerRow: Int = 32,
  val rows: List<List<PacketBlock>> = emptyList(),
) : DiagramModel

private object PacketT {
  const val PACKET_BETA = 0
  const val PACKET = 1
  const val DASH = 2
  const val PLUS = 3
  const val COLON = 4
  const val ACC_DESCR = 5
  const val ACC_TITLE = 6
  const val TITLE = 7
  const val INT = 8
  const val STRING = 9
  const val NEWLINE = 10
}

private val PACKET_TOKENS = listOf(
  TokenType(name = "packet-beta", literal = "packet-beta"),
  TokenScanner.keyword("packet"),
  TokenType(name = "-", literal = "-", longer = listOf(TokenScanner.YAML)),
  TokenType(name = "+", literal = "+"),
  TokenType(name = ":", literal = ":"),
  TokenScanner.ACC_DESCR,
  TokenScanner.ACC_TITLE,
  TokenScanner.TITLE,
  TokenType(name = "INT", pattern = Pattern.compile("0|[1-9][0-9]*(?!\\.)"), first = "0123456789"),
  TokenScanner.STRING,
  TokenScanner.NEWLINE,
  TokenScanner.WHITESPACE,
  TokenScanner.YAML,
  TokenScanner.DIRECTIVE,
  TokenScanner.SINGLE_LINE_COMMENT,
)

private val RE_LEAD_WS = Pattern.compile("^\\s+")
private val RE_NL_WS = Pattern.compile("\\n\\s+")
private const val MAX_ROWS = 10_000

internal object PacketDiagram : Diagram<PacketModel> {
  override val type: DiagramType = DiagramType.PACKET

  private fun packetOption(config: Config, key: String, fallback: Double, minVal: Double, maxVal: Double): Double {
    val value = (config["packet"] as? Map<*, *>)?.get(key)
    return if (value is Number && value.toDouble() >= minVal) min(value.toDouble(), maxVal) else fallback
  }

  private fun invalid(message: String): PeleError =
    PeleError(message, PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "packet"))

  private fun parsePacket(src: String): PacketAst {
    val r = Reader(TokenScanner.tokenize(src, PACKET_TOKENS, "packet"), PACKET_TOKENS, "packet")
    val ast = PacketAst()

    fun endOfLine() {
      if (r.kind == -1) return
      if (r.kind != PacketT.NEWLINE) r.fail("a line break or the end of input")
      while (r.kind == PacketT.NEWLINE) r.i++
    }

    while (r.kind == PacketT.NEWLINE) r.i++
    if (!r.accept(PacketT.PACKET_BETA)) r.expect(PacketT.PACKET)
    while (r.kind != -1) {
      when (r.kind) {
        PacketT.NEWLINE -> r.i++
        PacketT.ACC_DESCR -> {
          ast.accDescr = TokenScanner.accDescrValue(r.take())
          endOfLine()
        }
        PacketT.ACC_TITLE -> {
          ast.accTitle = TokenScanner.accTitleValue(r.take())
          endOfLine()
        }
        PacketT.TITLE -> {
          ast.title = TokenScanner.titleValue(r.take())
          endOfLine()
        }
        PacketT.INT, PacketT.PLUS -> {
          val block = PacketBlockAst()
          if (r.accept(PacketT.PLUS)) {
            block.bits = r.expect(PacketT.INT).toInt()
          } else {
            block.start = r.take().toInt()
            if (r.accept(PacketT.DASH)) block.end = r.expect(PacketT.INT).toInt()
          }
          r.expect(PacketT.COLON)
          block.label = TokenScanner.stringValue(r.expect(PacketT.STRING))
          ast.blocks.add(block)
          endOfLine()
        }
        else -> r.fail("a field, a title, or a line break")
      }
    }
    return ast
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): PacketModel {
    val ast = parsePacket(source)
    val bitsPerRow = floor(packetOption(config, "bitsPerRow", 32.0, 1.0, 4096.0)).toInt()
    val rows = ArrayList<MutableList<PacketBlock>>()
    var lastBit = -1
    var word = ArrayList<PacketBlock>()
    var row = 1

    for (block in ast.blocks) {
      var start = block.start
      var end = block.end
      var bits = block.bits
      if (start != null && end != null && end < start) {
        throw invalid("Packet block $start - $end is invalid. End must be greater than start.")
      }
      val resolvedStart = start ?: (lastBit + 1)
      if (resolvedStart != lastBit + 1) {
        throw invalid("Packet block $resolvedStart - ${end ?: resolvedStart} is not contiguous. It should start from ${lastBit + 1}.")
      }
      if (bits == 0) {
        throw invalid("Packet block $resolvedStart is invalid. Cannot have a zero bit field.")
      }
      val resolvedEnd = end ?: (resolvedStart + (bits ?: 1) - 1)
      var curStart = resolvedStart
      var curBits = bits ?: (resolvedEnd - resolvedStart + 1)
      lastBit = resolvedEnd

      while (word.size <= bitsPerRow + 1 && rows.size < MAX_ROWS) {
        val rowEnd = row * bitsPerRow - 1
        if (resolvedEnd <= rowEnd) {
          word.add(PacketBlock(curStart, resolvedEnd, curBits, block.label))
          if (resolvedEnd == rowEnd) {
            rows.add(word)
            word = ArrayList()
            row++
          }
          break
        }
        word.add(PacketBlock(curStart, rowEnd, rowEnd - curStart, block.label))
        rows.add(word)
        word = ArrayList()
        row++
        curStart = rowEnd + 1
        curBits = resolvedEnd - curStart
      }
    }
    if (word.isNotEmpty()) rows.add(word)

    return PacketModel(
      title = if (!ast.title.isNullOrEmpty()) ast.title else title,
      accTitle = ast.accTitle?.let { RE_LEAD_WS.matcher(it).replaceFirst("") },
      accDescr = ast.accDescr?.let { RE_NL_WS.matcher(it).replaceAll("\n") },
      bitsPerRow = bitsPerRow,
      rows = rows,
    )
  }

  override fun render(model: PacketModel, config: Config, options: RenderOptions): Rendered {
    return FitWidth.turnToFit(options) { down -> draw(model, config, options, down) }
  }

  private fun draw(model: PacketModel, config: Config, options: RenderOptions, down: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val labelSize = JsHelpers.jsRoundLong(size * 0.875)
    val labelSizeD = labelSize.toDouble()
    val bitSize = JsHelpers.jsRoundLong(size * 0.625)
    val bitSizeD = bitSize.toDouble()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val packet = config["packet"] as? Map<*, *>
    val rowHeight = packetOption(config, "rowHeight", 32.0, 1.0, 400.0)
    var bitWidth = packetOption(config, "bitWidth", 32.0, 1.0, 400.0)
    val paddingX = packetOption(config, "paddingX", 5.0, 0.0, 400.0)
    val paddingY = packetOption(config, "paddingY", 5.0, 0.0, 400.0)
    val showBits = packet?.get("showBits") != false
    val descending = packet?.get("bitOrder") == "descending"

    var bitsPerRow = model.bitsPerRow
    var rows: List<List<PacketBlock>> = model.rows
    if (down) {
      val maxWidth = options.maxWidth ?: 320.0
      val count = max(1, floor((maxWidth - 2.0 * pad) / min(bitWidth, 18.0)).toInt())
      bitsPerRow = min(bitsPerRow, max(8, 2.0.pow(floor(log2(count.toDouble()))).toInt()))
      val lastRow = model.rows.lastOrNull()
      val last = lastRow?.lastOrNull()?.end ?: 0
      if (ceil((last + 1).toDouble() / bitsPerRow) > 10_000.0) bitsPerRow = model.bitsPerRow
      bitWidth = min(bitWidth, max(18.0, (maxWidth - 2.0 * pad) / bitsPerRow))

      fun piece(block: PacketBlock): Boolean = block.bits == block.end - block.start
      val whole = ArrayList<PacketBlock>()
      for (row in model.rows) {
        for (block in row) {
          val prev = whole.lastOrNull()
          if (
            prev != null &&
            piece(prev) &&
            piece(block) &&
            prev.label == block.label &&
            block.start == prev.end + 1 &&
            block.start % model.bitsPerRow == 0
          ) {
            prev.end = block.end
            prev.bits = prev.end - prev.start
          } else {
            whole.add(PacketBlock(block.start, block.end, block.bits, block.label))
          }
        }
      }
      val splitRows = ArrayList<MutableList<PacketBlock>>()
      for (block in whole) {
        var start = block.start
        while (start <= block.end) {
          val end = min(block.end, (start / bitsPerRow + 1) * bitsPerRow - 1)
          val index = start / bitsPerRow
          while (splitRows.size <= index) splitRows.add(ArrayList())
          splitRows[index].add(PacketBlock(start, end, block.bits, block.label))
          start = end + 1
        }
      }
      rows = splitRows
    }

    val labels = IdentityHashMap<PacketBlock, Label>()
    if (down) {
      for (row in rows) {
        for (block in row) {
          val room = max(1.0, (block.end - block.start + 1) * bitWidth - min(paddingX, bitWidth - 1.0) - 6.0)
          val label = LiteralLabel.literalLabel(
            JsHelpers.jsTrim(io.pele.text.Entities.decodeEntities(block.label)),
            measurer,
            labelSizeD,
            room,
          )
          labels[block] = label
        }
      }
    }

    val numbers = if (showBits) bitSizeD + 4.0 else 0.0
    val rowHeights = DoubleArray(rows.size) { idx ->
      var height = rowHeight
      if (down) {
        for (block in rows[idx]) {
          height = max(height, (labels[block]?.height ?: 0.0) + 10.0)
        }
      }
      height
    }
    val tops = DoubleArray(rows.size)
    var rowsHeight = 0.0
    for (idx in rowHeights.indices) {
      tops[idx] = rowsHeight
      rowsHeight += numbers + rowHeights[idx] + paddingY
    }
    if (rows.isNotEmpty()) rowsHeight -= paddingY
    val gap = min(paddingX, bitWidth - 1.0)
    val width = if (rows.isNotEmpty()) bitsPerRow * bitWidth - gap else 0.0
    val title = LabelLayout.layoutLabel(
      model.title,
      false,
      measurer,
      size,
      if (down) FitWidth.titleRoom(options) else 4000.0,
      TextStyle.BOLD,
    )
    val titleHeight = if (title.height > 0.0) title.height + (if (rowsHeight > 0.0) 12.0 else 0.0) else 0.0

    val fits = HashMap<String, HashMap<Double, io.pele.diagrams.common.FittedText?>>()
    fun fit(label: String, maxRoom: Double): io.pele.diagrams.common.FittedText? {
      val byWidth = fits.getOrPut(label) { HashMap() }
      if (!byWidth.containsKey(maxRoom)) {
        byWidth[maxRoom] = FitText.fitText(
          JsHelpers.jsTrim(io.pele.text.Entities.decodeEntities(label)),
          maxRoom,
          labelSizeD,
          JsHelpers.jsRound(size * 0.5),
          measurer,
        )
      }
      return byWidth[maxRoom]
    }

    val left = pad + max(0.0, (title.width - width) / 2.0)
    val fields = StringBuilder()
    val bits = StringBuilder()
    for (index in rows.indices) {
      val row = rows[index]
      val y = pad + tops[index] + numbers
      val rh = rowHeights[index]
      for (block in row) {
        val count = block.end - block.start + 1
        val first = block.start % bitsPerRow
        val x = left + (if (descending) bitsPerRow - first - count else first) * bitWidth
        val w = count * bitWidth - gap
        val text = if (down) null else fit(block.label, w - 6.0)
        fields
          .append("<g class=\"pele-node\" data-id=\"${block.start}-${block.end}\">")
          .append("<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(w)}\" height=\"${num(rh)}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>")
        if (down) {
          fields.append(labelSvg(labels[block]!!, x + w / 2.0, y + rh / 2.0, ""))
        } else if (text != null && text.size <= rh) {
          val fsAttr = if (text.size == labelSizeD) "" else " font-size=\"${num(text.size)}\""
          fields.append("<text x=\"${num(x + w / 2.0)}\" y=\"${num(y + rh / 2.0 + text.size * 0.35)}\"$fsAttr>${esc(text.text)}</text>")
        }
        fields.append("</g>")
        if (!showBits) continue
        val leading = if (descending) block.end else block.start
        val trailing = if (descending) block.start else block.end
        if (count == 1) {
          bits.append("<text x=\"${num(x + w / 2.0)}\" y=\"${num(y - 4.0)}\" text-anchor=\"middle\">$leading</text>")
        } else {
          bits
            .append("<text x=\"${num(x)}\" y=\"${num(y - 4.0)}\">$leading</text>")
            .append("<text x=\"${num(x + w)}\" y=\"${num(y - 4.0)}\" text-anchor=\"end\">$trailing</text>")
        }
      }
    }

    val totalWidth = ceil(max(width, title.width) + 2.0 * pad).toInt()
    val totalHeight = ceil(rowsHeight + titleHeight + 2.0 * pad).toInt()
    val content =
      (if (fields.isNotEmpty()) "<g class=\"pele-packet-fields\" font-size=\"$labelSize\" text-anchor=\"middle\">$fields</g>" else "") +
        (if (bits.isNotEmpty()) "<g class=\"pele-packet-bits\" font-size=\"$bitSize\" fill=\"var(--_m)\">$bits</g>" else "") +
        labelSvg(title, totalWidth / 2.0, totalHeight - pad - title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"")

    val svg = Root.svgDocument(
      type = "packet",
      width = totalWidth,
      height = totalHeight,
      fontSize = size,
      options = options,
      acc = Accessible(model.accTitle, model.accDescr),
      content = content,
    )
    return Rendered(svg = svg, width = totalWidth, height = totalHeight, links = mutableListOf())
  }
}

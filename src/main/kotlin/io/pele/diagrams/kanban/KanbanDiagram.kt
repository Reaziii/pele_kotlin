package io.pele.diagrams.kanban

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.IconSvg
import io.pele.diagrams.common.Outline
import io.pele.diagrams.common.OutlineDb
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.SvgBuilder.textStyle
import io.pele.svg.Theme
import io.pele.svg.TitleSvg
import io.pele.text.Icons
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.Span
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.IconResolver
import io.pele.types.LinkInfo
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import io.pele.util.UrlSanitizer
import io.pele.util.Yaml
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal open class KanbanNode(
  val id: String,
  val level: Int,
  var label: String,
  var icon: String? = null,
  var assigned: String? = null,
  var ticket: String? = null,
  var priority: String? = null,
  var cssClasses: String? = null,
)

internal class KanbanSection(
  id: String,
  level: Int,
  label: String,
  icon: String? = null,
  assigned: String? = null,
  ticket: String? = null,
  priority: String? = null,
  cssClasses: String? = null,
  val items: MutableList<KanbanNode> = ArrayList(),
) : KanbanNode(id, level, label, icon, assigned, ticket, priority, cssClasses)

internal class KanbanDb : OutlineDb, DiagramModel {
  override val type: DiagramType = DiagramType.KANBAN
  var title: String? = null
  val sections: MutableList<KanbanSection> = ArrayList()
  private var last: KanbanNode? = null
  private var sectionLevel = 0
  private var misplaced: KanbanNode? = null

  override fun getType(start: String, end: String): Int = Outline.getType(start, end)

  private fun yamlString(v: Any?): String? {
    if (v == null || v == false || v == "") return null
    if (v is Double) {
      if (v == 0.0 || v.isNaN()) return null
      return JsHelpers.jsNumberString(v)
    }
    return v.toString()
  }

  override fun addNode(level: Int, id: String, descr: String, type: Int, shapeData: String?) {
    var nodeLabel = descr
    var nodeIcon: String? = null
    var nodeAssigned: String? = null
    var nodeTicket: String? = null
    var nodePriority: String? = null

    if (shapeData != null) {
      val yaml = if (shapeData.contains('\n')) shapeData + "\n" else "{\n" + shapeData + "\n}"
      val doc = try {
        Yaml.parseYaml(yaml)
      } catch (e: Exception) {
        throw PeleError(
          "Metadata of \"$id\" is not valid YAML. ${e.message ?: ""}",
          PeleErrorCode.SYNTAX,
          PeleErrorInfo(type = "kanban"),
        )
      }
      if (doc is Map<*, *>) {
        val shape = yamlString(doc["shape"]) ?: ""
        if (shape != shape.lowercase() || shape.contains('_')) {
          throw PeleError(
            "No such shape: $shape. Shape names should be lowercase.",
            PeleErrorCode.SEMANTIC,
            PeleErrorInfo(type = "kanban"),
          )
        }
        yamlString(doc["label"])?.let { nodeLabel = it }
        yamlString(doc["icon"])?.let { nodeIcon = it }
        yamlString(doc["assigned"])?.let { nodeAssigned = it }
        yamlString(doc["ticket"])?.let { nodeTicket = it }
        yamlString(doc["priority"])?.let { nodePriority = it }
      }
    }

    misplaced?.let { m ->
      throw PeleError(
        "Items without section detected, found section (\"${m.label}\")",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "kanban"),
      )
    }

    if (sections.isEmpty()) sectionLevel = level
    if (level == sectionLevel) {
      val section = KanbanSection(id, level, nodeLabel, nodeIcon, nodeAssigned, nodeTicket, nodePriority)
      sections.add(section)
      last = section
    } else {
      val node = KanbanNode(id, level, nodeLabel, nodeIcon, nodeAssigned, nodeTicket, nodePriority)
      sections.last().items.add(node)
      last = node
      if (level < sectionLevel) misplaced = node
    }
  }

  override fun decorateNode(icon: String?, className: String?) {
    val node = last ?: return
    if (!icon.isNullOrEmpty()) node.icon = icon
    if (!className.isNullOrEmpty()) node.cssClasses = className
  }
}

internal object KanbanDiagram : Diagram<KanbanDb> {
  override val type: DiagramType = DiagramType.KANBAN
  override val math: Boolean = true

  private const val COLUMN_GAP = 12.0
  private const val COLUMN_PAD = 8.0
  private const val CARD_PAD = 10.0
  private const val CARD_GAP = 8.0
  private const val META_GAP = 4.0
  private const val ICON_GAP = 6.0

  private val PRIORITY = mapOf(
    "very high" to "stroke=\"${Theme.CRITICAL}\"",
    "high" to "stroke=\"${Theme.CRITICAL}\" opacity=\"0.5\"",
    "low" to "stroke=\"var(--_m)\" opacity=\"0.5\"",
    "very low" to "stroke=\"var(--_m)\"",
  )

  private fun hasIcon(name: String?): Boolean = !name.isNullOrEmpty() && Icons.iconMarkup(name).isNotEmpty()

  private fun fitLabel(
    raw: String?,
    markdown: Boolean,
    measurer: TextMeasurer,
    size: Double,
    maxRoom: Double,
    base: Int = 0,
  ): Label {
    val label = LabelLayout.layoutLabel(raw, markdown, measurer, size, maxRoom, base)
    if (label.width <= maxRoom) return label
    val lines = ArrayList<List<Span>>()
    val widths = ArrayList<Double>()
    var widest = 0.0
    var line: MutableList<Span> = ArrayList()
    var width = 0.0
    fun commit() {
      lines.add(line)
      widths.add(width)
      widest = max(widest, width)
      line = ArrayList()
      width = 0.0
    }
    for (i in label.lines.indices) {
      if (label.widths[i] <= maxRoom) {
        line = label.lines[i].toMutableList()
        width = label.widths[i]
        commit()
        continue
      }
      for (span in label.lines[i]) {
        if (span.icon != null || span.math != null) {
          if (width > 0.0 && width + span.width > maxRoom) commit()
          line.add(span)
          width += span.width
          continue
        }
        val text = StringBuilder()
        var from = width
        var k = 0
        while (k < span.text.length) {
          val cp = span.text.codePointAt(k)
          val count = Character.charCount(cp)
          val ch = span.text.substring(k, k + count)
          k += count
          val w = measurer.width(ch, size, span.style)
          if (width > 0.0 && width + w > maxRoom) {
            if (text.isNotEmpty()) line.add(Span(text.toString(), span.style, width - from))
            commit()
            text.setLength(0)
            from = 0.0
          }
          text.append(ch)
          width += w
        }
        if (text.isNotEmpty()) line.add(Span(text.toString(), span.style, width - from))
      }
      commit()
    }
    val fitted = label.copy(lines = lines, widths = widths, width = widest, height = lines.size * label.lineHeight)
    return if (label.heights != null) LabelLayout.withHeights(fitted) else fitted
  }

  private fun textBlock(
    label: Label,
    x: Double,
    y: Double,
    attrs: String,
    icons: IconResolver?,
    end: Boolean = false,
  ): String {
    val out = StringBuilder()
    for (i in label.lines.indices) {
      val line = label.lines[i]
      val cy = y + LabelLayout.lineMiddle(label, i)
      if (
        line.size == 1 &&
        line[0].icon == null &&
        line[0].math == null &&
        (line[0].style and (TextStyle.SUB or TextStyle.SUP or TextStyle.UNDERLINE)) == 0
      ) {
        val anchor = if (end) " text-anchor=\"end\"" else ""
        out.append("<text${textStyle(attrs, line[0].style)} x=\"${num(x)}\" y=\"${num(cy + label.size * 0.35)}\"$anchor>${esc(line[0].text)}</text>")
      } else {
        val width = label.widths[i]
        out.append(labelSvg(LabelLayout.labelLine(label, i), x + (if (end) -width else width) / 2.0, cy, attrs, icons))
      }
    }
    return out.toString()
  }

  private class Card(
    val item: KanbanNode,
    val label: Label,
    val ticket: Label,
    val assigned: Label,
    val meta: Double,
    val height: Double,
  )

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): KanbanDb {
    val db = KanbanDb()
    db.title = title
    Outline.parseOutline(source, db, true)
    return db
  }

  override fun render(model: KanbanDb, config: Config, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRoundLong(size * 0.875)
    val smallD = small.toDouble()
    val line = JsHelpers.jsRound(size * 1.5)
    val smallLine = JsHelpers.jsRound(smallD * 1.5)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val icons = options.icons
    val conf = config["kanban"] as? Map<*, *>
    val sectionWidth = conf?.get("sectionWidth")
    val glyph = smallD * 1.25

    var mathWidth = 0.0
    fun holds(raw: String?, fontSize: Double, reserved: Double) {
      if (raw == null || !raw.contains("$$")) return
      for (spans in LabelLayout.layoutLabel(raw, true, measurer, fontSize, Double.POSITIVE_INFINITY).lines) {
        for (span in spans) {
          if (span.math != null) mathWidth = max(mathWidth, span.math.width + reserved)
        }
      }
    }
    for (section in model.sections) {
      val countW = measurer.width(section.items.size.toString(), smallD, 0)
      holds(section.label, size, 2.0 * COLUMN_PAD + 8.0 + countW + 12.0 + (if (hasIcon(section.icon)) glyph + ICON_GAP else 0.0))
      for (item in section.items) {
        val reserved = 2.0 * (COLUMN_PAD + CARD_PAD)
        holds(item.label, smallD, reserved + (if (hasIcon(item.icon)) glyph + ICON_GAP else 0.0))
        holds(item.ticket, smallD, reserved)
        holds(item.assigned, smallD, reserved)
      }
    }

    val ownWidth = max(
      if (sectionWidth is Number && sectionWidth.toDouble() > 0.0) {
        min(max(sectionWidth.toDouble(), 80.0), 2000.0)
      } else {
        200.0
      },
      ceil(mathWidth),
    )
    val room = if (options.maxWidth != null && options.maxWidth > 0.0) options.maxWidth - 2.0 * pad else Double.POSITIVE_INFINITY
    val count = model.sections.size
    val fits = count * (ownWidth + COLUMN_GAP) - COLUMN_GAP <= room
    val perRow = if (fits) max(count, 1) else max(1, floor((room + COLUMN_GAP) / (ownWidth + COLUMN_GAP)).toInt())
    val columnWidth = if (fits) {
      ownWidth
    } else {
      max(
        min(ownWidth, room),
        max(
          min(floor((room + COLUMN_GAP) / perRow) - COLUMN_GAP, ownWidth * 2.0),
          ceil(mathWidth),
        ),
      )
    }
    val baseUrl = (conf?.get("ticketBaseUrl") as? String) ?: ""
    val cardWidth = columnWidth - 2.0 * COLUMN_PAD
    val textWidth = cardWidth - 2.0 * CARD_PAD
    val links = ArrayList<LinkInfo>()
    val sections = model.sections
    val titles = ArrayList<Label>(sections.size)
    val countWidths = DoubleArray(sections.size)
    val cards = ArrayList<List<Card>>(sections.size)
    var headHeight = line
    val bodyHeights = DoubleArray(sections.size)

    for (idx in sections.indices) {
      val section = sections[idx]
      val countWidth = measurer.width(section.items.size.toString(), smallD, 0)
      val reserved = countWidth + 12.0 + (if (hasIcon(section.icon)) glyph + ICON_GAP else 0.0)
      val title = fitLabel(section.label, true, measurer, size, cardWidth - 8.0 - reserved, TextStyle.BOLD)
      headHeight = max(headHeight, title.height)
      countWidths[idx] = countWidth
      titles.add(title)
      val list = ArrayList<Card>(section.items.size)
      var height = 0.0
      for (item in section.items) {
        val label = fitLabel(item.label, true, measurer, smallD, textWidth - (if (hasIcon(item.icon)) glyph + ICON_GAP else 0.0))
        val ticket = fitLabel(item.ticket, false, measurer, smallD, textWidth)
        val assigned = fitLabel(item.assigned, false, measurer, smallD, textWidth)
        val meta = if (ticket.width + assigned.width + 8.0 > textWidth) {
          ticket.height + assigned.height
        } else {
          max(ticket.height, assigned.height)
        }
        val cardHeight = 2.0 * CARD_PAD + max(label.height, smallLine) + (if (meta != 0.0) META_GAP + meta else 0.0)
        list.add(Card(item, label, ticket, assigned, meta, cardHeight))
        height += cardHeight + CARD_GAP
      }
      cards.add(list)
      bodyHeights[idx] = height
    }

    headHeight += 2.0 * COLUMN_PAD
    val rowHeights = ArrayList<Double>()
    val rowTops = ArrayList<Double>()
    run {
      var first = 0
      var y = 0.0
      while (first < sections.size) {
        var tallest = CARD_GAP
        for (idx in first until min(first + perRow, sections.size)) {
          tallest = max(tallest, bodyHeights[idx])
        }
        rowTops.add(y)
        rowHeights.add(headHeight + tallest)
        y += headHeight + tallest + COLUMN_GAP
        first += perRow
      }
    }

    val boardHeight = if (rowHeights.isNotEmpty()) rowTops.last() + rowHeights.last() else 0.0
    val title = TitleSvg.titleLabel(model.title, measurer, size, FitWidth.titleRoom(options))
    val titleHeight = if (title.height > 0.0) title.height + 16.0 else 0.0
    val boardWidth = max(min(sections.size, perRow) * (columnWidth + COLUMN_GAP) - COLUMN_GAP, 0.0)
    val width = max(boardWidth, title.width)
    val left = pad + (width - boardWidth) / 2.0
    val edge = columnWidth - COLUMN_PAD - 4.0
    val colWStr = JsHelpers.jsNumberString(columnWidth)
    val cardWStr = JsHelpers.jsNumberString(cardWidth)
    val edgeStr = JsHelpers.jsNumberString(edge)
    val colPadStr = JsHelpers.jsNumberString(COLUMN_PAD)
    val out = StringBuilder()

    for (index in sections.indices) {
      val section = sections[index]
      val row = index / perRow
      val body = StringBuilder()
      body
        .append("<rect width=\"$colWStr\" height=\"${num(rowHeights[row])}\" fill=\"var(--_s)\"${Theme.ROUNDED}/>")
        .append(textBlock(titles[index], COLUMN_PAD + 4.0, COLUMN_PAD, " class=\"pele-cluster-label\" font-weight=\"var(--_hw)\"", icons))
        .append("<text class=\"pele-count\" x=\"$edgeStr\" y=\"${num(COLUMN_PAD + line / 2.0 + smallD * 0.35)}\" text-anchor=\"end\" font-size=\"$small\" fill=\"var(--_m)\">${section.items.size}</text>")
      if (hasIcon(section.icon)) {
        body.append(IconSvg.iconSvg(section.icon!!, edge - countWidths[index] - ICON_GAP - glyph, COLUMN_PAD + (line - glyph) / 2.0, glyph, icons))
      }
      var y = headHeight
      for (card in cards[index]) {
        val item = card.item
        val priority = JsHelpers.jsTrim(item.priority ?: "").lowercase()
        val color = PRIORITY[priority]
        val inner = StringBuilder()
        inner.append("<rect width=\"$cardWStr\" height=\"${num(card.height)}\" fill=\"var(--_bg)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>")
        if (color != null) {
          inner.append("<path class=\"pele-priority\" d=\"M2.5,5V${num(card.height - 5.0)}\" fill=\"none\" $color stroke-width=\"3\" stroke-linecap=\"round\"/>")
        }
        inner.append(textBlock(card.label, CARD_PAD, CARD_PAD, " class=\"pele-label\"", icons))
        if (hasIcon(item.icon)) {
          inner.append(IconSvg.iconSvg(item.icon!!, cardWidth - CARD_PAD - glyph, CARD_PAD + (smallLine - glyph) / 2.0, glyph, icons))
        }
        val bottom = card.height - CARD_PAD
        val ticket = item.ticket
        if (!ticket.isNullOrEmpty()) {
          val top = bottom - card.meta
          val href = if (baseUrl.isNotEmpty()) {
            UrlSanitizer.linkUrl(UrlSanitizer.safeUrl(baseUrl.replace("#TICKET#", ticket)), options)
          } else {
            null
          }
          if (href == null) {
            inner.append(textBlock(card.ticket, CARD_PAD, top, " class=\"pele-ticket\" fill=\"var(--_m)\"", icons))
          } else {
            inner
              .append("<a href=\"${esc(href)}\" target=\"_blank\"${UrlSanitizer.relAttr(options)}>")
              .append(textBlock(card.ticket, CARD_PAD, top, " class=\"pele-ticket\" fill=\"var(--_c)\"", icons))
              .append("</a>")
            links.add(LinkInfo(item.id, href, internal = false))
          }
        }
        if (!item.assigned.isNullOrEmpty()) {
          inner.append(textBlock(card.assigned, cardWidth - CARD_PAD, bottom - card.assigned.height, " class=\"pele-assigned\" fill=\"var(--_m)\"", icons, end = true))
        }
        val prioClass = if (color == null) "" else " pele-priority-${priority.replace(' ', '-')}"
        body.append(
          "<g class=\"pele-node pele-card$prioClass${Theme.classNames(item.cssClasses ?: "")}\" data-id=\"${escText(item.id)}\" transform=\"translate($colPadStr,${num(y)})\" font-size=\"$small\">$inner</g>",
        )
        y += card.height + CARD_GAP
      }
      out.append(
        "<g class=\"pele-cluster pele-column${Theme.classNames(section.cssClasses ?: "")}\" data-id=\"${escText(section.id)}\" transform=\"translate(${num(left + (index % perRow) * (columnWidth + COLUMN_GAP))},${num(pad + titleHeight + rowTops[row])})\">$body</g>",
      )
    }

    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val totalHeight = ceil(boardHeight + titleHeight + 2.0 * pad).toInt()
    val content = labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") + out
    val svg = Root.svgDocument(
      type = "kanban",
      width = totalWidth,
      height = totalHeight,
      fontSize = size,
      options = options,
      acc = Accessible(),
      content = content,
    )
    return Rendered(svg = svg, width = totalWidth, height = totalHeight, links = links)
  }
}

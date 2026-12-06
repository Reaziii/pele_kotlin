package io.pele.diagrams.info

import io.pele.detect.DiagramType
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.TokenScanner
import io.pele.svg.Accessible
import io.pele.svg.Root
import io.pele.svg.SvgBuilder
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.max

internal data class InfoAst(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
)

internal data class InfoModel(
  override val type: DiagramType = DiagramType.INFO,
  val title: String? = null,
  val accTitle: String? = null,
  val accDescr: String? = null,
) : DiagramModel

private object InfoT {
  const val SHOW_INFO = 0
  const val INFO = 1
  const val ACC_DESCR = 2
  const val ACC_TITLE = 3
  const val TITLE = 4
  const val NEWLINE = 5
}

private val INFO_TOKENS = listOf(
  TokenScanner.keyword("showInfo"),
  TokenScanner.keyword("info"),
  TokenScanner.ACC_DESCR,
  TokenScanner.ACC_TITLE,
  TokenScanner.TITLE,
  TokenScanner.NEWLINE,
  TokenScanner.WHITESPACE,
  TokenScanner.YAML,
  TokenScanner.DIRECTIVE,
  TokenScanner.SINGLE_LINE_COMMENT,
)

private val RE_LEAD_WS = Pattern.compile("^\\s+")
private val RE_NL_WS = Pattern.compile("\\n\\s+")
private const val PELE_VERSION = "1.13.0"

internal object InfoDiagram : Diagram<InfoModel> {
  override val type: DiagramType = DiagramType.INFO

  private fun parseInfo(src: String): InfoAst {
    val r = Reader(TokenScanner.tokenize(src, INFO_TOKENS, "info"), INFO_TOKENS, "info")
    val ast = InfoAst()
    while (r.kind == InfoT.NEWLINE) r.i++
    r.expect(InfoT.INFO)
    while (r.kind == InfoT.NEWLINE) r.i++
    if (r.accept(InfoT.SHOW_INFO)) {
      while (r.kind == InfoT.NEWLINE) r.i++
    }
    while (r.kind != -1) {
      when (r.kind) {
        InfoT.ACC_DESCR -> ast.accDescr = TokenScanner.accDescrValue(r.take())
        InfoT.ACC_TITLE -> ast.accTitle = TokenScanner.accTitleValue(r.take())
        InfoT.TITLE -> ast.title = TokenScanner.titleValue(r.take())
        else -> r.fail("a title or the end of input")
      }
      if (r.kind == -1) break
      if (r.kind != InfoT.NEWLINE) r.fail("a line break or the end of input")
      while (r.kind == InfoT.NEWLINE) r.i++
    }
    return ast
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): InfoModel {
    val ast = parseInfo(source)
    return InfoModel(
      title = if (!ast.title.isNullOrEmpty()) ast.title else title,
      accTitle = ast.accTitle?.let { RE_LEAD_WS.matcher(it).replaceFirst("") },
      accDescr = ast.accDescr?.let { RE_NL_WS.matcher(it).replaceAll("\n") },
    )
  }

  override fun render(model: InfoModel, config: Config, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 8.0 else 0.0
    val text = LabelLayout.layoutLabel("Pele v$PELE_VERSION", false, measurer, size, 4000.0)
    val width = ceil(max(title.width, text.width) + 2.0 * pad).toInt()
    val height = ceil(titleHeight + text.height + 2.0 * pad).toInt()
    val content =
      SvgBuilder.labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        SvgBuilder.labelSvg(text, width / 2.0, pad + titleHeight + text.height / 2.0, " class=\"pele-version\" fill=\"var(--_m)\"")
    val svg = Root.svgDocument(
      type = "info",
      width = width,
      height = height,
      fontSize = size,
      options = options,
      acc = Accessible(model.accTitle, model.accDescr),
      content = content,
    )
    return Rendered(svg = svg, width = width, height = height, links = mutableListOf())
  }
}

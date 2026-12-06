package io.pele.diagrams.treeview

import io.pele.detect.DiagramType
import io.pele.diagrams.common.AccDescr
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.LiteralLabel
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.Scanner
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.locate
import io.pele.svg.Accessible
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
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.MonospacePart
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.Chars
import io.pele.util.JsHelpers
import java.util.IdentityHashMap
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private object TreeViewBoxDrawing {
  private val ALL_BOX_CHARS = Pattern.compile("[─━│┃└┗├┣]")
  private val BRANCH_CHAR = Pattern.compile("[└┗├┣]")
  private val DASH_CHAR = Pattern.compile("[─━]")
  private val DECORATION_ONLY = Pattern.compile("^[\\s│┃]+$")
  private val BOX_ONLY = Pattern.compile("^[\\s─━│┃└┗├┣]+$")
  private val METADATA_LINE = Pattern.compile("^\\s*(title[\\t ]|accTitle[\\t ]*:|accDescr[\\t ]*[:{])")
  private val COMMENT_LINE = Pattern.compile("^\\s*%%")
  private val LEAD_WS = Pattern.compile("^\\s+")
  private val RE_LINE = Pattern.compile("\\bline\\s+(\\d+)\\b", Pattern.CASE_INSENSITIVE)
  private const val INDENT_UNIT = "    "

  class PreprocessResult(
    val text: String,
    val lineMap: Map<Int, Int>,
    val columns: Map<Int, (Int) -> Int>,
  )

  private fun isBoxDrawingFormat(lines: List<String>): Boolean =
    lines.any { ALL_BOX_CHARS.matcher(it).find() }

  private fun inferSegmentWidth(contentLines: List<String>): Int {
    for (line in contentLines) {
      val m = BRANCH_CHAR.matcher(line)
      if (m.find() && m.start() > 0) return m.start()
    }
    return 4
  }

  fun remapErrorLines(message: String, lineMap: Map<Int, Int>): String {
    val m = RE_LINE.matcher(message)
    val sb = StringBuffer()
    while (m.find()) {
      val lineNum = m.group(1).toIntOrNull()
      val original = if (lineNum != null) lineMap[lineNum] else null
      m.appendReplacement(sb, if (original != null) "line $original" else m.group(0))
    }
    m.appendTail(sb)
    return sb.toString()
  }

  fun lineStart(text: String, line: Int): Int {
    var at = 0
    for (n in 1 until line) at = text.indexOf('\n', at) + 1
    return at
  }

  private fun fail(input: String, index: Int, message: String): Nothing {
    val loc = locate(input, lineStart(input, index + 1))
    throw PeleError("Line ${loc.line}: $message", PeleErrorCode.SYNTAX, PeleErrorInfo(type = "treeView", line = loc.line))
  }

  private fun beforeTabs(line: String, at: Int): Int {
    var i = 0
    var n = 0
    while (i < line.length && n < at) {
      n += if (line[i] == '\t') 4 else 1
      i++
    }
    return i
  }

  fun preprocessBoxDrawing(input: String): PreprocessResult {
    val lineMap = HashMap<Int, Int>()
    val columns = HashMap<Int, (Int) -> Int>()
    if (!ALL_BOX_CHARS.matcher(input).find()) return PreprocessResult(input, lineMap, columns)
    val lines = input.split('\n')

    var keywordIdx = -1
    for (i in lines.indices) {
      if (JsHelpers.jsTrim(lines[i]) == "treeView-beta") {
        keywordIdx = i
        break
      }
    }
    if (keywordIdx == -1) return PreprocessResult(input, lineMap, columns)

    fun passes(line: String): Boolean =
      JsHelpers.jsTrim(line).isEmpty() || COMMENT_LINE.matcher(line).find() || METADATA_LINE.matcher(line).find()

    val contentLines = ArrayList<String>()
    for (i in keywordIdx + 1 until lines.size) {
      val line = lines[i]
      if (passes(line) || DECORATION_ONLY.matcher(line).matches()) continue
      contentLines.add(line.replace("\t", "    "))
    }
    if (!isBoxDrawingFormat(contentLines)) return PreprocessResult(input, lineMap, columns)

    val segmentWidth = inferSegmentWidth(contentLines)
    val out = ArrayList<String>()
    fun keep(text: String, index: Int, column: ((Int) -> Int)? = null) {
      out.add(text)
      lineMap[out.size] = index + 1
      if (column != null) columns[out.size] = column
    }

    for (i in 0..keywordIdx) keep(lines[i], i)
    for (i in keywordIdx + 1 until lines.size) {
      val line = lines[i]
      if (passes(line)) {
        keep(line, i)
        continue
      }
      if (DECORATION_ONLY.matcher(line).matches()) continue

      val normalized = line.replace("\t", "    ")
      val branch = BRANCH_CHAR.matcher(normalized)
      if (branch.find()) {
        val branchIdx = branch.start()
        val depth = JsHelpers.jsRound(branchIdx.toDouble() / segmentWidth.toDouble()).toInt() + 1
        var pos = branchIdx + 1
        while (pos < normalized.length && DASH_CHAR.matcher(normalized.substring(pos, pos + 1)).matches()) pos++
        while (pos < normalized.length && normalized[pos] == ' ') pos++
        val content = JsHelpers.jsTrimEnd(normalized.substring(pos))
        if (content.isEmpty()) {
          fail(input, i, "Empty node — expected a filename or directory name after the box-drawing prefix")
        }
        val indent = INDENT_UNIT.repeat(depth)
        keep(indent + content, i) { at -> beforeTabs(line, pos + max(at - indent.length, 0)) }
      } else if (BOX_ONLY.matcher(normalized).matches()) {
        continue
      } else if (ALL_BOX_CHARS.matcher(normalized).find()) {
        keep(line, i)
      } else if (LEAD_WS.matcher(normalized).find()) {
        fail(
          input,
          i,
          "Unexpected indentation without box-drawing characters. In box-drawing format, use ├── or └── prefixes for indented nodes.",
        )
      } else {
        keep(line, i)
      }
    }
    return PreprocessResult(out.joinToString("\n"), lineMap, columns)
  }
}

private object TreeViewTokens {
  const val KEYWORD = 0
  const val ACC_DESCR = 1
  const val ACC_TITLE = 2
  const val TITLE = 3
  const val CLASS_ANNOTATION = 4
  const val ICON_ANNOTATION = 5
  const val DESC_ANNOTATION = 6
  const val INDENTATION = 7
  const val QUOTED_NAME = 8
  const val WS = 9
  const val COMMENT = 10
  const val NEWLINE = 11
  const val BARE_NAME = 12

  private fun annotationAt(src: String, at: Int): Boolean {
    if (src.startsWith("##", at) || src.startsWith("icon(", at)) return true
    if (!src.startsWith(":::", at)) return false
    var i = at + 3
    while (i < src.length && Chars.isBlank(src[i].code)) i++
    val c = JsHelpers.charCodeAt(src, i)
    return c in 65..90 || c in 97..122 || c == 95
  }

  private val matchBareName: Scanner = { src, at, _ ->
    val first = JsHelpers.charCodeAt(src, at)
    if (first < 0 || Chars.isBlank(first) || first == 10 || first == 13 || first == 34 || first == 39 ||
      src.startsWith(":::", at) || src.startsWith("icon(", at) || src.startsWith("##", at)
    ) {
      -1
    } else {
      val n = src.length
      var i = at + 1
      while (i < n) {
        val c = src[i].code
        if (c == 10 || c == 13) break
        if (Chars.isBlank(c)) {
          var j = i + 1
          while (j < n && Chars.isBlank(src[j].code)) j++
          if (annotationAt(src, j)) break
          i = j
        } else {
          i++
        }
      }
      i
    }
  }

  private val BARE_NAME_TOKEN = TokenType(
    name = "BARE_NAME",
    pattern = Pattern.compile("(?!:::|icon\\(|##)[^ \\t\\n\\r\"'](?:(?![ \\t]+:::[ \\t]*[A-Za-z_]|[ \\t]+icon\\(|[ \\t]+##)[^\\n\\r])*"),
    match = matchBareName,
  )

  val TOKENS: List<TokenType> = listOf(
    TokenScanner.keyword("treeView-beta").copy(longer = listOf(BARE_NAME_TOKEN)),
    AccDescr.accDescr(),
    TokenScanner.ACC_TITLE,
    TokenScanner.titleBefore("(?!%%)[^\\n\\r]"),
    TokenType("CLASS_ANNOTATION", pattern = Pattern.compile("[ \\t]+:::[ \\t]*[A-Za-z_][\\w-]*"), first = " \t"),
    TokenType("ICON_ANNOTATION", pattern = Pattern.compile("[ \\t]+icon\\([\\w-]*(?::[\\w-]+)?\\)"), first = " \t"),
    TokenType("DESC_ANNOTATION", pattern = Pattern.compile("[ \\t]+##[^\\n\\r]*"), first = " \t"),
    TokenType("INDENTATION", pattern = Pattern.compile("[ \\t]+"), first = " \t"),
    TokenType("QUOTED_NAME", pattern = Pattern.compile("\"[^\"]*\"|'[^']*'"), first = "\"'"),
    TokenType("WS", pattern = Pattern.compile("[ \\t]+"), hidden = true, first = " \t"),
    TokenType("ML_COMMENT", pattern = Pattern.compile("%%[^\\n]*"), hidden = true, first = "%"),
    TokenType("NL", pattern = Pattern.compile("\\r?\\n"), hidden = true, first = "\r\n"),
    BARE_NAME_TOKEN,
  )
}

private class TreeNodeAst(
  var indent: Int? = null,
  var name: String = "",
  var classAnnotation: String? = null,
  var iconAnnotation: String? = null,
  var descAnnotation: String? = null,
)

private class TreeViewAst(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  val nodes: MutableList<TreeNodeAst> = ArrayList(),
)

private object TreeViewParser {
  private fun trimBlanksEnd(text: String): String {
    var end = text.length
    while (end > 0 && Chars.isBlank(text[end - 1].code)) end--
    return if (end == text.length) text else text.substring(0, end)
  }

  private fun convertValue(rule: String, input: String): String {
    return when (rule) {
      "CLASS_ANNOTATION" -> JsHelpers.jsTrim(JsHelpers.jsTrim(input).substring(3))
      "ICON_ANNOTATION" -> {
        val trimmed = JsHelpers.jsTrim(input)
        trimmed.substring(5, trimmed.length - 1)
      }
      "DESC_ANNOTATION" -> JsHelpers.jsTrim(JsHelpers.jsTrim(input).substring(2))
      else -> input
    }
  }

  fun parse(src: String): TreeViewAst {
    val r = Reader(TokenScanner.tokenize(src, TreeViewTokens.TOKENS, "treeView"), TreeViewTokens.TOKENS, "treeView")
    val ast = TreeViewAst()
    r.expect(TreeViewTokens.KEYWORD)
    while (true) {
      when (r.kind) {
        TreeViewTokens.ACC_DESCR -> ast.accDescr = TokenScanner.accDescrValue(r.take())
        TreeViewTokens.ACC_TITLE -> ast.accTitle = TokenScanner.accTitleValue(r.take())
        TreeViewTokens.TITLE -> ast.title = TokenScanner.titleValue(r.take())
        else -> break
      }
    }
    while (r.kind != -1) {
      val node = TreeNodeAst()
      if (r.kind == TreeViewTokens.INDENTATION) node.indent = r.take().length
      when (r.kind) {
        TreeViewTokens.QUOTED_NAME -> {
          val text = r.take()
          node.name = text.substring(1, text.length - 1)
        }
        TreeViewTokens.BARE_NAME -> node.name = trimBlanksEnd(r.take())
        else -> r.fail("a name")
      }
      while (true) {
        when (r.kind) {
          TreeViewTokens.CLASS_ANNOTATION -> node.classAnnotation = convertValue("CLASS_ANNOTATION", r.take())
          TreeViewTokens.ICON_ANNOTATION -> node.iconAnnotation = convertValue("ICON_ANNOTATION", r.take())
          TreeViewTokens.DESC_ANNOTATION -> node.descAnnotation = convertValue("DESC_ANNOTATION", r.take())
          else -> break
        }
      }
      ast.nodes.add(node)
    }
    return ast
  }
}

internal class TreeNode(
  val id: Int,
  val level: Int,
  val name: String,
  val isDirectory: Boolean,
  val icon: String? = null,
  val cssClass: String? = null,
  val description: String? = null,
  val children: MutableList<TreeNode> = ArrayList(),
)

internal class TreeViewModel(
  val title: String?,
  val accTitle: String?,
  val accDescr: String?,
  val root: TreeNode,
  val count: Int,
)

private object TreeViewBuilder {
  private val RE_LEAD_SPACE = Pattern.compile("^\\s+")
  private val RE_NL_SPACE = Pattern.compile("\\n\\s+")

  fun read(source: String): TreeViewAst {
    val prep = TreeViewBoxDrawing.preprocessBoxDrawing(source)
    return try {
      TreeViewParser.parse(prep.text)
    } catch (error: PeleError) {
      if (prep.text == source) throw error
      val origLine = prep.lineMap[error.line] ?: throw error
      val at = if (error.column > 0) prep.columns[error.line]?.invoke(error.column - 1) ?: (error.column - 1) else 0
      val written = locate(source, TreeViewBoxDrawing.lineStart(source, origLine) + at)
      val head = if (error.message.contains('\n')) error.message.indexOf('\n') else error.message.length
      val rest = error.message.substring(head)
      val mappedHead = TreeViewBoxDrawing.remapErrorLines(error.message.substring(0, head), mapOf(error.line to written.line))
      val mappedRest = if (error.snippet.isNotEmpty()) rest.replace(error.snippet, written.snippet) else rest
      throw PeleError(
        mappedHead + mappedRest,
        error.code,
        PeleErrorInfo(
          type = error.type,
          line = written.line,
          column = if (error.column > 0) written.column else 0,
          snippet = if (error.snippet.isNotEmpty()) written.snippet else "",
        ),
      )
    }
  }

  fun build(ast: TreeViewAst, title: String?): TreeViewModel {
    var count = 1
    val root = TreeNode(id = 0, level = -1, name = "/", isDirectory = true)
    val stack = mutableListOf(root)
    for (n in ast.nodes) {
      val level = n.indent ?: 0
      var name = n.name
      val isDir = name.endsWith("/")
      if (isDir) name = name.substring(0, name.length - 1)
      val rawIcon = n.iconAnnotation
      while (level <= stack[stack.size - 1].level) stack.removeAt(stack.size - 1)
      val node = TreeNode(
        id = count++,
        level = level,
        name = name,
        isDirectory = isDir,
        icon = if (rawIcon != null) rawIcon.ifEmpty { "none" } else null,
        cssClass = if (!n.classAnnotation.isNullOrEmpty()) n.classAnnotation else null,
        description = if (!n.descAnnotation.isNullOrEmpty()) n.descAnnotation else null,
      )
      stack[stack.size - 1].children.add(node)
      stack.add(node)
    }
    val finalTitle = if (!ast.title.isNullOrEmpty()) ast.title else title
    return TreeViewModel(
      title = finalTitle,
      accTitle = ast.accTitle?.let { RE_LEAD_SPACE.matcher(it).replaceFirst("") },
      accDescr = ast.accDescr?.let { RE_NL_SPACE.matcher(it).replaceAll("\n") },
      root = root,
      count = count,
    )
  }
}

private object TreeViewIcons {
  const val BUILTIN_PACK = "mermaid-treeview"
  val GLYPHS: Map<String, String> = mapOf(
    "folder" to "M3 6.5A1.5 1.5 0 0 1 4.5 5h4.6l2.4 2.5h8A1.5 1.5 0 0 1 21 9v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18z",
    "file" to "M6.5 3h7L19 8.5v11a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 5 19.5v-15A1.5 1.5 0 0 1 6.5 3zM13.5 3v5.5H19",
  )

  class IconConfig(
    val showIcons: Boolean,
    val defaultIconPack: String,
    val filenameIcons: Map<*, *>?,
    val extensionIcons: Map<*, *>?,
  )

  private fun own(map: Map<*, *>?, key: String): String? {
    if (map == null || !map.containsKey(key)) return null
    return map[key] as? String
  }

  private fun detectIcon(name: String, config: IconConfig): String? {
    val byName = own(config.filenameIcons, name)
    if (!byName.isNullOrEmpty()) return byName
    val dot = name.lastIndexOf('.')
    if (dot > 0) {
      val ext = name.substring(dot).lowercase()
      return own(config.extensionIcons, ext) ?: own(config.extensionIcons, ext.substring(1))
    }
    return null
  }

  private fun qualifyIcon(icon: String, defaultIconPack: String): String {
    if (icon.contains(':')) return icon
    if (GLYPHS.containsKey(icon) || defaultIconPack.isEmpty()) return "$BUILTIN_PACK:$icon"
    return "$defaultIconPack:$icon"
  }

  fun getNodeIcon(node: TreeNode, config: IconConfig): String? {
    if (node.icon == "none") return null
    if (!node.icon.isNullOrEmpty()) return qualifyIcon(node.icon, config.defaultIconPack)
    if (!config.showIcons) return null
    if (!node.isDirectory) {
      val detected = detectIcon(node.name, config)
      if (detected == "none") return null
      if (!detected.isNullOrEmpty()) return qualifyIcon(detected, config.defaultIconPack)
    }
    return "$BUILTIN_PACK:${if (node.isDirectory) "folder" else "file"}"
  }

  fun iconConfig(config: Config): IconConfig {
    val c = config["treeView"] as? Map<*, *>
    return IconConfig(
      showIcons = c?.get("showIcons") == true,
      defaultIconPack = c?.get("defaultIconPack") as? String ?: "",
      filenameIcons = c?.get("filenameIcons") as? Map<*, *>,
      extensionIcons = c?.get("extensionIcons") as? Map<*, *>,
    )
  }
}

internal object TreeViewDiagram : Diagram<TreeViewModel> {
  override val type: DiagramType = DiagramType.TREE_VIEW

  private const val ICON_GAP = 6.0
  private const val DESC_GAP = 16.0
  private const val GUIDE_INSET = 7.0
  private const val ELBOW = 4.0
  private const val HIGHLIGHT_OVERHANG = 4.0
  private val RE_WS = Pattern.compile("\\s+")

  private fun setting(config: Config, key: String, fallback: Double, minVal: Double, maxVal: Double): Double {
    val value = (config["treeView"] as? Map<*, *>)?.get(key) as? Number ?: return fallback
    val d = value.toDouble()
    return if (d >= minVal && d <= maxVal) d else fallback
  }

  private class Row(
    val node: TreeNode,
    val x: Double,
    val cy: Double,
    val icon: String?,
    val text: String,
    val labelX: Double,
    val highlighted: Boolean,
    val label: Label?,
    val description: Label?,
    val top: Double,
    val height: Double,
  )

  override fun parse(source: String, config: Config, title: String?, lineOffset: Int, limits: ParseLimits): TreeViewModel =
    TreeViewBuilder.build(TreeViewBuilder.read(source), title)

  override fun render(model: TreeViewModel, config: Config, options: RenderOptions): Rendered =
    FitWidth.tighten(options) { tight -> draw(model, config, options, tight) }

  private fun draw(model: TreeViewModel, config: Config, options: RenderOptions, tight: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val measurer: TextMeasurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val icons = TreeViewIcons.iconConfig(config)
    val mono = options.monospace?.contains(MonospacePart.FILES) == true
    val family = if (mono) " font-family=\"${Theme.FONT_MONO}\"" else ""

    val paddingX = setting(config, "paddingX", 5.0, 0.0, 100.0)
    val paddingY = setting(config, "paddingY", 2.0, 0.0, 100.0)
    val rowIndent = setting(config, "rowIndent", 15.0, 0.0, 400.0)
    val lineThickness = setting(config, "lineThickness", 1.0, 0.25, 12.0)

    var maxDepth = 0
    if (tight) {
      val depths = model.root.children.mapTo(ArrayList()) { it to 0 }
      var i = 0
      while (i < depths.size) {
        val (node, depth) = depths[i]
        maxDepth = max(maxDepth, depth)
        for (child in node.children) depths.add(child to (depth + 1))
        i++
      }
    }
    val step = if (tight) {
      min(rowIndent + paddingX, max(2.0, ((options.maxWidth ?: 320.0) - 120.0) / max(1, maxDepth)))
    } else {
      rowIndent + paddingX
    }
    val rowHeight = JsHelpers.jsRound(size * 1.5) + 2.0 * paddingY
    val iconSize = size

    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, if (tight) FitWidth.titleRoom(options) else 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0

    fun hasIcon(list: List<TreeNode>): Boolean = list.any { TreeViewIcons.getNodeIcon(it, icons) != null }

    val rows = ArrayList<Row>()
    val rowOf = IdentityHashMap<TreeNode, Row>()
    val pending = ArrayList<Triple<TreeNode, Int, Boolean>>()
    fun push(list: List<TreeNode>, depth: Int) {
      val slot = hasIcon(list)
      for (i in list.size - 1 downTo 0) pending.add(Triple(list[i], depth, slot))
    }
    push(model.root.children, 0)

    var labelRight = 0.0
    var anyHighlight = false
    var rowsHeight = 0.0
    while (pending.isNotEmpty()) {
      val (node, depth, slot) = pending.removeAt(pending.size - 1)
      val x = depth * step
      val text = Entities.decodeEntities(node.name)
      val labelX = x + (if (slot) iconSize + ICON_GAP else 0.0)
      val room = max(40.0, (options.maxWidth ?: 320.0) - 2.0 * pad - 2.0 * HIGHLIGHT_OVERHANG - labelX)
      val style = (if (node.isDirectory) TextStyle.BOLD else 0) or (if (mono) TextStyle.MONO else 0)
      val label = if (tight) LiteralLabel.literalLabel(text, measurer, size, room, style) else null
      val description = if (tight && !node.description.isNullOrEmpty()) {
        LiteralLabel.literalLabel(Entities.decodeEntities(node.description), measurer, size, room, TextStyle.ITALIC)
      } else {
        null
      }
      val w = label?.width ?: measurer.width(text, size, style)
      if (labelX + w > labelRight) labelRight = labelX + w
      val highlighted = node.cssClass != null && RE_WS.split(node.cssClass).contains("highlight")
      if (highlighted) anyHighlight = true
      val height = if (tight) {
        max(rowHeight, (label?.height ?: 0.0) + (description?.height ?: 0.0) + 2.0 * paddingY)
      } else {
        rowHeight
      }
      val cy = rowsHeight + (if (tight) paddingY + max(iconSize, label?.height ?: 0.0) / 2.0 else height / 2.0)
      val row = Row(
        node = node,
        x = x,
        cy = cy,
        icon = TreeViewIcons.getNodeIcon(node, icons),
        text = text,
        labelX = labelX,
        highlighted = highlighted,
        label = label,
        description = description,
        top = rowsHeight,
        height = height,
      )
      rowsHeight += height
      rows.add(row)
      rowOf[node] = row
      push(node.children, depth + 1)
    }

    val descX = labelRight + DESC_GAP
    var width = labelRight
    for (row in rows) {
      val desc = row.node.description
      if (desc.isNullOrEmpty()) continue
      val w = row.description?.width ?: measurer.width(Entities.decodeEntities(desc), size, TextStyle.ITALIC)
      width = max(width, (if (tight) row.labelX else descX) + w)
    }
    width = max(width, title.width)
    val inset = pad + (if (anyHighlight) HIGHLIGHT_OVERHANG else 0.0)
    val top = pad + titleHeight
    val totalWidth = ceil(width + 2.0 * inset).toInt()
    val totalHeight = ceil(top + rowsHeight + pad).toInt()

    val guides = StringBuilder()
    for (row in rows) {
      val children = row.node.children
      if (children.isEmpty()) continue
      val gx = inset + row.x + GUIDE_INSET
      val tick = max(gx, inset + row.x + step - paddingX)
      val last = top + rowOf[children[children.size - 1]]!!.cy
      val r = min(ELBOW, tick - gx)
      val d = StringBuilder("M${num(gx)},${num(top + row.top + row.height - 2.0)}V${num(last - r)}")
      if (r > 0.0) d.append("Q${num(gx)},${num(last)} ${num(gx + r)},${num(last)}H${num(tick)}")
      var i = 0
      while (i < children.size - 1 && tick > gx) {
        d.append("M${num(gx)},${num(top + rowOf[children[i]]!!.cy)}H${num(tick)}")
        i++
      }
      guides.append("<path d=\"$d\"/>")
    }

    val baseline = size * 0.35
    val body = StringBuilder()
    for (row in rows) {
      val node = row.node
      val cy = top + row.cy
      val directory = node.isDirectory
      val inner = StringBuilder()
      if (row.highlighted) {
        val x = inset + row.x - HIGHLIGHT_OVERHANG
        inner.append(
          "<rect class=\"pele-tree-highlight\" x=\"${num(x)}\" y=\"${num(top + row.top + 1.0)}\" width=\"${num(
            totalWidth - inset + HIGHLIGHT_OVERHANG - x,
          )}\" height=\"${num(row.height - 2.0)}\" fill=\"var(--_c)\" fill-opacity=\"0.14\"${Theme.ROUNDED}/>",
        )
      }
      if (row.icon != null) {
        val prefix = TreeViewIcons.BUILTIN_PACK + ":"
        val name = if (row.icon.startsWith(prefix)) row.icon.substring(prefix.length) else ""
        val glyph = TreeViewIcons.GLYPHS[name] ?: TreeViewIcons.GLYPHS[if (directory) "folder" else "file"]!!
        val drawn = options.icons?.resolve(row.icon) ?: "<path d=\"$glyph\" stroke=\"var(--_m)\" stroke-width=\"1.5\"/>"
        inner.append(
          "<svg class=\"pele-icon\" data-icon=\"${escText(row.icon)}\" x=\"${num(inset + row.x)}\" y=\"${num(
            cy - iconSize / 2.0,
          )}\" width=\"${num(iconSize)}\" height=\"${num(
            iconSize,
          )}\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">$drawn</svg>",
        )
      }
      if (row.label != null) {
        inner.append(
          LiteralLabel.leftLabelSvg(
            row.label,
            inset + row.labelX,
            top + row.top + paddingY,
            " class=\"pele-label\"${if (directory) " font-weight=\"var(--_hw)\"" else ""}$family",
          ),
        )
      } else if (row.text.isNotEmpty()) {
        inner.append(
          "<text class=\"pele-label\" x=\"${num(inset + row.labelX)}\" y=\"${num(cy + baseline)}\"${
            if (directory) " font-weight=\"var(--_hw)\"" else ""
          }$family xml:space=\"preserve\">${esc(row.text)}</text>",
        )
      }
      if (row.description != null) {
        inner.append(
          LiteralLabel.leftLabelSvg(
            row.description,
            inset + row.labelX,
            top + row.top + paddingY + (row.label?.height ?: 0.0),
            " class=\"pele-tree-description\" font-style=\"italic\" fill=\"var(--_m)\"",
          ),
        )
      } else if (!node.description.isNullOrEmpty()) {
        inner.append(
          "<text class=\"pele-tree-description\" x=\"${num(inset + descX)}\" y=\"${num(
            cy + baseline,
          )}\" font-style=\"italic\" fill=\"var(--_m)\" xml:space=\"preserve\">${esc(Entities.decodeEntities(node.description))}</text>",
        )
      }
      body.append("<g class=\"pele-node pele-tree-${if (directory) "dir" else "file"}${Theme.classNames(node.cssClass ?: "")}\" data-id=\"${escText(
        node.name,
      )}\">$inner</g>")
    }

    val content =
      labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (guides.isNotEmpty()) "<g class=\"pele-tree-guides\" fill=\"none\" stroke=\"var(--_b)\" stroke-width=\"${num(lineThickness)}\">$guides</g>" else "") +
        body.toString()

    return Rendered(
      svg = Root.svgDocument("treeView", totalWidth, totalHeight, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = totalWidth,
      height = totalHeight,
      links = ArrayList(),
    )
  }
}

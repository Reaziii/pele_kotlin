package io.pele.diagrams.agentflow

import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.locate
import io.pele.util.JsHelpers
import io.pele.util.UrlSanitizer
import io.pele.util.Yaml
import kotlin.math.min

internal data class AgentflowDbOptions(
  val maxEdges: Int? = null,
  val inheritDir: Boolean = false,
  val direction: String? = null,
  val lineOffset: Int = 0,
  val source: String? = null,
)

internal class AgentflowDb(private val options: AgentflowDbOptions = AgentflowDbOptions()) : AgentflowModel {
  override var direction: String? = null
  override val nodes = LinkedHashMap<String, AgentNode>()
  override val edges = ArrayList<AgentEdge>()
  override val subgraphs = ArrayList<AgentSubgraph>()
  override val connectors = LinkedHashMap<String, AgentNode>()
  override val classes = LinkedHashMap<String, AgentClassDef>()
  override val tooltips = LinkedHashMap<String, String>()
  override var defaultEdgeStyle: MutableList<String>? = null
  override var defaultInterpolate: String? = null
  override val mappings = ArrayList<ElementMapping>()
  override val diagnostics = ArrayList<AgentDiagnostic>()
  override var title: String? = null
  override var accTitle: String? = null
  override var accDescr: String? = null
  val lineOffset: Int = options.lineOffset

  internal var cachedGraph: AgentGraph? = null

  private val subgraphLookup = HashMap<String, AgentSubgraph>()
  private val globalNodes = HashSet<String>()
  private val members = HashSet<String>()
  private val edgeById = HashMap<String, AgentEdge>()
  private val pairCount = HashMap<String, Int>()
  private var subCount = 0
  private val bareMappings = HashSet<ElementMapping>()
  private val firstMapping = HashMap<String, ElementMapping>()
  private val reported = HashMap<String, MutableList<AgentDiagnostic>>()

  companion object {
    private val PRESENTATION_KEYS = hashSetOf(
      "shape",
      "view",
      "icon",
      "img",
      "form",
      "pos",
      "w",
      "h",
      "class",
      "style",
      "labelType",
    )

    private val TOOL_SHAPES = hashSetOf("subroutine", "subprocess", "subproc", "framed-rectangle", "tool")
    private val RE_BLOCK_SCALAR = Regex(":\\s*[>|][\\d+-]*\\s*$")
    private val RE_TRAILING_COMMA = Regex(",([\\t ]*)$")
    private val RE_LEADING_WS = Regex("^\\s+")
    private val RE_DESCR_WS = Regex("\\n\\s+")
    private val RE_ANY_WS = Regex("\\s")
    private val RE_COMMA_ESC = Regex("\\\\,")
    private val RE_SEP = Regex("§§§")

    private fun isToolDefinition(vertex: AgentNode): Boolean = TOOL_SHAPES.contains(vertex.type)

    private fun labelType(type: Any?): String = when (type) {
      "markdown", "string", "text" -> type as String
      else -> "markdown"
    }

    private fun unquote(text: String): String =
      if (text.startsWith('"') && text.endsWith('"') && text.length >= 2) text.substring(1, text.length - 1) else text

    private fun stripPrototypeKeys(root: Any?): Any? {
      fun copyVal(v: Any?): Any? = when (v) {
        is List<*> -> ArrayList<Any?>()
        is Map<*, *> -> LinkedHashMap<String, Any?>()
        else -> v
      }
      val out = copyVal(root)
      if (root !is List<*> && root !is Map<*, *>) return out
      val pending = ArrayList<Pair<Any, Any>>()
      pending.add(Pair(root, out!!))
      while (pending.isNotEmpty()) {
        val (from, to) = pending.removeAt(pending.size - 1)
        when (from) {
          is List<*> -> {
            @Suppress("UNCHECKED_CAST")
            val dst = to as MutableList<Any?>
            for (entry in from) {
              val next = copyVal(entry)
              dst.add(next)
              if (entry is List<*> || entry is Map<*, *>) pending.add(Pair(entry, next!!))
            }
          }
          is Map<*, *> -> {
            @Suppress("UNCHECKED_CAST")
            val dst = to as MutableMap<String, Any?>
            for ((k, entry) in from) {
              val key = k?.toString() ?: continue
              if (key == "__proto__" || key == "constructor" || key == "prototype") continue
              val next = copyVal(entry)
              dst[key] = next
              if (entry is List<*> || entry is Map<*, *>) pending.add(Pair(entry, next!!))
            }
          }
        }
      }
      return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun merge(into: MutableMap<String, Any?>?, doc: Any?): MutableMap<String, Any?> {
      val dst = into ?: LinkedHashMap()
      when (doc) {
        is Map<*, *> -> {
          for ((k, v) in doc) {
            if (k != null) dst[k.toString()] = v
          }
        }
        is List<*> -> {
          doc.forEachIndexed { idx, v -> dst[idx.toString()] = v }
        }
        is String -> {
          doc.forEachIndexed { idx, ch -> dst[idx.toString()] = ch.toString() }
        }
      }
      return dst
    }

    private fun stripLineTrailingCommas(body: String): String {
      var inSingle = false
      var inDouble = false
      var flowDepth = 0
      var blockScalarIndent: Int? = null
      val out = ArrayList<String>()
      for (line in body.split('\n')) {
        if (blockScalarIndent != null) {
          val indent = line.length - JsHelpers.jsTrimStart(line).length
          if (JsHelpers.jsTrim(line).isEmpty() || indent > blockScalarIndent) {
            out.add(line)
            continue
          }
          blockScalarIndent = null
        }
        var commentStart = -1
        var i = 0
        while (i < line.length) {
          val ch = line[i]
          when {
            inDouble -> {
              if (ch == '\\') i++
              else if (ch == '"') inDouble = false
            }
            inSingle -> {
              if (ch == '\'') inSingle = false
            }
            ch == '"' -> inDouble = true
            ch == '\'' -> inSingle = true
            ch == '#' && (i == 0 || line[i - 1] == ' ' || line[i - 1] == '\t') -> {
              commentStart = i
              break
            }
            ch == '[' || ch == '{' -> flowDepth++
            ch == ']' || ch == '}' -> flowDepth = maxOf(0, flowDepth - 1)
          }
          i++
        }
        if (inSingle || inDouble || flowDepth > 0) {
          out.add(line)
          continue
        }
        val code = if (commentStart >= 0) line.substring(0, commentStart) else line
        val comment = if (commentStart >= 0) line.substring(commentStart) else ""
        if (RE_BLOCK_SCALAR.containsMatchIn(code)) {
          blockScalarIndent = line.length - JsHelpers.jsTrimStart(line).length
          out.add(line)
          continue
        }
        out.add(RE_TRAILING_COMMA.replace(code, "$1") + comment)
      }
      return out.joinToString("\n")
    }

    private fun edgeSemantic(type: String, stroke: String): String? = when {
      type == "arrow_point" && stroke == "normal" -> "sequence"
      type == "arrow_cross" && stroke == "normal" -> "failure"
      type == "arrow_open" && stroke == "dotted" -> "reference"
      else -> null
    }

    private fun destructEndLink(raw: String): AgentLinkInfo {
      val str = JsHelpers.jsTrim(raw)
      var line = if (str.isEmpty()) "" else str.substring(0, str.length - 1)
      var type = "arrow_open"
      when (if (str.isEmpty()) '\u0000' else str[str.length - 1]) {
        'x' -> type = "arrow_cross"
        '>' -> type = "arrow_point"
        '-', '.' -> line = str
      }
      var stroke = "normal"
      var length = line.length - 1
      var dots = 0
      for (i in line.indices) if (line[i] == '.') dots++
      if (dots > 0) {
        stroke = "dotted"
        length = dots
      }
      return AgentLinkInfo(type = type, stroke = stroke, length = length)
    }

    private fun semanticMetadata(metadata: Map<String, Any?>?): Map<String, Any?>? {
      if (metadata == null) return null
      val out = LinkedHashMap<String, Any?>()
      for ((key, value) in metadata) {
        if (PRESENTATION_KEYS.contains(key)) continue
        out[key] = value
      }
      return if (out.isNotEmpty()) out else null
    }

    private fun jsToString(v: Any?): String = when (v) {
      null -> "null"
      is Double -> JsHelpers.jsNumberString(v)
      else -> v.toString()
    }
  }

  private fun metadata(id: String, source: String, loc: AgentLoc?): Any? {
    val multiline = source.contains('\n')
    var parsed: Any?
    try {
      parsed = Yaml.parseYaml(if (multiline) "$source\n" else "{\n$source\n}")
    } catch (error: Exception) {
      val stripped = if (multiline) stripLineTrailingCommas(source) else source
      var retried: Any? = null
      var succeeded = false
      if (stripped != source) {
        try {
          retried = Yaml.parseYaml("$stripped\n")
          succeeded = true
        } catch (_: Exception) {
          succeeded = false
        }
      }
      if (!succeeded) {
        val (line, column) = errorAt(loc)
        val at = if (loc != null) " ($line:$column)" else ""
        throw PeleError(
          "Metadata of \"$id\" is not valid YAML. ${error.message ?: ""}$at",
          PeleErrorCode.SYNTAX,
          PeleErrorInfo(type = "agentflow", line = line, column = column),
        )
      }
      parsed = retried
    }
    return stripPrototypeKeys(parsed ?: LinkedHashMap<String, Any?>())
  }

  private fun errorAt(loc: AgentLoc?): Pair<Int, Int> {
    if (loc == null) return Pair(0, 0)
    val source = options.source
      ?: return Pair(loc.firstLine + lineOffset, loc.firstColumn + 1)
    var start = 0
    for (line in 1 until loc.firstLine) {
      start = source.indexOf('\n', start) + 1
    }
    val located = locate(source, start + loc.firstColumn)
    return Pair(located.line, located.column)
  }

  private fun shapeError(message: String, loc: AgentLoc?): PeleError {
    val (line, column) = errorAt(loc)
    return PeleError(message, PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "agentflow", line = line, column = column))
  }

  fun addVertex(
    id: String,
    textObj: AgentFlowText? = null,
    type: String? = null,
    style: List<String>? = null,
    classes: List<String>? = null,
    dir: String? = null,
    props: Map<String, String>? = null,
    metadataSource: String? = null,
    metadataLoc: AgentLoc? = null,
  ) {
    if (JsHelpers.jsTrim(id).isEmpty()) return

    var doc: Any? = null
    var fields: MutableMap<String, Any?>? = null
    var authoredShape: Any? = null
    if (metadataSource != null) {
      doc = metadata(id, metadataSource, metadataLoc)
      if (doc is MutableMap<*, *>) {
        @Suppress("UNCHECKED_CAST")
        fields = doc as MutableMap<String, Any?>
        val s = fields["shape"]
        if (s is String) {
          authoredShape = s
          fields["shape"] = AgentflowShapes.resolveShapeAlias(s)
        }
      }
    }

    val subgraph = subgraphLookup[id]
    if (subgraph != null && doc != null) {
      subgraph.metadata = merge(subgraph.metadata, doc)
      return
    }

    val connector = connectors[id]
    if (connector != null && doc != null) {
      connector.metadata = merge(connector.metadata, doc)
      return
    }

    if (id == "connectors") return

    val edge = edgeById[id]
    if (edge != null) {
      if (fields != null) {
        if (fields.containsKey("animate") && fields["animate"] != null) edge.animate = fields["animate"]
        if (fields.containsKey("animation") && fields["animation"] != null) edge.animation = fields["animation"]
        if (fields.containsKey("curve") && fields["curve"] != null) edge.interpolate = fields["curve"] as? String
      }
      if (doc != null) edge.metadata = merge(edge.metadata, doc)
      return
    }

    var vertex = nodes[id]
    if (vertex == null) {
      vertex = AgentNode(id = id, labelType = "text")
      nodes[id] = vertex
    }

    if (textObj != null) {
      vertex.labelType = textObj.type
      vertex.text = unquote(JsHelpers.jsTrim(textObj.text))
    } else if (vertex.text == null) {
      vertex.text = id
    }
    if (type != null) vertex.type = type
    if (style != null) vertex.styles.addAll(style)
    if (classes != null) vertex.classes.addAll(classes)
    if (dir != null) vertex.dir = dir
    if (props != null) {
      if (vertex.props == null) vertex.props = LinkedHashMap(props)
      else vertex.props!!.putAll(props)
    } else if (vertex.props == null) {
      vertex.props = LinkedHashMap()
    }

    if (doc == null) return
    vertex.metadata = merge(vertex.metadata, doc)
    if (fields == null) return

    val fShape = fields["shape"]
    if (truthy(fShape)) {
      val authored = authoredShape ?: fShape
      if (authored !is String) {
        val jsonVal = when (authored) {
          is Boolean -> authored.toString()
          is Number -> JsHelpers.jsNumberString(authored.toDouble())
          else -> "\"$authored\""
        }
        throw shapeError("No such shape: $jsonVal.", metadataLoc)
      }
      if (authored != authored.lowercase() || authored.contains('_')) {
        throw shapeError("No such shape: $authored. Shape names should be lowercase.", metadataLoc)
      }
      val shape = fShape as String
      if (!AgentflowShapes.isValidShape(shape)) throw shapeError("No such shape: $shape.", metadataLoc)
      vertex.type = shape
    }
    val fLabel = fields["label"]
    if (truthy(fLabel)) {
      vertex.text = jsToString(fLabel)
      vertex.labelType = labelType(fields["labelType"])
    }
  }

  private fun truthy(v: Any?): Boolean = when (v) {
    null -> false
    is Boolean -> v
    is String -> v.isNotEmpty()
    is Number -> v.toDouble().let { it != 0.0 && !it.isNaN() }
    else -> true
  }

  fun addSingleLink(start: String, end: String, type: AgentLinkInfo?, id: String? = null) {
    val edge = AgentEdge(
      start = start,
      end = end,
      interpolate = defaultInterpolate,
    )
    val linkText = type?.text
    if (linkText != null) {
      edge.text = unquote(JsHelpers.jsTrim(linkText.text))
      edge.labelType = labelType(linkText.type)
    }
    if (type != null) {
      edge.type = type.type
      edge.stroke = type.stroke
      val len = type.length
      if (len != null) edge.length = min(len, 10)
      if (type.edgeSemantic != null) edge.edgeSemantic = type.edgeSemantic
    }
    val pair = "$start\u0000$end"
    val existing = pairCount[pair] ?: 0
    if (!id.isNullOrEmpty() && !edgeById.containsKey(id)) {
      edge.id = id
      edge.isUserDefinedId = true
    } else {
      edge.id = "L_${start}_${end}_${if (existing == 0) 0 else existing + 1}"
    }

    val max = options.maxEdges
    if (max != null && edges.size >= max) {
      throw PeleError("Edge limit exceeded. The limit is $max.", PeleErrorCode.LIMIT, PeleErrorInfo(type = "agentflow"))
    }
    edges.add(edge)
    pairCount[pair] = existing + 1
    if (!edgeById.containsKey(edge.id!!)) edgeById[edge.id!!] = edge
  }

  fun addLink(starts: List<String>, ends: List<String>, linkData: AgentLinkInfo?) {
    val id = linkData?.id?.replace("@", "")
    val lastStart = starts.lastOrNull()
    val firstEnd = ends.firstOrNull()
    for (start in starts) {
      for (end in ends) {
        addSingleLink(start, end, linkData, if (start == lastStart && end == firstEnd) id else null)
      }
    }
  }

  fun updateLinkInterpolate(positions: List<String>, interpolate: String) {
    for (pos in positions) {
      if (pos == "default") defaultInterpolate = interpolate
      else edgeAt(pos).interpolate = interpolate
    }
  }

  fun updateLink(positions: List<String>, style: List<String>) {
    val mutableStyle = style.toMutableList()
    for (pos in positions) {
      if (pos == "default") {
        defaultEdgeStyle = mutableStyle
        continue
      }
      val edge = edgeAt(pos)
      edge.style = mutableStyle
      if (mutableStyle.isNotEmpty() && !mutableStyle.any { it.startsWith("fill") }) {
        mutableStyle.add("fill:none")
      }
    }
  }

  private fun edgeAt(pos: String): AgentEdge {
    val n = JsHelpers.jsNumber(pos)
    val idx = if (n.isNaN()) -1 else n.toInt()
    if (idx < 0 || idx >= edges.size || idx.toDouble() != n) {
      throw PeleError(
        "The index $pos for linkStyle is out of bounds. Valid indices for linkStyle are between 0 and ${edges.size - 1}. (Help: Ensure that the index is within the range of existing edges.)",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "agentflow"),
      )
    }
    return edges[idx]
  }

  fun addClass(ids: String, styles: List<String>) {
    val joined = styles.joinToString(",")
    val style = RE_SEP.replace(RE_COMMA_ESC.replace(joined, "§§§").replace(',', ';'), ",").split(';')
    for (id in ids.split(',')) {
      var classNode = classes[id]
      if (classNode == null) {
        classNode = AgentClassDef(id)
        classes[id] = classNode
      }
      for (s in style) {
        if (s.contains("color")) classNode.textStyles.add(s.replaceFirst("fill", "bgFill"))
        classNode.styles.add(s)
      }
    }
  }

  @JvmName("applyDirection")
  fun setDirection(dir: String) {
    var d = JsHelpers.jsTrim(dir)
    if (d.contains('<')) d = "RL"
    if (d.contains('^')) d = "BT"
    if (d.contains('>')) d = "LR"
    if (d.contains('v')) d = "TB"
    if (d == "TD") d = "TB"
    direction = d
  }

  fun setClass(ids: String, className: String) {
    for (id in ids.split(',')) {
      nodes[id]?.classes?.add(className)
      edgeById[id]?.classes?.add(className)
      subgraphLookup[id]?.classes?.add(className)
    }
  }

  fun setTooltip(ids: String, tooltip: String?) {
    if (tooltip == null) return
    for (id in ids.split(',')) tooltips[id] = tooltip
  }

  fun setLink(ids: String, link: String, target: String? = null) {
    val url = JsHelpers.jsTrim(link)
    for (id in ids.split(',')) {
      val vertex = nodes[id]
      if (vertex != null) {
        vertex.link = if (url.isNotEmpty()) UrlSanitizer.safeUrl(url) else null
        vertex.linkTarget = target
      }
    }
    setClass(ids, "clickable")
  }

  fun setClickEvent(ids: String, functionName: String? = null, functionArgs: String? = null) {
    setClass(ids, "clickable")
  }

  @JvmName("applyAccTitle")
  fun setAccTitle(text: String) {
    accTitle = RE_LEADING_WS.replace(text, "")
  }

  @JvmName("applyAccDescription")
  fun setAccDescription(text: String) {
    accDescr = RE_DESCR_WS.replace(text, "\n")
  }

  fun addSubGraph(
    idText: AgentFlowText?,
    list: List<AgentDocItem>,
    titleText: AgentFlowText?,
  ): String {
    var id: String? = idText?.text?.let { JsHelpers.jsTrim(it) }
    val title = titleText?.text ?: ""
    if (idText != null && idText === titleText && RE_ANY_WS.containsMatchIn(title)) id = null

    val seen = HashSet<String>()
    val nodeList = ArrayList<String>()
    var dir: String? = null
    for (entry in list) {
      when (entry) {
        is AgentDocItem.Single -> {
          if (JsHelpers.jsTrim(entry.value).isNotEmpty() && seen.add(entry.value)) {
            nodeList.add(entry.value)
          }
        }
        is AgentDocItem.Many -> {
          for (item in entry.values) {
            if (JsHelpers.jsTrim(item).isNotEmpty() && seen.add(item)) {
              nodeList.add(item)
            }
          }
        }
        is AgentDocItem.DirStmt -> dir = entry.value
      }
    }
    if (dir == null) {
      dir = if (options.inheritDir) (direction ?: options.direction) else null
    }

    if (id == null) {
      id = "subGraph$subCount"
    }
    subCount++

    val resolvedId = id
    val filtered = nodeList.filter { it != resolvedId && !globalNodes.contains(it) && !members.contains(it) }.toMutableList()
    members.addAll(filtered)

    val existing = subgraphLookup[resolvedId]
    if (existing != null) {
      existing.nodes.addAll(filtered)
      if (JsHelpers.jsTrim(title).isNotEmpty()) existing.title = JsHelpers.jsTrim(title)
      if (!dir.isNullOrEmpty()) existing.dir = dir
      return resolvedId
    }

    val subgraph = AgentSubgraph(
      id = resolvedId,
      nodes = filtered,
      title = JsHelpers.jsTrim(title),
      dir = dir,
      labelType = labelType(titleText?.type),
    )
    subgraphs.add(subgraph)
    subgraphLookup[resolvedId] = subgraph
    return resolvedId
  }

  fun addGlobal(list: List<AgentDocItem>) {
    var release = false
    fun add(item: String) {
      val id = JsHelpers.jsTrim(item)
      if (id.isEmpty()) return
      globalNodes.add(id)
      if (members.remove(id)) release = true
    }
    for (entry in list) {
      when (entry) {
        is AgentDocItem.Single -> add(entry.value)
        is AgentDocItem.Many -> for (item in entry.values) add(item)
        is AgentDocItem.DirStmt -> {}
      }
    }
    if (!release) return
    for (subgraph in subgraphs) {
      subgraph.nodes = subgraph.nodes.filter { !globalNodes.contains(it) }.toMutableList()
    }
  }

  fun addConnector(textObj: AgentFlowText?, titleObj: AgentFlowText? = null): String {
    val id = textObj?.text?.let { JsHelpers.jsTrim(it) }
    if (id.isNullOrEmpty()) return ""
    val title = titleObj?.text?.let { JsHelpers.jsTrim(it) } ?: ""
    val connector = connectors[id]
    if (connector == null) {
      val created = AgentNode(
        id = id,
        labelType = "text",
        isConnector = true,
        text = if (title.isNotEmpty()) title else id,
      )
      connectors[id] = created
      nodes[id] = created
    } else if (title.isNotEmpty()) {
      connector.text = title
    }
    return id
  }

  fun destructLink(end: String, start: String? = null): AgentLinkInfo {
    val info = destructEndLink(end)
    if (start != null) {
      val stroke = if (start.contains('.')) "dotted" else "normal"
      if (stroke != info.stroke) return AgentLinkInfo(type = "INVALID", stroke = "INVALID")
    }
    return info.copy(edgeSemantic = edgeSemantic(info.type, info.stroke))
  }

  fun subgraph(id: String): AgentSubgraph? = subgraphLookup[id]

  fun vertexKind(vertex: AgentNode): String {
    if (isToolDefinition(vertex)) return "tool"
    return when (AgentflowShapes.resolveShapeAlias(vertex.type)) {
      "hexagon", "hex" -> "action"
      "lean-right", "lean_right" -> "input"
      "lin-doc", "lined-document" -> "refdoc"
      "diamond" -> "decision"
      else -> "task"
    }
  }

  override fun semanticModel(): SemanticModel {
    val vertices = ArrayList<SemanticVertex>()
    val connectorList = ArrayList<SemanticConnector>()
    for ((id, v) in nodes) {
      if (subgraphLookup.containsKey(id)) continue
      val meta = semanticMetadata(v.metadata)
      if (v.isConnector) {
        connectorList.add(
          SemanticConnector(
            id = id,
            title = if (v.text != null && v.text != id) v.text else null,
            metadata = meta,
          )
        )
        continue
      }
      vertices.add(
        SemanticVertex(
          id = id,
          label = v.text,
          shape = AgentflowShapes.resolveShapeAlias(v.type),
          vertexKind = vertexKind(v),
          metadata = meta,
        )
      )
    }
    val edgeList = edges.map { e ->
      SemanticEdge(
        start = e.start,
        end = e.end,
        id = e.id,
        label = if (e.text.isNotEmpty()) e.text else null,
        type = e.type,
        stroke = e.stroke,
        edgeSemantic = e.edgeSemantic,
        length = e.length,
        metadata = e.metadata?.takeIf { it.isNotEmpty() }?.let { LinkedHashMap(it) },
      )
    }
    val subGraphList = subgraphs.map { sg ->
      SemanticSubgraph(
        id = sg.id,
        type = sg.type,
        title = sg.title,
        nodes = sg.nodes.toList(),
        metadata = semanticMetadata(sg.metadata),
        direction = sg.dir,
      )
    }
    return SemanticModel(direction, vertices, edgeList, subGraphList, connectorList, diagnostics)
  }

  private fun position(loc: AgentLoc?): ElementPosition {
    val startLine = loc?.firstLine ?: 0
    val startColumn = loc?.firstColumn ?: 0
    return ElementPosition(
      startLine = startLine + lineOffset,
      startColumn = startColumn,
      endLine = (loc?.lastLine ?: startLine) + lineOffset,
      endColumn = loc?.lastColumn ?: startColumn,
    )
  }

  private fun pushMapping(id: String, type: String, position: ElementPosition): ElementMapping {
    val mapping = ElementMapping(id, type, position)
    mappings.add(mapping)
    if (!firstMapping.containsKey(id)) firstMapping[id] = mapping
    return mapping
  }

  fun addVertexMapping(id: String, shape: String?, loc: AgentLoc?) {
    if (id.isEmpty()) return
    val mapping = pushMapping(id, "vertex", position(loc))
    if (shape == null) bareMappings.add(mapping)
  }

  fun extendVertexMapping(id: String, loc: AgentLoc?) {
    if (id.isEmpty() || loc == null) return
    val end = position(loc)
    for (i in mappings.size - 1 downTo 0) {
      val m = mappings[i]
      if (m.type != "vertex" || m.id != id) continue
      if (bareMappings.remove(m)) m.type = "attachment"
      val p = m.position
      if (end.endLine > p.endLine || (end.endLine == p.endLine && end.endColumn > p.endColumn)) {
        p.endLine = end.endLine
        p.endColumn = end.endColumn
      }
      return
    }
    pushMapping(id, "attachment", end)
  }

  fun addEdgeMapping(toNodes: List<String>, loc: AgentLoc?) {
    val ids = toNodes.filter { it.isNotEmpty() }
    pushMapping(if (ids.isNotEmpty()) ids.joinToString(">") else "edge", "edge", position(loc))
  }

  private fun blockMapping(id: String, type: String, startLoc: AgentLoc?, endLoc: AgentLoc?) {
    if (id.isEmpty()) return
    val start = position(startLoc)
    val end = if (endLoc != null) position(endLoc) else start
    pushMapping(
      id,
      type,
      ElementPosition(start.startLine, start.startColumn, end.endLine, end.endColumn),
    )
  }

  fun addSubgraphMapping(id: AgentFlowText?, startLoc: AgentLoc?, endLoc: AgentLoc?) {
    blockMapping(id?.text ?: "", "subgraph", startLoc, endLoc)
  }

  fun addConnectorMapping(textObj: AgentFlowText?, startLoc: AgentLoc?, endLoc: AgentLoc?) {
    blockMapping(textObj?.text?.let { JsHelpers.jsTrim(it) } ?: "", "connector", startLoc, endLoc)
  }

  private fun emit(id: String, severity: String, message: String, nodeId: String? = null, edgeId: String? = null) {
    val anchor = nodeId ?: edgeId
    val diag = AgentDiagnostic(
      id = id,
      severity = severity,
      message = message,
      nodeId = nodeId,
      edgeId = edgeId,
      position = if (anchor != null) firstMapping[anchor]?.position else null,
    )
    val key = anchor ?: ""
    val same = reported[key]
    if (same == null) {
      reported[key] = mutableListOf(diag)
    } else {
      for (d in same) {
        if (d.id == id && d.severity == severity && d.message == message && d.nodeId == nodeId && d.edgeId == edgeId) {
          return
        }
      }
      same.add(diag)
    }
    diagnostics.add(diag)
  }

  fun emitWarning(id: String, message: String, nodeId: String? = null, edgeId: String? = null) {
    emit(id, "warning", message, nodeId, edgeId)
  }

  fun emitError(id: String, message: String, nodeId: String? = null, edgeId: String? = null) {
    emit(id, "error", message, nodeId, edgeId)
  }
}

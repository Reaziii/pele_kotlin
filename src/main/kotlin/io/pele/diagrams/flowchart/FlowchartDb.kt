package io.pele.diagrams.flowchart

import io.pele.detect.DiagramType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.util.JsHelpers
import io.pele.util.UrlSanitizer.safeUrl
import io.pele.util.Yaml
import java.util.regex.Pattern

internal data class FlowDbOptions(
  val maxEdges: Int? = null,
  val inheritDir: Boolean = false,
  val direction: String? = null,
  val warn: ((String) -> Unit)? = null,
)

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

private fun jsToNumber(v: Any?): Double = when (v) {
  null -> 0.0
  is Boolean -> if (v) 1.0 else 0.0
  is Number -> v.toDouble()
  is String -> JsHelpers.jsNumber(v)
  else -> Double.NaN
}

private fun unquote(text: String): String =
  if (text.startsWith('"') && text.endsWith('"') && text.length >= 2) text.substring(1, text.length - 1) else text

private fun countChar(ch: Char, str: String): Int {
  var count = 0
  for (i in 0 until str.length) if (str[i] == ch) count++
  return count
}

private fun destructStartLink(raw: String): FlowLinkInfo {
  var str = JsHelpers.jsTrim(raw)
  var type = "arrow_open"
  if (str.isNotEmpty()) {
    when (str[0]) {
      '<' -> {
        type = "arrow_point"
        str = str.substring(1)
      }
      'x' -> {
        type = "arrow_cross"
        str = str.substring(1)
      }
      'o' -> {
        type = "arrow_circle"
        str = str.substring(1)
      }
    }
  }
  var stroke = "normal"
  if (str.contains('=')) stroke = "thick"
  if (str.contains('.')) stroke = "dotted"
  return FlowLinkInfo(type = type, stroke = stroke)
}

private fun destructEndLink(raw: String): FlowLinkInfo {
  val str = JsHelpers.jsTrim(raw)
  var line = if (str.isNotEmpty()) str.substring(0, str.length - 1) else ""
  var type = "arrow_open"
  if (str.isNotEmpty()) {
    when (str[str.length - 1]) {
      'x' -> {
        type = "arrow_cross"
        if (str.startsWith('x')) {
          type = "double_$type"
          line = if (line.isNotEmpty()) line.substring(1) else ""
        }
      }
      '>' -> {
        type = "arrow_point"
        if (str.startsWith('<')) {
          type = "double_$type"
          line = if (line.isNotEmpty()) line.substring(1) else ""
        }
      }
      'o' -> {
        type = "arrow_circle"
        if (str.startsWith('o')) {
          type = "double_$type"
          line = if (line.isNotEmpty()) line.substring(1) else ""
        }
      }
    }
  }
  var stroke = "normal"
  var length = line.length - 1
  if (line.startsWith('=')) stroke = "thick"
  if (line.startsWith('~')) stroke = "invisible"
  val dots = countChar('.', line)
  if (dots > 0) {
    stroke = "dotted"
    length = dots
  }
  return FlowLinkInfo(type = type, stroke = stroke, length = length)
}

internal class FlowDb(private val options: FlowDbOptions = FlowDbOptions()) : FlowchartModel {
  override val type: DiagramType = DiagramType.FLOWCHART
  override var direction: String? = null
    private set
  override val nodes = LinkedHashMap<String, FlowNode>()
  override val edges = ArrayList<FlowEdge>()
  override val subgraphs = ArrayList<FlowSubgraph>()
  override val classes = LinkedHashMap<String, FlowClassDef>()
  override val tooltips = LinkedHashMap<String, String>()
  override var defaultEdgeStyle: MutableList<String>? = null
  override var defaultInterpolate: String? = null
  override var title: String? = null
  override var accTitle: String? = null
    private set
  override var accDescr: String? = null
    private set

  private val subgraphLookup = HashMap<String, FlowSubgraph>()
  private val members = HashSet<String>()
  private val edgeById = HashMap<String, FlowEdge>()
  private val pairCount = HashMap<String, Int>()
  private var subCount = 0

  companion object {
    private val RE_NL_WS = Pattern.compile("\\n[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+")
    private val RE_WS = Pattern.compile("[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]")
  }

  fun addVertex(
    id: String,
    textObj: FlowText? = null,
    type: String? = null,
    style: List<String>? = null,
    classes: List<String>? = null,
    dir: String? = null,
    props: Map<String, String>? = null,
    metadata: String? = null,
  ) {
    if (id.isEmpty() || JsHelpers.jsTrim(id).isEmpty()) return

    var doc: Map<String, Any?>? = null
    if (metadata != null) {
      val yaml = if (metadata.contains('\n')) "$metadata\n" else "{\n$metadata\n}"
      val parsed: Any? = try {
        Yaml.parseYaml(yaml)
      } catch (e: Exception) {
        throw PeleError(
          "Metadata of \"$id\" is not valid YAML. ${e.message ?: ""}",
          PeleErrorCode.SYNTAX,
          PeleErrorInfo(type = "flowchart"),
        )
      }
      @Suppress("UNCHECKED_CAST")
      doc = if (parsed is Map<*, *>) parsed as Map<String, Any?> else null
    }

    val sg = subgraphLookup[id]
    if (sg != null && doc != null) {
      val merged = LinkedHashMap<String, Any?>()
      sg.metadata?.let { merged.putAll(it) }
      merged.putAll(doc)
      sg.metadata = merged
      return
    }

    val existingEdge = edgeById[id]
    if (existingEdge != null) {
      if (doc != null) {
        if (doc["animate"] != null) existingEdge.animate = doc["animate"] as? Boolean
        if (doc["animation"] != null) existingEdge.animation = doc["animation"] as? String
        if (doc["curve"] != null) existingEdge.interpolate = doc["curve"] as? String
      }
      return
    }

    var vertex = nodes[id]
    if (vertex == null) {
      if (textObj == null && type == null && style != null) {
        options.warn?.invoke(
          "Style applied to unknown node \"$id\". This may indicate a typo. The node will be created automatically.",
        )
      }
      vertex = FlowNode(id = id, labelType = LabelType.TEXT)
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
    if (vertex.props == null) {
      vertex.props = if (props != null) LinkedHashMap(props) else LinkedHashMap()
    } else if (props != null) {
      vertex.props!!.putAll(props)
    }

    if (doc == null) return

    if (isJsTruthy(doc["shape"])) {
      val shape = jsToString(doc["shape"])
      if (shape != shape.lowercase() || shape.contains('_')) {
        throw PeleError(
          "No such shape: $shape. Shape names should be lowercase.",
          PeleErrorCode.SEMANTIC,
          PeleErrorInfo(type = "flowchart"),
        )
      }
      if (!FlowShapes.isValidShape(shape)) {
        throw PeleError("No such shape: $shape.", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "flowchart"))
      }
      vertex.type = shape
    }
    val label = doc["label"] as? String
    if (isJsTruthy(doc["label"])) {
      vertex.text = jsToString(doc["label"])
      vertex.labelType = LabelType.from(doc["labelType"] as? String)
    }
    if (isJsTruthy(doc["icon"])) {
      vertex.icon = jsToString(doc["icon"])
      if ((label == null || JsHelpers.jsTrim(label).isEmpty()) && vertex.text == id) vertex.text = ""
    }
    if (isJsTruthy(doc["form"])) vertex.form = jsToString(doc["form"])
    if (isJsTruthy(doc["pos"])) vertex.pos = jsToString(doc["pos"])
    if (isJsTruthy(doc["img"])) {
      vertex.img = jsToString(doc["img"])
      if ((label == null || JsHelpers.jsTrim(label).isEmpty()) && vertex.text == id) vertex.text = ""
    }
    if (isJsTruthy(doc["constraint"])) vertex.constraint = jsToString(doc["constraint"])
    if (isJsTruthy(doc["w"])) vertex.assetWidth = jsToNumber(doc["w"])
    if (isJsTruthy(doc["h"])) vertex.assetHeight = jsToNumber(doc["h"])
  }

  fun addSingleLink(start: String, end: String, type: FlowLinkInfo?, id: String? = null) {
    val edge = FlowEdge(
      start = start,
      end = end,
      interpolate = defaultInterpolate,
    )
    val linkText = type?.text
    if (linkText != null) {
      edge.text = unquote(JsHelpers.jsTrim(linkText.text))
      edge.labelType = linkText.type
    }
    if (type != null) {
      edge.type = type.type
      edge.stroke = type.stroke
      val len = type.length
      edge.length = if (len != null && len > 10) 10 else len
    }
    val pair = "$start\u0000$end"
    val count = pairCount[pair] ?: 0
    if (!id.isNullOrEmpty() && !edgeById.containsKey(id)) {
      edge.id = id
      edge.isUserDefinedId = true
    } else {
      edge.id = "L_${start}_${end}_${if (count == 0) 0 else count + 1}"
    }

    val max = options.maxEdges
    if (max != null && edges.size >= max) {
      throw PeleError("Edge limit exceeded. The limit is $max.", PeleErrorCode.LIMIT, PeleErrorInfo(type = "flowchart"))
    }
    edges.add(edge)
    pairCount[pair] = count + 1
    val edgeId = edge.id!!
    if (!edgeById.containsKey(edgeId)) edgeById[edgeId] = edge
  }

  fun addLink(starts: List<String>, ends: List<String>, linkData: FlowLinkInfo?) {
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

  fun updateLink(positions: List<String>, style: MutableList<String>) {
    for (pos in positions) {
      if (pos == "default") {
        defaultEdgeStyle = style
        continue
      }
      val edge = edgeAt(pos)
      edge.style = style
      if (style.isNotEmpty() && style.none { it.startsWith("fill") }) style.add("fill:none")
    }
  }

  private fun edgeAt(pos: String): FlowEdge {
    val idx = JsHelpers.jsNumber(pos)
    val edge = if (!idx.isNaN() && idx >= 0 && idx < edges.size && idx == idx.toInt().toDouble()) edges[idx.toInt()] else null
    if (edge == null) {
      throw PeleError(
        "The index $pos for linkStyle is out of bounds. Valid indices for linkStyle are between 0 and ${edges.size - 1}. (Help: Ensure that the index is within the range of existing edges.)",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "flowchart"),
      )
    }
    return edge
  }

  fun addClass(ids: String, styles: List<String>) {
    val style = styles.joinToString(",")
      .replace("\\,", "§§§")
      .replace(",", ";")
      .replace("§§§", ",")
      .split(';')
    for (id in ids.split(',')) {
      var classNode = classes[id]
      if (classNode == null) {
        classNode = FlowClassDef(id)
        classes[id] = classNode
      }
      for (s in style) {
        if (s.contains("color")) classNode.textStyles.add(s.replace("fill", "bgFill"))
        classNode.styles.add(s)
      }
    }
  }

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
        vertex.link = if (url.isNotEmpty()) safeUrl(url) else null
        vertex.linkTarget = target
      }
    }
    setClass(ids, "clickable")
  }

  fun setClickEvent(ids: String, functionName: String? = null, functionArgs: String? = null) {
    setClass(ids, "clickable")
  }

  fun setAccTitle(text: String) {
    accTitle = JsHelpers.jsTrimStart(text)
  }

  fun setAccDescription(text: String) {
    accDescr = RE_NL_WS.matcher(text).replaceAll("\n")
  }

  fun addSubGraph(idText: FlowText?, list: List<DocItem>, titleText: FlowText?): String {
    var id: String? = idText?.let { JsHelpers.jsTrim(it.text) }
    val titleVal = titleText?.text ?: ""
    if (idText != null && idText === titleText && RE_WS.matcher(titleVal).find()) id = null

    val seen = HashSet<String>()
    val nodeList = ArrayList<String>()
    var dir: String? = null
    for (entry in list) {
      when (entry) {
        is DocItem.Str -> {
          if (JsHelpers.jsTrim(entry.value).isNotEmpty() && seen.add(entry.value)) {
            nodeList.add(entry.value)
          }
        }
        is DocItem.StrList -> {
          for (item in entry.values) {
            if (JsHelpers.jsTrim(item).isNotEmpty() && seen.add(item)) {
              nodeList.add(item)
            }
          }
        }
        is DocItem.DirStmt -> dir = entry.value
      }
    }
    if (dir == null && options.inheritDir) {
      dir = direction ?: options.direction
    }
    val resolvedId = id ?: "subGraph$subCount"
    subCount++

    val filtered = nodeList.filterTo(ArrayList()) { !members.contains(it) && it != resolvedId }
    for (nodeId in filtered) members.add(nodeId)

    val existing = subgraphLookup[resolvedId]
    if (existing != null) {
      existing.nodes.addAll(filtered)
    } else {
      val sg = FlowSubgraph(
        id = resolvedId,
        nodes = filtered,
        title = JsHelpers.jsTrim(titleVal),
        dir = dir,
        labelType = titleText?.type ?: LabelType.MARKDOWN,
      )
      subgraphs.add(sg)
      subgraphLookup[resolvedId] = sg
    }
    return resolvedId
  }

  fun destructLink(end: String, start: String? = null): FlowLinkInfo {
    val info = destructEndLink(end)
    if (start.isNullOrEmpty()) return info
    val startInfo = destructStartLink(start)
    if (startInfo.stroke != info.stroke) return FlowLinkInfo("INVALID", "INVALID")
    if (startInfo.type == "arrow_open") {
      startInfo.type = info.type
    } else {
      if (startInfo.type != info.type) return FlowLinkInfo("INVALID", "INVALID")
      startInfo.type = "double_${startInfo.type}"
    }
    if (startInfo.type == "double_arrow") startInfo.type = "double_arrow_point"
    startInfo.length = info.length
    return startInfo
  }

  fun subgraph(id: String): FlowSubgraph? = subgraphLookup[id]
}

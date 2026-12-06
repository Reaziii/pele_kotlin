package io.pele.diagrams.flowchart

import io.pele.errors.inputOffset
import io.pele.errors.replacements
import io.pele.errors.syntaxError
import io.pele.util.JsHelpers
import java.util.regex.Pattern

internal object FlowchartParser {
  private val ID = BooleanArray(FlowTokens.EOF + 1).apply {
    for (t in intArrayOf(
      FlowTokens.NUM,
      FlowTokens.NODE_STRING,
      FlowTokens.DOWN,
      FlowTokens.MINUS,
      FlowTokens.DEFAULT,
      FlowTokens.COMMA,
      FlowTokens.COLON,
      FlowTokens.AMP,
      FlowTokens.BRKT,
      FlowTokens.MULT,
      FlowTokens.UNICODE_TEXT,
    )) {
      this[t] = true
    }
  }

  private val ALPHANUM = BooleanArray(FlowTokens.EOF + 1).apply {
    for (t in intArrayOf(
      FlowTokens.NUM,
      FlowTokens.UNICODE_TEXT,
      FlowTokens.NODE_STRING,
      FlowTokens.DIR,
      FlowTokens.DOWN,
      FlowTokens.MINUS,
      FlowTokens.COMMA,
      FlowTokens.COLON,
      FlowTokens.AMP,
      FlowTokens.BRKT,
      FlowTokens.MULT,
    )) {
      this[t] = true
    }
  }

  private val NO_TAGS = BooleanArray(FlowTokens.EOF + 1).apply {
    for (t in intArrayOf(
      FlowTokens.NUM,
      FlowTokens.NODE_STRING,
      FlowTokens.SPACE,
      FlowTokens.MINUS,
      FlowTokens.AMP,
      FlowTokens.UNICODE_TEXT,
      FlowTokens.COLON,
      FlowTokens.MULT,
      FlowTokens.BRKT,
      FlowTokens.STYLE,
      FlowTokens.LINKSTYLE,
      FlowTokens.CLASSDEF,
      FlowTokens.CLASS,
      FlowTokens.CLICK,
      FlowTokens.GRAPH,
      FlowTokens.DIR,
      FlowTokens.subgraph,
      FlowTokens.end,
      FlowTokens.DOWN,
      FlowTokens.UP,
      FlowTokens.START_LINK,
    )) {
      this[t] = true
    }
  }

  private val STYLE_PART = BooleanArray(FlowTokens.EOF + 1).apply {
    for (t in intArrayOf(
      FlowTokens.NUM,
      FlowTokens.NODE_STRING,
      FlowTokens.COLON,
      FlowTokens.SPACE,
      FlowTokens.BRKT,
      FlowTokens.STYLE,
    )) {
      this[t] = true
    }
  }

  private class Frame(
    val id: FlowText?,
    val title: FlowText?,
    var list: MutableList<DocItem> = ArrayList(),
    var collect: Boolean = false,
  )

  private const val TEXT_TOKENS = "'UNICODE_TEXT', 'TEXT', 'TAGSTART'"
  private val DIRECTIONS = arrayOf("TB", "BT", "RL", "LR", "TD")
  private const val STATEMENT_START =
    "'SEMI', 'NEWLINE', 'SPACE', 'EOF', 'subgraph', 'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'STYLE', 'LINKSTYLE', 'CLASSDEF', 'CLASS', 'CLICK', 'NODE_STRING'"
  private val RE_BRACE_TRAIL = Pattern.compile("}[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]*\\n")

  fun parseFlowchart(source: String, db: FlowDb) {
    val src = if (source.contains('}')) RE_BRACE_TRAIL.matcher(source).replaceAll("}\n") else source
    val tokens = FlowchartLexer.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    var i = 0
    var pendingData: String? = null

    fun fail(expected: String): Nothing {
      val t = types[i]
      val at = if (src == source) starts[i] else inputOffset(listOf(replacements(source, RE_BRACE_TRAIL, 2)), starts[i])
      if (t == FlowTokens.ERROR) throw syntaxError("flowchart", source, at, "", lexical = true)
      throw syntaxError("flowchart", source, at, "Expecting $expected, got '${FlowTokens.NAMES[t]}'")
    }

    fun expect(type: Int, also: String = ""): String {
      if (types[i] != type) fail("'${FlowTokens.NAMES[type]}'${if (also.isNotEmpty()) ", $also" else ""}")
      return texts[i++]
    }

    fun separator() {
      val t = types[i]
      if (t != FlowTokens.NEWLINE && t != FlowTokens.SEMI && t != FlowTokens.EOF) fail("'SEMI', 'NEWLINE', 'EOF'")
      i++
    }

    fun idString(): String {
      if (!ID[types[i]]) fail("'NODE_STRING'")
      val sb = StringBuilder(texts[i++])
      while (ID[types[i]]) sb.append(texts[i++])
      return sb.toString()
    }

    fun alphaNum(): String {
      if (!ALPHANUM[types[i]]) fail("'NODE_STRING'")
      val sb = StringBuilder(texts[i++])
      while (ALPHANUM[types[i]]) sb.append(texts[i++])
      return sb.toString()
    }

    fun text(): FlowText {
      val t = types[i]
      val type = when (t) {
        FlowTokens.STR -> LabelType.STRING
        FlowTokens.MD_STR -> LabelType.MARKDOWN
        FlowTokens.TEXT, FlowTokens.TAGSTART, FlowTokens.TAGEND, FlowTokens.UNICODE_TEXT -> LabelType.TEXT
        else -> fail("$TEXT_TOKENS, 'TAGEND', 'STR', 'MD_STR'")
      }
      val sb = StringBuilder(texts[i++])
      while (true) {
        val n = types[i]
        if (n != FlowTokens.TEXT && n != FlowTokens.TAGSTART && n != FlowTokens.TAGEND && n != FlowTokens.UNICODE_TEXT) break
        sb.append(texts[i++])
      }
      return FlowText(sb.toString(), type)
    }

    fun closed(type: Int) {
      expect(type, TEXT_TOKENS)
    }

    fun edgeText(): FlowText {
      val t = types[i]
      val type = when (t) {
        FlowTokens.STR -> LabelType.STRING
        FlowTokens.MD_STR -> LabelType.MARKDOWN
        FlowTokens.EDGE_TEXT, FlowTokens.UNICODE_TEXT -> LabelType.TEXT
        else -> fail("'EDGE_TEXT', 'STR', 'MD_STR'")
      }
      val sb = StringBuilder(texts[i++])
      while (types[i] == FlowTokens.EDGE_TEXT || types[i] == FlowTokens.UNICODE_TEXT) sb.append(texts[i++])
      return FlowText(sb.toString(), type)
    }

    fun textNoTags(): FlowText {
      val t = types[i]
      val type = when {
        t == FlowTokens.STR -> LabelType.TEXT
        t == FlowTokens.MD_STR -> LabelType.MARKDOWN
        NO_TAGS[t] -> LabelType.TEXT
        else -> fail("'NODE_STRING', 'STR', 'MD_STR'")
      }
      val sb = StringBuilder(texts[i++])
      while (NO_TAGS[types[i]]) sb.append(texts[i++])
      return FlowText(sb.toString(), type)
    }

    fun shapeData(): String {
      val sb = StringBuilder(texts[i++])
      while (types[i] == FlowTokens.SHAPE_DATA) sb.append(texts[i++])
      return sb.toString()
    }

    fun vertex(): String {
      val id = idString()
      val label: FlowText
      when (types[i]) {
        FlowTokens.SQS -> {
          i++
          label = text()
          closed(FlowTokens.SQE)
          db.addVertex(id, label, "square")
        }
        FlowTokens.DOUBLECIRCLESTART -> {
          i++
          label = text()
          closed(FlowTokens.DOUBLECIRCLEEND)
          db.addVertex(id, label, "doublecircle")
        }
        FlowTokens.PS -> {
          i++
          if (types[i] == FlowTokens.PS) {
            i++
            label = text()
            closed(FlowTokens.PE)
            expect(FlowTokens.PE)
            db.addVertex(id, label, "circle")
          } else {
            label = text()
            closed(FlowTokens.PE)
            db.addVertex(id, label, "round")
          }
        }
        FlowTokens.ELLIPSE_START -> {
          i++
          label = text()
          closed(FlowTokens.ELLIPSE_END)
          db.addVertex(id, label, "ellipse")
        }
        FlowTokens.STADIUMSTART -> {
          i++
          label = text()
          closed(FlowTokens.STADIUMEND)
          db.addVertex(id, label, "stadium")
        }
        FlowTokens.SUBROUTINESTART -> {
          i++
          label = text()
          closed(FlowTokens.SUBROUTINEEND)
          db.addVertex(id, label, "subroutine")
        }
        FlowTokens.VERTEX_WITH_PROPS_START -> {
          i++
          val field = expect(FlowTokens.NODE_STRING)
          expect(FlowTokens.COLON)
          val value = expect(FlowTokens.NODE_STRING)
          expect(FlowTokens.PIPE)
          label = text()
          closed(FlowTokens.SQE)
          db.addVertex(id, label, "rect", props = mapOf(field to value))
        }
        FlowTokens.CYLINDERSTART -> {
          i++
          label = text()
          closed(FlowTokens.CYLINDEREND)
          db.addVertex(id, label, "cylinder")
        }
        FlowTokens.DIAMOND_START -> {
          i++
          if (types[i] == FlowTokens.DIAMOND_START) {
            i++
            label = text()
            closed(FlowTokens.DIAMOND_STOP)
            expect(FlowTokens.DIAMOND_STOP)
            db.addVertex(id, label, "hexagon")
          } else {
            label = text()
            closed(FlowTokens.DIAMOND_STOP)
            db.addVertex(id, label, "diamond")
          }
        }
        FlowTokens.TAGEND -> {
          i++
          label = text()
          closed(FlowTokens.SQE)
          db.addVertex(id, label, "odd")
        }
        FlowTokens.TRAPSTART -> {
          i++
          label = text()
          if (types[i] == FlowTokens.INVTRAPEND) {
            i++
            db.addVertex(id, label, "lean_right")
          } else {
            closed(FlowTokens.TRAPEND)
            db.addVertex(id, label, "trapezoid")
          }
        }
        FlowTokens.INVTRAPSTART -> {
          i++
          label = text()
          if (types[i] == FlowTokens.TRAPEND) {
            i++
            db.addVertex(id, label, "lean_left")
          } else {
            closed(FlowTokens.INVTRAPEND)
            db.addVertex(id, label, "inv_trapezoid")
          }
        }
        else -> db.addVertex(id)
      }
      return id
    }

    fun styledVertex(): String {
      val id = vertex()
      if (types[i] == FlowTokens.STYLE_SEPARATOR) {
        i++
        db.setClass(id, idString())
      }
      return id
    }

    fun node(): MutableList<String> {
      val ids = mutableListOf(styledVertex())
      pendingData = null
      while (true) {
        val data = if (types[i] == FlowTokens.SHAPE_DATA) shapeData() else null
        if (types[i] != FlowTokens.SPACE) {
          pendingData = data
          return ids
        }
        do i++ while (types[i] == FlowTokens.SPACE)
        if (types[i] != FlowTokens.AMP) {
          if (data != null) fail("'AMP'")
          return ids
        }
        i++
        if (types[i] != FlowTokens.SPACE) fail("'SPACE'")
        do i++ while (types[i] == FlowTokens.SPACE)
        val next = styledVertex()
        if (data != null) {
          db.addVertex(ids[ids.size - 1], metadata = data)
        }
        ids.add(next)
      }
    }

    fun link(): FlowLinkInfo {
      var id: String? = null
      if (types[i] == FlowTokens.LINK_ID) id = texts[i++]
      if (types[i] == FlowTokens.LINK) {
        val info = db.destructLink(texts[i++])
        if (id != null) info.id = id
        if (types[i] == FlowTokens.PIPE) {
          i++
          info.text = text()
          closed(FlowTokens.PIPE)
          if (types[i] == FlowTokens.SPACE) i++
        }
        return info
      }
      if (types[i] == FlowTokens.START_LINK) {
        val start = texts[i++]
        val label = edgeText()
        val end = expect(FlowTokens.LINK, "'EDGE_TEXT'")
        val info = db.destructLink(end, start)
        info.text = label
        if (id != null) info.id = id
        return info
      }
      fail("'LINK', 'START_LINK'")
    }

    fun vertexStatement(collect: Boolean): List<String> {
      var stmt = node()
      val pd = pendingData
      if (pd != null) {
        db.addVertex(stmt[stmt.size - 1], metadata = pd)
      }
      var nodes = stmt
      while (true) {
        val t = types[i]
        if (t != FlowTokens.LINK && t != FlowTokens.START_LINK && t != FlowTokens.LINK_ID) return nodes
        val info = link()
        val next = node()
        val pdNext = pendingData
        if (pdNext != null) {
          db.addVertex(next[next.size - 1], metadata = pdNext)
        }
        db.addLink(stmt, next, info)
        if (collect) {
          val combined = ArrayList<String>(next.size + nodes.size)
          combined.addAll(next)
          combined.addAll(nodes)
          nodes = combined
        }
        stmt = next
      }
    }

    fun style(): String {
      if (!STYLE_PART[types[i]]) fail("'NODE_STRING', 'NUM', 'COLON', 'BRKT'")
      val sb = StringBuilder(texts[i++])
      while (STYLE_PART[types[i]]) sb.append(texts[i++])
      return sb.toString()
    }

    fun stylesOpt(): MutableList<String> {
      val out = mutableListOf(style())
      while (types[i] == FlowTokens.COMMA) {
        i++
        out.add(style())
      }
      return out
    }

    fun linkStyleStatement() {
      i++
      expect(FlowTokens.SPACE)
      val positions = ArrayList<String>()
      if (types[i] == FlowTokens.DEFAULT) {
        positions.add(texts[i++])
      } else {
        positions.add(expect(FlowTokens.NUM, "'DEFAULT'"))
        while (types[i] == FlowTokens.COMMA) {
          i++
          positions.add(expect(FlowTokens.NUM))
        }
      }
      expect(FlowTokens.SPACE)
      if (types[i] != FlowTokens.INTERPOLATE) {
        db.updateLink(positions, stylesOpt())
        return
      }
      i++
      expect(FlowTokens.SPACE)
      val interpolate = alphaNum()
      if (types[i] == FlowTokens.SPACE) {
        i++
        val styles = stylesOpt()
        db.updateLinkInterpolate(positions, interpolate)
        db.updateLink(positions, styles)
      } else {
        db.updateLinkInterpolate(positions, interpolate)
      }
    }

    fun linkTail(id: String, url: String) {
      if (types[i] != FlowTokens.SPACE) {
        db.setLink(id, url)
        return
      }
      i++
      if (types[i] == FlowTokens.LINK_TARGET) {
        db.setLink(id, url, texts[i++])
        return
      }
      val tooltip = expect(FlowTokens.STR, "'LINK_TARGET'")
      if (types[i] == FlowTokens.SPACE) {
        i++
        db.setLink(id, url, expect(FlowTokens.LINK_TARGET))
      } else {
        db.setLink(id, url)
      }
      db.setTooltip(id, tooltip)
    }

    fun clickStatement() {
      val id = texts[i++]
      when (types[i]) {
        FlowTokens.CALLBACKNAME -> {
          val name = texts[i++]
          val hasArgs = types[i] == FlowTokens.CALLBACKARGS
          val args = if (hasArgs) texts[i++] else null
          var tooltip: String? = null
          if (types[i] == FlowTokens.SPACE) {
            i++
            tooltip = expect(FlowTokens.STR)
          }
          if (hasArgs) db.setClickEvent(id, name, args) else db.setClickEvent(id, name)
          if (tooltip != null) db.setTooltip(id, tooltip)
        }
        FlowTokens.HREF -> {
          i++
          linkTail(id, expect(FlowTokens.STR))
        }
        FlowTokens.STR -> {
          linkTail(id, texts[i++])
        }
        else -> {
          val name = alphaNum()
          if (types[i] == FlowTokens.SPACE) {
            i++
            val tooltip = expect(FlowTokens.STR)
            db.setClickEvent(id, name)
            db.setTooltip(id, tooltip)
          } else {
            db.setClickEvent(id, name)
          }
        }
      }
    }

    fun subgraphHeader(): Frame {
      i++
      var t = types[i]
      if (t == FlowTokens.NEWLINE || t == FlowTokens.SEMI || t == FlowTokens.EOF) {
        i++
        return Frame(null, null)
      }
      expect(FlowTokens.SPACE, "'SEMI', 'NEWLINE', 'EOF'")
      val id = textNoTags()
      var title = id
      if (types[i] == FlowTokens.SQS) {
        i++
        title = text()
        closed(FlowTokens.SQE)
      }
      t = types[i]
      if (t != FlowTokens.NEWLINE && t != FlowTokens.SEMI && t != FlowTokens.EOF) {
        fail("'SEMI', 'NEWLINE', 'EOF', 'SQS'")
      }
      i++
      return Frame(id, title)
    }

    fun statement(collect: Boolean): DocItem? {
      val t = types[i]
      return when (t) {
        FlowTokens.STYLE -> {
          i++
          expect(FlowTokens.SPACE)
          val id = idString()
          expect(FlowTokens.SPACE)
          db.addVertex(id, style = stylesOpt())
          separator()
          null
        }
        FlowTokens.LINKSTYLE -> {
          linkStyleStatement()
          separator()
          null
        }
        FlowTokens.CLASSDEF -> {
          i++
          expect(FlowTokens.SPACE)
          val id = idString()
          expect(FlowTokens.SPACE)
          db.addClass(id, stylesOpt())
          separator()
          null
        }
        FlowTokens.CLASS -> {
          i++
          expect(FlowTokens.SPACE)
          val ids = idString()
          expect(FlowTokens.SPACE)
          db.setClass(ids, idString())
          separator()
          null
        }
        FlowTokens.CLICK -> {
          clickStatement()
          separator()
          null
        }
        FlowTokens.direction_tb,
        FlowTokens.direction_bt,
        FlowTokens.direction_rl,
        FlowTokens.direction_lr,
        FlowTokens.direction_td -> {
          i++
          DocItem.DirStmt(DIRECTIONS[t - FlowTokens.direction_tb])
        }
        FlowTokens.acc_title -> {
          i++
          val value = JsHelpers.jsTrim(expect(FlowTokens.acc_title_value))
          db.setAccTitle(value)
          DocItem.Str(value)
        }
        FlowTokens.acc_descr -> {
          i++
          val value = JsHelpers.jsTrim(expect(FlowTokens.acc_descr_value))
          db.setAccDescription(value)
          DocItem.Str(value)
        }
        FlowTokens.acc_descr_multiline_value -> {
          val value = JsHelpers.jsTrim(texts[i++])
          db.setAccDescription(value)
          DocItem.Str(value)
        }
        else -> {
          if (!ID[t]) fail(STATEMENT_START)
          val nodes = vertexStatement(collect)
          separator()
          if (nodes.isEmpty()) null else DocItem.StrList(nodes)
        }
      }
    }

    fun document() {
      val open = ArrayList<Frame>()
      var list = ArrayList<DocItem>()
      var collect = false
      while (true) {
        val t = types[i]
        if (t == FlowTokens.END) break
        if (t == FlowTokens.end) {
          if (open.isEmpty()) break
          val frame = open.removeAt(open.size - 1)
          i++
          val id = db.addSubGraph(frame.id, list, frame.title)
          list = frame.list as ArrayList<DocItem>
          collect = frame.collect
          if (collect) list.add(DocItem.Str(id))
        } else if (t == FlowTokens.SEMI || t == FlowTokens.NEWLINE || t == FlowTokens.SPACE || t == FlowTokens.EOF) {
          if (collect) list.add(DocItem.Str(texts[i]))
          i++
        } else if (t == FlowTokens.subgraph) {
          val frame = subgraphHeader()
          frame.list = list
          frame.collect = collect
          open.add(frame)
          list = ArrayList()
          collect = true
        } else {
          val item = statement(collect)
          if (collect && item != null) list.add(item)
        }
      }
      if (open.isNotEmpty()) fail("'end'")
    }

    while (types[i] == FlowTokens.SPACE || types[i] == FlowTokens.NEWLINE) i++
    expect(FlowTokens.GRAPH, "'SPACE', 'NEWLINE'")
    if (types[i] == FlowTokens.NODIR) {
      i++
      db.setDirection("TB")
    } else {
      val dir = expect(FlowTokens.DIR, "'NODIR'")
      var t = types[i]
      if (t == FlowTokens.SPACE) {
        do i++ while (types[i] == FlowTokens.SPACE)
        t = types[i]
        if (t != FlowTokens.NEWLINE) fail("'NEWLINE', 'SPACE'")
      } else if (t != FlowTokens.SEMI && t != FlowTokens.NEWLINE) {
        fail("'SEMI', 'NEWLINE', 'SPACE'")
      }
      i++
      db.setDirection(dir)
    }
    document()
    if (types[i] != FlowTokens.END) fail(STATEMENT_START)
  }
}

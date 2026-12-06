package io.pele.diagrams.usecase

import io.pele.diagrams.usecase.UsecaseTokens as T
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.util.JsHelpers.charCodeAt

internal object UsecaseParser {
  private const val LINE = 1
  private const val RELATION = 2
  private const val STYLE_PART = 4
  private const val FOLLOWS_NAME = 8
  private const val BOUNDARY_LINE = 16
  private const val CLOSES_LABEL = 32
  private const val METADATA_FIRST = 64

  private const val ARROWS =
    "DEPENDENCY_ARROW|GENERALIZATION|FORWARD_SOLID|BACKWARD_SOLID|MARKERLESS_SOLID|FORWARD_CIRCLE|BACKWARD_CIRCLE|FORWARD_CROSS|BACKWARD_CROSS"
  private const val NAMES = "IDENTIFIER|PLAIN_STRING|MARKDOWN_STRING"
  private const val LABELS = "PLAIN_STRING|MARKDOWN_STRING|LABEL_TEXT"
  private const val STATEMENTS =
    "ACC_TITLE_LINE|ACC_DESCR_LINE|ACC_DESCR_BLOCK|DIRECTION|ACTOR|SYSTEM_BOUNDARY|NOTE|JSON_DECLARATION_START|CLASS_DEF|CLASS|STYLE"
  private const val STYLE_PARTS =
    "WORD|PLAIN_STRING|NUMBER|HASH_COLOR|CSS_IDENTIFIER|CSS_ESCAPED_COMMA|DASH|DOT|PERCENT|CSS_PUNCTUATION|COLON|LPAREN|RPAREN|LBRACKET|RBRACKET|LBRACE|RBRACE|AT|MARKERLESS_SOLID"

  private val FLAGS = IntArray(T.RPAREN + 1).apply {
    fun flag(names: String, bits: Int) {
      for (name in names.split('|')) {
        if (name == "WORD") {
          for (t in T.USECASE..T.IDENTIFIER) this[t] = this[t] or bits
        } else {
          this[T.TOKEN_NAMES.indexOf(name)] = this[T.TOKEN_NAMES.indexOf(name)] or bits
        }
      }
    }
    flag("NEWLINE|COMMENT|$STATEMENTS|$NAMES", LINE)
    flag("IDENTIFIER|$ARROWS", RELATION)
    flag(STYLE_PARTS, STYLE_PART)
    flag("STEREOTYPE_START|CLASS_SEPARATOR|IDENTIFIER|$ARROWS|NEWLINE|EOF", FOLLOWS_NAME)
    flag("NEWLINE|COMMENT|ACTOR|$NAMES", BOUNDARY_LINE)
    flag("FORWARD_SOLID|MARKERLESS_SOLID|FORWARD_CIRCLE|FORWARD_CROSS", CLOSES_LABEL)
    flag("NEWLINE|IDENTIFIER|PLAIN_STRING|RBRACE", METADATA_FIRST)
  }

  private val FORBIDDEN = hashSetOf("allowmixing", "newpage", "package", "rectangle", "skinparam")
  private val RE_NON_WORD = Regex("\\W")
  private val RE_WORD_CH = Regex("\\w")

  private val STATEMENT_SEQUENCES: String by lazy {
    val names = NAMES.split('|')
    val metadata = names.flatMap { name ->
      listOf("NEWLINE", "IDENTIFIER", "PLAIN_STRING", "RBRACE").map { next -> "$name, METADATA_START, $next" }
    }
    val follows = "STEREOTYPE_START|CLASS_SEPARATOR|IDENTIFIER|$ARROWS|NEWLINE|EOF".split('|')
    val entities = names.flatMapIndexed { i, name ->
      (if (i == 0) listOf("LPAREN", "LBRACKET") + follows else follows).map { next -> "$name, $next" }
    }
    (listOf(STATEMENTS) + metadata + entities + metadata).joinToString("|")
  }

  private class Item(
    var id: String,
    var label: DraftLabel,
    var span: UsecaseSpan,
    val generated: Boolean,
    var shape: String? = null,
    var metadata: List<DraftProperty>? = null,
    var stereotype: String? = null,
    var stereotypeSpan: UsecaseSpan? = null,
    val classes: MutableList<String> = mutableListOf(),
    val classSpans: MutableList<UsecaseSpan> = mutableListOf(),
    var explicit: Boolean = false,
    var nodeSpan: UsecaseSpan = UsecaseSpan(0, 0),
  )

  private class Tail(
    var explicitId: String? = null,
    var explicitIdSpan: UsecaseSpan? = null,
    var type: String = "association",
    var arrowType: Int = UsecaseArrow.SOLID_ARROW,
    var label: DraftLabel? = null,
    var minlen: Int = 1,
    var target: Item? = null,
    var span: UsecaseSpan = UsecaseSpan(0, 0),
  )

  private class ParserState(private val src: String) {
    private val stream = UsecaseLexer.tokenize(src)
    private val types = stream.types
    private val starts = stream.starts
    private val ends = stream.ends
    private var p = 0
    private var lastEnd = 0
    private val drafts = Drafts()
    private var parent: DraftBoundary? = null
    private val pendingJson = ArrayList<Pair<DraftJson, Int>>()
    private var edgeCount = 0
    private var noteCount = 0

    private fun image(k: Int): String = src.substring(starts[k], ends[k])
    private fun span(k: Int): UsecaseSpan = UsecaseSpan(starts[k], ends[k])

    private fun fail(detail: String): Nothing {
      val (line, column) = UsecaseLexer.lineColumn(src, starts[p])
      throw PeleError(
        "Error parsing usecase diagram: $detail at ${UsecaseLexer.locationText(src, starts[p], ends[p])}",
        PeleErrorCode.SYNTAX,
        PeleErrorInfo(type = "usecase", line = line, column = column),
      )
    }

    private fun mismatch(name: String): Nothing =
      fail("Expecting token of type --> $name <-- but found --> '${image(p)}' <--")

    private fun expect(type: Int): Int {
      if (types[p] != type) mismatch(T.TOKEN_NAMES[type])
      return p++
    }

    private fun noAlternative(expected: String): Nothing {
      val list = expected.split('|').mapIndexed { i, seq -> "  ${i + 1}. [$seq]" }
      fail("Expecting: one of these possible Token sequences:\n${list.joinToString("\n")}\nbut found: '${image(p)}'")
    }

    private fun isWord(type: Int): Boolean = type in T.USECASE..T.IDENTIFIER
    private fun isLabelText(type: Int): Boolean = type in T.USECASE..T.LABEL_SYMBOL
    private fun isKey(type: Int): Boolean = type == T.IDENTIFIER || type == T.PLAIN_STRING

    private fun lineEnd() {
      lastEnd = ends[p - 1]
      if (types[p] == T.NEWLINE) p++
      else if (types[p] != T.EOF) noAlternative("NEWLINE|EOF")
    }

    private fun content(k: Int): UsecaseSpan {
      val trim = when (types[k]) {
        T.MARKDOWN_STRING -> 2
        T.PLAIN_STRING -> 1
        else -> 0
      }
      return UsecaseSpan(starts[k] + trim, ends[k] - trim)
    }

    private fun tokenLabel(k: Int): DraftLabel {
      val at = content(k)
      return DraftLabel(
        text = src.substring(at.start, at.end),
        type = if (types[k] == T.MARKDOWN_STRING) "markdown" else "text",
        span = at,
      )
    }

    private fun generatedId(label: String): String = RE_NON_WORD.replace(label, "_")

    private fun label(): DraftLabel {
      val type = types[p]
      if (type == T.PLAIN_STRING || type == T.MARKDOWN_STRING) return tokenLabel(p++)
      if (!isLabelText(type)) noAlternative(LABELS)
      val first = p
      while (isLabelText(types[p])) p++
      val at = UsecaseSpan(starts[first], ends[p - 1])
      return DraftLabel(src.substring(at.start, at.end), "text", at)
    }

    private fun property(): DraftProperty {
      val key = p
      if (!isKey(types[p])) noAlternative("IDENTIFIER|PLAIN_STRING")
      p++
      expect(T.COLON)
      val value = p
      val type = types[p]
      if (!isKey(type) && type != T.TRUE && type != T.FALSE) noAlternative("IDENTIFIER|PLAIN_STRING|TRUE|FALSE")
      p++
      val keySpan = content(key)
      val valueSpan = content(value)
      return DraftProperty(
        key = src.substring(keySpan.start, keySpan.end),
        value = when (type) {
          T.TRUE -> true
          T.FALSE -> false
          else -> src.substring(valueSpan.start, valueSpan.end)
        },
        span = UsecaseSpan(starts[key], ends[value]),
        keySpan = keySpan,
        valueSpan = valueSpan,
      )
    }

    private fun separatorAhead(): Boolean {
      val a = types[p]
      val b = types[p + 1]
      val c = types[p + 2]
      if (a == T.COMMA) return isKey(b) || (b == T.NEWLINE && (c == T.NEWLINE || isKey(c)))
      if (a != T.NEWLINE) return false
      return b == T.COMMA || isKey(b) || (b == T.NEWLINE && (c == T.NEWLINE || c == T.COMMA || isKey(c)))
    }

    private fun metadata(): List<DraftProperty> {
      expect(T.METADATA_START)
      val properties = ArrayList<DraftProperty>()
      while (types[p] == T.NEWLINE) p++
      if (isKey(types[p])) {
        properties.add(property())
        while (separatorAhead()) {
          if (types[p] == T.COMMA) p++
          else {
            while (types[p] == T.NEWLINE) p++
            if (types[p] == T.COMMA) p++
          }
          while (types[p] == T.NEWLINE) p++
          properties.add(property())
        }
        if (types[p] == T.COMMA) p++
        while (types[p] == T.NEWLINE) p++
      }
      expect(T.RBRACE)
      return properties
    }

    private fun occurrences(properties: List<DraftProperty>): List<MetadataOccurrence> =
      properties.map { it.toOccurrence() }

    private fun classSuffix(classes: MutableList<String>, spans: MutableList<UsecaseSpan>) {
      do {
        p++
        val id = expect(T.IDENTIFIER)
        classes.add(image(id))
        spans.add(span(id))
      } while (types[p] == T.COMMA)
    }

    private fun name(brackets: Boolean): Item {
      val k = p
      val type = types[p]
      return when {
        type == T.IDENTIFIER -> {
          p++
          val id = image(k)
          val open = types[p]
          val lbl: DraftLabel
          val shape: String?
          if (open == T.LPAREN || (brackets && open == T.LBRACKET)) {
            p++
            lbl = label()
            expect(if (open == T.LPAREN) T.RPAREN else T.RBRACKET)
            shape = if (open == T.LPAREN) "ellipse" else "rect"
          } else {
            lbl = tokenLabel(k)
            shape = null
          }
          Item(id = id, label = lbl, span = content(k), generated = false, shape = shape)
        }
        type == T.PLAIN_STRING || type == T.MARKDOWN_STRING -> {
          p++
          val lbl = tokenLabel(k)
          Item(id = generatedId(lbl.text), label = lbl, span = content(k), generated = true)
        }
        else -> noAlternative(NAMES)
      }
    }

    private fun element(actor: Boolean): Item {
      val first = p
      val item = name(!actor)
      if (actor) item.shape = null
      if (types[p] == T.METADATA_START) item.metadata = metadata()
      if (types[p] == T.STEREOTYPE_START) {
        p++
        val text = expect(T.STEREOTYPE_TEXT)
        expect(T.STEREOTYPE_END)
        item.stereotype = image(text).trim()
        item.stereotypeSpan = span(text)
      }
      if (types[p] == T.CLASS_SEPARATOR) classSuffix(item.classes, item.classSpans)
      item.explicit = item.shape != null || item.metadata != null || !item.stereotype.isNullOrEmpty()
      item.nodeSpan = UsecaseSpan(starts[first], ends[p - 1])
      return item
    }

    private fun draft(item: Item, kind: String): DraftElement = DraftElement(
      id = item.id,
      label = item.label,
      span = item.span,
      generated = item.generated,
      kind = kind,
      parent = parent,
      shape = item.shape,
      metadata = item.metadata,
      stereotype = item.stereotype,
      classes = item.classes,
    )

    private fun endpoint(item: Item, declares: Boolean): DraftEndpoint = DraftEndpoint(
      id = item.id,
      label = item.label,
      span = item.span,
      generated = item.generated,
      declares = declares,
      classed = item.classes.isNotEmpty(),
    )

    private fun occurrence(item: Item, defines: Boolean): NodeOccurrence = NodeOccurrence(
      id = item.id,
      span = item.nodeSpan,
      idSpan = item.span,
      labelSpan = item.label.span,
      defines = if (defines) true else null,
      stereotypeSpan = item.stereotypeSpan,
      metadata = item.metadata?.let { occurrences(it) },
      classSpans = if (item.classSpans.isNotEmpty()) item.classSpans else null,
    )

    private fun labeledRight(closers: Int): Boolean {
      if (types[p] < T.USECASE || types[p] > T.MARKDOWN_STRING) return false
      var k = p + 1
      while (true) {
        val type = types[k]
        if (type == T.MARKERLESS_SOLID || (FLAGS[type] and closers) != 0) return true
        if (type < T.USECASE || type > T.MARKDOWN_STRING) return false
        k++
      }
    }

    private fun minimumLength(k: Int): Int {
      val dashes = ends[k] - starts[k] - (if (types[k] == T.MARKERLESS_SOLID) 0 else 1)
      return maxOf(1, dashes - 1)
    }

    private fun relationTail(): Tail {
      val first = p
      val tail = Tail()
      if (types[p] == T.IDENTIFIER && types[p + 1] == T.AT) {
        tail.explicitId = image(p)
        tail.explicitIdSpan = span(p)
        p += 2
      }
      val k = p
      val type = types[p++]
      when (type) {
        T.DEPENDENCY_ARROW -> {
          expect(T.COLON)
          if (types[p] != T.INCLUDE && types[p] != T.EXTEND) noAlternative("INCLUDE|EXTEND")
          tail.type = if (types[p] == T.INCLUDE) "include" else "extend"
          tail.label = DraftLabel(tail.type, "text", span(p))
          p++
        }
        T.GENERALIZATION -> tail.type = "generalization"
        T.FORWARD_SOLID -> tail.minlen = minimumLength(k)
        T.BACKWARD_SOLID -> {
          tail.arrowType = UsecaseArrow.BACK_ARROW
          if (ends[k] - starts[k] == 3 && labeledRight(0)) {
            tail.label = label()
            tail.minlen = minimumLength(expect(T.MARKERLESS_SOLID))
          } else {
            tail.minlen = minimumLength(k)
          }
        }
        T.MARKERLESS_SOLID -> {
          tail.arrowType = UsecaseArrow.LINE_SOLID
          if (ends[k] - starts[k] == 2 && labeledRight(CLOSES_LABEL)) {
            tail.label = label()
            when (types[p]) {
              T.FORWARD_SOLID -> tail.arrowType = UsecaseArrow.SOLID_ARROW
              T.FORWARD_CIRCLE -> tail.arrowType = UsecaseArrow.CIRCLE_ARROW
              T.FORWARD_CROSS -> tail.arrowType = UsecaseArrow.CROSS_ARROW
              T.MARKERLESS_SOLID -> {}
              else -> noAlternative("FORWARD_SOLID|MARKERLESS_SOLID|FORWARD_CIRCLE|FORWARD_CROSS")
            }
            if (tail.arrowType == UsecaseArrow.SOLID_ARROW || tail.arrowType == UsecaseArrow.LINE_SOLID) {
              tail.minlen = minimumLength(p)
            }
            p++
          } else {
            tail.minlen = minimumLength(k)
          }
        }
        T.FORWARD_CIRCLE -> tail.arrowType = UsecaseArrow.CIRCLE_ARROW
        T.FORWARD_CROSS -> tail.arrowType = UsecaseArrow.CROSS_ARROW
        T.BACKWARD_CIRCLE, T.BACKWARD_CROSS -> {
          tail.arrowType =
            if (type == T.BACKWARD_CIRCLE) UsecaseArrow.CIRCLE_ARROW_REVERSED else UsecaseArrow.CROSS_ARROW_REVERSED
          if (labeledRight(0)) {
            tail.label = label()
            expect(T.MARKERLESS_SOLID)
          }
        }
        else -> {
          p--
          noAlternative(ARROWS)
        }
      }
      tail.target = element(false)
      tail.span = UsecaseSpan(starts[first], ends[p - 1])
      return tail
    }

    private fun statement(kind: String): GraphStatement = GraphStatement(kind, UsecaseSpan(0, 0))

    private fun relationship(
      source: Item,
      declaration: Boolean,
      tail: Tail,
      nodes: MutableList<NodeOccurrence>,
    ): GraphStatement {
      val target = tail.target!!
      if (target.explicit) drafts.elements.add(draft(target, "usecase"))
      drafts.relationships.add(
        DraftRelationship(
          source = endpoint(source, declaration),
          target = endpoint(target, target.explicit),
          span = tail.span,
          id = tail.explicitId,
          idSpan = tail.explicitIdSpan,
          type = tail.type,
          arrowType = tail.arrowType,
          label = tail.label,
          minlen = tail.minlen,
        )
      )
      nodes.add(occurrence(target, target.explicit))
      val out = statement("edge")
      out.nodes = nodes
      out.edges = listOf(
        EdgeOccurrence(
          id = tail.explicitId ?: "edge-${edgeCount++}",
          span = out.span,
          labelSpan = tail.label?.span,
          idSpan = tail.explicitIdSpan,
        )
      )
      return out
    }

    private fun declaration(nodes: List<NodeOccurrence>): GraphStatement =
      statement("node").apply { this.nodes = nodes }

    private fun actors(top: Boolean): GraphStatement {
      p++
      val items = ArrayList<Item>()
      items.add(element(true))
      var tail: Tail? = null
      if (types[p] == T.COMMA) {
        do {
          p++
          items.add(element(true))
        } while (types[p] == T.COMMA)
      } else if (top && (FLAGS[types[p]] and RELATION) != 0) {
        tail = relationTail()
      }
      lineEnd()
      for (item in items) drafts.elements.add(draft(item, "actor"))
      val nodes = items.map { occurrence(it, defines = true) }.toMutableList()
      return if (tail != null) relationship(items[0], true, tail, nodes) else declaration(nodes)
    }

    private fun entity(top: Boolean): GraphStatement {
      val source = element(false)
      val tail = if (top && (FLAGS[types[p]] and RELATION) != 0) relationTail() else null
      lineEnd()
      if (tail == null) {
        source.explicit = true
        if (source.shape == null) source.shape = "ellipse"
      }
      if (source.explicit) drafts.elements.add(draft(source, "usecase"))
      val nodes = mutableListOf(occurrence(source, defines = source.explicit))
      return if (tail != null) relationship(source, source.explicit, tail, nodes) else declaration(nodes)
    }

    private fun boundary(): GraphStatement {
      p++
      val named = name(true)
      val group = DraftBoundary(named.id, named.label, named.span, named.generated, named.classes)
      val inline = if (types[p] == T.METADATA_START) metadata() else null
      if (types[p] == T.CLASS_SEPARATOR) classSuffix(named.classes, named.classSpans)
      lineEnd()
      drafts.boundaries.add(group)
      parent = group
      val children = ArrayList<GraphStatement>()
      while ((FLAGS[types[p]] and BOUNDARY_LINE) != 0) children.add(line(false))
      parent = null
      val end = expect(T.END)
      lineEnd()
      val out = statement("group")
      out.group = group.id
      out.idSpan = group.span
      out.titleSpan = group.label.span
      out.endSpan = span(end)
      out.classSpans = named.classSpans
      if (children.isNotEmpty()) out.children = children
      if (inline != null) {
        out.metadata = occurrences(inline)
        drafts.metadata.add(DraftMetadata(group.id, group.span, inline, out))
      }
      return out
    }

    private fun style(): String {
      val first = p
      val type = types[p]
      when {
        isWord(type) || type == T.CSS_IDENTIFIER -> p++
        type == T.MARKERLESS_SOLID -> {
          p++
          if (!isWord(types[p])) mismatch("WORD")
          p++
        }
        else -> noAlternative("WORD|CSS_IDENTIFIER|MARKERLESS_SOLID")
      }
      expect(T.COLON)
      if ((FLAGS[types[p]] and STYLE_PART) == 0) {
        fail(
          "Expecting: expecting at least one iteration which starts with one of these possible Token sequences::\n  <[${STYLE_PARTS.replace("|", "] ,[")}]>\nbut found: '${image(p)}'",
        )
      }
      while ((FLAGS[types[p]] and STYLE_PART) != 0) p++
      return src.substring(starts[first], ends[p - 1]).replace("\\,", ",")
    }

    private fun styles(): List<String> {
      val out = ArrayList<String>()
      out.add(style())
      while (types[p] == T.COMMA) {
        p++
        out.add(style())
      }
      return out
    }

    private fun identifiers(): List<Int> {
      val out = ArrayList<Int>()
      out.add(expect(T.IDENTIFIER))
      while (types[p] == T.COMMA) {
        p++
        out.add(expect(T.IDENTIFIER))
      }
      return out
    }

    private fun reference(k: Int): NodeOccurrence {
      val at = content(k)
      return NodeOccurrence(id = image(k), span = at, idSpan = at)
    }

    private fun topStatement(): GraphStatement {
      val k = p
      val type = types[p]
      val out: GraphStatement
      when (type) {
        T.ACC_TITLE_LINE, T.ACC_DESCR_LINE, T.ACC_DESCR_BLOCK -> {
          p++
          val text = image(k)
          when (type) {
            T.ACC_DESCR_BLOCK -> drafts.accDescription = text.substring(text.indexOf('{') + 1, text.lastIndexOf('}')).trim()
            T.ACC_DESCR_LINE -> drafts.accDescription = text.substring(text.indexOf(':') + 1).trim()
            else -> drafts.accTitle = text.substring(text.indexOf(':') + 1).trim()
          }
          out = statement(if (type == T.ACC_TITLE_LINE) "accTitle" else "accDescr")
        }
        T.DIRECTION -> {
          p++
          val value = types[p]
          if (value < T.TD || value > T.RL) noAlternative("TD|TB|BT|LR|RL")
          drafts.direction = if (value == T.TD) "TB" else image(p)
          p++
          out = statement("direction")
        }
        T.ACTOR -> return actors(true)
        T.SYSTEM_BOUNDARY -> return boundary()
        T.NOTE -> {
          p++
          expect(T.FOR)
          val target = expect(T.IDENTIFIER)
          val text = label()
          drafts.notes.add(DraftNote(image(target), span(target), text))
          out = statement("note")
          out.ref = "note-${noteCount++}"
          out.refSpan = text.span
          out.nodes = listOf(reference(target))
        }
        T.JSON_DECLARATION_START -> {
          p++
          val literal = expect(T.JSON_OBJECT_LITERAL)
          val classes = ArrayList<String>()
          val classSpans = ArrayList<UsecaseSpan>()
          if (types[p] == T.CLASS_SEPARATOR) classSuffix(classes, classSpans)
          var from = starts[k] + 4
          while (charCodeAt(src, from) == 32 || charCodeAt(src, from) == 9) from++
          var to = from
          while (to < src.length && RE_WORD_CH.matches(src[to].toString())) to++
          val json = DraftJson(src.substring(from, to), emptyMap(), emptyMap(), UsecaseSpan(from, to), classes)
          drafts.jsons.add(json)
          pendingJson.add(Pair(json, literal))
          out = statement("json")
          out.nodes = listOf(NodeOccurrence(json.id, json.span, json.span, defines = true, classSpans = classSpans))
          out.classSpans = classSpans
        }
        T.CLASS_DEF -> {
          p++
          val ids = identifiers()
          drafts.classDefs.add(DraftClassDef(ids.map(::image), styles()))
          out = statement("classDef")
          out.ref = image(ids[0])
          out.refSpan = span(ids[0])
        }
        T.CLASS -> {
          p++
          val targets = identifiers()
          val classes = identifiers()
          drafts.classes.add(
            DraftClassAssign(
              targets.map { DraftClassTarget(image(it), span(it)) },
              classes.map(::image),
            )
          )
          out = statement("classAssign")
          out.ref = image(classes[0])
          out.refSpan = span(classes[0])
          out.nodes = targets.map(::reference)
        }
        T.STYLE -> {
          p++
          val target = expect(T.IDENTIFIER)
          drafts.styles.add(DraftStyleAssign(image(target), span(target), styles()))
          out = statement("style")
          out.nodes = listOf(reference(target))
        }
        else -> {
          val next = types[p + 1]
          if (next == T.METADATA_START) {
            if ((FLAGS[types[p + 2]] and METADATA_FIRST) == 0) noAlternative(STATEMENT_SEQUENCES)
            p++
            val target = reference(k)
            if (type != T.IDENTIFIER) target.id = generatedId(src.substring(target.span.start, target.span.end))
            val assigned = metadata()
            out = statement("metadata")
            out.nodes = listOf(target)
            out.metadata = occurrences(assigned)
            drafts.metadata.add(DraftMetadata(target.id, target.span, assigned, out))
          } else {
            val follows =
              (FLAGS[next] and FOLLOWS_NAME) != 0 || (type == T.IDENTIFIER && (next == T.LPAREN || next == T.LBRACKET))
            if (!follows || (type == T.IDENTIFIER && FORBIDDEN.contains(image(k).lowercase()))) {
              noAlternative(STATEMENT_SEQUENCES)
            }
            return entity(true)
          }
        }
      }
      lineEnd()
      return out
    }

    private fun line(top: Boolean): GraphStatement {
      val k = p
      val type = types[p]
      if (type == T.NEWLINE) {
        p++
        return GraphStatement("blank", span(k))
      }
      if (type == T.COMMENT) {
        p++
        lineEnd()
        return GraphStatement("comment", span(k))
      }
      val out = when {
        top -> topStatement()
        type == T.ACTOR -> actors(false)
        else -> entity(false)
      }
      out.span = UsecaseSpan(starts[k], lastEnd)
      out.edges?.forEach { it.span = out.span }
      return out
    }

    fun parse(title: String?): UsecaseModel {
      val header = expect(T.USECASE)
      lineEnd()
      val statements = ArrayList<GraphStatement>()
      while ((FLAGS[types[p]] and LINE) != 0) statements.add(line(true))
      if (types[p] != T.EOF) fail("Redundant input, expecting EOF but found: ${image(p)}")
      for ((json, literal) in pendingJson) {
        val parsed = UsecaseJson.parseOrderedJson(image(literal)) { UsecaseLexer.lineColumn(src, starts[literal]) }
        json.value = parsed.value
        json.propertyOrder = parsed.propertyOrder
      }
      return UsecaseDb.resolveUsecase(src, drafts, span(header), statements, title)
    }
  }

  fun parseUsecase(source: String, title: String?): UsecaseModel = ParserState(source).parse(title)
}

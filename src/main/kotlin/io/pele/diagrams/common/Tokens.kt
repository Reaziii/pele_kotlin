package io.pele.diagrams.common

import io.pele.errors.PeleError
import io.pele.errors.syntaxError
import io.pele.util.Chars
import io.pele.util.JsHelpers
import java.util.Collections
import java.util.WeakHashMap
import java.util.regex.Pattern

internal typealias Scanner = (src: String, at: Int, previous: Int) -> Int

internal const val JS_WS_CLASS = "[ \\t\\n\\r\\u000b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
internal const val JS_NON_WS_CLASS = "[^ \\t\\n\\r\\u000b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"

internal class TokenType(
  val name: String,
  val literal: String? = null,
  val pattern: Pattern? = null,
  val hidden: Boolean = false,
  val opener: Pattern? = null,
  val first: String? = null,
  var longer: List<TokenType>? = null,
  val scanner: (() -> Scanner)? = null,
  val match: Scanner? = null,
) {
  fun copy(
    name: String = this.name,
    literal: String? = this.literal,
    pattern: Pattern? = this.pattern,
    hidden: Boolean = this.hidden,
    opener: Pattern? = this.opener,
    first: String? = this.first,
    longer: List<TokenType>? = this.longer,
    scanner: (() -> Scanner)? = this.scanner,
    match: Scanner? = this.match,
  ): TokenType = TokenType(name, literal, pattern, hidden, opener, first, longer, scanner, match)
}

internal class Tokens(
  val kinds: IntArray,
  val starts: IntArray,
  val ends: IntArray,
  val src: String,
)

private class Table(
  val starting: Array<IntArray>,
  val every: IntArray,
  val longer: Array<IntArray?>,
)

private object TokenTables {
  private val tables = Collections.synchronizedMap(WeakHashMap<List<TokenType>, Table>())

  fun getOrPrepare(types: List<TokenType>): Table {
    tables[types]?.let { return it }
    val every = IntArray(types.size) { it }
    val starting = Array(128) { c ->
      val ch = c.toChar()
      val matches = ArrayList<Int>()
      for (k in types.indices) {
        val t = types[k]
        val ok = if (t.literal != null) {
          t.literal.isNotEmpty() && t.literal[0] == ch
        } else {
          t.first == null || t.first.indexOf(ch) >= 0
        }
        if (ok) matches.add(k)
      }
      matches.toIntArray()
    }
    val longer = Array<IntArray?>(types.size) { k ->
      val alts = types[k].longer ?: return@Array null
      IntArray(alts.size) { idx -> types.indexOf(alts[idx]) }
    }
    val table = Table(starting, every, longer)
    tables[types] = table
    return table
  }
}

internal object TokenScanner {
  fun tokenize(src: String, types: List<TokenType>, diagram: String): Tokens {
    val capacity = maxOf(16, src.length / 4)
    val kinds = ArrayList<Int>(capacity)
    val starts = ArrayList<Int>(capacity)
    val ends = ArrayList<Int>(capacity)
    val dead = BooleanArray(types.size)
    val table = TokenTables.getOrPrepare(types)
    val starting = table.starting
    val every = table.every
    val longer = table.longer
    val scanners = arrayOfNulls<Scanner>(types.size)
    val n = src.length

    fun matchToken(k: Int, p: Int): Int {
      if (dead[k]) return -1
      val type = types[k]
      val prev = if (kinds.isEmpty()) -1 else kinds[kinds.size - 1]
      type.match?.let { return it(src, p, prev) }
      type.scanner?.let { factory ->
        val s = scanners[k] ?: factory().also { scanners[k] = it }
        return s(src, p, prev)
      }
      type.literal?.let { lit ->
        return if (src.startsWith(lit, p)) p + lit.length else -1
      }
      val pattern = type.pattern!!
      val end = JsHelpers.matchStickyEnd(pattern, src, p)
      if (end >= 0) return end
      type.opener?.let { opener ->
        if (JsHelpers.matchStickyEnd(opener, src, p) >= 0) dead[k] = true
      }
      return -1
    }

    var p = 0
    while (p < n) {
      val c = src[p].code
      val candidates = if (c < 128) starting[c] else every
      var matched = false
      for (k in candidates) {
        var end = matchToken(k, p)
        if (end <= p) continue
        var kind = k
        val alts = longer[k]
        if (alts != null) {
          for (alt in alts) {
            val altEnd = matchToken(alt, p)
            if (altEnd > end) {
              kind = alt
              end = altEnd
              break
            }
          }
        }
        if (!types[kind].hidden) {
          kinds.add(kind)
          starts.add(p)
          ends.add(end)
        }
        p = end
        matched = true
        break
      }
      if (!matched) {
        throw syntaxError(diagram, src, p, "", lexical = true)
      }
    }
    kinds.add(-1)
    starts.add(n)
    ends.add(n)
    return Tokens(kinds.toIntArray(), starts.toIntArray(), ends.toIntArray(), src)
  }

  val ACC_DESCR = TokenType(
    name = "ACC_DESCR",
    pattern = Pattern.compile("[\\t ]*accDescr(?:[\\t ]*:([^\\n\\r]*?(?=%%)|[^\\n\\r]*)|$JS_WS_CLASS*\\{([^}]*)\\})"),
    first = "\t a",
  )

  val ACC_TITLE = TokenType(
    name = "ACC_TITLE",
    pattern = Pattern.compile("[\\t ]*accTitle[\\t ]*:(?:[^\\n\\r]*?(?=%%)|[^\\n\\r]*)"),
    first = "\t a",
  )

  val TITLE = TokenType(
    name = "TITLE",
    pattern = Pattern.compile("[\\t ]*title(?:[\\t ][^\\n\\r]*?(?=%%)|[\\t ][^\\n\\r]*|)"),
    first = "\t t",
  )

  fun titleBefore(rest: String): TokenType = TITLE.copy(
    pattern = Pattern.compile("[\\t ]*title(?:[\\t ][^\\n\\r]*?(?=%%)|[\\t ][^\\n\\r]*|(?!$rest))"),
  )

  val STRING = TokenType(
    name = "STRING",
    pattern = Pattern.compile("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'"),
    first = "\"'",
  )

  val NEWLINE = TokenType(
    name = "NEWLINE",
    pattern = Pattern.compile("\\r?\\n"),
    first = "\r\n",
  )

  val WHITESPACE = TokenType(
    name = "WHITESPACE",
    pattern = Pattern.compile("[\\t ]+"),
    hidden = true,
    first = "\t ",
  )

  val YAML = TokenType(
    name = "YAML",
    pattern = Pattern.compile("---[\\t ]*\\r?\\n(?:[\\S\\s]*?\\r?\\n)?---(?:\\r?\\n|(?!$JS_NON_WS_CLASS))"),
    hidden = true,
    opener = Pattern.compile("---[\\t ]*\\r?\\n"),
    first = "-",
  )

  val DIRECTIVE = TokenType(
    name = "DIRECTIVE",
    pattern = Pattern.compile("[\\t ]*%%\\{[\\S\\s]*?\\}%%(?:\\r?\\n|(?!$JS_NON_WS_CLASS))"),
    hidden = true,
    opener = Pattern.compile("[\\t ]*%%\\{"),
    first = "\t %",
  )

  val SINGLE_LINE_COMMENT = TokenType(
    name = "SINGLE_LINE_COMMENT",
    pattern = Pattern.compile("[\\t ]*%%[^\\n\\r]*"),
    first = "\t %",
    hidden = true,
  )

  fun keyword(word: String): TokenType = TokenType(
    name = word,
    pattern = Pattern.compile(Pattern.quote(word) + "(?:(?=%%)|(?!$JS_NON_WS_CLASS))"),
    first = word.substring(0, 1),
  )

  private val RE_ACC_DESCR = Pattern.compile("accDescr(?:[\\t ]*:([^\\n\\r]*)|$JS_WS_CLASS*\\{([^}]*)\\})")
  private val RE_ACC_TITLE = Pattern.compile("accTitle[\\t ]*:([^\\n\\r]*)")
  private val RE_TITLE = Pattern.compile("title([\\t ][^\\n\\r]*|)")
  private val RE_SPACES_MULTILINE = Pattern.compile("[\\t ]{2,}", Pattern.MULTILINE)
  private val RE_LEAD_WS = Pattern.compile("^$JS_WS_CLASS*", Pattern.MULTILINE)
  private val RE_TRAIL_WS = Pattern.compile("$JS_WS_CLASS+$", Pattern.MULTILINE)
  private val RE_NEWLINES = Pattern.compile("[\\n\\r]{2,}")

  private fun single(text: String): String =
    RE_SPACES_MULTILINE.matcher(JsHelpers.jsTrim(text)).replaceAll(" ")

  fun titleValue(text: String): String {
    val m = RE_TITLE.matcher(text)
    m.find()
    return single(m.group(1))
  }

  fun accTitleValue(text: String): String {
    val m = RE_ACC_TITLE.matcher(text)
    m.find()
    return single(m.group(1))
  }

  fun accDescrValue(text: String): String {
    val m = RE_ACC_DESCR.matcher(text)
    m.find()
    val g1 = m.group(1)
    if (g1 != null) return single(g1)
    var s = m.group(2)
    s = RE_LEAD_WS.matcher(s).replaceAll("")
    s = RE_TRAIL_WS.matcher(s).replaceAll("")
    s = RE_SPACES_MULTILINE.matcher(s).replaceAll(" ")
    return RE_NEWLINES.matcher(s).replaceAll("\n")
  }

  private val ESCAPES = mapOf(
    'b' to '\b',
    'f' to '\u000c',
    'n' to '\n',
    'r' to '\r',
    't' to '\t',
    'v' to '\u000b',
    '0' to '\u0000',
  )

  fun stringValue(text: String): String {
    if (!text.contains('\\')) return text.substring(1, text.length - 1)
    val out = StringBuilder()
    var i = 1
    while (i < text.length - 1) {
      val c = text[i]
      if (c == '\\') {
        val next = text[++i]
        out.append(ESCAPES[next] ?: next)
      } else {
        out.append(c)
      }
      i++
    }
    return out.toString()
  }
}

internal class Reader(
  val tokens: Tokens,
  val types: List<TokenType>,
  val diagram: String,
) {
  var i = 0
  val kinds: IntArray = tokens.kinds

  val kind: Int get() = kinds[i]

  fun text(index: Int = i): String = tokens.src.substring(tokens.starts[index], tokens.ends[index])

  fun take(): String = text(i++)

  fun accept(kind: Int): Boolean {
    if (kinds[i] != kind) return false
    i++
    return true
  }

  fun expect(kind: Int): String {
    if (kinds[i] != kind) fail("token of type '${types[kind].name}'")
    return take()
  }

  fun fail(expected: String): Nothing {
    val found = if (kind == -1) "end of input" else "`${text()}`"
    val src = tokens.src
    val starts = tokens.starts
    val ends = tokens.ends
    var at = starts[i]
    if (kind == -1) {
      var k = i
      while (k > 0 && JsHelpers.jsTrim(src.substring(starts[k - 1], ends[k - 1])).isEmpty()) k--
      if (k > 0) at = ends[k - 1]
    }
    throw syntaxError(diagram, src, at, "Expecting $expected but found $found.")
  }
}

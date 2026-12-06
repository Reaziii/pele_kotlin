package io.pele.diagrams.railroad

import io.pele.diagrams.common.JS_WS_CLASS
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.Scanner
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.util.Chars
import io.pele.util.JsHelpers
import java.util.regex.Pattern

internal sealed interface RailroadNode {
  data class Terminal(val value: String) : RailroadNode
  data class NonTerminal(val name: String) : RailroadNode
  data class Special(val text: String) : RailroadNode
  data class Sequence(val elements: List<RailroadNode>) : RailroadNode
  data class Choice(val alternatives: List<RailroadNode>) : RailroadNode
  data class Optional(val element: RailroadNode) : RailroadNode
  /** [max] is [Double.POSITIVE_INFINITY] when unbounded. */
  data class Repetition(val element: RailroadNode, val min: Int, val max: Double) : RailroadNode
}

internal class RailroadRule(
  val name: String,
  val definition: RailroadNode,
)

internal enum class Notation {
  RAILROAD,
  EBNF,
  ABNF,
  PEG,
}

internal object RailroadCommon {
  private const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
  private const val DIGITS = "0123456789"
  private val RE_SPACE_CHAR = Pattern.compile(JS_WS_CLASS)

  fun isSpace(c: Int): Boolean {
    if (c < 0) return false
    if (c == 32 || c in 9..13) return true
    return c > 127 && RE_SPACE_CHAR.matcher(c.toChar().toString()).matches()
  }

  private fun accDescrScanner(): Scanner {
    var unclosed = Int.MAX_VALUE
    return { src, at, _ ->
      if (!src.startsWith("accDescr", at)) {
        -1
      } else {
        val n = src.length
        var i = at + 8
        while (i < n && (src[i] == ' ' || src[i] == '\t')) i++
        if (i < n && src[i] == ':') {
          i++
          while (i < n) {
            val c = src[i].code
            if (c == 10 || c == 13 || (c == 37 && JsHelpers.charCodeAt(src, i + 1) == 37)) break
            i++
          }
          i
        } else {
          while (i < n && isSpace(src[i].code)) i++
          if (JsHelpers.charCodeAt(src, i) != 123 || i >= unclosed) {
            -1
          } else {
            val close = src.indexOf('}', i + 1)
            if (close == -1) {
              unclosed = i
              -1
            } else {
              close + 1
            }
          }
        }
      }
    }
  }

  fun title(rest: String): TokenType = TokenType(
    name = "TITLE",
    pattern = Pattern.compile("title(?:[\\t ][^\\n\\r]*?(?=%%)|[\\t ][^\\n\\r]*|(?!$rest))"),
    first = "t",
  )

  val ACC_TITLE: TokenType = TokenType(
    name = "ACC_TITLE",
    pattern = Pattern.compile("accTitle[\\t ]*:(?:[^\\n\\r]*?(?=%%)|[^\\n\\r]*)"),
    first = "a",
  )

  val ACC_DESCR: TokenType = TokenType(
    name = "ACC_DESCR",
    pattern = Pattern.compile("accDescr(?:[\\t ]*:([^\\n\\r]*?(?=%%)|[^\\n\\r]*)|$JS_WS_CLASS*\\{([^}]*)\\})"),
    first = "a",
    scanner = ::accDescrScanner,
  )

  fun literal(name: String, longer: List<TokenType>? = null): TokenType =
    TokenType(name = name, literal = name, longer = longer)

  fun opening(word: String, name: TokenType): TokenType =
    TokenScanner.keyword(word).copy(longer = listOf(name))

  fun identifier(name: String): TokenType = TokenType(
    name = name,
    pattern = Pattern.compile("[A-Z_a-z][\\w-]*"),
    first = "${LETTERS}_",
  )

  fun quoted(name: String): TokenType = TokenType(
    name = name,
    pattern = Pattern.compile("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'"),
    first = "\"'",
  )

  fun hiddenTokens(prefix: String): List<TokenType> = listOf(
    TokenType(
      name = "${prefix}_WHITESPACE",
      pattern = Pattern.compile("[\\t \\r\\n]+"),
      hidden = true,
      first = "\t \r\n",
    ),
    TokenScanner.YAML.copy(name = "${prefix}_YAML", first = "-"),
    TokenScanner.DIRECTIVE.copy(name = "${prefix}_DIRECTIVE", first = "\t %"),
    TokenScanner.SINGLE_LINE_COMMENT.copy(name = "${prefix}_SINGLE_LINE_COMMENT", first = "\t %"),
  )

  fun unescape(text: String): String {
    if (!text.contains('\\')) return text.substring(1, text.length - 1)
    val end = text.length - 1
    val out = StringBuilder()
    var i = 1
    while (i < end) {
      var c = text[i]
      if (c == '\\' && i + 1 < end) {
        c = text[++i]
        out.append(
          when (c) {
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            else -> c
          },
        )
      } else {
        out.append(c)
      }
      i++
    }
    return out.toString()
  }

  class ParsedGrammar(
    var title: String? = null,
    var accTitle: String? = null,
    var accDescr: String? = null,
    val rules: MutableList<RailroadRule> = ArrayList(),
  )

  fun parseGrammar(
    src: String,
    types: List<TokenType>,
    meta: Int,
    unquote: (String) -> String,
    rule: (Reader) -> RailroadRule,
  ): ParsedGrammar {
    val r = Reader(TokenScanner.tokenize(src, types, "railroad"), types, "railroad")
    val ast = ParsedGrammar()
    r.expect(0)
    while (true) {
      val kind = r.kind
      if (kind == meta) {
        val t = TokenScanner.titleValue(r.take())
        val quote = if (t.isNotEmpty()) t[0] else '\u0000'
        ast.title = if ((quote == '"' || quote == '\'') && t.endsWith(quote)) unquote(t) else t
      } else if (kind == meta + 1) {
        ast.accTitle = TokenScanner.accTitleValue(r.take())
      } else if (kind == meta + 2) {
        ast.accDescr = TokenScanner.accDescrValue(r.take())
      } else {
        break
      }
    }
    while (r.kind != -1) {
      ast.rules.add(rule(r))
    }
    return ast
  }

  fun childrenOf(node: RailroadNode): List<RailroadNode> = when (node) {
    is RailroadNode.Sequence -> node.elements
    is RailroadNode.Choice -> node.alternatives
    is RailroadNode.Optional -> listOf(node.element)
    is RailroadNode.Repetition -> listOf(node.element)
    is RailroadNode.Terminal,
    is RailroadNode.NonTerminal,
    is RailroadNode.Special -> emptyList()
  }

  fun sequence(elements: List<RailroadNode>): RailroadNode =
    if (elements.size == 1) elements[0] else RailroadNode.Sequence(elements)

  fun choice(alternatives: List<RailroadNode>): RailroadNode =
    if (alternatives.size == 1) alternatives[0] else RailroadNode.Choice(alternatives)

  fun repetition(element: RailroadNode, min: Int, max: Double = Double.POSITIVE_INFINITY): RailroadNode =
    RailroadNode.Repetition(element, min, max)

  inline fun <T, R> fold(
    root: T,
    crossinline children: (T) -> List<T>,
    crossinline build: (T, List<R>) -> R,
  ): R {
    val nodes = ArrayList<T>()
    val lists = ArrayList<List<T>>()
    val done = ArrayList<ArrayList<R>>()
    nodes.add(root)
    lists.add(children(root))
    done.add(ArrayList())
    while (true) {
      val top = nodes.size - 1
      val results = done[top]
      if (results.size < lists[top].size) {
        val child = lists[top][results.size]
        nodes.add(child)
        lists.add(children(child))
        done.add(ArrayList())
      } else {
        val value = build(nodes[top], results)
        if (top == 0) return value
        nodes.removeAt(top)
        lists.removeAt(top)
        done.removeAt(top)
        done[top - 1].add(value)
      }
    }
  }

  // ---- IR parser (railroad-beta) ----
  private object Ir {
    const val KEYWORD = 0
    const val NONTERMINAL = 1
    const val ZERO_OR_MORE = 2
    const val ONE_OR_MORE = 3
    const val SEQUENCE = 4
    const val OPTIONAL = 5
    const val TERMINAL = 6
    const val SPECIAL = 7
    const val CHOICE = 8
    const val EQUALS = 9
    const val SEMICOLON = 10
    const val OPEN = 11
    const val COMMA = 12
    const val CLOSE = 13
    const val TITLE = 14
    const val ID = 17
    const val STRING = 18

    val ID_TOK = identifier("RR_ID")
    fun word(name: String) = literal(name, listOf(ID_TOK))

    val TOKENS: List<TokenType> = listOf(
      opening("railroad-beta", ID_TOK),
      word("nonterminal"),
      word("zeroOrMore"),
      word("oneOrMore"),
      word("sequence"),
      word("optional"),
      word("terminal"),
      word("special"),
      word("choice"),
      literal("="),
      literal(";"),
      literal("("),
      literal(","),
      literal(")"),
      title("[\\w-]"),
      ACC_TITLE,
      ACC_DESCR,
      ID_TOK,
      quoted("RR_STRING"),
      *hiddenTokens("RR").toTypedArray(),
      TokenType(
        name = "RR_BLOCK_COMMENT",
        pattern = Pattern.compile("/\\*[\\s\\S]*?\\*/"),
        hidden = true,
        first = "/",
        opener = Pattern.compile("/\\*"),
      ),
    )

    sealed interface Expr {
      class SequenceExpr(val elements: MutableList<Expr> = ArrayList()) : Expr
      class ChoiceExpr(val alternatives: MutableList<Expr> = ArrayList()) : Expr
      class WrapperExpr(val kind: Int, var element: Expr? = null) : Expr
      class TerminalExpr(val value: String) : Expr
      class NonTerminalExpr(val name: String) : Expr
      class SpecialExpr(val text: String) : Expr
    }

    fun argument(r: Reader): String {
      r.i++
      r.expect(OPEN)
      val value = unescape(r.expect(STRING))
      r.expect(CLOSE)
      return value
    }

    fun expression(r: Reader): Expr {
      val open = ArrayList<Expr>()
      while (true) {
        val value: Expr = when (r.kind) {
          TERMINAL -> Expr.TerminalExpr(argument(r))
          NONTERMINAL -> Expr.NonTerminalExpr(argument(r))
          SPECIAL -> Expr.SpecialExpr(argument(r))
          SEQUENCE -> Expr.SequenceExpr()
          CHOICE -> Expr.ChoiceExpr()
          OPTIONAL, ONE_OR_MORE, ZERO_OR_MORE -> Expr.WrapperExpr(r.kind)
          else -> r.fail("an expression")
        }
        if (value is Expr.SequenceExpr || value is Expr.ChoiceExpr || value is Expr.WrapperExpr) {
          r.i++
          r.expect(OPEN)
          open.add(value)
          continue
        }
        var current = value
        while (true) {
          if (open.isEmpty()) return current
          val parent = open[open.size - 1]
          if (parent is Expr.WrapperExpr) {
            parent.element = current
          } else {
            if (parent is Expr.SequenceExpr) parent.elements.add(current)
            else (parent as Expr.ChoiceExpr).alternatives.add(current)
            if (r.accept(COMMA)) break
          }
          r.expect(CLOSE)
          open.removeAt(open.size - 1)
          current = parent
        }
      }
    }

    fun exprChildren(e: Expr): List<Expr> = when (e) {
      is Expr.SequenceExpr -> e.elements
      is Expr.ChoiceExpr -> e.alternatives
      is Expr.WrapperExpr -> listOf(e.element!!)
      else -> emptyList()
    }

    fun toNode(e: Expr): RailroadNode = fold<Expr, RailroadNode>(e, ::exprChildren) { node, kids ->
      when (node) {
        is Expr.TerminalExpr -> RailroadNode.Terminal(node.value)
        is Expr.NonTerminalExpr -> RailroadNode.NonTerminal(node.name)
        is Expr.SpecialExpr -> RailroadNode.Special(node.text)
        is Expr.SequenceExpr -> sequence(kids)
        is Expr.ChoiceExpr -> choice(kids)
        is Expr.WrapperExpr -> when (node.kind) {
          OPTIONAL -> RailroadNode.Optional(kids[0])
          ONE_OR_MORE -> repetition(kids[0], 1)
          else -> repetition(kids[0], 0)
        }
      }
    }

    fun parse(src: String): ParsedGrammar = parseGrammar(src, TOKENS, TITLE, ::unescape) { r ->
      val name = r.expect(ID)
      r.expect(EQUALS)
      val def = expression(r)
      r.expect(SEMICOLON)
      RailroadRule(name, toNode(def))
    }
  }

  // ---- ABNF parser (railroad-abnf-beta) ----
  private object Abnf {
    const val EQUALS = 1
    const val SEMICOLON = 2
    const val SLASH = 3
    const val GROUP = 4
    const val OPTION = 6
    const val TITLE = 8
    const val NAME = 11
    const val STRING = 12
    const val NUMBER = 13
    const val REPEAT = 14
    const val EXACT = 15

    val NAME_TOK = TokenType(
      name = "ABNF_RULENAME",
      pattern = Pattern.compile("[A-Za-z][A-Za-z0-9-]*"),
      first = LETTERS,
    )
    val COMMENT_TOK = TokenType(
      name = "ABNF_COMMENT",
      pattern = Pattern.compile(";[^\\n\\r]*"),
      hidden = true,
      first = ";",
    )

    val TOKENS: List<TokenType> = listOf(
      opening("railroad-abnf-beta", NAME_TOK),
      literal("="),
      literal(";", listOf(COMMENT_TOK)),
      literal("/"),
      literal("("),
      literal(")"),
      literal("["),
      literal("]"),
      title("[A-Za-z0-9-]"),
      ACC_TITLE,
      ACC_DESCR,
      NAME_TOK,
      TokenType(name = "ABNF_STRING", pattern = Pattern.compile("\"[^\"]*\""), first = "\""),
      TokenType(
        name = "ABNF_NUMVAL",
        pattern = Pattern.compile("%[xXdDbB][0-9A-Fa-f]+(?:-[0-9A-Fa-f]+|\\.[0-9A-Fa-f]+)*"),
        first = "%",
      ),
      TokenType(name = "ABNF_REPEAT", pattern = Pattern.compile("[0-9]*\\*[0-9]*"), first = "$DIGITS*"),
      TokenType(name = "ABNF_EXACT_REPEAT", pattern = Pattern.compile("[0-9]+"), first = DIGITS),
      *hiddenTokens("ABNF").toTypedArray(),
      COMMENT_TOK,
    )

    sealed interface Part {
      class Alternation(val alternatives: MutableList<Concatenation> = ArrayList()) : Part
      class Concatenation(val elements: MutableList<Element> = ArrayList()) : Part
      class Element(val repeat: String?, val primary: Primary) : Part
      sealed interface Primary : Part
      class StringLit(val value: String) : Primary
      class NumVal(val value: String) : Primary
      class RuleName(val name: String) : Primary
      class Group(val element: Alternation) : Primary
      class OptionalGroup(val element: Alternation) : Primary
    }

    private class Frame(
      val alternation: Part.Alternation,
      var concatenation: Part.Concatenation,
      val node: Part.Primary?,
      val close: Int,
      val repeat: String?,
    )

    private fun frame(
      node: Part.Primary?,
      alternation: Part.Alternation,
      close: Int,
      repeat: String?,
    ): Frame {
      val concat = Part.Concatenation()
      alternation.alternatives.add(concat)
      return Frame(alternation, concat, node, close, repeat)
    }

    fun alternation(r: Reader): Part.Alternation {
      val stack = ArrayList<Frame>()
      var top = frame(null, Part.Alternation(), -2, null)
      while (true) {
        var repeat = if (r.kind == REPEAT || r.kind == EXACT) r.take() else null
        var primary: Part.Primary
        val kind = r.kind
        when (kind) {
          STRING -> {
            val s = r.take()
            primary = Part.StringLit(s.substring(1, s.length - 1))
          }
          NUMBER -> primary = Part.NumVal(r.take())
          NAME -> primary = Part.RuleName(r.take())
          GROUP, OPTION -> {
            r.i++
            val element = Part.Alternation()
            stack.add(top)
            val node: Part.Primary = if (kind == GROUP) Part.Group(element) else Part.OptionalGroup(element)
            top = frame(node, element, kind + 1, repeat)
            continue
          }
          else -> r.fail("a string, a number, a name, or an opening bracket")
        }
        while (true) {
          top.concatenation.elements.add(Part.Element(repeat, primary))
          val k = r.kind
          if (k == top.close) {
            r.i++
            primary = top.node!!
            repeat = top.repeat
            top = stack.removeAt(stack.size - 1)
            continue
          }
          if (k == SLASH) {
            r.i++
            top.concatenation = Part.Concatenation()
            top.alternation.alternatives.add(top.concatenation)
          } else if (
            k != STRING && k != NUMBER && k != NAME &&
            k != GROUP && k != OPTION && k != REPEAT && k != EXACT
          ) {
            if (stack.isEmpty()) return top.alternation
            r.fail("token of type '${TOKENS[top.close].name}'")
          }
          break
        }
      }
    }

    fun partChildren(p: Part): List<Part> = when (p) {
      is Part.Alternation -> p.alternatives
      is Part.Concatenation -> p.elements
      is Part.Element -> listOf(p.primary)
      is Part.Group -> listOf(p.element)
      is Part.OptionalGroup -> listOf(p.element)
      is Part.StringLit, is Part.NumVal, is Part.RuleName -> emptyList()
    }

    fun toNode(part: Part): RailroadNode = fold<Part, RailroadNode>(part, ::partChildren) { p, kids ->
      when (p) {
        is Part.Alternation -> choice(kids)
        is Part.Concatenation -> sequence(kids)
        is Part.Element -> {
          val rep = p.repeat
          if (rep == null) {
            kids[0]
          } else {
            val star = rep.indexOf('*')
            val exact = star == -1
            val min = if (star > 0 || exact) JsHelpers.jsParseInt(rep, 10).toInt() else 0
            val max = if (exact) {
              min.toDouble()
            } else if (star < rep.length - 1) {
              JsHelpers.jsParseInt(rep.substring(star + 1), 10)
            } else {
              Double.POSITIVE_INFINITY
            }
            if (min == 0 && max == 1.0) RailroadNode.Optional(kids[0]) else repetition(kids[0], min, max)
          }
        }
        is Part.StringLit -> RailroadNode.Terminal(p.value)
        is Part.NumVal -> RailroadNode.Terminal(p.value)
        is Part.RuleName -> RailroadNode.NonTerminal(p.name)
        is Part.Group -> kids[0]
        is Part.OptionalGroup -> RailroadNode.Optional(kids[0])
      }
    }

    fun parse(src: String): ParsedGrammar =
      parseGrammar(src, TOKENS, TITLE, { text -> text.substring(1, text.length - 1) }) { r ->
        val name = r.expect(NAME)
        r.expect(EQUALS)
        val def = alternation(r)
        r.expect(SEMICOLON)
        RailroadRule(name, toNode(def))
      }
  }

  // ---- EBNF parser (railroad-ebnf-beta) ----
  private object Ebnf {
    const val DEFINES = 1
    const val EQUALS = 2
    const val SEMICOLON = 3
    const val BAR = 4
    const val COMMA = 5
    const val GROUP = 6
    const val OPTION = 8
    const val REPEAT = 10
    const val QUESTION = 12
    const val STAR = 13
    const val PLUS = 14
    const val MINUS = 15
    const val TITLE = 16
    const val ID = 19
    const val STRING = 20
    const val SPECIAL = 21

    fun specialSequence(src: String, at: Int, @Suppress("UNUSED_PARAMETER") prev: Int): Int {
      if (JsHelpers.charCodeAt(src, at) != 63) return -1
      var solid = false
      for (i in at + 1 until src.length) {
        val c = src[i].code
        if (c == 63) return if (solid) i + 1 else -1
        if (c == 59) return -1
        if (!isSpace(c)) solid = true
      }
      return -1
    }

    val ID_TOK = identifier("EBNF_ID")
    val SPECIAL_TOK = TokenType(
      name = "EBNF_SPECIAL_SEQUENCE",
      first = "?",
      scanner = { ::specialSequence },
    )
    val HIDDEN = hiddenTokens("EBNF")
    val ISO_COMMENT = TokenType(
      name = "EBNF_ISO_COMMENT",
      pattern = Pattern.compile("\\(\\*[\\s\\S]*?\\*\\)"),
      hidden = true,
      first = "(",
      opener = Pattern.compile("\\(\\*"),
    )

    val TOKENS: List<TokenType> = listOf(
      opening("railroad-ebnf-beta", ID_TOK),
      literal("::="),
      literal("="),
      literal(";"),
      literal("|"),
      literal(","),
      literal("(", listOf(ISO_COMMENT)),
      literal(")"),
      literal("["),
      literal("]"),
      literal("{"),
      literal("}"),
      literal("?", listOf(SPECIAL_TOK)),
      literal("*"),
      literal("+"),
      literal("-", listOf(HIDDEN[1])),
      title("[\\w-]"),
      ACC_TITLE,
      ACC_DESCR,
      ID_TOK,
      quoted("EBNF_STRING"),
      SPECIAL_TOK,
      *HIDDEN.toTypedArray(),
      TokenType(
        name = "EBNF_BLOCK_COMMENT",
        pattern = Pattern.compile("/\\*[\\s\\S]*?\\*/"),
        hidden = true,
        first = "/",
        opener = Pattern.compile("/\\*"),
      ),
      ISO_COMMENT,
    )

    sealed interface Part {
      class Choice(val alternatives: MutableList<Sequence> = ArrayList()) : Part
      class Sequence(val elements: MutableList<Term> = ArrayList()) : Part
      class Term(val base: Primary, val postfixes: MutableList<Postfix> = ArrayList()) : Part
      sealed interface Primary : Part
      class Terminal(val value: String) : Primary
      class NonTerminal(val name: String) : Primary
      class Special(val text: String) : Primary
      class Group(val element: Choice) : Primary
      class Optional(val element: Choice) : Primary
      class Repetition(val element: Choice) : Primary
    }

    sealed interface Postfix {
      data object Optional : Postfix
      data object ZeroOrMore : Postfix
      data object OneOrMore : Postfix
      class Exception(val except: Part.Primary) : Postfix
    }

    private class Frame(
      val choice: Part.Choice,
      var sequence: Part.Sequence,
      var term: Part.Term?,
      val node: Part.Primary?,
      val close: Int,
      val except: Boolean,
    )

    private fun frame(
      node: Part.Primary?,
      choice: Part.Choice,
      close: Int,
      except: Boolean,
    ): Frame {
      val seq = Part.Sequence()
      choice.alternatives.add(seq)
      return Frame(choice, seq, null, node, close, except)
    }

    fun definition(r: Reader): Part.Choice {
      val stack = ArrayList<Frame>()
      var top = frame(null, Part.Choice(), -2, false)
      var except = false
      while (true) {
        var primary: Part.Primary
        val kind = r.kind
        when (kind) {
          STRING -> primary = Part.Terminal(unescape(r.take()))
          ID -> primary = Part.NonTerminal(r.take())
          SPECIAL -> {
            val s = r.take()
            primary = Part.Special(JsHelpers.jsTrim(s.substring(1, s.length - 1)))
          }
          GROUP, OPTION, REPEAT -> {
            r.i++
            val element = Part.Choice()
            stack.add(top)
            val node: Part.Primary = when ((kind - GROUP) ushr 1) {
              0 -> Part.Group(element)
              1 -> Part.Optional(element)
              else -> Part.Repetition(element)
            }
            top = frame(node, element, kind + 1, except)
            except = false
            continue
          }
          else -> r.fail("a terminal, a name, or an opening bracket")
        }
        while (true) {
          if (except) {
            top.term!!.postfixes.add(Postfix.Exception(primary))
            except = false
          } else {
            val t = Part.Term(primary)
            top.term = t
            top.sequence.elements.add(t)
          }
          val postfixes = top.term!!.postfixes
          while (true) {
            when (r.kind) {
              QUESTION -> {
                r.i++
                postfixes.add(Postfix.Optional)
              }
              STAR -> {
                r.i++
                postfixes.add(Postfix.ZeroOrMore)
              }
              PLUS -> {
                r.i++
                postfixes.add(Postfix.OneOrMore)
              }
              else -> break
            }
          }
          val k = r.kind
          if (k == top.close) {
            r.i++
            primary = top.node!!
            except = top.except
            top = stack.removeAt(stack.size - 1)
            continue
          }
          when (k) {
            MINUS -> {
              r.i++
              except = true
            }
            COMMA -> r.i++
            BAR -> {
              r.i++
              top.sequence = Part.Sequence()
              top.choice.alternatives.add(top.sequence)
            }
            else -> if (k != STRING && k != ID && k != SPECIAL && k != GROUP && k != OPTION && k != REPEAT) {
              if (stack.isEmpty()) return top.choice
              r.fail("token of type '${TOKENS[top.close].name}'")
            }
          }
          break
        }
      }
    }

    fun partChildren(p: Part): List<Part> = when (p) {
      is Part.Choice -> p.alternatives
      is Part.Sequence -> p.elements
      is Part.Term -> buildList {
        add(p.base)
        for (postfix in p.postfixes) {
          if (postfix is Postfix.Exception) add(postfix.except)
        }
      }
      is Part.Group -> listOf(p.element)
      is Part.Optional -> listOf(p.element)
      is Part.Repetition -> listOf(p.element)
      is Part.Terminal, is Part.NonTerminal, is Part.Special -> emptyList()
    }

    fun toNode(part: Part): RailroadNode = fold<Part, RailroadNode>(part, ::partChildren) { p, kids ->
      when (p) {
        is Part.Choice -> choice(kids)
        is Part.Sequence -> sequence(kids)
        is Part.Term -> {
          var result = kids[0]
          var next = 1
          for (postfix in p.postfixes) {
            result = when (postfix) {
              Postfix.Optional -> RailroadNode.Optional(result)
              is Postfix.Exception -> RailroadNode.Sequence(listOf(result, RailroadNode.Terminal("-"), kids[next++]))
              Postfix.OneOrMore -> repetition(result, 1)
              Postfix.ZeroOrMore -> repetition(result, 0)
            }
          }
          result
        }
        is Part.Terminal -> RailroadNode.Terminal(p.value)
        is Part.NonTerminal -> RailroadNode.NonTerminal(p.name)
        is Part.Special -> RailroadNode.Special(p.text)
        is Part.Group -> kids[0]
        is Part.Optional -> RailroadNode.Optional(kids[0])
        is Part.Repetition -> repetition(kids[0], 0)
      }
    }

    fun parse(src: String): ParsedGrammar = parseGrammar(src, TOKENS, TITLE, ::unescape) { r ->
      val name = r.expect(ID)
      if (!r.accept(EQUALS)) r.expect(DEFINES)
      val def = definition(r)
      r.expect(SEMICOLON)
      RailroadRule(name, toNode(def))
    }
  }

  // ---- PEG parser (railroad-peg-beta) ----
  private object Peg {
    const val ARROW = 1
    const val SEMICOLON = 2
    const val SLASH = 3
    const val AND = 4
    const val NOT = 5
    const val QUESTION = 6
    const val STAR = 7
    const val PLUS = 8
    const val GROUP = 9
    const val GROUP_END = 10
    const val DOT = 11
    const val TITLE = 12
    const val ID = 15
    const val STRING = 16

    val ID_TOK = identifier("PEG_ID")
    val TOKENS: List<TokenType> = listOf(
      opening("railroad-peg-beta", ID_TOK),
      literal("<-"),
      literal(";"),
      literal("/"),
      literal("&"),
      literal("!"),
      literal("?"),
      literal("*"),
      literal("+"),
      literal("("),
      literal(")"),
      literal("."),
      title("[\\w-]"),
      ACC_TITLE,
      ACC_DESCR,
      ID_TOK,
      quoted("PEG_STRING"),
      *hiddenTokens("PEG").toTypedArray(),
      TokenType(
        name = "PEG_LINE_COMMENT",
        pattern = Pattern.compile("#[^\\n\\r]*"),
        hidden = true,
        first = "#",
      ),
    )

    sealed interface Part {
      class OrderedChoice(val alternatives: MutableList<Sequence> = ArrayList()) : Part
      class Sequence(val elements: MutableList<Prefix> = ArrayList()) : Part
      class Prefix(val operator: String?, val suffix: Suffix) : Part
      class Suffix(val primary: Primary, var operator: String? = null) : Part
      sealed interface Primary : Part
      class Literal(val value: String) : Primary
      class Identifier(val name: String) : Primary
      class AnyDot(val dot: String) : Primary
      class Group(val element: OrderedChoice) : Primary
    }

    private class Frame(
      val choice: Part.OrderedChoice,
      var sequence: Part.Sequence,
      val node: Part.Primary?,
      val operator: String?,
    )

    private fun frame(
      node: Part.Primary?,
      choice: Part.OrderedChoice,
      operator: String?,
    ): Frame {
      val seq = Part.Sequence()
      choice.alternatives.add(seq)
      return Frame(choice, seq, node, operator)
    }

    fun definition(r: Reader): Part.OrderedChoice {
      val stack = ArrayList<Frame>()
      var top = frame(null, Part.OrderedChoice(), null)
      while (true) {
        var operator = if (r.kind == AND || r.kind == NOT) r.take() else null
        var primary: Part.Primary
        when (r.kind) {
          STRING -> primary = Part.Literal(unescape(r.take()))
          ID -> primary = Part.Identifier(r.take())
          DOT -> primary = Part.AnyDot(r.take())
          GROUP -> {
            r.i++
            val element = Part.OrderedChoice()
            stack.add(top)
            top = frame(Part.Group(element), element, operator)
            continue
          }
          else -> r.fail("a literal, a name, a dot, or an opening parenthesis")
        }
        while (true) {
          val suffix = Part.Suffix(primary)
          if (r.kind == QUESTION || r.kind == STAR || r.kind == PLUS) suffix.operator = r.take()
          top.sequence.elements.add(Part.Prefix(operator, suffix))
          val k = r.kind
          if (k == GROUP_END && stack.isNotEmpty()) {
            r.i++
            primary = top.node!!
            operator = top.operator
            top = stack.removeAt(stack.size - 1)
            continue
          }
          if (k == SLASH) {
            r.i++
            top.sequence = Part.Sequence()
            top.choice.alternatives.add(top.sequence)
          } else if (k != AND && k != NOT && k != STRING && k != ID && k != DOT && k != GROUP) {
            if (stack.isEmpty()) return top.choice
            r.fail("token of type ')'")
          }
          break
        }
      }
    }

    fun partChildren(p: Part): List<Part> = when (p) {
      is Part.OrderedChoice -> p.alternatives
      is Part.Sequence -> p.elements
      is Part.Prefix -> listOf(p.suffix)
      is Part.Suffix -> listOf(p.primary)
      is Part.Group -> listOf(p.element)
      is Part.Literal, is Part.Identifier, is Part.AnyDot -> emptyList()
    }

    fun label(node: RailroadNode): String = when (node) {
      is RailroadNode.Terminal -> "\"${node.value}\""
      is RailroadNode.NonTerminal -> node.name
      is RailroadNode.Special -> node.text
      else -> "(...)"
    }

    fun toNode(part: Part): RailroadNode = fold<Part, RailroadNode>(part, ::partChildren) { p, kids ->
      val kid = kids.firstOrNull()
      when (p) {
        is Part.OrderedChoice -> choice(kids)
        is Part.Sequence -> sequence(kids)
        is Part.Prefix -> if (p.operator != null) RailroadNode.Special(p.operator + label(kid!!)) else kid!!
        is Part.Suffix -> {
          val op = p.operator
          if (op == null) kid!!
          else if (op == "?") RailroadNode.Optional(kid!!)
          else repetition(kid!!, if (op == "+") 1 else 0)
        }
        is Part.Literal -> RailroadNode.Terminal(p.value)
        is Part.Identifier -> RailroadNode.NonTerminal(p.name)
        is Part.AnyDot -> RailroadNode.Special(p.dot)
        is Part.Group -> kid!!
      }
    }

    fun parse(src: String): ParsedGrammar = parseGrammar(src, TOKENS, TITLE, ::unescape) { r ->
      val name = r.expect(ID)
      r.expect(ARROW)
      val def = definition(r)
      r.expect(SEMICOLON)
      RailroadRule(name, toNode(def))
    }
  }

  fun parseByNotation(src: String, notation: Notation): ParsedGrammar = when (notation) {
    Notation.EBNF -> Ebnf.parse(src)
    Notation.ABNF -> Abnf.parse(src)
    Notation.PEG -> Peg.parse(src)
    Notation.RAILROAD -> Ir.parse(src)
  }
}

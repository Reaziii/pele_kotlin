package io.pele.diagrams.git

import io.pele.detect.DiagramType
import io.pele.diagrams.common.Fit
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.JS_WS_CLASS
import io.pele.diagrams.common.Reader
import io.pele.diagrams.common.TokenScanner
import io.pele.diagrams.common.TokenType
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.svg.Accessible
import io.pele.svg.PaletteContext
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal object CommitType {
  const val NORMAL = 0
  const val REVERSE = 1
  const val HIGHLIGHT = 2
  const val MERGE = 3
  const val CHERRY_PICK = 4
}

internal class GitCommit(
  val id: String,
  val message: String,
  val seq: Int,
  val type: Int,
  val tags: List<String>,
  val parents: List<String>,
  val branch: String,
  val customType: Int? = null,
  val customId: Boolean = false,
)

internal class GitModel(
  var title: String?,
  var accTitle: String?,
  var accDescr: String?,
  val direction: String,
  val commits: LinkedHashMap<String, GitCommit>,
  val branches: LinkedHashMap<String, String?>,
  val lanes: List<String>,
  val currentBranch: String,
  val head: GitCommit?,
  val warnings: List<String>,
)

private object GitParser {
  private const val K_CHERRY_PICK = 0
  private const val K_GIT_GRAPH_COLON = 1
  private const val K_HIGHLIGHT = 2
  private const val K_GIT_GRAPH = 3
  private const val K_CHECKOUT = 4
  private const val K_REVERSE = 5
  private const val K_PARENT = 6
  private const val K_COMMIT = 7
  private const val K_NORMAL = 8
  private const val K_BRANCH = 9
  private const val K_ORDER = 10
  private const val K_SWITCH = 11
  private const val K_TYPE = 12
  private const val K_MERGE = 13
  private const val K_MSG = 14
  private const val K_TAG = 15
  private const val K_ID = 16
  private const val K_LR = 17
  private const val K_TB = 18
  private const val K_BT = 19
  private const val K_COLON = 20
  private const val K_ACC_DESCR = 21
  private val K_ACC_TITLE = 22
  private const val K_TITLE = 23
  private const val K_INT = 24
  private const val K_STRING = 25
  private const val K_NEWLINE = 26
  // 27: WHITESPACE, 28: YAML, 29: DIRECTIVE, 30: SINGLE_LINE_COMMENT (all hidden)
  private const val K_REFERENCE = 31

  private val REFERENCE = TokenType(name = "REFERENCE", pattern = Pattern.compile("\\w([-./\\w]*[-\\w])?"))
  private val NAME = listOf(REFERENCE)

  private fun word(name: String): TokenType =
    TokenType(name = name, literal = name, longer = NAME)

  private val TOKENS: List<TokenType> = listOf(
    word("cherry-pick"),
    TokenType(name = "gitGraph:", literal = "gitGraph:"),
    word("HIGHLIGHT"),
    TokenScanner.keyword("gitGraph").copy(longer = NAME),
    word("checkout"),
    word("REVERSE"),
    TokenType(name = "parent:", literal = "parent:"),
    word("commit"),
    word("NORMAL"),
    word("branch"),
    TokenType(name = "order:", literal = "order:"),
    word("switch"),
    TokenType(name = "type:", literal = "type:"),
    word("merge"),
    TokenType(name = "msg:", literal = "msg:"),
    TokenType(name = "tag:", literal = "tag:"),
    TokenType(name = "id:", literal = "id:"),
    word("LR"),
    word("TB"),
    word("BT"),
    TokenType(name = ":", literal = ":"),
    TokenScanner.ACC_DESCR.copy(opener = Pattern.compile("[\\t ]*accDescr$JS_WS_CLASS*\\{")),
    TokenScanner.ACC_TITLE,
    TokenScanner.titleBefore("[-./\\w]*[-\\w]"),
    TokenType(name = "INT", pattern = Pattern.compile("0|[1-9][0-9]*(?!\\.)")),
    TokenScanner.STRING,
    TokenScanner.NEWLINE,
    TokenScanner.WHITESPACE,
    TokenScanner.YAML,
    TokenScanner.DIRECTIVE,
    TokenScanner.SINGLE_LINE_COMMENT,
    REFERENCE,
  )

  private sealed interface Stmt {
    class Commit(val id: String?, val message: String?, val tags: List<String>, val type: String?) : Stmt
    class Branch(val name: String, val order: Int?) : Stmt
    class Merge(val branch: String, val id: String?, val tags: List<String>, val type: String?) : Stmt
    class Checkout(val branch: String) : Stmt
    class CherryPicking(val id: String?, val tags: List<String>, val parent: String?) : Stmt
  }

  private val RE_LEAD_WS = Pattern.compile("^\\s+")
  private val RE_LINE_LEAD_WS = Pattern.compile("\\n\\s+")

  private fun failSemantic(message: String): Nothing =
    throw PeleError(message, PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "gitGraph"))

  private fun typeCode(name: String): Int = when (name) {
    "REVERSE" -> CommitType.REVERSE
    "HIGHLIGHT" -> CommitType.HIGHLIGHT
    else -> CommitType.NORMAL
  }

  fun parseAndBuild(src: String, config: Config, externalTitle: String?): GitModel {
    val r = Reader(TokenScanner.tokenize(src, TOKENS, "gitGraph"), TOKENS, "gitGraph")
    var dir: String? = null
    var title: String? = null
    var accTitle: String? = null
    var accDescr: String? = null
    val statements = ArrayList<Stmt>()

    fun endOfLine() {
      if (r.kind == -1) return
      if (r.kind != K_NEWLINE) r.fail("a line break or the end of input")
      while (r.kind == K_NEWLINE) r.i++
    }

    fun name(): String {
      if (r.kind == K_REFERENCE) return r.take()
      if (r.kind == K_STRING) return TokenScanner.stringValue(r.take())
      r.fail("a branch name")
    }

    fun string(): String = TokenScanner.stringValue(r.expect(K_STRING))

    fun commitType(): String {
      if (r.kind != K_NORMAL && r.kind != K_REVERSE && r.kind != K_HIGHLIGHT) {
        r.fail("NORMAL, REVERSE, or HIGHLIGHT")
      }
      return r.take()
    }

    while (r.kind == K_NEWLINE) r.i++
    if (!r.accept(K_GIT_GRAPH_COLON)) {
      r.expect(K_GIT_GRAPH)
      val next = r.kinds[r.i + 1]
      if ((r.kind == K_LR || r.kind == K_TB || r.kind == K_BT) && next == K_COLON) {
        dir = r.take()
        r.i++
      } else {
        r.accept(K_COLON)
      }
    }

    while (r.kind != -1) {
      when (r.kind) {
        K_NEWLINE -> r.i++
        K_ACC_DESCR -> {
          accDescr = TokenScanner.accDescrValue(r.take())
          endOfLine()
        }
        K_ACC_TITLE -> {
          accTitle = TokenScanner.accTitleValue(r.take())
          endOfLine()
        }
        K_TITLE -> {
          title = TokenScanner.titleValue(r.take())
          endOfLine()
        }
        K_COMMIT -> {
          r.i++
          var id: String? = null
          var msg: String? = null
          val tags = ArrayList<String>()
          var type: String? = null
          while (true) {
            if (r.accept(K_ID)) id = string()
            else if (r.accept(K_TAG)) tags.add(string())
            else if (r.accept(K_TYPE)) type = commitType()
            else if (r.accept(K_MSG) || r.kind == K_STRING) msg = string()
            else break
          }
          endOfLine()
          statements.add(Stmt.Commit(id, msg, tags, type))
        }
        K_BRANCH -> {
          r.i++
          val branchName = name()
          val order = if (r.accept(K_ORDER)) JsHelpers.jsParseInt(r.expect(K_INT), 10).toInt() else null
          endOfLine()
          statements.add(Stmt.Branch(branchName, order))
        }
        K_MERGE -> {
          r.i++
          val branchName = name()
          var id: String? = null
          val tags = ArrayList<String>()
          var type: String? = null
          while (true) {
            if (r.accept(K_ID)) id = string()
            else if (r.accept(K_TAG)) tags.add(string())
            else if (r.accept(K_TYPE)) type = commitType()
            else break
          }
          endOfLine()
          statements.add(Stmt.Merge(branchName, id, tags, type))
        }
        K_CHECKOUT, K_SWITCH -> {
          r.i++
          val branchName = name()
          endOfLine()
          statements.add(Stmt.Checkout(branchName))
        }
        K_CHERRY_PICK -> {
          r.i++
          var id: String? = null
          val tags = ArrayList<String>()
          var parent: String? = null
          while (true) {
            if (r.accept(K_ID)) id = string()
            else if (r.accept(K_TAG)) tags.add(string())
            else if (r.accept(K_PARENT)) parent = string()
            else break
          }
          endOfLine()
          statements.add(Stmt.CherryPicking(id, tags, parent))
        }
        else -> r.fail("a statement, a title, or a line break")
      }
    }

    val git = config["gitGraph"] as? Map<*, *>
    val mainName = (git?.get("mainBranchName") as? String) ?: "main"
    val mainOrder = (git?.get("mainBranchOrder") as? Number)?.toDouble() ?: 0.0

    val commits = LinkedHashMap<String, GitCommit>()
    val branches = LinkedHashMap<String, String?>()
    branches[mainName] = null
    val orders = LinkedHashMap<String, Double?>()
    orders[mainName] = mainOrder
    val warnings = ArrayList<String>()
    var head: GitCommit? = null
    var current = mainName
    val direction = dir ?: "LR"
    var seq = 0

    fun nextId(): String {
      var salt = seq + 1
      while (true) {
        val hash = (salt * 0x9e3779b1.toInt()).toLong() and 0xffffffffL
        val id = "$seq-${hash.toString(16).padStart(8, '0').substring(0, 7)}"
        if (!commits.containsKey(id)) return id
        salt += 0x9e3779b1.toInt()
      }
    }

    fun add(commit: GitCommit) {
      head = commit
      commits[commit.id] = commit
      branches[current] = commit.id
    }

    fun checkout(branch: String) {
      if (!branches.containsKey(branch)) {
        failSemantic("Trying to checkout branch which is not yet created. (Help try using \"branch $branch\")")
      }
      current = branch
      val id = branches[branch]
      head = if (!id.isNullOrEmpty()) commits[id] else null
    }

    for (st in statements) {
      when (st) {
        is Stmt.Commit -> {
          val cid = st.id?.ifEmpty { null } ?: nextId()
          val commit = GitCommit(
            id = cid,
            message = st.message ?: "",
            seq = seq++,
            type = if (st.type != null) typeCode(st.type) else CommitType.NORMAL,
            tags = st.tags.toList(),
            parents = head?.let { listOf(it.id) } ?: emptyList(),
            branch = current,
          )
          if (commits.containsKey(commit.id)) warnings.add("Commit ID ${commit.id} already exists")
          add(commit)
        }
        is Stmt.Branch -> {
          if (branches.containsKey(st.name)) {
            failSemantic(
              "Trying to create an existing branch. (Help: Either use a new name if you want create a new branch or try using \"checkout ${st.name}\")",
            )
          }
          branches[st.name] = head?.id
          orders[st.name] = (st.order ?: 0).toDouble()
          checkout(st.name)
        }
        is Stmt.Merge -> {
          val other = st.branch
          val currentHead = branches[current]
          val otherHead = branches[other]
          val currentCommit = if (!currentHead.isNullOrEmpty()) commits[currentHead] else null
          val otherCommit = if (!otherHead.isNullOrEmpty()) commits[otherHead] else null
          if (currentCommit != null && otherCommit != null && currentCommit.branch == other) {
            failSemantic("Cannot merge branch '$other' into itself.")
          }
          if (current == other) failSemantic("Incorrect usage of \"merge\". Cannot merge a branch to itself")
          if (currentCommit == null) failSemantic("Incorrect usage of \"merge\". Current branch ($current)has no commits")
          if (!branches.containsKey(other)) failSemantic("Incorrect usage of \"merge\". Branch to be merged ($other) does not exist")
          if (otherCommit == null) failSemantic("Incorrect usage of \"merge\". Branch to be merged ($other) has no commits")
          if (currentCommit === otherCommit) failSemantic("Incorrect usage of \"merge\". Both branches have same head")
          val customId = st.id ?: ""
          if (customId.isNotEmpty() && commits.containsKey(customId)) {
            failSemantic("Incorrect usage of \"merge\". Commit with id:$customId already exists, use different custom id")
          }
          add(
            GitCommit(
              id = customId.ifEmpty { nextId() },
              message = "merged branch $other into $current",
              seq = seq++,
              parents = head?.let { listOf(it.id, otherHead ?: "") } ?: emptyList(),
              branch = current,
              type = CommitType.MERGE,
              customType = if (st.type != null) typeCode(st.type) else null,
              customId = customId.isNotEmpty(),
              tags = st.tags.toList(),
            ),
          )
        }
        is Stmt.Checkout -> checkout(st.branch)
        is Stmt.CherryPicking -> {
          val sourceId = st.id
          val source = if (!sourceId.isNullOrEmpty()) commits[sourceId] else null
          if (source == null) failSemantic("Incorrect usage of \"cherryPick\". Source commit id should exist and provided")
          if (!st.parent.isNullOrEmpty() && st.parent !in source.parents) {
            failSemantic("Invalid operation: The specified parent commit is not an immediate parent of the cherry-picked commit.")
          }
          if (source.type == CommitType.MERGE && st.parent.isNullOrEmpty()) {
            failSemantic(
              "Incorrect usage of cherry-pick: If the source commit is a merge commit, an immediate parent commit must be specified.",
            )
          }
          if (source.branch == current) failSemantic("Incorrect usage of \"cherryPick\". Source commit is already on current branch")
          val currentHead = branches[current]
          if (currentHead.isNullOrEmpty() || !commits.containsKey(currentHead)) {
            failSemantic("Incorrect usage of \"cherry-pick\". Current branch ($current)has no commits")
          }
          val resolvedTags = if (st.tags.isNotEmpty()) {
            st.tags.filter { it.isNotEmpty() }
          } else {
            val parentSuffix = if (source.type == CommitType.MERGE) "|parent:${st.parent}" else ""
            listOf("cherry-pick:${source.id}$parentSuffix")
          }
          add(
            GitCommit(
              id = nextId(),
              message = "cherry-picked ${source.message} into $current",
              seq = seq++,
              parents = head?.let { listOf(it.id, source.id) } ?: emptyList(),
              branch = current,
              type = CommitType.CHERRY_PICK,
              tags = resolvedTags,
            ),
          )
        }
      }
    }

    val lanes = orders.entries.mapIndexed { idx, entry ->
      val ord = entry.value ?: JsHelpers.jsParseFloat("0.$idx")
      Pair(entry.key, ord)
    }.sortedWith(compareBy { it.second }).map { it.first }

    return GitModel(
      title = title?.ifEmpty { null } ?: externalTitle,
      accTitle = accTitle?.let { RE_LEAD_WS.matcher(it).replaceAll("") },
      accDescr = accDescr?.let { RE_LINE_LEAD_WS.matcher(it).replaceAll("\n") },
      direction = direction,
      commits = commits,
      branches = branches,
      lanes = lanes,
      currentBranch = current,
      head = head,
      warnings = warnings,
    )
  }
}

internal object GitDiagram : Diagram<GitModel> {
  override val type = DiagramType.GIT_GRAPH

  private const val DOT = 7.0
  private const val STEP = 44.0
  private const val LANE = 44.0
  private const val CURVE = 36.0
  private const val GAP = 8.0
  private const val LABEL_GAP = 20.0
  private const val TAIL = 20.0
  private const val NOTCH = 7.0
  private const val TAG_GAP = 6.0
  private val HALF = sqrt(0.5)
  private val CLASSES = arrayOf("normal", "reverse", "highlight", "merge", "cherry-pick")

  private class View(
    val commit: GitCommit,
    val index: Int,
    val lane: Int,
    var m: Double,
    val label: Label?,
    val tags: List<Label>,
  )

  private fun flag(config: Config, key: String, fallback: Boolean): Boolean {
    val v = (config["gitGraph"] as? Map<*, *>)?.get(key)
    return if (v is Boolean) v else fallback
  }

  private fun tagWidth(tag: Label): Double = NOTCH + 4.0 + tag.width + 6.0

  private fun symbol(type: Int, x: Double, y: Double, color: String): String {
    val at = "cx=\"${num(x)}\" cy=\"${num(y)}\""
    if (type == CommitType.HIGHLIGHT) {
      return "<rect x=\"${num(x - DOT - 1.0)}\" y=\"${num(y - DOT - 1.0)}\" width=\"${(2 * DOT + 2).toInt()}\" height=\"${(2 * DOT + 2).toInt()}\" rx=\"2\" fill=\"$color\"/>"
    }
    if (type == CommitType.MERGE) {
      return "<circle $at r=\"${(DOT - 1).toInt()}\" fill=\"var(--_bg)\" stroke=\"$color\" stroke-width=\"2\"/><circle $at r=\"2.5\" fill=\"$color\"/>"
    }
    val dot = "<circle $at r=\"${DOT.toInt()}\" fill=\"$color\"/>"
    if (type == CommitType.REVERSE) {
      return dot +
        "<path d=\"M${num(x - 3.0)},${num(y - 3.0)}l6,6M${num(x - 3.0)},${num(y + 3.0)}l6,-6\" fill=\"none\" stroke=\"var(--_bg)\" stroke-width=\"1.5\" stroke-linecap=\"round\"/>"
    }
    if (type == CommitType.CHERRY_PICK) {
      return dot +
        "<path d=\"M${num(x - 2.6)},${num(y + 1.0)}L${num(x + 0.8)},${num(y - 4.2)}L${num(x + 2.6)},${num(y + 1.0)}\" fill=\"none\" stroke=\"var(--_bg)\" stroke-linejoin=\"round\"/>" +
        "<circle cx=\"${num(x - 2.6)}\" cy=\"${num(y + 2.2)}\" r=\"1.8\" fill=\"var(--_bg)\"/>" +
        "<circle cx=\"${num(x + 2.6)}\" cy=\"${num(y + 2.2)}\" r=\"1.8\" fill=\"var(--_bg)\"/>"
    }
    return dot
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): GitModel = GitParser.parseAndBuild(source, config, title)

  override fun render(model: GitModel, config: Config, options: RenderOptions): Rendered {
    if (model.direction != "LR") return draw(model, config, options, model.direction)
    return FitWidth.turnToFit(options) { down -> draw(model, config, options, if (down) "TB" else "LR") }
  }

  private fun draw(model: GitModel, config: Config, options: RenderOptions, direction: String): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.75)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0

    val showBranches = flag(config, "showBranches", true)
    val showCommitLabel = flag(config, "showCommitLabel", true)
    val rotate = flag(config, "rotateCommitLabel", true)
    val parallel = flag(config, "parallelCommits", false)
    val vertical = direction != "LR"
    val flip = direction == "BT"

    val laneOf = HashMap<String, Int>(model.lanes.size)
    model.lanes.forEachIndexed { idx, name -> laneOf[name] = idx }
    val laneCount = model.lanes.size
    val medium = JsHelpers.jsRound(size * 0.875)
    val names = model.lanes.map { name -> Fit.plainLabel(if (showBranches) name else "", measurer, medium, 4000.0) }

    val views = ArrayList<View>(model.commits.size)
    val byId = HashMap<String, View>(model.commits.size)
    for (commit in model.commits.values.sortedWith(compareBy { it.seq })) {
      val labelled =
        showCommitLabel &&
          commit.type != CommitType.CHERRY_PICK &&
          (commit.type != CommitType.MERGE || commit.customId)
      val tags = ArrayList<Label>()
      for (tag in commit.tags) {
        val label = Fit.plainLabel(tag, measurer, small, 4000.0)
        if (label.lines.isNotEmpty()) tags.add(label)
      }
      val view = View(
        commit = commit,
        index = views.size,
        lane = laneOf[commit.branch] ?: 0,
        m = 0.0,
        label = if (labelled) Fit.plainLabel(commit.id, measurer, small, 4000.0) else null,
        tags = tags,
      )
      views.add(view)
      byId[commit.id] = view
    }

    val half = DoubleArray(views.size)
    val tagHalf = DoubleArray(views.size)
    val lo = DoubleArray(laneCount) { DOT }
    val hi = DoubleArray(laneCount) { DOT }
    views.forEachIndexed { k, view ->
      var tagsMain = 0.0
      var tagsCross = 0.0
      for (tag in view.tags) {
        val w = tagWidth(tag)
        if (vertical) {
          tagsMain = max(tagsMain, tag.height)
          tagsCross += w + 4.0
        } else {
          tagsMain = max(tagsMain, w)
          tagsCross += tag.height + 3.0
        }
      }
      var labelMain = 0.0
      var labelCross = 0.0
      val label = view.label
      if (label != null && label.lines.isNotEmpty()) {
        if (rotate) {
          labelCross = 3.0 + HALF * (label.width + label.height)
        } else {
          labelMain = if (vertical) label.height else label.width
          labelCross = 6.0 + (if (vertical) label.width else label.height)
        }
      }
      half[k] = max(DOT, max(tagsMain / 2.0, labelMain / 2.0))
      tagHalf[k] = tagsMain / 2.0
      val tagSide = DOT + (if (view.tags.isNotEmpty()) TAG_GAP + tagsCross else 0.0)
      val labelSide = DOT + labelCross
      val lane = view.lane
      lo[lane] = max(lo[lane], if (vertical) labelSide else tagSide)
      hi[lane] = max(hi[lane], if (vertical) tagSide else labelSide)
    }

    val lead = DoubleArray(views.size)
    if (!vertical) {
      views.forEachIndexed { k, view ->
        if (tagHalf[k] == 0.0) return@forEachIndexed
        for (id in view.commit.parents) {
          val parent = byId[id]
          if (parent != null && parent.lane < view.lane) lead[k] = tagHalf[k] + 4.0
        }
      }
    }
    fun space(p: Int, k: Int): Double =
      max(STEP, max(half[p] + half[k] + GAP, if (lead[k] > 0.0) half[p] + CURVE + lead[k] else 0.0))

    views.forEachIndexed { k, view ->
      if (!parallel) {
        view.m = if (k == 0) 0.0 else views[k - 1].m + space(k - 1, k)
        return@forEachIndexed
      }
      var m = 0.0
      for (id in view.commit.parents) {
        val parent = byId[id]
        if (parent == null || parent.index >= k) continue
        m = max(m, parent.m + space(parent.index, k))
      }
      view.m = m
    }
    var end = 0.0
    for (view in views) end = max(end, view.m)

    val cross = DoubleArray(laneCount)
    for (i in 0 until laneCount) {
      val name = names[i]
      val reach = if (name.lines.isEmpty()) 0.0 else if (vertical) name.width / 2.0 + 8.0 else name.height / 2.0 + 2.0
      lo[i] = max(lo[i], reach)
      hi[i] = max(hi[i], reach)
      if (i > 0) cross[i] = cross[i - 1] + max(LANE, hi[i - 1] + lo[i] + GAP)
    }

    fun px(m: Double, c: Double): Double = if (vertical) c else m
    fun py(m: Double, c: Double): Double = if (vertical) (if (flip) -m else m) else c
    fun point(m: Double, c: Double): String = "${num(px(m, c))},${num(py(m, c))}"

    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    fun grow(x0: Double, y0: Double, x1: Double, y1: Double) {
      if (x0 < minX) minX = x0
      if (y0 < minY) minY = y0
      if (x1 > maxX) maxX = x1
      if (y1 > maxY) maxY = y1
    }

    val branches = StringBuilder()
    if (showBranches) {
      for (i in 0 until laneCount) {
        val name = names[i]
        val color = Theme.seriesColor(i)
        val c = cross[i]
        val w = name.width + 16.0
        val h = name.height + 4.0
        val from = if (name.lines.isEmpty()) -LABEL_GAP else -LABEL_GAP - (if (vertical) h else w)
        val cx = px(from + (if (vertical) h else w) / 2.0, c)
        val cy = py(from + (if (vertical) h else w) / 2.0, c)
        grow(px(-LABEL_GAP, c), py(-LABEL_GAP, c), px(-LABEL_GAP, c), py(-LABEL_GAP, c))
        grow(px(end + TAIL, c), py(end + TAIL, c), px(end + TAIL, c), py(end + TAIL, c))
        branches.append(
          "<g class=\"pele-branch\" data-id=\"${escText(model.lanes[i])}\">" +
            "<path class=\"pele-lane\" d=\"M${point(-LABEL_GAP, c)}L${point(end + TAIL, c)}\" stroke=\"$color\" stroke-dasharray=\"2 4\"/>",
        )
        if (name.lines.isNotEmpty()) {
          grow(cx - w / 2.0, cy - h / 2.0, cx + w / 2.0, cy + h / 2.0)
          branches.append(
            "<rect x=\"${num(cx - w / 2.0)}\" y=\"${num(cy - h / 2.0)}\" width=\"${num(w)}\" height=\"${num(h)}\" fill=\"$color\"${Theme.ROUNDED}/>" +
              labelSvg(name, cx, cy, " class=\"pele-label\"" + PaletteContext.seriesInkFill(i).ifEmpty { " fill=\"var(--_bg)\"" }),
          )
        }
        branches.append("</g>")
      }
    }

    val taken = Array(laneCount) { ArrayList<Double>() }
    for (view in views) taken[view.lane].add(view.m)
    if (parallel) for (list in taken) list.sort()
    fun busy(lane: Int, from: Double, to: Double): Boolean {
      val list = taken[lane]
      var low = 0
      var high = list.size
      while (low < high) {
        val mid = (low + high) ushr 1
        if (list[mid] <= from) low = mid + 1 else high = mid
      }
      return low < list.size && list[low] < to
    }

    val curves = StringBuilder()
    val lines = StringBuilder()
    for (view in views) {
      val commit = view.commit
      val c2 = cross[view.lane]
      val m2 = view.m
      for (j in commit.parents.indices) {
        val parent = byId[commit.parents[j]] ?: continue
        if (parent === view) continue
        val c1 = cross[parent.lane]
        val m1 = parent.m
        if (parent.lane == view.lane) {
          lines.append("<path class=\"pele-edge\" d=\"M${point(m1, c1)}L${point(m2, c2)}\" stroke=\"${Theme.seriesColor(view.lane)}\"/>")
          continue
        }
        val merged = j > 0 && commit.type == CommitType.MERGE
        val picked = j > 0 && !merged
        val d = StringBuilder("M").append(point(m1, c1))
        if (m2 <= m1) {
          val mid = (m1 + m2) / 2.0
          d.append("C${point(mid, c1)} ${point(mid, c2)} ${point(m2, c2)}")
        } else if (!merged && !busy(view.lane, m1, m2)) {
          val s = min(CURVE, m2 - m1)
          d.append("C${point(m1 + s / 2.0, c1)} ${point(m1 + s / 2.0, c2)} ${point(m1 + s, c2)}L${point(m2, c2)}")
        } else {
          val to = if (parent.lane < view.lane && m2 - lead[view.index] > m1) m2 - lead[view.index] else m2
          var s = min(CURVE, to - m1)
          var along = c1
          if (!merged || busy(parent.lane, m1, m2)) {
            along = if (c1 > c2) c2 + hi[view.lane] + GAP / 2.0 else c2 - lo[view.lane] - GAP / 2.0
            s = min(CURVE, (to - m1) / 2.0)
            d.append("C${point(m1 + s / 2.0, c1)} ${point(m1 + s / 2.0, along)} ${point(m1 + s, along)}")
          }
          d.append("L${point(to - s, along)}C${point(to - s / 2.0, along)} ${point(to - s / 2.0, c2)} ${point(to, c2)}")
          if (to < m2) d.append("L${point(m2, c2)}")
        }
        val cls = when {
          merged -> " pele-edge-merge"
          picked -> " pele-edge-cherry-pick"
          else -> ""
        }
        val color = Theme.seriesColor(if (merged) parent.lane else view.lane)
        val dash = if (picked) " stroke-dasharray=\"4 3\"" else ""
        curves.append("<path class=\"pele-edge$cls\" d=\"$d\" stroke=\"$color\"$dash/>")
      }
    }

    val commits = StringBuilder()
    for (view in views) {
      val commit = view.commit
      val label = view.label
      val tags = view.tags
      val x = px(view.m, cross[view.lane])
      val y = py(view.m, cross[view.lane])
      val type = commit.customType ?: commit.type
      grow(x - DOT - 1.0, y - DOT - 1.0, x + DOT + 1.0, y + DOT + 1.0)
      val written = commit.type < CommitType.MERGE && commit.message.isNotEmpty()
      val body = StringBuilder()
      if (written) body.append("<title>${escText(commit.message)}</title>")
      body.append(symbol(type, x, y, Theme.seriesColor(view.lane)))

      if (label != null && label.lines.isNotEmpty()) {
        val w = label.width
        val h = label.height
        fun back(cx: Double, cy: Double): String =
          "<rect x=\"${num(cx - w / 2.0 - 2.0)}\" y=\"${num(cy - h / 2.0 + 2.0)}\" width=\"${num(w + 4.0)}\" height=\"${num(h - 4.0)}\" rx=\"3\" fill=\"var(--_bg)\"/>"
        if (rotate) {
          val k = (HALF * h) / 2.0
          val ax = if (vertical) x - DOT - 3.0 - k else x + 3.0
          val ay = if (vertical) y else y + DOT + 3.0 + k
          val reach = HALF * w + k
          grow(ax - reach, if (flip) ay - reach else ay - k, ax + k, if (flip) ay + k else ay + reach)
          body.append(
            "<g class=\"pele-commit-label\" transform=\"rotate(${if (flip) 45 else -45} ${num(ax)} ${num(ay)})\">" +
              back(ax - w / 2.0, ay) +
              labelSvg(label, ax - w / 2.0, ay, "") +
              "</g>",
          )
        } else {
          val cx = if (vertical) x - DOT - 6.0 - w / 2.0 else x
          val cy = if (vertical) y else y + DOT + 6.0 + h / 2.0
          grow(cx - w / 2.0, cy - h / 2.0, cx + w / 2.0, cy + h / 2.0)
          body.append("<g class=\"pele-commit-label\">${back(cx, cy)}${labelSvg(label, cx, cy, "")}</g>")
        }
      }

      var offset = DOT + TAG_GAP
      var t = if (vertical) 0 else tags.size - 1
      while (t >= 0 && t < tags.size) {
        val tag = tags[t]
        val w = tagWidth(tag)
        val h = tag.height
        val left = if (vertical) x + offset else x - w / 2.0
        val cy = if (vertical) y else y - offset - h / 2.0
        offset += if (vertical) w + 4.0 else h + 3.0
        grow(left, cy - h / 2.0, left + w, cy + h / 2.0)
        body.append(
          "<g class=\"pele-tag\">" +
            "<path d=\"M${num(left)},${num(cy)}L${num(left + NOTCH)},${num(cy - h / 2.0)}H${num(left + w)}V${num(cy + h / 2.0)}H${num(left + NOTCH)}Z\" fill=\"var(--_s)\" stroke=\"var(--_b)\" stroke-linejoin=\"round\"/>" +
            "<circle cx=\"${num(left + NOTCH)}\" cy=\"${num(cy)}\" r=\"1.5\" fill=\"var(--_b)\"/>" +
            labelSvg(tag, left + NOTCH + 4.0 + tag.width / 2.0, cy, " fill=\"var(--_fg)\"") +
            "</g>",
        )
        t += if (vertical) 1 else -1
      }

      val merge = if (commit.type == CommitType.MERGE && type != CommitType.MERGE) " pele-commit-merge" else ""
      val cls = CLASSES.getOrElse(type) { CLASSES[0] }
      commits.append("<g class=\"pele-commit pele-commit-$cls$merge\" data-id=\"${escText(commit.id)}\">$body</g>")
    }

    if (minX > maxX) grow(0.0, 0.0, 0.0, 0.0)
    val title = LabelLayout.layoutLabel(model.title, false, measurer, size, 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 16.0 else 0.0
    val inner = max(maxX - minX, title.width)
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()
    val dx = pad - minX + (inner - (maxX - minX)) / 2.0
    val dy = pad + titleHeight - minY

    val content =
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g transform=\"translate(${num(dx)},${num(dy)})\">" +
        (if (branches.isNotEmpty()) "<g class=\"pele-branches\" fill=\"none\" font-size=\"${JsHelpers.jsNumberString(medium)}\">$branches</g>" else "") +
        (if (curves.isNotEmpty() || lines.isNotEmpty()) "<g class=\"pele-edges\" fill=\"none\" stroke-width=\"2\" stroke-linecap=\"round\">$curves$lines</g>" else "") +
        (if (commits.isNotEmpty()) "<g class=\"pele-commits\" font-size=\"${JsHelpers.jsNumberString(small)}\" fill=\"var(--_m)\">$commits</g>" else "") +
        "</g>"

    return Rendered(
      svg = Root.svgDocument("gitGraph", width, height, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = width,
      height = height,
      links = ArrayList(),
    )
  }
}

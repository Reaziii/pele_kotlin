package io.pele.diagrams.usecase

import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo

internal data class DraftLabel(
  val text: String,
  val type: String, // "text" | "markdown"
  val span: UsecaseSpan,
)

internal data class DraftProperty(
  val key: String,
  val value: Any, // String | Boolean
  val span: UsecaseSpan,
  val keySpan: UsecaseSpan,
  val valueSpan: UsecaseSpan,
) {
  fun toOccurrence(): MetadataOccurrence = MetadataOccurrence(key, span, keySpan, valueSpan)
}

internal interface Named {
  val id: String
  val label: DraftLabel
  val span: UsecaseSpan
  val generated: Boolean
}

internal data class DraftElement(
  override val id: String,
  override val label: DraftLabel,
  override val span: UsecaseSpan,
  override val generated: Boolean,
  val kind: String, // "actor" | "usecase"
  val parent: DraftBoundary? = null,
  val shape: String? = null,
  val metadata: List<DraftProperty>? = null,
  val stereotype: String? = null,
  val classes: MutableList<String> = mutableListOf(),
) : Named

internal data class DraftBoundary(
  override val id: String,
  override val label: DraftLabel,
  override val span: UsecaseSpan,
  override val generated: Boolean,
  val classes: MutableList<String> = mutableListOf(),
) : Named

internal data class DraftJson(
  val id: String,
  var value: Map<String, Any?>,
  var propertyOrder: Map<String, List<String>>,
  val span: UsecaseSpan,
  val classes: MutableList<String> = mutableListOf(),
)

internal data class DraftEndpoint(
  override val id: String,
  override val label: DraftLabel,
  override val span: UsecaseSpan,
  override val generated: Boolean,
  val declares: Boolean,
  val classed: Boolean,
) : Named

internal data class DraftRelationship(
  val source: DraftEndpoint,
  val target: DraftEndpoint,
  val span: UsecaseSpan,
  val id: String? = null,
  val idSpan: UsecaseSpan? = null,
  val type: String,
  val arrowType: Int,
  val label: DraftLabel? = null,
  val minlen: Int,
)

internal data class DraftNote(
  val target: String,
  val span: UsecaseSpan,
  val label: DraftLabel,
)

internal data class DraftMetadata(
  val target: String,
  val span: UsecaseSpan,
  val properties: List<DraftProperty>,
  val statement: GraphStatement,
)

internal data class DraftClassTarget(val id: String, val span: UsecaseSpan)

internal data class DraftClassAssign(
  val targets: List<DraftClassTarget>,
  val classes: List<String>,
)

internal data class DraftStyleAssign(
  val target: String,
  val span: UsecaseSpan,
  val styles: List<String>,
)

internal data class DraftClassDef(
  val ids: List<String>,
  val styles: List<String>,
)

internal class Drafts {
  val elements = ArrayList<DraftElement>()
  val boundaries = ArrayList<DraftBoundary>()
  val jsons = ArrayList<DraftJson>()
  val relationships = ArrayList<DraftRelationship>()
  val notes = ArrayList<DraftNote>()
  val metadata = ArrayList<DraftMetadata>()
  val classes = ArrayList<DraftClassAssign>()
  val styles = ArrayList<DraftStyleAssign>()
  val classDefs = ArrayList<DraftClassDef>()
  var direction: String? = null
  var accTitle: String = ""
  var accDescription: String = ""
}

internal object UsecaseDb {
  private data class Origin(
    val kind: String,
    val span: UsecaseSpan,
    val generated: Boolean,
    val label: String? = null,
  )

  private data class ElementState(
    val kind: String,
    val id: String,
    val label: DraftLabel,
    val span: UsecaseSpan,
    val generated: Boolean,
    val classes: MutableList<String> = mutableListOf(),
    var parent: DraftBoundary? = null,
    var shape: String? = null,
    var stereotype: String? = null,
    var stereotypeSpan: UsecaseSpan? = null,
    var actorType: String? = null,
    var icon: String? = null,
    var business: Boolean? = null,
  )

  private data class BoundaryState(
    val id: String,
    val label: DraftLabel,
    val span: UsecaseSpan,
    val generated: Boolean,
    val classes: MutableList<String> = mutableListOf(),
    var type: String? = null,
    var members: MutableList<String> = mutableListOf(),
  )

  private val RE_DESCR_INDENT = Regex("\\n\\s+")

  private fun pushUnique(target: MutableList<String>, values: List<String>) {
    if (values.isEmpty()) return
    val seen = HashSet<String>(target)
    for (value in values) {
      if (seen.add(value)) target.add(value)
    }
  }

  private fun inferKind(properties: List<DraftProperty>): String? {
    val possible = LinkedHashSet(listOf("actor", "usecase", "boundary", "edge"))
    for ((key, value) in properties) {
      when {
        key == "icon" -> {
          possible.clear()
          possible.add("actor")
        }
        key == "animate" || key == "animation" -> {
          possible.clear()
          possible.add("edge")
        }
        key == "type" -> {
          possible.clear()
          if (value == "rect" || value == "package") possible.add("boundary")
          else if (value == "normal" || value == "hollow" || value == "awesome") possible.add("actor")
        }
        key == "business" -> {
          possible.remove("boundary")
          possible.remove("edge")
        }
        else -> return null
      }
    }
    return if (possible.size == 1) possible.first() else null
  }

  fun resolveUsecase(
    src: String,
    drafts: Drafts,
    headerSpan: UsecaseSpan,
    statements: List<GraphStatement>,
    title: String?,
  ): UsecaseModel {
    val model = UsecaseModel()
    val actors = model.actors
    val useCases = model.useCases
    val systemBoundaries = model.systemBoundaries
    val symbols = HashMap<String, Origin>()
    val elements = LinkedHashMap<String, ElementState>()
    val boundaries = LinkedHashMap<String, BoundaryState>()
    val edges = HashMap<String, Relationship>()
    val first = HashMap<String, Int>()

    fun at(span: UsecaseSpan): String = UsecaseLexer.locationText(src, span.start, span.end)

    fun error(message: String, span: UsecaseSpan): PeleError {
      val (line, column) = UsecaseLexer.lineColumn(src, span.start)
      return PeleError(message, PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "usecase", line = line, column = column))
    }

    fun fail(message: String, span: UsecaseSpan): Nothing {
      throw error("$message at ${at(span)}", span)
    }

    fun conflict(
      message: String,
      current: UsecaseSpan,
      previous: UsecaseSpan,
      currentLabel: String? = null,
      previousLabel: String? = null,
    ): Nothing {
      fun suffix(label: String?): String = if (label == null) "" else " (label \"$label\")"
      throw error(
        "$message at ${at(current)}${suffix(currentLabel)}; previous declaration at ${at(previous)}${suffix(previousLabel)}",
        current,
      )
    }

    fun invalid(id: String, kind: String, property: DraftProperty): Nothing =
      fail("Metadata property '${property.key}' is invalid for $kind '$id'", property.keySpan)

    fun mention(id: String, offset: Int) {
      val prev = first[id]
      if (prev == null || offset < prev) first[id] = offset
    }

    fun <V> inOrder(values: Iterable<V>, idOf: (V) -> String): List<V> =
      values.sortedWith(compareBy { first[idOf(it)] ?: 0 })

    fun register(named: Named, kind: String) {
      symbols[named.id] = Origin(kind, named.span, named.generated, named.label.text)
    }

    fun claim(draft: Named, kind: String) {
      val origin = symbols[draft.id] ?: return
      val label = if (draft.generated) draft.label.text else null
      val originLabel = if (origin.generated) origin.label else null
      if (origin.kind != kind) {
        conflict("ID '${draft.id}' is declared as both ${origin.kind} and $kind", draft.span, origin.span, label, originLabel)
      }
      if (origin.generated || draft.generated) {
        conflict("Generated ID '${draft.id}' collides with another declaration", draft.span, origin.span, label, originLabel)
      }
    }

    fun unique(id: String, kind: String, span: UsecaseSpan) {
      val previous = symbols[id]
      if (previous != null) {
        conflict(
          "ID '$id' is declared more than once (${previous.kind} and $kind)",
          span,
          previous.span,
          null,
          if (previous.generated) previous.label else null,
        )
      }
      symbols[id] = Origin(kind, span, generated = false)
    }

    fun actorProperty(state: ElementState, property: DraftProperty, replace: Boolean) {
      val key = property.key
      val value = property.value
      fun clash(previous: Any?) {
        if (!replace && previous != null && previous != value) {
          conflict("Actor '${state.id}' has conflicting $key metadata", property.keySpan, state.span)
        }
      }
      when {
        key == "type" && (value == "normal" || value == "hollow" || value == "awesome") -> {
          clash(state.actorType)
          state.actorType = value as String
        }
        key == "icon" && value is String -> {
          clash(state.icon)
          state.icon = value
        }
        key == "business" && value is Boolean -> {
          clash(state.business)
          state.business = value
        }
        else -> invalid(state.id, "actor", property)
      }
    }

    fun elementMetadata(state: ElementState, properties: List<DraftProperty>?, replace: Boolean) {
      for (property in properties.orEmpty()) {
        if (state.kind == "actor") {
          actorProperty(state, property, replace)
        } else if (property.key == "business" && property.value is Boolean) {
          if (!replace && state.business != null && state.business != property.value) {
            conflict("Use case '${state.id}' has conflicting business metadata", property.keySpan, state.span)
          }
          state.business = property.value
        } else {
          invalid(state.id, "usecase", property)
        }
      }
    }

    fun publish(state: ElementState) {
      if (state.kind == "actor") {
        useCases.remove(state.id)
        val actor = Actor(
          id = state.id,
          label = state.label.text,
          labelType = state.label.type,
          type = if (!state.icon.isNullOrEmpty()) "icon" else (state.actorType ?: "normal"),
          icon = state.icon?.takeIf { it.isNotEmpty() },
          business = state.business ?: false,
          stereotype = state.stereotype?.takeIf { it.isNotEmpty() },
          parentId = state.parent?.id?.takeIf { it.isNotEmpty() },
          classes = state.classes.toMutableList(),
          styles = actors[state.id]?.styles?.toMutableList() ?: mutableListOf(),
        )
        actors[state.id] = actor
      } else {
        actors.remove(state.id)
        val useCase = UseCase(
          id = state.id,
          label = state.label.text,
          labelType = state.label.type,
          shape = state.shape ?: "ellipse",
          business = state.business ?: false,
          stereotype = state.stereotype?.takeIf { it.isNotEmpty() },
          parentId = state.parent?.id?.takeIf { it.isNotEmpty() },
          classes = state.classes.toMutableList(),
          styles = useCases[state.id]?.styles?.toMutableList() ?: mutableListOf(),
        )
        useCases[state.id] = useCase
      }
    }

    fun declareElement(draft: DraftElement) {
      claim(draft, draft.kind)
      val parent = draft.parent?.takeIf { it.id.isNotEmpty() }
      val existing = elements[draft.id]
      if (existing == null) {
        val state = ElementState(
          kind = draft.kind,
          id = draft.id,
          label = draft.label,
          span = draft.span,
          generated = draft.generated,
          classes = draft.classes.toMutableList(),
          parent = draft.parent,
          shape = draft.shape,
          stereotype = draft.stereotype,
          stereotypeSpan = if (draft.stereotype != null) draft.span else null,
        )
        elementMetadata(state, draft.metadata, replace = false)
        elements[draft.id] = state
        register(draft, draft.kind)
        return
      }
      if (existing.label.text != draft.label.text || existing.label.type != draft.label.type) {
        conflict("ID '${draft.id}' has conflicting labels", draft.span, existing.span)
      }
      if (draft.shape != null && existing.shape != null && draft.shape != existing.shape) {
        conflict("Use case '${draft.id}' has conflicting shapes", draft.span, existing.span)
      }
      val existingParentId = existing.parent?.id
      if (parent != null && !existingParentId.isNullOrEmpty() && parent.id != existingParentId) {
        conflict("Element '${draft.id}' belongs to more than one system boundary", parent.span, existing.parent!!.span)
      }
      if (draft.stereotype != null && existing.stereotype != null && draft.stereotype != existing.stereotype) {
        conflict("Element '${draft.id}' has conflicting stereotypes", draft.span, existing.stereotypeSpan ?: existing.span)
      }
      if (existing.shape == null) existing.shape = draft.shape
      if (existing.parent == null) existing.parent = draft.parent
      if (existing.stereotype == null) existing.stereotype = draft.stereotype
      if (existing.stereotypeSpan == null) existing.stereotypeSpan = if (draft.stereotype != null) draft.span else null
      pushUnique(existing.classes, draft.classes)
      elementMetadata(existing, draft.metadata, replace = false)
    }

    fun declareBoundary(draft: DraftBoundary) {
      claim(draft, "boundary")
      val existing = boundaries[draft.id]
      if (existing != null) {
        if (existing.label.text != draft.label.text || existing.label.type != draft.label.type) {
          conflict("Boundary '${draft.id}' has conflicting titles", draft.span, existing.span)
        }
        pushUnique(existing.classes, draft.classes)
        return
      }
      boundaries[draft.id] = BoundaryState(draft.id, draft.label, draft.span, draft.generated, draft.classes.toMutableList())
      register(draft, "boundary")
    }

    fun endpoint(end: DraftEndpoint): String {
      if (end.classed && !end.declares) {
        fail("Relationship endpoint '${end.id}' uses ::: without declaring the node", end.span)
      }
      val origin = symbols[end.id]
      if (origin != null) return origin.kind
      elements[end.id] = ElementState(
        kind = "usecase",
        id = end.id,
        label = end.label,
        span = end.span,
        generated = end.generated,
        shape = "ellipse",
      )
      register(end, "usecase")
      mention(end.id, end.span.start)
      return "usecase"
    }

    fun stylable(id: String, span: UsecaseSpan): Pair<MutableList<String>, MutableList<String>> {
      val kind = symbols[id]?.kind
      return when (kind) {
        "actor" -> actors[id]?.let { Pair(it.classes, it.styles) }
        "usecase" -> useCases[id]?.let { Pair(it.classes, it.styles) }
        "boundary" -> systemBoundaries[id]?.let { Pair(it.classes, it.styles) }
        "json" -> model.jsonNodes[id]?.let { Pair(it.classes, it.styles) }
        else -> edges[id]?.let { Pair(it.classes, it.styles) }
      } ?: fail("Class/style target '$id' is unresolved or anonymous", span)
    }

    val declarations = ArrayList<Pair<Int, () -> Unit>>()
    for (r in drafts.relationships) {
      mention(r.source.id, r.source.span.start)
      mention(r.target.id, r.target.span.start)
    }
    for (draft in drafts.elements) {
      mention(draft.id, draft.span.start)
      declarations.add(Pair(draft.span.start) { declareElement(draft) })
    }
    for (draft in drafts.boundaries) {
      mention(draft.id, draft.span.start)
      declarations.add(Pair(draft.span.start) { declareBoundary(draft) })
    }
    for (draft in drafts.jsons) {
      mention(draft.id, draft.span.start)
      declarations.add(Pair(draft.span.start) { unique(draft.id, "json", draft.span) })
    }
    for (r in drafts.relationships) {
      if (!r.id.isNullOrEmpty() && r.idSpan != null) {
        declarations.add(Pair(r.idSpan.start) { unique(r.id, "edge", r.idSpan) })
      }
    }
    declarations.sortWith(compareBy { it.first })
    for ((_, run) in declarations) run()

    for (state in inOrder(elements.values) { it.id }) publish(state)
    for (state in inOrder(boundaries.values) { it.id }) {
      systemBoundaries[state.id] = SystemBoundary(
        id = state.id,
        label = state.label.text,
        labelType = state.label.type,
      )
    }
    for (draft in inOrder(drafts.jsons) { it.id }) {
      model.jsonNodes[draft.id] = UsecaseJsonNode(
        id = draft.id,
        value = draft.value,
        propertyOrder = draft.propertyOrder,
        classes = draft.classes.toMutableList(),
      )
    }

    var anonymous = 0
    for (draft in drafts.relationships) {
      val source = draft.source
      val target = draft.target
      val type = draft.type
      val sourceKind = endpoint(source)
      val targetKind = endpoint(target)
      fun related(kind: String): Boolean = kind == "actor" || kind == "usecase" || kind == "json"
      if (!related(sourceKind)) {
        conflict("Relationship source '${source.id}' cannot be $sourceKind", source.span, symbols[source.id]!!.span)
      }
      if (!related(targetKind)) {
        conflict("Relationship target '${target.id}' cannot be $targetKind", target.span, symbols[target.id]!!.span)
      }
      if ((type == "include" || type == "extend") && (sourceKind != "usecase" || targetKind != "usecase")) {
        fail("$type relationship requires use-case endpoints", draft.span)
      }
      if (type == "generalization" && (sourceKind == "json" || sourceKind != targetKind)) {
        fail("Generalization requires actor-to-actor or use-case-to-use-case endpoints", draft.span)
      }
      if (type == "association" && (sourceKind == "json" || targetKind == "json") && draft.arrowType > 2) {
        fail(
          "JSON relationship '${source.id}' to '${target.id}' permits only point, reversed-point, or markerless solid association",
          draft.span,
        )
      }
      val id = draft.id ?: "edge-${anonymous++}"
      val relationship = Relationship(
        id = id,
        explicitId = !draft.id.isNullOrEmpty(),
        source = source.id,
        target = target.id,
        type = type,
        arrowType = draft.arrowType,
        minlen = draft.minlen,
      )
      if (draft.label != null) {
        relationship.label = draft.label.text
        relationship.labelType = draft.label.type
      }
      model.relationships.add(relationship)
      edges[id] = relationship
    }

    val declaredActors = HashMap(actors)
    val declaredUseCases = HashMap(useCases)
    actors.clear()
    useCases.clear()
    for (state in inOrder(elements.values) { it.id }) {
      val actor = declaredActors[state.id]
      val useCase = declaredUseCases[state.id]
      if (actor != null) actors[state.id] = actor
      else if (useCase != null) useCases[state.id] = useCase
      else publish(state)
    }

    for ((target, span, properties, statement) in drafts.metadata) {
      val origin = symbols[target]
      if (origin == null) {
        val inferred = inferKind(properties)
        fail("Metadata target '$target' is unresolved${if (inferred != null) " (metadata implies $inferred)" else ""}", span)
      }
      val kind = origin.kind
      if (kind == "actor" || kind == "usecase") {
        elementMetadata(elements[target]!!, properties, replace = true)
      } else if (kind == "edge") {
        statement.kind = "edgeMetadata"
        statement.edges = listOf(EdgeOccurrence(id = target, span = statement.span, idSpan = span, metadata = statement.metadata))
        statement.nodes = null
      }
      val boundary = boundaries[target]
      val edge = edges[target]
      if (kind != "actor" && kind != "usecase") {
        for (property in properties) {
          val key = property.key
          val value = property.value
          when {
            kind == "boundary" && boundary != null && key == "type" && (value == "rect" || value == "package") ->
              boundary.type = value as String
            kind == "edge" && edge != null && key == "animate" && value is Boolean ->
              edge.animate = value
            kind == "edge" && edge != null && key == "animation" && (value == "fast" || value == "slow") -> {
              edge.animation = value as String
              edge.animate = true
            }
            else -> invalid(target, kind, property)
          }
        }
      }
    }
    for (relationship in model.relationships) {
      if (relationship.animation != null) relationship.animate = true
    }

    for (state in elements.values) {
      if (state.kind == "actor") {
        if (!state.icon.isNullOrEmpty() && !state.actorType.isNullOrEmpty() && state.actorType != "normal") {
          fail("Actor '${state.id}' cannot combine icon with type '${state.actorType}'", state.span)
        }
        if (state.business == true && (!state.icon.isNullOrEmpty() || state.actorType == "awesome")) {
          fail("Business actor '${state.id}' must use normal or hollow geometry", state.span)
        }
      } else if (state.shape == "rect" && state.business == true) {
        fail("Rectangular use case '${state.id}' cannot be a business use case", state.span)
      }
      publish(state)
    }

    for (draft in drafts.elements.sortedWith(compareBy { it.span.start })) {
      val pid = draft.parent?.id?.takeIf { it.isNotEmpty() } ?: continue
      val members = boundaries[pid]!!.members
      if (!members.contains(draft.id)) members.add(draft.id)
    }
    for (state in boundaries.values) {
      val boundary = systemBoundaries[state.id]!!
      boundary.type = state.type ?: "rect"
      boundary.members = state.members
      boundary.classes = state.classes.toMutableList()
    }

    var notesCount = 0
    for (draft in drafts.notes) {
      val origin = symbols[draft.target]
        ?: fail("Note target '${draft.target}' is unresolved", draft.span)
      if (origin.kind != "actor" && origin.kind != "usecase") {
        conflict("Note target '${draft.target}' must be an actor or use case, not ${origin.kind}", draft.span, origin.span)
      }
      val id = "note-${notesCount++}"
      model.notes[id] = UsecaseNote(id, draft.target, draft.label.text, draft.label.type)
    }

    for (definition in drafts.classDefs) {
      for (id in definition.ids) model.classDefs[id] = ClassDef(id, definition.styles.toMutableList())
    }
    for (assignment in drafts.classes) {
      for (target in assignment.targets) pushUnique(stylable(target.id, target.span).first, assignment.classes)
    }
    for (assignment in drafts.styles) {
      stylable(assignment.target, assignment.span).second.addAll(assignment.styles)
    }

    model.direction = drafts.direction ?: model.direction
    model.title = title
    model.accTitle = drafts.accTitle
    model.accDescription = drafts.accDescription
    model.accDescr = drafts.accDescription.replace(RE_DESCR_INDENT, "\n")
    model.source = src
    model.headerSpan = headerSpan
    model.statements = statements
    return model
  }
}

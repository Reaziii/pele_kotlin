package io.pele.detect

import java.util.regex.Pattern

enum class DiagramType(val id: String) {
  FLOWCHART("flowchart"),
  SEQUENCE("sequence"),
  CLASS("class"),
  STATE("state"),
  ER("er"),
  PIE("pie"),
  GANTT("gantt"),
  GIT_GRAPH("gitGraph"),
  MINDMAP("mindmap"),
  TIMELINE("timeline"),
  JOURNEY("journey"),
  XYCHART("xychart"),
  QUADRANT_CHART("quadrantChart"),
  REQUIREMENT("requirement"),
  C4("c4"),
  SANKEY("sankey"),
  BLOCK("block"),
  PACKET("packet"),
  KANBAN("kanban"),
  ARCHITECTURE("architecture"),
  RADAR("radar"),
  TREEMAP("treemap"),
  INFO("info"),
  AGENTFLOW("agentflow"),
  USECASE("usecase"),
  RAILROAD("railroad"),
  TREE_VIEW("treeView"),
  VENN("venn"),
  CYNEFIN("cynefin"),
  WARDLEY("wardley"),
  SWIMLANE("swimlane"),
  ISHIKAWA("ishikawa"),
  EVENTMODELING("eventmodeling");

  companion object {
    private val BY_ID = entries.associateBy { it.id }
    fun fromId(id: String): DiagramType? = BY_ID[id]
  }
}

data class Detected(val type: DiagramType, val mermaidType: String)

private data class Detector(val type: DiagramType, val mermaidType: String, val pattern: Pattern)

private fun rx(pattern: String, ignoreCase: Boolean = false): Pattern {
  val flags = Pattern.MULTILINE or if (ignoreCase) Pattern.CASE_INSENSITIVE else 0
  // Note: JS ^\s* at start of string (not m flag) matches from index 0 across Unicode \s.
  // Using \A[\s\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000\ufeff]* matches JS ^\s* identically!
  return Pattern.compile("\\A[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]*(?:$pattern)", flags)
}

private val DETECTORS: List<Detector> = listOf(
  Detector(DiagramType.FLOWCHART, "flowchart-elk", rx("flowchart-elk")),
  Detector(DiagramType.MINDMAP, "mindmap", rx("mindmap")),
  Detector(DiagramType.ARCHITECTURE, "architecture", rx("architecture")),
  Detector(DiagramType.AGENTFLOW, "agentflow", rx("agentflow-beta\\b")),
  Detector(DiagramType.C4, "c4", rx("(?:C4Context|C4Container|C4Component|C4Dynamic|C4Deployment)")),
  Detector(DiagramType.KANBAN, "kanban", rx("kanban")),
  Detector(DiagramType.CLASS, "classDiagram", rx("classDiagram")),
  Detector(DiagramType.ER, "er", rx("erDiagram")),
  Detector(DiagramType.GANTT, "gantt", rx("gantt")),
  Detector(DiagramType.INFO, "info", rx("info")),
  Detector(DiagramType.PIE, "pie", rx("pie")),
  Detector(DiagramType.REQUIREMENT, "requirement", rx("requirement(?:Diagram)?")),
  Detector(DiagramType.SEQUENCE, "sequence", rx("sequenceDiagram")),
  Detector(DiagramType.SWIMLANE, "swimlane", rx("swimlane-beta\\b")),
  Detector(DiagramType.FLOWCHART, "flowchart-v2", rx("(?:graph|flowchart)")),
  Detector(DiagramType.TIMELINE, "timeline", rx("timeline")),
  Detector(DiagramType.GIT_GRAPH, "gitGraph", rx("gitGraph")),
  Detector(DiagramType.STATE, "stateDiagram", rx("stateDiagram")),
  Detector(DiagramType.JOURNEY, "journey", rx("journey")),
  Detector(DiagramType.QUADRANT_CHART, "quadrantChart", rx("quadrantChart")),
  Detector(DiagramType.SANKEY, "sankey", rx("sankey(?:-beta)?")),
  Detector(DiagramType.PACKET, "packet", rx("packet(?:-beta)?")),
  Detector(DiagramType.XYCHART, "xychart", rx("xychart(?:-beta)?")),
  Detector(DiagramType.BLOCK, "block", rx("block(?:-beta)?")),
  Detector(DiagramType.EVENTMODELING, "eventmodeling", rx("eventmodeling")),
  Detector(DiagramType.TREE_VIEW, "treeView", rx("treeView-beta")),
  Detector(DiagramType.RADAR, "radar", rx("radar-beta")),
  Detector(DiagramType.ISHIKAWA, "ishikawa", rx("ishikawa(?:-beta)?\\b", ignoreCase = true)),
  Detector(DiagramType.TREEMAP, "treemap", rx("treemap")),
  Detector(DiagramType.RAILROAD, "railroad", rx("railroad-beta", ignoreCase = true)),
  Detector(DiagramType.RAILROAD, "railroadEbnf", rx("railroad-ebnf-beta", ignoreCase = true)),
  Detector(DiagramType.RAILROAD, "railroadAbnf", rx("railroad-abnf-beta", ignoreCase = true)),
  Detector(DiagramType.RAILROAD, "railroadPeg", rx("railroad-peg-beta", ignoreCase = true)),
  Detector(DiagramType.VENN, "venn", rx("venn-beta")),
  Detector(DiagramType.WARDLEY, "wardley", rx("wardley-beta", ignoreCase = true)),
  Detector(DiagramType.CYNEFIN, "cynefin", rx("cynefin-beta(?:[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff:]|\\z)")),
  Detector(DiagramType.USECASE, "usecase", rx("usecase-beta(?:[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]|\\z)")),
)

internal fun detectDiagram(cleaned: String): Detected? {
  for (d in DETECTORS) {
    if (d.pattern.matcher(cleaned).lookingAt()) {
      return Detected(d.type, d.mermaidType)
    }
  }
  return null
}

internal fun detect(cleaned: String): DiagramType? = detectDiagram(cleaned)?.type

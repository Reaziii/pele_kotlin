package io.pele.diagrams.agentflow

import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.detect.DiagramType
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered

internal object AgentflowDiagram : Diagram<AgentflowDb> {
  override val type: DiagramType = DiagramType.AGENTFLOW
  override val keepComments: Boolean = true

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): AgentflowDb {
    val flow = config["flowchart"] as? Map<*, *>
    val db = AgentflowDb(
      AgentflowDbOptions(
        inheritDir = flow?.get("inheritDir") == true,
        direction = config["direction"] as? String,
        lineOffset = lineOffset,
        source = source,
        maxEdges = limits.maxEdges,
      )
    )
    if (!title.isNullOrEmpty()) db.title = title
    AgentflowParser.parseAgentflow(source, db)
    AgentflowRender.agentGraph(db, config)
    return db
  }

  override fun render(
    model: AgentflowDb,
    config: Config,
    options: RenderOptions,
  ): Rendered = AgentflowRender.renderAgentflow(model, config, options)
}

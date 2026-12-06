package io.pele.diagrams.flowchart

import io.pele.detect.DiagramType
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered

internal object FlowchartDiagram : Diagram<FlowDb> {
  override val type: DiagramType = DiagramType.FLOWCHART
  override val math: Boolean = true

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): FlowDb {
    val flow = config["flowchart"] as? Map<*, *>
    val db = FlowDb(
      FlowDbOptions(
        maxEdges = limits.maxEdges,
        inheritDir = flow?.get("inheritDir") == true,
      ),
    )
    if (title != null) db.title = title
    FlowchartParser.parseFlowchart(source, db)
    return db
  }

  override fun render(model: FlowDb, config: Config, options: RenderOptions): Rendered =
    FlowchartRender.renderFlowchart(model, config, options)
}

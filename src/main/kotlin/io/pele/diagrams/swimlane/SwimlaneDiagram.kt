package io.pele.diagrams.swimlane

import io.pele.detect.DiagramType
import io.pele.diagrams.flowchart.FlowDb
import io.pele.diagrams.flowchart.FlowGraph
import io.pele.diagrams.flowchart.FlowVariant
import io.pele.diagrams.flowchart.FlowchartDiagram
import io.pele.diagrams.flowchart.FlowchartRender
import io.pele.diagrams.flowchart.GraphNode
import io.pele.diagrams.flowchart.LabelType
import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.CompoundResult
import io.pele.layout.Dir
import io.pele.layout.LanesLayout.laneLayout
import io.pele.layout.LayeredOptions
import io.pele.svg.Ink.inkFill
import io.pele.svg.ResolvedStyle
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.text.Label
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.IconResolver
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered

internal object SwimlaneDiagram : Diagram<FlowDb> {
  private const val DEFAULT_LANE = "__swimlane_default__"

  override val type: DiagramType = DiagramType.SWIMLANE
  override val math: Boolean = true

  private val variant = object : FlowVariant {
    override val type: String = "swimlane"

    override fun prepare(graph: FlowGraph) {
      var loose = false
      for (node in graph.nodes) {
        if (node.isGroup) node.dir = null
        else if (node.parentId == null) loose = true
      }
      if (!loose) return
      for (node in graph.nodes) {
        if (!node.isGroup && node.parentId == null) node.parentId = DEFAULT_LANE
      }
      graph.nodes.add(
        GraphNode(
          id = DEFAULT_LANE,
          label = null,
          labelType = LabelType.TEXT,
          shape = "rect",
          isGroup = true,
          parentId = null,
          cssStyles = emptyList(),
          cssCompiledStyles = emptyList(),
          cssClasses = "",
          dir = null,
        ),
      )
    }

    override fun layout(
      nodes: MutableList<CNode>,
      edges: MutableList<CEdge>,
      dir: Dir,
      opt: LayeredOptions,
      tight: Boolean,
    ): CompoundResult = laneLayout(nodes, edges, dir, opt, if (tight) 12.0 else 24.0)

    override fun drawGroup(
      c: CNode,
      label: Label,
      style: ResolvedStyle,
      classes: String,
      id: String,
      dir: Dir,
      icons: IconResolver?,
    ): String {
      val left = c.x - c.w / 2.0
      val top = c.y - c.h / 2.0
      val sideways = dir == Dir.LR || dir == Dir.RL
      val cx = if (sideways) left + c.padTop / 2.0 else c.x
      val cy = if (sideways) c.y else top + c.padTop / 2.0
      val text = labelSvg(label, cx, cy, " class=\"pele-cluster-label\"${inkFill(style, "var(--_m)")}${style.text}", icons)
      val rotatedText = if (sideways && text.isNotEmpty()) "<g transform=\"rotate(-90 ${num(cx)} ${num(cy)})\">$text</g>" else text
      return "<g class=\"pele-cluster pele-lane$classes\" data-id=\"$id\">" +
        "<rect x=\"${num(left)}\" y=\"${num(top)}\" width=\"${num(c.w)}\" height=\"${num(c.h)}\" fill=\"none\" stroke=\"var(--_b)\"/>" +
        "<rect x=\"${num(left)}\" y=\"${num(top)}\" width=\"${num(if (sideways) c.padTop else c.w)}\" height=\"${num(if (sideways) c.h else c.padTop)}\" fill=\"var(--_a)\" stroke=\"var(--_b)\"${style.shape}/>" +
        rotatedText +
        "</g>"
    }

    override fun filledBox(c: CNode, dir: Dir): DoubleArray {
      val left = c.x - c.w / 2.0
      val top = c.y - c.h / 2.0
      return if (dir == Dir.LR || dir == Dir.RL) {
        doubleArrayOf(left, top, left + c.padTop, top + c.h)
      } else {
        doubleArrayOf(left, top, left + c.w, top + c.padTop)
      }
    }
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): FlowDb = FlowchartDiagram.parse(source, config, title, lineOffset, limits)

  override fun render(model: FlowDb, config: Config, options: RenderOptions): Rendered =
    FlowchartRender.renderFlowchart(model, config, options, variant)
}

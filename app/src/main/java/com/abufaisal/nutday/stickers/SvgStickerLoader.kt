package com.abufaisal.nutday.stickers

import android.graphics.Color
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node

enum class StickerKind { STROKE, OUTLINE_FILL, COLOR }

enum class RevealMode { MASK, WIPE, NONE }

data class SvgShape(
    val path: Path,
    val fillColor: Int?,
    val strokeColor: Int?,
    val strokeWidth: Float,
    val fillType: Path.FillType,
    val length: Float,
)

data class SvgArtwork(
    val id: String,
    val shapes: List<SvgShape>,
    val revealContours: List<Path>,
    val revealLength: Float,
    val bounds: RectF,
    val kind: StickerKind,
    val tintable: Boolean,
    val recommendedDrawMs: Long,
    val revealMode: RevealMode,
    val maskStrokeWidth: Float,
    val totalLength: Float,
    val version: Int,
)

class SvgStickerLoader {
    fun load(id: String, file: File, sticker: PackSticker): SvgArtwork {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // These hardening features are unsupported by Android's built-in XML parser, which
            // throws ParserConfigurationException; Android's parser is already XXE-safe by default,
            // so ignore unsupported features rather than failing to load the SVG.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val document = file.inputStream().use { factory.newDocumentBuilder().parse(it) }
        val root = document.documentElement
        val shapes = mutableListOf<SvgShape>()
        val reveal = mutableListOf<Path>()
        val bounds = RectF()
        var totalLength = 0f

        val viewBox = parseNumbers(root.getAttribute("viewBox"))
        val rootAffine = if (viewBox.size >= 4 && viewBox[2] > 0f && viewBox[3] > 0f) {
            Affine.scale(512f / viewBox[2], 512f / viewBox[3]) *
                Affine.translate(-viewBox[0], -viewBox[1])
        } else {
            Affine.Identity
        }

        fun walk(node: Node, parent: Affine, style: Style) {
            if (node.nodeType != Node.ELEMENT_NODE) return
            val element = node as Element
            val tag = element.localName ?: element.tagName.substringAfter(':')
            val localStyle = style.merge(readStyle(element))
            val localAffine = parent * TransformParser.parse(element.getAttribute("transform"))
            when (tag.lowercase()) {
                "svg", "g", "a", "switch" -> {
                    var child = element.firstChild
                    while (child != null) {
                        walk(child, localAffine, localStyle)
                        child = child.nextSibling
                    }
                }
                "path" -> {
                    val data = element.getAttribute("d")
                    if (data.isBlank()) return
                    val commands = SvgPathDataParser.parse(data)
                    if (commands.isEmpty()) return
                    val isReveal = element.getAttribute("class").split(Regex("\\s+"))
                        .contains("reveal") || element.getAttribute("id") == "reveal"
                    if (isReveal) {
                        reveal += PathBuilder.buildSubpaths(commands, localAffine)
                        return
                    }
                    val fill = localStyle.fill
                    val stroke = localStyle.stroke
                    if (fill == null && stroke == null) return
                    val fillType = if (localStyle.fillRule == "evenodd") {
                        Path.FillType.EVEN_ODD
                    } else {
                        Path.FillType.WINDING
                    }
                    val path = PathBuilder.build(commands, localAffine, fillType)
                    val shapeBounds = RectF()
                    path.computeBounds(shapeBounds, true)
                    if (shapeBounds.width() <= 0f || shapeBounds.height() <= 0f) return
                    val measure = PathMeasure(path, false)
                    var length = 0f
                    do {
                        length += measure.length
                    } while (measure.nextContour())
                    shapes += SvgShape(
                        path = path,
                        fillColor = fill,
                        strokeColor = stroke,
                        strokeWidth = localStyle.strokeWidth,
                        fillType = fillType,
                        length = length,
                    )
                    bounds.union(shapeBounds)
                    totalLength += length
                }
                else -> {
                    var child = element.firstChild
                    while (child != null) {
                        walk(child, localAffine, localStyle)
                        child = child.nextSibling
                    }
                }
            }
        }

        walk(root, rootAffine, Style.Default)
        if (shapes.isEmpty()) error("No drawable paths in $file")
        var revealLength = 0f
        for (path in reveal) {
            val measure = PathMeasure(path, false)
            do {
                revealLength += measure.length
            } while (measure.nextContour())
        }
        val kind = when (sticker.stickerClass) {
            "stroke" -> StickerKind.STROKE
            "color" -> StickerKind.COLOR
            else -> StickerKind.OUTLINE_FILL
        }
        val revealMode = when (sticker.revealMode) {
            "mask" -> RevealMode.MASK
            "wipe" -> RevealMode.WIPE
            else -> RevealMode.NONE
        }
        return SvgArtwork(
            id = id,
            shapes = shapes,
            revealContours = reveal,
            revealLength = revealLength,
            bounds = bounds,
            kind = kind,
            tintable = sticker.tintable,
            recommendedDrawMs = sticker.recommendedDrawMs.coerceIn(250L, 1_500L),
            revealMode = revealMode,
            maskStrokeWidth = sticker.maskStrokeWidth.coerceAtLeast(0f),
            totalLength = totalLength,
            version = CACHE_VERSION,
        )
    }

    private fun readStyle(element: Element): Style {
        val map = HashMap<String, String>()
        val style = element.getAttribute("style")
        if (style.isNotBlank()) {
            style.split(';').forEach { declaration ->
                val colon = declaration.indexOf(':')
                if (colon > 0) {
                    map[declaration.substring(0, colon).trim()] = declaration.substring(colon + 1).trim()
                }
            }
        }
        listOf("fill", "stroke", "stroke-width", "fill-rule").forEach { name ->
            if (element.hasAttribute(name)) map[name] = element.getAttribute(name)
        }
        val fillValue = map["fill"]
        val strokeValue = map["stroke"]
        return Style(
            fill = if (fillValue == null || fillValue == "none") null else parseColor(fillValue),
            stroke = if (strokeValue == null || strokeValue == "none") null else parseColor(strokeValue),
            strokeWidth = map["stroke-width"]?.let { it.filter { c -> c.isDigit() || c == '.' }.toFloatOrNull() }
                ?: 1f,
            fillRule = map["fill-rule"]?.lowercase() ?: "nonzero",
            fillSet = fillValue != null,
            strokeSet = strokeValue != null,
            fillRuleSet = map.containsKey("fill-rule"),
            strokeWidthSet = map.containsKey("stroke-width"),
        )
    }

    private fun parseNumbers(value: String?): List<Float> =
        value?.trim()?.split(Regex("[,\\s]+"))?.mapNotNull { it.toFloatOrNull() } ?: emptyList()

    data class Style(
        val fill: Int?,
        val stroke: Int?,
        val strokeWidth: Float,
        val fillRule: String,
        val fillSet: Boolean = false,
        val strokeSet: Boolean = false,
        val fillRuleSet: Boolean = false,
        val strokeWidthSet: Boolean = false,
    ) {
        fun merge(other: Style): Style = Style(
            fill = if (other.fillSet) other.fill else fill,
            stroke = if (other.strokeSet) other.stroke else stroke,
            strokeWidth = if (other.strokeWidthSet) other.strokeWidth else strokeWidth,
            fillRule = if (other.fillRuleSet) other.fillRule else fillRule,
            fillSet = fillSet || other.fillSet,
            strokeSet = strokeSet || other.strokeSet,
            fillRuleSet = fillRuleSet || other.fillRuleSet,
            strokeWidthSet = strokeWidthSet || other.strokeWidthSet,
        )

        companion object {
            val Default = Style(
                fill = Color.BLACK,
                stroke = null,
                strokeWidth = 1f,
                fillRule = "nonzero",
                fillSet = true,
            )
        }
    }

    companion object {
        const val CACHE_VERSION = 3

        fun parseColor(value: String?): Int? {
            if (value.isNullOrBlank()) return null
            val trimmed = value.trim().lowercase()
            if (trimmed == "none" || trimmed == "transparent") return null
            if (trimmed == "currentcolor") return Color.BLACK
            if (trimmed.startsWith("#")) {
                val hex = trimmed.substring(1)
                return when (hex.length) {
                    3 -> {
                        val r = hex[0].digitToIntOrNull(16) ?: return null
                        val g = hex[1].digitToIntOrNull(16) ?: return null
                        val b = hex[2].digitToIntOrNull(16) ?: return null
                        Color.rgb(r * 17, g * 17, b * 17)
                    }
                    6 -> {
                        val r = hex.substring(0, 2).toIntOrNull(16) ?: return null
                        val g = hex.substring(2, 4).toIntOrNull(16) ?: return null
                        val b = hex.substring(4, 6).toIntOrNull(16) ?: return null
                        Color.rgb(r, g, b)
                    }
                    8 -> {
                        val a = hex.substring(0, 2).toIntOrNull(16) ?: return null
                        val r = hex.substring(2, 4).toIntOrNull(16) ?: return null
                        val g = hex.substring(4, 6).toIntOrNull(16) ?: return null
                        val b = hex.substring(6, 8).toIntOrNull(16) ?: return null
                        Color.argb(a, r, g, b)
                    }
                    else -> null
                }
            }
            if (trimmed.startsWith("rgb")) {
                val parts = Regex("\\d+").findAll(trimmed)
                    .mapNotNull { it.value.toIntOrNull() }
                    .toList()
                if (parts.size >= 3) {
                    return Color.rgb(
                        parts[0].coerceIn(0, 255),
                        parts[1].coerceIn(0, 255),
                        parts[2].coerceIn(0, 255),
                    )
                }
            }
            return when (trimmed) {
                "black" -> Color.BLACK
                "white" -> Color.WHITE
                "red" -> Color.RED
                "green" -> Color.GREEN
                "blue" -> Color.BLUE
                "yellow" -> Color.YELLOW
                "gray", "grey" -> Color.GRAY
                else -> null
            }
        }
    }
}

object PathBuilder {
    fun build(commands: List<PathCommand>, affine: Affine, fillType: Path.FillType): Path {
        val path = Path()
        path.fillType = fillType
        for (command in commands) {
            when (command) {
                is PathCommand.MoveTo -> path.moveTo(
                    affine.mapX(command.x, command.y),
                    affine.mapY(command.x, command.y),
                )
                is PathCommand.LineTo -> path.lineTo(
                    affine.mapX(command.x, command.y),
                    affine.mapY(command.x, command.y),
                )
                is PathCommand.CubicTo -> path.cubicTo(
                    affine.mapX(command.x1, command.y1),
                    affine.mapY(command.x1, command.y1),
                    affine.mapX(command.x2, command.y2),
                    affine.mapY(command.x2, command.y2),
                    affine.mapX(command.x, command.y),
                    affine.mapY(command.x, command.y),
                )
                PathCommand.Close -> path.close()
            }
        }
        return path
    }

    fun buildSubpaths(commands: List<PathCommand>, affine: Affine): List<Path> {
        val result = mutableListOf<Path>()
        var current = Path()
        var hasPoint = false
        for (command in commands) {
            when (command) {
                is PathCommand.MoveTo -> {
                    if (hasPoint) result += current
                    current = Path()
                    current.moveTo(
                        affine.mapX(command.x, command.y),
                        affine.mapY(command.x, command.y),
                    )
                    hasPoint = true
                }
                is PathCommand.LineTo -> if (hasPoint) current.lineTo(
                    affine.mapX(command.x, command.y),
                    affine.mapY(command.x, command.y),
                )
                is PathCommand.CubicTo -> if (hasPoint) current.cubicTo(
                    affine.mapX(command.x1, command.y1),
                    affine.mapY(command.x1, command.y1),
                    affine.mapX(command.x2, command.y2),
                    affine.mapY(command.x2, command.y2),
                    affine.mapX(command.x, command.y),
                    affine.mapY(command.x, command.y),
                )
                PathCommand.Close -> if (hasPoint) current.close()
            }
        }
        if (hasPoint) result += current
        return result
    }
}

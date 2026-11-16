package com.abufaisal.nutday.stickers

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure SVG path-data parser. It handles every command in the SVG 1.1 path grammar, converts
 * quadratics/arcs to cubic curves and applies affine transforms without any Android dependency,
 * which keeps the tricky geometry unit-testable on the JVM.
 */
sealed interface PathCommand {
    data class MoveTo(val x: Float, val y: Float) : PathCommand
    data class LineTo(val x: Float, val y: Float) : PathCommand
    data class CubicTo(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val x: Float,
        val y: Float,
    ) : PathCommand
    data object Close : PathCommand
}

data class Affine(
    val a: Float = 1f,
    val b: Float = 0f,
    val c: Float = 0f,
    val d: Float = 1f,
    val e: Float = 0f,
    val f: Float = 0f,
) {
    fun mapX(x: Float, y: Float): Float = a * x + c * y + e
    fun mapY(x: Float, y: Float): Float = b * x + d * y + f

    /** Returns the matrix that applies [other] first and then this one. */
    operator fun times(other: Affine): Affine = Affine(
        a = a * other.a + c * other.b,
        b = b * other.a + d * other.b,
        c = a * other.c + c * other.d,
        d = b * other.c + d * other.d,
        e = a * other.e + c * other.f + e,
        f = b * other.e + d * other.f + f,
    )

    companion object {
        val Identity = Affine()

        fun translate(tx: Float, ty: Float) = Affine(e = tx, f = ty)
        fun scale(sx: Float, sy: Float = sx) = Affine(a = sx, d = sy)
        fun rotate(degrees: Float): Affine {
            val radians = Math.toRadians(degrees.toDouble())
            val cos = cos(radians).toFloat()
            val sin = sin(radians).toFloat()
            return Affine(a = cos, b = sin, c = -sin, d = cos)
        }

        fun skewX(degrees: Float) = Affine(c = tan(Math.toRadians(degrees.toDouble())).toFloat())
        fun skewY(degrees: Float) = Affine(b = tan(Math.toRadians(degrees.toDouble())).toFloat())
    }
}

object TransformParser {
    private val function = Regex("""([a-zA-Z]+)\s*\(([^)]*)\)""")
    private val number = Regex("""[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?""")

    fun parse(value: String?): Affine {
        if (value.isNullOrBlank()) return Affine.Identity
        var result = Affine.Identity
        for (match in function.findAll(value)) {
            val name = match.groupValues[1].lowercase()
            val args = number.findAll(match.groupValues[2]).map { it.value.toFloat() }.toList()
            val matrix = when (name) {
                "matrix" -> if (args.size >= 6) {
                    Affine(args[0], args[1], args[2], args[3], args[4], args[5])
                } else {
                    Affine.Identity
                }
                "translate" -> Affine.translate(args.getOrElse(0) { 0f }, args.getOrElse(1) { 0f })
                "scale" -> Affine.scale(args.getOrElse(0) { 1f }, args.getOrElse(1) { args.getOrElse(0) { 1f } })
                "rotate" -> {
                    val rotation = Affine.rotate(args.getOrElse(0) { 0f })
                    if (args.size >= 3) {
                        Affine.translate(args[1], args[2]) * rotation *
                            Affine.translate(-args[1], -args[2])
                    } else {
                        rotation
                    }
                }
                "skewx" -> Affine.skewX(args.getOrElse(0) { 0f })
                "skewy" -> Affine.skewY(args.getOrElse(0) { 0f })
                else -> Affine.Identity
            }
            result = result * matrix
        }
        return result
    }
}

object SvgPathDataParser {
    private val token = Regex("""[a-zA-Z]|[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?""")

    fun parse(data: String): List<PathCommand> {
        val tokens = token.findAll(data).map { it.value }.toList()
        val commands = mutableListOf<PathCommand>()
        var index = 0
        var currentX = 0f
        var currentY = 0f
        var startX = 0f
        var startY = 0f
        var lastCubicX = 0f
        var lastCubicY = 0f
        var lastQuadX = 0f
        var lastQuadY = 0f
        var previousCommand = ' '
        var command = ' '

        fun hasNumber(): Boolean = index < tokens.size && tokens[index].firstOrNull()?.isLetter() == false
        fun nextNumber(): Float? {
            if (!hasNumber()) return null
            val value = tokens[index].toFloat()
            index++
            return value
        }

        fun cubic(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) {
            commands += PathCommand.CubicTo(x1, y1, x2, y2, x, y)
            lastCubicX = x2
            lastCubicY = y2
            currentX = x
            currentY = y
            lastQuadX = x
            lastQuadY = y
        }

        while (index < tokens.size) {
            if (tokens[index].firstOrNull()?.isLetter() == true) {
                command = tokens[index][0]
                index++
            } else if (command == 'M') {
                command = 'L'
            } else if (command == 'm') {
                command = 'l'
            }
            val relative = command.isLowerCase()
            when (command.uppercaseChar()) {
                'M' -> {
                    var x = nextNumber() ?: continue
                    var y = nextNumber() ?: continue
                    if (relative) {
                        x += currentX
                        y += currentY
                    }
                    commands += PathCommand.MoveTo(x, y)
                    currentX = x
                    currentY = y
                    startX = x
                    startY = y
                    lastCubicX = x
                    lastCubicY = y
                    lastQuadX = x
                    lastQuadY = y
                    command = if (relative) 'l' else 'L'
                    previousCommand = 'M'
                }
                'L' -> {
                    while (true) {
                        var x = nextNumber() ?: break
                        var y = nextNumber() ?: break
                        if (relative) {
                            x += currentX
                            y += currentY
                        }
                        commands += PathCommand.LineTo(x, y)
                        currentX = x
                        currentY = y
                        lastCubicX = x
                        lastCubicY = y
                        lastQuadX = x
                        lastQuadY = y
                    }
                    previousCommand = 'L'
                }
                'H' -> {
                    while (true) {
                        var x = nextNumber() ?: break
                        if (relative) x += currentX
                        commands += PathCommand.LineTo(x, currentY)
                        currentX = x
                        lastCubicX = x
                        lastQuadX = x
                    }
                    previousCommand = 'H'
                }
                'V' -> {
                    while (true) {
                        var y = nextNumber() ?: break
                        if (relative) y += currentY
                        commands += PathCommand.LineTo(currentX, y)
                        currentY = y
                        lastCubicY = y
                        lastQuadY = y
                    }
                    previousCommand = 'V'
                }
                'C' -> {
                    while (true) {
                        var x1 = nextNumber() ?: break
                        var y1 = nextNumber() ?: break
                        var x2 = nextNumber() ?: break
                        var y2 = nextNumber() ?: break
                        var x = nextNumber() ?: break
                        var y = nextNumber() ?: break
                        if (relative) {
                            x1 += currentX; y1 += currentY
                            x2 += currentX; y2 += currentY
                            x += currentX; y += currentY
                        }
                        cubic(x1, y1, x2, y2, x, y)
                    }
                    previousCommand = 'C'
                }
                'S' -> {
                    while (true) {
                        var x2 = nextNumber() ?: break
                        var y2 = nextNumber() ?: break
                        var x = nextNumber() ?: break
                        var y = nextNumber() ?: break
                        if (relative) {
                            x2 += currentX; y2 += currentY
                            x += currentX; y += currentY
                        }
                        val reflect = previousCommand.uppercaseChar() in setOf('C', 'S')
                        val x1 = if (reflect) 2 * currentX - lastCubicX else currentX
                        val y1 = if (reflect) 2 * currentY - lastCubicY else currentY
                        cubic(x1, y1, x2, y2, x, y)
                    }
                    previousCommand = 'S'
                }
                'Q' -> {
                    while (true) {
                        var qx = nextNumber() ?: break
                        var qy = nextNumber() ?: break
                        var x = nextNumber() ?: break
                        var y = nextNumber() ?: break
                        if (relative) {
                            qx += currentX; qy += currentY
                            x += currentX; y += currentY
                        }
                        previousCommand = 'Q'
                        lastQuadX = qx
                        lastQuadY = qy
                        cubic(
                            currentX + 2f / 3f * (qx - currentX),
                            currentY + 2f / 3f * (qy - currentY),
                            x + 2f / 3f * (qx - x),
                            y + 2f / 3f * (qy - y),
                            x,
                            y,
                        )
                    }
                    previousCommand = 'Q'
                }
                'T' -> {
                    while (true) {
                        var x = nextNumber() ?: break
                        var y = nextNumber() ?: break
                        if (relative) {
                            x += currentX; y += currentY
                        }
                        val reflect = previousCommand.uppercaseChar() in setOf('Q', 'T')
                        val qx = if (reflect) 2 * currentX - lastQuadX else currentX
                        val qy = if (reflect) 2 * currentY - lastQuadY else currentY
                        cubic(
                            currentX + 2f / 3f * (qx - currentX),
                            currentY + 2f / 3f * (qy - currentY),
                            x + 2f / 3f * (qx - x),
                            y + 2f / 3f * (qy - y),
                            x,
                            y,
                        )
                    }
                    previousCommand = 'T'
                }
                'A' -> {
                    while (true) {
                        val rx = abs(nextNumber() ?: break)
                        val ry = abs(nextNumber() ?: break)
                        val rotation = nextNumber() ?: break
                        val largeArc = (nextNumber() ?: break) != 0f
                        val sweep = (nextNumber() ?: break) != 0f
                        var x = nextNumber() ?: break
                        var y = nextNumber() ?: break
                        if (relative) {
                            x += currentX; y += currentY
                        }
                        arcToCubics(
                            x1 = currentX, y1 = currentY, x2 = x, y2 = y,
                            rx = rx, ry = ry, rotation = rotation,
                            largeArc = largeArc, sweep = sweep,
                        ).forEach { cubic ->
                            commands += cubic
                        }
                        currentX = x
                        currentY = y
                        lastCubicX = currentX
                        lastCubicY = currentY
                        lastQuadX = currentX
                        lastQuadY = currentY
                    }
                    previousCommand = 'A'
                }
                'Z' -> {
                    commands += PathCommand.Close
                    currentX = startX
                    currentY = startY
                    lastCubicX = currentX
                    lastCubicY = currentY
                    lastQuadX = currentX
                    lastQuadY = currentY
                    previousCommand = 'Z'
                }
                else -> {
                    // Unknown command: skip one token to avoid an infinite loop.
                    index++
                }
            }
            if (index < tokens.size && tokens[index].firstOrNull()?.isLetter() == false) {
                // Continue consuming repeated coordinate sets for the current command.
                continue
            }
        }
        return commands
    }

    private fun arcToCubics(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        rx: Float,
        ry: Float,
        rotation: Float,
        largeArc: Boolean,
        sweep: Boolean,
    ): List<PathCommand.CubicTo> {
        if (rx == 0f || ry == 0f || (x1 == x2 && y1 == y2)) {
            return listOf(PathCommand.CubicTo(x1, y1, x2, y2, x2, y2))
        }
        val phi = Math.toRadians(rotation.toDouble())
        val cosPhi = cos(phi)
        val sinPhi = sin(phi)
        val dx = (x1 - x2) / 2.0
        val dy = (y1 - y2) / 2.0
        val x1p = cosPhi * dx + sinPhi * dy
        val y1p = -sinPhi * dx + cosPhi * dy
        var rxa = rx.toDouble()
        var rya = ry.toDouble()
        val lambda = (x1p * x1p) / (rxa * rxa) + (y1p * y1p) / (rya * rya)
        if (lambda > 1.0) {
            val scale = sqrt(lambda)
            rxa *= scale
            rya *= scale
        }
        val numerator = rxa * rxa * rya * rya - rxa * rxa * y1p * y1p - rya * rya * x1p * x1p
        val denominator = rxa * rxa * y1p * y1p + rya * rya * x1p * x1p
        val factor = if (denominator == 0.0) 0.0 else sqrt(max(0.0, numerator / denominator))
        val sign = if (largeArc == sweep) -1.0 else 1.0
        val cxp = sign * factor * (rxa * y1p / rya)
        val cyp = sign * factor * (-rya * x1p / rxa)
        val cx = cosPhi * cxp - sinPhi * cyp + (x1 + x2) / 2.0
        val cy = sinPhi * cxp + cosPhi * cyp + (y1 + y2) / 2.0

        fun angle(ux: Double, uy: Double, vx: Double, vy: Double): Double =
            atan2(ux * vy - uy * vx, ux * vx + uy * vy)

        val ux = (x1p - cxp) / rxa
        val uy = (y1p - cyp) / rya
        val vx = (-x1p - cxp) / rxa
        val vy = (-y1p - cyp) / rya
        val theta1 = angle(1.0, 0.0, ux, uy)
        var delta = angle(ux, uy, vx, vy)
        if (!sweep && delta > 0) delta -= 2 * Math.PI
        if (sweep && delta < 0) delta += 2 * Math.PI

        val segments = max(1, ceil(abs(delta) / (Math.PI / 2)).toInt())
        val step = delta / segments
        val result = mutableListOf<PathCommand.CubicTo>()
        var startAngle = theta1
        repeat(segments) {
            val endAngle = startAngle + step
            val alpha = 4.0 / 3.0 * tan(step / 4.0)
            val cosStart = cos(startAngle)
            val sinStart = sin(startAngle)
            val cosEnd = cos(endAngle)
            val sinEnd = sin(endAngle)
            val p1x = cosPhi * (rxa * (cosStart - alpha * sinStart)) - sinPhi * (rya * (sinStart + alpha * cosStart)) + cx
            val p1y = sinPhi * (rxa * (cosStart - alpha * sinStart)) + cosPhi * (rya * (sinStart + alpha * cosStart)) + cy
            val p2x = cosPhi * (rxa * (cosEnd + alpha * sinEnd)) - sinPhi * (rya * (sinEnd - alpha * cosEnd)) + cx
            val p2y = sinPhi * (rxa * (cosEnd + alpha * sinEnd)) + cosPhi * (rya * (sinEnd - alpha * cosEnd)) + cy
            val ex = cosPhi * (rxa * cosEnd) - sinPhi * (rya * sinEnd) + cx
            val ey = sinPhi * (rxa * cosEnd) + cosPhi * (rya * sinEnd) + cy
            result += PathCommand.CubicTo(
                p1x.toFloat(), p1y.toFloat(), p2x.toFloat(), p2y.toFloat(),
                ex.toFloat(), ey.toFloat(),
            )
            startAngle = endAngle
        }
        // Ensure the final point lands exactly on the requested endpoint.
        if (result.isNotEmpty()) {
            val last = result.removeAt(result.lastIndex)
            result += last.copy(x = x2, y = y2)
        }
        return result
    }
}

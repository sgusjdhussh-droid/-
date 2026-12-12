package app.ishara

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * One frame of a hand split into two parts: the finger shape (position and size removed) and
 * the wrist position measured in hand-lengths, which is the movement path itself.
 */
internal data class Shape(val pose: Int, val pts: List<Point>, val center: Point) {
    fun spanFrom(first: Shape): Double = sqrt(sq(center.x - first.center.x) + sq(center.y - first.center.y))
    companion object {
        fun sq(v: Double) = v * v
    }
}

/** A movement the user recorded themselves, bound to one command. */
internal data class Template(val command: MediaCommand, val durationMs: Long, val shapes: List<Shape>, val span: Double)

/**
 * Records the hand's path and compares paths later. Everything here is pure Kotlin so it can be
 * unit tested: no Android types, no camera, no storage.
 */
internal object Motion {
    const val SAMPLES = 12
    private const val SCALE_FLOOR = 1.0

    /** Hand size and shape vary with the person; position is kept because it is the movement. */
    fun normalize(hand: Hand): Shape? {
        if (hand.points.size < 21) return null
        val wrist = hand.points[0]
        val middle = hand.points[9]
        val dx = middle.x - wrist.x
        val dy = middle.y - wrist.y
        val scale = max(sqrt(dx * dx + dy * dy), SCALE_FLOOR)
        val pts = hand.points.map { Point((it.x - wrist.x) / scale, (it.y - wrist.y) / scale) }
        val center = Point(middle.x / scale, middle.y / scale)
        if (pts.any { !it.x.isFinite() || !it.y.isFinite() } || !center.x.isFinite() || !center.y.isFinite()) return null
        return Shape(hand.fingers, pts, center)
    }

    /** Frames evenly spread across the movement, independent of how many frames arrived. */
    fun resample(frames: List<Pair<Long, Shape>>, durationMs: Long, samples: Int = SAMPLES): List<Shape> {
        if (frames.isEmpty()) return emptyList()
        val sorted = frames.sortedBy { it.first }
        val start = sorted.first().first
        val end = max(start + durationMs, sorted.last().first)
        return (0 until samples).map { i ->
            val t = start + (end - start) * i / max(samples - 1, 1)
            sorted.minByOrNull { abs(it.first - t) }!!.second
        }
    }

    /** Compare shape and path together; the path part is what makes a movement a movement. */
    fun distance(a: List<Shape>, b: List<Shape>): Double {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return Double.MAX_VALUE
        var shapeSum = 0.0
        var pathSum = 0.0
        // Only the path relative to the first frame matters, so where the hand started is irrelevant.
        val originA = a.first().center
        val originB = b.first().center
        for (i in a.indices) {
            val shapeA = a[i]
            val shapeB = b[i]
            if (shapeA.pts.size != shapeB.pts.size) return Double.MAX_VALUE
            shapeA.pts.indices.forEach { p ->
                shapeSum += sqrt(sq(shapeA.pts[p].x - shapeB.pts[p].x) + sq(shapeA.pts[p].y - shapeB.pts[p].y))
            }
            pathSum += sqrt(sq((shapeA.center.x - originA.x) - (shapeB.center.x - originB.x)) +
                sq((shapeA.center.y - originA.y) - (shapeB.center.y - originB.y)))
        }
        return shapeSum / (a.size * a.first().pts.size) + pathSum / a.size
    }

    /** Mirrored copy, so the same movement works with the other hand or the other side of the screen. */
    fun mirror(shapes: List<Shape>): List<Shape> =
        shapes.map { Shape(it.pose, it.pts.map { p -> Point(-p.x, p.y) }, Point(-it.center.x, it.center.y)) }

    /** The smaller of the normal and mirrored comparison. */
    fun bestDistance(a: List<Shape>, b: List<Shape>): Double = min(distance(a, b), distance(a, mirror(b)))

    /** How far the hand travelled, in hand-lengths. Still hands must not be saved as movements. */
    fun span(shapes: List<Shape>): Double = if (shapes.isEmpty()) 0.0 else shapes.maxOf { it.spanFrom(shapes.first()) }

    fun format(template: Template): String {
        val head = "${template.command.name};${template.durationMs};${"%.4f".format(template.span)}"
        val poses = template.shapes.joinToString(",") { it.pose.toString() }
        val points = template.shapes.joinToString(";") { shape ->
            val pts = shape.pts.joinToString(",") { "%.3f,%.3f".format(it.x, it.y) }
            "$pts,%.3f,%.3f".format(shape.center.x, shape.center.y)
        }
        return "$head;$poses|$points"
    }

    fun parse(text: String): Template? {
        return try {
            val parts = text.split("|")
            if (parts.size != 2) return null
            val head = parts[0].split(";")
            if (head.size != 4) return null
            val command = MediaCommand.entries.firstOrNull { it.name == head[0] } ?: return null
            val duration = head[1].toLong()
            val span = head[2].toDouble()
            val poses = head[3].split(",").map { it.toInt() }
            val shapes = parts[1].split(";").map { chunk ->
                val numbers = chunk.split(",").map { it.toDouble() }
                val pts = numbers.dropLast(2).chunked(2).map { Point(it[0], it[1]) }
                val center = Point(numbers[numbers.size - 2], numbers[numbers.size - 1])
                Shape(0, pts, center)
            }
            if (shapes.isEmpty() || poses.size != shapes.size) return null
            if (shapes.any { it.pts.size != 21 }) return null
            Template(command, duration, shapes.mapIndexed { i, s -> s.copy(pose = poses[i]) }, span)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun sq(v: Double) = v * v
}

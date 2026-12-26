package com.bodybth.notelab.core.engine

import com.bodybth.notelab.core.model.ShapeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class ShapeRecognizerTest {

    private fun samplePolyline(vararg xy: Float, stepsPerSegment: Int = 8): FloatArray {
        val vertCount = xy.size / 2
        val out = ArrayList<Float>()
        for (s in 0 until vertCount - 1) {
            val x0 = xy[s * 2]
            val y0 = xy[s * 2 + 1]
            val x1 = xy[(s + 1) * 2]
            val y1 = xy[(s + 1) * 2 + 1]
            for (k in 0 until stepsPerSegment) {
                val t = k.toFloat() / stepsPerSegment
                out.add(x0 + (x1 - x0) * t)
                out.add(y0 + (y1 - y0) * t)
            }
        }
        out.add(xy[(vertCount - 1) * 2])
        out.add(xy[(vertCount - 1) * 2 + 1])
        return out.toFloatArray()
    }

    @Test
    fun recognizesRoughStraightLine() {
        val pts = samplePolyline(20f, 50f, 260f, 54f, stepsPerSegment = 16)
        val rec = ShapeRecognizer.recognize(pts, pts.size / 2)
        assertNotNull(rec)
        assertEquals(ShapeType.LINE, rec!!.shapeType)
    }

    @Test
    fun recognizesSingleStrokeArrow() {
        // Long horizontal shaft from (20,100) to (240,100), then sharp hook back to (205,82)
        val pts = samplePolyline(20f, 100f, 240f, 100f, 205f, 82f, stepsPerSegment = 10)
        val rec = ShapeRecognizer.recognize(pts, pts.size / 2)
        assertNotNull(rec)
        assertEquals(ShapeType.ARROW, rec!!.shapeType)
    }

    @Test
    fun recognizesSingleStrokeCoordinateAxes() {
        // L-shape: vertical down then horizontal right
        val pts = samplePolyline(50f, 20f, 50f, 220f, 260f, 220f, stepsPerSegment = 12)
        val rec = ShapeRecognizer.recognize(pts, pts.size / 2)
        assertNotNull(rec)
        assertEquals(ShapeType.AXES, rec!!.shapeType)
    }

    @Test
    fun recognizesClosedRectangle() {
        val pts = samplePolyline(
            20f, 20f,
            220f, 22f,
            218f, 140f,
            18f, 138f,
            22f, 22f,
            stepsPerSegment = 10,
        )
        val rec = ShapeRecognizer.recognize(pts, pts.size / 2)
        assertNotNull(rec)
        assertEquals(ShapeType.RECTANGLE, rec!!.shapeType)
    }

    @Test
    fun recognizesClosedTriangle() {
        val pts = samplePolyline(
            120f, 20f,
            220f, 180f,
            20f, 180f,
            118f, 22f,
            stepsPerSegment = 10,
        )
        val rec = ShapeRecognizer.recognize(pts, pts.size / 2)
        assertNotNull(rec)
        assertEquals(ShapeType.TRIANGLE, rec!!.shapeType)
    }

    @Test
    fun recognizesClosedCircle() {
        val count = 40
        val pts = FloatArray(count * 2)
        for (i in 0 until count) {
            val theta = (2.0 * PI * i / (count - 1)).toFloat()
            val wobble = if (i % 2 == 0) 1.03f else 0.97f
            pts[i * 2] = 150f + 80f * wobble * cos(theta)
            pts[i * 2 + 1] = 150f + 80f * wobble * sin(theta)
        }
        val rec = ShapeRecognizer.recognize(pts, count)
        assertNotNull(rec)
        assertEquals(ShapeType.CIRCLE_ELLIPSE, rec!!.shapeType)
    }

    @Test
    fun rejectsNormalHandwritingWave() {
        // Cursive-like multi-crest wave ("mmm" / handwriting) must NOT snap to a shape
        val count = 60
        val pts = FloatArray(count * 2)
        for (i in 0 until count) {
            val t = i / 59f
            pts[i * 2] = 20f + t * 220f
            pts[i * 2 + 1] = 100f + sin(t * 6f * PI.toFloat()) * 32f
        }
        val rec = ShapeRecognizer.recognize(pts, count)
        assertNull("Cursive handwriting wave must be rejected", rec)
    }

    @Test
    fun snapsNearCanonicalAngleToExactHorizontal() {
        val (sx, sy) = ShapeRecognizer.snapAngleIfClose(0f, 0f, 100f, 5f, thresholdDeg = 8f)
        assertEquals(100.12f, sx, 0.5f)
        assertEquals(0f, sy, 0.05f)
    }
}

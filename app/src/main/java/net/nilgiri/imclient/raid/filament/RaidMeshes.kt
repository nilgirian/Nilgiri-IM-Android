package net.nilgiri.imclient.raid.filament

import net.nilgiri.imclient.raid.RaidMath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class RaidMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
    val bodyIndexCount: Int,
    val frontIndexCount: Int,
) {
    val vertexCount: Int get() = positions.size / 3
}

object RaidMeshes {
    fun plane(width: Float, depth: Float): RaidMesh {
        val hw = width / 2f
        val hd = depth / 2f
        val positions = floatArrayOf(
            -hw, 0f, -hd,
            hw, 0f, -hd,
            hw, 0f, hd,
            -hw, 0f, hd,
        )
        val normals = floatArrayOf(
            0f, 1f, 0f,
            0f, 1f, 0f,
            0f, 1f, 0f,
            0f, 1f, 0f,
        )
        val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        // CCW when viewed from +Y so the floor stays front-facing under GLES back-face culling.
        val indices = intArrayOf(0, 1, 2, 0, 2, 3)
        return RaidMesh(positions, normals, uvs, indices, indices.size, 0)
    }

    fun box(width: Float, height: Float, depth: Float): RaidMesh {
        val hx = width / 2f
        val hy = height / 2f
        val hz = depth / 2f
        val faces = listOf(
            // +Z
            Face(floatArrayOf(-hx, -hy, hz, hx, -hy, hz, hx, hy, hz, -hx, hy, hz), 0f, 0f, 1f),
            // -Z
            Face(floatArrayOf(hx, -hy, -hz, -hx, -hy, -hz, -hx, hy, -hz, hx, hy, -hz), 0f, 0f, -1f),
            // +X
            Face(floatArrayOf(hx, -hy, hz, hx, -hy, -hz, hx, hy, -hz, hx, hy, hz), 1f, 0f, 0f),
            // -X
            Face(floatArrayOf(-hx, -hy, -hz, -hx, -hy, hz, -hx, hy, hz, -hx, hy, -hz), -1f, 0f, 0f),
            // +Y
            Face(floatArrayOf(-hx, hy, hz, hx, hy, hz, hx, hy, -hz, -hx, hy, -hz), 0f, 1f, 0f),
            // -Y
            Face(floatArrayOf(-hx, -hy, -hz, hx, -hy, -hz, hx, -hy, hz, -hx, -hy, hz), 0f, -1f, 0f),
        )
        val positions = FloatArray(24 * 3)
        val normals = FloatArray(24 * 3)
        val uvs = FloatArray(24 * 2)
        val indices = IntArray(36)
        var v = 0
        var i = 0
        for (face in faces) {
            val base = v
            for (corner in 0 until 4) {
                positions[v * 3] = face.corners[corner * 3]
                positions[v * 3 + 1] = face.corners[corner * 3 + 1]
                positions[v * 3 + 2] = face.corners[corner * 3 + 2]
                normals[v * 3] = face.nx
                normals[v * 3 + 1] = face.ny
                normals[v * 3 + 2] = face.nz
                uvs[v * 2] = if (corner == 1 || corner == 2) 1f else 0f
                uvs[v * 2 + 1] = if (corner >= 2) 1f else 0f
                v++
            }
            indices[i++] = base
            indices[i++] = base + 1
            indices[i++] = base + 2
            indices[i++] = base
            indices[i++] = base + 2
            indices[i++] = base + 3
        }
        return RaidMesh(positions, normals, uvs, indices, indices.size, 0)
    }

    fun quarteredCylinder(radius: Float, height: Float): RaidMesh {
        val mesh = MeshAccum()
        val half = RaidMath.frontQuarterHalfAngle.toFloat()
        mesh.addCylinderSector(radius, height, -half, half, front = true)
        mesh.addCylinderSector(radius, height, half, (2f * PI.toFloat()) - half, front = false)
        return mesh.build()
    }

    /**
     * Flat yellow front-quarter wedge on the ground (local +X is forward), used under Mixamo
     * characters whose body no longer carries the cylinder's yellow quarter.
     */
    fun frontWedge(radius: Float, segments: Int = 12): RaidMesh {
        val half = RaidMath.frontQuarterHalfAngle.toFloat()
        val count = max(segments, 1)
        val vertexCount = count + 2
        val positions = FloatArray(vertexCount * 3)
        val normals = FloatArray(vertexCount * 3)
        val uvs = FloatArray(vertexCount * 2)
        normals[1] = 1f
        for (index in 0..count) {
            val t = -half + 2f * half * index / count
            val v = index + 1
            positions[v * 3] = radius * cos(t)
            positions[v * 3 + 2] = radius * sin(t)
            normals[v * 3 + 1] = 1f
        }
        val indices = IntArray(count * 3)
        for (index in 0 until count) {
            indices[index * 3] = 0
            indices[index * 3 + 1] = index + 2
            indices[index * 3 + 2] = index + 1
        }
        return RaidMesh(positions, normals, uvs, indices, indices.size, 0)
    }

    fun quarteredCone(radius: Float, height: Float): RaidMesh {
        val mesh = MeshAccum()
        val half = RaidMath.frontQuarterHalfAngle.toFloat()
        mesh.addConeSector(radius, height, -half, half, front = true)
        mesh.addConeSector(radius, height, half, (2f * PI.toFloat()) - half, front = false)
        return mesh.build()
    }

    /**
     * Flat semicircle disk in the XZ plane, spanning `[-π/2, +π/2]` around local `+X`.
     * The diameter lies on local `X = 0` and the arc bulges toward `+X`.
     * CCW when viewed from `+Y`, with normal `(0, 1, 0)`.
     * UVs map local `(x, z)` to the unit square so radial distance is `r / radius`.
     */
    fun semicircleDisk(radius: Float, segments: Int = 24): RaidMesh {
        val count = max(segments, 1)
        val vertexCount = count + 2
        val positions = FloatArray(vertexCount * 3)
        val normals = FloatArray(vertexCount * 3)
        val uvs = FloatArray(vertexCount * 2)
        val uvScale = if (radius > 1e-6f) 0.5f / radius else 0f
        positions[0] = 0f
        positions[1] = 0f
        positions[2] = 0f
        normals[1] = 1f
        uvs[0] = 0.5f
        uvs[1] = 0.5f
        val from = -PI.toFloat() / 2f
        val to = PI.toFloat() / 2f
        for (index in 0..count) {
            val t = from + (to - from) * index / count
            val x = radius * cos(t)
            val z = radius * sin(t)
            val v = index + 1
            positions[v * 3] = x
            positions[v * 3 + 1] = 0f
            positions[v * 3 + 2] = z
            normals[v * 3 + 1] = 1f
            uvs[v * 2] = 0.5f + x * uvScale
            uvs[v * 2 + 1] = 0.5f + z * uvScale
        }
        val indices = IntArray(count * 3)
        for (index in 0 until count) {
            indices[index * 3] = 0
            indices[index * 3 + 1] = index + 1
            indices[index * 3 + 2] = index + 2
        }
        return RaidMesh(positions, normals, uvs, indices, indices.size, 0)
    }

    fun ring(radius: Float, pipe: Float, segments: Int = 32): RaidMesh {
        val mesh = MeshAccum()
        val tube = 8
        for (i in 0 until segments) {
            val a0 = (i.toFloat() / segments) * 2f * PI.toFloat()
            val a1 = ((i + 1).toFloat() / segments) * 2f * PI.toFloat()
            for (j in 0 until tube) {
                val b0 = (j.toFloat() / tube) * 2f * PI.toFloat()
                val b1 = ((j + 1).toFloat() / tube) * 2f * PI.toFloat()
                val p00 = torusPoint(radius, pipe, a0, b0)
                val p10 = torusPoint(radius, pipe, a1, b0)
                val p01 = torusPoint(radius, pipe, a0, b1)
                val p11 = torusPoint(radius, pipe, a1, b1)
                mesh.addQuad(p00, p10, p11, p01, front = false)
            }
        }
        return mesh.build()
    }

    fun billboard(width: Float, height: Float): RaidMesh {
        val hw = width / 2f
        val hh = height / 2f
        val positions = floatArrayOf(
            -hw, -hh, 0f,
            hw, -hh, 0f,
            hw, hh, 0f,
            -hw, hh, 0f,
        )
        val normals = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
        )
        // Tab M8 labels are upright after the previous V flip; only U needs to
        // be flipped so text reads left-to-right instead of mirrored.
        // BL (-hw,-hh)->(0,0), BR (+hw,-hh)->(1,0), TR (+hw,+hh)->(1,1), TL (-hw,+hh)->(0,1).
        val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val indices = intArrayOf(0, 1, 2, 0, 2, 3)
        return RaidMesh(positions, normals, uvs, indices, indices.size, 0)
    }

    private data class Face(val corners: FloatArray, val nx: Float, val ny: Float, val nz: Float)

    private data class P(val x: Float, val y: Float, val z: Float, val nx: Float, val ny: Float, val nz: Float)

    private fun torusPoint(radius: Float, pipe: Float, a: Float, b: Float): P {
        val cx = cos(a) * radius
        val cz = sin(a) * radius
        val nx = cos(a) * cos(b)
        val ny = sin(b)
        val nz = sin(a) * cos(b)
        return P(cx + nx * pipe, ny * pipe, cz + nz * pipe, nx, ny, nz)
    }

    private class MeshAccum {
        private val positions = ArrayList<Float>()
        private val normals = ArrayList<Float>()
        private val uvs = ArrayList<Float>()
        private val bodyIndices = ArrayList<Int>()
        private val frontIndices = ArrayList<Int>()

        fun addCylinderSector(radius: Float, height: Float, from: Float, to: Float, front: Boolean) {
            val segments = max(6, kotlin.math.ceil(kotlin.math.abs(to - from) / (PI / 24)).toInt())
            val y0 = -height / 2f
            val y1 = height / 2f
            for (index in 0 until segments) {
                val t0 = from + (to - from) * index / segments
                val t1 = from + (to - from) * (index + 1) / segments
                val p00 = P(radius * cos(t0), y0, radius * sin(t0), cos(t0), 0f, sin(t0))
                val p10 = P(radius * cos(t1), y0, radius * sin(t1), cos(t1), 0f, sin(t1))
                val p01 = P(radius * cos(t0), y1, radius * sin(t0), cos(t0), 0f, sin(t0))
                val p11 = P(radius * cos(t1), y1, radius * sin(t1), cos(t1), 0f, sin(t1))
                addQuad(p00, p10, p11, p01, front)
            }
            addCap(radius, y1, from, to, up = true, front = front)
            addCap(radius, y0, from, to, up = false, front = front)
        }

        fun addConeSector(radius: Float, height: Float, from: Float, to: Float, front: Boolean) {
            val segments = max(6, kotlin.math.ceil(kotlin.math.abs(to - from) / (PI / 24)).toInt())
            val y0 = -height / 2f
            val y1 = height / 2f
            val slope = radius / height
            val ny = 1f / sqrt(1f + slope * slope)
            val nr = slope * ny
            for (index in 0 until segments) {
                val t0 = from + (to - from) * index / segments
                val t1 = from + (to - from) * (index + 1) / segments
                val p0 = P(radius * cos(t0), y0, radius * sin(t0), cos(t0) * nr, ny, sin(t0) * nr)
                val p1 = P(radius * cos(t1), y0, radius * sin(t1), cos(t1) * nr, ny, sin(t1) * nr)
                val tip0 = P(0f, y1, 0f, cos(t0) * nr, ny, sin(t0) * nr)
                val tip1 = P(0f, y1, 0f, cos(t1) * nr, ny, sin(t1) * nr)
                addTriangle(p0, p1, tip1, front)
                addTriangle(p0, tip1, tip0, front)
            }
            addCap(radius, y0, from, to, up = false, front = front)
        }

        private fun addCap(radius: Float, y: Float, from: Float, to: Float, up: Boolean, front: Boolean) {
            val segments = max(6, kotlin.math.ceil(kotlin.math.abs(to - from) / (PI / 24)).toInt())
            val ny = if (up) 1f else -1f
            val center = P(0f, y, 0f, 0f, ny, 0f)
            for (index in 0 until segments) {
                val t0 = from + (to - from) * index / segments
                val t1 = from + (to - from) * (index + 1) / segments
                val p0 = P(radius * cos(t0), y, radius * sin(t0), 0f, ny, 0f)
                val p1 = P(radius * cos(t1), y, radius * sin(t1), 0f, ny, 0f)
                if (up) addTriangle(center, p0, p1, front) else addTriangle(center, p1, p0, front)
            }
        }

        fun addQuad(a: P, b: P, c: P, d: P, front: Boolean) {
            addTriangle(a, b, c, front)
            addTriangle(a, c, d, front)
        }

        private fun addTriangle(a: P, b: P, c: P, front: Boolean) {
            val base = positions.size / 3
            addVertex(a)
            addVertex(b)
            addVertex(c)
            val dest = if (front) frontIndices else bodyIndices
            dest.add(base)
            dest.add(base + 1)
            dest.add(base + 2)
        }

        private fun addVertex(p: P) {
            positions += p.x; positions += p.y; positions += p.z
            normals += p.nx; normals += p.ny; normals += p.nz
            uvs += 0f; uvs += 0f
        }

        fun build(): RaidMesh {
            val indices = IntArray(bodyIndices.size + frontIndices.size)
            bodyIndices.forEachIndexed { i, v -> indices[i] = v }
            frontIndices.forEachIndexed { i, v -> indices[bodyIndices.size + i] = v }
            return RaidMesh(
                positions.toFloatArray(),
                normals.toFloatArray(),
                uvs.toFloatArray(),
                indices,
                bodyIndices.size,
                frontIndices.size,
            )
        }
    }
}

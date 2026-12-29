package dev.daniel.polarlys.sky

import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Corrected geomagnetic latitude of [place] in degrees, negative in the south.
 *
 * Auroras follow the magnetic field, not the map: Berlin (52.5° N) is magnetically at 48°, Minneapolis (45° N) at
 * 54°, so Minneapolis sees more of them. The latitude is found the way it is defined: follow the field line that
 * starts at the place out to where it is farthest from Earth, `L` Earth radii away; `cos²(latitude) = 1 / L`.
 */
fun magneticLatitude(place: GeoPoint): Double {
    val start = Vector.of(place)
    val hemisphere = sign(start dot dipoleAxis)
    val field = fieldDirection(start)
    // Walk outwards, whichever way along the line that is.
    val outwards = if (field dot start >= 0) 1.0 else -1.0
    var position = start
    var radius = 1.0
    while (radius < DIPOLE_RADIUS) {
        val next = step(position, outwards * STEP * radius)
        if (next.length <= radius) return hemisphere * latitudeOfShell(radius)
        position = next
        radius = next.length
    }
    // Out here the field is as good as a dipole's, whose lines have a closed form (no need to walk to infinity).
    val sinLatitude = (position dot dipoleAxis) / radius
    return hemisphere * latitudeOfShell(radius / (1 - sinLatitude * sinLatitude))
}

/** Earth radii from which on the field counts as a dipole's. */
private const val DIPOLE_RADIUS = 5.0

/** Step along the field line, as a share of the current distance from Earth's centre. */
private const val STEP = 0.02

private fun latitudeOfShell(shell: Double) = Math.toDegrees(acos(sqrt(1 / shell)))

/** Towards the geomagnetic north pole (in northern Canada). */
private val dipoleAxis: Vector = Vector(-Igrf.g[0][1], -Igrf.h[0][1], -Igrf.g[0][0]).unit()

/** One Runge-Kutta (midpoint) step of [length] along the field. */
private fun step(from: Vector, length: Double): Vector {
    val middle = from + fieldDirection(from) * (length / 2)
    return from + fieldDirection(middle) * length
}

/** Cartesian, in Earth radii: z through the north pole, x through 0° N 0° E. */
private data class Vector(val x: Double, val y: Double, val z: Double) {
    val length get() = sqrt(x * x + y * y + z * z)

    operator fun plus(other: Vector) = Vector(x + other.x, y + other.y, z + other.z)

    operator fun times(factor: Double) = Vector(x * factor, y * factor, z * factor)

    infix fun dot(other: Vector) = x * other.x + y * other.y + z * other.z

    fun unit() = this * (1 / length)

    companion object {
        /** Earth is flattened: the latitude on a map differs from the angle at Earth's centre by up to 0.2°. */
        private const val FLATTENING_FACTOR = 0.99330562

        fun of(place: GeoPoint): Vector {
            val mapLatitude = Math.toRadians(place.latitude)
            val lat = atan2(FLATTENING_FACTOR * sin(mapLatitude), cos(mapLatitude))
            val lon = Math.toRadians(place.longitude)
            return Vector(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
        }
    }
}

/** Unit vector along the magnetic field at [at]: the standard spherical harmonic synthesis of [Igrf]. */
private fun fieldDirection(at: Vector): Vector {
    val r = at.length
    val cosTheta = at.z / r
    // Kept off zero: at the very pole east and south have no direction.
    val sinTheta = sqrt(1 - cosTheta * cosTheta).coerceAtLeast(MIN_SIN)
    val phi = atan2(at.y, at.x)

    val size = Igrf.DEGREE + 1
    val p = Array(size) { DoubleArray(size) } // Schmidt semi-normalised associated Legendre functions …
    val dp = Array(size) { DoubleArray(size) } // … and their derivatives by theta.
    p[0][0] = 1.0

    var up = 0.0
    var south = 0.0
    var east = 0.0
    var falloff = 1 / (r * r)
    for (n in 1..Igrf.DEGREE) {
        falloff /= r
        for (m in 0..n) {
            legendre(p, dp, n, m, cosTheta, sinTheta)
            val g = Igrf.g[n - 1][m]
            val h = Igrf.h[n - 1][m]
            val cosM = cos(m * phi)
            val sinM = sin(m * phi)
            val wave = falloff * (g * cosM + h * sinM)
            up += (n + 1) * wave * p[n][m]
            south -= wave * dp[n][m]
            east += falloff * m * (g * sinM - h * cosM) * p[n][m] / sinTheta
        }
    }

    val outward = up * sinTheta + south * cosTheta
    return Vector(
        x = outward * cos(phi) - east * sin(phi),
        y = outward * sin(phi) + east * cos(phi),
        z = up * cosTheta - south * sinTheta,
    ).unit()
}

private const val MIN_SIN = 1e-9

/** Fills `p[n][m]` and `dp[n][m]` from the lower degrees. */
@Suppress("LongParameterList") // A recursion step over two tables.
private fun legendre(p: Array<DoubleArray>, dp: Array<DoubleArray>, n: Int, m: Int, cos: Double, sin: Double) {
    if (n == m) {
        val k = if (m == 1) 1.0 else sqrt(1 - 1.0 / (2 * m))
        p[n][m] = k * sin * p[n - 1][m - 1]
        dp[n][m] = k * (sin * dp[n - 1][m - 1] + cos * p[n - 1][m - 1])
        return
    }
    val norm = (n * n - m * m).toDouble()
    val a = (2 * n - 1) / sqrt(norm)
    p[n][m] = a * cos * p[n - 1][m]
    dp[n][m] = a * (cos * dp[n - 1][m] - sin * p[n - 1][m])
    if (n - 2 >= m) {
        val b = sqrt(((n - 1) * (n - 1) - m * m) / norm)
        p[n][m] -= b * p[n - 2][m]
        dp[n][m] -= b * dp[n - 2][m]
    }
}

package com.tether.d7100.camera

/**
 * A lens model that can be rendered in 3D and matched against the live focal length / aperture
 * reported by the camera. Dimensions are in "camera body" scene units (body is ~2.1 wide).
 */
data class LensSpec(
    val id: String,
    val name: String,
    val focalMin: Double,
    val focalMax: Double,
    /** Maximum aperture (smallest f-number) at the wide and tele end. Equal for primes / constant zooms. */
    val maxApertureWide: Double,
    val maxApertureTele: Double,
    val radius: Double,
    val length: Double,
    val hasGoldRing: Boolean = true,
    val hasHood: Boolean = false
) {
    val isPrime: Boolean get() = focalMax - focalMin < 1.0

    /** Widest aperture the lens can do at this focal length (linear interpolation for variable zooms). */
    fun maxApertureAt(focal: Double): Double {
        if (isPrime) return maxApertureWide
        val f = ((focal - focalMin) / (focalMax - focalMin)).coerceIn(0.0, 1.0)
        return maxApertureWide + (maxApertureTele - maxApertureWide) * f
    }
}

/**
 * Only the two lenses actually used on this D7100 are modelled:
 *  - AF-S DX NIKKOR 18-140mm f/3.5-5.6G ED VR (zoom)
 *  - AF NIKKOR 50mm f/1.8D ("人精", screw-drive prime)
 *
 * PTP exposes focal length and f-number but no lens id. A mounted lens is inferred from those
 * values; observations the current lens physically cannot produce mean the lens was swapped.
 * Because the swap happens while the camera is off, the last confirmed lens is remembered in
 * SharedPreferences and re-mounted on screen after power-on; the first valid observation of the
 * new session then decides whether to keep it or play the 3D swap animation.
 */
object LensCatalog {

    val zoom = LensSpec(
        id = "18-140",
        name = "AF-S DX NIKKOR 18-140mm f/3.5-5.6G ED VR",
        focalMin = 18.0,
        focalMax = 140.0,
        maxApertureWide = 3.5,
        maxApertureTele = 5.6,
        radius = 0.455,
        length = 1.05
    )

    val prime = LensSpec(
        id = "50-1.8",
        name = "AF NIKKOR 50mm f/1.8D",
        focalMin = 49.0,
        focalMax = 51.0,
        maxApertureWide = 1.8,
        maxApertureTele = 1.8,
        radius = 0.415,
        length = 0.66
    )

    val lenses: List<LensSpec> = listOf(zoom, prime)

    fun byId(id: String?): LensSpec? = lenses.firstOrNull { it.id == id }

    /**
     * Could [lens] physically be at [focal] mm and f/[aperture]? Tolerances absorb 1/3-stop
     * rounding and small focal rounding differences the body reports (e.g. 50 mm f/1.8 may come
     * back as 50.0 / f/1.76 or f/2.0 depending on the exposure mode).
     */
    fun plausible(lens: LensSpec, focal: Double, aperture: Double): Boolean {
        if (focal < lens.focalMin - 2.5 || focal > lens.focalMax + 3.0) return false
        if (aperture < lens.maxApertureAt(focal) - 0.35) return false
        return true
    }

    /**
     * Picks the lens matching an observation, or null when neither fits. When both fit (only
     * possible around 50 mm with a closed-down aperture) the zoom is preferred as the default;
     * callers that already know the previous lens keep it in that case.
     */
    fun identify(focal: Double, aperture: Double): LensSpec? {
        val candidates = lenses.filter { plausible(it, focal, aperture) }
        return when {
            candidates.isEmpty() -> null
            candidates.size == 1 -> candidates[0]
            else -> candidates.firstOrNull { !it.isPrime } ?: candidates[0]
        }
    }

    /** Fallback model for a lens that fits neither: generic barrel sized from the observation. */
    fun generic(focal: Double, aperture: Double): LensSpec = LensSpec(
        id = "generic",
        name = "未知镜头（${focal.toInt()}mm f/${"%.1f".format(aperture)}）",
        focalMin = focal,
        focalMax = focal,
        maxApertureWide = aperture,
        maxApertureTele = aperture,
        radius = 0.44,
        length = 0.90
    )
}

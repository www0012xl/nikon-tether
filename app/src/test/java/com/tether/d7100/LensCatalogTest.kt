package com.tether.d7100

import com.tether.d7100.camera.LensCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lens inference rules for the two lenses actually owned: 18-140mm f/3.5-5.6 VR and 50mm f/1.8D.
 * Used to decide when the 3D stage should swap the lens model.
 */
class LensCatalogTest {

    private val zoom = LensCatalog.zoom
    private val prime = LensCatalog.prime

    @Test
    fun zoomRangeAndVariableAperture() {
        assertTrue(LensCatalog.plausible(zoom, 18.0, 3.5))
        assertTrue(LensCatalog.plausible(zoom, 70.0, 4.5))
        assertTrue(LensCatalog.plausible(zoom, 140.0, 5.6))
        assertTrue(LensCatalog.plausible(zoom, 50.0, 5.6))
        // a zoom cannot go wider than f/3.5 anywhere, nor past 140mm
        assertFalse(LensCatalog.plausible(zoom, 50.0, 1.8))
        assertFalse(LensCatalog.plausible(zoom, 50.0, 2.8))
        assertFalse(LensCatalog.plausible(zoom, 200.0, 5.6))
        assertEquals(3.5, zoom.maxApertureAt(18.0), 1e-6)
        assertEquals(5.6, zoom.maxApertureAt(140.0), 1e-6)
        assertEquals(4.05, zoom.maxApertureAt(50.0), 0.01)
    }

    @Test
    fun primeStaysAtFiftyAndCanBeStoppedDown() {
        assertTrue(LensCatalog.plausible(prime, 50.0, 1.8))
        assertTrue(LensCatalog.plausible(prime, 50.0, 4.0))
        assertTrue(LensCatalog.plausible(prime, 50.0, 8.0))
        assertFalse(LensCatalog.plausible(prime, 70.0, 5.6))
        assertFalse(LensCatalog.plausible(prime, 24.0, 5.6))
        assertFalse(LensCatalog.plausible(prime, 50.0, 1.4))
    }

    @Test
    fun identifyChoosesTheOnlyPlausibleLens() {
        // wide open at 50mm f/1.8 -> only the prime can do that
        assertEquals(prime.id, LensCatalog.identify(50.0, 1.8)?.id)
        // 18mm or 140mm -> only the zoom
        assertEquals(zoom.id, LensCatalog.identify(18.0, 3.5)?.id)
        assertEquals(zoom.id, LensCatalog.identify(140.0, 5.6)?.id)
        // 70mm f/4.5 -> zoom
        assertEquals(zoom.id, LensCatalog.identify(70.0, 4.5)?.id)
    }

    @Test
    fun ambiguousFiftyIsResolvedByPreviousLensOrDefaultsToZoom() {
        // 50mm f/5.6 is physically possible for both
        assertTrue(LensCatalog.plausible(zoom, 50.0, 5.6))
        assertTrue(LensCatalog.plausible(prime, 50.0, 5.6))
        // with no previous lens the zoom is the default choice
        assertEquals(zoom.id, LensCatalog.identify(50.0, 5.6)?.id)
    }

    @Test
    fun nothingMatchesWhenDataIsOutOfRange() {
        // 9mm or f/0.95 fit neither modelled lens -> caller shows the bare body
        assertNull(LensCatalog.identify(9.0, 5.6))
        assertNull(LensCatalog.identify(50.0, 0.95))
    }
}

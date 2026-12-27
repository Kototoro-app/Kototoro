package org.skepsun.kototoro.core.ui.edition

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiEditionPolicyTest {

    @Test
    fun standardPresetKeepsAllPureRestrictionsDisabled() {
        val policy = UiEditionPolicy.Standard
        assertFalse(policy.isPureEdition)
        assertFalse(policy.mangaOnly)
        assertFalse(policy.useFixedMd3Expressive)
        assertFalse(policy.disableLiquidGlassBackdrop)
        assertFalse(policy.useMaterialKolorMonet)
        assertFalse(policy.useCoverAdaptiveAccent)
        assertFalse(policy.useFourTabWithDetachedSearch)
        assertFalse(policy.useSplitButtonContinueBar)
        assertFalse(policy.useConnectedButtonGroups)
        assertFalse(policy.useExpressiveMaterialShapes)
        assertFalse(policy.hideSpaces)
        assertFalse(policy.hideAiAndCommunity)
        assertFalse(policy.simplifiedSinglePageSettings)
        assertFalse(policy.simplifiedFourControlReader)
    }

    @Test
    fun purePresetEnablesAllPureDirectionCPolicies() {
        val policy = UiEditionPolicy.Pure
        assertTrue(policy.isPureEdition)
        assertTrue(policy.mangaOnly)
        assertTrue(policy.useFixedMd3Expressive)
        assertTrue(policy.disableLiquidGlassBackdrop)
        assertTrue(policy.useMaterialKolorMonet)
        assertTrue(policy.useCoverAdaptiveAccent)
        assertTrue(policy.useFourTabWithDetachedSearch)
        assertTrue(policy.useSplitButtonContinueBar)
        assertTrue(policy.useConnectedButtonGroups)
        assertTrue(policy.useExpressiveMaterialShapes)
        assertTrue(policy.hideSpaces)
        assertTrue(policy.hideAiAndCommunity)
        assertTrue(policy.simplifiedSinglePageSettings)
        assertTrue(policy.simplifiedFourControlReader)
    }

    @Test
    fun presetsAreDistinctImmutableDataClasses() {
        assertEquals(UiEditionPolicy.Standard, UiEditionPolicy.Standard.copy())
        assertEquals(UiEditionPolicy.Pure, UiEditionPolicy.Pure.copy())
        assertFalse(UiEditionPolicy.Standard == UiEditionPolicy.Pure)
    }
}

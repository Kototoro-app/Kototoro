package org.skepsun.kototoro.reader.domain.prepared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile

class PreparedSrManagementAvailabilityTest {
    @Test
    fun `management is available in Standard only regardless of build type`() {
        assertEquals(!EditionProfile.isPure, preparedSrManagementAvailable)
    }
}

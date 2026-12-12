package org.skepsun.kototoro.explore.domain

import org.skepsun.kototoro.parsers.model.SortOrder

internal fun resolveDiscoveryListingSort(
    rowOrder: SortOrder?,
    savedSourceOrder: SortOrder?,
    supported: Set<SortOrder>,
    defaultOrder: SortOrder,
): SortOrder =
    rowOrder?.takeIf { it in supported }
        ?: savedSourceOrder?.takeIf { it in supported }
        ?: defaultOrder

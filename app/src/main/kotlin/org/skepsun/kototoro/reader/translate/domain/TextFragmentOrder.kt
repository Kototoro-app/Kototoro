package org.skepsun.kototoro.reader.translate.domain

internal fun List<TextFragment>.inPageOrder(sourceLang: String): List<TextFragment> =
    orderOcrRows(this, sourceLang, { it.rect.centerX() }, { it.rect.centerY() }, { it.rect.height() })

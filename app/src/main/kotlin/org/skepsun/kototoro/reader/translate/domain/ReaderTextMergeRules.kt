package org.skepsun.kototoro.reader.translate.domain

/** Decides from geometry whether two detected text lines belong to the same block. */
internal class ReaderTextMergeRules(private val dp: (Float) -> Int) {
    private val options = ReaderTextMerge.androidOptions(
        gapAllowance = dp(3f).toFloat(),
        columnBucketWidth = 1f,
    )

    fun shouldMerge(a: TextFragment, b: TextFragment): Boolean {
        return ReaderTextMerge.shouldMergeBoxes(
            aLeft = a.rect.left.toFloat(),
            aTop = a.rect.top.toFloat(),
            aRight = a.rect.right.toFloat(),
            aBottom = a.rect.bottom.toFloat(),
            aText = a.text,
            aDirectionHint = a.directionHint,
            aAngleHintDegrees = a.angleHintDegrees,
            aAxisAligned = a.isAxisAligned,
            bLeft = b.rect.left.toFloat(),
            bTop = b.rect.top.toFloat(),
            bRight = b.rect.right.toFloat(),
            bBottom = b.rect.bottom.toFloat(),
            bText = b.text,
            bDirectionHint = b.directionHint,
            bAngleHintDegrees = b.angleHintDegrees,
            bAxisAligned = b.isAxisAligned,
            options = options,
        )
    }
}

internal fun TextFragment.toMergeFragment(): TextMergeFragment {
    return TextMergeFragment(
        rect = rect.toTextRect(),
        text = text,
        directionHint = directionHint,
        angleHintDegrees = angleHintDegrees,
        isAxisAligned = isAxisAligned,
        quadPoints = quadPoints,
    )
}

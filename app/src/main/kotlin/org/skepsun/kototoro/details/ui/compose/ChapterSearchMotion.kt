package org.skepsun.kototoro.details.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import org.skepsun.kototoro.core.ui.compose.currentAnimatorScale
import org.skepsun.kototoro.core.ui.glass.LiquidPill
import org.skepsun.kototoro.core.ui.glass.LiquidPillsShape
import org.skepsun.kototoro.core.ui.glass.isLiquidJoined
import org.skepsun.kototoro.list.ui.compose.smoothBetween
import kotlin.math.abs
import kotlin.math.ceil

/** All measures are in dp. */
internal const val SearchDockGap = 8f
internal const val SearchDockButtonSize = 42f

/**
 * The size of the closed tools, which the search bar grows out of.
 *
 * [margin] is what the bar keeps to both ends of the dock.
 */
internal enum class ChapterSearchSize(val height: Float, val margin: Float) {
    /** The panel's tools pill. */
    Pill(height = 52f, margin = 0f),

    /** Tools without a surface of their own. The bar is as high as the read button next to them. */
    Bare(height = 42f, margin = 4f),
    ;

    /** Space between the ends of the closed tools and their two buttons. */
    val toolsInset: Float = 4f - margin
    val toolsWidth: Float = 2f * (SearchDockButtonSize + toolsInset)

    /** How far the bar stays off a round button at its end. */
    val openInset: Float = height + SearchDockGap

    /** The bar draws this far away from the options button before it extends, and settles closer when it rebounds. */
    val tearInset: Float = openInset + 10f

    /** Radius of the liquid between two parts that are still joined. */
    val stretch: Float = height * .3f

    /** The neck to the options button thins from this distance on, and the one to the close button from [closeLetGo]. */
    val optionsLetGo: Float = height - 2f
    val closeLetGo: Float = height - 18f
}

/** The neck drains, or reaches out again, within these seconds. */
private const val DrainTime = .075f
private const val ReachTime = .05f

/** Top speed of the bar in dp per second, on a panel of [CruiseWay] or less. Wider ones take as long. */
private const val OpenCruiseSpeed = 1270f
private const val CloseCruiseSpeed = 1200f
private const val CruiseWay = 303f

/** Speed of the bar while the liquid still holds it back at the options button. */
private const val TetheredSpeed = 265f

/** The tap plucks the bar off with these speeds, so that it answers at once rather than gathering way first. */
private const val PluckedBarSpeed = 185f
private const val PluckedInsetSpeed = 420f

/** How early the tabs begin to give way to the bar, so that it does not knock them out of view. */
private const val PushCushion = 48f

/**
 * One moment of the search bar, measured from the start edge of the dock.
 *
 * The options button never moves. The close button sits inside the bar's start until it has [detached].
 */
internal data class ChapterSearchFrame(
    val width: Float,
    val size: ChapterSearchSize,
    val closeStart: Float,
    val barStart: Float,
    val barEnd: Float,
    val closeStretch: Float = 0f,
    val optionsStretch: Float = 0f,
    val detached: Boolean = false,
    val fieldAlpha: Float = 0f,
) {
    /** The close button shows as far as it has come out of the bar. */
    val closeAlpha: Float
        get() = if (detached) (barStart - closeStart).smoothBetween(14f, size.height - 8f) else 0f

    val shape: LiquidPillsShape
        get() = LiquidPillsShape(
            width = width,
            pills = listOf(
                LiquidPill(closeStart, closeStart + size.height, closeStretch),
                LiquidPill(barStart, barEnd, optionsStretch),
                LiquidPill(width - size.height, width),
            ),
        )

    /** Where content that ends at [contentEnd] is pushed so that the bar never runs over it. */
    fun push(contentEnd: Float): Float {
        val room = closeStart - SearchDockGap - contentEnd
        val cushion = (width - size.toolsWidth - SearchDockGap - contentEnd).coerceIn(0f, PushCushion)
        return when {
            room >= cushion -> 0f
            room <= -cushion -> room
            else -> -(cushion - room) * (cushion - room) / (4f * cushion)
        }
    }
}

internal fun closedSearchFrame(width: Float, size: ChapterSearchSize) = ChapterSearchBody(open = false, width, size).frame

internal fun openSearchFrame(width: Float, size: ChapterSearchSize) = ChapterSearchBody(open = true, width, size).frame

/** One moving edge. */
private class Edge(var at: Float, var speed: Float = 0f) {
    /** [rate] is the spring's angular frequency; it comes to rest without a swing at [damping] 1. */
    fun pull(target: Float, rate: Float, damping: Float, seconds: Float) {
        speed += (rate * rate * (target - at) - 2f * damping * rate * speed) * seconds
        at += speed * seconds
    }

    /** Eases towards a speed of [target] rather than a place. */
    fun drive(target: Float, lag: Float, seconds: Float) {
        speed += (target - speed) * (seconds / lag)
        at += speed * seconds
    }

    fun rest(target: Float) {
        at = target
        speed = 0f
    }

    fun isNear(target: Float) = abs(at - target) < .3f && abs(speed) < 12f
}

/**
 * The search bar as a body whose edges have a speed.
 *
 * Opening first draws the bar off the options button. Once their neck has snapped the bar extends to the
 * start edge, bounces off once and leaves the close button there. Closing is one movement: the bar sets off
 * at once and the close button, which is faster, runs into it on the way. Edges keep their speed when the
 * user turns the motion around midway.
 */
internal class ChapterSearchBody(open: Boolean, val width: Float, val size: ChapterSearchSize) {
    private val closedStart = (width - size.toolsWidth).coerceAtLeast(0f)
    private val openInset = ((width - size.height) / 2f).coerceIn(0f, size.openInset)
    private val optionsLetGo = minOf(size.optionsLetGo, (openInset - 1f).coerceAtLeast(0f))
    private val closeLetGo = minOf(size.closeLetGo, (openInset - 1f).coerceAtLeast(0f))
    private val pace = maxOf(1f, closedStart / CruiseWay)
    private val close = Edge(if (open) 0f else closedStart)
    private val bar = Edge(if (open) openInset else closedStart)
    private val inset = Edge(if (open) openInset else 0f)
    private var isJoined = !open
    private var closeStretch = if (open) 0f else size.stretch
    private var optionsStretch = if (open) 0f else size.stretch
    private var fieldAlpha = if (open) 1f else 0f

    val frame: ChapterSearchFrame
        get() = ChapterSearchFrame(
            width = width,
            size = size,
            closeStart = close.at,
            barStart = bar.at,
            barEnd = width - inset.at,
            closeStretch = closeStretch,
            optionsStretch = optionsStretch,
            detached = !isJoined,
            fieldAlpha = fieldAlpha,
        )

    /** Moves on by [seconds]. Returns whether the bar has come to rest. */
    fun advance(seconds: Float, open: Boolean): Boolean {
        val steps = ceil(seconds / MaxStep).toInt().coerceAtLeast(1)
        repeat(steps) { step(seconds / steps, open) }
        if (!isAtRest(open)) return false
        settle(open)
        return true
    }

    private fun step(seconds: Float, open: Boolean) {
        if (open) stepOpen(seconds) else stepClosed(seconds)
        inset.at = inset.at.coerceIn(0f, maxOf(0f, width - bar.at - size.height))
    }

    private fun stepOpen(seconds: Float) {
        if (isJoined) {
            if (close.at == closedStart && close.speed == 0f) {
                close.speed = -PluckedBarSpeed
                inset.speed = PluckedInsetSpeed
            }
            val tearTarget = if (openInset == size.openInset) size.tearInset else openInset
            inset.pull(tearTarget, rate = 24f, damping = 1f, seconds)
            val isTethered = isLiquidJoined(inset.at, size.height / 2f, optionsStretch)
            val speed = if (isTethered) TetheredSpeed else minOf(OpenCruiseSpeed, 650f + 7f * close.at) * pace
            close.drive(-speed, lag = .041f, seconds)
            if (close.at <= 0f) {
                close.rest(0f)
                bar.speed = 330f
                isJoined = false
            } else {
                bar.speed = close.speed
            }
            bar.at = close.at
        } else {
            inset.pull(openInset, rate = 25f, damping = 1f, seconds)
            close.pull(0f, rate = 24f, damping = 1f, seconds)
            if (close.at < 0f) close.rest(0f)
            bar.pull(openInset, rate = 27f, damping = 1f, seconds)
            bar.at = maxOf(bar.at, close.at)
        }
        closeStretch = drain(closeStretch, isJoined || bar.at - close.at < closeLetGo, seconds)
        optionsStretch = drain(optionsStretch, inset.at < optionsLetGo, seconds)
        if (close.at <= 0f || close.at < closedStart * .45f) fieldAlpha = (fieldAlpha + seconds / .12f).coerceAtMost(1f)
    }

    private fun stepClosed(seconds: Float) {
        inset.pull(0f, rate = 20f, damping = 1f, seconds)
        val gap = bar.at - close.at
        close.drive(minOf(CloseCruiseSpeed * pace, 7.5f * (closedStart - close.at)), lag = .045f, seconds)
        if (!isJoined) {
            // The close button gains on the bar without ever holding it up, and less so the closer it gets.
            val byGap = 30f * gap + 10f
            val bySpeed = .85f * maxOf(close.speed, 12f)
            val gain = byGap * bySpeed / (byGap + bySpeed)
            bar.at = close.at + (gap - gain * seconds).coerceAtLeast(0f)
            bar.speed = close.speed - gain
            isJoined = bar.at - close.at < .1f
        }
        if (isJoined) {
            bar.at = close.at
            bar.speed = close.speed
        }
        closeStretch = (closeStretch + size.stretch * seconds / ReachTime).coerceAtMost(size.stretch)
        optionsStretch = (optionsStretch + size.stretch * seconds / ReachTime).coerceAtMost(size.stretch)
        fieldAlpha = (fieldAlpha - seconds / .09f).coerceAtLeast(0f)
    }

    private fun drain(stretch: Float, isHeld: Boolean, seconds: Float): Float =
        if (isHeld) stretch else (stretch - size.stretch * seconds / DrainTime).coerceAtLeast(0f)

    private fun isAtRest(open: Boolean): Boolean = if (open) {
        !isJoined && close.isNear(0f) && bar.isNear(openInset) && inset.isNear(openInset) &&
            closeStretch == 0f && optionsStretch == 0f && fieldAlpha == 1f
    } else {
        isJoined && close.isNear(closedStart) && inset.isNear(0f) && fieldAlpha == 0f
    }

    private fun settle(open: Boolean) {
        close.rest(if (open) 0f else closedStart)
        bar.rest(if (open) openInset else closedStart)
        inset.rest(if (open) openInset else 0f)
    }

    private companion object {
        const val MaxStep = .002f
    }
}

/** How fast the motion runs at the system's animator [scale]. A fast setting must leave the liquid visible. */
internal fun searchMotionSpeed(scale: Float): Float = (1f / scale.coerceAtLeast(.01f)).coerceIn(.1f, 1.25f)

@Stable
internal class ChapterSearchMotion(open: Boolean, width: Float, size: ChapterSearchSize, isShown: Boolean = true) {
    private var body = ChapterSearchBody(open && isShown, width, size)

    var frame by mutableStateOf(body.frame)
        private set

    /** Whether the search bar stands in for the tools pill. */
    var isActive by mutableStateOf(open && isShown)
        private set

    /** Set when the user has opened the bar. A bar that is merely shown again does not raise the keyboard. */
    var isFocusPending by mutableStateOf(false)
        private set

    /** Whether the bar has pushed everything else out of view. */
    val isCovering by derivedStateOf { isActive && frame.detached && frame.closeStart <= 0f }

    private var open = open
    private var isMoving = false
    private var lastFrame = 0L

    fun onFocused() {
        isFocusPending = false
    }

    /** While something else has taken the place of the tools, [isShown] is false. An open bar is back at once after it. */
    suspend fun moveTo(
        open: Boolean,
        width: Float,
        size: ChapterSearchSize,
        animate: Boolean,
        scale: Float,
        isShown: Boolean = true,
    ) {
        if (!isShown) {
            this.open = open
            isFocusPending = false
            settle(open = false, width, size)
            return
        }
        val opened = open && !this.open
        if (!open) isFocusPending = false
        val isTurned = open != this.open
        val isResized = width != body.width || size != body.size
        if (!animate || !isTurned && (!isMoving || isResized)) {
            this.open = open
            settle(open, width, size)
            if (opened) isFocusPending = true
            return
        }
        // The panel was folded or resized at the same moment: start from its new size.
        if (isResized) body = ChapterSearchBody(!open, width, size)
        this.open = open
        isActive = true
        // From rest the first frame already shows the bar on its way. A turn carries on from the last one.
        if (!isMoving) lastFrame = 0L
        isMoving = true
        val speed = searchMotionSpeed(scale)
        var focused = !opened
        var isDone = false
        while (!isDone) {
            withFrameNanos { now ->
                // After a dropped frame the bar carries on from where it was, rather than leaping ahead.
                val seconds = if (lastFrame == 0L) HeadStart else ((now - lastFrame) / 1e9f).coerceIn(0f, MaxFrame)
                lastFrame = now
                isDone = body.advance(seconds * speed, open)
                frame = body.frame
                if (!focused && (isDone || frame.detached && frame.closeStretch == 0f)) {
                    focused = true
                    isFocusPending = true
                }
            }
        }
        isMoving = false
        isActive = open
    }

    private fun settle(open: Boolean, width: Float, size: ChapterSearchSize) {
        body = ChapterSearchBody(open, width, size)
        frame = body.frame
        isMoving = false
        isActive = open
    }

    private companion object {
        const val MaxFrame = 1f / 30f
        const val HeadStart = 1f / 60f
    }
}

/** [dockWidth] is the whole width of the dock in dp, including the margins of [size]. */
@Composable
internal fun rememberChapterSearchMotion(
    open: Boolean,
    dockWidth: Float,
    size: ChapterSearchSize,
    animate: Boolean,
    isShown: Boolean,
): ChapterSearchMotion {
    val width = dockWidth - 2f * size.margin
    val motion = remember { ChapterSearchMotion(open, width, size, isShown) }
    val scale = currentAnimatorScale()
    LaunchedEffect(motion, open, width, size, animate, scale, isShown) {
        motion.moveTo(open, width, size, animate, scale, isShown)
    }
    return motion
}

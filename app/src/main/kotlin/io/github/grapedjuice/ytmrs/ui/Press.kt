package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/**
 * The app's press feedback, in place of Material's ripple: while a finger is down the pressed
 * thing gets the look's wash, [Tokens.press] (instantly, as the design's `:active`), and it fades off in 150 ms
 * after release, so even a quick tap shows. It fills the node's bounds; a `clip` before the
 * `clickable` gives it the shape.
 */
object PressOverlay : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, wash = true, shrink = false)
    override fun hashCode(): Int = 1
    override fun equals(other: Any?): Boolean = other === this
}

/**
 * The design's `.press` buttons (round play buttons): the button shrinks to 93% while held,
 * over 180 ms on the settle curve, and grows back on release. No wash.
 */
object PressScale : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, wash = false, shrink = true)
    override fun hashCode(): Int = 2
    override fun equals(other: Any?): Boolean = other === this
}

/** How small a `.press` button gets while held. */
internal const val PRESS_SCALE = 0.93f

private class PressNode(
    private val source: InteractionSource,
    private val wash: Boolean,
    private val shrink: Boolean,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    /** 0 at rest, 1 fully pressed. */
    private val pressed = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            val presses = mutableListOf<PressInteraction.Press>()
            source.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> presses += i
                    is PressInteraction.Release -> presses -= i.press
                    is PressInteraction.Cancel -> presses -= i.press
                    else -> return@collect
                }
                val down = presses.isNotEmpty()
                val motion = currentValueOf(LocalMotion)
                launch {
                    when {
                        down && shrink -> pressed.animateTo(1f, motion.moveTween(180))
                        down -> pressed.snapTo(1f)
                        shrink -> pressed.animateTo(0f, motion.moveTween(180))
                        else -> pressed.animateTo(0f, motion.fadeTween(150))
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val p = pressed.value
        if (p == 0f) {
            drawContent()
            return
        }
        if (shrink) {
            val s = 1f - (1f - PRESS_SCALE) * p
            scale(s) { this@draw.drawContent() }
        } else {
            drawContent()
        }
        if (wash) drawRect(currentValueOf(LocalTheme).to.press.let { it.copy(alpha = it.alpha * p) })
    }
}

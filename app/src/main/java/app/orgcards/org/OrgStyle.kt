package app.orgcards.org

import android.content.Context
import android.graphics.Typeface
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import androidx.core.content.ContextCompat
import app.orgcards.R

/** Colours used to draw Org markup; they follow the light/dark theme. */
class OrgStyle(
    val todo: Int,
    val done: Int,
    val dim: Int,
    val link: Int,
    val timestamp: Int,
    val codeBackground: Int,
    val tag: Int,
    val headings: IntArray,
) {
    fun heading(level: Int) = headings[(level - 1) % headings.size]

    companion object {
        fun from(c: Context) = OrgStyle(
            todo = ContextCompat.getColor(c, R.color.org_todo),
            done = ContextCompat.getColor(c, R.color.org_done),
            dim = ContextCompat.getColor(c, R.color.org_dim),
            link = ContextCompat.getColor(c, R.color.org_link),
            timestamp = ContextCompat.getColor(c, R.color.org_timestamp),
            codeBackground = ContextCompat.getColor(c, R.color.org_code_bg),
            tag = ContextCompat.getColor(c, R.color.org_tag),
            headings = intArrayOf(
                ContextCompat.getColor(c, R.color.org_h1),
                ContextCompat.getColor(c, R.color.org_h2),
                ContextCompat.getColor(c, R.color.org_h3),
                ContextCompat.getColor(c, R.color.org_h4),
            ),
        )
    }
}

/**
 * Marks the spans the editor added itself. [value] tells apart two spans of the same class,
 * so the highlighter can see whether a span already in the text is still the right one.
 */
interface OrgSpan {
    val value: Int get() = 0
    /** Position among the spans of its line, in the order they were added. */
    var order: Int
    /** A new, equal span: one object can only be in one place of a text. */
    fun copy(): OrgSpan
}

class OrgColor(override val value: Int) : ForegroundColorSpan(value), OrgSpan {
    override var order = 0
    override fun copy() = OrgColor(value)
}
class OrgBackground(override val value: Int) : BackgroundColorSpan(value), OrgSpan {
    override var order = 0
    override fun copy() = OrgBackground(value)
}
class OrgStyleSpan(override val value: Int) : StyleSpan(value), OrgSpan {
    override var order = 0
    override fun copy() = OrgStyleSpan(value)
}
class OrgSize(private val size: Float) : RelativeSizeSpan(size), OrgSpan {
    override val value get() = size.toBits()
    override var order = 0
    override fun copy() = OrgSize(size)
}
class OrgStrike : StrikethroughSpan(), OrgSpan {
    override var order = 0
    override fun copy() = OrgStrike()
}
class OrgUnderline : UnderlineSpan(), OrgSpan {
    override var order = 0
    override fun copy() = OrgUnderline()
}
class OrgMono : TypefaceSpan("monospace"), OrgSpan {
    override var order = 0
    override fun copy() = OrgMono()
}

/** Shrinks text a bit and makes it bold; used for TODO keyword badges. */
class OrgBadge(override val value: Int) : MetricAffectingSpan(), OrgSpan {
    override var order = 0
    override fun copy() = OrgBadge(value)
    override fun updateDrawState(tp: TextPaint) = apply(tp)
    override fun updateMeasureState(tp: TextPaint) = apply(tp)
    private fun apply(tp: TextPaint) {
        tp.typeface = Typeface.create(tp.typeface, Typeface.BOLD)
        tp.color = value
        tp.textSize *= 0.85f
        tp.letterSpacing = 0.05f
    }
}

internal fun headingSize(level: Int) = when (level) {
    1 -> 1.3f
    2 -> 1.18f
    3 -> 1.08f
    else -> 1f
}

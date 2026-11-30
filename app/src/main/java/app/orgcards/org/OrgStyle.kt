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

/** Marker so the editor can remove only the spans it added itself. */
interface OrgSpan

class OrgColor(color: Int) : ForegroundColorSpan(color), OrgSpan
class OrgBackground(color: Int) : BackgroundColorSpan(color), OrgSpan
class OrgStyleSpan(style: Int) : StyleSpan(style), OrgSpan
class OrgSize(size: Float) : RelativeSizeSpan(size), OrgSpan
class OrgStrike : StrikethroughSpan(), OrgSpan
class OrgUnderline : UnderlineSpan(), OrgSpan
class OrgMono : TypefaceSpan("monospace"), OrgSpan

/** Shrinks text a bit and makes it bold; used for TODO keyword badges. */
class OrgBadge(private val color: Int) : MetricAffectingSpan(), OrgSpan {
    override fun updateDrawState(tp: TextPaint) = apply(tp)
    override fun updateMeasureState(tp: TextPaint) = apply(tp)
    private fun apply(tp: TextPaint) {
        tp.typeface = Typeface.create(tp.typeface, Typeface.BOLD)
        tp.color = color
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

package com.multiai.feature.chat.ui

import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.noties.markwon.Markwon
import io.noties.markwon.ext.latex.JLatexAsyncDrawableSpan
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkdownMathRenderingTest {
    @Test
    fun markwonCreatesLatexSpanAndSelectionRestoresOriginalDelimiter() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val markwon = Markwon.builder(context)
            .usePlugin(JLatexMathPlugin.create(48f) { it.inlinesEnabled(true) })
            .usePlugin(MarkwonInlineParserPlugin.create())
            .build()
        val source = "Before \\(x+1\\) after"
        val normalized = MarkdownMathSyntax.normalize(source)
        val view = TextView(context)
        markwon.setMarkdown(view, normalized.text)

        val rendered = view.text
        val spans = (rendered as? android.text.Spanned)
            ?.getSpans(0, rendered.length, JLatexAsyncDrawableSpan::class.java)
            .orEmpty()
        assertTrue("Expected Markwon to attach a real JLatexAsyncDrawableSpan", spans.isNotEmpty())

        val formulas = spans.map { span ->
            MarkdownMathSyntax.FormulaRange(
                rendered.getSpanStart(span),
                rendered.getSpanEnd(span),
                span.getDrawable().getDestination(),
            )
        }
        val restored = MarkdownMathSyntax.restoreSelection(
            rendered,
            0,
            rendered.length,
            formulas,
            normalized.tokens,
        )
        assertEquals(source, restored)
    }
}

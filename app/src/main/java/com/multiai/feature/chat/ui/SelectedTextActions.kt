package com.multiai.feature.chat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.Spanned
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.TextView
import com.multiai.core.common.security.SecretRedactor
import io.noties.markwon.ext.latex.JLatexAsyncDrawableSpan

private const val ASK_HERE = 9101
private const val ASK_NEW = 9102
private const val INSERT_COMPOSER = 9104

/** Keep Android's native Copy/Select all entries and replace only Copy's payload. */
internal class SelectedTextActions(
    private val view: TextView,
    private val tokens: () -> List<MarkdownMathSyntax.MathToken>,
    private val onAsk: (String, Boolean) -> Unit,
    private val onPaste: (String) -> Unit,
) : ActionMode.Callback {
    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        menu.add(0, ASK_HERE, 10, "Ask AI in this chat")
        menu.add(0, ASK_NEW, 11, "Ask AI in a new chat")
        menu.add(0, INSERT_COMPOSER, 12, "Insert into composer")
        return true
    }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
        menu.removeItem(android.R.id.shareText)
        return true
    }

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        val id = item.itemId
        if (id != android.R.id.copy && id != ASK_HERE && id != ASK_NEW && id != INSERT_COMPOSER) return false
        val text = view.text
        val start = minOf(view.selectionStart, view.selectionEnd)
        val end = maxOf(view.selectionStart, view.selectionEnd)
        if (start < 0 || end <= start || end > text.length) return false

        val spanned = text as? Spanned
        val formulas = spanned?.getSpans(0, text.length, JLatexAsyncDrawableSpan::class.java).orEmpty()
            .map { span ->
                MarkdownMathSyntax.FormulaRange(
                    spanned!!.getSpanStart(span),
                    spanned.getSpanEnd(span),
                    span.getDrawable().getDestination(),
                )
            }
        val selected = MarkdownMathSyntax.restoreSelection(text, start, end, formulas, tokens())
        mode.finish()
        when (id) {
            android.R.id.copy -> {
                val clipboard = view.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("selected message text", SecretRedactor.redact(selected)))
            }
            ASK_HERE, ASK_NEW -> if (selected.isNotBlank()) onAsk(selected, id == ASK_NEW)
            INSERT_COMPOSER -> if (selected.isNotBlank()) onPaste(selected)
        }
        return true
    }

    override fun onDestroyActionMode(mode: ActionMode) = Unit
}

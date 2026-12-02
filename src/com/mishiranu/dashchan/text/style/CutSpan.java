package com.mishiranu.dashchan.text.style;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.view.View;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.graphics.ColorScheme;
import com.mishiranu.dashchan.widget.CommentTextView;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.Arrays;
import java.util.Comparator;

/** A span over the full content. Only the text shown in the view is collapsed. */
public final class CutSpan {
	private final boolean block;
	private boolean expanded;

	public CutSpan(boolean block) {
		this.block = block;
	}

	public static CharSequence render(CharSequence source, Context interactiveContext) {
		if (!(source instanceof Spanned text)) return source;
		CutSpan[] cuts = text.getSpans(0, text.length(), CutSpan.class);
		if (cuts.length == 0) return source;

		Context context = interactiveContext != null ? interactiveContext : MainApplication.getInstance().getLocalizedContext();
		String expand = context.getString(R.string.aoba_expand_cut);
		String collapse = context.getString(R.string.aoba_collapse_cut);
		ColorScheme colors = interactiveContext != null ? ThemeEngine.getColorScheme(interactiveContext) : null;
		SpannableStringBuilder display = new SpannableStringBuilder(text);
		// Render nested cuts first so an enclosing collapsed cut also removes their controls.
		Arrays.sort(cuts, Comparator.comparingInt((CutSpan cut) -> text.getSpanStart(cut)).reversed());
		for (CutSpan cut : cuts) {
			int start = display.getSpanStart(cut);
			int end = display.getSpanEnd(cut);
			display.removeSpan(cut);
			if (start < 0 || start >= end || display.charAt(start) != '\u200b') continue;
			boolean expanded = colors != null && cut.expanded;
			String label = expanded ? collapse : expand;
			String replacement = expanded ? label + (cut.block ? "\n" : " ") : label;
			display.replace(start, expanded ? start + 1 : end, replacement);
			if (colors != null) {
				display.setSpan(new Toggle(cut, colors), start, start + label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
			}
		}
		return display;
	}

	public static final class Toggle extends ClickableSpan implements CommentTextView.ClickableSpan {
		private final CutSpan cut;
		private final ColorScheme colors;
		private boolean clicked;

		private Toggle(CutSpan cut, ColorScheme colors) {
			this.cut = cut;
			this.colors = colors;
		}

		public void toggle() {
			cut.expanded = !cut.expanded;
		}

		@Override
		public void onClick(View widget) {
			if (widget instanceof CommentTextView comment) comment.toggleCut(this);
		}

		@Override
		public void updateDrawState(TextPaint paint) {
			if (paint.getColor() != Color.TRANSPARENT) {
				paint.setColor(colors.linkColor);
				paint.setUnderlineText(true);
				if (clicked) paint.bgColor = colors.clickedColor;
			}
		}

		@Override
		public void setClicked(boolean clicked) {
			this.clicked = clicked;
		}
	}
}

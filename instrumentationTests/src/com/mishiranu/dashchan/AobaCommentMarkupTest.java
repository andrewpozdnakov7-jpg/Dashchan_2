package com.mishiranu.dashchan;

import android.content.Context;
import android.text.Spanned;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import chan.content.Chan;
import com.mishiranu.dashchan.text.HtmlParser;
import com.mishiranu.dashchan.text.style.CutSpan;
import com.mishiranu.dashchan.text.style.HorizontalRuleSpan;
import com.mishiranu.dashchan.text.style.MonospaceSpan;
import com.mishiranu.dashchan.widget.CommentTextView;
import com.mishiranu.dashchan.widget.ThemeEngine;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class AobaCommentMarkupTest {
	private static Spanned parse(String html) {
		Chan chan = Chan.get("aoba");
		assertEquals("aoba", chan.name);
		return (Spanned) HtmlParser.spanify(html, chan.markup.getMarkup(), null, null, null);
	}

	@Test public void inlineCodeKeepsAdjacentTextOnTheSameLine() {
		Spanned post = parse("left <pre class=\\\"inline-pp prettyprint\\\">code</pre> right"
				+ "<hr />next<pre class=\"prettyprint\">one\ntwo</pre>");
		assertTrue(post.toString().startsWith("left code right\n"));
		assertTrue(post.toString().contains("\n\u200b\nnext"));
		assertTrue(post.toString().contains("one\ntwo"));
		assertEquals(2, post.getSpans(0, post.length(), MonospaceSpan.class).length);
		assertEquals(1, post.getSpans(0, post.length(), HorizontalRuleSpan.class).length);
	}

	@Test public void collapseRemovesNestedControlsAndKeepsInlineSpacing() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Context context = ThemeEngine.attach(InstrumentationRegistry.getInstrumentation().getTargetContext());
			Spanned source = parse("<div class=\"cutspoiler\"><span>Site label</span><span>"
					+ "Outer <span class=\"cutspoiler\"><span>Site label</span><span>Nested</span></span>"
					+ "</span></div>left <span class=\"cutspoiler\"><span>Site label</span><span>Inline</span>"
					+ "</span> right");
			String expand = context.getString(R.string.aoba_expand_cut);
			CommentTextView view = new CommentTextView(context, null);
			view.setSubjectAndComment(null, source);
			assertTrue(view.getText().toString().contains("left " + expand + " right"));
			assertFalse(view.getText().toString().contains("Outer"));
			assertFalse(view.getText().toString().contains("Site label"));
			assertEquals(2, toggles(view).length);

			firstToggle(view).onClick(view);
			assertTrue(view.getText().toString().contains("Outer"));
			assertFalse(view.getText().toString().contains("Nested"));
			assertEquals(3, toggles(view).length);

			firstToggle(view).onClick(view);
			assertFalse(view.getText().toString().contains("Outer"));
			assertEquals(2, toggles(view).length);
			assertTrue(source.toString().contains("Nested"));
		});
	}

	private static CutSpan.Toggle[] toggles(CommentTextView view) {
		Spanned display = (Spanned) view.getText();
		return display.getSpans(0, display.length(), CutSpan.Toggle.class);
	}

	private static CutSpan.Toggle firstToggle(CommentTextView view) {
		Spanned display = (Spanned) view.getText();
		CutSpan.Toggle[] toggles = toggles(view);
		CutSpan.Toggle first = toggles[0];
		for (CutSpan.Toggle toggle : toggles) {
			if (display.getSpanStart(toggle) < display.getSpanStart(first)) first = toggle;
		}
		return first;
	}
}

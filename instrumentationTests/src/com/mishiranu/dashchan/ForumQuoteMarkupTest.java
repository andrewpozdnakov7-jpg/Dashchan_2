package com.mishiranu.dashchan;

import android.content.Context;
import android.graphics.Color;
import android.text.Spanned;
import android.text.TextPaint;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import chan.content.Chan;
import com.mishiranu.dashchan.graphics.ColorScheme;
import com.mishiranu.dashchan.text.HtmlParser;
import com.mishiranu.dashchan.text.style.LinkSpan;
import com.mishiranu.dashchan.text.style.QuoteSpan;
import com.mishiranu.dashchan.util.OpaqueColors;
import com.mishiranu.dashchan.widget.ThemeEngine;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class ForumQuoteMarkupTest {
	private static Spanned parse(String name, String html) {
		Chan chan = Chan.get(name);
		assertEquals(name, chan.name);
		return (Spanned) HtmlParser.spanify(html, chan.markup.getMarkup(), null, null, null);
	}

	private static int drawColor(QuoteSpan span, ColorScheme scheme) {
		TextPaint paint = new TextPaint();
		paint.setColor(Color.BLACK);
		span.applyColorScheme(scheme);
		span.updateDrawState(paint);
		return paint.getColor();
	}

	private static ColorScheme colors(int background) {
		Context context = ThemeEngine.attach(InstrumentationRegistry.getInstrumentation().getTargetContext());
		return new ColorScheme(context, ThemeEngine.getTheme(context), background, Color.BLUE);
	}

	@Test public void aobaKeepsNestedQuoteColorAndLinks() {
		Spanned text = parse("aoba", "<span class='unkfunc'>&gt; first</span><br>"
				+ "<span class='unkfunc unkfunc2'>&gt;&gt; second</span><br>"
				+ "<span class='quote'>&gt;&gt; third</span><br>"
				+ "<a href='/d/res/2.html#42'>&gt;&gt;42</a>");
		QuoteSpan[] quotes = text.getSpans(0, text.length(), QuoteSpan.class);
		assertEquals(3, quotes.length);
		assertEquals(1, text.getSpans(0, text.length(), LinkSpan.class).length);
		ColorScheme dark = colors(0xff141414);
		assertEquals(dark.quoteColor, drawColor(quotes[0], dark));
		assertEquals(0xff18a952, drawColor(quotes[1], dark));
		assertEquals(0xff18a952, drawColor(quotes[2], dark));
		verifyContrast(quotes[1]);
	}

	@Test public void anchorchanUsesRedOnlyForReverseQuoteBlocks() {
		Spanned text = parse("anchorchan", "<blockquote>&gt; ordinary</blockquote>"
				+ "<blockquote>&lt; reverse <b>text</b></blockquote>"
				+ "<pre>&lt; code</pre><p>a &lt; b</p>");
		QuoteSpan[] quotes = text.getSpans(0, text.length(), QuoteSpan.class);
		assertEquals(2, quotes.length);
		ColorScheme light = colors(Color.WHITE);
		assertEquals(light.quoteColor, drawColor(quotes[0], light));
		assertEquals(0xffc62828, drawColor(quotes[1], light));
		assertNotEquals(drawColor(quotes[0], light), drawColor(quotes[1], light));
		verifyContrast(quotes[1]);
	}

	private static void verifyContrast(QuoteSpan quote) {
		for (int background : new int[] {Color.WHITE, Color.BLACK, 0xff666666, 0xff777777, 0xffe4eafe, 0xff3d214d}) {
			assertTrue(OpaqueColors.contrast(drawColor(quote, colors(background)), background) >= 4.5);
		}
	}
}

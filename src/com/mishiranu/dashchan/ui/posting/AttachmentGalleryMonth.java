package com.mishiranu.dashchan.ui.posting;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import com.mishiranu.dashchan.content.FontManager;
import com.mishiranu.dashchan.util.InterfaceMotion;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Right-anchored date: the same year stays still and the background follows the text width. */
final class AttachmentGalleryMonth extends View {
	private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Locale locale;
	private final Calendar calendar;
	private final SimpleDateFormat months, years;
	private final boolean yearFirst;
	private final int pad, space, slide, textHeight;
	private record Label(String month, String year, float mw, float yw) {}
	private Label old, current;
	private int key = Integer.MIN_VALUE, sign = 1;
	private float phase = 1, fromWidth;
	private ValueAnimator shift;
	private long lastSeconds = Long.MIN_VALUE;
	private String spoken;

	AttachmentGalleryMonth(Context c, int background, int foreground) {
		super(c);
		locale = c.getResources().getConfiguration().getLocales().get(0);
		calendar = Calendar.getInstance(locale);
		months = new SimpleDateFormat("LLLL", locale); years = new SimpleDateFormat("y", locale);
		String pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMM");
		yearFirst = pattern.indexOf('y') >= 0 && pattern.indexOf('y') < Math.max(pattern.indexOf('M'), pattern.indexOf('L'));
		pad = dp(10); space = dp(4); slide = dp(12);
		fill.setColor(background); ink.setColor(foreground);
		Typeface face = FontManager.resolveTypeface(c, true);
		if (face != null) ink.setTypeface(face);
		ink.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14, c.getResources().getDisplayMetrics()));
		Paint.FontMetrics fm = ink.getFontMetrics();
		textHeight = (int)Math.ceil(fm.descent - fm.ascent);
		setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
	}
	private int dp(int n) { return AttachmentGalleryAlbums.dp(getContext(), n); }
	private static boolean motion() { return InterfaceMotion.isEnabled() && InterfaceMotion.duration(150) > 0; }
	private float width(Label x) { return 2*pad + x.mw + space + x.yw; }
	private float shownWidth() { return current == null ? 0 : fromWidth + (width(current)-fromWidth)*phase; }
	String setDate(long sec, int direction, boolean animateChange) {
		if (sec == lastSeconds && current != null) return spoken;
		lastSeconds = sec; calendar.setTimeInMillis(sec * 1000L);
		int k = calendar.get(Calendar.YEAR)*12 + calendar.get(Calendar.MONTH);
		if (key == k && current != null) return spoken;
		key = k;
		Date day = calendar.getTime();
		String m = months.format(day), y = years.format(day);
		if (!m.isEmpty()) {
			int n = m.offsetByCodePoints(0,1);
			m = m.substring(0,n).toUpperCase(locale) + m.substring(n);
		}
		spoken = yearFirst ? y + " " + m : m + " " + y;
		fromWidth = shownWidth();
		boolean animate = current != null && animateChange && motion();
		// Replace an in-flight transition; never queue intermediate months during a fling.
		Label outgoing = old != null && phase < .5f ? old : current;
		stopShift();
		current = new Label(m, y, ink.measureText(m), ink.measureText(y));
		old = animate ? outgoing : null;
		sign = direction < 0 ? -1 : 1;
		phase = animate ? 0f : 1f;
		if (animate) {
			shift = ValueAnimator.ofFloat(0f, 1f);
			shift.setDuration(150); shift.setInterpolator(InterfaceMotion.STANDARD);
			shift.addUpdateListener(a -> { phase = (float)a.getAnimatedValue(); invalidate(); });
			shift.start();
		}
		invalidate(); return spoken;
	}
	void clear() {
		stopShift(); old = null; current = null; key = Integer.MIN_VALUE; lastSeconds = Long.MIN_VALUE;
		phase = 1; spoken = null; invalidate();
	}
	private void stopShift() {
		if (shift != null) { shift.cancel(); shift.removeAllUpdateListeners(); shift = null; }
	}
	@Override protected void onMeasure(int w, int h) {
		setMeasuredDimension(MeasureSpec.getSize(w), resolveSize(Math.max(dp(35), textHeight+dp(8)), h));
	}
	@Override protected void onSizeChanged(int w, int h, int ow, int oh) { setPivotX(w); setPivotY(h/2f); }
	private void word(Canvas c, String text, float x, float base, float opacity) {
		ink.setAlpha(Math.round(255*opacity)); c.drawText(text,x,base,ink);
	}
	@Override protected void onDraw(Canvas c) {
		if (current == null) return;
		float right = getWidth(), h = getHeight(), left = Math.max(0, right-shownWidth());
		c.drawRoundRect(left,0,right,h,h/2,h/2,fill);
		float base = (h-ink.ascent()-ink.descent())/2f;
		// Keep the shared year anchored; only the month slot scrolls in this case.
		float yr = yearFirst ? left+pad : right-pad-current.yw;
		float monthRight = yearFirst ? right-pad : yr-space;
		boolean sameYear = old != null && old.year.equals(current.year);
		int save=c.save(); c.clipRect(left+pad,0,right-pad,h);
		if (old != null && phase < 1f) {
			float prevYearX = yearFirst ? left+pad : right-pad-old.yw;
			float prevMonthRight = yearFirst ? right-pad : prevYearX-space;
			word(c,old.month,prevMonthRight-old.mw,base-sign*slide*phase,1-phase);
			if (!sameYear) word(c,old.year,prevYearX,base-sign*slide*phase,1-phase);
		}
		word(c,current.month,monthRight-current.mw,base+sign*slide*(1-phase),phase);
		word(c,current.year,yr,sameYear ? base : base+sign*slide*(1-phase),sameYear ? 1f : phase);
		c.restoreToCount(save);
	}
}

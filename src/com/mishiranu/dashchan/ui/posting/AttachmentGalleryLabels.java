package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.FontManager;
import com.mishiranu.dashchan.util.ViewUtils;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Decorative metadata. The image and selection ring keep their original hit targets. */
final class AttachmentGalleryLabels extends ViewGroup {
	private final TextView time, size;
	private final int inset, gap;
	private boolean stack;

	static final class Sizes {
		private static final int[] UNITS = {R.string.attachment_gallery_bytes, R.string.attachment_gallery_kb,
				R.string.attachment_gallery_mb, R.string.attachment_gallery_gb, R.string.attachment_gallery_tb};
		private final Context context;
		private final NumberFormat integer, decimal;
		Sizes(Context context) {
			this.context = context;
			Locale locale = context.getResources().getConfiguration().getLocales().get(0);
			integer = NumberFormat.getIntegerInstance(locale);
			decimal = NumberFormat.getNumberInstance(locale);
			integer.setGroupingUsed(false); decimal.setGroupingUsed(false);
			decimal.setMinimumFractionDigits(0); decimal.setMaximumFractionDigits(1);
		}
		String format(long bytes) {
			if (bytes <= 0) return null;
			double n = bytes;
			int u = 0;
			while (u < UNITS.length - 1 && (n >= 1000 || u > 0 && n >= (u == 1 ? 999.5 : 999.95))) {
				n /= 1000; u++;
			}
			return context.getString(UNITS[u], (u < 2 ? integer : decimal).format(n));
		}
	}

	AttachmentGalleryLabels(Context c) {
		super(c);
		inset = dp(4); gap = dp(2);
		setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		time = badge(c); size = badge(c); addView(time); addView(size);
	}
	private int dp(int n) { return AttachmentGalleryAlbums.dp(getContext(), n); }
	private TextView badge(Context c) {
		TextView t = new TextView(c);
		t.setGravity(Gravity.CENTER); t.setPadding(dp(4), dp(2), dp(4), dp(2));
		t.setTextColor(Color.WHITE); t.setIncludeFontPadding(false); t.setSingleLine();
		t.setEllipsize(TextUtils.TruncateAt.END); t.setFontFeatureSettings("tnum");
		t.setTypeface(FontManager.resolveTypeface(c, true));
		ViewUtils.setTextSizeScaled(t, 12);
		t.setBackground(AttachmentGalleryAlbums.shape(c, 0xbd0f1419, 4));
		t.setFocusable(false); t.setClickable(false);
		return t;
	}
	static List<String> describe(String action, String time, String size) {
		List<String> bits = new ArrayList<>(3);
		bits.add(action); if (time != null) bits.add(time); if (size != null) bits.add(size);
		return bits;
	}
	void bind(String clock, String weight) {
		set(time, clock); set(size, weight);
		setVisibility(clock != null || weight != null ? VISIBLE : GONE);
	}
	private static void set(TextView t, String value) {
		t.setText(value); t.setVisibility(value != null ? VISIBLE : GONE);
	}
	@Override protected void onMeasure(int widthSpec, int heightSpec) {
		int w = MeasureSpec.getSize(widthSpec), max = Math.max(0, w - 2*inset);
		int mode = MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST);
		int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
		if (time.getVisibility() != GONE) time.measure(mode, free);
		if (size.getVisibility() != GONE) size.measure(mode, free);
		int a = time.getVisibility() == GONE ? 0 : time.getMeasuredHeight();
		int b = size.getVisibility() == GONE ? 0 : size.getMeasuredHeight();
		stack = a > 0 && b > 0 && time.getMeasuredWidth() + size.getMeasuredWidth() + gap > max;
		setMeasuredDimension(w, resolveSize(inset + (stack ? a + gap + b : Math.max(a, b)), heightSpec));
	}
	@Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
		int y = b-t-inset, end = r-l-inset;
		if (size.getVisibility() != GONE) size.layout(end-size.getMeasuredWidth(), y-size.getMeasuredHeight(), end, y);
		if (stack) y -= size.getMeasuredHeight() + gap;
		if (time.getVisibility() != GONE) time.layout(inset, y-time.getMeasuredHeight(), inset+time.getMeasuredWidth(), y);
	}
}

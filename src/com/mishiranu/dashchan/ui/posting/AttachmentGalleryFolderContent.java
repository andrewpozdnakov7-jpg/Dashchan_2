package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.FontManager;
import com.mishiranu.dashchan.util.OpaqueColors;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.text.NumberFormat;

/** Measures the labels before allocating the remaining square tile to the cover. */
final class AttachmentGalleryFolderContent extends ViewGroup {
	private final View folder;
	final ImageView preview;
	private final TextView title;
	private final TextView count;
	private final int gap;
	private final int minimumFolderHeight;
	private final int maximumFolderHeight;
	private final int minimumPreviewHeight;
	private final int maximumFrame;
	private int previewTopInset;
	private String fullCount = "";
	private int numericCount;

	AttachmentGalleryFolderContent(Context context, ThemeEngine.Theme theme) {
		super(context);
		setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		setPadding(dp(6), dp(4), dp(6), dp(5));
		gap = dp(2);
		minimumFolderHeight = dp(14);
		maximumFolderHeight = dp(72);
		minimumPreviewHeight = dp(32);
		maximumFrame = dp(4);
		var contrastPolicy = OpaqueColors.Policy.INTERFACE_COMPATIBILITY;
		int window = OpaqueColors.over(theme.window, theme.base == ThemeEngine.Theme.Base.DARK
				? Color.BLACK : Color.WHITE);
		int card = OpaqueColors.over(theme.card, window);
		int accent = OpaqueColors.over(theme.accent, card);
		int surface = OpaqueColors.blend(card, accent, .10f);
		int ink = OpaqueColors.readable(theme.post, surface, 4.5, contrastPolicy);
		int secondary = OpaqueColors.readable(OpaqueColors.blend(surface, ink, .72f), surface, 4.5, contrastPolicy);
		int glyph = OpaqueColors.readable(accent, surface, 3, contrastPolicy);
		setBackground(rounded(surface));

		folder = new View(context);
		var silhouette = context.getDrawable(R.drawable.ic_attach_gallery_folder).mutate();
		silhouette.setTint(glyph);
		folder.setBackground(silhouette);
		addView(folder);
		preview = new ImageView(context);
		preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
		preview.setBackground(rounded(glyph));
		preview.setClipToOutline(true);
		addView(preview);
		title = createLabel(context, 14, ink, true);
		count = createLabel(context, 12, secondary, false);
		count.setMaxLines(1);
		addView(title);
		addView(count);
	}

	private static TextView createLabel(Context context, int sizeSp, int color, boolean medium) {
		TextView label = new TextView(context);
		label.setGravity(Gravity.START | Gravity.TOP);
		label.setIncludeFontPadding(false);
		label.setTextColor(color);
		label.setTypeface(FontManager.resolveTypeface(context, medium));
		label.setEllipsize(TextUtils.TruncateAt.END);
		ViewUtils.setTextSizeScaled(label, sizeSp);
		return label;
	}

	void setLabels(String name, String summary, int number) {
		title.setText(name);
		fullCount = summary;
		numericCount = number;
		requestLayout();
	}

	boolean hasRoomForPreview() {
		return folder.getHeight() >= minimumPreviewHeight && preview.getWidth() > 0;
	}

	@Override protected void onMeasure(int widthSpec, int heightSpec) {
		int width = MeasureSpec.getSize(widthSpec);
		int height = MeasureSpec.getSize(heightSpec);
		int innerWidth = Math.max(0, width - getPaddingLeft() - getPaddingRight());
		int innerHeight = Math.max(0, height - getPaddingTop() - getPaddingBottom());
		int labelWidth = exactly(innerWidth);
		String summary = fullCount;
		if (count.getPaint().measureText(summary) > innerWidth) {
			var locale = getResources().getConfiguration().getLocales().get(0);
			summary = NumberFormat.getIntegerInstance(locale).format(numericCount);
		}
		if (!TextUtils.equals(count.getText(), summary)) count.setText(summary);
		count.measure(labelWidth, MeasureSpec.makeMeasureSpec(innerHeight, MeasureSpec.AT_MOST));
		int textSpace = Math.max(0, innerHeight - count.getMeasuredHeight() - gap);
		int titleSpace = Math.max(0, textSpace - minimumFolderHeight - gap);
		int lines = Math.max(1, Math.min(3, titleSpace / Math.max(1, title.getLineHeight())));
		if (title.getMaxLines() != lines) title.setMaxLines(lines);
		title.measure(labelWidth, MeasureSpec.makeMeasureSpec(textSpace, MeasureSpec.AT_MOST));

		// Fit the 32 x 24 vector into the space left by the two labels, without stretching it.
		int available = Math.max(0, textSpace - title.getMeasuredHeight() - gap);
		int folderHeight = Math.min(Math.min(maximumFolderHeight, available), innerWidth * 3 / 4);
		int folderWidth = Math.round(folderHeight * 4f / 3);
		folder.measure(exactly(folderWidth), exactly(folderHeight));
		if (folderHeight >= minimumPreviewHeight) {
			// ic_attach_gallery_folder body spans x = 2..30 and y = 7..22.
			// Keep the original proportional inset on small covers and cap it at 4 dp.
			int frame = Math.min(maximumFrame, Math.round(folderHeight * 2f / 24));
			int sideInset = Math.round(folderWidth * 2f / 32) + frame;
			previewTopInset = Math.round(folderHeight * 7f / 24) + frame;
			int previewBottom = Math.round(folderHeight * 22f / 24) - frame;
			preview.measure(exactly(folderWidth - 2 * sideInset), exactly(previewBottom - previewTopInset));
		} else {
			previewTopInset = 0;
			preview.measure(exactly(0), exactly(0));
		}
		setMeasuredDimension(width, height);
	}

	@Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
		int textLeft = getPaddingLeft();
		int textRight = getWidth() - getPaddingRight();
		int countBottom = getHeight() - getPaddingBottom();
		int countTop = countBottom - count.getMeasuredHeight();
		int titleBottom = countTop - gap;
		int titleTop = titleBottom - title.getMeasuredHeight();
		count.layout(textLeft, countTop, textRight, countBottom);
		title.layout(textLeft, titleTop, textRight, titleBottom);
		int folderWidth = folder.getMeasuredWidth();
		int folderHeight = folder.getMeasuredHeight();
		int folderLeft = (getWidth() - folderWidth) / 2;
		int folderTop = getPaddingTop() + Math.max(0, (titleTop - gap - getPaddingTop() - folderHeight) / 2);
		folder.layout(folderLeft, folderTop, folderLeft + folderWidth, folderTop + folderHeight);
		int previewWidth = preview.getMeasuredWidth();
		int previewLeft = folderLeft + (folderWidth - previewWidth) / 2;
		int previewTop = folderTop + previewTopInset;
		preview.layout(previewLeft, previewTop, previewLeft + previewWidth, previewTop + preview.getMeasuredHeight());
	}

	private GradientDrawable rounded(int color) {
		GradientDrawable background = new GradientDrawable();
		background.setColor(color);
		background.setCornerRadius(dp(2));
		return background;
	}

	private static int exactly(int px) { return MeasureSpec.makeMeasureSpec(px, MeasureSpec.EXACTLY); }
	private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}

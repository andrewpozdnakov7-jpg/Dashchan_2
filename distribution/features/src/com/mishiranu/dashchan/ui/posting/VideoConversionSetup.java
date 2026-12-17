package com.mishiranu.dashchan.ui.posting;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.FontManager;
import com.mishiranu.dashchan.content.security.AppSecurity;
import com.mishiranu.dashchan.media.compression.CompressionSettings;
import com.mishiranu.dashchan.media.compression.CompressionSettings.Format;
import com.mishiranu.dashchan.media.compression.HardwareVideoCodecs;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.AppearanceTypography;
import com.mishiranu.dashchan.widget.CarryLayout;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.ArrayList;
import java.util.Collection;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Content-sized options only. The caller owns the attachment, job and lifecycle observation. */
public final class VideoConversionSetup {
	private VideoConversionSetup() {}
	public static Context materialContext(Context host) {
		return new ContextThemeWrapper(host, ThemeEngine.getTheme(host).base == ThemeEngine.Theme.Base.LIGHT
				? R.style.Theme_Slooop_StartupNotice_Light : R.style.Theme_Slooop_StartupNotice_Dark);
	}
	private static int dp(Context context, float value) { return Math.round(value * ResourceUtils.obtainDensity(context)); }
	private static TextView text(Context context, int sp, int color) {
		TextView text = new TextView(context); text.setTextSize(sp); text.setTextColor(color);
		FontManager.applyTypeface(text); return text;
	}
	private static ColorStateList enabledColors(int enabled, int disabled) {
		return new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}}, new int[] {disabled, enabled});
	}
	private static int lightButtonColor(int primary) {
		if (ColorUtils.calculateContrast(Color.WHITE, primary) >= 4.5) return primary;
		// Local tone adjustment of the active accent, never a fixed color for other themes.
		for (int step = 1; step <= 20; step++) {
			int toned = ColorUtils.blendARGB(primary, Color.BLACK, step / 20f);
			if (ColorUtils.calculateContrast(Color.WHITE, toned) >= 4.5) return toned;
		}
		return Color.BLACK;
	}
	public static Panel create(Context host, AttachmentHolder holder, Supplier<VideoSizeSummary> summary,
			Collection<String> allowed, Consumer<Format> convert) {
		ThemeEngine.Theme theme = ThemeEngine.getTheme(host);
		AppearanceColors colors = AppearanceColors.standardInterface(theme.base == ThemeEngine.Theme.Base.DARK,
				theme.window, theme.accent, ResourceUtils.getColor(host, android.R.attr.textColorPrimary),
				ResourceUtils.getColor(host, R.attr.colorTextError));
		return new Panel(materialContext(host), holder, summary, allowed, convert, colors, theme.base == ThemeEngine.Theme.Base.DARK);
	}

	public static final class Panel extends BottomSheetDialog {
		private final Supplier<VideoSizeSummary> summary;
		private final VideoFileSummary fileSummary;
		private final VideoConversionActions actions;
		private final TextView formatMessage;
		private static final String STATE_FORMAT = "slooop.video.format";
		private AlertDialog picker;
		private final ArrayList<Format> formats = new ArrayList<>();
		private final boolean webmEncoder;
		private Format format;
		private boolean conversionRequested;
		private final VideoSheetMotion motion;
		private Panel(Context context, AttachmentHolder holder, Supplier<VideoSizeSummary> summary,
				Collection<String> allowed, Consumer<Format> convert,
				AppearanceColors colors, boolean dark) {
			super(context); this.summary = summary;
			for (Format option : Format.values()) if (option.allowed(allowed)) formats.add(option);
			format = holder.videoOutputFormat != null ? Format.parse(holder.videoOutputFormat) : null;
			if (!formats.contains(format)) format = CompressionSettings.preferredFormat(allowed);
			String webmCodec = CompressionSettings.webmCodec();
			webmEncoder = !"vp9".equals(webmCodec) && !HardwareVideoCodecs.find("video/x-vnd.on2.vp8", true, false).isEmpty()
					|| !"vp8".equals(webmCodec) && !HardwareVideoCodecs.find("video/x-vnd.on2.vp9", true, false).isEmpty();
			AppSecurity.protectDialog(this);
			setTitle(R.string.slooop_video_options_title);
			setCanceledOnTouchOutside(true);
			int primary = dark ? colors.primary : lightButtonColor(colors.primary);
			int onPrimary = dark ? colors.onPrimary : Color.WHITE;
			LinearLayout content = new LinearLayout(context); content.setOrientation(LinearLayout.VERTICAL);
			content.setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 12));
			View handle = new View(context); GradientDrawable handleShape = new GradientDrawable();
			handleShape.setColor(colors.onSurfaceVariant); handleShape.setCornerRadius(dp(context, 2)); handle.setBackground(handleShape);
			handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(context, 32), dp(context, 4));
			handleParams.gravity = Gravity.CENTER_HORIZONTAL; content.addView(handle, handleParams);
			LinearLayout header = new LinearLayout(context);
			header.setGravity(Gravity.CENTER_VERTICAL);
			TextView title = text(context, 20, colors.onSurface);
			title.setText(R.string.slooop_video_options_title);
			title.setTypeface(FontManager.resolveTypeface(context, true));
			title.setAccessibilityHeading(true);
			header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
			ImageButton close = new ImageButton(context);
			close.setImageResource(R.drawable.ic_close);
			close.setImageTintList(ColorStateList.valueOf(colors.onSurfaceVariant));
			close.setContentDescription(context.getString(R.string.slooop_video_options_close));
			GradientDrawable circle = new GradientDrawable();
			circle.setShape(GradientDrawable.OVAL);
			circle.setColor(colors.surface);
			close.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.ripple), null, circle));
			close.setOnClickListener(v -> cancel());
			header.addView(close, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
			content.addView(header, new LinearLayout.LayoutParams(-1, -2));
			LinearLayout file = new LinearLayout(context); file.setGravity(Gravity.CENTER_VERTICAL);
			file.setMinimumHeight(dp(context, 48));
			ImageView preview = new ImageView(context); preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
			preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			Drawable original = holder.imageView.getDrawable();
			if (original != null && original.getConstantState() != null) {
				preview.setImageDrawable(original.getConstantState().newDrawable(context.getResources()).mutate());
			}
			GradientDrawable previewShape = new GradientDrawable(); previewShape.setColor(colors.surface);
			previewShape.setCornerRadius(dp(context, 2)); preview.setBackground(previewShape); preview.setClipToOutline(true);
			file.addView(preview, new LinearLayout.LayoutParams(dp(context, 56), dp(context, 40)));
			fileSummary = new VideoFileSummary(context, colors, holder.hash, holder.name, holder.videoSourceMime, summary);
			LinearLayout.LayoutParams namesParams = new LinearLayout.LayoutParams(0, -2, 1);
			namesParams.setMarginStart(dp(context, 12)); file.addView(fileSummary, namesParams);
			LinearLayout.LayoutParams fileParams = new LinearLayout.LayoutParams(-1, -2);
			fileParams.topMargin = dp(context, 4); content.addView(file, fileParams);
			CarryLayout checks = new CarryLayout(context); checks.setMinimumHeight(dp(context, 48)); checks.setHorizontalSpacing(dp(context, 12));
			MaterialCheckBox unique = checkbox(context, R.string.unique_hash, holder.optionUniqueHash, colors, primary, onPrimary);
			MaterialCheckBox removeName = checkbox(context, R.string.remove_file_name, holder.optionRemoveFileName, colors, primary, onPrimary);
			unique.setOnCheckedChangeListener((button, checked) -> {
				if (summary.get() != null) holder.optionUniqueHash = checked; else dismiss();
			});
			removeName.setOnCheckedChangeListener((button, checked) -> {
				if (summary.get() != null) holder.optionRemoveFileName = checked; else dismiss();
			});
			checks.addView(unique, new ViewGroup.LayoutParams(-2, -2));
			checks.addView(removeName, new ViewGroup.LayoutParams(-2, -2));
			LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(-1, -2);
			checkParams.topMargin = dp(context, 4); content.addView(checks, checkParams);
			formatMessage = text(context, 14, colors.error);
			formatMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
			content.addView(formatMessage, new LinearLayout.LayoutParams(-1, -2));
			actions = new VideoConversionActions(context, colors, formats.size() > 1);
			actions.format.setOnClickListener(v -> showFormats());
			actions.start.setOnClickListener(v -> {
				if (motionClosing() || !isShowing()) return;
				VideoSizeSummary current = summary.get();
				if (!conversionRequested && current != null && current.convertible && !current.busy && formatAvailable()) {
					conversionRequested = true;
					actions.start.setEnabled(false);
					actions.format.setEnabled(false);
					// Queue the guarded request once, even if Android tears down the window during exit.
					Format selected = format;
					closeForConversion();
					convert.accept(selected);
				} else refresh();
			});
			LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
			actionParams.topMargin = dp(context, 8);
			content.addView(actions, actionParams);
			NestedScrollView scroll = new NestedScrollView(context); scroll.setFillViewport(false); scroll.addView(content);
			setContentView(scroll);
			motion = new VideoSheetMotion(this);
			getBehavior().setFitToContents(true); getBehavior().setSkipCollapsed(true);
			getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
			setOnShowListener(ignored -> {
				View sheet = findViewById(com.google.android.material.R.id.design_bottom_sheet);
				if (sheet != null) {
					GradientDrawable shape = new GradientDrawable(); shape.setColor(colors.surface);
					float radius = dp(context, 28); shape.setCornerRadii(new float[] {radius, radius, radius, radius, 0, 0, 0, 0});
					sheet.setBackground(shape); sheet.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
				}
			});
			refresh();
		}

		@Override public void onAttachedToWindow() {
			super.onAttachedToWindow();
			motion.attach();
		}

		@Override public void onDetachedFromWindow() {
			motion.detach();
			super.onDetachedFromWindow();
		}

		private boolean motionClosing() { return motion != null && motion.closing(); }

		@Override public boolean dispatchTouchEvent(MotionEvent event) {
			return motionClosing() || super.dispatchTouchEvent(event);
		}

		@Override public void cancel() {
			if (motion == null) super.cancel();
			else motion.close(() -> super.cancel());
		}

		private void closeForConversion() { motion.close(() -> super.dismiss()); }

		private void showFormats() {
			if (motionClosing() || (picker != null && picker.isShowing()) || !actions.format.isEnabled()) return;
			CharSequence[] labels = formats.stream().map(Panel::formatLabel).toArray(CharSequence[]::new);
			picker = MotionDialogBuilder.standard(getContext()).setTitle(R.string.compression_format)
					.setSingleChoiceItems(labels, formats.indexOf(format), (dialog, position) -> {
						dialog.dismiss();
						if (isShowing() && !conversionRequested && actions.format.isEnabled()) {
							format = formats.get(position);
							refresh();
						}
					}).setNegativeButton(android.R.string.cancel, null).create();
			AppSecurity.protectDialog(picker);
			picker.show();
		}

		@Override protected void onStop() {
			if (picker != null) { picker.dismiss(); picker = null; }
			super.onStop();
		}

		@Override public Bundle onSaveInstanceState() {
			Bundle state = super.onSaveInstanceState();
			if (format != null) state.putString(STATE_FORMAT, format.extension);
			return state;
		}

		@Override public void onRestoreInstanceState(Bundle state) {
			super.onRestoreInstanceState(state);
			String value = state.getString(STATE_FORMAT);
			for (Format option : formats) if (option.extension.equals(value)) format = option;
			refresh();
		}

		public void refresh() {
			if (motionClosing()) return;
			VideoSizeSummary current = summary.get();
			if (current == null) {
				actions.bind(null, false, false);
				if (isShowing()) dismiss();
				return;
			}
			fileSummary.bind(current);
			boolean ready = !conversionRequested && !current.busy;
			actions.bind(format != null ? formatLabel(format) : null,
					ready && current.convertible && formatAvailable(), ready);
			formatMessage.setVisibility(formatAvailable() ? View.GONE : View.VISIBLE);
			if (!formatAvailable()) formatMessage.setText(format != null
					? R.string.compression_no_encoder : R.string.slooop_video_no_format);
		}
		private static String formatLabel(Format format) { return format == Format.WEBM ? "WebM" : "MP4"; }
		private boolean formatAvailable() { return format != null && (format != Format.WEBM || webmEncoder); }
	}

	private static MaterialCheckBox checkbox(Context context, int label, boolean checked,
			AppearanceColors colors, int primary, int onPrimary) {
		// This local control never registers the settings-row styler which fills checked labels.
		MaterialCheckBox box = new MaterialCheckBox(context); box.setText(label); box.setChecked(checked);
		FontManager.applyTypeface(box); box.setTextSize(14); box.setTextColor(enabledColors(colors.onSurface, colors.disabledContent));
		box.setSingleLine(false); box.setEllipsize(null);
		box.setUseMaterialThemeColors(false);
		box.setButtonTintList(new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {android.R.attr.state_checked}, {}},
				new int[] {colors.disabledContent, primary, colors.outline}));
		box.setButtonIconTintList(enabledColors(onPrimary, colors.surface));
		GradientDrawable mask = new GradientDrawable(); mask.setColor(Color.WHITE); mask.setCornerRadius(dp(context, 4));
		box.setBackgroundTintList(null); box.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.ripple), null, mask));
		box.setMinHeight(dp(context, 48)); box.setMinimumHeight(dp(context, 48)); box.setMinWidth(0); box.setMinimumWidth(0);
		box.setPadding(0, 0, 0, 0); box.setCompoundDrawablePadding(dp(context, 8)); return box;
	}
}

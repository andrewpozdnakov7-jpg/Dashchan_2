package com.mishiranu.dashchan.ui.preference;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import androidx.annotation.NonNull;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.media.VideoPanelStyle;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.PlayerPanelNotice;
import com.mishiranu.dashchan.ui.gallery.PlayerPanelPreview;
import com.mishiranu.dashchan.ui.preference.core.Preference;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.SettingsTextAppearance;

public final class PlayerPanelFragment extends PreferenceFragment {
	@Override protected SharedPreferences getPreferences() { return Preferences.PREFERENCES; }

	@Override public void onViewCreated(@NonNull View view, Bundle state) {
		super.onViewCreated(view, state);
		addPreference(new ComparisonPreference(), false);
	}

	@Override public void onViewStateRestored(Bundle state) {
		super.onViewStateRestored(state);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.video_panel_title), null);
	}

	@Override public void onResume() {
		super.onResume();
		PlayerPanelNotice.visited(requireContext());
	}

	private final class ComparisonPreference extends Preference.Runtime<Void> {
		ComparisonPreference() { super(requireContext(), "playerPanelPreview", null, null, null); }
		@Override public ViewType getViewType() { return ViewType.PLAYER_PANEL_PREVIEW; }
		@Override public ViewHolder createViewHolder(ViewGroup parent) {
			Comparison view = new Comparison(parent.getContext());
			view.setLayoutParams(new ViewGroup.LayoutParams(-1, -2));
			return new ViewHolder(view, null, null, null);
		}
		@Override public void bindViewHolder(ViewHolder holder) { ((Comparison) holder.view).refresh(); }
	}

	private static final class Comparison extends LinearLayout {
		private final RadioButton standard, wide;
		private final PlayerButtonsColors colors;
		private final float density;

		Comparison(Context context) {
			super(context);
			density = ResourceUtils.obtainDensity(context);
			colors = new PlayerButtonsColors(context);
			setOrientation(VERTICAL);
			setPadding(dp(16), dp(12), dp(16), dp(24));
			standard = radio(R.string.video_panel_standard, VideoPanelStyle.STANDARD);
			PlayerPanelPreview first = new PlayerPanelPreview(context, false, false);
			addView(first, -1, -2);
			wide = radio(R.string.video_panel_wide, VideoPanelStyle.WIDE);
			PlayerPanelPreview second = new PlayerPanelPreview(context, true, false);
			addView(second, -1, -2);
			first.compareWith(second);
			LinearLayout hint = new LinearLayout(context);
			hint.setGravity(Gravity.TOP);
			hint.setPadding(0, dp(20), 0, 0);
			ImageView icon = new ImageView(context);
			icon.setImageResource(R.drawable.player_buttons_info);
			icon.setImageTintList(ColorStateList.valueOf(colors.secondary));
			icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
			hint.addView(icon, dp(20), dp(20));
			TextView text = new TextView(context);
			text.setText(R.string.video_panel_try);
			ViewUtils.setTextSizeScaled(text, 14);
			text.setTextColor(colors.secondary);
			text.setPaddingRelative(dp(8), 0, 0, 0);
			hint.addView(text, new LayoutParams(0, -2, 1));
			addView(hint, -1, -2);
			SettingsTextAppearance.apply(Preferences.getSettingsTextScalePercent(), standard, wide, text);
		}

		private int dp(int value) { return Math.round(density * value); }

		private RadioButton radio(int title, VideoPanelStyle style) {
			RadioButton button = new RadioButton(getContext());
			button.setText(title);
			button.setTextColor(colors.ink);
			button.setButtonTintList(new ColorStateList(new int[][] {{android.R.attr.state_checked}, {}},
					new int[] {colors.primary, colors.secondary}));
			ViewUtils.setTextSizeScaled(button, 17);
			button.setMinHeight(dp(48));
			button.setSingleLine(false);
			button.setPaddingRelative(dp(8), dp(6), 0, dp(6));
			button.setOnClickListener(v -> {
				if (Preferences.getVideoPanelStyle() != style) Preferences.setVideoPanelStyle(style);
				refresh();
			});
			LayoutParams params = new LayoutParams(-1, -2);
			if (style == VideoPanelStyle.WIDE) params.topMargin = dp(16);
			addView(button, params);
			return button;
		}

		void refresh() {
			boolean selected = Preferences.getVideoPanelStyle() == VideoPanelStyle.WIDE;
			standard.setChecked(!selected);
			wide.setChecked(selected);
		}
	}
}

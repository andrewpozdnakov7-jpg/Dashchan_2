package com.mishiranu.dashchan.ui.gallery;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.media.PlayerButtonsLayout;
import com.mishiranu.dashchan.util.ResourceUtils;
import java.util.ArrayList;
import java.util.Collections;

/** Interactive comparison of the bottom row only. No player, file, network, or position memory. */
public final class PlayerPanelPreview extends LinearLayout {
	private final float density;
	private final SeekBar seek;
	private final TextView elapsed;
	private final boolean notice;
	private final WidePlayerPanel panel;
	private PlayerPanelPreview peer;

	public PlayerPanelPreview(Context context, boolean wide, boolean notice) {
		super(context);
		this.notice = notice;
		density = ResourceUtils.obtainDensity(context);
		setOrientation(VERTICAL);
		setGravity(Gravity.CENTER_VERTICAL);
		setPadding(dp(10), dp(12), dp(10), dp(12));
		setMinimumHeight(dp(100));
		GradientDrawable background = new GradientDrawable();
		background.setColor(0xff07090c);
		background.setCornerRadius(dp(16));
		setBackground(background);
		setClipToOutline(true);
		setMotionEventSplittingEnabled(false);
		seek = new SeekBar(context);
		seek.setContentDescription(context.getString(wide ? R.string.video_panel_wide : R.string.video_panel_standard));
		ImageButton play = icon(R.drawable.ic_play_arrow);
		elapsed = part("00:09");
		TextView total = part("00:29");
		if (wide || Preferences.isNewVideoPlayerEnabled()) {
			LinearLayout clock = new LinearLayout(context);
			clock.setGravity(Gravity.CENTER_VERTICAL);
			clock.setPadding(dp(4), 0, dp(4), 0);
			clock.addView(elapsed);
			clock.addView(part(" / "));
			clock.addView(total);
			ArrayList<View> right = actions();
			PlayerControlsStyle.slider(seek, density, wide);
			if (wide) {
				panel = new WidePlayerPanel(context, play, clock, seek, Collections.emptyList(), right,
						1, false, true);
				addView(panel, -1, -2);
			} else {
				panel = null;
				View bar = PlayerControlsStyle.createBar(context, play, clock, seek, right.toArray(new View[0]));
				bar.setBackground(PlayerControlsStyle.wideSurface(density, false));
				addView(bar, -1, -2);
			}
		} else {
			panel = null;
			// The existing non-Material portrait player has a system slider above the playback row.
			addView(seek, -1, dp(48));
			LinearLayout row = new LinearLayout(context);
			row.setGravity(Gravity.CENTER_VERTICAL);
			row.addView(elapsed, new LayoutParams(0, -2, 1));
			row.addView(play, dp(48), dp(48));
			row.addView(total, new LayoutParams(0, -2, 1));
			row.addView(icon(R.drawable.ic_fullscreen), dp(48), dp(48));
			addView(row, -1, -2);
		}
		seek.setMax(29000);
		seek.setProgress(9000);
		seek.setSecondaryProgress(17000);
		if (notice) {
			setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			seek.setFocusable(false);
		} else {
			// A SeekBar in a scrolling container starts tracking after slop; the drawer sees MOVE first.
			seek.setOnTouchListener((view, event) -> {
				int action = event.getActionMasked();
				if (action == MotionEvent.ACTION_DOWN) {
					view.getParent().requestDisallowInterceptTouchEvent(true);
				} else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
					view.getParent().requestDisallowInterceptTouchEvent(false);
				}
				return false;
			});
			seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
				@Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
					elapsed.setText(PlayerPanelSpec.clock(value, bar.getMax()));
					if (user && peer != null) peer.seek.setProgress(value);
				}
				@Override public void onStartTrackingTouch(SeekBar bar) {
					if (panel != null) panel.scrub(true, true);
				}
				@Override public void onStopTrackingTouch(SeekBar bar) {
					if (panel != null) panel.scrub(false, true);
				}
			});
		}
	}

	public void compareWith(PlayerPanelPreview other) {
		peer = other;
		other.peer = this;
	}

	@Override public boolean onInterceptTouchEvent(MotionEvent event) {
		return notice || super.onInterceptTouchEvent(event);
	}

	private int dp(int value) { return PlayerControlsStyle.dp(density, value); }

	private TextView part(String value) {
		TextView text = new TextView(getContext());
		PlayerControlsStyle.text(text, PlayerControlsStyle.TIME_LABEL_SIZE_SP);
		text.setText(value);
		text.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		return text;
	}

	private ImageButton icon(int resource) {
		ImageButton button = new ImageButton(getContext(), null, android.R.attr.borderlessButtonStyle);
		PlayerControlsStyle.button(button, density, false);
		button.setImageResource(resource);
		button.setScaleType(ImageButton.ScaleType.FIT_CENTER);
		button.setClickable(false);
		button.setFocusable(false);
		button.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		return button;
	}

	private ArrayList<View> actions() {
		ArrayList<View> views = new ArrayList<>();
		for (PlayerButtonsLayout.Button button : Preferences.getVideoButtonsLayout().getVisibleRight()) {
			switch (button) {
				case SPEED:
					if (Preferences.isVideoPlaybackSpeedControl()) views.add(part("1x"));
					break;
				case PIP:
					if (Preferences.isVideoPictureInPicture() && getContext().getPackageManager()
							.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
						views.add(icon(R.drawable.ic_picture_in_picture));
					}
					break;
				case SAVE: views.add(icon(R.drawable.ic_save)); break;
				case TIKTOK: views.add(icon(R.drawable.ic_tiktok_mode)); break;
				case MUTE: views.add(icon(R.drawable.ic_volume_up)); break;
				case FULLSCREEN: views.add(icon(R.drawable.ic_fullscreen)); break;
			}
		}
		return views;
	}
}

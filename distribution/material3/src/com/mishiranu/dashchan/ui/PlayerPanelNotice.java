package com.mishiranu.dashchan.ui;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.Lifecycle;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.security.SecurityStore;
import com.mishiranu.dashchan.ui.gallery.PlayerPanelPreview;
import com.mishiranu.dashchan.ui.preference.PlayerPanelFragment;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;

/** Count an actual presentation, including Back/outside dismissal. Opening settings ends the offer. */
public final class PlayerPanelNotice extends DialogFragment {
	static final String TAG = "player-panel-notice-v1";
	private static final String COUNT = "player-panel-impressions-v1";
	private static final String VISITED = "player-panel-visited-v1";
	private int number;
	private boolean counted;
	private boolean opening;

	public static void visited(Context context) {
		SharedPreferences store = StartupNotices.store(context);
		if (!store.getBoolean(VISITED, false)) store.edit().putBoolean(VISITED, true).apply();
	}

	static boolean eligible(Context context) {
		SharedPreferences store = StartupNotices.store(context);
		return StartupNoticePolicy.shouldOfferPanel(store.getBoolean(VISITED, false), store.getInt(COUNT, 0));
	}

	@Override public void onCreate(Bundle state) {
		super.onCreate(state);
		StartupNotices.claimLaunch();
		counted = state != null && state.getBoolean("counted");
		number = counted ? state.getInt("number")
				: StartupNoticePolicy.nextCount(StartupNotices.store(requireContext()).getInt(COUNT, 0));
	}

	@Override public void onSaveInstanceState(@NonNull Bundle state) {
		super.onSaveInstanceState(state);
		state.putInt("number", number);
		state.putBoolean("counted", counted);
	}

	@Override @NonNull public Dialog onCreateDialog(Bundle state) {
		MotionDialogBuilder builder = MotionDialogBuilder.standard(requireContext()).withPredictiveDismissal();
		Context context = builder.getContext();
		float density = ResourceUtils.obtainDensity(context);
		int side = Math.round(24 * density), gap = Math.round(16 * density);
		ScrollView scroll = new ScrollView(context);
		LinearLayout body = new LinearLayout(context);
		body.setOrientation(LinearLayout.VERTICAL);
		body.setPadding(side, gap / 4, side, gap / 2);
		TextView message = new TextView(context);
		message.setText(R.string.video_panel_notice_message);
		ViewUtils.setTextSizeScaled(message, 15);
		message.setTextColor(ResourceUtils.getColor(context, android.R.attr.textColorPrimary));
		message.setPadding(0, 0, 0, gap);
		body.addView(message, -1, -2);
		body.addView(new PlayerPanelPreview(context, true, true), -1, -2);
		TextView counter = new TextView(context);
		counter.setText(getString(R.string.video_panel_notice_count, number, StartupNoticePolicy.LIMIT));
		ViewUtils.setTextSizeScaled(counter, 13);
		counter.setTextColor(ResourceUtils.getColor(context, android.R.attr.textColorSecondary));
		counter.setPadding(0, gap, 0, 0);
		body.addView(counter, -1, -2);
		scroll.addView(body, -1, -2);
		return builder.setTitle(R.string.video_panel_notice_title).setView(scroll)
				.setNegativeButton(R.string.later, null)
				.setPositiveButton(R.string.video_panel_notice_open, null).create();
	}

	@Override public void onStart() {
		super.onStart();
		SharedPreferences store = StartupNotices.store(requireContext());
		if (SecurityStore.locked(requireContext()) || store.getBoolean(VISITED, false)
				|| !counted && !eligible(requireContext())) {
			dismiss();
			return;
		}
		if (!counted) {
			store.edit().putInt(COUNT, number).apply();
			counted = true;
		}
		AlertDialog dialog = (AlertDialog) requireDialog();
		dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> openSettings());
	}

	private void openSettings() {
		if (opening || getParentFragmentManager().isStateSaved() || SecurityStore.locked(requireContext())
				|| !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
		MainActivity host = (MainActivity) requireActivity();
		opening = true;
		dismissNow();
		if (!host.isFinishing() && !host.isDestroyed()) host.pushFragment(new PlayerPanelFragment());
	}
}

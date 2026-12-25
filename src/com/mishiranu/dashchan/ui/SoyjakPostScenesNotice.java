package com.mishiranu.dashchan.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.ui.posting.SoyjakPostScenes;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;

/** Optional pack invitation. The forum switch and a cold start have separate budgets. */
public final class SoyjakPostScenesNotice extends DialogFragment {
	private static final String TAG = "soyjak-post-scenes-notice";
	private static final String STARTUP_COUNT = "soyjak-post-scenes-v1-startup-count";
	private static final String ACTIVATION_SHOWN = "soyjak-post-scenes-v1-activation-shown";
	private static final int STARTUP_LIMIT = 3;
	private static boolean startupHandled;

	public static void maybeShow(Context context, FragmentManager manager, boolean activation) {
		if (!eligible(context) || manager.isStateSaved() || manager.isDestroyed()
				|| manager.findFragmentByTag(TAG) != null) return;
		SharedPreferences store = StartupNotices.store(context);
		if (activation) {
			if (store.getBoolean(ACTIVATION_SHOWN, false)) return;
			if (!store.edit().putBoolean(ACTIVATION_SHOWN, true).commit()) return;
		} else {
			int count = store.getInt(STARTUP_COUNT, 0);
			if (startupHandled || count >= STARTUP_LIMIT) return;
			if (!store.edit().putInt(STARTUP_COUNT, count + 1).commit()) return;
		}
		startupHandled = true;
		new SoyjakPostScenesNotice().showNow(manager, TAG);
	}

	private static boolean eligible(Context context) {
		return SoyjakPostScenes.isSupported() && Preferences.isChanEnabled("soyjak")
				&& !SoyjakPostScenes.isInstalled(context)
				&& !SoyjakPostScenes.isBusy() && !SoyjakPostScenes.isOfferDismissed(context);
	}

	@Override
	public void onCreate(Bundle state) {
		super.onCreate(state);
		StartupNotices.claimLaunch();
		// A restored dialog is the same invitation in this process.
		startupHandled = true;
	}

	@Override
	@NonNull
	public Dialog onCreateDialog(Bundle state) {
		return MotionDialogBuilder.standard(requireContext())
				.setTitle(R.string.soyjak_scenes_offer_title)
				.setMessage(getString(R.string.soyjak_scenes_offer_message) + "\n\n"
						+ getString(R.string.soyjak_scenes_offer_hint))
				.setNegativeButton(R.string.later, null)
				.setPositiveButton(R.string.soyjak_scenes_download_action, (dialog, which) -> {
					if (eligible(requireContext())) {
						SoyjakPostScenesProgress.showAndDownload(requireContext(), getParentFragmentManager());
					}
				})
				.create();
	}

	@Override
	public void onStart() {
		super.onStart();
		if (!eligible(requireContext())) dismissAllowingStateLoss();
	}
}

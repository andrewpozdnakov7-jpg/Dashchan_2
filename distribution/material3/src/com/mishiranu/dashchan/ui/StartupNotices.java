package com.mishiranu.dashchan.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.function.BooleanSupplier;

/** Shared Material 3 launch notice with a local theme and durable explicit acknowledgements. */
public final class StartupNotices {
	private static final String TAG = "material3-default-design-notice";
	private static final String STORE = "startup-notices";
	// A new announcement, not a reset of the old opt-in notice's acknowledgements.
	static final String KEY = "material3-default-design-acknowledgements-v1";
	private static final StartupNoticePolicy PROCESS = new StartupNoticePolicy();
	private StartupNotices() {}

	// One optional startup invitation per process. Each offer retains its own durable budget.
	static boolean launchClaimed() { return PROCESS.claimed(); }
	static void claimLaunch() { PROCESS.restoreVisible(); }

	static SharedPreferences store(Context context) {
		return context.getApplicationContext().getSharedPreferences(STORE, Context.MODE_PRIVATE);
	}

	public static void install(MainActivity activity, BooleanSupplier ready) {
		View decor = activity.getWindow().getDecorView();
		class Queue implements DefaultLifecycleObserver, ViewTreeObserver.OnWindowFocusChangeListener, Runnable {
			int retries;
			final FragmentManager.FragmentLifecycleCallbacks callbacks = new FragmentManager.FragmentLifecycleCallbacks() {
				@Override public void onFragmentDetached(@NonNull FragmentManager manager, @NonNull Fragment fragment) {
					schedule();
				}
			};
			void schedule() {
				decor.removeCallbacks(this);
				retries = 6;
				if (!launchClaimed()) decor.post(this);
			}
			@Override public void onResume(@NonNull LifecycleOwner owner) { schedule(); }
			@Override public void onWindowFocusChanged(boolean focused) { if (focused) schedule(); }
			@Override public void onPause(@NonNull LifecycleOwner owner) { decor.removeCallbacks(this); }
			@Override public void onDestroy(@NonNull LifecycleOwner owner) {
				decor.removeCallbacks(this);
				if (decor.getViewTreeObserver().isAlive()) decor.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
				activity.getLifecycle().removeObserver(this);
				activity.getSupportFragmentManager().unregisterFragmentLifecycleCallbacks(callbacks);
			}
			@Override public void run() {
				FragmentManager manager = activity.getSupportFragmentManager();
				if (activity.isFinishing() || activity.isDestroyed() || manager.isStateSaved()
						|| !activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
						|| !decor.hasWindowFocus() || !ready.getAsBoolean()) return;
				if (launchClaimed() || com.mishiranu.dashchan.content.security.SecurityStore.locked(activity)) return;
				if (manager.findFragmentByTag(TAG) != null) { PROCESS.restoreVisible(); return; }
				for (Fragment fragment : manager.getFragments()) {
					if (fragment instanceof DialogFragment && !fragment.isRemoving()) return;
				}
				if (PROCESS.claim(store(activity).getInt(KEY, 0))) {
					new NoticeDialog().showNow(manager, TAG);
					return;
				}
				if (PlayerPanelNotice.eligible(activity)) {
					if (activity.canShowPlayerPanelNotice()) {
						new PlayerPanelNotice().showNow(manager, PlayerPanelNotice.TAG);
					} else if (retries-- > 0) {
						decor.postDelayed(this, 350);
					}
					return;
				}
				SoyjakPostScenesNotice.maybeShow(activity, manager, false);
			}
		}
		Queue queue = new Queue();
		activity.getSupportFragmentManager().registerFragmentLifecycleCallbacks(queue.callbacks, false);
		decor.getViewTreeObserver().addOnWindowFocusChangeListener(queue);
		activity.getLifecycle().addObserver(queue);
	}

	/** Public no-argument Fragment supports normal FragmentManager state restoration. */
	public static final class NoticeDialog extends DialogFragment {
		private int targetCount;
		private boolean acknowledged;
		@Override public void onCreate(Bundle state) {
			super.onCreate(state);
			setCancelable(false);
			PROCESS.restoreVisible();
			targetCount = state != null && KEY.equals(state.getString("noticeKey")) ? state.getInt("targetCount", 0) : 0;
		}
		@Override public void onSaveInstanceState(@NonNull Bundle state) {
			super.onSaveInstanceState(state);
			state.putInt("targetCount", targetCount);
			state.putString("noticeKey", KEY);
		}
		@Override @NonNull public Dialog onCreateDialog(Bundle state) {
			Context host = requireContext();
			boolean light = ThemeEngine.getTheme(host).base == ThemeEngine.Theme.Base.LIGHT;
			Context themed = new ContextThemeWrapper(host, light
					? R.style.Theme_Slooop_StartupNotice_Light : R.style.Theme_Slooop_StartupNotice_Dark);
			AlertDialog dialog = new MaterialAlertDialogBuilder(themed)
					.setTitle(R.string.material3_notice_title).setMessage(R.string.material3_notice_message)
					.setPositiveButton(R.string.material3_notice_new, null)
					.setNegativeButton(R.string.material3_notice_old, null).setCancelable(false).create();
			dialog.setCanceledOnTouchOutside(false);
			return dialog;
		}
		@Override public void onStart() {
			super.onStart();
			AlertDialog dialog = (AlertDialog) requireDialog();
			dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> choose(true));
			dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> choose(false));
		}
		private void choose(boolean enabled) {
			if (acknowledged || getParentFragmentManager().isStateSaved()
					|| !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
			androidx.fragment.app.FragmentActivity host = requireActivity();
			SharedPreferences preferences = store(host);
			if (targetCount == 0) targetCount = StartupNoticePolicy.nextCount(preferences.getInt(KEY, 0));
			if (!persistChoice(Preferences.PREFERENCES, preferences, enabled, targetCount)) {
				Toast.makeText(host, R.string.material3_notice_save_failed, Toast.LENGTH_LONG).show(); return;
			}
			acknowledged = true;
			dismissNow();
			if (!host.isFinishing() && !host.isDestroyed()) host.recreate();
		}
		static boolean persistChoice(com.mishiranu.dashchan.util.SharedPreferences design,
				SharedPreferences notices, boolean enabled, int count) {
			com.mishiranu.dashchan.util.SharedPreferences.Editor editor = design.edit()
					.put(Preferences.KEY_NEW_INTERFACE_MOTION, enabled);
			// Explicit opt-in matches the design settings screen. Opt-out retains the
			// individual subfeature choices; the master switch disables the whole design.
			if (enabled) editor.put(Preferences.KEY_NEW_POSTING_FORM, true).put(Preferences.KEY_NEW_VIDEO_PLAYER, true);
			if (!editor.commitChecked()) return false;
			// Do not count recreation/backgrounding or a failed choice write as a confirmation.
			return notices.edit().putInt(KEY, Math.max(0, Math.min(StartupNoticePolicy.LIMIT, count))).commit();
		}
	}
}

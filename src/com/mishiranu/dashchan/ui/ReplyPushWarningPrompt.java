package com.mishiranu.dashchan.ui;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.view.ViewTreeObserver;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.push.ReplyPushManager;
import com.mishiranu.dashchan.content.push.ReplyPushStatus;
import com.mishiranu.dashchan.content.security.SecurityStore;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import java.util.function.BooleanSupplier;

/** One foreground offer per continuous server failure, never an automatic mode change. */
public final class ReplyPushWarningPrompt {
	private static final String TAG = "reply-push-fallback";

	private ReplyPushWarningPrompt() {}

	public static void install(MainActivity activity, BooleanSupplier ready) {
		if (!ReplyPushManager.isSupported()) return;
		Queue queue = new Queue(activity, ready);
		activity.getSupportFragmentManager().registerFragmentLifecycleCallbacks(queue.callbacks, false);
		queue.decor.getViewTreeObserver().addOnWindowFocusChangeListener(queue);
		activity.getLifecycle().addObserver(queue);
		ReplyPushManager.statusObservers.register(queue);
	}

	private static final class Queue implements DefaultLifecycleObserver, ViewTreeObserver.OnWindowFocusChangeListener, Runnable {
		private final MainActivity activity;
		private final BooleanSupplier ready;
		private final View decor;
		private final FragmentManager.FragmentLifecycleCallbacks callbacks = new FragmentManager.FragmentLifecycleCallbacks() {
			@Override public void onFragmentResumed(@NonNull FragmentManager manager, @NonNull Fragment fragment) { schedule(); }
			@Override public void onFragmentDetached(@NonNull FragmentManager manager, @NonNull Fragment fragment) { schedule(); }
		};

		Queue(MainActivity activity, BooleanSupplier ready) {
			this.activity = activity;
			this.ready = ready;
			decor = activity.getWindow().getDecorView();
		}

		private void schedule() { decor.removeCallbacks(this); decor.post(this); }

		@Override public void onResume(@NonNull LifecycleOwner owner) { schedule(); }
		@Override public void onPause(@NonNull LifecycleOwner owner) { decor.removeCallbacks(this); }
		@Override public void onWindowFocusChanged(boolean focused) { if (focused) schedule(); }
		@Override public void onDestroy(@NonNull LifecycleOwner owner) {
			decor.removeCallbacks(this);
			if (decor.getViewTreeObserver().isAlive()) decor.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
			activity.getSupportFragmentManager().unregisterFragmentLifecycleCallbacks(callbacks);
			ReplyPushManager.statusObservers.unregister(this);
			activity.getLifecycle().removeObserver(this);
		}

		@Override public void run() {
			FragmentManager manager = activity.getSupportFragmentManager();
			if (activity.isFinishing() || activity.isDestroyed() || manager.isStateSaved()
					|| !activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
			Offer existing = (Offer) manager.findFragmentByTag(TAG);
			if (existing != null) {
				if (!ReplyPushManager.isWarningCurrent(activity, existing.generation())) existing.dismiss();
				return;
			}
			if (!decor.hasWindowFocus() || !ready.getAsBoolean() || SecurityStore.locked(activity)) return;
			for (Fragment fragment : manager.getFragments()) {
				if (fragment instanceof DialogFragment && !fragment.isRemoving()) return;
			}
			ReplyPushStatus status = ReplyPushManager.getStatus(activity);
			if (!ReplyPushManager.claimWarning(activity, status.failureGeneration())) return;
			Offer offer = new Offer();
			Bundle arguments = new Bundle();
			arguments.putLong("generation", status.failureGeneration());
			offer.setArguments(arguments);
			offer.showNow(manager, TAG);
			log("shown");
		}
	}

	private static void log(String action) {
		NetworkActivityDiagnostics.event("event=reply_push_fallback action=" + action, true);
	}

	public static final class Offer extends DialogFragment {
		long generation() { return requireArguments().getLong("generation"); }

		@NonNull @Override public Dialog onCreateDialog(Bundle savedInstanceState) {
			return MotionDialogBuilder.standard(requireContext())
					.setTitle(R.string.reply_push_fallback_title)
					.setMessage(R.string.reply_push_fallback_message)
					.setNegativeButton(R.string.reply_push_fallback_keep, (dialog, which) -> log("keep_server"))
					.setPositiveButton(R.string.reply_push_fallback_enable, (dialog, which) -> {
						if (!ReplyPushManager.isWarningCurrent(requireContext(), generation())) {
							log("stale");
							return;
						}
						if (ReplyPushManager.setCheckMode(requireContext(), true, true)) log("enabled_both");
						else {
							com.mishiranu.dashchan.widget.ClickableToast.show(R.string.unknown_error);
							log("save_failed");
						}
					}).create();
		}

		@Override public void onCancel(@NonNull DialogInterface dialog) {
			log("dismissed");
			super.onCancel(dialog);
		}
	}
}

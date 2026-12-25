package com.mishiranu.dashchan.ui.preference;

import android.content.Context;
import android.view.View;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.security.AuthenticationPolicy;
import com.mishiranu.dashchan.content.security.ExternalCleanupLedger;
import com.mishiranu.dashchan.content.security.ProfileVault;
import com.mishiranu.dashchan.content.security.SecurityStore;
import com.mishiranu.dashchan.ui.preference.core.Preference;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import java.io.IOException;

/** Read the mode and its controls in one transaction on either distribution. */
record SecuritySettingsState(Layout layout, boolean screenshots, boolean hidePip, boolean hideReplies,
		boolean downloads) {
	record Layout(AuthenticationPolicy.Mode mode, boolean password, boolean additional, boolean incomplete,
			boolean interrupted, long generation, boolean vault, boolean migrating) {}

	static SecuritySettingsState read(Context context) throws IOException {
		return SecurityStore.update(context, s -> new SecuritySettingsState(new Layout(
				SecurityStore.authenticationMode(s), SecurityStore.hasPassword(s), s.has("additional"),
				ExternalCleanupLedger.hasIncomplete(s), ExternalCleanupLedger.hasInterruptedTransfers(s),
				s.optLong("profile_generation"), ProfileVault.enabled(), ProfileVault.migrating()),
				s.optBoolean(SecurityStore.ALLOW_SCREENSHOTS, false), s.optBoolean(SecurityStore.HIDE_PIP_VIDEO, false),
				s.optBoolean(SecurityStore.HIDE_REPLY_TEXT_BACKGROUND, true), s.has("delete_downloads_uri")));
	}

	static void bindTransferWarning(PreferenceFragment owner, Preference<?> row, long generation, Runnable refresh) {
		row.setOnClickListener(p -> MotionDialogBuilder.standard(owner.requireContext()).withPredictiveDismissal()
				.setTitle(R.string.security_interrupted_transfers).setMessage(R.string.security_interrupted_transfers_message)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(R.string.security_dismiss_transfer_warning, (dialog, which) -> {
					View view = owner.getView();
					if (view == null) return;
					Context app = owner.requireContext().getApplicationContext();
					ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
						try {
							SecurityStore.update(app, s -> {
								ExternalCleanupLedger.acknowledgeTransfers(s, generation);
								return null;
							});
						} catch (IOException ignored) {
							// Refresh from disk. If the write failed, the notice remains.
						}
						ConcurrentUtils.HANDLER.post(() -> { if (view == owner.getView()) refresh.run(); });
					});
				}).show());
	}
}

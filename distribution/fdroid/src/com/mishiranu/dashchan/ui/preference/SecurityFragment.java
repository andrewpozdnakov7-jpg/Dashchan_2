package com.mishiranu.dashchan.ui.preference;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import androidx.annotation.NonNull;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.security.AppLockActivity;
import com.mishiranu.dashchan.content.security.SecurityStore;
import com.mishiranu.dashchan.content.security.ReauthenticationPolicy;
import com.mishiranu.dashchan.content.security.AuthenticationPolicy;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.preference.core.Preference;
import com.mishiranu.dashchan.ui.preference.core.CheckPreference;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.util.NavigationUtils;
import java.io.IOException;
import java.util.ArrayList;

/** F-Droid keeps the security settings shipped in 3.2.105. */
public final class SecurityFragment extends PreferenceFragment {
	static PreferenceFragment createStorageSettings() { return new SecurityFragment(); }

	private static final String GUIDE_URL = "https://github.com/andrewpozdnakov7-jpg/Dashchan_2/wiki/Security";
	private final ArrayList<Preference<?>> items = new ArrayList<>();
	private final ArrayList<Preference<?>> protectedItems = new ArrayList<>();
	private CheckPreference downloadsToggle, screenshotsToggle, pipToggle, replyNotificationsToggle;
	private SecuritySettingsState.Layout displayedDetails;
	@Override protected SharedPreferences getPreferences() { return Preferences.PREFERENCES; }
	@Override public void onViewCreated(@NonNull View view, Bundle state) {
		super.onViewCreated(view, state);
		refreshSecurityStatus();
	}
	private void populateUnavailable() {
		removeAllPreferences();
		items.clear(); protectedItems.clear();
		downloadsToggle = screenshotsToggle = pipToggle = replyNotificationsToggle = null;
		displayedDetails = null;
		addButton(R.string.security_status_unknown, R.string.security_status_unknown_summary)
				.setOnClickListener(p -> refreshSecurityStatus());
	}
	private void populate(SecuritySettingsState.Layout details) {
		removeAllPreferences(); items.clear(); protectedItems.clear();
		displayedDetails = details;
		AuthenticationPolicy.Mode mode = details.mode();
		int modeTitle = AppLockActivity.modeTitle(mode, details.password());
		Preference<?> authentication = addButton(R.string.security_authentication_mode, modeTitle);
		authentication.setOnClickListener(p -> open(AppLockActivity.AUTHENTICATION_MODE)); items.add(authentication);
		if (details.interrupted()) {
			Preference<?> notice = addButton(R.string.security_interrupted_transfers, R.string.security_interrupted_transfers_summary);
			SecuritySettingsState.bindTransferWarning(this, notice, details.generation(), this::refreshSecurityStatus);
		}
		if (details.password()) {
			Preference<?> replace = addButton(R.string.vault_set_pin, 0);
			replace.setOnClickListener(p -> open(AppLockActivity.PRIMARY)); protectedItems.add(replace);
		} else if (mode != AuthenticationPolicy.Mode.BIOMETRIC_ONLY) {
			button(R.string.security_primary_pin, AppLockActivity.PRIMARY, "primary");
		}
		Preference<?> interval = addButton(getString(R.string.security_reauthentication), p -> {
			try {
				int minutes = SecurityStore.update(requireContext(), s -> ReauthenticationPolicy.normalize(
						s.optInt(ReauthenticationPolicy.KEY, 0)));
				return minutes == 0 ? getString(R.string.security_reauthenticate_immediately)
						: getString(R.string.security_reauthenticate_minutes, minutes);
			} catch (IOException e) { return getString(R.string.security_unavailable); }
		});
		interval.setOnClickListener(p -> open(AppLockActivity.REAUTHENTICATION));
		items.add(interval); protectedItems.add(interval);
		screenshotsToggle = addCheck(false, null, false, R.string.security_allow_screenshots, 0);
		screenshotsToggle.setOnClickListener(p -> open(AppLockActivity.SCREENSHOTS)); protectedItems.add(screenshotsToggle);
		pipToggle = addCheck(false, null, false, R.string.security_hide_pip_video, R.string.security_hide_pip_video_summary);
		pipToggle.setOnClickListener(p -> open(AppLockActivity.PIP_VIDEO)); protectedItems.add(pipToggle);
		replyNotificationsToggle = addCheck(false, null, true, R.string.security_hide_reply_text, R.string.security_hide_reply_text_summary);
		replyNotificationsToggle.setOnClickListener(p -> open(AppLockActivity.REPLY_NOTIFICATIONS)); protectedItems.add(replyNotificationsToggle);
		// A profile already encrypted in a test install can still leave Vault.
		if (details.vault() && !details.migrating()) {
			Preference<?> exit = addButton(R.string.vault_exit_action, 0);
			exit.setOnClickListener(p -> open(AppLockActivity.VAULT_EXIT));
			protectedItems.add(exit);
		}
		button(R.string.security_additional_pin, AppLockActivity.ADDITIONAL, "additional");
		downloadsToggle = addCheck(false, null, false, R.string.security_delete_downloads, 0);
		downloadsToggle.setOnClickListener(p -> open(AppLockActivity.DOWNLOADS)); protectedItems.add(downloadsToggle);
		Preference<?> downloads = addButton(getString(R.string.security_approved_directory), p -> {
			try { return SecurityStore.update(requireContext(), s -> s.optString("delete_downloads_label", getString(R.string.security_disabled))); }
			catch (IOException e) { return getString(R.string.security_unavailable); }
		});
		downloads.setSelectable(false); items.add(downloads);
		Preference<?> cleanup = addButton(getString(R.string.security_downloads_result), p -> {
			try { return SecurityStore.update(requireContext(), com.mishiranu.dashchan.content.security.ExternalCleanupLedger::hasIncomplete)
					? getString(R.string.security_cleanup_incomplete_short) : getString(R.string.security_cleanup_idle_short); }
			catch (IOException e) { return getString(R.string.security_unavailable); }
		});
		cleanup.setSelectable(false); items.add(cleanup);
		Preference<?> remove = addButton(R.string.security_remove_additional, 0);
		remove.setOnClickListener(p -> open(AppLockActivity.REMOVE_ADDITIONAL)); protectedItems.add(remove);
		Preference<?> disable = addButton(R.string.security_disable, 0);
		disable.setOnClickListener(p -> open(AppLockActivity.DISABLE)); protectedItems.add(disable);
		boolean compactHelp = com.mishiranu.dashchan.widget.CompactDialogUi.isEnabled();
		addButton(compactHelp ? R.string.pin_help_title : R.string.security_limits, 0).setOnClickListener(p -> {
			if (com.mishiranu.dashchan.widget.CompactDialogUi.isEnabled()) {
				if (getChildFragmentManager().findFragmentByTag("pinHelp") == null)
					new PinHelp().show(getChildFragmentManager(), "pinHelp");
				return;
			}
			// design-exception(D1): Preserve the original PIN help layout when compact dialogs are disabled.
			new com.mishiranu.dashchan.widget.MotionDialogBuilder(requireContext())
						.setTitle(R.string.security_limits).setMessage(R.string.security_limits_summary)
						.setPositiveButton(android.R.string.ok, null).show();
		});
		addButton(R.string.security_guide, 0).setOnClickListener(p ->
				NavigationUtils.openSystemBrowser(requireContext(), Uri.parse(GUIDE_URL
						+ ("ru".equals(getResources().getConfiguration().getLocales().get(0).getLanguage())
						? "" : "-English"))));
	}
	public static class PinHelp extends androidx.fragment.app.DialogFragment {
		@NonNull @Override public android.app.Dialog onCreateDialog(Bundle state) {
			return com.mishiranu.dashchan.widget.PinProtectionHelp.create(requireContext());
		}
	}

	private void button(int title, String action, String field) {
		Preference<?> item = addButton(getString(title), p -> {
			try { return getString(SecurityStore.update(requireContext(), s -> "biometric".equals(field)
					? s.optBoolean(field) : s.has(field)) ? R.string.security_enabled : R.string.security_disabled); }
			catch (IOException e) { return getString(R.string.security_unavailable); }
		});
		item.setOnClickListener(p -> open(action)); items.add(item);
		if (!AppLockActivity.PRIMARY.equals(action)) protectedItems.add(item);
	}
	private void open(String action) {
		startActivity(new Intent(requireContext(), AppLockActivity.class).putExtra("security_action", action));
	}
	@Override public void onResume() {
		super.onResume();
		refreshSecurityStatus();
	}
	private void refreshSecurityStatus() {
		if (getView() == null) return;
		SecuritySettingsState state;
		try { state = SecuritySettingsState.read(requireContext()); }
		catch (IOException e) { populateUnavailable(); return; }
		SecuritySettingsState.Layout details = state.layout();
		if (!details.equals(displayedDetails)) populate(details);
		boolean enabled = details.mode() != null;
		for (Preference<?> item : protectedItems) item.setEnabled(enabled);
		if (screenshotsToggle != null) screenshotsToggle.setValue(enabled && state.screenshots());
		if (pipToggle != null) pipToggle.setValue(enabled && state.hidePip());
		if (replyNotificationsToggle != null) replyNotificationsToggle.setValue(enabled && state.hideReplies());
		if (downloadsToggle != null) {
			downloadsToggle.setValue(state.downloads());
			downloadsToggle.setEnabled(enabled && details.additional());
		}
		for (Preference<?> item : items) item.invalidate();
	}
	@Override public void onDestroyView() {
		items.clear(); protectedItems.clear(); downloadsToggle = null; screenshotsToggle = null; pipToggle = null; replyNotificationsToggle = null; displayedDetails = null; super.onDestroyView();
	}
	@Override public void onViewStateRestored(Bundle state) {
		super.onViewStateRestored(state);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.security_title), null);
	}
}

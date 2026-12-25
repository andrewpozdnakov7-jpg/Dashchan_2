package com.mishiranu.dashchan.ui.preference;

import android.content.Intent;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.security.AppLockActivity;
import com.mishiranu.dashchan.content.security.SecurityStore;
import com.mishiranu.dashchan.content.security.ReauthenticationPolicy;
import com.mishiranu.dashchan.content.security.ProfileVault;
import com.mishiranu.dashchan.content.security.VaultCacheFiles;
import com.mishiranu.dashchan.content.security.AuthenticationPolicy;
import com.mishiranu.dashchan.content.security.ExternalCleanupLedger;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.preference.core.Preference;
import com.mishiranu.dashchan.ui.preference.core.CheckPreference;
import com.mishiranu.dashchan.ui.preference.core.IconButtonPreference;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.IOException;
import java.util.ArrayList;

/** Security settings are exposed only in the GitHub distribution while under development. */
public final class SecurityFragment extends PreferenceFragment {
	static PreferenceFragment createStorageSettings() { return new DataRetentionFragment(); }

	private static final String GUIDE_URL = "https://github.com/andrewpozdnakov7-jpg/Dashchan_2/wiki/Security";
	private static final int MENU_HELP = 0x6202, MENU_GUIDE = 0x6203;
	private final ArrayList<Preference<?>> items = new ArrayList<>();
	private final ArrayList<Preference<?>> protectedItems = new ArrayList<>();
	private CheckPreference downloadsToggle, screenshotsToggle, pipToggle, replyNotificationsToggle;
	private AuthenticationPolicy.Mode displayedMode;
	private Details displayedDetails;
	private boolean displayedVault, displayedPassword;
	private Preference<?> storage, hero;
	private record Details(boolean additional, boolean incomplete) {}

	@Override protected SharedPreferences getPreferences() { return Preferences.PREFERENCES; }
	@Override protected boolean groupSettingsRows() { return true; }
	@Override protected boolean isStandalonePreference(Preference<?> preference) {
		return preference == storage || preference == hero || preference instanceof DisablePreference;
	}

	@Override public void onViewCreated(@NonNull View view, Bundle state) {
		super.onViewCreated(view, state);
		refreshSecurityStatus();
	}

	private Details details() throws IOException {
		return SecurityStore.update(requireContext(), s -> new Details(s.has("additional"), ExternalCleanupLedger.hasIncomplete(s)));
	}

	private void populateUnavailable() {
		removeAllPreferences();
		items.clear();
		protectedItems.clear();
		downloadsToggle = screenshotsToggle = pipToggle = replyNotificationsToggle = null;
		displayedMode = null;
		displayedDetails = null;
		hero = iconButton(R.drawable.ic_lock, R.string.security_status_unknown,
				p -> getString(R.string.security_status_unknown_summary));
		hero.setOnClickListener(p -> refreshSecurityStatus());
		addStorage();
	}

	private void populate(AuthenticationPolicy.Mode mode, Details details) {
		removeAllPreferences();
		items.clear();
		protectedItems.clear();
		downloadsToggle = screenshotsToggle = pipToggle = replyNotificationsToggle = null;
		displayedMode = mode;
		displayedDetails = details;
		displayedVault = ProfileVault.enabled();
		displayedPassword = usesPassword();
		SecurityStatusPreference status = new SecurityStatusPreference(requireContext(), mode != null,
				getString(mode == null ? R.string.security_status_off_summary : displayedPassword
						? mode.biometric ? R.string.vault_password_bio : R.string.vault_password : AppLockActivity.modeTitle(mode)));
		addPreference(status, false);
		status.setOnClickListener(p -> open(AppLockActivity.AUTHENTICATION_MODE));
		hero = status;
		if (mode == null) {
			addStorage();
			addHeader(R.string.security_available_settings);
			helpRow(R.drawable.ic_history, R.string.security_reentry, R.string.security_reentry_summary,
					R.string.security_reentry_help);
			helpRow(R.drawable.ic_pe_hide, R.string.security_privacy_section, R.string.security_privacy_summary,
					R.string.security_privacy_help);
			helpRow(R.drawable.ic_lock, R.string.security_additional_pin, R.string.security_additional_summary,
					R.string.security_delete_warning);
			if (details.incomplete()) addCleanupStatus();
			return;
		}
		addHeader(R.string.security_login_section);
		if (mode != AuthenticationPolicy.Mode.BIOMETRIC_ONLY) {
			button(R.drawable.ic_lock, displayedPassword ? R.string.vault_set_pin : R.string.security_change_pin, AppLockActivity.PRIMARY, "primary");
			if (displayedVault || displayedPassword) {
				Preference<?> password = iconButton(R.drawable.ic_lock, R.string.vault_set_password, p -> getString(R.string.vault_password_info));
				password.setOnClickListener(p -> open(AppLockActivity.PASSWORD));
				items.add(password); protectedItems.add(password);
			}
		}
		Preference<?> interval = iconButton(R.drawable.ic_history, R.string.security_reentry, p -> {
			try {
				int minutes = SecurityStore.update(requireContext(), s -> ReauthenticationPolicy.normalize(
						s.optInt(ReauthenticationPolicy.KEY, 0)));
				return minutes == 0 ? getString(R.string.security_reauthenticate_immediately)
						: getString(R.string.security_reauthenticate_minutes, minutes);
			} catch (IOException e) { return getString(R.string.security_unavailable); }
		});
		interval.setOnClickListener(p -> open(AppLockActivity.REAUTHENTICATION));
		items.add(interval); protectedItems.add(interval);
		Preference<?> row = iconButton(R.drawable.ic_lock, R.string.vault_title, p ->
				getString(ProfileVault.enabled() ? ProfileVault.migrating() ? R.string.vault_failed : R.string.vault_active
						: mode.pin ? R.string.vault_summary : R.string.vault_needs_pin));
		items.add(row);
		row.setOnClickListener(p -> {
			boolean start = mode.pin && !ProfileVault.enabled();
			boolean transfer = ProfileVault.enabled() && !ProfileVault.migrating();
			var dialog = MotionDialogBuilder.standard(requireContext(), start || transfer).withPredictiveDismissal()
					.setTitle(R.string.vault_title)
					.setMessage(!mode.pin ? getString(R.string.vault_needs_pin)
							: getString(start ? R.string.vault_warning : ProfileVault.migrating() ? R.string.vault_restricted : R.string.vault_details)
							+ "\n\n" + getString(R.string.vault_reset) + "\n\n" + getString(R.string.vault_scope)
						+ "\n\n" + getString(R.string.vault_scope_metadata));
			if (start) dialog.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(R.string.vault_next, (d, w) -> open(AppLockActivity.VAULT));
			else if (transfer) dialog.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(R.string.vault_exit_action, (d, w) -> open(AppLockActivity.VAULT_EXIT));
			else dialog.setPositiveButton(android.R.string.ok, null);
			dialog.show();
		});
		if (displayedVault && !ProfileVault.migrating()) {
			CheckPreference cacheContainers = addCheck(true, VaultCacheFiles.PREFERENCE, false,
					R.string.vault_cache_containers, R.string.vault_cache_containers_summary)
					.withIcon(R.drawable.ic_settings_home_media);
			protectedItems.add(cacheContainers);
		}
		addHeader(R.string.security_privacy_section);
		screenshotsToggle = addCheck(false, null, false, R.string.security_allow_screenshots, 0)
				.withIcon(R.drawable.ic_fullscreen);
		screenshotsToggle.setOnClickListener(p -> open(AppLockActivity.SCREENSHOTS)); protectedItems.add(screenshotsToggle);
		pipToggle = addCheck(false, null, false, R.string.security_hide_pip_video, 0)
				.withIcon(R.drawable.ic_settings_home_media);
		pipToggle.setOnClickListener(p -> open(AppLockActivity.PIP_VIDEO)); protectedItems.add(pipToggle);
		replyNotificationsToggle = addCheck(false, null, true, R.string.security_hide_reply_text, 0)
				.withIcon(R.drawable.ic_email);
		replyNotificationsToggle.setOnClickListener(p -> open(AppLockActivity.REPLY_NOTIFICATIONS)); protectedItems.add(replyNotificationsToggle);
		addStorage();
		addHeader(R.string.security_additional_section);
		button(R.drawable.ic_lock, R.string.security_additional_action, AppLockActivity.ADDITIONAL, "additional");
		if (details.additional()) {
			downloadsToggle = addCheck(false, null, false, R.string.security_delete_downloads, 0)
					.withIcon(R.drawable.ic_file_download);
			downloadsToggle.setOnClickListener(p -> open(AppLockActivity.DOWNLOADS)); protectedItems.add(downloadsToggle);
			Preference<?> downloads = addButton(getString(R.string.security_approved_directory), p -> {
				try { return SecurityStore.update(requireContext(), s -> s.optString("delete_downloads_label", getString(R.string.security_disabled))); }
				catch (IOException e) { return getString(R.string.security_unavailable); }
			});
			downloads.setSelectable(false); items.add(downloads);
			Preference<?> remove = addButton(R.string.security_remove_additional, 0);
			remove.setOnClickListener(p -> open(AppLockActivity.REMOVE_ADDITIONAL)); protectedItems.add(remove);
		}
		if (details.additional() || details.incomplete()) addCleanupStatus();
		Preference<?> disable = new DisablePreference(requireContext());
		addPreference(disable, false);
		disable.setOnClickListener(p -> open(AppLockActivity.DISABLE)); protectedItems.add(disable);
	}

	private void addStorage() {
		IconButtonPreference row = iconButton(R.drawable.ic_settings_storage, R.string.security_storage_title,
				p -> DataRetentionFragment.summary(requireContext()));
		row.setOnClickListener(p -> ((FragmentHandler) requireActivity()).pushFragment(new DataRetentionFragment()));
		storage = row;
		items.add(row);
	}

	private IconButtonPreference iconButton(int icon, int title, Preference.SummaryProvider<Void> summary) {
		IconButtonPreference row = new IconButtonPreference(requireContext(), icon, getString(title), summary, true);
		addPreference(row, false);
		return row;
	}

	private void helpRow(int icon, int title, int summary, int message) {
		IconButtonPreference row = new IconButtonPreference(requireContext(), icon, getString(title),
				p -> getString(summary), false);
		addPreference(row, false);
		row.setOnClickListener(p -> MotionDialogBuilder.standard(requireContext()).withPredictiveDismissal().setTitle(title).setMessage(message)
				.setPositiveButton(android.R.string.ok, null).show());
	}

	private void addCleanupStatus() {
		Preference<?> cleanup = addButton(getString(R.string.security_downloads_result), p -> {
			try { return SecurityStore.update(requireContext(), ExternalCleanupLedger::hasIncomplete)
					? getString(R.string.security_cleanup_incomplete_short) : getString(R.string.security_cleanup_idle_short); }
			catch (IOException e) { return getString(R.string.security_unavailable); }
		});
		cleanup.setSelectable(false);
		items.add(cleanup);
	}

	private static final class DisablePreference extends Preference.Runtime<Void> {
		DisablePreference(Context context) {
			super(context, null, null, context.getString(R.string.security_disable), null);
		}

		@Override public ViewType getViewType() { return ViewType.SECURITY_ACTION; }

		@Override public ViewHolder createViewHolder(ViewGroup parent) {
			TextView action = new TextView(context);
			ThemeEngine.applyStyle(action);
			int padding = Math.round(16 * context.getResources().getDisplayMetrics().density);
			action.setPaddingRelative(padding, padding, padding, padding);
			action.setGravity(Gravity.CENTER);
			action.setMinHeight(Math.round(48 * context.getResources().getDisplayMetrics().density));
			action.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
			InterfaceAppearance.serviceAction(action, false);
			return new ViewHolder(action, action, null, null);
		}

		@Override public void bindViewHolder(ViewHolder holder) {
			super.bindViewHolder(holder);
			holder.title.setTextColor(InterfaceAppearance.serviceWarningColor(context));
			holder.title.setGravity(Gravity.CENTER);
		}
	}

	@Override public void onCreateOptionsMenu(Menu menu, boolean primary) {
		menu.add(0, MENU_HELP, 0, R.string.security_limits).setIcon(R.drawable.ic_info)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
		menu.add(0, MENU_GUIDE, 1, R.string.security_guide).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
	}

	@Override public boolean onMenuItemSelected(@NonNull MenuItem item) {
		if (item.getItemId() == MENU_HELP) {
			if (com.mishiranu.dashchan.widget.CompactDialogUi.isEnabled()) {
				if (getChildFragmentManager().findFragmentByTag("pinHelp") == null) {
					new PinHelp().show(getChildFragmentManager(), "pinHelp");
				}
			} else {
				// design-exception(D1): Preserve the original PIN help layout when compact dialogs are disabled.
				new MotionDialogBuilder(requireContext()).withPredictiveDismissal().setTitle(R.string.security_limits)
						.setMessage(R.string.security_limits_summary).setPositiveButton(android.R.string.ok, null).show();
			}
			return true;
		}
		if (item.getItemId() == MENU_GUIDE) {
			NavigationUtils.openSystemBrowser(requireContext(), Uri.parse(GUIDE_URL
					+ ("ru".equals(getResources().getConfiguration().getLocales().get(0).getLanguage()) ? "" : "-English")));
			return true;
		}
		return super.onMenuItemSelected(item);
	}
	public static class PinHelp extends androidx.fragment.app.DialogFragment {
		@NonNull @Override public android.app.Dialog onCreateDialog(Bundle state) {
			android.app.Dialog dialog = com.mishiranu.dashchan.widget.PinProtectionHelp.create(requireContext());
			com.mishiranu.dashchan.widget.PredictiveBackMotion.installDialogDismissal(dialog);
			return dialog;
		}
	}

	private void button(int icon, int title, String action, String field) {
		Preference<?> item = iconButton(icon, title, p -> {
			try { return getString(SecurityStore.update(requireContext(), s -> "biometric".equals(field)
					? s.optBoolean(field) : s.has(field)) ? R.string.security_enabled : R.string.security_not_configured); }
			catch (IOException e) { return getString(R.string.security_unavailable); }
		});
		item.setOnClickListener(p -> open(action)); items.add(item);
		if (!AppLockActivity.PRIMARY.equals(action)) protectedItems.add(item);
	}
	private boolean usesPassword() {
		try { return SecurityStore.usesPassword(requireContext()); }
		catch (IOException e) { return false; }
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
		boolean enabled;
		try {
			AuthenticationPolicy.Mode mode = SecurityStore.authenticationMode(requireContext());
			Details details = details();
			if (mode != displayedMode || !details.equals(displayedDetails) || displayedVault != ProfileVault.enabled()
					|| displayedPassword != usesPassword()) populate(mode, details);
			enabled = mode != null;
		} catch (IOException e) {
			populateUnavailable();
			return;
		}
		for (Preference<?> item : protectedItems) item.setEnabled(enabled);
		try {
			if (screenshotsToggle != null) screenshotsToggle.setValue(enabled && SecurityStore.update(requireContext(), s -> s.optBoolean(SecurityStore.ALLOW_SCREENSHOTS, false)));
			if (pipToggle != null) pipToggle.setValue(enabled && SecurityStore.hidePipVideo(requireContext()));
			if (replyNotificationsToggle != null) replyNotificationsToggle.setValue(enabled && SecurityStore.hideReplyTextInBackground(requireContext()));
			if (downloadsToggle != null) {
				downloadsToggle.setValue(SecurityStore.update(requireContext(), s -> s.has("delete_downloads_uri")));
				downloadsToggle.setEnabled(enabled && SecurityStore.update(requireContext(), s -> s.has("additional")));
			}
		} catch (IOException e) {
			populateUnavailable();
			return;
		}
		for (Preference<?> item : items) item.invalidate();
	}
	@Override public void onDestroyView() {
		items.clear(); protectedItems.clear(); downloadsToggle = null; screenshotsToggle = null; pipToggle = null;
		replyNotificationsToggle = null; displayedMode = null; displayedDetails = null; storage = hero = null;
		super.onDestroyView();
	}
	@Override public void onViewStateRestored(Bundle state) {
		super.onViewStateRestored(state);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.security_title), null);
	}
}

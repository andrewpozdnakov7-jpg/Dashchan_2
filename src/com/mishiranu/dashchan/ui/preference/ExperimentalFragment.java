package com.mishiranu.dashchan.ui.preference;

import android.os.Bundle;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.preference.core.CheckPreference;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.SharedPreferences;

public class ExperimentalFragment extends PreferenceFragment {
	@Override
	protected SharedPreferences getPreferences() {
		return Preferences.PREFERENCES;
	}

	@Override
	public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);
		refreshPreferences();
	}

	@Nullable
	private CheckPreference addExperimentalToggle(ExperimentalPreferenceDescriptors.Toggle toggle) {
		return toggle.available
				? addCheck(true, toggle.key, toggle.defaultValue, toggle.titleResId, toggle.summaryResId) : null;
	}

	private void refreshPreferences() {
		if (getView() == null) {
			return;
		}
		removeAllPreferences();
		addButton(R.string.attachment_gallery, R.string.attachment_gallery_summary)
				.setOnClickListener(p -> ((FragmentHandler) requireActivity())
						.pushFragment(new AttachmentGallerySettingsFragment()));
		addCheck(true, Preferences.KEY_S24_ULTRA_ONEUI9_TOOLBAR_FIX, Preferences.DEFAULT_S24_ULTRA_ONEUI9_TOOLBAR_FIX,
				R.string.s24_ultra_oneui9_toolbar_fix, R.string.s24_ultra_oneui9_toolbar_fix_summary);
		addButton(R.string.hidden_thread, R.string.hidden_thread_summary)
				.setOnClickListener(p -> ((FragmentHandler) requireActivity())
						.pushFragment(new HiddenThreadFragment()));
		addExperimentalToggle(ExperimentalPreferenceDescriptors.lenovoTb375fcBackFix());
		addExperimentalToggle(ExperimentalPreferenceDescriptors.onePlusLe2101BackFix());
		addExperimentalToggle(ExperimentalPreferenceDescriptors.adaptiveWatcher());
		addExperimentalToggle(ExperimentalPreferenceDescriptors.cachedMediaGallery());
		addExperimentalToggle(ExperimentalPreferenceDescriptors.pixel8Android17VideoFix());
		addExperimentalToggle(ExperimentalPreferenceDescriptors.playerPreviewSpeedTypography());
		CheckPreference compactDialogs = addExperimentalToggle(ExperimentalPreferenceDescriptors.compactDialogs());
		if (compactDialogs != null) compactDialogs.setOnAfterChangeListener(p -> requireActivity().recreate());
	}

	@Override
	public void onViewStateRestored(Bundle savedInstanceState) {
		super.onViewStateRestored(savedInstanceState);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.experimental_features), null);
	}

	@Override
	public void onResume() {
		super.onResume();
		refreshPreferences();
	}

}

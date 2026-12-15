package com.mishiranu.dashchan.ui.preference;

import android.os.Bundle;
import android.view.View;
import androidx.annotation.NonNull;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.SharedPreferences;

public class AttachmentGallerySettingsFragment extends PreferenceFragment {
	@Override
	protected SharedPreferences getPreferences() {
		return Preferences.PREFERENCES;
	}

	@Override
	public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);
		addCheck(true, Preferences.KEY_ATTACHMENT_GALLERY, Preferences.DEFAULT_ATTACHMENT_GALLERY,
				R.string.attachment_gallery_use, R.string.attachment_gallery_summary);
		Preferences.AttachmentGalleryStart[] starts = Preferences.AttachmentGalleryStart.values();
		addList(Preferences.KEY_ATTACHMENT_GALLERY_START, enumList(starts, start -> start.value),
				Preferences.DEFAULT_ATTACHMENT_GALLERY_START.value, R.string.attachment_gallery_start,
				enumResList(starts, start -> start.titleResId));
		Preferences.AttachmentGalleryDownloadsView[] views = Preferences.AttachmentGalleryDownloadsView.values();
		addList(Preferences.KEY_ATTACHMENT_GALLERY_DOWNLOADS_VIEW, enumList(views, mode -> mode.value),
				Preferences.DEFAULT_ATTACHMENT_GALLERY_DOWNLOADS_VIEW.value, R.string.attachment_gallery_downloads_view,
				enumResList(views, mode -> mode.titleResId));
		Preferences.AttachmentGalleryAttachSide[] sides = Preferences.AttachmentGalleryAttachSide.values();
		addList(Preferences.KEY_ATTACHMENT_GALLERY_ATTACH_SIDE, enumList(sides, side -> side.value),
				Preferences.DEFAULT_ATTACHMENT_GALLERY_ATTACH_SIDE.value, R.string.attachment_gallery_attach_side,
				enumResList(sides, side -> side.titleResId));
		addDependency(Preferences.KEY_ATTACHMENT_GALLERY_START, Preferences.KEY_ATTACHMENT_GALLERY, true);
		addDependency(Preferences.KEY_ATTACHMENT_GALLERY_DOWNLOADS_VIEW, Preferences.KEY_ATTACHMENT_GALLERY, true);
		addDependency(Preferences.KEY_ATTACHMENT_GALLERY_ATTACH_SIDE, Preferences.KEY_ATTACHMENT_GALLERY, true);
	}

	@Override
	public void onViewStateRestored(Bundle savedInstanceState) {
		super.onViewStateRestored(savedInstanceState);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.attachment_gallery), null);
	}
}

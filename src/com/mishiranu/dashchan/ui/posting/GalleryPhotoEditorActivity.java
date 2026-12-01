package com.mishiranu.dashchan.ui.posting;

import android.content.res.Resources;
import com.mishiranu.dashchan.R;

/** Private entry to the same editor with a translucent starting window. */
public final class GalleryPhotoEditorActivity extends ExperimentalImageEditorActivity {
	@Override
	protected void onApplyThemeResource(Resources.Theme theme, int resource, boolean first) {
		super.onApplyThemeResource(theme, resource, first);
		// ThemeEngine changes the editor palette on create. Keep the launch window attributes.
		theme.applyStyle(R.style.GalleryPhotoEntryWindow, true);
	}
}

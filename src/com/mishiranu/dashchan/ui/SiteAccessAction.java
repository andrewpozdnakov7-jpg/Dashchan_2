package com.mishiranu.dashchan.ui;

import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.SiteAccess;
import com.mishiranu.dashchan.chan.soyjak.SoyjakDiagnostics;
import com.mishiranu.dashchan.chan.soyjak.SoyjakReadRecovery;
import com.mishiranu.dashchan.widget.ClickableToast;

public final class SiteAccessAction {
	private SiteAccessAction() {}

	public static void invalidate(Fragment owner, String site) {
		ViewModelProvider models = new ViewModelProvider(owner.requireActivity());
		if (SoyjakDiagnostics.CHAN_NAME.equals(site)) models.get(SoyjakReadRecovery.class).reset();
		else models.get(SiteReadRecovery.class).invalidate(site);
	}

	public static void reset(Fragment owner, String site) {
		if (!owner.isResumed() || !SiteAccess.supports(site)) return;
		invalidate(owner, site);
		ClickableToast.show(SiteAccess.reset(site) ? R.string.site_access_reset_done : R.string.site_access_reset_error);
	}
}

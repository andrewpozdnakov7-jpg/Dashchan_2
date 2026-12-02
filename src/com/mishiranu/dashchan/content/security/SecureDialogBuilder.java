package com.mishiranu.dashchan.content.security;

/** Preserves per-window protection for standard and lock-screen dialogs. */
public final class SecureDialogBuilder extends android.app.AlertDialog.Builder {
	private boolean lockProfile;
	public SecureDialogBuilder(android.content.Context context) { super(context); }
	public SecureDialogBuilder(android.content.Context context, int theme) { super(context, theme); }
	/** Only normal-process lock settings use this factory; never call from :security. */
	public static SecureDialogBuilder lock(android.content.Context context) {
		if (!com.mishiranu.dashchan.widget.InterfaceAppearance.isEnabled(context)) return new SecureDialogBuilder(context);
		SecureDialogBuilder builder = new SecureDialogBuilder(context, com.mishiranu.dashchan.R.style.Theme_Security_Presentation_Dialog);
		builder.lockProfile = true; return builder;
	}
	@Override public SecureDialogBuilder setTitle(int title) { return setTitle(getContext().getText(title)); }
	@Override public SecureDialogBuilder setTitle(CharSequence title) {
		if (lockProfile && title != null) setCustomTitle(SecurityPresentation.title(getContext(), title));
		else super.setTitle(title);
		return this;
	}
	@Override public android.app.AlertDialog create() {
		android.app.AlertDialog dialog = super.create(); AppSecurity.protectDialog(dialog);
		if (lockProfile) SecurityPresentation.dialog(dialog);
		return dialog;
	}
}

package com.mishiranu.dashchan.ui;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.ui.posting.SoyjakPostScenes;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.ThemeEngine;

/** Shows the current package status. The transfer outlives this dialog. */
public final class SoyjakPostScenesProgress extends DialogFragment {
	private static final String TAG = "soyjak-post-scenes-progress";
	private final Runnable update = this::render;
	private ProgressBar progress;
	private TextView status;

	public static void showAndDownload(Context context, FragmentManager manager) {
		if (!SoyjakPostScenes.isSupported() || !Preferences.isChanEnabled("soyjak")
				|| manager.isStateSaved() || manager.isDestroyed()) return;
		SoyjakPostScenes.download(context);
		if (manager.findFragmentByTag(TAG) == null) new SoyjakPostScenesProgress().showNow(manager, TAG);
	}

	public static CharSequence downloadedText(Context context, long bytes) {
		String current = context.getString(R.string.soyjak_scenes_size__format, bytes / 1_000_000.0);
		String total = context.getString(R.string.soyjak_scenes_size__format, SoyjakPostScenes.BYTES / 1_000_000.0);
		return context.getString(R.string.translation_package_downloading_bytes_total__format, current, total);
	}

	@Override
	@NonNull
	public Dialog onCreateDialog(Bundle savedInstanceState) {
		MotionDialogBuilder builder = MotionDialogBuilder.standard(requireContext()).withPredictiveDismissal();
		Context context = builder.getContext();
		int inset = getResources().getDimensionPixelSize(R.dimen.dialog_padding_text);
		int gap = getResources().getDimensionPixelSize(R.dimen.dialog_padding_text_half);
		LinearLayout body = new LinearLayout(context);
		body.setOrientation(LinearLayout.VERTICAL);
		body.setPadding(inset, gap, inset, gap);

		status = new TextView(context);
		status.setId(android.R.id.message);
		InterfaceAppearance.standardProgressText(status, false);
		body.addView(status, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
		ThemeEngine.applyStyle(progress);
		progress.setMax((int) SoyjakPostScenes.BYTES);
		LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		progressParams.topMargin = gap;
		body.addView(progress, progressParams);

		AlertDialog dialog = builder.setTitle(R.string.soyjak_scenes_progress_title)
				.setView(body)
				.setNegativeButton(R.string.close, null)
				.setPositiveButton(R.string.retry, null)
				.create();
		dialog.setCanceledOnTouchOutside(false);
		return dialog;
	}

	@Override
	public void onStart() {
		super.onStart();
		((AlertDialog) requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
			if (Preferences.isChanEnabled("soyjak")) SoyjakPostScenes.download(requireContext());
		});
		SoyjakPostScenes.register(update);
		render();
	}

	@Override
	public void onStop() {
		SoyjakPostScenes.unregister(update);
		super.onStop();
	}

	@Override
	public void onDestroyView() {
		super.onDestroyView();
		progress = null;
		status = null;
	}

	private void render() {
		if (progress == null || status == null) return;
		SoyjakPostScenes.Snapshot snapshot = SoyjakPostScenes.getSnapshot(requireContext());
		boolean transferring = snapshot.state == SoyjakPostScenes.State.DOWNLOADING;
		boolean installing = snapshot.state == SoyjakPostScenes.State.INSTALLING;
		progress.setVisibility(transferring || installing ? View.VISIBLE : View.GONE);
		progress.setIndeterminate(installing);
		progress.setProgress((int) snapshot.downloadedBytes);
		switch (snapshot.state) {
			case DOWNLOADING: status.setText(downloadedText(requireContext(), snapshot.downloadedBytes)); break;
			case INSTALLING: status.setText(R.string.soyjak_scenes_installing); break;
			case INSTALLED: status.setText(R.string.soyjak_scenes_installed); break;
			case FAILED: status.setText(R.string.soyjak_scenes_failed); break;
			default: status.setText(R.string.soyjak_scenes_download_summary); break;
		}
		AlertDialog dialog = (AlertDialog) requireDialog();
		dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setText(transferring || installing
				? R.string.soyjak_scenes_minimize : R.string.close);
		boolean canStart = snapshot.state == SoyjakPostScenes.State.FAILED || snapshot.state == SoyjakPostScenes.State.IDLE;
		dialog.getButton(AlertDialog.BUTTON_POSITIVE).setVisibility(canStart ? View.VISIBLE : View.GONE);
		dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(snapshot.state == SoyjakPostScenes.State.FAILED
				? R.string.retry : R.string.soyjak_scenes_download_action);
	}
}

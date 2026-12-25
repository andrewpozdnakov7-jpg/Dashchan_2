package com.mishiranu.dashchan.ui;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.StringRes;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.HiddenThreadMedia;
import com.mishiranu.dashchan.content.security.HiddenThreadSecrets;
import com.mishiranu.dashchan.util.ResourceUtils;
import java.util.WeakHashMap;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import java.io.File;
import java.util.function.BooleanSupplier;

public final class HiddenThreadUi {
	private static final WeakHashMap<TextView, Boolean> PREVIEWS = new WeakHashMap<>();
	private static final WeakHashMap<android.app.AlertDialog, Boolean> DIALOGS = new WeakHashMap<>();

	private HiddenThreadUi() {}

	public static Activity activity(Context context) {
		while (context instanceof android.content.ContextWrapper wrapper) {
			if (context instanceof Activity activity) return activity;
			Context base = wrapper.getBaseContext();
			if (base == context) break;
			context = base;
		}
		return null;
	}

	public static android.app.AlertDialog protect(android.app.AlertDialog dialog) {
		DIALOGS.put(dialog, true);
		com.mishiranu.dashchan.content.security.AppSecurity.protectDialog(dialog);
		return dialog;
	}

	public static void clearPresentation() {
		for (var dialog : DIALOGS.keySet()) {
			if (dialog.isShowing()) dialog.dismiss();
		}
		DIALOGS.clear();
		for (TextView view : PREVIEWS.keySet()) {
			view.setVisibility(View.GONE);
			view.setText(null);
			view.setOnClickListener(null);
		}
		PREVIEWS.clear();
	}

	public static MotionDialogBuilder dialog(Context context) {
		return MotionDialogBuilder.standard(context).withPredictiveDismissal();
	}

	public static LinearLayout fields(Context context) {
		LinearLayout layout = new LinearLayout(context);
		layout.setOrientation(LinearLayout.VERTICAL);
		int padding = Math.round(24 * ResourceUtils.obtainDensity(context));
		layout.setPadding(padding, 0, padding, 0);
		layout.setSaveFromParentEnabled(false);
		return layout;
	}

	public static EditText input(LinearLayout layout, @StringRes int hint, boolean secret, boolean multiline) {
		EditText field = new EditText(layout.getContext());
		field.setHint(hint);
		field.setSaveEnabled(false);
		field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
		if (Build.VERSION.SDK_INT >= 30) field.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
		field.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD
				: multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
				: InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
		field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(multiline
				? HiddenThreadMedia.MAX_TEXT_LENGTH : HiddenThreadSecrets.MAX_SECRET_LENGTH)});
		if (multiline) field.setMaxLines(6);
		layout.addView(field);
		return field;
	}

	private static boolean canShow(Activity activity, BooleanSupplier current) {
		return activity != null && !activity.isFinishing() && !activity.isDestroyed()
				&& current.getAsBoolean() && HiddenThreadMedia.available(activity);
	}

	public static void read(Activity activity, File file, BooleanSupplier current) {
		long generation = HiddenThreadMedia.generation();
		BooleanSupplier valid = () -> current.getAsBoolean() && generation == HiddenThreadMedia.generation();
		HiddenThreadMedia.scan(activity, file, null, false, scan -> {
			if (!canShow(activity, valid)) return;
			switch (scan.status()) {
				case FOUND -> show(activity, scan.result());
				case NOT_FOUND -> password(activity, file, valid);
				case BUSY -> ClickableToast.show(R.string.hidden_thread_busy);
				case UNAVAILABLE -> ClickableToast.show(R.string.hidden_thread_unavailable);
			}
		});
	}

	private static void password(Activity activity, File file, BooleanSupplier current) {
		LinearLayout fields = fields(activity);
		EditText password = input(fields, R.string.hidden_thread_password, true, false);
		android.widget.CheckBox remember = new android.widget.CheckBox(activity);
		remember.setText(R.string.hidden_thread_remember);
		remember.setSaveEnabled(false);
		fields.addView(remember);
		protect(dialog(activity).setTitle(R.string.hidden_thread_read).setMessage(R.string.hidden_thread_not_found)
				.setView(fields).setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(R.string.hidden_thread_read, (dialog, which) -> {
					String value = password.getText().toString();
					password.getText().clear();
					if (value.isEmpty() || !canShow(activity, current)) return;
					HiddenThreadMedia.scan(activity, file, value, remember.isChecked(), scan -> {
						if (!canShow(activity, current)) return;
						if (scan.status() == HiddenThreadMedia.Status.FOUND) {
							show(activity, scan.result());
						} else {
							ClickableToast.show(scan.status() == HiddenThreadMedia.Status.NOT_FOUND
									? R.string.hidden_thread_not_found : R.string.hidden_thread_unavailable);
						}
					});
				}).create()).show();
	}

	public static String text(Context context, HiddenThreadMedia.Result result) {
		String text = result.text();
		if (result.fileCount() > 0) {
			String details = context.getString(R.string.hidden_thread_has_files, result.fileCount());
			text = text.isEmpty() ? details : text + "\n\n" + details;
		}
		return text;
	}

	public static void show(Activity activity, HiddenThreadMedia.Result result) {
		if (!canShow(activity, () -> true)) return;
		var dialog = dialog(activity).setTitle(R.string.hidden_thread)
				.setMessage(text(activity, result)).setPositiveButton(android.R.string.ok, null).create();
		protect(dialog).show();
	}

	public static void bindPreview(TextView view, HiddenThreadMedia.Result result, Runnable open) {
		if (result == null || !HiddenThreadMedia.available(view.getContext())) {
			PREVIEWS.remove(view);
			view.setVisibility(View.GONE);
			view.setText(null);
			view.setOnClickListener(null);
			return;
		}
		PREVIEWS.put(view, true);
		view.setMaxLines(2);
		view.setEllipsize(TextUtils.TruncateAt.END);
		view.setText(view.getContext().getString(R.string.hidden_thread_preview, text(view.getContext(), result)));
		view.setOnClickListener(v -> open.run());
		view.setVisibility(View.VISIBLE);
	}
}

package com.mishiranu.dashchan.ui.posting.dialog;

import android.app.AlertDialog;
import android.app.Dialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.ArrayList;
import java.util.List;

public final class NewsCategoryDialog extends DialogFragment {
	private static final String TAG = NewsCategoryDialog.class.getName();
	private static final String OPTIONS = "options";
	private static final String MANUAL = "manual";
	public static final String RESULT = TAG + ".result";
	public static final String CATEGORY = "category";

	public static void show(FragmentManager manager, List<String> options, String category) {
		if (!manager.isStateSaved() && manager.findFragmentByTag(TAG) == null) {
			create(options, category, false).showNow(manager, TAG);
		}
	}

	private static NewsCategoryDialog create(List<String> options, String category, boolean manual) {
		Bundle arguments = new Bundle();
		arguments.putStringArrayList(OPTIONS, new ArrayList<>(options));
		arguments.putString(CATEGORY, category);
		arguments.putBoolean(MANUAL, manual);
		NewsCategoryDialog dialog = new NewsCategoryDialog();
		dialog.setArguments(arguments);
		return dialog;
	}

	@NonNull
	@Override
	public Dialog onCreateDialog(Bundle savedInstanceState) {
		Bundle arguments = requireArguments();
		String category = arguments.getString(CATEGORY, "").trim();
		MotionDialogBuilder builder = MotionDialogBuilder.standard(requireContext())
				.withPredictiveDismissal().setTitle(R.string.onechan_category);
		builder.setNegativeButton(android.R.string.cancel, null);
		if (!arguments.getBoolean(MANUAL)) {
			ArrayList<String> options = arguments.getStringArrayList(OPTIONS);
			ArrayList<String> values = new ArrayList<>(options);
			values.add(0, "");
			String[] labels = values.toArray(new String[0]);
			labels[0] = getString(R.string.onechan_category_none);
			return builder.setSingleChoiceItems(labels, values.indexOf(category),
					(dialog, which) -> {
						publishCategory(values.get(which));
						dismiss();
					}).setNeutralButton(R.string.onechan_category_manual, (dialog, which) -> {
						FragmentManager manager = getParentFragmentManager();
						dismiss();
						create(options, category, true).show(manager, TAG);
					}).create();
		}

		EditText input = new EditText(builder.getContext());
		ThemeEngine.applyStyle(input);
		input.setId(android.R.id.edit);
		input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
		input.setSingleLine(true);
		input.setText(category);
		input.setSelection(input.length());
		input.requestFocus();
		AlertDialog dialog = builder.setInputView(input)
				.setPositiveButton(android.R.string.ok, (d, which) -> publishCategory(input.getText().toString().trim()))
				.create();
		Window window = dialog.getWindow();
		if (window != null) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
		return dialog;
	}

	private void publishCategory(String category) {
		Bundle result = new Bundle();
		result.putString(CATEGORY, category);
		getParentFragmentManager().setFragmentResult(RESULT, result);
	}
}

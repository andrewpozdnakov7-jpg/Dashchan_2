package com.mishiranu.dashchan.ui.preference;

import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.fragment.app.FragmentManager;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.media.PlaybackSpeed;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.ArrayList;
import java.util.HashSet;

public final class PlaybackSpeedDialog {
	private static final int SLOW_PROGRESS_MAX = 99;
	private static final int PROGRESS_MAX = 189;
	private static final int MAX_PRESETS = 12;

	public interface Callback {
		void onPlaybackSpeedSelected(int playbackSpeed);
	}

	public interface PresetsCallback {
		void onPlaybackSpeedPresetsSelected(int[] playbackSpeeds);
	}

	private PlaybackSpeedDialog() {}

	public static String formatPlaybackSpeed(int playbackSpeed) {
		return PlaybackSpeed.format(playbackSpeed);
	}

	public static String formatPlaybackSpeedSummary(Context context, int playbackSpeed) {
		return context.getString(R.string.playback_speed_percent__format,
				playbackSpeed / 10, formatPlaybackSpeed(playbackSpeed));
	}

	public static String formatPlaybackSpeedPresets(int[] playbackSpeeds) {
		StringBuilder builder = new StringBuilder();
		for (int playbackSpeed : playbackSpeeds) {
			if (builder.length() > 0) {
				builder.append(" \u2022 ");
			}
			builder.append(playbackSpeed / 10).append('%');
		}
		return builder.toString();
	}

	private static void addPlaybackSpeedPresetRow(Context context, LinearLayout rows, Button addButton,
			int playbackSpeed) {
		if (rows.getChildCount() >= MAX_PRESETS) {
			return;
		}
		float density = ResourceUtils.obtainDensity(context);
		LinearLayout row = new LinearLayout(context);
		row.setGravity(Gravity.CENTER_VERTICAL);

		EditText input = new EditText(context);
		ThemeEngine.applyStyle(input);
		input.setSingleLine(true);
		input.setInputType(InputType.TYPE_CLASS_NUMBER);
		if (playbackSpeed > 0) {
			input.setText(Integer.toString(playbackSpeed / 10));
			input.setSelectAllOnFocus(true);
		}
		row.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

		TextView percent = new TextView(context);
		ThemeEngine.applyStyle(percent);
		percent.setText("%");
		percent.setPadding(Math.round(8f * density), 0, Math.round(4f * density), 0);
		row.addView(percent, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));

		Button remove = new Button(context, null, android.R.attr.borderlessButtonStyle);
		ThemeEngine.applyStyle(remove);
		remove.setText("\u2212");
		remove.setContentDescription(context.getString(R.string.delete));
		remove.setOnClickListener(v -> {
			if (rows.getChildCount() > 1) {
				rows.removeView(row);
				InterfaceAppearance.standardCustomRows(rows);
				addButton.setEnabled(true);
			} else {
				input.setText("");
				input.requestFocus();
			}
		});
		row.addView(remove, new LinearLayout.LayoutParams(Math.round(48f * density),
				ViewGroup.LayoutParams.WRAP_CONTENT));
		rows.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		InterfaceAppearance.standardCustomContent(row);
		InterfaceAppearance.standardCustomAction(remove, false);
		InterfaceAppearance.standardCustomRows(rows);
		addButton.setEnabled(rows.getChildCount() < MAX_PRESETS);
		if (playbackSpeed <= 0) {
			input.requestFocus();
		}
	}

	private static int[] readPlaybackSpeedPresets(Context context, LinearLayout rows) {
		ArrayList<Integer> presets = new ArrayList<>();
		HashSet<Integer> unique = new HashSet<>();
		for (int i = 0; i < rows.getChildCount(); i++) {
			LinearLayout row = (LinearLayout) rows.getChildAt(i);
			EditText input = (EditText) row.getChildAt(0);
			int percent;
			try {
				percent = Integer.parseInt(input.getText().toString());
			} catch (NumberFormatException e) {
				percent = 0;
			}
			if (percent < 1 || percent > 1000 || !unique.add(percent)) {
				input.setError(context.getString(R.string.playback_speed_presets_error));
				input.requestFocus();
				return null;
			}
			presets.add(percent * 10);
		}
		if (presets.isEmpty()) {
			return null;
		}
		int[] result = new int[presets.size()];
		for (int i = 0; i < presets.size(); i++) {
			result[i] = presets.get(i);
		}
		return result;
	}

	public static void showPresets(FragmentManager fragmentManager, int[] playbackSpeeds,
			PresetsCallback callback) {
		new InstanceDialog(fragmentManager, PlaybackSpeedDialog.class.getName() + ":presets", provider -> {
			Context context = provider.getContext();
			float density = ResourceUtils.obtainDensity(context);
			int horizontalPadding = Math.round(24f * density);
			int verticalPadding = Math.round(8f * density);
			LinearLayout layout = new LinearLayout(context);
			layout.setOrientation(LinearLayout.VERTICAL);
			layout.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding);
			ScrollView scrollView = new ScrollView(context);
			scrollView.addView(layout, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			TextView label = new TextView(context);
			ThemeEngine.applyStyle(label);
			label.setText(R.string.playback_speed_presets_input);
			layout.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			LinearLayout rows = new LinearLayout(context);
			rows.setOrientation(LinearLayout.VERTICAL);
			layout.addView(rows, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			Button addButton = new Button(context, null, android.R.attr.borderlessButtonStyle);
			ThemeEngine.applyStyle(addButton);
			addButton.setText(R.string.add_playback_speed_preset);
			addButton.setOnClickListener(v -> addPlaybackSpeedPresetRow(context, rows, addButton, 0));
			for (int playbackSpeed : playbackSpeeds) {
				addPlaybackSpeedPresetRow(context, rows, addButton, playbackSpeed);
			}
			layout.addView(addButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			TextView warning = new TextView(context);
			ThemeEngine.applyStyle(warning);
			warning.setText(R.string.playback_speed_presets_limit);
			warning.setTextColor(ThemeEngine.getTheme(context).meta);
			layout.addView(warning, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			InterfaceAppearance.standardCustomCaption(warning);
			// Each dynamic row already owns its field/percent/text-action roles.
			InterfaceAppearance.standardCustomContent(layout, rows);
			InterfaceAppearance.standardCustomStack(layout);
			InterfaceAppearance.standardFieldLabel(label);
			AlertDialog dialog = MotionDialogBuilder.standard(context).withPredictiveDismissal()
					.setTitle(R.string.playback_speed_presets)
					.setView(scrollView)
					.setNegativeButton(android.R.string.cancel, null)
					.setNeutralButton(R.string.restore_defaults, null)
					.setPositiveButton(android.R.string.ok, null)
					.create();
			InterfaceAppearance.standardCustomDialogContent(dialog, scrollView);
			dialog.setOnShowListener(d -> {
				dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
					rows.removeAllViews();
					for (int playbackSpeed : Preferences.getDefaultVideoPlaybackSpeedPresets()) {
						addPlaybackSpeedPresetRow(context, rows, addButton, playbackSpeed);
					}
				});
				dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
					int[] presets = readPlaybackSpeedPresets(context, rows);
					if (presets != null) {
						callback.onPlaybackSpeedPresetsSelected(presets);
						dialog.dismiss();
					}
				});
			});
			return dialog;
		});
	}

	private static int progressToPercent(int progress) {
		return progress <= SLOW_PROGRESS_MAX ? progress + 1
				: 100 + (progress - SLOW_PROGRESS_MAX) * 10;
	}

	private static int percentToProgress(int percent) {
		percent = Math.max(1, Math.min(percent, 1000));
		return percent <= 100 ? percent - 1
				: SLOW_PROGRESS_MAX + Math.round((percent - 100) / 10f);
	}

	public static void show(FragmentManager fragmentManager, int playbackSpeed, Callback callback) {
		showExact(fragmentManager, playbackSpeed, R.string.playback_speed, PlaybackSpeed.NORMAL,
				R.string.restore_defaults, callback);
	}

	public static void showHoldSpeed(FragmentManager fragmentManager, int playbackSpeed, Callback callback) {
		showExact(fragmentManager, playbackSpeed, R.string.video_hold_speed, Preferences.DEFAULT_VIDEO_HOLD_SPEED,
				R.string.popup_reset, callback);
	}

	private static void showExact(FragmentManager fragmentManager, int playbackSpeed, int titleResId,
			int resetSpeed, int resetLabelResId, Callback callback) {
		new InstanceDialog(fragmentManager, PlaybackSpeedDialog.class.getName(), provider -> {
			Context context = provider.getContext();
			float density = ResourceUtils.obtainDensity(context);
			int horizontalPadding = Math.round(24f * density);
			int verticalPadding = Math.round(8f * density);
			LinearLayout layout = new LinearLayout(context);
			layout.setOrientation(LinearLayout.VERTICAL);
			layout.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding);

			TextView label = new TextView(context);
			ThemeEngine.applyStyle(label);
			label.setText(R.string.playback_speed_percent);
			layout.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			int initialPercent = Math.max(1, Math.min(playbackSpeed / 10, 1000));
			EditText input = new EditText(context);
			ThemeEngine.applyStyle(input);
			input.setSingleLine(true);
			input.setInputType(InputType.TYPE_CLASS_NUMBER);
			input.setText(Integer.toString(initialPercent));
			input.setSelectAllOnFocus(true);
			layout.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			SeekBar seekBar = new SeekBar(context);
			seekBar.setMax(PROGRESS_MAX);
			seekBar.setProgress(percentToProgress(initialPercent));
			seekBar.setContentDescription(context.getString(R.string.playback_speed));
			layout.addView(seekBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			TextView warning = new TextView(context);
			ThemeEngine.applyStyle(warning);
			warning.setText(R.string.playback_speed_extreme_warning);
			warning.setTextColor(ThemeEngine.getTheme(context).meta);
			layout.addView(warning, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));

			seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
				@Override
				public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
					if (fromUser) {
						input.setText(Integer.toString(progressToPercent(progress)));
						input.setSelection(input.length());
					}
				}

				@Override
				public void onStartTrackingTouch(SeekBar seekBar) {}

				@Override
				public void onStopTrackingTouch(SeekBar seekBar) {}
			});
			input.addTextChangedListener(new TextWatcher() {
				@Override
				public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

				@Override
				public void onTextChanged(CharSequence s, int start, int before, int count) {
					try {
						int percent = Integer.parseInt(s.toString());
						if (percent >= 1 && percent <= 1000) {
							seekBar.setProgress(percentToProgress(percent));
							input.setError(null);
						}
					} catch (NumberFormatException e) {
						// The positive button performs final validation.
					}
				}

				@Override
				public void afterTextChanged(Editable s) {}
			});

			InterfaceAppearance.standardCustomCaption(warning);
			InterfaceAppearance.standardCustomContent(layout);
			InterfaceAppearance.standardCustomStack(layout);
			InterfaceAppearance.standardFieldLabel(label);
			AlertDialog dialog = MotionDialogBuilder.standard(context).withPredictiveDismissal()
					.setTitle(titleResId)
					.setView(layout)
					.setNegativeButton(android.R.string.cancel, null)
					.setNeutralButton(resetLabelResId, null)
					.setPositiveButton(android.R.string.ok, null)
					.create();
			InterfaceAppearance.standardCustomDialogContent(dialog, layout);
			dialog.setOnShowListener(d -> {
				dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
					input.setText(Integer.toString(resetSpeed / PlaybackSpeed.ONE_PERCENT));
					input.setSelection(input.length());
				});
				dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
					int percent;
					try {
						percent = Integer.parseInt(input.getText().toString());
					} catch (NumberFormatException e) {
						percent = 0;
					}
					if (percent < 1 || percent > 1000) {
						input.setError(context.getString(R.string.playback_speed_percent));
						return;
					}
					callback.onPlaybackSpeedSelected(percent * 10);
					dialog.dismiss();
				});
			});
			return dialog;
		});
	}
}

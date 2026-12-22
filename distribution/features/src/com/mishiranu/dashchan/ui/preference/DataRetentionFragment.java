package com.mishiranu.dashchan.ui.preference;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.content.DataRetention.Category;
import com.mishiranu.dashchan.content.DataRetention.Mode;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.preference.core.CheckPreference;
import com.mishiranu.dashchan.ui.preference.core.IconButtonPreference;
import com.mishiranu.dashchan.ui.preference.core.Preference;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import java.util.ArrayList;
import java.util.EnumMap;

/** Separate settings page, independent of the application's optional PIN. */
public final class DataRetentionFragment extends PreferenceFragment {
	private static final int MENU_HELP = 0x6201;
	private final EnumMap<Category, Preference<Void>> rows = new EnumMap<>(Category.class);
	private Preference<Void> manualNote;

	@Override protected SharedPreferences getPreferences() { return Preferences.PREFERENCES; }
	@Override protected boolean groupSettingsRows() { return true; }
	@Override protected boolean isStandalonePreference(Preference<?> preference) { return preference == manualNote; }

	public static int changedCount() {
		int count = 0;
		for (Category category : Category.values()) {
			if (DataRetention.get(category) != Mode.DEFAULT) count++;
		}
		return count;
	}

	public static CharSequence summary(Context context) {
		int count = changedCount();
		return count == 0 ? context.getString(R.string.security_storage_summary)
				: context.getResources().getQuantityString(R.plurals.security_storage_changed, count, count);
	}

	@Override public void onViewCreated(@NonNull View view, Bundle state) {
		super.onViewCreated(view, state);
		addHeader(R.string.security_storage_cache);
		addCategoryRow(Category.MEDIA);
		addCategoryRow(Category.MEDIA_THUMBNAILS);
		addCategoryRow(Category.ATTACHMENT_THUMBNAILS);
		addCategoryRow(Category.THREADS);
		if (BuildConfig.ENABLE_LOCAL_TRANSLATION) addCategoryRow(Category.TRANSLATIONS);
		addHeader(R.string.security_storage_history_diagnostics);
		addCategoryRow(Category.HISTORY);
		addCategoryRow(Category.DIAGNOSTICS);
		addHeader(R.string.security_storage_manual);
		addPendingManualRow(R.drawable.ic_star_outline, R.string.security_storage_manual_favorites);
		addPendingManualRow(R.drawable.ic_local_library, R.string.security_storage_manual_archives);
		addPendingManualRow(R.drawable.ic_file_download, R.string.security_storage_manual_downloads);
		manualNote = addButton(null, getString(R.string.security_storage_manual_note));
		manualNote.setSelectable(false);
	}

	private void addPendingManualRow(int icon, int title) {
		CheckPreference preference = addCheck(false, null, true, title, R.string.security_storage_pending)
				.asSwitch().withIcon(icon);
		preference.setEnabled(false);
	}

	private void addCategoryRow(Category category) {
		IconButtonPreference row = new IconButtonPreference(requireContext(), icon(category), getString(title(category)),
				p -> categorySummary(category), true);
		rows.put(category, row);
		addPreference(row, false);
		if (category.supports(Mode.FIVE_MINUTES)) {
			row.setOnClickListener(p -> new ModeDialog(category).show(getChildFragmentManager(), "retention-mode"));
		} else row.setEnabled(false);
	}

	private CharSequence categorySummary(Category category) {
		if (!category.supports(Mode.FIVE_MINUTES)) return getString(R.string.security_storage_pending);
		Mode mode = DataRetention.get(category);
		String label = mode == Mode.DEFAULT && category == Category.ATTACHMENT_THUMBNAILS
				? getString(R.string.security_storage_default_size, Preferences.getAttachmentThumbnailsCacheSize())
				: getString(modeTitle(category, mode));
		return DataRetention.mayHaveOldCache(category) ? label + "\n" + getString(R.string.security_storage_older_cache) : label;
	}

	private static int title(Category category) {
		return switch (category) {
			case MEDIA -> R.string.security_storage_media;
			case MEDIA_THUMBNAILS -> R.string.security_storage_thumbnails;
			case ATTACHMENT_THUMBNAILS -> R.string.security_storage_attachment_thumbnails;
			case THREADS -> R.string.security_storage_threads;
			case TRANSLATIONS -> R.string.security_storage_translations;
			case HISTORY -> R.string.security_storage_history;
			case DIAGNOSTICS -> R.string.security_storage_diagnostics;
		};
	}

	private static int description(Category category) {
		return switch (category) {
			case MEDIA -> R.string.security_storage_media_description;
			case MEDIA_THUMBNAILS -> R.string.security_storage_thumbnails_description;
			case ATTACHMENT_THUMBNAILS -> R.string.security_storage_attachment_description;
			case THREADS -> R.string.security_storage_threads_description;
			case TRANSLATIONS -> R.string.security_storage_translations_description;
			case HISTORY -> R.string.security_storage_history_description;
			case DIAGNOSTICS -> R.string.security_storage_diagnostics_description;
		};
	}

	private static int icon(Category category) {
		return switch (category) {
			case MEDIA -> R.drawable.ic_settings_home_media;
			case MEDIA_THUMBNAILS -> R.drawable.ic_photo_library;
			case ATTACHMENT_THUMBNAILS -> R.drawable.ic_attach_gallery_folder;
			case THREADS -> R.drawable.ic_settings_home_contents;
			case TRANSLATIONS -> R.drawable.ic_translate;
			case HISTORY -> R.drawable.ic_history;
			case DIAGNOSTICS -> R.drawable.ic_insert_drive_file;
		};
	}

	private static int modeTitle(Category category, Mode mode) {
		return switch (mode) {
			case DEFAULT -> category == Category.HISTORY ? R.string.security_storage_save : R.string.security_storage_default;
			case MEMORY_ONLY -> R.string.security_storage_memory;
			case DISABLED -> R.string.security_storage_disabled;
			case FIVE_MINUTES -> R.string.security_storage_five_minutes;
			case FIFTEEN_MINUTES -> R.string.security_storage_fifteen_minutes;
			case ONE_HOUR -> R.string.security_storage_one_hour;
			case ONE_DAY -> R.string.security_storage_one_day;
		};
	}

	private void apply(Category category, Mode mode, boolean clear) {
		if (!DataRetention.set(category, mode)) {
			ClickableToast.show(R.string.security_storage_save_failed);
			return;
		}
		refreshRows();
		if (clear) clearExisting(category);
	}

	private void clearExisting(Category category) {
		Preference<Void> row = rows.get(category);
		if (row != null) row.setEnabled(false);
		DataRetention.clearExisting(category, success -> {
			if (isAdded() && getView() != null) {
				Preference<Void> current = rows.get(category);
				if (current != null) current.setEnabled(category.supports(Mode.FIVE_MINUTES));
				refreshRows();
				ClickableToast.show(success ? R.string.security_storage_cleared : R.string.security_storage_clear_failed);
			}
		});
	}

	private void refreshRows() { for (Preference<Void> row : rows.values()) row.invalidate(); }

	@Override public void onResume() { super.onResume(); refreshRows(); }
	@Override public void onDestroyView() { rows.clear(); manualNote = null; super.onDestroyView(); }
	@Override public void onViewStateRestored(Bundle state) {
		super.onViewStateRestored(state);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.security_storage_title), null);
	}

	@Override public void onCreateOptionsMenu(Menu menu, boolean primary) {
		menu.add(0, MENU_HELP, 0, R.string.security_storage_help_title).setIcon(R.drawable.ic_info)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
	}

	@Override public boolean onMenuItemSelected(@NonNull MenuItem item) {
		if (item.getItemId() == MENU_HELP) {
			new HelpDialog().show(getChildFragmentManager(), "retention-help");
			return true;
		}
		return super.onMenuItemSelected(item);
	}

	public static final class HelpDialog extends DialogFragment {
		@NonNull @Override public AlertDialog onCreateDialog(Bundle state) {
			return MotionDialogBuilder.standard(requireContext()).setTitle(R.string.security_storage_help_title)
					.setMessage(R.string.security_storage_help).setPositiveButton(android.R.string.ok, null).create();
		}
	}

	public static final class ModeDialog extends DialogFragment {
		private Mode selected;

		public ModeDialog() {}
		ModeDialog(Category category) {
			Bundle arguments = new Bundle();
			arguments.putString("category", category.name());
			setArguments(arguments);
		}

		@NonNull @Override public AlertDialog onCreateDialog(Bundle state) {
			Category category = Category.valueOf(requireArguments().getString("category"));
			Mode current = DataRetention.get(category);
			ArrayList<Mode> options = new ArrayList<>();
			for (Mode mode : Mode.values()) if (category.supports(mode)) options.add(mode);
			selected = state != null ? Mode.valueOf(state.getString("mode", current.name())) : current;
			if (!options.contains(selected)) selected = current;
			CharSequence[] labels = new CharSequence[options.size()];
			for (int i = 0; i < labels.length; i++) labels[i] = getString(modeTitle(category, options.get(i)));
			MotionDialogBuilder builder = MotionDialogBuilder.standard(requireContext());
			builder.setTitle(title(category));
			if (InterfaceAppearance.isEnabled(builder.getContext())) {
				Context context = builder.getContext();
				int inset = Math.round(24 * context.getResources().getDisplayMetrics().density);
				LinearLayout header = new LinearLayout(context);
				header.setOrientation(LinearLayout.VERTICAL);
				header.setPaddingRelative(inset, inset, inset, Math.round(8 * context.getResources().getDisplayMetrics().density));
				TextView title = new TextView(context);
				title.setId(R.id.standard_dialog_title);
				title.setText(title(category));
				InterfaceAppearance.standardDialogTitle(title);
				header.addView(title);
				TextView summary = new TextView(context);
				summary.setText(description(category));
				InterfaceAppearance.standardDescription(summary);
				header.addView(summary);
				// The standard single-choice list retains its native rows and selection. Its header explains the category.
				builder.setCustomTitle(header);
			}
			builder.setNegativeButton(android.R.string.cancel, null)
					.setSingleChoiceItems(labels, options.indexOf(selected), (dialog, index) -> selected = options.get(index))
					.setPositiveButton(R.string.security_storage_apply, (dialog, which) -> {
						Fragment parent = getParentFragment();
						if (!(parent instanceof DataRetentionFragment owner)) return;
						if (selected == Mode.MEMORY_ONLY && DataRetention.get(category) != Mode.MEMORY_ONLY) {
							new ClearDialog(category, true).show(owner.getChildFragmentManager(), "retention-clear");
						} else owner.apply(category, selected, false);
					});
			if (DataRetention.mayHaveOldCache(category)) {
				builder.setNeutralButton(R.string.security_storage_clear_existing, (dialog, which) -> {
					Fragment parent = getParentFragment();
					if (parent instanceof DataRetentionFragment owner) {
						new ClearDialog(category, false).show(owner.getChildFragmentManager(), "retention-clear");
					}
				});
			}
			return builder.create();
		}

		@Override public void onSaveInstanceState(@NonNull Bundle outState) {
			super.onSaveInstanceState(outState);
			if (selected != null) outState.putString("mode", selected.name());
		}
	}

	public static final class ClearDialog extends DialogFragment {
		public ClearDialog() {}
		ClearDialog(Category category, boolean changeMode) {
			Bundle arguments = new Bundle();
			arguments.putString("category", category.name());
			arguments.putBoolean("change_mode", changeMode);
			setArguments(arguments);
		}

		@NonNull @Override public AlertDialog onCreateDialog(Bundle state) {
			Category category = Category.valueOf(requireArguments().getString("category"));
			boolean changeMode = requireArguments().getBoolean("change_mode");
			MotionDialogBuilder builder = MotionDialogBuilder.standard(requireContext(), true);
			return builder.setTitle(getString(R.string.security_storage_clear_title, getString(title(category))))
					.setMessage(changeMode ? R.string.security_storage_clear_message : R.string.security_storage_clear_existing_message)
					.setNegativeButton(changeMode ? R.string.security_storage_keep_existing : android.R.string.cancel, (dialog, which) -> {
						if (changeMode && getParentFragment() instanceof DataRetentionFragment owner) {
							owner.apply(category, Mode.MEMORY_ONLY, false);
						}
					})
					.setPositiveButton(R.string.clear, (dialog, which) -> {
						if (getParentFragment() instanceof DataRetentionFragment owner) {
							if (changeMode) owner.apply(category, Mode.MEMORY_ONLY, true);
							else owner.clearExisting(category);
						}
					}).create();
		}
	}
}

package com.mishiranu.dashchan.ui.preference.core;

import com.mishiranu.dashchan.widget.InterfaceAppearance;

import com.mishiranu.dashchan.util.AuditDiagnostics;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.DialogFragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.ui.ContentFragment;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.DividerItemDecoration;
import com.mishiranu.dashchan.widget.ExpandedLayout;
import com.mishiranu.dashchan.widget.PaddedRecyclerView;
import com.mishiranu.dashchan.widget.PredictiveBackMotion;
import com.mishiranu.dashchan.widget.SimpleViewHolder;
import com.mishiranu.dashchan.widget.SettingsTextAppearance;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.widget.ViewFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

public abstract class PreferenceFragment extends ContentFragment {
	private static final String EXTRA_SEARCH_TARGET_KEY = "preferenceSearchTargetKey";
	private static final String EXTRA_SEARCH_TARGET_TITLE = "preferenceSearchTargetTitle";

	private final ArrayList<Preference<?>> preferences = new ArrayList<>();
	private final HashSet<Preference<?>> persistent = new HashSet<>();
	private final ArrayList<Dependency> dependencies = new ArrayList<>();

	private RecyclerView recyclerView;

	private static abstract class Dependency {
		public final String key, dependencyKey;
		public final boolean positive;

		public Dependency(String key, String dependencyKey, boolean positive) {
			this.key = key;
			this.dependencyKey = dependencyKey;
			this.positive = positive;
		}

		public abstract boolean checkDependency(Preference<?> dependencyPreference);
	}

	private static class BooleanDependency extends Dependency {
		public BooleanDependency(String key, String dependencyKey, boolean positive) {
			super(key, dependencyKey, positive);
		}

		@Override
		public boolean checkDependency(Preference<?> dependencyPreference) {
			if (dependencyPreference instanceof CheckPreference) {
				return ((CheckPreference) dependencyPreference).getValue() == positive;
			}
			return false;
		}
	}

	private static class StringDependency extends Dependency {
		private final HashSet<String> values = new HashSet<>();

		public StringDependency(String key, String dependencyKey, boolean positive, String... values) {
			super(key, dependencyKey, positive);
			Collections.addAll(this.values, values);
		}

		@Override
		public boolean checkDependency(Preference<?> dependencyPreference) {
			String value;
			if (dependencyPreference instanceof EditPreference) {
				value = ((EditPreference) dependencyPreference).getValue();
			} else if (dependencyPreference instanceof ListPreference) {
				value = ((ListPreference) dependencyPreference).getValue();
			} else {
				return false;
			}
			return values.contains(value) == positive;
		}
	}

	protected abstract SharedPreferences getPreferences();

	protected boolean groupSettingsRows() { return false; }

	protected boolean isStandalonePreference(Preference<?> preference) { return false; }

	@Override
	public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
		recyclerView = new PaddedRecyclerView(container.getContext());
		recyclerView.setId(android.R.id.list);
		recyclerView.setMotionEventSplittingEnabled(false);
		recyclerView.setVerticalScrollBarEnabled(true);
		recyclerView.setClipToPadding(false);
		recyclerView.setLayoutManager(new LinearLayoutManager(container.getContext()));
		recyclerView.setAdapter(new Adapter());
		recyclerView.addItemDecoration(new DividerItemDecoration(recyclerView.getContext(), (c, position) -> {
			Preference<?> current = preferences.get(position);
			Preference<?> next = preferences.size() > position + 1 ? preferences.get(position + 1) : null;
			if (groupSettingsRows() && InterfaceAppearance.isEnabled(recyclerView.getContext())) return c.need(false);
			boolean need = !(current instanceof HeaderPreference) &&
					!(current instanceof CategoryPreference) && !(next instanceof CategoryPreference);
			return c.need(need);
		}));
		ExpandedLayout layout = new ExpandedLayout(container.getContext(), true);
		layout.addView(recyclerView, ExpandedLayout.LayoutParams.MATCH_PARENT,
				ExpandedLayout.LayoutParams.MATCH_PARENT);
		InterfaceAppearance.standardPage(layout);
		return layout;
	}

	public static void putSearchTarget(Bundle arguments, String key, CharSequence title) {
		arguments.putString(EXTRA_SEARCH_TARGET_KEY, key);
		arguments.putCharSequence(EXTRA_SEARCH_TARGET_TITLE, title);
	}

	@Override
	public void onViewStateRestored(Bundle savedInstanceState) {
		super.onViewStateRestored(savedInstanceState);

		// Reveal the search result only after subclasses have populated their preferences
		// and the framework has restored the list's previous scroll position.
		Bundle arguments = getArguments();
		if (arguments != null && arguments.containsKey(EXTRA_SEARCH_TARGET_TITLE)) {
			String key = arguments.getString(EXTRA_SEARCH_TARGET_KEY);
			CharSequence title = arguments.getCharSequence(EXTRA_SEARCH_TARGET_TITLE);
			arguments.remove(EXTRA_SEARCH_TARGET_KEY);
			arguments.remove(EXTRA_SEARCH_TARGET_TITLE);
			recyclerView.post(() -> revealSearchTarget(key, title));
		}
	}

	private void revealSearchTarget(String key, CharSequence title) {
		int position = -1;
		if (key != null) {
			for (int i = 0; i < preferences.size(); i++) {
				if (key.equals(preferences.get(i).key)) {
					position = i;
					break;
				}
			}
		}
		if (position < 0 && title != null) {
			for (int i = 0; i < preferences.size(); i++) {
				CharSequence preferenceTitle = preferences.get(i).getTitle();
				if (preferenceTitle != null && title.toString().contentEquals(preferenceTitle)) {
					position = i;
					break;
				}
			}
		}
		if (position >= 0) {
			recyclerView.scrollToPosition(position);
			revealSearchTargetView(position, 0);
		}
	}

	private void revealSearchTargetView(int position, int attempt) {
		RecyclerView.ViewHolder holder = recyclerView.findViewHolderForAdapterPosition(position);
		if (holder != null) {
			holder.itemView.animate().cancel();
			holder.itemView.setAlpha(0.35f);
			holder.itemView.animate().alpha(1f).setDuration(700L).start();
		} else if (attempt < 3) {
			recyclerView.postDelayed(() -> revealSearchTargetView(position, attempt + 1), 50L);
		}
	}

	@Override
	public void onDestroyView() {
		super.onDestroyView();

		preferences.clear();
		persistent.clear();
		dependencies.clear();
		recyclerView = null;
	}

	private <T> void onChange(Preference<T> preference, boolean newValue) {
		if (newValue) {
			if (persistent.contains(preference)) {
				preference.persist(getPreferences());
			}
			onPreferenceAfterChange(preference);
			preference.notifyAfterChange();
		}
		int index = preferences.indexOf(preference);
		if (index >= 0) {
			recyclerView.getAdapter().notifyItemChanged(index, SimpleViewHolder.EMPTY_PAYLOAD);
		}
	}

	public <T> void addPreference(Preference<T> preference, boolean persistent) {
		preferences.add(preference);
		if (preference.key != null && persistent) {
			preference.extract(getPreferences());
			this.persistent.add(preference);
		}
		preference.setOnChangeListener(newValue -> onChange(preference, newValue));
	}

	public void movePreference(Preference<?> which, Preference<?> after) {
		int removeIndex = preferences.indexOf(which);
		if (removeIndex < 0) {
			throw new IllegalStateException();
		}
		preferences.remove(removeIndex);
		recyclerView.getAdapter().notifyItemRemoved(removeIndex);
		int index = preferences.indexOf(after) + 1;
		preferences.add(index, which);
		recyclerView.getAdapter().notifyItemInserted(index);
	}

	protected Preference<?> getPreferenceAt(int position) {
		return position >= 0 && position < preferences.size() ? preferences.get(position) : null;
	}

	/** Move an existing row without recreating it while ItemTouchHelper owns its view. */
	protected void movePreferenceAt(int from, int to) {
		preferences.add(to, preferences.remove(from));
		recyclerView.getAdapter().notifyItemMoved(from, to);
	}

	public <T> void addDialogPreference(Preference<T> preference) {
		addPreference(preference, true);
		preference.setOnClickListener(p -> new PreferenceDialog(p.key).show(getChildFragmentManager(),
				PreferenceDialog.class.getName()));
	}

	public void removeAllPreferences() {
		preferences.clear();
		persistent.clear();
		recyclerView.getAdapter().notifyDataSetChanged();
	}

	public int removePreference(Preference<?> preference) {
		int index = preferences.indexOf(preference);
		if (index >= 0) {
			preferences.remove(index);
			persistent.remove(preference);
			recyclerView.getAdapter().notifyItemRemoved(index);
		}
		return preferences.size();
	}

	public Preference<Void> addHeader(int titleResId) {
		Preference<Void> preference = new HeaderPreference(requireContext(), getString(titleResId));
		addPreference(preference, false);
		return preference;
	}

	public Preference<Void> addButton(int titleResId, int summaryResId) {
		return addButton(titleResId != 0 ? getString(titleResId) : null,
				summaryResId != 0 ? getString(summaryResId) : null);
	}

	public Preference<Void> addButton(CharSequence title, CharSequence summary) {
		return addButton(title, p -> summary);
	}

	public Preference<Void> addButton(CharSequence title, Preference.SummaryProvider<Void> summaryProvider) {
		Preference<Void> preference = new ButtonPreference(requireContext(), title, summaryProvider);
		addPreference(preference, false);
		return preference;
	}

	public Preference<Void> addCategory(int titleResId) {
		return addCategory(getString(titleResId), null);
	}

	public Preference<Void> addCategory(int titleResId, int iconResId) {
		return addCategory(getString(titleResId), ContextCompat.getDrawable(requireContext(), iconResId));
	}

	/** Home index only. All other categories and the classic design keep the original binder. */
	protected final Preference<Void> addSettingsIndexCategory(int titleResId, int classicIcon, int materialIcon) {
		Context context = requireContext();
		if (!InterfaceAppearance.isEnabled(context)) return addCategory(titleResId, classicIcon);
		CategoryPreference preference = new CategoryPreference(context, getString(titleResId),
				ContextCompat.getDrawable(context, materialIcon)) {
			@Override public void bindViewHolder(ViewHolder holder) {
				super.bindViewHolder(holder);
				InterfaceAppearance.settingsIndexIcon(((IconViewHolder) holder).icon);
			}
		};
		addPreference(preference, false);
		return preference;
	}

	public Preference<Void> addCategory(CharSequence title, Drawable icon) {
		Preference<Void> preference = new CategoryPreference(requireContext(), title, icon);
		addPreference(preference, false);
		return preference;
	}

	public void setCategoryTint(Preference<Void> preference, ColorStateList tintList) {
		if (!(preference instanceof CategoryPreference)) {
			throw new IllegalArgumentException();
		}
		((CategoryPreference) preference).setTint(tintList);
	}

	public CheckPreference addCheck(boolean persistent, String key, boolean defaultValue,
			int titleResId, int summaryResId) {
		return addCheck(persistent, key, defaultValue, titleResId != 0 ? getString(titleResId) : null,
				summaryResId != 0 ? getString(summaryResId) : null);
	}

	public CheckPreference addCheck(boolean persistent, String key, boolean defaultValue,
			CharSequence title, CharSequence summary) {
		CheckPreference preference = new CheckPreference(requireContext(), key, defaultValue, title, summary);
		addPreference(preference, persistent);
		preference.setOnClickListener(p -> p.setValue(!p.getValue()));
		return preference;
	}

	public EditPreference addEdit(String key, String defaultValue,
			int titleResId, CharSequence hint, int inputType) {
		return addEdit(key, defaultValue, titleResId, p -> {
			CharSequence summary = p.getValue();
			if (summary == null || summary.length() == 0) {
				summary = ((EditPreference) p).hint;
			}
			return summary;
		}, hint, inputType);
	}

	public EditPreference addEdit(String key, String defaultValue,
			int titleResId, int summaryResId, CharSequence hint, int inputType) {
		return addEdit(key, defaultValue, titleResId,
				p -> summaryResId != 0 ? getString(summaryResId) : null, hint, inputType);
	}

	public EditPreference addEdit(String key, String defaultValue,
			int titleResId, Preference.SummaryProvider<String> summaryProvider, CharSequence hint, int inputType) {
		EditPreference preference = new EditPreference(requireContext(), key, defaultValue,
				getString(titleResId), summaryProvider, hint, inputType);
		addDialogPreference(preference);
		return preference;
	}

	public List<Integer> createInputTypes(int count, int inputType) {
		ArrayList<Integer> inputTypes = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			inputTypes.add(inputType);
		}
		return inputTypes;
	}

	public <T> MultipleEditPreference<T> addMultipleEdit(String key, int titleResId, int summaryResId,
			List<CharSequence> hints, List<Integer> inputTypes, MultipleEditPreference.ValueCodec<T> valueCodec) {
		return addMultipleEdit(key, titleResId, p -> summaryResId != 0 ? getString(summaryResId) : null,
				hints, inputTypes, valueCodec);
	}

	public <T> MultipleEditPreference<T> addMultipleEdit(String key, int titleResId, String summaryPattern,
			List<CharSequence> hints, List<Integer> inputTypes, MultipleEditPreference.ValueCodec<T> valueCodec) {
		return addMultipleEdit(key, titleResId,
				p -> MultipleEditPreference.formatValues(valueCodec, summaryPattern, p.getValue()),
				hints, inputTypes, valueCodec);
	}

	public <T> MultipleEditPreference<T> addMultipleEdit(String key, int titleResId,
			Preference.SummaryProvider<T> summaryProvider, List<CharSequence> hints, List<Integer> inputTypes,
			MultipleEditPreference.ValueCodec<T> valueCodec) {
		MultipleEditPreference<T> preference = new MultipleEditPreference<>(requireContext(), key,
				getString(titleResId), summaryProvider, hints, inputTypes, valueCodec);
		addDialogPreference(preference);
		return preference;
	}

	public ListPreference addList(String key, List<String> values,
			String defaultValue, int titleResId, List<CharSequence> entries) {
		return addList(key, values, defaultValue, titleResId, entries, entries);
	}

	public ListPreference addList(String key, List<String> values, String defaultValue, int titleResId,
			List<CharSequence> entries, List<CharSequence> summaries) {
		ListPreference preference = new ListPreference(requireContext(), key, defaultValue, getString(titleResId),
				entries, values, summaries);
		addDialogPreference(preference);
		return preference;
	}

	public SeekPreference addSeek(String key, int defaultValue, int titleResId, int summaryFormatResId,
			Pair<Integer, Integer> specialValue, int minValue, int maxValue, int step) {
		return addSeek(key, defaultValue, titleResId != 0 ? getString(titleResId) : null,
				summaryFormatResId != 0 ? getString(summaryFormatResId) : null,
				specialValue != null ? new Pair<>(specialValue.first, getString(specialValue.second)) : null,
				minValue, maxValue, step);
	}

	public SeekPreference addSeek(String key, int defaultValue, String title, String summaryFormat,
			Pair<Integer, String> specialValue, int minValue, int maxValue, int step) {
		SeekPreference preference = new SeekPreference(requireContext(), key, defaultValue, title, summaryFormat,
				specialValue, minValue, maxValue, step);
		addDialogPreference(preference);
		return preference;
	}

	public void addDependency(String key, String dependencyKey, boolean positive) {
		Dependency dependency = new BooleanDependency(key, dependencyKey, positive);
		dependencies.add(dependency);
		updateDependency(dependency);
	}

	public void addDependency(String key, String dependencyKey, boolean positive, String... values) {
		Dependency dependency = new StringDependency(key, dependencyKey, positive, values);
		dependencies.add(dependency);
		updateDependency(dependency);
	}

	public interface EnumString<T extends Enum<T>> {
		String getString(T value);
	}

	public interface EnumStringResource<T extends Enum<T>> {
		int getResourceId(T value);
	}

	public <T extends Enum<T>> List<String> enumList(T[] enumValues, EnumString<T> callback) {
		ArrayList<String> list = new ArrayList<>(enumValues.length);
		for (T value : enumValues) {
			list.add(callback.getString(value));
		}
		return list;
	}

	public <T extends Enum<T>> List<CharSequence> enumResList(T[] enumValues, EnumStringResource<T> callback) {
		ArrayList<CharSequence> list = new ArrayList<>(enumValues.length);
		for (T value : enumValues) {
			list.add(getString(callback.getResourceId(value)));
		}
		return list;
	}

	public Preference<?> findPreference(String key) {
		for (Preference<?> preference : preferences) {
			if (key.equals(preference.key)) {
				return preference;
			}
		}
		return null;
	}

	private void updateDependency(Dependency dependency) {
		Preference<?> dependencyPreference = findPreference(dependency.dependencyKey);
		if (dependencyPreference != null) {
			updateDependency(dependency, dependencyPreference);
		}
	}

	private void updateDependency(Dependency dependency, Preference<?> dependencyPreference) {
		Preference<?> preference = findPreference(dependency.key);
		if (preference != null) {
			preference.setEnabled(dependency.checkDependency(dependencyPreference));
		}
	}

	private void onPreferenceAfterChange(Preference<?> preference) {
		for (Dependency dependency : dependencies) {
			if (preference.key.equals(dependency.dependencyKey)) {
				updateDependency(dependency, preference);
			}
		}
	}

	public AlertDialog getDialog(Preference<?> preference) {
		try (AuditDiagnostics.Scope scope = AuditDiagnostics.begin("Audit/PreferenceDialog/get")) {
			try (AuditDiagnostics.Scope flush = AuditDiagnostics.begin("Audit/PreferenceDialog/flush")
					.count(getChildFragmentManager().isStateSaved() ? 1 : 0)) {
				boolean executed = getChildFragmentManager().executePendingTransactions();
				flush.result(executed ? "executed" : "empty");
			}
			PreferenceDialog preferenceDialog = (PreferenceDialog) getChildFragmentManager()
					.findFragmentByTag(PreferenceDialog.class.getName());
			AlertDialog dialog = preferenceDialog != null && preferenceDialog.getPreference() == preference
					? (AlertDialog) preferenceDialog.getDialog() : null;
			scope.result(dialog != null ? "found" : "missing");
			return dialog;
		}
	}

	private class Adapter extends RecyclerView.Adapter<Adapter.ViewHolder> {
		private class ViewHolder extends RecyclerView.ViewHolder
				implements ListViewUtils.ClickCallback<Void, ViewHolder> {
			private final Preference.ViewHolder viewHolder;
			private final View textContainer;
			private final int normalTextPaddingTop;

			public ViewHolder(View itemView, Preference.ViewHolder viewHolder) {
				super(itemView);
				this.viewHolder = viewHolder;
				Object tag = viewHolder.view.getTag();
				textContainer = tag instanceof ViewFactory.TwoLinesViewHolder
						? (View) ((ViewFactory.TwoLinesViewHolder) tag).text1.getParent() : null;
				normalTextPaddingTop = textContainer != null ? textContainer.getPaddingTop() : 0;
				ListViewUtils.bind(this, false, null, this);
				if (itemView.getBackground() == null) {
					ViewUtils.setSelectableItemBackground(itemView);
				}
			}

			@Override
			public boolean onItemClick(ViewHolder holder, int position, Void nothing, boolean longClick) {
				preferences.get(position).performClick();
				return true;
			}
		}

		private final HashMap<Preference.ViewType, Preference<?>> viewProviders = new HashMap<>();

		@Override
		public int getItemCount() {
			return preferences.size();
		}

		@Override
		public int getItemViewType(int position) {
			Preference<?> preference = preferences.get(position);
			viewProviders.put(preference.getViewType(), preference);
			return preference.getViewType().ordinal();
		}

		@NonNull
		@Override
		public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
			Preference.ViewHolder preferenceViewHolder = viewProviders
					.get(Preference.ViewType.values()[viewType]).createViewHolder(parent);
			return new ViewHolder(preferenceViewHolder.view, preferenceViewHolder);
		}

		@Override
		public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
			Preference<?> preference = preferences.get(position);
			SettingsTextAppearance.restore(holder.viewHolder.title, holder.viewHolder.summary);
			preference.bindViewHolder(holder.viewHolder);
			Preference.ViewType type = preference.getViewType();
			if (type == Preference.ViewType.NORMAL || type == Preference.ViewType.CATEGORY
					|| type == Preference.ViewType.CHECK || type == Preference.ViewType.SWITCH
					|| type == Preference.ViewType.ICON_BUTTON || type == Preference.ViewType.ICON_CHECK
					|| type == Preference.ViewType.ICON_SWITCH
					|| type == Preference.ViewType.THREAD_FAB_ACTION || type == Preference.ViewType.HEADER) {
				InterfaceAppearance.settingsRow(holder.viewHolder.view, holder.viewHolder.title, holder.viewHolder.summary,
						holder.viewHolder.widgetFrame, type == Preference.ViewType.HEADER);
				if (groupSettingsRows() && type != Preference.ViewType.HEADER) {
					boolean standalone = isStandalonePreference(preference);
					boolean first = standalone || position == 0 || preferences.get(position - 1) instanceof HeaderPreference
							|| isStandalonePreference(preferences.get(position - 1));
					boolean last = standalone || position + 1 == preferences.size()
							|| preferences.get(position + 1) instanceof HeaderPreference
							|| isStandalonePreference(preferences.get(position + 1));
					InterfaceAppearance.groupSettingsRow(holder.itemView, first, last);
				}
			}
			if (holder.textContainer != null && !InterfaceAppearance.isEnabled(holder.itemView.getContext())) {
				boolean afterHeader = position > 0
						&& preferences.get(position - 1).getViewType() == Preference.ViewType.HEADER;
				int top = afterHeader ? (int) (6f * ResourceUtils.obtainDensity(holder.textContainer) + 0.5f)
						: holder.normalTextPaddingTop;
				// Restore normal padding on reuse; only the first row after a section label is compact.
				if (holder.textContainer.getPaddingTop() != top) {
					holder.textContainer.setPaddingRelative(holder.textContainer.getPaddingStart(), top,
							holder.textContainer.getPaddingEnd(), holder.textContainer.getPaddingBottom());
				}
			}
			SettingsTextAppearance.apply(Preferences.getSettingsTextScalePercent(),
					holder.viewHolder.title, holder.viewHolder.summary);
			holder.itemView.setOnLongClickListener(preference.hasLongClickListener()
					? view -> preference.performLongClick() : null);
		}
	}

	private static class HeaderPreference extends Preference.Runtime<Void> {
		public HeaderPreference(Context context, CharSequence title) {
			super(context, null, null, title, null);
			setSelectable(false);
		}

		@Override
		public ViewType getViewType() {
			return ViewType.HEADER;
		}

		@Override
		public ViewHolder createViewHolder(ViewGroup parent) {
			FrameLayout layout = new FrameLayout(parent.getContext());
			TextView header = ViewFactory.makeListTextHeader(layout);
			float density = ResourceUtils.obtainDensity(parent);
			// Compact section labels, without shrinking selectable rows or clipping enlarged text.
			header.setMinHeight((int) (36f * density));
			header.setPadding(header.getPaddingLeft(), (int) (6f * density),
					header.getPaddingRight(), (int) (6f * density));
			layout.addView(header);
			layout.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));
			return new ViewHolder(layout, header, null, null);
		}
	}

	private static class ButtonPreference extends Preference.Runtime<Void> {
		public ButtonPreference(Context context, CharSequence title, SummaryProvider<Void> summaryProvider) {
			super(context, null, null, title, summaryProvider);
		}
	}

	private static class CategoryPreference extends ButtonPreference {
		private final Drawable icon;
		private ColorStateList tintList;

		public CategoryPreference(Context context, CharSequence title, Drawable icon) {
			super(context, title, null);
			this.icon = icon;
		}

		@Override
		public ViewType getViewType() {
			return ViewType.CATEGORY;
		}

		public void setTint(ColorStateList tintList) {
			this.tintList = tintList;
			invalidate();
		}

		@Override
		public ViewHolder createViewHolder(ViewGroup parent) {
			return createIconViewHolder(parent);
		}

		@Override
		public void bindViewHolder(ViewHolder viewHolder) {
			super.bindViewHolder(viewHolder);

			ColorStateList textColors = (ColorStateList) viewHolder.title.getTag(R.id.tag_text_colors);
			if (textColors == null) {
				textColors = viewHolder.title.getTextColors();
				viewHolder.title.setTag(R.id.tag_text_colors, textColors);
			}
			viewHolder.title.setTextColor(tintList != null ? tintList : textColors);

			if (viewHolder instanceof IconViewHolder) {
				IconViewHolder iconViewHolder = (IconViewHolder) viewHolder;
				iconViewHolder.icon.setImageDrawable(icon);
				iconViewHolder.icon.setVisibility(icon != null ? View.VISIBLE : View.GONE);
				iconViewHolder.icon.setImageTintList(tintList != null ? tintList : ColorStateList.valueOf(ResourceUtils
						.getColor(viewHolder.view.getContext(), android.R.attr.textColorSecondary)));
			}
		}
	}

	public static class PreferenceDialog extends DialogFragment {
		private static final String EXTRA_KEY = "key";

		public PreferenceDialog() {}

		public PreferenceDialog(String key) {
			Bundle args = new Bundle();
			args.putString(EXTRA_KEY, key);
			setArguments(args);
		}

		private DialogPreference<?> getPreference() {
			String key = requireArguments().getString(EXTRA_KEY);
			return (DialogPreference<?>) ((PreferenceFragment) getParentFragment()).findPreference(key);
		}

		@NonNull
		@Override
		public AlertDialog onCreateDialog(Bundle savedInstanceState) {
			AlertDialog dialog = getPreference().createDialog(savedInstanceState);
			if (isCancelable()) PredictiveBackMotion.installDialogDismissal(dialog);
			return dialog;
		}

		@Override
		public void onStart() {
			super.onStart();
			getPreference().startDialog((AlertDialog) getDialog());
		}

		@Override
		public void onStop() {
			getPreference().stopDialog((AlertDialog) getDialog());
			super.onStop();
		}

		@Override
		public void onSaveInstanceState(@NonNull Bundle outState) {
			super.onSaveInstanceState(outState);
			getPreference().saveState((AlertDialog) getDialog(), outState);
		}
	}
}

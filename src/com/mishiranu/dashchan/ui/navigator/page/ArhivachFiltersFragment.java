package com.mishiranu.dashchan.ui.navigator.page;

import android.app.DatePickerDialog;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModelProvider;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.arhivach.ArhivachQuery;
import com.mishiranu.dashchan.ui.ContentFragment;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.AppearanceTypography;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;

/** Full screen editor; Apply is the only action that changes the listing. */
public final class ArhivachFiltersFragment extends ContentFragment {
	private ArhivachFilterState state;
	private LinearLayout fields;
	private Button apply;

	private static final int[] PERIODS = {R.string.arhivach_period_all, R.string.arhivach_period_day,
			R.string.arhivach_period_week, R.string.arhivach_period_month, R.string.arhivach_period_custom};
	private static final int[] SORTS = {R.string.arhivach_sort_date, R.string.arhivach_sort_views,
			R.string.arhivach_sort_bookmarks, R.string.arhivach_sort_posts};

	static int periodLabel(ArhivachQuery.Period period) { return PERIODS[period.ordinal()]; }
	static int sortLabel(ArhivachQuery.Sort sort) { return SORTS[sort.ordinal()]; }

	private int dp(int value) { return Math.round(ResourceUtils.obtainDensity(requireContext()) * value); }

	@Override public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
		state = new ViewModelProvider(requireActivity()).get(ArhivachFilterState.class);
		Context context = requireContext();
		LinearLayout root = new LinearLayout(context);
		root.setOrientation(LinearLayout.VERTICAL);
		InterfaceAppearance.standardPage(root);

		ScrollView scroll = new ScrollView(context);
		scroll.setId(android.R.id.list);
		scroll.setFillViewport(true);
		root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
		fields = new LinearLayout(context);
		fields.setOrientation(LinearLayout.VERTICAL);
		fields.setPadding(dp(16), dp(12), dp(16), dp(12));
		scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));

		new ArhivachFilterUi(context).divider(root);
		LinearLayout actions = new LinearLayout(context);
		actions.setGravity(Gravity.CENTER_VERTICAL);
		actions.setPadding(dp(16), dp(8), dp(16), dp(8));
		Button reset = action(context, R.string.arhivach_filters_reset, false);
		reset.setOnClickListener(v -> { state.setDraft(ArhivachQuery.DEFAULT); bind(); });
		actions.addView(reset, new LinearLayout.LayoutParams(0, -2, 1));
		apply = action(context, R.string.arhivach_filters_apply, true);
		apply.setOnClickListener(v -> {
			if (!valid(state.draft())) return;
			state.apply();
			((FragmentHandler) requireActivity()).removeFragment();
		});
		actions.addView(apply, new LinearLayout.LayoutParams(0, -2, 1));
		root.addView(actions, new LinearLayout.LayoutParams(-1, -2));
		bind();
		return root;
	}

	@Override public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.arhivach_filters), null);
	}

	@Override public void onResume() {
		super.onResume();
		if (fields != null) bind();
	}

	@Override public void onDestroyView() {
		fields = null;
		apply = null;
		super.onDestroyView();
	}

	static Button action(Context context, int label, boolean primary) {
		Button button = new Button(context);
		button.setText(label);
		button.setAllCaps(false);
		button.setSingleLine(false);
		button.setMaxLines(Integer.MAX_VALUE);
		button.setEllipsize(null);
		InterfaceAppearance.standardCustomAction(button, primary);
		button.setMinHeight(Math.round(48 * ResourceUtils.obtainDensity(context)));
		return button;
	}

	private void bind() {
		if (fields == null) return;
		fields.removeAllViews();
		Context context = requireContext();
		ArhivachFilterUi ui = new ArhivachFilterUi(context);
		ArhivachQuery query = state.draft();
		fields.addView(ui.heading(R.string.arhivach_tags, getString(R.string.arhivach_selection_count,
				query.tags().size(), ArhivachQuery.MAX_TAGS)), -1, -2);
		if (query.tags().isEmpty()) {
			TextView hint = new TextView(context);
			hint.setText(R.string.arhivach_tag_hint);
			InterfaceAppearance.standardDescription(hint);
			fields.addView(hint);
		}
		var chips = ui.chips();
		for (var tag : query.tags()) {
			ui.chip(chips, tag.title(), true, () -> {
				var tags = new ArrayList<>(state.draft().tags());
				tags.removeIf(t -> t.id().equals(tag.id()));
				state.setDraft(state.draft().withTags(tags));
				bind();
			});
		}
		boolean full = query.tags().size() == ArhivachQuery.MAX_TAGS;
		if (full) {
			Button edit = action(context, R.string.arhivach_edit_tags, false);
			edit.setOnClickListener(v -> openTags());
			chips.addView(edit);
		} else ui.chip(chips, getString(R.string.arhivach_add_short), false, this::openTags);
		LinearLayout.LayoutParams chipLayout = new LinearLayout.LayoutParams(-1, -2);
		chipLayout.bottomMargin = dp(12);
		fields.addView(chips, chipLayout);

		ui.divider(fields);
		fields.addView(ui.period(PERIODS[query.period().ordinal()], this::choosePeriod), -1, -2);
		if (query.period() == ArhivachQuery.Period.CUSTOM) {
			addDateField(true, query.from());
			addDateField(false, query.to());
			if (!valid(query)) {
				TextView warning = new TextView(context);
				warning.setText(R.string.arhivach_invalid_dates);
				InterfaceAppearance.standardDescription(warning);
				fields.addView(warning);
			}
		}

		ui.divider(fields);
		fields.addView(ui.heading(R.string.arhivach_sort, null), -1, -2);
		TextView sortHint = ui.text(AppearanceTypography.Role.BODY_MEDIUM, true);
		sortHint.setText(R.string.arhivach_bookmarks_hint);
		sortHint.setVisibility(query.sort() == ArhivachQuery.Sort.BOOKMARKS ? View.VISIBLE : View.GONE);
		sortHint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
		RadioGroup group = new RadioGroup(context);
		group.setOrientation(LinearLayout.VERTICAL);
		for (ArhivachQuery.Sort sort : ArhivachQuery.Sort.values()) {
			RadioButton button = new RadioButton(context);
			button.setId(View.generateViewId());
			button.setText(SORTS[sort.ordinal()]);
			ThemeEngine.applyStyle(button);
			if (InterfaceAppearance.isEnabled(context)) {
				AppearanceTypography.apply(button, AppearanceTypography.Role.BODY_LARGE);
			}
			button.setPaddingRelative(dp(12), dp(8), dp(8), dp(8));
			button.setMinHeight(dp(48));
			InterfaceAppearance.standardFormChoice(button);
			ViewUtils.setSelectableItemBackground(button);
			group.addView(button, new RadioGroup.LayoutParams(-1, -2));
			if (sort == query.sort()) group.check(button.getId());
		}
		group.setOnCheckedChangeListener((parent, id) -> {
			int index = parent.indexOfChild(parent.findViewById(id));
			if (index < 0) return;
			ArhivachQuery.Sort sort = ArhivachQuery.Sort.values()[index];
			state.setDraft(state.draft().withSort(sort));
			sortHint.setVisibility(sort == ArhivachQuery.Sort.BOOKMARKS ? View.VISIBLE : View.GONE);
		});
		fields.addView(group, -1, -2);
		fields.addView(sortHint, -1, -2);
		apply.setEnabled(valid(query));
	}

	private void openTags() {
		((FragmentHandler) requireActivity()).pushFragment(new ArhivachTagPickerFragment());
	}

	private static boolean valid(ArhivachQuery query) {
		if (query.period() != ArhivachQuery.Period.CUSTOM) return true;
		if (query.from() == null || query.to() == null) return false;
		try { return !LocalDate.parse(query.from()).isAfter(LocalDate.parse(query.to())); }
		catch (java.time.DateTimeException e) { return false; }
	}

	private void choosePeriod() {
		String[] labels = new String[PERIODS.length];
		for (int i = 0; i < labels.length; i++) labels[i] = getString(PERIODS[i]);
		MotionDialogBuilder.standard(requireContext()).withPredictiveDismissal().setTitle(R.string.arhivach_period)
				.setSingleChoiceItems(labels, state.draft().period().ordinal(), (dialog, which) -> {
					ArhivachQuery.Period period = ArhivachQuery.Period.values()[which];
					ArhivachQuery query = state.draft();
					String today = LocalDate.now().toString();
					state.setDraft(query.withPeriod(period, query.from() != null ? query.from() : today,
							query.to() != null ? query.to() : today));
					dialog.dismiss();
					bind();
				}).setNegativeButton(android.R.string.cancel, null).show();
	}

	private void addDateField(boolean from, String value) {
		Button button = action(requireContext(), from ? R.string.arhivach_period_from : R.string.arhivach_period_to, false);
		LocalDate date = value != null ? LocalDate.parse(value) : LocalDate.now();
		button.setText(button.getText() + " " + date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)));
		button.setOnClickListener(v -> {
			if (getChildFragmentManager().findFragmentByTag("archive_date") != null) return;
			DateDialog dialog = new DateDialog();
			Bundle args = new Bundle();
			args.putBoolean("from", from); args.putString("date", date.toString());
			dialog.setArguments(args);
			dialog.show(getChildFragmentManager(), "archive_date");
		});
		fields.addView(button, new LinearLayout.LayoutParams(-1, -2));
	}

	public static final class DateDialog extends androidx.fragment.app.DialogFragment {
		@NonNull @Override public android.app.Dialog onCreateDialog(Bundle savedInstanceState) {
			boolean from = requireArguments().getBoolean("from");
			LocalDate date = LocalDate.parse(requireArguments().getString("date"));
			DatePickerDialog picker = new DatePickerDialog(requireContext(), (view, year, month, day) -> {
				ArhivachFiltersFragment owner = (ArhivachFiltersFragment) getParentFragment();
				if (owner == null || owner.state == null) return;
				String result = LocalDate.of(year, month + 1, day).toString();
				ArhivachQuery query = owner.state.draft();
				if (query.period() != ArhivachQuery.Period.CUSTOM) return;
				owner.state.setDraft(query.withPeriod(query.period(), from ? result : query.from(), from ? query.to() : result));
				owner.bind();
			}, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
			com.mishiranu.dashchan.content.security.AppSecurity.protectDialog(picker);
			if (isCancelable()) com.mishiranu.dashchan.widget.PredictiveBackMotion.installDialogDismissal(picker);
			return picker;
		}
	}
}

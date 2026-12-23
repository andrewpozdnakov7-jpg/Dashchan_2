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
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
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
		scroll.setFillViewport(true);
		root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
		fields = new LinearLayout(context);
		fields.setOrientation(LinearLayout.VERTICAL);
		fields.setPadding(dp(16), dp(12), dp(16), dp(12));
		scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));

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
		InterfaceAppearance.standardCustomAction(button, primary);
		return button;
	}

	private void heading(int label) {
		TextView title = new TextView(requireContext());
		title.setText(label);
		title.setPadding(0, dp(12), 0, dp(8));
		InterfaceAppearance.standardFormHeading(title);
		fields.addView(title);
	}

	private void bind() {
		if (fields == null) return;
		fields.removeAllViews();
		Context context = requireContext();
		ArhivachQuery query = state.draft();
		heading(R.string.arhivach_tags);
		if (query.tags().isEmpty()) {
			TextView hint = new TextView(context);
			hint.setText(R.string.arhivach_tag_hint);
			InterfaceAppearance.standardDescription(hint);
			fields.addView(hint);
		}
		for (var tag : query.tags()) {
			Button chip = new Button(context);
			chip.setText(tag.title() + "  ×");
			chip.setAllCaps(false);
			InterfaceAppearance.standardCustomAction(chip, false);
			chip.setOnClickListener(v -> {
				var tags = new ArrayList<>(state.draft().tags());
				tags.removeIf(t -> t.id().equals(tag.id()));
				state.setDraft(state.draft().withTags(tags));
				bind();
			});
			fields.addView(chip, new LinearLayout.LayoutParams(-2, -2));
		}
		Button add = action(context, R.string.arhivach_add_tag, false);
		add.setOnClickListener(v -> ((FragmentHandler) requireActivity()).pushFragment(new ArhivachTagPickerFragment()));
		fields.addView(add, new LinearLayout.LayoutParams(-2, -2));

		heading(R.string.arhivach_period);
		Button period = action(context, PERIODS[query.period().ordinal()], false);
		period.setOnClickListener(v -> choosePeriod());
		fields.addView(period, new LinearLayout.LayoutParams(-1, -2));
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

		heading(R.string.arhivach_sort);
		RadioGroup group = new RadioGroup(context);
		group.setOrientation(LinearLayout.VERTICAL);
		for (ArhivachQuery.Sort sort : ArhivachQuery.Sort.values()) {
			RadioButton button = new RadioButton(context);
			button.setId(View.generateViewId());
			button.setText(SORTS[sort.ordinal()]);
			button.setMinimumHeight(dp(48));
			InterfaceAppearance.standardFormChoice(button);
			group.addView(button);
			if (sort == query.sort()) group.check(button.getId());
			button.setOnClickListener(v -> state.setDraft(state.draft().withSort(sort)));
		}
		fields.addView(group);
		TextView sortHint = new TextView(context);
		sortHint.setText(R.string.arhivach_bookmarks_hint);
		InterfaceAppearance.standardDescription(sortHint);
		fields.addView(sortHint);
		apply.setEnabled(valid(query));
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
		button.setOnClickListener(v -> new DatePickerDialog(requireContext(), (picker, year, month, day) -> {
			String result = LocalDate.of(year, month + 1, day).toString();
			ArhivachQuery query = state.draft();
			state.setDraft(query.withPeriod(query.period(), from ? result : query.from(), from ? query.to() : result));
			bind();
		}, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth()).show());
		fields.addView(button, new LinearLayout.LayoutParams(-1, -2));
	}
}

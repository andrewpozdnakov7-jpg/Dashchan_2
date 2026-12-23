package com.mishiranu.dashchan.ui.navigator.page;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModelProvider;
import chan.content.Chan;
import chan.content.InvalidResponseException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.arhivach.ArhivachChanPerformer;
import com.mishiranu.dashchan.chan.arhivach.ArhivachQuery;
import com.mishiranu.dashchan.content.async.HttpHolderTask;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.ui.ContentFragment;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** A separate draft selection. Back drops edits; Done transfers them to the enclosing filter editor. */
public final class ArhivachTagPickerFragment extends ContentFragment {
	private static final int MENU_DONE = 0x6310;
	private final LinkedHashMap<String, ArhivachChanPerformer.Tag> selected = new LinkedHashMap<>();
	private ArhivachFilterState state;
	private EditText input;
	private LinearLayout selectedRow, resultRows;
	private List<ArhivachChanPerformer.TagSuggestion> results = List.of();
	private int page = 1;
	private boolean hasMore;
	private ErrorItem tagRequestError;
	private HttpHolderTask<Void, TagResult> task;
	private long generation;
	private boolean selectionInitialized;
	private String queryText = "";
	private final Runnable submit = this::requestTags;

	private record TagResult(ArhivachChanPerformer.TagSuggestions suggestions, ErrorItem error) {}

	private int dp(int value) { return Math.round(ResourceUtils.obtainDensity(requireContext()) * value); }

	@Override public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
		state = new ViewModelProvider(requireActivity()).get(ArhivachFilterState.class);
		if (savedInstanceState != null || !selectionInitialized) {
			var tags = savedInstanceState != null
					? ArhivachQuery.fromBundle(savedInstanceState.getBundle("selection")).tags() : state.draft().tags();
			selected.clear();
			for (var tag : tags) selected.put(tag.id(), tag);
			if (savedInstanceState != null) queryText = savedInstanceState.getString("query", "");
			selectionInitialized = true;
		}
		Context context = requireContext();
		LinearLayout root = new LinearLayout(context);
		root.setOrientation(LinearLayout.VERTICAL);
		InterfaceAppearance.standardPage(root);
		input = new EditText(context);
		input.setSingleLine(true);
		input.setHint(R.string.arhivach_find_tag);
		input.setText(queryText);
		input.setMinimumHeight(dp(48));
		LinearLayout.LayoutParams inputLayout = new LinearLayout.LayoutParams(-1, -2);
		inputLayout.setMargins(dp(16), dp(12), dp(16), dp(8));
		root.addView(input, inputLayout);

		HorizontalScrollView selectedScroll = new HorizontalScrollView(context);
		selectedScroll.setHorizontalScrollBarEnabled(false);
		selectedRow = new LinearLayout(context);
		selectedRow.setOrientation(LinearLayout.HORIZONTAL);
		selectedRow.setPadding(dp(16), 0, dp(16), 0);
		selectedScroll.addView(selectedRow, new HorizontalScrollView.LayoutParams(-2, -2));
		root.addView(selectedScroll, new LinearLayout.LayoutParams(-1, -2));
		ScrollView scroll = new ScrollView(context);
		resultRows = new LinearLayout(context);
		resultRows.setOrientation(LinearLayout.VERTICAL);
		resultRows.setPadding(dp(16), dp(8), dp(16), dp(8));
		scroll.addView(resultRows, new ScrollView.LayoutParams(-1, -2));
		root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
		input.addTextChangedListener(new TextWatcher() {
			@Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
			@Override public void onTextChanged(CharSequence s, int start, int before, int count) { schedule(); }
			@Override public void afterTextChanged(Editable s) {}
		});
		bindSelected();
		return root;
	}

	@Override public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.arhivach_select_tags), null);
		input.requestFocus();
		schedule();
	}

	@Override public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putBundle("selection", state.draft().withTags(new ArrayList<>(selected.values())).toBundle());
		outState.putString("query", input != null ? input.getText().toString() : queryText);
	}

	@Override public void onDestroyView() {
		cancelRequest();
		if (input != null) queryText = input.getText().toString();
		input = null;
		selectedRow = null;
		resultRows = null;
		super.onDestroyView();
	}

	@Override public void onCreateOptionsMenu(Menu menu, boolean primary) {
		menu.add(0, MENU_DONE, 0, R.string.arhivach_tags_done).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
	}

	@Override public boolean onMenuItemSelected(MenuItem item) {
		if (item.getItemId() == MENU_DONE) {
			state.setDraft(state.draft().withTags(new ArrayList<>(selected.values())));
			((FragmentHandler) requireActivity()).removeFragment();
			return true;
		}
		return super.onMenuItemSelected(item);
	}

	private void bindSelected() {
		if (selectedRow == null) return;
		selectedRow.removeAllViews();
		for (var tag : selected.values()) {
			Button chip = new Button(requireContext());
			chip.setText(tag.title() + "  ×");
			chip.setAllCaps(false);
			InterfaceAppearance.standardCustomAction(chip, false);
			chip.setOnClickListener(v -> {
				selected.remove(tag.id());
				bindSelected();
				if (!results.isEmpty()) bindResults();
			});
			selectedRow.addView(chip, new LinearLayout.LayoutParams(-2, -2));
		}
	}

	private void cancelRequest() {
		generation++;
		ConcurrentUtils.HANDLER.removeCallbacks(submit);
		if (task != null) { task.cancel(); task = null; }
	}

	private void schedule() {
		cancelRequest();
		results = List.of();
		page = 1;
		hasMore = false;
		tagRequestError = null;
		showMessage(R.string.arhivach_tag_loading);
		ConcurrentUtils.HANDLER.postDelayed(submit, 250L);
	}

	private void showMessage(int id) {
		if (resultRows == null) return;
		resultRows.removeAllViews();
		TextView text = new TextView(requireContext());
		text.setText(id);
		InterfaceAppearance.standardDescription(text);
		resultRows.addView(text);
	}

	private void requestTags() {
		if (input == null || resultRows == null || task != null) return;
		String query = input.getText().toString().trim();
		int requestedPage = page;
		tagRequestError = null;
		if (requestedPage == 1) showMessage(R.string.arhivach_tag_loading);
		long request = ++generation;
		Chan chan = Chan.get("arhivach");
		task = new HttpHolderTask<Void, TagResult>(chan) {
			@Override protected TagResult run(HttpHolder holder) {
				try {
					var result = ((ArhivachChanPerformer) chan.performer).readTagSuggestions(query, requestedPage, holder);
					return new TagResult(result, null);
				} catch (HttpException | InvalidResponseException e) {
					return new TagResult(null, e.getErrorItemAndHandle());
				}
			}
			@Override protected void onComplete(TagResult result) {
				if (request != generation || resultRows == null) return;
				task = null;
				if (result == null || result.error() != null) {
					tagRequestError = result != null ? result.error() : new ErrorItem(ErrorItem.Type.UNKNOWN);
					bindResults();
				} else {
					var unique = new LinkedHashMap<String, ArhivachChanPerformer.TagSuggestion>();
					if (requestedPage > 1) for (var item : results) unique.put(item.tag().id(), item);
					int before = unique.size();
					for (var item : result.suggestions().suggestions()) unique.putIfAbsent(item.tag().id(), item);
					results = List.copyOf(unique.values());
					hasMore = result.suggestions().hasMore() && unique.size() > before;
					page = requestedPage + 1;
					bindResults();
				}
			}
		};
		task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
	}

	private void bindResults() {
		if (resultRows == null) return;
		if (results.isEmpty()) {
			showMessage(tagRequestError != null ? R.string.arhivach_tag_failed : R.string.arhivach_tag_empty);
			if (tagRequestError != null) bindRetry();
			return;
		}
		resultRows.removeAllViews();
		for (var item : results) {
			var tag = item.tag();
			CheckBox row = new CheckBox(requireContext());
			String detail = item.hint().isEmpty() ? item.count() : item.hint() +
					(item.count().isEmpty() ? "" : " · " + item.count());
			row.setText(detail.isEmpty() ? tag.title() : tag.title() + "\n" + detail);
			row.setMinimumHeight(dp(56));
			row.setChecked(selected.containsKey(tag.id()));
			InterfaceAppearance.standardFormChoice(row);
			row.setOnCheckedChangeListener((button, checked) -> {
				if (checked && selected.size() >= 5 && !selected.containsKey(tag.id())) {
					button.setChecked(false);
					com.mishiranu.dashchan.widget.ClickableToast.show(R.string.arhivach_tag_limit);
					return;
				}
				if (checked) selected.put(tag.id(), tag); else selected.remove(tag.id());
				bindSelected();
			});
			resultRows.addView(row, new LinearLayout.LayoutParams(-1, -2));
		}
		if (tagRequestError != null) {
			bindRetry();
		} else if (hasMore) {
			Button more = ArhivachFiltersFragment.action(requireContext(), R.string.arhivach_more_tags, false);
			more.setOnClickListener(v -> { more.setEnabled(false); requestTags(); });
			resultRows.addView(more);
		}
	}

	private void bindRetry() {
		Button retry = ArhivachFiltersFragment.action(requireContext(), R.string.arhivach_filters_retry, false);
		retry.setOnClickListener(v -> { retry.setEnabled(false); requestTags(); });
		resultRows.addView(retry);
		if (tagRequestError.type == ErrorItem.Type.BROWSER_CHALLENGE || tagRequestError.type == ErrorItem.Type.FIREWALL_BLOCK) {
			Button browser = ArhivachFiltersFragment.action(requireContext(), R.string.arhivach_open_browser, false);
			browser.setOnClickListener(v -> NavigationUtils.handleUri(requireActivity(), "arhivach",
					Uri.parse("https://arhivach.vc/"), NavigationUtils.BrowserType.APP_WEBVIEW));
			resultRows.addView(browser);
		}
	}
}

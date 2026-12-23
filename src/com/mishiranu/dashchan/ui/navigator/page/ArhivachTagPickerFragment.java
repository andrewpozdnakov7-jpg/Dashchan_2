package com.mishiranu.dashchan.ui.navigator.page;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.content.InvalidResponseException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import com.google.android.material.chip.ChipGroup;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.arhivach.ArhivachChanPerformer;
import com.mishiranu.dashchan.chan.arhivach.ArhivachQuery;
import com.mishiranu.dashchan.content.async.HttpHolderTask;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.ui.ContentFragment;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.ui.BrowserFragment;
import com.mishiranu.dashchan.ui.SiteReadRecovery;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.AppearanceTypography.Role;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** A separate draft selection. Back drops edits; Done transfers them to the enclosing filter editor. */
public final class ArhivachTagPickerFragment extends ContentFragment {
	private final LinkedHashMap<String, ArhivachChanPerformer.Tag> selected = new LinkedHashMap<>();
	private ArhivachFilterState state;
	private EditText input;
	private ArhivachFilterUi ui;
	private ChipGroup selectedRow;
	private ScrollView selectedScroll;
	private Button done;
	private RecyclerView resultList;
	private TagsAdapter resultAdapter;
	private final ArhivachTagPaging paging = new ArhivachTagPaging();
	private List<ArhivachChanPerformer.TagSuggestion> results = List.of();
	private int page = 1;
	private boolean hasMore;
	private boolean loading, forwardScroll;
	private ErrorItem tagRequestError;
	private HttpHolderTask<Void, TagResult> task;
	private long generation;
	private boolean selectionInitialized;
	private String queryText = "";
	private String readToken;
	private String owner = java.util.UUID.randomUUID().toString();
	private final Runnable submit = this::requestTags;
	private final Runnable checkNextPage = () -> {
		boolean forward = forwardScroll;
		forwardScroll = false;
		if (resultList == null || loading || task != null || !hasMore || tagRequestError != null) return;
		LinearLayoutManager layout = (LinearLayoutManager) resultList.getLayoutManager();
		int last = Math.min(results.size() - 1, layout.findLastVisibleItemPosition());
		boolean shortList = !resultList.canScrollVertically(-1)
				&& layout.findLastCompletelyVisibleItemPosition() >= results.size() - 1;
		if (paging.shouldLoad(last, forward, shortList)) requestTags();
	};

	private record TagResult(ArhivachChanPerformer.TagSuggestions suggestions, ErrorItem error) {}

	private int dp(int value) { return Math.round(ResourceUtils.obtainDensity(requireContext()) * value); }

	@Override public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
		state = new ViewModelProvider(requireActivity()).get(ArhivachFilterState.class);
		if (savedInstanceState != null || !selectionInitialized) {
			var tags = savedInstanceState != null
					? ArhivachQuery.fromBundle(savedInstanceState.getBundle("selection")).tags() : state.draft().tags();
			selected.clear();
			for (var tag : tags) selected.put(tag.id(), tag);
			if (savedInstanceState != null) {
				queryText = savedInstanceState.getString("query", "");
				owner = savedInstanceState.getString("pickerOwner", owner);
				readToken = savedInstanceState.getString("readToken");
			}
			selectionInitialized = true;
		}
		Context context = requireContext();
		LinearLayout root = new LinearLayout(context);
		root.setOrientation(LinearLayout.VERTICAL);
		InterfaceAppearance.standardPage(root);
		ui = new ArhivachFilterUi(context);
		input = ui.search(queryText);
		LinearLayout.LayoutParams inputLayout = new LinearLayout.LayoutParams(-1, -2);
		inputLayout.setMargins(dp(16), dp(12), dp(16), dp(8));
		root.addView(input, inputLayout);

		// The weighted viewport is measured after search and Done. Keep room for results
		// when all five titles wrap, the keyboard opens or the phone rotates.
		LinearLayout body = new LinearLayout(context);
		body.setOrientation(LinearLayout.VERTICAL);
		root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
		selectedScroll = new ScrollView(context) {
			@Override protected void onMeasure(int widthSpec, int heightSpec) {
				if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED) {
					int available = MeasureSpec.getSize(heightSpec);
					int cap = Math.min(available / 2, Math.max(0, available - dp(56)));
					heightSpec = MeasureSpec.makeMeasureSpec(cap < dp(48) ? 0 : cap, MeasureSpec.AT_MOST);
				}
				super.onMeasure(widthSpec, heightSpec);
			}
		};
		selectedScroll.setPaddingRelative(dp(16), 0, dp(16), 0);
		selectedRow = ui.chips();
		selectedScroll.addView(selectedRow, new ScrollView.LayoutParams(-1, -2));
		body.addView(selectedScroll, -1, -2);
		ui.divider(body);
		resultList = new RecyclerView(context);
		resultList.setLayoutManager(new LinearLayoutManager(context));
		resultList.setItemAnimator(null);
		resultList.setPadding(dp(16), dp(8), dp(16), dp(8));
		resultAdapter = new TagsAdapter();
		resultList.setAdapter(resultAdapter);
		resultList.addOnScrollListener(new RecyclerView.OnScrollListener() {
			@Override public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
				if (dy >= 0) schedulePrefetch(dy > 0);
			}
		});
		body.addView(resultList, new LinearLayout.LayoutParams(-1, 0, 1));
		ui.divider(root);
		done = ArhivachFiltersFragment.action(context, R.string.arhivach_tags_done, true);
		done.setOnClickListener(v -> {
			state.setDraft(state.draft().withTags(new ArrayList<>(selected.values())));
			((FragmentHandler) requireActivity()).removeFragment();
		});
		LinearLayout.LayoutParams doneLayout = new LinearLayout.LayoutParams(-1, -2);
		doneLayout.setMargins(dp(16), dp(8), dp(16), dp(8));
		root.addView(done, doneLayout);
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
		if (!restoreTagRequest()) schedule();
	}

	@Override public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putBundle("selection", state.draft().withTags(new ArrayList<>(selected.values())).toBundle());
		outState.putString("query", input != null ? input.getText().toString() : queryText);
		outState.putString("pickerOwner", owner);
		outState.putString("readToken", readToken);
	}

	@Override public void onDestroyView() {
		cancelRequest();
		if (resultList != null) {
			resultList.clearOnScrollListeners();
			resultList.setAdapter(null);
		}
		if (input != null) queryText = input.getText().toString();
		input = null;
		selectedRow = null;
		selectedScroll = null;
		done = null;
		ui = null;
		resultList = null;
		resultAdapter = null;
		super.onDestroyView();
	}

	private void bindSelected() {
		if (selectedRow == null) return;
		done.setText(getString(R.string.arhivach_selection_done, selected.size(), ArhivachQuery.MAX_TAGS));
		selectedScroll.setVisibility(selected.isEmpty() ? View.GONE : View.VISIBLE);
		selectedRow.removeAllViews();
		for (var tag : selected.values()) {
			ui.chip(selectedRow, tag.title(), true, () -> {
				selected.remove(tag.id());
				bindSelected();
				for (int i = 0; i < results.size(); i++) {
					if (results.get(i).tag().id().equals(tag.id())) { resultAdapter.notifyItemChanged(i); break; }
				}
			});
		}
	}

	private void cancelRequest() {
		generation++;
		ConcurrentUtils.HANDLER.removeCallbacks(submit);
		if (resultList != null) resultList.removeCallbacks(checkNextPage);
		forwardScroll = false;
		if (task != null) { task.cancel(); task = null; }
	}

	private void schedulePrefetch(boolean forward) {
		if (resultList == null) return;
		forwardScroll |= forward;
		resultList.removeCallbacks(checkNextPage);
		resultList.post(checkNextPage);
	}

	private void schedule() {
		cancelRequest();
		int previousCount = results.size();
		results = List.of();
		page = 1;
		paging.reset();
		hasMore = false;
		tagRequestError = null;
		loading = true;
		if (previousCount > 0) resultAdapter.notifyItemRangeRemoved(0, previousCount);
		resultAdapter.notifyItemChanged(0);
		resultList.scrollToPosition(0);
		ConcurrentUtils.HANDLER.postDelayed(submit, 250L);
	}

	private void showMessage(LinearLayout parent, int id) {
		TextView text = new TextView(parent.getContext());
		text.setText(id);
		InterfaceAppearance.standardDescription(text);
		parent.addView(text);
	}

	private void requestTags() {
		if (input == null || resultList == null || task != null) return;
		String query = input.getText().toString().trim();
		int requestedPage = page;
		tagRequestError = null;
		loading = true;
		resultAdapter.notifyItemChanged(results.size());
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
				if (request != generation || resultList == null) return;
				task = null;
				loading = false;
				if (result == null || result.error() != null) {
					tagRequestError = result != null ? result.error() : new ErrorItem(ErrorItem.Type.UNKNOWN);
					resultAdapter.notifyItemChanged(results.size());
				} else {
					var unique = new LinkedHashMap<String, ArhivachChanPerformer.TagSuggestion>();
					if (requestedPage > 1) for (var item : results) unique.put(item.tag().id(), item);
					int before = unique.size();
					for (var item : result.suggestions().suggestions()) unique.putIfAbsent(item.tag().id(), item);
					results = List.copyOf(unique.values());
					hasMore = result.suggestions().hasMore() && unique.size() > before;
					page = requestedPage + 1;
					paging.appended(before, results.size());
					if (results.size() > before) resultAdapter.notifyItemRangeInserted(before, results.size() - before);
					resultAdapter.notifyItemChanged(results.size());
					schedulePrefetch(false);
				}
			}
		};
		task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
	}

	/** A single checkable target. Child controls only draw; recycling cannot fire a selection callback. */
	private final class TagRow extends LinearLayout {
		private final TextView title, hint, count;
		private final CheckBox check;
		private ArhivachChanPerformer.Tag bound;

		TagRow(Context context) {
			super(context);
			setOrientation(VERTICAL);
			setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
			LinearLayout content = new LinearLayout(context);
			content.setGravity(Gravity.CENTER_VERTICAL);
			content.setMinimumHeight(dp(52));
			content.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			LinearLayout labels = new LinearLayout(context);
			labels.setOrientation(VERTICAL);
			labels.setPaddingRelative(0, dp(8), dp(8), dp(8));
			title = ui.text(Role.BODY_LARGE, false);
			hint = ui.text(Role.BODY_MEDIUM, true);
			labels.addView(title, -1, -2);
			labels.addView(hint, -1, -2);
			content.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
			count = ui.text(Role.BODY_MEDIUM, true);
			count.setGravity(Gravity.END);
			content.addView(count, -2, -2);
			check = new CheckBox(context);
			ThemeEngine.applyStyle(check);
			check.setClickable(false);
			check.setFocusable(false);
			check.setBackground(null);
			LinearLayout.LayoutParams checkLayout = new LinearLayout.LayoutParams(-2, -2);
			checkLayout.setMarginStart(dp(12));
			content.addView(check, checkLayout);
			addView(content, -1, -2);
			ui.divider(this);
			ViewUtils.setSelectableItemBackground(this);
			setFocusable(true);
			setOnClickListener(v -> toggleTag());
		}

		@Override protected void onMeasure(int widthSpec, int heightSpec) {
			int limit = MeasureSpec.getSize(widthSpec) / 3;
			if (count.getMaxWidth() != limit) count.setMaxWidth(limit);
			super.onMeasure(widthSpec, heightSpec);
		}

		@Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
			super.onInitializeAccessibilityNodeInfo(info);
			info.setClassName(CheckBox.class.getName());
			info.setCheckable(true);
			AccessibilityNodeInfoCompat.wrap(info).setChecked(check.isChecked()
					? AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE : AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE);
		}

		private void toggleTag() {
			if (bound == null || selectedRow == null) return;
			boolean add = !selected.containsKey(bound.id());
			if (add && selected.size() >= ArhivachQuery.MAX_TAGS) {
				com.mishiranu.dashchan.widget.ClickableToast.show(R.string.arhivach_tag_limit);
				return;
			}
			if (add) selected.put(bound.id(), bound); else selected.remove(bound.id());
			check.setChecked(add);
			bindSelected();
			if (add) {
				ScrollView scroll = selectedScroll;
				androidx.core.view.OneShotPreDrawListener.add(scroll, () -> {
					if (scroll == selectedScroll) scroll.scrollTo(0, selectedRow.getHeight());
				});
			}
		}

		void bind(ArhivachChanPerformer.TagSuggestion item, NumberFormat numbers) {
			bound = item.tag();
			title.setText(bound.title());
			hint.setText(item.hint());
			hint.setVisibility(item.hint().isEmpty() ? GONE : VISIBLE);
			String value = item.count().trim();
			if (!value.isEmpty() && value.length() <= 18 && android.text.TextUtils.isDigitsOnly(value)) {
				try { value = numbers.format(Long.parseLong(value)); }
				catch (NumberFormatException ignored) { /* Keep the display value supplied by the site. */ }
			}
			count.setText(value);
			count.setVisibility(value.isEmpty() ? GONE : VISIBLE);
			check.setChecked(selected.containsKey(bound.id()));
			setContentDescription(bound.title() + (item.hint().isEmpty() ? "" : ", " + item.hint())
					+ (value.isEmpty() ? "" : ", " + value));
		}
	}

	private final class TagsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
		private final NumberFormat numbers = NumberFormat.getIntegerInstance(
				getResources().getConfiguration().getLocales().get(0));

		@Override public int getItemCount() { return results.size() + 1; }
		@Override public int getItemViewType(int position) { return position == results.size() ? 1 : 0; }
		@NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
			View row;
			if (type == 0) row = new TagRow(parent.getContext());
			else {
				LinearLayout footer = new LinearLayout(parent.getContext());
				footer.setOrientation(LinearLayout.VERTICAL);
				row = footer;
			}
			row.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
			return new RecyclerView.ViewHolder(row) {};
		}
		@Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
			if (position == results.size()) bindFooter((LinearLayout) holder.itemView);
			else ((TagRow) holder.itemView).bind(results.get(position), numbers);
		}
	}

	private void bindFooter(LinearLayout footer) {
		footer.removeAllViews();
		if (loading) {
			showMessage(footer, R.string.arhivach_tag_loading);
		} else if (tagRequestError != null) {
			showMessage(footer, R.string.arhivach_tag_failed);
			bindRetry(footer);
		} else if (results.isEmpty()) {
			showMessage(footer, R.string.arhivach_tag_empty);
		} else if (hasMore) {
			Button more = ArhivachFiltersFragment.action(requireContext(), R.string.arhivach_more_tags, false);
			more.setOnClickListener(v -> { more.setEnabled(false); requestTags(); });
			footer.addView(more);
		}
	}

	private void openTagVerification() {
		if (!isResumed() || getParentFragmentManager().isStateSaved() || tagRequestError == null
				|| input == null || resultList == null || task != null) return;
		var request = new ViewModelProvider(requireActivity()).get(SiteReadRecovery.class).startTags(owner, page);
		if (request == null) return;
		readToken = request.token();
		LinearLayoutManager layout = (LinearLayoutManager) resultList.getLayoutManager();
		int first = Math.max(0, layout.findFirstVisibleItemPosition());
		View row = layout.findViewByPosition(first);
		int offset = row != null ? layout.getDecoratedTop(row) - resultList.getPaddingTop() : 0;
		state.tagReturn = new ArhivachFilterState.TagReturn(readToken, input.getText().toString(),
				results, page, first, offset, tagRequestError);
		((FragmentHandler) requireActivity()).pushFragment(new BrowserFragment(Uri.parse("https://arhivach.vc/"))
				.forReadVerification(request));
	}

	private boolean restoreTagRequest() {
		if (readToken == null) return false;
		String token = readToken;
		readToken = null;
		SiteReadRecovery model = new ViewModelProvider(requireActivity()).get(SiteReadRecovery.class);
		var verified = model.consume(token, owner, null);
		model.cancel(token);
		var snapshot = state.tagReturn;
		if (snapshot == null || !snapshot.token().equals(token)) return false;
		state.tagReturn = null;
		if (!snapshot.query().equals(input.getText().toString())) return false;
		results = snapshot.rows();
		page = snapshot.page();
		paging.reset();
		paging.appended(0, results.size());
		tagRequestError = snapshot.failure();
		if (!results.isEmpty()) resultAdapter.notifyItemRangeInserted(0, results.size());
		resultAdapter.notifyItemChanged(results.size());
		((LinearLayoutManager) resultList.getLayoutManager()).scrollToPositionWithOffset(snapshot.first(), snapshot.offset());
		// Back keeps the failed footer and the selection. Only a completed check repeats the page.
		if (verified != null && verified.number() == page) requestTags();
		return true;
	}

	private void bindRetry(LinearLayout footer) {
		Button retry = ArhivachFiltersFragment.action(requireContext(), R.string.arhivach_filters_retry, false);
		retry.setOnClickListener(v -> { retry.setEnabled(false); requestTags(); });
		footer.addView(retry);
		if (tagRequestError.type == ErrorItem.Type.BROWSER_CHALLENGE || tagRequestError.type == ErrorItem.Type.FIREWALL_BLOCK) {
			Button browser = ArhivachFiltersFragment.action(requireContext(), R.string.site_access_verify, false);
			browser.setOnClickListener(v -> openTagVerification());
			footer.addView(browser);
		}
	}
}

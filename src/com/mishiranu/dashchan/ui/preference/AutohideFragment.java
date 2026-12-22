package com.mishiranu.dashchan.ui.preference;

import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.content.ChanManager;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.storage.AutohideStorage;
import com.mishiranu.dashchan.content.storage.AutohideStorage.HideMode;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.CustomSearchView;
import com.mishiranu.dashchan.widget.ErrorEditTextSetter;
import com.mishiranu.dashchan.widget.MenuExpandListener;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ViewFactory;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public class AutohideFragment extends BaseListFragment {
	@Override protected boolean useStandardServiceAppearance() { return true; }
	private static final String EXTRA_SEARCH_QUERY = "searchQuery";
	private static final String EXTRA_SEARCH_FOCUSED = "searchFocused";

	private final ArrayList<AutohideStorage.AutohideItem> items = new ArrayList<>();

	private CustomSearchView searchView;
	private MenuItem searchMenuItem;

	private String searchQuery;
	private long searchBackRevision;
	private boolean predictiveSearchCommit;
	private boolean searchFocused;

	@Override
	public void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		searchQuery = savedInstanceState != null ? savedInstanceState.getString(EXTRA_SEARCH_QUERY) : null;
		searchFocused = savedInstanceState != null && savedInstanceState.getBoolean(EXTRA_SEARCH_FOCUSED);
	}

	@Override
	public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);

		searchView = obtainSearchView();
		searchView.setHint(getString(R.string.filter));
		searchView.setOnChangeListener(query -> {
			((Adapter) getRecyclerView().getAdapter()).setSearchQuery(query);
			if (searchQuery != null) {
				if (!java.util.Objects.equals(searchQuery, query)) searchBackRevision++;
				searchQuery = query;
			}
		});
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.autohide), null);
		items.addAll(AutohideStorage.getInstance().getItems());
		if (items.isEmpty()) {
			setErrorText(getString(R.string.no_rules_defined));
		}
		getRecyclerView().setAdapter(new Adapter());
	}

	@Override
	public void onDestroyView() {
		super.onDestroyView();

		searchView = null;
		searchMenuItem = null;
	}

	@Override
	public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);

		if (searchView != null) {
			searchFocused = searchView.isSearchFocused();
		}
		outState.putString(EXTRA_SEARCH_QUERY, searchQuery);
		outState.putBoolean(EXTRA_SEARCH_FOCUSED, searchFocused);
	}

	@Override
	public boolean onBackPressed() {
		if (searchMenuItem != null && searchMenuItem.isActionViewExpanded()) {
			searchMenuItem.collapseActionView();
			return true;
		}
		return false;
	}

	@Override
	public boolean canHandleBack() {
		return searchMenuItem != null && searchMenuItem.isActionViewExpanded();
	}

	@Override public View getPredictiveSearchView() { return canHandleBack() ? searchView : null; }
	@Override public long getBackActionRevision() { return searchBackRevision; }
	@Override public boolean commitPredictiveSearchBack(View expected, long revision) {
		if (getPredictiveSearchView() != expected || expected == null || searchBackRevision != revision) return false;
		predictiveSearchCommit = true;
		try { return onBackPressed(); } finally { predictiveSearchCommit = false; }
	}

	@Override
	public void onCreateOptionsMenu(Menu menu, boolean primary) {
		menu.add(0, R.id.menu_new_rule, 0, R.string.new_rule)
				.setIcon(((FragmentHandler) requireActivity()).getActionBarIcon(R.attr.iconActionAddRule))
				.setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_IF_ROOM);
		menu.add(0, R.id.menu_quick_filter, 1, R.string.quick_filter_action)
				.setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_IF_ROOM);
		MenuItem searchMenuItem = menu.add(0, R.id.menu_search, 0, R.string.filter)
				.setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
		menu.add(0, R.id.menu_autohide_settings, 2, R.string.preferences);
		if (primary) {
			this.searchMenuItem = searchMenuItem;
			searchMenuItem.setActionView(searchView);
			searchMenuItem.setOnActionExpandListener(new MenuExpandListener((menuItem, expand) -> {
				searchBackRevision++;
				if (expand) {
					searchView.setFocusOnExpand(searchFocused);
					if (searchQuery != null) {
						searchView.setQuery(searchQuery);
					} else {
						searchQuery = "";
					}
				} else {
					searchQuery = null;
				}
				((Adapter) getRecyclerView().getAdapter()).setSearchQuery(searchQuery);
				invalidateOptionsMenu();
				requireView().post(this::notifyBackNavigationChanged);
				return true;
			}, () -> !predictiveSearchCommit));
			if (searchQuery != null) {
				searchMenuItem.expandActionView();
			}
		}
	}

	@Override
	public void onPrepareOptionsMenu(Menu menu, boolean primary) {
		menu.findItem(R.id.menu_new_rule).setVisible(searchQuery == null);
		menu.findItem(R.id.menu_quick_filter).setVisible(searchQuery == null);
		menu.findItem(R.id.menu_autohide_settings).setVisible(searchQuery == null);
	}

	@Override
	public boolean onMenuItemSelected(MenuItem item) {
		if (item.getItemId() == R.id.menu_new_rule) {
			editRule(null, -1);
			return true;
		} else if (item.getItemId() == R.id.menu_quick_filter) {
			editQuickRule(null, -1);
			return true;
		} else if (item.getItemId() == R.id.menu_autohide_settings) {
			((FragmentHandler) requireActivity()).pushFragment(new AutohideSettingsFragment());
			return true;
		} else if (item.getItemId() == R.id.menu_search) {
			if (item == searchMenuItem) {
				searchFocused = true;
				return false;
			} else if (searchMenuItem != null) {
				searchFocused = true;
				searchMenuItem.expandActionView();
				return true;
			} else {
				return true;
			}
		}
		return super.onMenuItemSelected(item);
	}

	private void editRule(AutohideStorage.AutohideItem autohideItem, int index) {
		AutohideDialog dialog = new AutohideDialog(autohideItem, index);
		dialog.show(getChildFragmentManager(), AutohideDialog.class.getName());
	}

	private void editQuickRule(AutohideStorage.AutohideItem autohideItem, int index) {
		QuickAutohideDialog dialog = new QuickAutohideDialog(autohideItem, index);
		dialog.show(getChildFragmentManager(), QuickAutohideDialog.class.getName());
	}

	private void onEditComplete(AutohideStorage.AutohideItem autohideItem, int index) {
		Adapter adapter = (Adapter) getRecyclerView().getAdapter();
		if (index == -1) {
			AutohideStorage.getInstance().add(autohideItem);
			items.add(autohideItem);
			setErrorText(null);
		} else if (index >= 0) {
			AutohideStorage.getInstance().update(index, autohideItem);
			items.set(index, autohideItem);
		}
		adapter.invalidate();
	}

	private boolean hasDuplicateQuickRule(String value, int editedIndex) {
		for (int i = 0; i < items.size(); i++) {
			AutohideStorage.AutohideItem item = items.get(i);
			if (i != editedIndex && item.matchMode == AutohideStorage.AutohideItem.MatchMode.LITERAL
					&& item.value.equalsIgnoreCase(value)) {
				return true;
			}
		}
		return false;
	}

	private void onQuickEditComplete(String value, int index) {
		AutohideStorage.AutohideItem oldItem = index >= 0 ? items.get(index) : null;
		boolean optionOriginalPost = oldItem == null || oldItem.optionOriginalPost;
		boolean optionReplies = oldItem == null || oldItem.optionReplies;
		AutohideStorage.AutohideItem autohideItem = new AutohideStorage.AutohideItem(null, null, null,
				optionOriginalPost, optionReplies, false, true, true, false, false,
				AutohideStorage.AutohideItem.MatchMode.LITERAL, value);
		if (oldItem != null) autohideItem.hideMode = oldItem.hideMode;
		onEditComplete(autohideItem, index);
	}

	private void onDelete(int index) {
		AutohideStorage.getInstance().delete(index);
		items.remove(index);
		((Adapter) getRecyclerView().getAdapter()).invalidate();
		if (items.isEmpty()) {
			setErrorText(getString(R.string.no_rules_defined));
		}
	}

	private class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder>
			implements ListViewUtils.ClickCallback<Void, RecyclerView.ViewHolder> {
		private static final int VIEW_TYPE_HEADER = 0;
		private static final int VIEW_TYPE_RULE = 1;
		private static final float PAUSED_ALPHA = 0.5f;

		private final ArrayList<AutohideStorage.AutohideItem> filteredItems = new ArrayList<>();
		private String searchQuery;

		public void setSearchQuery(String searchQuery) {
			filteredItems.clear();
			this.searchQuery = searchQuery;
			if (!StringUtils.isEmpty(searchQuery)) {
				Locale locale = Locale.getDefault();
				for (AutohideStorage.AutohideItem item : items) {
					if (!StringUtils.isEmpty(item.value) &&
							item.value.toLowerCase(locale).contains(searchQuery.toLowerCase(locale)) ||
							item.find(searchQuery) != null) {
						filteredItems.add(item);
					}
				}
			}
			notifyDataSetChanged();
		}

		public void invalidate() {
			setSearchQuery(searchQuery);
		}

		public AutohideStorage.AutohideItem getItem(int position) {
			int itemPosition = position - 1;
			return !StringUtils.isEmpty(searchQuery) ? filteredItems.get(itemPosition) : items.get(itemPosition);
		}

		@Override
		public int getItemCount() {
			return 1 + (!StringUtils.isEmpty(searchQuery) ? filteredItems.size() : items.size());
		}

		@Override
		public int getItemViewType(int position) {
			return position == 0 ? VIEW_TYPE_HEADER : VIEW_TYPE_RULE;
		}

		@Override
		public boolean onItemClick(RecyclerView.ViewHolder holder, int position, Void nothing, boolean longClick) {
			if (position == 0) {
				return false;
			}
			AutohideStorage.AutohideItem autohideItem = getItem(position);
			int index = items.indexOf(autohideItem);
			if (autohideItem.matchMode == AutohideStorage.AutohideItem.MatchMode.LITERAL) {
				editQuickRule(autohideItem, index);
			} else {
				editRule(autohideItem, index);
			}
			return true;
		}

		@NonNull
		@Override
		public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
			if (viewType == VIEW_TYPE_HEADER) {
				HeaderViewHolder holder = new HeaderViewHolder(makeHeaderView(parent));
				holder.originalPost.checkBox.setOnClickListener(v -> setScopeForAll(
						AutohideStorage.AutohideItem.Scope.ORIGINAL_POST, holder.originalPost.checkBox.isChecked()));
				holder.replies.checkBox.setOnClickListener(v -> setScopeForAll(
						AutohideStorage.AutohideItem.Scope.REPLIES, holder.replies.checkBox.isChecked()));
				return holder;
			}
			ViewFactory.TwoLinesViewHolder twoLines = ViewFactory.makeTwoLinesListItem(parent,
					ViewFactory.FEATURE_MULTILINE_TITLE | ViewFactory.FEATURE_WIDGET);
			twoLines.widgetFrame.setVisibility(View.VISIBLE);
			twoLines.widgetFrame.setOrientation(LinearLayout.HORIZONTAL);
			RuleViewHolder holder = new RuleViewHolder(twoLines,
					addScopeCheckBox(twoLines.widgetFrame, R.string.hide_in_original_post),
					addScopeCheckBox(twoLines.widgetFrame, R.string.hide_in_replies));
			holder.originalPost.setOnClickListener(v -> setScope(holder,
					AutohideStorage.AutohideItem.Scope.ORIGINAL_POST, holder.originalPost.isChecked()));
			holder.replies.setOnClickListener(v -> setScope(holder,
					AutohideStorage.AutohideItem.Scope.REPLIES, holder.replies.isChecked()));
			return ListViewUtils.bind(holder, false, null, this);
		}

		@Override
		public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
			if (holder instanceof HeaderViewHolder) {
				bindHeader((HeaderViewHolder) holder);
				return;
			}
			RuleViewHolder ruleHolder = (RuleViewHolder) holder;
			ViewFactory.TwoLinesViewHolder viewHolder = ruleHolder.twoLines;
			AutohideStorage.AutohideItem autohideItem = getItem(position);
			ruleHolder.originalPost.setChecked(autohideItem.optionOriginalPost);
			ruleHolder.replies.setChecked(autohideItem.optionReplies);
			holder.itemView.setAlpha(autohideItem.isEnabled() ? 1f : PAUSED_ALPHA);
			((com.mishiranu.dashchan.widget.ScopeCheckBox) ruleHolder.originalPost).refreshAppearance();
			((com.mishiranu.dashchan.widget.ScopeCheckBox) ruleHolder.replies).refreshAppearance();
			viewHolder.text1.setText(StringUtils.isEmpty(autohideItem.value)
					? getString(R.string.all_posts) : autohideItem.value);
			viewHolder.text2.setText(ruleSummary(holder.itemView.getContext(), autohideItem));
			InterfaceAppearance.serviceRow(holder.itemView, viewHolder.text1, viewHolder.text2, null);
		}

		private void setScope(RuleViewHolder holder, AutohideStorage.AutohideItem.Scope scope,
				boolean enabled) {
			int position = holder.getBindingAdapterPosition();
			if (position > 0) {
				AutohideStorage.AutohideItem autohideItem = getItem(position);
				int index = items.indexOf(autohideItem);
				if (index >= 0) {
					AutohideStorage.getInstance().setScope(index, scope, enabled);
					notifyItemChanged(position);
					notifyItemChanged(0);
				}
			}
		}

		private void setScopeForAll(AutohideStorage.AutohideItem.Scope scope, boolean enabled) {
			AutohideStorage.getInstance().setScopeForAll(scope, enabled);
			notifyDataSetChanged();
		}

		private void bindHeader(HeaderViewHolder holder) {
			int originalPostCount = 0;
			int repliesCount = 0;
			for (AutohideStorage.AutohideItem item : items) {
				if (item.optionOriginalPost) {
					originalPostCount++;
				}
				if (item.optionReplies) {
					repliesCount++;
				}
			}
			holder.originalPost.setState(items.size(), originalPostCount);
			holder.replies.setState(items.size(), repliesCount);
		}
	}

	/** Show the saved per-rule action first, even when the scope controls leave little room. */
	private static CharSequence ruleSummary(Context context, AutohideStorage.AutohideItem item) {
		SpannableStringBuilder summary = new SpannableStringBuilder(context.getText(hideModeTitle(item.hideMode)));
		if (item.hideMode != HideMode.INHERIT) {
			summary.setSpan(new StyleSpan(Typeface.BOLD), 0, summary.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
		}
		StringJoiner fields = new StringJoiner(", ");
		if (item.optionSubject) fields.add(context.getText(R.string.subject));
		if (item.optionComment) fields.add(context.getText(R.string.comment));
		if (item.optionName) fields.add(context.getText(R.string.name));
		if (item.optionFileName) fields.add(context.getText(R.string.rule_filename));
		summary.append(" · ");
		if (fields.length() == 0) {
			summary.append(context.getText(R.string.autohide_list_no_fields));
		} else {
			Locale locale = context.getResources().getConfiguration().getLocales().get(0);
			summary.append(fields.toString().toLowerCase(locale));
		}
		if (!StringUtils.isEmpty(item.boardName)) summary.append(" · /").append(item.boardName).append('/');
		if (!StringUtils.isEmpty(item.threadNumber)) summary.append(" · №").append(item.threadNumber);
		if (item.optionSage) summary.append(" · ").append(context.getText(R.string.rule_sage));
		return summary;
	}

	private static class RuleViewHolder extends RecyclerView.ViewHolder {
		public final ViewFactory.TwoLinesViewHolder twoLines;
		public final CheckBox originalPost;
		public final CheckBox replies;

		public RuleViewHolder(ViewFactory.TwoLinesViewHolder twoLines, CheckBox originalPost, CheckBox replies) {
			super(twoLines.view);
			this.twoLines = twoLines;
			this.originalPost = originalPost;
			this.replies = replies;
		}
	}

	private static class HeaderViewHolder extends RecyclerView.ViewHolder {
		public final AggregateCheckView originalPost;
		public final AggregateCheckView replies;

		public HeaderViewHolder(View itemView) {
			super(itemView);
			originalPost = itemView.findViewById(R.id.autohide_scope_original_post);
			replies = itemView.findViewById(R.id.autohide_scope_replies);
		}
	}

	private static class AggregateCheckView extends FrameLayout {
		public final com.mishiranu.dashchan.widget.ScopeCheckBox checkBox;
		private final CharSequence label;

		public AggregateCheckView(Context context, int labelResId) {
			super(context);
			label = context.getText(labelResId);
			checkBox = new com.mishiranu.dashchan.widget.ScopeCheckBox(context);
			LayoutParams checkParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
					Gravity.CENTER);
			addView(checkBox, checkParams);

		}

		public void setState(int totalCount, int checkedCount) {
			boolean mixed = checkedCount > 0 && checkedCount < totalCount;
			checkBox.setEnabled(totalCount > 0);
			checkBox.setChecked(totalCount > 0 && checkedCount == totalCount);
			checkBox.setMixed(mixed);
			checkBox.setContentDescription(label);
			checkBox.refreshAppearance();
		}
	}

	private static View makeHeaderView(ViewGroup parent) {
		Context context = parent.getContext();
		LinearLayout root = new LinearLayout(context);
		root.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		root.setOrientation(LinearLayout.HORIZONTAL);
		root.setGravity(Gravity.CENTER_VERTICAL);
		root.setPaddingRelative(dp(context, 16f), dp(context, 8f), dp(context, 16f), dp(context, 8f));
		root.setMinimumHeight(dp(context, 72f));

		LinearLayout textLayout = new LinearLayout(context);
		textLayout.setOrientation(LinearLayout.VERTICAL);
		TextView title = makeHeaderText(context, R.string.autohide_scope, 16f, false);
		title.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
		InterfaceAppearance.standardContentHeading(title);
		TextView summary = makeHeaderText(context, R.string.all_rules, 14f, true);
		textLayout.addView(title, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		textLayout.addView(summary, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0,
				LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
		textParams.setMarginEnd(dp(context, 16f));
		root.addView(textLayout, textParams);

		root.addView(makeHeaderScope(context, R.string.original_post_short,
				R.id.autohide_scope_original_post), new LinearLayout.LayoutParams(dp(context, 64f),
				LinearLayout.LayoutParams.WRAP_CONTENT));
		root.addView(makeHeaderScope(context, R.string.replies,
				R.id.autohide_scope_replies), new LinearLayout.LayoutParams(dp(context, 64f),
				LinearLayout.LayoutParams.WRAP_CONTENT));
		return root;
	}

	private static LinearLayout makeHeaderScope(Context context, int titleResId, int checkId) {
		LinearLayout column = new LinearLayout(context);
		column.setOrientation(LinearLayout.VERTICAL);
		column.setGravity(Gravity.CENTER_HORIZONTAL);
		TextView label = makeHeaderText(context, titleResId, 12f, true);
		column.addView(label, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		AggregateCheckView checkView = new AggregateCheckView(context, titleResId);
		checkView.setId(checkId);
		column.addView(checkView, LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 48f));
		return column;
	}

	private static TextView makeHeaderText(Context context, int textResId, float textSize, boolean secondary) {
		TextView textView = new TextView(context);
		textView.setText(textResId);
		textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize);
		if (secondary) {
			textView.setTextColor(ResourceUtils.getColorStateList(context, android.R.attr.textColorSecondary));
		}
		ThemeEngine.applyStyle(textView);
		if (secondary) InterfaceAppearance.standardCustomCaption(textView);
		return textView;
	}

	private static CheckBox addScopeCheckBox(LinearLayout parent, int descriptionResId) {
		Context context = parent.getContext();
		FrameLayout cell = new FrameLayout(context);
		parent.addView(cell, new LinearLayout.LayoutParams(dp(context, 64f),
				LinearLayout.LayoutParams.MATCH_PARENT));
		CheckBox checkBox = new com.mishiranu.dashchan.widget.ScopeCheckBox(context);
		checkBox.setContentDescription(context.getText(descriptionResId));
		cell.addView(checkBox, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
				FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
		return checkBox;
	}

	private static int dp(Context context, float value) {
		return (int) (value * ResourceUtils.obtainDensity(context) + 0.5f);
	}

	private static final HideMode[] HIDE_MODE_CHOICES = {HideMode.INHERIT, HideMode.COLLAPSE, HideMode.REMOVE};

	private static int hideModeTitle(HideMode mode) {
		return switch (mode) {
			case INHERIT -> R.string.autohide_mode_inherit;
			case COLLAPSE -> R.string.autohide_mode_collapse;
			case REMOVE -> R.string.autohide_mode_remove;
		};
	}

	private static void bindHideModeSelector(AutohideDialog editor, View selector) {
		selector.setOnClickListener(v -> new InstanceDialog(editor.getChildFragmentManager(), "hideMode", provider -> {
			AutohideDialog owner = (AutohideDialog) provider.getParentFragment();
			Context context = provider.getContext();
			CharSequence[] titles = new CharSequence[HIDE_MODE_CHOICES.length];
			int selected = 0;
			for (int i = 0; i < HIDE_MODE_CHOICES.length; i++) {
				HideMode mode = HIDE_MODE_CHOICES[i];
				titles[i] = context.getText(hideModeTitle(mode));
				if (mode == owner.hideMode) selected = i;
			}
			AlertDialog picker = MotionDialogBuilder.standard(context).withPredictiveDismissal()
					.setTitle(R.string.autohide_mode)
					.setSingleChoiceItems(titles, selected, (dialog, which) -> {
						owner.setHideMode(HIDE_MODE_CHOICES[which]);
						dialog.dismiss();
					})
					.setNegativeButton(android.R.string.cancel, null)
					.create();
			com.mishiranu.dashchan.content.security.AppSecurity.protectDialog(picker);
			return picker;
		}));
	}

	private static void showHideMode(TextView selector, HideMode mode) {
		Context context = selector.getContext();
		selector.setText(context.getString(R.string.autohide_mode__format, context.getText(hideModeTitle(mode))));
	}

	public static class QuickAutohideDialog extends DialogFragment {
		private static final String EXTRA_ITEM = "item";
		private static final String EXTRA_INDEX = "index";
		private static final String EXTRA_VALUE = "value";

		private View dialogView;
		private EditText valueEdit;

		public QuickAutohideDialog() {}

		public QuickAutohideDialog(AutohideStorage.AutohideItem autohideItem, int index) {
			Bundle args = new Bundle();
			args.putParcelable(EXTRA_ITEM, autohideItem);
			args.putInt(EXTRA_INDEX, index);
			setArguments(args);
		}

		@SuppressLint("InflateParams")
		@Override
		public void onCreate(Bundle savedInstanceState) {
			super.onCreate(savedInstanceState);
			dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_quick_autohide, null);
			valueEdit = dialogView.findViewById(R.id.quick_filter_value);
			AutohideStorage.AutohideItem autohideItem = AndroidUtils.getParcelable(requireArguments(),
					EXTRA_ITEM, AutohideStorage.AutohideItem.class);
			String value = savedInstanceState != null ? savedInstanceState.getString(EXTRA_VALUE) : null;
			if (value == null && autohideItem != null) {
				value = autohideItem.value;
			}
			valueEdit.setText(value);
			valueEdit.setSelection(valueEdit.length());
			InterfaceAppearance.standardAutohideContent(dialogView, true);
		}

		@Override
		public void onSaveInstanceState(@NonNull Bundle outState) {
			super.onSaveInstanceState(outState);
			outState.putString(EXTRA_VALUE, valueEdit.getText().toString());
		}

		@NonNull
		@Override
		public AlertDialog onCreateDialog(Bundle savedInstanceState) {
			int index = requireArguments().getInt(EXTRA_INDEX);
			AlertDialog.Builder builder = MotionDialogBuilder.standard(requireContext()).withPredictiveDismissal()
					.setTitle(R.string.quick_filter)
					.setView(dialogView)
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(index >= 0 ? R.string.save : R.string.save_filter, null);
			if (index >= 0) {
				builder.setNeutralButton(R.string.delete,
						(dialog, which) -> ((AutohideFragment) getParentFragment()).onDelete(index));
			}
			AlertDialog dialog = builder.create();
			InterfaceAppearance.standardCustomDialogContent(dialog, dialogView);
			dialog.setOnShowListener(ignored -> {
				dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
					String value = valueEdit.getText().toString().trim();
					if (StringUtils.isEmpty(value)) {
						valueEdit.setError(getString(R.string.quick_filter_empty));
						return;
					}
					AutohideFragment fragment = (AutohideFragment) getParentFragment();
					if (fragment.hasDuplicateQuickRule(value, index)) {
						valueEdit.setError(getString(R.string.quick_filter_already_exists));
						return;
					}
					fragment.onQuickEditComplete(value, index);
					dialog.dismiss();
				});
				valueEdit.requestFocus();
			});
			dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
			return dialog;
		}
	}

	public static class AutohideDialog extends DialogFragment implements ChanMultiChoiceDialog.Callback {
		private static final String EXTRA_ITEM = "item";
		private static final String EXTRA_INDEX = "index";

		private com.mishiranu.dashchan.widget.RuleEditorPage page;
		private static final String SCOPE_OPEN = "ruleScopeOpen", TEST_OPEN = "ruleTestOpen", TEST_VALUE = "ruleTestValue";
		private final HashSet<String> selectedChanNames = new HashSet<>();

		private ScrollView scrollView;
		private TextView chanNameSelector;
		private HideMode hideMode;
		private EditText boardNameEdit;
		private EditText threadNumberEdit;
		private android.widget.CompoundButton autohideOriginalPost;
		private android.widget.CompoundButton autohideReplies;
		private android.widget.CompoundButton autohideSage;
		private android.widget.CompoundButton autohideSubject;
		private android.widget.CompoundButton autohideComment;
		private android.widget.CompoundButton autohideName;
		private android.widget.CompoundButton autohideFileName;
		private EditText valueEdit;
		private TextView errorText;
		private TextView matcherText;
		private EditText testStringEdit;

		public AutohideDialog() {}

		public AutohideDialog(AutohideStorage.AutohideItem autohideItem, int index) {
			Bundle args = new Bundle();
			args.putParcelable(EXTRA_ITEM, autohideItem);
			args.putInt(EXTRA_INDEX, index);
			setArguments(args);
		}

		@SuppressLint("InflateParams")
		@Override
		public void onCreate(Bundle savedInstanceState) {
			super.onCreate(savedInstanceState);
			int index = requireArguments().getInt(EXTRA_INDEX);
			if (com.mishiranu.dashchan.widget.CompactDialogUi.isEnabled()) {
				page = new com.mishiranu.dashchan.widget.RuleEditorPage(requireContext(), index >= 0,
						this::dismiss, () -> saveRule(false), () -> confirm(true));
			}
			ScrollView view = page != null ? page.scroll : (ScrollView) LayoutInflater.from(requireContext())
					.inflate(R.layout.dialog_autohide, null);
			scrollView = view;
			chanNameSelector = view.findViewById(R.id.chan_name);
			bindHideModeSelector(this, view.findViewById(R.id.autohide_mode));
			boardNameEdit = view.findViewById(R.id.board_name);
			threadNumberEdit = view.findViewById(R.id.thread_number);
			autohideOriginalPost = view.findViewById(R.id.autohide_original_post);
			autohideReplies = view.findViewById(R.id.autohide_replies);
			autohideSage = view.findViewById(R.id.autohide_sage);
			autohideSubject = view.findViewById(R.id.autohide_subject);
			autohideComment = view.findViewById(R.id.autohide_comment);
			autohideName = view.findViewById(R.id.autohide_name);
			autohideFileName = view.findViewById(R.id.autohide_file_name);
			valueEdit = view.findViewById(R.id.value);
			errorText = view.findViewById(R.id.error_text);
			matcherText = view.findViewById(R.id.matcher_result);
			testStringEdit = view.findViewById(R.id.test_string);
			valueEdit.addTextChangedListener(valueListener);
			testStringEdit.addTextChangedListener(testStringListener);
			chanNameSelector.setOnClickListener(v -> new ChanMultiChoiceDialog(selectedChanNames).show(this));
			chanNameSelector.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
			if (!ChanManager.getInstance().hasMultipleAvailableChans()) {
				chanNameSelector.setVisibility(View.GONE);
			}
			AutohideStorage.AutohideItem autohideItem = null;
			if (savedInstanceState != null) {
				autohideItem = AndroidUtils.getParcelable(savedInstanceState, EXTRA_ITEM,
						AutohideStorage.AutohideItem.class);
			}
			if (autohideItem == null) {
				autohideItem = AndroidUtils.getParcelable(requireArguments(), EXTRA_ITEM,
						AutohideStorage.AutohideItem.class);
			}
			setHideMode(autohideItem != null ? autohideItem.hideMode : HideMode.INHERIT);
			if (autohideItem != null) {
				if (autohideItem.chanNames != null) {
					selectedChanNames.addAll(autohideItem.chanNames);
				}
				updateSelectedText();
				boardNameEdit.setText(autohideItem.boardName);
				threadNumberEdit.setText(autohideItem.threadNumber);
				autohideOriginalPost.setChecked(autohideItem.optionOriginalPost);
				autohideReplies.setChecked(autohideItem.optionReplies);
				autohideSage.setChecked(autohideItem.optionSage);
				autohideSubject.setChecked(autohideItem.optionSubject);
				autohideComment.setChecked(autohideItem.optionComment);
				autohideName.setChecked(autohideItem.optionName);
				autohideFileName.setChecked(autohideItem.optionFileName);
				valueEdit.setText(autohideItem.value);
			} else {
				chanNameSelector.setText(R.string.all_forums);
				boardNameEdit.setText(null);
				threadNumberEdit.setText(null);
				autohideOriginalPost.setChecked(true);
				autohideReplies.setChecked(true);
				autohideSage.setChecked(false);
				autohideSubject.setChecked(true);
				autohideComment.setChecked(true);
				autohideName.setChecked(true);
				autohideFileName.setChecked(false);
				valueEdit.setText(null);
			}
			if (page != null) {
				TextWatcher summaryWatcher = new TextWatcher() {
					public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
					public void onTextChanged(CharSequence s, int start, int before, int count) { updateScopeSummary(); }
					public void afterTextChanged(Editable s) {}
				};
				boardNameEdit.addTextChangedListener(summaryWatcher);
				threadNumberEdit.addTextChangedListener(summaryWatcher);
				updateScopeSummary();
				if (savedInstanceState != null) {
					page.expandScope(savedInstanceState.getBoolean(SCOPE_OPEN));
					page.expandTest(savedInstanceState.getBoolean(TEST_OPEN));
					testStringEdit.setText(savedInstanceState.getString(TEST_VALUE, ""));
				}
				page.onTestVisibilityChanged = this::updateTestResult;
			} else InterfaceAppearance.standardAutohideContent(scrollView, false);
			updateTestResult();
		}

		private void setHideMode(HideMode mode) {
			hideMode = mode;
			if (page != null) page.setHideModeLabel(hideModeTitle(mode));
			else showHideMode(scrollView.findViewById(R.id.autohide_mode), mode);
		}

		@Override
		public void onSaveInstanceState(@NonNull Bundle outState) {
			super.onSaveInstanceState(outState);
			outState.putParcelable(EXTRA_ITEM, readDialogView());
			if (page != null) {
				outState.putBoolean(SCOPE_OPEN, page.scopeOpen());
				outState.putBoolean(TEST_OPEN, page.testOpen());
				outState.putString(TEST_VALUE, testStringEdit.getText().toString());
			}
		}

		@NonNull
		@Override
		public android.app.Dialog onCreateDialog(Bundle savedInstanceState) {
			if (page != null) {
				android.app.Dialog dialog = page.dialog();
				if (isCancelable()) com.mishiranu.dashchan.widget.PredictiveBackMotion.installDialogDismissal(dialog);
				return dialog;
			}
			int index = requireArguments().getInt(EXTRA_INDEX);
			AlertDialog.Builder builder = MotionDialogBuilder.standard(requireContext()).withPredictiveDismissal()
					.setView(scrollView)
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(R.string.save, (d, which) -> ((AutohideFragment) getParentFragment())
							.onEditComplete(readDialogView(), index));
			if (index >= 0) {
				builder.setNeutralButton(R.string.delete,
						(d, which) -> ((AutohideFragment) getParentFragment()).onDelete(index));
			}
			AlertDialog dialog = builder.create();
			InterfaceAppearance.standardCustomDialogContent(dialog, scrollView);
			dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
			return dialog;
		}

		private void updateScopeSummary() {
			if (page != null) page.summary(chanNameSelector.getText(), boardNameEdit.getText(), threadNumberEdit.getText());
		}

		private void saveRule(boolean accepted) {
			if (page == null || workPattern == null) return;
			AutohideStorage.AutohideItem item = readDialogView();
			if (!accepted && valueEdit.length() == 0 && item.isEnabled() &&
					(item.optionSubject || item.optionComment || item.optionName || item.optionFileName)) {
				confirm(false); return;
			}
			((AutohideFragment) requireParentFragment()).onEditComplete(item, requireArguments().getInt(EXTRA_INDEX));
			dismiss();
		}

		private void confirm(boolean delete) {
			String tag = "ruleConfirmation";
			if (getChildFragmentManager().isStateSaved() || getChildFragmentManager().findFragmentByTag(tag) != null) return;
			RuleConfirmation dialog = new RuleConfirmation();
			Bundle args = new Bundle(); args.putBoolean("delete", delete); dialog.setArguments(args);
			dialog.showNow(getChildFragmentManager(), tag);
		}

		public static class RuleConfirmation extends DialogFragment {
			@NonNull @Override public AlertDialog onCreateDialog(Bundle state) {
				boolean delete = requireArguments().getBoolean("delete");
				AlertDialog dialog = MotionDialogBuilder.standard(requireContext(), delete).withPredictiveDismissal()
						.setMessage(delete ? R.string.rule_delete_prompt : R.string.rule_empty_prompt)
						.setNegativeButton(android.R.string.cancel, null)
						.setPositiveButton(delete ? R.string.delete : R.string.save, (d, which) -> {
							AutohideDialog editor = (AutohideDialog) requireParentFragment();
							if (editor.page == null) return;
							if (!delete) { editor.saveRule(true); return; }
							int index = editor.requireArguments().getInt(EXTRA_INDEX);
							if (index >= 0) ((AutohideFragment) editor.requireParentFragment()).onDelete(index);
							editor.dismiss();
						}).create();
				com.mishiranu.dashchan.content.security.AppSecurity.protectDialog(dialog);
				return dialog;
			}
		}

		private void updateSelectedText() {
			String chanNameText;
			int size = selectedChanNames.size();
			if (size == 0) {
				chanNameText = getString(R.string.all_forums);
			} else if (size > 1) {
				chanNameText = getString(R.string.multiple_forums);
			} else {
				String chanName = selectedChanNames.iterator().next();
				Chan chan = Chan.get(chanName);
				String title = chan.name != null ? chan.configuration.getTitle() : chanName;
				chanNameText = getString(R.string.forum_only__format, title);
			}
			chanNameSelector.setText(chanNameText);
			updateScopeSummary();
		}

		private AutohideStorage.AutohideItem readDialogView() {
			String boardName = boardNameEdit.getText().toString();
			String threadNumber = threadNumberEdit.getText().toString();
			boolean optionOriginalPost = autohideOriginalPost.isChecked();
			boolean optionReplies = autohideReplies.isChecked();
			boolean optionSage = autohideSage.isChecked();
			boolean optionSubject = autohideSubject.isChecked();
			boolean optionComment = autohideComment.isChecked();
			boolean optionName = autohideName.isChecked();
			boolean optionFileName = autohideFileName.isChecked();
			String value = valueEdit.getText().toString();
			AutohideStorage.AutohideItem item = new AutohideStorage.AutohideItem(
					selectedChanNames.size() > 0 ? selectedChanNames : null,
					boardName, threadNumber, optionOriginalPost, optionReplies, optionSage,
					optionSubject, optionComment, optionName, optionFileName,
					AutohideStorage.AutohideItem.MatchMode.REGEX, value);
			item.hideMode = hideMode;
			return item;
		}

		@Override
		public void onChansSelected(Collection<String> chanNames) {
			selectedChanNames.clear();
			selectedChanNames.addAll(chanNames);
			updateSelectedText();
		}

		private BackgroundColorSpan errorSpan;
		private ErrorEditTextSetter errorValueSetter;

		private void updateError(int index, String text) {
			if (page != null) {
				boolean invalid = text != null;
				errorText.setText(invalid ? getString(R.string.rule_error, text) : "");
				errorText.setVisibility(invalid ? View.VISIBLE : View.GONE);
				page.save.setEnabled(!invalid);
				return;
			}
			boolean error = index >= 0;
			Editable value = valueEdit.getEditableText();
			if (error) {
				if (errorSpan == null) {
					errorSpan = new BackgroundColorSpan(ResourceUtils.getColor(requireContext(),
							R.attr.colorTextError));
				} else {
					value.removeSpan(errorSpan);
				}
				if (index > 0) {
					value.setSpan(errorSpan, index - 1, index, Editable.SPAN_EXCLUSIVE_EXCLUSIVE);
				}
			} else if (errorSpan != null) {
				value.removeSpan(errorSpan);
			}
			if (errorValueSetter == null) {
				errorValueSetter = new ErrorEditTextSetter(valueEdit);
			}
			errorValueSetter.setError(error);
			if (StringUtils.isEmpty(text)) {
				errorText.setVisibility(View.GONE);
			} else {
				scrollView.post(() -> {
					int position = errorText.getBottom() - scrollView.getHeight();
					if (scrollView.getScrollY() < position) {
						int limit = Integer.MAX_VALUE;
						int start = valueEdit.getSelectionStart();
						if (start >= 0) {
							Layout layout = valueEdit.getLayout();
							limit = layout.getLineTop(layout.getLineForOffset(start)) + valueEdit.getTop();
						}
						if (limit > position) {
							scrollView.smoothScrollTo(0, position);
						}
					}
				});
				errorText.setVisibility(View.VISIBLE);
				errorText.setText(text);
			}
		}

		private Pattern workPattern;

		private void updateTestResult() {
			if (page != null) {
				boolean ready = workPattern != null && page.testOpen() && valueEdit.length() > 0 && testStringEdit.length() > 0;
				matcherText.setVisibility(ready ? View.VISIBLE : View.GONE);
				if (!ready) { matcherText.setText(""); return; }
			}
			String matchedText = null;
			if (workPattern != null) {
				Matcher matcher = workPattern.matcher(testStringEdit.getText().toString());
				if (matcher.find()) {
					matchedText = StringUtils.emptyIfNull(matcher.group());
				}
			}
			if (matchedText != null) {
				if (StringUtils.isEmptyOrWhitespace(matchedText)) {
					matcherText.setText(R.string.match_found);
				} else {
					matcherText.setText(ResourceUtils.getColonString(getResources(),
							R.string.match_found, matchedText));
				}
			} else {
				matcherText.setText(R.string.no_matches_found);
			}
		}

		private final TextWatcher valueListener = new TextWatcher() {
			@Override
			public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

			@Override
			public void onTextChanged(CharSequence s, int start, int before, int count) {}

			@Override
			public void afterTextChanged(Editable s) {
				// Remove line breaks
				for (int i = 0; i < s.length(); i++) {
					char c = s.charAt(i);
					// Replacing or deleting will call this callback again
					if (c == '\n') {
						s.replace(i, i + 1, " ");
						return;
					} else if (c == '\r') {
						s.delete(i, i + 1);
						return;
					}
				}
				Pattern pattern = null;
				try {
					pattern = AutohideStorage.AutohideItem.makePattern(s.toString());
					updateError(-1, null);
				} catch (PatternSyntaxException e) {
					updateError(e.getIndex(), e.getDescription());
				}
				workPattern = pattern;
				updateTestResult();
			}
		};

		private final TextWatcher testStringListener = new TextWatcher() {
			@Override
			public void onTextChanged(CharSequence s, int start, int before, int count) {
				updateTestResult();
			}

			@Override
			public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

			@Override
			public void afterTextChanged(Editable s) {}
		};
	}
}

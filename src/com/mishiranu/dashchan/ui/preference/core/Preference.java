package com.mishiranu.dashchan.ui.preference.core;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import chan.util.StringUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.ViewFactory;

public abstract class Preference<T> {
	public enum ViewType {NORMAL, CATEGORY, HEADER, CHECK, COLOR, FORUM, POPUP_APPEARANCE, DRAWER_SECTION,
		TEXT_SIZE_PREVIEW, PLAYER_BUTTONS_PREVIEW, SWITCH, THREAD_FAB_ACTION,
		ICON_BUTTON, ICON_CHECK, ICON_SWITCH, SECURITY_STATUS_OFF, SECURITY_STATUS_ON, SECURITY_ACTION, PLAYER_PANEL_PREVIEW}

	public interface SummaryProvider<T> {
		CharSequence getSummary(Preference<T> value);
	}

	public interface OnClickListener<T> {
		void onClick(Preference<T> preference);
	}

	public interface OnLongClickListener<T> {
		void onLongClick(Preference<T> preference);
	}

	protected interface OnChangeListener {
		void onChange(boolean newValue);
	}

	public interface OnBeforeChangeListener<T> {
		boolean onBeforeChange(Preference<T> preference, T value);
	}

	public interface OnAfterChangeListener<T> {
		void onAfterChange(Preference<T> preference);
	}

	public static class ViewHolder {
		public final View view;
		public final TextView title;
		public final TextView summary;
		public final LinearLayout widgetFrame;

		public ViewHolder(View view, TextView title, TextView summary, LinearLayout widgetFrame) {
			this.view = view;
			this.title = title;
			this.summary = summary;
			this.widgetFrame = widgetFrame;
		}

		public ViewHolder(ViewHolder viewHolder) {
			this(viewHolder.view, viewHolder.title, viewHolder.summary, viewHolder.widgetFrame);
		}
	}

	public final Context context;
	public final String key;
	protected final T defaultValue;
	protected final CharSequence title;
	protected final SummaryProvider<T> summaryProvider;

	private T value;
	private boolean enabled = true;
	private boolean selectable = true;
	private OnClickListener<T> onClickListener;
	private OnLongClickListener<T> onLongClickListener;
	private OnChangeListener onChangeListener;
	private OnBeforeChangeListener<T> onBeforeChangeListener;
	private OnAfterChangeListener<T> onAfterChangeListener;

	public Preference(Context context, String key, T defaultValue,
			CharSequence title, SummaryProvider<T> summaryProvider) {
		this.context = context;
		this.key = key;
		this.defaultValue = defaultValue;
		this.value = defaultValue;
		this.title = title;
		this.summaryProvider = summaryProvider;
	}

	public ViewType getViewType() {
		return ViewType.NORMAL;
	}

	public ViewHolder createViewHolder(ViewGroup parent) {
		ViewFactory.TwoLinesViewHolder holder = ViewFactory.makeTwoLinesListItem(parent,
				ViewFactory.FEATURE_WIDGET | ViewFactory.FEATURE_MULTILINE_TITLE);
		return new ViewHolder(holder.view, holder.text1, holder.text2, holder.widgetFrame);
	}

	public void bindViewHolder(ViewHolder viewHolder) {
		if (viewHolder.title != null) {
			viewHolder.title.setText(title);
			viewHolder.title.setVisibility(StringUtils.isEmpty(title) ? View.GONE : View.VISIBLE);
			viewHolder.title.setEnabled(enabled);
		}
		if (viewHolder.summary != null) {
			CharSequence summary = summaryProvider != null ? summaryProvider.getSummary(this) : null;
			viewHolder.summary.setText(summary);
			viewHolder.summary.setVisibility(StringUtils.isEmpty(summary) ? View.GONE : View.VISIBLE);
			viewHolder.summary.setEnabled(enabled);
		}
		viewHolder.view.setEnabled(enabled && selectable);
	}

	public void performClick() {
		if (onClickListener != null) {
			onClickListener.onClick(this);
		}
	}

	public boolean performLongClick() {
		if (onLongClickListener != null) {
			onLongClickListener.onLongClick(this);
			return true;
		}
		return false;
	}

	public boolean hasLongClickListener() {
		return onLongClickListener != null;
	}

	protected abstract void extract(SharedPreferences preferences);
	protected abstract void persist(SharedPreferences preferences);

	public void invalidate() {
		if (onChangeListener != null) {
			onChangeListener.onChange(false);
		}
	}

	protected void notifyAfterChange() {
		if (onAfterChangeListener != null) {
			onAfterChangeListener.onAfterChange(this);
		}
	}

	public void setValue(T value) {
		if (onBeforeChangeListener == null || onBeforeChangeListener.onBeforeChange(this, value)) {
			this.value = value;
			if (onChangeListener != null) {
				onChangeListener.onChange(true);
			}
		}
	}

	public T getValue() {
		return value;
	}

	public CharSequence getTitle() {
		return title;
	}

	public void setOnClickListener(OnClickListener<T> listener) {
		this.onClickListener = listener;
	}

	public void setOnLongClickListener(OnLongClickListener<T> listener) {
		this.onLongClickListener = listener;
	}

	protected void setOnChangeListener(OnChangeListener listener) {
		this.onChangeListener = listener;
	}

	public void setOnBeforeChangeListener(OnBeforeChangeListener<T> listener) {
		this.onBeforeChangeListener = listener;
	}

	public void setOnAfterChangeListener(OnAfterChangeListener<T> listener) {
		this.onAfterChangeListener = listener;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
		invalidate();
	}

	public boolean isEnabled() {
		return enabled;
	}

	public void setSelectable(boolean selectable) {
		this.selectable = selectable;
		invalidate();
	}

	public static class Runtime<T> extends Preference<T> {
		public Runtime(Context context, String key, T defaultValue,
				CharSequence title, SummaryProvider<T> summaryProvider) {
			super(context, key, defaultValue, title, summaryProvider);
		}

		@Override
		protected void extract(SharedPreferences preferences) {
			throw new UnsupportedOperationException();
		}

		@Override
		protected void persist(SharedPreferences preferences) {
			throw new UnsupportedOperationException();
		}

		public static class IconViewHolder extends ViewHolder {
			public final ImageView icon;

			public IconViewHolder(ViewHolder viewHolder, ImageView icon) {
				super(viewHolder);
				this.icon = icon;
			}
		}

		public IconViewHolder createIconViewHolder(ViewGroup parent) {
			ViewHolder viewHolder = super.createViewHolder(parent);
			float density = ResourceUtils.obtainDensity(parent);
			ImageView icon = new ImageView(viewHolder.view.getContext());
			LinearLayout.LayoutParams layoutParams = new LinearLayout
					.LayoutParams((int) (24f * density), (int) (24f * density));
			layoutParams.setMarginEnd((int) (32f * density));
			icon.setLayoutParams(layoutParams);
			((LinearLayout) viewHolder.view).addView(icon, 0);
			return new IconViewHolder(viewHolder, icon);
		}
	}
}

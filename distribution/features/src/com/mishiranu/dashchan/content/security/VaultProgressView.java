package com.mishiranu.dashchan.content.security;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.InterfaceMotion;
import java.text.NumberFormat;

/** A temporary sibling of the lock/recovery form inside its existing protected window. */
final class VaultProgressView extends ScrollView {
	static final String EXTRA_MOTION = "vault.progress.motion";
	private final View form;
	private final VaultProgress source;
	private final boolean allowMotion;
	private final int ink, muted, accent;
	private final LinearLayout column, header, sizeRow, filesRow;
	private final TextView step, label, percent, size, files, fileLabel;
	private final LockCatView cat;
	private final Track track;
	private final NumberFormat numbers, percentages;
	private VaultProgress.Snapshot shown;
	private boolean active, moving;

	VaultProgressView(View form, VaultProgress source, boolean decrypt, boolean allowMotion) {
		super(form.getContext());
		this.form = form;
		this.source = source;
		this.allowMotion = allowMotion;
		Context context = getContext();
		ink = context.getColor(R.color.slooop_lock_on_background);
		muted = context.getColor(R.color.slooop_lock_secondary_text);
		accent = context.getColor(R.color.slooop_lock_primary);
		var locale = getResources().getConfiguration().getLocales().get(0);
		numbers = NumberFormat.getIntegerInstance(locale);
		percentages = NumberFormat.getPercentInstance(locale);
		SecurityPresentation.page(this);
		setFillViewport(true);
		setSaveFromParentEnabled(false);
		setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
		setOnApplyWindowInsetsListener((view, insets) -> {
			var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
					| WindowInsets.Type.ime());
			view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
			return insets;
		});

		column = vertical();
		column.setGravity(Gravity.CENTER_HORIZONTAL);
		addView(column, new ScrollView.LayoutParams(-1, -2));
		text(column, 20, ink, true, Gravity.CENTER, 0).setText("Slooop");
		cat = new LockCatView(context);
		LinearLayout.LayoutParams portrait = new LinearLayout.LayoutParams(dp(140), dp(140));
		portrait.topMargin = dp(32);
		column.addView(cat, portrait);
		TextView title = text(column, 28, ink, true, Gravity.CENTER, 16);
		title.setText(decrypt ? R.string.vault_progress_decrypt : R.string.vault_progress_encrypt);
		title.setAccessibilityHeading(true);

		LinearLayout card = vertical();
		GradientDrawable background = new GradientDrawable();
		background.setColor(context.getColor(R.color.slooop_lock_surface));
		background.setCornerRadius(dp(26));
		card.setBackground(background);
		card.setPadding(dp(18), dp(20), dp(18), dp(20));
		add(column, card, 24);

		header = row(card, 0);
		LinearLayout names = vertical();
		header.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
		step = text(names, 14, accent, true, Gravity.START, 0);
		label = text(names, 18, ink, true, Gravity.START, 3);
		label.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
		percent = text(header, 32, accent, true, Gravity.END, 0);
		track = new Track(context);
		LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, dp(9));
		bar.topMargin = dp(16);
		card.addView(track, bar);
		sizeRow = row(card, 16);
		size = metric(sizeRow, R.string.vault_progress_size);
		filesRow = row(card, 8);
		files = metric(filesRow, R.string.vault_progress_files);
		fileLabel = (TextView) filesRow.getChildAt(0);

		TextView note = text(column, 14, muted, false, Gravity.CENTER, 24);
		note.setText(R.string.vault_progress_keep_open);
		Drawable lock = context.getDrawable(R.drawable.ic_lock).mutate();
		lock.setTint(muted);
		lock.setBounds(0, 0, dp(18), dp(18));
		note.setCompoundDrawablePadding(dp(6));
		note.setCompoundDrawablesRelative(lock, null, null, null);
		note.setLayoutParams(wrapped(24));
		render(source.snapshot(), false);
	}

	void show() {
		ViewGroup parent = (ViewGroup) form.getParent();
		form.clearFocus();
		form.setVisibility(GONE);
		parent.addView(this, -1, -1);
		requestApplyInsets();
		if (getWindowInsetsController() != null) getWindowInsetsController().hide(WindowInsets.Type.ime());
	}

	void dismiss() {
		setActive(false);
		if (getParent() instanceof ViewGroup parent) parent.removeView(this);
		form.setVisibility(VISIBLE);
		form.requestApplyInsets();
	}

	boolean allowsMotion() { return allowMotion; }

	private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
	private LinearLayout vertical() {
		LinearLayout layout = new LinearLayout(getContext());
		layout.setOrientation(LinearLayout.VERTICAL);
		return layout;
	}
	private LinearLayout.LayoutParams wrapped(int top) {
		LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
		p.topMargin = dp(top);
		return p;
	}
	private void add(LinearLayout parent, View child, int top) {
		LinearLayout.LayoutParams p = wrapped(top);
		p.width = -1;
		parent.addView(child, p);
	}
	private LinearLayout row(LinearLayout parent, int top) {
		LinearLayout row = new LinearLayout(getContext());
		row.setGravity(Gravity.CENTER_VERTICAL);
		add(parent, row, top);
		return row;
	}
	private TextView text(LinearLayout parent, int sp, int color, boolean medium, int gravity, int top) {
		TextView view = new TextView(getContext());
		view.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
		view.setTextSize(sp);
		view.setTextColor(color);
		view.setGravity(gravity);
		view.setIncludeFontPadding(false);
		if (parent.getOrientation() == LinearLayout.VERTICAL) add(parent, view, top);
		else parent.addView(view, wrapped(top));
		return view;
	}
	private TextView metric(LinearLayout row, int resource) {
		TextView key = text(row, 15, muted, false, Gravity.START, 0);
		key.setText(resource);
		key.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
		return text(row, 15, ink, true, Gravity.END, 0);
	}
	private void stack(LinearLayout row, boolean vertical) {
		int orientation = vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL;
		if (row.getOrientation() == orientation) return;
		row.setOrientation(orientation);
		row.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(vertical ? -1 : 0, -2, vertical ? 0 : 1));
		row.getChildAt(1).setLayoutParams(wrapped(vertical ? 4 : 0));
	}

	@Override protected void onMeasure(int widthSpec, int heightSpec) {
		int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
		int margin = Math.max(dp(14), (available - dp(468)) / 2);
		column.setPadding(margin, dp(20), margin, dp(24));
		boolean narrow = available < dp(346) * getResources().getConfiguration().fontScale;
		stack(header, narrow);
		stack(sizeRow, narrow);
		stack(filesRow, narrow);
		int height = MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom();
		boolean compact = height < dp(590) || narrow && height < dp(700);
		LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) cat.getLayoutParams();
		p.height = p.width = dp(compact ? 78 : 146);
		p.topMargin = compact ? dp(12) : Math.min(dp(64), height / 15);
		super.onMeasure(widthSpec, heightSpec);
	}

	private String of(String value, String total) {
		return getResources().getString(R.string.vault_progress_of, value, total);
	}
	private static void update(TextView view, CharSequence text) {
		if (!TextUtils.equals(view.getText(), text)) view.setText(text);
	}
	private static int phaseLabel(VaultProgress.Phase phase) {
		return switch (phase) {
			case THREADS -> R.string.vault_progress_threads;
			case MEDIA -> R.string.vault_progress_media;
			case ARCHIVES, EXPORT, RESTORED -> R.string.vault_progress_archives;
			case ARCHIVE_CHECK -> R.string.vault_progress_archive_check;
			case DATABASE_CHECK -> R.string.vault_progress_database_check;
			case WORK -> R.string.vault_progress_work;
			case TABS -> R.string.vault_progress_tabs;
			case HISTORY -> R.string.vault_progress_history;
			case SNAPSHOT -> R.string.vault_progress_snapshot;
			case CACHE -> R.string.vault_progress_cache;
			case CHECK -> R.string.vault_progress_check;
			case INSTALL -> R.string.vault_progress_install;
			case CLEANUP -> R.string.vault_progress_cleanup;
		};
	}
	private void render(VaultProgress.Snapshot value, boolean animate) {
		if (value.equals(shown) && moving == animate) return;
		boolean changed = shown == null || shown.phase() != value.phase();
		if (changed) {
			step.setText(getResources().getString(R.string.vault_progress_step, value.phase().number));
			label.setText(phaseLabel(value.phase()));
			fileLabel.setText(switch (value.phase()) {
				case CHECK, INSTALL -> R.string.vault_progress_items;
				case HISTORY -> R.string.vault_progress_records;
				default -> R.string.vault_progress_files;
			});
		}
		int progress = value.percent();
		if (changed || moving != animate || shown.percent() != progress) {
			percent.setVisibility(progress < 0 ? GONE : VISIBLE);
			if (progress >= 0) percent.setText(percentages.format(progress / 100d));
			track.display(progress, animate, changed);
		}
		boolean hasSize = value.bytes() > 0 || value.totalBytes() > 0;
		sizeRow.setVisibility(hasSize ? VISIBLE : GONE);
		if (hasSize) {
			String count = Formatter.formatFileSize(getContext(), value.bytes());
			update(size, value.totalBytes() > 0
					? of(count, Formatter.formatFileSize(getContext(), value.totalBytes())) : count);
		}
		boolean hasFiles = value.files() > 0 || value.totalFiles() > 0;
		filesRow.setVisibility(hasFiles ? VISIBLE : GONE);
		if (hasFiles) {
			String count = numbers.format(value.files());
			update(files, value.totalFiles() > 0 ? of(count, numbers.format(value.totalFiles())) : count);
		}
		shown = value;
		moving = animate;
	}

	private final Runnable peek = new Runnable() {
		@Override public void run() {
			if (!active || !moving) return;
			cat.adjustGlasses();
			postDelayed(this, 5400);
		}
	};
	private final Runnable refresh = new Runnable() {
		@Override public void run() {
			if (!active) return;
			boolean animate = allowMotion && ValueAnimator.areAnimatorsEnabled();
			if (moving != animate) {
				removeCallbacks(peek);
				if (animate) postDelayed(peek, 650);
				else cat.reset();
			}
			render(source.snapshot(), animate);
			postDelayed(this, 180);
		}
	};
	private void setActive(boolean value) {
		if (active == value) return;
		active = value;
		if (active) refresh.run();
		else {
			removeCallbacks(refresh);
			removeCallbacks(peek);
			cat.reset();
			track.stop();
			moving = false;
		}
	}
	@Override protected void onAttachedToWindow() {
		super.onAttachedToWindow();
		setActive(isShown() && hasWindowFocus());
	}
	@Override public void onWindowFocusChanged(boolean focused) {
		super.onWindowFocusChanged(focused);
		setActive(focused && isShown());
	}
	@Override public void onVisibilityAggregated(boolean visible) {
		super.onVisibilityAggregated(visible);
		setActive(visible && hasWindowFocus());
	}
	@Override protected void onDetachedFromWindow() {
		setActive(false);
		super.onDetachedFromWindow();
	}

	/** Local rounded track: the recovery Activity has a platform theme, not a Material theme. */
	private final class Track extends View {
		private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final int rail = getContext().getColor(R.color.slooop_lock_outline);
		private ValueAnimator animation;
		private float position;
		private boolean unknown;
		Track(Context context) {
			super(context);
			setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		}
		void stop() {
			if (animation != null) { animation.cancel(); animation = null; }
		}
		void display(int percent, boolean animate, boolean changed) {
			stop();
			boolean jump = unknown || changed;
			unknown = percent < 0;
			float target = unknown ? 0 : percent / 100f;
			if (!animate || !unknown && jump) {
				position = target;
				invalidate();
				return;
			}
			animation = ValueAnimator.ofFloat(unknown ? 0 : position, unknown ? 1 : target);
			animation.setInterpolator(InterfaceMotion.STANDARD);
			animation.setDuration(unknown ? 1450 : 160);
			if (unknown) animation.setRepeatCount(ValueAnimator.INFINITE);
			animation.addUpdateListener(a -> { position = (float) a.getAnimatedValue(); invalidate(); });
			animation.start();
		}
		@Override protected void onDraw(Canvas canvas) {
			float width = getWidth(), height = getHeight(), r = height / 2;
			if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) {
				canvas.translate(width, 0);
				canvas.scale(-1, 1);
			}
			paint.setColor(rail);
			paint.setAlpha(125);
			canvas.drawRoundRect(0, 0, width, height, r, r, paint);
			paint.setColor(accent);
			if (unknown) {
				if (animation == null) return;
				canvas.clipRect(0, 0, width, height);
				float x = (1.32f * position - .32f) * width;
				canvas.drawRoundRect(x, 0, x + width * .32f, height, r, r, paint);
			} else {
				if (position > 0) canvas.drawRoundRect(0, 0, Math.max(height, position * width), height, r, r, paint);
				canvas.drawCircle(width - r, r, r * .52f, paint);
			}
		}
	}
}

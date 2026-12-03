package com.mishiranu.dashchan.widget;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.MenuItem;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toolbar;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import chan.content.ChanMarkup;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.graphics.BaseDrawable;
import com.mishiranu.dashchan.ui.posting.EditorHeightPolicy;
import com.mishiranu.dashchan.ui.posting.PostingAttachmentState;
import com.mishiranu.dashchan.ui.posting.PostingAttachmentsAppearance;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** View-lifetime presentation only. Keeps the existing editors, callbacks and fixed footer. */
public final class PostingFormAppearance {
	private TextView conversionCaption;
	private String conversionCaptionText = "";
	private static final int FORMAT_BUTTON_WIDTH_DP = 32;
	private final View root;
	private final ScrollView scroll;
	private final LinearLayout form;
	private final View actionPanel;
	private final LinearLayout body;
	private final int bodyBottomPadding;
	private final int[] bodyLocation = new int[2];
	private int keyboardOverlap;
	private final List<Field> fields = new ArrayList<>();
	private final List<View> commands = new ArrayList<>();
	private final List<View> inlineCommands = new ArrayList<>();
	private final List<CompoundButton> checks = new ArrayList<>();
	private final ViewTreeObserver.OnGlobalLayoutListener layoutListener = this::updateLayout;
	private final Runnable focusLayout = this::updateLayout;
	private final ViewTreeObserver.OnGlobalFocusChangeListener focusListener = (before, after) -> scheduleFocusLayout();
	private final ViewTreeObserver.OnPreDrawListener editorRevealListener = this::revealKeyboardEditor;
	private final ViewTreeObserver.OnWindowFocusChangeListener primaryRevealFocus = this::onPrimaryRevealWindowFocus;
	private final Runnable editorResize = this::resizeEditor;
	private boolean editorResizePending;
	private int[] automaticEditorGeometry;
	private ThemeEngine.Theme theme;
	private Palette palette;
	private LinearLayout editorContainer;
	private HorizontalScrollView formattingScroll;
	private LinearLayout formatting;
	private LinearLayout editorActions;
	private PostingAttachmentButton attachButton;
	private Runnable attachmentAction;
	private PostingAttachmentState attachmentState = new PostingAttachmentState(0, 0, false);
	private boolean revealAttachments;
	private int attachmentRevealFrames;
	private final Rect lastAttachmentRevealBounds = new Rect();
	private final View.OnAttachStateChangeListener attachmentRevealLifetime = new View.OnAttachStateChangeListener() {
		@Override public void onViewAttachedToWindow(View view) { automaticEditorGeometry = null; }
		@Override public void onViewDetachedFromWindow(View view) {
			root.removeCallbacks(focusLayout);
			cancelAttachmentReveal(); cancelEditorResize(); automaticEditorGeometry = null;
		}
	};
	private Button moreButton;
	private PostingFormattingMenu formattingMenu;
	private final Map<View, Integer> markupTags = new IdentityHashMap<>();
	private CarryLayout optionsRow;
	private FrameLayout utilitySlot;
	private FrameLayout primarySlot;
	private LinearLayout primaryRow;
	private PostingUtilityRow utilityContent;
	private PostingPrimaryMotion primaryMotion;
	private PostingImeMotion imeMotion;
	private final CaptchaDialogAppearance.ModalListener foregroundCaptchaListener = this::onForegroundCaptchaChanged;
	private final PostingPrimaryState primaryState = new PostingPrimaryState();
	private AlertDialog captchaDialog;
	private boolean captchaDialogImeVisible;
	private View captchaParking;
	private EditText captchaInput;
	private boolean dialogAccepted;
	private String dialogPreviousInput;
	private long captchaRevision, dialogRevision;
	private Runnable primaryChanged;
	private com.mishiranu.dashchan.ui.CaptchaForm.CaptchaViewType captchaType;
	private boolean captchaAnswerSaved;
	private com.mishiranu.dashchan.content.async.ReadCaptchaTask.CaptchaState captchaState;
	private View captchaRoot;
	private Button send;
	private View spoilerCommand;
	private Drawable captchaActionIcon;
	private boolean captchaActionIconShown;
	private boolean compact;
	private boolean keyboardActions, keyboardDocked, revealKeyboardEditor;
	private boolean foregroundCaptchaVisible, revealPrimaryAfterCaptcha;
	private final Rect lastPrimaryRevealBounds = new Rect();
	private int primaryRevealFrames, primaryRevealWidth, primaryRevealHeight;
	private int dockViewportHeight, dockEditorHeight, dockEditorTop, dockToolbarOverlap, dockPrimaryReserve;
	private boolean closed;
	private Toolbar toolbar;
	private Drawable toolbarBackground;
	private float toolbarElevation;
	private int toolbarHeight;
	private int toolbarMinimumHeight;
	private View toolbarContainer;
	private Drawable toolbarContainerBackground;
	private float toolbarContainerElevation;
	private final Map<View, Runnable> toolbarRestore = new IdentityHashMap<>();
	private final Map<MenuItem, Drawable> menuIcons = new IdentityHashMap<>();
	private final ViewTreeObserver.OnGlobalLayoutListener toolbarListener = this::styleToolbarTree;
	private final android.graphics.Paint toolbarTextPaint = new android.graphics.Paint();

	public static boolean isEnabled() { return Preferences.isNewPostingFormEnabled(); }

	private void onForegroundCaptchaChanged(boolean visible) {
		if (closed) return;
		boolean dismissed = foregroundCaptchaVisible && !visible;
		foregroundCaptchaVisible = visible;
		if (primaryMotion != null) primaryMotion.setCaptchaDialogVisible(visible);
		if (visible) cancelPrimaryReveal();
		else if (dismissed) requestPrimaryReveal();
	}

	private void requestPrimaryReveal() {
		if (closed || primarySlot == null) return;
		revealPrimaryAfterCaptcha = true; primaryRevealFrames = 0;
		primaryRevealWidth = primaryRevealHeight = -1; lastPrimaryRevealBounds.setEmpty();
		root.postInvalidateOnAnimation();
	}
	private void cancelPrimaryReveal() { revealPrimaryAfterCaptcha = false; primaryRevealFrames = 0; }
	private void onPrimaryRevealWindowFocus(boolean hasFocus) {
		if (!hasFocus) cancelAttachmentReveal();
		if (hasFocus && revealPrimaryAfterCaptcha) root.postInvalidateOnAnimation();
	}

	public PostingFormAppearance(View root) {
		this.root = root;
		scroll = root.findViewById(R.id.scroll_view);
		form = root.findViewById(R.id.posting_layout);
		actionPanel = root.findViewById(R.id.posting_action_container);
		body = (LinearLayout) scroll.getParent();
		bodyBottomPadding = body.getPaddingBottom();
		root.setTag(R.id.posting_form_owner, this);
		root.addOnAttachStateChangeListener(attachmentRevealLifetime);
		updatePalette();
	}

	private static int dp(View view, float value) { return Math.round(ResourceUtils.obtainDensity(view) * value); }

	/** Keep the requested light foreground; adjust only the filled action's luminance. */
	static int primaryBackground(int accent) {
		// The CTA fill is opaque. Float interpolation can truncate alpha255 to254,
		// which calculateContrast rejects even when both endpoint colors were opaque.
		accent = ColorUtils.setAlphaComponent(accent, 255);
		if (ColorUtils.calculateContrast(Color.WHITE, accent) >= 4.5) return accent;
		float low = 0f, high = 1f;
		for (int i = 0; i < 18; i++) {
			float fraction = (low + high) / 2f;
			int candidate = blendPrimaryBackground(accent, Color.BLACK, fraction);
			if (ColorUtils.calculateContrast(Color.WHITE, candidate) >= 4.5) high = fraction;
			else low = fraction;
		}
		return blendPrimaryBackground(accent, Color.BLACK, high);
	}

	/** Blend only the primary fill's RGB; opacity is an invariant, not an animated property. */
	static int blendPrimaryBackground(int from, int to, float fraction) {
		return ColorUtils.setAlphaComponent(ColorUtils.blendARGB(from, to, fraction), 255);
	}

	private static final class Palette {
		final int background, surface, text, secondary, accent, onAccent, primary, outline, tonal, error, disabled;
		Palette(View view, ThemeEngine.Theme theme) {
			int window = ColorUtils.compositeColors(theme.window,
					theme.base == ThemeEngine.Theme.Base.LIGHT ? Color.WHITE : Color.BLACK);
			background = ColorUtils.blendARGB(InterfaceAppearance.postingBackground(window), theme.accent, .025f);
			surface = InterfaceAppearance.lighterPostingFill(theme.card, background);
			text = InterfaceAppearance.contrasting(ResourceUtils.getColor(view.getContext(),
					android.R.attr.textColorPrimary), surface, 4.5);
			secondary = InterfaceAppearance.contrasting(ColorUtils.blendARGB(
					ColorUtils.blendARGB(surface, text, .65f), theme.accent, .25f), surface, 4.5);
			accent = InterfaceAppearance.contrasting(theme.accent, surface, 3);
			onAccent = InterfaceAppearance.contrasting(Color.WHITE, accent, 4.5);
			primary = primaryBackground(accent);
			outline = InterfaceAppearance.contrasting(ColorUtils.blendARGB(surface, theme.accent, .45f), surface, 3);
			tonal = ColorUtils.blendARGB(surface, accent, .08f);
			error = InterfaceAppearance.contrasting(ResourceUtils.getColor(view.getContext(), R.attr.colorTextError), surface, 3);
			disabled = ColorUtils.blendARGB(surface, accent, .16f);
		}
	}

	private Drawable shape(float radius, int fill, int stroke, float width) {
		GradientDrawable drawable = new GradientDrawable();
		drawable.setColor(fill);
		drawable.setCornerRadius(dp(root, radius));
		if (width > 0) drawable.setStroke(dp(root, width), stroke);
		return drawable;
	}

	private Drawable ripple(Drawable content, float radius) {
		return new RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(palette.accent, 32)),
				content, shape(radius, Color.WHITE, 0, 0));
	}

	private void updatePalette() {
		ThemeEngine.Theme next = ThemeEngine.getTheme(root.getContext());
		if (theme == next) return;
		theme = next;
		palette = new Palette(root, theme);
		root.setBackground(new ColorDrawable(palette.background));
		for (Field field : fields) renderField(field);
		for (View command : commands) renderCommand(command);
		for (CompoundButton check : checks) renderCheck(check);
		if (send != null) renderSend();
		if (formattingScroll != null) formattingScroll.setBackground(shape(14, palette.tonal, 0, 0));
		if (moreButton != null) renderCommand(moreButton);
		if (attachButton != null) renderAttachment();

		styleCaptcha();
		if (toolbar != null) toolbar.setBackground(new ColorDrawable(palette.background));
		if (toolbarContainer != null) toolbarContainer.setBackground(new ColorDrawable(palette.background));
	}

	private static final class Field {
		final PostingFormAppearance owner;
		final TextView input;
		final LinearLayout container;
		final boolean editor;
		boolean error;
		Field(PostingFormAppearance owner, TextView input, LinearLayout container, boolean editor) {
			this.owner = owner; this.input = input; this.container = container; this.editor = editor;
		}
	}

	private Field configureField(TextView input, LinearLayout container, boolean editor) {
		container.setOrientation(LinearLayout.VERTICAL);
		container.setMinimumHeight(dp(root, editor ? 144 : 56));
		container.setPadding(0, 0, 0, 0);
		container.setAddStatesFromChildren(true);
		// Keep the native hint inside the field. Android hides it while text is
		// present (including a restored draft), without an extra label row or a text watcher.
		input.setPadding(dp(root, 16), dp(root, 16), dp(root, 16), dp(root, editor ? 8 : 16));
		ViewUtils.setTextSizeScaled(input, 18);
		if (!editor) { input.setMinHeight(dp(root, 56)); input.setMinimumHeight(dp(root, 56)); }
		Field field = new Field(this, input, container, editor);
		fields.add(field);
		input.setTag(R.id.posting_form_field, field);
		renderField(field);
		container.setVisibility(input.getVisibility());
		return field;
	}

	public void setupEditor(LinearLayout container, EditText input, LinearLayout formatting) {
		editorContainer = container;
		this.formatting = formatting;
		container.removeView(root.findViewById(R.id.comment_format));
		configureField(input, container, true);
		if (scroll instanceof PostingScrollView) {
			((PostingScrollView) scroll).setEditorViewportOwner(() -> ownsKeyboardViewport(input));
		}
		FormattingScrollView adaptiveScroll = new FormattingScrollView(root.getContext());
		adaptiveScroll.onMeasureWidth = this::adaptFormatting;
		formattingScroll = adaptiveScroll;
		formattingScroll.setHorizontalScrollBarEnabled(false);
		formattingScroll.setFillViewport(true);
		formattingScroll.setMinimumHeight(dp(root, 44));
		formattingScroll.setBackground(shape(14, palette.tonal, 0, 0));
		formattingScroll.setClipToOutline(true);
		formattingScroll.setVisibility(View.GONE);
		formatting.setPadding(dp(root, 4), 0, dp(root, 4), 0);
		formatting.setGravity(Gravity.CENTER_VERTICAL);
		formattingScroll.addView(formatting, new FrameLayout.LayoutParams(-2, -2));
		editorActions = new LinearLayout(root.getContext());
		editorActions.setOrientation(LinearLayout.HORIZONTAL);
		editorActions.setGravity(Gravity.CENTER_VERTICAL);
		editorActions.setPadding(dp(root, 8), 0, dp(root, 8), dp(root, 8));
		attachButton = new PostingAttachmentButton(root.getContext());
		attachButton.setId(R.id.menu_attach);
		attachButton.setImageResource(R.drawable.ic_attach_file_edited);
		attachButton.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
		attachButton.setPadding(dp(root, 8), dp(root, 8), dp(root, 8), dp(root, 8));
		attachButton.setContentDescription(root.getContext().getString(R.string.attach));
		attachButton.setTooltipText(attachButton.getContentDescription());
		attachButton.setVisibility(View.GONE);
		attachButton.setOnClickListener(v -> {
			if (!closed && attachmentState.visible(keyboardActions) && attachmentAction != null) attachmentAction.run();
		});
		// The same attachment widget moves to the utility row in finishSetup; no replacement callback.
		editorActions.addView(formattingScroll, new LinearLayout.LayoutParams(0, -2, 1f));
		container.addView(editorActions, new LinearLayout.LayoutParams(-1, -2));
		renderAttachment();
		updateEditorActionsVisibility();
		setGap(container, 16);
	}

	public void setAttachmentAction(Runnable action) {
		if (attachmentAction != action && imeMotion != null) imeMotion.finish();
		attachmentAction = action;
		layoutAttachment();
	}

	/** Capability-only settings preview/fixtures. Real posting binds the complete controller snapshot. */
	public void setAttachmentAvailable(boolean available) {
		setAttachmentState(new PostingAttachmentState(0, available ? 1 : 0, false));
	}

	public void setAttachmentState(PostingAttachmentState state) {
		boolean geometryChanged = attachmentState.visible(keyboardActions) != state.visible(keyboardActions);
		if (geometryChanged && imeMotion != null) imeMotion.finish();
		attachmentState = state;
		if (attachButton != null) {
			attachButton.setPresentation(state, keyboardActions);
			if (imeMotion != null) imeMotion.invalidateAttachment();
			if (geometryChanged) { updateEditorActionsVisibility(); layoutAttachment(); }
		}
	}

	public boolean hasKeyboardActions() { return keyboardActions; }

	/** Explicit IME hide, never Back. Existing pre-draw owns the one-shot grid reveal after layout. */
	public void showAttachments() {
		if (closed || !root.isAttachedToWindow() || attachmentState.count == 0) return;
		revealAttachments = true; attachmentRevealFrames = 0; lastAttachmentRevealBounds.setEmpty();
		cancelPrimaryReveal();
		android.view.WindowInsetsController controller = root.getWindowInsetsController();
		if (controller != null) controller.hide(android.view.WindowInsets.Type.ime());
		else {
			android.view.inputmethod.InputMethodManager manager = root.getContext()
					.getSystemService(android.view.inputmethod.InputMethodManager.class);
			if (manager != null) manager.hideSoftInputFromWindow(root.getWindowToken(), 0);
		}
		root.postInvalidateOnAnimation();
	}

	public void cancelAttachmentReveal() { revealAttachments = false; attachmentRevealFrames = 0; }

	private void renderAttachment() {
		attachButton.setBackgroundTintList(null);
		attachButton.setImageTintList(ColorStateList.valueOf(palette.accent));
		int badgeFill = ColorUtils.setAlphaComponent(palette.accent, 255);
		attachButton.setColors(palette.accent, badgeFill, InterfaceAppearance.contrasting(palette.onAccent, badgeFill, 4.5));
		if (imeMotion != null) imeMotion.invalidateAttachment();
		int width = dp(root, keyboardActions ? 48 : 40), height = dp(root, keyboardActions ? 48 : 44);
		if (attachButton.getMinimumWidth() != width) attachButton.setMinimumWidth(width);
		if (attachButton.getMinimumHeight() != height) attachButton.setMinimumHeight(height);
		attachButton.setBackground(ripple(shape(14, palette.tonal, 0, 0), 14));
	}

	/** One real attachment action; GONE releases both its width and its end margin. */
	private void layoutAttachment() {
		if (attachButton == null || primaryRow == null || utilityContent == null) return;
		LinearLayout parent = keyboardActions ? primaryRow : utilityContent;
		int width = dp(root, keyboardActions ? 48 : 40), height = dp(root, keyboardActions ? 48 : 44);
		boolean any = false;
		for (CompoundButton check : checks) any |= check.getVisibility() != View.GONE;
		int gap = keyboardActions ? dp(root, 12) : any ? dp(root, 8) : 0;
		if (attachButton.getParent() != parent) {
			if (attachButton.getParent() instanceof ViewGroup) ((ViewGroup) attachButton.getParent()).removeView(attachButton);
			LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
			params.gravity = Gravity.CENTER_VERTICAL; params.setMarginEnd(gap);
			parent.addView(attachButton, 0, params);
		} else {
			LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) attachButton.getLayoutParams();
			if (params.width != width || params.height != height || params.getMarginEnd() != gap) {
				params.width = width; params.height = height; params.setMarginEnd(gap);
				params.gravity = Gravity.CENTER_VERTICAL; attachButton.setLayoutParams(params);
			}
		}
		if (attachButton.getMinimumWidth() != width) attachButton.setMinimumWidth(width);
		if (attachButton.getMinimumHeight() != height) attachButton.setMinimumHeight(height);
		boolean visible = attachmentState.visible(keyboardActions) && attachmentAction != null;
		attachButton.setPresentation(attachmentState, keyboardActions);
		attachButton.setVisibility(visible ? View.VISIBLE : View.GONE);
		attachButton.setEnabled(visible);
	}

	private void updateEditorActionsVisibility() {
		if (editorActions != null) {
			editorActions.setVisibility(View.VISIBLE);
			editorActions.setMinimumHeight(dp(root, 52)); // 44dp tools + unchanged 8dp bottom padding.
		}
		syncOptionsVisibility();
	}

	/** Own horizontal drags from DOWN, including a reverse drag at either end of the row. */
	static final class FormattingScrollView extends HorizontalScrollView {
		java.util.function.IntConsumer onMeasureWidth;
		private final int touchSlop;
		private float downX, downY;
		private int axis; // 0: undecided, 1: horizontal, 2: vertical.

		FormattingScrollView(android.content.Context context) {
			super(context);
			touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
		}

		@Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
			if (onMeasureWidth != null && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
				onMeasureWidth.accept(Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight()));
			}
			super.onMeasure(widthMeasureSpec, heightMeasureSpec);
		}

		@Override public boolean dispatchTouchEvent(MotionEvent event) {
			int action = event.getActionMasked();
			if (action == MotionEvent.ACTION_DOWN) {
				downX = event.getX(); downY = event.getY(); axis = 0;
				// Waiting for HorizontalScrollView's interception is too late: the drawer sees
				// the same MOVE first and can steal the drag before the row handles it.
				if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
			} else if (action == MotionEvent.ACTION_MOVE && axis == 0) {
				float dx = Math.abs(event.getX() - downX), dy = Math.abs(event.getY() - downY);
				if (Math.max(dx, dy) > touchSlop) axis = dx > dy ? 1 : 2;
			}
			if (axis == 2 && getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
			try {
				return super.dispatchTouchEvent(event);
			} finally {
				if ((axis == 2 || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
						&& getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
			}
		}

		@Override public boolean onInterceptTouchEvent(MotionEvent event) {
			return axis != 2 && super.onInterceptTouchEvent(event);
		}
	}

	public void decorateFields(TextView... inputs) {
		for (TextView input : inputs) {
			if (input.getTag(R.id.posting_form_field) instanceof Field) continue;
			ViewGroup parent = (ViewGroup) input.getParent();
			int index = parent.indexOfChild(input);
			ViewGroup.LayoutParams previous = input.getLayoutParams();
			LinearLayout container = new LinearLayout(root.getContext());
			parent.removeView(input);
			parent.addView(container, index, previous);
			container.addView(input, new LinearLayout.LayoutParams(-1, -2));
			configureField(input, container, false);
			setGap(container, 12);
		}
	}

	private void setGap(View view, int value) {
		if (view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
			ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
			params.bottomMargin = dp(root, value);
			view.setLayoutParams(params);
		}
	}

	private void renderField(Field field) {
		field.input.setBackground(null);
		field.input.setBackgroundTintList(null);
		// ErrorEditTextSetter may temporarily install a platform drawable with different padding.
		field.input.setPadding(dp(root, 16), dp(root, 16), dp(root, 16), dp(root, field.editor ? 8 : 16));
		field.input.setTextColor(palette.text);
		field.input.setHintTextColor(field.error ? palette.error : palette.secondary);
		if (field.input instanceof EditText input) TextInputAppearance.apply(input, palette.accent, palette.surface);
		StateListDrawable background = new StateListDrawable();
		float radius = field.editor ? 20 : 16;
		background.addState(new int[] {android.R.attr.state_focused},
				shape(radius, palette.surface, field.error ? palette.error : palette.accent, field.editor ? 1.5f : 1));
		background.addState(new int[] {}, shape(radius, palette.surface,
				field.error ? palette.error : palette.outline, field.error ? 2 : 1));
		field.container.setBackground(background);
		field.container.setPadding(0, 0, 0, 0);
	}

	public static boolean fieldError(EditText view, boolean error) {
		Object tag = view.getTag(R.id.posting_form_field);
		if (!(tag instanceof Field)) return false;
		Field field = (Field) tag;
		field.error = error;
		field.owner.renderField(field);
		return true;
	}

	public static void syncFieldVisibility(TextView... views) {
		for (TextView view : views) {
			Object tag = view.getTag(R.id.posting_form_field);
			if (tag instanceof Field) ((Field) tag).container.setVisibility(view.getVisibility());
		}
	}

	public static void refreshView(View view) {
		Object tag = view.getTag(R.id.posting_form_owner);
		if (tag instanceof PostingFormAppearance) ((PostingFormAppearance) tag).updatePalette();
	}
	/** Settle only presentation; retain the native keyboard, draft and selection. */
	static void finishImePresentation(View view) {
		Object tag = view.getTag(R.id.posting_form_owner);
		if (tag instanceof PostingFormAppearance) {
			PostingImeMotion motion = ((PostingFormAppearance) tag).imeMotion;
			if (motion != null) motion.finish();
		}
	}

	public static int editorAvailableHeight(EditText editor, int available) {
		Object tag = editor.getTag(R.id.posting_form_field);
		if (!(tag instanceof Field)) return available;
		Field field = (Field) tag;
		int overhead = Math.max(dp(editor, 32), field.container.getMeasuredHeight() - editor.getMeasuredHeight());
		return Math.max(1, available - overhead);
	}

	/** Minimum text area for the adaptive automatic mode; other user-selected modes stay unchanged. */
	public static int minimumEditorInputHeight(EditText editor) {
		Object tag = editor.getTag(R.id.posting_form_field);
		if (!(tag instanceof Field) || !((Field) tag).editor) return 0;
		Field field = (Field) tag;
		int tools = field.owner.editorActions != null && field.owner.editorActions.getVisibility() != View.GONE
				? Math.max(dp(editor, 52), field.owner.editorActions.getMeasuredHeight()) : 0;
		return Math.max(dp(editor, 144) - tools - field.owner.attachmentSummaryHeight(), editor.getLineHeight()
				+ editor.getCompoundPaddingTop() + editor.getCompoundPaddingBottom());
	}

	/** Synchronize ownership before the common sizing path, not one global-layout callback later. */
	public static void prepareEditorLayout(EditText editor, boolean keyboard) {
		Object tag = editor.getTag(R.id.posting_form_field);
		if (tag instanceof Field && ((Field) tag).editor) ((Field) tag).owner.updateLayout(keyboard);
	}

	public static boolean ownsKeyboardViewport(EditText editor) {
		Object tag = editor.getTag(R.id.posting_form_field);
		if (!(tag instanceof Field)) return false;
		Field field = (Field) tag;
		PostingFormAppearance owner = field.owner;
		return field.editor && !owner.closed && editor.hasFocus()
				&& Preferences.getPostingEditorHeightMode() == EditorHeightPolicy.Mode.AUTOMATIC
				&& (owner.keyboardDocked
						|| com.mishiranu.dashchan.ui.posting.PostingCommentSizing.isKeyboardVisible(owner.scroll))
				&& owner.scroll.getHeight() - owner.scroll.getPaddingTop() - owner.scroll.getPaddingBottom()
						>= minimumEditorInputHeight(editor) + owner.editorChromeHeight() + dp(editor, 6)
								+ owner.keyboardPrimaryReserve() + owner.toolbarOverlap();
	}

	private int keyboardPrimaryReserve() {
		// The same primary action is now part of the reserved viewport, immediately
		// after the editor. Its own padding supplies the 6dp editor/button gap.
		int caption = 0;
		if (keyboardActions && conversionCaption != null && conversionCaption.getVisibility() == View.VISIBLE) {
			conversionCaption.measure(View.MeasureSpec.makeMeasureSpec(Math.max(dp(root, 80), scroll.getWidth() - 2 * dp(root, 16)), View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
			caption = conversionCaption.getMeasuredHeight();
		}
		return keyboardActions ? 2 * dp(root, 6) + dp(root, 56) + caption : 0;
	}

	/** The existing IME owner controls visibility, space and motion; progress owns text only. */
	public static void setConversionStatus(View origin, CharSequence status) {
		PostingFormAppearance owner = captchaOwner(origin);
		if (owner == null || owner.conversionCaption == null) {
			View legacy = origin.getRootView().findViewById(R.id.compression_status);
			if (legacy != null) legacy.setVisibility(View.GONE); // Legacy form keeps visible previews and their badges.
			return;
		}
		String text = status != null ? status.toString() : "";
		if (text.equals(owner.conversionCaptionText)) return;
		boolean visibilityChanged = (owner.conversionCaption.getVisibility() == View.VISIBLE)
				!= (owner.keyboardDocked && !text.isEmpty());
		owner.conversionCaptionText = text;
		if (!text.isEmpty()) owner.conversionCaption.setText(text);
		if (visibilityChanged) { owner.updateLayout(owner.keyboardActions); owner.scheduleEditorResize(); }
	}
	private void syncConversionCaption(boolean hiddenByIme) {
		if (conversionCaption == null) return;
		int visibility = hiddenByIme && !conversionCaptionText.isEmpty() ? View.VISIBLE : View.GONE;
		if (conversionCaption.getVisibility() != visibility) {
			if (imeMotion != null) imeMotion.beginCaptionChange();
			conversionCaption.setVisibility(visibility);
		}
	}

	/** One owner for editor spacing; attachment updates must not restore an IME-hidden margin. */
	public static boolean syncAttachmentSpacing(View origin, boolean hasAttachments) {
		PostingFormAppearance owner = captchaOwner(origin);
		if (owner == null || owner.closed || owner.editorContainer == null) return false;
		owner.syncEditorBottomMargin(hasAttachments);
		return true;
	}

	private void syncEditorBottomMargin(boolean hasAttachments) {
		if (editorContainer == null || !(editorContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
		ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) editorContainer.getLayoutParams();
		int margin = keyboardActions || hasAttachments ? 0 : dp(root, 16);
		if (params.bottomMargin != margin) { params.bottomMargin = margin; editorContainer.setLayoutParams(params); }
	}

	private int toolbarOverlap() {
		if (toolbar == null || !toolbar.isAttachedToWindow() || !scroll.isAttachedToWindow()) return 0;
		Rect toolbarBounds = new Rect();
		if (!toolbar.getGlobalVisibleRect(toolbarBounds)) return 0;
		int[] at = new int[2]; scroll.getLocationOnScreen(at);
		if (toolbarBounds.right <= at[0] || toolbarBounds.left >= at[0] + scroll.getWidth()) return 0;
		// ExpandedScreen's action-bar inset can be 56dp while this toolbar is 64dp
		// (or taller with large text). Use the actual visible bottom, not either constant.
		return Math.max(0, Math.min(scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom(),
				toolbarBounds.bottom - at[1] - scroll.getPaddingTop()));
	}

	private int editorChromeHeight() {
		return editorContainer.getPaddingTop() + editorContainer.getPaddingBottom()
				+ attachmentSummaryHeight()
				+ (editorActions != null && editorActions.getVisibility() != View.GONE
						? Math.max(dp(root, 52), editorActions.getMeasuredHeight()) : 0);
	}
	private int attachmentSummaryHeight() {
		View summary = editorContainer != null ? editorContainer.findViewById(R.id.posting_attachment_summary) : null;
		if (summary == null || summary.getVisibility() == View.GONE) return 0;
		int width = Math.max(0, scroll.getWidth() - scroll.getPaddingLeft() - scroll.getPaddingRight()
				- form.getPaddingLeft() - form.getPaddingRight() - editorContainer.getPaddingLeft() - editorContainer.getPaddingRight());
		if (width > 0 && (summary.isLayoutRequested() || summary.getMeasuredWidth() != width)) {
			summary.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
		}
		return summary.getMeasuredHeight();
	}

	/** Automatic sizing reserves the original primary action, not attachment/utility rows. */
	public static int keyboardEditorInputHeight(EditText editor, int available) {
		Object tag = editor.getTag(R.id.posting_form_field);
		if (!(tag instanceof Field)) return 0;
		Field field = (Field) tag;
		PostingFormAppearance owner = field.owner;
		if (!field.editor || !owner.keyboardDocked || owner.closed) return 0;
		// Measure the actual formatting row, not a subtraction of parent/child
		// measurements that may belong to different stages of the IME resize.
		int chrome = owner.editorChromeHeight();
		// Earlier identity/subject fields scroll above the viewport while the comment
		// is focused. Reserve 6dp below the toolbar and the primary action below
		// the editor. Attachment count no longer changes this IME geometry.
		int overlap = owner.toolbarOverlap(), minimum = minimumEditorInputHeight(editor);
		int primaryReserve = owner.keyboardPrimaryReserve();
		int height = EditorHeightPolicy.keyboardInputHeight(available, dp(editor, 6) + overlap,
				chrome + primaryReserve, minimum);
		if (com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.isRecording()) {
			com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.traceState(editor, "height_inputs",
					"available=" + available + " chrome=" + chrome + " toolbarOverlap=" + overlap + " minimum=" + minimum
							+ " gaps=" + dp(editor, 6) + "," + dp(editor, 6) + " primaryReserve=" + primaryReserve
							+ " primaryInline=" + owner.keyboardActions
							+ " attachmentCards=" + PostingAttachmentsAppearance.cardCount(owner.root.findViewById(R.id.attachment_container))
							+ " target=" + height);
		}
		return height;
	}

	public void formattingVisibility(boolean visible) {
		finishCommands();
		formattingScroll.setVisibility(visible ? View.VISIBLE : View.GONE);
		updateEditorActionsVisibility();
	}

	public void styleMarkup(View button, int tag) {
		int label;
		switch (tag) {
			case ChanMarkup.TAG_BOLD: label = R.string.posting_format_bold; break;
			case ChanMarkup.TAG_ITALIC: label = R.string.posting_format_italic; break;
			case ChanMarkup.TAG_UNDERLINE: label = R.string.posting_format_underline; break;
			case ChanMarkup.TAG_OVERLINE: label = R.string.posting_format_overline; break;
			case ChanMarkup.TAG_STRIKE: label = R.string.posting_format_strike; break;
			case ChanMarkup.TAG_CODE: label = R.string.posting_format_code; break;
			case ChanMarkup.TAG_ASCII_ART: label = R.string.posting_format_ascii; break;
			case ChanMarkup.TAG_HEADING: label = R.string.posting_format_heading; break;
			case ChanMarkup.TAG_SUBSCRIPT: label = R.string.posting_format_subscript; break;
			case ChanMarkup.TAG_SUPERSCRIPT: label = R.string.posting_format_superscript; break;
			case ChanMarkup.TAG_SPOILER: label = R.string.posting_format_spoiler; break;
			default: label = R.string.posting_format_quote; break;
		}
		button.setContentDescription(root.getContext().getString(label));
		button.setTooltipText(button.getContentDescription());
		markupTags.put(button, tag);
		if (tag == ChanMarkup.TAG_SPOILER && button instanceof TextView) {
			// The old spoiler span can be black-on-black in a custom theme. This remains a command,
			// not a checked option; the original click handler and tag are untouched.
			TextView text = (TextView) button;
			text.setText(text.getText().toString());
			spoilerCommand = button;
		}
		styleCommand(button);
	}

	public void resetCommands() {
		dismissFormattingMenu();
		commands.clear(); inlineCommands.clear(); markupTags.clear(); spoilerCommand = null;
	}
	public void styleCommand(View button) { commands.add(button); renderCommand(button); }

	private boolean isPrimaryCommand(View command) {
		return inlineCommands.contains(command);
	}

	private void finishCommands() {
		if (formatting == null) return;
		if (moreButton == null) {
			moreButton = new Button(root.getContext(), null, android.R.attr.borderlessButtonStyle);
			moreButton.setId(R.id.posting_format_more);
			moreButton.setText("\u2026");
			moreButton.setAllCaps(false); moreButton.setPadding(0, 0, 0, 0);
			ViewUtils.setTextSizeScaled(moreButton, 16);
			moreButton.setContentDescription(root.getContext().getString(R.string.posting_format_more));
			moreButton.setTooltipText(moreButton.getContentDescription());
			moreButton.setOnClickListener(v -> showFormattingMenu());
		}
		// Reorder only the same presentation widgets; listeners, tags and selection stay owned by posting.
		int position = 0;
		for (int tag : new int[] {ChanMarkup.TAG_BOLD, ChanMarkup.TAG_ITALIC, ChanMarkup.TAG_UNDERLINE,
				ChanMarkup.TAG_OVERLINE, ChanMarkup.TAG_STRIKE, ChanMarkup.TAG_SPOILER,
				ChanMarkup.TAG_QUOTE, ChanMarkup.TAG_SUBSCRIPT, ChanMarkup.TAG_SUPERSCRIPT}) {
			for (View command : commands) if (Integer.valueOf(tag).equals(markupTags.get(command))) {
				formatting.removeView(command); formatting.addView(command, position++);
			}
		}
		if (moreButton.getParent() == formatting) formatting.removeView(moreButton);
		// Overflow follows the last visible tool; do not stretch a blank region after quote.
		formatting.addView(moreButton, new LinearLayout.LayoutParams(dp(root, FORMAT_BUTTON_WIDTH_DP), -2));
		renderCommand(moreButton);
		adaptFormatting(formattingScroll.getWidth() > 0 ? formattingScroll.getWidth() : Integer.MAX_VALUE);
	}

	private int commandMinimumWidth(View view) {
		int textWidth = view instanceof TextView ? (int) Math.ceil(android.text.Layout.getDesiredWidth(
				((TextView) view).getText(), ((TextView) view).getPaint())) + dp(root, 8) : 0;
		return Math.max(dp(root, FORMAT_BUTTON_WIDTH_DP), textWidth);
	}

	private int inlineMinimumWidth() {
		int width = dp(root, 4) * 2 + (inlineCommands.size() < commands.size() ? commandMinimumWidth(moreButton) : 0);
		for (View command : inlineCommands) width += commandMinimumWidth(command);
		return width;
	}

	private void adaptFormatting(int available) {
		if (formatting == null || moreButton == null || available <= 0) return;
		inlineCommands.clear();
		for (int tag : new int[] {ChanMarkup.TAG_BOLD, ChanMarkup.TAG_ITALIC, ChanMarkup.TAG_UNDERLINE,
				ChanMarkup.TAG_OVERLINE, ChanMarkup.TAG_STRIKE, ChanMarkup.TAG_SPOILER,
				ChanMarkup.TAG_QUOTE, ChanMarkup.TAG_SUBSCRIPT, ChanMarkup.TAG_SUPERSCRIPT}) {
			for (View command : commands) if (Integer.valueOf(tag).equals(markupTags.get(command))) inlineCommands.add(command);
		}
		for (int tag : new int[] {ChanMarkup.TAG_SUBSCRIPT, ChanMarkup.TAG_SUPERSCRIPT,
				ChanMarkup.TAG_OVERLINE, ChanMarkup.TAG_STRIKE, ChanMarkup.TAG_UNDERLINE,
				ChanMarkup.TAG_ITALIC, ChanMarkup.TAG_BOLD, ChanMarkup.TAG_QUOTE, ChanMarkup.TAG_SPOILER}) {
			if (inlineMinimumWidth() <= available) break;
			for (View command : commands) if (Integer.valueOf(tag).equals(markupTags.get(command))) inlineCommands.remove(command);
		}
		// Test the complete row without reserving an unnecessary overflow button first.
		// Otherwise the last two commands can both fit while neither fits beside "more".
		int allWidth = dp(root, 4) * 2;
		for (View command : commands) allWidth += commandMinimumWidth(command);
		if (allWidth <= available) {
			inlineCommands.clear(); inlineCommands.addAll(commands);
		} else {
			// Board-specific commands (code, ASCII art, heading, etc.) also use spare room.
			// Keep the existing primary-tool priority and the original widgets/callbacks.
			for (View command : commands) if (!inlineCommands.contains(command)) {
				inlineCommands.add(command);
				if (inlineMinimumWidth() > available) inlineCommands.remove(command);
			}
		}
		boolean extra = inlineCommands.size() < commands.size();
		if (com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.isRecording()) {
			com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.traceState(editorContainer, "formatting_pack",
					"availablePx=" + available + " allWidthPx=" + allWidth + " minimumButtonPx=" + dp(root, FORMAT_BUTTON_WIDTH_DP)
							+ " inline=" + inlineCommands.size() + " total=" + commands.size() + " overflow=" + extra);
		}
		for (View command : commands) {
			boolean primary = inlineCommands.contains(command);
			command.setVisibility(primary ? View.VISIBLE : View.GONE);
			if (command.getLayoutParams() instanceof LinearLayout.LayoutParams) {
				LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) command.getLayoutParams();
				int width = primary ? commandMinimumWidth(command) : 0;
				// Keep minimum tool widths for packing, then share only the surplus
				// evenly. The final tool reaches the end inset without a trailing spacer.
				float weight = primary && available != Integer.MAX_VALUE ? 1f : 0f;
				params.leftMargin = params.rightMargin = 0;
				params.setMarginStart(0); params.setMarginEnd(0);
				if (params.width != width || params.weight != weight || params.height != -2) {
					params.width = width; params.height = -2; params.weight = weight; command.setLayoutParams(params);
				}
			}
		}
		moreButton.setVisibility(extra ? View.VISIBLE : View.GONE);
		moreButton.setEnabled(extra);
		LinearLayout.LayoutParams moreParams = (LinearLayout.LayoutParams) moreButton.getLayoutParams();
		int moreWidth = commandMinimumWidth(moreButton);
		if (moreParams.width != moreWidth || moreParams.height != -2) {
			moreParams.width = moreWidth; moreParams.height = -2; moreButton.setLayoutParams(moreParams);
		}
		ViewGroup.LayoutParams rowParams = formatting.getLayoutParams();
		int rowWidth = available == Integer.MAX_VALUE ? -2 : Math.max(available, inlineMinimumWidth());
		if (rowParams.width != rowWidth) { rowParams.width = rowWidth; formatting.setLayoutParams(rowParams); }
	}

	private void showFormattingMenu() {
		if (closed || !root.isAttachedToWindow()) return;
		dismissFormattingMenu();
		EditText comment = root.findViewById(R.id.comment);
		comment.requestFocus();
		List<View> extra = new ArrayList<>();
		for (View command : commands) {
			if (isPrimaryCommand(command) || !command.isEnabled() || !command.isClickable()) continue;
			extra.add(command);
		}
		if (extra.isEmpty()) return;
		PostingFormattingMenu menu = new PostingFormattingMenu(moreButton, editorActions, extra, markupTags,
				palette.tonal, InterfaceAppearance.contrasting(palette.text, palette.tonal, 4.5),
				InterfaceAppearance.contrasting(palette.accent, palette.tonal, 3), this::performExtraCommand);
		formattingMenu = menu;
		menu.setOnDismissListener(() -> { if (formattingMenu == menu) formattingMenu = null; });
		menu.show();
	}

	boolean performExtraCommand(View command) {
		if (closed || root.getTag(R.id.posting_form_owner) != this || !commands.contains(command)
				|| isPrimaryCommand(command) || !command.isEnabled()) return false;
		// Reacquire editor focus before dispatching the original, unchanged command.
		((EditText) root.findViewById(R.id.comment)).requestFocus();
		return command.performClick();
	}

	private void dismissFormattingMenu() {
		PostingFormattingMenu dialog = formattingMenu;
		formattingMenu = null;
		if (dialog != null) dialog.dismiss();
	}
	/** Neutral counterpart of the panel, shaded in the direction opposite its surface luminance. */
	private int spoilerGlyphFill() {
		double luminance = ColorUtils.calculateLuminance(palette.tonal);
		// Convert the panel luminance to neutral sRGB before shading, so custom accent
		// hues never tint the spoiler glyph's background.
		double channel = luminance <= .0031308 ? 12.92 * luminance
				: 1.055 * Math.pow(luminance, 1.0 / 2.4) - .055;
		int gray = (int) Math.round(channel * 255);
		gray = Math.round(gray + (luminance < .5 ? 255 - gray : -gray) * .16f);
		return Color.rgb(gray, gray, gray);
	}

	/** Decoration only: no intrinsic/minimum size or padding can affect tool packing. */
	private static final class SpoilerGlyphBackground extends BaseDrawable {
		private final TextView label;
		private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
		SpoilerGlyphBackground(TextView label, int color) {
			this.label = label; paint.setColor(color);
		}
		@Override public void draw(Canvas canvas) {
			Rect bounds = getBounds(); if (bounds.isEmpty()) return;
			float textWidth = android.text.Layout.getDesiredWidth(label.getText(), label.getPaint());
			Paint.FontMetrics metrics = label.getPaint().getFontMetrics();
			float width = Math.min(bounds.width(), Math.max(dp(label, 30), textWidth + dp(label, 4)));
			float height = Math.min(bounds.height(), Math.max(dp(label, 28), metrics.descent - metrics.ascent + dp(label, 4)));
			float x = bounds.exactCenterX(), y = bounds.exactCenterY();
			canvas.drawRoundRect(x - width / 2, y - height / 2, x + width / 2, y + height / 2,
					dp(label, 5), dp(label, 5), paint);
		}
		@Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
		@Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
	}

	private void renderCommand(View button) {
		button.setMinimumWidth(dp(root, FORMAT_BUTTON_WIDTH_DP));
		button.setMinimumHeight(dp(root, 44));
		button.setBackgroundTintList(null);
		int textColor = palette.text;
		Drawable content = shape(12, Color.TRANSPARENT, 0, 0);
		if (button == spoilerCommand && button instanceof TextView) {
			int fill = spoilerGlyphFill();
			content = new SpoilerGlyphBackground((TextView) button, fill);
			textColor = InterfaceAppearance.contrasting(palette.text, fill, 4.5);
		}
		button.setBackground(ripple(content, 12));
		if (button instanceof TextView) {
			TextView text = (TextView) button;
			text.setMinWidth(dp(root, FORMAT_BUTTON_WIDTH_DP)); text.setMinHeight(dp(root, 44));
			text.setPadding(0, 0, 0, 0);
			ViewUtils.setTextSizeScaled(text, 16);
			text.setTextColor(textColor);
		}
		if (button instanceof ImageView) ((ImageView) button).setImageTintList(ColorStateList.valueOf(palette.text));
	}

	public void finishSetup(Button send, CompoundButton... options) {
		this.send = send;
		for (CompoundButton option : options) { checks.add(option); renderCheck(option); }
		FrameLayout footer = root.findViewById(R.id.footer_container);
		captchaRoot = footer.getChildAt(0);
		captchaInput = captchaRoot.findViewById(R.id.captcha_input);
		((ViewGroup) send.getParent()).removeView(send);
		footer.removeView(captchaRoot);
		// Keep the original CaptchaForm and its IDs/data/callbacks. Park it outside measured
		// layout and lend the very same view to the native captcha dialog when requested.
		FrameLayout parking = new FrameLayout(root.getContext()); parking.setVisibility(View.GONE);
		captchaParking = parking; parking.addView(captchaRoot);
		captchaRoot.setTag(R.id.posting_form_owner, this);
		footer.addView(parking, new FrameLayout.LayoutParams(-1, -2));
		LinearLayout actions = new LinearLayout(root.getContext()); actions.setOrientation(LinearLayout.VERTICAL);
		optionsRow = root.findViewById(R.id.checkbox_parent);
		((ViewGroup) optionsRow.getParent()).removeView(optionsRow);
		List<View> originalOptions = new ArrayList<>();
		for (int i = 0; i < optionsRow.getChildCount(); i++) originalOptions.add(optionsRow.getChildAt(i));
		optionsRow.removeAllViews();
		utilitySlot = new FrameLayout(root.getContext()); utilitySlot.setMinimumHeight(dp(root, 64));
		utilitySlot.setPadding(0, dp(root, 10), 0, dp(root, 10));
		utilityContent = new PostingUtilityRow(root.getContext()); utilityContent.setGravity(Gravity.CENTER_VERTICAL);
		utilityContent.setMinimumHeight(dp(root, 44));
		utilityContent.addView(attachButton, new LinearLayout.LayoutParams(dp(root, 40), dp(root, 44)));
		for (View option : originalOptions) {
			if (option instanceof CompoundButton && !checks.contains(option)) {
				checks.add((CompoundButton) option); renderCheck((CompoundButton) option);
			}
			utilityContent.addView(option, new LinearLayout.LayoutParams(-2, -2));
		}
		utilitySlot.addView(utilityContent, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
		actions.addView(utilitySlot, new LinearLayout.LayoutParams(-1, -2));
		conversionCaption = root.findViewById(R.id.compression_status);
		if (conversionCaption != null) {
			((ViewGroup) conversionCaption.getParent()).removeView(conversionCaption);
			conversionCaption.setPadding(0, 0, 0, 0); conversionCaption.setMinHeight(dp(root, 20));
			ViewUtils.setTextSizeScaled(conversionCaption, 13);
			conversionCaption.setTextColor(ResourceUtils.getColor(root.getContext(), android.R.attr.textColorSecondary));
			actions.addView(conversionCaption, new LinearLayout.LayoutParams(-1, -2));
		}
		primarySlot = new FrameLayout(root.getContext());
		primarySlot.addView(send, new FrameLayout.LayoutParams(-1, -1));
		primaryMotion = new PostingPrimaryMotion(send, primarySlot);
		primaryMotion.setAvailabilityChanged(() -> { if (primaryChanged != null) primaryChanged.run(); });
		CaptchaDialogAppearance.observe(foregroundCaptchaListener);
		primaryRow = new LinearLayout(root.getContext()); primaryRow.setOrientation(LinearLayout.HORIZONTAL);
		primaryRow.setGravity(Gravity.CENTER_VERTICAL);
		primaryRow.addView(primarySlot, new LinearLayout.LayoutParams(0, dp(root, 56), 1f));
		LinearLayout.LayoutParams primaryParams = new LinearLayout.LayoutParams(-1, dp(root, 56));
		primaryParams.topMargin = dp(root, 16); actions.addView(primaryRow, primaryParams);
		footer.addView(actions, new FrameLayout.LayoutParams(-1, -2));
		imeMotion = new PostingImeMotion((ViewGroup) root, form, editorContainer, actionPanel, utilitySlot, utilityContent);
		imeMotion.bindActions(primaryRow, primarySlot, attachButton, send);
		if (scroll instanceof PostingScrollView) {
			((PostingScrollView) scroll).setCancelEditorMotion(imeMotion::finish);
			((PostingScrollView) scroll).setEditorMotionTouchHandler(event -> {
				if (event.getActionMasked() == MotionEvent.ACTION_DOWN) cancelPrimaryReveal();
				return imeMotion.onTouchEvent(event);
			});
		}
		renderSend(); styleCaptcha(); syncOptionsVisibility();
		root.getViewTreeObserver().addOnGlobalLayoutListener(layoutListener);
		root.getViewTreeObserver().addOnGlobalFocusChangeListener(focusListener);
		root.getViewTreeObserver().addOnPreDrawListener(editorRevealListener);
		root.getViewTreeObserver().addOnWindowFocusChangeListener(primaryRevealFocus);
		updateLayout();
	}

	public void setPrimaryChanged(Runnable callback) { primaryChanged = callback; }

	public void setPrimaryActionLabel(int label) { primaryMotion.setActionLabel(label); }

	public boolean needsCaptchaSolution() { return primaryState.mode() != PostingPrimaryState.Mode.SEND; }

	private void updateCaptchaEntry() { updateCaptchaEntry(false); }
	private void updateCaptchaEntry(boolean restoring) {
		if (send == null || captchaRoot == null) return;
		boolean loading = captchaType == com.mishiranu.dashchan.ui.CaptchaForm.CaptchaViewType.LOADING;
		boolean error = captchaType == com.mishiranu.dashchan.ui.CaptchaForm.CaptchaViewType.ERROR;
		boolean image = captchaType == com.mishiranu.dashchan.ui.CaptchaForm.CaptchaViewType.IMAGE;
		boolean bypass = captchaState == com.mishiranu.dashchan.content.async.ReadCaptchaTask.CaptchaState.PASS
				|| captchaState == com.mishiranu.dashchan.content.async.ReadCaptchaTask.CaptchaState.SKIP;
		boolean ready = !loading && !error && (bypass || image && captchaAnswerSaved && captchaDialog == null);
		PostingPrimaryState.Change change = primaryState.bind(PostingPrimaryState.resolve(loading, ready),
				ready && captchaAnswerSaved, restoring);
		primaryMotion.bind(change);
		if (error || !loading && !image && !ready) primaryState.cancelRequest();
		if (primaryState.consumeDialogRequest(image && !loading && !error)) openImageCaptcha();
		if (captchaDialog != null) {
			Button done = captchaDialog.getButton(AlertDialog.BUTTON_POSITIVE);
			if (done != null) done.setEnabled(!loading && !error && (bypass || image && captchaInput.length() > 0));
			Button refresh = captchaDialog.getButton(AlertDialog.BUTTON_NEUTRAL);
			if (refresh != null) refresh.setEnabled(!loading && (image || error));
		}
		if (primaryChanged != null) primaryChanged.run();
	}

	public void requestCaptchaSolution() {
		if (closed || captchaDialog != null || !primaryState.requestDialog()) return;
		if (captchaType == com.mishiranu.dashchan.ui.CaptchaForm.CaptchaViewType.IMAGE) {
			if (primaryState.consumeDialogRequest(true)) openImageCaptcha();
		} else {
			View target = captchaRoot.findViewById(R.id.captcha_block_parent);
			if (target != null && target.isEnabled() && target.isClickable()) target.performClick();
			else primaryState.cancelRequest();
		}
	}

	private void openImageCaptcha() {
		openImageCaptcha(null);
	}

	private void openImageCaptcha(Boolean restoreKeyboard) {
		if (closed || !root.isAttachedToWindow() || !root.isShown() || captchaDialog != null) return;
		cancelPrimaryReveal();
		dialogAccepted = false; dialogPreviousInput = captchaInput.getText().toString(); dialogRevision = captchaRevision;
		((ViewGroup) captchaRoot.getParent()).removeView(captchaRoot);
		captchaRoot.setVisibility(View.VISIBLE);
		AlertDialog dialog = new MotionDialogBuilder(root.getContext())
				.setTitle(R.string.confirmation).setView(captchaRoot)
				.setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null)
				.setNeutralButton(R.string.refresh, null).create();
		captchaDialog = dialog;
		captchaDialogImeVisible = Boolean.TRUE.equals(restoreKeyboard);
		Window window = dialog.getWindow();
		View decor = window != null ? window.getDecorView() : null;
		ViewTreeObserver.OnPreDrawListener imeObserver = () -> {
			if (decor != null && decor.hasWindowFocus() && captchaDialog == dialog) {
				WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(decor);
				if (insets != null) captchaDialogImeVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
			}
			return true;
		};
		dialog.setOnDismissListener(ignored -> {
			if (decor != null && decor.getViewTreeObserver().isAlive()) {
				decor.getViewTreeObserver().removeOnPreDrawListener(imeObserver);
			}
			if (captchaDialog != dialog) return;
			captchaDialog = null;
			if (!dialogAccepted && dialogRevision == captchaRevision) captchaInput.setText(dialogPreviousInput);
			dialogPreviousInput = null;
			ViewUtils.removeFromParent(captchaRoot); ((ViewGroup) captchaParking).addView(captchaRoot);
			if (!closed) { updateCaptchaEntry(); requestPrimaryReveal(); }
		});
		dialog.setOnShowListener(ignored -> {
			if (captchaDialog != dialog) return;
			dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> confirmCaptchaDialog());
			Button refresh = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
			com.mishiranu.dashchan.ui.CaptchaForm.styleRefreshButton(refresh);
			refresh.setOnClickListener(v -> {
				View challenge = captchaRoot.findViewById(R.id.captcha_block_parent);
				if (challenge != null) challenge.performLongClick(); // CaptchaForm's forced-refresh action.
			});
			updateCaptchaEntry();
			captchaInput.requestFocus();
			if (decor != null) decor.getViewTreeObserver().addOnPreDrawListener(imeObserver);
		});
		dialog.setCanceledOnTouchOutside(false);
		if (window != null && restoreKeyboard != null) {
			int mode = window.getAttributes().softInputMode & ~WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE;
			window.setSoftInputMode(mode | (restoreKeyboard ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
					: WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN));
			captchaInput.requestFocus();
		}
		try { dialog.show(); }
		catch (android.view.WindowManager.BadTokenException e) {
			captchaDialog = null; ViewUtils.removeFromParent(captchaRoot); ((ViewGroup) captchaParking).addView(captchaRoot);
			dialogPreviousInput = null;
		}
	}

	public Bundle captureImageCaptchaDialogState() {
		if (captchaDialog == null || !captchaDialog.isShowing()
				|| dialogRevision != captchaRevision || captchaType != com.mishiranu.dashchan.ui.CaptchaForm.CaptchaViewType.IMAGE) return null;
		Bundle result = new Bundle();
		result.putBoolean("ime", captchaDialogImeVisible);
		if (captchaInput.length() <= 1024) result.putString("input", captchaInput.getText().toString());
		if (dialogPreviousInput != null && dialogPreviousInput.length() <= 1024) {
			result.putString("previous", dialogPreviousInput);
		}
		result.putInt("selectionStart", captchaInput.getSelectionStart());
		result.putInt("selectionEnd", captchaInput.getSelectionEnd());
		return result;
	}

	public boolean restoreImageCaptchaDialogState(Bundle state) {
		if (captchaType != com.mishiranu.dashchan.ui.CaptchaForm.CaptchaViewType.IMAGE || captchaInput == null) return false;
		if (captchaDialog != null) return captchaDialog.isShowing();
		openImageCaptcha(state.getBoolean("ime"));
		if (captchaDialog == null) return false;
		if (state.containsKey("previous")) dialogPreviousInput = state.getString("previous");
		if (state.containsKey("input")) {
			captchaInput.setText(state.getString("input"));
			int start = state.getInt("selectionStart", -1);
			int end = state.getInt("selectionEnd", -1);
			if (start >= 0 && end >= 0 && start <= captchaInput.length() && end <= captchaInput.length()) {
				captchaInput.setSelection(start, end);
			}
		}
		return true;
	}

	/** Native IME confirmation closes only the challenge. Sending always needs a new explicit click. */
	public boolean confirmCaptchaDialog() {
		if (captchaDialog == null) return false;
		Button positive = captchaDialog.getButton(AlertDialog.BUTTON_POSITIVE);
		if (positive == null || !positive.isEnabled()) return true;
		dialogAccepted = true; captchaDialog.dismiss(); return true;
	}

	/** Observe the existing captcha state without replacing its controller or callbacks. */
	public static void captchaStateChanged(View view) {
		updateCaptchaState(view);
	}

	public static void captchaStateChanged(View view, boolean accepted) {
		// An accepted status alone is not proof of a saved answer.
		updateCaptchaState(view);
	}

	public static void captchaStateChanged(View view, com.mishiranu.dashchan.ui.CaptchaForm.CaptchaViewType type,
			com.mishiranu.dashchan.content.async.ReadCaptchaTask.CaptchaState state, boolean answerSaved, boolean restoring) {
		PostingFormAppearance owner = captchaOwner(view);
		if (owner != null) {
			if (owner.captchaType != type || owner.captchaState != state) owner.captchaRevision++;
			owner.captchaType = type; owner.captchaState = state; owner.captchaAnswerSaved = answerSaved;
			owner.updateCaptchaEntry(restoring);
		}
	}
	private static void updateCaptchaState(View view) {
		PostingFormAppearance owner = captchaOwner(view);
		if (owner != null) { owner.captchaType = null; owner.captchaAnswerSaved = false; owner.updateCaptchaEntry(); }
	}
	private static PostingFormAppearance captchaOwner(View view) {
		while (view != null) {
			Object owner = view.getTag(R.id.posting_form_owner);
			if (owner instanceof PostingFormAppearance) {
				PostingFormAppearance appearance = (PostingFormAppearance) owner;
				return !appearance.closed ? appearance : null;
			}
			view = view.getParent() instanceof View ? (View) view.getParent() : null;
		}
		return null;
	}

	public void syncOptionsVisibility() {
		if (utilityContent == null) return;
		layoutAttachment();
		// Outside IME the original 64dp service slot stays reserved; IME hides its parent only.
	}

	private void renderCheck(CompoundButton check) {
		int fullLabel = 0;
		if (check.getId() == R.id.sage_checkbox) {
			check.setText(R.string.dont_bring_up);
			fullLabel = R.string.dont_bring_up;
		} else if (check.getId() == R.id.original_poster_checkbox) {
			check.setText(R.string.original_poster);
			fullLabel = R.string.original_poster;
		}
		if (fullLabel != 0) {
			check.setContentDescription(root.getContext().getString(fullLabel));
			check.setTooltipText(check.getContentDescription());
		}
		ViewUtils.setTextSizeScaled(check, 16);
		check.setTextColor(palette.text);
		// The row fits both complete labels to one line with a shared measured font scale.
		int rowHeight = Math.max(dp(root, check.getResources().getConfiguration().fontScale > 1f ? 48 : 32),
				(int) Math.ceil(check.getPaint().getFontSpacing()) + dp(root, 8));
		check.setMinHeight(rowHeight); check.setMinimumHeight(rowHeight);
		check.setMinWidth(0); check.setMinimumWidth(0);
		check.setPadding(0, 0, 0, 0);
		check.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
		check.setBackgroundTintList(null);
		check.setBackground(ripple(shape(0, Color.TRANSPARENT, 0, 0), 0));
		check.setCompoundDrawablePadding(0);
		check.setSingleLine(true); check.setMaxLines(1); check.setEllipsize(null);
		// Preserve the former 26dp slot (20dp old box + 6dp gap) with the shared 24dp glyph.
		ChoiceAppearance.endInset(check, dp(root, 2));
	}

	private void renderSend() {
		send.setAllCaps(false);
		ViewUtils.setTextSizeScaled(send, 16);
		send.setMinHeight(dp(root, 56)); send.setMinimumHeight(dp(root, 56));
		send.setPadding(dp(root, 16), dp(root, 8), dp(root, 16), dp(root, 8));
		ViewGroup.LayoutParams slotParams = ((View) send.getParent()).getLayoutParams();
		int height = Math.max(dp(root, 56), (int) Math.ceil(send.getPaint().getFontSpacing()) + dp(root, 16));
		if (slotParams.height != height) { slotParams.height = height; ((View) send.getParent()).setLayoutParams(slotParams); }
		send.setStateListAnimator(null); send.setElevation(0); send.setTranslationZ(0);
		send.setBackgroundTintList(null);
		primaryMotion.colors(palette.primary, Color.WHITE, palette.disabled,
				InterfaceAppearance.contrasting(palette.secondary, palette.disabled, 4.5));
	}
	public void updateSendState() { if (primaryMotion != null) primaryMotion.enabledChanged(); }
	public boolean canActivatePrimary() { return !closed && (primaryMotion == null || primaryMotion.canActivate()); }
	public void finishPrimaryTransition() { if (primaryMotion != null) primaryMotion.finishContentTransition(); }

	private void styleCaptcha() {
		if (captchaRoot == null) return;
		View parent = captchaRoot.findViewById(R.id.captcha_block_parent);
		if (parent == null) return;
		parent.setMinimumHeight(dp(root, 48));
		parent.setBackground(ripple(shape(16, palette.surface, palette.accent, 1), 16));
		((FrameLayout) parent).setForeground(null);
		TextView text = captchaRoot.findViewById(R.id.captcha_skip_text);
		text.setAllCaps(false); ViewUtils.setTextSizeScaled(text, 14);
		text.setTextColor(palette.accent);
		ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams)
				captchaRoot.findViewById(R.id.captcha_skip_block).getLayoutParams();
		params.leftMargin = params.rightMargin = 0;
		captchaRoot.findViewById(R.id.captcha_skip_block).setLayoutParams(params);
		text.setPadding(dp(root, 12), 0, dp(root, 12), 0);
		captchaActionIcon = ResourceUtils.getDrawable(root.getContext(), R.drawable.ic_refresh).mutate();
		captchaActionIcon.setTint(palette.accent);
		captchaActionIcon.setBounds(0, 0, dp(root, 24), dp(root, 24));
		captchaActionIconShown = !root.getContext().getString(R.string.load_captcha).contentEquals(text.getText());
		updateCaptchaActionIcon();
		updateCaptchaEntry();
		ImageView cancel = captchaRoot.findViewById(R.id.captcha_cancel);
		cancel.setImageTintList(ColorStateList.valueOf(palette.accent));
		cancel.setContentDescription(root.getContext().getString(R.string.load_captcha));
		ViewGroup.MarginLayoutParams cancelParams = (ViewGroup.MarginLayoutParams) cancel.getLayoutParams();
		cancelParams.leftMargin = cancelParams.rightMargin = 0;
		cancelParams.setMarginStart(0);
		cancel.setLayoutParams(cancelParams);
	}

	private void updateCaptchaActionIcon() {
		if (captchaRoot == null) return;
		TextView text = captchaRoot.findViewById(R.id.captcha_skip_text);
		if (text == null || captchaActionIcon == null) return;
		boolean show = root.getContext().getString(R.string.load_captcha).contentEquals(text.getText());
		if (show != captchaActionIconShown) {
			captchaActionIconShown = show;
			text.setCompoundDrawablesRelative(show ? captchaActionIcon : null, null, null, null);
			text.setCompoundDrawablePadding(show ? dp(root, 8) : 0);
		}
	}

	private void scheduleFocusLayout() {
		if (closed) return;
		// Focus can change synchronously while the IME animation updates view bounds.
		root.removeCallbacks(focusLayout);
		root.post(focusLayout);
	}

	private void updateLayout() {
		root.removeCallbacks(focusLayout);
		if (closed) return;
		WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(scroll);
		updateLayout(insets != null && insets.isVisible(WindowInsetsCompat.Type.ime()));
	}

	private boolean updateKeyboardViewport(boolean keyboardVisible) {
		int overlap = 0;
		if (keyboardVisible && body.getHeight() > 0) {
			WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(body);
			int imeBottom = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())
					? insets.getInsets(WindowInsetsCompat.Type.ime()).bottom : 0;
			if (imeBottom > 0) {
				WindowManager windowManager = body.getContext().getSystemService(WindowManager.class);
				if (windowManager != null) {
					// Window metrics keep the keyboard edge in window coordinates even when a parent has resized.
					int keyboardTop = windowManager.getCurrentWindowMetrics().getBounds().height() - imeBottom;
					body.getLocationInWindow(bodyLocation);
					int contentTop = bodyLocation[1] + body.getPaddingTop();
					int contentBottom = bodyLocation[1] + body.getHeight() - bodyBottomPadding;
					overlap = EditorHeightPolicy.keyboardOverlap(contentTop, contentBottom, keyboardTop);
				}
			}
		}
		if (overlap == keyboardOverlap) return false;
		keyboardOverlap = overlap;
		// Constrain the actual viewport so sizing, scrolling and the fixed footer share the same edge.
		ViewUtils.setNewPadding(body, null, null, null, bodyBottomPadding + overlap);
		return true;
	}

	private void scheduleEditorResize() {
		if (!closed && !editorResizePending) editorResizePending = scroll.post(editorResize);
	}

	private void cancelEditorResize() {
		scroll.removeCallbacks(editorResize); editorResizePending = false;
	}

	private void resizeEditor() {
		editorResizePending = false;
		if (imeMotion != null) imeMotion.prepareLayout();
		if (!closed) com.mishiranu.dashchan.ui.posting.PostingCommentSizing.apply(
				scroll, root.findViewById(R.id.comment), null);
	}

	// The platform inset is separated from layout so geometry fixtures need no live IME.
	void updateLayout(boolean keyboardVisible) {
		if (imeMotion != null) imeMotion.prepareLayout();
		if (closed) return;
		updatePalette();
		updateCaptchaActionIcon();
		updateCaptchaEntry();
		// Captcha transitions and forum capability changes still own input visibility.
		for (Field field : fields) field.container.setVisibility(field.input.getVisibility());
		int width = scroll.getWidth();
		if (width <= 0) return;
		int horizontal = dp(root, 16)
				+ Math.max(0, (width - dp(root, 600)) / 2);
		int minimumEditor = dp(root, 144);
		if (editorContainer != null) {
			for (Field field : fields) if (field.editor) {
				int overhead = Math.max(dp(root, 32), editorContainer.getMeasuredHeight() - field.input.getMeasuredHeight());
				minimumEditor = Math.max(minimumEditor, overhead + field.input.getLineHeight()
						+ field.input.getCompoundPaddingTop() + field.input.getCompoundPaddingBottom());
			}
		}
		int otherFields = dp(root, 16) + dp(root, 16);
		boolean adaptive = Preferences.getPostingEditorHeightMode() == EditorHeightPolicy.Mode.AUTOMATIC;
		for (int i = 0; i < form.getChildCount(); i++) {
			View child = form.getChildAt(i);
			// Attachments extend the outer scroll range, not the fixed footer's minimum viewport.
			if (child != editorContainer && child != actionPanel
					&& (!adaptive || child.getId() != R.id.attachment_container)
					&& child.getVisibility() != View.GONE) {
				otherFields += child.getMeasuredHeight();
				if (child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
					ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) child.getLayoutParams();
					otherFields += params.topMargin + params.bottomMargin;
				}
			}
		}
		EditText comment = root.findViewById(R.id.comment);
		boolean actionsChanged = keyboardActions != keyboardVisible;
		boolean nextDocked = adaptive && comment != null && comment.hasFocus() && keyboardVisible;
		if (imeMotion != null && (actionsChanged || nextDocked != keyboardDocked)) imeMotion.begin();
		boolean viewportChanged = updateKeyboardViewport(keyboardVisible);
		int usableHeight = body.getHeight() - body.getPaddingTop() - body.getPaddingBottom();
		keyboardActions = keyboardVisible;
		syncConversionCaption(nextDocked);
		layoutAttachment();
		if (utilitySlot != null) utilitySlot.setVisibility(keyboardActions ? View.GONE : View.VISIBLE);
		boolean hasAttachments = PostingAttachmentsAppearance.cardCount(root.findViewById(R.id.attachment_container)) > 0;
		if (utilitySlot != null) {
			// The grid already supplies the entire12dp gap. Do not add the normal
			// utility row's10dp top inset (or center its content in that extra space).
			int top = hasAttachments ? 0 : dp(root, 10);
			if (utilitySlot.getPaddingTop() != top) utilitySlot.setPadding(0, top, 0, dp(root, 10));
			int minimum = dp(root, hasAttachments ? 54 : 64);
			if (utilitySlot.getMinimumHeight() != minimum) utilitySlot.setMinimumHeight(minimum);
		}
		if (primaryRow != null) {
			LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) primaryRow.getLayoutParams();
			int margin = keyboardActions ? 0 : dp(root, 16);
			if (params.topMargin != margin) { params.topMargin = margin; primaryRow.setLayoutParams(params); }
		}
		syncEditorBottomMargin(hasAttachments);
		if (nextDocked != keyboardDocked || actionsChanged) {
			if (com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.isRecording()) {
				com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.trace(root, "dock_transition",
						"from=" + keyboardDocked + " to=" + nextDocked + " ime=" + keyboardVisible
								+ " focus=" + (comment != null && comment.hasFocus()) + " adaptive=" + adaptive
								+ " primaryInline=" + keyboardActions);
			}
			keyboardDocked = nextDocked;
			revealKeyboardEditor = nextDocked;
			scroll.requestLayout();
			scheduleEditorResize();
		}
		if (viewportChanged) {
			revealKeyboardEditor = nextDocked;
			scheduleEditorResize();
		}
		// With cards, keep the same footer immediately after the grid in the form.
		// A window-bottom footer would introduce arbitrary viewport slack before checks.
		boolean nextCompact = keyboardActions || hasAttachments || usableHeight > 0
				&& usableHeight - actionPanel.getMeasuredHeight() - otherFields < minimumEditor;
		int actionIndex = keyboardActions && editorContainer != null ? form.indexOfChild(editorContainer) + 1 : -1;
		boolean misplaced = keyboardActions && (actionPanel.getParent() != form
				|| form.indexOfChild(actionPanel) != actionIndex);
		if (nextCompact != compact || misplaced || actionsChanged) {
			if (com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.isRecording()) {
				com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.trace(root, "footer_reparent",
						"fromCompact=" + compact + " toCompact=" + nextCompact + " usableHeight=" + usableHeight
								+ " otherFields=" + otherFields + " actionHeight=" + actionPanel.getMeasuredHeight());
			}
			ImePanelMotion.finish(root);
			((ViewGroup) actionPanel.getParent()).removeView(actionPanel);
			if (nextCompact) {
				if (keyboardActions && editorContainer != null) form.addView(actionPanel,
						form.indexOfChild(editorContainer) + 1, new LinearLayout.LayoutParams(-1, -2));
				else form.addView(actionPanel, new LinearLayout.LayoutParams(-1, -2));
			}
			else body.addView(actionPanel, new LinearLayout.LayoutParams(-1, -2));
			compact = nextCompact;
		}
		// IME: no editor margin or utility row; action padding alone supplies the
		// exact6dp gap. Hidden IME uses the grid-owned12dp gap when cards exist;
		// an empty form retains its normal footer spacing.
		int formBottom = 0;
		int toolbarOverlap = keyboardDocked ? toolbarOverlap() : 0;
		int formTop = keyboardDocked ? dp(root, 6) + toolbarOverlap : dp(root, 16);
		if (form.getPaddingLeft() != horizontal || form.getPaddingRight() != horizontal
				|| form.getPaddingTop() != formTop || form.getPaddingBottom() != formBottom) {
			form.setPadding(horizontal, formTop, horizontal, formBottom);
		}
		int actionHorizontal = compact ? 0 : horizontal;
		int actionTop = keyboardActions ? dp(root, 6) : 0;
		int actionBottom = dp(root, keyboardActions ? 6 : 16);
		if (actionPanel.getPaddingLeft() != actionHorizontal || actionPanel.getPaddingRight() != actionHorizontal
				|| actionPanel.getPaddingTop() != actionTop || actionPanel.getPaddingBottom() != actionBottom) {
			actionPanel.setPadding(actionHorizontal, actionTop, actionHorizontal, actionBottom);
		}
		int viewportHeight = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
		int editorHeight = editorContainer != null ? editorContainer.getHeight() : 0;
		int editorTop = editorContainer != null ? editorContainer.getTop() : 0;
		int primaryReserve = keyboardPrimaryReserve();
		if (keyboardDocked && (viewportHeight != dockViewportHeight || editorHeight != dockEditorHeight
				|| editorTop != dockEditorTop || toolbarOverlap != dockToolbarOverlap || primaryReserve != dockPrimaryReserve)) {
			revealKeyboardEditor = true;
		}
		dockViewportHeight = viewportHeight; dockEditorHeight = editorHeight; dockEditorTop = editorTop;
		dockToolbarOverlap = toolbarOverlap;
		dockPrimaryReserve = primaryReserve;
		syncAutomaticEditorGeometry(comment, adaptive, keyboardVisible);
	}

	/** Recalculate after measured content changes, even if IME and viewport size stay the same. */
	private void syncAutomaticEditorGeometry(EditText editor, boolean automatic, boolean keyboard) {
		if (!automatic || keyboard || editor == null || editorContainer == null || scroll.getHeight() <= 0) {
			automaticEditorGeometry = null;
			return;
		}
		int surroundingHeight = 0, attachmentHeight = 0;
		for (int i = 0; i < form.getChildCount(); i++) {
			View child = form.getChildAt(i);
			if (child == editorContainer || child == actionPanel || child.getVisibility() == View.GONE) continue;
			int height = child.getMeasuredHeight();
			if (child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
				ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) child.getLayoutParams();
				height += params.topMargin + params.bottomMargin;
			}
			surroundingHeight += height;
			if (child.getId() == R.id.attachment_container) attachmentHeight = height;
		}
		int editorMargin = 0;
		if (editorContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
			ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) editorContainer.getLayoutParams();
			editorMargin = params.topMargin + params.bottomMargin;
		}
		// Exclude the editable area's own height: resizing it must not schedule itself forever.
		int[] geometry = {scroll.getWidth(), scroll.getHeight(), scroll.getPaddingLeft(), scroll.getPaddingRight(),
				scroll.getPaddingTop(), scroll.getPaddingBottom(), form.getPaddingTop(), form.getPaddingBottom(),
				surroundingHeight, attachmentHeight, actionPanel.getMeasuredHeight(), actionPanel.getParent() == form ? 1 : 0,
				editorChromeHeight(), editorMargin, editor.getLineHeight(), editor.getCompoundPaddingTop(),
				editor.getCompoundPaddingBottom(), PostingAttachmentsAppearance.cardCount(root.findViewById(R.id.attachment_container))};
		if (!Arrays.equals(automaticEditorGeometry, geometry)) {
			automaticEditorGeometry = geometry;
			scheduleEditorResize();
		}
	}

	private boolean revealKeyboardEditor() {
		if (imeMotion != null) imeMotion.prepareLayout();
		if (revealKeyboardEditor) {
			EditText editor = root.findViewById(R.id.comment);
			if (!closed && keyboardDocked && editor != null) {
				int available = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
				int height = keyboardEditorInputHeight(editor, available);
				if (available > 0 && height > 0 && (editor.getMinHeight() != height || editor.getMaxHeight() != height)) {
					if (com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.isRecording()) {
						com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.trace(root, "predraw_resize",
								"oldMin=" + editor.getMinHeight() + " oldMax=" + editor.getMaxHeight() + " target=" + height);
					}
					editor.setHeight(height);
					return false; // Remeasure once before presenting/alignment, never draw stale geometry.
				}
				if (ownsKeyboardViewport(editor) && (!PostingImeMotion.hasMeasuredBounds(scroll, form, editorContainer, actionPanel)
						|| editor.getHeight() != height || editor.getMeasuredHeight() != height
						|| actionPanel.getParent() != form || actionPanel.getTop() != editorContainer.getBottom()
						|| actionPanel.getHeight() != keyboardPrimaryReserve() || form.getHeight() < actionPanel.getBottom())) {
					// Wait only for an actual geometry mismatch. A root/ancestor can keep
					// requesting layout while these local bounds are already correct.
					// In that case withholding alignment also suppresses native focus reveal,
					// leaving the primary action below the keyboard on every focus switch.
					com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.traceState(root, "align_wait",
							"reason=geometry_mismatch input=" + editor.getHeight() + " target=" + height
									+ " actionHeight=" + actionPanel.getHeight() + " reserve=" + keyboardPrimaryReserve());
					scroll.requestLayout();
					return false;
				}
			}
			revealKeyboardEditor = false;
			if (!closed && keyboardDocked && editorContainer != null
					&& editorContainer.getHeight() > 0 && editorContainer.getHeight() <= dockViewportHeight) {
				Rect bounds = new Rect(); editorContainer.getDrawingRect(bounds);
				scroll.offsetDescendantRectToMyCoords(editorContainer, bounds);
				// Align once after geometry/focus changes, never on every scroll or text edit.
				// Reserve the primary action too; attachments remain below it in the scroll range.
				int target = Math.max(0, bounds.bottom + keyboardPrimaryReserve() - scroll.getHeight() + scroll.getPaddingBottom());
				if (scroll instanceof PostingScrollView) ((PostingScrollView) scroll).alignEditorViewport(target);
				else scroll.scrollTo(scroll.getScrollX(), target);
			}
		}
		if (imeMotion != null) imeMotion.onPreDraw();
		syncAttachmentBadge();
		revealAttachmentGridAfterIme();
		revealPrimaryAfterCaptcha();
		return true;
	}

	private void syncAttachmentBadge() {
		if (attachButton == null || closed) return;
		attachButton.updateBadge(imeMotion != null && imeMotion.isTransitionRunning());
	}

	private void revealAttachmentGridAfterIme() {
		if (!revealAttachments || closed || keyboardActions || keyboardDocked) return;
		WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
		if (insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())) return;
		View container = root.findViewById(R.id.attachment_container);
		if (attachmentState.count == 0 || container == null) { cancelAttachmentReveal(); return; }
		if (!root.isAttachedToWindow() || !root.isShown() || !root.hasWindowFocus()) return;
		if (imeMotion != null && imeMotion.isTransitionRunning()
				|| !PostingImeMotion.hasMeasuredBounds(scroll, form, container)) {
			attachmentRevealFrames = 0; root.postInvalidateOnAnimation(); return;
		}
		Rect bounds = new Rect(); container.getDrawingRect(bounds);
		scroll.offsetDescendantRectToMyCoords(container, bounds);
		if (bounds.equals(lastAttachmentRevealBounds)) attachmentRevealFrames++;
		else attachmentRevealFrames = 0;
		lastAttachmentRevealBounds.set(bounds);
		if (attachmentRevealFrames < 2) { root.postInvalidateOnAnimation(); return; }
		cancelAttachmentReveal(); // Consume before scrolling; edits and later layouts cannot repeat it.
		revealAttachmentGrid(scroll, container);
	}

	static boolean revealAttachmentGrid(ScrollView scroll, View container) {
		View first = container;
		// The existing container owns one grid; its first card is in the first row.
		if (first instanceof ViewGroup && ((ViewGroup) first).getChildCount() > 0) {
			first = ((ViewGroup) first).getChildAt(0);
			if (first instanceof ViewGroup && ((ViewGroup) first).getChildCount() > 0) first = ((ViewGroup) first).getChildAt(0);
		}
		if (scroll.getHeight() <= 0 || first.getHeight() <= 0) return false;
		Rect bounds = new Rect(); first.getDrawingRect(bounds); scroll.offsetDescendantRectToMyCoords(first, bounds);
		int before = scroll.getScrollY(), top = before + scroll.getPaddingTop();
		int bottom = before + scroll.getHeight() - scroll.getPaddingBottom();
		if (bounds.top >= top && (bounds.bottom <= bottom || bounds.height() > bottom - top && bounds.top < bottom)) return false;
		int target = Math.max(0, bounds.top - scroll.getPaddingTop());
		if (target == before) return false;
		if (scroll instanceof PostingScrollView) ((PostingScrollView) scroll).alignEditorViewport(target);
		else { scroll.scrollTo(scroll.getScrollX(), target); scroll.smoothScrollBy(0, 0); }
		return scroll.getScrollY() != before;
	}

	/** One-shot modal return, after the IME/layout owner has committed its final pose. */
	private void revealPrimaryAfterCaptcha() {
		if (!revealPrimaryAfterCaptcha || closed || primarySlot == null) return;
		if (!root.hasWindowFocus() || !root.isShown() || captchaDialog != null || foregroundCaptchaVisible) return;
		if (imeMotion != null && imeMotion.isTransitionRunning()
				|| !PostingImeMotion.hasMeasuredBounds(scroll, form, editorContainer, actionPanel, primaryRow, primarySlot)) {
			primaryRevealFrames = 0; root.postInvalidateOnAnimation(); return;
		}
		Rect bounds = new Rect();
		// Use complete local bounds, not a clipped global rectangle: the button can be
		// fully outside the viewport, and unrelated ancestor requestLayout flags can persist.
		int[] location = new int[2]; primarySlot.getLocationInWindow(location);
		bounds.set(location[0], location[1], location[0] + primarySlot.getWidth(), location[1] + primarySlot.getHeight());
		if (scroll.getWidth() == primaryRevealWidth && scroll.getHeight() == primaryRevealHeight
				&& bounds.equals(lastPrimaryRevealBounds)) primaryRevealFrames++;
		else primaryRevealFrames = 0;
		primaryRevealWidth = scroll.getWidth(); primaryRevealHeight = scroll.getHeight(); lastPrimaryRevealBounds.set(bounds);
		if (primaryRevealFrames < 2) { root.postInvalidateOnAnimation(); return; }
		cancelPrimaryReveal(); // Consume before scrolling; later edits/frames cannot repeat this action.
		boolean changed = revealPrimaryAction(scroll, primarySlot, actionPanel.getPaddingBottom());
		com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.trace(root, "primary_reveal",
				"reason=captcha_return changed=" + changed);
	}

	/** Native viewport operation only; deliberately independent of focus, IME and editor sizing. */
	static boolean revealPrimaryAction(ScrollView scroll, View action, int bottomInset) {
		View parent = action;
		while (parent != null && parent != scroll) parent = parent.getParent() instanceof View ? (View) parent.getParent() : null;
		// A fixed footer outside the scroller is already independently visible.
		if (parent != scroll || scroll.getHeight() <= 0 || action.getHeight() <= 0) return false;
		Rect bounds = new Rect(); action.getDrawingRect(bounds); scroll.offsetDescendantRectToMyCoords(action, bounds);
		int before = scroll.getScrollY(), target = before;
		int top = before + scroll.getPaddingTop(), bottom = before + scroll.getHeight() - scroll.getPaddingBottom();
		if (bounds.bottom + Math.max(0, bottomInset) > bottom) {
			target = bounds.bottom + Math.max(0, bottomInset) - scroll.getHeight() + scroll.getPaddingBottom();
		} else if (bounds.top < top) target = bounds.top - scroll.getPaddingTop();
		target = Math.max(0, target);
		if (target == before) return false;
		if (scroll instanceof PostingScrollView) ((PostingScrollView) scroll).alignEditorViewport(target);
		else { scroll.scrollTo(scroll.getScrollX(), target); scroll.smoothScrollBy(0, 0); }
		return scroll.getScrollY() != before;
	}

	public void activateToolbar(ViewGroup view) {
		if (!(view instanceof Toolbar) || closed) return;
		if (toolbar == view) { styleToolbarTree(); return; }
		deactivateToolbar();
		toolbar = (Toolbar) view;
		toolbarBackground = toolbar.getBackground(); toolbarElevation = toolbar.getElevation();
		toolbarMinimumHeight = toolbar.getMinimumHeight();
		toolbarHeight = toolbar.getLayoutParams() != null ? toolbar.getLayoutParams().height : -2;
		toolbar.setMinimumHeight(dp(root, 64));
		toolbar.setBackground(new ColorDrawable(palette.background)); toolbar.setElevation(0);
		View container = toolbar.getParent() instanceof View ? (View) toolbar.getParent() : null;
		if (container != null && container.getId() == R.id.toolbar_layout) {
			toolbarContainer = container;
			toolbarContainerBackground = container.getBackground(); toolbarContainerElevation = container.getElevation();
			container.setBackground(new ColorDrawable(palette.background)); container.setElevation(0);
		}
		toolbar.getViewTreeObserver().addOnGlobalLayoutListener(toolbarListener);
		styleToolbarTree();
	}

	private void styleToolbarTree() {
		if (toolbar == null || closed) return;
		styleToolbarChildren(toolbar);
		if (toolbar.getLayoutParams() != null) {
			toolbarTextPaint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
					22, root.getResources().getDisplayMetrics()));
			android.graphics.Paint.FontMetrics metrics = toolbarTextPaint.getFontMetrics();
			int height = Math.max(dp(root, 64), (int) Math.ceil(metrics.bottom - metrics.top) + dp(root, 16));
			ViewGroup.LayoutParams params = toolbar.getLayoutParams();
			if (params.height != height) { params.height = height; toolbar.setLayoutParams(params); }
		}
		for (int i = 0; i < toolbar.getMenu().size(); i++) {
			MenuItem item = toolbar.getMenu().getItem(i);
			if (!menuIcons.containsKey(item) && item.getIcon() != null && item.getIcon().getConstantState() != null) {
				menuIcons.put(item, item.getIcon());
				Drawable icon = item.getIcon().getConstantState().newDrawable(root.getResources()).mutate();
				icon.setTint(palette.accent); item.setIcon(icon);
			}
		}
	}

	private void styleToolbarChildren(View view) {
		if (!toolbarRestore.containsKey(view)) {
			ColorStateList text = view instanceof TextView ? ((TextView) view).getTextColors() : null;
			ColorStateList image = view instanceof ImageView ? ((ImageView) view).getImageTintList() : null;
			ColorStateList compound = view instanceof TextView ? ((TextView) view).getCompoundDrawableTintList() : null;
			Drawable background = view.getBackground();
			Typeface typeface = view instanceof TextView ? ((TextView) view).getTypeface() : null;
			float textSize = view instanceof TextView ? ((TextView) view).getTextSize() : 0;
			toolbarRestore.put(view, () -> {
				if (view instanceof TextView) {
					((TextView) view).setTextColor(text); ((TextView) view).setCompoundDrawableTintList(compound);
					((TextView) view).setTypeface(typeface);
					((TextView) view).setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize);
				}
				if (view instanceof ImageView) ((ImageView) view).setImageTintList(image);
				if (view.getId() == R.id.menu_attach) view.setBackground(background);
			});
			if (view instanceof TextView) {
				((TextView) view).setTextColor(palette.text);
				((TextView) view).setCompoundDrawableTintList(ColorStateList.valueOf(palette.accent));
				TextView textView = (TextView) view;
				boolean title = toolbar.getTitle() != null && toolbar.getTitle().length() > 0
						&& toolbar.getTitle().toString().contentEquals(textView.getText());
				if (title) {
					ViewUtils.setTextSizeScaled(textView, 22);
					textView.setTypeface(Typeface.create(typeface, Typeface.NORMAL));
				}
			}
			if (view instanceof ImageView) ((ImageView) view).setImageTintList(ColorStateList.valueOf(palette.text));
			if (view.getId() == R.id.menu_attach) view.setBackground(new InsetDrawable(
					ripple(shape(14, palette.tonal, 0, 0), 14), dp(root, 4)));
		}
		if (view instanceof ViewGroup) {
			ViewGroup group = (ViewGroup) view;
			for (int i = 0; i < group.getChildCount(); i++) styleToolbarChildren(group.getChildAt(i));
		}
	}

	public void deactivateToolbar() {
		dismissFormattingMenu();
		primaryState.cancelRequest();
		if (captchaDialog != null) captchaDialog.dismiss();
		if (primaryMotion != null) primaryMotion.finish();
		if (toolbar == null) return;
		if (toolbar.getViewTreeObserver().isAlive()) toolbar.getViewTreeObserver().removeOnGlobalLayoutListener(toolbarListener);
		for (Runnable restore : toolbarRestore.values()) restore.run();
		for (Map.Entry<MenuItem, Drawable> entry : menuIcons.entrySet()) entry.getKey().setIcon(entry.getValue());
		toolbar.setBackground(toolbarBackground); toolbar.setElevation(toolbarElevation);
		toolbar.setMinimumHeight(toolbarMinimumHeight);
		if (toolbar.getLayoutParams() != null) {
			ViewGroup.LayoutParams params = toolbar.getLayoutParams();
			params.height = toolbarHeight; toolbar.setLayoutParams(params);
		}
		if (toolbarContainer != null) {
			toolbarContainer.setBackground(toolbarContainerBackground); toolbarContainer.setElevation(toolbarContainerElevation);
			toolbarContainer = null; toolbarContainerBackground = null;
		}
		toolbarRestore.clear(); menuIcons.clear(); toolbar = null; toolbarBackground = null;
	}

	public void close() {
		CaptchaDialogAppearance.unobserve(foregroundCaptchaListener);
		deactivateToolbar();
		closed = true;
		root.removeCallbacks(focusLayout);
		updateKeyboardViewport(false);
		cancelPrimaryReveal();
		cancelAttachmentReveal();
		root.removeOnAttachStateChangeListener(attachmentRevealLifetime);
		if (imeMotion != null) imeMotion.close();
		if (attachButton != null) attachButton.close();
		if (scroll instanceof PostingScrollView) {
			((PostingScrollView) scroll).setEditorViewportOwner(null);
			((PostingScrollView) scroll).setCancelEditorMotion(null);
			((PostingScrollView) scroll).setEditorMotionTouchHandler(null);
		}
		cancelEditorResize(); automaticEditorGeometry = null;
		primaryState.close(); primaryChanged = null;
		if (primaryMotion != null) primaryMotion.close();
		if (captchaRoot != null) captchaRoot.setTag(R.id.posting_form_owner, null);
		if (root.getViewTreeObserver().isAlive()) {
			root.getViewTreeObserver().removeOnGlobalLayoutListener(layoutListener);
			root.getViewTreeObserver().removeOnGlobalFocusChangeListener(focusListener);
			root.getViewTreeObserver().removeOnPreDrawListener(editorRevealListener);
			root.getViewTreeObserver().removeOnWindowFocusChangeListener(primaryRevealFocus);
		}
		if (root.getTag(R.id.posting_form_owner) == this) root.setTag(R.id.posting_form_owner, null);
		for (Field field : fields) field.input.setTag(R.id.posting_form_field, null);
		fields.clear(); commands.clear(); inlineCommands.clear(); checks.clear(); markupTags.clear();
		attachmentAction = null;
		spoilerCommand = null; captchaActionIcon = null;
	}
}

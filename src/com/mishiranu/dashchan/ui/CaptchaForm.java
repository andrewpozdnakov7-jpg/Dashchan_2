package com.mishiranu.dashchan.ui;

import com.mishiranu.dashchan.widget.ContentStateMotion;
import com.mishiranu.dashchan.widget.PostingFormAppearance;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import chan.content.ChanConfiguration;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.ReadCaptchaTask;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;

public class CaptchaForm implements View.OnClickListener, View.OnLongClickListener,
		TextView.OnEditorActionListener {
	public enum CaptchaViewType {LOADING, IMAGE, SKIP, SKIP_LOCK, ERROR}

	public static void styleRefreshButton(Button button) {
		Context context = button.getContext();
		Drawable icon = ResourceUtils.getDrawable(context, R.attr.iconActionRefresh, 0);
		if (icon == null) icon = ResourceUtils.getDrawable(context, R.drawable.ic_refresh);
		float density = ResourceUtils.obtainDensity(button);
		int size = Math.round(24f * density);
		icon = icon.mutate();
		icon.setTintList(button.getTextColors());
		icon.setBounds(0, 0, size, size);
		button.setText("");
		button.setCompoundDrawablesRelative(icon, null, null, null);
		button.setCompoundDrawablePadding(0);
		int padding = Math.round(12f * density);
		button.setPaddingRelative(padding, 0, padding, 0);
		int touchSize = Math.round(48f * density);
		button.setMinWidth(touchSize);
		button.setMinimumWidth(touchSize);
		button.setMinHeight(touchSize);
		button.setMinimumHeight(touchSize);
		button.getLayoutParams().width = touchSize;
		button.requestLayout();
		button.setContentDescription(context.getText(R.string.refresh_captcha));
		button.setTooltipText(context.getText(R.string.refresh_captcha));
	}

	private final Callback callback;
	private final boolean hideInput;
	private final boolean applyHeight;
	private final View blockParentView;
	private final View blockView;
	private final View skipBlockView;
	private final TextView skipTextView;
	private final View loadingView;
	private final ImageView imageView;
	private final View inputParentView;
	private final EditText inputView;
	private final View cancelView;
	private final ImageButton refreshView;

	private ChanConfiguration.Captcha.Input captchaInput;
	private CaptchaViewType presentedCaptchaType;
	private ReadCaptchaTask.CaptchaState presentedCaptchaState;
	private boolean answerSaved;
	private boolean restoringInput;
	private boolean presentationRestoring;

	public interface Callback {
		void onRefreshCaptcha(boolean forceRefresh);
		void onConfirmCaptcha();
	}

	public CaptchaForm(Callback callback, boolean hideInput, boolean applyHeight,
			View container, View inputParentView, EditText inputView, ChanConfiguration.Captcha captcha) {
		this(callback, hideInput, applyHeight, true, container, inputParentView, inputView, captcha);
	}

	public CaptchaForm(Callback callback, boolean hideInput, boolean applyHeight, boolean inlineRefresh,
			View container, View inputParentView, EditText inputView, ChanConfiguration.Captcha captcha) {
		this.callback = callback;
		this.hideInput = hideInput;
		this.applyHeight = applyHeight;
		blockParentView = container.findViewById(R.id.captcha_block_parent);
		blockView = container.findViewById(R.id.captcha_block);
		imageView = container.findViewById(R.id.captcha_image);
		loadingView = container.findViewById(R.id.captcha_loading);
		skipBlockView = container.findViewById(R.id.captcha_skip_block);
		skipTextView = container.findViewById(R.id.captcha_skip_text);
		this.inputParentView = inputParentView;
		this.inputView = inputView;
		if (inlineRefresh) {
			Context context = blockView.getContext();
			refreshView = new ImageButton(context);
			refreshView.setBackgroundResource(ResourceUtils.getResourceId(context,
					android.R.attr.selectableItemBackgroundBorderless, 0));
			refreshView.setImageResource(R.drawable.ic_refresh);
			refreshView.setImageTintList(ResourceUtils.getColorStateList(context, android.R.attr.textColorPrimary));
			refreshView.setContentDescription(context.getText(R.string.refresh_captcha));
			refreshView.setOnClickListener(this);
			refreshView.setVisibility(View.GONE);
			int size = Math.round(48f * ResourceUtils.obtainDensity(refreshView));
			((FrameLayout) blockView).addView(refreshView, new FrameLayout.LayoutParams(size, size,
					Gravity.END | Gravity.CENTER_VERTICAL));
		} else {
			refreshView = null;
		}
		if (hideInput) {
			inputView.setVisibility(View.GONE);
		}
		ImageView cancelView = container.findViewById(R.id.captcha_cancel);
		this.cancelView = cancelView;
		cancelView.setImageTintList(ResourceUtils.getColorStateList(cancelView.getContext(),
				android.R.attr.textColorPrimary));
		skipTextView.setAllCaps(true);
		skipTextView.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
		ViewUtils.setTextSizeScaled(skipTextView, 12);
		updateCaptchaHeight(false);
		captchaInput = captcha.input;
		if (captchaInput == null) {
			captchaInput = ChanConfiguration.Captcha.Input.ALL;
		}
		updateCaptchaInput(captchaInput);
		inputView.setFilters(new InputFilter[] {new InputFilter.LengthFilter(50)});
		inputView.setOnEditorActionListener(this);
		cancelView.setOnClickListener(this);
		blockParentView.setOnClickListener(this);
		blockParentView.setOnLongClickListener(this);
		if (inputParentView != null) {
			inputParentView.setOnClickListener(this);
		}
		if (PostingFormAppearance.isEnabled()) inputView.addTextChangedListener(new android.text.TextWatcher() {
			@Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
			@Override public void onTextChanged(CharSequence s, int start, int before, int count) { publishPresentation(); }
			@Override public void afterTextChanged(android.text.Editable s) {}
		});
	}

	/** Presentation metadata only. Do not infer successful verification from the painted button. */
	public void setPresentationRestoring(boolean restoring) { presentationRestoring = restoring; }
	public void publishCurrentPresentation() { publishPresentation(); }
	private void publishPresentation() {
		boolean entered = presentedCaptchaType == CaptchaViewType.IMAGE && inputView.length() > 0;
		PostingFormAppearance.captchaStateChanged(blockParentView, presentedCaptchaType, presentedCaptchaState,
				answerSaved || entered, restoringInput || presentationRestoring);
	}

	private void updateCaptchaInput(ChanConfiguration.Captcha.Input input) {
		switch (input) {
			case ALL: {
				inputView.setInputType(InputType.TYPE_CLASS_TEXT);
				break;
			}
			case LATIN: {
				inputView.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
				break;
			}
			case NUMERIC: {
				inputView.setInputType(InputType.TYPE_CLASS_NUMBER);
				break;
			}
		}
	}

	private void updateCaptchaHeight(boolean large) {
		if (applyHeight) {
			float density = ResourceUtils.obtainDensity(inputView);
			int height = (int) ((Preferences.isHugeCaptcha() || large ? 96f : 48f) * density);
			ViewGroup.LayoutParams layoutParams = blockView.getLayoutParams();
			if (height != layoutParams.height) {
				layoutParams.height = height;
				blockView.requestLayout();
			}
		}
	}

	@Override
	public void onClick(View v) {
		if (v == cancelView || v == refreshView) {
			callback.onRefreshCaptcha(true);
		} else if (v == blockParentView && v.isClickable()) {
			callback.onRefreshCaptcha(false);
		} else if (inputParentView != null && v == inputParentView) {
			inputView.requestFocus();
			InputMethodManager inputMethodManager = (InputMethodManager) v.getContext()
					.getSystemService(Context.INPUT_METHOD_SERVICE);
			if (inputMethodManager != null) {
				inputMethodManager.showSoftInput(inputView, 0);
			}
		}
	}

	@Override
	public boolean onLongClick(View v) {
		if (v == blockParentView) {
			callback.onRefreshCaptcha(true);
			return true;
		}
		return false;
	}

	@Override
	public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
		callback.onConfirmCaptcha();
		return true;
	}

	public void showCaptcha(ReadCaptchaTask.CaptchaState captchaState, ChanConfiguration.Captcha.Input input,
			Bitmap image, boolean large, boolean invertColors) {
		showCaptcha(captchaState, input, image, large, invertColors, false);
	}
	public void showCaptcha(ReadCaptchaTask.CaptchaState captchaState, ChanConfiguration.Captcha.Input input,
			Bitmap image, boolean large, boolean invertColors, boolean answerSaved) {
		this.answerSaved = answerSaved;
		presentedCaptchaState = captchaState;
		switch (captchaState) {
			case CAPTCHA: {
				imageView.setImageBitmap(image);
				imageView.setColorFilter(invertColors ? GraphicsUtils.INVERT_FILTER : null);
				switchToCaptchaView(CaptchaViewType.IMAGE, input, large);
				break;
			}
			case NEED_LOAD:
			case MAY_LOAD: {
				skipTextView.setText(R.string.load_captcha);
				cancelView.setVisibility(View.GONE);
				switchToCaptchaView(CaptchaViewType.SKIP, null, false);
				break;
			}
			case SKIP: {
				skipTextView.setText(R.string.captcha_is_not_required);
				cancelView.setVisibility(View.VISIBLE);
				switchToCaptchaView(CaptchaViewType.SKIP_LOCK, null, false);
				break;
			}
			case PASS: {
				skipTextView.setText(R.string.captcha_pass);
				cancelView.setVisibility(View.VISIBLE);
				switchToCaptchaView(CaptchaViewType.SKIP, null, false);
				break;
			}
		}
	}

	public void showError() {
		answerSaved = false;
		imageView.setImageResource(android.R.color.transparent);
		skipTextView.setText(R.string.load_captcha);
		cancelView.setVisibility(View.GONE);
		switchToCaptchaView(CaptchaViewType.ERROR, null, false);
	}

	public void showLoading() {
		answerSaved = false;
		switchToCaptchaView(CaptchaViewType.LOADING, null, false);
		inputView.setText(null);
	}

	private void setInputEnabled(boolean enabled, boolean switchVisibility) {
		inputView.setEnabled(enabled);
		if (hideInput && switchVisibility) {
			inputView.setVisibility(enabled ? View.VISIBLE : View.GONE);
		}
	}

	private void switchToCaptchaView(CaptchaViewType captchaViewType,
			ChanConfiguration.Captcha.Input input, boolean large) {
		boolean changed = presentedCaptchaType != captchaViewType;
		ContentStateMotion.finish(loadingView); ContentStateMotion.finish(imageView); ContentStateMotion.finish(skipBlockView);
		switch (captchaViewType) {
			case LOADING: {
				blockParentView.setClickable(true);
				blockView.setVisibility(View.VISIBLE);
				imageView.setVisibility(View.GONE);
				imageView.setImageResource(android.R.color.transparent);
				loadingView.setVisibility(View.VISIBLE);
				skipBlockView.setVisibility(View.GONE);
				setInputEnabled(false, false);
				updateCaptchaHeight(false);
				break;
			}
			case ERROR: {
				blockParentView.setClickable(true);
				blockView.setVisibility(View.VISIBLE);
				imageView.setVisibility(View.VISIBLE);
				loadingView.setVisibility(View.GONE);
				skipBlockView.setVisibility(View.VISIBLE);
				setInputEnabled(false, false);
				updateCaptchaHeight(false);
				break;
			}
			case IMAGE: {
				blockParentView.setClickable(true);
				blockView.setVisibility(View.VISIBLE);
				imageView.setVisibility(View.VISIBLE);
				loadingView.setVisibility(View.GONE);
				skipBlockView.setVisibility(View.GONE);
				setInputEnabled(true, true);
				updateCaptchaInput(input != null ? input : captchaInput);
				updateCaptchaHeight(large);
				break;
			}
			case SKIP:
			case SKIP_LOCK: {
				blockParentView.setClickable(captchaViewType != CaptchaViewType.SKIP_LOCK);
				blockView.setVisibility(View.INVISIBLE);
				imageView.setVisibility(View.VISIBLE);
				imageView.setImageResource(android.R.color.transparent);
				loadingView.setVisibility(View.GONE);
				skipBlockView.setVisibility(View.VISIBLE);
				setInputEnabled(false, true);
				updateCaptchaHeight(false);
				break;
			}
		}
		if (changed && refreshView != null) {
			boolean showRefresh = captchaViewType == CaptchaViewType.IMAGE;
			refreshView.setVisibility(showRefresh ? View.VISIBLE : View.GONE);
			ViewUtils.setNewMarginRelative(imageView, null, null,
					showRefresh ? refreshView.getLayoutParams().width : 0, null);
		}
		presentedCaptchaType = captchaViewType;
		publishPresentation();
		if (changed) ContentStateMotion.reveal(captchaViewType == CaptchaViewType.LOADING ? loadingView
				: captchaViewType == CaptchaViewType.IMAGE ? imageView : skipBlockView);
	}

	public void setText(String text) {
		restoringInput = true;
		try { inputView.setText(text); publishPresentation(); } finally { restoringInput = false; }
	}

	public String getInput() {
		return inputView.getText().toString();
	}
}

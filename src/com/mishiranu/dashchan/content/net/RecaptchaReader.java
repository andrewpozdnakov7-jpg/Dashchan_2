package com.mishiranu.dashchan.content.net;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.ui.ForegroundManager;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.IOUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.util.WebViewUtils;
import com.mishiranu.dashchan.widget.ScaledWebView;
import java.util.Arrays;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;

public class RecaptchaReader {
	public enum Widget {RECAPTCHA, HCAPTCHA, MTCAPTCHA}

	private static final float EXTRA_SCALE_FOR_SYSTEM_PADDING = 0.8f;

	private static final RecaptchaReader INSTANCE = new RecaptchaReader();

	public static RecaptchaReader getInstance() {
		return INSTANCE;
	}

	private RecaptchaReader() {}

	private final Object accessLock = new Object();

	public static class ChallengeExtra {
		private interface ForegroundSolver {
			String solve(HttpHolder holder, ChallengeExtra challengeExtra)
					throws CancelException, HttpException, InterruptedException;
		}

		private final ForegroundSolver solver;
		public final String response;
		private WebViewHolder holder;

		public ChallengeExtra(ForegroundSolver solver, String response, WebViewHolder holder) {
			this.solver = solver;
			this.response = response;
			this.holder = holder;
		}

		public String getResponse(HttpHolder holder) throws CancelException, HttpException, InterruptedException {
			if (response != null) {
				return response;
			} else {
				return solver.solve(holder, this);
			}
		}

		public void cleanup() {
			if (holder != null) {
				ConcurrentUtils.HANDLER.post(() -> {
					if (holder != null) {
						holder.destroy();
						holder = null;
					}
				});
			}
		}
	}

	public ChallengeExtra getChallenge2(String apiKey, boolean invisible, String referer,
			boolean solveInBackground) throws CancelException, HttpException {
		String refererFinal = referer != null ? referer : "https://www.google.com/";
		ChallengeExtra.ForegroundSolver solver = (newHolder, challengeExtra) -> {
			synchronized (accessLock) {
				String response = ForegroundManager.getInstance()
						.requireUserRecaptchaV2(refererFinal, apiKey, invisible, Widget.RECAPTCHA, challengeExtra);
				if (response == null) {
					throw new CancelException();
				}
				return response;
			}
		};
		synchronized (accessLock) {
			if (solveInBackground) {
				return new BackgroundSolver(solver, refererFinal, apiKey, invisible, Widget.RECAPTCHA).await();
			} else {
				return new ChallengeExtra(solver, null, null);
			}
		}
	}

	public ChallengeExtra getChallengeHcaptcha(String apiKey, String referer,
			boolean solveInBackground) throws CancelException, HttpException {
		String refererFinal = referer != null ? referer : "https://www.hcaptcha.com/";
		ChallengeExtra.ForegroundSolver solver = (holder, challengeExtra) -> {
			synchronized (accessLock) {
				String response = ForegroundManager.getInstance()
						.requireUserRecaptchaV2(refererFinal, apiKey, false, Widget.HCAPTCHA, challengeExtra);
				if (response == null) {
					throw new CancelException();
				}
				return response;
			}
		};
		synchronized (accessLock) {
			if (solveInBackground) {
				return new BackgroundSolver(solver, refererFinal, apiKey, false, Widget.HCAPTCHA).await();
			} else {
				return new ChallengeExtra(solver, null, null);
			}
		}
	}

	public ChallengeExtra getChallengeMtcaptcha(String siteKey, String referer) throws HttpException {
		if (siteKey == null || !siteKey.matches("MTPublic-[A-Za-z0-9_-]+")
				|| referer == null || !"https".equals(Uri.parse(referer).getScheme())) {
			throw new HttpException(ErrorItem.Type.INVALID_RESPONSE, false, false);
		}
		return new ChallengeExtra((holder, challengeExtra) -> {
			synchronized (accessLock) {
				String response = ForegroundManager.getInstance()
						.requireUserRecaptchaV2(referer, siteKey, false, Widget.MTCAPTCHA, challengeExtra);
				if (response == null) throw new CancelException();
				return response;
			}
		}, null, null);
	}

	public static class CancelException extends Exception {
		public CancelException() {}
	}

	private static class WebViewHolder {
		public static class Arguments {
			public final String referer;
			public final String apiKey;
			public final boolean invisible;
			public final Widget widget;

			public Arguments(String referer, String apiKey, boolean invisible, Widget widget) {
				this.referer = referer;
				this.apiKey = apiKey;
				this.invisible = invisible;
				this.widget = widget;
			}
		}

		public interface ArgumentsProvider {
			Arguments create();
		}

		public interface Callback {
			void onLoad();
			void onCancel();
			void onResponse(String response);
			void onError(HttpException exception);
		}

		private ScaledWebView webView;
		private boolean mtcaptcha;

		private float scale = 1f;
		private float extraScale = 1f;
		public int lastWidthUnscaled = 0;
		public int lastHeightUnscaled = 0;

		private WebViewHolder.Callback callback;
		private boolean loaded = false;
		private boolean cancel = false;
		private String response;
		private HttpException exception;

		private void destroy() {
			if (webView != null) {
				webView.destroy();
				webView = null;
			}
		}

		@SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
		private WebView obtainWebView(Context context,
				ViewGroup newParent, int index, ArgumentsProvider argumentsProvider) {
			int dialogPaddingDp = 16;
			int screenWidthDp = ViewUtils.getWindowContentWidthDp(context) - 2 * dialogPaddingDp;
			int screenHeightDp = ViewUtils.getWindowContentHeightDp(context) - 2 * dialogPaddingDp;
			context = context.getApplicationContext();
			int widthUnscaled = 300;
			int maxHeightUnscaled = 580;
			int minHeightUnscaled = 250;
			float density = ResourceUtils.obtainDensity(context);
			float minScaleMultiplier = Float.MAX_VALUE;
			for (float size : Arrays.asList(screenWidthDp, screenHeightDp)) {
				for (float max : Arrays.asList(widthUnscaled, maxHeightUnscaled)) {
					minScaleMultiplier = Math.min(minScaleMultiplier, size / max);
				}
			}
			float scaleMultiplier = Math.min((float) screenWidthDp / widthUnscaled,
					(float) screenHeightDp / maxHeightUnscaled);
			float minScale = density * minScaleMultiplier;
			float scale = density * scaleMultiplier;

			boolean load = false;
			if (webView == null) {
				load = true;
				webView = new ScaledWebView(context, minScale, EXTRA_SCALE_FOR_SYSTEM_PADDING);
				WebSettings settings = webView.getSettings();
				WebViewUtils.configureCommonSettings(settings);
				settings.setJavaScriptEnabled(true);
				settings.setBuiltInZoomControls(false);
				webView.setHorizontalScrollBarEnabled(false);
				webView.setVerticalScrollBarEnabled(false);
				webView.setWebViewClient(client);
			}
			this.scale = scale;
			webView.setScale(getTotalScale());
			if (webView.getParent() != null) {
				((ViewGroup) webView.getParent()).removeView(webView);
			}

			int defaultWidth = (int) ((lastWidthUnscaled > 0
					? lastWidthUnscaled : widthUnscaled) * getTotalScale());
			int defaultHeight = (int) ((lastHeightUnscaled > 0
					? lastHeightUnscaled : minHeightUnscaled) * getTotalScale());
			webView.setLayoutParams(new FrameLayout.LayoutParams(defaultWidth, defaultHeight));
			if (newParent == null) {
				layout(webView);
			} else {
				newParent.addView(webView, index);
			}

			if (load) {
				Arguments arguments = argumentsProvider.create();
				mtcaptcha = arguments.widget == Widget.MTCAPTCHA;
				String data;
				if (mtcaptcha) {
					Uri uri = Uri.parse(arguments.referer);
					if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
							|| uri.getHost() == null) {
						javascriptInterface.onError();
						return webView;
					}
					CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
					WebViewCompat.addWebMessageListener(webView, "MtcaptchaResult",
							Set.of("https://" + uri.getEncodedAuthority()), (view, message, sourceOrigin,
									isMainFrame, replyProxy) -> {
								if (view == webView && isMainFrame) onMtcaptchaMessage(message.getData());
							});
					data = IOUtils.readRawResourceString(webView.getResources(), R.raw.web_mtcaptcha)
							.replace("__REPLACE_API_KEY__", arguments.apiKey);
				} else {
					webView.addJavascriptInterface(javascriptInterface, "jsi");
					webView.setWebChromeClient(new WebChromeClient() {
						@Override
						public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
							Log.d("RecaptchaReader", "Console message: " + consoleMessage.lineNumber() + " "
									+ consoleMessage.sourceId() + " " + consoleMessage.message());
							return super.onConsoleMessage(consoleMessage);
						}
					});
					data = IOUtils.readRawResourceString(webView.getResources(), R.raw.web_recaptcha_v2)
							.replace("__REPLACE_API_KEY__", arguments.apiKey)
							.replace("__REPLACE_INVISIBLE__", arguments.invisible ? "true" : "false")
							.replace("__REPLACE_HCAPTCHA__", arguments.widget == Widget.HCAPTCHA ? "true" : "false");
				}
				webView.loadDataWithBaseURL(arguments.referer, data, "text/html", "UTF-8", null);
			}
			return webView;
		}

		private static void layout(WebView webView) {
			ViewGroup.LayoutParams layoutParams = webView.getLayoutParams();
			webView.measure(View.MeasureSpec.makeMeasureSpec(layoutParams.width, View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(layoutParams.height, View.MeasureSpec.EXACTLY));
			webView.layout(0, 0, webView.getMeasuredWidth(), webView.getMeasuredHeight());
		}

		private float getTotalScale() {
			return scale * extraScale;
		}

		private void setCallback(WebViewHolder.Callback callback) {
			this.callback = callback;
			if (callback != null) {
				boolean cancel = this.cancel;
				String response = this.response;
				HttpException exception = this.exception;
				this.cancel = false;
				this.response = null;
				this.exception = null;
				if (cancel) {
					callback.onCancel();
				} else if (response != null) {
					callback.onResponse(response);
				} else if (exception != null) {
					callback.onError(exception);
				}
			}
		}

		private void onMtcaptchaMessage(String data) {
			if (data == null || data.length() > 4096) return;
			try {
				JSONObject message = new JSONObject(data);
				switch (message.optString("type")) {
					case "size": {
						int width = message.optInt("width"), height = message.optInt("height");
						if (width > 0 && width <= 1000 && height > 0 && height <= 1200) {
							javascriptInterface.onSizeChanged(width, height);
						}
						break;
					}
					case "verified": javascriptInterface.onResponse(message.optString("token")); break;
					case "error": javascriptInterface.onError(); break;
				}
			} catch (JSONException ignored) {}
		}

		private final JavascriptBridge javascriptInterface = new JavascriptBridge();

		private final class JavascriptBridge {
			@JavascriptInterface
			public void onResponse(String response) {
				ConcurrentUtils.HANDLER.post(() -> {
					if (webView != null) {
						HttpException exception = !StringUtils.isEmpty(response) ? null :
								new HttpException(ErrorItem.Type.INVALID_RESPONSE, false, false);
						if (callback != null) {
							if (exception != null) {
								callback.onError(exception);
							} else {
								callback.onResponse(response);
							}
						} else {
							WebViewHolder.this.response = StringUtils.nullIfEmpty(response);
							if (exception != null) {
								WebViewHolder.this.exception = exception;
							}
						}
					}
				});
			}

			@JavascriptInterface
			public void onError() {
				ConcurrentUtils.HANDLER.post(() -> {
					if (webView != null) {
						HttpException exception = new HttpException(ErrorItem.Type.UNKNOWN, false, false);
						if (callback != null) {
							callback.onError(exception);
						} else {
							WebViewHolder.this.exception = exception;
						}
					}
				});
			}

			@JavascriptInterface
			public void onSizeChanged(int width, int height) {
				ConcurrentUtils.HANDLER.post(() -> {
					if (webView != null) {
						boolean hasContent = width > 0 && height > 0;
						if (hasContent) {
							boolean wasLoaded = loaded;
							loaded = true;
							if (!wasLoaded && callback != null) {
								callback.onLoad();
							}
							lastWidthUnscaled = width;
							lastHeightUnscaled = height;
							extraScale = Math.min(1f, 300f / width);
							int newWidth = (int) (getTotalScale() * width);
							int newHeight = (int) (getTotalScale() * height);
							webView.setScale(getTotalScale());
							ViewGroup.LayoutParams layoutParams = webView.getLayoutParams();
							if (layoutParams.width != newWidth || layoutParams.height != newHeight) {
								layoutParams.width = newWidth;
								layoutParams.height = newHeight;
								if (webView.getParent() != null) {
									webView.requestLayout();
								} else {
									layout(webView);
								}
							}
						} else if ((lastWidthUnscaled > 0 && lastHeightUnscaled > 0) && !hasContent) {
							if (callback != null) {
								callback.onCancel();
							} else {
								cancel = true;
							}
						}
					}
				});
			}
		}

		private final WebViewClient client = new WebViewClient() {
			@Override
			public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
				boolean current = webView == view;
				if (current) webView = null;
				WebViewUtils.destroyAfterRendererGone(view, detail, "captcha");
				if (current) {
					loaded = false;
					cancel = false;
					response = null;
					HttpException failure = new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
					if (callback != null) callback.onError(failure);
					else exception = failure;
				}
				return true;
			}
			@Override
			public void onScaleChanged(WebView view, float oldScale, float newScale) {
				if (webView != null) {
					webView.notifyClientScaleChanged(newScale);
				}
			}

			@Override
			public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
				if (mtcaptcha && !request.isForMainFrame()) {
					Uri url = request.getUrl();
					String host = url.getHost();
					if ("https".equals(url.getScheme()) && host != null
							&& (host.equals("mtcaptcha.com") || host.endsWith(".mtcaptcha.com"))) return false;
				}
				return true;
			}

			@Override
			public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
				com.mishiranu.dashchan.util.NetworkActivityDiagnostics.webResource("captcha_webview", request);
				return handleInterceptRequest(request.getUrl());
			}

			private WebResourceResponse handleInterceptRequest(Uri uri) {
				if ("favicon.ico".equals(uri.getLastPathSegment())) {
					return new WebResourceResponse("text/plain", "ISO-8859-1", null);
				} else {
					return null;
				}
			}

			@Override
			public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
				super.onReceivedError(view, request, error);

				if (request == null || request.isForMainFrame()) {
					if (mtcaptcha) {
						javascriptInterface.onError();
						return;
					}
					handleReceivedError(request != null ? request.getUrl().toString() : null);
				}
			}

			private void handleReceivedError(String failingUrl) {
				if (failingUrl != null) {
					Uri uri = Uri.parse(failingUrl);
					if ("google.com".equals(uri.getHost()) || "www.google.com".equals(uri.getHost())) {
						ConcurrentUtils.HANDLER.post(() -> {
							if (webView != null) {
								HttpException exception = new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
								if (callback != null) {
									callback.onError(exception);
								} else {
									WebViewHolder.this.exception = exception;
								}
							}
						});
					}
				}
			}
		};
	}

	private static class BackgroundSolver implements WebViewHolder.Callback {
		private final ChallengeExtra.ForegroundSolver solver;
		private final WebViewHolder holder;

		private ChallengeExtra challengeExtra;
		private boolean error;
		private boolean cancel;

		private BackgroundSolver(ChallengeExtra.ForegroundSolver solver,
				String referer, String apiKey, boolean invisible, Widget widget) {
			this.solver = solver;
			holder = ConcurrentUtils.mainGet(() -> {
				WebViewHolder holder = new WebViewHolder();
				holder.obtainWebView(MainApplication.getInstance(), null, 0, () -> new WebViewHolder
						.Arguments(referer, apiKey, invisible, widget));
				holder.callback = BackgroundSolver.this;
				return holder;
			});
		}

		@Override
		public void onLoad() {
			synchronized (this) {
				challengeExtra = new ChallengeExtra(solver, null, holder);
				notifyAll();
			}
		}

		@Override
		public void onCancel() {
			synchronized (this) {
				cancel = true;
				notifyAll();
			}
		}

		@Override
		public void onResponse(String response) {
			synchronized (this) {
				holder.destroy();
				challengeExtra = new ChallengeExtra(solver, response, null);
				notifyAll();
			}
		}

		@Override
		public void onError(HttpException exception) {
			synchronized (this) {
				error = true;
				notifyAll();
			}
		}

		public ChallengeExtra await() throws CancelException, HttpException {
			synchronized (this) {
				while (challengeExtra == null && !error && !cancel) {
					try {
						wait();
					} catch (InterruptedException e) {
						ConcurrentUtils.HANDLER.post(holder::destroy);
						Thread.currentThread().interrupt();
						throw new CancelException();
					}
				}
				if (error) {
					throw new HttpException(ErrorItem.Type.UNKNOWN, false, false);
				}
				if (cancel) {
					throw new CancelException();
				}
				return challengeExtra;
			}
		}
	}

	public static class WebViewViewModel extends ViewModel {
		private WebViewHolder holder;
		private boolean clicked = false;
		private Runnable destroyCallback;
		private boolean published = false;

		public void initHolder(WebViewHolder holder) {
			this.holder = holder != null ? holder : new WebViewHolder();
		}

		@Override
		protected void onCleared() {
			if (holder != null) holder.destroy();
			if (destroyCallback != null) {
				destroyCallback.run();
			}
		}
	}

	public static abstract class V2Dialog extends DialogFragment {
		private static final String EXTRA_REFERER = "referer";
		private static final String EXTRA_API_KEY = "apiKey";
		private static final String EXTRA_INVISIBLE = "invisible";
		private static final String EXTRA_WIDGET = "widget";

		public V2Dialog() {}

		public V2Dialog(String referer, String apiKey, boolean invisible, Widget widget,
				ChallengeExtra challengeExtra) {
			Bundle args = new Bundle();
			args.putString(EXTRA_REFERER, referer);
			args.putString(EXTRA_API_KEY, apiKey);
			args.putBoolean(EXTRA_INVISIBLE, invisible);
			args.putString(EXTRA_WIDGET, widget.name());
			setArguments(args);
			this.challengeExtra = challengeExtra;
		}

		private WebViewViewModel webView;
		private ChallengeExtra challengeExtra;
		private ProgressBar progress;

		private boolean started = false;
		private boolean shown = false;
		private boolean lostChallenge;

		private final WebViewHolder.Callback callback = new WebViewHolder.Callback() {
			@Override
			public void onLoad() {
				if (progress != null) progress.setVisibility(View.GONE);
				showDialog();
				performClick();
			}

			@Override
			public void onCancel() {
				dismiss();
				publishResponseInternal(null, null);
			}

			@Override
			public void onResponse(String response) {
				dismiss();
				publishResponseInternal(response, null);
			}

			@Override
			public void onError(HttpException exception) {
				dismiss();
				publishResponseInternal(null, exception);
			}
		};

		@NonNull
		@Override
		public Dialog onCreateDialog(Bundle savedInstanceState) {
			webView = new ViewModelProvider(this).get(WebViewViewModel.class);
			if (webView.holder == null) {
				// A challenge belongs to a live waiting request. After process death there
				// is no request to resume; do not create a new WebView or replay the captcha.
				if (challengeExtra == null) {
					lostChallenge = true;
					webView = null;
					com.mishiranu.dashchan.ui.UiLifecycleDiagnostics.event(this, "captcha_request_lost");
					return new com.mishiranu.dashchan.content.security.SecureDialog(requireContext());
				}
				webView.initHolder(challengeExtra.holder);
				if (challengeExtra != null) {
					challengeExtra.holder = null;
					challengeExtra = null;
				}
			}

			Dialog dialog = new com.mishiranu.dashchan.content.security.SecureDialog(requireActivity());
			dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
			FrameLayout layout = new FrameLayout(dialog.getContext());
			dialog.setContentView(layout, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));
			if (webView.holder.loaded) {
				showDialog();
				performClick();
			}

			Widget widget = getWidget();
			webView.destroyCallback = this::publishDestroyInternal;
			webView.holder.obtainWebView(requireContext().getApplicationContext(), layout, 0, () -> new WebViewHolder
					.Arguments(requireArguments().getString(EXTRA_REFERER), requireArguments().getString(EXTRA_API_KEY),
					requireArguments().getBoolean(EXTRA_INVISIBLE), widget));
			if (widget == Widget.MTCAPTCHA && !webView.holder.loaded) {
				progress = new ProgressBar(dialog.getContext());
				layout.addView(progress, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
						ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
				showDialog();
			}
			return dialog;
		}

		private Widget getWidget() {
			return Widget.valueOf(requireArguments().getString(EXTRA_WIDGET, Widget.RECAPTCHA.name()));
		}

		@Override
		public void onStart() {
			super.onStart();
			if (lostChallenge) {
				// Ephemeral UI only: there is no pending operation/state left to save.
				dismissAllowingStateLoss();
				return;
			}

			started = true;
			Dialog dialog = getDialog();
			if (dialog != null && !shown) {
				dialog.hide();
			}
		}

		@Override
		public void onResume() {
			super.onResume();

			if (webView != null) {
				webView.holder.setCallback(callback);
				if (webView != null && webView.holder.loaded) {
					if (progress != null) progress.setVisibility(View.GONE);
					if (!shown) {
						showDialog();
						performClick();
					}
				}
			}
		}

		@Override
		public void onPause() {
			super.onPause();

			if (webView != null) {
				webView.holder.setCallback(null);
			}
		}

		@Override
		public void onStop() {
			super.onStop();
			started = false;
		}

		@Override
		public void onDestroyView() {
			progress = null;
			super.onDestroyView();
		}

		private void showDialog() {
			if (!shown) {
				shown = true;
				if (started) {
					getDialog().show();
				}
			}
		}

		private void performClick() {
			if (getWidget() == Widget.MTCAPTCHA) return;
			if (!webView.clicked) {
				webView.clicked = true;
				if (!requireArguments().getBoolean(EXTRA_INVISIBLE)) {
					ConcurrentUtils.HANDLER.postDelayed(() -> {
						if (started && webView != null && webView.holder != null
								&& webView.holder.webView != null) {
							int x = (int) (webView.holder.getTotalScale() * (Math.random() * 100 + 10));
							int y = (int) (webView.holder.getTotalScale() * (Math.random() * 30 + 20));
							MotionEvent motionEvent;
							motionEvent = MotionEvent.obtain(0, SystemClock.uptimeMillis(),
									MotionEvent.ACTION_DOWN, x, y, 0);
							webView.holder.webView.onTouchEvent(motionEvent);
							motionEvent.recycle();
							motionEvent = MotionEvent.obtain(0, SystemClock.uptimeMillis(),
									MotionEvent.ACTION_UP, x, y, 0);
							webView.holder.webView.onTouchEvent(motionEvent);
							motionEvent.recycle();
						}
					}, 500);
				}
			}
		}

		@Override
		public void onCancel(@NonNull DialogInterface dialog) {
			super.onCancel(dialog);
			publishResponseInternal(null, null);
		}

		private void publishResponseInternal(String response, HttpException exception) {
			if (webView != null && !webView.published) {
				webView.published = true;
				webView.holder.setCallback(null);
				webView = null;
				publishResult(response, exception);
			}
		}

		private void publishDestroyInternal() {
			if (webView != null && !webView.published) {
				webView.published = true;
				publishResult(null, null);
			}
		}

		public abstract void publishResult(String response, HttpException exception);
	}
}

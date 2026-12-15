package com.mishiranu.dashchan.ui.posting;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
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
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.fourchan.FourchanBrowserSession;
import com.mishiranu.dashchan.chan.fourchan.FourchanCaptchaTasks;
import com.mishiranu.dashchan.chan.fourchan.FourchanCaptchaTiming;
import com.mishiranu.dashchan.chan.fourchan.FourchanPostTemplate;
import com.mishiranu.dashchan.ui.ForegroundManager;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Posts a 4chan reply from the real thread page in a background WebView.
 *
 * <p>Native requests to the 4chan CAPTCHA endpoint are answered by an anti-bot layer with
 * a JS-only firewall page or a short-lived cooldown, while the site page itself receives
 * the CAPTCHA and posts normally. This dialog loads the thread page in a hidden WebView
 * (the same idea as the Soyjak posting dialog), lets the site scripts run, fills the reply
 * form with the draft and requests the CAPTCHA. The challenge arrives as a twister
 * {@code tasks} payload; it is solved in the regular image-choice dialog, then the answer
 * is posted from the page context with the reply form's own FormData. Legacy image-slider
 * challenges fall back to showing the page. Everything is written to the shared diagnostics
 * log.</p>
 */
public final class FourchanPostChallenge extends DialogFragment {
	private static final String EXTRA_BOARD = "board";
	private static final String EXTRA_THREAD = "thread";
	private static final String EXTRA_COMMENT = "comment";
	private static final String EXTRA_NAME = "name";
	private static final String EXTRA_EMAIL = "email";
	private static final String EXTRA_PASSWORD = "password";
	private static final String EXTRA_SAGE = "sage";
	private static final String EXTRA_UPLOAD_PATH = "uploadPath";
	private static final String EXTRA_UPLOAD_NAME = "uploadName";
	private static final String EXTRA_UPLOAD_MIME = "uploadMime";
	private static final String EXTRA_UPLOAD_SPOILER = "uploadSpoiler";
	private static final String EXTRA_DRAFT_FINGERPRINT = "draftFingerprint";
	private static final String STATE_UNCONFIRMED = "unconfirmed";
	private static final String STATE_SUBMIT_ATTEMPTED = "submitAttempted";

	private static final String TRUSTED_BRIDGE = "FourchanBridge";
	private static final String LEGACY_BRIDGE = "FourchanPost";
	private static final String PAGE_ORIGIN = "https://boards.4chan.org";

	public static final String RESULT_KEY = "fourchan_post_result";
	public static final String RESULT_SUCCESS = "success";
	public static final String RESULT_POST_ID = "post_id";
	public static final String RESULT_ERROR = "error";
	public static final String RESULT_OPEN_THREAD = "open_thread";
	public static final String RESULT_DRAFT_FINGERPRINT = "draft_fingerprint";

	private WebView webView;
	private TextView statusView;
	private LinearLayout progressCard;
	private ProgressBar progressBar;
	private Button openThreadButton;
	private boolean finished;
	private boolean stopped;
	private boolean resultDelivered;
	private boolean trustedBridgeInstalled;
	private boolean submitInFlight;
	private boolean submitSettled;
	private boolean submitAttempted;
	private String submitNonce;
	private boolean submitted;
	private boolean hookInstalled;
	private boolean captchaSolving;
	private String captchaChallenge;
	private Runnable captchaRetry;
	private String fillStartedUrl;
	private long dialogStartedAt;
	private long pageLoadStartedAt;
	private long captchaRequestedAt;
	private long answerSubmitAt;
	private final AtomicInteger blockedResources = new AtomicInteger();
	private int captchaLoadMissingRetries;
	private String captchaTaskHeader;
	private String statusPrefix;
	private long captchaExpiresAt;
	private long captchaNextRequestAt;
	private Runnable captchaCountdown;
	private String uploadPath;
	private String uploadName;
	private String uploadMime;
	private boolean uploadSpoiler;

	public static void show(FragmentManager manager, String board, String thread, String comment,
			String name, String email, String password, boolean sage, String draftFingerprint) {
		show(manager, board, thread, comment, name, email, password, sage,
				null, null, null, false, draftFingerprint);
	}

	public static void show(FragmentManager manager, String board, String thread, String comment,
			String name, String email, String password, boolean sage,
			String uploadPath, String uploadName, String uploadMime, boolean uploadSpoiler,
			String draftFingerprint) {
		if (manager.isStateSaved()) return;
		FourchanPostChallenge dialog = new FourchanPostChallenge();
		Bundle args = new Bundle();
		args.putString(EXTRA_BOARD, board);
		args.putString(EXTRA_THREAD, thread);
		args.putString(EXTRA_COMMENT, comment);
		args.putString(EXTRA_NAME, name);
		args.putString(EXTRA_EMAIL, sage ? "sage" : email);
		args.putString(EXTRA_PASSWORD, password);
		args.putBoolean(EXTRA_SAGE, sage);
		args.putString(EXTRA_UPLOAD_PATH, uploadPath);
		args.putString(EXTRA_UPLOAD_NAME, uploadName);
		args.putString(EXTRA_UPLOAD_MIME, uploadMime);
		args.putBoolean(EXTRA_UPLOAD_SPOILER, uploadSpoiler);
		args.putString(EXTRA_DRAFT_FINGERPRINT, draftFingerprint);
		dialog.setArguments(args);
		dialog.show(manager, "fourchan-post-challenge");
	}

	@NonNull
	@Override
	public Dialog onCreateDialog(Bundle savedInstanceState) {
		Context context = requireContext();
		Dialog dialog = super.onCreateDialog(savedInstanceState);
		dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
		dialog.setCanceledOnTouchOutside(false);
		float density = context.getResources().getDisplayMetrics().density;
		int padding = Math.round(16f * density);
		FrameLayout frame = new FrameLayout(context);
		LinearLayout card = new LinearLayout(context);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setGravity(Gravity.CENTER_HORIZONTAL);
		card.setPadding(padding, padding, padding, padding);
		GradientDrawable cardBackground = new GradientDrawable();
		cardBackground.setColor(ThemeEngine.getTheme(context).card);
		cardBackground.setCornerRadius(16f * density);
		card.setBackground(cardBackground);
		card.setElevation(8f * density);
		statusView = new TextView(context);
		statusView.setGravity(Gravity.CENTER);
		statusView.setText(R.string.fourchan_web_sending);
		card.addView(statusView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		ProgressBar progress = new ProgressBar(context);
		progressBar = progress;
		LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		progressParams.topMargin = (int) (12f * density);
		card.addView(progress, progressParams);
		Button openThread = new Button(context);
		openThread.setText(R.string.fourchan_web_open_thread);
		openThread.setVisibility(View.GONE);
		openThread.setOnClickListener(v -> openThreadForCheck());
		LinearLayout.LayoutParams openThreadParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		openThreadParams.topMargin = (int) (8f * density);
		card.addView(openThread, openThreadParams);
		openThreadButton = openThread;
		Button close = new Button(context);
		close.setText(R.string.close);
		close.setOnClickListener(v -> {
			stopped = true;
			dismissAllowingStateLoss();
		});
		LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		closeParams.topMargin = (int) (8f * density);
		card.addView(close, closeParams);
		progressCard = card;
		frame.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

		// A rotation after the POST started must not start another post. Restore the
		// unknown-result card instead of loading the page again.
		boolean restoredUnconfirmed = savedInstanceState != null
				&& (savedInstanceState.getBoolean(STATE_UNCONFIRMED, false)
				|| savedInstanceState.getBoolean(STATE_SUBMIT_ATTEMPTED, false));
		if (restoredUnconfirmed) {
			stopped = true;
			submitSettled = true;
			statusView.setText(R.string.fourchan_web_result_unconfirmed);
			progress.setVisibility(View.GONE);
			openThread.setVisibility(View.VISIBLE);
			dialog.setContentView(frame, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.MATCH_PARENT));
			applyDialogWindow(dialog);
			return dialog;
		}

		WebView view = new WebView(context);
		webView = view;
		WebSettings settings = view.getSettings();
		settings.setJavaScriptEnabled(true);
		settings.setDomStorageEnabled(true);
		settings.setAllowFileAccess(false);
		settings.setAllowContentAccess(false);
		String userAgent = FourchanBrowserSession.webViewUserAgent();
		if (!StringUtils.isEmpty(userAgent)) settings.setUserAgentString(userAgent);
		CookieManager cookies = CookieManager.getInstance();
		cookies.setAcceptCookie(true);
		cookies.setAcceptThirdPartyCookies(view, true);
		if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
			try {
				WebViewCompat.addWebMessageListener(view, TRUSTED_BRIDGE, Collections.singleton(PAGE_ORIGIN),
						(webView, message, sourceOrigin, isMainFrame, replyProxy) -> {
							if (webView != this.webView || !isMainFrame) return;
							if (message.getType() != WebMessageCompat.TYPE_STRING) return;
							onBridgeMessage(message.getData());
						});
				trustedBridgeInstalled = true;
			} catch (RuntimeException e) {
				FourchanBrowserSession.log("fourchan_web_bridge_failed type="
						+ e.getClass().getSimpleName());
			}
		}
		if (!trustedBridgeInstalled) {
			// Old WebViews without the message listener. Source checks fall back to the
			// per-operation checks below, since this object is visible to every frame.
			view.addJavascriptInterface(new Bridge(), LEGACY_BRIDGE);
		}
		FourchanBrowserSession.log("fourchan_web_bridge " + (trustedBridgeInstalled
				? "webmessage" : "interface"));
		view.setWebChromeClient(new WebChromeClient() {
			@Override
			public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
				String source = consoleMessage.sourceId();
				String message = consoleMessage.message();
				if (isConsoleNoise(source, message)) return false;
				FourchanBrowserSession.log("fourchan_web_console line=" + consoleMessage.lineNumber()
						+ " source=" + truncate(source, 140) + " message=" + truncate(message, 400));
				return false;
			}
		});
		view.setWebViewClient(new WebViewClient() {
			@Override
			public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
				if (view != webView || url == null) return;
				if (url.contains("/post")) submitted = true;
				fillStartedUrl = null;
				FourchanBrowserSession.log("fourchan_web_started url=" + truncate(url, 200)
						+ " sinceLoadMs=" + (SystemClock.elapsedRealtime() - pageLoadStartedAt));
			}

			@Override
			public void onPageFinished(WebView view, String url) {
				if (view != webView || url == null) return;
				FourchanBrowserSession.log("fourchan_web_finished url=" + truncate(url, 200)
						+ " titleLen=" + (view.getTitle() != null ? view.getTitle().length() : 0)
						+ " loadMs=" + (SystemClock.elapsedRealtime() - pageLoadStartedAt)
						+ " blocked=" + blockedResources.get());
				probePage(view, url);
				evaluateFill(view, url);
			}

			@Override
			public WebResourceResponse shouldInterceptRequest(WebView view,
					WebResourceRequest request) {
				if (view != webView || request == null || request.getUrl() == null
						|| request.isForMainFrame()) {
					return null;
				}
				if ("/__dsh_upload__".equals(request.getUrl().getPath())) {
					return serveUpload();
				}
				if (isBlockedResource(request.getUrl())) {
					blockedResources.incrementAndGet();
					return new WebResourceResponse("text/plain", "utf-8",
							new ByteArrayInputStream(new byte[0]));
				}
				return null;
			}

			@Override
			public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
				if (view != webView || request == null || !request.isForMainFrame()) return;
				FourchanBrowserSession.log("fourchan_web_error url="
						+ truncate(request.getUrl().toString(), 200)
						+ " code=" + error.getErrorCode()
						+ " desc=" + truncate(String.valueOf(error.getDescription()), 200));
			}

			@Override
			public void onReceivedHttpError(WebView view, WebResourceRequest request,
					WebResourceResponse response) {
				if (view != webView || request == null) return;
				if (request.isForMainFrame() || request.getUrl().toString().contains("/post")) {
					FourchanBrowserSession.log("fourchan_web_http_error main=" + request.isForMainFrame()
							+ " url=" + truncate(request.getUrl().toString(), 200)
							+ " status=" + response.getStatusCode());
				}
			}
		});
		if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
			try {
				WebViewCompat.addDocumentStartJavaScript(view, HOOK_JS, Collections.singleton(PAGE_ORIGIN));
				hookInstalled = true;
			} catch (RuntimeException e) {
				FourchanBrowserSession.log("fourchan_web_hook_failed type="
						+ e.getClass().getSimpleName());
			}
		}
		Bundle args = requireArguments();
		String board = args.getString(EXTRA_BOARD, "");
		String thread = args.getString(EXTRA_THREAD, "");
		String comment = args.getString(EXTRA_COMMENT, "");
		uploadPath = args.getString(EXTRA_UPLOAD_PATH);
		uploadName = args.getString(EXTRA_UPLOAD_NAME);
		uploadMime = args.getString(EXTRA_UPLOAD_MIME);
		uploadSpoiler = args.getBoolean(EXTRA_UPLOAD_SPOILER, false);
		FourchanBrowserSession.log("fourchan_web_dialog hook=" + hookInstalled
				+ " uaFp=" + FourchanBrowserSession.fingerprint(settings.getUserAgentString())
				+ " uaWebViewFp=" + FourchanBrowserSession.fingerprint(
						FourchanBrowserSession.webViewUserAgent())
				+ " board=" + board + " thread=" + thread
				+ " commentLen=" + comment.length()
				+ " name=" + (args.getString(EXTRA_NAME) != null)
				+ " email=" + (args.getString(EXTRA_EMAIL) != null)
				+ " password=" + (args.getString(EXTRA_PASSWORD) != null)
				+ " sage=" + args.getBoolean(EXTRA_SAGE)
				+ " upload=" + (uploadPath != null)
				+ " spoiler=" + uploadSpoiler);
		view.setAlpha(0f);
		frame.addView(view, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		dialog.setContentView(frame, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		applyDialogWindow(dialog);
		String url = "https://boards.4chan.org/" + board + "/thread/" + thread;
		dialogStartedAt = SystemClock.elapsedRealtime();
		pageLoadStartedAt = dialogStartedAt;
		FourchanBrowserSession.log("fourchan_web_load url=" + url);
		view.loadUrl(url);
		return dialog;
	}

	private void applyDialogWindow(Dialog dialog) {
		Window window = dialog.getWindow();
		if (window != null) {
			window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
			WindowManager.LayoutParams attributes = window.getAttributes();
			attributes.dimAmount = 0.4f;
			window.setAttributes(attributes);
			window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
		}
	}

	@Override
	public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putBoolean(STATE_UNCONFIRMED, stopped && !finished && !resultDelivered);
		outState.putBoolean(STATE_SUBMIT_ATTEMPTED, submitAttempted && !finished && !resultDelivered);
	}

	@Override
	public void onStart() {
		super.onStart();
		Dialog dialog = getDialog();
		if (dialog != null && dialog.getWindow() != null) {
			dialog.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT,
					WindowManager.LayoutParams.MATCH_PARENT);
		}
	}

	@Override
	public void onDestroyView() {
		stopped = true;
		cancelCaptchaRetry();
		cancelCaptchaCountdown();
		WebView view = webView;
		webView = null;
		if (view != null) {
			try {
				view.stopLoading();
				view.setWebChromeClient(null);
				view.setWebViewClient(new WebViewClient());
				if (trustedBridgeInstalled) {
					WebViewCompat.removeWebMessageListener(view, TRUSTED_BRIDGE);
					trustedBridgeInstalled = false;
				}
				view.removeJavascriptInterface(LEGACY_BRIDGE);
				if (view.getParent() instanceof ViewGroup) {
					((ViewGroup) view.getParent()).removeView(view);
				}
				view.destroy();
			} catch (RuntimeException e) {
				FourchanBrowserSession.log("fourchan_web_destroy_failed type="
						+ e.getClass().getSimpleName());
			}
		}
		FourchanBrowserSession.log("fourchan_web_dialog_closed success=" + finished
				+ " submitted=" + submitted + " blocked=" + blockedResources.get());
		super.onDestroyView();
		progressBar = null;
		openThreadButton = null;
	}

	private void evaluateFill(WebView view, String url) {
		if (finished || stopped || submitted || webView != view) return;
		if (url == null || url.indexOf("/thread/") < 0) return;
		if (url.equals(fillStartedUrl)) return;
		fillStartedUrl = url;
		if (!hookInstalled) {
			view.evaluateJavascript(HOOK_JS, null);
		}
		view.evaluateJavascript(buildFillScript(), value -> {
			String result = decodeJavascriptString(value);
			FourchanBrowserSession.log("fourchan_web_fill result=" + truncate(result, 300));
		});
	}

	private void probePage(WebView view, String url) {
		if (finished || stopped || webView != view) return;
		view.evaluateJavascript(PROBE_JS, value -> {
			String decoded = decodeJavascriptString(value);
			if (decoded == null) return;
			FourchanBrowserSession.log("fourchan_web_probe " + summarizeProbe(decoded));
			try {
				JSONObject object = new JSONObject(decoded);
				String no = object.optString("no");
				String err = object.optString("err");
				String pageUrl = object.optString("url");
				boolean successText = object.optBoolean("successText");
				if (!StringUtils.isEmpty(no) && submitted && isPostNumber(no)) {
					finish(no);
					return;
				}
				if (successText) {
					FourchanBrowserSession.log("fourchan_web_probe_success without_pid");
					return;
				}
				if (!StringUtils.isEmpty(err) && (submitted || pageUrl.contains("/post"))) {
					showWebError(err);
				}
			} catch (JSONException e) {
				FourchanBrowserSession.log("fourchan_web_probe_bad");
			}
		});
	}

	private void handleDomReady(String details) {
		WebView view = webView;
		if (view == null || finished || stopped || submitted) return;
		String url = view.getUrl();
		if (url == null || url.indexOf("/thread/") < 0) return;
		try {
			JSONObject object = new JSONObject(details != null ? details : "{}");
			String frameUrl = object.optString("url");
			if (!StringUtils.isEmpty(frameUrl) && !frameUrl.equals(url)) return;
		} catch (JSONException ignored) {
			// Only the main thread page is filled.
		}
		FourchanBrowserSession.log("fourchan_web_dom_ready url=" + truncate(url, 160)
				+ " sinceLoadMs=" + (SystemClock.elapsedRealtime() - pageLoadStartedAt));
		probePage(view, url);
		evaluateFill(view, url);
	}

	private void onBridgeEvent(String name, String details) {
		if (finished || stopped || webView == null) return;
		String event = name != null ? name : "";
		if ("postmessage".equals(event)) {
			// The twister carries base64 task images; log a summary instead of the whole blob.
			FourchanBrowserSession.log("fourchan_web_event name=postmessage "
					+ describeTwister(details));
		} else {
			FourchanBrowserSession.log("fourchan_web_event name=" + event
					+ " details=" + truncate(summarizeEventDetails(event, details), 2000));
		}
		if ("dom_ready".equals(event)) {
			handleDomReady(details);
		} else if ("form_filled".equals(event)) {
			if (statusView != null) statusView.setText(R.string.fourchan_web_captcha_loading);
			statusPrefix = null;
			captchaLoadMissingRetries = 0;
			FourchanBrowserSession.log("fourchan_web_timing form_filled_ms="
					+ (SystemClock.elapsedRealtime() - dialogStartedAt)
					+ " blocked=" + blockedResources.get());
			clickCaptchaLoad();
		} else if ("form_missing".equals(event)) {
			if (statusView != null) statusView.setText(R.string.fourchan_web_post_form_missing);
			// The form markup may have changed; the CAPTCHA widget can still be requested and the
			// submit script builds a manual FormData when no reply form is found.
			captchaLoadMissingRetries = 0;
			clickCaptchaLoad();
		} else if ("form_submit".equals(event)) {
			submitted = true;
		} else if ("xhr_start".equals(event) || "fetch_start".equals(event)) {
			if (details != null && details.contains("/post")) submitted = true;
		} else if ("xhr_done".equals(event) || "fetch_done".equals(event)) {
			try {
				JSONObject object = new JSONObject(details != null ? details : "{}");
				String url = object.optString("url");
				if (url.contains("/post")) {
					submitted = true;
					handlePostResponse(url, object.optInt("status", -1), object.optString("text"),
							object.optString("nonce"));
				}
			} catch (JSONException e) {
				FourchanBrowserSession.log("fourchan_web_event_bad");
			}
		} else if ("answer_submit_response".equals(event)) {
			try {
				JSONObject object = new JSONObject(details != null ? details : "{}");
				handlePostResponse("", object.optInt("status", -1), object.optString("text"),
						object.optString("nonce"));
			} catch (JSONException e) {
				FourchanBrowserSession.log("fourchan_web_event_bad");
			}
		} else if ("answer_submit_failed".equals(event)) {
			try {
				JSONObject object = new JSONObject(details != null ? details : "{}");
				String nonce = object.optString("nonce");
				if (submitInFlight && !submitSettled && nonce.equals(submitNonce)) {
					submitSettled = true;
					submitInFlight = false;
					FourchanBrowserSession.log("fourchan_web_answer_submit_failed");
					showUnconfirmed("fetch_failed");
				}
			} catch (JSONException e) {
				FourchanBrowserSession.log("fourchan_web_event_bad");
			}
		} else if ("postmessage".equals(event)) {
			try {
				JSONObject twister = new JSONObject(details != null ? details : "{}");
				String error = twister.optString("error");
				if (!StringUtils.isEmpty(error)) {
					int cd = twister.optInt("cd", -1);
					FourchanBrowserSession.log("fourchan_web_twister_error text="
							+ truncate(error, 300) + " cd=" + cd);
					showWebError(plainText(error));
					if (cd > 0) {
						captchaNextRequestAt = FourchanCaptchaTiming.nextRequestAt(
								SystemClock.elapsedRealtime(), cd);
						scheduleCaptchaRetry(cd, "twister_error");
					}
				} else {
					startCaptcha(twister);
				}
			} catch (JSONException ignored) {
				// A framed response that is not a twister; already logged above.
			}
		} else if ("captcha_load_skipped".equals(event)) {
			try {
				JSONObject object = new JSONObject(details != null ? details : "{}");
				String text = object.optString("text");
				if (!object.optBoolean("load", true)) {
					if (captchaLoadMissingRetries < 4) {
						captchaLoadMissingRetries++;
						scheduleCaptchaRetry(1, "load_missing");
					} else {
						FourchanBrowserSession.log("fourchan_web_captcha_missing final");
						requestCaptchaDirect();
					}
					return;
				}
				Matcher matcher = Pattern.compile("(\\d+)\\s*s").matcher(text);
				if (matcher.find()) {
					int seconds = Integer.parseInt(matcher.group(1));
					if (seconds > 0) {
						captchaNextRequestAt = FourchanCaptchaTiming.nextRequestAt(
								SystemClock.elapsedRealtime(), seconds);
						scheduleCaptchaRetry(Math.min(seconds + 1, 300), "load_countdown");
					}
				}
			} catch (JSONException | NumberFormatException ignored) {
				// The button is busy loading or has no countdown.
			}
		} else if ("captcha_direct".equals(event)) {
			handleCaptchaDirect(details);
		} else if ("upload_failed".equals(event)) {
			showWebError(getString(R.string.fourchan_web_upload_failed));
		}
	}

	private void clickCaptchaLoad() {
		WebView view = webView;
		if (view == null || finished || stopped) return;
		captchaRequestedAt = SystemClock.elapsedRealtime();
		cancelCaptchaCountdown();
		statusPrefix = null;
		if (statusView != null) statusView.setText(R.string.fourchan_web_captcha_loading);
		view.evaluateJavascript("(function(){"
				+ "function r(n,d){try{if(window.__dshReport)window.__dshReport(n,JSON.stringify(d));}"
				+ "catch(e){}}"
				+ "var load=document.getElementById('t-load');"
				+ "if(!load){r('captcha_load_skipped',{load:false});return 'missing';}"
				+ "if(load.disabled){r('captcha_load_skipped',{load:true,disabled:true,"
				+ "text:(load.textContent||'').trim().slice(0,30)});return 'disabled';}"
				+ "try{load.click();}catch(e){}"
				+ "r('captcha_load_clicked',{text:(load.textContent||'').trim().slice(0,30)});"
				+ "return 'clicked';})()",
				value -> FourchanBrowserSession.log("fourchan_web_captcha_load "
						+ truncate(value, 120)));
	}

	/**
	 * Fallback when 4chan's CAPTCHA widget is missing from the page: request the same
	 * embedded gate URL the widget loads and parse the framed twister ourselves.
	 */
	private void requestCaptchaDirect() {
		WebView view = webView;
		if (view == null || finished || stopped) return;
		Bundle args = requireArguments();
		String board = args.getString(EXTRA_BOARD, "");
		String thread = args.getString(EXTRA_THREAD, "");
		captchaRequestedAt = SystemClock.elapsedRealtime();
		cancelCaptchaCountdown();
		statusPrefix = null;
		if (statusView != null) statusView.setText(R.string.fourchan_web_captcha_loading);
		String url = "https://sys.4chan.org/captcha?ext=1&board=" + board + "&thread_id=" + thread;
		FourchanBrowserSession.log("fourchan_web_captcha_direct_request url=" + url);
		view.evaluateJavascript("(function(){"
				+ "function rep(d){try{if(window.__dshReport)window.__dshReport('captcha_direct',"
				+ "JSON.stringify(d));}catch(e){}}"
				+ "fetch(" + JSONObject.quote(url) + ",{credentials:'include'})"
				+ ".then(function(r){return r.text().then(function(t){"
				+ "rep({status:r.status,len:t.length,text:t.slice(0,20000)});});})"
				+ ".catch(function(e){rep({error:String(e)});});})()",
				value -> FourchanBrowserSession.log("fourchan_web_captcha_direct_js "
						+ truncate(value, 80)));
	}

	private void handleCaptchaDirect(String details) {
		try {
			JSONObject object = new JSONObject(details != null ? details : "{}");
			String error = object.optString("error");
			String text = object.optString("text");
			FourchanBrowserSession.log("fourchan_web_captcha_direct status=" + object.optInt("status", -1)
					+ " len=" + text.length() + " error=" + truncate(error, 120));
			if (!StringUtils.isEmpty(error) || StringUtils.isEmpty(text)) {
				showWebError(getString(R.string.fourchan_web_captcha_direct_failed));
				return;
			}
			JSONObject twister = parsePostPayload(text);
			if (twister == null) {
				FourchanBrowserSession.log("fourchan_web_captcha_direct_unparsed");
				showWebError(getString(R.string.fourchan_web_captcha_direct_failed));
				return;
			}
			startCaptcha(twister);
		} catch (JSONException e) {
			FourchanBrowserSession.log("fourchan_web_captcha_direct_bad");
		}
	}

	private void startCaptcha(JSONObject twister) {
		WebView view = webView;
		if (finished || stopped || view == null || captchaSolving) return;
		String challenge = twister.optString("challenge");
		cancelCaptchaRetry();
		cancelCaptchaCountdown();
		captchaExpiresAt = 0L;
		JSONArray tasks = twister.optJSONArray("tasks");
		int ttl = twister.optInt("ttl", -1);
		int cd = twister.optInt("cd", -1);
		long now = SystemClock.elapsedRealtime();
		if (cd > 0) {
			captchaNextRequestAt = FourchanCaptchaTiming.nextRequestAt(now, cd);
		}
		FourchanBrowserSession.log("fourchan_web_timing captcha_ms="
				+ (now - captchaRequestedAt) + " ttl=" + ttl + " cd=" + cd);
		int pcd = twister.optInt("pcd", -1);
		if (pcd > 0) {
			String pcdMessage = plainText(twister.optString("pcd_msg"));
			FourchanBrowserSession.log("fourchan_web_captcha pcd=" + pcd
					+ " message=" + truncate(pcdMessage, 200));
			showStatus(StringUtils.isEmpty(pcdMessage)
					? getString(R.string.fourchan_web_captcha_loading) : pcdMessage);
			captchaNextRequestAt = FourchanCaptchaTiming.nextRequestAt(now, pcd);
			scheduleCaptchaRetry(pcd, "pcd");
			return;
		}
		boolean hasTasks = tasks != null && tasks.length() > 0
				&& !StringUtils.isEmpty(challenge);
		if (!hasTasks && (twister.has("img") || twister.has("bg"))) {
			// Legacy image slider CAPTCHA: show the page so the user can solve it there.
			FourchanBrowserSession.log("fourchan_web_captcha legacy ttl=" + ttl
					+ " cd=" + cd + " img=" + twister.has("img") + " bg=" + twister.has("bg"));
			showPageForCaptcha();
			return;
		}
		if (!hasTasks) {
			// 4chan Pass / verification not required: send the reply without captcha fields.
			FourchanBrowserSession.log("fourchan_web_captcha noop ttl=" + ttl + " cd=" + cd
					+ " tasks=" + (tasks != null ? tasks.length() : 0)
					+ " challengeLen=" + challenge.length());
			statusPrefix = null;
			submitCaptchaAnswer("", "");
			return;
		}
		captchaSolving = true;
		captchaChallenge = challenge;
		captchaExpiresAt = FourchanCaptchaTiming.expiresAt(now, ttl);
		captchaTaskHeader = getString(R.string.fourchan_web_captcha_task_header);
		statusPrefix = null;
		FourchanBrowserSession.log("fourchan_web_captcha tasks=" + tasks.length()
				+ " ttl=" + ttl + " cd=" + cd + " challengeLen=" + challenge.length()
				+ " challengeFp=" + FourchanBrowserSession.fingerprint(challenge)
				+ " expiresInMs=" + (captchaExpiresAt > 0 ? captchaExpiresAt - now : -1));
		if (statusView != null) statusView.setText(R.string.fourchan_web_captcha_solving);
		String taskText = tasks.toString();
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> solveCaptchaWorker(challenge, taskText));
	}

	private void solveCaptchaWorker(String challenge, String taskText) {
		try {
			JSONArray tasks = new JSONArray(taskText);
			StringBuilder answer = new StringBuilder();
			for (int i = 0; i < tasks.length(); i++) {
				if (captchaExpiresAt > 0 && SystemClock.elapsedRealtime() > captchaExpiresAt) {
					FourchanBrowserSession.log("fourchan_web_captcha_expired index=" + i);
					ConcurrentUtils.HANDLER.post(this::reloadExpiredCaptcha);
					return;
				}
				JSONObject task = tasks.getJSONObject(i);
				String rawQuestion = task.optString("str");
				String question = plainText(rawQuestion);
				Bitmap questionImage = decodeBitmap(task.optString("img"));
				if (questionImage == null) {
					questionImage = decodeBitmap(FourchanCaptchaTasks.inlineImageBase64(rawQuestion));
				}
				List<Bitmap> items = new ArrayList<>();
				JSONArray itemArray = task.optJSONArray("items");
				if (itemArray != null) {
					for (int j = 0; j < itemArray.length(); j++) {
						Bitmap bitmap = decodeBitmap(itemArray.optString(j));
						if (bitmap != null) items.add(bitmap);
					}
				}
				int columns = 3;
				if (!items.isEmpty()) {
					Bitmap first = items.get(0);
					columns = FourchanCaptchaTasks.columns(first.getWidth(), first.getHeight());
				}
				String timerFormat = StringUtils.isEmpty(captchaTaskHeader) ? null
						: String.format(captchaTaskHeader, i + 1, tasks.length(), "%s");
				FourchanBrowserSession.log("fourchan_web_task index=" + i
						+ " items=" + items.size() + " columns=" + columns
						+ " questionImage=" + (questionImage != null)
						+ " question=" + truncate(question, 120));
				if (items.isEmpty()) {
					recycleBitmaps(items, questionImage);
					FourchanBrowserSession.log("fourchan_web_task_empty index=" + i);
					ConcurrentUtils.HANDLER.post(this::cancelCaptcha);
					return;
				}
				Integer choice;
				try {
					choice = ForegroundManager.getInstance().requireUserImageSingleChoice(columns, -1,
							items.toArray(new Bitmap[0]), question, questionImage,
							captchaExpiresAt, timerFormat);
				} finally {
					recycleBitmaps(items, questionImage);
				}
				if (choice != null && choice == ForegroundManager.IMAGE_CHOICE_TIMEOUT) {
					FourchanBrowserSession.log("fourchan_web_task_timeout index=" + i);
					ConcurrentUtils.HANDLER.post(this::reloadExpiredCaptcha);
					return;
				}
				if (choice == null || choice < 0) {
					FourchanBrowserSession.log("fourchan_web_task_cancelled index=" + i);
					ConcurrentUtils.HANDLER.post(this::cancelCaptcha);
					return;
				}
				FourchanBrowserSession.log("fourchan_web_task_choice index=" + i);
				answer.append(choice);
			}
			if (captchaExpiresAt > 0 && SystemClock.elapsedRealtime() > captchaExpiresAt) {
				FourchanBrowserSession.log("fourchan_web_captcha_expired answerLen=" + answer.length());
				ConcurrentUtils.HANDLER.post(this::reloadExpiredCaptcha);
				return;
			}
			String answerText = answer.toString();
			FourchanBrowserSession.log("fourchan_web_captcha_solved answerLen=" + answerText.length());
			ConcurrentUtils.HANDLER.post(() -> submitCaptchaAnswer(challenge, answerText));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			FourchanBrowserSession.log("fourchan_web_task_interrupted");
			ConcurrentUtils.HANDLER.post(this::cancelCaptcha);
		} catch (JSONException | RuntimeException e) {
			FourchanBrowserSession.log("fourchan_web_task_failed type="
					+ e.getClass().getSimpleName());
			ConcurrentUtils.HANDLER.post(this::cancelCaptcha);
		}
	}

	private void cancelCaptcha() {
		if (finished || stopped) return;
		cancelCaptchaRetry();
		cancelCaptchaCountdown();
		captchaSolving = false;
		captchaChallenge = null;
		captchaExpiresAt = 0;
		FourchanBrowserSession.log("fourchan_web_captcha_cancelled");
		dismissAllowingStateLoss();
	}

	private void scheduleCaptchaRetry(int seconds, String reason) {
		scheduleCaptchaRetryAt(FourchanCaptchaTiming.retryDelay(seconds), reason);
	}

	private void scheduleCaptchaRetryAt(long delayMs, String reason) {
		cancelCaptchaRetry();
		long delay = Math.max(1000L, delayMs);
		FourchanBrowserSession.log("fourchan_web_captcha_retry_scheduled delayMs=" + delay
				+ " reason=" + reason);
		captchaRetry = () -> {
			captchaRetry = null;
			if (finished || stopped) return;
			WebView view = webView;
			if (view == null) return;
			FourchanBrowserSession.log("fourchan_web_captcha_retry reason=" + reason);
			captchaSolving = false;
			captchaChallenge = null;
			clickCaptchaLoad();
		};
		ConcurrentUtils.HANDLER.postDelayed(captchaRetry, delay);
		startCaptchaCountdown(SystemClock.elapsedRealtime() + delay);
	}

	/** A new captcha may be requested only after the server cooldown elapsed. */
	private void scheduleCaptchaReload(String reason) {
		long now = SystemClock.elapsedRealtime();
		scheduleCaptchaRetryAt(
				FourchanCaptchaTiming.reloadDelay(now, captchaNextRequestAt), reason);
	}

	private void cancelCaptchaRetry() {
		Runnable retry = captchaRetry;
		captchaRetry = null;
		if (retry != null) {
			ConcurrentUtils.HANDLER.removeCallbacks(retry);
		}
	}

	private void startCaptchaCountdown(long deadline) {
		cancelCaptchaCountdown();
		if (deadline - SystemClock.elapsedRealtime() < 2500L) return;
		captchaCountdown = new Runnable() {
			@Override
			public void run() {
				captchaCountdown = null;
				if (finished || stopped) return;
				long remaining = deadline - SystemClock.elapsedRealtime();
				if (remaining <= 0) return;
				int seconds = (int) ((remaining + 999L) / 1000L);
				showStatusAppend(getString(R.string.fourchan_web_captcha_waiting, seconds));
				captchaCountdown = this;
				ConcurrentUtils.HANDLER.postDelayed(this, 1000L);
			}
		};
		ConcurrentUtils.HANDLER.post(captchaCountdown);
	}

	private void cancelCaptchaCountdown() {
		Runnable countdown = captchaCountdown;
		captchaCountdown = null;
		if (countdown != null) {
			ConcurrentUtils.HANDLER.removeCallbacks(countdown);
		}
	}

	private void showPageForCaptcha() {
		WebView view = webView;
		if (view == null) return;
		if (progressCard != null) progressCard.setVisibility(View.GONE);
		view.setAlpha(1f);
		if (statusView != null) statusView.setText(R.string.fourchan_web_post_hint);
		FourchanBrowserSession.log("fourchan_web_page_shown reason=captcha");
	}

	private void submitCaptchaAnswer(String challenge, String answer) {
		WebView view = webView;
		if (finished || stopped || view == null) return;
		if (captchaExpiresAt > 0 && SystemClock.elapsedRealtime() > captchaExpiresAt) {
			reloadExpiredCaptcha();
			return;
		}
		cancelCaptchaCountdown();
		statusPrefix = null;
		answerSubmitAt = SystemClock.elapsedRealtime();
		submitNonce = UUID.randomUUID().toString();
		submitAttempted = true;
		submitInFlight = true;
		submitSettled = false;
		submitted = true;
		Bundle args = requireArguments();
		String board = args.getString(EXTRA_BOARD, "");
		String thread = args.getString(EXTRA_THREAD, "");
		FourchanBrowserSession.log("fourchan_web_answer_submit board=" + board
				+ " challengeLen=" + challenge.length() + " answerLen=" + answer.length());
		if (statusView != null) statusView.setText(R.string.fourchan_web_sending);
		view.evaluateJavascript(buildSubmitScript(challenge, answer, board, thread, submitNonce),
				value -> FourchanBrowserSession.log("fourchan_web_answer_submit_js "
						+ truncate(value, 200)));
	}

	private String buildSubmitScript(String challenge, String answer, String board,
			String thread, String nonce) {
		Bundle args = requireArguments();
		String comment = args.getString(EXTRA_COMMENT, "");
		String name = args.getString(EXTRA_NAME, "");
		String email = args.getString(EXTRA_EMAIL, "");
		String password = args.getString(EXTRA_PASSWORD, "");
		boolean upload = !StringUtils.isEmpty(uploadPath);
		Map<String, String> values = new HashMap<>();
		values.put("__CHALLENGE__", JSONObject.quote(challenge));
		values.put("__ANSWER__", JSONObject.quote(answer));
		values.put("__BOARD__", JSONObject.quote(board));
		values.put("__THREAD__", JSONObject.quote(thread));
		values.put("__COMMENT__", JSONObject.quote(comment != null ? comment : ""));
		values.put("__PASSWORD__", JSONObject.quote(password != null ? password : ""));
		values.put("__EMAIL__", JSONObject.quote(email != null ? email : ""));
		values.put("__UPLOAD_NAME__", JSONObject.quote(upload && !StringUtils.isEmpty(uploadName)
				? uploadName : "file"));
		values.put("__UPLOAD_MIME__", JSONObject.quote(upload && !StringUtils.isEmpty(uploadMime)
				? uploadMime : "application/octet-stream"));
		values.put("__NAME__", JSONObject.quote(name != null ? name : ""));
		values.put("__HAS_UPLOAD__", upload ? "true" : "false");
		values.put("__SPOILER__", upload && uploadSpoiler ? "true" : "false");
		values.put("__NONCE__", JSONObject.quote(nonce != null ? nonce : ""));
		return FourchanPostTemplate.substitute(SUBMIT_SCRIPT, values);
	}

	private static Bitmap decodeBitmap(String base64) {
		if (StringUtils.isEmpty(base64)) return null;
		try {
			byte[] bytes = Base64.decode(base64.replaceAll("\\s+", ""), 0);
			return bytes.length == 0 ? null : BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static void recycleBitmaps(List<Bitmap> items, Bitmap questionImage) {
		for (Bitmap bitmap : items) {
			bitmap.recycle();
		}
		if (questionImage != null) questionImage.recycle();
	}

	private void handlePostResponse(String url, int status, String text, String nonce) {
		if (finished || stopped || !submitInFlight || submitSettled) return;
		if (nonce == null || !nonce.equals(submitNonce)) {
			FourchanBrowserSession.log("fourchan_web_response_ignored");
			return;
		}
		submitSettled = true;
		submitInFlight = false;
		if (answerSubmitAt > 0) {
			FourchanBrowserSession.log("fourchan_web_timing post_ms="
					+ (SystemClock.elapsedRealtime() - answerSubmitAt));
			answerSubmitAt = 0;
		}
		FourchanBrowserSession.log("fourchan_web_post_response status=" + status
				+ " len=" + (text != null ? text.length() : -1));
		if (StringUtils.isEmpty(text)) {
			showUnconfirmed("empty");
			return;
		}
		JSONObject payload = parsePostPayload(text);
		if (payload != null) {
			String error = payload.optString("error");
			if (!StringUtils.isEmpty(error)) {
				handlePostFailure(plainText(error));
				return;
			}
			String pid = payload.optString("pid");
			if (StringUtils.isEmpty(pid)) pid = payload.optString("no");
			if (isPostNumber(pid)) {
				finish(pid);
				return;
			}
		}
		Matcher matcher = Pattern.compile("thread:(\\d+),no:(\\d+)").matcher(text);
		if (matcher.find() && isPostNumber(matcher.group(2))) {
			finish(matcher.group(2));
			return;
		}
		String error = extractErrorSpan(text);
		if (!StringUtils.isEmpty(error)) {
			handlePostFailure(error);
			return;
		}
		showUnconfirmed("unparsed");
	}

	private void handlePostFailure(String message) {
		if (finished || stopped) return;
		showWebError(message);
		captchaSolving = false;
		captchaChallenge = null;
		captchaExpiresAt = 0;
		scheduleCaptchaReload("post_error");
	}

	private void reloadExpiredCaptcha() {
		if (finished || stopped) return;
		captchaSolving = false;
		captchaChallenge = null;
		captchaExpiresAt = 0;
		showStatus(getString(R.string.fourchan_web_captcha_expired));
		scheduleCaptchaReload("captcha_expired");
	}

	private void showStatus(String text) {
		statusPrefix = text;
		if (statusView != null) statusView.setText(text);
		FourchanBrowserSession.log("fourchan_web_status " + truncate(text.replace('\n', ' '), 300));
	}

	private void showStatusAppend(String line) {
		if (finished || stopped) return;
		statusViewSetText(StringUtils.isEmpty(statusPrefix) ? line : statusPrefix + "\n" + line);
	}

	private void statusViewSetText(String text) {
		if (statusView != null) statusView.setText(text);
	}

	private void finish(String postId) {
		if (finished || resultDelivered || stopped) return;
		if (!isPostNumber(postId)) {
			FourchanBrowserSession.log("fourchan_web_invalid_pid");
			showUnconfirmed("invalid_pid");
			return;
		}
		finished = true;
		stopped = true;
		resultDelivered = true;
		FourchanBrowserSession.log("fourchan_web_posted pid=" + postId);
		try {
			Bundle result = new Bundle();
			result.putBoolean(RESULT_SUCCESS, true);
			result.putString(RESULT_POST_ID, postId);
			result.putString(RESULT_DRAFT_FINGERPRINT, requireArguments().getString(EXTRA_DRAFT_FINGERPRINT));
			getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
		} catch (IllegalStateException e) {
			FourchanBrowserSession.log("fourchan_web_result_failed");
		}
		dismissAllowingStateLoss();
	}

	private void showWebError(String message) {
		if (finished || stopped) return;
		String text = StringUtils.isEmpty(message) ? getString(R.string.unknown_error) : message;
		FourchanBrowserSession.log("fourchan_web_error_text " + truncate(text, 400));
		showStatus(getString(R.string.fourchan_web_post_failed, text));
	}

	private void showUnconfirmed(String reason) {
		if (finished || resultDelivered || stopped) return;
		stopped = true;
		submitInFlight = false;
		submitSettled = true;
		cancelCaptchaRetry();
		cancelCaptchaCountdown();
		captchaSolving = false;
		captchaChallenge = null;
		captchaExpiresAt = 0;
		FourchanBrowserSession.log("fourchan_web_result_unconfirmed reason=" + reason);
		showStatus(getString(R.string.fourchan_web_result_unconfirmed));
		if (progressBar != null) progressBar.setVisibility(View.GONE);
		if (openThreadButton != null) openThreadButton.setVisibility(View.VISIBLE);
	}

	private void openThreadForCheck() {
		if (resultDelivered) return;
		stopped = true;
		resultDelivered = true;
		cancelCaptchaRetry();
		cancelCaptchaCountdown();
		try {
			Bundle result = new Bundle();
			result.putBoolean(RESULT_OPEN_THREAD, true);
			result.putString(RESULT_DRAFT_FINGERPRINT, requireArguments().getString(EXTRA_DRAFT_FINGERPRINT));
			getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
		} catch (IllegalStateException e) {
			FourchanBrowserSession.log("fourchan_web_result_failed");
		}
		dismissAllowingStateLoss();
	}

	private void onBridgeMessage(String data) {
		if (data == null) return;
		try {
			JSONObject object = new JSONObject(data);
			String name = object.optString("n");
			String details = object.optString("d", "");
			ConcurrentUtils.HANDLER.post(() -> onBridgeEvent(name, details));
		} catch (JSONException e) {
			FourchanBrowserSession.log("fourchan_web_event_bad");
		}
	}

	private static String summarizeEventDetails(String event, String details) {
		if (details == null) return "null";
		switch (event != null ? event : "") {
			case "fetch_start":
			case "xhr_start":
			case "fetch_done":
			case "xhr_done":
			case "answer_submit_response":
			case "answer_submit_failed":
			case "captcha_direct": {
				try {
					JSONObject object = new JSONObject(details);
					StringBuilder builder = new StringBuilder();
					if (object.has("url")) builder.append("url=").append(truncate(object.optString("url"), 200));
					if (object.has("status")) {
						if (builder.length() > 0) builder.append(' ');
						builder.append("status=").append(object.optInt("status", -1));
					}
					if (object.has("len")) {
						if (builder.length() > 0) builder.append(' ');
						builder.append("len=").append(object.optInt("len", -1));
					}
					if (object.has("error")) {
						if (builder.length() > 0) builder.append(' ');
						builder.append("error=").append(truncate(object.optString("error"), 120));
					}
					return builder.toString();
				} catch (JSONException e) {
					return "len=" + details.length();
				}
			}
			default: {
				return details;
			}
		}
	}

	/** The probe answer can carry the thread subject; only shape and flags are logged. */
	private static String summarizeProbe(String decoded) {
		try {
			JSONObject object = new JSONObject(decoded);
			return "url=" + truncate(object.optString("url"), 160)
					+ " titleLen=" + object.optString("title").length()
					+ " errLen=" + object.optString("err").length()
					+ " thread=" + (StringUtils.isEmpty(object.optString("thread")) ? "none" : "present")
					+ " no=" + (StringUtils.isEmpty(object.optString("no")) ? "none" : "present")
					+ " successText=" + object.optBoolean("successText");
		} catch (JSONException e) {
			return "unparsed len=" + (decoded != null ? decoded.length() : 0);
		}
	}

	private final class Bridge {
		@JavascriptInterface
		public void event(String name, String details) {
			ConcurrentUtils.HANDLER.post(() -> onBridgeEvent(name, details));
		}
	}

	private String buildFillScript() {
		Bundle args = requireArguments();
		JSONObject values = new JSONObject();
		try {
			values.put("comment", args.getString(EXTRA_COMMENT, ""));
			values.put("name", args.getString(EXTRA_NAME, ""));
			values.put("email", args.getString(EXTRA_EMAIL, ""));
			values.put("password", args.getString(EXTRA_PASSWORD, ""));
		} catch (JSONException e) {
			throw new RuntimeException(e);
		}
		String json = values.toString().replace("</", "<\\/");
		return FILL_SCRIPT.replace("__VALUES__", json);
	}

	private static String decodeJavascriptString(String value) {
		if (value == null) return null;
		try {
			Object decoded = new JSONTokener(value).nextValue();
			return decoded instanceof String ? (String) decoded : null;
		} catch (JSONException e) {
			return null;
		}
	}

	private static JSONObject parsePostPayload(String text) {
		JSONObject object = tryJson(text);
		if (object == null) {
			int marker = text.indexOf("postMessage");
			if (marker >= 0) {
				int start = text.indexOf('{', marker);
				if (start >= 0) object = tryJson(text.substring(start));
			}
		}
		if (object == null) return null;
		JSONObject twister = object.optJSONObject("twister");
		return twister != null ? twister : object;
	}

	private static JSONObject tryJson(String text) {
		try {
			int start = text.indexOf('{');
			int end = text.lastIndexOf('}');
			if (start >= 0 && end > start) {
				return new JSONObject(text.substring(start, end + 1));
			}
		} catch (JSONException e) {
			// Not a JSON response.
		}
		return null;
	}

	private static String extractErrorSpan(String html) {
		Matcher matcher = Pattern.compile(
				"(?is)<span[^>]*id\\s*=\\s*[\"']?errmsg[\"']?[^>]*>(.*?)</span>").matcher(html);
		if (matcher.find()) return plainText(matcher.group(1));
		return "";
	}

	private static String plainText(String text) {
		String value = FourchanCaptchaTasks.plainText(text);
		return value.length() > 400 ? value.substring(0, 400) + "…" : value;
	}

	private static String describeTwister(String details) {
		try {
			JSONObject twister = new JSONObject(details != null ? details : "{}");
			String error = twister.optString("error");
			if (!StringUtils.isEmpty(error)) {
				return "error=" + truncate(error, 200) + " cd=" + twister.optInt("cd", -1);
			}
			String challenge = twister.optString("challenge");
			JSONArray tasks = twister.optJSONArray("tasks");
			return "ttl=" + twister.optInt("ttl", -1) + " cd=" + twister.optInt("cd", -1)
					+ " tasks=" + (tasks != null ? tasks.length() : 0)
					+ " challengeLen=" + challenge.length()
					+ " challengeFp=" + FourchanBrowserSession.fingerprint(challenge);
		} catch (JSONException e) {
			return "unparsed len=" + (details != null ? details.length() : 0);
		}
	}

	private static boolean isBlockedResource(Uri uri) {
		String scheme = uri.getScheme();
		if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
		String host = uri.getHost();
		if (host == null) return false;
		String path = uri.getPath();
		if (path != null) {
			int dot = path.lastIndexOf('.');
			if (dot >= 0) {
				String ext = path.substring(dot + 1).toLowerCase(Locale.US);
				switch (ext) {
					case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp":
					case "mp4": case "webm": case "mov": case "m4v": case "mp3": case "ogg":
					case "woff": case "woff2": case "ttf": case "otf": case "eot":
						return true;
				}
			}
		}
		if ("i.4cdn.org".equals(host) || "is.4cdn.org".equals(host)) return true;
		return "s.4cdn.org".equals(host) && path != null && path.startsWith("/image/");
	}

	/** The draft attachment is served to the page from a local, intercepted URL. */
	private WebResourceResponse serveUpload() {
		String path = uploadPath;
		if (StringUtils.isEmpty(path)) {
			FourchanBrowserSession.log("fourchan_web_upload_missing");
			return uploadError();
		}
		try {
			File file = new File(path);
			FileInputStream stream = new FileInputStream(file);
			String mime = StringUtils.isEmpty(uploadMime) ? "application/octet-stream" : uploadMime;
			FourchanBrowserSession.log("fourchan_web_upload_served mime=" + mime
					+ " size=" + file.length());
			return new WebResourceResponse(mime, null, 200, "OK",
					Collections.singletonMap("Cache-Control", "no-store"), stream);
		} catch (IOException | RuntimeException e) {
			FourchanBrowserSession.log("fourchan_web_upload_open_failed type="
					+ e.getClass().getSimpleName());
			return uploadError();
		}
	}

	private static WebResourceResponse uploadError() {
		return new WebResourceResponse("text/plain", "utf-8", 500, "Upload unavailable",
				Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
	}

	private static boolean isPostNumber(String value) {
		return value != null && value.matches("[1-9][0-9]*");
	}

	private static boolean isConsoleNoise(String source, String message) {
		if (source != null && (source.contains("challenges.cloudflare.com")
				|| source.contains("cdn-cgi/challenge-platform"))) {
			return true;
		}
		return message != null && (message.startsWith("Error with Permissions-Policy header")
				|| message.startsWith("Unrecognized feature"));
	}

	private static String truncate(String value, int limit) {
		if (value == null) return "null";
		return value.length() > limit ? value.substring(0, limit) + "…" : value;
	}

	private static final String PROBE_JS = "(function(){"
			+ "var d=document,title=d.title||'',err='',h='';"
			+ "var e=d.querySelector('#errmsg');"
			+ "if(e)err=(e.textContent||'').replace(/\\s+/g,' ').trim().slice(0,500);"
			+ "if(/Post successful/i.test(title)||location.href.indexOf('/post')>=0){"
			+ "h=d.documentElement?d.documentElement.outerHTML:'';}"
			+ "var m=/thread:(\\d+),no:(\\d+)/.exec(h);"
			+ "var body=d.body?(d.body.innerText||'').slice(0,300):'';"
			+ "return JSON.stringify({url:location.href,title:title,err:err,"
			+ "thread:m?m[1]:'',no:m?m[2]:'',"
			+ "successText:/Post successful/i.test(title+' '+body)});})()";

	private static final String HOOK_JS = "(function(){"
			+ "if(window.__dshFourchanHook)return;window.__dshFourchanHook=true;"
			+ "window.__dshReport=function(n,d){try{var s=typeof d==='string'?d:JSON.stringify(d);"
			+ "var t=window.FourchanBridge;if(t&&t.postMessage){t.postMessage(JSON.stringify({n:n,d:s}));return;}"
			+ "var b=window.FourchanPost;if(b)b.event(n,s);}catch(e){}};"
			+ "function watch(u){return !!u&&(u.indexOf('/captcha')>=0||u.indexOf('/post')>=0);}"
			+ "var xo=XMLHttpRequest.prototype.open;"
			+ "XMLHttpRequest.prototype.open=function(m,u){"
			+ "this.__dshUrl=String(u||'');this.__dshMethod=m;return xo.apply(this,arguments);};"
			+ "var xs=XMLHttpRequest.prototype.send;"
			+ "XMLHttpRequest.prototype.send=function(b){var x=this,u=x.__dshUrl||'';"
			+ "if(watch(u)){var nonce=window.__dshSubmitNonce||'';"
			+ "__dshReport('xhr_start',{url:u,method:x.__dshMethod||'',"
			+ "bodyLen:b?String(b).length:0,nonce:nonce});"
			+ "x.addEventListener('loadend',function(){var t='';"
			+ "try{t=x.responseText||'';}catch(e){}"
			+ "__dshReport('xhr_done',{url:u,status:x.status,len:t.length,"
			+ "text:t.slice(0,12000),nonce:nonce});});}"
			+ "return xs.apply(this,arguments);};"
			+ "var wf=window.fetch;"
			+ "if(wf){window.fetch=function(i,n){"
			+ "var u=typeof i==='string'?i:(i&&i.url)||'';"
			+ "if(!watch(u))return wf.apply(this,arguments);"
			+ "var nonce=window.__dshSubmitNonce||'';"
			+ "__dshReport('fetch_start',{url:u,method:(n&&n.method)||'GET',nonce:nonce});"
			+ "return wf.apply(this,arguments).then(function(r){"
			+ "try{r.clone().text().then(function(t){__dshReport('fetch_done',{url:u,"
			+ "status:r.status,len:t.length,text:t.slice(0,12000),nonce:nonce});}).catch(function(){});"
			+ "}catch(e){}return r;});};}"
			+ "window.addEventListener('message',function(e){try{var d=e.data;"
			+ "var o=(e.origin||'').replace(/^https?:\\/\\//,'');"
			+ "if(d&&d.twister&&/(^|\\.)4chan\\.org(:\\d+)?$/.test(o))__dshReport('postmessage',d.twister);"
			+ "}catch(e){}},true);"
			+ "document.addEventListener('submit',function(e){try{var f=e.target;"
			+ "__dshReport('form_submit',{id:f.id||'',action:f.action||'',"
			+ "method:f.method||''});}catch(e){}},true);"
			+ "if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',"
			+ "function(){try{__dshReport('dom_ready',{url:location.href});}catch(e){}});}"
			+ "else{try{__dshReport('dom_ready',{url:location.href});}catch(e){}}"
			+ "__dshReport('hook_ready',{ua:navigator.userAgent});"
			+ "})();";

	private static final String FILL_SCRIPT = "(function(){"
			+ "var v=__VALUES__;var attempts=0;"
			+ "function report(n,d){try{if(window.__dshReport)window.__dshReport(n,d);}catch(e){}}"
			+ "function all(sel){try{return Array.prototype.slice.call("
			+ "document.querySelectorAll(sel));}catch(e){return [];}}"
			+ "function visible(el){if(!el)return false;try{var r=el.getBoundingClientRect();"
			+ "return r.width>0&&r.height>0;}catch(e){return false;}}"
			+ "function firstVisible(sel){var l=all(sel);for(var i=0;i<l.length;i++){"
			+ "if(visible(l[i]))return l[i];}return null;}"
			+ "function setValue(el,value){"
			+ "if(!el||value===null||value===undefined||value==='')return false;"
			+ "try{var proto=Object.getPrototypeOf(el);"
			+ "var desc=Object.getOwnPropertyDescriptor(proto,'value');"
			+ "if(desc&&desc.set)desc.set.call(el,value);else el.value=value;"
			+ "el.dispatchEvent(new Event('input',{bubbles:true}));"
			+ "el.dispatchEvent(new Event('change',{bubbles:true}));return true;}"
			+ "catch(e){return false;}}"
			+ "function dom(){"
			+ "var links=all('a').filter(function(a){return /reply|ответ|post a reply/i"
			+ ".test(a.textContent||'');});"
			+ "return {comAll:all('textarea[name=\"com\"],#com').length,"
			+ "comVisible:!!firstVisible('textarea[name=\"com\"],#com'),"
			+ "textareas:all('textarea').length,postForm:all('#postForm').length,"
			+ "postFormVisible:!!firstVisible('#postForm'),"
			+ "toggleLink:all('#togglePostFormLink a').length,"
			+ "mobileToggle:all('#mpostform a').length,"
			+ "mobileToggleClass:all('.mobilePostFormToggle').length,"
			+ "forms:all('form').length,"
			+ "formIds:all('form').map(function(f){"
			+ "return f.id||f.name||f.action||'form';}).slice(0,8),"
			+ "links:links.slice(0,8).map(function(a){return {id:a.id||'',"
			+ "cls:(a.className||'').toString().slice(0,60),"
			+ "text:(a.textContent||'').trim().slice(0,30),visible:visible(a)};}),"
			+ "bodyClass:(document.body&&document.body.className)||''};}"
			+ "function clickToggles(){"
			+ "var t=all('#togglePostFormLink a, #mpostform a, .mobilePostFormToggle, "
			+ ".postFormToggle');var clicked=false;"
			+ "for(var i=0;i<t.length;i++){if(visible(t[i])){try{t[i].click();clicked=true;}"
			+ "catch(e){}}}"
			+ "if(!clicked){for(var j=0;j<t.length;j++){try{t[j].click();}catch(e){}}}"
			+ "return t.length;}"
			+ "function openForm(click){"
			+ "var ta=firstVisible('textarea[name=\"com\"],#com');"
			+ "if(ta)return ta;if(click){clickToggles();}"
			+ "return firstVisible('textarea[name=\"com\"],#com');}"
			+ "function field(form,n){"
			+ "var el=form?form.querySelector('[name=\"'+n+'\"]'):null;"
			+ "if(el)return el;return firstVisible('[name=\"'+n+'\"]')"
			+ "||document.querySelector('[name=\"'+n+'\"]');}"
			+ "function fill(){attempts=attempts+1;"
			+ "if(attempts===1){report('dom_report',dom());}"
			+ "var ta=openForm(attempts===1||attempts===3||attempts===6||attempts===10);"
			+ "if(!ta||!visible(ta)){if(attempts<12){setTimeout(fill,500);return;}"
			+ "report('form_missing',{attempts:attempts,dom:dom()});return;}"
			+ "var form=ta.form||(ta.closest?ta.closest('form'):null);"
			+ "var result={attempts:attempts};"
			+ "result.comment=setValue(ta,v.comment);"
			+ "result.name=setValue(field(form,'name'),v.name);"
			+ "result.email=setValue(field(form,'email'),v.email);"
			+ "result.password=setValue(field(form,'pwd'),v.password);"
			+ "result.form=form?(form.id||form.name||'form'):'none';"
			+ "result.dom=dom();"
			+ "try{ta.scrollIntoView({block:'center'});ta.focus();}catch(e){}"
			+ "report('form_filled',result);}"
			+ "fill();})();";

	private static final String SUBMIT_SCRIPT = "(function(){"
			+ "function report(n,d){try{if(window.__dshReport)window.__dshReport(n,d);}catch(e){}}"
			+ "function all(sel){try{return Array.prototype.slice.call("
			+ "document.querySelectorAll(sel));}catch(e){return [];}}"
			+ "function visible(el){if(!el)return false;try{var r=el.getBoundingClientRect();"
			+ "return r.width>0&&r.height>0;}catch(e){return false;}}"
			+ "function findTa(){var l=all('textarea[name=\"com\"],#com');"
			+ "for(var i=0;i<l.length;i++){if(visible(l[i]))return l[i];}return l[0]||null;}"
			+ "function manual(){var fd=new FormData();"
			+ "var f={'mode':'regist','resto':__THREAD__,'com':__COMMENT__,'name':__NAME__,"
			+ "'email':__EMAIL__,'pwd':__PASSWORD__};"
			+ "for(var k in f){if(f[k]!==''&&f[k]!==null&&f[k]!==undefined)fd.append(k,f[k]);}"
			+ "report('answer_submit_manual',{upload:__HAS_UPLOAD__});return fd;}"
			+ "function attach(fd){"
			+ "try{if(!fd.has('mode'))fd.set('mode','regist');"
			+ "if(!fd.has('resto'))fd.set('resto',__THREAD__);"
			+ "if(__SPOILER__)fd.set('spoiler','on');"
			+ "if(__CHALLENGE__)fd.set('t-challenge',__CHALLENGE__);"
			+ "if(__ANSWER__)fd.set('t-response',__ANSWER__);}catch(e){}"
			+ "var names=[];try{fd.forEach(function(v,k){names.push(k+':'+"
			+ "(typeof v==='string'?v.length:(v&&v.size!==undefined?v.size:0)));});}catch(e){}"
			+ "report('answer_submit_start',{fields:names});"
			+ "window.__dshSubmitNonce=__NONCE__;"
			+ "fetch('https://sys.4chan.org/'+__BOARD__+'/post',{method:'POST',body:fd,"
			+ "credentials:'include',headers:{'Accept':'application/json'}})"
			+ ".then(function(r){return r.text().then(function(t){"
			+ "report('answer_submit_response',{status:r.status,len:t.length,text:t.slice(0,4000),nonce:__NONCE__});"
			+ "});})"
			+ ".catch(function(e){report('answer_submit_failed',{error:String(e),nonce:__NONCE__});});}"
			+ "function send(fd){"
			+ "if(!__HAS_UPLOAD__){attach(fd);return;}"
			+ "fetch('/__dsh_upload__',{cache:'no-store'})"
			+ ".then(function(r){if(!r.ok)throw new Error('upload '+r.status);return r.blob();})"
			+ ".then(function(blob){var f=new File([blob],__UPLOAD_NAME__,{type:__UPLOAD_MIME__});"
			+ "try{fd.delete('upfile');}catch(e){}"
			+ "fd.append('upfile',f,__UPLOAD_NAME__);"
			+ "report('upload_attached',{size:f.size,type:f.type});attach(fd);})"
			+ ".catch(function(e){report('upload_failed',{error:String(e)});});}"
			+ "var ta=findTa();"
			+ "var form=ta?(ta.form||(ta.closest?ta.closest('form'):null)):null;"
			+ "send(form?new FormData(form):manual());"
			+ "})();";
}

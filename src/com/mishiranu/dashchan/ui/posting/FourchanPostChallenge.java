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
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.fourchan.FourchanBrowserSession;
import com.mishiranu.dashchan.ui.ForegroundManager;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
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

	public static final String RESULT_KEY = "fourchan_post_result";
	public static final String RESULT_SUCCESS = "success";
	public static final String RESULT_POST_ID = "post_id";
	public static final String RESULT_ERROR = "error";
	private static final Pattern INLINE_IMAGE = Pattern.compile(
			"(?is)<img\\b[^>]*?src\\s*=\\s*[\"']?data:image/[^;\"'\\s]+;base64,([^\"'\\s>]+)");

	private WebView webView;
	private TextView statusView;
	private LinearLayout progressCard;
	private boolean finished;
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

	public static void show(FragmentManager manager, String board, String thread, String comment,
			String name, String email, String password, boolean sage) {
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
		LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		progressParams.topMargin = (int) (12f * density);
		card.addView(progress, progressParams);
		Button close = new Button(context);
		close.setText(R.string.close);
		close.setOnClickListener(v -> dismissAllowingStateLoss());
		LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		closeParams.topMargin = (int) (8f * density);
		card.addView(close, closeParams);
		progressCard = card;
		frame.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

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
		view.addJavascriptInterface(new Bridge(), "FourchanPost");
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
						+ " title=" + truncate(view.getTitle(), 120)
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
				WebViewCompat.addDocumentStartJavaScript(view, HOOK_JS, Collections.singleton("*"));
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
		FourchanBrowserSession.log("fourchan_web_dialog hook=" + hookInstalled
				+ " uaFp=" + FourchanBrowserSession.fingerprint(settings.getUserAgentString())
				+ " uaWebViewFp=" + FourchanBrowserSession.fingerprint(
						FourchanBrowserSession.webViewUserAgent())
				+ " board=" + board + " thread=" + thread
				+ " commentLen=" + comment.length()
				+ " name=" + (args.getString(EXTRA_NAME) != null)
				+ " email=" + (args.getString(EXTRA_EMAIL) != null)
				+ " password=" + (args.getString(EXTRA_PASSWORD) != null)
				+ " sage=" + args.getBoolean(EXTRA_SAGE));
		view.setAlpha(0f);
		frame.addView(view, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		dialog.setContentView(frame, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		Window window = dialog.getWindow();
		if (window != null) {
			window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
			WindowManager.LayoutParams attributes = window.getAttributes();
			attributes.dimAmount = 0.4f;
			window.setAttributes(attributes);
			window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
		}
		String url = "https://boards.4chan.org/" + board + "/thread/" + thread;
		dialogStartedAt = SystemClock.elapsedRealtime();
		pageLoadStartedAt = dialogStartedAt;
		FourchanBrowserSession.log("fourchan_web_load url=" + url);
		view.loadUrl(url);
		return dialog;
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
		cancelCaptchaRetry();
		cancelCaptchaCountdown();
		WebView view = webView;
		webView = null;
		if (view != null) {
			try {
				view.stopLoading();
				view.setWebChromeClient(null);
				view.setWebViewClient(new WebViewClient());
				view.removeJavascriptInterface("FourchanPost");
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
	}

	private void evaluateFill(WebView view, String url) {
		if (finished || submitted || webView != view) return;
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
		if (finished || webView != view) return;
		view.evaluateJavascript(PROBE_JS, value -> {
			String decoded = decodeJavascriptString(value);
			if (decoded == null) return;
			FourchanBrowserSession.log("fourchan_web_probe " + truncate(decoded, 700));
			try {
				JSONObject object = new JSONObject(decoded);
				String no = object.optString("no");
				String err = object.optString("err");
				String pageUrl = object.optString("url");
				boolean successText = object.optBoolean("successText");
				if (!StringUtils.isEmpty(no)) {
					finish(no);
					return;
				}
				if (successText) {
					finish("");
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
		if (view == null || finished || submitted) return;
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
		String event = name != null ? name : "";
		if ("postmessage".equals(event)) {
			// The twister carries base64 task images; log a summary instead of the whole blob.
			FourchanBrowserSession.log("fourchan_web_event name=postmessage "
					+ describeTwister(details));
		} else {
			FourchanBrowserSession.log("fourchan_web_event name=" + event
					+ " details=" + truncate(details, 6000));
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
					handlePostResponse(url, object.optInt("status", -1), object.optString("text"));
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
						captchaNextRequestAt = SystemClock.elapsedRealtime() + cd * 1000L;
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
					}
					return;
				}
				Matcher matcher = Pattern.compile("(\\d+)\\s*s").matcher(text);
				if (matcher.find()) {
					int seconds = Integer.parseInt(matcher.group(1));
					if (seconds > 0) {
						captchaNextRequestAt = SystemClock.elapsedRealtime() + seconds * 1000L;
						scheduleCaptchaRetry(Math.min(seconds + 1, 300), "load_countdown");
					}
				}
			} catch (JSONException | NumberFormatException ignored) {
				// The button is busy loading or has no countdown.
			}
		}
	}

	private void clickCaptchaLoad() {
		WebView view = webView;
		if (view == null || finished) return;
		captchaRequestedAt = SystemClock.elapsedRealtime();
		cancelCaptchaCountdown();
		statusPrefix = null;
		if (statusView != null) statusView.setText(R.string.fourchan_web_captcha_loading);
		view.evaluateJavascript("(function(){"
				+ "var b=window.FourchanPost;"
				+ "function r(n,d){try{if(b)b.event(n,JSON.stringify(d));}catch(e){}}"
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

	private void startCaptcha(JSONObject twister) {
		WebView view = webView;
		if (finished || view == null || captchaSolving) return;
		String challenge = twister.optString("challenge");
		cancelCaptchaRetry();
		cancelCaptchaCountdown();
		captchaExpiresAt = 0L;
		JSONArray tasks = twister.optJSONArray("tasks");
		int ttl = twister.optInt("ttl", -1);
		int cd = twister.optInt("cd", -1);
		long now = SystemClock.elapsedRealtime();
		if (cd > 0) {
			captchaNextRequestAt = now + cd * 1000L;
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
			captchaNextRequestAt = now + pcd * 1000L;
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
		captchaExpiresAt = ttl > 0 ? now + Math.max(1, ttl - 2) * 1000L : 0L;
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
					questionImage = decodeInlineImage(rawQuestion);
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
					if (first.getWidth() > first.getHeight() * 3 / 2) {
						columns = 1;
					}
				}
				String description = question;
				if (!StringUtils.isEmpty(captchaTaskHeader)) {
					long remaining = captchaExpiresAt > 0
							? Math.max(0L, (captchaExpiresAt - SystemClock.elapsedRealtime()) / 1000L) : 0L;
					String header = String.format(captchaTaskHeader, i + 1, tasks.length(),
							String.format(Locale.ROOT, "%d:%02d", remaining / 60, remaining % 60));
					description = StringUtils.isEmpty(question) ? header : header + "\n" + question;
				}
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
							items.toArray(new Bitmap[0]), description, questionImage);
				} finally {
					recycleBitmaps(items, questionImage);
				}
				if (choice == null || choice < 0) {
					FourchanBrowserSession.log("fourchan_web_task_cancelled index=" + i);
					ConcurrentUtils.HANDLER.post(this::cancelCaptcha);
					return;
				}
				FourchanBrowserSession.log("fourchan_web_task_choice index=" + i
						+ " choice=" + choice);
				answer.append(choice);
			}
			if (captchaExpiresAt > 0 && SystemClock.elapsedRealtime() > captchaExpiresAt) {
				FourchanBrowserSession.log("fourchan_web_captcha_expired answer=" + answer);
				ConcurrentUtils.HANDLER.post(this::reloadExpiredCaptcha);
				return;
			}
			String answerText = answer.toString();
			FourchanBrowserSession.log("fourchan_web_captcha_solved answer=" + answerText);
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
		if (finished) return;
		cancelCaptchaRetry();
		cancelCaptchaCountdown();
		captchaSolving = false;
		captchaChallenge = null;
		captchaExpiresAt = 0;
		FourchanBrowserSession.log("fourchan_web_captcha_cancelled");
		dismissAllowingStateLoss();
	}

	private void scheduleCaptchaRetry(int seconds, String reason) {
		scheduleCaptchaRetryAt(Math.max(1, seconds) * 1000L + 1000L, reason);
	}

	private void scheduleCaptchaRetryAt(long delayMs, String reason) {
		cancelCaptchaRetry();
		long delay = Math.max(1000L, delayMs);
		FourchanBrowserSession.log("fourchan_web_captcha_retry_scheduled delayMs=" + delay
				+ " reason=" + reason);
		captchaRetry = () -> {
			captchaRetry = null;
			if (finished) return;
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
		long delay = captchaNextRequestAt > now ? captchaNextRequestAt - now : 0L;
		scheduleCaptchaRetryAt(Math.max(1000L, delay + 1000L), reason);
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
				if (finished) return;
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
		if (finished || view == null) return;
		if (captchaExpiresAt > 0 && SystemClock.elapsedRealtime() > captchaExpiresAt) {
			reloadExpiredCaptcha();
			return;
		}
		cancelCaptchaCountdown();
		statusPrefix = null;
		answerSubmitAt = SystemClock.elapsedRealtime();
		Bundle args = requireArguments();
		String board = args.getString(EXTRA_BOARD, "");
		String thread = args.getString(EXTRA_THREAD, "");
		FourchanBrowserSession.log("fourchan_web_answer_submit board=" + board
				+ " challengeLen=" + challenge.length() + " answer=" + answer);
		if (statusView != null) statusView.setText(R.string.fourchan_web_sending);
		view.evaluateJavascript(buildSubmitScript(challenge, answer, board, thread),
				value -> FourchanBrowserSession.log("fourchan_web_answer_submit_js "
						+ truncate(value, 200)));
	}

	private String buildSubmitScript(String challenge, String answer, String board,
			String thread) {
		return SUBMIT_SCRIPT
				.replace("__CHALLENGE__", JSONObject.quote(challenge))
				.replace("__ANSWER__", JSONObject.quote(answer))
				.replace("__BOARD__", JSONObject.quote(board))
				.replace("__THREAD__", JSONObject.quote(thread));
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

	private void handlePostResponse(String url, int status, String text) {
		if (finished) return;
		if (answerSubmitAt > 0) {
			FourchanBrowserSession.log("fourchan_web_timing post_ms="
					+ (SystemClock.elapsedRealtime() - answerSubmitAt));
			answerSubmitAt = 0;
		}
		FourchanBrowserSession.log("fourchan_web_post_response status=" + status
				+ " len=" + (text != null ? text.length() : -1));
		if (StringUtils.isEmpty(text)) return;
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
		if (matcher.find()) {
			finish(matcher.group(2));
			return;
		}
		String error = extractErrorSpan(text);
		if (!StringUtils.isEmpty(error)) {
			handlePostFailure(error);
		}
	}

	private void handlePostFailure(String message) {
		showWebError(message);
		captchaSolving = false;
		captchaChallenge = null;
		captchaExpiresAt = 0;
		scheduleCaptchaReload("post_error");
	}

	private void reloadExpiredCaptcha() {
		if (finished) return;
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
		if (finished) return;
		statusViewSetText(StringUtils.isEmpty(statusPrefix) ? line : statusPrefix + "\n" + line);
	}

	private void statusViewSetText(String text) {
		if (statusView != null) statusView.setText(text);
	}

	private void finish(String postId) {
		if (finished) return;
		finished = true;
		FourchanBrowserSession.log("fourchan_web_posted pid=" + postId);
		try {
			Bundle result = new Bundle();
			result.putBoolean(RESULT_SUCCESS, true);
			result.putString(RESULT_POST_ID, postId);
			getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
		} catch (IllegalStateException e) {
			FourchanBrowserSession.log("fourchan_web_result_failed");
		}
		dismissAllowingStateLoss();
	}

	private void showWebError(String message) {
		if (finished) return;
		String text = StringUtils.isEmpty(message) ? getString(R.string.unknown_error) : message;
		FourchanBrowserSession.log("fourchan_web_error_text " + truncate(text, 400));
		showStatus(getString(R.string.fourchan_web_post_failed, text));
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
		if (text == null) return "";
		String value = text.replaceAll("(?is)<img\\b[^>]*>", " ")
				.replaceAll("(?is)</?(?:div|p|br|li|tr|td|ul|ol)\\b[^>]*>", " ")
				.replaceAll("(?is)<[^>]*>", "")
				.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
				.replace("&gt;", ">").replace("&quot;", "\"").replace("&#039;", "'")
				.replaceAll("\\s+", " ").trim();
		return value.length() > 400 ? value.substring(0, 400) + "…" : value;
	}

	private static Bitmap decodeInlineImage(String html) {
		if (StringUtils.isEmpty(html)) return null;
		Matcher matcher = INLINE_IMAGE.matcher(html);
		return matcher.find() ? decodeBitmap(matcher.group(1)) : null;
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
			+ "function report(n,d){try{var b=window.FourchanPost;if(!b)return;"
			+ "b.event(n,typeof d==='string'?d:JSON.stringify(d));}catch(e){}}"
			+ "function watch(u){return !!u&&(u.indexOf('/captcha')>=0||u.indexOf('/post')>=0);}"
			+ "var xo=XMLHttpRequest.prototype.open;"
			+ "XMLHttpRequest.prototype.open=function(m,u){"
			+ "this.__dshUrl=String(u||'');this.__dshMethod=m;return xo.apply(this,arguments);};"
			+ "var xs=XMLHttpRequest.prototype.send;"
			+ "XMLHttpRequest.prototype.send=function(b){var x=this,u=x.__dshUrl||'';"
			+ "if(watch(u)){report('xhr_start',{url:u,method:x.__dshMethod||'',"
			+ "bodyLen:b?String(b).length:0});"
			+ "x.addEventListener('loadend',function(){var t='';"
			+ "try{t=x.responseText||'';}catch(e){}"
			+ "report('xhr_done',{url:u,status:x.status,len:t.length,"
			+ "text:t.slice(0,12000)});});}"
			+ "return xs.apply(this,arguments);};"
			+ "var wf=window.fetch;"
			+ "if(wf){window.fetch=function(i,n){"
			+ "var u=typeof i==='string'?i:(i&&i.url)||'';"
			+ "if(!watch(u))return wf.apply(this,arguments);"
			+ "report('fetch_start',{url:u,method:(n&&n.method)||'GET'});"
			+ "return wf.apply(this,arguments).then(function(r){"
			+ "try{r.clone().text().then(function(t){report('fetch_done',{url:u,"
			+ "status:r.status,len:t.length,text:t.slice(0,12000)});}).catch(function(){});"
			+ "}catch(e){}return r;});};}"
			+ "window.addEventListener('message',function(e){try{var d=e.data;"
			+ "if(d&&d.twister)report('postmessage',d.twister);}catch(e){}},true);"
			+ "document.addEventListener('submit',function(e){try{var f=e.target;"
			+ "report('form_submit',{id:f.id||'',action:f.action||'',"
			+ "method:f.method||''});}catch(e){}},true);"
			+ "if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',"
			+ "function(){try{report('dom_ready',{url:location.href});}catch(e){}});}"
			+ "else{try{report('dom_ready',{url:location.href});}catch(e){}}"
			+ "report('hook_ready',{ua:navigator.userAgent});"
			+ "})();";

	private static final String FILL_SCRIPT = "(function(){"
			+ "var v=__VALUES__;var attempts=0;"
			+ "function report(n,d){try{var b=window.FourchanPost;if(!b)return;"
			+ "b.event(n,typeof d==='string'?d:JSON.stringify(d));}catch(e){}}"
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
			+ "var b=window.FourchanPost;"
			+ "function report(n,d){try{if(b)b.event(n,typeof d==='string'?d:JSON.stringify(d));}catch(e){}}"
			+ "function all(sel){try{return Array.prototype.slice.call("
			+ "document.querySelectorAll(sel));}catch(e){return [];}}"
			+ "function visible(el){if(!el)return false;try{var r=el.getBoundingClientRect();"
			+ "return r.width>0&&r.height>0;}catch(e){return false;}}"
			+ "function findTa(){var l=all('textarea[name=\"com\"],#com');"
			+ "for(var i=0;i<l.length;i++){if(visible(l[i]))return l[i];}return l[0]||null;}"
			+ "var ta=findTa();"
			+ "var form=ta?(ta.form||(ta.closest?ta.closest('form'):null)):null;"
			+ "if(!form){report('answer_submit_error',{reason:'no-form'});return;}"
			+ "var fd=new FormData(form);"
			+ "try{if(!fd.has('mode'))fd.set('mode','regist');"
			+ "if(!fd.has('resto'))fd.set('resto',__THREAD__);"
			+ "if(__CHALLENGE__)fd.set('t-challenge',__CHALLENGE__);"
			+ "if(__ANSWER__)fd.set('t-response',__ANSWER__);}catch(e){}"
			+ "var names=[];try{fd.forEach(function(v,k){"
			+ "names.push(k+':'+(typeof v==='string'?v.length:0));});}catch(e){}"
			+ "report('answer_submit_start',{fields:names});"
			+ "fetch('https://sys.4chan.org/'+__BOARD__+'/post',{method:'POST',body:fd,"
			+ "credentials:'include',headers:{'Accept':'application/json'}})"
			+ ".then(function(r){return r.text().then(function(t){"
			+ "report('answer_submit_response',{status:r.status,len:t.length,"
			+ "text:t.slice(0,4000)});});})"
			+ ".catch(function(e){report('answer_submit_failed',{error:String(e)});});"
			+ "})();";
}

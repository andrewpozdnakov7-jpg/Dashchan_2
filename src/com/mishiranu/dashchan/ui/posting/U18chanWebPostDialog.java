package com.mishiranu.dashchan.ui.posting;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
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
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.u18chan.U18chanBrowserSession;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.WebViewUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Submits a U-18Chan post with attachments through the real site form inside a WebView.
 *
 * <p>Cloudflare's WAF on u18chan.com rejects multipart image uploads from non-browser TLS/HTTP2
 * clients (OkHttp/HttpURLConnection) even when GET reads are unchallenged. Submitting through
 * Chromium WebView uses a real browser TLS/HTTP2 stack, passes Cloudflare seamlessly when
 * unchallenged, and displays Cloudflare's interactive check directly inside this dialog if one is
 * ever required.</p>
 */
public final class U18chanWebPostDialog extends DialogFragment {
	public static final String RESULT_KEY = "u18chan_post_result";
	public static final String RESULT_SUCCESS = "success";
	public static final String RESULT_THREAD_ID = "thread_id";
	public static final String RESULT_POST_ID = "post_id";
	public static final String RESULT_STARTED = "started";
	public static final String RESULT_ERROR = "error";

	private static final String EXTRA_BOARD = "board";
	private static final String EXTRA_THREAD = "thread";
	private static final String EXTRA_NAME = "name";
	private static final String EXTRA_EMAIL = "email";
	private static final String EXTRA_SUBJECT = "subject";
	private static final String EXTRA_COMMENT = "comment";
	private static final String EXTRA_PASSWORD = "password";
	private static final String EXTRA_SAGE = "sage";
	private static final String EXTRA_SPOILER = "spoiler";
	private static final String EXTRA_PATHS = "paths";
	private static final String EXTRA_NAMES = "names";
	private static final String EXTRA_MIMES = "mimes";
	private static final String STATE_SUBMIT_ATTEMPTED = "submit_attempted";

	private static final String UPLOAD_PATH_PREFIX = "/__dashchan_upload__/";
	private static final Pattern TOPIC_URL = Pattern.compile("/topic/([1-9][0-9]*)/?(?:#(?:p|post_|replybox_)?([1-9][0-9]*))?");

	private WebView webView;
	private LinearLayout progressCard;
	private TextView statusView;
	private ProgressBar progressBar;
	private boolean submitAttempted;
	private boolean formSubmitted;
	private boolean resultDelivered;
	private boolean stopped;
	private volatile long prevMaxPostId;
	private volatile long submitStartedAt;
	private Runnable timeoutRunnable;

	public static void show(FragmentManager manager, String board, String thread,
			String name, String email, String subject, String comment, String password,
			boolean sage, boolean spoiler,
			ArrayList<String> paths, ArrayList<String> names, ArrayList<String> mimes,
			String fingerprint, String attempt) {
		if (manager.isStateSaved()) return;
		U18chanWebPostDialog dialog = new U18chanWebPostDialog();
		Bundle args = new Bundle();
		args.putString(EXTRA_BOARD, U18chanBrowserSession.sanitizeBoardName(board));
		args.putString(EXTRA_THREAD, thread);
		args.putString(EXTRA_NAME, name);
		args.putString(EXTRA_EMAIL, email);
		args.putString(EXTRA_SUBJECT, subject);
		args.putString(EXTRA_COMMENT, comment);
		args.putString(EXTRA_PASSWORD, password);
		args.putBoolean(EXTRA_SAGE, sage);
		args.putBoolean(EXTRA_SPOILER, spoiler);
		args.putStringArrayList(EXTRA_PATHS, paths);
		args.putStringArrayList(EXTRA_NAMES, names);
		args.putStringArrayList(EXTRA_MIMES, mimes);
		args.putString(ReplyReceipt.FINGERPRINT, fingerprint);
		args.putString(ReplyReceipt.ATTEMPT, attempt);
		dialog.setArguments(args);
		dialog.show(manager, "u18chan-web-post");
	}

	@Override
	public void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		Bundle args = getArguments();
		ArrayList<String> paths = args != null ? args.getStringArrayList(EXTRA_PATHS) : null;
		PreparedReplyFiles.handoff(this, paths, savedInstanceState == null);
	}

	@SuppressLint("SetJavaScriptEnabled")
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

		WebView view = new WebView(context.getApplicationContext());
		view.setVisibility(View.INVISIBLE);
		frame.addView(view, new FrameLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		webView = view;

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
		card.addView(statusView, new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

		progressBar = new ProgressBar(context);
		LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		progressParams.topMargin = Math.round(12f * density);
		card.addView(progressBar, progressParams);

		Button close = new Button(context);
		close.setText(R.string.close);
		close.setOnClickListener(v -> {
			stopped = true;
			dismissAllowingStateLoss();
		});
		LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		closeParams.topMargin = Math.round(8f * density);
		card.addView(close, closeParams);

		progressCard = card;
		frame.addView(card, new FrameLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

		boolean restoredSubmitted = savedInstanceState != null
				&& savedInstanceState.getBoolean(STATE_SUBMIT_ATTEMPTED, false);
		if (restoredSubmitted) {
			stopped = true;
			statusView.setText(R.string.fourchan_web_result_unconfirmed);
			progressBar.setVisibility(View.GONE);
			dialog.setContentView(frame, new ViewGroup.LayoutParams(
					ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
			applyDialogWindow(dialog);
			return dialog;
		}

		WebSettings settings = view.getSettings();
		WebViewUtils.configureCommonSettings(settings);
		settings.setJavaScriptEnabled(true);
		settings.setDomStorageEnabled(true);
		settings.setUseWideViewPort(true);
		settings.setLoadWithOverviewMode(true);
		String ua = U18chanBrowserSession.webViewUserAgent();
		if (!StringUtils.isEmpty(ua)) {
			settings.setUserAgentString(ua);
		}
		CookieManager cookieManager = CookieManager.getInstance();
		cookieManager.setAcceptCookie(true);
		cookieManager.setAcceptThirdPartyCookies(view, true);

		view.setWebChromeClient(new WebChromeClient());
		view.setWebViewClient(new PostWebViewClient());
		view.addJavascriptInterface(new Object() {
			@JavascriptInterface
			public void onBeforeSubmit(long maxId) {
				prevMaxPostId = Math.max(prevMaxPostId, maxId);
				submitStartedAt = System.currentTimeMillis();
			}

			@JavascriptInterface
			public void onResult(String jsonStr) {
				ConcurrentUtils.HANDLER.post(() -> handleProbeJson(jsonStr));
			}

			@JavascriptInterface
			public void onError(String message) {
				ConcurrentUtils.HANDLER.post(() -> deliverError(
						!StringUtils.isEmpty(message) ? message : getString(R.string.unknown_error)));
			}
		}, "U18PostBridge");

		dialog.setContentView(frame, new ViewGroup.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		applyDialogWindow(dialog);

		startTimeout();
		view.loadUrl(targetPageUrl());
		return dialog;
	}

	private void applyDialogWindow(Dialog dialog) {
		Window window = dialog.getWindow();
		if (window != null) {
			window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
			window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
		}
	}

	@Override
	public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putBoolean(STATE_SUBMIT_ATTEMPTED, submitAttempted);
	}

	@Override
	public void onDestroyView() {
		clearTimeout();
		if (webView != null) {
			webView.stopLoading();
			ViewGroup parent = (ViewGroup) webView.getParent();
			if (parent != null) parent.removeView(webView);
			webView.destroy();
			webView = null;
		}
		super.onDestroyView();
	}

	private String targetPageUrl() {
		Bundle args = requireArguments();
		String board = U18chanBrowserSession.sanitizeBoardName(args.getString(EXTRA_BOARD));
		String thread = args.getString(EXTRA_THREAD);
		if (!StringUtils.isEmpty(thread)) {
			return "https://u18chan.com/board/u18chan/" + board + "/topic/" + thread;
		}
		return "https://u18chan.com/board/u18chan/" + board + "/";
	}

	private void startTimeout() {
		clearTimeout();
		timeoutRunnable = () -> {
			if (!resultDelivered && !stopped && isAdded()) {
				stopped = true;
				if (statusView != null) statusView.setText(R.string.fourchan_web_result_unconfirmed);
				if (progressBar != null) progressBar.setVisibility(View.GONE);
				if (progressCard != null) progressCard.setVisibility(View.VISIBLE);
				if (webView != null) webView.setVisibility(View.INVISIBLE);
			}
		};
		ConcurrentUtils.HANDLER.postDelayed(timeoutRunnable, 90_000L);
	}

	private void clearTimeout() {
		if (timeoutRunnable != null) {
			ConcurrentUtils.HANDLER.removeCallbacks(timeoutRunnable);
			timeoutRunnable = null;
		}
	}

	private void showWebViewForChallenge() {
		if (webView != null) webView.setVisibility(View.VISIBLE);
		if (progressCard != null) progressCard.setVisibility(View.GONE);
	}

	private void showSendingCard() {
		if (webView != null) webView.setVisibility(View.INVISIBLE);
		if (progressCard != null) progressCard.setVisibility(View.VISIBLE);
	}

	private void deliverSuccess(String threadId, String postId) {
		if (resultDelivered || stopped || !isAdded()) return;
		resultDelivered = true;
		clearTimeout();
		Bundle args = requireArguments();
		Bundle result = ReplyReceipt.result(args);
		result.putBoolean(RESULT_SUCCESS, true);
		result.putString(RESULT_THREAD_ID, threadId);
		result.putString(RESULT_POST_ID, postId);
		result.putLong(RESULT_STARTED, submitStartedAt > 0L ? submitStartedAt : System.currentTimeMillis());
		getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
		dismissAllowingStateLoss();
	}

	private void deliverError(String message) {
		if (resultDelivered || stopped || !isAdded()) return;
		resultDelivered = true;
		clearTimeout();
		Bundle result = new Bundle();
		result.putBoolean(RESULT_SUCCESS, false);
		result.putString(RESULT_ERROR, message);
		getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
		dismissAllowingStateLoss();
	}

	private void submitFormInWebView(WebView view) {
		Bundle args = requireArguments();
		ArrayList<String> names = args.getStringArrayList(EXTRA_NAMES);
		ArrayList<String> mimes = args.getStringArrayList(EXTRA_MIMES);
		JSONObject payload = new JSONObject();
		try {
			payload.put("topicid", StringUtils.isEmpty(args.getString(EXTRA_THREAD)) ? "0" : args.getString(EXTRA_THREAD));
			payload.put("name", StringUtils.emptyIfNull(args.getString(EXTRA_NAME)));
			payload.put("email", args.getBoolean(EXTRA_SAGE)
					? "sage" : StringUtils.emptyIfNull(args.getString(EXTRA_EMAIL)));
			payload.put("subject", StringUtils.emptyIfNull(args.getString(EXTRA_SUBJECT)));
			payload.put("comment", StringUtils.emptyIfNull(args.getString(EXTRA_COMMENT)));
			payload.put("password", StringUtils.emptyIfNull(args.getString(EXTRA_PASSWORD)));
			payload.put("spoiler", args.getBoolean(EXTRA_SPOILER));
			JSONArray filesJson = new JSONArray();
			if (names != null && mimes != null) {
				int count = Math.min(names.size(), mimes.size());
				for (int i = 0; i < count; i++) {
					JSONObject fileObj = new JSONObject();
					fileObj.put("index", i);
					fileObj.put("name", names.get(i));
					fileObj.put("mime", mimes.get(i));
					filesJson.put(fileObj);
				}
			}
			payload.put("files", filesJson);
		} catch (JSONException e) {
			deliverError("Failed to prepare post payload");
			return;
		}

		submitAttempted = true;
		formSubmitted = true;
		String script = "(async () => {"
				+ "const p = " + payload.toString() + ";"
				+ "const form = document.getElementById('replyform');"
				+ "if (!form) { U18PostBridge.onError('Reply form not found on page'); return; }"
				+ "const setVal = (sel, v) => { const el = form.querySelector(sel); if (el) el.value = v; };"
				+ "setVal('input[name=\"topicid\"]', p.topicid);"
				+ "setVal('input[name=\"editid\"]', '0');"
				+ "setVal('input[name=\"st\"]', '');"
				+ "setVal('input[name=\"name\"]', p.name);"
				+ "setVal('input[name=\"email\"]', p.email);"
				+ "setVal('input[name=\"subject\"]', p.subject);"
				+ "setVal('textarea[name=\"comment\"]', p.comment);"
				+ "if (p.password) setVal('input[name=\"password\"]', p.password);"
				+ "const sp = form.querySelector('input[name=\"isSpoiler\"]');"
				+ "if (sp) sp.checked = !!p.spoiler;"
				+ "for (let i = 0; i < p.files.length; i++) {"
				+ "  const meta = p.files[i];"
				+ "  const resp = await fetch('" + UPLOAD_PATH_PREFIX + "' + meta.index);"
				+ "  if (!resp.ok) { U18PostBridge.onError('Failed to read attachment #' + (i + 1)); return; }"
				+ "  const blob = await resp.blob();"
				+ "  const dt = new DataTransfer();"
				+ "  dt.items.add(new File([blob], meta.name, { type: meta.mime || 'application/octet-stream' }));"
				+ "  const input = form.querySelector('input[name=\"file' + (i + 1) + '\"]');"
				+ "  if (!input) { U18PostBridge.onError('Missing file input #' + (i + 1)); return; }"
				+ "  input.files = dt.files;"
				+ "}"
				+ "let maxId = parseInt(p.topicid, 10) || 0;"
				+ "document.querySelectorAll('td.ReplyBox[id^=\"replybox_\"]').forEach(el => {"
				+ "  const n = parseInt(el.id.replace('replybox_', ''), 10); if (n > maxId) maxId = n;"
				+ "});"
				+ "document.querySelectorAll('div[id^=\"Thread\"][id$=\"Table\"]').forEach(el => {"
				+ "  const n = parseInt(el.id.replace(/^Thread/, '').replace(/Table$/, ''), 10); if (n > maxId) maxId = n;"
				+ "});"
				+ "document.querySelectorAll('input[type=\"checkbox\"][name^=\"post_\"]').forEach(el => {"
				+ "  const n = parseInt(el.name.replace('post_', ''), 10); if (n > maxId) maxId = n;"
				+ "});"
				+ "U18PostBridge.onBeforeSubmit(maxId);"
				+ "HTMLFormElement.prototype.submit.call(form);"
				+ "})().catch(e => U18PostBridge.onError(String(e)));";

		view.evaluateJavascript(script, null);
	}

	private void inspectPostResult(WebView view, String url) {
		Bundle args = requireArguments();
		String board = U18chanBrowserSession.sanitizeBoardName(args.getString(EXTRA_BOARD));
		String requestedThread = StringUtils.emptyIfNull(args.getString(EXTRA_THREAD));
		long prevMax = prevMaxPostId;

		String probe = "(async () => {"
				+ "const err = document.querySelector('.ErrorMessage');"
				+ "if (err) { U18PostBridge.onResult(JSON.stringify({ error: err.textContent.replace('[Go Back]', '').trim() })); return; }"
				+ "const meta = document.querySelector('meta[http-equiv=\"refresh\" i]');"
				+ "if (meta) { U18PostBridge.onResult(JSON.stringify({ hasMetaRefresh: true })); return; }"
				+ "const href = location.href;"
				+ "const reqThread = " + JSONObject.quote(requestedThread) + ";"
				+ "const prevMax = " + prevMax + ";"
				+ "const findMax = (root, sel, stripFn) => {"
				+ "  let best = 0;"
				+ "  if (!root) return 0;"
				+ "  root.querySelectorAll(sel).forEach(el => {"
				+ "    const n = parseInt(stripFn(el), 10);"
				+ "    if (n > best) best = n;"
				+ "  });"
				+ "  return best;"
				+ "};"
				+ "let newPostId = '';"
				+ "let newThreadId = '';"
				+ "const hashMatch = href.match(/#(?:p|post_|replybox_)?([1-9][0-9]*)$/);"
				+ "if (hashMatch) newPostId = hashMatch[1];"
				+ "if (reqThread) {"
				+ "  if (!newPostId) {"
				+ "    const isThreadPage = href.includes('/topic/' + reqThread) || !!document.getElementById('FirstPost');"
				+ "    const scope = isThreadPage ? document : document.getElementById('Thread' + reqThread + 'Table');"
				+ "    if (scope) {"
				+ "      const best = findMax(scope, 'td.ReplyBox[id^=\"replybox_\"]', el => el.id.replace('replybox_', ''));"
				+ "      if (best > prevMax) newPostId = String(best);"
				+ "    }"
				+ "  }"
				+ "  if (!newPostId) {"
				+ "    try {"
				+ "      const r = await fetch('/board/u18chan/" + board + "/topic/' + reqThread, { cache: 'no-store', credentials: 'same-origin' });"
				+ "      const html = await r.text();"
				+ "      let best = 0;"
				+ "      const re = /id=[\"']replybox_([1-9][0-9]*)[\"']/g;"
				+ "      let m;"
				+ "      while ((m = re.exec(html)) !== null) {"
				+ "        const n = parseInt(m[1], 10); if (n > best) best = n;"
				+ "      }"
				+ "      if (best > prevMax) newPostId = String(best);"
				+ "    } catch (e) {}"
				+ "  }"
				+ "} else {"
				+ "  const topicMatch = href.match(/\\/topic\\/([1-9][0-9]*)/);"
				+ "  if (topicMatch) {"
				+ "    newThreadId = topicMatch[1];"
				+ "    newPostId = newThreadId;"
				+ "  } else {"
				+ "    const best = findMax(document, 'div[id^=\"Thread\"][id$=\"Table\"]', el => el.id.replace(/^Thread/, '').replace(/Table$/, ''));"
				+ "    if (best > prevMax) { newThreadId = String(best); newPostId = newThreadId; }"
				+ "  }"
				+ "}"
				+ "U18PostBridge.onResult(JSON.stringify({"
				+ "  href,"
				+ "  newThreadId,"
				+ "  newPostId,"
				+ "  hasFirstPost: !!document.getElementById('FirstPost')"
				+ "}));"
				+ "})().catch(() => U18PostBridge.onResult(JSON.stringify({ href: location.href })));";

		view.evaluateJavascript(probe, null);
	}

	private void handleProbeJson(String jsonStr) {
		if (stopped || resultDelivered || !isAdded() || StringUtils.isEmpty(jsonStr)) return;
		try {
			JSONObject obj = new JSONObject(jsonStr);
			String error = obj.optString("error", "").trim();
			if (!error.isEmpty()) {
				deliverError(error);
				return;
			}
			if (obj.optBoolean("hasMetaRefresh", false)) {
				return;
			}
			String href = obj.optString("href", "");
			Bundle args = requireArguments();
			String requestedThread = args.getString(EXTRA_THREAD);
			boolean isReply = !StringUtils.isEmpty(requestedThread);
			String newPostId = StringUtils.nullIfEmpty(obj.optString("newPostId", ""));
			String newThreadId = StringUtils.nullIfEmpty(obj.optString("newThreadId", ""));

			Matcher topicMatcher = TOPIC_URL.matcher(href);
			if (topicMatcher.find()) {
				String threadId = topicMatcher.group(1);
				String fragmentPostId = topicMatcher.group(2);
				String postId = !StringUtils.isEmpty(fragmentPostId) ? fragmentPostId
						: (newPostId != null ? newPostId : (isReply ? null : threadId));
				deliverSuccess(threadId, postId);
				return;
			}
			if (obj.optBoolean("hasFirstPost", false) && isReply) {
				deliverSuccess(requestedThread, newPostId);
				return;
			}
			if (!href.contains("/post")) {
				String threadId = isReply ? requestedThread : newThreadId;
				deliverSuccess(threadId, newPostId != null ? newPostId : (isReply ? null : threadId));
			}
		} catch (JSONException ignored) {}
	}

	private final class PostWebViewClient extends WebViewClient {
		@Override
		public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
			Uri uri = request.getUrl();
			if (uri != null && U18chanBrowserSession.isSite(uri)) {
				String path = uri.getPath();
				if (path != null && path.startsWith(UPLOAD_PATH_PREFIX)) {
					try {
						int index = Integer.parseInt(path.substring(UPLOAD_PATH_PREFIX.length()));
						Bundle args = getArguments();
						ArrayList<String> paths = args != null ? args.getStringArrayList(EXTRA_PATHS) : null;
						ArrayList<String> mimes = args != null ? args.getStringArrayList(EXTRA_MIMES) : null;
						if (paths != null && index >= 0 && index < paths.size()) {
							File file = new File(paths.get(index));
							String mime = mimes != null && index < mimes.size()
									? mimes.get(index) : "application/octet-stream";
							HashMap<String, String> headers = new HashMap<>();
							headers.put("Cache-Control", "no-store");
							return new WebResourceResponse(mime, null, 200, "OK", headers, new FileInputStream(file));
						}
					} catch (NumberFormatException | IOException ignored) {}
					return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
							Collections.emptyMap(), null);
				}
			}
			return super.shouldInterceptRequest(view, request);
		}

		@Override
		public void onPageFinished(WebView view, String url) {
			if (stopped || resultDelivered || !isAdded() || view != webView || url == null) return;
			Uri uri = Uri.parse(url);
			if (!U18chanBrowserSession.isSite(uri)) return;
			if (U18chanBrowserSession.isChallengeTitle(view.getTitle())) {
				showWebViewForChallenge();
				return;
			}
			U18chanBrowserSession.storeCookies(url);
			showSendingCard();
			if (!formSubmitted) {
				submitFormInWebView(view);
			} else {
				inspectPostResult(view, url);
			}
		}

		@Override
		public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
			if (request.isForMainFrame() && !stopped && !resultDelivered && isAdded()) {
				deliverError(error != null && error.getDescription() != null
						? error.getDescription().toString() : getString(R.string.unknown_error));
			}
		}

		@Override
		public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
			if (view == webView) {
				ViewGroup parent = (ViewGroup) view.getParent();
				if (parent != null) parent.removeView(view);
				view.destroy();
				webView = null;
			}
			deliverError(getString(R.string.unknown_error));
			return true;
		}
	}
}

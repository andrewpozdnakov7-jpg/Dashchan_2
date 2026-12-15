package com.mishiranu.dashchan.ui.posting;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.fragment.app.FragmentManager;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.soyjak.SoyjakChanConfiguration;
import com.mishiranu.dashchan.chan.soyjak.SoyjakDiagnostics;
import com.mishiranu.dashchan.content.AdvancedPreferences;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.storage.SoyjakPendingMediaStorage;
import com.mishiranu.dashchan.ui.MainActivity;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.WebViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A small CAPTCHA-only posting window for Soyjak.
 *
 * <p>The real thread page is loaded in the WebView in the background, its post form is filled
 * with the draft and the site itself is hidden with CSS. Three site requirements have to be
 * satisfied before {@code /post.php} accepts the message:</p>
 *
 * <ul>
 *     <li>the {@code integrity-v3} WebAssembly token,</li>
 *     <li>a real user interaction in the page (sticky user activation),</li>
 *     <li>a user agent without the WebView marker. The site rejects tokens and requests
 *     belonging to an embedded WebView, so the dialog presents itself as mobile Chrome.</li>
 * </ul>
 *
 * <p>Because the Chrome user agent no longer matches the clearance cookie obtained by the
 * native bridge, Cloudflare may require its check again. In that case the page (or a Turnstile
 * widget inside the same dialog) is shown, and the post is retried after the check.</p>
 */
public final class SoyjakPostChallenge extends DialogFragment {
	private static final String EXTRA_BOARD = "board";
	private static final String EXTRA_THREAD = "thread";
	private static final String EXTRA_SUBJECT = "subject";
	private static final String EXTRA_COMMENT = "comment";
	private static final String EXTRA_EMAIL = "email";
	private static final String EXTRA_PASSWORD = "password";
	private static final String EXTRA_SAGE = "sage";
	private static final String EXTRA_SCENE = "scene";
	private static final String EXTRA_ATTACHMENT_PATHS = "attachment_paths";
	private static final String EXTRA_ATTACHMENT_NAMES = "attachment_names";
	private static final String EXTRA_ATTACHMENT_MIMES = "attachment_mimes";
	private static final String EXTRA_ATTACHMENT_SIZES = "attachment_sizes";
	private static final String STATE_ATTEMPT_STARTED = "attempt_started";
	private static final String STATE_FAILED = "terminal_failed";
	private static final String STATE_FAILED_MESSAGE = "terminal_message";
	public static final String RESULT_KEY = "soyjak_post_result";
	public static final String RESULT_POST_ID = "post_id";

	public static void show(FragmentManager manager, String board, String thread, String subject,
			String comment, String email, String password, boolean sage) {
		show(manager, board, thread, subject, comment, email, password, sage,
				null, null, null, null, null, null);
	}

	public static void show(FragmentManager manager, String board, String thread, String subject,
			String comment, String email, String password, boolean sage,
			ArrayList<String> attachmentPaths, ArrayList<String> attachmentNames,
			ArrayList<String> attachmentMimes, long[] attachmentSizes,
			String fingerprint, String attempt) {
		if (manager.isStateSaved()) return;
		SoyjakPostChallenge dialog = new SoyjakPostChallenge();
		Bundle args = new Bundle();
		args.putString(EXTRA_BOARD, board);
		args.putString(EXTRA_THREAD, thread);
		if (!isManualWebViewControl()) {
			args.putString(EXTRA_SCENE, SoyjakPostArtwork.next().key);
			args.putString(EXTRA_SUBJECT, subject);
			args.putString(EXTRA_COMMENT, comment);
			args.putString(EXTRA_EMAIL, email);
			args.putString(EXTRA_PASSWORD, password);
			args.putBoolean(EXTRA_SAGE, sage);
			args.putStringArrayList(EXTRA_ATTACHMENT_PATHS, attachmentPaths);
			args.putStringArrayList(EXTRA_ATTACHMENT_NAMES, attachmentNames);
			args.putStringArrayList(EXTRA_ATTACHMENT_MIMES, attachmentMimes);
			args.putLongArray(EXTRA_ATTACHMENT_SIZES, attachmentSizes);
			args.putString(ReplyReceipt.FINGERPRINT, fingerprint);
			args.putString(ReplyReceipt.ATTEMPT, attempt);
		}
		dialog.setArguments(args);
		dialog.show(manager, "soyjak-post-challenge");
	}

	/**
	 * Present the dialog as a desktop Chrome on Windows. The site's integrity check rejects
	 * Android (including real Chrome for Android), but accepts desktop Chrome.
	 */
	private static String toDesktopUserAgent(String source) {
		String major = "143";
		if (!StringUtils.isEmpty(source)) {
			int index = source.indexOf("Chrome/");
			if (index >= 0) {
				int dot = source.indexOf('.', index + 7);
				if (dot > index + 7) major = source.substring(index + 7, dot);
			}
		}
		return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
				+ "(KHTML, like Gecko) Chrome/" + major + ".0.0.0 Safari/537.36";
	}

	private static String readDebugFile(Context context, String name) {
		try {
			java.io.File dir = context.getExternalFilesDir(null);
			if (dir == null) return null;
			java.io.File file = new java.io.File(dir, name);
			if (!file.isFile()) return null;
			java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
			try (java.io.FileInputStream input = new java.io.FileInputStream(file)) {
				byte[] buffer = new byte[8192];
				int count;
				while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
			}
			String text = new String(output.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).trim();
			return text.isEmpty() ? null : text;
		} catch (Exception e) {
			return null;
		}
	}

	// Manual stock-WebView test, controlled by the Soyjak forum setting.
	// Never report success to the native composer.
	static boolean isManualWebViewControl() {
		Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
		return chan != null && chan.configuration instanceof SoyjakChanConfiguration
				&& ((SoyjakChanConfiguration) chan.configuration).isManualWebViewControlEnabled();
	}

	private static boolean isNativePostEnabled() {
		Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
		return chan != null && chan.configuration instanceof SoyjakChanConfiguration
				&& ((SoyjakChanConfiguration) chan.configuration).isNativePostEnabled();
	}

	private static boolean isExtraReceiptProbeEnabled() {
		Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
		return chan != null && chan.configuration instanceof SoyjakChanConfiguration
				&& ((SoyjakChanConfiguration) chan.configuration).isExtraReceiptProbeEnabled();
	}

	private static boolean isNativeIntegrityEnabled() {
		Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
		return chan != null && chan.configuration instanceof SoyjakChanConfiguration
				&& ((SoyjakChanConfiguration) chan.configuration).isNativeIntegrityEnabled();
	}

	private static boolean isQuietPostEnabled() {
		Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
		return chan != null && chan.configuration instanceof SoyjakChanConfiguration
				&& ((SoyjakChanConfiguration) chan.configuration).isQuietPostEnabled();
	}

	private static final OkHttpClient INTEGRITY_CLIENT = new OkHttpClient.Builder()
			.connectTimeout(15, TimeUnit.SECONDS)
			.readTimeout(30, TimeUnit.SECONDS)
			.writeTimeout(30, TimeUnit.SECONDS)
			.build();

	private WebView manualView;
	private WebView postView;
	private LinearLayout progressCard;
	private SoyjakPostSceneView sceneView;
	private TextView failureMessageView;
	private Button failureCloseButton;
	private String sceneKey;
	private boolean terminal;
	private boolean terminalFailed;
	private String terminalMessage;
	private boolean attemptStarted;
	private boolean suppressInjection;
	private final ArrayList<AttachmentSpec> attachments = new ArrayList<>();
	private String attachmentUnavailableMessage;
	private String attachmentNotAllowedMessage;
	private String attachmentTooManyMessage;

	private static final class AttachmentSpec {
		final String path;
		final String name;
		final String mime;
		final long size;

		AttachmentSpec(String path, String name, String mime, long size) {
			this.path = path;
			this.name = name;
			this.mime = mime;
			this.size = size;
		}
	}

	private static boolean isManualOrigin(Uri uri) {
		return uri != null && "https".equalsIgnoreCase(uri.getScheme())
				&& "soyjak.st".equalsIgnoreCase(uri.getHost())
				&& (uri.getPort() == -1 || uri.getPort() == 443);
	}

	private static boolean isManualPost(WebResourceRequest request) {
		Uri uri = request.getUrl();
		return "POST".equalsIgnoreCase(request.getMethod()) && isManualOrigin(uri)
				&& "/post.php".equals(uri.getPath());
	}

	private Dialog createManualDialog(Context context) {
		Bundle args = requireArguments();
		String board = args.getString(EXTRA_BOARD);
		String thread = args.getString(EXTRA_THREAD);
		Uri.Builder url = new Uri.Builder().scheme("https").authority("soyjak.st")
				.appendPath(StringUtils.isEmpty(board) ? "soy" : board);
		if (StringUtils.isEmpty(thread)) url.appendPath("");
		else url.appendPath("thread").appendPath(thread + ".html");

		Dialog dialog = new Dialog(context);
		dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
		dialog.setCanceledOnTouchOutside(false);
		LinearLayout root = new LinearLayout(context);
		root.setOrientation(LinearLayout.VERTICAL);
		LinearLayout bar = new LinearLayout(context);
		bar.setGravity(Gravity.CENTER_VERTICAL);
		TextView label = new TextView(context);
		int pad = (int) (12 * context.getResources().getDisplayMetrics().density);
		label.setPadding(pad, 0, pad, 0);
		label.setText(context.getString(R.string.soyjak_manual_webview_title));
		bar.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		android.widget.Button close = new android.widget.Button(context);
		close.setText(context.getString(R.string.soyjak_manual_webview_close));
		close.setOnClickListener(v -> dismissAllowingStateLoss());
		bar.addView(close);
		root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));

		WebView view = new WebView(context);
		manualView = view;
		WebSettings settings = view.getSettings();
		// configureCommonSettings also overrides the UA. Use the provider default here.
		settings.setAllowFileAccess(false);
		settings.setAllowContentAccess(false);
		settings.setJavaScriptEnabled(true);
		settings.setDomStorageEnabled(true);
		view.setWebChromeClient(new android.webkit.WebChromeClient());
		view.setWebViewClient(new WebViewClient() {
			@Override
			public boolean shouldOverrideUrlLoading(WebView webView, WebResourceRequest request) {
				if (!request.isForMainFrame() || isManualOrigin(request.getUrl())) return false;
				label.setText(context.getString(R.string.soyjak_manual_webview_external_blocked));
				SoyjakDiagnostics.event("manual_external_blocked", "main=true");
				return true;
			}

			@Override
			public WebResourceResponse shouldInterceptRequest(WebView webView, WebResourceRequest request) {
				if (isManualPost(request)) SoyjakDiagnostics.event("manual_post_seen", "method=POST");
				return null;
			}

			@Override
			public void onReceivedHttpError(WebView webView, WebResourceRequest request,
					WebResourceResponse response) {
				if (request.isForMainFrame() || isManualPost(request)) {
					SoyjakDiagnostics.event("manual_http_error", "post=" + isManualPost(request)
							+ " status=" + response.getStatusCode());
				}
			}

			@Override
			public void onReceivedError(WebView webView, WebResourceRequest request,
					android.webkit.WebResourceError error) {
				if (request.isForMainFrame() || isManualPost(request)) {
					SoyjakDiagnostics.event("manual_load_error", "post=" + isManualPost(request)
							+ " code=" + error.getErrorCode());
				}
			}
		});
		root.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
		dialog.setContentView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		SoyjakDiagnostics.event("manual_open", "mode=stock_webview thread=" + !StringUtils.isEmpty(thread));
		view.loadUrl(url.build().toString());
		return dialog;
	}

	@Override
	public void onDestroyView() {
		terminal = true;
		WebView posting = postView;
		postView = null;
		if (posting != null) {
			posting.stopLoading();
			posting.setWebChromeClient(null);
			posting.setWebViewClient(new WebViewClient());
			posting.removeJavascriptInterface("SoyjakPost");
			if (posting.getParent() instanceof ViewGroup parent) parent.removeView(posting);
			posting.destroy();
		}
		WebView view = manualView;
		manualView = null;
		if (view != null) {
			view.stopLoading();
			view.setWebChromeClient(null);
			view.setWebViewClient(new WebViewClient());
			if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
			view.destroy();
			SoyjakDiagnostics.event("manual_closed", "result=unverified");
		}
		if (sceneView != null) {
			sceneView.release();
			sceneView = null;
		}
		progressCard = null;
		failureMessageView = null;
		failureCloseButton = null;
		super.onDestroyView();
	}

	@Override
	public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putBoolean(STATE_ATTEMPT_STARTED, attemptStarted);
		if (terminalFailed) {
			outState.putBoolean(STATE_FAILED, true);
			outState.putString(STATE_FAILED_MESSAGE, terminalMessage);
		}
	}

	@Override
	public void onCancel(@NonNull DialogInterface dialog) {
		// Back and outside cancellation never mean that the server rejected the post.
		terminal = true;
		super.onCancel(dialog);
	}

	@NonNull
	@Override
	public Dialog onCreateDialog(Bundle savedInstanceState) {
		Context context = requireContext();
		if (isManualWebViewControl()) return createManualDialog(context);
		attachmentUnavailableMessage = context.getString(R.string.soyjak_attachment_unavailable);
		attachmentNotAllowedMessage = context.getString(R.string.soyjak_attachment_not_allowed);
		attachmentTooManyMessage = context.getString(R.string.soyjak_attachment_too_many);
		ArrayList<String> retainedPaths = getArguments() != null
				? getArguments().getStringArrayList(EXTRA_ATTACHMENT_PATHS) : null;
		PreparedReplyFiles.handoff(this, retainedPaths, savedInstanceState == null);
		readAttachments(getArguments());

		Bundle arguments = getArguments();
		SoyjakPostArtwork scene = SoyjakPostArtwork.fromKey(arguments != null
				? arguments.getString(EXTRA_SCENE) : null);
		sceneKey = scene.key;
		boolean restoredFailure = savedInstanceState != null
				&& savedInstanceState.getBoolean(STATE_FAILED, false);
		if (savedInstanceState != null) {
			attemptStarted = savedInstanceState.getBoolean(STATE_ATTEMPT_STARTED, false);
			if (restoredFailure) {
				terminal = true;
				terminalFailed = true;
				terminalMessage = savedInstanceState.getString(STATE_FAILED_MESSAGE);
			}
		}
		suppressInjection = attemptStarted;
		try {
			PackageInfo webViewPackage = WebView.getCurrentWebViewPackage();
			SoyjakDiagnostics.event("post_webview_pkg", webViewPackage != null
					? webViewPackage.packageName + " " + webViewPackage.versionName
							+ " code=" + webViewPackage.getLongVersionCode()
					: "none");
			String defaultUserAgent = WebSettings.getDefaultUserAgent(context);
			SoyjakDiagnostics.event("post_webview_ua_default", "len=" + defaultUserAgent.length()
					+ " ua=" + defaultUserAgent);
		} catch (RuntimeException ignored) {}
		WebView webView = new WebView(context);
		postView = webView;
		webView.setBackgroundColor(Color.WHITE);
		webView.setAlpha(0f);
		WebSettings settings = webView.getSettings();
		WebViewUtils.configureCommonSettings(settings);
		settings.setJavaScriptEnabled(true);
		settings.setDomStorageEnabled(true);
		String appUserAgent = AdvancedPreferences.getUserAgent(SoyjakDiagnostics.CHAN_NAME);
		String userAgent = StringUtils.isEmpty(appUserAgent) ? appUserAgent
				: appUserAgent.replace("; wv)", ")").replace(" Version/4.0", "");
		if (!StringUtils.isEmpty(userAgent)) settings.setUserAgentString(userAgent);

		SoyjakDiagnostics.event("post_webview_ua", "mobile=true prefLen="
				+ (appUserAgent != null ? appUserAgent.length() : -1)
				+ " finalLen=" + (userAgent != null ? userAgent.length() : -1)
				+ " final=" + (userAgent != null ? userAgent : "none"));
		float density = context.getResources().getDisplayMetrics().density;
		int cardPadding = Math.round(16f * density);
		int cardVerticalPadding = Math.round(12f * density);
		int sceneErrorColor = ResourceUtils.getColor(context, R.attr.colorTextError);
		LinearLayout card = new LinearLayout(context);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setGravity(Gravity.CENTER_HORIZONTAL);
		card.setPadding(cardPadding, cardVerticalPadding, cardPadding, cardVerticalPadding);
		GradientDrawable cardBackground = new GradientDrawable();
		cardBackground.setColor(ThemeEngine.getTheme(context).card);
		cardBackground.setCornerRadius(16f * density);
		card.setBackground(cardBackground);
		card.setElevation(8f * density);
		LinearLayout content = new LinearLayout(context);
		content.setOrientation(LinearLayout.VERTICAL);
		content.setGravity(Gravity.CENTER_HORIZONTAL);
		sceneView = new SoyjakPostSceneView(context);
		sceneView.setScene(scene, restoredFailure ? SoyjakPostArtwork.State.FAILED
				: SoyjakPostArtwork.State.SENDING);
		if (restoredFailure) sceneView.setStatusColor(sceneErrorColor);
		content.addView(sceneView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		failureMessageView = new TextView(context);
		failureMessageView.setGravity(Gravity.CENTER);
		failureMessageView.setVisibility(View.GONE);
		InterfaceAppearance.standardCustomCaption(failureMessageView);
		LinearLayout.LayoutParams failureMessageParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		failureMessageParams.topMargin = (int) (12f * density);
		content.addView(failureMessageView, failureMessageParams);
		failureCloseButton = new Button(context);
		failureCloseButton.setText(R.string.close);
		failureCloseButton.setVisibility(View.GONE);
		InterfaceAppearance.standardCustomAction(failureCloseButton, false);
		failureCloseButton.setOnClickListener(v -> dismissAllowingStateLoss());
		LinearLayout.LayoutParams failureCloseParams = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		failureCloseParams.topMargin = (int) (12f * density);
		failureCloseParams.gravity = Gravity.CENTER_HORIZONTAL;
		content.addView(failureCloseButton, failureCloseParams);
		MaxHeightScrollView scroll = new MaxHeightScrollView(context);
		scroll.setFillViewport(false);
		scroll.setMaxHeight((int) (context.getResources().getDisplayMetrics().heightPixels * 0.75f)
				- 2 * cardVerticalPadding);
		scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		card.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		progressCard = card;
		webView.addJavascriptInterface(new Bridge(webView, this::showPage), "SoyjakPost");
		if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
			String androidVersion = JSONObject.quote(Build.VERSION.RELEASE);
			String wasmHook = (BRAVE_SHIM + "\n" + WASM_HOOK)
					.replace("__DESKTOP_ENV__", "null")
					.replace("__DESKTOP_PROBES__", "{}")
					.replace("__ANDROID_VERSION__", androidVersion);
			WebViewCompat.addDocumentStartJavaScript(webView, wasmHook, Collections.singleton("*"));
			SoyjakDiagnostics.event("post_wasm_hook", "enabled=true");
			SoyjakDiagnostics.event("post_brave_shim", "enabled=true");
		} else {
			SoyjakDiagnostics.event("post_wasm_hook", "enabled=false");
		}
		webView.setWebViewClient(new WebViewClient() {
			private String injectedUrl;

			@Override
			public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
				try {
					Uri uri = request.getUrl();
					String host = uri.getHost();
					String path = uri.getPath();
					boolean post = host != null && host.endsWith("soyjak.st") && "/post.php".equals(path);
					boolean probe = host != null && (host.equals("4.p.soyjak.st") || host.equals("6.p.soyjak.st"));
					boolean integrity = host != null && host.endsWith("soyjak.st")
							&& path != null && path.startsWith("/_integrity/");
					if (integrity && "GET".equalsIgnoreCase(request.getMethod())
							&& isNativeIntegrityEnabled()) {
						WebResourceResponse response = fetchIntegrity(request.getUrl().toString(),
								request.getRequestHeaders(), userAgent);
						if (response != null) return response;
					}
					if (post || probe || integrity) {
						Map<String, String> headers = request.getRequestHeaders();
						StringBuilder builder = new StringBuilder();
						builder.append("method=").append(request.getMethod())
								.append(" host=").append(host)
								.append(" path=").append(path);
						appendHeader(builder, headers, "User-Agent");
						appendHeader(builder, headers, "Sec-CH-UA");
						appendHeader(builder, headers, "Sec-CH-UA-Mobile");
						appendHeader(builder, headers, "Sec-CH-UA-Platform");
						appendHeader(builder, headers, "Sec-CH-UA-Platform-Version");
						appendHeader(builder, headers, "Sec-CH-UA-Arch");
						appendHeader(builder, headers, "Sec-CH-UA-Bitness");
						appendHeader(builder, headers, "Sec-CH-UA-Model");
						appendHeader(builder, headers, "Sec-CH-UA-Full-Version-List");
						appendHeader(builder, headers, "Accept-Language");
						appendHeader(builder, headers, "Origin");
						appendHeader(builder, headers, "Referer");
						String cookie = headerValue(headers, "Cookie");
						builder.append(" cookieLen=").append(cookie != null ? cookie.length() : 0);
						SoyjakDiagnostics.event("post_webview_request", builder.toString());
					}
				} catch (RuntimeException ignored) {
					// Diagnostics must never affect the request.
				}
				return null;
			}

			@Override
			public void onPageFinished(WebView view, String url) {
				if (terminal) return;
				view.evaluateJavascript("!!document.querySelector('form[name=post]')", value -> {
					if ("true".equals(value)) {
						if (suppressInjection) {
							// The window was recreated after this attempt had already started.
							// Show the page without sending the post a second time.
							showPage();
							return;
						}
						if (url != null && url.equals(injectedUrl)) return;
						injectedUrl = url;
						attemptStarted = true;
						view.evaluateJavascript(buildScript(), result ->
								SoyjakDiagnostics.event("post_page_ready", "url="
										+ (StringUtils.isEmpty(url) ? "none" : "present")));
					} else {
						SoyjakDiagnostics.event("post_page_no_form", "url="
								+ (StringUtils.isEmpty(url) ? "none" : "present"));
						showPage();
					}
				});
			}
		});
		Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
		String clearance = chan != null && chan.configuration != null
				? chan.configuration.getCookie(SoyjakDiagnostics.CLEARANCE_COOKIE) : null;
		if (!StringUtils.isEmpty(clearance)) {
			CookieManager.getInstance().setCookie("https://soyjak.st/",
					SoyjakDiagnostics.CLEARANCE_COOKIE + "=" + clearance);
			CookieManager.getInstance().flush();
		}
		SoyjakDiagnostics.event("post_debug_sources", "stored len="
				+ (clearance != null ? clearance.length() : 0));
		Bundle args = getArguments();
		String board = args != null ? args.getString(EXTRA_BOARD) : null;
		String thread = args != null ? args.getString(EXTRA_THREAD) : null;
		String base = "https://soyjak.st/" + (StringUtils.isEmpty(board) ? "soy" : board) + "/"
				+ (StringUtils.isEmpty(thread) ? "" : "thread/" + thread + ".html");
		if (!restoredFailure) {
			webView.loadUrl(base);
		} else {
			webView.setVisibility(View.INVISIBLE);
		}
		FrameLayout root = new FrameLayout(context);
		root.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
		int cardWidth = cardWidth(screenWidth, density, restoredFailure);
		root.addView(progressCard, new FrameLayout.LayoutParams(cardWidth,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
		Dialog dialog = new Dialog(context);
		dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
		dialog.setContentView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		Window dialogWindow = dialog.getWindow();
		if (dialogWindow != null) {
			dialogWindow.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
			WindowManager.LayoutParams dialogAttributes = dialogWindow.getAttributes();
			dialogAttributes.dimAmount = 0.4f;
			dialogWindow.setAttributes(dialogAttributes);
			dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
		}
		dialog.setCanceledOnTouchOutside(false);
		SoyjakDiagnostics.event("post_challenge_open", "thread=" + (StringUtils.isEmpty(thread) ? "no" : "yes"));
		if (restoredFailure) {
			applyFailure(terminalMessage);
		}
		return dialog;
	}

	private void readAttachments(Bundle arguments) {
		attachments.clear();
		if (arguments == null) return;
		ArrayList<String> paths = arguments.getStringArrayList(EXTRA_ATTACHMENT_PATHS);
		ArrayList<String> names = arguments.getStringArrayList(EXTRA_ATTACHMENT_NAMES);
		ArrayList<String> mimes = arguments.getStringArrayList(EXTRA_ATTACHMENT_MIMES);
		long[] sizes = arguments.getLongArray(EXTRA_ATTACHMENT_SIZES);
		if (paths == null) return;
		for (int i = 0; i < paths.size(); i++) {
			String path = paths.get(i);
			if (StringUtils.isEmpty(path)) continue;
			String name = names != null && i < names.size() && !StringUtils.isEmpty(names.get(i))
					? names.get(i) : new File(path).getName();
			String mime = mimes != null && i < mimes.size() && !StringUtils.isEmpty(mimes.get(i))
					? mimes.get(i) : "application/octet-stream";
			long size = sizes != null && i < sizes.length ? sizes[i] : -1L;
			attachments.add(new AttachmentSpec(path, name, mime, size));
		}
		long bytes = 0;
		StringBuilder mimesLog = new StringBuilder();
		for (AttachmentSpec attachment : attachments) {
			if (attachment.size > 0) bytes += attachment.size;
			if (mimesLog.length() > 0) mimesLog.append(',');
			mimesLog.append(attachment.mime);
		}
		SoyjakDiagnostics.event("post_attachments", "count=" + attachments.size()
				+ " bytes=" + bytes + " mimes=" + mimesLog);
	}

	private void showPage() {
		if (terminalFailed) return;
		if (postView != null) postView.setAlpha(1f);
		if (progressCard != null) progressCard.setVisibility(View.GONE);
		if (sceneView != null) sceneView.pause();
	}

	private void showFailure(String message) {
		if (!isAdded() || progressCard == null || sceneView == null) {
			String fallback = StringUtils.isEmpty(message)
					? MainApplication.getInstance().getString(R.string.soyjak_post_status_failed) : message;
			Toast.makeText(MainApplication.getInstance(), fallback, Toast.LENGTH_LONG).show();
			return;
		}
		applyFailure(message);
	}

	private void applyFailure(String message) {
		Context context = getContext();
		if (context == null || progressCard == null || sceneView == null) return;
		if (postView != null) {
			postView.setAlpha(0f);
			postView.setVisibility(View.INVISIBLE);
		}
		sceneView.setScene(SoyjakPostArtwork.fromKey(sceneKey), SoyjakPostArtwork.State.FAILED);
		sceneView.setStatusColor(ResourceUtils.getColor(context, R.attr.colorTextError));
		if (failureMessageView != null) {
			if (StringUtils.isEmpty(message)) {
				failureMessageView.setText(null);
				failureMessageView.setVisibility(View.GONE);
			} else {
				failureMessageView.setText(message);
				failureMessageView.setVisibility(View.VISIBLE);
			}
		}
		if (failureCloseButton != null) failureCloseButton.setVisibility(View.VISIBLE);
		ViewGroup.LayoutParams cardParams = progressCard.getLayoutParams();
		if (cardParams != null) {
			android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
			cardParams.width = cardWidth(metrics.widthPixels, metrics.density, true);
			progressCard.setLayoutParams(cardParams);
		}
		progressCard.setVisibility(View.VISIBLE);
	}

	private static int cardWidth(int availableWidth, float density, boolean failure) {
		int preferred = Math.round((failure ? 280f : 184f) * density);
		return Math.max(1, Math.min(preferred, availableWidth - Math.round(32f * density)));
	}

	@Override
	public void onStart() {
		super.onStart();
		Dialog dialog = getDialog();
		if (dialog != null && dialog.getWindow() != null) {
			Window window = dialog.getWindow();
			window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
		}
		if (terminalFailed && sceneView != null) {
			sceneView.setStatusColor(ResourceUtils.getColor(requireContext(), R.attr.colorTextError));
		}
	}

	private String buildScript() {
		Bundle args = requireArguments();
		JSONObject draft = new JSONObject();
		try {
			draft.put("board", StringUtils.emptyIfNull(args.getString(EXTRA_BOARD)));
			draft.put("thread", StringUtils.emptyIfNull(args.getString(EXTRA_THREAD)));
			draft.put("subject", StringUtils.emptyIfNull(args.getString(EXTRA_SUBJECT)));
			draft.put("comment", StringUtils.emptyIfNull(args.getString(EXTRA_COMMENT)));
			draft.put("email", StringUtils.emptyIfNull(args.getString(EXTRA_EMAIL)));
			draft.put("password", StringUtils.emptyIfNull(args.getString(EXTRA_PASSWORD)));
			draft.put("sage", args.getBoolean(EXTRA_SAGE));
			JSONArray attachmentArray = new JSONArray();
			for (AttachmentSpec attachment : attachments) {
				JSONObject object = new JSONObject();
				object.put("name", attachment.name);
				object.put("mime", attachment.mime);
				object.put("size", attachment.size);
				attachmentArray.put(object);
			}
			draft.put("attachments", attachmentArray);
			JSONObject errors = new JSONObject();
			Context errorsContext = getContext();
			if (errorsContext != null) {
				errors.put("notAllowed", errorsContext.getString(R.string.soyjak_attachment_not_allowed));
				errors.put("format", errorsContext.getString(R.string.file_format_is_not_supported));
				errors.put("tooLarge", errorsContext.getString(R.string.attachments_are_too_large));
				errors.put("tooMany", errorsContext.getString(R.string.soyjak_attachment_too_many));
				errors.put("unavailable", errorsContext.getString(R.string.soyjak_attachment_unavailable));
			}
			draft.put("errors", errors);
		} catch (JSONException e) {
			throw new RuntimeException(e);
		}
		String json = draft.toString().replace("</", "<\\/");
		return SCRIPT.replace("__DRAFT__", json)
				.replace("__NATIVE_POST__", Boolean.toString(isNativePostEnabled()))
				.replace("__EXTRA_PROBE__", Boolean.toString(isExtraReceiptProbeEnabled()))
				.replace("__QUIET_POST__", Boolean.toString(isQuietPostEnabled()));
	}


	private static String headerValue(Map<String, String> headers, String name) {
		String value = headers.get(name);
		if (value != null) return value;
		for (Map.Entry<String, String> entry : headers.entrySet()) {
			if (name.equalsIgnoreCase(entry.getKey())) return entry.getValue();
		}
		return null;
	}

	private static void appendHeader(StringBuilder builder, Map<String, String> headers, String name) {
		String value = headerValue(headers, name);
		builder.append(' ').append(name).append('=').append(value != null ? value : "none");
	}

	private static String braveBrands(String userAgent) {
		String major = "160";
		if (!StringUtils.isEmpty(userAgent)) {
			Matcher matcher = Pattern.compile("Chrome/(\\d+)").matcher(userAgent);
			if (matcher.find()) {
				major = matcher.group(1);
			}
		}
		return "\"Chromium\";v=\"" + major + "\", \"Not.A/Brand\";v=\"24\", \"Brave\";v=\"" + major + "\"";
	}

	private WebResourceResponse fetchIntegrity(String url, Map<String, String> requestHeaders,
			String userAgent) {
		try {
			Request.Builder builder = new Request.Builder()
					.url(url)
					.header("Accept", "*/*")
					.header("Sec-CH-UA", braveBrands(userAgent))
					.header("Sec-CH-UA-Mobile", "?1")
					.header("Sec-CH-UA-Platform", "\"Android\"");
			if (!StringUtils.isEmpty(userAgent)) {
				builder.header("User-Agent", userAgent);
			}
			String referer = headerValue(requestHeaders, "Referer");
			if (!StringUtils.isEmpty(referer)) {
				builder.header("Referer", referer);
			}
			String origin = headerValue(requestHeaders, "Origin");
			if (!StringUtils.isEmpty(origin)) {
				builder.header("Origin", origin);
			}
			String cookie = CookieManager.getInstance().getCookie("https://soyjak.st/");
			if (!StringUtils.isEmpty(cookie)) {
				builder.header("Cookie", cookie);
			}
			String kind = url.contains("integrity.wasm") ? "wasm"
					: url.contains("integrity.module.js") ? "module" : "script";
			SoyjakDiagnostics.event("post_integrity_request", "kind=" + kind
					+ " ua=" + (userAgent != null ? userAgent.length() : 0)
					+ " cookie=" + (cookie != null ? cookie.length() : 0)
					+ " brands=" + braveBrands(userAgent));
			try (Response response = INTEGRITY_CLIENT.newCall(builder.build()).execute()) {
				ResponseBody responseBody = response.body();
				if (!response.isSuccessful() || responseBody == null) {
					SoyjakDiagnostics.event("post_integrity_fetch", "status=" + response.code() + " skipped=true");
					return null;
				}
				byte[] bytes = responseBody.bytes();
				for (String setCookie : response.headers("Set-Cookie")) {
					CookieManager.getInstance().setCookie("https://soyjak.st/", setCookie);
				}
				CookieManager.getInstance().flush();
				boolean wasm = url.endsWith(".wasm");
				String mime = wasm ? "application/wasm" : "application/javascript";
				Map<String, String> headers = new HashMap<>();
				headers.put("Cache-Control", "no-store");
				headers.put("Content-Length", Integer.toString(bytes.length));
				SoyjakDiagnostics.event("post_integrity_fetch", "status=" + response.code()
						+ " len=" + bytes.length + " wasm=" + wasm);
				return new WebResourceResponse(mime, wasm ? null : "UTF-8", 200, "OK",
						headers, new ByteArrayInputStream(bytes));
			}
		} catch (Exception e) {
			SoyjakDiagnostics.event("post_integrity_fetch", "error=" + e.getClass().getSimpleName());
			return null;
		}
	}

	private void dispatchActivationTap(WebView webView, double cssX, double cssY, double viewportWidth) {
		if (!isAdded()) return;
		int width = webView.getWidth();
		if (width <= 0 || viewportWidth <= 0) {
			SoyjakDiagnostics.event("post_activation_tap", "skipped=geometry");
			return;
		}
		float scale = (float) (width / viewportWidth);
		float x = (float) cssX * scale;
		float y = (float) cssY * scale;
		long now = SystemClock.uptimeMillis();
		MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
		MotionEvent up = MotionEvent.obtain(now, now + 40L, MotionEvent.ACTION_UP, x, y, 0);
		boolean downResult = webView.dispatchTouchEvent(down);
		boolean upResult = webView.dispatchTouchEvent(up);
		down.recycle();
		up.recycle();
		SoyjakDiagnostics.event("post_activation_tap", "width=" + width + " scale="
				+ String.format(Locale.US, "%.2f", scale) + " down=" + downResult + " up=" + upResult);
	}

	private final class Bridge {
		private final WebView webView;
		private final Runnable ready;

		Bridge(WebView webView, Runnable ready) {
			this.webView = webView;
			this.ready = ready;
		}

		@JavascriptInterface
		public void ready() {
			ConcurrentUtils.HANDLER.post(ready);
		}

		@JavascriptInterface
		public void interaction() {
			ConcurrentUtils.HANDLER.post(ready);
		}

		@JavascriptInterface
		public void tap(double cssX, double cssY, double viewportWidth) {
			ConcurrentUtils.HANDLER.post(() -> dispatchActivationTap(webView, cssX, cssY, viewportWidth));
		}

		@JavascriptInterface
		public void event(String name, String details) {
			SoyjakDiagnostics.event("post_" + name, details);
		}

		@JavascriptInterface
		public void post(String payloadJson) {
			SoyjakDiagnostics.event("post_native_payload", "len="
					+ (payloadJson != null ? payloadJson.length() : -1));
			Bundle arguments = getArguments();
			String boardName = arguments != null ? arguments.getString(EXTRA_BOARD) : null;
			ConcurrentUtils.SEPARATE_EXECUTOR.execute(() -> {
				String error = null;
				String id = null;
				String redirect = null;
				try {
					JSONObject payload = new JSONObject(payloadJson != null ? payloadJson : "{}");
					JSONArray fields = payload.optJSONArray("fields");
					JSONArray fileFields = payload.optJSONArray("fileFields");
					int maxImages = payload.optInt("maxImages", -1);
					String referer = payload.optString("referer", "https://soyjak.st/");
					String userAgent = payload.optString("ua", "")
							.replace("; wv)", ")").replace(" Version/4.0", "");
					String languages = payload.optString("languages", "");
					String fileField = payload.optString("fileField", "");
					int attachmentCount = payload.optInt("attachmentCount", 0);
					boolean withAttachments = attachmentCount > 0;
					SoyjakDiagnostics.event("post_native_limit", "max=" + maxImages
							+ " fields=" + (fileFields != null ? fileFields.length() : -1));
					if (maxImages >= 0 && maxImages <= 16 && !StringUtils.isEmpty(boardName)) {
						ConcurrentUtils.HANDLER.post(() -> {
							Chan chan = Chan.get(SoyjakDiagnostics.CHAN_NAME);
							if (chan != null && chan.configuration instanceof SoyjakChanConfiguration) {
								SoyjakChanConfiguration configuration = (SoyjakChanConfiguration) chan.configuration;
								if (configuration.getCachedMaxImages(boardName) != maxImages) {
									configuration.setMaxImages(boardName, maxImages);
									configuration.commit();
								}
							}
						});
					}
					if (withAttachments && StringUtils.isEmpty(fileField)) {
						throw new IllegalArgumentException(attachmentNotAllowedMessage);
					}
					if (withAttachments && maxImages == 0) {
						throw new IllegalArgumentException(attachmentNotAllowedMessage);
					}
					if (withAttachments && maxImages > 0 && attachmentCount > maxImages) {
						throw new IllegalArgumentException(attachmentTooManyMessage);
					}
					if (withAttachments && (attachments.isEmpty() || attachmentCount > attachments.size())) {
						throw new IllegalArgumentException(attachmentUnavailableMessage);
					}
					MultipartBody.Builder body = new MultipartBody.Builder().setType(MultipartBody.FORM);
					if (fields != null) {
						for (int i = 0; i < fields.length(); i++) {
							JSONArray pair = fields.optJSONArray(i);
							if (pair == null || pair.length() < 2) continue;
							body.addFormDataPart(pair.getString(0), pair.getString(1));
						}
					}
					StringBuilder fileLog = new StringBuilder();
					for (int i = 0; i < attachmentCount; i++) {
						AttachmentSpec attachment = attachments.get(i);
						File file = new File(attachment.path);
						if (!file.isFile()) throw new IllegalArgumentException(attachmentUnavailableMessage);
						String field = fileFields != null && i < fileFields.length()
								? fileFields.optString(i, "") : "";
						if (StringUtils.isEmpty(field)) {
							field = i == 0 ? fileField : fileField + (i + 1);
						}
						if (StringUtils.isEmpty(field)) {
							throw new IllegalArgumentException(attachmentNotAllowedMessage);
						}
						MediaType mediaType = MediaType.parse(attachment.mime);
						body.addFormDataPart(field, attachment.name,
								RequestBody.create(file, mediaType));
						if (fileLog.length() > 0) fileLog.append(',');
						fileLog.append(i).append(':').append(field).append(':')
								.append(attachment.size).append(':').append(attachment.mime);
					}
					if (withAttachments) {
						SoyjakDiagnostics.event("post_native_files", "count=" + attachmentCount
								+ " files=" + fileLog);
					}
					Request.Builder builder = new Request.Builder()
							.url("https://soyjak.st/post.php")
							.post(body.build())
							.header("Accept", "*/*")
							.header("X-Requested-With", "XMLHttpRequest")
							.header("Origin", "https://soyjak.st")
							.header("Referer", StringUtils.isEmpty(referer) ? "https://soyjak.st/" : referer)
							.header("Sec-CH-UA", braveBrands(userAgent))
							.header("Sec-CH-UA-Mobile", "?1")
							.header("Sec-CH-UA-Platform", "\"Android\"")
							.header("Sec-Fetch-Site", "same-origin")
							.header("Sec-Fetch-Mode", "cors")
							.header("Sec-Fetch-Dest", "empty");
					if (!StringUtils.isEmpty(userAgent)) {
						builder.header("User-Agent", userAgent);
					}
					if (!StringUtils.isEmpty(languages)) {
						builder.header("Accept-Language", languages);
					}
					String cookie = CookieManager.getInstance().getCookie("https://soyjak.st/");
					if (!StringUtils.isEmpty(cookie)) {
						builder.header("Cookie", cookie);
					}
					SoyjakDiagnostics.event("post_native_request", "fields="
							+ (fields != null ? fields.length() : -1)
							+ " attachments=" + attachmentCount
							+ " max=" + maxImages
							+ " ua=" + (userAgent != null ? userAgent.length() : 0)
							+ " cookie=" + (cookie != null ? cookie.length() : 0)
							+ " brands=" + braveBrands(userAgent));
					try (Response response = new OkHttpClient.Builder()
							.connectTimeout(30, TimeUnit.SECONDS)
							.readTimeout(90, TimeUnit.SECONDS)
							.writeTimeout(90, TimeUnit.SECONDS)
							.build()
							.newCall(builder.build()).execute()) {
						int status = response.code();
						String cf = response.header("cf-mitigated");
						ResponseBody responseBody = response.body();
						String text = responseBody != null ? responseBody.string() : "";
						boolean challenged = status == 403 || "challenge".equalsIgnoreCase(cf);
						if (!challenged) {
							// A challenge response must never overwrite the saved clearance.
							for (String setCookie : response.headers("Set-Cookie")) {
								CookieManager.getInstance().setCookie("https://soyjak.st/", setCookie);
							}
							CookieManager.getInstance().flush();
						}
						SoyjakDiagnostics.event("post_native_response", "status=" + status
								+ " cf=" + (StringUtils.isEmpty(cf) ? "none" : "challenge")
								+ " len=" + text.length());
						if (challenged) {
							if (withAttachments) {
								// The WebView fetch fallback cannot carry files. Drop the stale
								// clearance, keep the failure and let the user pass the check
								// before retrying; the draft stays.
								ConcurrentUtils.HANDLER.post(this::clearClearance);
								error = "Cloudflare challenge";
							} else {
								// Native HTTP gets a Cloudflare challenge while the WebView does not.
								// Retry the same form with the WebView fetch stack, like a manual post.
								SoyjakDiagnostics.event("post_native_fallback", "status=" + status);
								ConcurrentUtils.HANDLER.post(() -> {
									if (terminal || !isAdded()) return;
									webView.evaluateJavascript(
											"(function(){var f=window.__soyjakFetchFallback;"
													+ "if(typeof f==='function'){"
													+ "window.__soyjakFetchFallback=null;"
													+ "f();return 'yes';}"
													+ "return 'no';})()", null);
								});
								return;
							}
						} else {
							try {
								JSONObject json = new JSONObject(text);
								String jsonError = json.optString("error", "");
								if (!StringUtils.isEmpty(jsonError)) {
									error = jsonError;
								} else {
									id = json.optString("id", "");
									redirect = json.optString("redirect", "");
									if (StringUtils.isEmpty(id)) {
										error = "Unexpected response";
									}
								}
							} catch (JSONException e) {
								error = "HTTP " + status + ": " + text.substring(0, Math.min(120, text.length()));
							}
						}
					}
				} catch (Exception e) {
					String message = e.getMessage();
					error = message != null ? message : e.getClass().getSimpleName();
				}
				final String finalError = error;
				final String finalId = id;
				final String finalRedirect = redirect;
				if (!StringUtils.isEmpty(finalId)) {
					complete(finalId, finalRedirect != null ? finalRedirect : "");
				} else {
					fail(finalError != null ? finalError : "Native POST failed");
				}
			});
		}

		@JavascriptInterface
		public void complete(String id, String redirect) {
			SoyjakDiagnostics.event("post_complete", "id=" + id
					+ " attachments=" + attachments.size()
					+ " redirect=" + (StringUtils.isEmpty(redirect) ? "none" : "present"));
			ConcurrentUtils.HANDLER.post(() -> {
				if (terminal) return;
				String boardName = requireArguments().getString(EXTRA_BOARD);
				String threadNumber = requireArguments().getString(EXTRA_THREAD);
				if (!ReplyReceipt.isReply(id, threadNumber)
						|| !ReplyReceipt.matchesLink(true, redirect, boardName, threadNumber, id)) {
					SoyjakDiagnostics.event("post_complete_invalid", "id=rejected");
					fail(getString(R.string.posting_reply_uncertain));
					return;
				}
				terminal = true;
				terminalFailed = false;
				if (!isAdded()) return;
				Activity activity = getActivity();
				if (!attachments.isEmpty()) {
					ArrayList<SoyjakPendingMediaStorage.SentFile> sentFiles = new ArrayList<>(attachments.size());
					for (AttachmentSpec attachment : attachments) {
						sentFiles.add(new SoyjakPendingMediaStorage.SentFile(new File(attachment.path), attachment.mime));
					}
					SoyjakPendingMediaStorage.remember(boardName, threadNumber != null ? threadNumber : id,
							PostNumber.parseNullable(id), sentFiles);
				}
				Runnable finished = activity instanceof MainActivity main
						? main.holdSoyjakPostRefresh(boardName, threadNumber, id) : () -> {};
				boolean animated = finished != null && activity != null && SoyjakPostSuccessOverlay.show(activity,
						progressCard, sceneView, SoyjakPostArtwork.fromKey(sceneKey), boardName, threadNumber, finished);
				if (!animated && finished != null) finished.run();
				if (animated && progressCard != null && progressCard.isShown()) {
					// The Activity layer already occupies the source bounds and owns the dim.
					progressCard.setVisibility(View.INVISIBLE);
					Dialog dialog = getDialog();
					Window window = dialog != null ? dialog.getWindow() : null;
					if (window != null) {
						window.setDimAmount(0f);
						window.setWindowAnimations(0);
					}
				}
				try {
					Bundle result = ReplyReceipt.result(requireArguments());
					result.putString(RESULT_POST_ID, id);
					getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
				} catch (IllegalStateException ignored) {
					// The posting screen may already be gone.
				}
				dismissAllowingStateLoss();
				if (!animated && finished != null) ClickableToast.show(R.string.soyjak_post_sent);
			});
		}

		@JavascriptInterface
		public void clearClearance() {
			CookieManager.getInstance().setCookie("https://soyjak.st/",
					"cf_clearance=; Max-Age=0; Path=/");
			CookieManager.getInstance().flush();
			SoyjakDiagnostics.event("post_cf_clear", "done");
		}

		@JavascriptInterface
		public void cancel() {
			ConcurrentUtils.HANDLER.post(() -> {
				if (terminal) return;
				terminal = true;
				if (isAdded()) dismissAllowingStateLoss();
			});
		}

		@JavascriptInterface
		public void fail(String message) {
			String text = message != null ? message : "";
			if (text.length() > 300) {
				text = text.substring(0, 300);
			}
			SoyjakDiagnostics.event("post_ui_fail", "len=" + text.length());
			final String failureText = text;
			ConcurrentUtils.HANDLER.post(() -> {
				if (terminal) return;
				terminal = true;
				terminalFailed = true;
				terminalMessage = failureText;
				showFailure(failureText);
			});
		}
	}

	private static final class MaxHeightScrollView extends ScrollView {
		private int maxHeight;

		MaxHeightScrollView(Context context) {
			super(context);
		}

		void setMaxHeight(int maxHeight) {
			this.maxHeight = maxHeight;
		}

		@Override
		protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
			super.onMeasure(widthMeasureSpec, heightMeasureSpec);
			if (maxHeight > 0 && getMeasuredHeight() > maxHeight) {
				setMeasuredDimension(getMeasuredWidth(), maxHeight);
			}
		}
	}

	private static String sDesktopEnvironment;
	private static boolean sDesktopEnvironmentLoaded;

	private static synchronized String getDesktopEnvironment(Context context) {
		if (sDesktopEnvironmentLoaded) return sDesktopEnvironment;
		sDesktopEnvironmentLoaded = true;
		try (InputStream input = context.getAssets().open("soyjak_env_desktop.json")) {
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			int count;
			while ((count = input.read(buffer)) >= 0) {
				output.write(buffer, 0, count);
			}
			sDesktopEnvironment = new String(output.toByteArray(), StandardCharsets.UTF_8);
			SoyjakDiagnostics.event("post_desktop_env", "len=" + sDesktopEnvironment.length());
		} catch (IOException e) {
			sDesktopEnvironmentLoaded = false;
			SoyjakDiagnostics.event("post_desktop_env", "read_failed");
		}
		return sDesktopEnvironment;
	}

	private static String sDesktopProbes;
	private static boolean sDesktopProbesLoaded;

	private static synchronized String getDesktopProbes(Context context) {
		if (sDesktopProbesLoaded) return sDesktopProbes;
		sDesktopProbesLoaded = true;
		try (InputStream input = context.getAssets().open("soyjak_env_probes.json")) {
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			byte[] buffer = new byte[4096];
			int count;
			while ((count = input.read(buffer)) >= 0) {
				output.write(buffer, 0, count);
			}
			sDesktopProbes = new String(output.toByteArray(), StandardCharsets.UTF_8);
			SoyjakDiagnostics.event("post_desktop_probes", "len=" + sDesktopProbes.length());
		} catch (IOException e) {
			sDesktopProbesLoaded = false;
			SoyjakDiagnostics.event("post_desktop_probes", "read_failed");
		}
		return sDesktopProbes != null ? sDesktopProbes : "{}";
	}

	private static final String BRAVE_SHIM = """
			(function(){
				try{if(!(location.hostname==='soyjak.st'||location.hostname.endsWith('.soyjak.st')))return;}catch(e){return;}

				// Real Android release passed from Java: 16 on the first phone, 17 on the second.
				// WebView high-entropy values are empty, so the shim must not hardcode 16.0.0.
				const ANDROID_VERSION=__ANDROID_VERSION__;
				let nativeUAData=null,nativeGetHEV=null;
				try{
					nativeUAData=navigator.userAgentData;
					if(nativeUAData&&nativeUAData.getHighEntropyValues)nativeGetHEV=nativeUAData.getHighEntropyValues.bind(nativeUAData);
				}catch(e){}
				try{
					Object.defineProperty(navigator,'platform',{value:'Linux aarch64',configurable:true});
					try{SoyjakPost.event('platform_override','Linux aarch64');}catch(e){}
				}catch(e){
					try{if(typeof Navigator!=='undefined')Object.defineProperty(Navigator.prototype,'platform',{get:function(){return 'Linux aarch64';},configurable:true});}catch(e2){}
					try{SoyjakPost.event('platform_override','prototype');}catch(e){}
				}
				let major='158';
				try{
					const ua=navigator.userAgent||'';
					const ci=ua.indexOf('Chrome/');
					if(ci>=0){const rest=ua.slice(ci+7);const end=rest.indexOf('.');if(end>0)major=rest.slice(0,end);}
				}catch(e){}
				try{
					if(typeof navigator.brave==='undefined'){
						const braveObj={isBrave:function(){return true;}};
						try{Object.defineProperty(navigator,'brave',{value:braveObj,configurable:true});}
						catch(e){if(typeof Navigator!=='undefined')Object.defineProperty(Navigator.prototype,'brave',{get:function(){return braveObj;},configurable:true});}
					}
				}catch(e){}
				try{
					const brands=[
						{brand:'Chromium',version:major},
						{brand:'Not.A/Brand',version:'24'},
						{brand:'Brave',version:major}
					];
					const full=[
						{brand:'Chromium',version:major+'.0.0.0'},
						{brand:'Not.A/Brand',version:'24.0.0.0'},
						{brand:'Brave',version:major+'.0.0.0'}
					];
					const data={
						brands:brands,mobile:true,platform:'Android',

						getHighEntropyValues:function(hints){
							const fallback={brands:brands,fullVersionList:full,mobile:true,platform:'Android',
								platformVersion:ANDROID_VERSION+'.0.0',architecture:'',bitness:'',model:'',
								uaFullVersion:major+'.0.0.0',wow64:false,formFactors:['Mobile']};
							if(!nativeGetHEV)return Promise.resolve(fallback);
							try{
								return nativeGetHEV(['platformVersion']).then(function(real){
									return {brands:brands,fullVersionList:full,mobile:true,platform:'Android',
										platformVersion:(real&&real.platformVersion)||fallback.platformVersion,
										architecture:'',bitness:'',model:'',
										uaFullVersion:major+'.0.0.0',wow64:false,formFactors:['Mobile']};
								}).catch(function(){return fallback;});
							}catch(e){return Promise.resolve(fallback);}
						},
						toJSON:function(){return {brands:brands,mobile:true,platform:'Android'};}
					};
					try{Object.defineProperty(navigator,'userAgentData',{value:data,configurable:true});}
					catch(e){if(typeof Navigator!=='undefined')Object.defineProperty(Navigator.prototype,'userAgentData',{get:function(){return data;},configurable:true});}
				}catch(e){}
				const mdnsHost='m'+Math.random().toString(16).slice(2,10)+'-'+Math.random().toString(16).slice(2,6)+'-'+Math.random().toString(16).slice(2,6)+'.local';
				function patchSdp(sdp){
					const crlf=String.fromCharCode(13,10);
					const lines=String(sdp).split(crlf);
					for(let i=0;i<lines.length;i++){
						if(lines[i].indexOf('a=candidate:')!==0)continue;
						const p=lines[i].split(' ');
						if(p.length>=8&&p[6]==='typ'&&p[7]==='host'&&p[4]){
							p[4]=mdnsHost;
							lines[i]=p.join(' ');
						}
					}
					return lines.join(crlf);
				}
				try{
					const Native=window.RTCPeerConnection;
					if(Native&&!Native.__bravePatched){
						const Patched=function(config){
							const c=Object.assign({},config||{});
							if(c.iceCandidatePoolSize===undefined)c.iceCandidatePoolSize=1;
							const pc=new Native(c);
							const orig=pc.setLocalDescription.bind(pc);
							pc.setLocalDescription=function(desc){
								if(desc&&desc.sdp)desc={type:desc.type,sdp:patchSdp(desc.sdp)};
								return orig(desc);
							};
							try{
								const dd=Object.getOwnPropertyDescriptor(Native.prototype,'localDescription');
								if(dd&&dd.get){Object.defineProperty(pc,'localDescription',{configurable:true,get:function(){const v=dd.get.call(pc);return v&&v.sdp?{type:v.type,sdp:patchSdp(v.sdp)}:v;}});}
							}catch(e){}
							try{
								const cd=Object.getOwnPropertyDescriptor(Native.prototype,'currentLocalDescription');
								if(cd&&cd.get){Object.defineProperty(pc,'currentLocalDescription',{configurable:true,get:function(){const v=cd.get.call(pc);return v&&v.sdp?{type:v.type,sdp:patchSdp(v.sdp)}:v;}});}
							}catch(e){}
							return pc;
						};
						Patched.prototype=Native.prototype;
						Patched.__bravePatched=true;
						try{
							const d=Object.getOwnPropertyDescriptor(Native.prototype,'localDescription');
							if(d&&d.get){
								Object.defineProperty(Native.prototype,'localDescription',{configurable:true,enumerable:d.enumerable,get:function(){
									const v=d.get.call(this);
									return v&&v.sdp?{type:v.type,sdp:patchSdp(v.sdp)}:v;
								}});
							}
						}catch(e){}
						try{
							const c=Object.getOwnPropertyDescriptor(Native.prototype,'currentLocalDescription');
							if(c&&c.get){
								Object.defineProperty(Native.prototype,'currentLocalDescription',{configurable:true,enumerable:c.enumerable,get:function(){
									const v=c.get.call(this);
									return v&&v.sdp?{type:v.type,sdp:patchSdp(v.sdp)}:v;
								}});
							}
						}catch(e){}
						window.RTCPeerConnection=Patched;
					}
				}catch(e){}

				function diag(name,details){try{SoyjakPost.event(name,details);}catch(e){}}
				function diagJson(value){try{const text=JSON.stringify(value);return text===undefined?'null':text;}catch(e){return String(value);}}
				try{
					const hints=['platformVersion','model','architecture','bitness','uaFullVersion','fullVersionList','wow64','formFactors'];
					const brandsDiag=[{brand:'Chromium',version:major},{brand:'Not.A/Brand',version:'24'},{brand:'Brave',version:major}];
					const fullDiag=[{brand:'Chromium',version:major+'.0.0.0'},{brand:'Not.A/Brand',version:'24.0.0.0'},{brand:'Brave',version:major+'.0.0.0'}];
					const staticHEV={brands:brandsDiag,fullVersionList:fullDiag,mobile:true,platform:'Android',
						platformVersion:ANDROID_VERSION+'.0.0',architecture:'',bitness:'',model:'',
						uaFullVersion:major+'.0.0.0',wow64:false,formFactors:['Mobile']};
					const env={};
					env.userAgent=navigator.userAgent;
					env.appVersion=navigator.appVersion;
					env.platform=navigator.platform;
					env.vendor=navigator.vendor;
					env.productSub=navigator.productSub;
					env.language=navigator.language;
					env.languages=navigator.languages;
					env.hardwareConcurrency=navigator.hardwareConcurrency;
					env.deviceMemory=navigator.deviceMemory;
					env.maxTouchPoints=navigator.maxTouchPoints;
					env.webdriver=navigator.webdriver;
					env.cookieEnabled=navigator.cookieEnabled;
					env.onLine=navigator.onLine;
					env.doNotTrack=navigator.doNotTrack;
					env.plugins=navigator.plugins?navigator.plugins.length:-1;
					env.mimeTypes=navigator.mimeTypes?navigator.mimeTypes.length:-1;
					env.connection=navigator.connection?{effectiveType:navigator.connection.effectiveType,rtt:navigator.connection.rtt,downlink:navigator.connection.downlink,saveData:navigator.connection.saveData}:null;
					env.chrome=typeof window.chrome;
					env.chromeKeys=window.chrome?Object.keys(window.chrome):[];
					env.brave=typeof navigator.brave;
					env.braveIsBrave=navigator.brave&&navigator.brave.isBrave?String(navigator.brave.isBrave()):'none';
					env.uaData=navigator.userAgentData?(navigator.userAgentData.toJSON?navigator.userAgentData.toJSON():navigator.userAgentData):null;
					env.screen={width:screen.width,height:screen.height,availWidth:screen.availWidth,availHeight:screen.availHeight,colorDepth:screen.colorDepth,pixelDepth:screen.pixelDepth,orientation:screen.orientation?{type:screen.orientation.type,angle:screen.orientation.angle}:null};
					env.window={innerWidth:innerWidth,innerHeight:innerHeight,outerWidth:outerWidth,outerHeight:outerHeight,devicePixelRatio:devicePixelRatio,scrollX:scrollX,scrollY:scrollY};
					env.visualViewport=window.visualViewport?{width:visualViewport.width,height:visualViewport.height,scale:visualViewport.scale}:null;
					env.visibility=document.visibilityState;
					env.hasFocus=document.hasFocus();
					try{env.timeZone=Intl.DateTimeFormat().resolvedOptions().timeZone;}catch(e){env.timeZone='none';}
					try{env.locale=Intl.DateTimeFormat().resolvedOptions().locale;}catch(e){env.locale='none';}
					try{env.localStorageLength=localStorage.length;const keys=[];for(let i=0;i<localStorage.length;i++){const k=localStorage.key(i);keys.push(k+':'+(localStorage.getItem(k)||'').length);}env.localStorageKeys=keys;}catch(e){env.localStorageLength=-1;env.localStorageKeys=[];}
					try{env.cookieLength=document.cookie.length;}catch(e){env.cookieLength=-1;}
					try{
						const media=['(prefers-color-scheme: dark)','(prefers-color-scheme: light)','(pointer: coarse)','(pointer: fine)','(hover: hover)','(any-pointer: coarse)','(any-pointer: fine)','(any-hover: hover)','(display-mode: standalone)','(display-mode: browser)','(orientation: portrait)','(orientation: landscape)','(prefers-reduced-motion: reduce)','(prefers-contrast: more)','(forced-colors: active)','(color-gamut: p3)','(dynamic-range: high)'];
						const m={};for(const q of media){try{m[q]=matchMedia(q).matches;}catch(e){m[q]='err';}}env.media=m;
					}catch(e){env.media='err';}
					diag('env3_shim',diagJson(env));
					diag('env3_shim_static',diagJson(staticHEV));
					try{diag('env3_native_uadata',nativeUAData?(nativeUAData.toJSON?diagJson(nativeUAData.toJSON()):String(nativeUAData)):'none');}catch(e){diag('env3_native_uadata_error',String(e));}
					if(nativeGetHEV){
						try{nativeGetHEV(hints).then(function(real){diag('env3_native_hev',diagJson(real));}).catch(function(e){diag('env3_native_hev_error',String(e));});}catch(e){diag('env3_native_hev_error',String(e));}
					}else{diag('env3_native_hev','none');}
					try{navigator.userAgentData.getHighEntropyValues(hints).then(function(shim){diag('env3_shim_hev',diagJson(shim));}).catch(function(e){diag('env3_shim_hev_error',String(e));});}catch(e){diag('env3_shim_hev_error',String(e));}
				}catch(e){diag('env3_error',String(e));}
				try{SoyjakPost.event('brave_shim','uaData=brave model=empty webrtc=mdns major='+major);}catch(e){}
			})();
			""";

	private static final String WASM_HOOK = """
			(function(){
				if(window.__soyjakWasmHook)return;
				window.__soyjakWasmHook=true;
				const DESKTOP={
					canvas:'{"i12187f4855db0582":"e0b769ec45459c3cc857a89d19deac564012322b","iba6dcf7225afbab3":"e0b769ec45459c3cc857a89d19deac564012322b"}',
					webgl:'{"i9bf1621cf7c0c716":35,"i046c8a0201470774":"WebKit","i3f281862acd480b7":"WebKit WebGL","i8514b49820e79871":"Google Inc. (NVIDIA)","i82d1ce7f47b215aa":"ANGLE (NVIDIA, NVIDIA GeForce GTX 750 Ti (0x00001380) Direct3D11 vs_5_0 ps_5_0, D3D11)"}',
					webgpu:'{"low-power":{"ib372e2b0489842d9":["depth32float-stencil8","rg11b10ufloat-renderable","texture-formats-tier1","bgra8unorm-storage","texture-compression-bc","dual-source-blending","core-features-and-limits","float32-filterable","indirect-first-instance","float32-blendable","depth-clip-control","texture-compression-bc-sliced-3d","timestamp-query","clip-distances","texture-formats-tier2","primitive-index","texture-component-swizzle","subgroups"],"id41442b04e9c10d1":{"ib4c8b09546b1f891":"maxwell","ie5f8d1612e7c43ce":"","ibf443c112ba2b08e":"","i41c3e25f36f60bba":false,"idf629901da9a63f0":32,"i9a45c0c7a3ff4fc8":32,"i079c4338861f8c28":"nvidia"},"ie0677a7deaf37bf7":{"maxTextureDimension1D":16384,"maxTextureDimension2D":16384,"maxTextureDimension3D":2048,"maxTextureArrayLayers":2048,"maxBindGroups":4,"maxBindingsPerBindGroup":1000,"maxDynamicUniformBuffersPerPipelineLayout":10,"maxDynamicStorageBuffersPerPipelineLayout":8,"maxSampledTexturesPerShaderStage":48,"maxSamplersPerShaderStage":16,"maxStorageBuffersPerShaderStage":16,"maxStorageTexturesPerShaderStage":8,"maxUniformBuffersPerShaderStage":12,"maxUniformBufferBindingSize":65536,"maxStorageBufferBindingSize":2147483644,"minUniformBufferOffsetAlignment":256,"minStorageBufferOffsetAlignment":256,"maxVertexBuffers":8,"maxBufferSize":2147483648,"maxVertexAttributes":30,"maxVertexBufferArrayStride":2048,"maxInterStageShaderVariables":28,"maxColorAttachments":8,"maxColorAttachmentBytesPerSample":128,"maxComputeWorkgroupStorageSize":32768,"maxComputeInvocationsPerWorkgroup":1024,"maxComputeWorkgroupSizeX":1024,"maxComputeWorkgroupSizeY":1024,"maxComputeWorkgroupSizeZ":64,"maxComputeWorkgroupsPerDimension":65535}},"high-performance":{"ib372e2b0489842d9":["depth32float-stencil8","rg11b10ufloat-renderable","bgra8unorm-storage","texture-formats-tier1","texture-compression-bc","dual-source-blending","core-features-and-limits","float32-filterable","indirect-first-instance","float32-blendable","depth-clip-control","texture-compression-bc-sliced-3d","clip-distances","timestamp-query","texture-formats-tier2","primitive-index","texture-component-swizzle","subgroups"],"id41442b04e9c10d1":{"ib4c8b09546b1f891":"maxwell","ie5f8d1612e7c43ce":"","ibf443c112ba2b08e":"","i41c3e25f36f60bba":false,"idf629901da9a63f0":32,"i9a45c0c7a3ff4fc8":32,"i079c4338861f8c28":"nvidia"},"ie0677a7deaf37bf7":{"maxTextureDimension1D":16384,"maxTextureDimension2D":16384,"maxTextureDimension3D":2048,"maxTextureArrayLayers":2048,"maxBindGroups":4,"maxBindingsPerBindGroup":1000,"maxDynamicUniformBuffersPerPipelineLayout":10,"maxDynamicStorageBuffersPerPipelineLayout":8,"maxSampledTexturesPerShaderStage":48,"maxSamplersPerShaderStage":16,"maxStorageBuffersPerShaderStage":16,"maxStorageTexturesPerShaderStage":8,"maxUniformBuffersPerShaderStage":12,"maxUniformBufferBindingSize":65536,"maxStorageBufferBindingSize":2147483644,"minUniformBufferOffsetAlignment":256,"minStorageBufferOffsetAlignment":256,"maxVertexBuffers":8,"maxBufferSize":2147483648,"maxVertexAttributes":30,"maxVertexBufferArrayStride":2048,"maxInterStageShaderVariables":28,"maxColorAttachments":8,"maxColorAttachmentBytesPerSample":128,"maxComputeWorkgroupStorageSize":32768,"maxComputeInvocationsPerWorkgroup":1024,"maxComputeWorkgroupSizeX":1024,"maxComputeWorkgroupSizeY":1024,"maxComputeWorkgroupSizeZ":64,"maxComputeWorkgroupsPerDimension":65535}}}',
					env:__DESKTOP_ENV__
				};
				DESKTOP.probes=__DESKTOP_PROBES__;
				const memBox={mem:null,malloc:null,free:null};
				const dec=new TextDecoder();
				const enc=new TextEncoder();
				function log(m){try{SoyjakPost.event('wasm_hook',String(m));}catch(e){}}
				// Android WebView has no window.chrome, while real Chrome does.
				try{
					if((location.hostname==='soyjak.st'||location.hostname.endsWith('.soyjak.st'))&&typeof window.chrome==='undefined'){
						const noop=function(){};
						const navStart=Date.now();
						const chrome={
							app:{isInstalled:false,InstallState:{DISABLED:'disabled',INSTALLED:'installed',NOT_INSTALLED:'not_installed'},RunningState:{CANNOT_RUN:'cannot_run',READY_TO_RUN:'ready_to_run',RUNNING:'running'}},
							runtime:{OnInstalledReason:{CHROME_UPDATE:'chrome_update',INSTALL:'install',SHARED_MODULE_UPDATE:'shared_module_update',UPDATE:'update'},OnRestartRequiredReason:{APP_UPDATE:'app_update',OS_UPDATE:'os_update',PERIODIC:'periodic'},PlatformArch:{ARM:'arm',ARM64:'arm64',MIPS:'mips',MIPS64:'mips64',X86_32:'x86-32',X86_64:'x86-64'},PlatformOs:{ANDROID:'android',CROS:'cros',LINUX:'linux',MAC:'mac',OPENBSD:'openbsd',WIN:'win'},RequestUpdateCheckStatus:{NO_UPDATE:'no_update',THROTTLED:'throttled',UPDATE_AVAILABLE:'update_available'},connect:noop,sendMessage:function(id,message,callback){try{Object.defineProperty(chrome.runtime,'lastError',{value:{message:'no'},configurable:true});}catch(e){}if(typeof callback==='function'){try{callback(undefined);}catch(e){}}}},
							csi:function(){return {onloadT:Date.now(),startE:navStart,tran:15};},
							loadTimes:function(){const now=Date.now()/1000;return {commitLoadTime:now,connectionInfo:'h2',finishDocumentLoadTime:now,finishLoadTime:now,firstPaintTime:now,firstPaintAfterLoadTime:0,navigationType:'Other',requestTime:now,startLoadTime:now,wasAlternateProtocolAvailable:false,wasFetchedViaSpdy:true,wasNpnNegotiated:true};}
						};
						Object.defineProperty(window,'chrome',{value:chrome,configurable:true,enumerable:true,writable:true});
						log('chrome shim');
					}
				}catch(e){}
				function readCString(ptr){
					if(!memBox.mem||!ptr)return '';
					try{
						const u8=new Uint8Array(memBox.mem.buffer);
						let end=ptr;
						while(end<u8.length&&u8[end]!==0)end++;
						return dec.decode(u8.subarray(ptr,end));
					}catch(e){return '';}
				}
				function writeCString(text){
					if(!memBox.malloc||!memBox.mem)return 0;
					try{
						const bytes=enc.encode(text);
						const ptr=memBox.malloc(bytes.length+1);
						if(!ptr)return 0;
						const u8=new Uint8Array(memBox.mem.buffer);
						u8.set(bytes,ptr);
						u8[ptr+bytes.length]=0;
						return ptr;
					}catch(e){return 0;}
				}
				function desktopProbe(name){
					if(!DESKTOP.probes)return null;
					const value=DESKTOP.probes[name];
					return typeof value==='string'?value:null;
				}
				function replacementLabel(script){
					if(script.indexOf('getContext("2d")')>=0)return 'canvas';
					if(script.indexOf('getContext("webgl"')>=0)return 'webgl';
					if(script.indexOf('navigator.gpu.requestAdapter')>=0)return 'webgpu';
					if(script.indexOf('2166136261')>=0)return 'env';
					if(script.indexOf('window.matchMedia')>=0)return 'media';
					if(script.indexOf('["Collator","DateTimeFormat"')>=0)return 'intl';
					if(script.indexOf('JSON.stringify(localStorage)')>=0)return 'storage';
					if(script.indexOf('navigator.connection')>=0)return 'nav';
					if(script.indexOf('new Error().stack')>=0)return 'stack';
					return 'unknown';
				}
				function replacementFor(script){
					return null;
				}
				function report(text){
					if(!text)return;
					let summary='result len='+text.length;
					try{const obj=JSON.parse(text);summary+=' keys='+Object.keys(obj).length;}catch(e){}
					log(summary);
				}
				let wrappersLogged=false;
				function wrapImports(imports){
					// Diagnostic wrappers only: they slow down the integrity proof on slow devices.
					if(!wrappersLogged){wrappersLogged=true;log('hook wrappers=off');}
				}
				const origInstantiate=WebAssembly.instantiate;
				WebAssembly.instantiate=function(buffer,imports){
					log('hook instantiate');
					wrapImports(imports);
					const promise=origInstantiate.apply(this,arguments);
					try{promise.then(function(result){
						const instance=result.instance||result;
						if(instance&&instance.exports){
							if(instance.exports.memory)memBox.mem=instance.exports.memory;
							memBox.malloc=instance.exports.malloc||instance.exports._malloc||null;
							memBox.free=instance.exports.free||instance.exports._free||null;
							log('hook memory malloc='+(memBox.malloc?'yes':'no'));
						}
					});}catch(e){}
					return promise;
				};
				if(WebAssembly.instantiateStreaming){
					const origStreaming=WebAssembly.instantiateStreaming;
					WebAssembly.instantiateStreaming=function(source,imports){
						log('hook instantiateStreaming');
						wrapImports(imports);
						const promise=origStreaming.apply(this,arguments);
						try{promise.then(function(result){
							const instance=result.instance||result;
							if(instance&&instance.exports){
								if(instance.exports.memory)memBox.mem=instance.exports.memory;
								memBox.malloc=instance.exports.malloc||instance.exports._malloc||null;
								memBox.free=instance.exports.free||instance.exports._free||null;
								log('hook memory malloc='+(memBox.malloc?'yes':'no'));
							}
						});}catch(e){}
						return promise;
					};
				}
				log('hook loaded');
			})();
			""";

	private static final String SCRIPT = """
			(function(){
				if(window.__soyjakPostStarted)return;
				window.__soyjakPostStarted=true;
				const DRAFT=__DRAFT__;
				// A/B switch, controlled by the Soyjak forum setting. Default is on.
				const RUN_EXTRA_RECEIPT_PROBE=__EXTRA_PROBE__;
				// Native POST test: the WebView only computes the integrity token, the app sends the POST.
				const NATIVE_POST=__NATIVE_POST__;
				// Quiet mode: keep the WebView invisible and show the native progress card.
				const QUIET_POST=__QUIET_POST__;
				let overlay=null,statusEl=null,widgetEl=null,goBtn=null,widget=null,turnstileToken=null;
				let posting=false,activated=false;
				function event(name,details){try{SoyjakPost.event(name,details||'');}catch(e){}}
				function setStatus(s){if(statusEl)statusEl.textContent=s;}
				function hasBeenActive(){
					return !!(navigator.userActivation&&navigator.userActivation.hasBeenActive);
				}
				function reportUserAgent(){
					const ua=navigator.userAgent||'';
					event('js_ua','wv='+/wv/i.test(ua)+' chrome='+/Chrome\\//i.test(ua)+' len='+ua.length);
				}
				function createGate(){
					const gate=document.createElement('div');
					gate.id='soyjak-post-gate';
					gate.style.cssText='position:fixed;inset:0;z-index:2147483645;background:#fff';
					gate.addEventListener('pointerdown',function(e){
						const active=hasBeenActive();
						event('gate_pointer','trusted='+e.isTrusted+' hasBeen='+active);
						if(active)onActivated('pointer');
					});
					document.body.appendChild(gate);
				}
				function createOverlay(){
					if(overlay)return;
					const style=document.createElement('style');
					style.textContent='#soyjak-post-challenge{position:fixed;inset:0;z-index:2147483646;background:#fff;color:#222;'
						+'font:14px system-ui,sans-serif;display:flex;align-items:center;justify-content:center;pointer-events:none}'
						+'#soyjak-post-challenge .card{width:100%;padding:16px;box-sizing:border-box;text-align:center;pointer-events:auto}'
						+'#soyjak-post-challenge #status{margin-bottom:12px;min-height:20px;white-space:pre-wrap}'
						+'#soyjak-post-challenge #widget{display:flex;justify-content:center}'
						+'#soyjak-post-challenge button{margin:10px 6px 0;padding:10px 18px;border:0;border-radius:6px;font-size:14px}'
						+'#soyjak-post-challenge #go{background:#2b6cb0;color:#fff}'
						+'#soyjak-post-challenge #cancel{background:#eee;color:#222}';
					document.head.appendChild(style);
					overlay=document.createElement('div');
					overlay.id='soyjak-post-challenge';
					overlay.innerHTML='<div class="card"><div id="status">\u041e\u0442\u043f\u0440\u0430\u0432\u043a\u0430\u2026</div>'
						+'<div id="widget"></div><button id="go" style="display:none">\u041e\u0442\u043f\u0440\u0430\u0432\u0438\u0442\u044c</button>'
						+'<button id="cancel">\u041e\u0442\u043c\u0435\u043d\u0430</button></div>';
					document.body.appendChild(overlay);
					statusEl=document.getElementById('status');
					widgetEl=document.getElementById('widget');
					goBtn=document.getElementById('go');
					document.getElementById('cancel').onclick=function(){SoyjakPost.cancel();};
					goBtn.onclick=function(){
						event('activation','source=button hasBeen='+hasBeenActive());
						onActivated('button');
					};
					if(!QUIET_POST){try{SoyjakPost.ready();}catch(e){}}
				}
				function onActivated(source){
					if(activated)return;
					activated=true;
					if(goBtn)goBtn.style.display='none';
					event('activated','source='+source);
					startPost();
				}
				function siteKey(){
					const s=document.querySelector('script[src*=load-captcha]');
					return s&&s.getAttribute('data-site-key')?s.getAttribute('data-site-key'):'0x4AAAAAAGNestmbDeWK83Mi';
				}
				function ensureTurnstile(callback){
					if(window.turnstile){callback();return;}
					window.onSoyjakTurnstileLoaded=function(){callback();};
					const s=document.createElement('script');
					s.src='https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&onload=onSoyjakTurnstileLoaded';
					s.onerror=function(){setStatus('\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u0437\u0430\u0433\u0440\u0443\u0437\u0438\u0442\u044c \u043f\u0440\u043e\u0432\u0435\u0440\u043a\u0443 Cloudflare');event('turnstile_load_error','');};
					document.head.appendChild(s);
				}
				function showTurnstile(){
					try{SoyjakPost.interaction();}catch(e){}
					setStatus('\u041f\u0440\u043e\u0432\u0435\u0440\u043a\u0430 Cloudflare\u2026');
					if(widget){
						try{window.turnstile.reset(widget);}catch(e){}
						return;
					}
					ensureTurnstile(function(){
						if(widget||!widgetEl)return;
						event('turnstile_ready','');
						widget=window.turnstile.render(widgetEl,{
							sitekey:siteKey(),size:'flexible','response-field':false,
							callback:function(token){
								turnstileToken=token;
								event('turnstile_solved','len='+token.length);
								probeCaptcha();
							},
							'error-callback':function(error){setStatus('\u041e\u0448\u0438\u0431\u043a\u0430 \u043f\u0440\u043e\u0432\u0435\u0440\u043a\u0438 Cloudflare');event('turnstile_error','code='+error);},
							'unsupported-callback':function(){setStatus('\u041f\u0440\u043e\u0432\u0435\u0440\u043a\u0430 \u043d\u0435 \u043f\u043e\u0434\u0434\u0435\u0440\u0436\u0438\u0432\u0430\u0435\u0442\u0441\u044f');event('turnstile_unsupported','');}
						});
					});
				}
				async function probeCaptcha(){
					try{
						const p=await fetch('/b6.php',{cache:'no-store',credentials:'same-origin'});
						event('captcha_probe','status='+p.status+' cf='+(p.headers.get('cf-mitigated')||'none'));
					}catch(e){
						event('captcha_probe_error','message='+String(e).slice(0,120));
					}
					startPost();
				}
				async function integrityToken(){
					let last='',failures=0,moduleLogged=false;
					const started=Date.now();
					event('integrity_start','extraProbe='+RUN_EXTRA_RECEIPT_PROBE
						+' activeNow='+(navigator.userActivation?.isActive??'unknown')
						+' hasBeen='+hasBeenActive());
					for(let i=0;i<150;i++){
						const wrapper=window.Integrity;
						if(!wrapper||typeof wrapper.check!=='function'){
							last='integrity wrapper missing';
							failures++;
						}else if(!wrapper.module){
							last='integrity module not loaded';
							failures++;
						}else{
							if(!moduleLogged){
								moduleLogged=true;
								event('integrity_module_ready','wait_ms='+(Date.now()-started));
							}
							const t0=Date.now();
							try{
								const token=await wrapper.check();
								event('integrity_check','ms='+(Date.now()-t0)+' len='+String(token).length);
								return token;
							}catch(e){
								last=String(e&&e.message?e.message:e);
								failures++;
							}
						}
						if(failures<=3||failures%20===0)event('integrity_retry','try='+failures+' message='+last.slice(0,120));
						await new Promise(r=>setTimeout(r,200));
					}
					event('integrity_failed','tries='+failures+' message='+last.slice(0,120));
					throw new Error(last||'integrity');
				}
				function setField(form,name,value){
					const el=form.querySelector('[name="'+name+'"]');
					if(!el)return;
					el.value=value||'';
					el.dispatchEvent(new Event('input',{bubbles:true}));
					el.dispatchEvent(new Event('change',{bubbles:true}));
				}
				function fillForm(form){
					setField(form,'board',DRAFT.board||'');
					if(DRAFT.thread)setField(form,'thread',DRAFT.thread);
					setField(form,'subject',DRAFT.subject||'');
					setField(form,'email',DRAFT.sage?'sage':(DRAFT.email||''));
					setField(form,'body',DRAFT.comment||'');
					if(DRAFT.password)setField(form,'password',DRAFT.password);
				}
				function isV4(addr){
					const parts=addr.split('.');
					if(parts.length!==4)return false;
					for(let i=0;i<4;i++){if(!parts[i]||isNaN(Number(parts[i])))return false;}
					return true;
				}
				function filterSdp(value,host){
					const crlf=String.fromCharCode(13,10);
					return value.split(crlf).filter(function(line){
						if(line.indexOf('a=candidate:')!==0)return true;
						const parts=line.trim().split(' ');
						const proto=(parts[2]||'').toLowerCase();
						const addr=parts[4]||'';
						const v6=addr.indexOf(':')>=0;
						return proto==='udp'&&(host===4?isV4(addr):v6);
					}).join(crlf);
				}
				async function receiptProbe(host){
					const number=host==='4.p.soyjak.st'?4:6;
					const base='https://'+host;
					try{
						const r=await fetch(base,{method:'POST',body:new FormData()});
						event('probe_http','host='+number+' status='+r.status);
					}catch(e){
						event('probe_http','host='+number+' err='+String(e&&e.message?e.message:e).slice(0,80));
					}
					try{
						const pc=new RTCPeerConnection({iceServers:[]});
						const dc=pc.createDataChannel('prick-webrtc');
						let got=false;
						dc.onmessage=function(e){
							try{
								const c=JSON.parse(e.data);
								if(c.type==='ping')dc.send(JSON.stringify({type:'pong',nonce:c.nonce}));
								else if(c.type==='result')got=true;
							}catch(err){}
						};
						await pc.setLocalDescription(await pc.createOffer());
						for(let i=0;i<50&&pc.iceGatheringState!=='complete';i++){
							await new Promise(function(r){setTimeout(r,100);});
						}
						const sdp=filterSdp(pc.localDescription.sdp||'',number);
						const r=await fetch(base+'/webrtc',{method:'POST',body:JSON.stringify({type:'offer',sdp:sdp}),signal:AbortSignal.timeout(6000)});
						if(!r.ok){event('probe_rtc','host='+number+' http='+r.status);try{pc.close();}catch(e){}return;}
						const ans=await r.json();
						await pc.setRemoteDescription({type:ans.type,sdp:filterSdp(ans.sdp||'',number)});
						for(let i=0;i<40;i++){
							await new Promise(function(r){setTimeout(r,200);});
							if(got||pc.connectionState==='failed')break;
						}
						event('probe_rtc','host='+number+' state='+pc.connectionState+' msg='+got);
						try{pc.close();}catch(e){}
					}catch(e){
						event('probe_rtc','host='+number+' err='+String(e&&e.message?e.message:e).slice(0,80));
					}
				}
				async function submitWithFetch(fd){
					window.__soyjakFetchFallback=null;
					try{
						const r=await fetch('/post.php',{method:'POST',body:fd,credentials:'same-origin',headers:{'Accept':'*/*','X-Requested-With':'XMLHttpRequest'}});
						const mitigated=r.headers.get('cf-mitigated');
						event('response','status='+r.status+' cf='+(mitigated||'none'));
						if(r.status===403||mitigated==='challenge'){
							posting=false;
							try{SoyjakPost.interaction();}catch(e){}
							const retried=location.search.indexOf('cf=')>=0;
							event('cf_retry','retried='+retried);
							if(!retried){
								setStatus('\u041f\u043e\u0432\u0442\u043e\u0440\u043d\u0430\u044f \u043f\u0440\u043e\u0432\u0435\u0440\u043a\u0430 Cloudflare\u2026');
								try{SoyjakPost.clearClearance();}catch(e){}
								setTimeout(function(){
									location.href=location.pathname+'?cf='+Date.now();
								},150);
								return;
							}
							showTurnstile();
							return;
						}
						const text=await r.text();
						let json;
						try{json=JSON.parse(text);}
						catch(e){
							setStatus('\u041e\u0442\u0432\u0435\u0442 \u0441\u0430\u0439\u0442\u0430: '+text.slice(0,120));
							event('invalid','len='+text.length);
							try{SoyjakPost.fail('\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u0440\u0430\u0437\u043e\u0431\u0440\u0430\u0442\u044c \u043e\u0442\u0432\u0435\u0442 \u0441\u0430\u0439\u0442\u0430');}catch(e){}
							posting=false;
							return;
						}
						if(json.error){
							const msg=String(json.error);
							setStatus(msg);
							event('error','message='+msg.slice(0,160));
							try{SoyjakPost.fail(msg);}catch(e){}
							posting=false;
							return;
						}
						if(json.id){
							event('success','id='+json.id);
							SoyjakPost.complete(String(json.id),json.redirect||'');
							return;
						}
						setStatus('\u041d\u0435\u043e\u0436\u0438\u0434\u0430\u043d\u043d\u044b\u0439 \u043e\u0442\u0432\u0435\u0442 \u0441\u0430\u0439\u0442\u0430');
						event('unexpected','');
						try{SoyjakPost.fail('\u041d\u0435\u043e\u0436\u0438\u0434\u0430\u043d\u043d\u044b\u0439 \u043e\u0442\u0432\u0435\u0442 \u0441\u0430\u0439\u0442\u0430');}catch(e){}
						posting=false;
					}catch(e){
						const msg=String(e&&e.message?e.message:e);
						setStatus('\u041e\u0448\u0438\u0431\u043a\u0430: '+msg);
						event('exception','message='+msg.slice(0,160));
						try{SoyjakPost.fail(msg);}catch(e){}
						posting=false;
					}
				}
				function attachmentAccepted(accept,attachment){
					const name=String(attachment.name||'').toLowerCase();
					const mime=String(attachment.mime||'').toLowerCase();
					return String(accept||'').split(',').some(function(raw){
						const token=raw.trim().toLowerCase();
						if(!token||token==='*/*')return true;
						if(token.slice(-2)==='/*')return mime.indexOf(token.slice(0,-1))===0;
						if(token.charAt(0)==='.')return name.slice(-token.length)===token;
						return mime===token;
					});
				}
				function parseSize(value){
					const match=String(value||'').trim().toLowerCase()
						.match(/^([0-9]+(?:\\.[0-9]+)?)\\s*(b|kb|kib|mb|mib|gb|gib)?$/);
					if(!match)return 0;
					const unit=match[2]||'';
					const factor=unit.indexOf('g')===0?1073741824
						:unit.indexOf('m')===0?1048576:unit.indexOf('k')===0?1024:1;
					return Math.round(Number(match[1])*factor);
				}
				function readMaxFileSize(form,fileInput){
					let value=fileInput.getAttribute('data-max-size')
						||fileInput.getAttribute('data-max-file-size')
						||fileInput.getAttribute('data-max_file_size')||'';
					const inputs=form.querySelectorAll('input');
					for(let i=0;i<inputs.length;i++){
						const name=String(inputs[i].name||'').toLowerCase();
						if((name==='max_file_size'||name==='max_size')&&inputs[i].value){
							value=inputs[i].value;
							break;
						}
					}
					return parseSize(value);
				}
				async function startPost(){
					if(posting)return;
					posting=true;
					try{
						const form=document.querySelector('form[name=post]');
						if(!form)throw new Error('post form not found');
						fillForm(form);
						const attachmentList=Array.isArray(DRAFT.attachments)?DRAFT.attachments:[];
						const hasAttachments=attachmentList.length>0;
						const fileInput=form.querySelector('input[type=file]');
						// The site removes #upload_file at load time and replaces it with
						// .dropzone-wrap (js/file-selector.js). The upload field is still "file".
						const dropZone=form.querySelector('.dropzone-wrap');
						const uploadEnabled=!!fileInput||!!(dropZone&&dropZone.offsetParent!==null);
						const fileField=fileInput&&fileInput.name?fileInput.name:(uploadEnabled?'file':'');
						const limitScript=form.querySelector('script[data-max-images]');
						const pageMax=limitScript?parseInt(limitScript.getAttribute('data-max-images'),10):-1;
						const inputMax=fileInput&&!fileInput.multiple?1:-1;
						const maxImages=Math.min(16,inputMax>=0?inputMax
							:(pageMax>=0?pageMax:Math.max(1,attachmentList.length)));
						const fileFields=attachmentList.map(function(_,i){
							return i===0?fileField:(fileField?fileField+(i+1):'');
						});
						event('attachment_form','count='+attachmentList.length+' field='+fileField
							+' max='+maxImages+' upload='+(uploadEnabled?1:0));
						if(hasAttachments){
							const errors=DRAFT.errors||{};
							if(!uploadEnabled||!fileField)throw new Error(errors.notAllowed
								||'This board does not accept files');
							if(maxImages<=0)throw new Error(errors.notAllowed||'This board does not accept files');
							if(attachmentList.length>maxImages){
								throw new Error(errors.tooMany||'Too many files for this board');
							}
							if(fileInput){
								const accept=fileInput.getAttribute('accept')||'';
								if(accept&&attachmentList.some(function(a){return !attachmentAccepted(accept,a);})){
									throw new Error(errors.format||'File format is not supported');
								}
								const maxSize=readMaxFileSize(form,fileInput);
								if(maxSize>0&&attachmentList.some(function(a){return Number(a.size)>maxSize;})){
									throw new Error(errors.tooLarge||'Attachments are too large');
								}
							}
						}
						setStatus('\u041e\u0442\u043f\u0440\u0430\u0432\u043a\u0430\u2026');
						event('page_env','vis='+document.visibilityState+' focus='+document.hasFocus()
							+' size='+window.innerWidth+'x'+window.innerHeight+' dpr='+window.devicePixelRatio);
						const probePromise=RUN_EXTRA_RECEIPT_PROBE?receiptProbe('4.p.soyjak.st'):Promise.resolve();
						const token=await integrityToken();
						if(RUN_EXTRA_RECEIPT_PROBE){
							const probeWait=Date.now();
							await probePromise.catch(function(){});
							event('probe_wait','ms='+(Date.now()-probeWait));
						}
						event('integrity_ready','len='+token.length+' hasBeen='+hasBeenActive());
						const fd=new FormData(form);
						fd.append('json_response','1');
						fd.append('post','Post');
						fd.append('integrity-v3',token);
						if(turnstileToken)fd.append('cf-turnstile-response',turnstileToken);
						event('request','integrityFields='+fd.getAll('integrity-v3').length
							+' activeNow='+(navigator.userActivation?.isActive??'unknown'));
						window.__soyjakFetchFallbackRunning=false;
						window.__soyjakFetchFallback=function(){
							event('native_fallback','source=webview');
							if(window.__soyjakFetchFallbackRunning)return;
							window.__soyjakFetchFallbackRunning=true;
							submitWithFetch(fd);
						};
						if(NATIVE_POST||hasAttachments){
							const fields=[];
							try{
								fd.forEach(function(value,name){
									if(typeof value==='string')fields.push([name,value]);
								});
							}catch(e){}
							if(fields.length){
								const languages=(navigator.languages&&navigator.languages.length)
									?navigator.languages.join(','):(navigator.language||'');
								try{
									SoyjakPost.post(JSON.stringify({fields:fields,referer:location.href,
										ua:navigator.userAgent||'',languages:languages,
										fileField:fileField,fileFields:fileFields,maxImages:maxImages,
										attachmentCount:hasAttachments?attachmentList.length:0}));
									event('native_post','fields='+fields.length
										+' attachments='+(hasAttachments?attachmentList.length:0)
										+' max='+maxImages+' token='+token.length);
									return;
								}catch(e){
									event('native_post','bridge_error='+String(e&&e.message?e.message:e).slice(0,120));
									if(hasAttachments)throw new Error(String(e&&e.message?e.message:e));
								}
							}else{
								event('native_post','no_fields');
								if(hasAttachments)throw new Error(DRAFT.errors&&DRAFT.errors.unavailable
									?DRAFT.errors.unavailable:'The attachment is unavailable');
							}
						}
						await submitWithFetch(fd);
					}catch(e){
						const msg=String(e&&e.message?e.message:e);
						setStatus('\u041e\u0448\u0438\u0431\u043a\u0430: '+msg);
						event('exception','message='+msg.slice(0,160));
							try{SoyjakPost.fail(msg);}catch(e){}
						posting=false;
					}
				}
				function patchWebRtc(){
					try{
						const Native=window.RTCPeerConnection;
						if(!Native||Native.__soyjakPatched)return;
						const Patched=function(config){
							const patched=Object.assign({},config||{});
							if(patched.iceCandidatePoolSize===undefined)patched.iceCandidatePoolSize=1;
							return new Native(patched);
						};
						Patched.prototype=Native.prototype;
						Patched.__soyjakPatched=true;
						window.RTCPeerConnection=Patched;
						event('webrtc_patch','applied=true');
					}catch(e){
						event('webrtc_patch','applied=false');
					}
				}
				async function webrtcPrewarm(){
					patchWebRtc();
					try{
						if(typeof window.RTCPeerConnection!=='function'){event('webrtc','supported=false');return;}
						const pc=new window.RTCPeerConnection({iceServers:[]});
						try{pc.createDataChannel('soyjak-prewarm');}catch(e){}
						const offer=await pc.createOffer();
						await pc.setLocalDescription(offer);
						await new Promise(r=>setTimeout(r,1200));
						const sdp=(pc.localDescription&&pc.localDescription.sdp)||'';
						const cands=(sdp.match(/a=candidate:/g)||[]).length;
						const mdns=(sdp.match(/\\.local/g)||[]).length;
						event('webrtc','ok=true cands='+cands+' mdns='+mdns+' state='+pc.iceGatheringState);
						try{pc.close();}catch(e){}
					}catch(e){
						event('webrtc','ok=false message='+String(e&&e.message?e.message:e).slice(0,120));
					}
				}
				async function init(){
					try{
						reportUserAgent();
						event('env2','chrome='+typeof window.chrome +' outer='+window.outerWidth+'/'+window.outerHeight +' uaData='+typeof navigator.userAgentData +' devMem='+navigator.deviceMemory +' conn='+typeof navigator.connection +' sw='+typeof navigator.serviceWorker +' gpu='+typeof navigator.gpu +' plugins='+navigator.plugins.length +' mime='+navigator.mimeTypes.length +' hc='+navigator.hardwareConcurrency +' touch='+navigator.maxTouchPoints +' screen='+screen.width+'x'+screen.height);
						const form=document.querySelector('form[name=post]');
						if(!form){event('form_missing','');setStatus('\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u043d\u0430\u0439\u0442\u0438 \u0444\u043e\u0440\u043c\u0443 \u043f\u043e\u0441\u0442\u0430');return;}
						fillForm(form);
						await webrtcPrewarm();
						createGate();
						createOverlay();
						event('overlay_ready','');
						SoyjakPost.tap(8,8,window.innerWidth||0);
						setTimeout(function(){
							const has=hasBeenActive();
							event('activation_probe','hasBeen='+has+' activated='+activated);
							if(activated)return;
							if(has){
								onActivated('auto');
							}else if(goBtn){
								try{SoyjakPost.interaction();}catch(e){}
								goBtn.style.display='inline-block';
								setStatus('\u041d\u0430\u0436\u043c\u0438\u0442\u0435 \u00ab\u041e\u0442\u043f\u0440\u0430\u0432\u0438\u0442\u044c\u00bb, \u0447\u0442\u043e\u0431\u044b \u043f\u0440\u043e\u0434\u043e\u043b\u0436\u0438\u0442\u044c');
								event('activation_manual','');
							}
						},900);
					}catch(e){
						event('init_error','message='+String(e).slice(0,160));
					}
				}
				setTimeout(init,300);
			})();
			""";
}

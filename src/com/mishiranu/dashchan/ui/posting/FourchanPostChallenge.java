package com.mishiranu.dashchan.ui.posting;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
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
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.fourchan.FourchanBrowserSession;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Posts a 4chan reply from the real thread page in a WebView.
 *
 * <p>Native requests to the 4chan CAPTCHA endpoint are answered by an anti-bot layer with
 * a JS-only firewall page or a short-lived cooldown, while the site page itself receives
 * the CAPTCHA and posts it normally. This dialog loads the thread page in the background
 * (the same idea as the Soyjak posting dialog), lets the site scripts run, fills the reply
 * form with the draft and shows the page so the user can solve the CAPTCHA and press the
 * site's Post button. The result is read from the page and from the XHR/fetch traffic of
 * the page itself; everything is written to the shared diagnostics log.</p>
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

	private WebView webView;
	private TextView statusView;
	private boolean finished;
	private boolean submitted;
	private boolean hookInstalled;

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
		int padding = Math.round(12f * density);
		LinearLayout root = new LinearLayout(context);
		root.setOrientation(LinearLayout.VERTICAL);
		LinearLayout bar = new LinearLayout(context);
		bar.setGravity(Gravity.CENTER_VERTICAL);
		bar.setPadding(padding, 0, padding, 0);
		statusView = new TextView(context);
		statusView.setText(R.string.fourchan_web_post_hint);
		bar.addView(statusView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		Button close = new Button(context);
		close.setText(R.string.close);
		close.setOnClickListener(v -> dismissAllowingStateLoss());
		bar.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));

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
				FourchanBrowserSession.log("fourchan_web_started url=" + truncate(url, 200));
			}

			@Override
			public void onPageFinished(WebView view, String url) {
				if (view != webView || url == null) return;
				FourchanBrowserSession.log("fourchan_web_finished url=" + truncate(url, 200)
						+ " title=" + truncate(view.getTitle(), 120));
				probePage(view, url);
				evaluateFill(view, url);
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
		root.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
		dialog.setContentView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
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
				+ " submitted=" + submitted);
		super.onDestroyView();
	}

	private void evaluateFill(WebView view, String url) {
		if (finished || submitted || webView != view) return;
		if (url == null || url.indexOf("/thread/") < 0) return;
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

	private void onBridgeEvent(String name, String details) {
		String event = name != null ? name : "";
		FourchanBrowserSession.log("fourchan_web_event name=" + event
				+ " details=" + truncate(details, 6000));
		if ("form_filled".equals(event)) {
			if (statusView != null) statusView.setText(R.string.fourchan_web_post_ready);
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
					FourchanBrowserSession.log("fourchan_web_twister_error text="
							+ truncate(error, 300));
				}
			} catch (JSONException ignored) {
				// A framed response that is not a twister; already logged above.
			}
		}
	}

	private void handlePostResponse(String url, int status, String text) {
		if (finished) return;
		FourchanBrowserSession.log("fourchan_web_post_response status=" + status
				+ " len=" + (text != null ? text.length() : -1));
		if (StringUtils.isEmpty(text)) return;
		JSONObject payload = parsePostPayload(text);
		if (payload != null) {
			String error = payload.optString("error");
			if (!StringUtils.isEmpty(error)) {
				showWebError(plainText(error));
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
			showWebError(error);
		}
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
		if (statusView != null) {
			statusView.setText(getString(R.string.fourchan_web_post_failed, text));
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
		if (text == null) return "";
		String value = text.replaceAll("(?is)<[^>]{1,300}>", " ").replaceAll("\\s+", " ").trim();
		return value.length() > 400 ? value.substring(0, 400) + "…" : value;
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
			+ "var ta=openForm(attempts===1);"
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
}

package com.mishiranu.dashchan.content.update;

import android.content.Context;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.ExecutorTask;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import org.json.JSONException;

public class UpdateChecker {
	private static final int TIMEOUT_MS = 10_000;
	private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
	private static final String USER_AGENT = "Dashchan_2 UpdateChecker";

	public interface Callback {
		void onResult(UpdateResult result);
	}

	public static class CheckTask extends ExecutorTask<Void, UpdateResult> {
		private final Context context;
		private final Callback callback;

		private CheckTask(Context context, Callback callback) {
			this.context = context.getApplicationContext();
			this.callback = callback;
		}

		@Override
		protected UpdateResult run() {
			return check(context);
		}

		@Override
		protected void onComplete(UpdateResult result) {
			if (callback != null) {
				callback.onResult(result);
			}
		}
	}

	public static CheckTask checkAsync(Context context, Callback callback) {
		CheckTask task = new CheckTask(context, callback);
		task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
		return task;
	}

	public static boolean shouldShowAutomatically(UpdateResult result) {
		return shouldShowAutomatically(result, BuildConfig.VERSION_CODE, Preferences.getUpdateSkippedVersionCode());
	}

	static boolean shouldShowAutomatically(UpdateResult result, int installedCode, int skippedCode) {
		if (result == null || result.status != UpdateResult.Status.UPDATE_AVAILABLE &&
				result.status != UpdateResult.Status.UPDATE_UNAVAILABLE) {
			return false;
		}
		// Unknown releases are useful for a manual check, but are not confirmed updates.
		return result.versionCode > installedCode && result.versionCode > 0 && result.versionCode != skippedCode;
	}

	private static UpdateResult check(Context context) {
		long now = System.currentTimeMillis();
		Preferences.setUpdateLastCheckTime(now);
		Exception lastException = null;
		boolean hasSource = false;
		String manifestUrl = UpdateConfiguration.getApplicationManifestUrl();
		if (!StringUtils.isEmpty(manifestUrl)) {
			hasSource = true;
			try {
				UpdateResult result = UpdateManifest.parse(downloadString(manifestUrl),
						context.getPackageName(), BuildConfig.VERSION_CODE);
				saveResult(result);
				return result;
			} catch (UpdateManifest.UnknownSchemaException | JSONException | IOException |
					RuntimeException e) {
				lastException = e;
			}
		}
		String releasesUrl = UpdateConfiguration.getGitHubReleasesUrl();
		String latestReleaseUrl = UpdateConfiguration.getGitHubLatestReleaseUrl();
		if (!StringUtils.isEmpty(releasesUrl) || !StringUtils.isEmpty(latestReleaseUrl)) {
			hasSource = true;
			try {
				UpdateResult result = GitHubReleaseFallback.check(releasesUrl, latestReleaseUrl,
						UpdateConfiguration.isBetaChannel());
				if (result != null) {
					saveResult(result);
					return result;
				}
			} catch (Exception e) {
				lastException = e;
			}
		}
		UpdateResult result = UpdateResult.error(hasSource ? describeError(lastException)
				: "Update sources are not configured");
		saveResult(result);
		return result;
	}

	private static void saveResult(UpdateResult result) {
		if (result.source != null) {
			Preferences.setUpdateLastSource(result.source.value);
		}
		if (result.status == UpdateResult.Status.ERROR) {
			Preferences.setUpdateLastError(result.errorMessage);
		} else {
			Preferences.setUpdateLastError(null);
		}
	}

	private static String describeError(Exception exception) {
		if (exception == null) {
			return "Unknown error";
		}
		String message = exception.getMessage();
		if (!StringUtils.isEmpty(message)) {
			return message;
		}
		return exception.getClass().getSimpleName();
	}

	static String downloadString(String urlString) throws IOException {
		NetworkDiagnostics trace = NetworkDiagnostics.startApp("updates");
		urlString = normalizeUrl(urlString);
		URLConnection rawConnection = new URL(urlString).openConnection();
		rawConnection.setConnectTimeout(TIMEOUT_MS);
		rawConnection.setReadTimeout(TIMEOUT_MS);
		rawConnection.setRequestProperty("User-Agent", USER_AGENT);
		rawConnection.setRequestProperty("Accept", "application/json");
		HttpURLConnection httpConnection = rawConnection instanceof HttpURLConnection
				? (HttpURLConnection) rawConnection : null;
		try {
			if (httpConnection != null) {
				httpConnection.setInstanceFollowRedirects(true);
				int responseCode = httpConnection.getResponseCode();
				if (trace != null) trace.event("http_response status=" + responseCode);
				if (responseCode == 403 || responseCode == 429) {
					throw new IOException("HTTP " + responseCode);
				}
				if (responseCode < 200 || responseCode >= 300) {
					throw new IOException("HTTP " + responseCode);
				}
			}
			try (InputStream input = rawConnection.getInputStream();
					ByteArrayOutputStream output = new ByteArrayOutputStream()) {
				byte[] buffer = new byte[8192];
				int total = 0;
				int count;
				while ((count = input.read(buffer)) != -1) {
					total += count;
					if (total > MAX_RESPONSE_BYTES) throw new IOException("Update response is too large");
					output.write(buffer, 0, count);
				}
				if (trace != null) trace.event("body_read bytes=" + total);
				return output.toString("UTF-8");
			}
		} catch (IOException e) {
			if (trace != null) trace.failure("request_failed", e);
			if (trace != null) trace.finishActivity("failed");
			throw e;
		} finally {
			if (trace != null) trace.finishActivity("connection_closed");
			if (httpConnection != null) {
				httpConnection.disconnect();
			}
		}
	}

	private static String normalizeUrl(String url) {
		if (url.startsWith("//")) {
			return "https:" + url;
		}
		return url;
	}
}

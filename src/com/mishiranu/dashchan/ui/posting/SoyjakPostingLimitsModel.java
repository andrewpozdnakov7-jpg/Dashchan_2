package com.mishiranu.dashchan.ui.posting;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import chan.content.Chan;
import chan.http.HttpHolder;
import chan.http.HttpRequest;
import com.mishiranu.dashchan.chan.soyjak.SoyjakChanConfiguration;
import com.mishiranu.dashchan.chan.soyjak.SoyjakDiagnostics;
import com.mishiranu.dashchan.content.async.HttpHolderTask;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the site's {@code data-max-images} value from the board reply form when the cache is stale
 * and keeps it in {@link SoyjakChanConfiguration}. The value is the same server-side limit
 * that js/file-selector.js uses for the drop zone.
 */
public final class SoyjakPostingLimitsModel extends ViewModel {
	private static final Pattern MAX_IMAGES = Pattern.compile(
			"data-max-images\\s*=\\s*[\"'](\\d{1,3})[\"']");

	final MutableLiveData<Integer> maxFiles = new MutableLiveData<>();
	private HttpHolderTask<Void, Integer> task;
	private String chanName, boardName;

	void load(Chan chan, String board) {
		if (chan == null || board == null || !(chan.configuration instanceof SoyjakChanConfiguration)) return;
		SoyjakChanConfiguration configuration = (SoyjakChanConfiguration) chan.configuration;
		int cached = configuration.getCachedMaxImages(board);
		if (cached >= 0) {
			SoyjakDiagnostics.event("posting_limit", "source=cache max=" + cached);
			maxFiles.setValue(cached);
			if (configuration.hasRecentLimit(board)) return;
		}
		if (task != null && Objects.equals(chanName, chan.name) && Objects.equals(boardName, board)) return;
		if (task != null) {
			task.cancel();
			task = null;
		}
		chanName = chan.name;
		boardName = board;
		int initial = cached;
		HttpHolderTask<Void, Integer> next = new HttpHolderTask<Void, Integer>(chan) {
			@Override
			protected Integer run(HttpHolder holder) {
				holder.setMayResolveFirewallBlock(false);
				try {
					String html = new HttpRequest(chan.locator.buildPath(board, ""), holder)
							.setTimeouts(10_000, 15_000).perform().readString();
					Matcher matcher = MAX_IMAGES.matcher(html);
					if (!matcher.find()) return null;
					int count = Integer.parseInt(matcher.group(1));
					return count >= 0 && count <= 16 ? count : null;
				} catch (Exception e) {
					return null;
				}
			}

			@Override
			protected void onComplete(Integer value) {
				if (task != this) return;
				task = null;
				if (configuration.getCachedMaxImages(board) != initial || configuration.hasRecentLimit(board)) {
					// The active form may already have supplied a newer limit.
					maxFiles.setValue(configuration.getCachedMaxImages(board));
				} else if (value != null) {
					configuration.setMaxImages(board, value);
					configuration.commit();
					SoyjakDiagnostics.event("posting_limit", "source=page max=" + value);
					maxFiles.setValue(value);
				} else {
					// Allow a later composer open to retry; the safe default stays in place.
					SoyjakDiagnostics.event("posting_limit", "source=page result=missing");
				}
			}
		};
		task = next;
		try {
			next.execute(ConcurrentUtils.SEPARATE_EXECUTOR);
		} catch (RuntimeException e) {
			task = null;
			next.cancel();
		}
	}

	@Override
	protected void onCleared() {
		if (task != null) {
			task.cancel();
			task = null;
		}
	}
}

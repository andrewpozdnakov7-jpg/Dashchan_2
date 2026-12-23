package com.mishiranu.dashchan.ui;

import androidx.lifecycle.ViewModel;
import com.mishiranu.dashchan.chan.arhivach.ArhivachBrowserSession;
import com.mishiranu.dashchan.chan.fourchan.FourchanBrowserSession;
import com.mishiranu.dashchan.chan.onechan.OnechanBrowserSession;
import com.mishiranu.dashchan.ui.navigator.Page;
import java.util.Objects;
import java.util.UUID;

/**
 * One user-initiated read in the foreground. Activity scope survives a rotation and Slooop's
 * stack recreation. No credentials, web documents or writes are queued here. Main thread only.
 * Soyjak keeps its own parsed result instead of making a second request.
 */
public final class SiteReadRecovery extends ViewModel {
	public record Request(String token, String owner, Page page, int number, boolean append) {
		public String site() { return page != null ? page.chanName : ArhivachBrowserSession.CHAN_NAME; }
	}

	private Request active;
	private Request ready;

	public Request start(String owner, Page page, int number, boolean append) {
		if (page == null || (!page.isThreadsOrPosts() && page.content != Page.Content.BOARDS)) return null;
		if (!ArhivachBrowserSession.CHAN_NAME.equals(page.chanName)
				&& !OnechanBrowserSession.CHAN_NAME.equals(page.chanName)
				&& !FourchanBrowserSession.CHAN_NAME.equals(page.chanName)) return null;
		return begin(owner, page, number, append);
	}

	public Request startTags(String owner, int number) {
		return begin(owner, null, number, number > 1);
	}

	private Request begin(String owner, Page page, int number, boolean append) {
		if (active != null || owner == null) return null;
		ready = null;
		active = new Request(UUID.randomUUID().toString(), owner, page, number, append);
		return active;
	}

	public Request find(String token) {
		return active != null && active.token.equals(token) ? active : null;
	}

	public boolean complete(Request request) {
		if (request == null || request != active) return false;
		ready = request;
		active = null;
		return true;
	}

	public void cancel(String token) {
		if (find(token) != null) active = null;
	}

	public void invalidate(String site) {
		if (active != null && active.site().equals(site)) active = null;
		if (ready != null && ready.site().equals(site)) ready = null;
	}

	public Request consume(String token, String owner, Page page) {
		if (ready == null || !ready.token.equals(token) || !ready.owner.equals(owner)
				|| !Objects.equals(ready.page, page)) return null;
		Request result = ready;
		ready = null;
		return result;
	}
}

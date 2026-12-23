package com.mishiranu.dashchan.content.async;

import android.util.Log;
import chan.content.Chan;
import chan.content.ChanPerformer;
import chan.content.ExtensionException;
import chan.content.InvalidResponseException;
import chan.content.RedirectException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.http.HttpValidator;
import chan.util.CommonUtils;
import com.mishiranu.dashchan.chan.arhivach.ArhivachChanPerformer;
import com.mishiranu.dashchan.chan.arhivach.ArhivachQuery;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.NetworkActivityCheck;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;

public class ReadThreadsTask extends HttpHolderTask<Void, Boolean> {
	private final Callback callback;
	private final Chan chan;
	private final String boardName;
	private final int pageNumber;
	private final HttpValidator validator;
	private final boolean append;
	private final ChanPerformer.ReadThreadsResult recovered;

	private ArrayList<PostItem> postItems;
	private int boardSpeed = 0;
	private HttpValidator resultValidator;
	private PostItem.HideState.Map<String> hiddenThreads;
	private ArhivachQuery arhivachQuery;
	private int arhivachPagesCount;

	private RedirectException.Target target;
	private boolean combinedFeed;
	private String expectedFeedAccess, resultFeedAccess;
	private boolean usedFeedValidator;
	private NetworkActivityCheck.FeedOperation feedOperation;
	private NetworkActivityCheck networkCheck;
	private String outcome = "unknown";

	private ErrorItem errorItem;

	public interface Callback {
		void onReadThreadsSuccess(List<PostItem> postItems, int pageNumber,
				int boardSpeed, boolean append, boolean checkModified, HttpValidator validator,
				PostItem.HideState.Map<String> hiddenThreads);
		default void onReadArhivachThreadsSuccess(List<PostItem> postItems, int pageNumber,
				int boardSpeed, boolean append, boolean checkModified, HttpValidator validator,
				PostItem.HideState.Map<String> hiddenThreads, int pagesCount) {
			onReadThreadsSuccess(postItems, pageNumber, boardSpeed, append, checkModified, validator, hiddenThreads);
		}
		void onReadThreadsRedirect(RedirectException.Target target);
		void onReadThreadsFail(ErrorItem errorItem, int pageNumber);
	}

	public ReadThreadsTask(Callback callback, Chan chan, String boardName, int pageNumber,
			HttpValidator validator, boolean append) {
		this(callback, chan, boardName, pageNumber, validator, append, null);
	}

	public ReadThreadsTask(Callback callback, Chan chan, String boardName, int pageNumber,
			HttpValidator validator, boolean append, ChanPerformer.ReadThreadsResult recovered) {
		super(chan);
		this.callback = callback;
		this.chan = chan;
		this.boardName = boardName;
		this.pageNumber = pageNumber;
		this.validator = validator;
		this.append = append;
		this.recovered = recovered;
	}

	public ReadThreadsTask forCombinedFeed(String expectedAccess, NetworkActivityCheck.FeedOperation operation) {
		combinedFeed = true;
		expectedFeedAccess = expectedAccess;
		feedOperation = operation;
		return this;
	}

	public ReadThreadsTask forArhivachQuery(ArhivachQuery query) {
		arhivachQuery = query.isDefault() ? null : query;
		return this;
	}

	public String getFeedAccess() { return resultFeedAccess; }
	public boolean usedFeedValidator() { return usedFeedValidator; }

	public void recordFeedApplication(boolean applied, boolean reusedSnapshot) {
		if (networkCheck != null) networkCheck.event("feed_result_applied applied=" + applied
				+ " reused_snapshot=" + reusedSnapshot, false);
	}

	public int getPageNumber() {
		return pageNumber;
	}

	@Override
	protected Boolean run(HttpHolder holder) {
		boolean excluded = combinedFeed && (isCancelled() || chan.name == null
				|| !Preferences.isChanEnabled(chan.name) || Chan.get(chan.name).name == null);
		String accessBefore = combinedFeed && !excluded ? FeedReadAccess.fingerprint(chan) : null;
		HttpValidator requestValidator = !combinedFeed || accessBefore != null && accessBefore.equals(expectedFeedAccess)
				? validator : null;
		usedFeedValidator = combinedFeed && requestValidator != null;
		networkCheck = NetworkActivityCheck.startBoard(chan, boardName, pageNumber, combinedFeed, feedOperation,
				requestValidator != null);
		holder.setNetworkActivityCheck(networkCheck);
		holder.setNetworkActivityOperation(combinedFeed ? "combined_feed" : "board_threads");
		if (excluded || combinedFeed && (isCancelled() || !Preferences.isChanEnabled(chan.name)
				|| Chan.get(chan.name).name == null)) {
			outcome = "cancelled";
			errorItem = new ErrorItem(ErrorItem.Type.UNSUPPORTED_SERVICE);
			return false;
		}
		boolean adaptive = com.mishiranu.dashchan.content.Preferences.isAdaptiveWatcherEnabled() && recovered == null;
		if (adaptive) holder.setWatcherRead(false);
		try {
			ChanPerformer.ReadThreadsResult result;
			try {
				if (arhivachQuery != null && chan.performer instanceof ArhivachChanPerformer performer) {
					var filtered = performer.readFilteredThreads(arhivachQuery, pageNumber, holder, requestValidator);
					result = filtered.result();
					arhivachPagesCount = filtered.pagesCount();
				} else {
					result = recovered != null ? recovered : chan.performer.safe().onReadThreads(new ChanPerformer.ReadThreadsData(boardName,
							pageNumber, holder, requestValidator));
				}
			} catch (RedirectException e) {
				RedirectException.Target target = e.obtainTarget(chan.name);
				if (target == null) {
					throw HttpException.createNotFoundException();
				}
				if (target.threadNumber != null) {
					Log.e("ReadThreadsTask", "Only board redirects allowed");
					errorItem = new ErrorItem(ErrorItem.Type.INVALID_DATA_FORMAT);
					return false;
				} else if (chan.name.equals(target.chanName) && CommonUtils.equals(boardName, target.boardName)) {
					throw HttpException.createNotFoundException();
				} else {
					this.target = target;
					outcome = "redirect";
					return true;
				}
			}
			if (result == null) {
				throw HttpException.createNotFoundException();
			}
			ArrayList<PostItem> postItems = new ArrayList<>(result.threads.size());
			ArrayList<String> threadNumbers = new ArrayList<>(result.threads.size());
			String canonicalBoard = chan.configuration.safe().obtainBoard(boardName).threadBoardName;
			String threadBoardName = canonicalBoard != null ? canonicalBoard : boardName;
			for (ChanPerformer.ReadThreadsResult.Thread thread : result.threads) {
				postItems.add(PostItem.createThread(thread.posts, thread.postsCount, thread.filesCount,
						thread.postsWithFilesCount, chan, threadBoardName, thread.threadNumber));
				threadNumbers.add(thread.threadNumber);
			}
			this.postItems = postItems;
			this.boardSpeed = result.boardSpeed;
			this.resultValidator = result.validator != null ? result.validator : holder.extractValidator();
			hiddenThreads = CommonDatabase.getInstance().getThreads()
					.getFlags(chan.name, threadBoardName, threadNumbers);
			if (adaptive && !isCancelled() && !holder.isWatcherChallenge() && holder.getWatcherStatus() < 400)
				com.mishiranu.dashchan.content.service.WatcherSiteAvailability.onSuccess(chan.name, boardName);
			outcome = "success";
			return true;
		} catch (HttpException e) {
			int responseCode = e.getResponseCode();
			if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
				outcome = "not_modified";
				if (adaptive && !isCancelled() && !holder.isWatcherChallenge())
					com.mishiranu.dashchan.content.service.WatcherSiteAvailability.onSuccess(chan.name, boardName);
				return true;
			}
			if (responseCode == HttpURLConnection.HTTP_NOT_FOUND ||
					responseCode == HttpURLConnection.HTTP_GONE) {
				errorItem = new ErrorItem(ErrorItem.Type.BOARD_NOT_EXISTS);
			} else {
				errorItem = e.getErrorItemAndHandle();
			}
			return false;
		} catch (ExtensionException | InvalidResponseException e) {
			errorItem = e.getErrorItemAndHandle();
			return false;
		} finally {
			chan.configuration.commit();
			if (combinedFeed && accessBefore != null && accessBefore.equals(FeedReadAccess.fingerprint(chan))) {
				resultFeedAccess = accessBefore;
			}
		}
	}

	@Override
	protected void onHolderReleased() {
		if (networkCheck != null) networkCheck.finishBoard(isCancelled() ? "cancelled"
				: "unknown".equals(outcome) ? "failed" : outcome);
	}

	@Override
	public void onComplete(Boolean success) {
		if (success) {
			if (target != null) {
				callback.onReadThreadsRedirect(target);
			} else if (arhivachQuery != null) {
				callback.onReadArhivachThreadsSuccess(postItems, pageNumber, boardSpeed, append,
						validator != null, resultValidator, hiddenThreads, arhivachPagesCount);
			} else {
				callback.onReadThreadsSuccess(postItems, pageNumber, boardSpeed, append,
						validator != null, resultValidator, hiddenThreads);
			}
		} else {
			callback.onReadThreadsFail(errorItem, pageNumber);
		}
	}
}

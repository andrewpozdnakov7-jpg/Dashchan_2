package com.mishiranu.dashchan.content.async;

import chan.content.Chan;
import chan.content.ChanPerformer;
import chan.content.ExtensionException;
import chan.content.InvalidResponseException;
import chan.content.model.BoardCategory;
import chan.http.HttpException;
import chan.http.HttpHolder;
import com.mishiranu.dashchan.content.database.ChanDatabase;
import com.mishiranu.dashchan.content.model.ErrorItem;

public class ReadBoardsTask extends HttpHolderTask<Void, ErrorItem> {
	private final Callback callback;
	private final Chan chan;
	private final ChanPerformer.ReadBoardsResult recovered;

	public interface Callback {
		void onReadBoardsSuccess();
		void onReadBoardsFail(ErrorItem errorItem);
	}

	public ReadBoardsTask(Callback callback, Chan chan) {
		this(callback, chan, null);
	}

	public ReadBoardsTask(Callback callback, Chan chan, ChanPerformer.ReadBoardsResult recovered) {
		super(chan);
		this.callback = callback;
		this.chan = chan;
		this.recovered = recovered;
	}

	@Override
	protected ErrorItem run(HttpHolder holder) {
		boolean adaptive = com.mishiranu.dashchan.content.Preferences.isAdaptiveWatcherEnabled() && recovered == null;
		if (adaptive) holder.setWatcherRead(false);
		try {
			ChanPerformer.ReadBoardsResult result = recovered != null ? recovered : chan.performer.safe()
					.onReadBoards(new ChanPerformer.ReadBoardsData(holder));
			BoardCategory[] boardCategories = result != null ? result.boardCategories : null;
			if (boardCategories != null && boardCategories.length == 0) {
				boardCategories = null;
			}
			if (boardCategories != null) {
				chan.configuration.updateFromBoards(boardCategories);
			}
			if (!ChanDatabase.getInstance().setBoards(chan.name, boardCategories)) {
				return new ErrorItem(ErrorItem.Type.EMPTY_RESPONSE);
			}
			if (adaptive && !isCancelled() && !holder.isWatcherChallenge() && holder.getWatcherStatus() < 400)
				com.mishiranu.dashchan.content.service.WatcherSiteAvailability.onSuccess(chan.name, null);
			return null;
		} catch (ExtensionException | HttpException | InvalidResponseException e) {
			return e.getErrorItemAndHandle();
		} finally {
			chan.configuration.commit();
		}
	}

	@Override
	protected void onComplete(ErrorItem result) {
		if (result == null) {
			callback.onReadBoardsSuccess();
		} else {
			callback.onReadBoardsFail(result);
		}
	}
}

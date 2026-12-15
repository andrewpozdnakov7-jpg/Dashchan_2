package com.mishiranu.dashchan.ui.posting;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import chan.content.Chan;
import com.mishiranu.dashchan.content.async.ReadBoardsTask;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.util.ConcurrentUtils;

/** A direct thread link can bypass the board list. Reuse its normal reader once per composer. */
public final class FourchanReplyRulesModel extends ViewModel implements ReadBoardsTask.Callback {
	final MutableLiveData<Boolean> updated = new MutableLiveData<>();
	private ReadBoardsTask task;
	private boolean attempted;

	void load(Chan chan) {
		if (attempted) return;
		attempted = true;
		task = new ReadBoardsTask(this, chan);
		try {
			task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
		} catch (java.util.concurrent.RejectedExecutionException e) {
			task.cancel();
			task = null;
		}
	}

	@Override
	public void onReadBoardsSuccess() {
		if (task == null) return;
		task = null;
		updated.setValue(true);
	}

	@Override
	public void onReadBoardsFail(ErrorItem errorItem) {
		// Keep the cached configuration, including the draft, on a transient error.
		task = null;
	}

	@Override
	protected void onCleared() {
		if (task != null) task.cancel();
		task = null;
	}
}

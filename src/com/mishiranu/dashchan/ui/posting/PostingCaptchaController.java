package com.mishiranu.dashchan.ui.posting;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanPerformer;
import chan.util.CommonUtils;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.ReadCaptchaTask;
import com.mishiranu.dashchan.content.async.TaskViewModel;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.storage.DraftsStorage;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.AndroidUtils;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Captcha state owner. The form stays in the Fragment; Host exists only for its view lifetime. */
public final class PostingCaptchaController implements ReadCaptchaTask.Callback {
	private static final long REUSABLE_RESULT_MAX_AGE_MS = 60000L;
	private static final long MTCAPTCHA_SEND_WINDOW_MS = 50000L;
	private static final Set<String> REUSABLE_ANSWER_FIELDS = Set.of(ChanPerformer.CaptchaData.CHALLENGE,
			ChanPerformer.CaptchaData.INPUT, ReadCaptchaTask.RECAPTCHA_SKIP_RESPONSE);
	interface Host {
		void updateSendButtonState();
		void showLoading();
		void showCaptcha(ReadCaptchaTask.CaptchaState state, ChanConfiguration.Captcha.Input input,
				Bitmap image, boolean large, boolean blackAndWhite);
		default void showCaptcha(ReadCaptchaTask.CaptchaState state, ChanConfiguration.Captcha.Input input,
				Bitmap image, boolean large, boolean blackAndWhite, boolean answerSaved) {
			showCaptcha(state, input, image, large, blackAndWhite);
		}
		void setInput(String text);
		default void setPresentationRestoring(boolean restoring) {}
		void showError(ErrorItem errorItem);
		void updatePostingConfigurationIfNeeded();
	}

	/** A detached send snapshot: its data is copied, never the controller's live payload. */
	static final class CaptchaSnapshot {
		final String type;
		final ReadCaptchaTask.CaptchaState state;
		final ChanPerformer.CaptchaData data;
		final ChanConfiguration.Captcha.Input input;
		final ChanConfiguration.Captcha.Validity validity;
		final boolean needLoad;
		CaptchaSnapshot(String type, ReadCaptchaTask.CaptchaState state, ChanPerformer.CaptchaData data,
				ChanConfiguration.Captcha.Input input, ChanConfiguration.Captcha.Validity validity) {
			this.type = type; this.state = state; this.data = data; this.input = input; this.validity = validity;
			needLoad = state == ReadCaptchaTask.CaptchaState.MAY_LOAD;
		}
	}

	private Host host;
	private final LongSupplier clock;
	private String chanName, boardName, threadNumber;
	private String captchaType;
	private ReadCaptchaTask.CaptchaState captchaState;
	private ChanPerformer.CaptchaData captchaData;
	private String loadedCaptchaType;
	private ChanConfiguration.Captcha.Input loadedCaptchaInput;
	private ChanConfiguration.Captcha.Validity loadedCaptchaValidity;
	private Bitmap captchaImage;
	private boolean captchaLarge;
	private boolean captchaBlackAndWhite;
	private long captchaLoadTime;
	private boolean loading;

	PostingCaptchaController() { this(SystemClock::elapsedRealtime); }
	PostingCaptchaController(LongSupplier clock) { this.clock = clock; }

	void configure(String chanName, String boardName, String threadNumber, String captchaType) {
		this.chanName = chanName; this.boardName = boardName; this.threadNumber = threadNumber;
		this.captchaType = captchaType;
	}
	void attachView(Host host) { this.host = host; }
	void detachView() { host = null; }
	boolean canSend() { return captchaState != null && captchaState != ReadCaptchaTask.CaptchaState.NEED_LOAD; }
	boolean isLoading() { return loading; }
	boolean isGraphicChallenge(long loadTime) {
		return captchaState == ReadCaptchaTask.CaptchaState.CAPTCHA && captchaLoadTime == loadTime
				&& captchaImage != null && !captchaImage.isRecycled();
	}

	long getLoadTime() { return captchaLoadTime; }

	private boolean hasMtcaptchaResponse() {
		return captchaData != null && captchaData.get(ReadCaptchaTask.MTCAPTCHA_RESPONSE) != null;
	}

	boolean isMtcaptchaExpired() {
		return hasMtcaptchaResponse() && clock.getAsLong() - captchaLoadTime >= MTCAPTCHA_SEND_WINDOW_MS;
	}

	void consumeMtcaptchaResponse() {
		if (hasMtcaptchaResponse()) {
			captchaLoadTime = 0L;
			showCaptcha(ReadCaptchaTask.CaptchaState.NEED_LOAD, null, null, null, null, null, false, false);
		}
	}

	CaptchaSnapshot snapshot(String userInput) {
		ChanPerformer.CaptchaData data = captchaData != null ? captchaData.copy() : null;
		if (data != null && (captchaState == ReadCaptchaTask.CaptchaState.CAPTCHA
				|| data.get(ChanPerformer.CaptchaData.INPUT) == null)) {
			// A solved challenge (SKIP) may already carry its answer in the data, for example
			// the image choices of a 4chan "tasks" CAPTCHA; the hidden form must not erase it.
			data.put(ChanPerformer.CaptchaData.INPUT, userInput);
		}
		return new CaptchaSnapshot(loadedCaptchaType != null ? loadedCaptchaType : captchaType,
				captchaState, data, loadedCaptchaInput, loadedCaptchaValidity);
	}

	DraftsStorage.CaptchaDraft createDraft(String input) {
		return new DraftsStorage.CaptchaDraft(captchaType, captchaState, captchaData, loadedCaptchaType,
				loadedCaptchaInput, loadedCaptchaValidity, input, captchaImage, captchaLarge,
				captchaBlackAndWhite, captchaLoadTime, boardName, threadNumber);
	}

	Bundle saveReusableDraft(DraftsStorage.CaptchaDraft draft, ChanConfiguration.Captcha config) {
		ReadCaptchaTask.CaptchaState state = draft.captchaState;
		if (!isReusableResult(state) || draft.image != null
				|| draft.loadedCaptchaType != null && !CommonUtils.equals(captchaType, draft.loadedCaptchaType)) return null;
		ChanPerformer.CaptchaData original = draft.captchaData;
		// A pass carrying an authorization cookie must be reacquired through the existing pass flow.
		if (state == ReadCaptchaTask.CaptchaState.PASS && original != null && !original.isEmpty()) return null;
		ChanPerformer.CaptchaData data = original != null ? original.copyAllowed(REUSABLE_ANSWER_FIELDS, 4096) : null;
		if (original != null && data == null) return null;
		long age = clock.getAsLong() - draft.loadTime;
		if (!isFresh(draft.loadTime, age, state, data, config)) return null;
		Bundle saved = new Bundle();
		saved.putString("chan", chanName);
		saved.putString("board", boardName);
		saved.putString("thread", threadNumber);
		saved.putString("type", captchaType);
		saved.putString("loadedType", draft.loadedCaptchaType);
		saved.putString("state", state.name());
		saved.putLong("elapsedLoadTime", draft.loadTime);
		saved.putLong("wallLoadTime", System.currentTimeMillis() - age);
		saved.putParcelable("data", data);
		return saved;
	}

	DraftsStorage.CaptchaDraft restoreReusableDraft(Bundle saved, ChanConfiguration.Captcha config) {
		if (saved == null || !CommonUtils.equals(chanName, saved.getString("chan"))
				|| !CommonUtils.equals(boardName, saved.getString("board"))
				|| !CommonUtils.equals(threadNumber, saved.getString("thread"))
				|| !CommonUtils.equals(captchaType, saved.getString("type"))) return null;
		ReadCaptchaTask.CaptchaState state = ReadCaptchaTask.CaptchaState.fromSaved(saved.getString("state"));
		String loadedType = saved.getString("loadedType");
		if (!isReusableResult(state) || loadedType != null && !CommonUtils.equals(captchaType, loadedType)) return null;
		ChanPerformer.CaptchaData data = AndroidUtils.getParcelable(saved, "data", ChanPerformer.CaptchaData.class);
		if (data != null && (data.copyAllowed(REUSABLE_ANSWER_FIELDS, 4096) == null
				|| state == ReadCaptchaTask.CaptchaState.PASS && !data.isEmpty())) return null;
		long loadTime = saved.getLong("elapsedLoadTime");
		long wallLoadTime = saved.getLong("wallLoadTime");
		if (!isFresh(loadTime, clock.getAsLong() - loadTime, state, data, config)
				|| !isFresh(wallLoadTime, System.currentTimeMillis() - wallLoadTime, state, data, config)) return null;
		return new DraftsStorage.CaptchaDraft(captchaType, state, data, loadedType,
				config.input, config.validity, null, null, false, false, loadTime, boardName, threadNumber);
	}

	private static boolean isReusableResult(ReadCaptchaTask.CaptchaState state) {
		return state == ReadCaptchaTask.CaptchaState.SKIP || state == ReadCaptchaTask.CaptchaState.PASS;
	}

	private static boolean isFresh(long loadTime, long age, ReadCaptchaTask.CaptchaState state,
			ChanPerformer.CaptchaData data, ChanConfiguration.Captcha config) {
		if (loadTime <= 0L || age < 0L) return false;
		if (hasSavedAnswer(state, data) && config.ttl <= 0) return false;
		long maxAge = config.ttl > 0 ? Math.min(config.ttl * 1000L, REUSABLE_RESULT_MAX_AGE_MS)
				: REUSABLE_RESULT_MAX_AGE_MS;
		return age < maxAge;
	}

	boolean restoreDraft(DraftsStorage.CaptchaDraft draft, boolean savedState, ChanConfiguration.Captcha captcha) {
		if (draft == null || host == null) return false;
		Host restoringHost = host;
		restoringHost.setPresentationRestoring(true);
		try { return restoreDraftData(draft, savedState, captcha); }
		finally { restoringHost.setPresentationRestoring(false); }
	}

	private boolean restoreDraftData(DraftsStorage.CaptchaDraft draft, boolean savedState, ChanConfiguration.Captcha captcha) {
		loading = false;
		if (draft.captchaState == ReadCaptchaTask.CaptchaState.CAPTCHA
				&& (draft.image == null || draft.image.isRecycled())) return false;
		if (savedState) {
			if (draft.captchaState == null) return false;
			captchaLoadTime = draft.loadTime;
			showCaptcha(draft.captchaState, draft.captchaData, draft.loadedCaptchaType,
					draft.loadedInput, draft.loadedValidity, draft.image, draft.large, draft.blackAndWhite);
			host.setInput(draft.text);
			return true;
		}
		if (draft.loadedCaptchaType != null) return false;
		captchaLoadTime = draft.loadTime;
		if (!canRestoreStoredDraft(draft, captcha.validity)) return false;
		if (draft.captchaState == ReadCaptchaTask.CaptchaState.CAPTCHA && draft.image != null) {
			showCaptcha(ReadCaptchaTask.CaptchaState.CAPTCHA, draft.captchaData, null,
					draft.loadedInput, draft.loadedValidity, draft.image, draft.large, draft.blackAndWhite);
			host.setInput(draft.text);
			return true;
		} else if (draft.captchaState == ReadCaptchaTask.CaptchaState.SKIP || draft.captchaState == ReadCaptchaTask.CaptchaState.PASS) {
			showCaptcha(draft.captchaState, draft.captchaData, null, null, draft.loadedValidity, null, false, false);
			return true;
		}
		return false;
	}

	boolean canRestoreStoredDraft(DraftsStorage.CaptchaDraft draft, ChanConfiguration.Captcha.Validity validity) {
		if (draft.loadedCaptchaType != null || !CommonUtils.equals(captchaType, draft.captchaType)) return false;
		if (validity == null) validity = ChanConfiguration.Captcha.Validity.SHORT_LIFETIME;
		if (draft.loadedValidity != null && (draft.captchaState != ReadCaptchaTask.CaptchaState.CAPTCHA
				|| validity.compareTo(draft.loadedValidity) >= 0)) validity = draft.loadedValidity;
		switch (validity) {
			case SHORT_LIFETIME: return false;
			case IN_THREAD: return CommonUtils.equals(boardName, draft.boardName) && CommonUtils.equals(threadNumber, draft.threadNumber);
			case IN_BOARD_SEPARATELY: return CommonUtils.equals(boardName, draft.boardName) && ((threadNumber == null) == (draft.threadNumber == null));
			case IN_BOARD: return CommonUtils.equals(boardName, draft.boardName);
			case LONG_LIFETIME: return true;
			default: return false;
		}
	}

	void bindState(Fragment owner) {
		CaptchaViewModel viewModel = new ViewModelProvider(owner).get(CaptchaViewModel.class);
		viewModel.observe(owner.getViewLifecycleOwner(), this);
	}

	void refreshCaptcha(Fragment owner, boolean forceCaptcha, boolean mayShowLoadButton, boolean restart) {
		if (host == null) return;
		captchaState = null;
		loading = true;
		loadedCaptchaType = null;
		captchaLoadTime = 0L;
		host.updateSendButtonState();
		host.showLoading();
		CaptchaViewModel viewModel = new ViewModelProvider(owner).get(CaptchaViewModel.class);
		if (restart || !viewModel.hasTaskOrValue()) {
			Chan chan = Chan.get(chanName);
			List<String> captchaPass = forceCaptcha ? null : Preferences.getCaptchaPass(chan);
			ReadCaptchaTask task = new ReadCaptchaTask(viewModel.callback, null, captchaType, null, captchaPass,
					mayShowLoadButton, chan, boardName, threadNumber);
			task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
			viewModel.attach(task);
		}
	}

	public static class CaptchaViewModel extends TaskViewModel.Proxy<ReadCaptchaTask, ReadCaptchaTask.Callback> {
		private String savedDraftKey;
		private DraftsStorage.CaptchaDraft savedDraft;

		String retainDraft(DraftsStorage.CaptchaDraft draft) {
			savedDraft = draft;
			savedDraftKey = UUID.randomUUID().toString();
			return savedDraftKey;
		}

		DraftsStorage.CaptchaDraft getRetainedDraft(String key) {
			return key != null && key.equals(savedDraftKey) ? savedDraft : null;
		}
	}

	@Override
	public void onReadCaptchaSuccess(ReadCaptchaTask.Result result) {
		if (host == null) return;
		loading = false;
		captchaLoadTime = clock.getAsLong();
		showCaptcha(result.captchaState, result.captchaData, result.captchaType, result.input, result.validity,
				result.image, result.large, result.blackAndWhite);
		host.updatePostingConfigurationIfNeeded();
	}
	@Override
	public void onReadCaptchaError(ErrorItem errorItem) {
		if (host == null) return;
		loading = false;
		host.showError(errorItem);
		host.updatePostingConfigurationIfNeeded();
	}

	private void showCaptcha(ReadCaptchaTask.CaptchaState state, ChanPerformer.CaptchaData data,
			String type, ChanConfiguration.Captcha.Input input, ChanConfiguration.Captcha.Validity validity,
			Bitmap image, boolean large, boolean blackAndWhite) {
		captchaState = state;
		if (captchaImage != null && captchaImage != image) captchaImage.recycle();
		captchaData = data; captchaImage = image; captchaLarge = large; captchaBlackAndWhite = blackAndWhite;
		loadedCaptchaType = type;
		if (type != null) {
			ChanConfiguration.Captcha captcha = Chan.get(chanName).configuration.safe().obtainCaptcha(type);
			if (input == null) input = captcha.input;
			if (validity == null) validity = captcha.validity;
		}
		loadedCaptchaInput = input; loadedCaptchaValidity = validity;
		host.showCaptcha(state, input, image, large, blackAndWhite, hasSavedAnswer(state, data));
		host.updateSendButtonState();
	}

	static boolean hasSavedAnswer(ReadCaptchaTask.CaptchaState state, ChanPerformer.CaptchaData data) {
		// SKIP also means "not required". Only actual solution data is a solved challenge.
		// PASS is authorization and must keep its existing presentation, not celebrate a solution.
		return state == ReadCaptchaTask.CaptchaState.SKIP && data != null
				&& (!chan.util.StringUtils.isEmpty(data.get(ReadCaptchaTask.RECAPTCHA_SKIP_RESPONSE))
						|| !chan.util.StringUtils.isEmpty(data.get(ReadCaptchaTask.MTCAPTCHA_RESPONSE))
						|| !chan.util.StringUtils.isEmpty(data.get(ChanPerformer.CaptchaData.CHALLENGE))
						|| !chan.util.StringUtils.isEmpty(data.get(ChanPerformer.CaptchaData.INPUT)));
	}
}

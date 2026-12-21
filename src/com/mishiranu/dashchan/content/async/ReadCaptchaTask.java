package com.mishiranu.dashchan.content.async;

import android.graphics.Bitmap;
import android.util.Pair;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanPerformer;
import chan.content.ExtensionException;
import chan.content.InvalidResponseException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.chan.aoba.AobaChanConfiguration;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.net.RecaptchaReader;
import com.mishiranu.dashchan.util.GraphicsUtils;
import java.util.List;

public class ReadCaptchaTask extends ExecutorTask<Void, Pair<ErrorItem, ReadCaptchaTask.Result>> {
	public static final String RECAPTCHA_SKIP_RESPONSE = "recaptcha_skip_response";
	public static final String MTCAPTCHA_RESPONSE = "mtcaptcha_response";

	private final HttpHolder chanHolder;
	private final HttpHolder fallbackHolder = new HttpHolder(Chan.getFallback());

	private final Callback callback;
	private final CaptchaReader captchaReader;

	private final String captchaType;
	private final List<String> captchaPass;
	private final boolean mayShowLoadButton;
	private final String requirement;
	private final Chan chan;
	private final String boardName;
	private final String threadNumber;

	public interface Callback {
		void onReadCaptchaSuccess(Result result);
		void onReadCaptchaError(ErrorItem errorItem);
	}

	public static class Result {
		public final CaptchaState captchaState;
		public final ChanPerformer.CaptchaData captchaData;
		public final String captchaType;
		public final ChanConfiguration.Captcha.Input input;
		public final ChanConfiguration.Captcha.Validity validity;
		public final Bitmap image;
		public final boolean large;
		public final boolean blackAndWhite;

		public Result(CaptchaState captchaState, ChanPerformer.CaptchaData captchaData,
				String captchaType, ChanConfiguration.Captcha.Input input, ChanConfiguration.Captcha.Validity validity,
				Bitmap image, boolean large, boolean blackAndWhite) {
			this.captchaState = captchaState;
			this.captchaData = captchaData;
			this.captchaType = captchaType;
			this.input = input;
			this.validity = validity;
			this.image = image;
			this.large = large;
			this.blackAndWhite = blackAndWhite;
		}
	}

	public enum CaptchaState {
		CAPTCHA, SKIP, PASS, NEED_LOAD, MAY_LOAD;

		public static CaptchaState fromSaved(String value) {
			if (value == null) return null;
			try { return valueOf(value); }
			catch (IllegalArgumentException e) {
				// Old or newer unavailable modes must request a fresh captcha instead of crashing restoration.
				return MAY_LOAD;
			}
		}
	}

	public static class RemoteResult {
		public final ChanPerformer.ReadCaptchaResult result;
		public final Object challengeExtra;

		public RemoteResult(ChanPerformer.ReadCaptchaResult result,
				Object challengeExtra) {
			this.result = result;
			this.challengeExtra = challengeExtra;
		}
	}

	public interface CaptchaReader {
		RemoteResult onReadCaptcha(ChanPerformer.ReadCaptchaData data)
				throws ExtensionException, HttpException, InvalidResponseException;
	}

	private static class ChanCaptchaReader implements CaptchaReader {
		private final Chan chan;

		public ChanCaptchaReader(Chan chan) {
			this.chan = chan;
		}

		@Override
		public RemoteResult onReadCaptcha(ChanPerformer.ReadCaptchaData data)
				throws ExtensionException, HttpException, InvalidResponseException {
			ChanPerformer.ReadCaptchaResult result = chan.performer.safe().onReadCaptcha(data);
			if (result == null) {
				throw new ExtensionException(new RuntimeException("Captcha result is null"));
			}
			return new RemoteResult(result, null);
		}
	}

	private enum ForegroundCaptcha {RECAPTCHA_2, RECAPTCHA_2_INVISIBLE, HCAPTCHA, MTCAPTCHA}

	public ReadCaptchaTask(Callback callback, CaptchaReader captchaReader,
			String captchaType, String requirement, List<String> captchaPass, boolean mayShowLoadButton,
			Chan chan, String boardName, String threadNumber) {
		chanHolder = new HttpHolder(chan);
		if (captchaReader == null) {
			captchaReader = new ChanCaptchaReader(chan);
		}
		this.callback = callback;
		this.captchaReader = captchaReader;
		this.captchaType = captchaType;
		this.captchaPass = captchaPass;
		this.mayShowLoadButton = mayShowLoadButton;
		this.requirement = requirement;
		this.chan = chan;
		this.boardName = boardName;
		this.threadNumber = threadNumber;
	}

	public static ForegroundCaptcha checkForegroundCaptcha(String captchaType) {
		switch (StringUtils.emptyIfNull(captchaType)) {
			case ChanConfiguration.CAPTCHA_TYPE_RECAPTCHA_2: return ForegroundCaptcha.RECAPTCHA_2;
			case ChanConfiguration.CAPTCHA_TYPE_RECAPTCHA_2_INVISIBLE: return ForegroundCaptcha.RECAPTCHA_2_INVISIBLE;
			case ChanConfiguration.CAPTCHA_TYPE_HCAPTCHA: return ForegroundCaptcha.HCAPTCHA;
			case AobaChanConfiguration.MT_CAPTCHA_TYPE: return ForegroundCaptcha.MTCAPTCHA;
			default: return null;
		}
	}

	public static String readForegroundCaptcha(HttpHolder holder,
			ChanPerformer.CaptchaData captchaData, String captchaType) throws HttpException, InterruptedException {
		ForegroundCaptcha foregroundCaptcha = checkForegroundCaptcha(captchaType);
		if (foregroundCaptcha == null || foregroundCaptcha == ForegroundCaptcha.MTCAPTCHA) {
			return null;
		}
		try {
			return readForegroundCaptcha(holder, captchaData, foregroundCaptcha, null);
		} catch (RecaptchaReader.CancelException e) {
			return null;
		}
	}

	private static String readForegroundCaptcha(HttpHolder holder, ChanPerformer.CaptchaData captchaData,
			ForegroundCaptcha foregroundCaptcha, Object challengeExtra)
			throws HttpException, RecaptchaReader.CancelException, InterruptedException {
		String apiKey = captchaData.get(ChanPerformer.CaptchaData.API_KEY);
		String referer = captchaData.get(ChanPerformer.CaptchaData.REFERER);
		RecaptchaReader recaptchaReader = RecaptchaReader.getInstance();
		RecaptchaReader.ChallengeExtra recaptchaChallengeExtra = challengeExtra instanceof
				RecaptchaReader.ChallengeExtra ? (RecaptchaReader.ChallengeExtra) challengeExtra : null;
		if (recaptchaChallengeExtra == null) {
			if (foregroundCaptcha == ForegroundCaptcha.MTCAPTCHA) {
				recaptchaChallengeExtra = recaptchaReader.getChallengeMtcaptcha(apiKey, referer);
			} else if (foregroundCaptcha == ForegroundCaptcha.HCAPTCHA) {
				recaptchaChallengeExtra = recaptchaReader.getChallengeHcaptcha(apiKey, referer, false);
			} else {
				boolean invisible = foregroundCaptcha == ForegroundCaptcha.RECAPTCHA_2_INVISIBLE;
				recaptchaChallengeExtra = recaptchaReader.getChallenge2(apiKey, invisible, referer, false);
			}
		}
		return recaptchaChallengeExtra.getResponse(holder);
	}

	@Override
	protected Pair<ErrorItem, Result> run() {
		RemoteResult result;
		try (HttpHolder.Use ignore = chanHolder.use()) {
			chanHolder.setNetworkActivityComponent("ReadCaptchaTask");
			result = captchaReader.onReadCaptcha(new ChanPerformer.ReadCaptchaData(captchaType,
					CommonUtils.toArray(captchaPass, String.class), mayShowLoadButton,
					requirement, boardName, threadNumber, chanHolder));
		} catch (ExtensionException | HttpException | InvalidResponseException e) {
			return new Pair<>(e.getErrorItemAndHandle(), null);
		} finally {
			chan.configuration.commit();
		}
		CaptchaState captchaState = null;
		ChanPerformer.CaptchaState chanCaptchaState = result.result.captchaState;
		if (chanCaptchaState != null) {
			switch (chanCaptchaState) {
				case CAPTCHA: {
					captchaState = CaptchaState.CAPTCHA;
					break;
				}
				case SKIP: {
					captchaState = CaptchaState.SKIP;
					break;
				}
				case PASS: {
					captchaState = CaptchaState.PASS;
					break;
				}
				case NEED_LOAD: {
					captchaState = CaptchaState.NEED_LOAD;
					break;
				}
			}
		}
		ChanPerformer.CaptchaData captchaData = result.result.captchaData;
		String loadedCaptchaType = result.result.captchaType;
		ChanConfiguration.Captcha.Input input = result.result.input;
		ChanConfiguration.Captcha.Validity validity = result.result.validity;
		Bitmap image = null;
		boolean large = false;
		boolean blackAndWhite = false;
		if (captchaState == CaptchaState.CAPTCHA) {
			if (isCancelled()) {
				return null;
			}
			ForegroundCaptcha foregroundCaptcha = checkForegroundCaptcha(loadedCaptchaType != null
					? loadedCaptchaType : this.captchaType);
			if (foregroundCaptcha != null) {
				try (HttpHolder.Use ignore = fallbackHolder.use()) {
					fallbackHolder.setNetworkActivityComponent("ReadCaptchaTask");
					boolean mtcaptcha = foregroundCaptcha == ForegroundCaptcha.MTCAPTCHA;
					captchaState = mtcaptcha ? CaptchaState.NEED_LOAD : CaptchaState.MAY_LOAD;
					if (!mayShowLoadButton) {
						String response = readForegroundCaptcha(fallbackHolder, captchaData, foregroundCaptcha,
								result.challengeExtra);
						captchaData.put(mtcaptcha ? MTCAPTCHA_RESPONSE : RECAPTCHA_SKIP_RESPONSE, response);
						captchaState = CaptchaState.SKIP;
					}
				} catch (RecaptchaReader.CancelException e) {
					// Ignore
				} catch (HttpException e) {
					return new Pair<>(e.getErrorItemAndHandle(), null);
				} catch (InterruptedException e) {
					return isCancelled() ? null : new Pair<>(new ErrorItem(ErrorItem.Type.UNKNOWN), null);
				}
			} else if (result.result.image != null) {
				image = result.result.image;
				blackAndWhite = GraphicsUtils.isBlackAndWhiteCaptchaImage(image);
				image = blackAndWhite ? GraphicsUtils.handleBlackAndWhiteCaptchaImage(image).first : image;
				large = result.result.large;
			} else {
				return new Pair<>(new ErrorItem(ErrorItem.Type.UNKNOWN), null);
			}
		}
		return new Pair<>(null, new Result(captchaState, captchaData, loadedCaptchaType,
				input, validity, image, large, blackAndWhite));
	}

	@Override
	public void cancel() {
		super.cancel();
		chanHolder.interrupt();
		fallbackHolder.interrupt();
	}

	@Override
	protected void onComplete(Pair<ErrorItem, Result> result) {
		if (result.second != null) {
			callback.onReadCaptchaSuccess(result.second);
		} else {
			callback.onReadCaptchaError(result.first);
		}
	}
}

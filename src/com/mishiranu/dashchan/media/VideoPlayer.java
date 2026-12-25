package com.mishiranu.dashchan.media;

import com.mishiranu.dashchan.content.security.VaultStreams;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Point;
import android.graphics.SurfaceTexture;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.util.Pair;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.CrashReports;
import com.mishiranu.dashchan.util.CrashReports.VideoSurfaceEvent;
import dalvik.system.PathClassLoader;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class VideoPlayer implements AutoCloseable {
	private static final AtomicInteger NEXT_CRASH_PLAYER_ID = new AtomicInteger();
	private static final long SEEK_STALL_REPORT_DELAY = 5000L;
	private static final long THUMBNAIL_MIN_POSITION = 250L;
	private static final long THUMBNAIL_MAX_POSITION = 2000L;
	private static final long THUMBNAIL_END_MARGIN = 250L;

	private static boolean loaded = false;
	private static HolderInterface holder;
	private static boolean playbackSpeedSupported = true;

	// Extraction requirements. The Holder static initializer below keeps the
	// actual System.loadLibrary order explicit because the JNI dependencies are order-sensitive.
	private static final boolean BUNDLED_ATEMPO = "ffmpeg8".equals(BuildConfig.NATIVE_PLAYER_FFMPEG_FLAVOR);
	private static final String[] BUNDLED_REQUIRED_LIBRARIES = BUNDLED_ATEMPO
			? new String[] {"player", "dav1d", "avutil", "swresample", "swscale", "avcodec", "avformat",
					"avfilter"}
			: new String[] {"player", "dav1d", "avutil", "swresample", "swscale", "avcodec", "avformat"};

	public static Pair<Boolean, String> loadLibraries(Context context) {
		synchronized (VideoPlayer.class) {
			if (loaded) {
				return new Pair<>(true, null);
			}
			NativeLibraryPlan plan;
			try {
				plan = NativeLibraryPlan.createBundled(context);
			} catch (IOException e) {
				e.printStackTrace();
				return new Pair<>(false, formatLoadFailure("Bundled video libraries missing or broken", e));
			}
			// Resolve Holder and its native dependencies exclusively from this application's APK.
			PathClassLoader classLoader = new PathClassLoader(plan.dexPath,
					plan.librarySearchPath, Context.class.getClassLoader());
			try {
				// Initialize class (invoke static block)
				Class<?> holderClass = Class.forName(Holder.class.getName(), true, classLoader);
				Field instanceField = holderClass.getDeclaredField("INSTANCE");
				instanceField.setAccessible(true);
				InvocationHandler handler = (InvocationHandler) instanceField.get(null);
				holder = (HolderInterface) Proxy.newProxyInstance(VideoPlayer.class.getClassLoader(),
						new Class[] { HolderInterface.class }, handler);
				loaded = true;
				if (VideoDiagnostics.isRecording()) {
					startDiagnosticCapture();
				}
				return new Pair<>(true, null);
			} catch (Exception | LinkageError e) {
				e.printStackTrace();
				String message = StringUtils.emptyIfNull(e.getMessage());
				message = shortenMessagePath(context.getPackageCodePath(), message);
				message = shortenMessagePath(plan.librarySearchPath, message);
				if (message.endsWith("...")) {
					message = message.substring(0, message.length() - 3);
				} else if (message.endsWith(".")) {
					message = message.substring(0, message.length() - 1);
				}
				if (StringUtils.isEmpty(message)) {
					message = e.getClass().getName();
				}
				return new Pair<>(false, message + "\n" + plan.describe());
			}
		}
	}

	/** Decode the first image of a TIFF in the same native library as the player. */
	public static Bitmap decodeTiff(Context context, ParcelFileDescriptor descriptor, int maxSize) {
		return loadLibraries(context).first ? holder.decodeTiff(descriptor.getFd(), maxSize) : null;
	}

	public static Bitmap decodeVideoThumbnail(Context context, AssetFileDescriptor source, int maxSize,
			CancellationSignal signal) {
		signal.throwIfCanceled();
		if (!loadLibraries(context).first) return null;
		int[] rotation = new int[1];
		Bitmap bitmap = holder.decodeVideoThumbnail(source.getParcelFileDescriptor().getFd(), source.getStartOffset(),
				source.getDeclaredLength(), maxSize, signal, rotation);
		if (signal.isCanceled()) {
			if (bitmap != null) bitmap.recycle();
			signal.throwIfCanceled();
		}
		return orientDecodedFrame(bitmap, rotation[0]);
	}

	private static String formatLoadFailure(String label, IOException exception) {
		String message = exception.getMessage();
		if (StringUtils.isEmpty(message)) {
			message = exception.getClass().getName();
		}
		return label + ":\n" + message;
	}

	private static String shortenMessagePath(String path, String message) {
		if (path != null) {
			File file = new File(path);
			if (!file.isDirectory()) {
				file = file.getParentFile();
			}
			return message.replace(file.getPath() + "/", "");
		} else {
			return message;
		}
	}

	private static String joinArray(String[] array) {
		StringBuilder builder = new StringBuilder();
		for (String item : array) {
			if (builder.length() > 0) {
				builder.append(", ");
			}
			builder.append(item);
		}
		return builder.toString();
	}

	public static boolean isLoaded() {
		synchronized (VideoPlayer.class) {
			return loaded;
		}
	}

	static void startDiagnosticCapture() {
		synchronized (VideoPlayer.class) {
			if (holder != null) {
				try {
					if (VideoDiagnostics.isExtendedRecording()) holder.startExtendedDiagnostics();
					else holder.startDiagnostics();
				} catch (RuntimeException | LinkageError ignored) {
					try { holder.startDiagnostics(); } catch (RuntimeException | LinkageError unavailable) {}
				}
			}
		}
	}

	static String stopDiagnosticCapture() {
		synchronized (VideoPlayer.class) {
			if (holder != null) {
				try {
					return holder.stopDiagnostics();
				} catch (RuntimeException | LinkageError ignored) {
					return "native_diagnostics_unavailable=true\n";
				}
			}
			return null;
		}
	}

	static boolean sampleDiagnosticCapture() {
		synchronized (VideoPlayer.class) {
			if (holder == null) return true;
			try { holder.sampleDiagnostics(); return true; }
			catch (RuntimeException | LinkageError ignored) { return false; }
		}
	}

	static int finishDiagnosticCapture() {
		synchronized (VideoPlayer.class) {
			if (holder == null) return 0;
			try { return holder.finishDiagnostics(); }
			catch (RuntimeException | LinkageError ignored) { return -1; }
		}
	}

	static byte[] readDiagnosticChunk(int offset, int length) {
		synchronized (VideoPlayer.class) {
			return holder != null ? holder.readDiagnosticsChunk(offset, length) : null;
		}
	}

	static void releaseDiagnosticCapture() {
		synchronized (VideoPlayer.class) {
			if (holder != null) {
				try { holder.releaseDiagnostics(); } catch (RuntimeException | LinkageError ignored) {}
			}
		}
	}

	public interface Listener {
		void onComplete(VideoPlayer player);
		default void onError(VideoPlayer player) {}
		void onBusyStateChange(VideoPlayer player, boolean busy);
		void onDimensionChange(VideoPlayer player);
		default void onDurationChange(VideoPlayer player, long duration) {}
	}

	public interface RangeCallback {
		// Called from the initialization thread once download ranges can be applied.
		default void onReadReady() {}
		void requestPartFromPosition(long start);
	}

	private static class SessionData {
		public final long pointer;
		public final RangeCallback rangeCallback;

		public long request;
		public long size;
		public long total = -1;
		public long partStart;
		public long partEnd;

		public SessionData(long pointer, RangeCallback rangeCallback) {
			this.pointer = pointer;
			this.rangeCallback = rangeCallback;
		}
	}

	private final int crashPlayerId = NEXT_CRASH_PLAYER_ID.incrementAndGet();
	private volatile boolean useFreshPreparedSurface = Preferences.isPixel8Android17VideoFixEnabled();
	private volatile Listener listener;
	private boolean playbackFailed; // Main-thread delivery, retained across gallery/PiP listener transfers.
	private final boolean seekAnyFrame;
	private final boolean audioEnabled;

	private SessionData sessionData;
	private SessionData initData;

	private volatile boolean consumed = false;
	private volatile boolean closing;
	private final ReentrantReadWriteLock nativeReadAccess = new ReentrantReadWriteLock();
	private volatile boolean playing = false;
	private int playbackSpeed = 1000;
	private long nextSurfaceGeneration;
	private long latestSurfaceGeneration;
	private long latestAppliedSurfaceGeneration;
	private long latestRenderedSurfaceGeneration;
	// Surface.release() invalidates the Java wrapper even if JNI still has a global reference.
	// Keep each wrapper alive until the video thread confirms that its generation was handled.
	private final ArrayList<SurfaceRequest> surfaceRequests = new ArrayList<>();
	// TextureView destroys its SurfaceTexture as soon as the listener returns true. During a
	// PiP hand-off MediaCodec can still own the matching native window while the replacement is
	// being installed. While playing, keep detached textures alive until the new Surface renders
	// an actual frame. A paused decoder can release them once the replacement is applied.
	private final ArrayList<DeferredSurfaceTexture> deferredSurfaceTextures = new ArrayList<>();
	// Only explicit transfers of this player may reuse a detached, already-rendered surface.
	// Deferred surfaces remain player-owned until the new TextureView actually attaches.
	private long transferableSurfaceGeneration;
	private long surfaceTransferStartedMs;

	private boolean lastSeeking = false;
	private volatile boolean lastBuffering = false;
	// Distinct from seek buffering and from the user's play/pause choice.
	private final NetworkBufferingState networkBuffering = new NetworkBufferingState();

	public VideoPlayer(Listener listener, boolean seekAnyFrame) {
		this(listener, seekAnyFrame, true);
	}

	private void recordSurfaceEvent(VideoSurfaceEvent event, long generation, int detail) {
		CrashReports.recordVideoSurface(event, crashPlayerId, generation, detail);
	}

	private VideoPlayer(Listener listener, boolean seekAnyFrame, boolean audioEnabled) {
		this.listener = listener;
		this.seekAnyFrame = seekAnyFrame;
		this.audioEnabled = audioEnabled;
	}

	public void setListener(Listener listener) {
		synchronized (this) {
			if (consumed) return;
			this.listener = listener;
			handler.post(() -> {
				if (!consumed && this.listener == listener) {
					if (playbackFailed && listener != null) listener.onError(this);
					else notifyBusyState();
				}
			});
		}
	}

	public static Bitmap createThumbnail(File file) throws IOException, InterruptedException {
		if (!isLoaded()) {
			return null;
		}
		VideoPlayer player = new VideoPlayer(null, true, false);
		SurfaceTexture surfaceTexture = null;
		Surface surface = null;
		try {
			player.init(file, null);
			Point dimensions = player.getDimensions();
			Point codedDimensions = player.getCodedDimensions();
			long duration = player.getDuration();
			long targetPosition = calculateThumbnailPosition(duration);
			surfaceTexture = new SurfaceTexture(false);
			surfaceTexture.setDefaultBufferSize(Math.max(codedDimensions.x, 1), Math.max(codedDimensions.y, 1));
			surface = new Surface(surfaceTexture);
			player.setSurface(surface, Math.max(dimensions.x, 1), Math.max(dimensions.y, 1));
			if (targetPosition > 0L) {
				player.setPosition(targetPosition);
			}
			player.setPlaying(true);
			Bitmap bitmap = waitForThumbnailFrame(player, targetPosition > 0L ? 2000L : 3000L);
			if (bitmap == null && targetPosition > 0L) {
				player.setPosition(0L);
				bitmap = waitForThumbnailFrame(player, 1500L);
			}
			return bitmap;
		} finally {
			player.setPlaying(false);
			player.destroy();
			if (surfaceTexture != null) {
				surfaceTexture.release();
			}
		}
	}

	private static Bitmap waitForThumbnailFrame(VideoPlayer player, long timeoutMs) throws InterruptedException {
		long timeout = System.currentTimeMillis() + timeoutMs;
		while (!Thread.currentThread().isInterrupted() && System.currentTimeMillis() < timeout) {
			Bitmap bitmap = player.getCurrentFrame();
			if (bitmap != null) {
				return bitmap;
			}
			Thread.sleep(40L);
		}
		if (Thread.currentThread().isInterrupted()) {
			throw new InterruptedException();
		}
		return null;
	}

	private static long calculateThumbnailPosition(long duration) {
		if (duration <= 2L * THUMBNAIL_END_MARGIN) {
			return 0L;
		}
		long position = Math.max(THUMBNAIL_MIN_POSITION, duration / 10L);
		position = Math.min(position, THUMBNAIL_MAX_POSITION);
		return Math.min(position, duration - THUMBNAIL_END_MARGIN);
	}

	public void init(File file, RangeCallback rangeCallback) throws IOException {
		init(file, rangeCallback, true);
	}

	private void init(File file, RangeCallback rangeCallback, boolean foreground) throws IOException {
		init(file, rangeCallback, foreground, Preferences.isHardwareVideoAcceleration());
	}

	private void init(File file, RangeCallback rangeCallback, boolean foreground, boolean hardware) throws IOException {
		int priority = Process.getThreadPriority(Process.myTid());
		if (foreground) Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
		try {
			SessionData initData = null;
			synchronized (this) {
				if (sessionData == null && initData == null && !consumed && !closing) {
					recordSurfaceEvent(VideoSurfaceEvent.DECODER_OPEN, 0,
							(audioEnabled && hardware ? 1 : 0) | (foreground ? 2 : 0) | (useFreshPreparedSurface ? 4 : 0));
					long initPointer;
					try (ParcelFileDescriptor descriptor = VaultStreams.descriptor(file)) {
						int fd = descriptor.detachFd();
						initPointer = holder.preInit(fd);
					}
					if (initPointer == 0L) throw new IOException("Cannot allocate native video player");
					if (rangeCallback == null) {
						long length = VaultStreams.size(file);
						holder.setRange(initPointer, 0, length, length);
					}
					initData = new SessionData(initPointer, rangeCallback);
					this.initData = initData;
					if (!audioEnabled) {
						holder.setAudioEnabled(initPointer, false);
					}
						holder.setHardwareAcceleration(initPointer, audioEnabled && hardware);
				}
			}
			if (initData != null) {
				if (rangeCallback != null) rangeCallback.onReadReady();
				holder.init(initData.pointer, new NativeBridge(this), seekAnyFrame);
				synchronized (this) {
					this.initData = null;
					if (consumed || closing) {
						holder.destroy(initData.pointer, false);
					} else {
						int errorCode = holder.getErrorCode(initData.pointer);
						if (errorCode != 0) {
							destroyInternal(initData);
							throw new InitializationException(errorCode);
						}
						sessionData = initData;
						int[] geometry = obtainSummary();
						if (geometry != null) {
							Point display = getDisplayDimensions(geometry);
							VideoDiagnostics.recordUi("video_geometry coded=" + geometry[0] + "x" + geometry[1]
									+ " sar=" + geometry[4] + ":" + geometry[5] + " rotation=" + geometry[3]
									+ " display=" + display.x + "x" + display.y);
						}
						applyPlaybackSpeedLocked();
						seekerThread.start();
					}
				}
			}
		} finally {
			if (foreground) Process.setThreadPriority(priority);
		}
	}

	/** One paused, fully local decoder and its actual start frame. Never calls setPlaying(true). */
	public static PreparedPlayback preparePlayback(File file, boolean seekAnyFrame, boolean hardware, long requestedPosition,
			BooleanSupplier cancelled) throws IOException, InterruptedException {
		if (!isLoaded() || cancelled.getAsBoolean() || !file.isFile()) return null;
		VideoPlayer player = new VideoPlayer(null, seekAnyFrame);
		VideoFramePreparation output = null;
		Bitmap frame = null;
		boolean success = false;
		try {
			player.init(file, null, false, hardware);
			if (cancelled.getAsBoolean()) return null;
			Point size = player.getDimensions();
			Point codedSize = player.getCodedDimensions();
			// A speculative decoder must not multiply the working set of a very large video.
			if (!VideoPreparationPolicy.dimensionsAllowed(codedSize.x, codedSize.y)) return null;
			long duration = player.getDuration();
			long position = requestedPosition > 0 && requestedPosition < duration ? requestedPosition : 0L;
			output = new VideoFramePreparation(codedSize.x, codedSize.y);
			long generation = player.setSurface(output.createSurface(), size.x, size.y);
			if (generation == 0L || cancelled.getAsBoolean()) return null;
			// Paused seek decodes and presents one frame without starting the audio clock.
			player.setPosition(position);
			frame = output.awaitFrame(cancelled);
			if (frame == null || cancelled.getAsBoolean()) return null;
			// EGL readback contains the raw buffer; the subsequently adopted live texture rotates separately.
			frame = player.orientDecodedFrame(frame);
			if (frame == null || cancelled.getAsBoolean()) return null;
			SurfaceTexture texture = output.takeTexture();
			player.recordSurfaceEvent(VideoSurfaceEvent.PREPARED_TEXTURE, generation, 0);
			synchronized (player) {
				player.deferredSurfaceTextures.add(new DeferredSurfaceTexture(generation, texture, true));
				player.transferableSurfaceGeneration = generation;
				player.surfaceTransferStartedMs = SystemClock.elapsedRealtime();
			}
			PreparedPlayback prepared = new PreparedPlayback(player, frame, position, generation);
			success = true;
			return prepared;
		} finally {
			// Stop the native producer before releasing an untransferred consumer.
			try {
				if (!success) { try { player.close(); } finally { if (frame != null) frame.recycle(); } }
			} finally { if (output != null) output.close(); }
		}
	}

	/** Ownership is either transferred once to the visible gallery or closed off the UI thread. */
	public static final class PreparedPlayback implements AutoCloseable {
		private VideoPlayer player;
		private Bitmap frame;
		public final long position;
		private final long generation;
		private PreparedPlayback(VideoPlayer player, Bitmap frame, long position, long generation) {
			this.player = player; this.frame = frame; this.position = position; this.generation = generation;
		}
		public VideoPlayer getPlayer() { return player; }
		public boolean isReady() {
			VideoPlayer player = this.player;
			if (player == null || frame == null || frame.isRecycled()) return false;
			synchronized (player) {
				return player.isInitialized() && !player.playing && !player.isSeekPending()
						&& player.latestAppliedSurfaceGeneration == generation
						&& player.transferableSurfaceGeneration == generation;
			}
		}
		public VideoPlayer takePlayer(Listener listener) {
			VideoPlayer result = player;
			if (result == null) return null;
			synchronized (result) {
				if (!isReady()) return null;
				player = null;
				result.useFreshPreparedSurface = Preferences.isPixel8Android17VideoFixEnabled();
				if (result.useFreshPreparedSurface) {
					// Keep the decoder and preview, but attach a fresh TextureView output.
					// The offscreen texture remains owned by the player until the replacement is safe.
					result.transferableSurfaceGeneration = 0L;
					result.recordSurfaceEvent(VideoSurfaceEvent.PREPARED_FRESH_OUTPUT, generation, 0);
				}
			}
			result.setListener(listener);
			return result;
		}
		public Bitmap takeFrame() { Bitmap result = frame; frame = null; return result; }
		/** Independent page image; it must survive cancellation/transfer of this decoder owner. */
		public Bitmap copyFrame() {
			if (!isReady()) return null;
			try { return frame.copy(Bitmap.Config.ARGB_8888, false); }
			catch (RuntimeException | OutOfMemoryError e) { return null; }
		}
		@Override public void close() {
			VideoPlayer player = this.player; this.player = null;
			try { if (player != null) player.close(); }
			finally { if (frame != null) { frame.recycle(); frame = null; } }
		}
	}

	public static class InitializationException extends IOException {
		private InitializationException(int errorCode) {
			super("Can't initialize player: CODE=" + errorCode);
		}
	}

	private SessionData getInitOrSessionDataLocked() {
		return sessionData != null ? sessionData : initData;
	}

	public void setDownloadRange(long size, long total) {
		synchronized (this) {
			SessionData sessionData = getInitOrSessionDataLocked();
			if (sessionData != null) {
				sessionData.size = size;
				sessionData.total = total;
				if (size > sessionData.request || sessionData.request <= 0) {
					if (sessionData.request > 0) {
						sessionData.request = 0;
						sessionData.rangeCallback.requestPartFromPosition(0);
					}
					setRangeLocked(0, size, total);
				}
			}
		}
	}

	public void setPartRange(long start, long end) {
		synchronized (this) {
			SessionData sessionData = getInitOrSessionDataLocked();
			if (sessionData != null && sessionData.rangeCallback != null &&
					sessionData.request >= start && sessionData.request <= end) {
				sessionData.partStart = start;
				sessionData.partEnd = end;
				// Shift request position for higher priority
				sessionData.request = end;
				setRangeLocked(start, end, sessionData.total);
			}
		}
	}

	private void requestRange(long start) {
		synchronized (this) {
			SessionData sessionData = getInitOrSessionDataLocked();
			if (!consumed && sessionData != null && sessionData.rangeCallback != null) {
				int awaitLength = 200000;
				boolean request = true;
				if (start > 0 && sessionData.request > 0 && (start == sessionData.request ||
						start >= sessionData.partStart && start <= sessionData.partEnd + awaitLength)) {
					// Use current part range request
					request = false;
				}
				if (request && start <= sessionData.size + awaitLength) {
					// Use download range
					request = false;
					if (sessionData.request > 0) {
						// Cancel part range request
						sessionData.request = 0;
						sessionData.rangeCallback.requestPartFromPosition(0);
					}
					setRangeLocked(0, sessionData.size, sessionData.total);
				}
				if (request) {
					sessionData.request = start;
					sessionData.partStart = 0;
					sessionData.partEnd = 0;
					sessionData.rangeCallback.requestPartFromPosition(start);
				}
			}
		}
	}

	private void setRangeLocked(long start, long end, long total) {
		if (!consumed) {
			SessionData sessionData = getInitOrSessionDataLocked();
			if (sessionData != null) {
				holder.setRange(sessionData.pointer, start, end, total);
			}
		}
	}

	private boolean isInitialized() {
		return !closing && !consumed && sessionData != null;
	}

	private final ThreadLocal<int[]> summaryOutput = ThreadLocal.withInitial(() -> new int[6]);

	private int[] obtainSummary() {
		if (!nativeReadAccess.readLock().tryLock()) return null;
		try {
			if (isInitialized()) {
				int[] output = summaryOutput.get();
				holder.getSummary(sessionData.pointer, output);
				return output;
			}
			return null;
		} finally {
			nativeReadAccess.readLock().unlock();
		}
	}

	public Point getDimensions() {
		int[] output = obtainSummary();
		return output != null ? getDisplayDimensions(output) : null;
	}

	private static Point getDisplayDimensions(int[] output) {
		int width = VideoOrientation.displayWidth(output[0], output[4], output[5]);
		int height = VideoOrientation.displayHeight(output[1], output[4], output[5]);
		return VideoOrientation.swapsDimensions(output[3])
				? new Point(height, width) : new Point(width, height);
	}

	private Point getCodedDimensions() {
		int[] output = obtainSummary();
		return output != null ? new Point(output[0], output[1]) : null;
	}

	private int getVideoRotation() {
		int[] output = obtainSummary();
		return output != null ? VideoOrientation.normalize(output[3]) : 0;
	}

	/** Consumes a coded EGL/native readback and applies presentation geometry once. */
	private Bitmap orientDecodedFrame(Bitmap bitmap) {
		int[] output = obtainSummary();
		return output != null ? orientDecodedFrame(bitmap, VideoOrientation.normalize(output[3]),
				output[4], output[5]) : bitmap;
	}

	private static Bitmap orientDecodedFrame(Bitmap bitmap, int rotation) {
		return orientDecodedFrame(bitmap, rotation, 1, 1);
	}

	private static Bitmap orientDecodedFrame(Bitmap bitmap, int rotation, int sarNum, int sarDen) {
		if (bitmap == null) return null;
		int width = VideoOrientation.displayWidth(bitmap.getWidth(), sarNum, sarDen);
		int height = VideoOrientation.displayHeight(bitmap.getHeight(), sarNum, sarDen);
		if (rotation == 0 && width == bitmap.getWidth() && height == bitmap.getHeight()) return bitmap;
		try {
			Matrix matrix = new Matrix();
			matrix.setScale((float) width / bitmap.getWidth(), (float) height / bitmap.getHeight());
			matrix.postRotate(rotation);
			Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
			if (oriented != bitmap) bitmap.recycle();
			return oriented;
		} catch (RuntimeException | OutOfMemoryError e) {
			bitmap.recycle();
			VideoDiagnostics.recordUi("video_orientation snapshot_failed=" + e.getClass().getSimpleName());
			return null;
		}
	}

	public boolean isAudioPresent() {
		int[] output = obtainSummary();
		return output != null && output[2] != 0;
	}

	public long getDuration() {
		if (!nativeReadAccess.readLock().tryLock()) return 0L;
		try { return isInitialized() ? holder.getDuration(sessionData.pointer) : 0L; }
		finally { nativeReadAccess.readLock().unlock(); }
	}

	private static volatile java.lang.ref.WeakReference<VideoPlayer> vaultPlayback = new java.lang.ref.WeakReference<>(null);
	public static void samplePlayingPosition() {
		VideoPlayer player = vaultPlayback.get();
		if (player != null && player.playing) player.getPosition();
	}
	private volatile long vaultLastPosition;
	public long getPosition() {
		if (!nativeReadAccess.readLock().tryLock()) return 0L;
		try {
			SeekToPosition seekToPosition = this.seekToPosition;
			long position = isInitialized() ? seekToPosition != null ? seekToPosition.position
					: holder.getPosition(sessionData.pointer) : 0L;
			if (playing && position > vaultLastPosition) {
				com.mishiranu.dashchan.content.security.ProfileVault.videoProgress();
			}
			vaultLastPosition = position;
			return position;
		} finally { nativeReadAccess.readLock().unlock(); }
	}

	private void cancelSetPositionLocked(boolean wait) {
		boolean locked = seekerMutex.tryAcquire();
		if (!locked) {
			VideoDiagnostics.recordUi("seek_cancel requested wait=" + wait);
			holder.setCancelSeek(sessionData.pointer, true);
			if (wait) {
				seekerMutex.acquireUninterruptibly();
				holder.setCancelSeek(sessionData.pointer, false);
				locked = true;
			}
		}
		if (locked) {
			seekerMutex.release();
		}
	}

	/** An in-flight or queued native seek. UI previews wait instead of repeatedly cancelling it. */
	public boolean isSeekPending() {
		return seekToPosition != null;
	}

	public void setPosition(long position) {
		synchronized (this) {
			if (isInitialized()) {
				long duration = holder.getDuration(sessionData.pointer);
				position = Math.max(0L, duration > 0L ? Math.min(position, duration) : position);
				cancelSetPositionLocked(false);
				synchronized (seekerThread) {
					long requestId = ++nextSeekRequestId;
					handler.removeMessages(Message.PLAYBACK_COMPLETE.ordinal());
					seekToPosition = new SeekToPosition(requestId, position);
					VideoDiagnostics.recordUi("seek_request id=" + requestId + " position=" + position
							+ " playing=" + playing);
					seekerThread.notifyAll();
				}
			}
		}
	}

	private void onComplete() {
		Listener listener = this.listener;
		if (listener != null && !consumed) {
			listener.onComplete(this);
		}
	}

	private void handlePlaybackComplete(PlaybackCompletion completion) {
		synchronized (this) {
			if (!isInitialized() || consumed) return;
			long generation = holder.getPlaybackGeneration(sessionData.pointer);
			boolean current = completion != null && completion.isCurrent(generation,
					nextSeekRequestId, seekToPosition != null);
			VideoDiagnostics.recordUi("playback_complete " + (current ? "accepted" : "discarded")
					+ " event_generation=" + (completion != null ? completion.generation : -1)
					+ " generation=" + generation + " request=" + nextSeekRequestId
					+ " seek_pending=" + (seekToPosition != null));
			if (current) onComplete();
		}
	}

	private void onDimensionChange() {
		if (videoView != null) {
			if (videoView instanceof PlayerTextureView) ((PlayerTextureView) videoView).updateVideoOrientation();
			videoView.requestLayout();
		}
		Listener listener = this.listener;
		if (listener != null) {
			listener.onDimensionChange(this);
		}
	}

	@SuppressLint("ViewConstructor")
	private static class PlayerTextureView extends TextureView implements TextureView.SurfaceTextureListener {
		private final WeakReference<VideoPlayer> player;
		private final Matrix videoOrientationMatrix = new Matrix();
		private final float[] videoOrientationValues = new float[9];
		private final int diagnosticsId = System.identityHashCode(this);
		private Surface playerSurface;
		private SurfaceTexture playerSurfaceTexture;
		private long playerSurfaceGeneration;
		private int surfaceUpdates;
		private VideoFrameReadiness frameReadiness;
		private boolean firstFrameCommitted;
		private boolean firstFrameSampleRecorded;
		private FrameCommitProbe frameCommitProbe;
		private int frameCommitSequence;
		private int diagnosticCommitReports;
		private long transferredSurfaceStartedMs = -1L;
		private final Runnable recordSettledGeometry = () ->
				VideoDiagnostics.recordViewGeometry("texture_layout_settled", this);

		public PlayerTextureView(Context context, VideoPlayer player) {
			super(context);
			this.player = new WeakReference<>(player);
			setSurfaceTextureListener(this);
			setClickable(false);
			setFocusable(false);
			addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
				if (VideoDiagnostics.isExtendedRecording() && (l != oldL || t != oldT || r != oldR || b != oldB)) {
					VideoDiagnostics.recordViewGeometry("texture_layout", this);
					removeCallbacks(recordSettledGeometry);
					postDelayed(recordSettledGeometry, 350L);
				}
			});
			VideoDiagnostics.recordUi("texture=" + diagnosticsId + " created");
		}

		private void updateVideoOrientation() {
			VideoPlayer player = this.player.get();
			VideoOrientation.textureTransform(videoOrientationValues, getWidth(), getHeight(),
					player != null ? player.getVideoRotation() : 0);
			videoOrientationMatrix.setValues(videoOrientationValues);
			// Content-only transform: gallery zoom/pan and PiP keep owning the outer View properties.
			setTransform(videoOrientationMatrix);
		}

		@Override
		protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
			super.onSizeChanged(width, height, oldWidth, oldHeight);
			updateVideoOrientation();
		}

		@Override
		protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
			super.onMeasure(widthMeasureSpec, heightMeasureSpec);
			VideoPlayer player = this.player.get();
			if (player == null) {
				return;
			}
			Point dimensions = player.getDimensions();
			if (dimensions != null && dimensions.x > 0 && dimensions.y > 0) {
				int width = getMeasuredWidth();
				int height = getMeasuredHeight();
				if ((long) dimensions.x * height > (long) dimensions.y * width) {
					height = (int) ((long) dimensions.y * width / dimensions.x);
				} else {
					width = (int) ((long) dimensions.x * height / dimensions.y);
				}
				setMeasuredDimension(width, height);
			}
		}

		@Override
		public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
			VideoPlayer player = this.player.get();
			if (player == null) {
				return;
			}
			updateVideoOrientation();
			player.recordSurfaceEvent(VideoSurfaceEvent.TEXTURE_AVAILABLE, 0, 0);
			if (!player.useFreshPreparedSurface && player.restoreTransferredSurface(this, width, height)) return;
			playerSurface = new Surface(surface);
			playerSurfaceTexture = surface;
			surfaceUpdates = 0;
			resetFrameReadiness(surface, false);
			VideoDiagnostics.surfaceAvailable(diagnosticsId);
			VideoDiagnostics.recordUi("texture=" + diagnosticsId + " surface_available"
					+ " surface_size=" + width + "x" + height
					+ " view_size=" + getWidth() + "x" + getHeight()
					+ " visibility=" + getVisibility() + " alpha=" + getAlpha());
			playerSurfaceGeneration = player.setSurface(playerSurface, width, height);
			VideoDiagnostics.recordViewGeometry("texture_available", this);
			if (playerSurfaceGeneration == 0L) {
				playerSurface = null;
				playerSurfaceTexture = null;
			}
		}

		@Override
		public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
			VideoPlayer owner = player.get();
			long generation = playerSurfaceGeneration;
			if (owner != null) owner.recordSurfaceEvent(VideoSurfaceEvent.TEXTURE_DESTROY_CALLBACK, generation, 0);
			VideoDiagnostics.surfaceDestroyed(diagnosticsId);
			VideoDiagnostics.recordUi("texture=" + diagnosticsId + " surface_destroyed"
					+ " updates=" + surfaceUpdates);
			boolean retained = releasePlayerSurface(surface);
			if (owner != null) owner.recordSurfaceEvent(VideoSurfaceEvent.TEXTURE_DESTROY_RESULT, generation, retained ? 1 : 0);
			VideoDiagnostics.recordUi("texture=" + diagnosticsId + " surface_destroyed"
					+ " retained_until_replacement=" + retained);
			// Returning false transfers SurfaceTexture ownership to VideoPlayer. It releases the
			// texture only after the replacement is safe or the player is destroyed.
			return !retained;
		}

		@Override
		public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
			VideoPlayer player = this.player.get();
			if (player != null) {
				VideoDiagnostics.recordUi("texture=" + diagnosticsId + " surface_size_changed"
						+ " surface_size=" + width + "x" + height);
				player.setSurfaceSize(width, height);
				VideoDiagnostics.recordViewGeometry("texture_size_changed", this);
			}
		}

		@Override
		public void onSurfaceTextureUpdated(SurfaceTexture surface) {
			surfaceUpdates++;
			if (VideoDiagnostics.isExtendedRecording() && surfaceUpdates <= 8) {
				VideoDiagnostics.recordUi("texture=" + diagnosticsId + " startup_texture_update schema=1"
						+ " generation=" + playerSurfaceGeneration + " update=" + surfaceUpdates
						+ " first_frame_committed=" + firstFrameCommitted + " probe_pending=" + (frameCommitProbe != null)
						+ " shown=" + isShown() + " attached=" + isAttachedToWindow()
						+ " hardware_rendering=" + isHardwareAccelerated()
						+ " size=" + getWidth() + "x" + getHeight() + " alpha=" + getAlpha());
			}
			if (surfaceUpdates == 1 && transferredSurfaceStartedMs >= 0L) {
				VideoDiagnostics.recordUi("surface_transfer_first_update generation=" + playerSurfaceGeneration
						+ " elapsed_ms=" + (SystemClock.elapsedRealtime() - transferredSurfaceStartedMs));
			}
			VideoDiagnostics.surfaceUpdated(diagnosticsId);
			// TextureView also issues this callback for layer preparation/resize. The render
			// thread may not have latched a decoder buffer yet; never uncover the preview here.
			scheduleFrameCommitProbe();
			if (VideoDiagnostics.isExtendedRecording() && (surfaceUpdates == 1 || surfaceUpdates == 2
					|| surfaceUpdates == 4 || surfaceUpdates == 8)) {
				long sampledGeneration = playerSurfaceGeneration;
				VideoFrameDiagnostics.recordSurface(surface, this, sampledGeneration, surfaceUpdates,
						() -> {
							VideoPlayer owner = player.get();
							return isAttachedToWindow() && playerSurfaceTexture == surface
									&& !surface.isReleased() && playerSurfaceGeneration == sampledGeneration
									&& owner != null && owner.isVideoView(this);
						});
			}
			if (surfaceUpdates == 1 || surfaceUpdates == 30 || surfaceUpdates % 120 == 0) {
				VideoDiagnostics.recordViewGeometry("texture_frame", this);
				VideoDiagnostics.recordUi("texture=" + diagnosticsId + " surface_updated"
						+ " count=" + surfaceUpdates + " view_size=" + getWidth() + "x" + getHeight()
						+ " visibility=" + getVisibility() + " alpha=" + getAlpha());
			}
		}

		private void resetFrameReadiness(SurfaceTexture surface, boolean retainedFrame) {
			cancelFrameCommitProbe();
			frameCommitSequence = 0;
			diagnosticCommitReports = 0;
			float[] transform = new float[16];
			surface.getTransformMatrix(transform);
			long timestamp = surface.getTimestamp();
			frameReadiness = new VideoFrameReadiness(timestamp, transform, retainedFrame);
			firstFrameCommitted = false;
			firstFrameSampleRecorded = false;
			if (VideoDiagnostics.isExtendedRecording()) {
				VideoDiagnostics.recordUi("texture=" + diagnosticsId + " startup_buffer_baseline schema=1"
						+ " timestamp_ns=" + timestamp + " retained_frame=" + retainedFrame
						+ " sampling_transform=" + Arrays.toString(transform));
			}
		}

		private void scheduleFrameCommitProbe() {
			VideoPlayer owner = player.get();
			if (frameCommitProbe != null || frameReadiness == null || playerSurfaceTexture == null
					|| playerSurfaceGeneration == 0L || !isAttachedToWindow() || !isHardwareAccelerated()
					|| owner == null || !owner.isVideoView(this)
					|| firstFrameCommitted && owner.videoViewFrameCallback == null) return;
			ViewTreeObserver observer = getViewTreeObserver();
			if (!observer.isAlive()) return;
			FrameCommitProbe probe = new FrameCommitProbe(observer);
			frameCommitProbe = probe;
			observer.registerFrameCommitCallback(probe);
			if (probe.diagnostics) {
				VideoDiagnostics.recordUi("texture=" + diagnosticsId + " startup_commit_registered schema=1"
						+ " generation=" + probe.generation + " probe=" + probe.sequence + " updates=" + probe.updates);
			}
			// The update callback can arrive after this draw's commit callbacks were captured.
			// Request a draw, not a timeout: even a paused one-frame video must complete the handoff.
			postInvalidateOnAnimation();
		}

		private void cancelFrameCommitProbe() {
			FrameCommitProbe probe = frameCommitProbe;
			frameCommitProbe = null;
			if (probe != null && probe.diagnostics) {
				VideoDiagnostics.recordUi("texture=" + diagnosticsId + " startup_commit_cancelled schema=1"
						+ " generation=" + probe.generation + " probe=" + probe.sequence);
			}
			if (probe != null && probe.observer.isAlive()) {
				probe.observer.unregisterFrameCommitCallback(probe);
			}
		}

		private final class FrameCommitProbe implements Runnable {
			final ViewTreeObserver observer;
			final SurfaceTexture surface = playerSurfaceTexture;
			final long generation = playerSurfaceGeneration;
			final VideoFrameReadiness readiness = frameReadiness;
			final int updates = surfaceUpdates;
			final int sequence = ++frameCommitSequence;
			final long registeredAtMs = SystemClock.elapsedRealtime();
			final boolean diagnostics;

			FrameCommitProbe(ViewTreeObserver observer) {
				this.observer = observer;
				diagnostics = VideoDiagnostics.isExtendedRecording() && diagnosticCommitReports < 8;
				if (diagnostics) diagnosticCommitReports++;
			}

			@Override public void run() {
				long committedAtMs = SystemClock.elapsedRealtime();
				VideoPlayer owner = player.get();
				if (owner == null) return;
				if (owner.useFreshPreparedSurface) {
					ConcurrentUtils.HANDLER.post(() -> completeFrameCommit(this, null, committedAtMs));
				} else {
					boolean hasBuffer = sample(committedAtMs);
					post(() -> completeFrameCommit(this, hasBuffer, committedAtMs));
				}
			}

			boolean sample(long committedAtMs) {
				long timestamp = 0L;
				float[] transform = null;
				boolean hasBuffer = false, sampled = false;
				try {
					if (!surface.isReleased()) {
						transform = new float[16];
						surface.getTransformMatrix(transform);
						timestamp = surface.getTimestamp();
						hasBuffer = readiness.hasBuffer(timestamp, transform);
						sampled = true;
					}
				} catch (RuntimeException e) {
					VideoDiagnostics.recordUi("texture_commit_unavailable error=" + e.getClass().getSimpleName());
				}
				if (diagnostics) {
					VideoDiagnostics.recordUi("texture=" + diagnosticsId + " startup_commit_sample schema=1"
							+ " generation=" + generation + " probe=" + sequence
							+ " registered_updates=" + updates + " commit_latency_ms=" + (committedAtMs - registeredAtMs)
							+ " sampled=" + sampled + " has_buffer=" + hasBuffer + " timestamp_ns=" + timestamp
							+ " sampling_transform=" + Arrays.toString(transform));
				}
				return hasBuffer;
			}
		}

		private void completeFrameCommit(FrameCommitProbe probe, Boolean committedBuffer, long committedAtMs) {
			boolean current = frameCommitProbe == probe;
			if (current) frameCommitProbe = null;
			VideoPlayer owner = player.get();
			if (owner == null) return;
			if (!current || !isAttachedToWindow() || playerSurfaceTexture != probe.surface
					|| playerSurfaceGeneration != probe.generation || !owner.isVideoView(this) || probe.surface.isReleased()) {
				owner.recordSurfaceEvent(VideoSurfaceEvent.STALE_FRAME_CALLBACK, probe.generation, 0);
				return;
			}
			if (!firstFrameSampleRecorded) {
				firstFrameSampleRecorded = true;
				owner.recordSurfaceEvent(VideoSurfaceEvent.FIRST_FRAME_SAMPLE, probe.generation, 0);
			}
			boolean hasBuffer = committedBuffer != null ? committedBuffer : probe.sample(committedAtMs);
			if (!hasBuffer) {
				if (surfaceUpdates <= 2) VideoDiagnostics.recordUi("texture=" + diagnosticsId
						+ " surface_commit_waiting generation=" + probe.generation + " reason=empty_buffer");
				// Coalesce updates that arrived while this probe was in flight. Otherwise wait
				// for the producer's next update, without polling an empty surface every frame.
				if (surfaceUpdates > probe.updates) scheduleFrameCommitProbe();
				return;
			}
			synchronized (owner) {
				if (!owner.isInitialized() || probe.generation != owner.latestSurfaceGeneration) return;
				if (!firstFrameCommitted) {
					firstFrameCommitted = true;
					owner.recordSurfaceEvent(VideoSurfaceEvent.FIRST_FRAME_COMMITTED, probe.generation, 0);
					owner.onSurfaceFrameRendered(probe.generation);
					VideoDiagnostics.recordUi("texture=" + diagnosticsId + " surface_buffer_committed"
							+ " generation=" + probe.generation + " updates=" + surfaceUpdates);
				}
			}
			if (probe.diagnostics) {
				VideoDiagnostics.recordUi("texture=" + diagnosticsId + " startup_commit_accepted schema=1"
						+ " generation=" + probe.generation + " probe=" + probe.sequence
						+ " updates=" + surfaceUpdates + " callback_present=" + (owner.videoViewFrameCallback != null));
			}
			owner.notifyVideoViewFrameUpdated();
		}

		@Override
		protected void onAttachedToWindow() {
			super.onAttachedToWindow();
			VideoPlayer owner = player.get();
			if (owner != null && owner.isVideoView(this)) {
				owner.recordSurfaceEvent(VideoSurfaceEvent.VIEW_ATTACHED, playerSurfaceGeneration, 0);
				// Install a retained texture before TextureView creates a layer for its own texture.
				if (owner.useFreshPreparedSurface && getSurfaceTexture() == null) {
					owner.restoreTransferredSurface(this, getWidth(), getHeight());
				}
			}
			scheduleFrameCommitProbe();
			VideoDiagnostics.recordUi("texture=" + diagnosticsId + " attached"
					+ " visibility=" + getVisibility());
		}

		@Override
		protected void onDetachedFromWindow() {
			VideoPlayer owner = player.get();
			if (owner != null) owner.recordSurfaceEvent(VideoSurfaceEvent.VIEW_DETACHING, playerSurfaceGeneration, 0);
			cancelFrameCommitProbe();
			removeCallbacks(recordSettledGeometry);
			VideoDiagnostics.recordUi("texture=" + diagnosticsId + " detached"
					+ " updates=" + surfaceUpdates);
			super.onDetachedFromWindow();
		}

		@Override
		protected void onVisibilityChanged(View changedView, int visibility) {
			super.onVisibilityChanged(changedView, visibility);
			if (changedView == this) {
				VideoDiagnostics.recordUi("texture=" + diagnosticsId
						+ " visibility=" + visibility + " updates=" + surfaceUpdates);
			}
		}

		private boolean releasePlayerSurface(SurfaceTexture surface) {
			if (playerSurfaceTexture != surface || playerSurfaceGeneration == 0L) {
				return false;
			}
			VideoPlayer player = this.player.get();
			cancelFrameCommitProbe();
			long generation = playerSurfaceGeneration;
			playerSurface = null;
			playerSurfaceTexture = null;
			playerSurfaceGeneration = 0L;
			boolean retained = player != null && player.deferSurfaceTextureRelease(generation, surface);
			VideoDiagnostics.recordUi("texture=" + diagnosticsId + " surface_handed_off"
					+ " generation=" + generation + " retained=" + retained);
			return retained;
		}

		public Bitmap getCurrentFrame() {
			if (isAvailable() && firstFrameCommitted && getWidth() > 0 && getHeight() > 0) {
				try {
					Bitmap bitmap = captureOrientedFrame(getWidth(), getHeight());
					if (bitmap != null) {
						VideoDiagnostics.recordUi("texture=" + diagnosticsId
								+ " snapshot=" + bitmap.getWidth() + "x" + bitmap.getHeight());
					}
					return bitmap;
				} catch (RuntimeException e) {
					VideoDiagnostics.recordUi("texture=" + diagnosticsId
							+ " snapshot_failed=" + e.getClass().getSimpleName());
				}
			}
			return null;
		}

		Bitmap getCommittedPageFrame(int maxEdge) {
			if (!isAvailable() || !firstFrameCommitted || getWidth() <= 0 || getHeight() <= 0 || maxEdge <= 0) return null;
			float scale = Math.min(1f, (float) maxEdge / Math.max(getWidth(), getHeight()));
			try { return captureOrientedFrame(Math.max(1, Math.round(getWidth() * scale)), Math.max(1, Math.round(getHeight() * scale))); }
			catch (RuntimeException | OutOfMemoryError e) { return null; }
		}

		private Bitmap captureOrientedFrame(int width, int height) {
			VideoPlayer player = this.player.get();
			boolean swap = player != null && VideoOrientation.swapsDimensions(player.getVideoRotation());
			// Read back at the unrotated display aspect. getBitmap already resamples the coded pixels
			// into square-pixel presentation dimensions, so only rotation remains.
			Bitmap raw = getBitmap(swap ? height : width, swap ? width : height);
			return player != null ? orientDecodedFrame(raw, player.getVideoRotation()) : raw;
		}
	}

	private View videoView;
	private Runnable videoViewFrameCallback;

	public void setVideoViewFrameCallback(Runnable callback) {
		videoViewFrameCallback = callback;
		if (callback != null && videoView instanceof PlayerTextureView) {
			((PlayerTextureView) videoView).scheduleFrameCommitProbe();
		}
	}

	public void clearVideoViewFrameCallback(Runnable expected) {
		// A stale preview must not cancel a newer callback installed by a PiP transfer.
		if (videoViewFrameCallback == expected) videoViewFrameCallback = null;
	}

	private void notifyVideoViewFrameUpdated() {
		Runnable callback = videoViewFrameCallback;
		if (callback != null) {
			videoViewFrameCallback = null;
			callback.run();
		}
	}

	public View getVideoView(Context context) {
		if (videoView == null) {
			videoView = new PlayerTextureView(context, this);
		}
		return videoView;
	}

	// Identity check without creating a view or changing its owner during a transfer.
	public boolean isVideoView(View view) {
		return view != null && view == videoView;
	}

	public void releaseVideoView() {
		View videoView = this.videoView;
		this.videoView = null;
		if (videoView != null && videoView.getParent() instanceof ViewGroup) {
			((ViewGroup) videoView.getParent()).removeView(videoView);
		}
	}

	/** Reserve the current output for a window transfer without detaching the visible view yet. */
	public void prepareVideoViewForTransfer() {
		synchronized (this) {
			if (videoView instanceof PlayerTextureView) {
				PlayerTextureView texture = (PlayerTextureView) videoView;
				long generation = texture.playerSurfaceGeneration;
				// Android may have detached the old window while the destination was being laid out.
				// Keep its already-reserved generation; its texture is now in deferredSurfaceTextures.
				if (generation == 0L && transferableSurfaceGeneration != 0L) return;
				surfaceTransferStartedMs = SystemClock.elapsedRealtime();
				transferableSurfaceGeneration = isInitialized() && generation > 0L
						&& generation == latestSurfaceGeneration
						&& generation == latestAppliedSurfaceGeneration
						&& generation == latestRenderedSurfaceGeneration ? generation : 0L;
				VideoDiagnostics.recordUi("surface_transfer_prepare generation=" + generation
						+ " reusable=" + (transferableSurfaceGeneration != 0L));
			}
		}
	}

	/** Detach for a same-player window transfer, without requiring a new decoder output. */
	public void releaseVideoViewForTransfer() {
		prepareVideoViewForTransfer();
		// onSurfaceTextureDestroyed retains the texture using the existing deferred ownership.
		releaseVideoView();
	}

	private boolean restoreTransferredSurface(PlayerTextureView target, int width, int height) {
		synchronized (this) {
			long generation = transferableSurfaceGeneration;
			transferableSurfaceGeneration = 0L;
			if (!isInitialized() || generation == 0L || generation != latestSurfaceGeneration
					|| generation != latestAppliedSurfaceGeneration) {
				return false;
			}
			for (int i = 0; i < deferredSurfaceTextures.size(); i++) {
				DeferredSurfaceTexture deferred = deferredSurfaceTextures.get(i);
				if (deferred.generation != generation || deferred.surfaceTexture.isReleased()) continue;
				recordSurfaceEvent(VideoSurfaceEvent.TRANSFER_START, generation, 0);
				try {
					// This call does not fire availability callbacks for the transferred texture.
					target.setSurfaceTexture(deferred.surfaceTexture);
				} catch (RuntimeException e) {
					recordSurfaceEvent(VideoSurfaceEvent.TRANSFER_FAILED, generation, 0);
					VideoDiagnostics.recordUi("surface_transfer_fallback generation=" + generation
							+ " error=" + e.getClass().getSimpleName());
					return false;
				}
				deferredSurfaceTextures.remove(i); // Ownership now belongs to the attached view.
				target.playerSurfaceTexture = deferred.surfaceTexture;
				target.playerSurfaceGeneration = generation;
				target.surfaceUpdates = 0;
				target.updateVideoOrientation();
				target.resetFrameReadiness(deferred.surfaceTexture, true);
				target.transferredSurfaceStartedMs = surfaceTransferStartedMs;
				recordSurfaceEvent(VideoSurfaceEvent.TRANSFERRED, generation, deferred.prepared ? 1 : 2);
				setSurfaceSize(width, height);
				VideoDiagnostics.surfaceAvailable(target.diagnosticsId);
				VideoDiagnostics.recordUi("surface_transfer_reused generation=" + generation
						+ " texture=" + target.diagnosticsId + " size=" + width + "x" + height);
				target.scheduleFrameCommitProbe();
				return true;
			}
			VideoDiagnostics.recordUi("surface_transfer_fallback generation=" + generation
					+ " reason=texture_not_retained");
			return false;
		}
	}

	public void releaseVideoViewAndDestroyAsync() {
		VideoDiagnostics.recordUi("player_release_and_destroy scheduled");
		setPlaying(false);
		stopAudioImmediately();
		releaseVideoView();
		closing = true;
		ConcurrentUtils.SEPARATE_EXECUTOR.execute(() -> {
			VideoDiagnostics.recordUi("player_release_and_destroy native_destroy_started");
			destroy();
		});
	}

	private long setSurface(Surface surface, int width, int height) {
		synchronized (this) {
			if (isInitialized()) {
				// Native scaling policy operates on unrotated decoder buffers, not display dimensions.
				if (VideoOrientation.swapsDimensions(getVideoRotation())) {
					int codedWidth = height; height = width; width = codedWidth;
				}
				SeekToPosition pendingSeek = seekToPosition;
				cancelSetPositionLocked(false);
				long generation = ++nextSurfaceGeneration;
				latestSurfaceGeneration = generation;
				surfaceRequests.add(new SurfaceRequest(generation, surface));
				VideoDiagnostics.recordUi("surface_request generation=" + generation
						+ " valid=" + surface.isValid() + " size=" + width + "x" + height);
				recordSurfaceEvent(VideoSurfaceEvent.OUTPUT_REQUESTED, generation, 0);
				holder.requestSurface(sessionData.pointer, surface, generation, width, height);
				// Surface-only changes may not reset the codec or trigger a recovery seek.
				// Never abandon a cancelled transaction after its decoder was flushed.
				if (pendingSeek != null) setPosition(pendingSeek.position);
				return generation;
			} else {
				surface.release();
				return 0L;
			}
		}
	}

	private void setSurfaceSize(int width, int height) {
		synchronized (this) {
			if (isInitialized() && width > 0 && height > 0) {
				if (VideoOrientation.swapsDimensions(getVideoRotation())) {
					int codedWidth = height; height = width; width = codedWidth;
				}
				holder.setSurfaceSize(sessionData.pointer, width, height);
			}
		}
	}

	private void onSurfaceApplied(SurfaceApplied surfaceApplied) {
		recordSurfaceEvent(VideoSurfaceEvent.OUTPUT_APPLIED, surfaceApplied.generation, surfaceApplied.decoderReset ? 1 : 0);
		synchronized (this) {
			releaseSurfaceRequestsLocked(surfaceApplied.generation);
			latestAppliedSurfaceGeneration = Math.max(latestAppliedSurfaceGeneration,
					surfaceApplied.generation);
			if (!playing) {
				releaseDeferredSurfaceTexturesLocked(surfaceApplied.generation, false);
			}
			if (!isInitialized() || surfaceApplied.generation != latestSurfaceGeneration) {
				VideoDiagnostics.recordUi("surface_applied_stale generation=" + surfaceApplied.generation
						+ " latest=" + latestSurfaceGeneration);
				return;
			}
			VideoDiagnostics.recordUi("surface_applied generation=" + surfaceApplied.generation
					+ " position=" + surfaceApplied.position
					+ " decoder_reset=" + surfaceApplied.decoderReset
					+ " resume=" + playing);
			if (surfaceApplied.decoderReset) {
				setPosition(surfaceApplied.position);
			}
			if (playing) {
				holder.setPlaying(sessionData.pointer, networkBuffering.shouldPlay(playing));
			}
		}
	}

	private void releaseSurfaceRequestsLocked(long appliedGeneration) {
		for (int i = surfaceRequests.size() - 1; i >= 0; i--) {
			SurfaceRequest request = surfaceRequests.get(i);
			if (request.generation <= appliedGeneration) {
				request.surface.release();
				surfaceRequests.remove(i);
			}
		}
	}

	private void releaseAllSurfaceRequestsLocked() {
		for (SurfaceRequest request : surfaceRequests) {
			request.surface.release();
		}
		surfaceRequests.clear();
	}

	private boolean deferSurfaceTextureRelease(long generation, SurfaceTexture surfaceTexture) {
		synchronized (this) {
			if (!isInitialized() || generation <= 0L) {
				return false;
			}
			for (DeferredSurfaceTexture deferred : deferredSurfaceTextures) {
				if (deferred.surfaceTexture == surfaceTexture) {
					return true;
				}
			}
			long safeReplacementGeneration = playing
					? latestRenderedSurfaceGeneration : latestAppliedSurfaceGeneration;
			if (generation < safeReplacementGeneration) {
				queueTextureRelease(surfaceTexture, generation, "replacement_already_safe");
				return true;
			}
			deferredSurfaceTextures.add(new DeferredSurfaceTexture(generation, surfaceTexture, false));
			VideoDiagnostics.recordUi("surface_texture_deferred generation=" + generation
					+ " latest_applied=" + latestAppliedSurfaceGeneration
					+ " latest_rendered=" + latestRenderedSurfaceGeneration);
			return true;
		}
	}

	private void onSurfaceFrameRendered(long generation) {
		synchronized (this) {
			if (!isInitialized() || generation != latestSurfaceGeneration
					|| generation <= latestRenderedSurfaceGeneration) {
				return;
			}
			latestRenderedSurfaceGeneration = generation;
			releaseDeferredSurfaceTexturesLocked(generation, false);
			VideoDiagnostics.recordUi("surface_first_frame generation=" + generation
					+ " latest_applied=" + latestAppliedSurfaceGeneration);
		}
	}

	private void releaseDeferredSurfaceTexturesLocked(long renderedGeneration, boolean releaseAll) {
		for (int i = deferredSurfaceTextures.size() - 1; i >= 0; i--) {
			DeferredSurfaceTexture deferred = deferredSurfaceTextures.get(i);
			if (releaseAll || deferred.generation < renderedGeneration) {
				deferredSurfaceTextures.remove(i);
				queueTextureRelease(deferred.surfaceTexture, deferred.generation,
						releaseAll ? "player_destroyed" : "replacement_safe");
			}
		}
	}

	private void queueTextureRelease(SurfaceTexture texture, long generation, String reason) {
		recordSurfaceEvent(VideoSurfaceEvent.TEXTURE_RELEASE_QUEUED, generation, 0);
		// Finish TextureView's current detach/draw callback before abandoning its texture.
		// Use a main handler independent of player.handler, which is cleared on close.
		Runnable release = () -> {
			recordSurfaceEvent(VideoSurfaceEvent.TEXTURE_RELEASE_BEGIN, generation, 0);
			texture.release();
			recordSurfaceEvent(VideoSurfaceEvent.TEXTURE_RELEASED, generation, 0);
			VideoDiagnostics.recordUi("surface_texture_released generation=" + generation + " reason=" + reason);
		};
		if (useFreshPreparedSurface) ConcurrentUtils.HANDLER.post(release);
		else release.run();
	}

	public void setPlaying(boolean playing) {
		synchronized (this) {
			if (isInitialized() && this.playing != playing) {
				SeekToPosition seekToPosition = this.seekToPosition;
				// Resuming an in-flight seek is safe: native commit reads the current
				// play intent. Cancelling here used to turn every Replay into two seeks.
				// A pause still reissues the target to guarantee a paused preview frame.
				if (!playing) cancelSetPositionLocked(false);
				VideoDiagnostics.recordUi("playback_intent playing=" + playing
						+ " seek_pending=" + (seekToPosition != null) + " request=" + nextSeekRequestId);
				this.playing = playing;
				if (playing && com.mishiranu.dashchan.content.security.ProfileVault.enabled())
					vaultPlayback = new java.lang.ref.WeakReference<>(this);
				holder.setPlaying(sessionData.pointer, networkBuffering.shouldPlay(playing));
				if (!playing && seekToPosition != null) {
					// Reissue a seek cancelled by the playback-state transition. When pausing,
					// the native player decodes exactly one preview frame without resuming audio.
					setPosition(seekToPosition.position);
				}
				handler.post(this::notifyBusyState);
			}
		}
	}

	private void stopAudioImmediately() {
		synchronized (this) {
			if (isInitialized()) {
				VideoDiagnostics.recordUi("player_audio_stop_immediate");
				holder.stopAudio(sessionData.pointer);
			}
		}
	}

	public void setPlaybackSpeed(int speed) {
		if (speed < 10) {
			speed = 10;
		} else if (speed > 10000) {
			speed = 10000;
		}
		synchronized (this) {
			VideoDiagnostics.recordUi("playback_speed_requested previous_milli=" + playbackSpeed
					+ " speed_milli=" + speed + " initialized=" + isInitialized());
			playbackSpeed = speed;
			applyPlaybackSpeedLocked();
		}
	}

	public boolean trySetPlaybackSpeed(int speed) {
		synchronized (this) {
			if (!isInitialized() || !playbackSpeedSupported) return false;
			int previousSpeed = playbackSpeed;
			setPlaybackSpeed(speed);
			if (!playbackSpeedSupported) playbackSpeed = previousSpeed;
			return playbackSpeedSupported;
		}
	}

	public boolean setVolume(int volume, int boostDb) {
		synchronized (this) {
			if (isInitialized()) {
				try {
					return holder.setVolume(sessionData.pointer, Math.max(0, Math.min(volume, 100)),
							Math.max(0, Math.min(boostDb, 12)));
				} catch (RuntimeException | LinkageError e) {
					return false;
				}
			}
			return false;
		}
	}

	public boolean setMuted(boolean muted) {
		synchronized (this) {
			if (isInitialized()) {
				try {
					return holder.setMuted(sessionData.pointer, muted);
				} catch (RuntimeException | LinkageError e) {
					return false;
				}
			}
			return false;
		}
	}

	private void applyPlaybackSpeedLocked() {
		if (isInitialized() && playbackSpeedSupported) {
			try {
				holder.setPlaybackSpeed(sessionData.pointer, playbackSpeed);
				VideoDiagnostics.recordUi("playback_speed_applied speed_milli=" + playbackSpeed);
			} catch (RuntimeException | LinkageError e) {
				playbackSpeedSupported = false;
				VideoDiagnostics.recordUi("playback_speed_unavailable requested_milli=" + playbackSpeed);
			}
		}
	}

	public boolean isPlaying() {
		synchronized (this) {
			return isInitialized() && playing;
		}
	}

	private final int[] dimensionsOutput = new int[2];

	/** UI-thread snapshot of an already committed texture only; no native fallback or new decode. */
	public Bitmap getCommittedPageFrame(int maxEdge) {
		View view = videoView;
		return view instanceof PlayerTextureView ? ((PlayerTextureView) view).getCommittedPageFrame(maxEdge) : null;
	}

	public Bitmap getCurrentFrame() {
		synchronized (this) {
			if (isInitialized()) {
				View videoView = this.videoView;
				if (videoView instanceof PlayerTextureView) {
					Bitmap bitmap = ((PlayerTextureView) videoView).getCurrentFrame();
					if (bitmap != null) {
						return bitmap;
					}
				}
				int[] dimensions = dimensionsOutput;
				int[] frame = holder.getCurrentFrame(sessionData.pointer, dimensions);
				if (frame != null) {
					try {
						return orientDecodedFrame(Bitmap.createBitmap(frame, dimensions[0], dimensions[1], Bitmap.Config.ARGB_8888));
					} catch (Exception e) {
						// Ignore exception
					}
				}
			}
			return null;
		}
	}

	public Map<String, String> getMetadata() {
		synchronized (this) {
			if (isInitialized()) {
				String[] array = holder.getMetadata(sessionData.pointer);
				if (array != null) {
					HashMap<String, String> result = new HashMap<>();
					for (int i = 0; i < array.length; i += 2) {
						String key = array[i];
						String value = array[i + 1];
						if (key != null && value != null) {
							result.put(key, value);
						}
					}
					result.put("player_build", BuildConfig.NATIVE_PLAYER_FFMPEG_FLAVOR
							+ " / " + joinArray(BuildConfig.NATIVE_PLAYER_ABIS));
					result.put("device_abis", joinArray(Build.SUPPORTED_ABIS));
					return result;
				}
			}
			return Collections.emptyMap();
		}
	}

	public void destroy() {
		close();
	}

	/** The current gallery/PiP owner closes the player; a transfer must not close it. */
	@Override
	public void close() {
		destroyInternal(null);
	}

	public void destroyAsync() {
		setPlaying(false);
		stopAudioImmediately();
		closing = true;
		ConcurrentUtils.SEPARATE_EXECUTOR.execute(this::destroy);
	}

	private void destroyInternal(SessionData preInitSessionData) {
		closing = true;
		synchronized (this) {
			if (!consumed) {
				consumed = true;
				listener = null;
				recordSurfaceEvent(VideoSurfaceEvent.DECODER_CLOSE_BEGIN, latestSurfaceGeneration, 0);
				try {
					if (initData != null) {
						holder.destroy(initData.pointer, true);
					}
					SessionData sessionData = preInitSessionData != null ? preInitSessionData : this.sessionData;
					if (sessionData != null) {
						cancelSetPositionLocked(true);
						synchronized (seekerThread) {
							seekerThread.notifyAll();
						}
						nativeReadAccess.writeLock().lock();
						try { holder.destroy(sessionData.pointer, false); }
						finally { nativeReadAccess.writeLock().unlock(); }
					}
					recordSurfaceEvent(VideoSurfaceEvent.DECODER_CLOSED, latestSurfaceGeneration, 0);
				} finally {
					handler.removeCallbacksAndMessages(null);
					transferableSurfaceGeneration = 0L;
					releaseAllSurfaceRequestsLocked();
					releaseDeferredSurfaceTexturesLocked(Long.MAX_VALUE, true);
					if (com.mishiranu.dashchan.content.MainApplication.getInstance() != null) {
						com.mishiranu.dashchan.content.CacheManager.getInstance().retainMedia(this, null);
					}
				}
			}
		}
	}

	private void onSeekingBufferingStateChange(boolean seekingChange, boolean bufferingChange) {
		if (seekingChange && lastBuffering) {
			return;
		}
		if (bufferingChange && lastSeeking) {
			return;
		}
		notifyBusyState();
	}

	private void notifyBusyState() {
		Listener listener;
		boolean busy;
		synchronized (this) {
			listener = this.listener;
			busy = lastSeeking || lastBuffering || networkBuffering.shouldShowProgress(playing);
		}
		if (listener != null && !consumed) {
			listener.onBusyStateChange(this, busy);
		}
	}

	private enum Message {PLAYBACK_COMPLETE, SIZE_CHANGED, START_SEEKING, END_SEEKING, START_BUFFERING, END_BUFFERING,
		REPORT_STALLED_SEEK, SURFACE_APPLIED, REQUEST_RANGE, DURATION_CHANGED, NETWORK_BUFFERING, PLAYBACK_ERROR}

	private final Handler handler = new Handler(Looper.getMainLooper(), msg -> {
		if (consumed) return true;
		switch (Message.values()[msg.what]) {
			case PLAYBACK_ERROR: {
				if (playbackFailed) return true;
				playbackFailed = true;
				VideoDiagnostics.recordUi("playback_failed reason=native_output_initialization");
				Listener listener = this.listener;
				if (listener != null) listener.onError(this);
				return true;
			}
			case NETWORK_BUFFERING: {
				long serial = (long) msg.obj;
				synchronized (this) {
					boolean buffering = msg.arg1 != 0;
					if (consumed || !networkBuffering.apply(serial, buffering)) return true;
					VideoDiagnostics.recordUi("network_buffering state=" + buffering
							+ " serial=" + serial + " user_playing=" + playing
							+ " speed_milli=" + playbackSpeed + " target_viewing_ms=3000");
					if (isInitialized()) {
						// Buffering must neither overwrite user intent nor cancel/reissue a seek.
						holder.setPlaying(sessionData.pointer, networkBuffering.shouldPlay(playing));
					}
				}
				notifyBusyState();
				return true;
			}
			case PLAYBACK_COMPLETE: {
				handlePlaybackComplete((PlaybackCompletion) msg.obj);
				return true;
			}
			case SIZE_CHANGED: {
				onDimensionChange();
				return true;
			}
			case START_SEEKING:
			case END_SEEKING: {
				boolean seeking = msg.what == Message.START_SEEKING.ordinal();
				if (lastSeeking != seeking) {
					lastSeeking = seeking;
					onSeekingBufferingStateChange(true, false);
				}
				return true;
			}
			case START_BUFFERING:
			case END_BUFFERING: {
				boolean buffering = msg.what == Message.START_BUFFERING.ordinal();
				if (lastBuffering != buffering) {
					lastBuffering = buffering;
					onSeekingBufferingStateChange(false, true);
				}
				return true;
			}
			case REPORT_STALLED_SEEK: {
				SeekToPosition seekToPosition = (SeekToPosition) msg.obj;
				if (this.seekToPosition == seekToPosition) {
					VideoDiagnostics.recordUi("seek_stalled id=" + seekToPosition.requestId
							+ " position=" + seekToPosition.position
							+ " elapsed_ms=" + SEEK_STALL_REPORT_DELAY);
				}
				return true;
			}
			case SURFACE_APPLIED: {
				onSurfaceApplied((SurfaceApplied) msg.obj);
				return true;
			}
			case REQUEST_RANGE: {
				long position = (long) msg.obj;
				requestRange(position);
				return true;
			}
			case DURATION_CHANGED: {
				long duration = (long) msg.obj;
				synchronized (this) {
					SeekToPosition seekToPosition = this.seekToPosition;
					if (duration > 0L && seekToPosition != null && seekToPosition.position > duration) {
						setPosition(duration);
					}
				}
				Listener listener = this.listener;
				if (listener != null && !consumed) {
					listener.onDurationChange(this, duration);
				}
				return true;
			}
		}
		return false;
	});

	private static class SeekToPosition {
		public final long requestId;
		public final long position;

		public SeekToPosition(long requestId, long position) {
			this.requestId = requestId;
			this.position = position;
		}
	}

	private static class SurfaceApplied {
		public final long generation;
		public final long position;
		public final boolean decoderReset;

		public SurfaceApplied(long generation, long position, boolean decoderReset) {
			this.generation = generation;
			this.position = position;
			this.decoderReset = decoderReset;
		}
	}

	private static class SurfaceRequest {
		public final long generation;
		public final Surface surface;

		public SurfaceRequest(long generation, Surface surface) {
			this.generation = generation;
			this.surface = surface;
		}
	}

	private static class DeferredSurfaceTexture {
		public final long generation;
		public final SurfaceTexture surfaceTexture;
		public final boolean prepared;

		public DeferredSurfaceTexture(long generation, SurfaceTexture surfaceTexture, boolean prepared) {
			this.generation = generation;
			this.surfaceTexture = surfaceTexture;
			this.prepared = prepared;
		}
	}

	private volatile SeekToPosition seekToPosition = null;
	private volatile long nextSeekRequestId;
	private final Semaphore seekerMutex = new Semaphore(1);
	private final Thread seekerThread = new Thread(this::seekerThread);

	private void seekerThread() {
		Thread seekerThread = Thread.currentThread();
		while (true) {
			SeekToPosition workSeekToPosition;
			synchronized (seekerThread) {
				while (true) {
					workSeekToPosition = seekToPosition;
					if (workSeekToPosition == null && !consumed) {
						try {
							seekerThread.wait();
						} catch (InterruptedException e) {
							// Uninterruptible wait
						}
					} else {
						break;
					}
				}
				if (consumed) {
					return;
				}
				if (sessionData != null) {
					seekerMutex.acquireUninterruptibly();
					if (consumed) {
						seekerMutex.release();
						return;
					}
					holder.setCancelSeek(sessionData.pointer, false);
				} else {
					continue;
				}
			}
			try {
				long position = workSeekToPosition.position;
				VideoDiagnostics.recordUi("seek_started id=" + workSeekToPosition.requestId
						+ " position=" + position);
				handler.removeMessages(Message.END_BUFFERING.ordinal());
				handler.sendEmptyMessageDelayed(Message.START_BUFFERING.ordinal(), 200);
				handler.sendMessageDelayed(handler.obtainMessage
						(Message.REPORT_STALLED_SEEK.ordinal(), workSeekToPosition), SEEK_STALL_REPORT_DELAY);
				holder.setPosition(sessionData.pointer, position);
				VideoDiagnostics.recordUi("seek_native_finished id=" + workSeekToPosition.requestId);
				handler.removeMessages(Message.START_BUFFERING.ordinal());
				handler.sendEmptyMessageDelayed(Message.END_BUFFERING.ordinal(), 100);
			} finally {
				handler.removeMessages(Message.REPORT_STALLED_SEEK.ordinal(), workSeekToPosition);
				synchronized (seekerThread) {
					if (seekToPosition == workSeekToPosition) {
						seekToPosition = null;
					}
				}
				holder.setCancelSeek(sessionData.pointer, false);
				seekerMutex.release();
			}
		}
	}

	@SuppressWarnings("unused")
	private static class NativeBridge {
		private static final int BRIDGE_MESSAGE_PLAYBACK_COMPLETE = 1;
		private static final int BRIDGE_MESSAGE_SIZE_CHANGED = 2;
		private static final int BRIDGE_MESSAGE_START_SEEKING = 3;
		private static final int BRIDGE_MESSAGE_END_SEEKING = 4;
		private static final int BRIDGE_MESSAGE_PLAYBACK_ERROR = 5;

		private final WeakReference<VideoPlayer> player;

		public NativeBridge(VideoPlayer player) {
			this.player = new WeakReference<>(player);
		}

		public void onPlaybackComplete(long generation) {
			VideoPlayer player = this.player.get();
			if (player != null) {
				// Do not acquire the player monitor from a native callback: native EOF
				// holds finishMutex, while UI play/pause may hold that monitor.
				PlaybackCompletion completion = new PlaybackCompletion(generation, player.nextSeekRequestId);
				VideoDiagnostics.recordUi("playback_complete queued generation=" + generation
						+ " request=" + completion.requestId);
				player.handler.sendMessageDelayed(player.handler.obtainMessage
						(Message.PLAYBACK_COMPLETE.ordinal(), completion), 200);
			}
		}

		public void onSeek(long position) {
			VideoPlayer player = this.player.get();
			if (player != null) {
				player.handler.removeMessages(Message.REQUEST_RANGE.ordinal());
				player.handler.obtainMessage(Message.REQUEST_RANGE.ordinal(), position).sendToTarget();
			}
		}

		public void onDurationChanged(long duration) {
			VideoPlayer player = this.player.get();
			if (player != null) {
				player.handler.obtainMessage(Message.DURATION_CHANGED.ordinal(), duration).sendToTarget();
			}
		}

		public void onNetworkBuffering(long serial, boolean buffering) {
			VideoPlayer player = this.player.get();
			if (player != null) {
				player.handler.obtainMessage(Message.NETWORK_BUFFERING.ordinal(),
						buffering ? 1 : 0, 0, Long.valueOf(serial)).sendToTarget();
			}
		}

		public void onSurfaceApplied(long generation, long position, boolean decoderReset) {
			VideoPlayer player = this.player.get();
			if (player != null) {
				player.handler.obtainMessage(Message.SURFACE_APPLIED.ordinal(),
						new SurfaceApplied(generation, position, decoderReset)).sendToTarget();
			}
		}

		public void onCrashTrace(int code, long value, int detail) {
			VideoPlayer player = this.player.get();
			if (player == null) return;
			VideoSurfaceEvent event = switch (code) {
				case 1 -> VideoSurfaceEvent.OUTPUT_CONFIGURE_BEGIN;
				case 2 -> VideoSurfaceEvent.OUTPUT_BACKEND;
				case 3 -> VideoSurfaceEvent.SEEK_REQUEST;
				case 4 -> VideoSurfaceEvent.SEEK_REWIND_BEGIN;
				case 5 -> VideoSurfaceEvent.SEEK_REWIND_RESULT;
				case 6 -> VideoSurfaceEvent.SEEK_RESULT;
				case 7 -> VideoSurfaceEvent.BACKEND_FALLBACK;
				default -> null;
			};
			// Persist on delivery. A fatal native signal could arrive before the main queue runs.
			if (event != null) player.recordSurfaceEvent(event, value, detail);
		}

		public String findHardwareVideoDecoder(String mimeType, int width, int height, float frameRate,
				int codecProfile, int codecLevel, int bitDepth, int colorTransfer) {
			return VideoDecoderCapabilities.findHardwareDecoder(mimeType, width, height, frameRate,
					codecProfile, codecLevel, bitDepth, colorTransfer);
		}

		public void onMessage(int what) {
			VideoPlayer player = this.player.get();
			if (player != null) {
				switch (what) {
					case BRIDGE_MESSAGE_PLAYBACK_ERROR: {
						player.handler.sendEmptyMessage(Message.PLAYBACK_ERROR.ordinal());
						break;
					}
					case BRIDGE_MESSAGE_PLAYBACK_COMPLETE: {
						// Current bundled engines deliver a generation through onPlaybackComplete.
						VideoDiagnostics.recordUi("playback_complete discarded reason=missing_generation");
						break;
					}
					case BRIDGE_MESSAGE_SIZE_CHANGED: {
						player.handler.sendEmptyMessage(Message.SIZE_CHANGED.ordinal());
						break;
					}
					case BRIDGE_MESSAGE_START_SEEKING: {
						player.handler.removeMessages(Message.END_SEEKING.ordinal());
						if (player.lastBuffering) {
							player.handler.sendEmptyMessage(Message.START_SEEKING.ordinal());
						} else {
							player.handler.sendEmptyMessageDelayed(Message.START_SEEKING.ordinal(), 500);
						}
						break;
					}
					case BRIDGE_MESSAGE_END_SEEKING: {
						player.handler.removeMessages(Message.START_SEEKING.ordinal());
						player.handler.sendEmptyMessage(Message.END_SEEKING.ordinal());
						break;
					}
				}
			}
		}
	}

	private interface HolderInterface {
		long preInit(int fd);
		void init(long pointer, Object nativeBridge, boolean seekAnyFrame);
		void destroy(long pointer, boolean initOnly);

		int getErrorCode(long pointer);
		void getSummary(long pointer, int[] output);

		long getDuration(long pointer);
		long getPosition(long pointer);
		long getPlaybackGeneration(long pointer);
		void setPosition(long pointer, long position);

		void setRange(long pointer, long start, long end, long total);
		void setCancelSeek(long pointer, boolean cancelSeek);

		void setAudioEnabled(long pointer, boolean audioEnabled);
		void setHardwareAcceleration(long pointer, boolean hardwareAcceleration);
		void setPlaybackSpeed(long pointer, int speed);
		boolean setVolume(long pointer, int volume, int boostDb);
		boolean setMuted(long pointer, boolean muted);
		void stopAudio(long pointer);
		void requestSurface(long pointer, Surface surface, long generation, int width, int height);
		void setSurfaceSize(long pointer, int width, int height);
		void setPlaying(long pointer, boolean playing);

		int[] getCurrentFrame(long pointer, int[] dimensions);
		Bitmap decodeTiff(int fd, int maxSize);
		Bitmap decodeVideoThumbnail(int fd, long offset, long length, int maxSize, CancellationSignal signal,
				int[] rotation);
		String[] getMetadata(long pointer);
		void startDiagnostics();
		String stopDiagnostics();
		void startExtendedDiagnostics();
		void sampleDiagnostics();
		int finishDiagnostics();
		byte[] readDiagnosticsChunk(int offset, int length);
		void releaseDiagnostics();
	}

	private static class Holder implements HolderInterface, InvocationHandler {
		// Extracted via reflection
		@SuppressWarnings("unused")
		private static final Holder INSTANCE = new Holder();

		private final Map<String, Method> methods;

		private Holder() {
			HashMap<String, Method> methods = new HashMap<>();
			// Collect all native methods declared in interface for faster access
			for (Method method : HolderInterface.class.getMethods()) {
				// Assume there are no overloaded methods
				methods.put(method.getName(), method);
			}
			this.methods = Collections.unmodifiableMap(methods);
		}

		@Override
		public Object invoke(Object proxy, Method method, Object[] args) throws Exception {
			// Class loader bridge
			return methods.get(method.getName()).invoke(this, args);
		}

		@Override public native long preInit(int fd);
		@Override public native void init(long pointer, Object nativeBridge, boolean seekAnyFrame);
		@Override public native void destroy(long pointer, boolean initOnly);

		@Override public native int getErrorCode(long pointer);
		@Override public native void getSummary(long pointer, int[] output);

		@Override public native long getDuration(long pointer);
		@Override public native long getPosition(long pointer);
		@Override public native long getPlaybackGeneration(long pointer);
		@Override public native void setPosition(long pointer, long position);

		@Override public native void setRange(long pointer, long start, long end, long total);
		@Override public native void setCancelSeek(long pointer, boolean busy);

		@Override public native void setAudioEnabled(long pointer, boolean audioEnabled);
		@Override public native void setHardwareAcceleration(long pointer, boolean hardwareAcceleration);
		@Override public native void setPlaybackSpeed(long pointer, int speed);
		@Override public native boolean setVolume(long pointer, int volume, int boostDb);
		@Override public native boolean setMuted(long pointer, boolean muted);
		@Override public native void stopAudio(long pointer);
		@Override public native void requestSurface(long pointer, Surface surface, long generation,
				int width, int height);
		@Override public native void setSurfaceSize(long pointer, int width, int height);
		@Override public native void setPlaying(long pointer, boolean playing);

		@Override public native int[] getCurrentFrame(long pointer, int[] dimensions);
		@Override public native Bitmap decodeTiff(int fd, int maxSize);
		@Override public native Bitmap decodeVideoThumbnail(int fd, long offset, long length, int maxSize,
				CancellationSignal signal, int[] rotation);
		@Override public native String[] getMetadata(long pointer);
		@Override public native void startDiagnostics();
		@Override public native String stopDiagnostics();
		@Override public native void startExtendedDiagnostics();
		@Override public native void sampleDiagnostics();
		@Override public native int finishDiagnostics();
		@Override public native byte[] readDiagnosticsChunk(int offset, int length);
		@Override public native void releaseDiagnostics();

		static {
			try {
				System.loadLibrary("dav1d");
			} catch (UnsatisfiedLinkError ignored) {
				// The bundled library plan validates dav1d before this initializer runs.
			}
			System.loadLibrary("avutil");
			System.loadLibrary("swresample");
			System.loadLibrary("swscale");
			System.loadLibrary("avcodec");
			System.loadLibrary("avformat");
			if (BUNDLED_ATEMPO) {
				System.loadLibrary("avfilter");
			}
			System.loadLibrary("player");
		}
	}

	private static class NativeLibraryPlan {
		public final String dexPath;
		public final String librarySearchPath;
		private final String description;

		private NativeLibraryPlan(String dexPath, String librarySearchPath, String description) {
			this.dexPath = dexPath;
			this.librarySearchPath = librarySearchPath;
			this.description = description;
		}

		public String describe() {
			return description;
		}

		public static NativeLibraryPlan createBundled(Context context)
				throws IOException {
			ApplicationInfo applicationInfo = context.getApplicationInfo();
			String applicationSourceDir = requirePath(applicationInfo.sourceDir, "Application APK is unavailable");
			File applicationSourceFile = requireSourceFile("app", applicationSourceDir);
			try (ZipFile applicationZipFile = new ZipFile(applicationSourceFile)) {
				String abi = findBundledAbi(applicationZipFile);
				if (abi == null) {
					throw new IOException(createBundledAbiError(applicationZipFile));
				}
				File bundledExtractedDir = extractLibraries(context, "bundled-webm", applicationZipFile,
						applicationSourceFile, context.getPackageName(), BuildConfig.VERSION_CODE, abi,
						BUNDLED_REQUIRED_LIBRARIES, null);
				cleanupStaleNativeCache(context, bundledExtractedDir);
				String librarySearchPath = bundledExtractedDir.getPath();
				StringBuilder description = new StringBuilder();
				description.append("bundledWebm=true");
				description.append("\ndexPath=").append(applicationSourceDir);
				description.append("\nlibrarySearchPath=").append(librarySearchPath);
				description.append("\nplayerBuild=").append(BuildConfig.NATIVE_PLAYER_FFMPEG_FLAVOR)
						.append(" / ").append(joinArray(BuildConfig.NATIVE_PLAYER_ABIS));
				description.append("\ndeviceAbis=").append(joinArray(Build.SUPPORTED_ABIS));
				description.append("\nselectedAbi=").append(abi);
				description.append("\nappAvailableAbis=").append(describeAvailableAbis(applicationZipFile));
				description.append("\nbundledWebmMissing=")
						.append(StringUtils.emptyIfNull(describeMissingLibraries(applicationZipFile,
								abi, BUNDLED_REQUIRED_LIBRARIES)));
				description.append("\nbundledExtracted=").append(bundledExtractedDir.getPath());
				return new NativeLibraryPlan(applicationSourceDir, librarySearchPath, description.toString());
			}
		}

		private static String requirePath(String path, String message) throws IOException {
			if (StringUtils.isEmpty(path)) {
				throw new IOException(message);
			}
			return path;
		}

		private static File requireSourceFile(String label, String sourceDir) throws IOException {
			File sourceFile = new File(sourceDir);
			if (!sourceFile.isFile()) {
				throw new IOException(label + " APK is unavailable: " + sourceDir);
			}
			return sourceFile;
		}

		private static File extractLibraries(Context context, String label, ZipFile zipFile, File sourceFile,
				String packageName, long versionCode, String abi, String[] requiredLibraries,
				String[] optionalLibraries) throws IOException {
			File targetDir = new File(getNativeCacheDir(context), sanitize(label + "-" + packageName)
					+ "-" + versionCode + "-" + sourceFile.lastModified() + "-" + abi);
			if (!isExtractionComplete(targetDir, requiredLibraries, optionalLibraries)) {
				deleteRecursively(targetDir);
				if (!targetDir.mkdirs() && !targetDir.isDirectory()) {
					throw new IOException("Unable to create native library cache: " + targetDir.getPath());
				}
				extractLibrarySet(zipFile, abi, targetDir, requiredLibraries, true);
				extractLibrarySet(zipFile, abi, targetDir, optionalLibraries, false);
				File marker = new File(targetDir, ".complete");
				if (!marker.createNewFile() && !marker.isFile()) {
					throw new IOException("Unable to mark native library cache complete: " + targetDir.getPath());
				}
			}
			return targetDir;
		}

		private static File getNativeCacheDir(Context context) {
			File cacheDir = context.getCodeCacheDir();
			if (cacheDir == null) {
				cacheDir = context.getCacheDir();
			}
			return new File(cacheDir, "native-player");
		}

		private static String findBundledAbi(ZipFile applicationZipFile) {
			for (String abi : Build.SUPPORTED_ABIS) {
				if (hasLibraries(applicationZipFile, abi, BUNDLED_REQUIRED_LIBRARIES)) {
					return abi;
				}
			}
			return null;
		}

		private static boolean hasLibraries(ZipFile zipFile, String abi, String[] libraries) {
			for (String library : libraries) {
				if (zipFile.getEntry(getEntryName(abi, library)) == null) {
					return false;
				}
			}
			return true;
		}

		private static String createBundledAbiError(ZipFile applicationZipFile) {
			StringBuilder builder = new StringBuilder();
			builder.append("Missing bundled native ABI for video player");
			builder.append(": device=").append(joinArray(Build.SUPPORTED_ABIS));
			builder.append(", appApk=").append(describeAvailableAbis(applicationZipFile));
			builder.append(", playerBuild=").append(BuildConfig.NATIVE_PLAYER_FFMPEG_FLAVOR)
					.append(" / ").append(joinArray(BuildConfig.NATIVE_PLAYER_ABIS));
			for (String abi : Build.SUPPORTED_ABIS) {
				String bundledMissing = describeMissingLibraries(applicationZipFile, abi, BUNDLED_REQUIRED_LIBRARIES);
				if (!StringUtils.isEmpty(bundledMissing)) {
					builder.append("\n").append(abi).append(": bundledMissing=").append(bundledMissing);
				}
			}
			return builder.toString();
		}

		private static String describeMissingLibraries(ZipFile zipFile, String abi, String[] libraries) {
			StringBuilder builder = new StringBuilder();
			for (String library : libraries) {
				if (zipFile.getEntry(getEntryName(abi, library)) == null) {
					if (builder.length() > 0) {
						builder.append(", ");
					}
					builder.append("lib").append(library).append(".so");
				}
			}
			return builder.toString();
		}

		private static String describeAvailableAbis(ZipFile zipFile) {
			LinkedHashSet<String> abis = new LinkedHashSet<>();
			Enumeration<? extends ZipEntry> entries = zipFile.entries();
			while (entries.hasMoreElements()) {
				String name = entries.nextElement().getName();
				if (name.startsWith("lib/") && name.endsWith(".so")) {
					int start = "lib/".length();
					int end = name.indexOf('/', start);
					if (end > start) {
						abis.add(name.substring(start, end));
					}
				}
			}
			return abis.isEmpty() ? "none" : joinArray(abis.toArray(new String[0]));
		}

		private static void cleanupStaleNativeCache(Context context, File... keepDirs) throws IOException {
			File cacheDir = getNativeCacheDir(context);
			File[] children = cacheDir.listFiles();
			if (children == null) {
				return;
			}
			LinkedHashSet<String> keepPaths = new LinkedHashSet<>();
			for (File keepDir : keepDirs) {
				keepPaths.add(keepDir.getCanonicalPath());
			}
			for (File child : children) {
				if (!keepPaths.contains(child.getCanonicalPath())) {
					deleteRecursively(child);
				}
			}
		}

		private static boolean isExtractionComplete(File targetDir, String[] requiredLibraries,
				String[] optionalLibraries) {
			if (!new File(targetDir, ".complete").isFile()) {
				return false;
			}
			for (String library : requiredLibraries) {
				File libraryFile = new File(targetDir, "lib" + library + ".so");
				if (!libraryFile.isFile()) {
					return false;
				}
				try {
					makeNativeLibraryReadOnly(libraryFile);
				} catch (IOException e) {
					return false;
				}
			}
			if (optionalLibraries != null) {
				for (String library : optionalLibraries) {
					File libraryFile = new File(targetDir, "lib" + library + ".so");
					if (libraryFile.isFile()) {
						try {
							makeNativeLibraryReadOnly(libraryFile);
						} catch (IOException e) {
							return false;
						}
					}
				}
			}
			return true;
		}

		private static void extractLibrarySet(ZipFile zipFile, String abi, File targetDir,
				String[] libraries, boolean required) throws IOException {
			if (libraries == null) {
				return;
			}
			for (String library : libraries) {
				ZipEntry entry = zipFile.getEntry(getEntryName(abi, library));
				if (entry == null) {
					if (required) {
						throw new IOException("Missing native library: " + library + " for " + abi);
					}
				} else {
					extractLibrary(zipFile, entry, new File(targetDir, "lib" + library + ".so"));
				}
			}
		}

		private static String getEntryName(String abi, String library) {
			return "lib/" + abi + "/lib" + library + ".so";
		}

		private static void extractLibrary(ZipFile zipFile, ZipEntry entry, File targetFile) throws IOException {
			try (InputStream input = new BufferedInputStream(zipFile.getInputStream(entry));
					OutputStream output = new BufferedOutputStream(new FileOutputStream(targetFile))) {
				byte[] buffer = new byte[64 * 1024];
				int count;
				while ((count = input.read(buffer)) != -1) {
					output.write(buffer, 0, count);
				}
			}
			makeNativeLibraryReadOnly(targetFile);
		}

		private static void makeNativeLibraryReadOnly(File file) throws IOException {
			if (!file.setReadable(true, true) && !file.canRead()) {
				throw new IOException("Unable to make native library readable: " + file.getPath());
			}
			file.setReadOnly();
			if (file.canWrite()) {
				throw new IOException("Unable to make native library read-only: " + file.getPath());
			}
		}

		private static void deleteRecursively(File file) throws IOException {
			if (!file.exists()) {
				return;
			}
			if (file.isDirectory()) {
				File[] files = file.listFiles();
				if (files != null) {
					for (File child : files) {
						deleteRecursively(child);
					}
				}
			}
			if (!file.delete() && file.exists()) {
				throw new IOException("Unable to delete stale native cache file: " + file.getPath());
			}
		}

		private static String sanitize(String value) {
			return value.replaceAll("[^a-zA-Z0-9._-]", "_");
		}

	}
}

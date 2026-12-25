package com.mishiranu.dashchan.content;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.ui.DrawerForm;
import com.mishiranu.dashchan.ui.FragmentHandler;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import com.mishiranu.dashchan.content.translation.TranslationController;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailCache;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.util.function.Consumer;

/** Storage policy independently of the cache implementation and settings widgets. */
public final class DataRetention {
	public enum Category {
		MEDIA("media"),
		MEDIA_THUMBNAILS("media_thumbnails"),
		ATTACHMENT_THUMBNAILS("attachment_thumbnails"),
		THREADS("threads"),
		TRANSLATIONS("translations"),
		HISTORY("history"),
		DIAGNOSTICS("diagnostics");

		public final String id;
		private final String preferenceKey;

		Category(String id) {
			this.id = id;
			preferenceKey = "data_retention_" + id;
		}

		public boolean supports(Mode mode) {
			if (mode == Mode.DEFAULT) return true;
			return switch (this) {
				case HISTORY -> mode != Mode.MEMORY_ONLY;
				case MEDIA, THREADS, DIAGNOSTICS -> mode.hasExpiration();
				default -> mode != Mode.DISABLED;
			};
		}
	}

	public enum Mode {
		DEFAULT("default", 0L),
		MEMORY_ONLY("memory_only", 0L),
		DISABLED("disabled", 0L),
		FIVE_MINUTES("5_minutes", 5 * 60_000L),
		FIFTEEN_MINUTES("15_minutes", 15 * 60_000L),
		ONE_HOUR("1_hour", 60 * 60_000L),
		ONE_DAY("1_day", 24 * 60 * 60_000L);

		public final String id;
		public final long lifetimeMillis;

		Mode(String id, long lifetimeMillis) {
			this.id = id;
			this.lifetimeMillis = lifetimeMillis;
		}

		public boolean usesDisk() {
			return this != MEMORY_ONLY && this != DISABLED;
		}

		public boolean hasExpiration() {
			return lifetimeMillis > 0;
		}

		public long cutoff(long now) {
			if (!hasExpiration()) throw new IllegalStateException("Unlimited retention has no cutoff");
			return now - lifetimeMillis;
		}

		public boolean isExpired(long created, long now) {
			return hasExpiration() && (created <= 0L || created > now || created <= cutoff(now));
		}

		static Mode fromId(String id) {
			if (DEFAULT.id.equals(id)) return DEFAULT;
			for (Mode mode : values()) {
				if (mode.id.equals(id)) return mode;
			}
			return DEFAULT;
		}
	}

	public enum ManualSave {
		FAVORITES("favorites", R.string.security_storage_favorites_blocked),
		ARCHIVES("archives", R.string.security_storage_archives_blocked),
		DOWNLOADS("downloads", R.string.security_storage_downloads_blocked);

		private final String key;
		private final int message;

		ManualSave(String id, int message) {
			key = "data_retention_manual_" + id;
			this.message = message;
		}
	}

	private static boolean useExperimentalPolicies() {
		return BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS
				|| com.mishiranu.dashchan.content.security.ProfileVault.enabled();
	}

	public static boolean isManualSaveEnabled(ManualSave category) {
		return !useExperimentalPolicies() || Preferences.PREFERENCES == null
				|| Preferences.PREFERENCES.getBoolean(category.key, true);
	}

	public static boolean setManualSaveEnabled(ManualSave category, boolean enabled) {
		return Preferences.PREFERENCES.edit().put(category.key, enabled).commitChecked();
	}

	public static boolean allowManualSave(ManualSave category) {
		if (isManualSaveEnabled(category)) return true;
		int message = BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS
				? category.message : R.string.security_storage_previous_profile_blocked;
		ConcurrentUtils.HANDLER.post(() -> ClickableToast.show(message));
		return false;
	}

	private DataRetention() {}

	static Mode resolve(Category category, String id, boolean rememberHistory) {
		if (category == Category.HISTORY && !rememberHistory) return Mode.DISABLED;
		Mode mode = Mode.fromId(id);
		// History's existing enable switch is the only persistent source of its on/off state.
		return mode != Mode.DISABLED && category.supports(mode) ? mode : Mode.DEFAULT;
	}

	public static Mode get(Category category) {
		if (Preferences.PREFERENCES == null) return Mode.DEFAULT;
		String id = useExperimentalPolicies() ? Preferences.PREFERENCES.getString(category.preferenceKey, Mode.DEFAULT.id)
				: Mode.DEFAULT.id;
		return resolve(category, id, category != Category.HISTORY || Preferences.isRememberHistory());
	}

	/** The transfer carries one policy across process restarts. Recording new visits
	 * is independent of retaining the visits that are already present. */
	public record VaultTransferPolicy(Mode media, Mode thumbnails, Mode attachmentThumbnails, Mode threads,
			Mode history, boolean recordsHistory, boolean keepOldThumbnails, boolean keepOldAttachmentThumbnails) {
		public boolean allowsCache(Category category, long modified, long now) {
			Mode mode = switch (category) {
				case MEDIA -> media;
				case MEDIA_THUMBNAILS -> thumbnails;
				case ATTACHMENT_THUMBNAILS -> attachmentThumbnails;
				default -> throw new IllegalArgumentException("Invalid cache category for Vault transfer");
			};
			boolean keepOld = category == Category.MEDIA_THUMBNAILS && keepOldThumbnails
					|| category == Category.ATTACHMENT_THUMBNAILS && keepOldAttachmentThumbnails;
			return (mode.usesDisk() || mode == Mode.MEMORY_ONLY && keepOld) && !mode.isExpired(modified, now);
		}

		public void write(java.io.DataOutput output) throws java.io.IOException {
			for (Mode mode : List.of(media, thumbnails, attachmentThumbnails, threads, history)) output.writeUTF(mode.id);
			output.writeBoolean(recordsHistory);
			output.writeBoolean(keepOldThumbnails);
			output.writeBoolean(keepOldAttachmentThumbnails);
		}

		public static VaultTransferPolicy read(java.io.DataInput input) throws java.io.IOException {
			return new VaultTransferPolicy(readMode(input, Category.MEDIA), readMode(input, Category.MEDIA_THUMBNAILS),
					readMode(input, Category.ATTACHMENT_THUMBNAILS), readMode(input, Category.THREADS),
					readMode(input, Category.HISTORY), input.readBoolean(), input.readBoolean(), input.readBoolean());
		}

		private static Mode readMode(java.io.DataInput input, Category category) throws java.io.IOException {
			String id = input.readUTF();
			Mode mode = Mode.fromId(id);
			if (!mode.id.equals(id) || mode == Mode.DISABLED || !category.supports(mode)) {
				throw new java.io.IOException("Invalid Vault transfer retention policy");
			}
			return mode;
		}
	}

	public static VaultTransferPolicy captureVaultTransferPolicy() throws java.io.IOException {
		if (Preferences.PREFERENCES == null) throw new java.io.IOException("Retention settings unavailable");
		return vaultTransferPolicy(Preferences.PREFERENCES.getAll());
	}

	public static VaultTransferPolicy vaultTransferPolicy(java.util.Map<String, ?> values) throws java.io.IOException {
		boolean remember = readTransferFlag(values, Preferences.KEY_REMEMBER_HISTORY, Preferences.DEFAULT_REMEMBER_HISTORY);
		// In the UI, disabling recording leaves existing history readable without a cutoff.
		Mode history = remember ? transferMode(values, Category.HISTORY) : Mode.DEFAULT;
		return new VaultTransferPolicy(transferMode(values, Category.MEDIA), transferMode(values, Category.MEDIA_THUMBNAILS),
				transferMode(values, Category.ATTACHMENT_THUMBNAILS), transferMode(values, Category.THREADS), history, remember,
				readTransferFlag(values, existingCacheKey(Category.MEDIA_THUMBNAILS), false),
				readTransferFlag(values, existingCacheKey(Category.ATTACHMENT_THUMBNAILS), false));
	}

	private static Mode transferMode(java.util.Map<String, ?> values, Category category) throws java.io.IOException {
		Object value = values.get(category.preferenceKey);
		if (value == null) return Mode.DEFAULT;
		if (value instanceof String id) {
			Mode mode = Mode.fromId(id);
			if (mode.id.equals(id) && mode != Mode.DISABLED && category.supports(mode)) return mode;
		}
		throw new java.io.IOException("Invalid saved retention mode");
	}

	private static boolean readTransferFlag(java.util.Map<String, ?> values, String key, boolean fallback)
			throws java.io.IOException {
		Object value = values.get(key);
		if (value == null) return fallback;
		if (value instanceof Boolean flag) return flag;
		throw new java.io.IOException("Invalid saved retention flag");
	}

	/** The caller must handle a failed preference commit and explicit existing-data cleanup separately. */
	public static boolean set(Category category, Mode mode) {
		if (!category.supports(mode)) throw new IllegalArgumentException("Retention mode unavailable for " + category);
		var editor = Preferences.PREFERENCES.edit();
		if (mode == Mode.MEMORY_ONLY) {
			if (get(category) != Mode.MEMORY_ONLY) editor.put(existingCacheKey(category), true);
		} else editor.remove(existingCacheKey(category));
		if (category == Category.HISTORY) {
			editor.put(Preferences.KEY_REMEMBER_HISTORY, mode != Mode.DISABLED);
			// Re-enabling history through the existing setting restores the last selected lifetime.
			if (mode != Mode.DISABLED) editor.put(category.preferenceKey, mode.id);
		} else {
			editor.put(category.preferenceKey, mode.id);

		}
		return editor.commitChecked();
	}

	private static String existingCacheKey(Category category) { return category.preferenceKey + "_old_cache"; }

	public static boolean mayHaveOldCache(Category category) {
		return get(category) == Mode.MEMORY_ONLY
				&& Preferences.PREFERENCES.getBoolean(existingCacheKey(category), false);
	}

	private static void deliverClearResult(Category category, boolean success, Consumer<Boolean> callback) {
		if (success && mayHaveOldCache(category)) {
			success = Preferences.PREFERENCES.edit().remove(existingCacheKey(category)).commitChecked();
		}
		if (callback != null) callback.accept(success);
	}

	/** Entry point for the future settings screen's explicit category-specific clear action. */
	public static void clearExisting(Category category, Consumer<Boolean> callback) {
		if (!ConcurrentUtils.isMain()) throw new IllegalStateException("Start cache clearing on the main thread");
		if (category == Category.TRANSLATIONS) {
			TranslationController.getInstance().clearPersistentCache(success -> deliverClearResult(category, success, callback));
			return;
		}
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			boolean success = false;
			try {
				success = switch (category) {
					case MEDIA_THUMBNAILS -> CacheManager.getInstance().eraseMediaThumbnailsCache();
					case ATTACHMENT_THUMBNAILS -> CacheManager.getInstance().eraseAttachmentThumbnailsCache();
					case HISTORY -> CommonDatabase.getInstance().getHistory().clearHistory(null);
					default -> false;
				};
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (RuntimeException e) {
				android.util.Log.w("DataRetention", "cache_clear_failed " + e.getClass().getSimpleName());
			}
			boolean cleared = success;
			ConcurrentUtils.HANDLER.post(() -> {
				boolean metadataCleared = category != Category.ATTACHMENT_THUMBNAILS
						|| AttachmentGalleryThumbnailCache.clearSavedWarmup();
				deliverClearResult(category, cleared && metadataCleared, callback);
			});
		});
	}

	public static boolean isPolicyKey(Category category, String changedKey) {
		return useExperimentalPolicies() && category.preferenceKey.equals(changedKey)
				|| category == Category.HISTORY && Preferences.KEY_REMEMBER_HISTORY.equals(changedKey);
	}

	// Activity references are weak and accessed only on the main thread.
	private static final WeakHashMap<Activity, Boolean> activities = new WeakHashMap<>();
	private static volatile Set<PagesDatabase.ThreadKey> retentionFavorites = Set.of();
	private static final com.mishiranu.dashchan.content.storage.FavoritesStorage.Observer favoritesObserver =
			(item, action) -> {
				if (action == com.mishiranu.dashchan.content.storage.FavoritesStorage.Action.ADD
						|| action == com.mishiranu.dashchan.content.storage.FavoritesStorage.Action.REMOVE) {
					refreshRetentionFavorites();
					threadCacheChanged();
				}
			};

	private static void refreshRetentionFavorites() {
		HashSet<PagesDatabase.ThreadKey> favorites = new HashSet<>();
		for (var item : com.mishiranu.dashchan.content.storage.FavoritesStorage.getInstance().getThreads(null)) {
			favorites.add(new PagesDatabase.ThreadKey(item.chanName, item.boardName, item.threadNumber));
		}
		retentionFavorites = Set.copyOf(favorites);
	}

	public static boolean isRetentionFavorite(PagesDatabase.ThreadKey thread) {
		return retentionFavorites.contains(thread);
	}
	private static final RetentionExpiry threadExpiry = new RetentionExpiry(DataRetention::expireThreadsAsync);

	public static void threadCacheChanged() {
		if (get(Category.THREADS).hasExpiration()) threadExpiry.schedule(System.currentTimeMillis() + 1000L);
	}

	public static void threadCacheTouched(long time) {
		if (!MainApplication.getInstance().isMainProcess()) return;
		Mode mode = get(Category.THREADS);
		if (mode.hasExpiration()) threadExpiry.schedule(time <= 0L
				? System.currentTimeMillis() : time + mode.lifetimeMillis);
	}

	public static Set<PagesDatabase.ThreadKey> openThreadKeys() {
		HashSet<PagesDatabase.ThreadKey> result = new HashSet<>();
		for (Activity activity : new ArrayList<>(activities.keySet())) {
			if (activity instanceof FragmentHandler handler && !activity.isDestroyed()) {
				for (DrawerForm.Page page : handler.obtainDrawerPages()) {
					if (page.threadNumber != null) {
						result.add(new PagesDatabase.ThreadKey(page.chanName, page.boardName, page.threadNumber));
					}
				}
			}
		}
		return result;
	}

	private static void expireThreadsAsync() {
		if (!get(Category.THREADS).hasExpiration()) return;
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			try {
				Set<PagesDatabase.ThreadKey> openThreads = ConcurrentUtils.mainGet(DataRetention::openThreadKeys);
				threadExpiry.schedule(PagesDatabase.getInstance().expireCachedThreads(openThreads));
			} catch (RuntimeException e) {
				android.util.Log.w("DataRetention", "thread_expiry_failed " + e.getClass().getSimpleName());
			}
		});
	}

	private static final RetentionExpiry diagnosticExpiry = new RetentionExpiry(DataRetention::expireDiagnosticsAsync);
	private static final java.util.concurrent.CopyOnWriteArrayList<Runnable> diagnosticListeners =
			new java.util.concurrent.CopyOnWriteArrayList<>();

	public static void registerDiagnosticListener(Runnable listener) { diagnosticListeners.addIfAbsent(listener); }
	public static void unregisterDiagnosticListener(Runnable listener) { diagnosticListeners.remove(listener); }
	private static void notifyDiagnosticsChanged() {
		ConcurrentUtils.HANDLER.post(() -> { for (Runnable listener : diagnosticListeners) listener.run(); });
	}

	public static void diagnosticsChanged() {
		DiagnosticShareStore.refresh();
		if (get(Category.DIAGNOSTICS).hasExpiration()) {
			diagnosticExpiry.schedule(System.currentTimeMillis() + 1000L);
		}
	}

	public static boolean isDiagnosticReadable(File file) {
		return file != null && file.isFile()
				&& !get(Category.DIAGNOSTICS).isExpired(file.lastModified(), System.currentTimeMillis());
	}

	/** Used by report owners only for completed reports, never a live capture or journal. */
	public static long expireDiagnosticFile(File file) {
		Mode mode = get(Category.DIAGNOSTICS);
		if (!mode.hasExpiration() || file == null || !file.isFile()) return Long.MAX_VALUE;
		long now = System.currentTimeMillis(), modified = file.lastModified();
		if (mode.isExpired(modified, now)) {
			if (!file.delete() && file.exists()) return now + 60_000L;
			return Long.MAX_VALUE;
		}
		return modified + mode.lifetimeMillis;
	}

	private static void expireDiagnosticsAsync() {
		if (!get(Category.DIAGNOSTICS).hasExpiration()) return;
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			try {
				diagnosticExpiry.schedule(com.mishiranu.dashchan.util.AppDiagnostics
						.expireCompletedReports(MainApplication.getInstance()));
				diagnosticExpiry.schedule(com.mishiranu.dashchan.util.CrashReports.expireCompletedReports());
			} catch (RuntimeException e) {
				android.util.Log.w("DataRetention", "diagnostic_expiry_failed " + e.getClass().getSimpleName());
			}
			com.mishiranu.dashchan.util.NetworkActivityDiagnostics.expireCompletedReport(deadline -> {
				diagnosticExpiry.schedule(deadline);
				notifyDiagnosticsChanged();
			});
		});
	}

	/** Installed once on main-process startup, after the common database is available. */
	static void install() {
		refreshRetentionFavorites();
		com.mishiranu.dashchan.content.storage.FavoritesStorage.getInstance().getObservable().register(favoritesObserver);
		Preferences.PREFERENCES.register(key -> {
			if (isPolicyKey(Category.THREADS, key)) {
				threadExpiry.cancel();
				threadCacheChanged();
			} else if (isPolicyKey(Category.DIAGNOSTICS, key)) {
				diagnosticExpiry.cancel();
				diagnosticsChanged();
			} else if (isPolicyKey(Category.HISTORY, key)) {
				CommonDatabase.getInstance().getHistory().retentionChanged();
			} else if (BuildConfig.ENABLE_LOCAL_TRANSLATION && isPolicyKey(Category.TRANSLATIONS, key)) {
				TranslationController.getInstance().refreshCacheRetention();
			}
		});
		CommonDatabase.getInstance().getHistory().expireAsync();
		threadCacheChanged();
		diagnosticsChanged();
		if (BuildConfig.ENABLE_LOCAL_TRANSLATION && get(Category.TRANSLATIONS).hasExpiration()) {
			TranslationController.getInstance().refreshCacheRetention();
		}
		MainApplication.getInstance().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			private int visible;

			@Override public void onActivityStarted(Activity activity) {
				activities.put(activity, true);
				if (visible++ != 0) return;
				threadCacheChanged();
				diagnosticsChanged();
				if (get(Category.MEDIA).hasExpiration()) CacheManager.getInstance().refreshMediaRetention();
				if (get(Category.MEDIA_THUMBNAILS).hasExpiration()
						|| get(Category.ATTACHMENT_THUMBNAILS).hasExpiration()) {
					CacheManager.getInstance().refreshThumbnailRetention();
				}
				CommonDatabase.getInstance().getHistory().expireAsync();
				if (BuildConfig.ENABLE_LOCAL_TRANSLATION && get(Category.TRANSLATIONS).hasExpiration()) {
					TranslationController.getInstance().refreshCacheRetention();
				}
			}

			@Override public void onActivityStopped(Activity activity) { visible--; }
			@Override public void onActivityCreated(Activity activity, Bundle state) {}
			@Override public void onActivityResumed(Activity activity) {}
			@Override public void onActivityPaused(Activity activity) {}
			@Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
			@Override public void onActivityDestroyed(Activity activity) { activities.remove(activity); threadCacheChanged(); }
		});
	}
}

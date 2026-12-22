package com.mishiranu.dashchan.content;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.translation.TranslationController;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailCache;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.util.function.Consumer;

/** Storage policy independently of the cache implementation and settings widgets. */
public final class DataRetention {
	public enum Category {
		MEDIA("media", false),
		MEDIA_THUMBNAILS("media_thumbnails", true),
		ATTACHMENT_THUMBNAILS("attachment_thumbnails", true),
		THREADS("threads", false),
		TRANSLATIONS("translations", true),
		HISTORY("history", true),
		DIAGNOSTICS("diagnostics", false);

		public final String id;
		private final String preferenceKey;
		private final boolean implemented;

		Category(String id, boolean implemented) {
			this.id = id;
			preferenceKey = "data_retention_" + id;
			this.implemented = implemented;
		}

		public boolean supports(Mode mode) {
			if (mode == Mode.DEFAULT) return true;
			if (!implemented) return false;
			return this == HISTORY ? mode != Mode.MEMORY_ONLY : mode != Mode.DISABLED;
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

	private DataRetention() {}

	static Mode resolve(Category category, String id, boolean rememberHistory) {
		if (category == Category.HISTORY && !rememberHistory) return Mode.DISABLED;
		Mode mode = Mode.fromId(id);
		// History's existing enable switch is the only persistent source of its on/off state.
		return mode != Mode.DISABLED && category.supports(mode) ? mode : Mode.DEFAULT;
	}

	public static Mode get(Category category) {
		if (Preferences.PREFERENCES == null) return Mode.DEFAULT;
		return resolve(category, Preferences.PREFERENCES.getString(category.preferenceKey, Mode.DEFAULT.id),
				category != Category.HISTORY || Preferences.isRememberHistory());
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
			if (category == Category.TRANSLATIONS && mode != Mode.DEFAULT) {
				editor.put(Preferences.KEY_PERSISTENT_TRANSLATION_CACHE, mode.usesDisk());
			}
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
					case HISTORY -> {
						CommonDatabase.getInstance().getHistory().clearHistory(null);
						yield true;
					}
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
		return category.preferenceKey.equals(changedKey)
				|| category == Category.HISTORY && Preferences.KEY_REMEMBER_HISTORY.equals(changedKey);
	}

	/** Installed once on main-process startup, after the common database is available. */
	static void install() {
		Preferences.PREFERENCES.register(key -> {
			if (isPolicyKey(Category.HISTORY, key)) {
				CommonDatabase.getInstance().getHistory().retentionChanged();
			} else if (BuildConfig.ENABLE_LOCAL_TRANSLATION && isPolicyKey(Category.TRANSLATIONS, key)) {
				TranslationController.getInstance().refreshCacheRetention();
			}
		});
		CommonDatabase.getInstance().getHistory().expireAsync();
		if (BuildConfig.ENABLE_LOCAL_TRANSLATION && get(Category.TRANSLATIONS).hasExpiration()) {
			TranslationController.getInstance().refreshCacheRetention();
		}
		MainApplication.getInstance().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			private int visible;

			@Override public void onActivityStarted(Activity activity) {
				if (visible++ != 0) return;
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
			@Override public void onActivityDestroyed(Activity activity) {}
		});
	}
}

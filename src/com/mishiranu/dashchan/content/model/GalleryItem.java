package com.mishiranu.dashchan.content.model;

import android.net.Uri;
import chan.content.Chan;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.CachedMediaThumbnailIndex;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.service.DownloadService;
import com.mishiranu.dashchan.util.NavigationUtils;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeMap;

public class GalleryItem {
	private final String fileUriString;
	private final String thumbnailUriString;
	private final String fileNameOverride;

	public final String boardName;
	public final String threadNumber;
	public final PostNumber postNumber;

	public final String originalName;

	public final int width;
	public final int height;
	public final int size;

	private transient Uri fileUri;
	private transient Uri thumbnailUri;
	private AttachmentItem.HiddenImageKey hiddenImageKey;
	private boolean cachedThumbnailLinkAllowed;
	private long cachedThumbnailLinkGeneration = -1;

	GalleryItem withCachedThumbnailLink(boolean enabled) {
		cachedThumbnailLinkAllowed = enabled;
		return this;
	}

	public GalleryItem(Uri fileUri, Uri thumbnailUri, String boardName, String threadNumber, PostNumber postNumber,
			String originalName, int width, int height, int size) {
		this(fileUri, thumbnailUri, null, boardName, threadNumber, postNumber, originalName, width, height, size);
	}

	private GalleryItem(Uri fileUri, Uri thumbnailUri, String fileName, String boardName, String threadNumber,
			PostNumber postNumber, String originalName, int width, int height, int size) {
		fileUriString = fileUri != null ? fileUri.toString() : null;
		thumbnailUriString = thumbnailUri != null ? thumbnailUri.toString() : null;
		fileNameOverride = fileName;
		this.boardName = boardName;
		this.threadNumber = threadNumber;
		this.postNumber = postNumber;
		this.originalName = originalName;
		this.width = width;
		this.height = height;
		this.size = size;
	}

	public static GalleryItem fromRestoreDescriptor(String uri, String thumbnail, String fileName,
			String board, String thread, PostNumber post, String originalName, int width, int height, int size) {
		return new GalleryItem(Uri.parse(uri), thumbnail != null ? Uri.parse(thumbnail) : null,
				fileName, board, thread, post, originalName, width, height, size);
	}

	public GalleryItem(Uri fileUri, String boardName, String threadNumber) {
		this(fileUri, null, boardName, threadNumber);
	}

	public GalleryItem(Uri fileUri, String fileName, String boardName, String threadNumber) {
		fileUriString = null;
		thumbnailUriString = null;
		fileNameOverride = fileName;
		this.boardName = boardName;
		this.threadNumber = threadNumber;
		postNumber = null;
		originalName = null;
		width = 0;
		height = 0;
		size = 0;
		this.fileUri = fileUri;
	}

	public boolean isImage(Chan chan) {
		return chan.locator.isImageExtension(getFileName(chan));
	}

	public boolean isVideo(Chan chan) {
		return chan.locator.isVideoExtension(getFileName(chan));
	}

	public boolean isOpenableVideo(Chan chan) {
		return NavigationUtils.isOpenableVideoPath(getFileName(chan));
	}

	public Uri getFileUri(Chan chan) {
		if (fileUri == null && fileUriString != null) {
			fileUri = chan.locator.convert(Uri.parse(fileUriString));
		}
		return fileUri;
	}

	public Uri getThumbnailUri(Chan chan) {
		if (thumbnailUri == null && thumbnailUriString != null) {
			thumbnailUri = chan.locator.convert(Uri.parse(thumbnailUriString));
		}
		long generation = CachedMediaThumbnailIndex.generation();
		if (cachedThumbnailLinkAllowed && cachedThumbnailLinkGeneration != generation && thumbnailUri != null && hiddenImageKey == null
				&& Preferences.isCachedMediaGalleryEnabled()) {
			CachedMediaThumbnailIndex.remember(chan, getFileUri(chan), thumbnailUri,
					CacheManager.getInstance().getCachedFileKey(thumbnailUri));
			cachedThumbnailLinkGeneration = generation;
		}
		return thumbnailUri;
	}

	public Uri getDisplayImageUri(Chan chan) {
		return isImage(chan) ? getFileUri(chan) : getThumbnailUri(chan);
	}

	public String getFileName(Chan chan) {
		if (fileNameOverride != null) {
			return fileNameOverride;
		}
		Uri fileUri = getFileUri(chan);
		return chan.locator.createAttachmentFileName(fileUri);
	}

	public void downloadStorage(DownloadService.Binder binder, Chan chan, String threadTitle) {
		binder.downloadStorage(getFileUri(chan), getFileName(chan), originalName,
				chan.name, boardName, threadNumber, threadTitle);
	}

	public interface Provider {
		GalleryItem.Set getGallerySet(PostItem postItem);
	}

	public static class Set implements Provider {
		private final boolean navigatePostSupported;
		private final TreeMap<PostNumber, List<GalleryItem>> galleryItems;
		private final java.util.Set<AttachmentItem.HiddenImageKey> revealedImages;

		private String threadTitle;

		public Set(boolean navigatePostSupported) {
			this.navigatePostSupported = navigatePostSupported;
			galleryItems = new TreeMap<>();
			revealedImages = java.util.Collections.emptySet();
		}

		private Set(Set source, java.util.Set<AttachmentItem.HiddenImageKey> revealedImages) {
			navigatePostSupported = source.navigatePostSupported;
			galleryItems = source.galleryItems;
			threadTitle = source.threadTitle;
			this.revealedImages = revealedImages;
		}

		public Set withRevealedImages(java.util.Set<AttachmentItem.HiddenImageKey> revealedImages) {
			return new Set(this, revealedImages);
		}

		private boolean includes(AttachmentItem.HiddenImageKey key) {
			return key == null || revealedImages.contains(key);
		}

		public boolean includes(AttachmentItem item) {
			return item.isShowInGallery() && item.canDownloadToStorage() && includes(item.getHiddenImageKey());
		}

		public void setThreadTitle(String threadTitle) {
			this.threadTitle = threadTitle;
		}

		public String getThreadTitle() {
			return threadTitle;
		}

		public void put(PostNumber postNumber, Collection<AttachmentItem> attachmentItems) {
			if (attachmentItems != null) {
				ArrayList<GalleryItem> galleryItems = new ArrayList<>();
				for (AttachmentItem attachmentItem : attachmentItems) {
					if (attachmentItem.isShowInGallery() && attachmentItem.canDownloadToStorage()) {
						GalleryItem galleryItem = attachmentItem.createGalleryItem();
						galleryItem.hiddenImageKey = attachmentItem.getHiddenImageKey();
						galleryItems.add(galleryItem);
					}
				}
				if (!galleryItems.isEmpty()) {
					this.galleryItems.put(postNumber, galleryItems);
				}
			}
		}

		public void remove(PostNumber postNumber) {
			galleryItems.remove(postNumber);
		}

		public void clear() {
			galleryItems.clear();
		}

		public int findIndex(PostItem postItem) {
			PostNumber number = postItem.getPostNumber();
			return number != null && galleryItems.containsKey(number) ? findIndex(number) : -1;
		}

		public int findIndex(PostNumber postNumber) {
			int index = 0;
			for (TreeMap.Entry<PostNumber, List<GalleryItem>> entry : galleryItems.entrySet()) {
				boolean matchingPost = postNumber.equals(entry.getKey());
				for (GalleryItem value : entry.getValue()) {
					if (includes(value.hiddenImageKey)) {
						if (matchingPost) return index;
						index++;
					}
				}
				if (matchingPost) break;
			}
			return -1;
		}

		public List<GalleryItem> createList() {
			ArrayList<GalleryItem> galleryItems = new ArrayList<>();
			for (List<GalleryItem> list : this.galleryItems.values()) {
				for (GalleryItem item : list) {
					if (includes(item.hiddenImageKey)) galleryItems.add(item);
				}
			}
			return galleryItems;
		}

		public boolean isNavigatePostSupported() {
			return navigatePostSupported;
		}

		@Override
		public Set getGallerySet(PostItem postItem) {
			return this;
		}
	}
}

package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.CachedMedia;
import com.mishiranu.dashchan.content.security.VaultStreams;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.media.compression.CompressionSettings;
import com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.MimeTypes;
import com.mishiranu.dashchan.util.NavigationUtils;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Prepare just the tapped full-resolution item on a worker. Do not import a posting attachment here. */
final class AttachmentGalleryPreview {
	record Source(File file, String hash, String name, String mime, PhotoAttachmentOptions options,
			boolean metadata, int width, int height) {}

	static String accessibleType(Context context, Uri uri) throws IOException {
		if ("file".equals(uri.getScheme())) {
			var media = CachedMedia.describeAttachment(uri);
			if (media == null) throw new IOException("Cached media unavailable");
			Chan chan = Chan.getFallback();
			String mime = AttachmentGalleryMedia.cachedMime(media.getFileName(chan), media.isVideo(chan));
			if (mime == null) throw new IOException("Unsupported cached media type");
			return mime;
		}
		String type = context.getContentResolver().getType(uri);
		try (InputStream input = context.getContentResolver().openInputStream(uri)) {
			if (input == null) throw new IOException("Source unavailable");
			if (type == null || type.startsWith("video/") || "application/octet-stream".equals(type)) {
				byte[] header = new byte[128];
				int size = 0;
				while (size < header.length) {
					int read = input.read(header, size, header.length - size);
					if (read <= 0) break;
					size += read;
				}
				String bytes = new String(header, 0, size, StandardCharsets.ISO_8859_1);
				if (bytes.startsWith("RIFF") && bytes.startsWith("AVI ", 8)) return "video/x-msvideo";
				if (bytes.startsWith("\u001a\u0045\u00df\u00a3")) {
					return bytes.contains("webm") ? "video/webm" : "video/x-matroska";
				}
				if (bytes.startsWith("ftyp", 4) && size >= 12) {
					return switch (bytes.substring(8, 12)) {
						case "qt  " -> "video/quicktime";
						case "avif", "avis" -> "image/avif";
						case "heic", "heix", "hevc", "hevx" -> "image/heic";
						case "mif1", "msf1" -> "image/heif";
						case "M4A ", "M4B " -> "audio/mp4";
						default -> "video/mp4";
					};
				}
			}
		}
		if (type == null || "application/octet-stream".equals(type)) {
			FileHolder holder = FileHolder.obtainForStreaming(uri);
			String inferred = holder != null ? CompressionSettings.videoMime(holder.getName()) : null;
			if (inferred != null) return inferred;
		}
		if (type == null) throw new IOException("Type unavailable");
		return type;
	}

	static Source prepare(Context context, String session, AttachmentGalleryMedia.Item item, Bundle edit) throws IOException {
		String originalMime = accessibleType(context, item.uri());
		String name = edit != null ? edit.getString("name") : item.name();
		String mime = edit != null ? edit.getString("mime") : originalMime;
		String extension = StringUtils.getFileExtension(name);
		if (extension == null || extension.isEmpty()) {
			String guessed = MimeTypes.toExtension(mime);
			if (guessed != null) name = (name == null || name.isEmpty() ? "media" : name) + "." + guessed;
		}
		if (name == null || name.isEmpty()) throw new IOException("No media name");
		if (item.video() && (!PostingAttachmentsController.videoPreviewAllowed(true) ||
				!VideoPlayer.loadLibraries(context).first || !NavigationUtils.isOpenableVideoPath(name))) throw new IOException("No internal video preview");
		String hash;
		if (edit != null) hash = edit.getString("hash");
		else if ("file".equals(item.uri().getScheme())) {
			File cached = CachedMedia.attachmentFile(item.uri());
			if (cached == null) throw new IOException("Cached media unavailable");
			if (VaultStreams.protectedFile(cached) && (item.video() || !Preferences.isImageEditorEnabled())) {
				return new Source(cached, null, name, mime, null, false, item.width(), item.height());
			}
			hash = AttachmentGalleryStage.copy(context, session, VaultStreams.read(cached));
		} else hash = AttachmentGalleryStage.copy(context, session, context.getContentResolver().openInputStream(item.uri()));
		File file = AttachmentGalleryStage.file(context, session, hash);
		if (file == null) throw new IOException("Staged file unavailable");
		PhotoAttachmentOptions options = null;
		boolean metadata = false;
		int width = item.width(), height = item.height();
		if (!item.video()) {
			FileHolder holder = FileHolder.obtain(file);
			width = holder.getImageWidth(); height = holder.getImageHeight();
			if (Preferences.isImageEditorEnabled() && PostingAttachmentsController.isEditableImage(holder, name)) {
				options = AttachmentGalleryStage.options(edit);
				if (edit != null && options == null) throw new IOException("Invalid options");
				if (options == null) {
					GraphicsUtils.Reencoding reencoding = Preferences.isDefaultAttachmentReencoding() && GraphicsUtils.canReencode(holder)
							? new GraphicsUtils.Reencoding(GraphicsUtils.Reencoding.FORMAT_JPEG, 90, 1) : null;
					options = PhotoAttachmentOptions.legacy(Preferences.isDefaultAttachmentUniqueHash(),
							Preferences.isDefaultAttachmentRemoveMetadata(), Preferences.isDefaultAttachmentRemoveFileName(),
							false, reencoding, holder.getImageWidth(), holder.getImageHeight(),
							ExperimentalImageEditorActivity.prefersPng(holder));
				}
				metadata = GraphicsUtils.canRemoveMetadata(holder);
			} else if (!C.IMAGE_EXTENSIONS.contains(StringUtils.getFileExtension(name))) {
				throw new IOException("No internal image preview");
			}
		}
		return new Source(file, hash, name, mime, options, metadata, width, height);
	}

	private AttachmentGalleryPreview() {}
}

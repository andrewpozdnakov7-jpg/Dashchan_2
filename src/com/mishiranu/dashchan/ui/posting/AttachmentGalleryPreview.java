package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import chan.util.StringUtils;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.MimeTypes;
import com.mishiranu.dashchan.util.NavigationUtils;
import java.io.File;
import java.io.IOException;

/** Prepare just the tapped full-resolution item on a worker. Do not import a posting attachment here. */
final class AttachmentGalleryPreview {
	record Source(File file, String hash, String name, String mime, PhotoAttachmentOptions options,
			boolean metadata, int width, int height) {}

	static String accessibleType(Context context, Uri uri) throws IOException {
		String type = context.getContentResolver().getType(uri);
		if (type == null) throw new IOException("Type unavailable");
		// getType alone does not prove the current read grant is still present.
		try (android.content.res.AssetFileDescriptor fd = context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
			if (fd == null) throw new IOException("Source unavailable");
		}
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
		String hash = edit != null ? edit.getString("hash") : AttachmentGalleryStage.copy(context, session,
				context.getContentResolver().openInputStream(item.uri()));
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
							holder.getImageType() == FileHolder.ImageType.IMAGE_PNG);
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

package com.mishiranu.dashchan.ui.posting;

import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import chan.content.ApiException;
import chan.content.ChanPerformer.SendPostData.Attachment;
import com.mishiranu.dashchan.chan.fourchan.FourchanChanConfiguration;
import com.mishiranu.dashchan.chan.fourchan.FourchanChanPerformer;
import com.mishiranu.dashchan.content.storage.DraftsStorage;
import com.mishiranu.dashchan.util.GraphicsUtils;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Single ordered payload. Only the worker touches Attachment (lazy image encoding). */
final class PreparedReplyFiles {
	final ArrayList<String> hashes = new ArrayList<>();
	final ArrayList<String> paths = new ArrayList<>();
	final ArrayList<String> names = new ArrayList<>();
	final ArrayList<String> mimes = new ArrayList<>();
	final long[] sizes;

	PreparedReplyFiles(int count) {
		sizes = new long[count];
	}

	void prepare(DraftsStorage storage, PostingAttachmentsController.SendAttachments selection,
			FourchanChanConfiguration fourchan, String board) throws IOException, ApiException {
		for (int i = 0; i < sizes.length; i++) {
			Attachment file = selection.attachments[i];
			if (!file.isReencodingReady() || file.getSize() <= 0) throw new IOException();
			if (fourchan != null) FourchanChanPerformer.validateReplyAttachment(fourchan, board, file);
			boolean strip = file.optionRemoveMetadata && GraphicsUtils.canRemoveMetadata(file.fileHolder);
			// A damaged JPEG/PNG can still have an image extension but no decodable header.
			if (file.optionRemoveMetadata && !strip && file.reencoding == null
					&& ("image/jpeg".equals(file.getMimeType()) || "image/png".equals(file.getMimeType()))) {
				throw new IOException();
			}
			boolean transform = strip || file.reencoding != null || file.optionUniqueHash;
			String hash = transform ? storage.storePreparedAttachment(file) : selection.hashes.get(i);
			if (hash == null) throw new IOException();
			hashes.add(hash);
			File output = storage.getAttachmentDraftFile(hash);
			if (output == null || output.length() != file.getSize()) throw new IOException();
			if (strip || file.reencoding != null) {
				ReplyImageCheck.verify(output, file.optionUniqueHash);
			}
			String name = file.getFileName();
			String mime = file.getMimeType();
			if (name == null || name.isEmpty() || mime == null || mime.isEmpty()) throw new IOException();
			paths.add(output.getAbsolutePath());
			names.add(name);
			mimes.add(mime);
			sizes[i] = output.length();
		}
	}

	// The ViewModel survives configuration changes. Pending media and other drafts are
	// independent owners, checked by DraftsStorage when the last dialog is dismissed.
	static void retain(Fragment dialog, List<String> paths) {
		if (paths == null || paths.isEmpty()) return;
		Lease lease = new ViewModelProvider(dialog).get(Lease.class);
		if (!lease.hashes.isEmpty()) return;
		for (String path : paths) lease.hashes.add(new File(path).getName());
		DraftsStorage.getInstance().retainAttachmentDrafts(lease.hashes);
	}

	/**
	 * The caller retains the prepared hashes until the dialog is created. Take over that hold
	 * once, then let the dialog's ViewModel release it when the dialog really goes away.
	 */
	static void handoff(Fragment dialog, List<String> paths, boolean releaseCallerHold) {
		if (paths == null || paths.isEmpty()) return;
		retain(dialog, paths);
		if (!releaseCallerHold) return;
		ArrayList<String> hashes = new ArrayList<>();
		for (String path : paths) hashes.add(new File(path).getName());
		DraftsStorage.getInstance().releaseAttachmentDrafts(hashes);
	}

	public static final class Lease extends ViewModel {
		private final ArrayList<String> hashes = new ArrayList<>();

		public Lease() {}

		@Override
		protected void onCleared() {
			DraftsStorage.getInstance().releaseAttachmentDrafts(hashes);
		}
	}
}

package com.mishiranu.dashchan.ui.posting;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Pair;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.widget.TextViewCompat;
import androidx.lifecycle.ViewModelProvider;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanPerformer;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.media.compression.VideoCompressionJob;
import com.mishiranu.dashchan.media.compression.VideoCompressionService;
import com.mishiranu.dashchan.media.compression.CompressionSettings;
import com.mishiranu.dashchan.content.security.ProfileGeneration;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.HiddenThreadMedia;
import com.mishiranu.dashchan.content.HiddenThreadSettings;
import com.mishiranu.dashchan.ui.HiddenThreadUi;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.CachedMedia;
import com.mishiranu.dashchan.content.async.ExecutorTask;
import com.mishiranu.dashchan.content.async.TaskViewModel;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.content.storage.DraftsStorage;
import com.mishiranu.dashchan.graphics.RoundedCornersDrawable;
import com.mishiranu.dashchan.graphics.TransparentTileDrawable;
import com.mishiranu.dashchan.media.JpegData;
import com.mishiranu.dashchan.media.PngData;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.ui.posting.dialog.AttachmentOptionsDialog;
import com.mishiranu.dashchan.ui.posting.dialog.AttachmentRatingDialog;
import com.mishiranu.dashchan.ui.posting.dialog.AttachmentWarningDialog;
import com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions;
import com.mishiranu.dashchan.ui.posting.photo.PhotoEditorContract;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.ui.posting.photo.PhotoFileOptionsSheet;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.PostingAttachmentSummaryView;
import com.mishiranu.dashchan.widget.UriPasteEditText;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Attachment state owner with a view-lifetime UI adapter. detachView releases all attachment
 * Views, thumbnail tasks and Host references; retained import work belongs to the ViewModel.
 * No send/captcha orchestration.
 */
public final class PostingAttachmentsController {
	interface Host {
		Context requireContext();
		androidx.fragment.app.FragmentManager getChildFragmentManager();
		androidx.fragment.app.FragmentManager getParentFragmentManager();
		void requestStorage();
		void invalidateOptionsMenu();
		void resizeCommentAfterAttachmentChange();
		void saveDraftAfterAttachmentChange();
		void updateSendButtonState();
		void launchAttachmentPicker(Intent intent);
		void launchImageEditor(Intent intent);
		void onAttachmentDiagnostic(String event);
	}

	private Host host;
	private boolean openingAttachmentDialog, openingPhotoEditor;
	private final Runnable clearAttachmentDialogOpening = () -> openingAttachmentDialog = false;
	private LinearLayout attachmentContainer;
	private ScrollView scrollView;
	private Button sendButton;
	private int attachmentColumnCount;
	private PostingAttachmentsAppearance attachmentAppearance;
	private ChanConfiguration.Posting postingConfiguration;
	private List<Pair<String, String>> attachmentRatingItems;
	private final ArrayList<AttachmentHolder> attachments = new ArrayList<>();
	private static final Executor VIDEO_THUMBNAIL_EXECUTOR = ConcurrentUtils
			.newSingleThreadPool(3000, "PostingThumbnail", null);
	private final HashMap<AttachmentHolder, VideoThumbnailTask> videoThumbnailTasks = new HashMap<>();
	private AttachmentHolder draggedAttachment;
	private AttachmentHolder attachmentDragTarget;
	private boolean attachmentImportInProgress;
	private AttachmentImportViewModel attachmentImportViewModel;
	private Runnable processingNotice;
	private PostingCompressionModel compressionModel;
	private androidx.fragment.app.Fragment compressionOwner;
	private TextView compressionStatus;
	private PostingAttachmentSummaryView attachmentSummary;
	private PostingLimitsModel limitsModel;
	private boolean hiddenThreadWriteInProgress;
	private final java.util.IdentityHashMap<AttachmentHolder, VideoConversionBadge> conversionBadges = new java.util.IdentityHashMap<>();
	private android.app.AlertDialog compressionDialog;
	private String compressionChan, compressionBoard;
	private boolean compressionRendering;
	private boolean compressionWasBusy;
	private String boundConversionState = "";
	private final Runnable compressionRefresh = this::scheduleCompression;
	private final java.util.function.Function<String, FileHolder> attachmentFileResolver;

	public PostingAttachmentsController() {
		this(hash -> DraftsStorage.getInstance().getAttachmentDraftFileHolder(hash));
	}

	// Allows controller contracts to supply files without changing the app's draft storage.
	PostingAttachmentsController(java.util.function.Function<String, FileHolder> attachmentFileResolver) {
		this.attachmentFileResolver = attachmentFileResolver;
	}

	public void attachView(Host host, LinearLayout container, ScrollView scrollView, Button sendButton,
			int columnCount) {
		if (this.host != null) throw new IllegalStateException("Attachment view already attached");
		this.host = host;
		attachmentContainer = container;
		this.scrollView = scrollView;
		this.sendButton = sendButton;
		attachmentColumnCount = columnCount;
		attachmentSummary = container.getRootView().findViewById(R.id.posting_attachment_summary);
		if (attachmentSummary != null) ViewUtils.setTextSizeScaled(attachmentSummary, 12);
		compressionStatus = container.getRootView().findViewById(R.id.compression_status);
		if (compressionStatus != null) ThemeEngine.applyStyle(compressionStatus);
		attachments.clear();
		attachmentAppearance = PostingAttachmentsAppearance.create(container, scrollView, new PostingAttachmentsAppearance.Host() {
			@Override public List<AttachmentHolder> attachments() { return attachments; }
			@Override public void move(AttachmentHolder holder, int index) { moveAttachment(holder, index); }
			@Override public void rebuild() { invalidateAttachments(true); }
		});
		container.setOnDragListener(attachmentContainerDragListener);
	}

	public void detachView() {
		if (attachmentContainer != null) attachmentContainer.removeCallbacks(clearAttachmentDialogOpening);
		openingAttachmentDialog = false;
		for (VideoConversionBadge badge : conversionBadges.values()) badge.release();
		conversionBadges.clear();
		boundConversionState = "";
		if (attachmentContainer != null) attachmentContainer.removeCallbacks(compressionRefresh);
		if (compressionDialog != null) compressionDialog.dismiss();
		compressionDialog = null; compressionStatus = null; compressionOwner = null; compressionModel = null;
		attachmentSummary = null; limitsModel = null;
		clearAttachmentDragState();
		if (attachmentAppearance != null) { attachmentAppearance.close(); attachmentAppearance = null; }
		for (VideoThumbnailTask task : videoThumbnailTasks.values()) task.cancel();
		videoThumbnailTasks.clear();
		if (sendButton != null && processingNotice != null) sendButton.removeCallbacks(processingNotice);
		processingNotice = null;
		if (attachmentContainer != null) attachmentContainer.setOnDragListener(null);
		attachmentContainer = null;
		scrollView = null;
		sendButton = null;
		attachmentImportViewModel = null;
		attachments.clear();
		host = null;
		// Import work remains owned by the Fragment's retained ViewModel, not this view.
	}

	public void bindImportState(androidx.fragment.app.Fragment owner) {
		attachmentImportViewModel = new ViewModelProvider(owner).get(AttachmentImportViewModel.class);
		setAttachmentImportInProgress(attachmentImportViewModel.hasTaskOrValue());
		attachmentImportViewModel.observe(owner.getViewLifecycleOwner(), this::onAttachmentImportComplete);
		owner.getChildFragmentManager().setFragmentResultListener(AttachmentGalleryFragment.RESULT,
				owner.getViewLifecycleOwner(), (key, result) -> {
					if (result.containsKey(AttachmentGalleryFragment.OPEN_EXISTING)) {
						openExistingGalleryItem(result.getString(AttachmentGalleryFragment.OPEN_EXISTING),
								AttachmentGalleryFragment.find(owner.getChildFragmentManager()),
								result.getString(AttachmentGalleryFragment.OPEN_EXISTING_SOURCE));
					} else if (result.containsKey(AttachmentGalleryExternal.URIS)) {
						ArrayList<String> files = result.getStringArrayList(AttachmentGalleryExternal.URIS);
						if (files != null) importGallerySelection(files, result, true);
					} else if (result.getBoolean(AttachmentGalleryFragment.FILES)) {
						openFilePicker();
					} else if (result.getBoolean(AttachmentGalleryFragment.SYSTEM_PHOTOS)) {
						openSystemPhotoPicker();
					} else {
						ArrayList<String> selection = result.getStringArrayList(AttachmentGalleryFragment.SELECTION);
						if (selection != null) importGallerySelection(selection, result, false);
					}
				});
	}

	public boolean isImportInProgress() {
		return attachmentImportInProgress || isCompressionInProgress() || hiddenThreadWriteInProgress;
	}

	public boolean isAttachmentImportInProgress() {
		return attachmentImportInProgress;
	}

	public void resumeCompression() {
		if (limitsModel != null && postingConfiguration != null && postingConfiguration.attachmentCount > 0) {
			limitsModel.load(Chan.get(compressionChan), compressionBoard);
		}
		scheduleCompression();
		updateAttachmentSummary();
	}
	public boolean isCompressionInProgress() {
		return compressionModel != null && compressionModel.job != null && compressionModel.job.busy();
	}
	public void bindCompression(androidx.fragment.app.Fragment owner, String chan, String board) {
		compressionOwner = owner; compressionChan = chan; compressionBoard = board;
		compressionModel = new ViewModelProvider(owner).get(PostingCompressionModel.class);
		if (compressionModel.job == null) {
			for (AttachmentHolder holder : attachments) {
				if (holder.forceVideoConversion) compressionModel.forcedVideos.add(holder.hash);
			}
			restoreCompressionDraft();
		}
		compressionModel.state.observe(owner.getViewLifecycleOwner(), job -> renderCompression());
		limitsModel = new ViewModelProvider(owner).get(PostingLimitsModel.class);
		limitsModel.totalBytes.observe(owner.getViewLifecycleOwner(), bytes -> updateAttachmentSummary());
		if (postingConfiguration != null && postingConfiguration.attachmentCount > 0) {
			limitsModel.load(Chan.get(chan), board);
		}
		scheduleCompression();
	}
	private String compressionSignature() {
		StringBuilder signature = new StringBuilder(compressionChan).append('/').append(compressionBoard)
				.append(':').append(CompressionSettings.signature());
		for (AttachmentHolder holder : attachments) {
			signature.append('\n').append(holder.hash).append(':').append(holder.name);
			if (holder.videoOutputFormat != null) signature.append(':').append(holder.videoOutputFormat);
		}
		if (compressionModel != null) signature.append("\nforced:").append(new java.util.TreeSet<>(compressionModel.forcedVideos));
		return signature.toString();
	}
	private boolean acceptsConvertedVideo() {
		if (postingConfiguration == null) return false;
		if (!"fourchan".equals(compressionChan) && !"soyjak".equals(compressionChan)) return true;
		Collection<String> types = postingConfiguration.attachmentMimeTypes;
		return types.contains("video/mp4") || types.contains("video/webm")
				|| types.contains("video/*") || types.contains("*/*");
	}

	/** Restore the whole accepted transaction; never mix stale results with a changed attachment set. */
	private boolean restoreCompressionDraft() {
		if (!CompressionSettings.enabled() || !acceptsConvertedVideo()) return false;
		String signature = compressionSignature();
		ArrayList<VideoCompressionJob.Source> sources = new ArrayList<>();
		java.util.Map<String, VideoCompressionJob.Result> results = new java.util.LinkedHashMap<>();
		try {
			long profile = ProfileGeneration.current(requireContext());
			if (!ProfileGeneration.canWrite(requireContext(), profile)) return false;
			for (AttachmentHolder holder : attachments) {
				File original = DraftsStorage.getInstance().getAttachmentDraftFile(holder.hash);
				if (original == null) return false;
				sources.add(compressionSource(holder, original));
				com.mishiranu.dashchan.content.storage.AttachmentConversion saved = holder.conversionDraft;
				if (saved != null) {
					File output = DraftsStorage.getInstance().getAttachmentDraftFile(saved.hash);
					if (!saved.matches(signature, profile, output) || original.length() != saved.before) return false;
					if (!CompressionSettings.allowsVideo(postingConfiguration.attachmentMimeTypes,
							CompressionSettings.videoMime(saved.name))) return false;
					results.put(holder.attachmentId, new VideoCompressionJob.Result(saved.hash, saved.name,
							saved.codec, saved.before, saved.after));
				} else if (holder.videoOutputFormat != null || compressionModel.forcedVideos.contains(holder.hash)) {
					// An interrupted/missing manual result must be converted again, not silently sent as original.
					return false;
				}
			}
			if (results.isEmpty()) return false;
			VideoCompressionJob restored = VideoCompressionJob.restoreCompleted(requireContext(), sources, profile,
					compressionChan, compressionBoard, new java.util.HashSet<>(compressionModel.forcedVideos), results);
			compressionModel.restore(restored, signature);
			return true;
		} catch (java.io.IOException e) {
			com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("compression restore_skipped reason=profile_unavailable");
			return false;
		}
	}
	public boolean canConvertVideoAttachment(int index) {
		AttachmentHolder holder = getAttachmentHolder(index);
		return acceptsConvertedVideo() && CompressionSettings.enabled() && compressionModel != null
				&& !isImportInProgress() && !isCompressionInProgress() && holder != null && videoMime(holder) != null
				&& CompressionSettings.preferredFormat(postingConfiguration.attachmentMimeTypes) != null;
	}

	private static String videoMime(AttachmentHolder holder) {
		return holder.videoSourceMime != null ? holder.videoSourceMime : CompressionSettings.videoMime(holder.name);
	}

	private VideoCompressionJob.Source compressionSource(AttachmentHolder holder, File file) {
		Collection<String> allowed = postingConfiguration.attachmentMimeTypes;
		String mime = videoMime(holder);
		var output = holder.videoOutputFormat != null ? CompressionSettings.Format.parse(holder.videoOutputFormat)
				: CompressionSettings.preferredFormat(allowed);
		if (output != null && !output.allowed(allowed)) output = null;
		return new VideoCompressionJob.Source(holder.attachmentId, holder.hash, holder.name, file, mime, output,
				holder.videoOutputFormat != null, mime != null && !CompressionSettings.allowsVideo(allowed, mime));
	}
	public VideoSizeSummary getVideoSizeSummary(int index, String hash, String name) {
		AttachmentHolder holder = getAttachmentHolder(index);
		if (host == null || holder == null || !AttachmentResultGuard.matches(hash, name, holder.hash, holder.name)) return null;
		FileHolder original = resolveAttachmentFile(holder.hash);
		long current = original != null ? original.getSize() : -1;
		VideoCompressionJob.Result result = compressed(holder);
		if (result != null && compressionModel.job.current()) {
			FileHolder output = resolveAttachmentFile(result.hash);
			if (output != null && output.getSize() == result.after) {
				boolean converted = !result.hash.equals(holder.hash);
				return new VideoSizeSummary(result.after, result.before, result.after, converted,
						false, canConvertVideoAttachment(index), result.hash, result.name);
			}
		}
		return new VideoSizeSummary(current, -1, -1, false, isCompressionInProgress(), canConvertVideoAttachment(index));
	}
	public Runnable observeVideoConversion(androidx.lifecycle.LifecycleOwner owner, Runnable changed) {
		PostingCompressionModel model = compressionModel;
		if (model == null) return () -> {};
		androidx.lifecycle.Observer<VideoCompressionJob> observer = job -> changed.run();
		model.state.observe(owner, observer);
		return () -> model.state.removeObserver(observer);
	}
	public boolean hasVideoConversionDetails(int index) {
		AttachmentHolder holder = getAttachmentHolder(index);
		if (holder == null || compressionModel == null || compressionModel.job == null || !CompressionSettings.enabled()) return false;
		for (VideoCompressionJob.Source source : compressionModel.job.sources) {
			if (source.id.equals(holder.attachmentId) && source.inputMime != null) return true;
		}
		return false;
	}
	public void showVideoConversionDetails(int index, String hash) {
		AttachmentHolder holder = getAttachmentHolder(index);
		if (holder != null && hash.equals(holder.hash) && hasVideoConversionDetails(index)) showCompressionActions();
	}
	public int[] getVideoConversionPosition(int index) {
		AttachmentHolder holder = getAttachmentHolder(index);
		if (holder != null && compressionModel != null && compressionModel.job != null && compressionModel.job.busy()) {
			VideoCompressionJob job = compressionModel.job;
			int position = job.queue.indexOf(conversionSource(job, holder));
			if (position >= 0) return new int[] {position + 1, job.queue.size()};
		}
		return new int[] {0, 0};
	}
	private VideoCompressionJob.Source conversionSource(VideoCompressionJob job, AttachmentHolder holder) {
		for (VideoCompressionJob.Source source : job.sources) {
			if (TextUtils.equals(source.id, holder.attachmentId)) return source;
		}
		return null;
	}
	public void convertVideoAttachment(int index, String sourceHash, String sourceName) {
		convertVideoAttachment(index, sourceHash, sourceName,
				CompressionSettings.preferredFormat(postingConfiguration.attachmentMimeTypes));
	}

	public void convertVideoAttachment(int index, String sourceHash, String sourceName, CompressionSettings.Format format) {
		AttachmentHolder holder = getAttachmentHolder(index);
		if (format == null || !format.allowed(postingConfiguration.attachmentMimeTypes)
				|| !canConvertVideoAttachment(index) || !AttachmentResultGuard.matches(sourceHash, sourceName,
				holder != null ? holder.hash : null, holder != null ? holder.name : null)) {
			ClickableToast.show(R.string.compression_attachment_changed); return;
		}
		holder.videoOutputFormat = format.extension;
		compressionModel.signature = null;
		attachmentsChanged();
		scheduleCompression();
	}
	private void attachmentsChanged() {
		if (host != null && attachmentContainer != null && attachmentContainer.isAttachedToWindow()) {
			AttachmentGalleryFragment open = AttachmentGalleryFragment.find(host.getChildFragmentManager());
			if (open != null) open.draftChanged(existingGalleryItems());
		}
		updateAttachmentSummary();
		pruneConversionBadges();
		host.saveDraftAfterAttachmentChange();
		if (attachmentContainer != null) { attachmentContainer.removeCallbacks(compressionRefresh); attachmentContainer.post(compressionRefresh); }
	}
	private void scheduleCompression() {
		if (host == null || compressionModel == null || attachmentImportInProgress) return;
		if (!CompressionSettings.enabled() || !acceptsConvertedVideo()) {
			compressionModel.forcedVideos.clear();
			compressionModel.clear(); if (compressionStatus != null) compressionStatus.setVisibility(View.GONE); return;
		}
		java.util.Set<String> current = new java.util.HashSet<>();
		for (AttachmentHolder holder : attachments) current.add(holder.hash);
		compressionModel.forcedVideos.retainAll(current);
		String signature = compressionSignature();
		if (signature.equals(compressionModel.signature)) { renderCompression(); return; }
		ArrayList<VideoCompressionJob.Source> sources = new ArrayList<>();
		boolean hasVideo = false;
		for (AttachmentHolder holder : attachments) {
			File file = DraftsStorage.getInstance().getAttachmentDraftFile(holder.hash);
			if (file != null) {
				VideoCompressionJob.Source source = compressionSource(holder, file);
				if (source.awaitingConversion && !source.manuallySelected && !compressionModel.forcedVideos.contains(holder.hash)) {
					continue;
				}
				sources.add(source);
				hasVideo |= source.inputMime != null;
			}
		}
		if (!hasVideo) { compressionModel.clear(); if (compressionStatus != null) compressionStatus.setVisibility(View.GONE); return; }
		try {
			long profile = ProfileGeneration.current(requireContext());
			compressionModel.replace(new VideoCompressionJob(requireContext(), sources, profile,
					compressionChan, compressionBoard, new java.util.HashSet<>(compressionModel.forcedVideos)), signature);
		} catch (java.io.IOException e) { ClickableToast.show(R.string.compression_start_failed); }
	}
	private VideoCompressionJob.Result compressed(AttachmentHolder holder) {
		if (compressionModel == null || compressionModel.job == null
				|| !acceptsConvertedVideo() || !CompressionSettings.enabled()
				|| !compressionSignature().equals(compressionModel.signature)) return null;
		VideoCompressionJob job = compressionModel.job;
		return job.phase == VideoCompressionJob.Phase.DONE ? job.results.get(holder.attachmentId) : null;
	}
	private void renderCompression() {
		if (host == null || compressionModel == null || compressionStatus == null || compressionRendering) return;
		compressionRendering = true;
		boolean saveDraft = false;
		try {
			VideoCompressionJob job = compressionModel.job;
			String fileState = job != null && job.phase == VideoCompressionJob.Phase.DONE && CompressionSettings.enabled() ? job.id : "";
			if (!fileState.equals(boundConversionState)) {
				boundConversionState = fileState;
				for (AttachmentHolder holder : attachments) bindAttachmentFile(holder, resolveAttachmentFile(holder.hash));
				saveDraft = true;
			}
			renderConversionBadges(job);
			com.mishiranu.dashchan.widget.PostingFormAppearance.setConversionStatus(attachmentContainer,
					job != null && (job.busy() || job.phase == VideoCompressionJob.Phase.ERROR) ? compressionDescription(job) : "");
		} finally {
			compressionRendering = false;
			updateAttachmentSummary();
			boolean busy = isCompressionInProgress();
			if (busy != compressionWasBusy) { compressionWasBusy = busy; host.invalidateOptionsMenu(); }
			host.updateSendButtonState();
		}
		if (saveDraft) host.saveDraftAfterAttachmentChange();
	}
	private void showCompressionActions() {
		if (host == null || compressionModel == null || compressionModel.job == null || compressionDialog != null
				|| compressionOwner == null || !compressionOwner.isResumed()) return;
		VideoCompressionJob job = compressionModel.job;
		MotionDialogBuilder builder = MotionDialogBuilder.standard(requireContext());
		builder.setTitle(R.string.compression_title);
		if (job.busy()) {
			builder.setMessage(compressionDescription(job)).setPositiveButton(android.R.string.cancel, (dialog, which) ->
					restoreOriginals(job))
					.setNegativeButton(android.R.string.ok, null);
		} else {
			StringBuilder details = new StringBuilder(compressionDescription(job));
			for (VideoCompressionJob.Result result : job.results.values()) {
				details.append('\n').append(requireContext().getString(R.string.compression_result,
						StringUtils.formatFileSize(result.before, false), StringUtils.formatFileSize(result.after, false), result.codec));
			}
			builder.setMessage(details).setNegativeButton(android.R.string.ok, null);
			if (!job.results.isEmpty()) builder.setPositiveButton(R.string.slooop_converter_ui_restore_many, (dialog, which) ->
					restoreOriginals(job));
			else builder.setPositiveButton(R.string.compression_restart, (dialog, which) -> { compressionModel.signature = null; scheduleCompression(); });
		}
		compressionDialog = builder.create();
		compressionDialog.setOnDismissListener(dialog -> compressionDialog = null); compressionDialog.show();
	}
	private void restoreOriginals(VideoCompressionJob job) {
		if (compressionModel == null || compressionModel.job != job) return;
		compressionModel.forcedVideos.clear();
		for (AttachmentHolder holder : attachments) {
			holder.forceVideoConversion = false; holder.videoOutputFormat = null; holder.conversionDraft = null;
		}
		compressionModel.signature = compressionSignature();
		VideoCompressionService.cancel(job);
		host.saveDraftAfterAttachmentChange();
	}

	private String compressionDescription(VideoCompressionJob job) {
		if (job.phase == VideoCompressionJob.Phase.ERROR) return getString(job.error);
		if (job.phase == VideoCompressionJob.Phase.CANCELLED) return getString(R.string.compression_cancelled);
		if (job.phase == VideoCompressionJob.Phase.DONE) return getString(job.results.isEmpty()
				? R.string.compression_unchanged : R.string.compression_done);
		if (job.importing || job.itemPercent >= 100) return getString(R.string.slooop_converter_ui_checking_caption);
		if (job.attempt > 1) return getString(R.string.slooop_converter_ui_optimizing_caption);
		if (job.phase == VideoCompressionJob.Phase.RUNNING && job.itemPercent >= 0) {
			return job.queue.size() > 1 ? requireContext().getString(R.string.slooop_converter_ui_compressing_position_caption,
					job.index + 1, job.queue.size(), job.itemPercent) : requireContext().getString(
					R.string.slooop_converter_ui_compressing_caption, job.itemPercent);
		}
		return getString(R.string.slooop_converter_ui_preparing_caption);
	}
	private void pruneConversionBadges() {
		java.util.Iterator<java.util.Map.Entry<AttachmentHolder, VideoConversionBadge>> iterator = conversionBadges.entrySet().iterator();
		while (iterator.hasNext()) {
			java.util.Map.Entry<AttachmentHolder, VideoConversionBadge> entry = iterator.next();
			if (!attachments.contains(entry.getKey())) {
				entry.getValue().release(); ViewUtils.removeFromParent(entry.getValue()); iterator.remove();
			}
		}
	}
	private void renderConversionBadges(VideoCompressionJob job) {
		pruneConversionBadges();
		long now = android.os.SystemClock.uptimeMillis();
		for (AttachmentHolder holder : attachments) {
			VideoConversionBadge.Stage stage = VideoConversionBadge.Stage.NONE;
			int position = -1, count = job != null ? job.queue.size() : 0;
			long accepted = 0;
			boolean sourceVideo = false;
			if (job != null && CompressionSettings.enabled()) {
				VideoCompressionJob.Source source = conversionSource(job, holder);
				sourceVideo = source != null && source.inputMime != null;
				position = job.queue.indexOf(source);
				VideoCompressionJob.Result result = job.results.get(holder.attachmentId);
				boolean sourceAccepted = result != null && position >= 0 && position < job.index;
				Long at = compressionModel.acceptedAt.get(position + ":" + holder.attachmentId);
				if (sourceVideo && job.phase == VideoCompressionJob.Phase.PREPARING) stage = VideoConversionBadge.Stage.PREPARING;
				else if (sourceVideo && job.phase == VideoCompressionJob.Phase.ERROR
						&& (position == job.index || job.queue.isEmpty())) stage = VideoConversionBadge.Stage.ERROR;
				else if (sourceAccepted && (!result.hash.equals(holder.hash) || source != null && job.isManualSource(source)) && at != null && now < at + 610) {
					stage = VideoConversionBadge.Stage.SUCCESS; accepted = at;
				} else if (!sourceAccepted && position >= 0 && job.busy()) {
					if (position != job.index) stage = VideoConversionBadge.Stage.QUEUED;
					else if (job.importing || job.itemPercent >= 100) stage = VideoConversionBadge.Stage.CHECKING;
					else if (job.attempt > 1) stage = VideoConversionBadge.Stage.OPTIMIZING;
					else if (job.phase == VideoCompressionJob.Phase.RUNNING && job.itemPercent >= 0) stage = VideoConversionBadge.Stage.PROGRESS;
					else stage = VideoConversionBadge.Stage.PREPARING;
				}
			}
			VideoConversionBadge badge = conversionBadges.get(holder);
			if (badge == null && stage != VideoConversionBadge.Stage.NONE && holder.imageView.getParent() instanceof FrameLayout) {
				FrameLayout preview = (FrameLayout) holder.imageView.getParent();
				badge = new VideoConversionBadge(requireContext(), VideoConversionSetup.materialContext(requireContext()), preview);
				int inset = Math.round(4 * ResourceUtils.obtainDensity(preview));
				FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
				params.setMarginEnd(inset); params.bottomMargin = inset;
				preview.addView(badge, params); conversionBadges.put(holder, badge);
				badge.setVisibilityChanged(() -> updateVideoMarker(holder));
			}
			if (badge != null) {
				int text;
				switch (stage) {
					case QUEUED: text = R.string.slooop_converter_ui_queued; break;
					case OPTIMIZING: text = R.string.slooop_converter_ui_optimizing_badge; break;
					case CHECKING: text = R.string.slooop_converter_ui_checking_badge; break;
					case ERROR: text = R.string.slooop_converter_ui_error_badge; break;
					default: text = R.string.slooop_converter_ui_preparing_badge; break;
				}
				CharSequence label = stage == VideoConversionBadge.Stage.SUCCESS ? "✓" : stage == VideoConversionBadge.Stage.PROGRESS
						? requireContext().getString(R.string.slooop_converter_ui_percent, job.itemPercent) : getString(text);
				CharSequence description = stage == VideoConversionBadge.Stage.PROGRESS
						? requireContext().getString(R.string.slooop_converter_ui_a11y_progress, position + 1, count, job.itemPercent)
						: stage == VideoConversionBadge.Stage.SUCCESS ? getString(R.string.compression_done) : label;
				badge.bind((job != null ? job.id : "") + ":" + position + ":" + holder.hash, stage, job != null ? job.itemPercent : -1, label, description, accepted);
			}
			updateVideoMarker(holder);
		}
	}

	private void updateVideoMarker(AttachmentHolder holder) {
		VideoConversionBadge badge = conversionBadges.get(holder);
		boolean covered = badge != null && badge.getVisibility() == View.VISIBLE;
		holder.videoMarker.setAlpha(covered ? 0f : 1f);
		if (attachmentAppearance != null) attachmentAppearance.conversionActive(holder, covered);
	}

	public boolean canAttach() {
		return !isImportInProgress() && attachments.size() < postingConfiguration.attachmentCount;
	}

	public PostingAttachmentState getUiState() {
		return new PostingAttachmentState(attachments.size(),
				postingConfiguration != null ? postingConfiguration.attachmentCount : 0, isImportInProgress());
	}

	private Context requireContext() {
		if (host == null) throw new IllegalStateException("Attachment view not attached");
		return host.requireContext();
	}

	private android.content.res.Resources getResources() {
		return requireContext().getResources();
	}

	private String getString(int resId) {
		return requireContext().getString(resId);
	}

	private FileHolder resolveAttachmentFile(String hash) {
		return attachmentFileResolver.apply(hash);
	}

	public void updateConfiguration(ChanConfiguration.Posting posting, boolean attachmentOptions,
			boolean attachmentCount) {
		postingConfiguration = posting;
		if (attachmentOptions || attachmentCount) {
			if (attachmentAppearance != null) attachmentAppearance.cancelMotion();
			if (attachmentOptions) {
				attachmentRatingItems = posting.attachmentRatings.size() > 0 ? posting.attachmentRatings : null;
			}
			// A reduced limit must leave the entire draft visible for an explicit choice.
			invalidateAttachments(attachmentCount);
			if (attachmentCount) {
				host.invalidateOptionsMenu();
			}
		}
		updateAttachmentSummary();
	}

	private void updateAttachmentSummary() {
		if (host == null || attachmentSummary == null || postingConfiguration == null) return;
		boolean visible = !attachments.isEmpty();
		if (visible) {
			int max = postingConfiguration.attachmentCount;
			String count = getResources().getQuantityString(R.plurals.posting_attachment_count,
					max, attachments.size(), max);
			long bytes = 0;
			boolean sizeKnown = true;
			for (AttachmentHolder holder : attachments) {
				VideoCompressionJob.Result converted = compressed(holder);
				long size = converted != null ? converted.after : holder.sourceSize;
				if (size < 0) { sizeKnown = false; break; }
				bytes += size;
			}
			Long limit = limitsModel != null ? limitsModel.totalBytes.getValue() : null;
			String size = null;
			if (sizeKnown) {
				size = StringUtils.formatFileSize(bytes, false);
				if (limit != null && limit > 0) size = requireContext().getString(
						R.string.posting_attachment_size_limit, size, StringUtils.formatFileSize(limit, false));
			}
			attachmentSummary.setSummary(count, size);
		}
		int visibility = visible ? View.VISIBLE : View.GONE;
		if (attachmentSummary.getVisibility() != visibility) {
			attachmentSummary.setVisibility(visibility);
			host.resizeCommentAfterAttachmentChange();
		}
	}

	public ArrayList<DraftsStorage.AttachmentDraft> createAttachmentDrafts() {
		ArrayList<DraftsStorage.AttachmentDraft> attachmentDrafts = null;
		if (attachments.size() > 0) {
			attachmentDrafts = new ArrayList<>(attachments.size());
			for (AttachmentHolder holder : attachments) {
				boolean forced = compressionModel != null ? CompressionSettings.enabled()
						&& compressionModel.forcedVideos.contains(holder.hash) : holder.forceVideoConversion;
				VideoCompressionJob.Result result = compressed(holder);
				com.mishiranu.dashchan.content.storage.AttachmentConversion conversion = !com.mishiranu.dashchan.BuildConfig.ENABLE_VIDEO_COMPRESSION || compressionModel == null
						? holder.conversionDraft : null;
				if (result != null && compressionModel.job.current()) {
					conversion = new com.mishiranu.dashchan.content.storage.AttachmentConversion(result.hash,
							result.name, result.codec, compressionModel.signature, compressionModel.job.profile,
							result.before, result.after);
				}
				attachmentDrafts.add(new DraftsStorage.AttachmentDraft(holder.hash, holder.name, holder.rating,
						holder.optionUniqueHash, holder.optionRemoveMetadata, holder.optionRemoveFileName,
						holder.optionSpoiler, holder.reencoding, forced, conversion,
                        holder.photoOptions != null ? holder.photoOptions.withFlags(holder.optionUniqueHash,holder.optionRemoveMetadata,holder.optionRemoveFileName,holder.optionSpoiler) : null,
                        holder.attachmentId, holder.photoEditorRequest, holder.videoSourceMime, holder.videoOutputFormat,
						holder.hiddenThread));
			}
		}
		return attachmentDrafts;
	}

	public void restoreAttachmentDrafts(ArrayList<DraftsStorage.AttachmentDraft> attachmentDrafts) {
		if (attachmentDrafts != null && !attachmentDrafts.isEmpty()) {
			for (DraftsStorage.AttachmentDraft attachmentDraft : attachmentDrafts) {
				AttachmentHolder holder = addAttachment(attachmentDraft.hash, attachmentDraft.name, attachmentDraft.rating,
						attachmentDraft.optionUniqueHash, attachmentDraft.optionRemoveMetadata,
						attachmentDraft.optionRemoveFileName, attachmentDraft.optionSpoiler,
						attachmentDraft.reencoding, attachmentDraft.attachmentId);
                holder.photoEditorRequest = attachmentDraft.photoEditorRequest;
				holder.hiddenThread = attachmentDraft.hiddenThread;
                holder.photoOptions = attachmentDraft.photoOptions;
                holder.reencoding = attachmentDraft.reencoding;
                holder.forceVideoConversion = attachmentDraft.forceVideoConversion;
				holder.videoSourceMime = attachmentDraft.videoSourceMime;
				holder.videoOutputFormat = attachmentDraft.videoOutputFormat;
				holder.conversionDraft = attachmentDraft.conversion;
				if (holder.videoSourceMime != null && !holder.video) bindAttachmentFile(holder, resolveAttachmentFile(holder.hash));
			}
		}
		updateAttachmentSummary();
	}

	public void addFutureAttachments(ArrayList<DraftsStorage.AttachmentDraft> futureAttachmentDrafts) {
		ArrayList<Pair<String, String>> attachmentsToAdd = new ArrayList<>(futureAttachmentDrafts.size());
		for (DraftsStorage.AttachmentDraft attachmentDraft : futureAttachmentDrafts) {
			attachmentsToAdd.add(new Pair<>(attachmentDraft.hash, attachmentDraft.name));
		}
		handleAttachmentsToAdd(attachmentsToAdd, futureAttachmentDrafts.size());
	}

	static final class SendAttachments {
		final ChanPerformer.SendPostData.Attachment[] attachments;
		final ArrayList<String> hashes;
		SendAttachments(ChanPerformer.SendPostData.Attachment[] attachments, ArrayList<String> hashes) {
			this.attachments = attachments;
			this.hashes = hashes;
		}
	}
	static final class AttachmentSelectionException extends IllegalStateException {
		private static final long serialVersionUID = 1L;
		final int message;
		AttachmentSelectionException(int message) {
			this.message = message;
		}
	}

	static final class CompressionUnavailableException extends IllegalStateException {
		private static final long serialVersionUID = 1L;
		final int videoIndex;
		CompressionUnavailableException() { this(-1); }
		CompressionUnavailableException(int videoIndex) { this.videoIndex = videoIndex; }
	}
	public void handleCompressionUnavailable(CompressionUnavailableException error) {
		if (error.videoIndex >= 0) {
			if (canConvertVideoAttachment(error.videoIndex)) openAttachmentOptions(error.videoIndex);
			else ClickableToast.show(R.string.compression_format_unsupported);
			return;
		}
		if (compressionModel != null && compressionModel.job != null) compressionModel.job.fail(R.string.compression_failed);
		ClickableToast.show(R.string.compression_failed);
	}

	public boolean hasSendAttachments() {
		for (AttachmentHolder holder : attachments) if (resolveAttachmentFile(holder.hash) != null) return true;
		return false;
	}

	// A single snapshot keeps the payload and successful-file hashes in exactly the same order.
	public SendAttachments createSendAttachments() {
		if (hiddenThreadWriteInProgress) throw new AttachmentSelectionException(R.string.hidden_thread_busy);
		if (attachments.size() > postingConfiguration.attachmentCount) {
			throw new AttachmentSelectionException(R.string.posting_selection_over_limit);
		}
		ArrayList<ChanPerformer.SendPostData.Attachment> array = new ArrayList<>();
		ArrayList<String> attachmentHashes = new ArrayList<>();
		for (int i = 0; i < attachments.size(); i++) {
			AttachmentHolder data = attachments.get(i);
			String rating = data.rating;
			if (rating != null && attachmentRatingItems != null) {
				boolean found = false;
				for (Pair<String, String> pair : attachmentRatingItems) {
					if (rating.equals(pair.first)) {
						found = true;
						break;
					}
				}
				if (!found) {
					rating = null;
				}
			} else {
				rating = null;
			}
			if (attachmentRatingItems != null && rating == null) {
				rating = attachmentRatingItems.get(0).first;
			}
			FileHolder fileHolder = resolveAttachmentFile(data.hash);
			if (fileHolder == null) {
				throw new AttachmentSelectionException(R.string.posting_selection_missing);
			}
			if (data.hiddenThread && !AttachmentGalleryMedia.allows(postingConfiguration.attachmentMimeTypes,
					"image/png", false)) throw new AttachmentSelectionException(R.string.hidden_thread_png_unsupported);
			VideoCompressionJob.Result converted = compressed(data);
			String outputMime = converted != null ? CompressionSettings.videoMime(converted.name) : videoMime(data);
			if ((outputMime != null && !CompressionSettings.allowsVideo(postingConfiguration.attachmentMimeTypes, outputMime))
					|| data.videoOutputFormat != null && converted == null) {
				throw new CompressionUnavailableException(i);
			}
			if (converted != null && !compressionModel.job.current()) throw new CompressionUnavailableException();
			if (converted != null) fileHolder = resolveAttachmentFile(converted.hash);
			if (fileHolder == null) throw new CompressionUnavailableException();
			attachmentHashes.add(converted != null ? converted.hash : data.hash);
			array.add(new ChanPerformer.SendPostData.Attachment(fileHolder, converted != null ? converted.name : data.name, rating,
					!data.hiddenThread && data.optionUniqueHash, !data.hiddenThread && data.optionRemoveMetadata,
					data.optionRemoveFileName, postingConfiguration.attachmentSpoiler
					&& data.optionSpoiler, data.hiddenThread ? null
					: data.photoOptions != null ? data.photoOptions.pending(data.hash) : data.reencoding));
		}
		ChanPerformer.SendPostData.Attachment[] attachments = null;
		if (array.size() > 0) {
			attachments = CommonUtils.toArray(array, ChanPerformer.SendPostData.Attachment.class);
		}
		return new SendAttachments(attachments, attachmentHashes);
	}

	public void openPicker() {
		if (isImportInProgress()) {
			ClickableToast.show(R.string.processing_data__ellipsis);
			return;
		}
		if (Preferences.isAttachmentGalleryEnabled()
				&& (AttachmentGalleryMedia.supports(postingConfiguration.attachmentMimeTypes, "image")
				|| AttachmentGalleryMedia.supports(postingConfiguration.attachmentMimeTypes, "video"))) {
			int slots = postingConfiguration.attachmentCount - attachments.size();
			if (slots <= 0) {
				ClickableToast.show(R.string.files_limit_reached);
			} else {
				AttachmentGalleryFragment.show(host.getChildFragmentManager(), slots,
						postingConfiguration.attachmentMimeTypes, postingConfiguration.attachmentSpoiler, existingGalleryItems());
			}
		} else {
			openFilePicker();
		}
	}

	private void openFilePicker() {
		if (Preferences.isOpenConfiguredAttachmentFolderEnabled()) {
			openConfiguredAttachmentFolder();
		} else {
			openSystemAttachmentPicker();
		}
	}

	private void openSystemPhotoPicker() {
		int slots = postingConfiguration.attachmentCount - attachments.size();
		if (slots <= 0) return;
		Context context = requireContext();
		if (!ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
			openSystemAttachmentPicker();
			return;
		}
		boolean images = AttachmentGalleryMedia.supports(postingConfiguration.attachmentMimeTypes, "image");
		boolean videos = AttachmentGalleryMedia.supports(postingConfiguration.attachmentMimeTypes, "video");
		ActivityResultContracts.PickVisualMedia.VisualMediaType type = images && videos
				? ActivityResultContracts.PickVisualMedia.ImageAndVideo.INSTANCE
				: images ? ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE
						: ActivityResultContracts.PickVisualMedia.VideoOnly.INSTANCE;
		PickVisualMediaRequest request = new PickVisualMediaRequest.Builder().setMediaType(type).build();
		int limit = Build.VERSION.SDK_INT >= 33 ? Math.min(slots, MediaStore.getPickImagesMaxLimit()) : slots;
		try {
			Intent intent = limit > 1
					? new ActivityResultContracts.PickMultipleVisualMedia(limit).createIntent(context, request)
					: new ActivityResultContracts.PickVisualMedia().createIntent(context, request);
			attachmentsChanged();
			host.launchAttachmentPicker(intent);
		} catch (ActivityNotFoundException | IllegalArgumentException e) {
			openSystemAttachmentPicker();
		}
	}

	private record GalleryBatch(String session, Bundle edits, Collection<String> allowed, boolean external) {
		boolean accepts(String mime) {
			return external ? AttachmentGalleryExternal.allows(allowed, mime) : allowsGalleryImport(allowed, mime);
		}
	}
	private record GalleryFile(String mime, PhotoAttachmentOptions options, String sourceUri, boolean external) {
		boolean stillAllowed(Collection<String> allowed) {
			return external ? AttachmentGalleryExternal.allows(allowed, mime) : allowsGalleryImport(allowed, mime);
		}
	}

	// Only imports with a known gallery URI can get a checkmark. Never guess by name or hash.
	private Bundle existingGalleryItems() {
		Bundle result = new Bundle();
		if (attachmentImportViewModel == null) return result;
		Bundle origins = attachmentImportViewModel.origins();
		for (AttachmentHolder holder : attachments) {
			String uri = origins.getString(holder.attachmentId);
			if (uri != null) {
				Bundle info = new Bundle();
				info.putString("id", holder.attachmentId);
				if (!holder.video) info.putString("hash", holder.hash);
				result.putBundle(uri, info);
			}
		}
		return result;
	}
	private void openExistingGalleryItem(String id, AttachmentGalleryFragment gallery, String key) {
		if (id == null || host == null || openingPhotoEditor || openingAttachmentDialog) return;
		for (AttachmentHolder holder : attachments) if (id.equals(holder.attachmentId)) {
			if (holder.video) {
				if (videoPreviewAllowed(true)) openVideoPreview(holder, gallery, key);
				else ClickableToast.show(R.string.attachment_gallery_video_off);
			} else {
				FileHolder file = resolveAttachmentFile(holder.hash);
				if (file == null) { ClickableToast.show(R.string.attachment_gallery_preview_unavailable); return; }
				if (Preferences.isImageEditorEnabled() && isEditableImage(file, holder.name)) {
					attachmentEditListener.onClick(holder.editButton);
				} else {
					java.io.File stored = DraftsStorage.getInstance().getAttachmentDraftFile(holder.hash);
					boolean fromGallery = gallery != null && key != null && gallery.isAdded();
					var manager = fromGallery ? gallery.getChildFragmentManager() : host.getChildFragmentManager();
					String tag = GalleryOverlay.class.getName();
					if (stored != null && !manager.isDestroyed() && !manager.isStateSaved()
							&& manager.findFragmentByTag(tag) == null) {
						openingAttachmentDialog = true;
						Uri uri = Uri.fromFile(stored);
						GalleryOverlay overlay = fromGallery ? GalleryOverlay.forAttachmentImage(uri, holder.name, key)
								: new GalleryOverlay(uri, holder.name);
						overlay.show(manager, tag);
						attachmentContainer.post(clearAttachmentDialogOpening);
					}
				}
			}
			return;
		}
		ClickableToast.show(R.string.image_editor_attachment_changed);
	}

	private void importGallerySelection(ArrayList<String> selection, Bundle result, boolean external) {
		Context app = requireContext().getApplicationContext();
		String session = external ? null : result.getString(AttachmentGalleryStage.SESSION);
		Runnable release = () -> AttachmentGalleryStage.close(app, session);
		if (attachmentImportViewModel == null || attachmentImportViewModel.hasTaskOrValue()) {
			release.run();
			ClickableToast.show(R.string.processing_data__ellipsis);
			return;
		}
		int available = Math.max(0, postingConfiguration.attachmentCount - attachments.size());
		Bundle already = existingGalleryItems();
		ArrayList<Uri> uris = new ArrayList<>();
		for (String value : new LinkedHashSet<>(selection)) {
			if (uris.size() >= available) break;
			if (value == null || already.containsKey(value)) continue;
			Uri uri = Uri.parse(value);
			boolean readable = external ? AttachmentGalleryExternal.readable(app, uri)
					: "content".equals(uri.getScheme()) && (MediaStore.AUTHORITY.equals(uri.getAuthority())
					|| DocumentsContract.isTreeUri(uri)) || "file".equals(uri.getScheme())
					&& Preferences.isAttachmentGalleryCachedMediaEnabled();
			if (readable) uris.add(uri);
		}
		if (uris.isEmpty()) {
			release.run();
			ClickableToast.show(available == 0 ? R.string.files_limit_reached : R.string.no_access_to_memory);
			return;
		}
		GalleryBatch batch = new GalleryBatch(session, external ? null : result.getBundle(AttachmentGalleryStage.EDITS),
				new ArrayList<>(postingConfiguration.attachmentMimeTypes), external);
		int requested = external ? Math.max(selection.size(), result.getInt(AttachmentGalleryExternal.COUNT)) : selection.size();
		if (!beginAttachmentImport(uris, requested, release, batch)) {
			release.run();
			ClickableToast.show(R.string.unknown_error);
		}
	}

	private static boolean allowsGalleryType(Collection<String> allowed, String mime) {
		return mime != null && (mime.startsWith("image/") || mime.startsWith("video/"))
				&& AttachmentGalleryMedia.allows(allowed, mime, mime.startsWith("video/"));
	}

	private static boolean allowsGalleryImport(Collection<String> allowed, String mime) {
		return allowsGalleryType(allowed, mime) || mime != null && mime.startsWith("video/")
				&& AttachmentGalleryMedia.canOfferVideoConversion(allowed);
	}

	private static void handleMimeTypeGroup(ArrayList<String> list, Collection<String> mimeTypes, String mimeTypeGroup) {
		String allSubMimeTypes = mimeTypeGroup + "*";
		if (mimeTypes.contains(allSubMimeTypes)) {
			list.add(allSubMimeTypes);
		}
		for (String mimeType : mimeTypes) {
			if (mimeType.startsWith(mimeTypeGroup) && !allSubMimeTypes.equals(mimeType)) {
				list.add(mimeType);
			}
		}
	}

	public static ArrayList<String> buildMimeTypeList(Collection<String> mimeTypes) {
		ArrayList<String> list = new ArrayList<>();
		handleMimeTypeGroup(list, mimeTypes, "image/");
		handleMimeTypeGroup(list, mimeTypes, "video/");
		handleMimeTypeGroup(list, mimeTypes, "audio/");
		for (String mimeType : mimeTypes) {
			if (!list.contains(mimeType)) {
				list.add(mimeType);
			}
		}
		return list;
	}

	public UriPasteEditText.PasteResult onUrisWithAllowedMimeTypePasted(
			List<UriPasteEditText.UriContent> uriContents) {
		if (uriContents == null || uriContents.isEmpty()) {
			return UriPasteEditText.PasteResult.FAILED;
		}
		if (attachmentImportViewModel == null) {
			return UriPasteEditText.PasteResult.FAILED;
		}
		if (attachmentImportViewModel.hasTaskOrValue()) {
			return UriPasteEditText.PasteResult.IMPORT_IN_PROGRESS;
		}
		int availableCount = postingConfiguration.attachmentCount - attachments.size();
		if (availableCount <= 0) {
			return UriPasteEditText.PasteResult.FILES_LIMIT_REACHED;
		}
		int acceptedCount = Math.min(availableCount, uriContents.size());
		ArrayList<UriPasteEditText.UriContent> acceptedUriContents = new ArrayList<>(acceptedCount);
		for (int i = 0; i < uriContents.size(); i++) {
			UriPasteEditText.UriContent uriContent = uriContents.get(i);
			if (i < acceptedCount) {
				acceptedUriContents.add(uriContent);
			} else {
				uriContent.releasePermission();
			}
		}
		int rejectedCount = uriContents.size() - acceptedCount;
		if (rejectedCount > 0) {
			ClickableToast.show(getResources().getQuantityString(R.plurals
					.number_files_havent_been_attached__format, rejectedCount, rejectedCount));
		}
		ArrayList<Uri> uris = new ArrayList<>(acceptedUriContents.size());
		for (UriPasteEditText.UriContent uriContent : acceptedUriContents) uris.add(uriContent.getUri());
		return beginAttachmentImport(uris, uris.size(), () -> {
			for (UriPasteEditText.UriContent uriContent : acceptedUriContents) uriContent.releasePermission();
		}) ? UriPasteEditText.PasteResult.ACCEPTED : UriPasteEditText.PasteResult.FAILED;
	}

	private boolean beginAttachmentImport(List<Uri> uris, int requestedCount, Runnable releasePermissions) {
		return beginAttachmentImport(uris, requestedCount, releasePermissions, null);
	}

	private boolean beginAttachmentImport(List<Uri> uris, int requestedCount, Runnable releasePermissions,
			GalleryBatch gallery) {
		AttachmentImportTask task = new AttachmentImportTask(attachmentImportViewModel, uris,
				requestedCount, releasePermissions, gallery);
		try {
			task.execute(ConcurrentUtils.SEPARATE_EXECUTOR);
		} catch (RuntimeException e) {
			return false;
		}
		attachmentImportViewModel.attach(task);
		setAttachmentImportInProgress(true);
		return true;
	}

	void setAttachmentImportInProgress(boolean inProgress) {
		if (sendButton != null && processingNotice != null) sendButton.removeCallbacks(processingNotice);
		processingNotice = null;
		attachmentImportInProgress = inProgress;
		if (sendButton != null) {
			host.updateSendButtonState();
			if (inProgress) {
				Button currentSendButton = sendButton;
				processingNotice = () -> {
					if (sendButton == currentSendButton && attachmentImportInProgress) {
						ClickableToast.show(R.string.processing_data__ellipsis);
					}
				};
				currentSendButton.postDelayed(processingNotice, 500L);
			}
		}
		host.invalidateOptionsMenu();
	}

	void onAttachmentImportComplete(AttachmentImportResult result) {
		setAttachmentImportInProgress(false);
		if (result == null) {
			ClickableToast.show(R.string.unknown_error);
			return;
		}
		int oldCount = attachments.size();
		int conversionIndex = -1;
		Bundle already = result.gallery != null ? existingGalleryItems() : null;
		for (int i = 0; i < result.attachments.size() && attachments.size() < postingConfiguration.attachmentCount; i++) {
			Pair<String, String> attachment = result.attachments.get(i);
			GalleryFile gallery = result.gallery != null ? result.gallery.get(i) : null;
			if (gallery != null && (already.containsKey(gallery.sourceUri()) || !gallery.stillAllowed(postingConfiguration.attachmentMimeTypes))) continue;
			PhotoAttachmentOptions options = gallery != null ? gallery.options() : null;
			if (options == null) {
				String name = attachment.second;
				if (gallery != null && gallery.mime() != null && gallery.mime().startsWith("video/")
						&& CompressionSettings.videoMime(name) == null) {
					String ext = com.mishiranu.dashchan.util.MimeTypes.toExtension(gallery.mime());
					if (ext != null) name = (StringUtils.isEmpty(name) ? "video" : name) + "." + ext;
				}
				addAttachment(attachment.first, name);
				if (gallery != null && gallery.mime() != null && gallery.mime().startsWith("video/")) {
					AttachmentHolder holder = attachments.get(attachments.size() - 1);
					holder.videoSourceMime = gallery.mime();
					if (!holder.video) bindAttachmentFile(holder, resolveAttachmentFile(holder.hash));
					if (conversionIndex < 0 && !CompressionSettings.allowsVideo(postingConfiguration.attachmentMimeTypes,
							holder.videoSourceMime)) conversionIndex = attachments.size() - 1;
				}
			} else {
				options = options.withFlags(options.uniqueHash, options.removeMetadata, options.removeFileName,
						options.spoiler && postingConfiguration.attachmentSpoiler);
				AttachmentHolder holder = addAttachment(attachment.first, attachment.second, null, options.uniqueHash,
						options.removeMetadata, options.removeFileName, options.spoiler, options.pending(attachment.first), null);
				holder.photoOptions = options;
			}
			if (gallery != null && attachmentImportViewModel != null) {
				String id = attachments.get(attachments.size()-1).attachmentId;
				attachmentImportViewModel.remember(id, gallery.sourceUri(), attachments);
				already.putString(gallery.sourceUri(), id);
			}
		}
		int attachedCount = attachments.size() - oldCount;
		if (attachedCount > 0) {
			attachmentsChanged();
		}
		if (conversionIndex >= 0) openAttachmentOptions(conversionIndex);
		int errorCount = result.requestedCount - attachedCount;
		if (errorCount > 0 && result.unsupportedVideo) {
			ClickableToast.show(CompressionSettings.enabled() ? R.string.compression_format_unsupported
					: R.string.compression_enable_for_format);
		} else if (errorCount > 0) {
			ClickableToast.show(getResources().getQuantityString(R.plurals
					.number_files_havent_been_attached__format, errorCount, errorCount));
		}
	}

	static final class AttachmentImportResult {
		public final ArrayList<Pair<String, String>> attachments;
		public final int requestedCount;

		private final ArrayList<GalleryFile> gallery;
		private final boolean unsupportedVideo;
		public AttachmentImportResult(ArrayList<Pair<String, String>> attachments, int requestedCount) {
			this(attachments, requestedCount, null, false);
		}
		private AttachmentImportResult(ArrayList<Pair<String, String>> attachments, int requestedCount,
				ArrayList<GalleryFile> gallery, boolean unsupportedVideo) {
			this.gallery = gallery;
			this.unsupportedVideo = unsupportedVideo;
			this.attachments = attachments;
			this.requestedCount = requestedCount;
		}
	}

	public static class AttachmentImportViewModel extends TaskViewModel<AttachmentImportTask,
			AttachmentImportResult> {
		private final androidx.lifecycle.SavedStateHandle state;
		public AttachmentImportViewModel(androidx.lifecycle.SavedStateHandle state) { this.state = state; }
		Bundle origins() {
			Bundle b = state.get("attachmentGalleryOrigins"); return b != null ? b : new Bundle();
		}
		void remember(String id, String uri, List<AttachmentHolder> live) {
			Bundle old = origins(), current = new Bundle();
			for (AttachmentHolder h : live) if (old.containsKey(h.attachmentId))
				current.putString(h.attachmentId, old.getString(h.attachmentId));
			current.putString(id, uri); state.set("attachmentGalleryOrigins", current);
		}
	}

	private static class AttachmentImportTask extends ExecutorTask<Void, AttachmentImportResult> {
		private final AttachmentImportViewModel viewModel;
		private final List<Uri> uris;
		private final int requestedCount;
		private final Runnable releasePermissions;

		private final GalleryBatch gallery;

		public AttachmentImportTask(AttachmentImportViewModel viewModel, List<Uri> uris, int requestedCount,
				Runnable releasePermissions, GalleryBatch gallery) {
			this.gallery = gallery;
			this.viewModel = viewModel;
			this.uris = uris;
			this.requestedCount = requestedCount;
			this.releasePermissions = releasePermissions;
		}

		@Override
		protected AttachmentImportResult run() {
			ArrayList<Pair<String, String>> attachments = new ArrayList<>(uris.size());
			ArrayList<GalleryFile> details = gallery != null ? new ArrayList<>() : null;
			boolean unsupportedVideo = false;
			try {
				Uri downloadsTree = null;
				boolean checkedDownloadsTree = false;
				for (Uri uri : uris) {
					if (isCancelled()) {
						return null;
					}
					try {
						String mime = null;
						Bundle edit = null;
						PhotoAttachmentOptions options = null;
						FileHolder fileHolder;
						File cached = null;
						String cachedName = null;
						if (gallery != null) {
							if (gallery.external()) {
								if (!AttachmentGalleryExternal.readable(MainApplication.getInstance(), uri)) continue;
							} else if ("file".equals(uri.getScheme())) {
								if (!Preferences.isAttachmentGalleryCachedMediaEnabled()) continue;
								var description = CachedMedia.describeAttachment(uri);
								cached = CachedMedia.attachmentFile(uri);
								if (description == null || cached == null) continue;
								Chan chan = Chan.getFallback();
								cachedName = description.getFileName(chan);
								mime = AttachmentGalleryMedia.cachedMime(cachedName, description.isVideo(chan));
							} else if (!MediaStore.AUTHORITY.equals(uri.getAuthority())) {
								if (!checkedDownloadsTree) {
									checkedDownloadsTree = true;
									downloadsTree = Preferences.getDownloadUriTree(MainApplication.getInstance());
								}
								if (!AttachmentGalleryMedia.isInDownloadsTree(downloadsTree, uri)) continue;
							}
							if (cached == null) mime = AttachmentGalleryPreview.accessibleType(MainApplication.getInstance(), uri);
							if (!gallery.accepts(mime)) {
								unsupportedVideo |= !gallery.external() && mime != null && mime.startsWith("video/");
								continue;
							}
							if (gallery.edits() != null) edit = gallery.edits().getBundle(uri.toString());
						}
						if (edit == null) fileHolder = cached != null ? FileHolder.obtain(cached) : FileHolder.obtainForStreaming(uri);
						else {
							File file = AttachmentGalleryStage.file(MainApplication.getInstance(), gallery.session(), edit.getString("hash"));
							mime = edit.getString("mime");
							options = AttachmentGalleryStage.options(edit);
							if (file == null || options == null || edit.getString("name") == null ||
									!allowsGalleryType(gallery.allowed(), mime)) continue;
							fileHolder = FileHolder.obtain(file);
						}
						if (fileHolder != null) {
							String hash = DraftsStorage.getInstance().storeAttachmentFile(fileHolder);
							if (hash != null && (edit == null || hash.equals(edit.getString("hash"))) && !isCancelled()) {
								attachments.add(new Pair<>(hash, edit != null ? edit.getString("name")
										: cachedName != null ? cachedName : fileHolder.getName()));
								if (details != null) details.add(new GalleryFile(mime, options, uri.toString(), gallery.external()));
							}
						}
					} catch (IOException | RuntimeException e) {
						// Continue importing the other items from the same receive-content payload.
					}
				}
				return isCancelled() ? null : new AttachmentImportResult(attachments, requestedCount, details, unsupportedVideo);
			} finally {
				releasePermissions.run();
			}
		}

		@Override
		protected void onCancel(AttachmentImportResult result) {
			releasePermissions.run();
		}

		@Override
		protected void onComplete(AttachmentImportResult result) {
			viewModel.handleResult(result != null ? result
					: new AttachmentImportResult(new ArrayList<>(), requestedCount));
		}
	}

	private void openConfiguredAttachmentFolder() {
		Uri treeUri = Preferences.getDownloadUriTree(requireContext());
		if (treeUri == null) {
			host.requestStorage();
			return;
		}
		try {
			Uri initialUri = DocumentsContract.buildDocumentUriUsingTree(treeUri,
					DocumentsContract.getTreeDocumentId(treeUri));
			openSystemAttachmentPicker(Intent.ACTION_OPEN_DOCUMENT, initialUri);
		} catch (RuntimeException e) {
			openSystemAttachmentPicker();
		}
	}

	private void openSystemAttachmentPicker() {
		openSystemAttachmentPicker(Intent.ACTION_GET_CONTENT, null);
	}

	private void openSystemAttachmentPicker(String action, Uri initialUri) {
		// SHOW_ADVANCED is only a hint. Some photo providers still hide folder navigation.
		Intent intent = new Intent(action).addCategory(Intent.CATEGORY_OPENABLE)
				.putExtra("android.content.extra.SHOW_ADVANCED", true);
		if (initialUri != null) {
			intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri);
			intent.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
		}
		ArrayList<String> mimeTypes = buildMimeTypeList(postingConfiguration.attachmentMimeTypes);
		if (mimeTypes.size() >= 2) {
			intent.setType("*/*");
			intent.putExtra(Intent.EXTRA_MIME_TYPES, CommonUtils.toArray(mimeTypes, String.class));
		} else if (mimeTypes.size() == 1) {
			intent.setType(mimeTypes.get(0));
		} else {
			intent.setType("*/*");
		}
		intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
		try {
			attachmentsChanged();
			host.launchAttachmentPicker(intent);
		} catch (ActivityNotFoundException e) {
			if (initialUri != null) {
				openSystemAttachmentPicker();
			} else {
				ClickableToast.show(R.string.unknown_address);
			}
		}
	}

	private AttachmentHolder findEditorAttachment(String id) {
		if (id != null) for (AttachmentHolder holder : attachments) {
			if (id.equals(holder.attachmentId)) return holder;
		}
		return null;
	}

	private void clearEditorRequest(String request) {
		if (request == null) return;
		boolean changed = false;
		for (AttachmentHolder holder : attachments) {
			if (request.equals(holder.photoEditorRequest)) {
				holder.photoEditorRequest = null;
				changed = true;
			}
		}
		if (changed) attachmentsChanged();
	}

	public void handleActivityResult(int requestCode, int resultCode, Intent data) {
		if (requestCode == C.REQUEST_CODE_IMAGE_EDITOR) {
			openingPhotoEditor = false;
			if (host != null && resultCode != Activity.RESULT_OK && data != null)
				clearEditorRequest(data.getStringExtra(PhotoEditorContract.REQUEST));
		}
		if (host == null) return;
		if (resultCode == Activity.RESULT_OK && data != null) {
			switch (requestCode) {
				case C.REQUEST_CODE_ATTACH: {
					if ((data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
						ClickableToast.show(R.string.no_access_to_memory);
						break;
					}
					LinkedHashSet<Uri> uris = new LinkedHashSet<>();
					Uri dataUri = data.getData();
					if (dataUri != null) {
						uris.add(dataUri);
					}
					ClipData clipData = data.getClipData();
					if (clipData != null) {
						for (int i = 0; i < clipData.getItemCount(); i++) {
							ClipData.Item item = clipData.getItemAt(i);
							Uri uri = item.getUri();
							if (uri != null) {
								uris.add(uri);
							}
						}
					}
					ArrayList<Pair<String, String>> attachmentsToAdd = new ArrayList<>();
					for (Uri uri : uris) {
						FileHolder fileHolder = FileHolder.obtain(uri);
						if (fileHolder != null) {
							String hash = DraftsStorage.getInstance().store(fileHolder);
							if (hash != null) {
								attachmentsToAdd.add(new Pair<>(hash, fileHolder.getName()));
							}
						}
					}
					handleAttachmentsToAdd(attachmentsToAdd, uris.size());
					break;
				}
				case C.REQUEST_CODE_IMAGE_EDITOR: {
					String request = data.getStringExtra(PhotoEditorContract.REQUEST);
					ArrayList<Bundle> results = AndroidUtils.getParcelableArrayListExtra(data, DraftEditorPages.RESULTS, Bundle.class);
					if (results == null) {
						results = new ArrayList<>();
						if (data.getExtras() != null) results.add(data.getExtras());
					}
					LinkedHashSet<String> ids = new LinkedHashSet<>();
					ArrayList<Runnable> changes = new ArrayList<>();
					// Resolve by stable identity. One stale or missing member invalidates the entire batch.
					for (Bundle extras : results) {
						if (extras == null || request == null || !request.equals(extras.getString(PhotoEditorContract.REQUEST))) break;
						Intent result = new Intent().replaceExtras(extras);
						String id = result.getStringExtra(PhotoEditorContract.ID);
						String hash = result.getStringExtra(ExperimentalImageEditorActivity.EXTRA_RESULT_HASH);
						String name = result.getStringExtra(ExperimentalImageEditorActivity.EXTRA_RESULT_NAME);
						AttachmentHolder holder = findEditorAttachment(id);
						if (holder == null || !ids.add(id) || !AttachmentResultGuard.matches(
								result.getStringExtra(ExperimentalImageEditorActivity.EXTRA_RESULT_SOURCE_HASH),
								result.getStringExtra(ExperimentalImageEditorActivity.EXTRA_RESULT_SOURCE_NAME), id, request,
								holder.hash, holder.name, holder.attachmentId, holder.photoEditorRequest)) break;
						PhotoAttachmentOptions options = PhotoEditorContract.read(result);
						FileHolder resultFile = hash != null ? resolveAttachmentFile(hash) : null;
						boolean encoded = result.getBooleanExtra(PhotoEditorContract.ENCODED, false);
						if (name == null || resultFile == null || options == null
								|| (encoded ? !options.isApplied(hash) : !holder.hash.equals(hash) || !holder.name.equals(name))) break;
						changes.add(() -> {
							if (compressionModel != null) compressionModel.forcedVideos.remove(holder.hash);
							if (!holder.hash.equals(hash)) holder.hiddenThread = false;
							holder.hash = hash;
							holder.name = name;
							holder.forceVideoConversion = false;
							holder.videoOutputFormat = null;
							holder.conversionDraft = null;
							holder.photoOptions = options;
							holder.optionUniqueHash = options.uniqueHash;
							holder.optionRemoveMetadata = options.removeMetadata;
							holder.optionRemoveFileName = options.removeFileName;
							holder.optionSpoiler = options.spoiler;
							holder.reencoding = options.pending(hash);
							bindAttachmentFile(holder, resultFile);
						});
					}
					if (changes.isEmpty() || changes.size() != results.size()) {
						host.onAttachmentDiagnostic("editor_result_stale");
						ClickableToast.show(R.string.image_editor_attachment_changed);
					} else {
						for (Runnable change : changes) change.run();
					}
					clearEditorRequest(request);
					break;
				}
			}
		}
	}

	private void handleAttachmentsToAdd(ArrayList<Pair<String, String>> attachmentsToAdd, int addedCount) {
		int oldCount = attachments.size();
		for (Pair<String, String> attachmentToAdd : attachmentsToAdd) {
			if (attachments.size() < postingConfiguration.attachmentCount) {
				addAttachment(attachmentToAdd.first, attachmentToAdd.second);
			}
		}
		int newCount = attachments.size() - oldCount;
		if (newCount > 0) {
			attachmentsChanged();
		}
		int errorCount = addedCount - newCount;
		if (errorCount > 0) {
			ClickableToast.show(getResources().getQuantityString(R.plurals
					.number_files_havent_been_attached__format, errorCount, errorCount));
		}
	}

	public AttachmentHolder getAttachmentHolder(int index) {
		return index >= 0 && index < attachments.size() ? attachments.get(index) : null;
	}

	public List<Pair<String, String>> getAttachmentRatingItems() {
		return attachmentRatingItems;
	}

	private final View.OnClickListener attachmentOptionsListener = v -> {
		AttachmentHolder holder = (AttachmentHolder) v.getTag();
		openAttachmentOptions(attachments.indexOf(holder));
	};

	private void openAttachmentOptions(int attachmentIndex) {
		if (host == null || attachmentIndex < 0 || openingAttachmentDialog) return;
		androidx.fragment.app.FragmentManager manager = host.getChildFragmentManager();
		if (manager.isDestroyed() || manager.isStateSaved() || manager.findFragmentByTag(AttachmentOptionsDialog.TAG) != null) return;
		openingAttachmentDialog = true;
		new AttachmentOptionsDialog(attachmentIndex).show(manager, AttachmentOptionsDialog.TAG);
		attachmentContainer.post(clearAttachmentDialogOpening);
	}

	private static String draftPhotoKey(AttachmentHolder holder) {
		return holder.attachmentId + ":" + holder.hash;
	}

	private AttachmentHolder findDraftPhoto(String key) {
		if (key != null && host != null && attachmentContainer != null) {
			for (AttachmentHolder holder : attachments) {
				if (!holder.video && key.equals(draftPhotoKey(holder))) return holder;
			}
		}
		return null;
	}

	ImageView findDraftPhotoThumbnail(String key) {
		AttachmentHolder holder = findDraftPhoto(key);
		if (holder == null || !holder.imageView.isAttachedToWindow()
				|| !(holder.imageView.getDrawable() instanceof BitmapDrawable)
				|| !key.equals(holder.imageView.getTag(R.id.attachment_gallery_binding))) return null;
		return holder.imageView;
	}

	// The classic card draws its action bar over the bottom of the thumbnail.
	int getDraftPhotoThumbnailBottomInset(String key) {
		AttachmentHolder holder = attachmentAppearance == null ? findDraftPhoto(key) : null;
		return holder != null && holder.fileName.getParent().getParent() instanceof View controls
				? controls.getHeight() : 0;
	}

	private static PhotoAttachmentOptions photoOptions(AttachmentHolder holder, FileHolder file) {
		return holder.photoOptions != null ? holder.photoOptions.withFlags(holder.optionUniqueHash,
				holder.optionRemoveMetadata, holder.optionRemoveFileName, holder.optionSpoiler)
				: PhotoAttachmentOptions.legacy(holder.optionUniqueHash, holder.optionRemoveMetadata,
						holder.optionRemoveFileName, holder.optionSpoiler, holder.reencoding,
						file.getImageWidth(), file.getImageHeight(), ExperimentalImageEditorActivity.prefersPng(file));
	}

	boolean canWriteHiddenThread(int index) {
		if (isImportInProgress() || !HiddenThreadSettings.enabled() || postingConfiguration == null
				|| !AttachmentGalleryMedia.allows(postingConfiguration.attachmentMimeTypes, "image/png", false)) {
			return false;
		}
		AttachmentHolder holder = getAttachmentHolder(index);
		if (holder == null || holder.video || holder.hiddenThread || holder.photoEditorRequest != null) return false;
		FileHolder file = resolveAttachmentFile(holder.hash);
		return file != null && HiddenThreadMedia.supports(file);
	}

	void writeHiddenThread(Activity activity, int index, String hash, String name) {
		AttachmentHolder holder = getAttachmentHolder(index);
		if (!canWriteHiddenThread(index) || !HiddenThreadMedia.available(activity)
				|| !holder.hash.equals(hash) || !holder.name.equals(name)) return;
		var fields = HiddenThreadUi.fields(activity);
		var message = HiddenThreadUi.input(fields, R.string.hidden_thread_message, false, true);
		var password = HiddenThreadUi.input(fields, R.string.hidden_thread_password, true, false);
		var recipient = HiddenThreadUi.input(fields, R.string.hidden_thread_recipient, false, false);
		var dialog = HiddenThreadUi.dialog(activity).setTitle(R.string.hidden_thread_write)
				.setMessage(R.string.hidden_thread_write_summary).setView(fields)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(android.R.string.ok, null).create();
		HiddenThreadUi.protect(dialog);
		dialog.setOnShowListener(d -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
				.setOnClickListener(v -> {
					String text = message.getText().toString();
					String secret = password.getText().toString();
					String publicKey = recipient.getText().toString().trim();
					if (StringUtils.isEmptyOrWhitespace(text)) {
						message.setError(activity.getString(R.string.hidden_thread_message_required));
						return;
					}
					if (!secret.isEmpty() && !publicKey.isEmpty()) {
						recipient.setError(activity.getString(R.string.hidden_thread_one_secret));
						return;
					}
					if (!stageHiddenThread(activity, holder, hash, name, text, secret, publicKey)) return;
					message.getText().clear();
					password.getText().clear();
					recipient.getText().clear();
					dialog.dismiss();
				}));
		dialog.show();
	}

	private boolean stageHiddenThread(Activity activity, AttachmentHolder holder, String hash, String name,
			String text, String password, String recipient) {
		File source = DraftsStorage.getInstance().getAttachmentDraftFile(hash);
		FileHolder original = resolveAttachmentFile(hash);
		if (source == null || original == null) {
			ClickableToast.show(R.string.image_editor_attachment_changed);
			return false;
		}
		String id = holder.attachmentId;
		var expectedHost = host;
		long generation = HiddenThreadMedia.generation();
		if (!HiddenThreadMedia.run(() -> {
			String stored = null;
			File temp = null;
			try {
				if (generation == HiddenThreadMedia.generation() && HiddenThreadMedia.available(activity)) {
					temp = File.createTempFile("hidden-thread-", ".png", activity.getCacheDir());
					HiddenThreadMedia.encode(source, original, temp, text, password, recipient);
					if (generation == HiddenThreadMedia.generation() && HiddenThreadMedia.available(activity)) {
						stored = DraftsStorage.getInstance().store(FileHolder.obtain(temp));
					}
				}
			} catch (Exception | OutOfMemoryError e) {
				// Input, provider and disk failures share a user-facing error without logging message data.
			} finally {
				if (temp != null) temp.delete();
			}
			String result = stored;
			ConcurrentUtils.HANDLER.post(() -> {
				hiddenThreadWriteInProgress = false;
				if (host != null) host.invalidateOptionsMenu();
				if (host == null || host != expectedHost || generation != HiddenThreadMedia.generation()
						|| !HiddenThreadMedia.available(activity) || activity.isFinishing() || activity.isDestroyed()) return;
				if (result == null) {
					ClickableToast.show(R.string.hidden_thread_write_error);
					return;
				}
				AttachmentHolder current = findEditorAttachment(id);
				if (current != holder || holder.photoEditorRequest != null
						|| !AttachmentResultGuard.matches(hash, name, holder.hash, holder.name)) {
					ClickableToast.show(R.string.image_editor_attachment_changed);
					return;
				}
				FileHolder resultFile = resolveAttachmentFile(result);
				if (resultFile == null) {
					ClickableToast.show(R.string.hidden_thread_write_error);
					return;
				}
				holder.hash = result;
				int extension = name.lastIndexOf('.');
				holder.name = (extension > 0 ? name.substring(0, extension) : name) + ".png";
				holder.hiddenThread = true;
				holder.photoOptions = null;
				holder.reencoding = null;
				holder.optionUniqueHash = false;
				holder.optionRemoveMetadata = false;
				bindAttachmentFile(holder, resultFile);
				attachmentsChanged();
				host.saveDraftAfterAttachmentChange();
				ClickableToast.show(R.string.hidden_thread_written);
			});
		})) {
			ClickableToast.show(R.string.hidden_thread_busy);
			return false;
		}
		hiddenThreadWriteInProgress = true;
		host.invalidateOptionsMenu();
		return true;
	}

	PhotoFileOptionsSheet createDraftPhotoOptions(Activity activity, String key, Runnable closed) {
		AttachmentHolder holder = findDraftPhoto(key);
		FileHolder file = holder != null ? resolveAttachmentFile(holder.hash) : null;
		if (file == null || postingConfiguration == null || holder.hiddenThread) return null;
		return PhotoFileOptionsSheet.forDraft(activity, photoOptions(holder, file),
				file.getImageWidth(), file.getImageHeight(), GraphicsUtils.canRemoveMetadata(file),
				GraphicsUtils.canReencode(file), postingConfiguration.attachmentSpoiler, options -> {
					if (findDraftPhoto(key) != holder
							|| DraftsStorage.getInstance().getAttachmentDraftFile(holder.hash) == null) return;
					holder.photoOptions = options;
					holder.optionUniqueHash = options.uniqueHash;
					holder.optionRemoveMetadata = options.removeMetadata;
					holder.optionRemoveFileName = options.removeFileName;
					holder.optionSpoiler = options.spoiler;
					holder.reencoding = options.pending(holder.hash);
					host.saveDraftAfterAttachmentChange();
				}, closed);
	}

	private final View.OnClickListener attachmentPhotoListener = v -> {
		if (host == null || openingPhotoEditor || openingAttachmentDialog) return;
		AttachmentHolder holder = (AttachmentHolder) v.getTag();
		if (holder == null || !attachments.contains(holder)) return;
		FileHolder file = !holder.video && !Preferences.isImageEditorEnabled() ? resolveAttachmentFile(holder.hash) : null;
		java.io.File stored = file != null && file.isImage() && file.getImageWidth() > 0 && file.getImageHeight() > 0
				&& Chan.getFallback().locator.isImageExtension(holder.name)
				? DraftsStorage.getInstance().getAttachmentDraftFile(holder.hash) : null;
		if (stored == null || !stored.isFile() || !stored.canRead()) {
			attachmentOptionsListener.onClick(v);
			return;
		}
		var manager = host.getChildFragmentManager();
		String tag = GalleryOverlay.class.getName();
		if (manager.isDestroyed() || manager.isStateSaved() || manager.findFragmentByTag(tag) != null
				|| manager.findFragmentByTag(AttachmentOptionsDialog.TAG) != null) return;
		openingAttachmentDialog = true;
		GalleryOverlay.forDraftPhoto(Uri.fromFile(stored), holder.name, draftPhotoKey(holder)).show(manager, tag);
		attachmentContainer.post(clearAttachmentDialogOpening);
	};

	private final View.OnClickListener attachmentWarningListener = v -> {
		AttachmentHolder holder = (AttachmentHolder) v.getTag();
		int attachmentIndex = attachments.indexOf(holder);
		new AttachmentWarningDialog(attachmentIndex).show(host.getChildFragmentManager(), AttachmentWarningDialog.TAG);
	};

	private final View.OnClickListener attachmentRatingListener = v -> {
		AttachmentHolder holder = (AttachmentHolder) v.getTag();
		int attachmentIndex = attachments.indexOf(holder);
		new AttachmentRatingDialog(attachmentIndex).show(host.getChildFragmentManager(), AttachmentRatingDialog.TAG);
	};

	static boolean videoPreviewAllowed(boolean available) {
		return available && Preferences.isAttachmentVideoPreview() && Preferences.isUseVideoPlayer();
	}
	private final View.OnClickListener attachmentPreviewListener =
			v -> openVideoPreview((AttachmentHolder) v.getTag(), null, null);

	private void openVideoPreview(AttachmentHolder holder, AttachmentGalleryFragment gallery, String key) {
		if (host == null || holder == null || !holder.video || !attachments.contains(holder)
				|| !videoPreviewAllowed(true) || openingAttachmentDialog) {
			return;
		}
		VideoCompressionJob.Result converted = compressed(holder);
		File file = DraftsStorage.getInstance().getAttachmentDraftFile(converted != null ? converted.hash : holder.hash);
		if (file == null) {
			ClickableToast.show(R.string.unknown_error);
			return;
		}
		String tag = GalleryOverlay.class.getName();
		boolean fromGallery = gallery != null && key != null && gallery.isAdded();
		androidx.fragment.app.FragmentManager manager = fromGallery
				? gallery.getChildFragmentManager() : host.getParentFragmentManager();
		if (!manager.isDestroyed() && !manager.isStateSaved() && manager.findFragmentByTag(tag) == null) {
			openingAttachmentDialog = true;
			Uri uri = Uri.fromFile(file);
			String name = converted != null ? converted.name : holder.name;
			GalleryOverlay overlay = fromGallery ? GalleryOverlay.forAttachmentVideo(uri, name, key)
					: new GalleryOverlay(uri, name);
			overlay.show(manager, tag);
			attachmentContainer.post(clearAttachmentDialogOpening);
		}
	}

	private final View.OnClickListener attachmentEditListener = v -> {
		AttachmentHolder holder = (AttachmentHolder) v.getTag();
		int attachmentIndex = attachments.indexOf(holder);
        if (host == null || attachmentIndex < 0 || openingPhotoEditor || openingAttachmentDialog) return;
        FileHolder file = resolveAttachmentFile(holder.hash);
        if (holder.hiddenThread || file == null || !Preferences.isImageEditorEnabled() || !isEditableImage(file,holder.name)) {
            attachmentOptionsListener.onClick(v); return;
        }
		String request = java.util.UUID.randomUUID().toString();
		ArrayList<Bundle> pages = new ArrayList<>();
		Intent intent = null;
		for (int i = 0; i < attachments.size(); i++) {
			AttachmentHolder item = attachments.get(i);
			if (item.video) continue;
			FileHolder original = item == holder ? file : resolveAttachmentFile(item.hash);
			if (item.hiddenThread || original == null || !isEditableImage(original, item.name)) continue;
			Intent page = PhotoEditorContract.input(ExperimentalImageEditorActivity.createIntent(requireContext(),
					item.hash, item.name, i), photoOptions(item, original), item.attachmentId, request,
					postingConfiguration.attachmentSpoiler, GraphicsUtils.canRemoveMetadata(original));
			pages.add(new Bundle(page.getExtras()));
			if (item == holder) intent = page;
		}
		if (intent == null) return;
		if (pages.size() > 1) intent.putParcelableArrayListExtra(DraftEditorPages.INPUT, pages);
		for (Bundle page : pages) {
			int index = page.getInt(ExperimentalImageEditorActivity.EXTRA_ATTACHMENT_INDEX);
			attachments.get(index).photoEditorRequest = request;
		}
		openingPhotoEditor = true;
		attachmentsChanged();
		try { host.launchImageEditor(intent); }
		catch (RuntimeException e) {
			openingPhotoEditor = false;
			clearEditorRequest(request);
			throw e;
		}
	};

	private final View.OnLongClickListener attachmentDragStartListener = v -> {
		AttachmentHolder holder = (AttachmentHolder) v.getTag();
		if (holder == null || attachments.size() < 2 || !attachments.contains(holder)) {
			return false;
		}
		if (attachmentAppearance != null) return attachmentAppearance.startDrag(holder);
		return v.startDragAndDrop(ClipData.newPlainText("", ""),
				new View.DragShadowBuilder(holder.view), holder, 0);
	};

	private final View.OnDragListener attachmentContainerDragListener = (v, event) -> {
		if (attachmentAppearance != null) return attachmentAppearance.dispatchDrag(event);
		Object localState = event.getLocalState();
		if (!(localState instanceof AttachmentHolder)) {
			return false;
		}
		AttachmentHolder holder = (AttachmentHolder) localState;
		switch (event.getAction()) {
			case DragEvent.ACTION_DRAG_STARTED: {
				if (!attachments.contains(holder)) {
					return false;
				}
				draggedAttachment = holder;
				holder.view.setAlpha(0.45f);
				setAttachmentDragTarget(holder);
				return true;
			}
			case DragEvent.ACTION_DRAG_LOCATION: {
				scrollPostingFormDuringAttachmentDrag(event.getY());
				int index = findAttachmentDropIndex(event.getX(), event.getY());
				setAttachmentDragTarget(index >= 0 ? attachments.get(index) : null);
				return true;
			}
			case DragEvent.ACTION_DROP: {
				int index = findAttachmentDropIndex(event.getX(), event.getY());
				if (index >= 0) {
					moveAttachment(holder, index);
				}
				clearAttachmentDragState();
				return true;
			}
			case DragEvent.ACTION_DRAG_ENDED: {
				clearAttachmentDragState();
				return true;
			}
		}
		return true;
	};

	private void setAttachmentDragTarget(AttachmentHolder target) {
		if (attachmentDragTarget == target) {
			return;
		}
		if (attachmentDragTarget != null && attachmentDragTarget != draggedAttachment) {
			attachmentDragTarget.view.setScaleX(1f);
			attachmentDragTarget.view.setScaleY(1f);
		}
		attachmentDragTarget = target;
		if (target != null && target != draggedAttachment) {
			target.view.setScaleX(0.96f);
			target.view.setScaleY(0.96f);
		}
	}

	private int findAttachmentDropIndex(float x, float y) {
		int result = -1;
		float minDistance = Float.MAX_VALUE;
		Rect rect = new Rect();
		for (int i = 0; i < attachments.size(); i++) {
			View view = attachments.get(i).view;
			view.getDrawingRect(rect);
			attachmentContainer.offsetDescendantRectToMyCoords(view, rect);
			if (rect.contains((int) x, (int) y)) {
				return i;
			}
			float dx = x - rect.exactCenterX();
			float dy = y - rect.exactCenterY();
			float distance = dx * dx + dy * dy;
			if (distance < minDistance) {
				minDistance = distance;
				result = i;
			}
		}
		return result;
	}

	private void scrollPostingFormDuringAttachmentDrag(float y) {
		if (scrollView == null || attachmentContainer == null) {
			return;
		}
		int[] containerLocation = new int[2];
		int[] scrollLocation = new int[2];
		attachmentContainer.getLocationOnScreen(containerLocation);
		scrollView.getLocationOnScreen(scrollLocation);
		float screenY = containerLocation[1] + y;
		float density = ResourceUtils.obtainDensity(getResources());
		int threshold = (int) (48f * density);
		int step = (int) (12f * density);
		if (screenY < scrollLocation[1] + threshold && scrollView.canScrollVertically(-1)) {
			scrollView.scrollBy(0, -step);
		} else if (screenY > scrollLocation[1] + scrollView.getHeight() - threshold
				&& scrollView.canScrollVertically(1)) {
			scrollView.scrollBy(0, step);
		}
	}

	// Move the same holder: rating/options/reencoding and pending thumbnail identity must survive.
	public void moveAttachment(AttachmentHolder holder, int targetIndex) {
		int sourceIndex = attachments.indexOf(holder);
		if (sourceIndex < 0 || sourceIndex == targetIndex) {
			return;
		}
		attachments.remove(sourceIndex);
		attachments.add(targetIndex, holder);
		if (attachmentAppearance == null || !attachmentAppearance.deferRebuild()) invalidateAttachments(true);
		attachmentsChanged();
	}

	private void clearAttachmentDragState() {
		if (draggedAttachment != null) {
			draggedAttachment.view.setAlpha(1f);
		}
		if (attachmentDragTarget != null && attachmentDragTarget != draggedAttachment) {
			attachmentDragTarget.view.setScaleX(1f);
			attachmentDragTarget.view.setScaleY(1f);
		}
		draggedAttachment = null;
		attachmentDragTarget = null;
	}

	private final View.OnClickListener attachmentRemoveListener = new View.OnClickListener() {
		@Override
		public void onClick(View v) {
			AttachmentHolder holder = (AttachmentHolder) v.getTag();
			if (!attachments.contains(holder)) return;
			if (attachmentAppearance != null) attachmentAppearance.prepareRemoval(holder);
			if (attachments.remove(holder)) {
				VideoThumbnailTask task = videoThumbnailTasks.remove(holder);
				if (task != null) {
					task.cancel();
				}
				if (attachmentAppearance == null && attachmentColumnCount == 1) {
					attachmentContainer.removeView(holder.view);
				} else {
					invalidateAttachments(true);
				}
				host.invalidateOptionsMenu();
				host.resizeCommentAfterAttachmentChange();
				attachmentsChanged();
			}
		}
	};

	private void invalidateAttachments(boolean clearContainer) {
		if (clearContainer) {
			if (attachmentAppearance != null) attachmentAppearance.clearCards();
			else attachmentContainer.removeAllViews();
		}
		for (int i = 0; i < attachments.size(); i++) {
			AttachmentHolder holder = attachments.get(i);
			if (clearContainer) {
				ViewUtils.removeFromParent(holder.view);
				addAttachmentViewToContainer(holder.view, i);
			}
			updateAttachmentConfiguration(holder);
		}
		if (attachmentAppearance != null) attachmentAppearance.prune();
	}

	private void addAttachmentViewToContainer(View attachmentView, int position) {
		if (attachmentAppearance != null) { attachmentAppearance.addCard(attachmentView); return; }
		LinearLayout.LayoutParams layoutParams = (LinearLayout.LayoutParams) attachmentView.getLayoutParams();
		if (attachmentColumnCount == 1) {
			layoutParams.width = LinearLayout.LayoutParams.MATCH_PARENT;
			layoutParams.weight = 0;
			layoutParams.leftMargin = 0;
			attachmentContainer.addView(attachmentView);
		} else {
			float density = ResourceUtils.obtainDensity(getResources());
			float paddingDp = 4f;
			layoutParams.width = 0;
			layoutParams.weight = 1;
			layoutParams.leftMargin = (int) (paddingDp * density);
			int row = position / attachmentColumnCount, column = position % attachmentColumnCount;
			LinearLayout subcontainer;
			View placeholder;
			if (column == 0) {
				subcontainer = new LinearLayout(requireContext());
				attachmentContainer.addView(subcontainer, LinearLayout.LayoutParams.MATCH_PARENT,
						LinearLayout.LayoutParams.WRAP_CONTENT);
				subcontainer.setOrientation(LinearLayout.HORIZONTAL);
				placeholder = new View(requireContext());
				subcontainer.addView(placeholder, 0, LinearLayout.LayoutParams.MATCH_PARENT);
				subcontainer.setPadding(0, 0, (int) (paddingDp * density), 0);
				subcontainer.setGravity(Gravity.BOTTOM);
			} else {
				subcontainer = (LinearLayout) attachmentContainer.getChildAt(row);
				placeholder = subcontainer.getChildAt(subcontainer.getChildCount() - 1);
			}
			subcontainer.addView(attachmentView, column);
			layoutParams = ((LinearLayout.LayoutParams) placeholder.getLayoutParams());
			layoutParams.weight = attachmentColumnCount - column - 1;
			layoutParams.leftMargin = (int) (paddingDp * density * layoutParams.weight);
			placeholder.setVisibility(attachmentColumnCount == column + 1 ? View.GONE : View.VISIBLE);
		}
	}

	private static View addAttachmentButton(LinearLayout parent, int width,
			int attrResId, View.OnClickListener listener) {
		ImageView imageView = createAttachmentButton(parent, width, listener);
		imageView.setImageDrawable(ResourceUtils.getDrawable(imageView.getContext(), attrResId, 0));
		return imageView;
	}

	private static View addAttachmentButtonResource(LinearLayout parent, int width,
			int drawableResId, View.OnClickListener listener) {
		ImageView imageView = createAttachmentButton(parent, width, listener);
		imageView.setImageResource(drawableResId);
		return imageView;
	}

	private static ImageView createAttachmentButton(LinearLayout parent, int width,
			View.OnClickListener listener) {
		float density = ResourceUtils.obtainDensity(parent);
		ImageView imageView = new ImageView(parent.getContext(), null, android.R.attr.borderlessButtonStyle);
		parent.addView(imageView, width, LinearLayout.LayoutParams.MATCH_PARENT);
		LinearLayout.LayoutParams layoutParams = (LinearLayout.LayoutParams) imageView.getLayoutParams();
		layoutParams.gravity = Gravity.CENTER_VERTICAL;
		ViewUtils.setNewMarginRelative(imageView, (int) (-8f * density), 0, 0, 0);
		imageView.setScaleType(ImageView.ScaleType.CENTER);
		imageView.setImageTintList(ResourceUtils.getColorStateList(imageView.getContext(),
				android.R.attr.textColorPrimary));
		imageView.setOnClickListener(listener);
		return imageView;
	}

	private AttachmentHolder addNewAttachment() {
		if (attachmentAppearance != null) {
			AttachmentHolder holder = attachmentAppearance.createCard(attachmentOptionsListener, attachmentWarningListener,
					attachmentRatingListener, attachmentEditListener, attachmentRemoveListener, attachmentPreviewListener,
					attachmentDragStartListener);
			attachmentAppearance.addCard(holder.view);
			attachments.add(holder);
			host.invalidateOptionsMenu(); host.resizeCommentAfterAttachmentChange();
			return holder;
		}
		float density = ResourceUtils.obtainDensity(getResources());
		int minHeight = (int) (48f * density);
		FrameLayout view = new FrameLayout(attachmentContainer.getContext());
		view.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, minHeight));
		ViewUtils.setNewMargin(view, 0, (int) (4f * density), 0, 0);
		view.setBackgroundColor(0xff000000);
		view.setForeground(new RoundedCornersDrawable((int) (2f * density),
				ThemeEngine.getTheme(view.getContext()).window));
		addAttachmentViewToContainer(view, attachments.size());
		ImageView imageView = new ImageView(view.getContext());
		imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
		imageView.setBackground(new TransparentTileDrawable(imageView.getContext(), true));
		imageView.setVisibility(View.GONE);
		FrameLayout stage = new FrameLayout(view.getContext());
		view.addView(stage, new FrameLayout.LayoutParams(-1, -1));
		imageView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		stage.addView(imageView, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
		View overlay = new View(view.getContext());
		overlay.setBackgroundColor(ResourceUtils.getColor(overlay.getContext(), R.attr.colorBlockBackground));
		view.addView(overlay, FrameLayout.LayoutParams.MATCH_PARENT, minHeight);
		((FrameLayout.LayoutParams) overlay.getLayoutParams()).gravity = Gravity.BOTTOM;
		View options = new View(view.getContext());
		ViewUtils.setSelectableItemBackground(options);
		options.setOnClickListener(attachmentOptionsListener);
		stage.addView(options, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
		AttachmentVideoMarker videoMarker = new AttachmentVideoMarker(view.getContext(), imageView);
		stage.addView(videoMarker, new FrameLayout.LayoutParams(-1, -1));

		LinearLayout controls = new LinearLayout(view.getContext());
		controls.setOrientation(LinearLayout.HORIZONTAL);
		view.addView(controls, FrameLayout.LayoutParams.MATCH_PARENT, minHeight);
		((FrameLayout.LayoutParams) controls.getLayoutParams()).gravity = Gravity.BOTTOM;
		controls.setPaddingRelative((int) (8f * density), 0, 0, 0);
		LinearLayout textLayout = new LinearLayout(controls.getContext());
		textLayout.setOrientation(LinearLayout.VERTICAL);
		textLayout.setGravity(Gravity.CENTER_VERTICAL);
		controls.addView(textLayout, 0, LinearLayout.LayoutParams.MATCH_PARENT);
		((LinearLayout.LayoutParams) textLayout.getLayoutParams()).weight = 1f;
		textLayout.setPaddingRelative((int) (4f * density), 0, (int) (8f * density), 0);
		TextView fileName = new TextView(controls.getContext());
		textLayout.addView(fileName, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		TextViewCompat.setTextAppearance(fileName, ResourceUtils.getResourceId(fileName.getContext(),
				android.R.attr.textAppearanceListItem, 0));
		ThemeEngine.applyStyle(fileName);
		fileName.setSingleLine(true);
		fileName.setEllipsize(TextUtils.TruncateAt.END);
		ViewUtils.setTextSizeScaled(fileName, 12);
		fileName.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
		TextView fileSize = new TextView(controls.getContext());
		textLayout.addView(fileSize, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		TextViewCompat.setTextAppearance(fileSize, ResourceUtils.getResourceId(fileSize.getContext(),
				android.R.attr.textAppearanceListItem, 0));
		ThemeEngine.applyStyle(fileSize);
		fileSize.setSingleLine(true);
		fileSize.setEllipsize(TextUtils.TruncateAt.END);
		ViewUtils.setTextSizeScaled(fileSize, 12);
		View warningButton = addAttachmentButton(controls, minHeight,
				R.attr.iconButtonWarning, attachmentWarningListener);
		View ratingButton = addAttachmentButton(controls, minHeight,
				R.attr.iconButtonRating, attachmentRatingListener);
		View editButton = addAttachmentButtonResource(controls, minHeight,
				R.drawable.ic_edit, attachmentEditListener);
		int editIconColor = GraphicsUtils.isLight(ResourceUtils.getColor(editButton.getContext(),
				R.attr.colorBlockBackground)) ? 0xff000000 : 0xffffffff;
		((ImageView) editButton).setImageTintList(new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}},
				new int[] {(editIconColor & 0x00ffffff) | 0x60000000, editIconColor}));
		editButton.setVisibility(View.GONE);
		editButton.setContentDescription(getString(R.string.edit_image));
		View dragButton = addAttachmentButton(controls, minHeight,
				R.attr.iconButtonDragHandle, null);
		View removeButton = addAttachmentButton(controls, minHeight,
				R.attr.iconButtonCancel, attachmentRemoveListener);

		AttachmentHolder holder = new AttachmentHolder(view, fileName, fileSize, imageView, videoMarker,
				warningButton, ratingButton, editButton, options, removeButton, dragButton);
		warningButton.setTag(holder);
		ratingButton.setTag(holder);
		editButton.setTag(holder);
		dragButton.setTag(holder);
		dragButton.setContentDescription(getString(R.string.reorder_attachment));
		dragButton.setOnLongClickListener(attachmentDragStartListener);
		options.setFocusable(true);
		options.setOnLongClickListener(v -> attachments.contains(holder)
				&& (attachmentDragStartListener.onLongClick(v) || holder.video));
		options.setAccessibilityDelegate(new View.AccessibilityDelegate() {
			@Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo info) {
				super.onInitializeAccessibilityNodeInfo(v, info);
				int index = attachments.indexOf(holder);
				if (index > 0) info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
						android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, getString(R.string.attachment_move_earlier)));
				if (index >= 0 && index + 1 < attachments.size()) info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
						android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, getString(R.string.attachment_move_later)));
			}
			@Override public boolean performAccessibilityAction(View v, int action, android.os.Bundle arguments) {
				if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
						|| action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
					int from = attachments.indexOf(holder), to = from + (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ? -1 : 1);
					if (from < 0 || to < 0 || to >= attachments.size()) return false;
					moveAttachment(holder, to); return true;
				}
				return super.performAccessibilityAction(v, action, arguments);
			}
		});
		removeButton.setTag(holder);
		options.setTag(holder);
		attachments.add(holder);
		host.invalidateOptionsMenu();
		host.resizeCommentAfterAttachmentChange();
		return holder;
	}

	private void addAttachment(String hash, String name) {
		FileHolder fileHolder = resolveAttachmentFile(hash);
		GraphicsUtils.Reencoding reencoding = Preferences.isDefaultAttachmentReencoding()
				&& fileHolder != null && GraphicsUtils.canReencode(fileHolder)
				? new GraphicsUtils.Reencoding(GraphicsUtils.Reencoding.FORMAT_JPEG, 90, 1) : null;
		addAttachment(hash, name, null, Preferences.isDefaultAttachmentUniqueHash(),
				Preferences.isDefaultAttachmentRemoveMetadata(), Preferences.isDefaultAttachmentRemoveFileName(),
				false, reencoding, null);
	}

	private AttachmentHolder addAttachment(String hash, String name, String rating, boolean optionUniqueHash,
			boolean optionRemoveMetadata, boolean optionRemoveFileName, boolean optionSpoiler,
			GraphicsUtils.Reencoding reencoding, String attachmentId) {
		FileHolder fileHolder = resolveAttachmentFile(hash);
		AttachmentHolder holder = addNewAttachment();
		if (attachmentId != null) holder.attachmentId = attachmentId;
		holder.hash = hash;
		holder.name = name;
		holder.rating = rating;
		holder.optionUniqueHash = optionUniqueHash;
		holder.optionRemoveMetadata = optionRemoveMetadata;
		holder.optionRemoveFileName = optionRemoveFileName;
		holder.optionSpoiler = optionSpoiler;
		holder.reencoding = reencoding;
		bindAttachmentFile(holder, fileHolder);
		updateAttachmentConfiguration(holder);
		return holder;
	}

	private void bindAttachmentFile(AttachmentHolder holder, FileHolder fileHolder) {
		holder.sourceSize = fileHolder != null ? fileHolder.getSize() : -1;
		VideoCompressionJob.Result converted = compressed(holder);
		if (converted != null) fileHolder = resolveAttachmentFile(converted.hash);
		if (attachmentAppearance != null) attachmentAppearance.cancelMotion();
		VideoThumbnailTask oldTask = videoThumbnailTasks.remove(holder);
		if (oldTask != null) oldTask.cancel();
		JpegData jpegData = fileHolder != null ? fileHolder.getJpegData() : null;
		PngData pngData = fileHolder != null ? fileHolder.getPngData() : null;
		holder.fileName.setText(converted != null ? converted.name : holder.name);
		int size = fileHolder != null ? fileHolder.getSize() : 0;
		String fileSize = converted != null ? requireContext().getString(R.string.compression_result,
				StringUtils.formatFileSize(converted.before, false), StringUtils.formatFileSize(converted.after, false), converted.codec)
				: StringUtils.formatFileSize(size, false);
		Bitmap bitmap = null;
		DisplayMetrics metrics = getResources().getDisplayMetrics();
		int targetImageSize = attachmentAppearance != null ? attachmentAppearance.thumbnailSize()
				: Math.max(metrics.widthPixels, metrics.heightPixels);
		boolean video = videoMime(holder) != null;
		holder.imageView.setTag(R.id.attachment_gallery_binding, draftPhotoKey(holder));
		holder.imageView.setImageDrawable(null);
		holder.imageView.setVisibility(View.GONE);
		holder.videoMarker.setVisibility(View.INVISIBLE);
		holder.warningButton.setVisibility(View.VISIBLE);
		holder.editButton.setVisibility(View.GONE);
		holder.view.getLayoutParams().height = (int) (48f * ResourceUtils.obtainDensity(getResources()));
		if (fileHolder != null) {
			if (fileHolder.isImage()) {
				if (attachmentAppearance == null) {
					try {
						bitmap = fileHolder.readImageBitmap(targetImageSize, false, false);
					} catch (OutOfMemoryError e) {
						// Ignore
					}
				}
				fileSize += " " + fileHolder.getImageWidth() + '×' + fileHolder.getImageHeight();
			}
		}
		if (video) {
			holder.videoMarker.setVisibility(videoPreviewAllowed(fileHolder != null) ? View.VISIBLE : View.INVISIBLE);
			holder.view.getLayoutParams().height = (int) (128f * ResourceUtils.obtainDensity(getResources()));
			VideoThumbnailTask task = new VideoThumbnailTask(holder, holder.hash, targetImageSize);
			videoThumbnailTasks.put(holder, task);
			task.execute(VIDEO_THUMBNAIL_EXECUTOR);
		}
		if (fileHolder != null && Preferences.isImageEditorEnabled() && isEditableImage(fileHolder, holder.name)) {
			holder.editButton.setVisibility(View.VISIBLE);
		}
		if (bitmap != null) {
			holder.imageView.setVisibility(View.VISIBLE);
			holder.imageView.setImageBitmap(bitmap);
			holder.view.getLayoutParams().height = (int) (128f * ResourceUtils.obtainDensity(getResources()));
		}
		holder.fileSize.setText(fileSize);
		holder.video = video; holder.videoPreviewAllowed = video && videoPreviewAllowed(fileHolder != null);
		if (holder.removeButton != null) holder.removeButton.setContentDescription(requireContext().getString(R.string.attachment_remove_named, holder.name));
		if (attachmentAppearance == null) bindLegacyActions(holder, fileHolder != null, fileHolder != null && Preferences.isImageEditorEnabled() && isEditableImage(fileHolder,holder.name));
		if ((jpegData == null || jpegData.exifData == null) && (pngData == null || !pngData.hasMetadata)) {
			holder.warningButton.setVisibility(View.GONE);
		}
		if (attachmentAppearance != null) {
			boolean image = fileHolder != null && fileHolder.isImage();
			boolean editable = fileHolder != null && Preferences.isImageEditorEnabled() && isEditableImage(fileHolder, holder.name);
			attachmentAppearance.bindFile(holder, fileSize, fileHolder != null, image, video, editable,
					image ? attachmentPhotoListener : null);
			if (image && !video) {
				VideoThumbnailTask task = new VideoThumbnailTask(holder, holder.hash, targetImageSize, fileHolder);
				videoThumbnailTasks.put(holder, task); task.execute(VIDEO_THUMBNAIL_EXECUTOR);
			}
		}
	}

	private void bindLegacyActions(AttachmentHolder holder, boolean available, boolean editable) {
		boolean video = holder.video;
		View surface = holder.previewSurface;
		View.OnClickListener photoAction = editable ? attachmentEditListener : attachmentPhotoListener;
		surface.setOnClickListener(video ? holder.videoPreviewAllowed ? attachmentPreviewListener : null : photoAction);
		holder.fileName.setTag(holder); holder.fileName.setClickable(!video);
		holder.fileName.setOnClickListener(video ? null : photoAction);
		surface.setClickable(!video || holder.videoPreviewAllowed);
		surface.setContentDescription(holder.videoPreviewAllowed
				? requireContext().getString(R.string.attachment_open_video_named, holder.name)
                : editable ? requireContext().getString(R.string.pe_file_edit_named,holder.name) : holder.name);
		FrameLayout.LayoutParams stage = (FrameLayout.LayoutParams) ((View) holder.imageView.getParent()).getLayoutParams();
		stage.bottomMargin = video ? Math.round(48 * ResourceUtils.obtainDensity(surface)) : 0;
		((View) holder.imageView.getParent()).setLayoutParams(stage);
		holder.imageView.setScaleType(video ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
		holder.imageView.setBackground(video ? null : new TransparentTileDrawable(holder.imageView.getContext(), true));
		holder.editButton.setOnClickListener(video ? attachmentOptionsListener : attachmentEditListener);
		((ImageView) holder.editButton).setImageResource(video ? R.drawable.slooop_attachment_video_tune : R.drawable.ic_edit);
		if (video) {
			holder.editButton.setVisibility(View.VISIBLE); holder.editButton.setEnabled(available);
			holder.editButton.setContentDescription(requireContext().getString(R.string.attachment_video_options_named, holder.name));
			holder.fileSize.setVisibility(available ? View.GONE : View.VISIBLE);
			if (!available) holder.fileSize.setText(R.string.attachment_file_unavailable);
		} else {
			holder.editButton.setEnabled(true); holder.editButton.setContentDescription(getString(R.string.edit_image));
			holder.fileSize.setVisibility(View.VISIBLE);
		}
		if (holder.dragButton != null) holder.dragButton.setVisibility(video ? View.GONE : View.VISIBLE);
		for (View button : new View[] {holder.editButton, holder.removeButton}) {
			if (button == null) continue;
			LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) button.getLayoutParams();
			params.setMarginStart(video ? 0 : Math.round(-8 * ResourceUtils.obtainDensity(button))); button.setLayoutParams(params);
		}
	}

	static boolean isEditableImage(FileHolder fileHolder, String name) {
		String extension = StringUtils.getFileExtension(name);
		if ("svg".equals(extension)) return false;
		switch (fileHolder.getImageType()) {
            case IMAGE_PNG: {
                com.mishiranu.dashchan.media.PngData png=fileHolder.getPngData();
                return png != null && png.complete;
            }
            case IMAGE_GIF:
            case IMAGE_WEBP:
            case IMAGE_JPEG:
            case IMAGE_BMP: return true;
			default: return false;
		}
	}

	/** Existing video worker also generates sampled, uncropped images for the compact form. */
	private class VideoThumbnailTask extends ExecutorTask<Void, Bitmap> {
		private final AttachmentHolder holder;
		private final String hash;
		private final int targetImageSize;
		private final FileHolder imageFile;

		public VideoThumbnailTask(AttachmentHolder holder, String hash, int targetImageSize) {
			this(holder, hash, targetImageSize, null);
		}

		public VideoThumbnailTask(AttachmentHolder holder, String hash, int targetImageSize, FileHolder imageFile) {
			this.holder = holder;
			this.hash = hash;
			this.targetImageSize = targetImageSize;
			this.imageFile = imageFile;
		}

		@Override
		protected Bitmap run() throws InterruptedException {
			if (imageFile != null) {
				try { return imageFile.readImageBitmap(targetImageSize, false, false); }
				catch (RuntimeException | OutOfMemoryError e) { return null; }
			}
			File file = DraftsStorage.getInstance().getAttachmentDraftFile(hash);
			if (file == null || !VideoPlayer.loadLibraries(MainApplication.getInstance()).first) {
				return null;
			}
			try {
				Bitmap bitmap = VideoPlayer.createThumbnail(file);
				return bitmap != null ? GraphicsUtils.reduceBitmapSize(bitmap, targetImageSize, true) : null;
			} catch (java.io.IOException | RuntimeException | LinkageError | OutOfMemoryError e) {
				return null;
			}
		}

		@Override
		protected void onCancel(Bitmap bitmap) {
			if (bitmap != null) {
				bitmap.recycle();
			}
		}

		@Override
		protected void onComplete(Bitmap bitmap) {
			boolean currentTask = videoThumbnailTasks.get(holder) == this;
			if (currentTask) {
				videoThumbnailTasks.remove(holder);
			}
			if (currentTask && host != null && attachments.contains(holder) && hash.equals(holder.hash)) {
				if (bitmap != null) {
					holder.imageView.setImageBitmap(bitmap);
					holder.imageView.setVisibility(View.VISIBLE);
				}
				holder.videoMarker.invalidate();
				if (attachmentAppearance != null) attachmentAppearance.thumbnailFinished(holder, bitmap != null);
			} else if (bitmap != null) {
				bitmap.recycle();
			}
		}
	}

	private void updateAttachmentConfiguration(AttachmentHolder holder) {
		if (attachmentRatingItems != null) {
			if (holder.rating == null) {
				holder.rating = attachmentRatingItems.get(0).first;
			}
			holder.ratingButton.setVisibility(View.VISIBLE);
		} else {
			holder.ratingButton.setVisibility(View.GONE);
		}
	}

}

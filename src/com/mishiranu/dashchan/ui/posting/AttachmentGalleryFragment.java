package com.mishiranu.dashchan.ui.posting;

import android.app.Dialog;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.Size;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.Button;
import android.widget.FrameLayout;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.CachedMedia;
import com.mishiranu.dashchan.content.security.AppSecurity;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoFile;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoRequest;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnailDiagnostics.VideoStage;
import com.mishiranu.dashchan.ui.posting.AttachmentGalleryThumbnails.ScrollMode;
import com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions;
import com.mishiranu.dashchan.ui.posting.photo.PhotoEditorContract;
import com.mishiranu.dashchan.util.CrashReports;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A local media picker whose result is committed to the reply form only on confirmation. */
public final class AttachmentGalleryFragment extends DialogFragment implements GalleryOverlay.AttachmentGalleryOrigin {
	static final String RESULT = "attachment.gallery.result";
	static final String SELECTION = "selection";
	static final String FILES = "files";
	static final String SYSTEM_PHOTOS = "systemPhotos";
	static final String OPEN_EXISTING = "openExisting";
	static final String OPEN_EXISTING_SOURCE = "openExistingSource";
	private static final String EXISTING = "alreadyInDraft";
	private static final String TAG = "attachment.gallery";
	private static final String MIME_TYPES = "mimeTypes";
	private static final String SLOTS = "slots";
	private static final String ALBUM = "album";
	private static final String DOWNLOADS_FOLDER = "downloadsFolder";
	private static final String GRID_STATE = "grid";
	private static final String MEDIA_REQUESTED = "mediaRequested";
	private static final String DOWNLOADS_REQUESTED = "downloadsRequested";
	private static final String CACHE_REQUESTED = "cacheRequested";
	private static final String OPENED_AT = "openedAt";

	private record Library(List<AttachmentGalleryMedia.Item> items, int emptyMessage,
			AttachmentGalleryMedia.Downloads downloads) {
		Library(List<AttachmentGalleryMedia.Item> items, int emptyMessage) {
			this(items, emptyMessage, null);
		}
	}

	private record ThumbnailRange(int first, int last) {
		private static final ThumbnailRange EMPTY = new ThumbnailRange(RecyclerView.NO_POSITION, RecyclerView.NO_POSITION);
	}

	static void show(FragmentManager manager, int slots, Collection<String> mimeTypes, boolean spoiler, Bundle existing) {
		if (manager.isStateSaved() || manager.findFragmentByTag(TAG) != null) return;
		AttachmentGalleryFragment fragment = new AttachmentGalleryFragment();
		Bundle args = new Bundle();
		args.putInt(SLOTS, slots);
		args.putLong(OPENED_AT, SystemClock.elapsedRealtime());
		args.putBundle(EXISTING, existing);
		args.putBoolean(PhotoEditorContract.SPOILER, spoiler);
		args.putString(AttachmentGalleryStage.SESSION, UUID.randomUUID().toString());
		args.putStringArrayList(MIME_TYPES, new ArrayList<>(mimeTypes));
		fragment.setArguments(args);
		fragment.showNow(manager, TAG);
	}

	static AttachmentGalleryFragment find(FragmentManager manager) {
		var f = manager.findFragmentByTag(TAG);
		return f instanceof AttachmentGalleryFragment picker ? picker : null;
	}
	void draftChanged(Bundle items) {
		existing = items;
		selected.removeAll(items.keySet());
		if (adapter != null && !finishing) { adapter.notifyDataSetChanged(); updateSelection(); }
	}
	private final Handler main = new Handler(Looper.getMainLooper());
	private final SharedPreferences.Listener downloadFolderChanged = this::onPreferenceChanged;
	private final LinkedHashSet<String> selected = new LinkedHashSet<>();
	private final java.util.HashMap<String, AttachmentGalleryMedia.Item> reviewItems = new java.util.HashMap<>();
	private AttachmentGalleryAlbums albums;
	private android.widget.PopupWindow albumPopup;
	private FrameLayout chrome, grab, sheetView, attachActionLayer, viewport;
	private LinearLayout messagePanel;
	private AttachmentGalleryHeader header;
	private int lastHostY = Integer.MIN_VALUE, lastChromeY = Integer.MIN_VALUE;
	private boolean paddingPosted;
	private BottomSheetBehavior<FrameLayout> behavior;
	private GradientDrawable panelShape;
	private final float[] radii = new float[8];
	private final int[] screenXY = new int[2];
	private final Rect windowBounds = new Rect();
	private int insetTop, insetBottom, insetLeft, insetRight, radiusPx = -1;
	private float slide;
	private boolean compactPossible = true, wasExpanded, needsAccess;
	private AttachmentGalleryScrubber scrubber;
	private AttachmentGalleryFlight flight;
	private boolean returning;
	private Runnable removeBack;
	private AttachmentGallerySheetBack sheetBack;
	private boolean rootBackMotion;
	private final Runnable updateThumbnails = this::updateThumbnailViewport;
	private AttachmentGalleryThumbnails thumbnails;
	private AttachmentGalleryThumbnailPresentation thumbnailPresentation;
	private long unsupportedPresentationCapture;
	private boolean thumbnailUpdatePosted;
	private int thumbnailScrollDirection = 1;
	private final Rect thumbnailViewport = new Rect();
	private ThumbnailRange thumbnailRange = ThumbnailRange.EMPTY;
	private List<AttachmentGalleryMedia.Item> thumbnailAlbumItems = List.of();
	private List<AttachmentGalleryThumbnails.Source> thumbnailHotSources = List.of();
	private int thumbnailAlbumSize;
	private String thumbnailAlbum, thumbnailFolder;
	private boolean thumbnailScrolled;
	private final ActivityResultLauncher<String[]> requestAccess = registerForActivityResult(
			new ActivityResultContracts.RequestMultiplePermissions(), result -> refreshLibrary());
	private ExecutorService libraryExecutor;
	private CancellationSignal query;
	private List<String> mimeTypes;
	private boolean images, videos;
	private int slots;
	private String album, downloadsFolderKey;
	private boolean showDownloadsFolders, showCachedMedia;
	private Bundle existing;
	private Library mediaLibrary, downloadsLibrary, cacheLibrary;
	private boolean mediaRequested, downloadsRequested, cacheRequested, openAlbumsAfterLoad;
	private Parcelable gridState;
	private RecyclerView grid;
	private GridLayoutManager layout;
	private MediaAdapter adapter;
	private AttachmentGalleryLabels.Sizes sizes;
	private TextView status;
	private View preparing;
	private Button accessButton, systemButton, attachButton;
	private AttachmentSelectionBar selectionBar;
	private boolean attachButtonOnRight;
	private String session;
	private Bundle edits = new Bundle(), pendingEditor;
	private SessionOwner owner;
	private ExecutorService previewExecutor;
	private Future<?> preparation;
	private int previewGeneration;
	private boolean finishing;
	private final ActivityResultLauncher<Intent> editor = registerForActivityResult(
			new ActivityResultContracts.StartActivityForResult(), result -> editorReturned(result.getResultCode(), result.getData()));

	private boolean externalPending;
	private Bundle externalReady;
	// Register after the existing launchers so restored editor results keep their key.
	private final ActivityResultLauncher<Intent> external = com.mishiranu.dashchan.content.security.ProtectedActivityResults.register(
			this, "attachment-gallery-external", new ActivityResultContracts.StartActivityForResult(), r -> {
				externalPending = false;
				if (finishing || !isAdded()) return;
				if (r.getResultCode() == Activity.RESULT_OK) {
					Bundle picked = AttachmentGalleryExternal.collect(requireContext(), r.getData(), slots, existing);
					if (picked.getStringArrayList(AttachmentGalleryExternal.URIS).isEmpty())
						ClickableToast.show(R.string.no_access_to_memory);
					else externalReady = picked;
				}
				if (!deliverExternal() && grid != null) updateSelection();
			});

	private void launchExternal() {
		if (finishing || externalPending || !selected.isEmpty() || slots < 1 || getParentFragmentManager().isStateSaved()) return;
		externalPending = true;
		updateSelection();
		try {
			external.launch(AttachmentGalleryExternal.chooser(mimeTypes, slots, getString(R.string.attachment_gallery_open_with)));
		} catch (android.content.ActivityNotFoundException | SecurityException e) {
			externalPending = false; updateSelection(); ClickableToast.show(R.string.attachment_gallery_no_picker);
		}
	}

	private boolean deliverExternal() {
		if (finishing || externalReady == null || !isAdded() || getParentFragmentManager().isStateSaved()) return false;
		Bundle ready = externalReady;
		externalReady = null; finishing = true;
		cancelPreparation();
		getParentFragmentManager().setFragmentResult(RESULT, ready);
		dismiss();
		return true;
	}

	/** Rotation keeps the stage alive; only the final import can take ownership from the picker. */
	public static final class SessionOwner extends ViewModel {
		private Context app;
		private String id;
		private boolean transferred;
		void bind(Context context, String session) {
			if (id != null) return;
			app = context.getApplicationContext();
			id = session;
			AttachmentGalleryStage.open(app, id);
		}
		@Override protected void onCleared() {
			if (app != null && !transferred) AttachmentGalleryStage.close(app, id);
		}
	}
	private ThemeEngine.Theme theme;

	@Override public void onCreate(Bundle state) {
		CrashReports.record(CrashReports.Event.ATTACHMENT_GALLERY_OPEN);
		super.onCreate(state);
		session = requireArguments().getString(AttachmentGalleryStage.SESSION);
		if (!AttachmentGalleryStage.validId(session)) {
			// Covers a picker restored across an app update from an older saved argument bundle.
			session = UUID.randomUUID().toString();
			requireArguments().putString(AttachmentGalleryStage.SESSION, session);
		}
		owner = new ViewModelProvider(this).get(SessionOwner.class);
		owner.bind(requireContext(), session);
		mimeTypes = requireArguments().getStringArrayList(MIME_TYPES);
		slots = requireArguments().getInt(SLOTS);
		existing = state != null && state.containsKey(EXISTING) ? state.getBundle(EXISTING) : requireArguments().getBundle(EXISTING);
		if (existing == null) existing = new Bundle();
		images = AttachmentGalleryMedia.supports(mimeTypes, "image");
		videos = AttachmentGalleryMedia.supports(mimeTypes, "video")
				|| AttachmentGalleryMedia.canOfferVideoConversion(mimeTypes);
		showDownloadsFolders = Preferences.getAttachmentGalleryDownloadsView() == Preferences.AttachmentGalleryDownloadsView.FOLDERS;
		showCachedMedia = Preferences.isAttachmentGalleryCachedMediaEnabled();
		if (state != null) {
			album = state.getString(ALBUM);
			downloadsFolderKey = showDownloadsFolders ? state.getString(DOWNLOADS_FOLDER) : null;
			mediaRequested = state.getBoolean(MEDIA_REQUESTED);
			downloadsRequested = state.getBoolean(DOWNLOADS_REQUESTED);
			cacheRequested = showCachedMedia && state.getBoolean(CACHE_REQUESTED);
			wasExpanded = state.getBoolean("expanded");
			if (state.getBundle(AttachmentGalleryStage.EDITS) != null) edits = state.getBundle(AttachmentGalleryStage.EDITS);
			pendingEditor = state.getBundle("pendingEditor");
			externalPending = state.getBoolean("externalPending");
			externalReady = state.getBundle("externalReady");
			ArrayList<String> selection = state.getStringArrayList(SELECTION);
			if (selection != null) selected.addAll(selection);
			gridState = androidx.core.os.BundleCompat.getParcelable(state, GRID_STATE, Parcelable.class);
		} else {
			var start = Preferences.getAttachmentGalleryStart();
			album = switch (start) {
				case ALL_MEDIA -> null;
				case DOWNLOADS -> AttachmentGalleryAlbums.DOWNLOADS;
				case LAST_ALBUM -> Preferences.getAttachmentGalleryLastAlbum();
			};
			if (start == Preferences.AttachmentGalleryStart.LAST_ALBUM && isDownloadsAlbum() && showDownloadsFolders) {
				downloadsFolderKey = Preferences.getAttachmentGalleryLastDownloadsFolder();
			}
		}
		if (!showCachedMedia && isCachedMediaAlbum()) {
			album = null;
			gridState = null;
		}
	}

	@NonNull @Override public Dialog onCreateDialog(Bundle state) {
		Context context = requireContext();
		theme = ThemeEngine.getTheme(context);
		sizes = new AttachmentGalleryLabels.Sizes(context);
		libraryExecutor = Executors.newSingleThreadExecutor();
		previewExecutor = Executors.newSingleThreadExecutor();
		thumbnails = new AttachmentGalleryThumbnails(context, main, state == null ? requireArguments().getLong(OPENED_AT) : 0);
		thumbnailAlbumSize = 0;
		BottomSheetDialog dialog = new BottomSheetDialog(new ContextThemeWrapper(context,
				R.style.Theme_Slooop_PhotoFileOptions), R.style.AttachmentGalleryDialogTheme) {
			@Override public void cancel() {
				// An outside tap or a programmatic dismissal must also work from the expanded state.
				getBehavior().setHideable(true);
				super.cancel();
			}
		};
		AppSecurity.protectDialog(dialog);
		if (dialog.getWindow() != null && dialog.getWindow().getDecorView() instanceof ViewGroup decor)
			flight = new AttachmentGalleryFlight(decor);
		getChildFragmentManager().registerFragmentLifecycleCallbacks(viewerCallbacks, false);
		FrameLayout content = new FrameLayout(context);
		chrome = content;
		viewport = new FrameLayout(context); // Clips drawing AND input above the compact grip.
		grid = new RecyclerView(context) {
			@Override public void onDescendantInvalidated(@NonNull View child, @NonNull View target) {
				super.onDescendantInvalidated(child, target);
				if (header != null && header.getVisibility() == View.VISIBLE) header.invalidate();
			}
		};
		grid.setItemAnimator(null);
		grid.setClipToPadding(false);
		grid.setPadding(0, dp(56), 0, dp(2)); // updated for the actual window once, not per drag frame
		layout = new GridLayoutManager(context, 3);
		grid.setLayoutManager(layout);
		grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
			if (r - l == or - ol || layout == null) return;
			int w = r - l - v.getPaddingLeft() - v.getPaddingRight();
			int count = w < dp(258) ? 2 : w < dp(480) ? 3 : Math.max(4, w / dp(128));
			if (count != layout.getSpanCount()) layout.setSpanCount(count);
		});
		adapter = new MediaAdapter();
		grid.setAdapter(adapter);
		viewport.addView(grid, new FrameLayout.LayoutParams(-1, -1));
		content.addView(viewport, new FrameLayout.LayoutParams(-1, -1));

		messagePanel = new LinearLayout(context);
		messagePanel.setOrientation(LinearLayout.VERTICAL);
		messagePanel.setGravity(Gravity.CENTER);
		messagePanel.setPadding(dp(16), 0, dp(16), 0);
		status = new TextView(context);
		status.setGravity(Gravity.CENTER);
		InterfaceAppearance.standardDescription(status);
		messagePanel.addView(status, -1, -2);
		accessButton = button(R.string.attachment_gallery_allow, false);
		accessButton.setOnClickListener(v -> {
			if (isDownloadsAlbum()) {
				((FragmentHandler) requireActivity()).requestStorage();
			} else {
				requestAccess.launch(AttachmentGalleryMedia.permissions(images, videos));
			}
		});
		messagePanel.addView(accessButton);
		systemButton = button(R.string.attachment_gallery_system, false);
		systemButton.setOnClickListener(v -> finishWith(SYSTEM_PHOTOS));
		messagePanel.addView(systemButton);
		content.addView(messagePanel, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
		setStatus(R.string.processing_data__ellipsis);

		android.widget.ProgressBar spinner = new android.widget.ProgressBar(context);
		spinner.setContentDescription(getString(R.string.processing_data__ellipsis));
		spinner.setVisibility(View.GONE);
		preparing = spinner;
		content.addView(spinner, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));

		grab = new FrameLayout(context);
		grab.setFocusable(true);
		grab.setContentDescription(getString(R.string.attachment_gallery_expand));
		grab.setOnClickListener(v -> {
			if (!finishing) behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
		});
		View handle = new View(context);
		handle.setBackground(rounded(theme.meta, 2));
		handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		grab.addView(handle, new FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER));
		// The grip never steals the first thumbnail's tap or its numbered selection target.
		content.addView(grab, new FrameLayout.LayoutParams(dp(84), dp(24), Gravity.TOP | Gravity.CENTER_HORIZONTAL));

		header = new AttachmentGalleryHeader(context, theme, viewport, grid, this::backInSheet, this::showAlbums, this::showGalleryMenu);
		content.addView(header, new FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP));
		grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
			@Override public void onScrolled(@NonNull RecyclerView v, int dx, int dy) {
				if (header != null && header.getVisibility() == View.VISIBLE) header.invalidate();
				if (dy != 0) thumbnailScrollDirection = Integer.signum(dy);
				scheduleThumbnails();
			}

			@Override public void onScrollStateChanged(@NonNull RecyclerView v, int state) {
				scheduleThumbnails();
			}
		});

		scrubber = new AttachmentGalleryScrubber(content, grid, layout, theme,
				p -> {
					var item = adapter != null ? adapter.mediaAt(p) : null;
					return item != null ? item.added() : 0;
				},
				this::scheduleThumbnails);
		attachButtonOnRight = Preferences.getAttachmentGalleryAttachSide() == Preferences.AttachmentGalleryAttachSide.RIGHT;
		selectionBar = new AttachmentSelectionBar(context, attachButtonOnRight);
		selectionBar.setVisibility(View.GONE);
		attachButton = selectionBar.attach;
		attachButton.setOnClickListener(v -> finishWith(SELECTION));
		selectionBar.review.setOnClickListener(v -> showSelected());
		selectionBar.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
			if (b-t != ob-ot && chrome != null) paintSheet(slide);
		});
		ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
			updateWindowGeometry();
			updateAttachActionPosition();
			paintSheet(slide);
			return insets;
		});
		dialog.setContentView(content);
		behavior = dialog.getBehavior();
		behavior.setMaxWidth(dp(720)); behavior.setFitToContents(true); behavior.setSkipCollapsed(false);
		dialog.setDismissWithAnimation(InterfaceMotion.isEnabled() && InterfaceMotion.duration(180) > 0);
		dialog.setOnShowListener(v -> {
			FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
			if (sheet == null) return;
			sheetView = sheet;
			View host = (View) sheet.getParent();
			sheet.setBackgroundColor(Color.TRANSPARENT);
			panelShape = rounded(theme.window, 0); radiusPx = -1;
			content.setBackground(panelShape); content.setClipToOutline(true);
			ViewGroup.LayoutParams sz = sheet.getLayoutParams(); sz.height = -1; sheet.setLayoutParams(sz);
			if (dialog.getWindow() != null && dialog.getWindow().getDecorView() instanceof ViewGroup decor) {
				installAttachAction(decor, context);
			}
			behavior.addBottomSheetCallback(sheetObserver);
			host.addOnLayoutChangeListener(hostSizeListener);
			content.getViewTreeObserver().addOnPreDrawListener(positionObserver);
			resizeSheet(host, true);
			androidx.core.view.OneShotPreDrawListener.add(content, () -> {
				updateAttachActionPosition();
				paintSheet(slide);
			});
			content.addOnLayoutChangeListener((x,l,t,r,b,ol,ot,or,ob) -> {
				updateAttachActionPosition();
				paintSheet(slide);
			});
			if (android.os.Build.VERSION.SDK_INT >= 34) {
				sheetBack = AttachmentGallerySheetBack.register(dialog, sheet, viewport, attachActionLayer,
						this::sheetBackRoute, this::backInSheet, moving -> {
							rootBackMotion = moving;
							if (!moving) { paintSheet(slide); updateAttachActionPosition(); }
						});
				removeBack = sheetBack::unregister;
			} else if (android.os.Build.VERSION.SDK_INT >= 33) removeBack = registerSheetBack(dialog, this::backInSheet);
			else dialog.getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
				@Override public void handleOnBackPressed() { backInSheet(); }
			});
			if (dialog.getWindow() != null && (!InterfaceMotion.isEnabled() || InterfaceMotion.duration(180) == 0))
				dialog.getWindow().setWindowAnimations(0);
			ViewCompat.requestApplyInsets(content);
		});
		if (dialog.getWindow() != null)
			dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
		updateSelection();
		return dialog;
	}

	// Some IMEs move the host without a layout or a BottomSheet slide callback.
	private final ViewTreeObserver.OnPreDrawListener positionObserver = () -> {
		if (chrome != null && sheetView != null && sheetView.getParent() instanceof View host) {
			host.getLocationOnScreen(screenXY);
			int hy = screenXY[1];
			chrome.getLocationOnScreen(screenXY);
			if (hy != lastHostY || screenXY[1] != lastChromeY) {
				paintSheet(slide);
				updateAttachActionPosition();
			}
		}
		sampleThumbnailPresentation();
		return true;
	};

	private final View.OnLayoutChangeListener hostSizeListener = (v,l,t,r,b,ol,ot,or,ob) -> {
		if (r-l != or-ol || b-t != ob-ot) {
			if (android.os.Build.VERSION.SDK_INT >= 34 && sheetBack != null) sheetBack.geometryChanged();
			resizeSheet(v, false);
		}
	};

	private final BottomSheetBehavior.BottomSheetCallback sheetObserver = new BottomSheetBehavior.BottomSheetCallback() {
		@Override public void onSlide(@NonNull View v, float offset) { paintSheet(offset); }
		@Override public void onStateChanged(@NonNull View v, int state) {
			if (state == BottomSheetBehavior.STATE_EXPANDED || state == BottomSheetBehavior.STATE_COLLAPSED) {
				wasExpanded = state == BottomSheetBehavior.STATE_EXPANDED;
				// A drag beginning at full size must settle at the compact stop first.
				if (behavior != null) behavior.setHideable(!compactPossible || !wasExpanded);
				paintSheet(wasExpanded ? 1f : 0f);
			} else if (state == BottomSheetBehavior.STATE_DRAGGING && albumPopup != null) albumPopup.dismiss();
		}
	};

	private void resizeSheet(View host, boolean first) {
		if (behavior == null || chrome == null) return;
		int h = host.getHeight(), w = host.getWidth();
		if (h <= 0 || w <= 0) { if (first) host.post(() -> { if (chrome != null && host.getHeight() > 0) resizeSheet(host, true); }); return; }
		updateWindowGeometry();
		boolean before = compactPossible;
		compactPossible = h >= dp(400) && (h >= w || h >= dp(600));
		behavior.setSkipCollapsed(!compactPossible);
		if (!compactPossible || first) behavior.setHideable(!compactPossible || !wasExpanded);
		behavior.setPeekHeight(compactPossible ? Math.round(h * .67f) : h, false);
		if (first || before != compactPossible) {
			behavior.setState(!compactPossible || wasExpanded ? BottomSheetBehavior.STATE_EXPANDED : BottomSheetBehavior.STATE_COLLAPSED);
			paintSheet(!compactPossible || wasExpanded ? 1f : 0f);
		} else paintSheet(slide);
	}

	private void updateWindowGeometry() {
		Dialog dialog = getDialog();
		if (dialog == null || dialog.getWindow() == null) return;
		WindowMetrics metrics = dialog.getWindow().getWindowManager().getCurrentWindowMetrics();
		Rect oldBounds = new Rect(windowBounds);
		int oldTop = insetTop, oldBottom = insetBottom, oldLeft = insetLeft, oldRight = insetRight;
		windowBounds.set(metrics.getBounds());
		var insets = metrics.getWindowInsets();
		var bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
		insetTop = bars.top; insetLeft = bars.left; insetRight = bars.right;
		int navigationBottom = insets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()
				| android.view.WindowInsets.Type.displayCutout()).bottom;
		insetBottom = Math.max(navigationBottom, insets.getInsets(android.view.WindowInsets.Type.mandatorySystemGestures()).bottom);
		if (android.os.Build.VERSION.SDK_INT >= 34 && sheetBack != null
				&& (!oldBounds.equals(windowBounds) || oldTop != insetTop || oldBottom != insetBottom
				|| oldLeft != insetLeft || oldRight != insetRight)) sheetBack.geometryChanged();
	}

	private void installAttachAction(ViewGroup decor, Context context) {
		if (attachActionLayer != null) return;
		// Keep the action outside the sheet's moving bounds and Material's status-bar padding.
		attachActionLayer = new FrameLayout(context);
		attachActionLayer.setVisibility(View.INVISIBLE);
		int gravity = attachButtonOnRight ? Gravity.RIGHT : Gravity.LEFT;
		FrameLayout.LayoutParams action = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | gravity);
		action.setMargins(dp(12), 0, dp(12), dp(10));
		attachActionLayer.addView(selectionBar, action);
		attachActionLayer.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> updateAttachActionPosition());
		decor.addView(attachActionLayer, new ViewGroup.LayoutParams(-1, -1));
	}

	private void updateAttachActionPosition() {
		if (rootBackMotion) return;
		FrameLayout layer = attachActionLayer;
		if (layer == null || chrome == null || layer.getHeight() == 0 || chrome.getWidth() == 0
				|| windowBounds.isEmpty()) return;
		layer.getLocationOnScreen(screenXY);
		int left = screenXY[0];
		int right = left + layer.getWidth();
		int bottom = screenXY[1] + layer.getHeight();
		chrome.getLocationOnScreen(screenXY);
		selectionBar.setWindowLimit(chrome.getWidth() - chrome.getPaddingLeft() - chrome.getPaddingRight() - dp(24));
		if (attachButtonOnRight) {
			int contentRight = screenXY[0] + chrome.getWidth() - chrome.getPaddingRight();
			selectionBar.setTranslationX(Math.min(0, contentRight - right));
		} else {
			int contentLeft = screenXY[0] + chrome.getPaddingLeft();
			selectionBar.setTranslationX(Math.max(0, contentLeft - left));
		}
		selectionBar.setTranslationY(-Math.max(0, bottom - (windowBounds.bottom - insetBottom)));
		paintAttachAction();
	}

	private void paintAttachAction() {
		if (attachActionLayer == null || attachActionLayer.getHeight() == 0 || windowBounds.isEmpty()) return;
		// Keep the position fixed while changing size and fade out only when dragging to dismiss.
		float alpha = 1f + Math.max(-1f, Math.min(0f, slide));
		attachActionLayer.setAlpha(alpha);
		attachActionLayer.setVisibility(alpha > 0f ? View.VISIBLE : View.INVISIBLE);
	}

	private void paintSheet(float offset) {
		slide = offset;
		if (rootBackMotion) return;
		if (chrome == null || sheetView == null || sheetView.getParent() == null || windowBounds.isEmpty()) return;
		float p = Math.max(0f, Math.min(1f, offset));
		View host = (View) sheetView.getParent();
		host.getLocationOnScreen(screenXY);
		lastHostY = screenXY[1];
		int safeTopEdge = Math.max(lastHostY, windowBounds.top + insetTop);
		int hostBottom = lastHostY + host.getHeight();
		int safeBottomEdge = Math.min(hostBottom, windowBounds.bottom - insetBottom);
		chrome.getLocationOnScreen(screenXY);
		lastChromeY = screenXY[1];
		int safeTop = Math.max(0, safeTopEdge - lastChromeY); // only the actual overlap, in content coordinates
		int contentBottom = lastChromeY + chrome.getHeight();
		if (chrome.getWidth() > 0) {
			int left = Math.max(0, windowBounds.left + insetLeft - screenXY[0]);
			int right = Math.max(0, screenXY[0] + chrome.getWidth() - windowBounds.right + insetRight);
			if (chrome.getPaddingLeft() != left || chrome.getPaddingRight() != right)
				chrome.setPadding(left, 0, right, 0);
		}
		int coveredBottom = Math.max(0, contentBottom - safeBottomEdge);
		int radius = Math.round(dp(20) * (1 - p));
		if (panelShape != null && radius != radiusPx) {
			radiusPx = radius;
			for (int i = 0; i < 4; i++) radii[i] = radius;
			panelShape.setCornerRadii(radii); chrome.invalidateOutline();
		}
		int full = header.rowHeight(host.getWidth(), host.getHeight());
		ViewGroup.LayoutParams hp = header.getLayoutParams();
		if (hp.height != full) { hp.height = full; header.setLayoutParams(hp); }
		header.setTranslationY(safeTop);
		// Hysteresis keeps a slow drag near the top from restarting the same fade.
		boolean showHeader = p >= (header.targetShown() ? .76f : .86f);
		header.present(showHeader, selected.isEmpty() && !externalPending && !finishing);
		grab.setTranslationY(safeTop); grab.setAlpha(1f - p);
		grab.setVisibility(showHeader ? View.INVISIBLE : View.VISIBLE);

		int band = Math.round(dp(24) * (1f - p));
		int reveal = Math.round(full * p);
		int head = safeTop + band + reveal;
		viewport.setTranslationY(safeTop + band);
		// Padding is scrollable; the compact band's viewport is not. The two moves
		// cancel at the first row and never reposition the adapter during a gesture.
		int gridOffset = head - full;
		int bottom = grid.getPaddingBottom();
		int actionSpace = selected.isEmpty() ? dp(2) : Math.max(dp(56), selectionBar.getHeight()) + dp(18);
		int state = behavior.getState();
		if (state == BottomSheetBehavior.STATE_COLLAPSED || state == BottomSheetBehavior.STATE_EXPANDED) {
			int gridCoveredBottom = Math.max(0, contentBottom + gridOffset - safeBottomEdge);
			int maxPadding = Math.max(0, grid.getHeight() - full - dp(48));
			bottom = Math.min(gridCoveredBottom + actionSpace, maxPadding);
		}
		setGridPadding(full, bottom);
		grid.setTranslationY(reveal - grid.getPaddingTop());
		if (header.getVisibility() == View.VISIBLE) header.invalidate();

		paintAttachAction();
		messagePanel.setTranslationY((safeTop - coveredBottom) / 2f);
		preparing.setTranslationY((safeTop - coveredBottom) / 2f);
		int foot = hostBottom - safeBottomEdge + actionSpace;
		scrubber.geometry(p > .98f, head + dp(16), foot + dp(6));
		// Moving the sheet can reveal another row without scrolling the RecyclerView.
		if (!thumbnailUpdatePosted && !findThumbnailRange().equals(thumbnailRange)) scheduleThumbnails();
	}

	private final Runnable retryPadding = () -> {
		paddingPosted = false;
		if (grid != null) paintSheet(slide);
	};

	private void setGridPadding(int top, int bottom) {
		if (grid.getPaddingBottom() == bottom && grid.getPaddingTop() == top) return;
		if (grid.isComputingLayout()) {
			if (!paddingPosted) { paddingPosted = true; grid.postOnAnimation(retryPadding); }
			return;
		}
		int oldTop = grid.getPaddingTop();
		boolean preserveAnchor = gridState == null && !grid.hasPendingAdapterUpdates();
		int position = preserveAnchor ? layout.findFirstVisibleItemPosition() : RecyclerView.NO_POSITION;
		View anchor = position != RecyclerView.NO_POSITION ? layout.findViewByPosition(position) : null;
		int offset = anchor != null ? layout.getDecoratedTop(anchor) - oldTop : 0;
		grid.setPadding(0, top, 0, bottom);
		if (anchor != null) layout.scrollToPositionWithOffset(position, offset);
	}

	@androidx.annotation.RequiresApi(33)
	private static Runnable registerSheetBack(Dialog dialog, Runnable back) {
		var dispatcher = dialog.getOnBackInvokedDispatcher();
		android.window.OnBackInvokedCallback callback = back::run;
		dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
		return () -> dispatcher.unregisterOnBackInvokedCallback(callback);
	}

	record BackRoute(String album, String folder) {}

	private BackRoute sheetBackRoute() {
		if (finishing || albumPopup != null && albumPopup.isShowing()) return null;
		var folder = currentDownloadsFolder();
		return new BackRoute(album, folder != null && folder.parentKey != null ? folder.key : null);
	}

	private void backInSheet() {
		if (finishing) return;
		if (albumPopup != null && albumPopup.isShowing()) { albumPopup.dismiss(); return; }
		var folder = currentDownloadsFolder();
		if (folder != null && folder.parentKey != null) {
			openDownloadsFolder(folder.parentKey);
			return;
		}
		Dialog dialog = getDialog();
		if (dialog == null) return;
		finishing = true;
		cancelPreparation();
		if (flight != null) flight.clear();
		dialog.cancel();
	}

	@Override public void onResume() {
		super.onResume();
		if (thumbnails != null) thumbnails.setResumed(true);
		if (!deliverExternal()) refreshLibrary();
	}

	@Override public void onStart() {
		super.onStart();
		Preferences.PREFERENCES.register(downloadFolderChanged);
	}

	@Override public void onSaveInstanceState(@NonNull Bundle state) {
		super.onSaveInstanceState(state);
		state.putBundle(EXISTING, existing);
		state.putString(ALBUM, album);
		state.putString(DOWNLOADS_FOLDER, downloadsFolderKey);
		state.putBoolean(MEDIA_REQUESTED, mediaRequested);
		state.putBoolean(DOWNLOADS_REQUESTED, downloadsRequested);
		state.putBoolean(CACHE_REQUESTED, cacheRequested);
		state.putBoolean("expanded", wasExpanded);
		state.putBundle(AttachmentGalleryStage.EDITS, new Bundle(edits));
		state.putBundle("pendingEditor", pendingEditor);
		state.putBoolean("externalPending", externalPending);
		state.putBundle("externalReady", externalReady);
		state.putStringArrayList(SELECTION, new ArrayList<>(selected));
		state.putParcelable(GRID_STATE, gridState != null ? gridState : layout != null ? layout.onSaveInstanceState() : null);
	}

	@Override public void onStop() {
		Preferences.PREFERENCES.unregister(downloadFolderChanged);
		closeThumbnailPresentation();
		if (thumbnails != null) thumbnails.setResumed(false);
		cancelPreparation();
		openAlbumsAfterLoad = false;
		if (scrubber != null) scrubber.reset();
		if (flight != null && flight.leaving()) flight.clear();
		super.onStop();
	}

	private void onPreferenceChanged(String key) {
		if (!Preferences.KEY_DOWNLOAD_URI_TREE.equals(key) || !downloadsRequested || !isResumed() || grid == null) return;
		downloadsLibrary = null;
		downloadsFolderKey = null;
		Preferences.setAttachmentGalleryLastDownloadsFolder(null);
		if (isDownloadsAlbum()) {
			gridState = null;
			adapter.replace(List.of());
			layout.scrollToPositionWithOffset(0, 0);
		}
		refreshLibrary(false);
	}

	@Override public void onDestroyView() {
		cancelPreparation();
		closeThumbnailPresentation();
		getChildFragmentManager().unregisterFragmentLifecycleCallbacks(viewerCallbacks);
		if (removeBack != null) { removeBack.run(); removeBack = null; }
		sheetBack = null; rootBackMotion = false;
		if (albumPopup != null) { albumPopup.dismiss(); albumPopup = null; }
		if (sheetView != null && sheetView.getParent() instanceof View host) host.removeOnLayoutChangeListener(hostSizeListener);
		if (behavior != null) behavior.removeBottomSheetCallback(sheetObserver);
		if (scrubber != null) scrubber.dispose();
		if (flight != null) flight.clear();
		if (attachActionLayer != null && attachActionLayer.getParent() instanceof ViewGroup parent) {
			parent.removeView(attachActionLayer);
		}
		attachActionLayer = null;
		selectionBar = null;
		if (chrome != null && chrome.getViewTreeObserver().isAlive())
			chrome.getViewTreeObserver().removeOnPreDrawListener(positionObserver);
		if (grid != null) grid.removeCallbacks(retryPadding);
		if (header != null) header.dispose();
		paddingPosted = false; viewport = null;
		lastHostY = lastChromeY = Integer.MIN_VALUE;
		flight = null; returning = false; behavior = null; scrubber = null; chrome = null; sheetView = null; panelShape = null;
		grab = null; header = null; messagePanel = null; status = null; attachButton = null;
		accessButton = null; systemButton = null;
		if (previewExecutor != null) previewExecutor.shutdownNow();
		previewExecutor = null;
		preparing = null;
		if (query != null) query.cancel();
		query = null;
		albums = null;
		mediaLibrary = downloadsLibrary = cacheLibrary = null;
		RecyclerView oldGrid = grid;
		grid = null;
		if (oldGrid != null) {
			oldGrid.removeCallbacks(updateThumbnails);
			oldGrid.setAdapter(null);
		}
		thumbnailUpdatePosted = false;
		thumbnailRange = ThumbnailRange.EMPTY;
		layout = null;
		adapter = null;
		if (libraryExecutor != null) libraryExecutor.shutdownNow();
		libraryExecutor = null;
		if (thumbnails != null) thumbnails.close();
		thumbnails = null;
		super.onDestroyView();
	}

	private void refreshLibrary() {
		refreshLibrary(true);
	}

	private void refreshLibrary(boolean reload) {
		if (finishing || grid == null || libraryExecutor == null) return;
		cancelPreparation();
		Context context = requireContext().getApplicationContext();
		boolean partial = AttachmentGalleryMedia.hasPartialAccess(context);
		boolean canReadImages = images && AttachmentGalleryMedia.hasFullAccess(context, false);
		boolean canReadVideos = videos && AttachmentGalleryMedia.hasFullAccess(context, true);
		needsAccess = images && !canReadImages || videos && !canReadVideos;
		boolean canBrowse = partial || canReadImages || canReadVideos;
		mediaRequested |= !isDownloadsAlbum() && !isCachedMediaAlbum();
		downloadsRequested |= isDownloadsAlbum();
		cacheRequested |= showCachedMedia && isCachedMediaAlbum();
		Library currentMedia = mediaLibrary;
		Library currentDownloads = downloadsLibrary;
		Library currentCache = cacheLibrary;
		boolean readMedia = mediaRequested && (reload || currentMedia == null);
		boolean readDownloads = downloadsRequested && (reload || currentDownloads == null);
		boolean readCache = cacheRequested && (reload || currentCache == null);
		if (albumPopup != null) { albumPopup.dismiss(); albumPopup = null; }
		if (query != null) query.cancel();
		if (readMedia && needsAccess && thumbnails != null) thumbnails.clearMediaStoreMemory();
		if (!isDownloadsAlbum() && !isCachedMediaAlbum() && (needsAccess || !canBrowse)) {
			// The visible set may have shrunk while we were away.
			if (gridState == null && adapter.getItemCount() > 0) gridState = layout.onSaveInstanceState();
			if (flight != null) flight.clear();
			adapter.replace(List.of());
		}
		if (isDownloadsAlbum()) {
			header.setAlbum(getString(R.string.attachment_gallery_downloads), false);
		} else if (isCachedMediaAlbum()) {
			header.setAlbum(getString(R.string.cached_media), false);
		} else {
			header.setAvailable(false);
		}
		attachButton.setEnabled(false);
		selectionBar.review.setEnabled(false);
		CancellationSignal signal = new CancellationSignal();
		query = signal;
		syncReview();
		setStatus(adapter.getItemCount() == 0 ? R.string.processing_data__ellipsis : 0);
		libraryExecutor.execute(() -> {
			if (signal.isCanceled()) return;
			Library media = readMedia ? readMediaLibrary(context, canBrowse, canReadImages || partial && images,
					canReadVideos || partial && videos, signal) : currentMedia;
			if (signal.isCanceled()) return;
			Library downloads = readDownloads ? readDownloadsLibrary(context, signal) : currentDownloads;
			if (signal.isCanceled()) return;
			Library cached = readCache ? readCachedLibrary(signal) : currentCache;
			if (signal.isCanceled()) return;
			AttachmentGalleryAlbums indexed = new AttachmentGalleryAlbums(context,
					media != null ? media.items() : null, downloads != null ? downloads.items() : null,
					showCachedMedia, cached != null ? cached.items() : null);
			main.post(() -> {
				if (grid != null && query == signal && !signal.isCanceled()) updateLibraries(media, downloads, cached, indexed);
			});
		});
	}

	private Library readMediaLibrary(Context context, boolean canBrowse, boolean canReadImages, boolean canReadVideos,
			CancellationSignal signal) {
		if (!canBrowse) return new Library(List.of(), R.string.attachment_gallery_access_hint);
		try {
			return new Library(AttachmentGalleryMedia.read(context, mimeTypes, canReadImages, canReadVideos, signal),
					R.string.attachment_gallery_empty);
		} catch (RuntimeException e) {
			return new Library(List.of(), R.string.attachment_gallery_unavailable);
		}
	}

	private Library readDownloadsLibrary(Context context, CancellationSignal signal) {
		try {
			Uri tree = Preferences.getDownloadUriTree(context);
			if (tree != null) {
				var downloads = AttachmentGalleryMedia.readDownloads(context, tree, mimeTypes, signal);
				return new Library(downloads.items(), R.string.attachment_gallery_empty, downloads);
			}
		} catch (RuntimeException e) {
			// The provider or its grant may have disappeared while reading the folder.
		}
		return new Library(List.of(), R.string.attachment_gallery_downloads_unavailable);
	}

	private Library readCachedLibrary(CancellationSignal signal) {
		try {
			return new Library(AttachmentGalleryMedia.readCached(mimeTypes, signal), R.string.attachment_gallery_empty);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (IOException | RuntimeException e) {
			// Cache can be cleared or become unavailable while opening the album.
		}
		return new Library(List.of(), R.string.attachment_gallery_unavailable);
	}

	private void updateLibraries(Library media, Library downloads, Library cached, AttachmentGalleryAlbums indexed) {
		query = null;
		mediaLibrary = media;
		downloadsLibrary = downloads;
		cacheLibrary = cached;
		albums = indexed;
		if (downloadsFolderKey != null && downloads != null && downloads.downloads() != null
				&& downloads.downloads().folder(downloadsFolderKey) == null) {
			downloadsFolderKey = null;
			Preferences.setAttachmentGalleryLastDownloadsFolder(null);
			gridState = null;
			if (scrubber != null) scrubber.reset();
		}
		if (!mediaQueryFailed() && album != null && albums.get(album) == null) {
			// Old saved states used an unprefixed MediaStore bucket ID.
			album = albums.get("bucket:" + album) != null ? "bucket:" + album : null;
			gridState = null;
			if (scrubber != null) scrubber.reset();
		}

		var wanted = new HashSet<>(selected);
		var screen = getChildFragmentManager().findFragmentByTag(AttachmentSelectionReview.TAG);
		if (screen instanceof AttachmentSelectionReview review) review.addPageKeys(wanted);
		reviewItems.clear();
		if (!wanted.isEmpty() || !edits.isEmpty()) {
			HashSet<String> available = new HashSet<>();
			for (Library lib : new Library[]{media, downloads, cached}) if (lib != null) for (var item : lib.items()) {
				String key = item.uri().toString(); available.add(key);
				if (wanted.contains(key)) reviewItems.put(key, item);
			}
			selected.removeIf(key -> !keepSelection(key, available));
			selected.removeAll(existing.keySet());
			for (String key : new HashSet<>(edits.keySet())) if (!keepSelection(key, available)) edits.remove(key);
		}
		renderAlbum();
		if (openAlbumsAfterLoad) {
			openAlbumsAfterLoad = false;
			if (isResumed()) showAlbums();
		}
	}

	private boolean keepSelection(String key, HashSet<String> available) {
		// An unexpected MediaStore failure does not prove that the selected file was removed.
		return available.contains(key) || mediaQueryFailed() && isMediaStoreUri(key);
	}

	private boolean mediaQueryFailed() {
		return mediaLibrary != null && mediaLibrary.emptyMessage() == R.string.attachment_gallery_unavailable;
	}

	private static boolean isMediaStoreUri(String key) {
		return MediaStore.AUTHORITY.equals(Uri.parse(key).getAuthority());
	}

	private boolean isCachedMediaAlbum() {
		return AttachmentGalleryAlbums.CACHED_MEDIA.equals(album);
	}

	private boolean isDownloadsAlbum() {
		return AttachmentGalleryAlbums.DOWNLOADS.equals(album);
	}

	private AttachmentGalleryMedia.Folder currentDownloadsFolder() {
		return isDownloadsAlbum() && showDownloadsFolders && downloadsLibrary != null && downloadsLibrary.downloads() != null
				? downloadsLibrary.downloads().folder(downloadsFolderKey) : null;
	}

	private void openDownloadsFolder(String key) {
		if (finishing || !isDownloadsAlbum() || !showDownloadsFolders || downloadsLibrary == null
				|| downloadsLibrary.downloads() == null) return;
		var folder = downloadsLibrary.downloads().folder(key);
		if (folder == null) return;
		String next = folder.parentKey != null ? folder.key : null;
		if (Objects.equals(downloadsFolderKey, next)) return;
		cancelPreparation();
		downloadsFolderKey = next;
		Preferences.setAttachmentGalleryLastAlbum(AttachmentGalleryAlbums.DOWNLOADS);
		Preferences.setAttachmentGalleryLastDownloadsFolder(next);
		gridState = null;
		thumbnailRange = ThumbnailRange.EMPTY;
		thumbnailScrollDirection = 1;
		if (scrubber != null) scrubber.reset();
		renderAlbum();
		layout.scrollToPositionWithOffset(0, 0);
	}

	private void renderAlbum() {
		var current = albums.get(album);
		var folder = currentDownloadsFolder();
		String label = folder != null && folder.parentKey != null ? folder.name
				: album == null || current == null ? getString(R.string.gallery) : current.label();
		header.setAlbum(label, true);
		Library library = isDownloadsAlbum() ? downloadsLibrary : isCachedMediaAlbum() ? cacheLibrary : mediaLibrary;
		List<AttachmentGalleryMedia.Item> shown = folder != null ? folder.items
				: library == null ? List.of() : isDownloadsAlbum() || isCachedMediaAlbum() ? library.items()
				: AttachmentGalleryAlbums.filter(library.items(), album);
		adapter.replace(shown, folder != null ? folder.children : List.of());
		setStatus(adapter.getItemCount() == 0 && library != null ? library.emptyMessage() : 0);
		if (gridState != null && adapter.getItemCount() > 0) {
			layout.onRestoreInstanceState(gridState);
			gridState = null;
		}
		updateSelection();
	}

	private void setStatus(int message) {
		messagePanel.setVisibility(message == 0 ? View.GONE : View.VISIBLE);
		if (message != 0) status.setText(message);
		boolean fallback = message != 0 && message != R.string.processing_data__ellipsis;
		boolean downloads = isDownloadsAlbum();
		boolean chooseDownloads = message == R.string.attachment_gallery_downloads_unavailable;
		accessButton.setText(downloads ? R.string.attachment_gallery_choose_downloads
				: message == R.string.attachment_gallery_access_hint ? R.string.attachment_gallery_allow
				: R.string.attachment_gallery_change_access);
		accessButton.setVisibility(!isCachedMediaAlbum() && (downloads ? chooseDownloads : needsAccess && fallback) ? View.VISIBLE : View.GONE);
		systemButton.setVisibility(fallback ? View.VISIBLE : View.GONE);
	}

	private void showGalleryMenu() {
		if (finishing || externalPending || !selected.isEmpty() || header == null || !header.targetShown()
				|| (albumPopup != null && albumPopup.isShowing())) return;
		cancelPreparation();
		if (scrubber != null) scrubber.quiet();
		Context c = requireContext();
		Button row = button(R.string.attachment_gallery_open_with, false);
		row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
		row.setPadding(dp(16), 0, dp(16), 0); row.setMinWidth(dp(160));
		row.setBackgroundTintList(null);
		row.setBackground(new android.graphics.drawable.RippleDrawable(
				android.content.res.ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(theme.meta, 40)),
				rounded(theme.card, 16), null));
		android.widget.PopupWindow pop = new android.widget.PopupWindow(row, -2, -2, true);
		pop.setBackgroundDrawable(rounded(theme.card, 16)); pop.setElevation(dp(6)); pop.setOutsideTouchable(true);
		pop.setInputMethodMode(android.widget.PopupWindow.INPUT_METHOD_NOT_NEEDED);
		row.setOnClickListener(v -> { pop.dismiss(); launchExternal(); });
		albumPopup = pop;
		pop.showAsDropDown(header.moreAnchor(), 0, dp(4), Gravity.END);
	}

	private void showAlbums() {
		if (finishing || header == null || !header.targetShown() || albums == null || query != null
				|| (albumPopup != null && albumPopup.isShowing())) return;
		if (!mediaRequested) {
			mediaRequested = true;
			openAlbumsAfterLoad = true;
			refreshLibrary(false);
			return;
		}
		if (scrubber != null) scrubber.quiet();
		AttachmentGalleryThumbnails loader = thumbnails;
		if (loader == null) return;
		albumPopup = albums.popup(header.albumAnchor(), album, theme,
				(image, item) -> loader.showCover(image, AttachmentGalleryThumbnails.Source.media(item, dp(72)),
						item.video() && PostingFormDiagnostics.isRecording() ? new VideoFile(item.name(), -1) : null),
				loader::removeCover,
				id -> {
					Preferences.setAttachmentGalleryLastAlbum(id);
					if (Objects.equals(album, id)) {
						if (isDownloadsAlbum() && downloadsFolderKey != null) openDownloadsFolder(null);
						return;
					}
					cancelPreparation();
					album = id; gridState = null;
					downloadsFolderKey = null;
					if (isDownloadsAlbum() && showDownloadsFolders) Preferences.setAttachmentGalleryLastDownloadsFolder(null);
					if (scrubber != null) scrubber.reset();
					if (isDownloadsAlbum() && downloadsLibrary == null || isCachedMediaAlbum() && cacheLibrary == null) {
						adapter.replace(List.of());
						refreshLibrary(false);
					} else {
						renderAlbum();
					}
					layout.scrollToPositionWithOffset(0, 0);
				}, needsAccess ? () -> requestAccess.launch(AttachmentGalleryMedia.permissions(images, videos)) : null);
	}

	private void toggle(AttachmentGalleryMedia.Item item) {
		if (finishing) return;
		cancelPreparation();
		String key = item.uri().toString();
		if (existing.containsKey(key)) return;
		if (!selected.remove(key)) {
			if (selected.size() >= slots) { ClickableToast.show(R.string.files_limit_reached); return; }
			selected.add(key);
			reviewItems.put(key, item);
		} else if (getChildFragmentManager().findFragmentByTag(AttachmentSelectionReview.TAG) == null) {
			reviewItems.remove(key);
		}
		adapter.notifyItemRangeChanged(0, adapter.getItemCount(), SELECTION);
		updateSelection();
	}

	private void updateSelection() {
		if (grid == null || attachButton == null) return;
		boolean appear = !selected.isEmpty() && selectionBar.getVisibility() != View.VISIBLE && selectionBar.isAttachedToWindow();
		selectionBar.setVisibility(selected.isEmpty() ? View.GONE : View.VISIBLE);
		if (selected.isEmpty()) { selectionBar.animate().cancel(); selectionBar.setAlpha(1f); }
		else if (appear && InterfaceMotion.isEnabled() && InterfaceMotion.duration(150) > 0) {
			selectionBar.setAlpha(0f); selectionBar.animate().alpha(1f).setDuration(InterfaceMotion.duration(150)).start();
		}
		attachButton.setText(selected.isEmpty() ? getString(R.string.attachment_gallery_attach)
				: getString(R.string.attachment_gallery_attach_count, selected.size()));
		attachButton.setEnabled(canAttachSelection());
		selectionBar.review.setEnabled(canAttachSelection());
		syncReview();
		paintSheet(slide);
	}

	private void syncReview() {
		var f = getChildFragmentManager().findFragmentByTag(AttachmentSelectionReview.TAG);
		if (f instanceof AttachmentSelectionReview review) review.sync();
	}

	private void showSelected() {
		if (!isResumed() || finishing || (flight != null && flight.active()) || !canAttachSelection() || preparation != null || pendingEditor != null ||
				getChildFragmentManager().isStateSaved() || getChildFragmentManager().findFragmentByTag(AttachmentSelectionReview.TAG) != null) return;
		var pages = new ArrayList<Bundle>(selected.size());
		for (String key : selected) {
			var item = reviewItems.get(key);
			if (item == null) { ClickableToast.show(R.string.attachment_gallery_preview_unavailable); return; }
			Bundle row = new Bundle(), edit = edits.getBundle(key);
			row.putString("key",key); row.putString("name",item.name()); row.putBoolean("video",item.video());
			if (edit != null) row.putBundle("edit",new Bundle(edit));
			pages.add(row);
		}
		AttachmentSelectionReview.open(getChildFragmentManager(), session, pages);
	}

	boolean reviewContains(String key) { return selected.contains(key); }
	int reviewCount() { return selected.size(); }
	boolean reviewCanAttach() { return !finishing && grid != null && selected.size() <= slots && canAttachSelection(); }
	boolean reviewCanToggle(String key) {
		return !finishing && grid != null && query == null && !existing.containsKey(key)
				&& (selected.contains(key) || ((!isMediaStoreUri(key) || !mediaQueryFailed()) && reviewItems.containsKey(key)));
	}
	void reviewToggle(String key) {
		if (!reviewCanToggle(key)) return;
		if (selected.contains(key)) {
			selected.remove(key); adapter.notifyItemRangeChanged(0,adapter.getItemCount(),SELECTION); updateSelection();
		} else {
			var item = reviewItems.get(key); if (item != null) toggle(item);
		}
	}
	void confirmReview() { if (reviewCanAttach()) finishWith(SELECTION); }

	private boolean canAttachSelection() {
		return !selected.isEmpty() && query == null
				&& (!mediaQueryFailed() || selected.stream().noneMatch(AttachmentGalleryFragment::isMediaStoreUri));
	}

	private void finishWith(String action) {
		FragmentManager manager = getParentFragmentManager();
		if (finishing || manager.isStateSaved()) return;
		Bundle result = new Bundle();
		if (SELECTION.equals(action)) {
			if (!canAttachSelection() || selected.size() > slots) return;
			result.putStringArrayList(SELECTION, new ArrayList<>(selected));
			Bundle used = new Bundle();
			for (String key : selected) if (edits.containsKey(key)) used.putBundle(key, edits.getBundle(key));
			if (!used.isEmpty()) {
				result.putString(AttachmentGalleryStage.SESSION, session);
				result.putBundle(AttachmentGalleryStage.EDITS, used);
				owner.transferred = true;
			}
		} else {
			result.putBoolean(action, true);
		}
		finishing = true;
		cancelPreparation();
		manager.setFragmentResult(RESULT, result);
		dismiss();
	}

	private void cancelPreparation() {
		previewGeneration++;
		if (preparation != null) preparation.cancel(true);
		preparation = null;
		if (preparing != null) preparing.setVisibility(View.GONE);
	}

	private final FragmentManager.FragmentLifecycleCallbacks viewerCallbacks = new FragmentManager.FragmentLifecycleCallbacks() {
		@Override public void onFragmentDetached(@NonNull FragmentManager fm, @NonNull androidx.fragment.app.Fragment f) {
			if (f instanceof GalleryOverlay) returnToGrid();
		}
	};

	private ImageView visibleTile(String key) {
		if (grid == null || key == null) return null;
		for (int i = 0; i < grid.getChildCount(); i++)
			if (grid.getChildViewHolder(grid.getChildAt(i)) instanceof MediaTile tile && key.equals(tile.boundKey)) return tile.image;
		return null;
	}

	@Override public ImageView findAttachmentThumbnail(String key) {
		return visibleTile(key);
	}

	@Override public void finishVideoOpeningAnimation(String key) {
		if (flight != null && key.equals(flight.key())) flight.clear();
	}
	private void returnToGrid() {
		if (flight == null || !flight.active() || returning) return;
		returning = true;
		chrome.postOnAnimation(() -> resumeFlight(0));
	}
	private void resumeFlight(int tries) {
		if (flight == null || !flight.active() || !isAdded() || chrome == null) { returning = false; return; }
		ImageView tile = visibleTile(flight.key());
		if ((tile == null || grid.isLayoutRequested() || !(tile.getDrawable() instanceof android.graphics.drawable.BitmapDrawable))
				&& tries < 12 && chrome.isAttachedToWindow()) {
			chrome.postOnAnimation(() -> resumeFlight(tries + 1)); return;
		}
		returning = false; flight.back(tile);
	}

	private void showPreview(AttachmentGalleryMedia.Item item) {
		final String tag = GalleryOverlay.class.getName();
		if (finishing || !isResumed() || (flight != null && flight.active()) || pendingEditor != null || preparation != null || previewExecutor == null ||
				getChildFragmentManager().isStateSaved() || getChildFragmentManager().findFragmentByTag(tag) != null) return;
		if (item.video() && !PostingAttachmentsController.videoPreviewAllowed(true)) {
			ClickableToast.show(R.string.attachment_gallery_video_off);
			return;
		}
		final String key = item.uri().toString();
		Bundle info = existing.getBundle(key);
		if (info != null) {
			Bundle result = new Bundle();
			result.putString(OPEN_EXISTING, info.getString("id"));
			result.putString(OPEN_EXISTING_SOURCE, key);
			getParentFragmentManager().setFragmentResult(RESULT, result);
			return;
		}
		final Bundle edit = edits.getBundle(key);

		final Context app = requireContext().getApplicationContext();
		final int generation = ++previewGeneration;
		main.postDelayed(() -> {
			if (generation == previewGeneration && preparation != null && preparing != null) preparing.setVisibility(View.VISIBLE);
		}, 250);
		preparation = previewExecutor.submit(() -> {
			AttachmentGalleryPreview.Source prepared;
			try {
				prepared = AttachmentGalleryPreview.prepare(app, session, item, edit);
			} catch (IOException | RuntimeException e) { prepared = null; }
			final AttachmentGalleryPreview.Source source = prepared;
			main.post(() -> {
				if (generation != previewGeneration) return;
				preparation = null;
				if (preparing != null) preparing.setVisibility(View.GONE);
				if (finishing || !isResumed() || grid == null || getChildFragmentManager().isStateSaved()) return;
				if (source == null) { ClickableToast.show(R.string.attachment_gallery_preview_unavailable); return; }
				Runnable launch = () -> {
					if (!isAdded() || !isResumed() || grid == null || finishing || getChildFragmentManager().isStateSaved()) {
						if (flight != null) flight.clear(); return;
					}
					if (source.options() == null) {
						try {
							if (getChildFragmentManager().findFragmentByTag(tag) == null) {
								Uri uri = Uri.fromFile(source.file());
								GalleryOverlay overlay = item.video() ? GalleryOverlay.forAttachmentVideo(uri, source.name(), key)
										: GalleryOverlay.forAttachmentImage(uri, source.name(), key);
								overlay.showNow(getChildFragmentManager(), tag);
							} else if (flight != null) flight.clear();
						} catch (IllegalStateException e) {
							if (flight != null) flight.clear(); ClickableToast.show(R.string.attachment_gallery_preview_unavailable);
						}
						return;
					}
					String request = UUID.randomUUID().toString();
					// The editor requires a non-negative index. In this detached session 0 is never a posting-row index.
					Intent intent = PhotoEditorContract.input(ExperimentalImageEditorActivity.createIntent(requireContext(),
							source.hash(), source.name(), 0), source.options(), key, request,
							requireArguments().getBoolean(PhotoEditorContract.SPOILER), source.metadata());
					intent.putExtra(AttachmentGalleryStage.SESSION, session);
					pendingEditor = new Bundle();
					pendingEditor.putString("uri", key);
					pendingEditor.putString("request", request);
					pendingEditor.putString("hash", source.hash());
					pendingEditor.putString("name", source.name());
					pendingEditor.putString("mime", source.mime());
					try {
						boolean fromTile = AttachmentEditorMotion.prepare(requireActivity(), intent, visibleTile(key), theme.card);
						if (fromTile) {
							intent.setClass(requireContext(), GalleryPhotoEditorActivity.class);
						}
						if (fromTile || !InterfaceMotion.isEnabled() || InterfaceMotion.duration(180) == 0)
							editor.launch(intent, androidx.core.app.ActivityOptionsCompat.makeCustomAnimation(requireContext(), 0, 0));
						else editor.launch(intent);
					} catch (RuntimeException e) {
						AttachmentEditorMotion.forget(intent);
						pendingEditor = null;
						ClickableToast.show(R.string.attachment_gallery_preview_unavailable);
					}
				};
				if (item.video() && flight != null) {
					flight.open(key, visibleTile(key), source.width(), source.height(), launch);
				}
				else launch.run();
			});
		});
	}

	private void editorReturned(int code, Intent data) {
		returnToGrid();
		Bundle pending = pendingEditor;
		pendingEditor = null;
		if (code != Activity.RESULT_OK || data == null || pending == null || finishing) return;
		String key = pending.getString("uri");
		String hash = data.getStringExtra(ExperimentalImageEditorActivity.EXTRA_RESULT_HASH);
		String name = data.getStringExtra(ExperimentalImageEditorActivity.EXTRA_RESULT_NAME);
		PhotoAttachmentOptions options = PhotoEditorContract.read(data);
		boolean encoded = data.getBooleanExtra(PhotoEditorContract.ENCODED, false);
		if (key == null || TextUtils.isEmpty(name) || options == null ||
				!AttachmentResultGuard.matches(data.getStringExtra(ExperimentalImageEditorActivity.EXTRA_RESULT_SOURCE_HASH),
						data.getStringExtra(ExperimentalImageEditorActivity.EXTRA_RESULT_SOURCE_NAME), data.getStringExtra(PhotoEditorContract.ID),
						data.getStringExtra(PhotoEditorContract.REQUEST), pending.getString("hash"), pending.getString("name"),
						key, pending.getString("request")) || AttachmentGalleryStage.file(requireContext(), session, hash) == null ||
				(encoded ? !options.isApplied(hash) : !hash.equals(pending.getString("hash")) || !name.equals(pending.getString("name")))) {
			ClickableToast.show(R.string.image_editor_attachment_changed);
			return;
		}
		String mime = encoded ? (options.png ? "image/png" : "image/jpeg") : pending.getString("mime");
		if (!AttachmentGalleryMedia.allows(mimeTypes, mime, false)) {
			ClickableToast.show(R.string.attachment_gallery_format_unavailable);
			return;
		}
		edits.putBundle(key, AttachmentGalleryStage.edit(hash, name, mime, data));
		// Editing is independent of selection; only the numbered ring changes membership.
		if (adapter != null) adapter.refreshItem(key);
		updateSelection();
	}

	private void scheduleThumbnails() {
		if (grid == null || thumbnailUpdatePosted) return;
		thumbnailUpdatePosted = true;
		grid.postOnAnimation(updateThumbnails);
	}

	private int tileThumbnailSize() {
		return Math.max(1, grid.getWidth() > 0 ? grid.getWidth() / layout.getSpanCount() : dp(144));
	}

	private ThumbnailRange findThumbnailRange() {
		if (grid == null || layout == null || grid.getVisibility() != View.VISIBLE
				|| !grid.getLocalVisibleRect(thumbnailViewport)) return ThumbnailRange.EMPTY;
		int first = Integer.MAX_VALUE, last = RecyclerView.NO_POSITION;
		for (int i = 0; i < layout.getChildCount(); i++) {
			View child = layout.getChildAt(i);
			// Use what the sheet actually exposes, including partially revealed rows.
			if (!isThumbnailChildVisible(child)) continue;
			int position = grid.getChildAdapterPosition(child);
			if (position == RecyclerView.NO_POSITION) continue;
			first = Math.min(first, position);
			last = Math.max(last, position);
		}
		return last != RecyclerView.NO_POSITION ? new ThumbnailRange(first, last) : ThumbnailRange.EMPTY;
	}

	private boolean isThumbnailChildVisible(View child) {
		return child != null && child.getBottom() > thumbnailViewport.top && child.getTop() < thumbnailViewport.bottom;
	}

	private void sampleThumbnailPresentation() {
		if (!PostingFormDiagnostics.isRecording() || !isResumed() || grid == null || layout == null || adapter == null) {
			closeThumbnailPresentation();
			return;
		}
		long capture = PostingFormDiagnostics.captureId();
		if (!grid.isHardwareAccelerated()) {
			if (unsupportedPresentationCapture != capture) {
				unsupportedPresentationCapture = capture;
				PostingFormDiagnostics.recordAttachmentGallery(capture, "thumbnail_presentation_unavailable reason=software_window");
			}
			closeThumbnailPresentation();
			return;
		}
		if (thumbnailPresentation != null && !thumbnailPresentation.matches(capture, album, downloadsFolderKey)) {
			closeThumbnailPresentation();
		}
		Map<ImageView, AttachmentGalleryThumbnailPresentation.Tile> visible = new LinkedHashMap<>();
		if (grid.isShown() && grid.getLocalVisibleRect(thumbnailViewport)) {
			for (int i = 0; i < layout.getChildCount(); i++) {
				View child = layout.getChildAt(i);
				if (isThumbnailChildVisible(child)
						&& grid.getChildViewHolder(child) instanceof MediaTile tile && tile.thumbnail != null
						&& tile.image.isShown() && tile.image.getAlpha() > 0) {
					int position = grid.getChildAdapterPosition(child);
					if (position == RecyclerView.NO_POSITION) continue;
					boolean ready = tile.thumbnail.equals(tile.image.getTag())
							&& tile.image.getScaleType() == ImageView.ScaleType.CENTER_CROP
							&& tile.image.getDrawable() instanceof BitmapDrawable;
					visible.put(tile.image, new AttachmentGalleryThumbnailPresentation.Tile(tile.thumbnail, position + 1, ready));
				}
			}
		}
		if (thumbnailPresentation == null && !visible.isEmpty()) {
			thumbnailPresentation = new AttachmentGalleryThumbnailPresentation(capture, album, downloadsFolderKey,
					adapter.items.size());
		}
		if (thumbnailPresentation != null) thumbnailPresentation.onPreDraw(grid.getViewTreeObserver(), visible);
	}

	private void closeThumbnailPresentation() {
		if (thumbnailPresentation != null) {
			thumbnailPresentation.close();
			thumbnailPresentation = null;
		}
	}

	private void updateThumbnailViewport() {
		thumbnailUpdatePosted = false;
		if (grid == null || layout == null || adapter == null || thumbnails == null) return;
		ThumbnailRange range = findThumbnailRange();
		int first = range.first(), last = range.last();
		boolean scrubbing = scrubber != null && scrubber.isScrolling();
		ScrollMode scrollMode = scrubbing ? ScrollMode.SCRUBBING : switch (grid.getScrollState()) {
			case RecyclerView.SCROLL_STATE_DRAGGING -> ScrollMode.DRAGGING;
			case RecyclerView.SCROLL_STATE_SETTLING -> ScrollMode.FLINGING;
			default -> ScrollMode.IDLE;
		};
		int size = tileThumbnailSize();
		if (thumbnailAlbumItems != adapter.items || !Objects.equals(thumbnailAlbum, album)
				|| !Objects.equals(thumbnailFolder, downloadsFolderKey) || thumbnailAlbumSize != size) {
			thumbnailAlbumItems = adapter.items;
			thumbnailAlbumSize = size;
			thumbnailAlbum = album;
			thumbnailFolder = downloadsFolderKey;
			thumbnailScrolled = false;
			thumbnailRange = ThumbnailRange.EMPTY;
			thumbnailScrollDirection = 1;
			thumbnails.setAlbum(adapter.items, size);
			ArrayList<AttachmentGalleryThumbnails.Source> hot = new ArrayList<>();
			for (int i = 0; i < Math.min(adapter.items.size(), AttachmentGalleryThumbnailCache.HOT_LIMIT); i++) {
				hot.add(AttachmentGalleryThumbnails.Source.media(adapter.items.get(i), size));
			}
			thumbnailHotSources = hot;
			// A temporary empty grid during the library query must not replace the saved startup set.
			if (!hot.isEmpty()) thumbnails.rememberHotSet(album, downloadsFolderKey, hot);
		}
		int previousFirst = thumbnailRange.first();
		thumbnailRange = range;
		if (first == RecyclerView.NO_POSITION) {
			thumbnails.updateGrid(List.of(), List.of(), Set.of(), List.of(), scrollMode, Map.of());
			return;
		}
		thumbnailScrolled |= scrollMode != ScrollMode.IDLE || first > 0;
		if (previousFirst != RecyclerView.NO_POSITION && first != previousFirst) {
			thumbnailScrollDirection = Integer.compare(first, previousFirst);
		}
		ArrayList<AttachmentGalleryThumbnails.Target> visible = new ArrayList<>();
		ArrayList<AttachmentGalleryThumbnails.Target> folderCovers = new ArrayList<>();
		boolean recordFiles = PostingFormDiagnostics.isRecording();
		Map<AttachmentGalleryThumbnails.Source, VideoFile> videoFiles = recordFiles ? new HashMap<>() : Map.of();
		for (int position = first; position <= last; position++) {
			View child = layout.findViewByPosition(position);
			if (child == null) continue;
			RecyclerView.ViewHolder holder = grid.getChildViewHolder(child);
			if (holder instanceof MediaTile tile && tile.thumbnail != null) {
				visible.add(new AttachmentGalleryThumbnails.Target(tile.image, tile.thumbnail));
				if (recordFiles) {
					var item = adapter.mediaAt(position);
					if (item != null && item.uri().equals(tile.thumbnail.uri())) {
						videoFiles.put(tile.thumbnail, new VideoFile(item.name(), position + 1));
					}
				}
			} else if (holder instanceof FolderTile tile) {
				AttachmentGalleryThumbnails.Target target = tile.coverTarget();
				if (target != null) {
					folderCovers.add(target);
					if (recordFiles) {
						videoFiles.putIfAbsent(target.source(), new VideoFile(tile.coverName, -1));
					}
				}
			}
		}
		// Photo and video cells visible in the grid have priority over their folder covers.
		visible.addAll(folderCovers);
		ArrayList<AttachmentGalleryThumbnails.Source> nearby = new ArrayList<>();
		Set<AttachmentGalleryThumbnails.Source> hotPrefetch = new HashSet<>();
		ArrayList<AttachmentGalleryThumbnails.Source> ahead = new ArrayList<>();
		if (!thumbnailScrolled && scrollMode == ScrollMode.IDLE) {
			int start = adapter.folders.size();
			for (int i = 0; i < thumbnailHotSources.size(); i++) {
				int position = start + i;
				if (position < first || position > last) {
					var source = addNearby(nearby, videoFiles, recordFiles, position, size);
					if (source != null) hotPrefetch.add(source);
				}
			}
		} else if (scrollMode != ScrollMode.SCRUBBING) {
			int extra = Math.max(0, AttachmentGalleryThumbnailCache.WINDOW_LIMIT - (last - first + 1));
			int columns = layout.getSpanCount();
			int lookahead = scrollMode == ScrollMode.IDLE ? 0
					: Math.min(extra, (last / columns - first / columns + 1) * columns);
			int before = Math.min(first, (extra + (thumbnailScrollDirection < 0 ? 1 : 0)) / 2);
			if (thumbnailScrollDirection < 0) before = Math.min(first, Math.max(before, lookahead));
			else before = Math.min(before, extra - lookahead);
			int after = Math.min(adapter.getItemCount() - last - 1, extra - before);
			before = Math.min(first, extra - after);
			for (int distance = 1; distance <= Math.max(before, after); distance++) {
				if (thumbnailScrollDirection < 0 && distance <= before) {
					var source = addNearby(nearby, videoFiles, recordFiles, first - distance, size);
					if (source != null && distance <= lookahead) ahead.add(source);
				}
				if (distance <= after) {
					var source = addNearby(nearby, videoFiles, recordFiles, last + distance, size);
					if (source != null && thumbnailScrollDirection > 0 && distance <= lookahead) ahead.add(source);
				}
				if (thumbnailScrollDirection > 0 && distance <= before) {
					addNearby(nearby, videoFiles, recordFiles, first - distance, size);
				}
			}
		}
		thumbnails.updateGrid(visible, nearby, hotPrefetch, ahead, scrollMode, videoFiles);
	}

	private AttachmentGalleryThumbnails.Source addNearby(List<AttachmentGalleryThumbnails.Source> nearby,
			Map<AttachmentGalleryThumbnails.Source, VideoFile> files, boolean recordFiles, int position, int size) {
		var item = adapter.mediaAt(position);
		if (item == null) return null;
		String key = item.uri().toString();
		if (edits.containsKey(key) || existing.containsKey(key)) return null;
		var source = AttachmentGalleryThumbnails.Source.media(item, size);
		nearby.add(source);
		if (recordFiles) files.putIfAbsent(source, new VideoFile(item.name(), position + 1));
		return source;
	}

	static Bitmap readContentThumbnail(Context context, Uri uri, int size, boolean video, CancellationSignal signal,
			VideoRequest trace) throws IOException {
		if ("file".equals(uri.getScheme())) {
			signal.throwIfCanceled();
			File file = CachedMedia.attachmentFile(uri);
			if (file == null) return null;
			if (video) return readVideoThumbnailAfterFailure(context, uri, size, signal, trace);
			return FileHolder.obtain(file).readImageBitmap(size, true, false);
		}
		if (trace != null) trace.stage(VideoStage.PROVIDER);
		if (video) {
			Bitmap thumbnail = AttachmentGalleryVideoProvider.load(context.getContentResolver(), uri, size, signal, trace);
			return thumbnail != null ? thumbnail : readVideoThumbnailAfterFailure(context, uri, size, signal, trace);
		}
		try {
			return context.getContentResolver().loadThumbnail(uri, new Size(size, size), signal);
		} catch (IOException e) {
			if (!DocumentsContract.isTreeUri(uri)) throw e;
			signal.throwIfCanceled();
			if (trace != null) trace.recordFailure("provider_io_fallback");
		}
		signal.throwIfCanceled();

		if (trace != null) trace.stage(VideoStage.MIME_LOOKUP);
		String mime = context.getContentResolver().getType(uri);
		if (mime != null && mime.startsWith("video/")) {
			return readVideoThumbnailAfterFailure(context, uri, size, signal, trace);
		}
		if (trace != null) trace.stage(VideoStage.IMAGE_FALLBACK);
		FileHolder holder = FileHolder.obtainForStreaming(uri);
		return holder != null ? holder.readImageBitmap(size, true, false) : null;
	}

	private static Bitmap readVideoThumbnailAfterFailure(Context context, Uri uri, int size, CancellationSignal signal,
			VideoRequest trace) throws IOException {
		signal.throwIfCanceled();
		if (trace != null) trace.stage(VideoStage.OPEN_FFMPEG_SOURCE);
		File cached = "file".equals(uri.getScheme()) ? CachedMedia.attachmentFile(uri) : null;
		if ("file".equals(uri.getScheme()) && cached == null) return null;
		try (AssetFileDescriptor source = cached != null ? new AssetFileDescriptor(
				com.mishiranu.dashchan.content.security.VaultStreams.descriptor(cached), 0,
				com.mishiranu.dashchan.content.security.VaultStreams.size(cached))
				: context.getContentResolver().openAssetFileDescriptor(uri, "r", signal)) {
			if (source != null) {
				if (trace != null) trace.stage(VideoStage.EXTRACT_FFMPEG_FIRST_FRAME);
				Bitmap thumbnail = VideoPlayer.decodeVideoThumbnail(context, source, size, signal);
				if (thumbnail != null) return thumbnail;
			}
		} catch (IOException | RuntimeException e) {
			signal.throwIfCanceled();
			if (trace != null) trace.recordFailure(e);
		}
		try {
			return readFirstVideoFrame(context, uri, size, signal, trace);
		} catch (IOException | RuntimeException e) {
			signal.throwIfCanceled();
			if (trace != null) trace.recordFailure(e);
			return null;
		}
	}

	private static Bitmap readFirstVideoFrame(Context context, Uri uri, int size, CancellationSignal signal,
			VideoRequest trace) throws IOException {
		signal.throwIfCanceled();
		if (trace != null) trace.stage(VideoStage.RETRIEVER_CREATE);
		try (MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
			try {
				if (trace != null) trace.stage(VideoStage.OPEN_VIDEO);
				retriever.setDataSource(context, uri);
				signal.throwIfCanceled();
				if (trace != null) trace.stage(VideoStage.EXTRACT_FIRST_FRAME);
				return retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size);
			} catch (RuntimeException | OutOfMemoryError e) {
				if (trace != null) trace.recordFailure(e);
				throw e;
			} finally {
				if (trace != null) trace.stage(VideoStage.RELEASE_RETRIEVER);
			}
		}
	}

	private final class MediaAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
		private static final int TYPE_MEDIA = 0, TYPE_FOLDER = 1;

		private List<AttachmentGalleryMedia.Item> items = List.of();
		private List<AttachmentGalleryMedia.Folder> folders = List.of();

		void replace(List<AttachmentGalleryMedia.Item> items) {
			replace(items, List.of());
		}

		void replace(List<AttachmentGalleryMedia.Item> items, List<AttachmentGalleryMedia.Folder> folders) {
			if (!this.items.equals(items) || !this.folders.equals(folders)) {
				this.items = items;
				this.folders = folders;
				notifyDataSetChanged();
			}
			scheduleThumbnails();
		}

		AttachmentGalleryMedia.Item mediaAt(int position) {
			int index = position - folders.size();
			return index >= 0 && index < items.size() ? items.get(index) : null;
		}

		void refreshItem(String key) {
			for (int i = 0; i < items.size(); i++) {
				if (key.equals(items.get(i).uri().toString())) {
					notifyItemChanged(folders.size() + i);
					break;
				}
			}
		}

		@Override public int getItemViewType(int position) {
			return position < folders.size() ? TYPE_FOLDER : TYPE_MEDIA;
		}

		@NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
			return type == TYPE_FOLDER ? new FolderTile(parent.getContext()) : new MediaTile(parent.getContext());
		}

		@Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
			if (holder instanceof FolderTile tile) tile.bind(folders.get(position));
			else ((MediaTile) holder).bind(mediaAt(position));
		}

		@Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position,
				@NonNull List<Object> payloads) {
			if (payloads.isEmpty()) onBindViewHolder(holder, position);
			else if (holder instanceof MediaTile tile) tile.updateSelection(mediaAt(position));
		}

		@Override public void onViewAttachedToWindow(@NonNull RecyclerView.ViewHolder holder) { scheduleThumbnails(); }
		@Override public void onViewDetachedFromWindow(@NonNull RecyclerView.ViewHolder holder) { scheduleThumbnails(); }
		@Override public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
			if (holder instanceof MediaTile tile) {
				tile.thumbnail = null;
				if (thumbnails != null) thumbnails.unbindTile(tile.image);
				tile.image.setTag(null);
				tile.image.setImageDrawable(null);
			} else if (holder instanceof FolderTile tile) {
				tile.thumbnail = null;
				tile.clearCover();
			}
			scheduleThumbnails();
		}
		@Override public int getItemCount() { return folders.size() + items.size(); }
	}

	private static FrameLayout squareTile(Context context) {
		FrameLayout root = new FrameLayout(context) {
			@Override protected void onMeasure(int width, int height) {
				super.onMeasure(width, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(width), MeasureSpec.EXACTLY));
			}
		};
		root.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
		return root;
	}

	private final class FolderTile extends RecyclerView.ViewHolder {
		private final AttachmentGalleryFolderContent content;
		private AttachmentGalleryThumbnails.Source thumbnail;
		private String coverName;

		FolderTile(Context context) {
			super(squareTile(context));
			FrameLayout root = (FrameLayout) itemView;
			root.setPadding(dp(1), dp(1), dp(1), dp(1));
			content = new AttachmentGalleryFolderContent(context, theme);
			root.addView(content, new FrameLayout.LayoutParams(-1, -1));
			content.preview.addOnLayoutChangeListener((view, left, top, right, bottom,
					oldLeft, oldTop, oldRight, oldBottom) -> {
				if (bottom - top != oldBottom - oldTop) scheduleThumbnails();
			});
			root.setForeground(ResourceUtils.getDrawable(context, android.R.attr.selectableItemBackground, 0));
			root.setFocusable(true);
		}

		void bind(AttachmentGalleryMedia.Folder folder) {
			var resources = itemView.getResources();
			int files = folder.items.size();
			int folders = folder.children.size();
			String fileCount = resources.getQuantityString(R.plurals.number_files__format, files, files);
			String folderCount = resources.getQuantityString(R.plurals.attachment_gallery_folder_count, folders, folders);
			String summary = files > 0 ? fileCount : folders > 0 ? folderCount
					: resources.getString(R.string.attachment_gallery_folder_no_media);
			content.setLabels(folder.name, summary, files > 0 ? files : folders);
			String folderLabel = resources.getString(R.string.attachment_gallery_folder_a11y, folder.name);
			itemView.setContentDescription(TextUtils.join(", ", List.of(folderLabel, fileCount, folderCount)));
			itemView.setOnClickListener(v -> openDownloadsFolder(folder.key));
			itemView.setOnLongClickListener(v -> {
				String message = folder.name + "\n\n" + fileCount + "\n" + folderCount;
				new InstanceDialog(getChildFragmentManager(), "attachment.gallery.folder.details", provider ->
						MotionDialogBuilder.standard(provider.getContext()).setMessage(message)
								.setPositiveButton(R.string.close, null).create());
				return true;
			});
			// Folder contents already arrive ordered by newest modification time.
			var cover = files > 0 ? folder.items.get(0) : null;
			coverName = cover != null ? cover.name() : null;
			var source = cover != null ? AttachmentGalleryThumbnails.Source.media(cover, dp(96)) : null;
			if (!Objects.equals(thumbnail, source)) {
				clearCover();
				thumbnail = source;
			}
		}

		AttachmentGalleryThumbnails.Target coverTarget() {
			var source = content.hasRoomForPreview() ? thumbnail : null;
			if (!Objects.equals(content.preview.getTag(), source)) {
				clearCover();
				thumbnails.bind(content.preview, source);
			}
			return source != null ? new AttachmentGalleryThumbnails.Target(content.preview, source) : null;
		}

		void clearCover() {
			content.preview.setTag(null);
			content.preview.setImageDrawable(null);
		}
	}

	private final class MediaTile extends RecyclerView.ViewHolder {
		private final ImageView image;
		private AttachmentGalleryThumbnails.Source thumbnail;
		private String boundKey;
		private final FrameLayout checkTarget;
		private final TextView check;
		private final AttachmentGalleryLabels labels;

		MediaTile(Context context) {
			super(squareTile(context));
			FrameLayout root = (FrameLayout) itemView;
			root.setPadding(dp(1), dp(1), dp(1), dp(1));
			image = new ImageView(context);
			image.setScaleType(ImageView.ScaleType.CENTER_CROP);
			image.setBackground(rounded(theme.card, 2));
			image.setClipToOutline(true);
			image.setFocusable(true);
			root.addView(image, new FrameLayout.LayoutParams(-1, -1));
			labels = new AttachmentGalleryLabels(context);
			root.addView(labels, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
			checkTarget = new FrameLayout(context);
			checkTarget.setFocusable(true);
			check = new TextView(context);
			check.setGravity(Gravity.CENTER);
			ViewUtils.setTextSizeScaled(check, 12);
			check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			FrameLayout.LayoutParams number = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
			check.setMinWidth(dp(20));
			check.setMinHeight(dp(20));
			check.setIncludeFontPadding(false);
			check.setPadding(dp(2), 0, dp(2), 0);
			number.setMarginEnd(dp(5));
			number.topMargin = dp(5);
			checkTarget.addView(check, number);
			root.addView(checkTarget, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END));
		}

		void bind(AttachmentGalleryMedia.Item item) {
			String key = item.uri().toString();
			boundKey = key;
			if (flight != null) flight.bind(image, key);
			else { image.setTag(R.id.attachment_gallery_binding, key); image.setAlpha(1f); }
			image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
			image.setImageResource(item.video() ? R.drawable.ic_play_circle_outline : R.drawable.ic_photo_library);
			image.setImageTintList(android.content.res.ColorStateList.valueOf(theme.meta));
			String action = getString(item.video() ? R.string.attachment_gallery_open_video : R.string.attachment_gallery_open_photo,
					item.name() != null ? item.name() : "");
			String time = null;
			if (item.video()) {
				time = item.duration() > 0 ? DateUtils.formatElapsedTime(item.duration() / 1000)
						: getString(R.string.attachment_gallery_video);
				if (time.length() == 5 && time.charAt(0) == '0') time = time.substring(1);
			}
			String size = sizes.format(item.sizeBytes());
			labels.bind(time, size);
			image.setContentDescription(android.text.TextUtils.join(", ", AttachmentGalleryLabels.describe(action, time, size)));
			image.setOnClickListener(v -> showPreview(item));
			checkTarget.setOnClickListener(v -> toggle(item));
			Bundle edit = edits.getBundle(item.uri().toString());
			File preview = edit != null ? AttachmentGalleryStage.file(requireContext(), session, edit.getString("hash")) : null;
			Bundle placed = existing.getBundle(key);
			if (!item.video() && edit == null && placed != null && placed.getString("hash") != null)
				preview = com.mishiranu.dashchan.content.storage.DraftsStorage.getInstance().getAttachmentDraftFile(placed.getString("hash"));
			int width = tileThumbnailSize();
			thumbnail = preview != null ? AttachmentGalleryThumbnails.Source.local(preview, width)
					: edit == null ? AttachmentGalleryThumbnails.Source.media(item, width) : null;
			if (thumbnails != null) thumbnails.bindTile(image, thumbnail);
			scheduleThumbnails();
			updateSelection(item);
		}

		void updateSelection(AttachmentGalleryMedia.Item item) {
			String key = item.uri().toString();
			int number = 0;
			for (String uri : selected) {
				number++;
				if (key.equals(uri)) break;
			}
			boolean placed = existing.containsKey(key);
			boolean checked = placed || selected.contains(key);
			checkTarget.setEnabled(!placed);
			check.setText(placed ? "✓" : checked ? Integer.toString(number) : "");
			int fill = checked ? androidx.core.graphics.ColorUtils.compositeColors(theme.accent, theme.window)
					: 0x66000000;
			check.setTextColor(androidx.core.graphics.ColorUtils.calculateLuminance(fill) > .179 ? Color.BLACK : Color.WHITE);
			GradientDrawable circle = rounded(fill, 100);
			circle.setStroke(dp(1), Color.WHITE);
			if (checked) {
				GradientDrawable rim = rounded(Color.TRANSPARENT, 2);
				rim.setStroke(dp(2), fill);
				image.setForeground(rim);
			} else image.setForeground(null);
			check.setBackground(circle);
			checkTarget.setSelected(checked);
			ViewCompat.setStateDescription(checkTarget, placed ? getString(R.string.attachment_gallery_already) : checked ? getString(R.string.attachment_gallery_position, number) : null);
			checkTarget.setContentDescription(getString(placed ? R.string.attachment_gallery_already_named : checked ? R.string.attachment_gallery_deselect_named
					: R.string.attachment_gallery_select_named, item.name() != null ? item.name() : ""));
		}
	}

	private GradientDrawable rounded(int color, int radius) {
		GradientDrawable shape = new GradientDrawable();
		shape.setColor(color);
		shape.setCornerRadius(dp(radius));
		return shape;
	}

	private Button button(int text, boolean primary) {
		Button button = new Button(requireContext());
		button.setText(text);
		button.setAllCaps(false);
		button.setMinHeight(dp(48));
		InterfaceAppearance.standardCustomAction(button, primary);
		return button;
	}

	private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}

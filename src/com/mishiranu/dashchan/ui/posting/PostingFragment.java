package com.mishiranu.dashchan.ui.posting;

import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.PostingFormAppearance;

import com.mishiranu.dashchan.widget.ImePanelMotion;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanMarkup;
import chan.content.ChanPerformer;
import chan.content.model.NewsPostFields;
import chan.text.CommentEditor;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.dvach.DvachChanConfiguration;
import com.mishiranu.dashchan.chan.fourchan.FourchanBrowserSession;
import com.mishiranu.dashchan.chan.u18chan.U18chanBrowserSession;
import com.mishiranu.dashchan.chan.fourchan.FourchanChanConfiguration;
import com.mishiranu.dashchan.chan.fourchan.FourchanChanPerformer;
import com.mishiranu.dashchan.chan.fourchan.FourchanDraftFingerprint;
import com.mishiranu.dashchan.chan.soyjak.SoyjakChanConfiguration;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.ReadCaptchaTask;
import com.mishiranu.dashchan.content.async.SendPostTask;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.service.PostingService;
import com.mishiranu.dashchan.content.storage.DraftsStorage;
import com.mishiranu.dashchan.ui.BrowserFragment;
import com.mishiranu.dashchan.ui.CaptchaForm;
import com.mishiranu.dashchan.ui.ContentFragment;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.MainActivity;
import com.mishiranu.dashchan.ui.posting.dialog.NewsCategoryDialog;
import com.mishiranu.dashchan.ui.posting.dialog.SendPostFailDetailsDialog;
import com.mishiranu.dashchan.ui.posting.text.CommentEditWatcher;
import com.mishiranu.dashchan.ui.posting.text.MarkupButtonProvider;
import com.mishiranu.dashchan.ui.posting.text.NameEditWatcher;
import com.mishiranu.dashchan.ui.posting.text.QuoteEditWatcher;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.DropdownView;
import com.mishiranu.dashchan.widget.ExpandedLayout;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.ProgressDialog;
import com.mishiranu.dashchan.widget.PostingScrollView;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.ui.posting.photo.PhotoFileOptionsSheet;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.UriPasteEditText;
import com.mishiranu.dashchan.widget.ViewFactory;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

public class PostingFragment extends ContentFragment implements FragmentHandler.Callback, CaptchaForm.Callback,
		PostingDialogCallback, UriPasteEditText.Callback, GalleryOverlay.DraftPhotoOrigin {
	@Override
	public ImageView findAttachmentThumbnail(String key) {
		return attachmentController.findDraftPhotoThumbnail(key);
	}

	@Override
	public int getDraftPhotoThumbnailBottomInset(String key) {
		return attachmentController.getDraftPhotoThumbnailBottomInset(key);
	}

	@Override
	public PhotoFileOptionsSheet createDraftPhotoOptions(Activity owner, String key, Runnable closed) {
		return attachmentController.createDraftPhotoOptions(owner, key, closed);
	}

	private static final String EXTRA_CHAN_NAME = "chanName";
	private static final String EXTRA_BOARD_NAME = "boardName";
	private static final String EXTRA_THREAD_NUMBER = "threadNumber";
	private static final String EXTRA_REPLY_DATA_LIST = "replyDataList";
	private static final String EXTRA_ROLLOVER = "rollover";
	private static final String CHAN_NAME_DVACH = "dvach";
	private static final String CHAN_NAME_APACHAN = "apachan";
	private static final String COMMAND_MONKEY = "@monkey";
	private static final String COMMAND_ART_MONKEY = "@artmonkey";
	private static final int SERVER_COMMAND_BUTTON_MONKEY = 1;
	private static final int SERVER_COMMAND_BUTTON_ART_MONKEY = 1 << 1;
	private static final int SERVER_COMMAND_BUTTON_APACHAN_VIDEO = 1 << 2;
	private static final int SERVER_COMMAND_BUTTON_WIDTH_DP = 40;
	private static final int COMMENT_MIN_LINES = 4;
	private static final int COMMENT_MAX_LINES = 9;

	private static final String EXTRA_CAPTCHA_DRAFT = "captchaDraft";
	private static final String EXTRA_CAPTCHA_DRAFT_KEY = "captchaDraftKey";
	private static final String EXTRA_REUSABLE_CAPTCHA = "reusableCaptcha";
	private static final String EXTRA_IME_EDITOR = "imeEditor";
	private static final String EXTRA_IME_VISIBLE = "imeVisible";
	private static final String EXTRA_CAPTCHA_DIALOG = "imageCaptchaDialog";

	// Launchers belong to the Fragment, not an attachment controller.
	// Register in a fixed order for every instance, including restoration while a picker is open.
	private final ActivityResultLauncher<Intent> attachmentPicker = com.mishiranu.dashchan.content.security.ProtectedActivityResults.register(this, "posting-attachments",
			new ActivityResultContracts.StartActivityForResult(), result -> handlePostingActivityResult(
					C.REQUEST_CODE_ATTACH, result.getResultCode(), result.getData()));
	private final ActivityResultLauncher<Intent> imageEditor = com.mishiranu.dashchan.content.security.ProtectedActivityResults.register(this, "posting-editor",
			new ActivityResultContracts.StartActivityForResult(), result -> handlePostingActivityResult(
					C.REQUEST_CODE_IMAGE_EDITOR, result.getResultCode(), result.getData()));

	public PostingFragment() {}

	public PostingFragment(String chanName, String boardName, String threadNumber,
			List<Replyable.ReplyData> replyDataList) {
		Bundle args = new Bundle();
		args.putString(EXTRA_CHAN_NAME, chanName);
		args.putString(EXTRA_BOARD_NAME, boardName);
		args.putString(EXTRA_THREAD_NUMBER, threadNumber);
		args.putParcelableArrayList(EXTRA_REPLY_DATA_LIST, new ArrayList<>(replyDataList));
		setArguments(args);
	}

	public static PostingFragment forRollover(String chanName, String boardName) {
		PostingFragment fragment = new PostingFragment(chanName, boardName, null, Collections.emptyList());
		fragment.requireArguments().putBoolean(EXTRA_ROLLOVER, true);
		return fragment;
	}

	private String getChanName() {
		return requireArguments().getString(EXTRA_CHAN_NAME);
	}

	private String getBoardName() {
		return requireArguments().getString(EXTRA_BOARD_NAME);
	}

	private String getThreadNumber() {
		return requireArguments().getString(EXTRA_THREAD_NUMBER);
	}

	public boolean check(String chanName, String boardName, String threadNumber) {
		return CommonUtils.equals(getChanName(), chanName) &&
				CommonUtils.equals(getBoardName(), boardName) &&
				CommonUtils.equals(getThreadNumber(), threadNumber);
	}

	// Screen-level posting permission; send results and draft guards live in their controllers.
	private boolean allowPosting;
	private Runnable fourchanCooldownRunnable;
	private long fourchanLastCaptchaRequestAt;
	private MarkupButtonsBuilder markupButtons;
	private boolean preparingReply;
	private String replyAttempt;

	private CommentEditor commentEditor;

	private ChanConfiguration.Posting postingConfiguration;
	private SoyjakPostingLimitsModel soyjakLimitsModel;
	private List<Pair<String, String>> userIconItems;

	// One state owner per subsystem. Hosts are attached only for the current view lifetime.
	private final PostingAttachmentsController attachmentController = new PostingAttachmentsController();
	private final Runnable warmAttachmentGallery = this::warmAttachmentGallery;
	private final PostingCaptchaController captchaController = new PostingCaptchaController();
	private int imeEditorId = View.NO_ID;
	private boolean imeVisible;
	private boolean restoreIme;
	private boolean discardRestoredCaptchaInput;
	private Bundle pendingCaptchaDialog;
	private String websiteFormPreferenceCookie;
	private final PostingDraftController draftController = new PostingDraftController();
	private final PostingSendCoordinator sendCoordinator = new PostingSendCoordinator(draftController);

	// View-owned state: initialized in onViewCreated and released in onDestroyView.
	private PostingFormDiagnostics.Observer formDiagnostics;
	private PostingKeyboardRequest initialKeyboardRequest;

	private ScrollView scrollView;
	private UriPasteEditText commentView;
	private CheckBox sageCheckBox;
	private CheckBox spoilerCheckBox;
	private CheckBox originalPosterCheckBox;
	private View checkBoxParent;
	private EditText nameView;
	private EditText emailView;
	private EditText passwordView;
	private boolean deletionPasswordSupported;
	private EditText subjectView;
	private EditText newsLinkView, newsFullTextView;
	private boolean formatNewsFullText;
	private TextView newsCategoryView;
	private CheckBox newsHiddenView;
	private DropdownView iconView;
	private ViewGroup personalDataBlock;
	private ViewGroup textFormatView;
	private CommentEditWatcher commentEditWatcher;
	private CaptchaForm captchaForm;
	private Button sendButton;
	private PostingFormAppearance postingAppearance;
	private ProgressDialog progressDialog;

	private boolean sendButtonEnabled = true;

	@Override
	public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
		ExpandedLayout rootView = new ExpandedLayout(container.getContext(), true);
		rootView.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		inflater.inflate(R.layout.activity_posting, rootView);
		return rootView;
	}

	@Override
	// Keep the native send button and its custom measurement under ThemeEngine.
	@android.annotation.SuppressLint("AppCompatCustomView")
	public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);
		com.mishiranu.dashchan.util.CrashReports.record(com.mishiranu.dashchan.util.CrashReports.Event.POSTING_OPEN);
		if (savedInstanceState != null) replyAttempt = savedInstanceState.getString(ReplyReceipt.ATTEMPT);
		getParentFragmentManager().setFragmentResultListener(SoyjakPostChallenge.RESULT_KEY, this,
				(key, result) -> {
					if ("soyjak".equals(getChanName())) {
						onReplyConfirmed(result.getString(SoyjakPostChallenge.RESULT_POST_ID), result);
					}
				});
		getParentFragmentManager().setFragmentResultListener(FourchanPostChallenge.RESULT_KEY, this,
				(key, result) -> {
					if (!"fourchan".equals(getChanName())) return;
					if (result.getBoolean(FourchanPostChallenge.RESULT_SUCCESS)) {
						onReplyConfirmed(result.getString(FourchanPostChallenge.RESULT_POST_ID), result);
					} else if (result.getBoolean(FourchanPostChallenge.RESULT_OPEN_THREAD)
							&& ReplyReceipt.matches(result, replyAttempt, getBoardName(), getThreadNumber())) {
						replyAttempt = null;
						openFourchanSite();
					}
				});
		getParentFragmentManager().setFragmentResultListener(U18chanWebPostDialog.RESULT_KEY, this,
				(key, result) -> {
					if (!U18chanBrowserSession.CHAN_NAME.equals(getChanName())) return;
					if (result.getBoolean(U18chanWebPostDialog.RESULT_SUCCESS)) {
						onU18chanPostConfirmed(result);
					} else {
						String error = result.getString(U18chanWebPostDialog.RESULT_ERROR);
						if (!StringUtils.isEmpty(error)) {
							ClickableToast.show(error);
						}
					}
				});

		Chan chan = Chan.get(getChanName());
		postingConfiguration = chan.configuration.safe().obtainPosting(getBoardName(), getThreadNumber() == null);
		if (postingConfiguration != null) {
			allowPosting = chan.configuration.safe().obtainBoard(getBoardName()).allowPosting;
		} else {
			postingConfiguration = new ChanConfiguration.Posting();
			allowPosting = false;
		}

		String captchaType = chan.configuration.getCaptchaType();
		ChanConfiguration.Captcha captcha = chan.configuration.safe().obtainCaptcha(captchaType);
		websiteFormPreferenceCookie = captcha.websiteFormPreferenceCookie;
		captchaController.configure(getChanName(), getBoardName(), getThreadNumber(), captchaType);
		if (allowPosting) {
			commentEditor = chan.markup.safe().obtainCommentEditor(getBoardName());
		}
		float density = ResourceUtils.obtainDensity(view);
		int screenWidthDp = ViewUtils.getWindowContentWidthDp(requireContext());
		boolean hugeCaptcha = Preferences.isHugeCaptcha();
		boolean longLayout = screenWidthDp >= 480;
		boolean newForm = PostingFormAppearance.isEnabled();
		boolean longFooter = !newForm && longLayout && !hugeCaptcha;

		scrollView = view.findViewById(R.id.scroll_view);
		scrollView.getViewTreeObserver().addOnPreDrawListener(showCommentAfterLayout);
		scrollView.getViewTreeObserver().addOnWindowFocusChangeListener(captchaWindowFocus);
		ViewGroup postingLayout = view.findViewById(R.id.posting_layout);
		LinearLayout commentParent = view.findViewById(R.id.comment_parent);
		commentView = view.findViewById(R.id.comment);
		if (scrollView instanceof PostingScrollView) ((PostingScrollView) scrollView).setCommentEditor(commentView);
		sageCheckBox = view.findViewById(R.id.sage_checkbox);
		spoilerCheckBox = view.findViewById(R.id.spoiler_checkbox);
		originalPosterCheckBox = view.findViewById(R.id.original_poster_checkbox);
		checkBoxParent = view.findViewById(R.id.checkbox_parent);
		nameView = view.findViewById(R.id.name);
		emailView = view.findViewById(R.id.email);
		passwordView = view.findViewById(R.id.password);
		subjectView = view.findViewById(R.id.subject);
		newsLinkView = view.findViewById(R.id.posting_news_link);
		newsFullTextView = view.findViewById(R.id.posting_news_full_text);
		newsCategoryView = view.findViewById(R.id.posting_news_category);
		newsCategoryView.setOnClickListener(v -> NewsCategoryDialog.show(getChildFragmentManager(),
				postingConfiguration.newsCategories, newsCategoryView.getText().toString()));
		getChildFragmentManager().setFragmentResultListener(NewsCategoryDialog.RESULT, getViewLifecycleOwner(),
				(key, result) -> newsCategoryView.setText(result.getString(NewsCategoryDialog.CATEGORY)));
		newsHiddenView = view.findViewById(R.id.posting_news_hidden);
		iconView = view.findViewById(R.id.icon);
		personalDataBlock = view.findViewById(R.id.personal_data_block);
		LinearLayout attachmentContainer = view.findViewById(R.id.attachment_container);
		FrameLayout footerContainer = view.findViewById(R.id.footer_container);
		int[] oldScrollViewSize = {-1, -1};
		scrollView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
			if (scrollView != null) {
				int scrollViewWidth = scrollView.getWidth();
				int scrollViewHeight = scrollView.getHeight();
				if (scrollViewWidth != oldScrollViewSize[0] || scrollViewHeight != oldScrollViewSize[1]) {
					oldScrollViewSize[0] = scrollViewWidth;
					oldScrollViewSize[1] = scrollViewHeight;
					resizeComment(false);
					scheduleCommentCursorVisibility();
				}
			}
		});
		postingLayout.setPadding((int) (8f * density), 0, (int) (8f * density), 0);
		addHeader(personalDataBlock, 0, R.string.personal_data);
		if (!newForm) addHeader(postingLayout, postingLayout.indexOfChild(subjectView), R.string.message_data);
		TextView tripcodeWarning = view.findViewById(R.id.personal_tripcode_warning);
		TextView remainingCharacters = view.findViewById(R.id.remaining_characters);
		ViewUtils.setTextSizeScaled(tripcodeWarning, 12);
		tripcodeWarning.setPadding((int) (4f * density), 0, (int) (4f * density), (int) (4f * density));
		ViewUtils.setTextSizeScaled(remainingCharacters, 12);
		ViewUtils.setNewMargin(remainingCharacters, 0, (int) (-2f * density), 0, 0);
		nameView.addTextChangedListener(new NameEditWatcher(postingConfiguration.allowName &&
				!postingConfiguration.allowTripcode, nameView, tripcodeWarning, () -> resizeComment(true)));
		ViewUtils.applyMonospaceTypeface(passwordView);
		commentEditWatcher = new CommentEditWatcher(postingConfiguration, commentView, remainingCharacters,
				() -> resizeComment(true), () -> draftController.storePostDraft(capturePostDraft()));
		commentView.setOnFocusChangeListener((v, hasFocus) -> {
			if (hasFocus) {
				formatNewsFullText = false;
				scheduleCommentCursorVisibility();
			}
			updateFocusButtons();
		});
		newsFullTextView.setOnFocusChangeListener((v, hasFocus) -> {
			if (hasFocus) formatNewsFullText = true;
			updateFocusButtons();
		});
		commentView.setMinLines(COMMENT_MIN_LINES);
		commentView.setMaxLines(COMMENT_MAX_LINES);
		commentView.addOnLayoutChangeListener((v, left, top, right, bottom,
				oldLeft, oldTop, oldRight, oldBottom) -> {
			if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
				scheduleCommentCursorVisibility();
			}
		});
		commentView.setOnTouchListener(new View.OnTouchListener() {
			private float previousY;

			@Override
			public boolean onTouch(View view, MotionEvent event) {
				switch (event.getActionMasked()) {
					case MotionEvent.ACTION_DOWN: {
						revealCommentAfterLayout = false;
						previousY = event.getY();
						scrollView.requestDisallowInterceptTouchEvent(true);
						break;
					}
					case MotionEvent.ACTION_MOVE: {
						float y = event.getY();
						int direction = y < previousY ? 1 : y > previousY ? -1 : 0;
						previousY = y;
						boolean owned = scrollView instanceof PostingScrollView
								&& ((PostingScrollView) scrollView).isCommentGestureOwned();
						boolean scrollComment = owned || direction != 0 && commentView.canScrollVertically(direction);
						scrollView.requestDisallowInterceptTouchEvent(scrollComment);
						break;
					}
					case MotionEvent.ACTION_UP:
					case MotionEvent.ACTION_CANCEL: {
						scrollView.requestDisallowInterceptTouchEvent(false);
						break;
					}
				}
				return false;
			}
		});
		commentView.addTextChangedListener(commentEditWatcher);
		commentView.addTextChangedListener(new QuoteEditWatcher(requireContext()));
		commentView.setCallback(this, PostingAttachmentsController.buildMimeTypeList(postingConfiguration.attachmentMimeTypes));
		boolean addPaddingToRoot = false;
		boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
		ViewGroup extra = landscape ? ((FragmentHandler) requireActivity()).getToolbarView()
				: ((FragmentHandler) requireActivity()).getToolbarExtra();
		LinearLayout textFormatView = new LinearLayout(newForm ? view.getContext() : extra.getContext());
		textFormatView.setOrientation(LinearLayout.HORIZONTAL);
		this.textFormatView = textFormatView;
		if (newForm) {
			postingAppearance = new PostingFormAppearance(view);
			postingAppearance.setupEditor(commentParent, commentView, textFormatView);
			postingAppearance.decorateFields(nameView, emailView, passwordView, subjectView);
			if (postingConfiguration.allowNewsFields) {
				postingAppearance.decorateFields(newsLinkView, newsFullTextView, newsCategoryView);
			}
		} else {
			if (landscape) {
				boolean rtl = textFormatView.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
				textFormatView.setPadding(rtl ? 0 : (int) (8f * density), 0, rtl ? (int) (8f * density) : 0, 0);
			} else {
				textFormatView.setPadding((int) (8f * density), 0, (int) (8f * density), (int) (4f * density));
				addPaddingToRoot = true;
			}
			extra.addView(textFormatView, ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			commentParent.removeView(commentView);
			postingLayout.addView(commentView, postingLayout.indexOfChild(commentParent));
			// Legacy layout has no shared editor frame; keep the same counter when that wrapper is removed.
			View summary = commentParent.findViewById(R.id.posting_attachment_summary);
			if (summary != null) {
				commentParent.removeView(summary);
				postingLayout.addView(summary, postingLayout.indexOfChild(commentParent));
			}
			postingLayout.removeView(commentParent);
		}
		ViewUtils.setNewMargin(checkBoxParent, 0, (int) (4f * density), 0, 0);
		updatePostingConfiguration(true, false, false);
		markupButtons = new MarkupButtonsBuilder(addPaddingToRoot, ViewUtils.getWindowContentSize(requireContext()).x);

		// The complete captcha and send block lives in the fixed bottom panel. Its measured
		// height reduces the scroll viewport, so loading a larger captcha also resizes the editor.
		int resId = longFooter ? R.layout.activity_posting_footer_long : R.layout.activity_posting_footer_common;
		getLayoutInflater().inflate(resId, footerContainer);
		LinearLayout captchaInputParentView = footerContainer.findViewById(R.id.captcha_input_parent);
		EditText captchaInputView = footerContainer.findViewById(R.id.captcha_input);
		// The answer belongs to its challenge, not the independent view hierarchy state.
		captchaInputView.setSaveEnabled(false);
		captchaInputParentView.setPadding(0, longFooter ? (int) (8f * density) : 0, 0, (int) (8f * density));
		ViewUtils.setNewMarginRelative(captchaInputView, null, null, (int) (4f * density), null);
		captchaForm = new CaptchaForm(this, true, !longFooter, !newForm,
				footerContainer, captchaInputParentView, captchaInputView, captcha);
		captchaController.attachView(createCaptchaHost());
		float maxTranslationZ = (int) (2f * density);
		sendButton = new Button(captchaInputParentView.getContext(), null, 0,
				android.R.style.Widget_Material_Button_Colored) {
			@Override
			public void setTranslationZ(float translationZ) {
				super.setTranslationZ(Math.min(translationZ, maxTranslationZ));
			}
		};
		ThemeEngine.applyStyle(sendButton);
		Rect rect = new Rect();
		// Limit elevation height since the shadow looks ugly when the view is at the bottom.
		sendButton.setOutlineProvider(new ViewOutlineProvider() {
			@Override
			public void getOutline(View view, Outline outline) {
				view.getBackground().getOutline(outline);
				if (ViewUtils.getOutlineRect(outline, rect)) {
					float radius = ViewUtils.getOutlineRadius(outline);
					rect.bottom -= (int) (2f * density);
					outline.setRoundRect(rect, radius);
				}
			}
		});
		ThemeEngine.Theme theme = ThemeEngine.getTheme(sendButton.getContext());
		int colorControlDisabled = GraphicsUtils.applyAlpha(theme.controlNormal21, theme.disabledAlpha21);
		int[][] states = {{-android.R.attr.state_enabled}, {}};
		int[] colors = {colorControlDisabled, theme.accent};
		sendButton.setBackgroundTintList(new ColorStateList(states, colors));
		sendButton.setSingleLine(true);
		// setSingleLine breaks capitalization.
		sendButton.setAllCaps(true);
		captchaInputParentView.addView(sendButton, 0, LinearLayout.LayoutParams.WRAP_CONTENT);
		sendButton.setText(websiteFormPreferenceCookie != null ? R.string.aoba_open_post_form : R.string.send);
		sendButton.setOnClickListener(v -> onPrimaryAction());
		if (longFooter) {
			((LinearLayout.LayoutParams) sendButton.getLayoutParams()).weight = 2f;
			boolean[] lastAddWeight = {true};
			captchaInputParentView.addOnLayoutChangeListener((v, left, top, right, bottom,
					oldLeft, oldTop, oldRight, oldBottom) -> {
				boolean addWeight = captchaInputView.getVisibility() == View.GONE;
				if (addWeight != lastAddWeight[0]) {
					lastAddWeight[0] = addWeight;
					((LinearLayout.LayoutParams) sendButton.getLayoutParams()).weight = addWeight ? 2f : 1f;
					sendButton.requestLayout();
				}
			});
		} else {
			((LinearLayout.LayoutParams) sendButton.getLayoutParams()).weight = 1f;
		}
		attachmentController.attachView(createAttachmentHost(), attachmentContainer, scrollView, sendButton,
				screenWidthDp >= 960 ? 4 : screenWidthDp >= 480 ? 2 : 1);

		StringBuilder builder = new StringBuilder();
		int commentCarriage = 0;

		boolean rollover = requireArguments().getBoolean(EXTRA_ROLLOVER);
		DraftsStorage.PostDraft postDraft = rollover
				? draftController.restoreRolloverDraft(getChanName(), getBoardName())
				: draftController.restorePostDraft(getChanName(), getBoardName(), getThreadNumber());
		if (postDraft != null) {
			if (!StringUtils.isEmpty(postDraft.comment)) {
				builder.append(postDraft.comment);
				commentCarriage = postDraft.commentCarriage;
			}
			attachmentController.restoreAttachmentDrafts(postDraft.attachmentDrafts);
			nameView.setText(postDraft.name);
			emailView.setText(postDraft.email);
			passwordView.setText(postDraft.password);
			subjectView.setText(postDraft.subject);
			newsLinkView.setText(postDraft.newsFields.link());
			newsFullTextView.setText(postDraft.newsFields.fullText());
			newsCategoryView.setText(postDraft.newsFields.category());
			newsHiddenView.setChecked(postDraft.newsFields.hidden());
			sageCheckBox.setChecked(postDraft.optionSage);
			spoilerCheckBox.setChecked(postDraft.optionSpoiler);
			originalPosterCheckBox.setChecked(postDraft.optionOriginalPoster);
			if (userIconItems != null) {
				int index = 0;
				if (postDraft.userIcon != null) {
					for (int i = 0; i < userIconItems.size(); i++) {
						if (postDraft.userIcon.equals(userIconItems.get(i).first)) {
							index = i + 1;
							break;
						}
					}
				}
				iconView.setSelection(index);
			}
		}

		boolean retainedCaptcha = savedInstanceState != null && savedInstanceState.containsKey(EXTRA_CAPTCHA_DRAFT_KEY);
		boolean legacyCaptcha = savedInstanceState != null && savedInstanceState.containsKey(EXTRA_CAPTCHA_DRAFT);
		boolean savedCaptcha = retainedCaptcha || legacyCaptcha;
		DraftsStorage.CaptchaDraft captchaDraft;
		if (retainedCaptcha) {
			captchaDraft = captchaState().getRetainedDraft(savedInstanceState.getString(EXTRA_CAPTCHA_DRAFT_KEY));
			if (captchaDraft == null) {
				captchaDraft = captchaController.restoreReusableDraft(savedInstanceState.getBundle(EXTRA_REUSABLE_CAPTCHA), captcha);
			}
		} else if (legacyCaptcha) {
			captchaDraft = AndroidUtils.getParcelable(savedInstanceState, EXTRA_CAPTCHA_DRAFT, DraftsStorage.CaptchaDraft.class);
		} else {
			captchaDraft = rollover ? null : draftController.getCaptchaDraft(getChanName());
		}
		boolean captchaRestoreSuccess = captchaController.restoreDraft(captchaDraft, savedCaptcha, captcha);
		discardRestoredCaptchaInput = savedCaptcha && !captchaRestoreSuccess;
		pendingCaptchaDialog = captchaRestoreSuccess && savedInstanceState != null
				? savedInstanceState.getBundle(EXTRA_CAPTCHA_DIALOG) : null;

		List<Replyable.ReplyData> replyDataList = savedInstanceState != null ? Collections.emptyList()
				: AndroidUtils.getParcelableArrayList(requireArguments(), EXTRA_REPLY_DATA_LIST,
						Replyable.ReplyData.class);
		if (!replyDataList.isEmpty()) {
			boolean onlyLinks = true;
			for (Replyable.ReplyData data : replyDataList) {
				if (!StringUtils.isEmpty(data.comment)) {
					onlyLinks = false;
					break;
				}
			}
			for (int i = 0; i < replyDataList.size(); i++) {
				boolean lastLink = i == replyDataList.size() - 1;
				Replyable.ReplyData data = replyDataList.get(i);
				PostNumber postNumber = data.postNumber;
				String comment = data.comment;
				if (postNumber != null) {
					String link = ">>" + postNumber;
					// Check if user replies to the same post
					int index = builder.lastIndexOf(link, commentCarriage);
					if (index < 0 || index < commentCarriage && commentCarriage <= builder.length() &&
							builder.substring(index, commentCarriage).contains("\n>>")) {
						boolean afterSpace = false; // If user wants to add link at the same line
						if (commentCarriage > 0 && commentCarriage <= builder.length()) {
							char charBefore = builder.charAt(commentCarriage - 1);
							if (charBefore != '\n') {
								if (charBefore == ' ' && onlyLinks) {
									afterSpace = true;
								} else {
									// Ensure free line before link
									builder.insert(commentCarriage++, '\n');
								}
							}
						}
						builder.insert(commentCarriage, link);
						commentCarriage += link.length();
						if (afterSpace) {
							if (!lastLink) {
								builder.insert(commentCarriage, ", ");
								commentCarriage += 2;
							}
						} else {
							builder.insert(commentCarriage++, '\n');
							if (commentCarriage < builder.length()) {
								if (builder.charAt(commentCarriage) != '\n') {
									// Ensure free line for typing
									builder.insert(commentCarriage, '\n');
								}
							}
						}
					}
				}
				if (!StringUtils.isEmpty(comment)) {
					if (commentCarriage > 0 && commentCarriage <= builder.length() &&
							builder.charAt(commentCarriage - 1) != '\n') {
						builder.insert(commentCarriage++, '\n');
					}
					// Remove links in the beginning of the post
					comment = comment.replaceAll("(^|\n)(>>\\d+(\n|\\s)?)+", "$1");
					comment = comment.replaceAll("(\n+)", "$1> ");
					builder.insert(commentCarriage, "> ");
					commentCarriage += 2;
					builder.insert(commentCarriage, comment);
					commentCarriage += comment.length();
					builder.insert(commentCarriage++, '\n');
				}
			}
		}

		commentView.setText(builder);
		commentView.setSelection(commentCarriage);
		commentView.requestFocus();
		if (websiteFormPreferenceCookie != null) {
			captchaForm.showCaptcha(ReadCaptchaTask.CaptchaState.SKIP, null, null, false, false);
			footerContainer.findViewById(R.id.captcha_block_parent).setVisibility(View.GONE);
		} else if (!captchaRestoreSuccess) {
			if (isFourchanWebPosting()) {
				// The reply is sent from the real thread page in a WebView; the native CAPTCHA
				// is not requested at all unless an attachment needs the native upload.
				captchaForm.showCaptcha(ReadCaptchaTask.CaptchaState.SKIP, null, null, false, false);
				View captchaBlock = footerContainer.findViewById(R.id.captcha_block_parent);
				if (captchaBlock != null) captchaBlock.setVisibility(View.GONE);
			} else if (!refreshFourchanCaptchaDelayed(true)) {
				captchaController.refreshCaptcha(this, false, true, false);
			}
		}
		bindControllers();
		formDiagnostics = new PostingFormDiagnostics.Observer(requireActivity(), view, scrollView,
				commentView, footerContainer);
		// Explicit roles preserve editor sizing, IME ownership and controller bindings.
		if (postingAppearance != null) {
			postingAppearance.decorateFields(captchaInputView);
			postingAppearance.finishSetup(sendButton, sageCheckBox, spoilerCheckBox, originalPosterCheckBox);
			if (websiteFormPreferenceCookie != null) {
				postingAppearance.setPrimaryActionLabel(R.string.aoba_open_post_form);
			}
			postingAppearance.setAttachmentAction(this::onAttachmentAction);
			updateAttachmentUiState();
			postingAppearance.setPrimaryChanged(this::updateSendButtonState);
			captchaForm.publishCurrentPresentation();
			commentView.addTextChangedListener(new android.text.TextWatcher() {
				@Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
				@Override public void onTextChanged(CharSequence s, int start, int before, int count) { updateSendButtonState(); }
				@Override public void afterTextChanged(android.text.Editable s) {}
			});
			PostingFormAppearance.syncFieldVisibility(nameView, emailView, passwordView, subjectView);
		} else {
			InterfaceAppearance.postingForm(view);
			for (EditText field : new EditText[] {nameView, emailView, passwordView, subjectView, commentView, captchaInputView}) {
				InterfaceAppearance.postingField(field);
			}
			InterfaceAppearance.check(sageCheckBox); InterfaceAppearance.check(spoilerCheckBox);
			InterfaceAppearance.check(originalPosterCheckBox); InterfaceAppearance.action(sendButton, true);
		}
		// The new form owns one coordinated editor/primary transition after reparenting.
		// Do not let the legacy inset callback also translate its action panel.
		if (postingAppearance == null) ImePanelMotion.attach(view, view.findViewById(R.id.posting_action_container));
		imeEditorId = savedInstanceState != null ? savedInstanceState.getInt(EXTRA_IME_EDITOR, View.NO_ID) : View.NO_ID;
		imeVisible = savedInstanceState != null && savedInstanceState.getBoolean(EXTRA_IME_VISIBLE);
		restoreIme = imeEditorId != View.NO_ID;
		if (savedInstanceState == null && allowPosting) {
			initialKeyboardRequest = new PostingKeyboardRequest(requireActivity().getWindow(), view, commentView,
					() -> isResumed() && getView() == view);
		}
	}

	@Override
	public void onViewStateRestored(Bundle savedInstanceState) {
		super.onViewStateRestored(savedInstanceState);
		if (discardRestoredCaptchaInput) {
			captchaForm.setText(null);
			discardRestoredCaptchaInput = false;
		}
	}

	@Override
	public void onDestroyView() {
		if (markupButtons != null && textFormatView != null) {
			textFormatView.removeCallbacks(markupButtons);
			textFormatView.removeOnLayoutChangeListener(markupButtons);
		}
		markupButtons = null;
		preparingReply = false;
		if (scrollView instanceof PostingScrollView) ((PostingScrollView) scrollView).setCommentEditor(null);
		if (commentView != null) commentView.setOnTouchListener(null);
		if (initialKeyboardRequest != null) {
			initialKeyboardRequest.cancel("view_destroyed");
			initialKeyboardRequest = null;
		}
		ImePanelMotion.release(getView());
		if (postingAppearance != null) {
			postingAppearance.close();
			postingAppearance = null;
		}
		if (formDiagnostics != null) {
			formDiagnostics.close();
			formDiagnostics = null;
		}
		super.onDestroyView();

		sendCoordinator.unbind();
		saveDraftIfNeeded();
		captchaController.detachView();
		ViewUtils.removeFromParent(textFormatView);
		scrollView.removeCallbacks(resizeComment);
		scrollView.getViewTreeObserver().removeOnPreDrawListener(showCommentAfterLayout);
		scrollView.getViewTreeObserver().removeOnWindowFocusChangeListener(captchaWindowFocus);
		revealCommentAfterLayout = false;
		scrollView = null;
		commentView = null;
		sageCheckBox = null;
		spoilerCheckBox = null;
		originalPosterCheckBox = null;
		checkBoxParent = null;
		attachmentController.detachView();
		soyjakLimitsModel = null;
		nameView = null;
		emailView = null;
		passwordView = null;
		deletionPasswordSupported = false;
		subjectView = null;
		newsLinkView = null;
		newsFullTextView = null;
		formatNewsFullText = false;
		newsCategoryView = null;
		newsHiddenView = null;
		iconView = null;
		personalDataBlock = null;
		textFormatView = null;
		commentEditWatcher = null;
		captchaForm = null;
		websiteFormPreferenceCookie = null;
		sendButton = null;
	}

	private void bindControllers() {
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(StringUtils.isEmpty(getThreadNumber())
				? R.string.new_thread : R.string.new_post), null);
		sendCoordinator.bind(createSendHost(), requireActivity(), getChanName(), getBoardName(), getThreadNumber());

		captchaController.bindState(this);

		attachmentController.bindImportState(this);
		attachmentController.bindCompression(this, getChanName(), getBoardName());

		Chan chan = Chan.get(getChanName());
		if (allowPosting && chan != null && chan.configuration instanceof SoyjakChanConfiguration
				&& !StringUtils.isEmpty(getBoardName()) && !StringUtils.isEmpty(getThreadNumber())) {
			soyjakLimitsModel = new ViewModelProvider(this).get(SoyjakPostingLimitsModel.class);
			soyjakLimitsModel.maxFiles.observe(getViewLifecycleOwner(), count -> {
				if (count != null && count >= 0) updatePostingConfigurationIfNeeded();
			});
			soyjakLimitsModel.load(chan, getBoardName());
		} else if (allowPosting && chan != null && chan.configuration instanceof FourchanChanConfiguration config
				&& !StringUtils.isEmpty(getBoardName()) && !StringUtils.isEmpty(getThreadNumber())) {
			FourchanReplyRulesModel rules = new ViewModelProvider(this).get(FourchanReplyRulesModel.class);
			rules.updated.observe(getViewLifecycleOwner(), ignored -> {
				updatePostingConfigurationIfNeeded();
				if (markupButtons != null) markupButtons.run();
				updateSendButtonState();
			});
			if (!config.hasReplyRules(getBoardName())) rules.load(chan);
		}
	}

	// Snapshot raw form values (including hidden fields), unlike the visibility-filtered send payload.
	private DraftsStorage.PostDraft capturePostDraft() {
		ArrayList<DraftsStorage.AttachmentDraft> attachmentDrafts = attachmentController.createAttachmentDrafts();
		String subject = subjectView.getText().toString();
		String comment = commentView.getText().toString();
		int commentCarriage = commentView.getSelectionEnd();
		String name = nameView.getText().toString();
		String email = emailView.getText().toString();
		String password = passwordView.getText().toString();
		boolean optionSage = sageCheckBox.isChecked();
		boolean optionSpoiler = spoilerCheckBox.isChecked();
		boolean optionOriginalPoster = originalPosterCheckBox.isChecked();
		String userIcon = getUserIcon();
		return draftController.obtainPostDraft(getChanName(), getBoardName(), getThreadNumber(), name, email, password,
				subject, comment, commentCarriage, attachmentDrafts,
				optionSage, optionSpoiler, optionOriginalPoster, userIcon, collectNewsFields());
	}

	private DraftsStorage.CaptchaDraft captureCaptchaDraft() {
		return captchaController.createDraft(captchaForm.getInput());
	}

	private PostingCaptchaController.CaptchaViewModel captchaState() {
		return new ViewModelProvider(this).get(PostingCaptchaController.CaptchaViewModel.class);
	}

	@Override
	public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putString(ReplyReceipt.ATTEMPT, replyAttempt);

		if (captchaForm != null) {
			DraftsStorage.CaptchaDraft draft = captureCaptchaDraft();
			outState.putString(EXTRA_CAPTCHA_DRAFT_KEY, captchaState().retainDraft(draft));
			ChanConfiguration.Captcha config = Chan.get(getChanName()).configuration.safe().obtainCaptcha(draft.captchaType);
			Bundle reusable = captchaController.saveReusableDraft(draft, config);
			if (reusable != null) outState.putBundle(EXTRA_REUSABLE_CAPTCHA, reusable);
		}
		Bundle captchaDialog = captureCaptchaDialog();
		if (captchaDialog == null && hasPendingCaptchaDialog()) captchaDialog = pendingCaptchaDialog;
		if (captchaDialog != null) outState.putBundle(EXTRA_CAPTCHA_DIALOG, captchaDialog);
		if (imeEditorId != View.NO_ID) {
			outState.putInt(EXTRA_IME_EDITOR, imeEditorId);
			outState.putBoolean(EXTRA_IME_VISIBLE, captchaDialog == null && imeVisible);
		}
		saveDraftIfNeeded();
	}

	@Override
	public void onResume() {
		super.onResume();
		if (allowPosting && "fourchan".equals(getChanName())
				&& FourchanBrowserSession.consumeRetryPosting()) {
			if (isFourchanWebPosting()) {
				FourchanBrowserSession.log("fourchan_retry_ignored web=true");
			} else if (!refreshFourchanCaptchaDelayed(false)) {
				// The user has just passed the 4chan verification in the visible browser.
				// Refresh the manual CAPTCHA with the clearance the browser stored.
				captchaController.refreshCaptcha(this, false, false, true);
			}
		}
		attachmentController.resumeCompression();
		if (postingAppearance != null) {
			postingAppearance.activateToolbar(((FragmentHandler) requireActivity()).getToolbarView());
		}
		if (commentView != null) {
			applyPostingFieldVisibility();
			resizeComment(true);
		}

		// A rollover starts only with its OP payload. Leave unrelated shared inputs queued.
		if (allowPosting && !sendCoordinator.isSendSuccess() && !requireArguments().getBoolean(EXTRA_ROLLOVER)) {
			consumeFuturePostText();
			if (attachmentController.canAttach()) {
				ArrayList<DraftsStorage.AttachmentDraft> futureAttachmentDrafts = draftController.getFutureAttachmentDrafts();
				if (!futureAttachmentDrafts.isEmpty()) {
					attachmentController.addFutureAttachments(futureAttachmentDrafts);
					draftController.consumeFutureAttachmentDrafts();
				}
			}
		}
		requireArguments().putBoolean(EXTRA_ROLLOVER, false);

		sendCoordinator.deliverPendingUiEvents();
		draftController.resetSavedGuard();
		if (!allowPosting || sendCoordinator.isSendSuccess()) {
			pendingCaptchaDialog = null;
			((FragmentHandler) requireActivity()).removeFragment();
		} else {
			View view = requireView();
			ConcurrentUtils.HANDLER.postDelayed(warmAttachmentGallery, 500);
			if (hasPendingCaptchaDialog()) {
				restoreIme = false;
				view.invalidate(); // Restore the separate window once the posting view is attached and visible.
				return;
			}
			if (restoreIme) {
				restoreIme = false;
				View target = view.findViewById(imeEditorId);
				if (target instanceof EditText editor && editor.isShown() && editor.isEnabled() && editor.requestFocus()
						&& imeVisible) {
					initialKeyboardRequest = new PostingKeyboardRequest(requireActivity().getWindow(), view, editor,
							() -> isResumed() && getView() == view);
				}
			}
			if (initialKeyboardRequest != null) initialKeyboardRequest.start();
		}
	}

	@Override
	public void onPause() {
		ConcurrentUtils.HANDLER.removeCallbacks(warmAttachmentGallery);
		AttachmentGalleryThumbnailCache.stopPostingWarmup(this);
		if (initialKeyboardRequest != null) initialKeyboardRequest.cancel("paused");
		if (postingAppearance != null) {
			Bundle openDialog = captureCaptchaDialog();
			if (openDialog != null) pendingCaptchaDialog = openDialog;
			postingAppearance.cancelAttachmentReveal();
			postingAppearance.deactivateToolbar();
		}
		super.onPause();
	}

	private void warmAttachmentGallery() {
		if (isResumed() && isVisible() && allowPosting && !sendCoordinator.isSendSuccess()
				&& attachmentController.canAttach()) {
			AttachmentGalleryThumbnailCache.warmPosting(requireContext(), this);
		}
	}

	private boolean hasPendingCaptchaDialog() {
		if (pendingCaptchaDialog != null && (postingAppearance == null
				|| !captchaController.isGraphicChallenge(pendingCaptchaDialog.getLong("challengeTime")))) {
			pendingCaptchaDialog = null;
		}
		return pendingCaptchaDialog != null;
	}

	private Bundle captureCaptchaDialog() {
		if (postingAppearance == null) return null;
		long time = captchaController.getLoadTime();
		if (!captchaController.isGraphicChallenge(time)) return null;
		Bundle dialog = postingAppearance.captureImageCaptchaDialogState();
		if (dialog != null) dialog.putLong("challengeTime", time);
		return dialog;
	}

	public boolean consumeFuturePostText() {
		if (!allowPosting || commentView == null) {
			return false;
		}
		String text = Preferences.consumeFuturePostText();
		if (StringUtils.isEmpty(text)) {
			return false;
		}
		Editable editable = commentView.getText();
		if (editable.length() > 0 && editable.charAt(editable.length() - 1) != '\n') {
			editable.append('\n');
		}
		editable.append(text);
		commentView.setSelection(editable.length());
		commentView.requestFocus();
		draftController.storePostDraft(capturePostDraft());
		return true;
	}

	@Override
	public void onChansChanged(Collection<String> changed, Collection<String> removed) {
		if (changed.contains(getChanName()) || removed.contains(getChanName())) {
			updatePostingConfigurationIfNeeded();
			if (!allowPosting) {
				((FragmentHandler) requireActivity()).removeFragment();
			}
		}
	}

	// Should be called both from onDestroyView (1) and onSaveInstanceState (2).
	// 1: Ensures draft is saved when user leaves posting screen.
	// 2: Ensures draft is saved when activity is recreated.
	private void saveDraftIfNeeded() {
		draftController.saveDraft(sendCoordinator.isSendSuccess(), getChanName(), this::capturePostDraft, this::captureCaptchaDraft);
	}

	@Override
	public void onRefreshCaptcha(boolean forceRefresh) {
		if (websiteFormPreferenceCookie != null) return;
		long remaining = "fourchan".equals(getChanName())
				? FourchanChanPerformer.captchaCooldownRemaining() : 0L;
		View view = getView();
		if (remaining > 0L && view != null) {
			// Asking again during the window only restarts it, so wait it out first.
			FourchanBrowserSession.log("captcha_refresh_delayed ms=" + remaining);
			int seconds = (int) (remaining / 1000L) + 1;
			ClickableToast.show(getResources().getQuantityString(
					R.plurals.capthca_cooldown_message__format, seconds, seconds));
			scheduleFourchanCooldownRefresh();
			return;
		}
		if ("fourchan".equals(getChanName())) {
			long since = android.os.SystemClock.elapsedRealtime() - fourchanLastCaptchaRequestAt;
			if (fourchanLastCaptchaRequestAt > 0L && since < 2000L) {
				// A tap right as the delayed request fires must not start a second CAPTCHA.
				FourchanBrowserSession.log("captcha_refresh_throttled ms=" + since);
				return;
			}
			fourchanLastCaptchaRequestAt = android.os.SystemClock.elapsedRealtime();
			cancelFourchanCooldownRefresh("refresh_now");
		}
		captchaController.refreshCaptcha(this, forceRefresh, false, true);
	}

	/**
	 * 4chan rejects CAPTCHA requests until its cooldown passes, and its anti-bot trust has
	 * expired by then, so the firewall page runs again before the CAPTCHA. Returns true when
	 * the load was postponed.
	 */
	private boolean refreshFourchanCaptchaDelayed(boolean mayShowLoadButton) {
		long remaining = "fourchan".equals(getChanName())
				? FourchanChanPerformer.captchaCooldownRemaining() : 0L;
		if (remaining <= 0L || getView() == null) return false;
		FourchanBrowserSession.log("captcha_load_delayed ms=" + remaining + " loadButton=" + mayShowLoadButton);
		scheduleFourchanCooldownRefresh();
		return true;
	}

	@Override
	public void onConfirmCaptcha() {
		if (postingAppearance != null) {
			postingAppearance.confirmCaptchaDialog();
			return;
		}
		submitPostingForm();
	}

	private static void addHeader(ViewGroup layout, int index, int textResId) {
		TextView textView = ViewFactory.makeListTextHeader(layout);
		textView.setText(textResId);
		layout.addView(textView, index);
		float density = ResourceUtils.obtainDensity(textView);
		textView.setPadding((int) (4f * density), 0, (int) (4f * density), 0);
		ViewUtils.setNewMargin(textView, 0, 0, 0, (int) (-8f * density));
	}

	private void updatePostingConfiguration(boolean views, boolean attachmentOptions, boolean attachmentCount) {
		ChanConfiguration.Posting posting = postingConfiguration;
		if (views) {
			String lastUserIcon = getUserIcon();
			userIconItems = posting.userIcons.size() > 0 ? posting.userIcons : null;
			if (userIconItems != null) {
				int lastUserIconIndex = -1;
				ArrayList<String> items = new ArrayList<>();
				items.add(posting.userIconDefaultLabel != null ? posting.userIconDefaultLabel : getString(R.string.no_icon));
				for (int i = 0; i < userIconItems.size(); i++) {
					Pair<String, String> iconItem = userIconItems.get(i);
					items.add(iconItem.second);
					if (CommonUtils.equals(lastUserIcon, iconItem.first)) {
						lastUserIconIndex = i;
					}
				}
				if (posting.userIconUris.isEmpty()) {
					iconView.setItems(items);
				} else {
					ArrayList<Uri> icons = new ArrayList<>(items.size());
					icons.add(posting.userIconUris.get("anonymous"));
					for (Pair<String, String> iconItem : userIconItems) icons.add(posting.userIconUris.get(iconItem.first));
					iconView.setItems(items, Chan.get(getChanName()), icons);
				}
				iconView.setVisibility(View.VISIBLE);
				iconView.setSelection(lastUserIconIndex + 1);
			} else {
				iconView.setVisibility(View.GONE);
			}
			boolean needPassword = false;
			Chan chan = Chan.get(getChanName());
			ChanConfiguration.Board board = chan.configuration.safe().obtainBoard(getChanName());
			if (board.allowDeleting) {
				ChanConfiguration.Deleting deleting = chan.configuration.safe().obtainDeleting(getChanName());
				needPassword = deleting != null && deleting.password;
			}
			deletionPasswordSupported = needPassword;
			applyPostingFieldVisibility();
			sageCheckBox.setVisibility(posting.optionSage ? View.VISIBLE : View.GONE);
			spoilerCheckBox.setVisibility(posting.optionSpoiler ? View.VISIBLE : View.GONE);
			originalPosterCheckBox.setVisibility(posting.optionOriginalPoster ? View.VISIBLE : View.GONE);
			if (postingAppearance != null) postingAppearance.syncOptionsVisibility();
			else checkBoxParent.setVisibility(posting.optionSage || posting.optionSpoiler || posting.optionOriginalPoster
					? View.VISIBLE : View.GONE);
			commentEditWatcher.updateConfiguration(postingConfiguration);
		}
		attachmentController.updateConfiguration(posting, attachmentOptions, attachmentCount);
	}

	private void applyPostingFieldVisibility() {
		ChanConfiguration.Posting posting = postingConfiguration;
		nameView.setVisibility(posting.allowName && !Preferences.isPostingNameHidden() ? View.VISIBLE : View.GONE);
		emailView.setVisibility(posting.allowEmail && !Preferences.isPostingEmailHidden() ? View.VISIBLE : View.GONE);
		passwordView.setVisibility(deletionPasswordSupported && !Preferences.isPostingPasswordHidden()
				? View.VISIBLE : View.GONE);
		subjectView.setVisibility(posting.allowSubject && !Preferences.isPostingSubjectHidden()
				? View.VISIBLE : View.GONE);
		int newsVisibility = posting.allowNewsFields ? View.VISIBLE : View.GONE;
		newsLinkView.setVisibility(newsVisibility);
		newsCategoryView.setVisibility(newsVisibility);
		newsFullTextView.setVisibility(newsVisibility);
		newsHiddenView.setVisibility(newsVisibility);
		commentView.setHint(posting.allowNewsFields ? R.string.onechan_intro : R.string.comment);
		// Hide the section as well when all its fields and the forum's icon selector are hidden.
		boolean showBlock = nameView.getVisibility() == View.VISIBLE || emailView.getVisibility() == View.VISIBLE
				|| passwordView.getVisibility() == View.VISIBLE || iconView.getVisibility() == View.VISIBLE;
		personalDataBlock.setVisibility(showBlock ? View.VISIBLE : View.GONE);
		PostingFormAppearance.syncFieldVisibility(nameView, emailView, passwordView, subjectView,
				newsLinkView, newsCategoryView, newsFullTextView);
	}

	private boolean compareListOfPairs(List<Pair<String, String>> first, List<Pair<String, String>> second) {
		if (first.size() != second.size()) {
			return false;
		}
		for (int i = 0; i < first.size(); i++) {
			if (!CommonUtils.equals(first.get(i).first, second.get(i).first)
					|| !CommonUtils.equals(first.get(i).second, second.get(i).second)) {
				return false;
			}
		}
		return true;
	}

	private void updatePostingConfigurationIfNeeded() {
		Chan chan = Chan.get(getChanName());
		ChanConfiguration.Posting oldPosting = postingConfiguration;
		ChanConfiguration.Posting newPosting = chan.configuration
				.safe().obtainPosting(getBoardName(), getThreadNumber() == null);
		if (newPosting == null) {
			allowPosting = false;
			newPosting = new ChanConfiguration.Posting();
		} else {
			allowPosting = chan.configuration.safe().obtainBoard(getBoardName()).allowPosting;
		}
		boolean views = oldPosting.allowName != newPosting.allowName || oldPosting.allowEmail != newPosting.allowEmail
				|| oldPosting.allowTripcode != newPosting.allowTripcode
				|| oldPosting.allowSubject != newPosting.allowSubject || oldPosting.optionSage != newPosting.optionSage
				|| oldPosting.optionSpoiler != newPosting.optionSpoiler
				|| oldPosting.optionOriginalPoster != newPosting.optionOriginalPoster
				|| oldPosting.allowNewsFields != newPosting.allowNewsFields
				|| !oldPosting.newsCategories.equals(newPosting.newsCategories)
				|| !oldPosting.userIconUris.equals(newPosting.userIconUris)
				|| !CommonUtils.equals(oldPosting.userIconDefaultLabel, newPosting.userIconDefaultLabel)
				|| oldPosting.maxCommentLength != newPosting.maxCommentLength
				|| !CommonUtils.equals(oldPosting.maxCommentLengthEncoding, newPosting.maxCommentLengthEncoding)
				|| !compareListOfPairs(oldPosting.userIcons, newPosting.userIcons);
		boolean attachmentOptions = oldPosting.attachmentSpoiler != newPosting.attachmentSpoiler
				|| !oldPosting.attachmentMimeTypes.equals(newPosting.attachmentMimeTypes)
				|| !compareListOfPairs(oldPosting.attachmentRatings, newPosting.attachmentRatings);
		boolean attachmentCount = oldPosting.attachmentCount != newPosting.attachmentCount;
		if (views || attachmentOptions || attachmentCount) {
			postingConfiguration = newPosting;
			updatePostingConfiguration(views, attachmentOptions, attachmentCount);
			resizeComment(true);
		}
	}

	private String getUserIcon() {
		if (userIconItems != null) {
			int position = iconView.getSelectedItemPosition() - 1;
			if (position >= 0 && position < userIconItems.size()) {
				return userIconItems.get(position).first;
			}
		}
		return null;
	}

	@Override
	public void onCreateOptionsMenu(Menu menu, boolean primary) {
		menu.add(0, R.id.menu_attach, 0, R.string.attach)
				.setIcon(((FragmentHandler) requireActivity()).getActionBarIcon(R.attr.iconActionAttach))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		Chan chan = Chan.get(getChanName());
		if (getThreadNumber() != null && chan.configuration instanceof FourchanChanConfiguration fourchan
				&& fourchan.isNativeRepliesEnabled()) {
			menu.add(R.string.fourchan_open_thread_on_site).setOnMenuItemClickListener(item -> {
				openFourchanSite();
				return true;
			});
		}
	}

	private boolean openFourchanSite() {
		if (getThreadNumber() == null) return false;
		Chan chan = Chan.get(getChanName());
		Uri uri = chan.locator.safe(false).createThreadUri(getBoardName(), getThreadNumber());
		if (uri == null) {
			ClickableToast.show(R.string.unknown_address);
			return false;
		}
		saveDraftIfNeeded();
		PostingFormDiagnostics.recordNetwork(PostingFormDiagnostics.captureId(), "fourchan_browser_opened");
		((FragmentHandler) requireActivity()).pushFragment(BrowserFragment.forFourchanPage(uri));
		return true;
	}

	/**
	 * The native CAPTCHA and reply POST go to {@code sys.4chan.org}, so the browser check has
	 * to be passed on that host; opening the thread on {@code boards.4chan.org} may leave the
	 * native request without a clearance of its own.
	 */
	private boolean openFourchanVerification() {
		if (getThreadNumber() == null) return false;
		saveDraftIfNeeded();
		PostingFormDiagnostics.recordNetwork(PostingFormDiagnostics.captureId(),
				"fourchan_verification_opened");
		((FragmentHandler) requireActivity()).pushFragment(BrowserFragment.forFourchanVerification(true));
		return true;
	}

	/**
	 * Opens the CAPTCHA URL as a navigation. 4chan answers the native XHR with the anti-bot
	 * refusal but gives a browser the firewall page that grants the session, so the page is
	 * rendered briefly and the reply retries afterwards.
	 */
	private boolean openFourchanFirewall() {
		if (getThreadNumber() == null) return false;
		Uri firewallUri = FourchanBrowserSession.firewallUri(getBoardName(), getThreadNumber());
		FourchanBrowserSession.log("fourchan_firewall_uri " + firewallUri
				+ " cookies=" + FourchanBrowserSession.storedCookieNames(firewallUri.getHost())
				+ " cookieValues=" + FourchanBrowserSession.storedCookieValues(firewallUri.getHost()));
		saveDraftIfNeeded();
		PostingFormDiagnostics.recordNetwork(PostingFormDiagnostics.captureId(),
				"fourchan_firewall_opened");
		((FragmentHandler) requireActivity()).pushFragment(BrowserFragment.forFourchanFirewall(firewallUri));
		return true;
	}

	/**
	 * 4chan rate-limits CAPTCHA requests and reports the remaining seconds in the response.
	 * Its anti-bot trust expires faster than that cooldown, so after the wait the firewall
	 * page has to run again before the CAPTCHA request. Only one action is kept pending.
	 */
	private void scheduleFourchanCooldownRefresh() {
		long remaining = FourchanChanPerformer.captchaCooldownRemaining();
		if (remaining <= 0L || !"fourchan".equals(getChanName()) || !allowPosting) return;
		View view = getView();
		if (view == null) return;
		cancelFourchanCooldownRefresh("reschedule");
		FourchanBrowserSession.log("captcha_firewall_scheduled ms=" + remaining
				+ " firewallAgeMs=" + FourchanBrowserSession.firewallAgeMillis());
		fourchanCooldownRunnable = () -> {
			fourchanCooldownRunnable = null;
			long since = android.os.SystemClock.elapsedRealtime() - fourchanLastCaptchaRequestAt;
			if (fourchanLastCaptchaRequestAt > 0L && since < 2000L) {
				FourchanBrowserSession.log("captcha_firewall_fire_skipped reason=recent ms=" + since);
				return;
			}
			boolean freshFirewall = FourchanBrowserSession.firewallAgeMillis() < 60_000L;
			FourchanBrowserSession.log("captcha_firewall_fire action="
					+ (freshFirewall ? "captcha" : "firewall")
					+ " firewallAgeMs=" + FourchanBrowserSession.firewallAgeMillis());
			if (!isAdded() || !allowPosting) {
				// The reply form was left (for example the thread is opened in a browser).
				// Keep the retry for the next onResume instead of dropping this cooldown.
				FourchanBrowserSession.log("captcha_firewall_deferred added=" + isAdded()
						+ " allowPosting=" + allowPosting);
				FourchanBrowserSession.requestRetryAfterBrowser(true);
				return;
			}
			fourchanLastCaptchaRequestAt = android.os.SystemClock.elapsedRealtime();
			if (freshFirewall) {
				// The firewall page set _tcs recently; it is still fresh, so ask for the
				// CAPTCHA without loading the firewall page again (that would reset the cd).
				captchaController.refreshCaptcha(PostingFragment.this, false, false, true);
			} else {
				openFourchanFirewall();
			}
		};
		view.postDelayed(fourchanCooldownRunnable, remaining + 1000L);
	}

	private void cancelFourchanCooldownRefresh(String reason) {
		if (fourchanCooldownRunnable == null) return;
		View view = getView();
		if (view != null) view.removeCallbacks(fourchanCooldownRunnable);
		fourchanCooldownRunnable = null;
		FourchanBrowserSession.log("captcha_firewall_cancelled reason=" + reason);
	}

	private boolean showFourchanBrowserChallenge(ErrorItem errorItem) {
		if (errorItem == null || !"fourchan".equals(getChanName())) return false;
		if (errorItem.type == ErrorItem.Type.BROWSER_CHALLENGE) {
			ClickableToast.show(getString(R.string.soyjak_browser_challenge), null,
					new ClickableToast.Button(R.string.fourchan_open_browser, true,
							() -> openFourchanVerification()));
			return true;
		}
		String message = errorItem.message;
		if (message != null && (message.contains("spur.us") || message.contains("mcl.io"))) {
			// 4chan's anti-bot refused the native CAPTCHA. Its firewall page passes in a browser.
			ClickableToast.show(errorItem.toString(), null,
					new ClickableToast.Button(R.string.fourchan_open_browser, true,
							() -> openFourchanFirewall()));
			return true;
		}
		return false;
	}

	private boolean showU18chanBrowserChallenge(ErrorItem errorItem) {
		if (errorItem == null || !U18chanBrowserSession.CHAN_NAME.equals(getChanName())) return false;
		if (errorItem.type == ErrorItem.Type.FIREWALL_BLOCK || errorItem.type == ErrorItem.Type.BROWSER_CHALLENGE) {
			U18chanBrowserSession.clearStoredClearance();
			ClickableToast.show(getString(R.string.soyjak_browser_challenge), null,
					new ClickableToast.Button(R.string.fourchan_open_browser, true, this::prepareU18chanWebPost));
			return true;
		}
		return false;
	}

	@Override
	public void onPrepareOptionsMenu(Menu menu, boolean primary) {
		boolean available = attachmentController.canAttach();
		menu.findItem(R.id.menu_attach).setVisible(postingAppearance == null && available);
		updateAttachmentUiState();
	}

	private void updateAttachmentUiState() {
		if (postingAppearance != null) postingAppearance.setAttachmentState(attachmentController.getUiState());
	}

	private void onAttachmentAction() {
		PostingAttachmentState state = attachmentController.getUiState();
		updateAttachmentUiState();
		if (state.importing) {
			ClickableToast.show(R.string.processing_data__ellipsis);
		} else if (postingAppearance != null && postingAppearance.hasKeyboardActions() && state.atLimit()) {
			if (initialKeyboardRequest != null) {
				initialKeyboardRequest.cancel("attachment_grid"); initialKeyboardRequest = null;
			}
			postingAppearance.showAttachments();
		} else if (state.canAdd()) attachmentController.openPicker();
	}

	@Override
	public UriPasteEditText.PasteResult onUrisWithAllowedMimeTypePasted(
			List<UriPasteEditText.UriContent> uriContents) {
		return attachmentController.onUrisWithAllowedMimeTypePasted(uriContents);
	}

	@Override
	public boolean onMenuItemSelected(MenuItem item) {
		if (item.getItemId() == R.id.menu_attach) {
			attachmentController.openPicker();
		}
		return true;
	}

	private void updateFocusButtons() {
		if (textFormatView == null || commentView == null || newsFullTextView == null) return;
		boolean textFocused = commentView.hasFocus() || newsFullTextView.hasFocus();
		for (int i = 0; i < textFormatView.getChildCount(); i++) {
			textFormatView.getChildAt(i).setClickable(textFocused);
		}
	}

	private final View.OnClickListener formatButtonClickListener = new View.OnClickListener() {
		@Override
		public void onClick(View v) {
			if (commentView == null) return;
			int what = (int) v.getTag();
			EditText input = formatNewsFullText && newsFullTextView.isShown() ? newsFullTextView : commentView;
			switch (what) {
				case ChanMarkup.TAG_QUOTE: {
					if (commentEditor != null && commentEditor.getTag(ChanMarkup.TAG_QUOTE, false) != null) {
						commentEditor.formatSelectedText(input, what);
					} else {
						formatQuote(input);
					}
					break;
				}
				default: {
					if (commentEditor != null) commentEditor.formatSelectedText(input, what);
					break;
				}
			}
			InputMethodManager inputMethodManager = (InputMethodManager) requireContext()
					.getSystemService(Context.INPUT_METHOD_SERVICE);
			if (inputMethodManager != null) {
				inputMethodManager.showSoftInput(input, 0);
			}
		}
	};

	private int getServerCommandButtons() {
		if (!allowPosting) {
			return 0;
		}
		if (CHAN_NAME_APACHAN.equals(getChanName())) {
			return SERVER_COMMAND_BUTTON_APACHAN_VIDEO;
		}
		if (!CHAN_NAME_DVACH.equals(getChanName())) return 0;
		Chan chan = Chan.get(getChanName());
		if (!(chan.configuration instanceof DvachChanConfiguration)) {
			return 0;
		}
		DvachChanConfiguration configuration = (DvachChanConfiguration) chan.configuration;
		int buttons = 0;
		if (configuration.isMonkeyButtonEnabled()) {
			buttons |= SERVER_COMMAND_BUTTON_MONKEY;
		}
		if (configuration.isArtMonkeyButtonEnabled()
				&& Preferences.checkHasMultipleValues(Preferences.getCaptchaPass(chan))) {
			buttons |= SERVER_COMMAND_BUTTON_ART_MONKEY;
		}
		return buttons;
	}

	private void insertServerCommand(String command) {
		Editable editable = commentView.getText();
		int length = editable.length();
		int rawSelectionStart = commentView.getSelectionStart();
		int rawSelectionEnd = commentView.getSelectionEnd();
		if (rawSelectionStart < 0) {
			rawSelectionStart = length;
		}
		if (rawSelectionEnd < 0) {
			rawSelectionEnd = rawSelectionStart;
		}
		int selectionStart = Math.min(Math.min(rawSelectionStart, rawSelectionEnd), length);
		int selectionEnd = Math.min(Math.max(rawSelectionStart, rawSelectionEnd), length);

		int lineStart = selectionStart;
		while (lineStart > 0 && editable.charAt(lineStart - 1) != '\n') {
			lineStart--;
		}
		boolean hasTextBeforeCursor = false;
		for (int i = lineStart; i < selectionStart; i++) {
			if (!Character.isWhitespace(editable.charAt(i))) {
				hasTextBeforeCursor = true;
				break;
			}
		}

		SpannableStringBuilder replacement = new SpannableStringBuilder();
		if (hasTextBeforeCursor) {
			replacement.append('\n');
		}
		replacement.append(command).append(' ');
		if (selectionStart != selectionEnd) {
			replacement.append(editable, selectionStart, selectionEnd);
		}
		editable.replace(selectionStart, selectionEnd, replacement);
		commentView.setSelection(selectionStart + replacement.length());
		commentView.requestFocus();
		InputMethodManager inputMethodManager = (InputMethodManager) requireContext()
				.getSystemService(Context.INPUT_METHOD_SERVICE);
		if (inputMethodManager != null) {
			inputMethodManager.showSoftInput(commentView, 0);
		}
	}

	private void insertWrappedMarkup(String open, String close) {
		Editable editable = commentView.getText();
		int length = editable.length();
		int rawSelectionStart = commentView.getSelectionStart();
		int rawSelectionEnd = commentView.getSelectionEnd();
		if (rawSelectionStart < 0) rawSelectionStart = length;
		if (rawSelectionEnd < 0) rawSelectionEnd = rawSelectionStart;
		int selectionStart = Math.min(Math.min(rawSelectionStart, rawSelectionEnd), length);
		int selectionEnd = Math.min(Math.max(rawSelectionStart, rawSelectionEnd), length);
		CharSequence selectedText = editable.subSequence(selectionStart, selectionEnd);
		editable.replace(selectionStart, selectionEnd, open + selectedText + close);
		int contentStart = selectionStart + open.length();
		commentView.setSelection(contentStart, contentStart + selectedText.length());
	}

	private boolean isFourchanWebPosting() {
		return "fourchan".equals(getChanName()) && websiteFormPreferenceCookie == null && allowPosting;
	}

	private void updateSendButtonState() {
		if (sendButton == null) return;
		boolean available = sendButtonEnabled && !attachmentController.isAttachmentImportInProgress()
				&& !preparingReply;
		if (isFourchanWebPosting()) {
			// The CAPTCHA is solved on the real 4chan page in the posting dialog; attachments
			// are uploaded from that page as well.
			boolean content = commentView != null && !commentView.getText().toString().trim().isEmpty()
					|| attachmentController.hasSendAttachments();
			sendButton.setEnabled(available && content
					&& (postingAppearance == null || postingAppearance.canActivatePrimary()));
		} else if (websiteFormPreferenceCookie != null) {
			sendButton.setEnabled(allowPosting && available && !attachmentController.isCompressionInProgress());
		} else if (postingAppearance != null) {
			boolean solve = postingAppearance.needsCaptchaSolution();
			boolean content = commentView != null && !commentView.getText().toString().trim().isEmpty()
					|| attachmentController.hasSendAttachments();
			sendButton.setEnabled(available && postingAppearance.canActivatePrimary()
					&& (solve ? !captchaController.isLoading()
							: !attachmentController.isCompressionInProgress() && captchaController.canSend() && content));
		} else sendButton.setEnabled(available && !attachmentController.isCompressionInProgress()
				&& captchaController.canSend());
		if (postingAppearance != null) postingAppearance.updateSendState();
	}

	private void onPrimaryAction() {
		if (websiteFormPreferenceCookie != null) {
			if (sendButton.isEnabled()) showWebsitePostingDialog();
			return;
		}
		if ("soyjak".equals(getChanName())) {
			if (sendButton.isEnabled()) showSoyjakPostChallenge();
			return;
		}
		if (isFourchanWebPosting()) {
			if (sendButton.isEnabled()) showFourchanPostChallenge();
			return;
		}
		if (postingAppearance != null) {
			// Always re-read real captcha/input state; a painted success accent is not validation.
			captchaForm.publishCurrentPresentation();
			updateSendButtonState();
			if (!sendButton.isEnabled()) return;
			postingAppearance.finishPrimaryTransition();
			if (postingAppearance.needsCaptchaSolution()) {
				postingAppearance.requestCaptchaSolution();
				return;
			}
		}
		submitPostingForm();
	}

	private void showWebsitePostingDialog() {
		Chan chan = Chan.get(getChanName());
		String thread = getThreadNumber();
		Uri uri = thread != null ? chan.locator.safe(false).createThreadUri(getBoardName(), thread)
				: chan.locator.safe(false).createBoardUri(getBoardName(), 0);
		if (uri == null || !"https".equals(uri.getScheme()) || !chan.locator.isChanHost(uri.getHost())) {
			ClickableToast.show(R.string.unknown_address);
			return;
		}
		Uri form = uri.buildUpon().fragment("postform").build();
		String cookie = websiteFormPreferenceCookie;
		String message = commentView.getText().toString();
		boolean copyText = !StringUtils.isEmpty(message);
		MotionDialogBuilder.standard(requireContext())
				.setTitle(R.string.aoba_open_post_form)
				.setMessage(copyText ? R.string.aoba_post_form_copy_help : R.string.aoba_post_form_help)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(copyText ? R.string.aoba_copy_and_open_form : R.string.aoba_open_post_form,
						(dialog, which) -> {
							draftController.storePostDraft(capturePostDraft());
							if (copyText) StringUtils.copyToClipboard(requireContext(), message);
							Runnable openForm = () -> {
								if (isAdded() && isResumed()) NavigationUtils.handleUri(requireContext(), chan.name,
										form, NavigationUtils.BrowserType.APP_WEBVIEW);
							};
							if (Preferences.isUsePrivateBrowser()) openForm.run();
							else android.webkit.CookieManager.getInstance().setCookie(uri.toString(), cookie,
									ignored -> openForm.run());
						})
				.show();
	}

	void onSoyjakLimitChanged(String board) {
		if (getView() != null && "soyjak".equals(getChanName()) && board.equals(getBoardName())) {
			updatePostingConfigurationIfNeeded();
		}
	}

	private void showSoyjakPostChallenge() {
		prepareReply(false);
	}

	private void showFourchanPostChallenge() {
		prepareReply(true);
	}

	private String getTextIfVisible(TextView view) {
		return view.getVisibility() == View.VISIBLE ? StringUtils.nullIfEmpty(view.getText().toString()) : null;
	}

	private record ReplyForm(String name, String subject, String email, String password, boolean sage, String flag) {}

	private ReplyForm visibleReplyFields() {
		return new ReplyForm(getTextIfVisible(nameView), getTextIfVisible(subjectView), getTextIfVisible(emailView),
				getTextIfVisible(passwordView), isCheckedIfVisible(sageCheckBox),
				iconView.getVisibility() == View.VISIBLE ? getUserIcon() : null);
	}

	private void prepareReply(boolean fourchan) {
		if (fourchan) {
			// A rules refresh can finish while the screen is paused, before its observer resumes.
			updatePostingConfigurationIfNeeded();
			if (!allowPosting) return;
		}
		if (preparingReply || attachmentController.isImportInProgress()
				|| attachmentController.isCompressionInProgress()) {
			ClickableToast.show(R.string.processing_data__ellipsis);
			return;
		}
		if (!isResumed() || getParentFragmentManager().isStateSaved()) return;
		PostingAttachmentsController.SendAttachments selection;
		try {
			selection = attachmentController.createSendAttachments();
		} catch (PostingAttachmentsController.AttachmentSelectionException e) {
			ClickableToast.show(e.message);
			return;
		} catch (PostingAttachmentsController.CompressionUnavailableException e) {
			attachmentController.handleCompressionUnavailable(e);
			return;
		}
		int count = selection.hashes.size();
		if (fourchan && count > 1) {
			ClickableToast.show(R.string.posting_selection_over_limit);
			return;
		}
		DraftsStorage.PostDraft draft = capturePostDraft();
		if (count == 0 && StringUtils.emptyIfNull(draft.comment).trim().isEmpty()) return;
		if (count != (draft.attachmentDrafts != null ? draft.attachmentDrafts.size() : 0)) {
			ClickableToast.show(R.string.posting_selection_missing);
			return;
		}
		ReplyForm form = visibleReplyFields();
		String fingerprint = replyFingerprint(draft);
		draftController.storePostDraft(draft);
		if (!fourchan && SoyjakPostChallenge.isManualWebViewControl()) {
			// The stock site fallback must stay reachable even when native file validation fails.
			SoyjakPostChallenge.show(getParentFragmentManager(), draft.boardName, draft.threadNumber,
					form.subject(), draft.comment, form.email(), form.password(), form.sage());
			return;
		}
		PreparedReplyFiles files = new PreparedReplyFiles(count);
		if (count == 0) {
			openReply(draft, fingerprint, form, files, fourchan, false);
			return;
		}
		FourchanChanConfiguration config = fourchan
				? (FourchanChanConfiguration) Chan.get(draft.chanName).configuration : null;
		View owner = requireView();
		DraftsStorage storage = DraftsStorage.getInstance();
		storage.retainAttachmentDrafts(selection.hashes);
		preparingReply = true;
		updateSendButtonState();
		ClickableToast.show(R.string.processing_data__ellipsis);
		String failure = getString(R.string.posting_prepare_failed);
		try {
			ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
				String error = null;
				try {
					files.prepare(storage, selection, config, draft.boardName);
				} catch (chan.content.ApiException e) {
					error = e.getErrorItem().toString();
				} catch (IOException | RuntimeException | OutOfMemoryError e) {
					error = failure;
				}
				String message = error;
				ConcurrentUtils.HANDLER.post(() -> {
					// Acquire before releasing the sources. The result can share a digest with a source.
					storage.retainAttachmentDrafts(files.hashes);
					boolean handedOff = false;
					try {
						if (getView() != owner) return;
						preparingReply = false;
						updateSendButtonState();
						if (!isResumed() || getParentFragmentManager().isStateSaved()) return;
						if (message != null) {
							ClickableToast.show(message);
							return;
						}
						if (!allowPosting || attachmentController.isImportInProgress()
								|| attachmentController.isCompressionInProgress()
								|| count > postingConfiguration.attachmentCount
								|| !form.equals(visibleReplyFields())
								|| !fingerprint.equals(replyFingerprint(capturePostDraft()))
								|| !fingerprint.equals(replyFingerprint(storage.getPostDraft(
										draft.chanName, draft.boardName, draft.threadNumber)))) {
							ClickableToast.show(R.string.posting_reply_changed);
							return;
						}
						openReply(draft, fingerprint, form, files, fourchan, selection.attachments[0].optionSpoiler);
						handedOff = true;
					} finally {
						if (!handedOff) storage.releaseAttachmentDrafts(files.hashes);
						storage.releaseAttachmentDrafts(selection.hashes);
					}
				});
			});
		} catch (java.util.concurrent.RejectedExecutionException e) {
			storage.releaseAttachmentDrafts(selection.hashes);
			preparingReply = false;
			updateSendButtonState();
			ClickableToast.show(failure);
		}
	}

	private void openReply(DraftsStorage.PostDraft draft, String fingerprint, ReplyForm form,
			PreparedReplyFiles files, boolean fourchan, boolean spoiler) {
		replyAttempt = UUID.randomUUID().toString();
		if (fourchan) {
			boolean upload = !files.paths.isEmpty();
			FourchanPostChallenge.show(getParentFragmentManager(), draft.boardName, draft.threadNumber,
					draft.comment, form.name(), form.email(), form.password(), form.sage(),
					upload ? files.paths.get(0) : null, upload ? files.names.get(0) : null,
					upload ? files.mimes.get(0) : null, spoiler, fingerprint, replyAttempt, form.flag());
		} else {
			SoyjakPostChallenge.show(getParentFragmentManager(), draft.boardName, draft.threadNumber,
					form.subject(), draft.comment, form.email(), form.password(), form.sage(), files.paths,
					files.names, files.mimes, files.sizes, fingerprint, replyAttempt);
		}
	}

	private static String replyFingerprint(DraftsStorage.PostDraft draft) {
		if (draft == null) return "";
		ArrayList<String> fields = new ArrayList<>();
		fields.add(draft.chanName);
		fields.add(draft.boardName);
		fields.add(draft.threadNumber);
		fields.add(draft.name);
		fields.add(draft.email);
		fields.add(draft.password);
		fields.add(draft.subject);
		fields.add(draft.comment);
		fields.add(Boolean.toString(draft.optionSage));
		fields.add(Boolean.toString(draft.optionSpoiler));
		fields.add(Boolean.toString(draft.optionOriginalPoster));
		fields.add(draft.userIcon);
		if (draft.newsFields != null) {
			fields.add(draft.newsFields.link());
			fields.add(draft.newsFields.fullText());
			fields.add(draft.newsFields.category());
			fields.add(Boolean.toString(draft.newsFields.hidden()));
		}
		if (draft.attachmentDrafts != null) {
			for (DraftsStorage.AttachmentDraft attachment : draft.attachmentDrafts) {
				fields.add(attachment.attachmentId);
				fields.add(attachment.photoEditorRequest);
				fields.add(attachment.hash);
				if (attachment.photoOptions != null) {
					fields.add(attachment.photoOptions.outputSignature());
					fields.add(Boolean.toString(attachment.photoOptions.reencode));
					fields.add(attachment.photoOptions.appliedHash);
					fields.add(attachment.photoOptions.appliedSignature);
				}
				fields.add(attachment.name);
				fields.add(attachment.rating);
				fields.add(Boolean.toString(attachment.optionUniqueHash));
				fields.add(Boolean.toString(attachment.optionRemoveMetadata));
				fields.add(Boolean.toString(attachment.optionRemoveFileName));
				fields.add(Boolean.toString(attachment.optionSpoiler));
				fields.add(Boolean.toString(attachment.forceVideoConversion));
				GraphicsUtils.Reencoding reencoding = attachment.reencoding;
				if (reencoding != null) {
					fields.add(reencoding.format);
					fields.add(Integer.toString(reencoding.quality));
					fields.add(Integer.toString(reencoding.reduce));
					fields.add(Integer.toString(reencoding.width));
					fields.add(Integer.toString(reencoding.height));
				} else {
					fields.add("");
				}
				fields.add(attachment.conversion != null ? attachment.conversion.hash : "");
			}
		}
		return FourchanDraftFingerprint.compute(fields);
	}

	private void onU18chanPostConfirmed(Bundle result) {
		if (sendCoordinator.isSendSuccess()) return;
		String currentThread = getThreadNumber();
		String resultThread = result.getString(U18chanWebPostDialog.RESULT_THREAD_ID);
		String targetThread = !StringUtils.isEmpty(currentThread) ? currentThread : resultThread;
		String postId = result.getString(U18chanWebPostDialog.RESULT_POST_ID);
		com.mishiranu.dashchan.content.model.PostNumber postNumber =
				com.mishiranu.dashchan.content.model.PostNumber.parseNullable(postId);
		String comment = result.getString(ReplyReceipt.COMMENT);
		boolean sage = result.getBoolean(ReplyReceipt.SAGE);
		boolean newThread = StringUtils.isEmpty(currentThread);

		replyAttempt = null;
		DraftsStorage storage = DraftsStorage.getInstance();
		DraftsStorage.PostDraft current = storage.getPostDraft(getChanName(), getBoardName(), currentThread);
		if (current != null) storage.removePostDraft(current);
		storage.removeCaptchaDraft();

		if (!StringUtils.isEmpty(targetThread)) {
			String cleanComment = comment;
			if (cleanComment != null && commentEditor != null) {
				cleanComment = commentEditor.removeTags(cleanComment);
			}
			String ownComment = cleanComment;
			PostingService.enqueueExternalPost(getChanName(), getBoardName(), targetThread,
					postNumber, ownComment, newThread);
			if (postNumber != null) {
				com.mishiranu.dashchan.content.database.PagesDatabase.ThreadKey threadKey =
						new com.mishiranu.dashchan.content.database.PagesDatabase.ThreadKey(
								getChanName(), getBoardName(), targetThread);
				com.mishiranu.dashchan.content.OwnPostRegistration.register(
						Preferences.isShowMyPosts(), Preferences.isTrackMyPostsEnabled(),
						() -> com.mishiranu.dashchan.content.database.CommonDatabase.getInstance()
								.getPosts().registerOwnPost(true, threadKey, postNumber),
						() -> {
							com.mishiranu.dashchan.content.storage.MyPostsStorage.getInstance().add(
									getChanName(), getBoardName(), targetThread, postNumber,
									ownComment, System.currentTimeMillis());
							com.mishiranu.dashchan.content.push.ReplyPushManager.onPostTracked(
									requireContext(), getChanName(), getBoardName(), targetThread, postNumber);
						});
			} else if (!newThread && (Preferences.isShowMyPosts() || Preferences.isTrackMyPostsEnabled())) {
				String signature = com.mishiranu.dashchan.content.model.PendingReply.outgoing(ownComment, null);
				if (signature != null) {
					com.mishiranu.dashchan.content.database.PagesDatabase.ThreadKey threadKey =
							new com.mishiranu.dashchan.content.database.PagesDatabase.ThreadKey(
									getChanName(), getBoardName(), targetThread);
					long started = result.getLong(U18chanWebPostDialog.RESULT_STARTED, System.currentTimeMillis());
					long accepted = System.currentTimeMillis();
					com.mishiranu.dashchan.content.model.PostNumber after =
							com.mishiranu.dashchan.content.database.PagesDatabase.getInstance()
									.getLastKnownPostNumber(threadKey);
					com.mishiranu.dashchan.content.database.PendingRepliesDatabase.remember(
							threadKey, after, started, accepted, signature);
				}
			}
			if (!newThread && Preferences.getFavoriteOnReply().isEnabled(sage)) {
				com.mishiranu.dashchan.content.storage.FavoritesStorage.getInstance()
						.add(getChanName(), getBoardName(), targetThread, null, true);
			}
		}
		com.mishiranu.dashchan.content.storage.StatisticsStorage.getInstance()
				.incrementPostsSent(getChanName(), newThread);
		ClickableToast.show(R.string.post_sent);
		sendCoordinator.completeExternalSuccess();
	}

	private void prepareU18chanWebPost() {
		if (preparingReply || attachmentController.isImportInProgress()
				|| attachmentController.isCompressionInProgress()) {
			ClickableToast.show(R.string.processing_data__ellipsis);
			return;
		}
		if (!isResumed() || getParentFragmentManager().isStateSaved()) return;
		PostingAttachmentsController.SendAttachments selection;
		try {
			selection = attachmentController.createSendAttachments();
		} catch (PostingAttachmentsController.AttachmentSelectionException e) {
			ClickableToast.show(e.message);
			return;
		} catch (PostingAttachmentsController.CompressionUnavailableException e) {
			attachmentController.handleCompressionUnavailable(e);
			return;
		}
		int count = selection.hashes.size();
		DraftsStorage.PostDraft draft = capturePostDraft();
		if (count == 0 && StringUtils.emptyIfNull(draft.comment).trim().isEmpty()) {
			ClickableToast.show(R.string.comment_is_empty);
			return;
		}
		if (count != (draft.attachmentDrafts != null ? draft.attachmentDrafts.size() : 0)) {
			ClickableToast.show(R.string.posting_selection_missing);
			return;
		}
		ReplyForm form = visibleReplyFields();
		boolean spoiler = isCheckedIfVisible(spoilerCheckBox);
		for (int i = 0; i < count; i++) {
			if (selection.attachments[i].optionSpoiler) spoiler = true;
		}
		boolean finalSpoiler = spoiler;
		String fingerprint = replyFingerprint(draft);
		draftController.storePostDraft(draft);
		PreparedReplyFiles files = new PreparedReplyFiles(count);
		if (count == 0) {
			replyAttempt = UUID.randomUUID().toString();
			U18chanWebPostDialog.show(getParentFragmentManager(), draft.boardName, draft.threadNumber,
					form.name(), form.email(), form.subject(), draft.comment, form.password(),
					form.sage(), finalSpoiler, files.paths, files.names, files.mimes, fingerprint, replyAttempt);
			return;
		}
		View owner = requireView();
		DraftsStorage storage = DraftsStorage.getInstance();
		storage.retainAttachmentDrafts(selection.hashes);
		preparingReply = true;
		updateSendButtonState();
		ClickableToast.show(R.string.processing_data__ellipsis);
		String failure = getString(R.string.posting_prepare_failed);
		try {
			ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
				String error = null;
				try {
					files.prepare(storage, selection, null, draft.boardName);
				} catch (chan.content.ApiException e) {
					error = e.getErrorItem().toString();
				} catch (IOException | RuntimeException | OutOfMemoryError e) {
					error = failure;
				}
				String message = error;
				ConcurrentUtils.HANDLER.post(() -> {
					storage.retainAttachmentDrafts(files.hashes);
					boolean handedOff = false;
					try {
						if (getView() != owner) return;
						preparingReply = false;
						updateSendButtonState();
						if (!isResumed() || getParentFragmentManager().isStateSaved()) return;
						if (message != null) {
							ClickableToast.show(message);
							return;
						}
						if (!allowPosting || attachmentController.isImportInProgress()
								|| attachmentController.isCompressionInProgress()
								|| count > postingConfiguration.attachmentCount) {
							ClickableToast.show(R.string.posting_reply_changed);
							return;
						}
						replyAttempt = UUID.randomUUID().toString();
						U18chanWebPostDialog.show(getParentFragmentManager(), draft.boardName, draft.threadNumber,
								form.name(), form.email(), form.subject(), draft.comment, form.password(),
								form.sage(), finalSpoiler, files.paths, files.names, files.mimes,
								fingerprint, replyAttempt);
						handedOff = true;
					} finally {
						if (!handedOff) storage.releaseAttachmentDrafts(files.hashes);
						storage.releaseAttachmentDrafts(selection.hashes);
					}
				});
			});
		} catch (java.util.concurrent.RejectedExecutionException e) {
			storage.releaseAttachmentDrafts(selection.hashes);
			preparingReply = false;
			updateSendButtonState();
			ClickableToast.show(failure);
		}
	}

	private void onReplyConfirmed(String postId, Bundle result) {
		if (sendCoordinator.isSendSuccess()) return;
		boolean matches = ReplyReceipt.matches(result, replyAttempt, getBoardName(), getThreadNumber());
		boolean validId = ReplyReceipt.isReply(postId, getThreadNumber());
		if (!matches || !validId) {
			if ("fourchan".equals(getChanName())) {
				FourchanBrowserSession.log("fourchan_web_result_ignored reason="
						+ (!matches ? "attempt" : "pid"));
			}
			return;
		}
		replyAttempt = null;
		String fingerprint = result.getString(ReplyReceipt.FINGERPRINT);
		DraftsStorage storage = DraftsStorage.getInstance();
		DraftsStorage.PostDraft current = storage.getPostDraft(getChanName(), getBoardName(), getThreadNumber());
		boolean unchanged = !StringUtils.isEmpty(fingerprint) && fingerprint.equals(replyFingerprint(capturePostDraft()));
		if (unchanged && fingerprint.equals(replyFingerprint(current))) storage.removePostDraft(current);
		storage.removeCaptchaDraft();
		if ("fourchan".equals(getChanName())) ClickableToast.show(R.string.post_sent);
		if (getActivity() instanceof MainActivity activity) {
			activity.onExternalPostSent(getChanName(), getBoardName(), getThreadNumber(), postId,
					result.getString(ReplyReceipt.COMMENT), result.getBoolean(ReplyReceipt.SAGE));
		}
		if ("fourchan".equals(getChanName())) {
			FourchanBrowserSession.log("fourchan_web_refresh_queued pid=" + postId
					+ " draft=" + (unchanged ? "same" : "changed"));
		}
		// The post is confirmed even when the user edited the draft during sending.
		// Close the posting screen so the refreshed thread becomes visible; keep the
		// newer draft in storage when it differs from the sent revision.
		sendCoordinator.completeExternalSuccess();
	}

	private boolean isCheckedIfVisible(CheckBox checkBox) {
		return checkBox.getVisibility() == View.VISIBLE && checkBox.isChecked();
	}

	private NewsPostFields collectNewsFields() {
		return postingConfiguration.allowNewsFields ? new NewsPostFields(getTextIfVisible(newsLinkView),
				getTextIfVisible(newsFullTextView), getTextIfVisible(newsCategoryView),
				isCheckedIfVisible(newsHiddenView)) : NewsPostFields.EMPTY;
	}

	// Send boundary: visible fields, password/rating fallback and a copied captcha payload.
	// Keep draft persistence before service handoff and cancel separate from minimize.
	private void submitPostingForm() {
		// IME/dialog confirmation must take the same route as the visible send button.
		if ("soyjak".equals(getChanName()) || isFourchanWebPosting()) {
			if (sendButton != null && sendButton.isEnabled()) onPrimaryAction();
			return;
		}
		if (U18chanBrowserSession.CHAN_NAME.equals(getChanName()) && attachmentController.getUiState().count > 0) {
			prepareU18chanWebPost();
			return;
		}
		if (attachmentController.isImportInProgress()) {
			ClickableToast.show(R.string.processing_data__ellipsis);
			return;
		}
		if (sendCoordinator.canSend()) {
			if (captchaController.isMtcaptchaExpired()) {
				ClickableToast.show(R.string.captcha_is_not_valid);
				onRefreshCaptcha(false);
				return;
			}
			try {
				if (sendCoordinator.send(collectPostingFormData(), this::capturePostDraft, this::captureCaptchaDraft)) {
					captchaController.consumeMtcaptchaResponse();
				}
			} catch (PostingAttachmentsController.AttachmentSelectionException e) {
				ClickableToast.show(e.message);
			} catch (PostingAttachmentsController.CompressionUnavailableException e) {
				attachmentController.handleCompressionUnavailable(e);
			}
		}
	}

	private PostingFormData collectPostingFormData() {
		String subject = getTextIfVisible(subjectView);
		String comment = getTextIfVisible(commentView);
		String name = getTextIfVisible(nameView);
		String email = getTextIfVisible(emailView);
		// Hiding the password is presentation-only: keep a custom draft password and its fallback.
		String password = PostingFormData.resolvePassword(deletionPasswordSupported
				? StringUtils.nullIfEmpty(passwordView.getText().toString()) : null,
				() -> Preferences.getPassword(Chan.get(getChanName())));
		boolean optionSage = isCheckedIfVisible(sageCheckBox);
		boolean optionSpoiler = isCheckedIfVisible(spoilerCheckBox);
		boolean optionOriginalPoster = isCheckedIfVisible(originalPosterCheckBox);
		String userIcon = iconView.getVisibility() == View.VISIBLE ? getUserIcon() : null;
		PostingAttachmentsController.SendAttachments sendAttachments = attachmentController.createSendAttachments();
		PostingCaptchaController.CaptchaSnapshot captcha = captchaController.snapshot(captchaForm.getInput());
		return new PostingFormData(subject, comment, name, email, password, optionSage, optionSpoiler,
				optionOriginalPoster, userIcon, sendAttachments, captcha, collectNewsFields());
	}

	public void handleFailResult(PostingService.FailResult failResult) {
		sendCoordinator.handleFailResult(failResult);
	}

	// ActivityResult boundary: preserve request codes, URI order and stale-editor identity checks.
	private void handlePostingActivityResult(int requestCode, int resultCode, Intent data) {
		com.mishiranu.dashchan.ui.UiLifecycleDiagnostics.event(this,
				"activity_result request=" + requestCode + " ok=" + (resultCode == Activity.RESULT_OK)
						+ " view=" + (getView() != null));
		attachmentController.handleActivityResult(requestCode, resultCode, data);
	}

	@Override
	public AttachmentHolder getAttachmentHolder(int index) {
		return attachmentController.getAttachmentHolder(index);
	}

	@Override public boolean canWriteHiddenThread(int index) {
		return attachmentController.canWriteHiddenThread(index);
	}

	@Override public void writeHiddenThread(int index, String sourceHash, String sourceName) {
		attachmentController.writeHiddenThread(requireActivity(), index, sourceHash, sourceName);
	}
	@Override public boolean canConvertVideoAttachment(int index) { return attachmentController.canConvertVideoAttachment(index); }
	@Override public boolean hasVideoConversionDetails(int index) { return attachmentController.hasVideoConversionDetails(index); }
	@Override public void showVideoConversionDetails(int index, String sourceHash) { attachmentController.showVideoConversionDetails(index, sourceHash); }
	@Override public int[] getVideoConversionPosition(int index) { return attachmentController.getVideoConversionPosition(index); }
	@Override public VideoSizeSummary getVideoSizeSummary(int index, String hash, String name) {
		return attachmentController.getVideoSizeSummary(index, hash, name);
	}
	@Override public Runnable observeVideoConversion(androidx.lifecycle.LifecycleOwner owner, Runnable changed) {
		return attachmentController.observeVideoConversion(owner, changed);
	}
	@Override public void convertVideoAttachment(int index, String sourceHash, String sourceName) {
		attachmentController.convertVideoAttachment(index, sourceHash, sourceName);
	}
	@Override public void convertVideoAttachment(int index, String sourceHash, String sourceName,
			com.mishiranu.dashchan.media.compression.CompressionSettings.Format format) {
		attachmentController.convertVideoAttachment(index, sourceHash, sourceName, format);
	}

	@Override
	public List<Pair<String, String>> getAttachmentRatingItems() {
		return attachmentController.getAttachmentRatingItems();
	}

	@Override
	public ChanConfiguration.Posting getPostingConfiguration() {
		return postingConfiguration;
	}

	private PostingSendCoordinator.Host createSendHost() {
		return new PostingSendCoordinator.Host() {
			@Override public boolean isResumed() { return PostingFragment.this.isResumed(); }
			@Override public void showPostingState(boolean allowDialog, boolean progressMode, SendPostTask.ProgressState progressState,
					int attachmentIndex, int attachmentsCount) {
				if (allowDialog && progressDialog == null) {
					progressDialog = new ProgressDialog(requireContext(), progressMode ? "%1$d / %2$d kB" : null);
					progressDialog.setOnCancelListener(d -> sendCoordinator.cancel());
					progressDialog.setButton(ProgressDialog.BUTTON_POSITIVE, getString(R.string.minimize),
							(d, w) -> sendCoordinator.minimize());
					progressDialog.setButton(ProgressDialog.BUTTON_NEGATIVE, getString(android.R.string.cancel),
							(d, w) -> sendCoordinator.cancel());
					progressDialog.show();
				}
				if (progressDialog == null) {
					return;
				}
				switch (progressState) {
					case CONNECTING: {
						progressDialog.setMax(1);
						progressDialog.setIndeterminate(true);
						progressDialog.setMessage(getString(R.string.sending__ellipsis));
						break;
					}
					case SENDING: {
						progressDialog.setIndeterminate(false);
						if (progressMode) {
							progressDialog.setMessage(getString(R.string.sending_number_of_number__ellipsis_format,
									attachmentIndex + 1, attachmentsCount));
						} else {
							progressDialog.setMessage(getString(R.string.sending__ellipsis));
						}
						break;
					}
					case PROCESSING: {
						progressDialog.setIndeterminate(false);
						progressDialog.setMessage(getString(R.string.processing_data__ellipsis));
						break;
					}
				}

			}
			@Override public void updatePostingProgress(long progress, long progressMax) {
				if (progressDialog != null) {
					progressDialog.setMax((int) (progressMax / 1000));
					progressDialog.setValue((int) (progress / 1000));
				}
			}
			@Override public void dismissPostingProgress() {
				if (progressDialog != null) progressDialog.dismiss();
				progressDialog = null;
			}
			@Override public void forgetPostingProgress() { progressDialog = null; }
			@Override public void setSendButtonEnabled(boolean enabled) {
				sendButtonEnabled = enabled;
				if (sendButton != null) updateSendButtonState();
			}
			@Override public void closePostingFragment() {
				((FragmentHandler) requireActivity()).removeFragment();
			}
			@Override public void showPostingFailure(PostingService.FailResult failResult) {
				if (showFourchanBrowserChallenge(failResult.errorItem)) return;
				if (showU18chanBrowserChallenge(failResult.errorItem)) return;
				if (failResult.extra != null) {
					ClickableToast.show(failResult.errorItem.toString(), null, new ClickableToast
							.Button(R.string.details, false, () -> new SendPostFailDetailsDialog(failResult.extra)
							.show(getChildFragmentManager(), null)));
				} else {
					ClickableToast.show(failResult.errorItem);
				}
			}
			@Override public void refreshCaptcha(boolean mayShowLoadButton) {
				captchaController.refreshCaptcha(PostingFragment.this, false, mayShowLoadButton, true);
			}
			@Override public void updatePostingConfigurationIfNeeded() { PostingFragment.this.updatePostingConfigurationIfNeeded(); }
		};
	}

	private PostingCaptchaController.Host createCaptchaHost() {
		return new PostingCaptchaController.Host() {
			@Override public void updateSendButtonState() { PostingFragment.this.updateSendButtonState(); }
			@Override public void showLoading() { captchaForm.showLoading(); }
			@Override public void setInput(String text) { captchaForm.setText(text); }
			@Override public void setPresentationRestoring(boolean restoring) { captchaForm.setPresentationRestoring(restoring); }
			@Override public void showError(ErrorItem errorItem) {
				if (!showFourchanBrowserChallenge(errorItem)) {
					ClickableToast.show(errorItem);
				}
				captchaForm.showError();
				scheduleFourchanCooldownRefresh();
			}
			@Override public void updatePostingConfigurationIfNeeded() { PostingFragment.this.updatePostingConfigurationIfNeeded(); }
			@Override public void showCaptcha(ReadCaptchaTask.CaptchaState state, ChanConfiguration.Captcha.Input input,
					Bitmap image, boolean large, boolean blackAndWhite) {
				showCaptcha(state, input, image, large, blackAndWhite, false);
			}
			@Override public void showCaptcha(ReadCaptchaTask.CaptchaState state, ChanConfiguration.Captcha.Input input,
					Bitmap image, boolean large, boolean blackAndWhite, boolean answerSaved) {
				boolean invertColors = blackAndWhite && !GraphicsUtils
						.isLight(ResourceUtils.getColor(requireContext(), android.R.attr.colorBackground));
				captchaForm.showCaptcha(state, input, image, large, invertColors, answerSaved);
				if (scrollView.getScrollY() + scrollView.getHeight() >= scrollView.getChildAt(0).getHeight()) {
					scrollView.post(() -> {
						if (scrollView != null) {
							scrollView.setScrollY(Math.max(scrollView.getChildAt(0).getHeight() - scrollView.getHeight(), 0));
						}
					});
				}
			}
		};
	}

	private PostingAttachmentsController.Host createAttachmentHost() {
		return new PostingAttachmentsController.Host() {
			@Override public Context requireContext() {
				return PostingFragment.this.requireContext();
			}
			@Override public androidx.fragment.app.FragmentManager getChildFragmentManager() {
				return PostingFragment.this.getChildFragmentManager();
			}
			@Override public androidx.fragment.app.FragmentManager getParentFragmentManager() {
				return PostingFragment.this.getParentFragmentManager();
			}
			@Override public void requestStorage() {
				((FragmentHandler) requireActivity()).requestStorage();
			}
			@Override public void invalidateOptionsMenu() {
				updateAttachmentUiState();
				PostingFragment.this.invalidateOptionsMenu();
			}
			@Override public void resizeCommentAfterAttachmentChange() {
				resizeComment(true);
			}
			@Override public void saveDraftAfterAttachmentChange() {
				draftController.storePostDraft(capturePostDraft());
				if (postingAppearance != null) PostingFragment.this.updateSendButtonState();
			}
			@Override public void updateSendButtonState() {
				PostingFragment.this.updateSendButtonState();
			}
			@Override public void launchAttachmentPicker(Intent intent) {
				attachmentPicker.launch(intent);
			}
			@Override public void launchImageEditor(Intent intent) {
				imageEditor.launch(intent);
			}
			@Override public void onAttachmentDiagnostic(String event) {
				com.mishiranu.dashchan.ui.UiLifecycleDiagnostics.event(PostingFragment.this, event);
			}
		};
	}

	private void formatQuote(EditText input) {
		Editable editable = input.getText();
		String text = editable.toString();
		int first = input.getSelectionStart();
		int last = input.getSelectionEnd();
		int selectionStart = first < 0 || last < 0 ? text.length() : Math.min(text.length(), Math.min(first, last));
		int selectionEnd = first < 0 || last < 0 ? text.length() : Math.min(text.length(), Math.max(first, last));
		String selectedText = text.substring(selectionStart, selectionEnd);
		String oneSymbolBefore = text.substring(Math.max(selectionStart - 1, 0), selectionStart);
		if (selectedText.startsWith(">")) {
			String unQuotedText = removeQuoteMarkers(selectedText);
			int diff = selectedText.length() - unQuotedText.length();
			editable.replace(selectionStart, selectionEnd, unQuotedText);
			input.setSelection(selectionStart, selectionEnd - diff);
		} else {
			String firstSymbol = oneSymbolBefore.length() == 0 || oneSymbolBefore.equals("\n") ? "" : "\n";
			String quotedText = firstSymbol + "> " + addQuoteMarkers(selectedText);
			int diff = quotedText.length() - selectedText.length();
			editable.replace(selectionStart, selectionEnd, quotedText);
			int newStart = selectionStart + firstSymbol.length();
			int newEnd = selectionEnd + diff;
			if (newEnd - newStart <= 2) {
				newStart = newEnd;
			}
			input.setSelection(newStart, newEnd);
		}
	}

	private static String addQuoteMarkers(String text) {
		StringBuilder builder = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			builder.append(c);
			if (c == '\n' && (i + 1 == text.length() || text.charAt(i + 1) != '\n')) builder.append("> ");
		}
		return builder.toString();
	}

	private static String removeQuoteMarkers(String text) {
		StringBuilder builder = new StringBuilder(text.length());
		boolean lineStart = true;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (lineStart && c == '>') {
				if (i + 1 < text.length() && text.charAt(i + 1) == ' ') {
					i++;
				}
				lineStart = false;
				continue;
			}
			builder.append(c);
			lineStart = c == '\n';
		}
		return builder.toString();
	}

	private void resizeComment(boolean post) {
		scrollView.removeCallbacks(resizeComment);
		if (post) {
			scrollView.post(resizeComment);
		} else {
			resizeComment.run();
		}
	}

	private final Runnable resizeComment = () -> {
		PostingCommentSizing.apply(scrollView, commentView, detail -> {
			if (formDiagnostics != null) formDiagnostics.decision(detail);
		});
	};

	private boolean isCommentKeyboardVisible() {
		return PostingCommentSizing.isKeyboardVisible(scrollView);
	}

	private boolean revealCommentAfterLayout;

	private void scheduleCommentCursorVisibility() {
		if (scrollView != null && commentView != null) {
			revealCommentAfterLayout = true;
			scrollView.invalidate();
		}
	}

	private final ViewTreeObserver.OnWindowFocusChangeListener captchaWindowFocus = focused -> {
		if (focused && pendingCaptchaDialog != null && scrollView != null) scrollView.invalidate();
	};

	private final ViewTreeObserver.OnPreDrawListener showCommentAfterLayout = () -> {
		View form = getView();
		if (form != null && isResumed() && !restoreIme && form.hasWindowFocus()
				&& !requireActivity().isChangingConfigurations()) {
			if (hasPendingCaptchaDialog() && postingAppearance.restoreImageCaptchaDialogState(pendingCaptchaDialog)) {
				pendingCaptchaDialog = null;
				return true;
			}
			WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(form);
			if (insets != null) {
				imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
				View focused = form.findFocus();
				if (focused instanceof EditText && focused.getId() != View.NO_ID) imeEditorId = focused.getId();
			}
		}
		if (revealCommentAfterLayout) {
			revealCommentAfterLayout = false;
			if (formDiagnostics != null) formDiagnostics.decision("reveal_requested ime=" + isCommentKeyboardVisible()
					+ " editorFocus=" + (commentView != null && commentView.hasFocus()));
			if (scrollView != null && commentView != null && commentView.hasFocus() && isCommentKeyboardVisible()) {
				int selection = commentView.getSelectionEnd();
				// Revealing only the caret can leave the rest of the editor below the viewport.
				// Use the final laid-out bounds, including the background underline and padding.
				int availableHeight = scrollView.getHeight() - scrollView.getPaddingTop()
						- scrollView.getPaddingBottom();
				if (commentView.getHeight() > 0 && commentView.getHeight() <= availableHeight) {
					// Reveal the caret inside the editor without starting a second, competing
					// parent scroll animation through bringPointIntoView().
					Layout textLayout = commentView.getLayout();
					int textHeight = commentView.getHeight() - commentView.getCompoundPaddingTop()
							- commentView.getCompoundPaddingBottom();
					if (selection >= 0 && textLayout != null && textHeight > 0) {
						int line = textLayout.getLineForOffset(selection);
						int textY = Math.max(commentView.getScrollY(), textLayout.getLineBottom(line) - textHeight);
						textY = Math.min(textY, textLayout.getLineTop(line));
						int maxTextY = Math.max(0, textLayout.getHeight() - textHeight);
						commentView.scrollTo(commentView.getScrollX(), Math.max(0, Math.min(textY, maxTextY)));
					}
					Rect bounds = new Rect();
					// The new automatic editor owns the complete container's keyboard
					// alignment. Retain internal caret scrolling above, not a second parent reveal.
					if (PostingFormAppearance.ownsKeyboardViewport(commentView)) return true;
					commentView.getDrawingRect(bounds);
					scrollView.offsetDescendantRectToMyCoords(commentView, bounds);
					int targetY = scrollView.getScrollY();
					int visibleBottom = targetY + scrollView.getHeight() - scrollView.getPaddingBottom();
					if (bounds.bottom > visibleBottom) {
						targetY += bounds.bottom - visibleBottom;
					}
					if (bounds.top < targetY + scrollView.getPaddingTop()) {
						targetY = bounds.top - scrollView.getPaddingTop();
					}
					if (formDiagnostics != null) formDiagnostics.decision("reveal_apply viewportScroll="
							+ scrollView.getScrollY() + " target=" + Math.max(0, targetY));
					scrollView.scrollTo(scrollView.getScrollX(), Math.max(0, targetY));
				} else if (selection >= 0) {
					// If the window cannot fit even the editor, prioritize the insertion point.
					commentView.bringPointIntoView(selection);
					if (formDiagnostics != null) formDiagnostics.decision("reveal_caret_fallback selection=" + selection);
				}
			}
		}
		return true;
	};

	private class MarkupButtonsBuilder implements View.OnLayoutChangeListener, Runnable {
		private final boolean addPaddingToRoot;
		private int lastWidth;

		public MarkupButtonsBuilder(boolean addPaddingToRoot, int initialWidth) {
			this.addPaddingToRoot = addPaddingToRoot;
			textFormatView.addOnLayoutChangeListener(this);
			lastWidth = initialWidth;
			fillContainer();
		}

		@Override
		public void onLayoutChange(View v, int left, int top, int right, int bottom,
				int oldLeft, int oldTop, int oldRight, int oldBottom) {
			if (textFormatView != null) {
				int width = textFormatView.getWidth();
				if (lastWidth != width) {
					lastWidth = width;
					textFormatView.removeCallbacks(this);
					textFormatView.post(this);
				}
			}
		}

		@Override
		public void run() {
			if (textFormatView != null) {
				fillContainer();
			}
		}

		private int lastSupportedTags;
		private int lastDisplayedTags;
		private int lastServerCommandButtons;

		private void fillContainer() {
			boolean newForm = postingAppearance != null;
			float density = ResourceUtils.obtainDensity(getResources());
			int maxButtonsWidth = lastWidth - textFormatView.getPaddingLeft() - textFormatView.getPaddingRight();
			int buttonMarginLeft = newForm ? 0 : (int) (-4f * density);
			int serverCommandButtons = getServerCommandButtons();
			int serverCommandButtonCount = Integer.bitCount(serverCommandButtons);
			if (serverCommandButtonCount > 0) {
				int commandButtonsWidth = (int) (serverCommandButtonCount
						* SERVER_COMMAND_BUTTON_WIDTH_DP * density)
						+ serverCommandButtonCount * buttonMarginLeft;
				maxButtonsWidth -= commandButtonsWidth;
			}
			Pair<Integer, Integer> supportedAndDisplayedTags = MarkupButtonProvider
					.obtainSupportedAndDisplayedTags(allowPosting ? Chan.get(getChanName()).markup : null,
							getBoardName(), density, maxButtonsWidth, buttonMarginLeft);
			int supportedTags = supportedAndDisplayedTags.first;
			int displayedTags = newForm ? supportedTags : supportedAndDisplayedTags.second;
			if (lastSupportedTags == supportedTags && lastDisplayedTags == displayedTags
					&& lastServerCommandButtons == serverCommandButtons) {
				return;
			}

			lastSupportedTags = supportedTags;
			lastDisplayedTags = displayedTags;
			lastServerCommandButtons = serverCommandButtons;
			if (commentEditor != null) {
				commentEditor.handleSimilar(supportedTags);
			}
			if (newForm) postingAppearance.resetCommands();
			textFormatView.removeAllViews();
			boolean firstMarkupButton = true;
			for (MarkupButtonProvider provider : MarkupButtonProvider.iterable(displayedTags)) {
				Button button = provider.createButton(textFormatView.getContext(),
						android.R.attr.borderlessButtonStyle);
				ViewUtils.setTextSizeScaled(button, 14);
				LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams
						((int) ((newForm ? Math.max(48, provider.widthDp) : provider.widthDp) * density),
								(int) ((newForm ? 48f : 40f) * density));
				if (!firstMarkupButton) {
					layoutParams.leftMargin = buttonMarginLeft;
				}
				button.setTag(provider.tag);
				button.setOnClickListener(formatButtonClickListener);
				button.setPadding(0, 0, 0, 0);
				button.setAllCaps(false);
				provider.applyTextAndStyle(button);
				if (newForm) postingAppearance.styleMarkup(button, provider.tag);
				textFormatView.addView(button, layoutParams);
				firstMarkupButton = false;
			}
			if ((serverCommandButtons & SERVER_COMMAND_BUTTON_MONKEY) != 0) {
				addServerCommandButton(R.drawable.ic_monkey_text, R.string.monkey_command_button,
						COMMAND_MONKEY, density, buttonMarginLeft);
			}
			if ((serverCommandButtons & SERVER_COMMAND_BUTTON_ART_MONKEY) != 0) {
				addServerCommandButton(R.drawable.ic_art_monkey_image, R.string.artmonkey_command_button,
						COMMAND_ART_MONKEY, density, buttonMarginLeft);
			}
			if ((serverCommandButtons & SERVER_COMMAND_BUTTON_APACHAN_VIDEO) != 0) {
				addWrappedMarkupButton(R.drawable.ic_play_circle_outline, R.string.apachan_video_button,
						"[video]", "[/video]", density, buttonMarginLeft);
			}
			textFormatView.setVisibility(textFormatView.getChildCount() > 0 ? View.VISIBLE : View.GONE);
			if (newForm) postingAppearance.formattingVisibility(textFormatView.getChildCount() > 0);

			if (addPaddingToRoot) {
				int padding;
				if (textFormatView.getVisibility() != View.GONE) {
					int measureSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
					textFormatView.measure(measureSpec, measureSpec);
					padding = textFormatView.getMeasuredHeight();
				} else {
					padding = 0;
				}
				((ExpandedLayout) getView()).setExtraTop(padding);
			}
		}

		private void addServerCommandButton(int iconResId, int descriptionResId, String command,
				float density, int buttonMarginLeft) {
			ImageButton button = new ImageButton(textFormatView.getContext(), null,
					android.R.attr.borderlessButtonStyle);
			button.setImageResource(iconResId);
			button.setImageTintList(ResourceUtils.getColorStateList(button.getContext(),
					android.R.attr.textColorPrimary));
			button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
			int padding = (int) (8f * density);
			button.setPadding(padding, padding, padding, padding);
			String description = getString(descriptionResId);
			button.setContentDescription(description);
			button.setTooltipText(description);
			button.setOnClickListener(v -> insertServerCommand(command));
			boolean newForm = postingAppearance != null;
			if (newForm) postingAppearance.styleCommand(button);
			LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(
					(int) ((newForm ? Math.max(48, SERVER_COMMAND_BUTTON_WIDTH_DP) : SERVER_COMMAND_BUTTON_WIDTH_DP) * density),
					(int) ((newForm ? 48f : 40f) * density));
			if (textFormatView.getChildCount() > 0) {
				layoutParams.leftMargin = buttonMarginLeft;
			}
			textFormatView.addView(button, layoutParams);
		}

		private void addWrappedMarkupButton(int iconResId, int descriptionResId, String open, String close,
				float density, int buttonMarginLeft) {
			ImageButton button = new ImageButton(textFormatView.getContext(), null,
					android.R.attr.borderlessButtonStyle);
			button.setImageResource(iconResId);
			button.setImageTintList(ResourceUtils.getColorStateList(button.getContext(),
					android.R.attr.textColorPrimary));
			button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
			int padding = (int) (8f * density);
			button.setPadding(padding, padding, padding, padding);
			String description = getString(descriptionResId);
			button.setContentDescription(description);
			button.setTooltipText(description);
			button.setOnClickListener(v -> insertWrappedMarkup(open, close));
			boolean newForm = postingAppearance != null;
			if (newForm) postingAppearance.styleCommand(button);
			LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(
					(int) ((newForm ? Math.max(48, SERVER_COMMAND_BUTTON_WIDTH_DP) : SERVER_COMMAND_BUTTON_WIDTH_DP) * density),
					(int) ((newForm ? 48f : 40f) * density));
			if (textFormatView.getChildCount() > 0) layoutParams.leftMargin = buttonMarginLeft;
			textFormatView.addView(button, layoutParams);
		}
	}
}

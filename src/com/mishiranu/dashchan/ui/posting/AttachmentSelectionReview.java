package com.mishiranu.dashchan.ui.posting;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.content.CachedMedia;
import com.mishiranu.dashchan.content.security.SecureDialog;
import com.mishiranu.dashchan.graphics.DecoderDrawable;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.PhotoView;
import com.mishiranu.dashchan.widget.PhotoViewPager;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import static com.mishiranu.dashchan.ui.posting.AttachmentSelectionBar.dp;

/** Read-only media pages. The parent picker is the only owner of checked state and attachment results. */
public final class AttachmentSelectionReview extends DialogFragment implements PhotoViewPager.Adapter {
	static final String TAG = "attachment.gallery.review";
	private static final String PAGES = "pages", SESSION = "session", INDEX = "index", PLAYER = "review.player";
	static void open(FragmentManager manager,String session,ArrayList<Bundle> pages) {
		if (pages.isEmpty() || manager.isStateSaved() || manager.findFragmentByTag(TAG) != null) return;
		Bundle args = new Bundle(); args.putString(SESSION,session); args.putParcelableArrayList(PAGES,pages);
		AttachmentSelectionReview f = new AttachmentSelectionReview(); f.setArguments(args); f.showNow(manager,TAG);
	}

	private ArrayList<Bundle> pages;
	private String session;
	private int index, playerGeneration;
	private ExecutorService loader, playback;
	private Future<?> preparing;
	private final Handler ui = new Handler(Looper.getMainLooper());
	private PhotoViewPager pager;
	private ImageButton mark, play;
	private TextView position;
	private android.widget.ProgressBar preparingIndicator;
	private Button attach;
	private AppearanceColors colors;

	private AttachmentGalleryFragment picker() {
		return getParentFragment() instanceof AttachmentGalleryFragment f ? f : null;
	}
	@Override public void onCreate(Bundle saved) {
		super.onCreate(saved);
		pages = AndroidUtils.getParcelableArrayList(requireArguments(),PAGES,Bundle.class);
		session = requireArguments().getString(SESSION);
		if (pages == null) pages = new ArrayList<>();
		index = Math.max(0,Math.min(pages.size()-1,saved != null ? saved.getInt(INDEX) : 0));
	}
	@Override @NonNull public Dialog onCreateDialog(Bundle saved) {
		Context c = requireContext();
		colors = AttachmentSelectionBar.palette(c,true);
		Dialog dialog = new SecureDialog(c,android.R.style.Theme_Material_NoActionBar);
		Window window = dialog.getWindow();
		if (window != null) {
			WindowCompat.setDecorFitsSystemWindows(window,false);
			ViewUtils.setStatusBarColor(window, colors.window);
			ViewUtils.setNavigationBarColor(window, colors.window);
			var ctl = WindowCompat.getInsetsController(window,window.getDecorView());
			ctl.setAppearanceLightNavigationBars(false); ctl.setAppearanceLightStatusBars(false);
		}
		LinearLayout root = new LinearLayout(c); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(colors.window);
		ViewCompat.setOnApplyWindowInsetsListener(root,(v,in)->{
			Insets safe = in.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout());
			v.setPadding(safe.left,safe.top,safe.right,safe.bottom); return in;
		});
		FrameLayout top = new FrameLayout(c);
		position = new TextView(c); InterfaceAppearance.mediaCaption(position); position.setGravity(Gravity.CENTER);
		position.setTextColor(colors.onSurface); position.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
		FrameLayout.LayoutParams center = new FrameLayout.LayoutParams(-1,-1); center.setMargins(dp(c,52),0,dp(c,52),0);
		top.addView(position,center);
		ImageButton back = icon(c,R.drawable.ic_arrow_back,R.string.attachment_gallery_back);
		back.setOnClickListener(v->dismiss()); top.addView(back,square(c,48,Gravity.LEFT|Gravity.CENTER_VERTICAL));
		mark = icon(c,R.drawable.ic_editor_done,R.string.attachment_gallery_select);
		mark.setOnClickListener(v->{var p=picker(); if(p!=null && !pages.isEmpty()) p.reviewToggle(key());});
		top.addView(mark,square(c,48,Gravity.RIGHT|Gravity.CENTER_VERTICAL));root.addView(top,-1,dp(c,52));
		FrameLayout stage = new FrameLayout(c);
		loader = Executors.newFixedThreadPool(2); playback = Executors.newSingleThreadExecutor();
		pager = new PhotoViewPager(c,this);
		pager.setInnerPadding(dp(c,8)); pager.setFocusable(true);
		pager.setAccessibilityDelegate(new View.AccessibilityDelegate(){
			@Override public void onInitializeAccessibilityNodeInfo(View v,AccessibilityNodeInfo info) {
				super.onInitializeAccessibilityNodeInfo(v,info);info.setScrollable(pages.size()>1);
				if(index+1<pages.size())info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
				if(index>0)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
			}
			@Override public boolean performAccessibilityAction(View v,int action,Bundle args) {
				if(action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD&&index+1<pages.size()){pager.setCurrentIndex(index+1);return true;}
				if(action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD&&index>0){pager.setCurrentIndex(index-1);return true;}
				return super.performAccessibilityAction(v,action,args);
			}
		});
		stage.addView(pager,-1,-1);
		play = icon(c,R.drawable.ic_play_arrow,R.string.attachment_gallery_review_play);
		play.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),
				AttachmentSelectionBar.pill(c,0xb3222830),null));
		play.setOnClickListener(v->playVideo());play.setVisibility(View.GONE);
		stage.addView(play,square(c,56,Gravity.CENTER));
		preparingIndicator=new android.widget.ProgressBar(c);
		preparingIndicator.setVisibility(View.GONE);
		preparingIndicator.setContentDescription(c.getString(R.string.processing_data__ellipsis));
		stage.addView(preparingIndicator,square(c,32,Gravity.CENTER));
		root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
		FrameLayout foot = new FrameLayout(c); foot.setPadding(dp(c,12),dp(c,3),dp(c,12),dp(c,10));
		attach = AttachmentSelectionBar.action(c,true,true);
		attach.setOnClickListener(v->{var p=picker();if(p!=null)p.confirmReview();});
		boolean right = Preferences.getAttachmentGalleryAttachSide()==Preferences.AttachmentGalleryAttachSide.RIGHT;
		foot.addView(attach,new FrameLayout.LayoutParams(-2,-2,(right?Gravity.RIGHT:Gravity.LEFT)|Gravity.CENTER_VERTICAL));
		root.addView(foot,-1,-2);
		dialog.setContentView(root);
		com.mishiranu.dashchan.widget.PredictiveBackMotion.installDialogDismissal(dialog);
		dialog.setOnKeyListener((d,key,event)->{
			int step=key==KeyEvent.KEYCODE_DPAD_RIGHT?1:key==KeyEvent.KEYCODE_DPAD_LEFT?-1:0;
			if(step==0||!pager.hasFocus())return false;
			if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0) pager.setCurrentIndex(index+step);
			return true;
		});
		if(!pages.isEmpty()){pager.setCount(pages.size()); pager.setCurrentIndex(index);}
		return dialog;
	}
	@Override public void onStart() {
		super.onStart(); Window w=requireDialog().getWindow(); if(w!=null)w.setLayout(-1,-1);
		if(pages.isEmpty()){dismiss();return;} sync();
	}
	@Override public void onSaveInstanceState(@NonNull Bundle state){super.onSaveInstanceState(state);state.putInt(INDEX,index);}
	void addPageKeys(java.util.Set<String> keys) {
		if (pages != null) for (Bundle row : pages) keys.add(row.getString("key"));
	}
	private String key(){return pages.get(index).getString("key");}
	void sync(){
		AttachmentGalleryFragment p=picker();
		if(p==null || attach==null || pages.isEmpty())return;
		boolean checked=p.reviewContains(key());
		attach.setText(getString(R.string.attachment_gallery_attach_count,p.reviewCount()));attach.setEnabled(p.reviewCanAttach());
		position.setText(getString(R.string.attachment_gallery_review_page,index+1,pages.size()));
		mark.setSelected(checked); mark.setEnabled(p.reviewCanToggle(key()));
		mark.setContentDescription(getString(checked?R.string.attachment_gallery_deselect_named:R.string.attachment_gallery_select_named,
				pages.get(index).getString("name","")));
		GradientDrawable dot=AttachmentSelectionBar.pill(mark.getContext(),checked?colors.primary:Color.TRANSPARENT);
		dot.setStroke(dp(mark.getContext(),2),checked?colors.primary:colors.onSurfaceVariant);
		int inset=dp(mark.getContext(),11);
		mark.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),
				new android.graphics.drawable.InsetDrawable(dot,inset),AttachmentSelectionBar.pill(mark.getContext(),Color.WHITE)));
		mark.setImageTintList(ColorStateList.valueOf(checked?colors.onPrimary:Color.TRANSPARENT));
		pager.setContentDescription(position.getText()+", "+pages.get(index).getString("name",""));
		play.setEnabled(preparing==null);
		play.setVisibility(pages.get(index).getBoolean("video") && preparingIndicator.getVisibility()!=View.VISIBLE ? View.VISIBLE:View.GONE);
	}

	private static FrameLayout.LayoutParams square(Context c,int size,int gravity){
		int px=dp(c,size);return new FrameLayout.LayoutParams(px,px,gravity);
	}
	private static ImageButton icon(Context c,int drawable,int desc){
		ImageButton b=new ImageButton(c);b.setContentDescription(c.getString(desc));b.setImageResource(drawable);
		b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);int pad=dp(c,12);b.setPadding(pad,pad,pad,pad);
		b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),null,AttachmentSelectionBar.pill(c,Color.WHITE)));
		b.setImageTintList(ColorStateList.valueOf(Color.WHITE));return b;
	}

	private static final class Page extends FrameLayout {
		final PhotoView image; final TextView status;
		String uri; boolean detailed; int generation;
		Future<?> task; CancellationSignal signal; DecoderDrawable region;
		Page(Context context, int ink) {
			super(context);
			image = new PhotoView(context, null);
			image.setSwipeToCloseEnabled(false);
			addView(image, -1, -1);
			status = new TextView(context);
			InterfaceAppearance.mediaCaption(status);
			status.setTextColor(ink);
			status.setGravity(Gravity.CENTER);
			status.setText(R.string.attachment_gallery_preview_unavailable);
			status.setVisibility(View.GONE);
			addView(status, new LayoutParams(-1, -2, Gravity.CENTER));
		}
		void cancel(){generation++;if(signal!=null)signal.cancel();if(task!=null)task.cancel(true);task=null;signal=null;}
		void clear(){cancel();image.recycle();if(region!=null)region.recycle();region=null;uri=null;detailed=false;status.setVisibility(View.GONE);}
	}
	@Override public View onCreateView(ViewGroup parent){return new Page(parent.getContext(),colors.onSurface);}
	@Override public PhotoView getPhotoView(View page){return ((Page)page).image;}
	@Override public void onPositionChange(PhotoViewPager view,int i,View current,View left,View right,boolean manually){
		cancelVideo();
		index = i;
		for (int child = 0; child < view.getChildCount(); child++) {
			Page page = (Page) view.getChildAt(child);
			if (page != current && page != left && page != right) page.clear();
		}
		bind((Page) current, i, true);
		if (left != null) bind((Page) left, i - 1, false);
		if (right != null) bind((Page) right, i + 1, false);
		sync();
	}
	@Override public void onSwipingStateChange(PhotoViewPager v,boolean swiping){if(play!=null){if(swiping)play.setVisibility(View.GONE);else sync();}}
	@Override public boolean onVerticalGestureStart(PhotoViewPager v,float x,float y){return false;}
	@Override public void onVerticalGestureProgress(PhotoViewPager v,float distance){}
	@Override public void onVerticalGestureEnd(PhotoViewPager v,boolean cancelled){}

	private void bind(Page page, int i, boolean center) {
		Bundle row = pages.get(i);
		String key = row.getString("key");
		boolean video = row.getBoolean("video");
		boolean detailed = center && !video;
		if (key.equals(page.uri)) {
			if (page.region != null) page.region.setEnabled(detailed);
			if (page.detailed == detailed) return;
			page.cancel(); // Keep the displayed frame while changing preview resolution.
		} else {
			page.clear();
		}
		page.status.setVisibility(View.GONE);
		page.uri = key;
		page.detailed = detailed;
		Context app = page.getContext().getApplicationContext();
		int token = page.generation;
		CancellationSignal signal = new CancellationSignal();
		page.signal = signal;
		int longest = Math.max(app.getResources().getDisplayMetrics().widthPixels, app.getResources().getDisplayMetrics().heightPixels);
		int size = detailed ? Math.max(1024, Math.min(2560, longest)) : 640;
		String stageSession = session;
		page.task = loader.submit(() -> {
			Drawable drawable=null;
			try{
				Uri uri=Uri.parse(key);Bitmap b;
				if(video){
					b = AttachmentGalleryFragment.readContentThumbnail(app, uri, size, true, signal, null);
					if(b!=null)drawable=new BitmapDrawable(app.getResources(),b);
				}else{
					Bundle edit=row.getBundle("edit");FileHolder fh;
					if(edit!=null){AttachmentGalleryPreview.accessibleType(app,uri);
						File file=AttachmentGalleryStage.file(app,stageSession,edit.getString("hash"));fh=file!=null?FileHolder.obtain(file):null;}
					else if ("file".equals(uri.getScheme())) {
						File local = CachedMedia.attachmentFile(uri); fh = local != null ? FileHolder.obtain(local) : null;
					} else fh=FileHolder.obtainForStreaming(uri);
					signal.throwIfCanceled();
					b=fh!=null?fh.readImageBitmap(size,true,false):null;
					if(b!=null){
						if(detailed&&(fh.getImageWidth()>b.getWidth()||fh.getImageHeight()>b.getHeight())){
							try{drawable=new DecoderDrawable(b,fh);}catch(IOException|RuntimeException ignored){}
						}
						if(drawable==null)drawable=new BitmapDrawable(app.getResources(),b);
					}
				}
			}catch(IOException|RuntimeException|OutOfMemoryError ignored){}
			final Drawable result=drawable;
			ui.post(()->{
				if (loader == null || signal.isCanceled() || page.generation != token) {
					if (result instanceof DecoderDrawable decoded) decoded.recycle();
					else if (result instanceof BitmapDrawable bitmap) bitmap.getBitmap().recycle();
					return;
				}
				page.task=null;
				if(result==null){
					if (!page.image.hasImage() && !video) page.status.setVisibility(View.VISIBLE);
					return;
				}
				page.image.recycle();
				if (page.region != null) page.region.recycle();
				page.region = result instanceof DecoderDrawable decoded ? decoded : null;
				if (page.region != null) page.region.setEnabled(index == i);
				boolean hasAlpha = page.region != null ? page.region.hasAlpha()
						: result instanceof BitmapDrawable bitmap && bitmap.getBitmap().hasAlpha();
				page.status.setVisibility(View.GONE);
				page.image.setImage(result, hasAlpha, false, false);
			});
		});
	}
	private void playVideo(){
		if(!isResumed()||preparing!=null||playback==null||!pages.get(index).getBoolean("video")||
				getChildFragmentManager().isStateSaved()||getChildFragmentManager().findFragmentByTag(PLAYER)!=null)return;
		if(!PostingAttachmentsController.videoPreviewAllowed(true)){ClickableToast.show(R.string.attachment_gallery_video_off);return;}
		Bundle row=pages.get(index); String k=key(), name=row.getString("name"), sess=session;
		int token=++playerGeneration;Context app=requireContext().getApplicationContext();play.setEnabled(false);
		ui.postDelayed(()->{
			if(playerGeneration==token && preparing!=null && preparingIndicator!=null){
				play.setVisibility(View.GONE);preparingIndicator.setVisibility(View.VISIBLE);
			}
		},250);
		preparing=playback.submit(()->{
			AttachmentGalleryPreview.Source source;
			try{source=AttachmentGalleryPreview.prepare(app,sess,new AttachmentGalleryMedia.Item(Uri.parse(k),
					name,null,null,0,true,0,0,0,-1,0,0),row.getBundle("edit"));}
			catch(IOException|RuntimeException e){source=null;}
			final AttachmentGalleryPreview.Source ready=source;
			ui.post(()->{
				if(playerGeneration!=token||playback==null)return;preparing=null;preparingIndicator.setVisibility(View.GONE);
				if(!isResumed()||!key().equals(k)||getChildFragmentManager().isStateSaved())return;
				sync();
				if(ready==null){ClickableToast.show(R.string.attachment_gallery_preview_unavailable);return;}
				if(getChildFragmentManager().findFragmentByTag(PLAYER)==null)
					GalleryOverlay.forAttachmentVideo(Uri.fromFile(ready.file()),ready.name(),k).showNow(getChildFragmentManager(),PLAYER);
			});
		});
	}
	private void cancelVideo(){
		playerGeneration++;
		if(preparing!=null)preparing.cancel(true);
		preparing=null;
		if(preparingIndicator!=null)preparingIndicator.setVisibility(View.GONE);
	}
	@Override public void onStop(){cancelVideo();super.onStop();}
	@Override public void onDestroyView(){
		cancelVideo();
		if(pager!=null)for(int i=0;i<pager.getChildCount();i++)((Page)pager.getChildAt(i)).clear();
		if(loader!=null)loader.shutdownNow();if(playback!=null)playback.shutdownNow();
		loader=null;playback=null;pager=null;play=null;preparingIndicator=null;attach=null;position=null;mark=null;
		super.onDestroyView();
	}
}

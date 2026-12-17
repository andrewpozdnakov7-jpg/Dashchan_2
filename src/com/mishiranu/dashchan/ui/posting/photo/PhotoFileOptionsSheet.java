package com.mishiranu.dashchan.ui.posting.photo;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.transition.AutoTransition;
import android.transition.ChangeBounds;
import android.transition.TransitionManager;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.google.android.material.slider.TickVisibilityMode;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.FontManager;
import com.mishiranu.dashchan.content.security.AppSecurity;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.BackMotionSpec;
import com.mishiranu.dashchan.widget.PredictiveBackMotion;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Consumer;
import org.json.JSONException;
import org.json.JSONObject;

/** File options shared by the photo editor and the draft photo viewer. */
public final class PhotoFileOptionsSheet extends BottomSheetDialog {
    private final int width, height;
    private final boolean pixelsChanged, metadataSupported, spoilerSupported;
    private final boolean draftMode, reencodeSupported;
    private final int surfaceColor, textColor, mutedColor, accentColor, onAccentColor, borderColor;
    private final Consumer<PhotoAttachmentOptions> commit;
    private final Consumer<String> changed;
    private final Runnable closed;
    private final LinearLayout header, body;
    private final Footer footer;
    private final TextView title;
    private final MaterialButton cancel, done;
    private PhotoAttachmentOptions.Builder draft;
    private MaterialSwitch metadata, reencode;
    private TextView metadataHint, reencodeHint;
    private View controls, qualityRow, outputSettings;
    private MaterialButton editorSizeButton;
    private DraftChoiceRow draftFormatRow, draftSizeRow;
    private LinearLayout draftSizes;
    private ViewGroup draftTransitionRoot;
    private boolean formatExpanded;
    private boolean binding, sizePage, detaching;
    private int pendingWidth, pendingHeight;
    private final PredictiveBackMotion nestedBackMotion = new PredictiveBackMotion();
    private Runnable removeNestedBack;

    public PhotoFileOptionsSheet(Activity owner, PhotoAttachmentOptions options, String restored,
            boolean pixelsChanged, int width, int height, boolean metadataSupported, boolean spoilerSupported,
            Consumer<PhotoAttachmentOptions> commit, Consumer<String> changed, Runnable closed) {
        this(owner, options, restored, pixelsChanged, width, height, metadataSupported, spoilerSupported,
                commit, changed, closed, false, true);
    }

    public static PhotoFileOptionsSheet forDraft(Activity owner, PhotoAttachmentOptions options,
            int width, int height, boolean metadataSupported, boolean reencodeSupported,
            boolean spoilerSupported, Consumer<PhotoAttachmentOptions> apply, Runnable closed) {
        return new PhotoFileOptionsSheet(owner, options, null, false, width, height, metadataSupported,
                spoilerSupported, apply, null, closed, true, reencodeSupported);
    }

    private PhotoFileOptionsSheet(Activity owner, PhotoAttachmentOptions options, String restored,
            boolean pixelsChanged, int width, int height, boolean metadataSupported, boolean spoilerSupported,
            Consumer<PhotoAttachmentOptions> commit, Consumer<String> changed, Runnable closed,
            boolean draftMode, boolean reencodeSupported) {
        super(new ContextThemeWrapper(owner, draftMode
                ? R.style.Theme_Slooop_PhotoFileOptions_Draft : R.style.Theme_Slooop_PhotoFileOptions));
        this.width=width; this.height=height; this.pixelsChanged=pixelsChanged;
        this.draftMode = draftMode;
        this.reencodeSupported = reencodeSupported;
        Context context = getContext();
        surfaceColor = draftMode ? context.getColor(R.color.standard_media_surface) : EditorPalette.SECONDARY;
        textColor = draftMode ? context.getColor(R.color.standard_media_on_surface) : EditorPalette.TEXT;
        mutedColor = draftMode ? ColorUtils.blendARGB(surfaceColor, textColor, .68f) : EditorPalette.MUTED;
        accentColor = draftMode ? context.getColor(R.color.draft_photo_options_accent) : EditorPalette.ACCENT;
        onAccentColor = draftMode ? ColorUtils.blendARGB(accentColor, textColor, .76f) : EditorPalette.ON_ACCENT;
        borderColor = draftMode ? ColorUtils.blendARGB(surfaceColor, textColor, .42f) : EditorPalette.BORDER;
        this.metadataSupported=metadataSupported; this.spoilerSupported=spoilerSupported;
        this.commit=commit; this.changed=changed; this.closed=closed;
        draft=new PhotoAttachmentOptions.Builder(options);
        if (restored!=null) try {
            JSONObject j=new JSONObject(restored);
            draft=new PhotoAttachmentOptions.Builder(PhotoAttachmentOptions.fromJson(j.getJSONObject("draft")));
            sizePage=j.optBoolean("sizePage"); pendingWidth=j.optInt("pendingWidth"); pendingHeight=j.optInt("pendingHeight");
            PhotoAttachmentOptions.Builder check=new PhotoAttachmentOptions.Builder(draft.build());
            check.width=pendingWidth; check.height=pendingHeight; check.build();
        } catch (JSONException | IllegalArgumentException e) { draft=new PhotoAttachmentOptions.Builder(options); sizePage=false; }
        AppSecurity.protectDialog(this);
        Context c=getContext();
        header=new LinearLayout(c); header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dimen(R.dimen.pe_file_sheet_padding_horizontal),dimen(R.dimen.pe_file_sheet_handle_top),dimen(R.dimen.pe_file_sheet_padding_horizontal),dp(12));
        View handle=new View(c); GradientDrawable handleShape=new GradientDrawable();
        handleShape.setColor(mutedColor); handleShape.setCornerRadius(dp(2)); handle.setBackground(handleShape);
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(dimen(R.dimen.pe_file_sheet_handle_width),dimen(R.dimen.pe_file_sheet_handle_height));
        hp.gravity=Gravity.CENTER_HORIZONTAL; hp.bottomMargin=dimen(R.dimen.pe_file_sheet_title_gap); header.addView(handle,hp);
        title = text(draftMode ? R.dimen.pe_draft_file_title_size : R.dimen.pe_file_sheet_title_size, textColor);
        title.setTypeface(draftMode ? FontManager.resolveTypeface(c, true) : ResourceUtils.TYPEFACE_MEDIUM);
        title.setAccessibilityHeading(true);
        header.addView(title);
        body=new LinearLayout(c); body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dimen(R.dimen.pe_file_sheet_padding_horizontal),0,dimen(R.dimen.pe_file_sheet_padding_horizontal),0);
        NestedScrollView scroll=new NestedScrollView(c); scroll.setFillViewport(false);
        footer=new Footer(c); footer.setPadding(dimen(R.dimen.pe_file_sheet_padding_horizontal),dimen(R.dimen.pe_file_footer_padding_vertical),
                dimen(R.dimen.pe_file_sheet_padding_horizontal),dimen(R.dimen.pe_file_footer_padding_vertical));
        cancel=button(android.R.string.cancel,false); done=button(R.string.pe_color_done,true);
        footer.addView(cancel,new LinearLayout.LayoutParams(0,-2,1)); footer.addView(done,new LinearLayout.LayoutParams(0,-2,1));
        cancel.setOnClickListener(v->{if(sizePage) leaveSize(false); else cancel();});
        done.setOnClickListener(v->{
            if(sizePage) {leaveSize(true);return;}
            PhotoAttachmentOptions result=draft.build();
            done.setEnabled(false); commit.accept(result); dismiss();
        });
        View content;
        if (draftMode) {
            LinearLayout sheet = new LinearLayout(c);
            sheet.setOrientation(LinearLayout.VERTICAL);
            sheet.addView(header, new LinearLayout.LayoutParams(-1, -2));
            sheet.addView(body, new LinearLayout.LayoutParams(-1, -2));
            scroll.addView(sheet, new FrameLayout.LayoutParams(-1, -2));
            ViewCompat.setOnApplyWindowInsetsListener(scroll, (v, insets) -> {
                int bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout()).bottom;
                sheet.setPadding(0, 0, 0, dp(12) + bottom);
                return insets;
            });
            setContentView(scroll, new FrameLayout.LayoutParams(-1, -2));
            content = scroll;
        } else {
            scroll.addView(body);
            ViewGroup editorContent=new ViewGroup(c) {
                { addView(header); addView(scroll); addView(footer); }
                @Override protected void onMeasure(int ws,int hs) {
                    int w=MeasureSpec.getSize(ws), cap=owner.getWindow().getDecorView().getHeight();
                    if(cap<=0) cap=getResources().getDisplayMetrics().heightPixels;
                    WindowInsetsCompat insets=ViewCompat.getRootWindowInsets(this);
                    if(insets!=null) cap-=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout()).top;
                    if(MeasureSpec.getMode(hs)!=MeasureSpec.UNSPECIFIED) cap=Math.min(cap,MeasureSpec.getSize(hs));
                    int exact=MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY), free=MeasureSpec.makeMeasureSpec(Math.max(0,cap),MeasureSpec.AT_MOST);
                    header.measure(exact,free); footer.measure(exact,free);
                    scroll.measure(exact,MeasureSpec.makeMeasureSpec(Math.max(0,cap-header.getMeasuredHeight()-footer.getMeasuredHeight()),MeasureSpec.AT_MOST));
                    setMeasuredDimension(w,header.getMeasuredHeight()+scroll.getMeasuredHeight()+footer.getMeasuredHeight());
                }
                @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
                    int y=0; for(View child:new View[]{header,scroll,footer}) { child.layout(0,y,r-l,y+child.getMeasuredHeight()); y+=child.getMeasuredHeight(); }
                }
            };
            ViewCompat.setOnApplyWindowInsetsListener(editorContent,(v,insets)->{
                int bottom=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout()).bottom;
                int pad=dimen(R.dimen.pe_file_footer_padding_vertical);
                if(footer.getPaddingBottom()!=pad+bottom) footer.setPadding(footer.getPaddingLeft(),pad,footer.getPaddingRight(),pad+bottom);
                return insets;
            });
            setContentView(editorContent);
            content = editorContent;
        }
        setDismissWithAnimation(InterfaceMotion.isEnabled() && InterfaceMotion.duration(180)>0);
        getBehavior().setFitToContents(true); getBehavior().setSkipCollapsed(true); getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        setOnKeyListener((d,key,event)->{
            if (key == KeyEvent.KEYCODE_BACK && hasNestedSizeChoice()) {
                if (com.mishiranu.dashchan.widget.BackKeyPolicy.isConfirmedRelease(event)) closeSizeChoice();
                return true;
            }
            return false;
        });
        setOnShowListener(d->{
            View sheet=findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if(sheet!=null) {
                GradientDrawable background=new GradientDrawable(); background.setColor(surfaceColor);
                float radius = dimen(draftMode ? R.dimen.pe_draft_file_corner : R.dimen.pe_file_sheet_corner);
                background.setCornerRadii(new float[]{radius,radius,radius,radius,0,0,0,0}); sheet.setBackground(background);
                sheet.getLayoutParams().height=ViewGroup.LayoutParams.WRAP_CONTENT;
                if (draftMode && sheet.getParent() instanceof ViewGroup parent) draftTransitionRoot = parent;
            }
            if(getWindow()!=null) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); getWindow().setDimAmount(.24f);
                if(!InterfaceMotion.isEnabled() || InterfaceMotion.duration(180)==0) getWindow().setWindowAnimations(0);
            }
            ViewCompat.requestApplyInsets(content); updateNestedBack();
        });
        setOnDismissListener(d->{
            unregisterNestedBack();
            endSheetTransition();
            if(!detaching) closed.run();
        });
        rebuild();
    }
    private int dp(float value) { return Math.round(value*getContext().getResources().getDisplayMetrics().density); }
    private int dimen(int id) { return getContext().getResources().getDimensionPixelSize(id); }
    private void styleText(TextView view, int size, int color) {
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, getContext().getResources().getDimension(size));
        view.setTextColor(color);
        if (draftMode) view.setTypeface(FontManager.resolveTypeface(getContext(), false));
    }

    private TextView text(int size, int color) {
        TextView view = new TextView(getContext());
        styleText(view, size, color);
        return view;
    }
    private MaterialButton button(int label,boolean filled) {
        MaterialButton b=new MaterialButton(getContext(),null,com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(label); b.setAllCaps(false); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48)); b.setCornerRadius(dp(24));
        b.setInsetTop(0); b.setInsetBottom(0); b.setStrokeWidth(0);
        b.setBackgroundTintList(ColorStateList.valueOf(filled?accentColor:Color.TRANSPARENT));
        b.setTextColor(filled?onAccentColor:accentColor); return b;
    }
    private void rebuild() {
        TransitionManager.endTransitions(body); body.removeAllViews();
        title.setText(sizePage?R.string.pe_file_size:R.string.pe_file_options);
        if(sizePage) {buildSizes(body);return;}
        row(R.string.pe_file_unique_hash,draft.uniqueHash,true,null,value->draft.uniqueHash=value);
        if (!draftMode) addMetadataRow();
        row(R.string.remove_file_name,draft.removeFileName,true,null,value->draft.removeFileName=value);
        if (!draftMode) {
            reencodeHint=text(R.dimen.pe_file_option_supporting_size,mutedColor);
            reencode=row(R.string.reencode_image,false,true,reencodeHint,value->draft.reencode=value);
        } else {
            addDraftFormatRow();
        }
        LinearLayout output=new LinearLayout(getContext()); output.setOrientation(LinearLayout.VERTICAL);
        output.setPadding(0,dimen(R.dimen.pe_file_output_controls_top),0,0); body.addView(output); controls=output;
        LinearLayout format=new LinearLayout(getContext()); format.setGravity(Gravity.CENTER_VERTICAL); output.addView(format);
        if(draftMode || getContext().getResources().getConfiguration().fontScale>1.5f)
            format.setOrientation(LinearLayout.VERTICAL);
        if (!draftMode) {
            TextView formatLabel=text(R.dimen.pe_file_option_label_size,textColor); formatLabel.setText(R.string.pe_file_format); format.addView(formatLabel);
        }
        MaterialButtonToggleGroup group=new MaterialButtonToggleGroup(getContext()); group.setSingleSelection(true); group.setSelectionRequired(true);
        LinearLayout.LayoutParams gp=new LinearLayout.LayoutParams(format.getOrientation()==LinearLayout.VERTICAL?-1:0,-2,
                format.getOrientation()==LinearLayout.VERTICAL?0:1);
        if (!draftMode) gp.setMarginStart(dp(8));
        format.addView(group,gp);
        int jpegId=View.generateViewId(), pngId=View.generateViewId(), offId=View.generateViewId();
        int[] formats = draftMode ? new int[]{offId, jpegId, pngId} : new int[]{jpegId, pngId};
        for(int id:formats) {
            MaterialButton b=new MaterialButton(getContext(),null,com.google.android.material.R.attr.materialButtonOutlinedStyle);
            b.setId(id);
            if (id == offId) b.setText(R.string.pe_file_reencoding_off_short);
            else b.setText(id==jpegId?"JPEG":"PNG"); b.setAllCaps(false); b.setCheckable(true); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
            b.setInsetTop(0);b.setInsetBottom(0);b.setCornerRadius(dp(20));b.setStrokeColor(ColorStateList.valueOf(borderColor));
            int selectedColor = draftMode ? ColorUtils.blendARGB(surfaceColor, accentColor, .62f) : accentColor;
            b.setBackgroundTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
                    new int[]{selectedColor, Color.TRANSPARENT}));
            if (draftMode) {
                styleText(b, R.dimen.pe_file_option_label_size, textColor);
                b.setMinWidth(0);
                b.setMinimumWidth(0);
                b.setPaddingRelative(dp(6), 0, dp(6), 0);
            } else {
                b.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
                        new int[]{onAccentColor, textColor}));
            }
            group.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        }
        group.check(draftMode && !draft.reencode ? offId : draft.png ? pngId : jpegId);
        group.addOnButtonCheckedListener((g,id,checked)->{
            if (checked && !binding) {
                if (draftMode) draft.reencode = id != offId;
                if (id != offId) draft.png = id == pngId;
                sync(true);
                notifyState();
            }
        });
        LinearLayout settings = new LinearLayout(getContext());
        settings.setOrientation(LinearLayout.VERTICAL);
        output.addView(settings);
        outputSettings = settings;
        LinearLayout quality=new LinearLayout(getContext()); quality.setOrientation(LinearLayout.VERTICAL); settings.addView(quality); qualityRow=quality;
        LinearLayout qualityHeading=new LinearLayout(getContext()); qualityHeading.setGravity(Gravity.CENTER_VERTICAL); quality.addView(qualityHeading);
        TextView qTitle=text(R.dimen.pe_file_option_label_size,textColor); qTitle.setText(R.string.pe_file_quality_jpeg);qualityHeading.addView(qTitle,new LinearLayout.LayoutParams(0,-2,1));
        TextView qValue = text(R.dimen.pe_file_option_label_size, textColor);
        if (draftMode) qValue.setSingleLine(true);
        qualityHeading.addView(qValue);
        qValue.setText(percent(draft.quality));
        Slider slider=new Slider(getContext()); slider.setValueFrom(1); slider.setValueTo(100); slider.setStepSize(1); slider.setValue(draft.quality);
        slider.setLabelBehavior(com.google.android.material.slider.LabelFormatter.LABEL_GONE); slider.setContentDescription(getContext().getString(R.string.pe_file_quality_jpeg));
        slider.setTrackActiveTintList(ColorStateList.valueOf(accentColor));
        slider.setThumbTintList(ColorStateList.valueOf(draftMode ? onAccentColor : accentColor));
        if (draftMode) slider.setTickVisibilityMode(TickVisibilityMode.TICK_VISIBILITY_HIDDEN);
        slider.setTrackInactiveTintList(ColorStateList.valueOf(borderColor)); quality.addView(slider,new LinearLayout.LayoutParams(-1,dp(48)));
        slider.addOnChangeListener((view,value,fromUser)->{if(fromUser){draft.quality=Math.round(value);qValue.setText(percent(draft.quality));updateDraftFormatSummary();notifyState();}});
        if (draftMode) {
            addDraftSizeOptions(settings);
            TextView draftMetadataNote = text(R.dimen.pe_draft_file_supporting_size, mutedColor);
            draftMetadataNote.setText(R.string.pe_file_metadata_automatic_draft);
            draftMetadataNote.setPadding(0, dp(4), 0, dp(4));
            settings.addView(draftMetadataNote, new LinearLayout.LayoutParams(-1, -2));
            if (metadataSupported) metadata = row(R.string.pe_file_remove_metadata,
                    draft.removeMetadata, true, null, value -> draft.removeMetadata = value);
        } else {
            addEditorSizeOptions(settings);
        }
        if(spoilerSupported) row(R.string.spoiler,draft.spoiler,true,null,value->draft.spoiler=value);
        sync(false);
    }
    private void addMetadataRow() {
        metadataHint = text(R.dimen.pe_file_option_supporting_size, mutedColor);
        metadata = row(R.string.pe_file_remove_metadata, false, true, metadataHint, value -> draft.removeMetadata = value);
    }

    private void addDraftFormatRow() {
        draftFormatRow = new DraftChoiceRow(R.string.pe_file_reencoding);
        body.addView(draftFormatRow, new LinearLayout.LayoutParams(-1, -2));
        if (reencodeSupported) {
            draftFormatRow.setOnClickListener(v -> {
                formatExpanded = !formatExpanded;
                sync(true);
            });
        }
    }

    private void updateDraftFormatSummary() {
        if (!draftMode) return;
        Context c = getContext();
        String value = !reencodeSupported ? c.getString(R.string.pe_file_option_unsupported)
                : !draft.reencode ? c.getString(R.string.pe_file_reencoding_off_short)
                : draft.png ? "PNG" : c.getString(R.string.pe_file_jpeg_summary, percent(draft.quality));
        draftFormatRow.update(value, formatExpanded, reencodeSupported, true);
    }

    private void addDraftSizeOptions(LinearLayout settings) {
        draftSizeRow = new DraftChoiceRow(R.string.pe_file_size);
        settings.addView(draftSizeRow, new LinearLayout.LayoutParams(-1, -2));
        draftSizes = new LinearLayout(getContext());
        draftSizes.setOrientation(LinearLayout.VERTICAL);
        draftSizes.setVisibility(View.GONE);
        settings.addView(draftSizes, new LinearLayout.LayoutParams(-1, -2));
        draftSizeRow.setOnClickListener(v -> setDraftSizeChoice(!hasNestedSizeChoice(), true));
        updateSizeChoice();
    }

    private void setDraftSizeChoice(boolean show, boolean animate) {
        if (show == hasNestedSizeChoice()) return;
        if (animate) animateDraftSheet();
        if (show) {
            pendingWidth = draft.width;
            pendingHeight = draft.height;
            buildSizes(draftSizes);
        }
        draftSizes.setVisibility(show ? View.VISIBLE : View.GONE);
        updateSizeChoice();
        updateNestedBack();
    }

    private void addEditorSizeOptions(LinearLayout settings) {
        LinearLayout sizeRow = new LinearLayout(getContext());
        sizeRow.setGravity(Gravity.CENTER_VERTICAL);
        settings.addView(sizeRow);
        boolean stacked = getContext().getResources().getConfiguration().fontScale > 1.5f;
        if (stacked) sizeRow.setOrientation(LinearLayout.VERTICAL);
        TextView sizeTitle = text(R.dimen.pe_file_option_label_size, textColor);
        sizeTitle.setText(R.string.pe_file_size);
        sizeTitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sizeRow.addView(sizeTitle, new LinearLayout.LayoutParams(stacked ? -1 : 0, -2, stacked ? 0 : 1));
        editorSizeButton = button(R.string.pe_file_size, false);
        editorSizeButton.setSingleLine(false);
        editorSizeButton.setMaxLines(Integer.MAX_VALUE);
        updateSizeChoice();
        editorSizeButton.setIconResource(R.drawable.ic_arrow_drop_down);
        editorSizeButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_END);
        editorSizeButton.setIconSize(dp(24));
        editorSizeButton.setIconTint(ColorStateList.valueOf(textColor));
        editorSizeButton.setTextColor(textColor);
        sizeRow.addView(editorSizeButton, new LinearLayout.LayoutParams(stacked ? -1 : -2, -2));
        editorSizeButton.setOnClickListener(v -> {
            pendingWidth = draft.width;
            pendingHeight = draft.height;
            sizePage = true;
            rebuild();
            updateNestedBack();
            notifyState();
        });
    }

    private void updateSizeChoice() {
        String value = sizeValue(draft.width, draft.height);
        if (draftMode) {
            draftSizeRow.update(value, hasNestedSizeChoice(), true, false);
        } else {
            editorSizeButton.setText(value);
            editorSizeButton.setContentDescription(getContext().getString(R.string.pe_file_size) + ", "
                    + sizeLabel(draft.width, draft.height));
        }
    }

    private String percent(int quality) { java.text.NumberFormat f=java.text.NumberFormat.getPercentInstance(); f.setMaximumFractionDigits(0); return f.format(quality/100d); }
    private MaterialSwitch row(int label,boolean value,boolean enabled,TextView supporting,Consumer<Boolean> change) {
        LinearLayout row=new LinearLayout(getContext());row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dimen(supporting==null?R.dimen.pe_file_option_min_height:R.dimen.pe_file_option_supporting_min_height));
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); body.addView(row,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout labels=new LinearLayout(getContext()); labels.setOrientation(LinearLayout.VERTICAL);labels.setPadding(0,dp(6),dp(8),dp(6));
        labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        TextView name=text(R.dimen.pe_file_option_label_size,textColor);name.setText(label);labels.addView(name);
        if(supporting!=null) labels.addView(supporting);
        row.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        MaterialSwitch toggle=new MaterialSwitch(getContext()); toggle.setMinHeight(dp(48)); toggle.setMinimumHeight(dp(48));
        if (draftMode) {
            toggle.setThumbTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}}, new int[]{onAccentColor, surfaceColor}));
            toggle.setTrackTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}}, new int[]{accentColor, mutedColor}));
        }
        toggle.setContentDescription(getContext().getString(label));toggle.setChecked(value);toggle.setEnabled(enabled);row.addView(toggle,new LinearLayout.LayoutParams(-2,-2));
        toggle.setOnCheckedChangeListener((v,on)->{if(!binding){change.accept(on);sync(true);notifyState();}});
        row.setOnClickListener(v->{if(toggle.isEnabled())toggle.toggle();}); return toggle;
    }
    private void sync(boolean animate) {
        if (sizePage) return;
        if (draftMode) {
            syncDraft(animate);
            return;
        }
        if (animate && InterfaceMotion.isEnabled() && InterfaceMotion.duration(180) > 0) {
            AutoTransition transition = new AutoTransition();
            transition.setDuration(InterfaceMotion.duration(180));
            transition.setInterpolator(InterfaceMotion.STANDARD);
            TransitionManager.beginDelayedTransition(body, transition);
        }
        binding = true;
        boolean effective = pixelsChanged || draft.reencode;
        metadata.setChecked(effective || draft.removeMetadata);
        metadata.setEnabled(metadataSupported && !effective);
        metadataHint.setText(effective ? R.string.pe_file_metadata_automatic : R.string.pe_file_option_unsupported);
        metadataHint.setVisibility(effective || !metadataSupported ? View.VISIBLE : View.GONE);
        ((View) metadataHint.getParent().getParent()).setMinimumHeight(dimen(metadataHint.getVisibility() == View.VISIBLE
                ? R.dimen.pe_file_option_supporting_min_height : R.dimen.pe_file_option_min_height));
        metadata.setContentDescription(getContext().getString(R.string.pe_file_remove_metadata)
                + (metadataHint.getVisibility() == View.VISIBLE ? ", " + metadataHint.getText() : ""));
        reencode.setChecked(effective);
        reencode.setEnabled(!pixelsChanged);
        reencodeHint.setText(R.string.pe_file_reencoding_required);
        reencodeHint.setVisibility(pixelsChanged ? View.VISIBLE : View.GONE);
        ((View) reencodeHint.getParent().getParent()).setMinimumHeight(dimen(pixelsChanged
                ? R.dimen.pe_file_option_supporting_min_height : R.dimen.pe_file_option_min_height));
        reencode.setContentDescription(getContext().getString(R.string.reencode_image)
                + (pixelsChanged ? ", " + reencodeHint.getText() : ""));
        controls.setVisibility(effective ? View.VISIBLE : View.GONE);
        qualityRow.setVisibility(draft.png ? View.GONE : View.VISIBLE);
        binding = false;
    }

    private void syncDraft(boolean animate) {
        boolean effective = reencodeSupported && draft.reencode;
        int details = formatExpanded ? View.VISIBLE : View.GONE;
        int settings = effective ? View.VISIBLE : View.GONE;
        int quality = draft.png ? View.GONE : View.VISIBLE;
        if (animate && (controls.getVisibility() != details || outputSettings.getVisibility() != settings
                || qualityRow.getVisibility() != quality)) {
            animateDraftSheet();
        }
        if (!formatExpanded || !effective) setDraftSizeChoice(false, false);
        updateDraftFormatSummary();
        controls.setVisibility(details);
        outputSettings.setVisibility(settings);
        qualityRow.setVisibility(quality);
        if (metadata != null) ((View) metadata.getParent()).setVisibility(effective ? View.GONE : View.VISIBLE);
    }

    private void animateDraftSheet() {
        int duration = InterfaceMotion.duration(180);
        if (draftTransitionRoot == null || !InterfaceMotion.isEnabled() || duration <= 0) return;
        ChangeBounds resize = new ChangeBounds();
        resize.addTarget(com.google.android.material.R.id.design_bottom_sheet);
        resize.setDuration(duration);
        resize.setInterpolator(InterfaceMotion.STANDARD);
        TransitionManager.beginDelayedTransition(draftTransitionRoot, resize);
    }

    private void endSheetTransition() {
        TransitionManager.endTransitions(body);
        if (draftTransitionRoot != null) {
            TransitionManager.endTransitions(draftTransitionRoot);
            draftTransitionRoot = null;
        }
    }

    private String sizeLabel(int w,int h) {
        return (w==0?getContext().getString(R.string.pe_export_no_resize)+" · ":"")+sizeValue(w,h);
    }
    private String sizeValue(int w,int h) {
        int[] size=PhotoAttachmentOptions.dimensions(width,height,w,h);
        return String.format(Locale.getDefault(),"%d × %d",size[0],size[1]);
    }
    private void buildSizes(LinearLayout list) {
        list.removeAllViews();
        ArrayList<int[]> sizes=new ArrayList<>();sizes.add(new int[]{0,0});
        if(draft.width>0) sizes.add(new int[]{draft.width,draft.height});
        for(int side:new int[]{4096,3072,2048,1024}) if(side<Math.max(width,height)) {
            int[] size=EditorExportSizing.dimensions(width,height,side);boolean duplicate=false;
            for(int[] prior:sizes) if(prior[0]==size[0]&&prior[1]==size[1]) duplicate=true;
            if(!duplicate)sizes.add(size);
        }
        for(int[] size:sizes) {
            MaterialRadioButton radio=new MaterialRadioButton(getContext());radio.setText(sizeLabel(size[0],size[1]));
            styleText(radio, R.dimen.pe_file_option_label_size, textColor);
            radio.setMinHeight(dp(48));radio.setButtonTintList(ColorStateList.valueOf(accentColor));
            radio.setChecked(size[0]==pendingWidth&&size[1]==pendingHeight);list.addView(radio,new LinearLayout.LayoutParams(-1,-2));
            radio.setOnClickListener(v->{pendingWidth=size[0];pendingHeight=size[1];
                for(int i=0;i<list.getChildCount();i++) ((MaterialRadioButton)list.getChildAt(i)).setChecked(list.getChildAt(i)==radio);
                if (draftMode) {
                    draft.width = pendingWidth;
                    draft.height = pendingHeight;
                    setDraftSizeChoice(false, true);
                }
                notifyState();});
        }
    }
    private void leaveSize(boolean apply) {
        if(apply){draft.width=pendingWidth;draft.height=pendingHeight;}
        sizePage=false;unregisterNestedBack();rebuild();notifyState();
    }
    private boolean hasNestedSizeChoice() {
        return sizePage || draftSizes != null && draftSizes.getVisibility() == View.VISIBLE;
    }

    private void closeSizeChoice() {
        if (draftMode) setDraftSizeChoice(false, true);
        else leaveSize(false);
    }

    private void updateNestedBack() {
        unregisterNestedBack();
        if (Build.VERSION.SDK_INT >= 33 && hasNestedSizeChoice() && isShowing()) {
            var dispatcher = getOnBackInvokedDispatcher();
            android.window.OnBackInvokedCallback callback = Build.VERSION.SDK_INT >= 34
                    ? createNestedBackCallback(draftMode ? draftSizes : body) : this::closeSizeChoice;
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
            removeNestedBack = () -> dispatcher.unregisterOnBackInvokedCallback(callback);
        }
    }

    @androidx.annotation.RequiresApi(34)
    private android.window.OnBackInvokedCallback createNestedBackCallback(View choices) {
        return new android.window.OnBackAnimationCallback() {
            @Override public void onBackStarted(android.window.BackEvent event) {
                if (InterfaceMotion.isPredictiveBackEnabled() && !PredictiveBackMotion.isImeVisible(choices)) {
                    float direction = event.getSwipeEdge() == android.window.BackEvent.EDGE_LEFT ? 1f : -1f;
                    float distance = Math.min(choices.getWidth() * BackMotionSpec.DIALOG_TRAVEL,
                            ResourceUtils.obtainDensity(choices) * BackMotionSpec.DIALOG_MAX_TRAVEL_DP);
                    nestedBackMotion.start(choices, direction, distance, BackMotionSpec.DIALOG_SHRINK);
                }
            }

            @Override public void onBackProgressed(android.window.BackEvent event) {
                nestedBackMotion.progress(event.getProgress());
            }

            @Override public void onBackCancelled() { nestedBackMotion.cancel(); }

            @Override public void onBackInvoked() {
                if (!isShowing() || !hasNestedSizeChoice() || nestedBackMotion.isCommitting()) return;
                if (PredictiveBackMotion.isImeVisible(choices)) {
                    nestedBackMotion.finish();
                    PredictiveBackMotion.hideIme(choices);
                } else if (!nestedBackMotion.commit(() -> {
                    if (isShowing() && !detaching && hasNestedSizeChoice()) closeSizeChoice();
                })) closeSizeChoice();
            }
        };
    }

    private void unregisterNestedBack() {
        Runnable remove = removeNestedBack;
        removeNestedBack = null;
        if (remove != null) remove.run();
        nestedBackMotion.finish();
    }
    public String snapshot() {
        try {return new JSONObject().put("draft",draft.build().toJson()).put("sizePage",sizePage)
                .put("pendingWidth",pendingWidth).put("pendingHeight",pendingHeight).toString();}
        catch(JSONException e){throw new IllegalStateException(e);}
    }
    private void notifyState() {
        if (detaching) return;
        if (draftMode) commit.accept(draft.build());
        else changed.accept(snapshot());
    }
    public void detach() {detaching=true;unregisterNestedBack();endSheetTransition();setDismissWithAnimation(false);dismiss();}
    private final class DraftChoiceRow extends LinearLayout {
        private final TextView title, summary;
        private final ImageView arrow;
        private final LinearLayout trailing;
        private boolean stacked;

        DraftChoiceRow(int labelRes) {
            super(PhotoFileOptionsSheet.this.getContext());
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(48));
            setPaddingRelative(0, dp(4), 0, dp(4));
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            setContentDescription(getContext().getString(labelRes));
            setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    if (isClickable()) info.setClassName(android.widget.Button.class.getName());
                }
            });

            title = text(R.dimen.pe_file_option_label_size, textColor);
            title.setText(labelRes);
            title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(title, new LayoutParams(0, -2, 1));

            trailing = new LinearLayout(getContext());
            trailing.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            trailing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            LayoutParams trailingParams = new LayoutParams(-2, -2);
            trailingParams.setMarginStart(dp(8));
            addView(trailing, trailingParams);

            summary = text(R.dimen.pe_file_option_label_size, mutedColor);
            summary.setSingleLine(true);
            trailing.addView(summary, new LayoutParams(-2, -2));

            arrow = new ImageView(getContext());
            arrow.setImageResource(R.drawable.ic_attach_gallery_chevron);
            arrow.setImageTintList(ColorStateList.valueOf(textColor));
            LayoutParams arrowParams = new LayoutParams(dp(20), dp(20));
            arrowParams.setMarginStart(dp(6));
            trailing.addView(arrow, arrowParams);
        }

        @Override public void setOnClickListener(View.OnClickListener listener) {
            super.setOnClickListener(listener);
            if (listener != null) {
                setFocusable(true);
                ViewUtils.setSelectableItemBackground(this);
            }
        }

        void update(String value, boolean expanded, boolean expandable, boolean hideSummaryWhenExpanded) {
            summary.setText(value);
            summary.setVisibility(expanded && hideSummaryWhenExpanded ? View.GONE : View.VISIBLE);
            arrow.setVisibility(expandable ? View.VISIBLE : View.GONE);
            arrow.setRotation(expanded ? 180f : 0f);
            Context c = getContext();
            ViewCompat.setStateDescription(this, expandable ? c.getString(expanded
                    ? R.string.pe_file_options_expanded : R.string.pe_file_options_collapsed, value) : value);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            title.measure(natural, natural);
            trailing.measure(natural, natural);
            int available = MeasureSpec.getSize(widthSpec) - getPaddingStart() - getPaddingEnd();
            boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                    && title.getMeasuredWidth() + trailing.getMeasuredWidth() + dp(8) > available;
            if (stack != stacked) {
                stacked = stack;
                setOrientation(stack ? VERTICAL : HORIZONTAL);
                LayoutParams labelParams = (LayoutParams) title.getLayoutParams();
                labelParams.width = stack ? -1 : 0;
                labelParams.weight = stack ? 0 : 1;
                LayoutParams trailingParams = (LayoutParams) trailing.getLayoutParams();
                trailingParams.width = stack ? -1 : -2;
                trailingParams.setMarginStart(stack ? 0 : dp(8));
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static final class Footer extends LinearLayout {
        Footer(Context c){super(c);setGravity(Gravity.CENTER_VERTICAL);}
        @Override protected void onMeasure(int ws,int hs){
            int total=getPaddingLeft()+getPaddingRight();
            for(int i=0;i<getChildCount();i++){View v=getChildAt(i);v.measure(MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED),hs);total+=v.getMeasuredWidth();}
            boolean stack=MeasureSpec.getMode(ws)!=MeasureSpec.UNSPECIFIED&&total>MeasureSpec.getSize(ws);
            setOrientation(stack?VERTICAL:HORIZONTAL);
            for(int i=0;i<getChildCount();i++){LayoutParams p=(LayoutParams)getChildAt(i).getLayoutParams();p.width=stack?-1:0;p.weight=stack?0:1;}
            super.onMeasure(ws,hs);
        }
    }
}

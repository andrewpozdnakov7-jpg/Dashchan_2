package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.FontManager;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** One snapshot of the permitted, MIME-filtered albums. */
final class AttachmentGalleryAlbums {
	static final String VIDEOS = "$video";
	static final String DOWNLOADS = "$downloads";
	static final String CACHED_MEDIA = "$cachedMedia";
	record Entry(String id, String label, int count, AttachmentGalleryMedia.Item cover) {}
	private static final class Bucket {
		final String id, name;
		final AttachmentGalleryMedia.Item cover;
		int count;
		Bucket(String id, String name, AttachmentGalleryMedia.Item cover) { this.id = id; this.name = name; this.cover = cover; }
		Entry entry() { return new Entry(id, name, count, cover); }
	}
	private final LinkedHashMap<String, Entry> rows = new LinkedHashMap<>();

	AttachmentGalleryAlbums(Context c, List<AttachmentGalleryMedia.Item> library,
			List<AttachmentGalleryMedia.Item> downloads) {
		this(c, library, downloads, false, null);
	}

	AttachmentGalleryAlbums(Context c, List<AttachmentGalleryMedia.Item> library,
			List<AttachmentGalleryMedia.Item> downloads, boolean showCache, List<AttachmentGalleryMedia.Item> cached) {
		rows.put(null, root(c, null, R.string.attachment_gallery_all_media, library));
		rows.put(DOWNLOADS, root(c, DOWNLOADS, R.string.attachment_gallery_downloads, downloads));
		Bucket video = null;
		LinkedHashMap<String, Bucket> real = new LinkedHashMap<>();
		for (var item : library != null ? library : List.<AttachmentGalleryMedia.Item>of()) {
			if (item.video()) {
				if (video == null) video = new Bucket(VIDEOS, c.getString(R.string.attachment_gallery_all_videos), item);
				video.count++;
			}
			if (item.albumId() != null && !TextUtils.isEmpty(item.album())) {
				String id = "bucket:" + item.albumId();
				real.computeIfAbsent(id, k -> new Bucket(k, item.album(), item)).count++;
			}
		}
		if (video != null) rows.put(VIDEOS, video.entry());
		if (showCache) rows.put(CACHED_MEDIA, root(c, CACHED_MEDIA, R.string.cached_media, cached));
		for (Bucket b : real.values()) rows.put(b.id, b.entry());
	}

	private static Entry root(Context context, String id, int title, List<AttachmentGalleryMedia.Item> items) {
		int count = items != null ? items.size() : -1;
		return new Entry(id, context.getString(title), count, count > 0 ? items.get(0) : null);
	}

	Entry get(String id) { return rows.get(id); }
	static List<AttachmentGalleryMedia.Item> filter(List<AttachmentGalleryMedia.Item> items, String id) {
		if (id == null) return items;
		List<AttachmentGalleryMedia.Item> result = new ArrayList<>();
		boolean videos = VIDEOS.equals(id);
		String bucket = id.startsWith("bucket:") ? id.substring(7) : null;
		for (var item : items) if (videos ? item.video() : bucket != null && bucket.equals(item.albumId())) result.add(item);
		return result;
	}

	PopupWindow popup(View anchor, String selected, ThemeEngine.Theme theme, BiConsumer<ImageView, AttachmentGalleryMedia.Item> load,
			Consumer<ImageView> cancel, Consumer<String> pick, Runnable changeAccess) {
		Context c = anchor.getContext();
		List<Entry> entries = new ArrayList<>(rows.values());
		ListView list = new ListView(c);
		list.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
		list.setDivider(null);
		if (changeAccess != null) {
			TextView access = new TextView(c);
			access.setText(R.string.attachment_gallery_change_access);
			access.setTypeface(FontManager.resolveTypeface(c, false));
			access.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
			access.setPadding(dp(c, 12), 0, dp(c, 12), 0);
			access.setMinHeight(dp(c, 48));
			list.addFooterView(access);
		}
		list.setRecyclerListener(v -> { if (v.getTag() instanceof Row) cancel.accept(((Row) v.getTag()).cover); });
		list.setAdapter(new BaseAdapter() {
			@Override public int getCount() { return entries.size(); }
			@Override public Object getItem(int p) { return entries.get(p); }
			@Override public long getItemId(int p) { return p; }
			@Override public View getView(int p, View reuse, ViewGroup parent) {
				Row row = reuse != null && reuse.getTag() instanceof Row ? (Row) reuse.getTag() : new Row(c);
				Entry e = entries.get(p);
				row.title.setText(e.label());
				row.total.setText(e.count() >= 0 ? java.text.NumberFormat.getIntegerInstance().format(e.count()) : null);
				boolean current = Objects.equals(selected, e.id());
				row.box.setSelected(current);
				row.box.setBackground(current ? shape(c, androidx.core.graphics.ColorUtils.setAlphaComponent(theme.accent, 36), 8) : null);
				row.title.setTypeface(FontManager.resolveTypeface(c, current));
				row.cover.setImageDrawable(null);
				if (e.cover() != null) load.accept(row.cover, e.cover());
				else cancel.accept(row.cover);
				return row.box;
			}
		});
		PopupWindow pop = new PopupWindow(list, Math.max(1, Math.min(anchor.getRootView().getWidth() - dp(c, 24), dp(c, 272))), -2, true);
		pop.setBackgroundDrawable(shape(c, theme.card, 16));
		pop.setElevation(dp(c, 6));
		pop.setOutsideTouchable(true);
		pop.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
		int height = Math.min(pop.getMaxAvailableHeight(anchor), dp(c, 8 + 52 * Math.min(entries.size() + (changeAccess != null ? 1 : 0), 7)));
		pop.setHeight(Math.max(1, height));
		list.setOnItemClickListener((v, row, position, id) -> {
			pop.dismiss();
			if (position < entries.size()) pick.accept(entries.get(position).id());
			else if (changeAccess != null) changeAccess.run();
		});
		pop.setOnDismissListener(() -> {
			for (int i = 0; i < list.getChildCount(); i++) {
				Object tag = list.getChildAt(i).getTag();
				if (tag instanceof Row) cancel.accept(((Row) tag).cover);
			}
		});
		pop.showAsDropDown(anchor, 0, dp(c, 4), Gravity.START);
		return pop;
	}

	private static final class Row {
		final LinearLayout box;
		final ImageView cover;
		final TextView title, total;
		Row(Context c) {
			box = new LinearLayout(c);
			box.setGravity(Gravity.CENTER_VERTICAL);
			box.setMinimumHeight(dp(c, 52));
			box.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 4));
			box.setTag(this);
			cover = new ImageView(c);
			cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
			cover.setBackground(shape(c, 0x33888888, 5));
			cover.setClipToOutline(true);
			cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			box.addView(cover, dp(c, 34), dp(c, 34));
			title = new TextView(c);
			ViewUtils.setTextSizeScaled(title, 15);
			title.setSingleLine();
			title.setEllipsize(TextUtils.TruncateAt.END);
			title.setPadding(dp(c, 8), 0, dp(c, 4), 0);
			box.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
			total = new TextView(c);
			total.setTypeface(FontManager.resolveTypeface(c, false));
			ViewUtils.setTextSizeScaled(total, 13);
			box.addView(total);
		}
	}
	static GradientDrawable shape(Context c, int color, int radius) {
		GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(c, radius)); return d;
	}
	static int dp(Context c, int n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }
}

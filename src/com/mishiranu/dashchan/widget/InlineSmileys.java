package com.mishiranu.dashchan.widget;

import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.SystemClock;
import android.text.NoCopySpan;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.UpdateAppearance;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import chan.content.Chan;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.NetworkObserver;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.ExecutorTask;
import com.mishiranu.dashchan.content.async.PreloadMediaTask;
import com.mishiranu.dashchan.text.style.InlineSmileySpan;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;

public final class InlineSmileys {
	private static final int MAX_BYTES = 512 * 1024;
	private static final int MAX_DECODE_SIDE = 192;

	private InlineSmileys() {}

	public static void setText(TextView view, CharSequence text, boolean cacheOnly) {
		Binding previous = (Binding) view.getTag(R.id.inline_smiley_binding);
		if (previous != null) previous.close();
		if (text instanceof Spanned spanned) {
			InlineSmileySpan[] smileys = spanned.getSpans(0, text.length(), InlineSmileySpan.class);
			if (smileys.length > 0) {
				SpannableString copy = new SpannableString(text);
				Binding binding = new Binding(view, cacheOnly);
				for (InlineSmileySpan smiley : smileys) {
					InlineSmileySpan instance = smiley.copy();
					copy.removeSpan(smiley);
					copy.setSpan(instance, spanned.getSpanStart(smiley), spanned.getSpanEnd(smiley),
							spanned.getSpanFlags(smiley));
					binding.images.computeIfAbsent(instance.uri, key -> new Image()).spans.add(instance);
				}
				view.setText(copy);
				view.setTag(R.id.inline_smiley_binding, binding);
				view.addOnAttachStateChangeListener(binding);
				if (view.isAttachedToWindow()) binding.onViewAttachedToWindow(view);
				return;
			}
		}
		view.setText(text);
	}

	private static final class RedrawSpan implements UpdateAppearance, NoCopySpan {}

	private static final class Image {
		final ArrayList<InlineSmileySpan> spans = new ArrayList<>();
		final RedrawSpan redrawSpan = new RedrawSpan();
		ExecutorTask<?, ?> task;
		Drawable drawable;

		void redraw(TextView view) {
			// Selectable TextViews cache rendered text separately from the view itself.
			if (view.getText() instanceof Spannable text) {
				int start = text.length();
				int end = 0;
				for (InlineSmileySpan span : spans) {
					int spanStart = text.getSpanStart(span);
					if (spanStart >= 0) {
						start = Math.min(start, spanStart);
						end = Math.max(end, text.getSpanEnd(span));
					}
				}
				if (start < end) text.setSpan(redrawSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
			}
			view.invalidate();
		}
	}

	private static final class Binding implements View.OnAttachStateChangeListener, Drawable.Callback {
		final LinkedHashMap<Uri, Image> images = new LinkedHashMap<>();
		final TextView view;
		final boolean cacheOnly;
		final ViewTreeObserver.OnWindowFocusChangeListener focus = focused -> updateAnimations();
		ViewTreeObserver observer;
		boolean attached;

		Binding(TextView view, boolean cacheOnly) {
			this.view = view;
			this.cacheOnly = cacheOnly;
		}

		@Override
		public void onViewAttachedToWindow(View view) {
			attached = true;
			observer = view.getViewTreeObserver();
			observer.addOnWindowFocusChangeListener(focus);
			if (!Preferences.isSfwMode()) images.forEach(this::load);
		}

		private void load(Uri uri, Image image) {
			File cached = CacheManager.getInstance().getMediaFile(uri, true);
			if (cached != null && cached.isFile()) {
				decode(cached, image);
				return;
			}
			Preferences.NetworkMode mode = Preferences.getLoadThumbnails();
			if (cacheOnly || !mode.isNetworkAvailable(NetworkObserver.getInstance())) return;
			String network = mode == Preferences.NetworkMode.ALWAYS ? "all" : mode.value;
			PreloadMediaTask task = new PreloadMediaTask(Chan.get(image.spans.get(0).chanName), uri, MAX_BYTES,
					network, () -> {
						File file = CacheManager.getInstance().getMediaFile(uri, true);
						if (attached && file != null && file.isFile()) decode(file, image);
					});
			image.task = task;
			task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
		}

		private void decode(File file, Image image) {
			ExecutorTask<Void, Drawable> task = new ExecutorTask<>() {
				@Override protected Drawable run() {
					if (file.length() <= 0 || file.length() > MAX_BYTES) return null;
					try {
						return ImageDecoder.decodeDrawable(com.mishiranu.dashchan.content.security.VaultStreams.image(file), (decoder, info, source) -> {
							int side = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
							decoder.setTargetSampleSize(Math.max(1, 1 + (side - 1) / MAX_DECODE_SIDE));
						});
					} catch (IOException | RuntimeException ignored) {
						return null;
					}
				}

				@Override protected void onComplete(Drawable drawable) {
					image.task = null;
					if (drawable == null || !attached) return;
					drawable.setBounds(0, 0, Math.max(1, drawable.getIntrinsicWidth()),
							Math.max(1, drawable.getIntrinsicHeight()));
					image.drawable = drawable;
					drawable.setCallback(Binding.this);
					for (InlineSmileySpan span : image.spans) span.setDrawable(drawable);
					updateAnimation(drawable);
					image.redraw(view);
				}
			};
			image.task = task;
			task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
		}

		private void updateAnimations() {
			for (Image image : images.values()) updateAnimation(image.drawable);
		}

		private void updateAnimation(Drawable drawable) {
			if (drawable instanceof AnimatedImageDrawable animated) {
				if (attached && view.hasWindowFocus() && view.isShown() && InterfaceMotion.isEnabled()) animated.start();
				else animated.stop();
			}
		}

		@Override public void onViewDetachedFromWindow(View view) {
			attached = false;
			if (observer != null && observer.isAlive()) observer.removeOnWindowFocusChangeListener(focus);
			observer = null;
			for (Image image : images.values()) {
				if (image.task != null) {
					image.task.cancel();
					image.task = null;
				}
				if (image.drawable != null) {
					updateAnimation(image.drawable);
					image.drawable.setCallback(null);
					for (InlineSmileySpan span : image.spans) span.setDrawable(null);
					image.drawable = null;
				}
			}
		}

		void close() {
			onViewDetachedFromWindow(view);
			view.removeOnAttachStateChangeListener(this);
			view.setTag(R.id.inline_smiley_binding, null);
		}

		@Override public void invalidateDrawable(Drawable drawable) {
			if (!attached) return;
			for (Image image : images.values()) {
				if (image.drawable == drawable) {
					image.redraw(view);
					break;
				}
			}
		}
		@Override public void scheduleDrawable(Drawable drawable, Runnable action, long when) {
			if (attached) view.postDelayed(action, Math.max(0, when - SystemClock.uptimeMillis()));
		}
		@Override public void unscheduleDrawable(Drawable drawable, Runnable action) { view.removeCallbacks(action); }
	}
}

package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.async.ExecutorTask;
import com.mishiranu.dashchan.content.storage.DraftsStorage;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.OpaqueColors;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.AppearanceTypography;
import java.io.File;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Supplier;

/** One asynchronous track-header read per displayed file. Does not request frames from the gallery. */
final class VideoFileSummary extends LinearLayout {
	private final String sourceHash, sourceName, sourceFormat;
	private final TextView name, info, detail;
	private final AttachmentGalleryLabels.Sizes sizes;
	private final int emphasis;
	private final Supplier<VideoSizeSummary> summary;
	private VideoSizeSummary current;
	private String activeHash;
	private Track track;
	private Probe probe;

	VideoFileSummary(Context context, AppearanceColors colors, String hash, String filename, String mime,
			Supplier<VideoSizeSummary> summary) {
		super(context);
		setOrientation(VERTICAL);
		this.summary = summary;
		sourceHash = hash;
		sourceName = filename;
		sourceFormat = VideoOptionText.format(filename, mime);
		sizes = new AttachmentGalleryLabels.Sizes(context);
		emphasis = OpaqueColors.readable(colors.primary, colors.surface, 4.5, OpaqueColors.Policy.INTERFACE_COMPATIBILITY);
		name = label(colors.onSurface, AppearanceTypography.Role.BODY_MEDIUM);
		name.setSingleLine();
		name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
		info = label(colors.onSurfaceVariant, AppearanceTypography.Role.BODY_SMALL);
		detail = label(colors.onSurfaceVariant, AppearanceTypography.Role.BODY_SMALL);
	}

	private TextView label(int color, AppearanceTypography.Role role) {
		TextView label = new TextView(getContext());
		AppearanceTypography.apply(label, role);
		label.setTextColor(color);
		label.setIncludeFontPadding(false);
		addView(label, new LinearLayout.LayoutParams(-1, -2));
		return label;
	}

	void bind(VideoSizeSummary next) {
		String hash = displayedHash(next);
		if (current != null && Objects.equals(activeHash, hash) && current.currentBytes == next.currentBytes
				&& current.beforeBytes == next.beforeBytes && current.afterBytes == next.afterBytes
				&& current.converted == next.converted && Objects.equals(current.resultName, next.resultName)) return;
		current = next;
		if (!Objects.equals(activeHash, hash)) {
			stopProbe();
			activeHash = hash;
			track = null;
		}
		render();
		startProbe();
	}

	private String displayedHash(VideoSizeSummary value) {
		return value.converted ? value.resultHash : sourceHash;
	}

	@Override protected void onAttachedToWindow() {
		super.onAttachedToWindow();
		startProbe();
	}

	@Override protected void onDetachedFromWindow() {
		stopProbe();
		super.onDetachedFromWindow();
	}

	private void startProbe() {
		if (!isAttachedToWindow() || activeHash == null || track != null || probe != null) return;
		probe = new Probe(activeHash);
		probe.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
	}

	private void stopProbe() {
		if (probe != null) { probe.cancel(); probe = null; }
	}

	private void render() {
		String actual = !TextUtils.isEmpty(current.resultName) ? current.resultName : sourceName;
		name.setText(actual);
		name.setContentDescription(actual);
		String time = track != null ? track.duration : null;
		if (!current.converted) {
			line(info, VideoOptionText.join(sourceFormat, sizes.format(current.currentBytes), time));
			line(detail, track != null ? track.properties : null);
			return;
		}
		String output = VideoOptionText.format(current.resultName, null);
		String formats = output != null && sourceFormat != null && !sourceFormat.equals(output)
				? sourceFormat + " → " + output : output;
		line(info, VideoOptionText.join(formats, time));
		String before = sizes.format(current.beforeBytes), after = sizes.format(current.afterBytes);
		if (before == null || after == null) { line(detail, sizes.format(current.currentBytes)); return; }
		SpannableStringBuilder value = new SpannableStringBuilder(
				getContext().getString(R.string.slooop_video_options_size_pair, before, after));
		String delta = VideoOptionText.change(current.beforeBytes, current.afterBytes);
		if (delta != null) {
			int start = value.length();
			value.append(" (").append(delta).append(")");
			value.setSpan(new ForegroundColorSpan(emphasis), start, value.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
		}
		line(detail, value);
	}

	private static void line(TextView view, CharSequence text) {
		view.setText(text);
		view.setVisibility(TextUtils.isEmpty(text) ? GONE : VISIBLE);
	}

	private record Track(String duration, String properties) {
		static Track read(String hash) {
			try {
				File file = DraftsStorage.getInstance().getAttachmentDraftFile(hash);
				if (file != null) {
					MediaExtractor reader = new MediaExtractor();
					try {
						reader.setDataSource(file.getAbsolutePath());
						for (int i = 0; i < reader.getTrackCount(); i++) {
							MediaFormat f = reader.getTrackFormat(i);
							String mime = f.getString(MediaFormat.KEY_MIME);
							if (mime == null || !mime.startsWith("video/")) continue;
							String dimensions = VideoOptionText.dimensions(f.getInteger(MediaFormat.KEY_WIDTH, 0),
									f.getInteger(MediaFormat.KEY_HEIGHT, 0), f.getInteger(MediaFormat.KEY_ROTATION, 0));
							return new Track(VideoOptionText.duration(f.getLong(MediaFormat.KEY_DURATION, 0L)),
									VideoOptionText.join(dimensions, VideoOptionText.codec(mime)));
						}
					} finally { reader.release(); }
				}
			} catch (IOException | RuntimeException ignored) {
				// Optional properties only. A missing file or unsupported container cannot block the sheet.
			}
			return new Track(null, null);
		}
	}

	private final class Probe extends ExecutorTask<Void, Track> {
		private final String hash;
		Probe(String hash) { this.hash = hash; }
		@Override protected Track run() { return Track.read(hash); }
		@Override protected void onComplete(Track value) {
			if (probe != this || !hash.equals(activeHash) || !isAttachedToWindow()) return;
			probe = null;
			VideoSizeSummary latest = summary.get();
			if (latest == null) return;
			if (!hash.equals(displayedHash(latest))) {
				bind(latest);
				return;
			}
			track = value;
			current = latest;
			render();
		}
	}
}

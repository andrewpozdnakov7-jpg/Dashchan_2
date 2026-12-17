package com.mishiranu.dashchan.ui.posting;

import java.util.Locale;

/** Values in the file header describe an actual attachment, never the pending format choice. */
final class VideoOptionText {
	private VideoOptionText() {}

	static String format(String name, String mime) {
		String extension = "";
		if (name != null && name.lastIndexOf('.') >= 0) {
			extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
		}
		return switch (extension) {
			case "webm" -> "WebM";
			case "mp4", "m4v", "mkv", "avi", "3gp", "mov", "mpg", "mpeg", "flv", "wmv", "ts", "m2ts", "ogv" ->
					extension.toUpperCase(Locale.ROOT);
			default -> switch (mime != null ? mime : "") {
				case "video/mp4" -> "MP4";
				case "video/webm" -> "WebM";
				case "video/x-matroska" -> "MKV";
				case "video/x-msvideo" -> "AVI";
				case "video/quicktime" -> "MOV";
				default -> null;
			};
		};
	}

	static String codec(String mime) {
		return switch (mime != null ? mime : "") {
			case "video/avc" -> "H.264";
			case "video/hevc" -> "H.265";
			case "video/av01" -> "AV1";
			case "video/x-vnd.on2.vp8" -> "VP8";
			case "video/x-vnd.on2.vp9" -> "VP9";
			case "video/mp4v-es" -> "MPEG-4";
			case "video/dolby-vision" -> "Dolby Vision";
			case "video/3gpp" -> "H.263";
			case "video/mpeg2" -> "MPEG-2";
			default -> null;
		};
	}

	static String duration(long micros) {
		if (micros <= 0) return null;
		long seconds = Math.max(1L, micros / 1_000_000L);
		return seconds >= 3600
				? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
				: String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
	}

	static String dimensions(int width, int height, int rotation) {
		if (width <= 0 || height <= 0) return null;
		return Math.abs(rotation % 180) == 90 ? height + " × " + width : width + " × " + height;
	}

	static String change(long before, long after) {
		if (before <= 0 || after <= 0 || before == after) return null;
		long percent = Math.round(Math.abs(after - before) * 100d / before);
		if (percent == 0) return null;
		return (after < before ? "−" : "+") + percent + "%";
	}

	static String join(String... parts) {
		StringBuilder text = new StringBuilder();
		for (String part : parts) if (part != null && !part.isEmpty()) {
			if (text.length() > 0) text.append(" · ");
			text.append(part);
		}
		return text.toString();
	}
}

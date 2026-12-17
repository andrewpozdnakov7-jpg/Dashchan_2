package com.mishiranu.dashchan.media.compression;

import com.mishiranu.dashchan.content.Preferences;
import java.math.BigDecimal;
import java.util.Collection;

/** Separate from decoder/player preferences. Empty limits deliberately have no invented default. */
public final class CompressionSettings {
	public static final String ENABLED = "experimental_video_compression";
	public static final String ENGINE = "video_compression_engine";
	public static final String CODEC = "video_compression_codec";
	public static final String FORMAT = "video_compression_format";
	public static final String WEBM_CODEC = "video_compression_webm_codec";
	public static final String ALWAYS = "video_compression_always";
	public static final String FILE_LIMIT = "video_compression_file_mb";
	public static final String TOTAL_LIMIT = "video_compression_total_mb";
	private CompressionSettings() {}
	public static boolean enabled() { return com.mishiranu.dashchan.BuildConfig.ENABLE_VIDEO_COMPRESSION && Preferences.PREFERENCES.getBoolean(ENABLED, false); }
	public static String codec() { return Preferences.PREFERENCES.getString(CODEC, "auto"); }
	public static String webmCodec() { return Preferences.PREFERENCES.getString(WEBM_CODEC, "auto"); }
	public static Format format() { return Format.parse(Preferences.PREFERENCES.getString(FORMAT, "mp4")); }
	public enum Format {
		MP4("mp4", "video/mp4"), WEBM("webm", "video/webm");

		public final String extension, mime;

		Format(String extension, String mime) { this.extension = extension; this.mime = mime; }

		public static Format parse(String value) { return "webm".equals(value) ? WEBM : MP4; }

		public boolean allowed(Collection<String> types) { return allowsVideo(types, mime); }
	}

	public static boolean allowsVideo(Collection<String> types, String mime) {
		if (mime == null || !mime.startsWith("video/")) return false;
		if (types.isEmpty()) return true;
		for (String type : types) {
			if (type.equals("*/*") || type.equalsIgnoreCase("video/*") || type.equalsIgnoreCase(mime)) return true;
		}
		return false;
	}

	public static Format preferredFormat(Collection<String> types) {
		Format preferred = format();
		if (preferred.allowed(types)) return preferred;
		Format other = preferred == Format.WEBM ? Format.MP4 : Format.WEBM;
		return other.allowed(types) ? other : null;
	}

	public static String videoMime(String name) {
		String extension = chan.util.StringUtils.getFileExtension(name);
		if ("avi".equalsIgnoreCase(extension)) return "video/x-msvideo";
		if ("mkv".equalsIgnoreCase(extension)) return "video/x-matroska";
		String mime = com.mishiranu.dashchan.util.MimeTypes.forExtension(extension);
		return mime != null && mime.startsWith("video/") ? mime : null;
	}
	public static boolean always() { return Preferences.PREFERENCES.getBoolean(ALWAYS, false); }
	public static long fileLimit() { return bytes(Preferences.PREFERENCES.getString(FILE_LIMIT, "")); }
	public static long totalLimit() { return bytes(Preferences.PREFERENCES.getString(TOTAL_LIMIT, "")); }
	public static boolean configured() { return fileLimit() > 0 && totalLimit() > 0; }
	public static long bytes(String mb) {
		try { return new BigDecimal(mb.trim().replace(',', '.')).multiply(new BigDecimal(1_000_000))
				.longValueExact(); }
		catch (ArithmeticException | NumberFormatException | NullPointerException e) { return 0; }
	}
	public static String signature() {
		String signature = enabled() + ":" + codec() + ":" + fileLimit() + ":" + totalLimit() + ":" + always();
		return format() == Format.MP4 && "auto".equals(webmCodec()) ? signature : signature + ":" + format() + ":" + webmCodec();
	}
}

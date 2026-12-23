package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import chan.content.ChanLocator;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** Pairs the attachments in one HTML document with their JSON post by post number and media path. */
final class VichanMediaIndex implements VichanModelMapper.MediaResolver {
	private record Key(String post, String path) {}
	private record Thumbnail(Uri uri) {}
	private final Map<Key, Thumbnail> files = new HashMap<>();
	private final Map<Key, Thumbnail> catalog = new HashMap<>();

	static boolean needsHtml(Object value) {
		if (value instanceof JSONArray array) {
			for (int i = 0; i < array.length(); i++) {
				if (needsHtml(array.opt(i))) return true;
			}
		} else if (value instanceof JSONObject object) {
			if (!object.optString("tim").isEmpty() && object.isNull("spoiler")) return true;
			return needsHtml(object.optJSONArray("threads")) || needsHtml(object.optJSONArray("posts"))
					|| needsHtml(object.optJSONArray("extra_files"));
		}
		return false;
	}

	static VichanMediaIndex read(String html, Uri base, ItalianChanLocator locator) {
		VichanMediaIndex index = new VichanMediaIndex();
		for (Element image : Jsoup.parse(html, base.toString()).select("img.post-image, img.thread-image")) {
			Uri thumb = Uri.parse(image.absUrl("src"));
			boolean validThumbnail = locator.isChanHost(thumb.getHost()) && locator.isAttachmentUri(thumb)
					&& thumb.getPath().contains("/thumb/");
			if (image.hasClass("thread-image")) {
				String post = image.id();
				if (validThumbnail && post.matches("img-[0-9]+")) {
					index.catalog.put(new Key(post.substring(4), thumb.getPath()), new Thumbnail(thumb));
				}
				continue;
			}
			Element link = image.closest("a[href]");
			Element owner = image.closest(".post.reply, .post.op, .thread[id]");
			if (link == null || owner == null) continue;
			String id = owner.id();
			if (!id.matches("(?:reply|op|thread)_[0-9]+")) continue;
			String post = id.substring(id.indexOf('_') + 1);
			Uri original = Uri.parse(link.absUrl("href"));
			if (locator.isChanHost(original.getHost()) && locator.isAttachmentUri(original)
					&& original.getPath().contains("/src/")) {
				index.files.put(new Key(post, original.getPath()), new Thumbnail(validThumbnail ? thumb : null));
			}
		}
		return index;
	}

	@Override
	public VichanModelMapper.Media resolve(ChanLocator locator, String board, String postNumber, String mediaId,
			String extension, String thumbnail, boolean hasThumbnail, boolean spoiler, boolean spoilerKnown) {
		VichanModelMapper.Media media = ItalianChanLocator.resolveMedia(locator, board, mediaId, extension,
				thumbnail, hasThumbnail, spoiler);
		if (media == null || spoiler || spoilerKnown) return media;
		Thumbnail match = files.get(new Key(postNumber, media.file().getPath()));
		if (match == null && media.thumbnail() != null) {
			match = catalog.get(new Key(postNumber, media.thumbnail().getPath()));
		}
		if (match != null) return new VichanModelMapper.Media(media.file(), match.uri(), match.uri() == null);
		return new VichanModelMapper.Media(media.file(), null, true);
	}
}

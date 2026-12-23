package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import chan.content.InvalidResponseException;
import chan.content.model.FileAttachment;
import chan.content.model.Post;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

final class VichanSearchParser {
	// Compared with the Unix timestamps in the two sites' complete JSON threads, including summer and winter.
	private static final ZoneId SITE_ZONE = ZoneId.of("Europe/Rome");
	private static final DateTimeFormatter DIO_TIME = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm", Locale.ITALY);
	private static final DateTimeFormatter VECCHIO_TIME = DateTimeFormatter.ofPattern("dd/MM/uu HH:mm:ss", Locale.ITALY);
	private static final Pattern DIMENSIONS = Pattern.compile("([0-9]+)\\s*[x×]\\s*([0-9]+)");
	private static final Pattern SIZE = Pattern.compile("([0-9]+(?:[.,][0-9]+)?)\\s*(B|KB|MB|GB)", Pattern.CASE_INSENSITIVE);

	static ArrayList<Post> read(String html, Uri base, ItalianChanLocator locator, String board)
			throws InvalidResponseException {
		Document document = Jsoup.parse(html, base.toString());
		document.outputSettings().prettyPrint(false);
		ArrayList<Post> posts = new ArrayList<>();
		HashSet<String> seen = new HashSet<>();
		for (Element entry : document.select(".post.op, .post.reply")) {
			Element link = entry.selectFirst(".intro a.post_no[href]");
			if (link == null) continue;
			Uri uri = Uri.parse(link.absUrl("href"));
			if (!locator.isThreadUri(uri) || !board.equals(locator.getBoardName(uri))) continue;
			String thread = locator.getThreadNumber(uri);
			String number = locator.getPostNumber(uri);
			if (number == null) number = thread;
			if (!seen.add(number)) continue;
			boolean original = number.equals(thread);
			Element body = entry.selectFirst(".body");
			String comment = body != null ? body.html() : "";
			Post post = new Post().setPostNumber(number).setThreadNumber(thread)
					.setParentPostNumber(original ? null : thread).setTimestamp(timestamp(entry, locator))
					.setName(text(entry, ".intro .name")).setTripcode(text(entry, ".intro .trip"))
					.setSubject(text(entry, ".intro .subject"))
					.setComment(VichanModelMapper.normalizeComment(comment, locator, board, thread))
					.setSage(entry.selectFirst(".intro .salvia") != null);
			Element files = entry.selectFirst(".files");
			if (files == null && original && entry.parent() != null) {
				for (Element child : entry.parent().children()) {
					if (child.hasClass("files")) {
						files = child;
						break;
					}
				}
			}
			if (files != null) post.setAttachments(readFiles(files, locator));
			posts.add(post);
		}
		if (posts.isEmpty() && !document.text().matches("(?is).*(?:nessun risultat[oi]|nessun post|0 risultat[oi]|"
				+ "no results|no posts found|no matches).*")) throw new InvalidResponseException();
		return posts;
	}

	private static ArrayList<FileAttachment> readFiles(Element files, ItalianChanLocator locator) {
		ArrayList<FileAttachment> attachments = new ArrayList<>();
		for (Element file : files.select(".file")) {
			Element link = file.selectFirst(".fileinfo a[href]");
			if (link == null) continue;
			Uri original = Uri.parse(link.absUrl("href"));
			if (!locator.isChanHost(original.getHost()) || !locator.isAttachmentUri(original)
					|| !original.getPath().contains("/src/")) continue;
			Element image = file.selectFirst("img.post-image[src]");
			Uri thumb = image != null ? Uri.parse(image.absUrl("src")) : null;
			boolean normalThumbnail = thumb != null && locator.isChanHost(thumb.getHost())
					&& locator.isAttachmentUri(thumb) && thumb.getPath().contains("/thumb/");
			String details = text(file, ".fileinfo");
			Matcher dimensions = DIMENSIONS.matcher(details);
			int width = 0, height = 0;
			if (dimensions.find()) {
				try {
					width = Integer.parseInt(dimensions.group(1));
					height = Integer.parseInt(dimensions.group(2));
				} catch (NumberFormatException ignored) {}
			}
			String name = text(file, ".postfilename");
			attachments.add(new FileAttachment().setFileUri(locator, original)
					.setThumbnailUri(locator, normalThumbnail ? thumb : null)
					.setSpoiler(image != null && !normalThumbnail)
					.setOriginalName(name.isEmpty() ? null : name).setWidth(width).setHeight(height).setSize(size(details)));
		}
		return attachments;
	}

	private static int size(String details) {
		Matcher matcher = SIZE.matcher(details);
		if (!matcher.find()) return 0;
		double value = Double.parseDouble(matcher.group(1).replace(',', '.'));
		int power = switch (matcher.group(2).toUpperCase(Locale.ROOT)) {
			case "KB" -> 1;
			case "MB" -> 2;
			case "GB" -> 3;
			default -> 0;
		};
		return (int) Math.min(Integer.MAX_VALUE, value * Math.pow(1024, power));
	}

	private static long timestamp(Element post, ItalianChanLocator locator) {
		String time = text(post, "time");
		try {
			LocalDateTime date = locator instanceof ItalianChanLocator.Diochan
					? LocalDateTime.parse(time.replaceFirst("^\\([^)]*\\)\\s*", ""), DIO_TIME)
					: LocalDateTime.parse(time.replaceFirst("\\s*\\([^)]*\\)\\s*", " "), VECCHIO_TIME);
			return date.atZone(SITE_ZONE).toInstant().toEpochMilli();
		} catch (DateTimeParseException e) {
			return 0;
		}
	}

	private static String text(Element element, String selector) {
		Element child = element.selectFirst(selector);
		return child != null ? child.text() : "";
	}
}

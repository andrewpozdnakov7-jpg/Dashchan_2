package com.mishiranu.dashchan.chan.u18chan;

import chan.util.StringUtils;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

public final class U18chanHtmlParser {
	public static final String BASE_URL = "https://u18chan.com/";

	private static final Pattern THREAD_DIV_ID = Pattern.compile("^Thread([1-9][0-9]*)Table$");
	private static final Pattern REPLY_BOX_ID = Pattern.compile("^replybox_([1-9][0-9]*)$");
	private static final Pattern CHECKBOX_POST_NAME = Pattern.compile("^post_([1-9][0-9]*)$");
	private static final Pattern DIGITS = Pattern.compile("^([1-9][0-9]*)$");
	private static final Pattern TIMESTAMP = Pattern.compile("(\\d{4}/\\d{2}/\\d{2}\\s+\\d{2}:\\d{2}:\\d{2})");
	private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm:ss", Locale.ROOT);
	private static final Pattern OMITTED = Pattern.compile(
			"(\\d+)\\s+post\\(s\\)(?:\\s+and\\s+(\\d+)\\s+image\\s+reply\\(s\\))?\\s+omitted",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern OMITTED_IMAGES_ONLY = Pattern.compile(
			"(\\d+)\\s+image\\s+reply\\(s\\)\\s+omitted",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern PAGE_URL = Pattern.compile("/(?:board/u18chan/)?[a-z0-9_]+/(\\d+)/?$");
	private static final Pattern TOPIC_URL = Pattern.compile("/topic/([1-9][0-9]*)(?:#([1-9][0-9]*))?");
	private static final Pattern FILE_SIZE = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(gb|mb|kb|b)\\b",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern DIMENSIONS = Pattern.compile("(\\d+)\\s*[x×]\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern RULES_TYPES = Pattern.compile("Supported file types are:\\s*([a-z0-9]+(?:\\s*,\\s*[a-z0-9]+)*)",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern RULES_SIZE = Pattern.compile("Maximum file size allowed is\\s*(\\d+(?:[.,]\\d+)?)\\s*(gb|mb|kb|b)",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern YOUTUBE_V_URL = Pattern.compile(
			"(?:youtube\\.com/v/|youtu\\.be/|youtube\\.com/embed/)([A-Za-z0-9_-]{6,})");
	private static final Pattern META_REFRESH_URL = Pattern.compile("url\\s*=\\s*['\"]?([^'\"\\s;>]+)",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern SHORT_BOARD_HREF = Pattern.compile("^/([a-z0-9_]+)/?$");

	private U18chanHtmlParser() {}

	public static final class ParsedBoard {
		public final String boardName;
		public final String title;

		public ParsedBoard(String boardName, String title) {
			this.boardName = boardName;
			this.title = title;
		}
	}

	public static final class ParsedBoardCategory {
		public final String title;
		public final List<ParsedBoard> boards;

		public ParsedBoardCategory(String title, List<ParsedBoard> boards) {
			this.title = title;
			this.boards = boards;
		}
	}

	public static final class ParsedBoardRules {
		public final String allowedExtensions;
		public final long maxFileSizeBytes;

		public ParsedBoardRules(String allowedExtensions, long maxFileSizeBytes) {
			this.allowedExtensions = allowedExtensions;
			this.maxFileSizeBytes = maxFileSizeBytes;
		}
	}

	public static final class ParsedFile {
		public final String fileUrl;
		public final String thumbnailUrl;
		public final String originalName;
		public final int size;
		public final int width;
		public final int height;
		public final boolean spoiler;

		public ParsedFile(String fileUrl, String thumbnailUrl, String originalName,
				int size, int width, int height, boolean spoiler) {
			this.fileUrl = fileUrl;
			this.thumbnailUrl = thumbnailUrl;
			this.originalName = originalName;
			this.size = size;
			this.width = width;
			this.height = height;
			this.spoiler = spoiler;
		}
	}

	public static final class ParsedIcon {
		public final String url;
		public final String title;

		public ParsedIcon(String url, String title) {
			this.url = url;
			this.title = title;
		}
	}

	public static final class ParsedPost {
		public final String postNumber;
		public final String threadNumber;
		public final boolean opening;
		public final String subject;
		public final String name;
		public final String tripcode;
		public final String capcode;
		public final String email;
		public final boolean sage;
		public final long timestamp;
		public final boolean sticky;
		public final boolean closed;
		public final boolean posterBanned;
		public final String commentHtml;
		public final List<ParsedFile> files;
		public final List<String> embedUrls;
		public final List<ParsedIcon> icons;

		public ParsedPost(String postNumber, String threadNumber, boolean opening, String subject, String name,
				String tripcode, String capcode, String email, boolean sage, long timestamp, boolean sticky,
				boolean closed, boolean posterBanned, String commentHtml, List<ParsedFile> files,
				List<String> embedUrls, List<ParsedIcon> icons) {
			this.postNumber = postNumber;
			this.threadNumber = threadNumber;
			this.opening = opening;
			this.subject = subject;
			this.name = name;
			this.tripcode = tripcode;
			this.capcode = capcode;
			this.email = email;
			this.sage = sage;
			this.timestamp = timestamp;
			this.sticky = sticky;
			this.closed = closed;
			this.posterBanned = posterBanned;
			this.commentHtml = commentHtml;
			this.files = files;
			this.embedUrls = embedUrls;
			this.icons = icons;
		}
	}

	public static final class ParsedThreadSummary {
		public final String threadNumber;
		public final List<ParsedPost> posts;
		public final int omittedPosts;
		public final int omittedFiles;

		public ParsedThreadSummary(String threadNumber, List<ParsedPost> posts, int omittedPosts, int omittedFiles) {
			this.threadNumber = threadNumber;
			this.posts = posts;
			this.omittedPosts = omittedPosts;
			this.omittedFiles = omittedFiles;
		}
	}

	public static final class ParsedBoardPage {
		public final List<ParsedThreadSummary> threads;
		public final int pagesCount;
		public final ParsedBoardRules rules;
		public final String errorMessage;

		public ParsedBoardPage(List<ParsedThreadSummary> threads, int pagesCount,
				ParsedBoardRules rules, String errorMessage) {
			this.threads = threads;
			this.pagesCount = pagesCount;
			this.rules = rules;
			this.errorMessage = errorMessage;
		}
	}

	public static final class ParsedCatalogItem {
		public final String threadNumber;
		public final String subject;
		public final String thumbnailUrl;

		public ParsedCatalogItem(String threadNumber, String subject, String thumbnailUrl) {
			this.threadNumber = threadNumber;
			this.subject = subject;
			this.thumbnailUrl = thumbnailUrl;
		}
	}

	public static final class ParsedThreadPage {
		public final List<ParsedPost> posts;
		public final ParsedBoardRules rules;
		public final String errorMessage;

		public ParsedThreadPage(List<ParsedPost> posts, ParsedBoardRules rules, String errorMessage) {
			this.posts = posts;
			this.rules = rules;
			this.errorMessage = errorMessage;
		}
	}

	public static Document parseDocument(String html, String baseUrl) {
		Document document = Jsoup.parse(html != null ? html : "", baseUrl != null ? baseUrl : BASE_URL);
		document.outputSettings().prettyPrint(false);
		return document;
	}

	public static List<ParsedBoardCategory> parseBoards(String html) {
		Document document = parseDocument(html, BASE_URL);
		ArrayList<ParsedBoardCategory> categories = new ArrayList<>();
		LinkedHashSet<String> seenBoards = new LinkedHashSet<>();

		Elements topItems = document.select("div.board_nav > ul > li");
		if (topItems.isEmpty()) {
			topItems = document.select("div.BoardList ul > li:has(> a[href=#])");
		}
		if (topItems.isEmpty()) {
			topItems = document.select("ul > li:has(> a[href=#])");
		}
		for (Element categoryItem : topItems) {
			Element header = categoryItem.selectFirst("> a");
			String categoryTitle = header != null ? header.text().trim() : "";
			if (categoryTitle.isEmpty()) continue;
			String lowerTitle = categoryTitle.toLowerCase(Locale.ROOT);
			if ("misc".equals(lowerTitle) || "indices".equals(lowerTitle)) continue;

			ArrayList<ParsedBoard> boards = new ArrayList<>();
			for (Element link : categoryItem.select("ul a[href]")) {
				String href = link.attr("href").trim();
				Matcher matcher = SHORT_BOARD_HREF.matcher(href);
				if (!matcher.matches()) continue;
				String boardName = matcher.group(1);
				if (U18chanLocator.isNonBoardSegment(boardName) || U18chanLocator.isIndexBoard(boardName)) continue;
				if (!seenBoards.add(boardName)) continue;
				String title = link.text().trim();
				if (title.isEmpty()) title = boardName;
				boards.add(new ParsedBoard(boardName, title));
			}
			if (!boards.isEmpty()) {
				categories.add(new ParsedBoardCategory(categoryTitle, boards));
			}
		}
		return categories;
	}

	public static ParsedBoardRules parseBoardRules(Document document) {
		Element rules = document.selectFirst("#replyform .Rules, .Rules");
		if (rules == null) return null;
		String text = rules.text();
		if (text.isEmpty()) return null;
		String allowed = null;
		Matcher typesMatcher = RULES_TYPES.matcher(text);
		if (typesMatcher.find()) {
			allowed = typesMatcher.group(1).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
		}
		long maxBytes = 0L;
		Matcher sizeMatcher = RULES_SIZE.matcher(text);
		if (sizeMatcher.find()) {
			maxBytes = parseSizeBytes(sizeMatcher.group(1), sizeMatcher.group(2));
		}
		if (allowed == null && maxBytes <= 0L) return null;
		return new ParsedBoardRules(allowed, maxBytes);
	}

	public static ParsedBoardPage parseBoardPage(String html, String baseUrl, String boardName, int currentPage) {
		Document document = parseDocument(html, baseUrl);
		String errorMessage = parseErrorMessage(document);
		ParsedBoardRules rules = parseBoardRules(document);
		Element deleteForm = document.getElementById("DeleteForm");
		if (deleteForm == null) {
			return new ParsedBoardPage(new ArrayList<>(), Math.max(1, currentPage + 1), rules, errorMessage);
		}

		ArrayList<ParsedThreadSummary> threads = new ArrayList<>();
		for (Element threadDiv : deleteForm.select("div[id^=Thread][id$=Table]")) {
			Matcher idMatcher = THREAD_DIV_ID.matcher(threadDiv.id());
			if (!idMatcher.matches()) continue;
			String threadNumber = idMatcher.group(1);
			Element repliesContainer = threadDiv.getElementById("thread_" + threadNumber + "_replies");

			ParsedPost op = parseOpeningPost(threadDiv, repliesContainer, threadNumber);
			if (op == null) continue;

			ArrayList<ParsedPost> posts = new ArrayList<>();
			posts.add(op);
			int omittedPosts = 0;
			int omittedFiles = 0;
			if (repliesContainer != null) {
				Element omissionEl = repliesContainer.selectFirst("> .OmissionText, .OmissionText");
				if (omissionEl != null) {
					String omissionText = omissionEl.text();
					Matcher omMatcher = OMITTED.matcher(omissionText);
					if (omMatcher.find()) {
						int textOmitted = parsePositiveInt(omMatcher.group(1));
						omittedFiles = parsePositiveInt(omMatcher.group(2));
						omittedPosts = textOmitted + omittedFiles;
					} else {
						Matcher imgOnlyMatcher = OMITTED_IMAGES_ONLY.matcher(omissionText);
						if (imgOnlyMatcher.find()) {
							omittedFiles = parsePositiveInt(imgOnlyMatcher.group(1));
							omittedPosts = omittedFiles;
						}
					}
				}
				for (Element replyBox : repliesContainer.select("td.ReplyBox[id^=replybox_]")) {
					ParsedPost reply = parseReplyPost(replyBox, threadNumber);
					if (reply != null) posts.add(reply);
				}
			}
			threads.add(new ParsedThreadSummary(threadNumber, posts, omittedPosts, omittedFiles));
		}

		int maxPage = Math.max(0, currentPage);
		for (Element link : document.select(".PagingTable a[href]")) {
			String href = link.attr("href");
			Matcher pageMatcher = PAGE_URL.matcher(href);
			if (pageMatcher.find()) {
				maxPage = Math.max(maxPage, parsePositiveInt(pageMatcher.group(1)));
			} else {
				String linkText = link.text().trim();
				if (linkText.matches("\\d+")) {
					maxPage = Math.max(maxPage, parsePositiveInt(linkText));
				}
			}
		}
		return new ParsedBoardPage(threads, maxPage + 1, rules, errorMessage);
	}

	public static List<ParsedCatalogItem> parseCatalogPage(String html, String baseUrl) {
		Document document = parseDocument(html, baseUrl);
		LinkedHashMap<String, ParsedCatalogItem> items = new LinkedHashMap<>();
		for (Element itemEl : document.select("div.item")) {
			Element link = itemEl.selectFirst("a.thumbnail_link[href], a[href*=/topic/]");
			if (link == null) continue;
			String href = link.attr("href");
			Matcher topicMatcher = TOPIC_URL.matcher(href);
			if (!topicMatcher.find()) continue;
			String threadNumber = topicMatcher.group(1);
			if (items.containsKey(threadNumber)) continue;

			Element subjectEl = itemEl.selectFirst(".Subject");
			String subject = subjectEl != null ? subjectEl.text().trim() : "";
			if ("No Subject".equalsIgnoreCase(subject)) subject = "";

			Element img = itemEl.selectFirst("img");
			String thumbUrl = extractImageUrl(img);
			items.put(threadNumber, new ParsedCatalogItem(threadNumber, subject, thumbUrl));
		}
		return new ArrayList<>(items.values());
	}

	public static ParsedThreadPage parseThreadPage(String html, String baseUrl, String threadNumber) {
		Document document = parseDocument(html, baseUrl);
		String errorMessage = parseErrorMessage(document);
		ParsedBoardRules rules = parseBoardRules(document);
		Element firstPostEl = document.getElementById("FirstPost");
		if (firstPostEl == null) {
			return new ParsedThreadPage(new ArrayList<>(), rules, errorMessage);
		}
		ArrayList<ParsedPost> posts = new ArrayList<>();
		ParsedPost op = parseOpeningPost(firstPostEl, null, threadNumber);
		if (op != null) {
			posts.add(op);
		}
		Element deleteForm = document.getElementById("DeleteForm");
		Element replyScope = deleteForm != null ? deleteForm : document;
		String resolvedThread = op != null ? op.threadNumber : threadNumber;
		for (Element replyBox : replyScope.select("td.ReplyBox[id^=replybox_]")) {
			ParsedPost reply = parseReplyPost(replyBox, resolvedThread);
			if (reply != null) posts.add(reply);
		}
		return new ParsedThreadPage(posts, rules, errorMessage);
	}

	private static ParsedPost parseOpeningPost(Element container, Element excludeContainer, String fallbackThreadNumber) {
		Element userDetails = findFirstExcluding(container, excludeContainer, ".UserDetails");
		if (userDetails == null) return null;
		String postNumber = extractPostNumber(userDetails, fallbackThreadNumber);
		if (postNumber == null) return null;
		String threadNumber = fallbackThreadNumber != null ? fallbackThreadNumber : postNumber;

		Element messageEl = container.getElementById("post_" + postNumber + "_message_div");
		if (messageEl == null || isDescendantOf(messageEl, excludeContainer)) {
			messageEl = findFirstExcluding(container, excludeContainer, "[id$=_message_div]");
		}
		List<ParsedFile> files = extractFiles(container, excludeContainer, postNumber);
		List<String> embeds = extractEmbeds(container, excludeContainer);
		return buildParsedPost(postNumber, threadNumber, true, userDetails, messageEl, files, embeds);
	}

	private static ParsedPost parseReplyPost(Element replyBox, String threadNumber) {
		String fallbackId = null;
		Matcher idMatcher = REPLY_BOX_ID.matcher(replyBox.id());
		if (idMatcher.matches()) {
			fallbackId = idMatcher.group(1);
		}
		Element userDetails = replyBox.selectFirst(".UserDetails");
		if (userDetails == null) return null;
		String postNumber = extractPostNumber(userDetails, fallbackId);
		if (postNumber == null) return null;

		Element messageEl = replyBox.getElementById("post_" + postNumber + "_message_div");
		if (messageEl == null) {
			messageEl = replyBox.selectFirst("[id$=_message_div]");
		}
		List<ParsedFile> files = extractFiles(replyBox, null, postNumber);
		List<String> embeds = extractEmbeds(replyBox, null);
		return buildParsedPost(postNumber, threadNumber, false, userDetails, messageEl, files, embeds);
	}

	private static ParsedPost buildParsedPost(String postNumber, String threadNumber, boolean opening,
			Element userDetails, Element messageEl, List<ParsedFile> files, List<String> embeds) {
		Element subjectEl = userDetails.selectFirst(".Subject");
		String subject = subjectEl != null ? subjectEl.text().trim() : "";

		Element userNameEl = userDetails.selectFirst(".UserName");
		String name = "";
		String email = "";
		boolean sage = false;
		if (userNameEl != null) {
			Element clonedUserName = userNameEl.clone();
			decodeCloudflareEmailsInElement(clonedUserName);
			name = clonedUserName.text().trim();
			Element mailLink = userNameEl.selectFirst("a[href]");
			if (mailLink != null) {
				String href = mailLink.attr("href").trim();
				if (href.startsWith("mailto:")) {
					email = href.substring("mailto:".length()).trim();
				} else if (href.contains("/cdn-cgi/l/email-protection#")) {
					email = decodeCloudflareEmail(href);
				} else if (mailLink.hasAttr("data-cfemail")) {
					email = decodeCloudflareEmail(mailLink.attr("data-cfemail"));
				}
			}
		}
		if ("sage".equalsIgnoreCase(email)) {
			sage = true;
			email = "";
		} else if ("noko".equalsIgnoreCase(email)) {
			email = "";
		}

		Element tripEl = userDetails.selectFirst(".UserNameTripcode");
		String tripcode = tripEl != null ? tripEl.text().trim() : "";

		StringBuilder capcodeBuilder = new StringBuilder();
		for (Element capEl : userDetails.select(".CapCodeCustom, .CapCodeAdmin, .CapCodeSuperAdmin, .CapCodeMod, .rainbow")) {
			String text = capEl.text().trim();
			if (!text.isEmpty()) {
				if (capcodeBuilder.length() > 0) capcodeBuilder.append(' ');
				capcodeBuilder.append(text);
			}
		}
		String capcode = capcodeBuilder.toString();

		ArrayList<ParsedIcon> icons = new ArrayList<>();
		for (Element flagImg : userDetails.select("img[src*=/flags/]")) {
			String src = flagImg.absUrl("src");
			if (src.isEmpty()) src = flagImg.attr("src");
			if (!src.isEmpty()) {
				icons.add(new ParsedIcon(src, flagImg.attr("title").trim()));
			}
		}

		boolean sticky = userDetails.selectFirst("img[src*=sticky.gif], img[src*=sticky.png]") != null;
		boolean closed = userDetails.selectFirst("img[src*=lock.png], img[src*=lock.gif]") != null;

		long timestamp = parseTimestamp(userDetails.text());

		boolean posterBanned = false;
		String commentHtml = "";
		if (messageEl != null) {
			Element cloned = messageEl.clone();
			if (cloned.selectFirst(".banForPost") != null) {
				posterBanned = true;
			}
			decodeCloudflareEmailsInElement(cloned);
			cloned.select("script").remove();
			for (Element el : cloned.select("[data-preview], [data-preview-id], [data-preview-ref], a.PostLink")) {
				el.removeAttr("data-preview");
				el.removeAttr("data-preview-id");
				el.removeAttr("data-preview-ref");
				el.removeAttr("onclick");
			}
			for (Element link : cloned.select("a.PostLink, a[href*=/topic/]")) {
				String trimmed = link.text().trim();
				if (trimmed.startsWith(">>")) {
					link.text(trimmed);
				}
			}
			// Normalize legacy/current U-18Chan spoiler toggle button + SpoilerBox_<id> spans
			Elements spoilerTargets = cloned.select("span[id^=SpoilerBox_]");
			if (!spoilerTargets.isEmpty()) {
				cloned.select("span.spoilerBox").remove();
				for (Element target : spoilerTargets) {
					target.removeAttr("id");
					target.removeAttr("style");
					target.addClass("SpoilerBox");
				}
			}
			// Remove board-preview truncation banner so Dashchan shows clean text
			for (Element omission : cloned.select("span.OmissionText")) {
				if (omission.text().toLowerCase(Locale.ROOT).contains("message too long")) {
					omission.remove();
				}
			}
			commentHtml = StringUtils.linkify(trimTrailingBreaks(cloned.html()));
		}

		return new ParsedPost(postNumber, threadNumber, opening, subject, name, tripcode, capcode,
				email, sage, timestamp, sticky, closed, posterBanned, commentHtml, files, embeds, icons);
	}

	private static List<ParsedFile> extractFiles(Element container, Element excludeContainer, String postNumber) {
		ArrayList<ParsedFile> result = new ArrayList<>();
		Elements detailsList = container.select(".FileDetails");
		for (Element details : detailsList) {
			if (isDescendantOf(details, excludeContainer)) continue;
			Element fileLink = details.selectFirst("a[href]");
			if (fileLink == null) continue;
			String fileUrl = resolveUrl(fileLink, "href");
			if (fileUrl.isEmpty()) continue;

			String linkName = fileLink.text().trim();
			String detailsText = details.text();
			int size = 0;
			int width = 0;
			int height = 0;
			String originalName = linkName;

			int openParen = detailsText.indexOf('(');
			int closeParen = openParen >= 0 ? detailsText.indexOf(')', openParen + 1) : -1;
			if (openParen >= 0 && closeParen > openParen) {
				String meta = detailsText.substring(openParen + 1, closeParen);
				Matcher sizeMatcher = FILE_SIZE.matcher(meta);
				if (sizeMatcher.find()) {
					long bytes = parseSizeBytes(sizeMatcher.group(1), sizeMatcher.group(2));
					size = (int) Math.min(Integer.MAX_VALUE, bytes);
				}
				Matcher dimMatcher = DIMENSIONS.matcher(meta);
				if (dimMatcher.find()) {
					width = parsePositiveInt(dimMatcher.group(1));
					height = parsePositiveInt(dimMatcher.group(2));
				}
				String[] parts = meta.split(",", 3);
				if (parts.length == 3) {
					String parsedOrig = parts[2].trim();
					if (!parsedOrig.isEmpty()) {
						originalName = parsedOrig;
					}
				}
			}

			Element thumbImg = null;
			Element next = details.nextElementSibling();
			if (next != null && !isDescendantOf(next, excludeContainer)) {
				thumbImg = "img".equalsIgnoreCase(next.tagName()) ? next : next.selectFirst("img");
			}
			if (thumbImg == null && postNumber != null) {
				Element byId = container.getElementById("post_" + postNumber + "_image");
				if (byId != null && !isDescendantOf(byId, excludeContainer)) {
					thumbImg = byId;
				}
			}

			String thumbUrl = extractImageUrl(thumbImg);
			if (thumbImg != null) {
				if (width <= 0) width = parsePositiveInt(thumbImg.attr("altwidth"));
				if (height <= 0) height = parsePositiveInt(thumbImg.attr("altheight"));
			}
			boolean spoiler = thumbUrl != null && thumbUrl.toLowerCase(Locale.ROOT).contains("spoiler");
			result.add(new ParsedFile(fileUrl, thumbUrl, originalName, size, width, height, spoiler));
		}
		return result;
	}

	private static List<String> extractEmbeds(Element container, Element excludeContainer) {
		ArrayList<String> embeds = new ArrayList<>();
		for (Element obj : container.select("object.MediaEmbed")) {
			if (isDescendantOf(obj, excludeContainer)) continue;
			String rawUrl = "";
			Element param = obj.selectFirst("param[name=movie]");
			if (param != null) rawUrl = param.attr("value").trim();
			if (rawUrl.isEmpty()) {
				Element embedEl = obj.selectFirst("embed[src]");
				if (embedEl != null) rawUrl = embedEl.attr("src").trim();
			}
			if (!rawUrl.isEmpty()) {
				String normalized = extractYouTubeWatchUrl(rawUrl);
				embeds.add(normalized != null ? normalized : rawUrl);
			}
		}
		return embeds;
	}

	public static String extractYouTubeWatchUrl(String rawUrl) {
		if (rawUrl == null || rawUrl.isEmpty()) return null;
		Matcher matcher = YOUTUBE_V_URL.matcher(rawUrl);
		if (matcher.find()) {
			return "https://www.youtube.com/watch?v=" + matcher.group(1);
		}
		return null;
	}

	private static String extractImageUrl(Element img) {
		if (img == null) return null;
		String dataOriginal = resolveUrl(img, "data-original");
		if (!dataOriginal.isEmpty()) return dataOriginal;
		String src = resolveUrl(img, "src");
		if (!src.isEmpty() && !src.contains("lazyLoadPlaceholder")) return src;
		return null;
	}

	private static String resolveUrl(Element el, String attr) {
		if (el == null) return "";
		String abs = el.absUrl(attr);
		if (abs != null && !abs.isEmpty()) return abs;
		String raw = el.attr(attr).trim();
		if (raw.startsWith("//")) return "https:" + raw;
		if (raw.startsWith("/")) return "https://u18chan.com" + raw;
		return raw;
	}

	private static String extractPostNumber(Element userDetails, String fallback) {
		Element checkbox = userDetails.selectFirst("input[type=checkbox][name^=post_]");
		if (checkbox != null) {
			Matcher matcher = CHECKBOX_POST_NAME.matcher(checkbox.attr("name").trim());
			if (matcher.matches()) return matcher.group(1);
		}
		for (Element link : userDetails.select("a.AltLink")) {
			String text = link.text().trim();
			Matcher matcher = DIGITS.matcher(text);
			if (matcher.matches()) return matcher.group(1);
		}
		return fallback;
	}

	private static Element findFirstExcluding(Element root, Element excluded, String cssQuery) {
		for (Element el : root.select(cssQuery)) {
			if (!isDescendantOf(el, excluded)) return el;
		}
		return null;
	}

	private static boolean isDescendantOf(Element element, Element ancestor) {
		if (element == null || ancestor == null) return false;
		for (Element current = element; current != null; current = current.parent()) {
			if (current == ancestor) return true;
		}
		return false;
	}

	private static void decodeCloudflareEmailsInElement(Element root) {
		if (root == null) return;
		for (Element cf : root.select("[data-cfemail]")) {
			String decoded = decodeCloudflareEmail(cf.attr("data-cfemail"));
			if (!decoded.isEmpty()) {
				cf.replaceWith(new org.jsoup.nodes.TextNode(decoded));
			}
		}
		for (Element link : root.select("a[href*=/cdn-cgi/l/email-protection]")) {
			String href = link.attr("href");
			String decoded = href.contains("#") ? decodeCloudflareEmail(href) : "";
			if (!decoded.isEmpty()) {
				String text = link.text().trim();
				if (text.isEmpty() || text.contains("email") && text.contains("protected")) {
					link.replaceWith(new org.jsoup.nodes.TextNode(decoded));
				} else {
					link.attr("href", "mailto:" + decoded);
				}
			} else {
				link.removeAttr("href");
			}
		}
	}

	public static String decodeCloudflareEmail(String hrefOrHex) {
		if (hrefOrHex == null || hrefOrHex.isEmpty()) return "";
		String hex = hrefOrHex;
		int hash = hex.indexOf('#');
		if (hash >= 0) hex = hex.substring(hash + 1);
		if (hex.length() < 4 || (hex.length() % 2) != 0) return "";
		try {
			int key = Integer.parseInt(hex.substring(0, 2), 16);
			byte[] bytes = new byte[(hex.length() - 2) / 2];
			for (int i = 2; i < hex.length(); i += 2) {
				bytes[(i - 2) / 2] = (byte) (Integer.parseInt(hex.substring(i, i + 2), 16) ^ key);
			}
			String decoded = new String(bytes, java.nio.charset.StandardCharsets.UTF_8).trim();
			if (decoded.regionMatches(true, 0, "mailto:", 0, 7)) {
				decoded = decoded.substring(7).trim();
			}
			return decoded;
		} catch (NumberFormatException e) {
			return "";
		}
	}

	public static long parseTimestamp(String text) {
		if (text == null || text.isEmpty()) return 0L;
		Matcher matcher = TIMESTAMP.matcher(text);
		if (!matcher.find()) return 0L;
		try {
			return LocalDateTime.parse(matcher.group(1), DATE_FORMAT).toInstant(ZoneOffset.UTC).toEpochMilli();
		} catch (DateTimeParseException e) {
			return 0L;
		}
	}

	public static long parseSizeBytes(String numberText, String unitText) {
		if (numberText == null || numberText.isEmpty()) return 0L;
		try {
			double value = Double.parseDouble(numberText.replace(',', '.'));
			double multiplier = switch (unitText != null ? unitText.toLowerCase(Locale.ROOT) : "b") {
				case "gb" -> 1024d * 1024d * 1024d;
				case "mb" -> 1024d * 1024d;
				case "kb" -> 1024d;
				default -> 1d;
			};
			return Math.max(0L, (long) (value * multiplier));
		} catch (NumberFormatException e) {
			return 0L;
		}
	}

	public static String parseErrorMessage(String html) {
		return parseErrorMessage(parseDocument(html, BASE_URL));
	}

	public static String parseErrorMessage(Document document) {
		Element error = document.selectFirst(".ErrorMessage");
		if (error == null) return null;
		String text = error.text().replace("[Go Back]", "").trim();
		return text.isEmpty() ? null : text;
	}

	public static String extractRefreshUrl(String html) {
		if (html == null || html.isEmpty()) return null;
		Document document = parseDocument(html, BASE_URL);
		Element meta = document.selectFirst("meta[http-equiv~=(?i)refresh]");
		if (meta == null) return null;
		String content = meta.attr("content");
		Matcher matcher = META_REFRESH_URL.matcher(content);
		return matcher.find() ? matcher.group(1).trim() : null;
	}

	private static int parsePositiveInt(String text) {
		if (text == null || text.isEmpty()) return 0;
		try {
			return Math.max(0, Integer.parseInt(text.trim()));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static String trimTrailingBreaks(String html) {
		if (html == null) return "";
		String result = html.trim();
		while (result.endsWith("<br>") || result.endsWith("<br/>") || result.endsWith("<br />")) {
			int idx = result.lastIndexOf("<br");
			result = result.substring(0, idx).trim();
		}
		return result;
	}
}

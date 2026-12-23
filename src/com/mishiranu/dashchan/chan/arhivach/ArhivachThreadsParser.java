package com.mishiranu.dashchan.chan.arhivach;

import chan.content.ChanConfiguration;
import chan.content.ChanLocator;
import chan.content.model.FileAttachment;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.text.ParseException;
import chan.text.TemplateParser;
import chan.util.StringUtils;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ArhivachThreadsParser {
	private final ArhivachChanConfiguration configuration;
	private final ArhivachChanLocator locator;
	private final boolean handlePagesCount;

	private Post post;
	private final LinkedHashMap<Post, Integer> postHolders = new LinkedHashMap<>();
	private final ArrayList<FileAttachment> attachments = new ArrayList<>();
	private boolean nextThumbnail;
	private int pagesCount = 1;
	private ArhivachQuery.Sort activeSort;
	private ArhivachQuery.Period activePeriod;
	private Set<String> selectedTagIds;
	private LocalDate activeFrom, activeTo;
	private boolean threadList, emptyResult;
	private int threadRows, postCounters;

	int getPagesCount() { return pagesCount; }
	boolean matchesQuery(ArhivachQuery query) {
		if (activeSort != null && activeSort != query.sort() || activePeriod != null && activePeriod != query.period()) return false;
		if (selectedTagIds != null) {
			Set<String> requested = new HashSet<>();
			for (var tag : query.tags()) requested.add(tag.id());
			if (!selectedTagIds.equals(requested)) return false;
		}
		return activeFrom == null || query.period() == ArhivachQuery.Period.CUSTOM
				&& activeFrom.toString().equals(query.from()) && activeTo.toString().equals(query.to());
	}

	boolean isRecognizedListing() { return threadRows > 0 && threadRows == postCounters || threadRows == 0 && threadList && emptyResult; }

	private static final Pattern PATTERN_BLOCK_TEXT = Pattern.compile("<a style=\"display:block;\".*?>(.*)</a>");
	private static final Pattern PATTERN_SUBJECT = Pattern.compile("^<b>(.*?)</b> &mdash; ");
	private static final Pattern PAGE_NUMBER = Pattern.compile("<a\\b[^>]*>\\s*(\\d+)\\s*</a>", Pattern.CASE_INSENSITIVE);
	private static final Pattern ACTIVE_LINK = Pattern.compile("<a\\b(?=[^>]*\\bclass=\"[^\"]*\\bactive\\b[^\"]*\")"
			+ "[^>]*\\bhref=\"([^\"]*)\"[^>]*>", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_ID = Pattern.compile("(?:^|;)(\\d+):");
	private static final Pattern CUSTOM_RANGE = Pattern.compile("(\\d{1,2}\\.\\d{1,2}\\.\\d{4})\\s*-\\s*(\\d{1,2}\\.\\d{1,2}\\.\\d{4})");

	private static String activeLink(String html) {
		Matcher matcher = ACTIVE_LINK.matcher(html);
		return matcher.find() ? matcher.group(1).split("[?#]", 2)[0] : "";
	}
	private static final Pattern PATTERN_NOT_ARCHIVED = Pattern.compile("<a.*?>\\[.*?] Ожидание обновления</a>");

	public ArhivachThreadsParser(Object linked, boolean handlePagesCount) {
		this.configuration = ChanConfiguration.get(linked);
		this.locator = ChanLocator.get(linked);
		this.handlePagesCount = handlePagesCount;
	}

	public ArrayList<Posts> convertThreads(InputStream input) throws IOException, ParseException {
		PARSER.parse(new InputStreamReader(input, StandardCharsets.UTF_8), this);
		if (postHolders.size() > 0) {
			ArrayList<Posts> threads = new ArrayList<>(postHolders.size());
			for (LinkedHashMap.Entry<Post, Integer> entry : postHolders.entrySet()) {
				threads.add(new Posts(entry.getKey()).addPostsCount(entry.getValue()));
			}
			return threads;
		}
		return null;
	}

	ArrayList<Posts> convertFilteredThreads(InputStream input, ArhivachQuery query) throws IOException, ParseException {
		ArrayList<Posts> threads = convertThreads(input);
		if (!isRecognizedListing() || !matchesQuery(query)) throw new ParseException("Unexpected archive listing");
		return threads;
	}

	public ArrayList<Post> convertPosts(InputStream input) throws IOException, ParseException {
		PARSER.parse(new InputStreamReader(input, StandardCharsets.UTF_8), this);
		if (postHolders.size() > 0) {
			ArrayList<Post> posts = new ArrayList<>(postHolders.size());
			posts.addAll(postHolders.keySet());
			return posts;
		}
		return null;
	}

	private static final TemplateParser<ArhivachThreadsParser> PARSER = TemplateParser
			.<ArhivachThreadsParser>builder()
			.equals("div", "class", "thread_list")
			.open((instance, holder, tagName, attributes) -> { holder.threadList = true; return false; })
			.equals("div", "class", "alert")
			.content((instance, holder, text) -> {
				if (holder.threadList && "Ничего не найдено.".equals(StringUtils.clearHtml(text).trim())) holder.emptyResult = true;
			})
			.equals("input", "id", "sel1")
			.open((instance, holder, tagName, attributes) -> {
				String value = attributes.get("value");
				if (value != null) {
					holder.selectedTagIds = new HashSet<>();
					Matcher matcher = TAG_ID.matcher(value);
					while (matcher.find()) holder.selectedTagIds.add(matcher.group(1));
				}
				return false;
			})
			.starts("tr", "id", "thread_row_")
			.open((instance, holder, tagName, attributes) -> {
				String number = StringUtils.emptyIfNull(attributes.get("id")).substring(11);
				if (!number.matches("[0-9]+")) throw new ParseException("Invalid archive thread number");
				holder.threadRows++;
				holder.post = new Post().setThreadNumber(number).setPostNumber(number);
				holder.attachments.clear();
				holder.nextThumbnail = false;
				return false;
			})
			.equals("span", "class", "thread_posts_count")
			.open((instance, holder, tagName, attributes) -> holder.post != null)
			.content((instance, holder, text) -> {
				int postsCount;
				try { postsCount = Integer.parseInt(text.trim()); }
				catch (NumberFormatException e) { throw new ParseException(e); }
				holder.postCounters++;
				if (postsCount >= 0) {
					holder.postHolders.put(holder.post, postsCount);
				} else {
					holder.post = null; // Thread is not archived
				}
			})
			.equals("a", "class", "expand_image")
			.open((instance, holder, tagName, attributes) -> {
				if (holder.post != null) {
					FileAttachment attachment = ArhivachPostsParser.parseExpandImage(attributes, holder.locator);
					if (attachment != null) {
						holder.attachments.add(attachment);
						holder.nextThumbnail = true;
					}
				}
				return false;
			})
			.name("img")
			.open((instance, holder, tagName, attributes) -> {
				if (holder.post != null && holder.nextThumbnail) {
					ArhivachPostsParser.parseImageThumbnail(attributes, holder.attachments, holder.locator);
					holder.nextThumbnail = false;
				}
				return false;
			})
			.name("iframe")
			.open((instance, holder, tagName, attributes) -> {
				if (holder.post != null && holder.nextThumbnail) {
					ArhivachPostsParser.parseIframeThumbnail(attributes, holder.attachments, holder.locator);
					holder.nextThumbnail = false;
				}
				return false;
			})
			.equals("div", "class", "thread_text")
			.open((instance, holder, tagName, attributes) -> holder.post != null)
			.content((instance, holder, text) -> {
				holder.nextThumbnail = false;
				text = text.trim();
				if (PATTERN_NOT_ARCHIVED.matcher(text).matches()) {
					holder.postHolders.remove(holder.post);
					holder.post = null; // Thread is not archived
					return;
				}
				Matcher matcher = PATTERN_BLOCK_TEXT.matcher(text);
				if (matcher.matches()) {
					text = StringUtils.emptyIfNull(matcher.group(1));
				}
				matcher = PATTERN_SUBJECT.matcher(text);
				if (matcher.find()) {
					holder.post.setSubject(StringUtils.nullIfEmpty(StringUtils.clearHtml(matcher.group(1)).trim()));
					text = text.substring(StringUtils.emptyIfNull(matcher.group(0)).length());
				}
				if (text.length() > 500 && !text.endsWith(".")) {
					text += '\u2026';
				}
				holder.post.setComment(StringUtils.nullIfEmpty(StringUtils.clearHtml(text).trim()));
			})
			.equals("td", "class", "thread_date")
			.open((instance, holder, tagName, attributes) -> holder.post != null)
			.content((instance, holder, text) -> {
				holder.post.setTimestamp(ArhivachPostsParser.parseTimestamp(text));
				if (holder.attachments.size() > 0) {
					holder.post.setAttachments(holder.attachments);
				}
				holder.post = null;
			})
			.equals("div", "id", "sort_group")
			.content((instance, holder, text) -> {
				String link = activeLink(text);
				if (link.contains("/bydate/")) holder.activeSort = ArhivachQuery.Sort.DATE;
				else if (link.contains("/viewed/")) holder.activeSort = ArhivachQuery.Sort.VIEWS;
				else if (link.contains("/faved/")) holder.activeSort = ArhivachQuery.Sort.BOOKMARKS;
				else if (link.contains("/postcount/")) holder.activeSort = ArhivachQuery.Sort.POSTS;
			})
			.equals("div", "id", "filter_date_group")
			.content((instance, holder, text) -> {
				String link = activeLink(text);
				if (link.contains("/alltime/")) holder.activePeriod = ArhivachQuery.Period.ALL;
				else if (link.contains("/daily/")) holder.activePeriod = ArhivachQuery.Period.DAY;
				else if (link.contains("/weekly/")) holder.activePeriod = ArhivachQuery.Period.WEEK;
				else if (link.contains("/monthly/")) holder.activePeriod = ArhivachQuery.Period.MONTH;
				else {
					Matcher range = CUSTOM_RANGE.matcher(StringUtils.clearHtml(text));
					if (range.find()) {
						DateTimeFormatter format = DateTimeFormatter.ofPattern("d.M.uuuu");
						try {
							LocalDate from = LocalDate.parse(range.group(1), format), to = LocalDate.parse(range.group(2), format);
							holder.activeFrom = from;
							holder.activeTo = to;
							holder.activePeriod = ArhivachQuery.Period.CUSTOM;
						} catch (java.time.DateTimeException e) { throw new ParseException(e); }
					}
				}
			})
			.starts("div", "class", "pagination")
			.content((instance, holder, text) -> {
				Matcher matcher = PAGE_NUMBER.matcher(text);
				while (matcher.find()) {
					try {
						holder.pagesCount = Math.max(holder.pagesCount, Integer.parseInt(matcher.group(1)));
					} catch (NumberFormatException e) {
						// Ignore malformed page labels.
					}
				}
				if (holder.handlePagesCount) holder.configuration.storePagesCount(null, holder.pagesCount);
			})
			.prepare();
}

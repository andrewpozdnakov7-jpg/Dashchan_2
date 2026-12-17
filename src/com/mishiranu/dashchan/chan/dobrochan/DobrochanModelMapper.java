package com.mishiranu.dashchan.chan.dobrochan;

import android.text.TextUtils;
import chan.content.ChanLocator;
import chan.content.model.FileAttachment;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.text.JsonSerial;
import chan.text.ParseException;
import chan.util.StringUtils;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

public class DobrochanModelMapper {
	public static class BoardConfiguration {
		public Boolean filesEnabled;
		public Boolean namesEnabled;
		public Boolean tripcodesEnabled;
		public Integer attachmentsCount;
		public Boolean requireCaptcha, restrictNewThread, restrictNewReply, requireThreadFile, requireReplyFile;
		public String allowedFileTypes;
		public Integer maxFileSize;

		public boolean handle(JsonSerial.Reader reader, String name) throws IOException, ParseException {
			switch (name) {
				case "allow_files": {
					filesEnabled = reader.nextBoolean();
					return true;
				}
				case "allow_names": {
					namesEnabled = reader.nextBoolean();
					return true;
				}
				case "restrict_trip": {
					tripcodesEnabled = !reader.nextBoolean();
					return true;
				}
				case "files_max_qty": {
					attachmentsCount = reader.nextInt();
					return true;
				}
				case "require_captcha": requireCaptcha = reader.nextBoolean(); return true;
				case "restrict_new_thread": restrictNewThread = reader.nextBoolean(); return true;
				case "restrict_new_reply": restrictNewReply = reader.nextBoolean(); return true;
				case "require_thread_file": requireThreadFile = reader.nextBoolean(); return true;
				case "require_post_file": requireReplyFile = reader.nextBoolean(); return true;
				case "file_max_size": maxFileSize = reader.nextInt(); return true;
				case "allowed_filetypes": {
					if (reader.valueType() != JsonSerial.ValueType.ARRAY) {
						reader.skip();
						return true;
					}
					ArrayList<String> types = new ArrayList<>();
					reader.startArray();
					while (!reader.endStruct()) types.add(reader.nextString());
					allowedFileTypes = String.join(",", types);
					return true;
				}
				default: {
					return false;
				}
			}
		}
	}

	public static FileAttachment createFileAttachment(JsonSerial.Reader reader, ChanLocator locator)
			throws IOException, ParseException {
		FileAttachment attachment = new FileAttachment();
		String thumb = null;
		int thumbWidth = 0, thumbHeight = 0;

		reader.startObject();
		while (!reader.endStruct()) {
			switch (reader.nextName()) {
				case "src": {
					attachment.setFileUri(locator, locator.buildPath(reader.nextString()));
					break;
				}
				case "thumb": {
					thumb = reader.nextString();
					break;
				}
				case "thumb_width": thumbWidth = readDimension(reader); break;
				case "thumb_height": thumbHeight = readDimension(reader); break;
				case "size": {
					attachment.setSize(reader.nextInt());
					break;
				}
				case "metadata": {
					if (reader.valueType() != JsonSerial.ValueType.OBJECT) {
						reader.skip();
						break;
					}
					int width = 0;
					int height = 0;
					int imageWidth = 0;
					int imageHeight = 0;
					int displayWidth = 0;
					int displayHeight = 0;
					reader.startObject();
					while (!reader.endStruct()) {
						switch (reader.nextName()) {
							case "width": {
								width = readDimension(reader);
								break;
							}
							case "height": {
								height = readDimension(reader);
								break;
							}
							case "Image Width": {
								imageWidth = readDimension(reader);
								break;
							}
							case "Image Height": {
								imageHeight = readDimension(reader);
								break;
							}
							case "Display Width": {
								displayWidth = readDimension(reader);
								break;
							}
							case "Display Height": {
								displayHeight = readDimension(reader);
								break;
							}
							default: {
								reader.skip();
								break;
							}
						}
					}
					if (width > 0 && height > 0) {
						attachment.setWidth(width);
						attachment.setHeight(height);
					} else if (imageWidth > 0 && imageHeight > 0) {
						attachment.setWidth(imageWidth);
						attachment.setHeight(imageHeight);
					} else if (displayWidth > 0 && displayHeight > 0) {
						attachment.setWidth(displayWidth);
						attachment.setHeight(displayHeight);
					}
					break;
				}
				default: {
					reader.skip();
					break;
				}
			}
		}

		if (thumb != null && !thumb.isEmpty() && !"null".equals(thumb)) {
			attachment.setThumbnailUri(locator, locator.buildPath(thumb));
		}
		if (attachment.getWidth() <= 0 && thumbWidth > 0 && thumbHeight > 0) {
			attachment.setWidth(thumbWidth).setHeight(thumbHeight);
		}
		return attachment;
	}

	private static int readDimension(JsonSerial.Reader reader) throws IOException, ParseException {
		if (reader.valueType() != JsonSerial.ValueType.SCALAR) {
			reader.skip();
			return 0;
		}
		try {
			return Math.max(0, Integer.parseInt(reader.nextString()));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	public static Post createPost(JsonSerial.Reader reader, ChanLocator locator) throws IOException, ParseException {
		Post post = new Post();
		String message = null;
		boolean messageHtml = false;

		reader.startObject();
		while (!reader.endStruct()) {
			switch (reader.nextName()) {
				case "display_id": {
					post.setPostNumber(reader.nextString());
					break;
				}
				case "name": {
					post.setName(reader.nextString());
					break;
				}
				case "subject": {
					post.setSubject(reader.nextString());
					break;
				}
				case "message_html": {
					message = reader.nextString();
					messageHtml = true;
					break;
				}
				case "message": {
					String rawMessage = reader.nextString();
					if (message == null) {
						message = rawMessage;
						messageHtml = false;
					}
					break;
				}
				case "date": {
					String date = reader.nextString();
					try {
						SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
						var timestamp = date != null ? format.parse(date) : null;
						if (timestamp != null) post.setTimestamp(timestamp.getTime());
					} catch (java.text.ParseException e) {
						// Ignore
					}
					break;
				}
				case "files": {
					ArrayList<FileAttachment> attachments = null;
					reader.startArray();
					while (!reader.endStruct()) {
						if (attachments == null) {
							attachments = new ArrayList<>();
						}
						attachments.add(createFileAttachment(reader, locator));
					}
					if (attachments != null) {
						post.setAttachments(attachments);
					}
					break;
				}
				default: {
					reader.skip();
					break;
				}
			}
		}

		if (message != null && !messageHtml) {
			// Make simple mark for unparsed message field
			message = DobrochanComment.escapeRawWithStrikes(message.replace("\r", ""), TextUtils::htmlEncode);
			message = message.replaceAll("&gt;&gt;(\\d+)", "<a href=\"#i$1\">&gt;&gt;$1</a>");
			message = message.replaceAll("(?:^|\n)(&gt;.*?)(?=\n|$)", "<blockquote>$1</blockquote>");
			message = message.replace("\n", "<br />");
			message = StringUtils.linkify(message);
		} else if (message != null) {
			message = DobrochanComment.renderHtmlStrikes(message);
		}
		post.setComment(message);
		return post;
	}

	public static List<Post> createPosts(JsonSerial.Reader reader, ChanLocator locator, String threadId)
			throws IOException, ParseException {
		ArrayList<Post> posts = new ArrayList<>();
		HashSet<String> postNumbers = new HashSet<>();

		reader.startArray();
		while (!reader.endStruct()) {
			Post post = createPost(reader, locator);
			String postNumber = post.getPostNumber();
			if (postNumbers.contains(postNumber)) {
				for (int j = 1;; j++) {
					String newPostNumber = postNumber + '.' + j;
					if (!postNumbers.contains(newPostNumber)) {
						postNumbers.add(newPostNumber);
						post.setPostNumber(newPostNumber);
						break;
					}
				}
			} else {
				postNumbers.add(postNumber);
			}
			if (!threadId.equals(postNumber)) {
				post.setParentPostNumber(threadId);
			}
			posts.add(post);
		}
		return posts;
	}

	public static Posts createThread(JsonSerial.Reader reader, ChanLocator locator) throws IOException, ParseException {
		String threadId = null;
		int postsCount = 0;
		int filesCount = 0;
		boolean closed = false, archived = false, sticky = false;
		ArrayList<Post> posts = new ArrayList<>();

		reader.startObject();
		while (!reader.endStruct()) {
			switch (reader.nextName()) {
				case "display_id": {
					threadId = reader.nextString();
					break;
				}
				case "posts_count": {
					postsCount = reader.nextInt();
					break;
				}
				case "files_count": {
					filesCount = reader.nextInt();
					break;
				}
				case "closed": closed = reader.nextBoolean(); break;
				case "archived": archived = reader.nextBoolean(); break;
				case "sticky": sticky = reader.nextBoolean(); break;
				case "posts": {
					reader.startArray();
					while (!reader.endStruct()) {
						posts.add(createPost(reader, locator));
					}
					break;
				}
				default: {
					reader.skip();
					break;
				}
			}
		}

		if (threadId == null) {
			throw new ParseException(new Exception("Thread ID is null"));
		}
		for (Post post : posts) {
			if (!threadId.equals(post.getPostNumber())) {
				post.setParentPostNumber(threadId);
			} else {
				post.setSticky(sticky).setArchived(archived).setClosed(closed || archived);
			}
		}
		return new Posts(posts).addPostsCount(postsCount).addPostsWithFilesCount(filesCount);
	}
}

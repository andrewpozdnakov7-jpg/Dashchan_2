package com.mishiranu.dashchan.chan.onechan;

import android.net.Uri;
import android.text.Editable;
import android.text.TextUtils;
import android.util.Pair;
import chan.content.ChanMarkup;
import chan.content.ChanLocator;
import chan.text.CommentEditor;
import com.mishiranu.dashchan.text.style.InlineSmileySpan;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.xml.sax.Attributes;

public class OnechanChanMarkup extends ChanMarkup {
	private static final int SUPPORTED_TAGS = TAG_BOLD | TAG_ITALIC | TAG_SPOILER | TAG_CODE | TAG_HEADING;
	private static final Pattern THREAD_LINK = Pattern.compile("^/news/res/([1-9][0-9]*)/?(?:#([1-9][0-9]*))?$");

	public OnechanChanMarkup() {
		addTag("strong", TAG_BOLD);
		addTag("em", TAG_ITALIC);
		addTag("ins", TAG_UNDERLINE);
		addTag("del", TAG_STRIKE);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("span", "b-spoiler-text", TAG_SPOILER);
		addTag("blockquote", TAG_QUOTE);
		addTag("q", TAG_QUOTE);
		addTag("code", TAG_CODE);
		addTag("pre", TAG_CODE);
		for (int level = 1; level <= 6; level++) {
			addTag("h" + level, TAG_HEADING);
		}
		addPreformatted("pre", true);
	}

	@Override
	public CommentEditor obtainCommentEditor(String boardName) {
		CommentEditor editor = new CommentEditor() {
			@Override
			public FormatResult formatSelectedText(Editable text, int tag, int start, int end) {
				if (tag == TAG_HEADING) {
					int firstLineEnd = TextUtils.indexOf(text, '\n', start, end);
					if (firstLineEnd >= 0) end = firstLineEnd;
				}
				return super.formatSelectedText(text, tag, start, end);
			}
		};
		editor.addTag(TAG_BOLD, "**", "**", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_ITALIC, "*", "*", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_SPOILER, "%%", "%%", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_CODE, "\n/---\n", "\n\\---\n");
		editor.addTag(TAG_HEADING, "\n### ", " ###\n");
		return editor;
	}

	@Override
	public boolean isTagSupported(String boardName, int tag) {
		return (SUPPORTED_TAGS & tag) == tag;
	}

	static boolean isSmileySource(ChanLocator locator, Uri uri) {
		String path = uri.getPath();
		return "https".equals(uri.getScheme()) && uri.getHost() != null && locator.isChanHost(uri.getHost())
				&& uri.getUserInfo() == null && path != null && locator.isImageExtension(path);
	}

	@Override
	protected InlineSmileySpan obtainInlineSmiley(Attributes attributes) {
		String classes = attributes.getValue("", "class");
		String source = attributes.getValue("", "src");
		if (classes == null || source == null || !(get().locator instanceof OnechanCaLocator)) {
			return null;
		}
		if (!java.util.Arrays.asList(classes.split("\\s+")).contains("smiley")) return null;
		Uri uri = Uri.parse(source);
		if (!isSmileySource(get().locator, uri)) return null;
		return new InlineSmileySpan(get().name, uri, readSmileySize(attributes, "width"),
				readSmileySize(attributes, "height"), attributes.getValue("", "alt"));
	}

	private static int readSmileySize(Attributes attributes, String name) {
		try {
			int size = Integer.parseInt(attributes.getValue("", name));
			return Math.max(1, Math.min(size, 96));
		} catch (NumberFormatException ignored) {
			return 24;
		}
	}

	@Override
	public Pair<String, String> obtainPostLinkThreadPostNumbers(String uriString) {
		Matcher matcher = THREAD_LINK.matcher(uriString);
		return matcher.matches() ? new Pair<>(matcher.group(1), matcher.group(2)) : null;
	}
}

package com.mishiranu.dashchan.chan.soyjak;

import android.net.Uri;
import android.util.Pair;
import chan.content.ChanMarkup;
import chan.text.CommentEditor;
import chan.util.StringUtils;
import java.util.regex.Pattern;

public class SoyjakChanMarkup extends ChanMarkup {
	private static final int SUPPORTED_TAGS = TAG_BOLD | TAG_ITALIC | TAG_UNDERLINE | TAG_STRIKE
			| TAG_SPOILER | TAG_CODE;

	public SoyjakChanMarkup() {
		addTag("b", TAG_BOLD);
		addTag("strong", TAG_BOLD);
		addTag("i", TAG_ITALIC);
		addTag("em", TAG_ITALIC);
		addTag("u", TAG_UNDERLINE);
		addTag("del", TAG_STRIKE);
		addTag("strike", TAG_STRIKE);
		addTag("span", "quote", TAG_QUOTE);
		addColoredQuote("span", "quote2", 0xffd06b14);
		addColoredQuote("span", "quote3", 0xff6577e6);
		addColoredQuote("span", "heading", 0xffc62828);
		addColoredQuote("span", "heading2", 0xff2456c6);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("s", TAG_SPOILER);
		addTag("code", TAG_CODE);
		addTag("pre", TAG_CODE);
		addPreformatted("pre", true);
	}

	/**
	 * The site appends its own " (OP)" marker after a quote to the thread starter.
	 * Sloop draws the same marker as a LinkSuffixSpan, so remove only the site's
	 * marker for the exact original post number and leave user text untouched.
	 */
	static String cleanComment(String comment, String originalPostNumber) {
		if (StringUtils.isEmpty(comment) || StringUtils.isEmpty(originalPostNumber)) return comment;
		String quote = "((?:&gt;&gt;|>>)\\s*" + Pattern.quote(originalPostNumber) + ")";
		String gap = "(?:\\s|&nbsp;)*";
		comment = comment.replaceAll("(?i)" + quote + gap + "\\(OP\\)(?=</a>)", "$1");
		comment = comment.replaceAll("(?i)" + quote + "</a>" + gap + "\\(OP\\)", "$1</a>");
		comment = comment.replaceAll("(?i)" + quote + gap
				+ "<span[^>]*>\\(OP\\)</span>(?=</a>)", "$1");
		comment = comment.replaceAll("(?i)" + quote + "</a>" + gap
				+ "<span[^>]*>\\(OP\\)</span>", "$1</a>");
		return comment;
	}

	@Override
	protected CommentEditor obtainCommentEditor(String boardName) {
		CommentEditor editor = new CommentEditor();
		editor.addTag(TAG_BOLD, "'''", "'''", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_ITALIC, "''", "''", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_UNDERLINE, "__", "__", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_STRIKE, "~~", "~~", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_SPOILER, "**", "**", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_CODE, "\n```\n", "\n```\n");
		return editor;
	}

	@Override
	protected boolean isTagSupported(String boardName, int tag) {
		return (SUPPORTED_TAGS & tag) == tag;
	}

	@Override
	public Pair<String, String> obtainPostLinkThreadPostNumbers(String uriString) {
		Uri uri = Uri.parse(uriString);
		SoyjakChanLocator locator = SoyjakChanLocator.get(this);
		if (locator.isThreadUri(uri)) {
			return new Pair<>(locator.getThreadNumber(uri), locator.getPostNumber(uri));
		}
		if (uriString.startsWith("#")) {
			String postNumber = locator.getPostNumber(uri);
			if (postNumber != null) {
				return new Pair<>(null, postNumber);
			}
		}
		return null;
	}
}

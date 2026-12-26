package com.mishiranu.dashchan.chan.u18chan;

import android.util.Pair;
import chan.content.ChanMarkup;
import chan.text.CommentEditor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class U18chanMarkup extends ChanMarkup {
	private static final int SUPPORTED_TAGS = TAG_BOLD | TAG_ITALIC | TAG_UNDERLINE | TAG_STRIKE
			| TAG_SPOILER | TAG_CODE | TAG_QUOTE;

	private static final Pattern POST_LINK_PATTERN = Pattern.compile("/topic/([1-9][0-9]*)(?:#([1-9][0-9]*))?");

	public U18chanMarkup() {
		addTag("b", TAG_BOLD);
		addTag("strong", TAG_BOLD);
		addTag("i", TAG_ITALIC);
		addTag("em", TAG_ITALIC);
		addTag("u", TAG_UNDERLINE);
		addTag("s", TAG_STRIKE);
		addTag("strike", TAG_STRIKE);
		addTag("del", TAG_STRIKE);
		addTag("span", "QuoteText", TAG_QUOTE);
		addTag("span", "SpoilerBox", TAG_SPOILER);
		addTag("span", "spoilerBox", TAG_SPOILER);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("tt", TAG_CODE);
		addTag("code", TAG_CODE);
		addTag("pre", TAG_CODE);
		addPreformatted("pre", true);
	}

	@Override
	public CommentEditor obtainCommentEditor(String boardName) {
		CommentEditor editor = new CommentEditor.BulletinBoardCodeCommentEditor();
		editor.addTag(TAG_CODE, "[code]", "[/code]", CommentEditor.FLAG_ONE_LINE);
		return editor;
	}

	@Override
	public boolean isTagSupported(String boardName, int tag) {
		return (SUPPORTED_TAGS & tag) == tag;
	}

	@Override
	public Pair<String, String> obtainPostLinkThreadPostNumbers(String uriString) {
		if (uriString == null || uriString.isEmpty()) return null;
		Matcher matcher = POST_LINK_PATTERN.matcher(uriString);
		if (matcher.find()) {
			return new Pair<>(matcher.group(1), matcher.group(2));
		}
		return null;
	}
}

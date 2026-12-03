package com.mishiranu.dashchan.chan.chan014;

import chan.content.ChanMarkup;
import chan.text.CommentEditor;

public class Chan014Markup extends ChanMarkup {
	private static final int SUPPORTED_TAGS = TAG_BOLD | TAG_ITALIC | TAG_UNDERLINE | TAG_STRIKE
			| TAG_SPOILER | TAG_CODE | TAG_ASCII_ART;
	private static final String ASCII_ART_STYLE = "font-family: Mona,'MS PGothic' !important;";

	public Chan014Markup() {
		addTag("b", TAG_BOLD);
		addTag("strong", TAG_BOLD);
		addTag("em", TAG_ITALIC);
		addTag("i", TAG_ITALIC);
		addTag("s", TAG_STRIKE);
		addTag("strike", TAG_STRIKE);
		addTag("u", TAG_UNDERLINE);
		addTag("span", "style", "text-decoration: underline;", TAG_UNDERLINE);
		addTag("span", "style", ASCII_ART_STYLE, TAG_ASCII_ART);
		addPreformatted("span", "style", ASCII_ART_STYLE, true);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("span", "quote", TAG_QUOTE);
		addTag("span", "unkfunc", TAG_QUOTE);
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
}

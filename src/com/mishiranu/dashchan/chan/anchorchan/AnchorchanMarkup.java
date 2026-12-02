package com.mishiranu.dashchan.chan.anchorchan;

import chan.content.ChanMarkup;
import chan.text.CommentEditor;

public class AnchorchanMarkup extends ChanMarkup {
	private static final int SUPPORTED_TAGS = TAG_BOLD | TAG_ITALIC | TAG_UNDERLINE | TAG_STRIKE
			| TAG_SPOILER | TAG_CODE;

	public AnchorchanMarkup() {
		addTag("b", TAG_BOLD);
		addTag("i", TAG_ITALIC);
		addTag("s", TAG_STRIKE);
		addTag("del", TAG_STRIKE);
		addTag("u", TAG_UNDERLINE);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("mark", TAG_SPOILER);
		addTag("blockquote", TAG_QUOTE);
		addTag("code", TAG_CODE);
		addTag("pre", TAG_CODE);
		addPreformatted("pre", true);
	}

	@Override
	public CommentEditor obtainCommentEditor(String boardName) {
		CommentEditor editor = new CommentEditor.WakabaMarkCommentEditor();
		editor.addTag(TAG_UNDERLINE, "^^", "^^", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_STRIKE, "~~", "~~", CommentEditor.FLAG_ONE_LINE);
		editor.addTag(TAG_SPOILER, "%%", "%%");
		editor.addTag(TAG_CODE, "```", "```");
		return editor;
	}

	@Override
	public boolean isTagSupported(String boardName, int tag) {
		return (SUPPORTED_TAGS & tag) == tag;
	}
}

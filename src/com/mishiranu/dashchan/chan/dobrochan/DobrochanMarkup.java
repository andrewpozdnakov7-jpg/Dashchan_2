package com.mishiranu.dashchan.chan.dobrochan;

import chan.content.ChanMarkup;
import chan.text.CommentEditor;

public class DobrochanMarkup extends ChanMarkup {
	private static final int SUPPORTED_TAGS = TAG_BOLD | TAG_ITALIC | TAG_STRIKE | TAG_SPOILER | TAG_CODE;

	public DobrochanMarkup() {
		addTag("strong", TAG_BOLD);
		addTag("em", TAG_ITALIC);
		addTag("blockquote", TAG_QUOTE);
		addTag("code", TAG_CODE);
		addTag("s", TAG_STRIKE);
		addTag("del", TAG_STRIKE);
		addTag("span", "spoiler", TAG_SPOILER);
		// Blockquotes are not spaced
		addBlock("blockquote", true, false);
		// Lists are not spaced
		addBlock("ul", true, false);
	}

	@Override
	public CommentEditor obtainCommentEditor(String boardName) {
		CommentEditor commentEditor = new CommentEditor.WakabaMarkCommentEditor();
		commentEditor.addTag(TAG_STRIKE, DobrochanComment.STRIKE_MARK, DobrochanComment.STRIKE_MARK,
				CommentEditor.FLAG_ONE_LINE);
		commentEditor.setUnorderedListMark("* ");
		return commentEditor;
	}

	@Override
	public boolean isTagSupported(String boardName, int tag) {
		return (SUPPORTED_TAGS & tag) == tag;
	}

}

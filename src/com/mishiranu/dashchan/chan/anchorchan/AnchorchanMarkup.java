package com.mishiranu.dashchan.chan.anchorchan;

import chan.content.ChanMarkup;
import chan.text.CommentEditor;
import org.jsoup.nodes.Element;

public class AnchorchanMarkup extends ChanMarkup {
	private static final int SUPPORTED_TAGS = TAG_BOLD | TAG_ITALIC | TAG_UNDERLINE | TAG_STRIKE
			| TAG_SPOILER | TAG_CODE;
	private static final String REVERSE_QUOTE = "slooop-reverse-quote";

	public AnchorchanMarkup() {
		addTag("b", TAG_BOLD);
		addTag("i", TAG_ITALIC);
		addTag("s", TAG_STRIKE);
		addTag("del", TAG_STRIKE);
		addTag("u", TAG_UNDERLINE);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("mark", TAG_SPOILER);
		addTag("blockquote", TAG_QUOTE);
		addColoredQuote("blockquote", REVERSE_QUOTE, 0xffc62828);
		addTag("code", TAG_CODE);
		addTag("pre", TAG_CODE);
		addPreformatted("pre", true);
	}

	@Override
	protected void prepareCommentBody(Element body) {
		for (Element quote : body.select("blockquote")) {
			if (quote.ownText().startsWith("<")) quote.addClass(REVERSE_QUOTE);
		}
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

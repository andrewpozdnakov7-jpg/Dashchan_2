package com.mishiranu.dashchan.chan.aoba;

import android.util.Pair;
import chan.content.ChanMarkup;
import chan.text.CommentEditor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Element;

public class AobaChanMarkup extends ChanMarkup {
	private static final int SUPPORTED_TAGS = TAG_BOLD | TAG_ITALIC | TAG_UNDERLINE | TAG_STRIKE
			| TAG_SPOILER | TAG_CODE;
	private static final Pattern THREAD_LINK = Pattern.compile("(?:^|/)res/([1-9][0-9]*)\\.html(?:#(?:q|i)?([1-9][0-9]*))?$");
	private static final String CUT_CONTENT = "slooop-cut-content";
	private static final String SECOND_LEVEL_QUOTE = "unkfunc2";

	public AobaChanMarkup() {
		addTag("strong", TAG_BOLD);
		addTag("b", TAG_BOLD);
		addTag("em", TAG_ITALIC);
		addTag("i", TAG_ITALIC);
		addTag("u", TAG_UNDERLINE);
		addTag("span", "style", "border-bottom: 1px solid", TAG_UNDERLINE);
		addTag("del", TAG_STRIKE);
		addTag("strike", TAG_STRIKE);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("span", "quote", TAG_QUOTE);
		addTag("span", "unkfunc", TAG_QUOTE);
		addColoredQuote("span", SECOND_LEVEL_QUOTE, 0xff18a952);
		addTag("span", "transcribed", TAG_TRANSCRIPTION);
		addBlock("span", "transcribed", true, true);
		addPreformatted("span", "transcribed", true);
		addTag("code", TAG_CODE);
		addTag("pre", TAG_CODE);
		addPreformatted("pre", true);
		addTag("pre", "inline-pp", TAG_CODE);
		addBlock("pre", "inline-pp", false, false);
		addTag("div", CUT_CONTENT, TAG_CUT_BLOCK);
		addTag("span", CUT_CONTENT, TAG_CUT_INLINE);
		addTag("hr", TAG_HORIZONTAL_RULE);
	}

	@Override
	protected String preprocessCommentHtml(String source) {
		return AobaChanPerformer.normalizeCommentHtml(source);
	}

	@Override
	protected void prepareCommentBody(Element body) {
		for (Element quote : body.select("span.unkfunc2, span.unkfunc, span.quote")) {
			String text = quote.ownText();
			boolean textQuote = text.length() > 2 && text.startsWith(">>")
					&& !Character.isDigit(text.charAt(2)) && text.charAt(2) != '/';
			if (quote.hasClass(SECOND_LEVEL_QUOTE) || textQuote) {
				// This quote style must take precedence even if the API includes both classes.
				quote.removeClass("unkfunc").removeClass("quote").addClass(SECOND_LEVEL_QUOTE);
			}
		}
		for (Element cut : body.select("div.cutspoiler, span.cutspoiler")) {
			if (cut.childrenSize() != 2) continue;
			Element label = cut.child(0);
			Element content = cut.child(1);
			if (!"span".equals(label.normalName()) || !"span".equals(content.normalName())) continue;
			label.remove();
			content.unwrap();
			cut.removeClass("cutspoiler").addClass(CUT_CONTENT);
		}
	}

	@Override
	public CommentEditor obtainCommentEditor(String boardName) {
		CommentEditor editor = new CommentEditor.BulletinBoardCodeCommentEditor();
		editor.addTag(TAG_CUT_BLOCK, "[cut]", "[/cut]");
		editor.addTag(TAG_CUT_INLINE, "[cutline]", "[/cutline]");
		editor.addTag(TAG_HORIZONTAL_RULE, "[hr]", "");
		return editor;
	}

	@Override
	public boolean isTagSupported(String boardName, int tag) {
		return (SUPPORTED_TAGS & tag) == tag;
	}

	@Override
	public Pair<String, String> obtainPostLinkThreadPostNumbers(String uriString) {
		Matcher matcher = THREAD_LINK.matcher(uriString);
		return matcher.find() ? new Pair<>(matcher.group(1), matcher.group(2)) : null;
	}
}

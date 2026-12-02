package com.mishiranu.dashchan.chan.onechan;

import android.text.Editable;
import android.text.TextUtils;
import android.util.Pair;
import chan.content.ChanMarkup;
import chan.text.CommentEditor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

	@Override
	public Pair<String, String> obtainPostLinkThreadPostNumbers(String uriString) {
		Matcher matcher = THREAD_LINK.matcher(uriString);
		return matcher.matches() ? new Pair<>(matcher.group(1), matcher.group(2)) : null;
	}
}

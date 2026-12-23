package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import android.util.Pair;
import chan.content.ChanMarkup;
import chan.text.CommentEditor;

public class ItalianChanMarkup extends ChanMarkup {
	public ItalianChanMarkup() {
		addTag("b", TAG_BOLD);
		addTag("strong", TAG_BOLD);
		addTag("i", TAG_ITALIC);
		addTag("em", TAG_ITALIC);
		addTag("u", TAG_UNDERLINE);
		addTag("strike", TAG_STRIKE);
		addTag("del", TAG_STRIKE);
		addTag("span", "quote", TAG_QUOTE);
		addTag("span", "quote2", TAG_QUOTE);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("s", TAG_STRIKE);
		addTag("span", "public_ban", TAG_BOLD);
		addTag("code", TAG_CODE);
		addTag("pre", TAG_CODE);
		addPreformatted("pre", true);
	}

	@Override
	public CommentEditor obtainCommentEditor(String boardName) {
		if (!(ItalianChanLocator.get(this) instanceof ItalianChanLocator.Diochan)) return null;
		CommentEditor editor = new CommentEditor();
		editor.addTag(TAG_SPOILER, "[spoiler]", "[/spoiler]");
		return editor;
	}

	@Override
	public boolean isTagSupported(String boardName, int tag) {
		return ItalianChanLocator.get(this) instanceof ItalianChanLocator.Diochan && tag == TAG_SPOILER;
	}

	@Override
	public Pair<String, String> obtainPostLinkThreadPostNumbers(String uriString) {
		Uri uri = Uri.parse(uriString);
		ItalianChanLocator locator = ItalianChanLocator.get(this);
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

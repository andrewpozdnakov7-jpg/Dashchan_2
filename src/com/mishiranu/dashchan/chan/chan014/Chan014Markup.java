package com.mishiranu.dashchan.chan.chan014;

import chan.content.ChanMarkup;

public class Chan014Markup extends ChanMarkup {
	public Chan014Markup() {
		addTag("b", TAG_BOLD);
		addTag("strong", TAG_BOLD);
		addTag("em", TAG_ITALIC);
		addTag("i", TAG_ITALIC);
		addTag("s", TAG_STRIKE);
		addTag("u", TAG_UNDERLINE);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("span", "unkfunc", TAG_QUOTE);
		addTag("code", TAG_CODE);
		addPreformatted("pre", true);
	}
}

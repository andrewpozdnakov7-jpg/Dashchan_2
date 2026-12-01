package com.mishiranu.dashchan.chan.anchorchan;

import chan.content.ChanMarkup;

public class AnchorchanMarkup extends ChanMarkup {
	public AnchorchanMarkup() {
		addTag("b", TAG_BOLD);
		addTag("i", TAG_ITALIC);
		addTag("s", TAG_STRIKE);
		addTag("u", TAG_UNDERLINE);
		addTag("span", "spoiler", TAG_SPOILER);
		addTag("blockquote", "quote", TAG_QUOTE);
		addTag("code", TAG_CODE);
		addPreformatted("pre", true);
	}
}

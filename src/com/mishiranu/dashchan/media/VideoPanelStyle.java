package com.mishiranu.dashchan.media;

/** Stable storage IDs. This is independent of the theme and the user's button layout. */
public enum VideoPanelStyle {
	STANDARD("standard"), WIDE("wide");

	public final String id;

	VideoPanelStyle(String id) { this.id = id; }

	public static VideoPanelStyle decode(String id) {
		for (VideoPanelStyle style : values()) if (style.id.equals(id)) return style;
		return STANDARD;
	}
}

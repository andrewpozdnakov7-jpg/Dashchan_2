package chan.content.model;

import chan.util.StringUtils;

public record NewsPostFields(String link, String fullText, String category, boolean hidden) {
	public static final NewsPostFields EMPTY = new NewsPostFields(null, null, null, false);

	public boolean isEmpty() {
		return StringUtils.isEmpty(link) && StringUtils.isEmpty(fullText) && StringUtils.isEmpty(category) && !hidden;
	}
}

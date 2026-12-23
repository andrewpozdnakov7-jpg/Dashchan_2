package com.mishiranu.dashchan.chan.arhivach;

import static org.junit.Assert.*;
import android.net.Uri;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class ArhivachDiffCategoriesTest {
	private static Post post(String comment, String thumbnail) {
		Post.Builder builder = new Post.Builder();
		builder.number = new PostNumber(1, 0);
		builder.comment = comment;
		builder.attachments = List.of(Post.Attachment.File.createExternal(Uri.parse("https://example.invalid/file.jpg"),
				Uri.parse(thumbnail), "image.jpg", 12, 4, 3, false));
		return builder.build(false);
	}

	@Test public void reportsCategoriesWithoutChangingContentEquality() throws Exception {
		Post original = post("<b>old</b>", "https://example.invalid/thumb.jpg?token=one");
		Post same = post("<b>old</b>", "https://example.invalid/thumb.jpg?token=one");
		Post newText = post("<b>new</b>", "https://example.invalid/thumb.jpg?token=one");
		Post newThumbnail = post("<b>old</b>", "https://example.invalid/thumb.jpg?token=two");
		assertTrue(same.isContentEqual(original, "arhivach"));
		assertFalse(newText.isContentEqual(original, "arhivach"));
		assertEquals(Set.of("comment_html", "visible_text"), newText.arhivachDifferenceCategories(original));
		assertFalse(newThumbnail.isContentEqual(original, "arhivach"));
		assertEquals(Set.of("thumbnail_query"), newThumbnail.arhivachDifferenceCategories(original));
	}
}

package com.mishiranu.dashchan.ui.navigator.manager;

import static org.junit.Assert.*;

import android.content.Context;
import android.net.Uri;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.FrameLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.annotation.UiThreadTest;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import chan.content.Chan;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.widget.AttachmentView;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ThreadshotPerformerTest {
	private static Post.Attachment image(int id, boolean spoiler) {
		// No thumbnail URI, so binding the synthetic post cannot start a download.
		return Post.Attachment.File.createExternal(Uri.parse("https://example.invalid/" + id + ".jpg"),
				null, null, 1024, 64, 64, spoiler);
	}

	private static PostItem post(Chan chan, int number, Post.Attachment... attachments) {
		Post.Builder builder = new Post.Builder();
		builder.number = new PostNumber(number, 0);
		builder.comment = "Threadshot";
		builder.attachments = Arrays.asList(attachments);
		return PostItem.createPost(builder.build(false), chan, "g", "1", new PostNumber(1, 0));
	}

	@Test @UiThreadTest
	public void bothPassesBindAttachmentsAndKeepSpoilersConcealed() {
		Context context = ThemeEngine.attach(new ContextThemeWrapper
				(MainApplication.getInstance().getLocalizedContext(), 0));
		ThemeEngine.applyTheme(context);
		UiManager ui = new UiManager(context, null, null);
		Chan chan = Chan.get("fourchan");
		UiManager.ConfigurationSet config = ThreadshotPerformer.createConfigurationSet(ui, chan.name);
		assertNotSame(config.stackInstance, ThreadshotPerformer.createConfigurationSet(ui, chan.name).stackInstance);
		UiManager.DemandSet demand = new UiManager.DemandSet();
		demand.selection = UiManager.Selection.THREADSHOT;
		RecyclerView.ViewHolder holder = ui.view().createView(new FrameLayout(context), ViewUnit.ViewType.POST);
		AttachmentView thumbnail = holder.itemView.findViewById(R.id.thumbnail);
		View attachments = holder.itemView.findViewById(R.id.attachments);
		PostItem text = post(chan, 1);
		PostItem single = post(chan, 2, image(1, false));
		PostItem multiple = post(chan, 3, image(2, false), image(3, false));
		PostItem hidden = post(chan, 4, image(4, true));
		assertNotNull(hidden.getAttachmentItems().get(0).getHiddenImageKey());

		for (int pass = 0; pass < 2; pass++) {
			ui.view().bindPostView(holder, text, config, demand);
			assertEquals(View.GONE, thumbnail.getVisibility());
			ui.view().bindPostView(holder, single, config, demand);
			assertEquals(View.VISIBLE, thumbnail.getVisibility());
			assertNotNull(thumbnail.getMediaResource());
			ui.view().bindPostView(holder, multiple, config, demand);
			boolean showAll = Preferences.isAllAttachments();
			assertEquals(showAll ? View.VISIBLE : View.GONE, attachments.getVisibility());
			AttachmentView first = showAll ? attachments.findViewById(R.id.thumbnail) : thumbnail;
			assertEquals(View.VISIBLE, first.getVisibility());
			assertEquals(multiple.getAttachmentItems().get(0).getFileUri(chan).toString(), first.getMediaResource());
			ui.view().bindPostView(holder, hidden, config, demand);
			assertEquals(View.VISIBLE, thumbnail.getVisibility());
			assertNull(thumbnail.getMediaResource());
		}
	}
}

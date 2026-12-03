package com.mishiranu.dashchan.content.async;

import android.util.Pair;
import chan.content.Chan;
import chan.content.ChanPerformer;
import chan.content.ExtensionException;
import chan.content.InvalidResponseException;
import chan.content.RedirectException;
import chan.content.ThreadRedirectException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

public class ReadThreadPreviewTask extends HttpHolderTask<Void, Pair<ErrorItem, ReadThreadPreviewTask.Result>> {
	private static final int PREVIEW_POSTS_COUNT = 5;

	private final Callback callback;
	private final Chan chan;
	private final String boardName;
	private final String threadNumber;
	private final boolean includeOriginalPost;

	public record Result(PostItem originalPost, List<PostItem> replies) {}

	public interface Callback {
		void onReadThreadPreviewSuccess(Result result);
		void onReadThreadPreviewFail(ErrorItem errorItem);
	}

	public ReadThreadPreviewTask(Callback callback, Chan chan, String boardName, String threadNumber,
			boolean includeOriginalPost) {
		super(chan);
		this.callback = callback;
		this.chan = chan;
		this.boardName = boardName;
		this.threadNumber = threadNumber;
		this.includeOriginalPost = includeOriginalPost;
	}

	@Override
	protected Pair<ErrorItem, Result> run(HttpHolder holder) {
		try {
			ChanPerformer.ReadPostsResult result = chan.performer.safe().onReadPosts(new ChanPerformer.ReadPostsData(
					chan.name, boardName, threadNumber, null, !includeOriginalPost, false, holder, null));
			TreeMap<PostNumber, Post> posts = new TreeMap<>();
			if (result != null) {
				for (Post post : result.posts) posts.put(post.number, post);
			}
			if (!includeOriginalPost && posts.size() < 2) {
				return new Pair<>(null, new Result(null, List.of()));
			}
			PostNumber originalPostNumber = includeOriginalPost ? PostNumber.parseNullable(threadNumber)
					: posts.firstKey();
			Post original = originalPostNumber != null ? posts.remove(originalPostNumber) : null;
			if (original == null) {
				return new Pair<>(new ErrorItem(ErrorItem.Type.POST_NOT_FOUND), null);
			}
			PostItem originalPost = includeOriginalPost ? PostItem.createPost(original, chan,
					boardName, threadNumber, originalPostNumber) : null;
			ArrayList<Post> replies = new ArrayList<>(posts.values());
			int start = Math.max(0, replies.size() - PREVIEW_POSTS_COUNT);
			ArrayList<PostItem> postItems = new ArrayList<>(replies.size() - start);
			for (int i = start; i < replies.size(); i++) {
				PostItem postItem = PostItem.createPost(replies.get(i), chan,
						boardName, threadNumber, originalPostNumber);
				postItem.setOrdinalIndex(i + 1);
				postItems.add(postItem);
			}
			return new Pair<>(null, new Result(originalPost, postItems));
		} catch (HttpException e) {
			return new Pair<>(e.getErrorItemAndHandle(), null);
		} catch (ExtensionException | InvalidResponseException e) {
			return new Pair<>(e.getErrorItemAndHandle(), null);
		} catch (RedirectException | ThreadRedirectException e) {
			return new Pair<>(new ErrorItem(ErrorItem.Type.INVALID_DATA_FORMAT), null);
		} finally {
			chan.configuration.commit();
		}
	}

	@Override
	protected void onComplete(Pair<ErrorItem, Result> result) {
		if (result.second != null) {
			callback.onReadThreadPreviewSuccess(result.second);
		} else {
			callback.onReadThreadPreviewFail(result.first);
		}
	}
}

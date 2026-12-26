package com.mishiranu.dashchan.chan.u18chan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class U18chanHtmlParserTest {
	@Test
	public void parsesBoardsFromBoardNavSkippingMiscAndIndices() {
		String html = """
				<div class="BoardList">
				  <div class="board_nav">
				    <ul>
				      <li><a href="#">Furry Related</a>
				        <ul><li>
				          <a href="/fur/">Furries</a>
				          <a href="/a/">Animated</a>
				        </li></ul>
				      </li>
				    </ul>
				    <ul>
				      <li><a href="#">General</a>
				        <ul><li>
				          <a href="/d/">Discussion</a>
				          <a href="/tech/">Technology</a>
				        </li></ul>
				      </li>
				    </ul>
				    <ul>
				      <li><a href="#">Indices</a>
				        <ul><li>
				          <a href="/ifur/">Furries Index</a>
				          <a href="/ia/">Animated Index</a>
				        </li></ul>
				      </li>
				    </ul>
				    <ul>
				      <li><a href="#">Misc</a>
				        <ul><li>
				          <a href="/guide/">U-18Chan guide</a>
				          <a href="/chat/">Chat</a>
				        </li></ul>
				      </li>
				    </ul>
				  </div>
				  <ul id="icon"><li><a href="https://twitter.com/u18chan/">Twitter</a></li></ul>
				</div>
				""";

		List<U18chanHtmlParser.ParsedBoardCategory> categories = U18chanHtmlParser.parseBoards(html);
		assertEquals(2, categories.size());
		assertEquals("Furry Related", categories.get(0).title);
		assertEquals(2, categories.get(0).boards.size());
		assertEquals("fur", categories.get(0).boards.get(0).boardName);
		assertEquals("Furries", categories.get(0).boards.get(0).title);
		assertEquals("General", categories.get(1).title);
		assertEquals("tech", categories.get(1).boards.get(1).boardName);
	}

	@Test
	public void decodesCloudflareObfuscatedEmails() {
		// 01 XOR 6f 6e 6a 6e = "noko"
		assertEquals("noko", U18chanHtmlParser.decodeCloudflareEmail("/cdn-cgi/l/email-protection#016f6e6a6e"));
		// 10 XOR 63 71 77 75 = "sage"
		assertEquals("sage", U18chanHtmlParser.decodeCloudflareEmail("/cdn-cgi/l/email-protection#1063717775"));
		assertEquals("", U18chanHtmlParser.decodeCloudflareEmail("invalid"));
	}

	@Test
	public void parsesBoardPageThreadsLazyThumbnailsOmissionsAndPagination() {
		String html = """
				<form id="replyform">
				  <table><tr><td class="Rules">
				    <ul>
				      <li>Supported file types are: jpg,jpeg,png,gif,swf,mp3</li>
				      <li>Maximum file size allowed is 20mb.</li>
				    </ul>
				  </td></tr></table>
				</form>
				<form id="DeleteForm">
				  <div id="Thread2247939Table">
				    <div class="FileDetails">
				      File: <a href="https://u18chan.com/uploads/data/13325/UI01_u18chan.png"><u>UI01_u18chan.png</u></a> - (201.71kb, 1841x860)
				    </div>
				    <a href="https://u18chan.com/uploads/data/13325/UI01_u18chan.png">
				      <img id="post_2247939_image" class="ThumbnailImage lazy"
				           src="//u18chan.com/uploads/user/lazyLoadPlaceholder_u18chan.gif"
				           data-original="https://u18chan.com/uploads/data/13325/UI01s_u18chan.png"
				           altwidth="1841" altheight="860">
				    </a>
				    <div class="UserDetails">
				      <input type="checkbox" name="post_2247939">
				      <span class="Subject">U18chan UI iteration </span>
				      <span class="UserName"><a href="/cdn-cgi/l/email-protection#1063717775">chipsome</a></span>
				      <span class="UserNameTripcode">!!YaymAr4pwU</span>
				      <span class="CapCodeCustom"># MOD #</span>
				      <img title="Indonesia" src="https://u18chan.com/themes/default/images/flags/id.png">
				      2023/02/04 16:59:13
				      No.<a class="AltLink" href="https://u18chan.com/board/u18chan/tech/topic/2247939#2247939">2247939</a>
				      <img src="https://u18chan.com/themes/default/images/icons/sticky.gif">
				      <img src="https://u18chan.com/themes/default/images/icons/lock.png">
				    </div>
				    <span id="post_2247939_message_div">Hello world<br><span class="OmissionText">Message too long. Click <a href="#">here</a> to view.</span></span>
				    <div id="thread_2247939_replies">
				      <span class="OmissionText">12 post(s) and 3 image reply(s) omitted. Click Reply to view.</span>
				      <table class="ReplyBoxTable"><tr><td class="ReplyBox" id="replybox_2358995">
				        <div class="UserDetails">
				          <input type="checkbox" name="post_2358995">
				          <span class="Subject"></span>
				          <span class="UserName">Furrynomous</span>
				          2023/12/31 20:39:42
				          No.<a class="AltLink" href="https://u18chan.com/board/u18chan/tech/topic/2247939#2358995">2358995</a>
				        </div>
				        <span id="post_2358995_message_div"><a href="https://u18chan.com/board/u18chan/tech/topic/2247939#2247939" class="PostLink" onclick="HighlightPost(2247939);" data-preview="HUGE_BLOB">&gt;&gt;2247939</a><br><span class="QuoteText">&gt;greentext</span><br></span>
				      </td></tr></table>
				    </div>
				  </div>
				</form>
				<table class="PagingTable"><tr><td>[<b>0</b>][<a href="https://u18chan.com/board/u18chan/tech/1/">1</a>][<a href="https://u18chan.com/board/u18chan/tech/4/">4</a>]</td></tr></table>
				""";

		U18chanHtmlParser.ParsedBoardPage page = U18chanHtmlParser.parseBoardPage(
				html, "https://u18chan.com/board/u18chan/tech/", "tech", 0);
		assertNull(page.errorMessage);
		assertEquals(5, page.pagesCount);
		assertNotNull(page.rules);
		assertEquals("jpg,jpeg,png,gif,swf,mp3", page.rules.allowedExtensions);
		assertEquals(20L * 1024L * 1024L, page.rules.maxFileSizeBytes);

		assertEquals(1, page.threads.size());
		U18chanHtmlParser.ParsedThreadSummary summary = page.threads.get(0);
		assertEquals("2247939", summary.threadNumber);
		assertEquals(15, summary.omittedPosts);
		assertEquals(3, summary.omittedFiles);
		assertEquals(2, summary.posts.size());

		U18chanHtmlParser.ParsedPost op = summary.posts.get(0);
		assertTrue(op.opening);
		assertEquals("U18chan UI iteration", op.subject);
		assertEquals("chipsome", op.name);
		assertTrue(op.sage);
		assertEquals("", op.email);
		assertEquals("!!YaymAr4pwU", op.tripcode);
		assertEquals("# MOD #", op.capcode);
		assertTrue(op.sticky);
		assertTrue(op.closed);
		assertEquals(LocalDateTime.of(2023, 2, 4, 16, 59, 13).toInstant(ZoneOffset.UTC).toEpochMilli(), op.timestamp);
		assertEquals(1, op.icons.size());
		assertEquals("Indonesia", op.icons.get(0).title);
		assertEquals(1, op.files.size());
		assertEquals("https://u18chan.com/uploads/data/13325/UI01_u18chan.png", op.files.get(0).fileUrl);
		assertEquals("https://u18chan.com/uploads/data/13325/UI01s_u18chan.png", op.files.get(0).thumbnailUrl);
		assertEquals(1841, op.files.get(0).width);
		assertEquals(860, op.files.get(0).height);
		assertEquals("Hello world", op.commentHtml);

		U18chanHtmlParser.ParsedPost reply = summary.posts.get(1);
		assertFalse(reply.opening);
		assertEquals("2358995", reply.postNumber);
		assertFalse(reply.commentHtml.contains("HUGE_BLOB"));
		assertFalse(reply.commentHtml.contains("onclick"));
		assertTrue(reply.commentHtml.contains("QuoteText"));
	}

	@Test
	public void parsesThreadPageWithFirstPostOriginalFilenameAndEmbeds() {
		String html = """
				<form id="DeleteForm">
				  <div id="FirstPost">
				    <div class="FileDetails">
				      File: <a href="https://u18chan.com/uploads/data/13325/UI01_u18chan.png"><u>UI01_u18chan.png</u></a> - (201.71kb, 1841x860, UI 01.png)
				    </div>
				    <a href="https://u18chan.com/uploads/data/13325/UI01_u18chan.png">
				      <img id="post_2247939_image" class="ThumbnailImage lazy"
				           src="//u18chan.com/uploads/user/lazyLoadPlaceholder_u18chan.gif"
				           data-original="https://u18chan.com/uploads/data/13325/UI01s_u18chan.png">
				    </a>
				    <div class="PostDetails">
				      <div class="UserDetails">
				        <input type="checkbox" name="post_2247939">
				        <span class="Subject">Topic Subject</span>
				        <span class="UserName">chipsome</span>
				        2023/02/04 16:59:13
				        No.<a class="AltLink" href="#2247939">2247939</a>
				      </div>
				      <span id="post_2247939_message_div">OP Body<br><span class="banForPost">USER WAS BANNED FOR THIS POST</span></span>
				    </div>
				  </div>
				  <table class="ReplyBoxTable"><tr><td class="ReplyBox" id="replybox_2247940">
				    <div class="UserDetails">
				      <input type="checkbox" name="post_2247940">
				      <span class="Subject"></span>
				      <span class="UserName">Furrynomous</span>
				      2023/02/04 17:00:00
				      No.<a class="AltLink" href="#2247940">2247940</a>
				    </div>
				    <object class="MediaEmbed">
				      <param name="movie" value="https://www.youtube.com/v/dQw4w9WgXcQ&amp;hl=en&amp;fs=1">
				    </object>
				    <span id="post_2247940_message_div">Nice video</span>
				  </td></tr></table>
				</form>
				""";

		U18chanHtmlParser.ParsedThreadPage page = U18chanHtmlParser.parseThreadPage(
				html, "https://u18chan.com/board/u18chan/tech/topic/2247939", "2247939");
		assertEquals(2, page.posts.size());
		assertEquals("UI 01.png", page.posts.get(0).files.get(0).originalName);
		assertTrue(page.posts.get(0).posterBanned);
		assertEquals(1, page.posts.get(1).embedUrls.size());
		assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", page.posts.get(1).embedUrls.get(0));
	}

	@Test
	public void parsesCatalogItemsAndErrorMessages() {
		String catalogHtml = """
				<div class="item">
				  <div class="Subject">No Subject</div>
				  <div class="layoutHeight"><a class="thumbnail_link" href="https://u18chan.com/a/topic/2622665"><img src="https://u18chan.com/uploads/data/13325/DogGirls_u18chan.jpg" class="image"></a></div>
				</div>
				<div class="item">
				  <div class="Subject">Cool Animation</div>
				  <div class="layoutHeight"><a class="thumbnail_link" href="https://u18chan.com/a/topic/2622220"><img data-original="https://u18chan.com/uploads/data/13325/anim_u18chan.gif" src="//u18chan.com/uploads/user/lazyLoadPlaceholder_u18chan.gif" class="image"></a></div>
				</div>
				""";
		List<U18chanHtmlParser.ParsedCatalogItem> items = U18chanHtmlParser.parseCatalogPage(
				catalogHtml, "https://u18chan.com/ia/");
		assertEquals(2, items.size());
		assertEquals("2622665", items.get(0).threadNumber);
		assertEquals("", items.get(0).subject);
		assertEquals("https://u18chan.com/uploads/data/13325/DogGirls_u18chan.jpg", items.get(0).thumbnailUrl);
		assertEquals("Cool Animation", items.get(1).subject);
		assertEquals("https://u18chan.com/uploads/data/13325/anim_u18chan.gif", items.get(1).thumbnailUrl);

		String errorHtml = """
				<div class="ErrorMessage">
				The topic (id 999999999) could not be found.<br><br><br>
				[<a href="javascript:history.go(-1);">Go Back</a>]
				</div>
				""";
		assertEquals("The topic (id 999999999) could not be found.", U18chanHtmlParser.parseErrorMessage(errorHtml));
	}

	@Test
	public void decodesCloudflareEmailInCommentsDeterministicallyAcrossRefreshes() {
		// "a@b.co" with key 0x10 -> 10 71 50 72 3e 73 7f
		// "a@b.co" with key 0x22 -> 22 43 62 40 0c 41 4d
		String fetch1 = """
				<form id="DeleteForm">
				  <div id="FirstPost">
				    <div class="UserDetails">
				      <input type="checkbox" name="post_100">
				      <span class="Subject"></span>
				      <span class="UserName"><a href="/cdn-cgi/l/email-protection#1063717775">Furrynomous</a></span>
				      2026/01/01 12:00:00 No.<a class="AltLink" href="#100">100</a>
				    </div>
				    <span id="post_100_message_div">Contact <a href="/cdn-cgi/l/email-protection" class="__cf_email__" data-cfemail="107150723e737f">[email&#160;protected]</a> or <a href="/cdn-cgi/l/email-protection#107150723e737f">me</a></span>
				  </div>
				</form>
				""";
		String fetch2 = """
				<form id="DeleteForm">
				  <div id="FirstPost">
				    <div class="UserDetails">
				      <input type="checkbox" name="post_100">
				      <span class="Subject"></span>
				      <span class="UserName"><a href="/cdn-cgi/l/email-protection#2251434547">Furrynomous</a></span>
				      2026/01/01 12:00:00 No.<a class="AltLink" href="#100">100</a>
				    </div>
				    <span id="post_100_message_div">Contact <a href="/cdn-cgi/l/email-protection" class="__cf_email__" data-cfemail="224362400c414d">[email&#160;protected]</a> or <a href="/cdn-cgi/l/email-protection#224362400c414d">me</a></span>
				  </div>
				</form>
				""";
		var p1 = U18chanHtmlParser.parseThreadPage(fetch1, "https://u18chan.com/board/u18chan/d/topic/100", "100").posts.get(0);
		var p2 = U18chanHtmlParser.parseThreadPage(fetch2, "https://u18chan.com/board/u18chan/d/topic/100", "100").posts.get(0);
		assertEquals(p1.commentHtml, p2.commentHtml);
		assertEquals("Contact a@b.co or <a href=\"mailto:a@b.co\">me</a>", p1.commentHtml);
		assertEquals(p1.email, p2.email);
		assertTrue(p1.sage);
	}

	@Test
	public void trimsWhitespaceInsidePostLinksSoBacklinksAndReplyCountsWork() {
		String html = """
				<form id="DeleteForm">
				  <div id="FirstPost">
				    <div class="UserDetails">
				      <input type="checkbox" name="post_2618526">
				      <span class="Subject"></span>
				      <span class="UserName">Furrynomous</span>
				      2026/10/27 21:57:41 No.<a class="AltLink" href="#2618526">2618526</a>
				    </div>
				    <span id="post_2618526_message_div">OP post</span>
				  </div>
				  <table class="ReplyBoxTable"><tr><td class="ReplyBox" id="replybox_2618527">
				    <div class="UserDetails">
				      <input type="checkbox" name="post_2618527">
				      <span class="Subject"></span>
				      <span class="UserName">Furrynomous</span>
				      2026/10/27 22:00:00 No.<a class="AltLink" href="#2618527">2618527</a>
				    </div>
				    <span id="post_2618527_message_div"><a href='https://u18chan.com/board/u18chan/fur/topic/2618526#2618526' class='PostLink' onclick='HighlightPost(2618526);' data-preview='blob'>
				\t\t\t\t &gt;&gt;2618526
				\t\t\t  </a><br/>hello</span>
				  </td></tr></table>
				</form>
				""";

		var page = U18chanHtmlParser.parseThreadPage(
				html, "https://u18chan.com/board/u18chan/fur/topic/2618526", "2618526");
		String replyHtml = page.posts.get(1).commentHtml;
		assertTrue("Expected trimmed PostLink text, got: " + replyHtml,
				replyHtml.contains(">&gt;&gt;2618526</a>"));
		Set<PostNumber> refs = PostItem.collectReferences(null, replyHtml);
		assertNotNull(refs);
		assertEquals(1, refs.size());
		assertTrue(refs.contains(PostNumber.parseOrThrow("2618526")));
	}

	@Test
	public void normalizesSpoilersAndLinkifiesBareUrls() {
		String html = """
				<form id="DeleteForm">
				  <div id="FirstPost">
				    <div class="UserDetails">
				      <input type="checkbox" name="post_500">
				      <span class="Subject"></span>
				      <span class="UserName">Furrynomous</span>
				      2026/01/01 12:00:00 No.<a class="AltLink" href="#500">500</a>
				    </div>
				    <span id="post_500_message_div"><span class="spoilerBox">[Show Spoiler]</span><span id="SpoilerBox_1" style="display:none">secret</span> see https://example.com/test</span>
				  </div>
				</form>
				""";
		var post = U18chanHtmlParser.parseThreadPage(
				html, "https://u18chan.com/board/u18chan/d/topic/500", "500").posts.get(0);
		assertFalse(post.commentHtml.contains("[Show Spoiler]"));
		assertTrue(post.commentHtml.contains("<span class=\"SpoilerBox\">secret</span>"));
		assertTrue(post.commentHtml.contains("<a href=\"https://example.com/test\">https://example.com/test</a>"));
	}
}
